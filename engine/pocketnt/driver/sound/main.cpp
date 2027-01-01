// The process that has the system's audio. It mixes what the session's programs play into one stream
// and hands the microphone to those that record. The kernel starts it when a stream starts to run
// (kernel/src/win32k/host.cpp), with the session's sound memory as descriptor 3; when nothing has
// run for a while it ends by itself. The system's part is behind device.hpp: aaudio.cpp for Android,
// sdl.cpp for Linux, vsock.cpp for the Linux in the virtual machine on a Mac.
//
// POCKETNT_SOUND=file.wav writes what would be heard into a file instead, at the same speed.
#include <errno.h>
#include <fcntl.h>
#include <linux/futex.h>
#include <math.h>
#include <signal.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>
#include <bit>
#include <memory>
#include <string>
#include <thread>

#include "device.hpp"

using namespace sound;

Shared* g_shared;

namespace {

std::atomic<bool> g_failed{false};  // a stream broke off: open it anew

// ---- Local-UID abstract Unix socket PCM tap (for PocketPCX TV audio streaming) ----
constexpr uint32_t kTapFrames = 16384;  // ~341 ms @ 48 kHz stereo int16
constexpr uint32_t kTapMask = kTapFrames - 1;
struct TapSample { int16_t l, r; };
TapSample g_tap_ring[kTapFrames];
std::atomic<uint64_t> g_tap_write{0};
std::atomic<uint64_t> g_tap_read{0};
std::atomic<uint32_t> g_tap_wake{0};
std::atomic<bool> g_tap_active{false};
std::atomic<bool> g_tap_mute_local{false};
std::atomic<bool> g_tap_stop{false};

long futex(std::atomic<uint32_t>& w, int op, uint32_t val, const timespec* ts = nullptr) {
    return syscall(SYS_futex, reinterpret_cast<uint32_t*>(&w), op, val, ts, nullptr, 0);
}

void tap_push(const Frame* out, uint32_t n) {
    if (!g_tap_active.load(std::memory_order_relaxed)) return;
    uint64_t w = g_tap_write.load(std::memory_order_relaxed);
    uint64_t r = g_tap_read.load(std::memory_order_acquire);
    uint64_t avail = kTapFrames - std::min<uint64_t>(w - r, kTapFrames);
    uint32_t k = static_cast<uint32_t>(std::min<uint64_t>(n, avail));
    for (uint32_t j = 0; j < k; ++j) {
        int32_t l = static_cast<int32_t>(out[j].left * 32767.0f);
        int32_t rv = static_cast<int32_t>(out[j].right * 32767.0f);
        g_tap_ring[(w + j) & kTapMask] = {
            static_cast<int16_t>(std::clamp(l, -32768, 32767)),
            static_cast<int16_t>(std::clamp(rv, -32768, 32767)),
        };
    }
    if (k > 0) {
        g_tap_write.store(w + k, std::memory_order_release);
        g_tap_wake.fetch_add(1, std::memory_order_release);
        futex(g_tap_wake, FUTEX_WAKE, 1);
    }
}

void tap_loop(std::string name) {
    if (name.empty() || name.size() > 100) return;
    uid_t my_uid = getuid();
    TapSample chunk[1024];
    while (!g_tap_stop.load(std::memory_order_relaxed)) {
        int fd = socket(AF_UNIX, SOCK_STREAM, 0);
        if (fd < 0) break;
        sockaddr_un addr{};
        addr.sun_family = AF_UNIX;
        addr.sun_path[0] = '\0';
        memcpy(addr.sun_path + 1, name.data(), name.size());
        socklen_t alen = static_cast<socklen_t>(offsetof(sockaddr_un, sun_path) + 1 + name.size());
        if (connect(fd, reinterpret_cast<sockaddr*>(&addr), alen) != 0) {
            close(fd);
            for (int i = 0; i < 8 && !g_tap_stop.load(std::memory_order_relaxed); ++i) usleep(50000);
            continue;
        }
        // Only talk to our own Android app UID.
        ucred cred{};
        socklen_t clen = sizeof(cred);
        if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &clen) != 0 || cred.uid != my_uid) {
            close(fd);
            for (int i = 0; i < 10 && !g_tap_stop.load(std::memory_order_relaxed); ++i) usleep(50000);
            continue;
        }
        timeval tv{0, 500000};
        setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
        g_tap_read.store(g_tap_write.load(std::memory_order_relaxed), std::memory_order_relaxed);
        g_tap_mute_local.store(false, std::memory_order_relaxed);
        g_tap_active.store(true, std::memory_order_release);

        bool alive = true;
        while (alive && !g_tap_stop.load(std::memory_order_relaxed)) {
            // Drain non-blocking control bytes ('M' = mute phone, 'U' = unmute phone).
            uint8_t ctrl[16];
            for (;;) {
                ssize_t cr = recv(fd, ctrl, sizeof(ctrl), MSG_DONTWAIT);
                if (cr > 0) {
                    for (ssize_t i = 0; i < cr; ++i) {
                        if (ctrl[i] == 'M') g_tap_mute_local.store(true, std::memory_order_relaxed);
                        else if (ctrl[i] == 'U') g_tap_mute_local.store(false, std::memory_order_relaxed);
                    }
                } else if (cr == 0) {
                    alive = false;
                    break;
                } else {
                    if (errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR) alive = false;
                    break;
                }
            }
            if (!alive) break;

            uint64_t r = g_tap_read.load(std::memory_order_relaxed);
            uint64_t w = g_tap_write.load(std::memory_order_acquire);
            if (r == w) {
                uint32_t seen = g_tap_wake.load(std::memory_order_acquire);
                timespec ts{0, 20000000};  // 20 ms max wait to notice control/disconnect promptly
                futex(g_tap_wake, FUTEX_WAIT, seen, &ts);
                continue;
            }
            while (r < w && alive && !g_tap_stop.load(std::memory_order_relaxed)) {
                uint32_t k = static_cast<uint32_t>(std::min<uint64_t>(w - r, 1024));
                for (uint32_t j = 0; j < k; ++j) chunk[j] = g_tap_ring[(r + j) & kTapMask];
                r += k;
                const uint8_t* ptr = reinterpret_cast<const uint8_t*>(chunk);
                size_t rem = k * sizeof(TapSample);
                while (rem > 0) {
                    ssize_t sent = send(fd, ptr, rem, MSG_NOSIGNAL);
                    if (sent > 0) {
                        ptr += sent;
                        rem -= static_cast<size_t>(sent);
                    } else if (sent < 0 && errno == EINTR) {
                        continue;
                    } else {
                        alive = false;
                        break;
                    }
                }
                g_tap_read.store(r, std::memory_order_release);
            }
        }
        g_tap_active.store(false, std::memory_order_release);
        g_tap_mute_local.store(false, std::memory_order_relaxed);
        close(fd);
    }
}

float value(const std::atomic<uint32_t>& bits) { return std::bit_cast<float>(bits.load(std::memory_order_relaxed)); }

}  // namespace

void ticked() {
    g_shared->tick.fetch_add(1);
    futex(g_shared->tick, FUTEX_WAKE, 0x7FFFFFFF);
}

void broke() {
    g_failed = true;
    g_shared->wake.fetch_add(1);
    futex(g_shared->wake, FUTEX_WAKE, 1);
}

void mix(Frame* out, uint32_t n) {
    memset(out, 0, n * sizeof(Frame));
    for (uint32_t i = 0; i < kStreams; ++i) {
        Stream& s = g_shared->streams[i];
        if (!s.pid || !s.running || s.recording) continue;
        uint64_t at = s.read, there = s.written;
        uint32_t k = there > at ? static_cast<uint32_t>(std::min<uint64_t>(n, there - at)) : 0;
        const Frame* ring = sound::ring(g_shared, i);
        float left = value(s.gain[0]), right = value(s.gain[1]), peak[2] = {};
        for (uint32_t j = 0; j < k; ++j) {
            const Frame& f = ring[(at + j) % kRingFrames];
            peak[0] = std::max(peak[0], fabsf(f.left));
            peak[1] = std::max(peak[1], fabsf(f.right));
            out[j].left += f.left * left;
            out[j].right += f.right * right;
        }
        for (int c = 0; c < 2; ++c) s.peak[c] = std::bit_cast<uint32_t>(peak[c]);
        s.read.compare_exchange_strong(at, at + k);  // not if it was reset meanwhile
    }
    float gain = g_shared->mute ? 0 : value(g_shared->gain), peak[2] = {};
    for (uint32_t j = 0; j < n; ++j) {
        out[j].left = std::clamp(out[j].left * gain, -1.0f, 1.0f);
        out[j].right = std::clamp(out[j].right * gain, -1.0f, 1.0f);
        peak[0] = std::max(peak[0], fabsf(out[j].left));
        peak[1] = std::max(peak[1], fabsf(out[j].right));
    }
    for (int c = 0; c < 2; ++c) g_shared->peak[c] = std::bit_cast<uint32_t>(peak[c]);
    if (g_tap_active.load(std::memory_order_relaxed)) {
        tap_push(out, n);
        if (g_tap_mute_local.load(std::memory_order_relaxed)) memset(out, 0, n * sizeof(Frame));
    }
}

void record(const float* mono, uint32_t n) {
    for (uint32_t i = 0; i < kStreams; ++i) {
        Stream& s = g_shared->streams[i];
        if (!s.pid || !s.running || !s.recording) continue;
        uint64_t at = s.written;
        Frame* ring = sound::ring(g_shared, i);
        float gain = value(s.gain[0]), peak = 0;
        // Who does not fetch what was recorded loses the newest.
        uint32_t k = static_cast<uint32_t>(std::min<uint64_t>(n, kRingFrames - std::min<uint64_t>(at - s.read, kRingFrames)));
        for (uint32_t j = 0; j < k; ++j) {
            float v = mono ? mono[j] * gain : 0;
            peak = std::max(peak, fabsf(v));
            ring[(at + j) % kRingFrames] = {v, v};
        }
        for (int c = 0; c < 2; ++c) s.peak[c] = std::bit_cast<uint32_t>(peak);
        s.written = at + k;
    }
}

namespace {

uint64_t now_ns() {
    timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return t.tv_sec * 1000000000ull + t.tv_nsec;
}

struct Wav {
    FILE* f = nullptr;
    uint32_t bytes = 0;
    explicit Wav(const char* path) : f(path ? fopen(path, "wb") : nullptr) { header(); }
    void header() {
        if (!f) return;
        struct {
            char riff[4] = {'R', 'I', 'F', 'F'};
            uint32_t size;
            char wave[8] = {'W', 'A', 'V', 'E', 'f', 'm', 't', ' '};
            uint32_t fmt = 16;
            uint16_t tag = 1, channels = 2;
            uint32_t rate = kRate, per_second = kRate * 4;
            uint16_t align = 4, bits = 16;
            char data[4] = {'d', 'a', 't', 'a'};
            uint32_t length;
        } h;
        h.size = 36 + bytes;
        h.length = bytes;
        fseek(f, 0, SEEK_SET);
        fwrite(&h, sizeof h, 1, f);
        fseek(f, 0, SEEK_END);
        fflush(f);
    }
    void add(const Frame* p, uint32_t n) {
        for (uint32_t i = 0; f && i < n; ++i) {
            int16_t v[2] = {static_cast<int16_t>(p[i].left * 32767), static_cast<int16_t>(p[i].right * 32767)};
            bytes += static_cast<uint32_t>(fwrite(v, 1, 4, f));
        }
    }
};

}  // namespace

int sound_main() {
    void* p = mmap(nullptr, kSize, PROT_READ | PROT_WRITE, MAP_SHARED, 3, 0);
    if (p == MAP_FAILED) return 1;
    g_shared = static_cast<Shared*>(p);
    signal(SIGPIPE, SIG_IGN);
    const char* file = getenv("POCKETNT_SOUND");
    Wav wav(file);
    const char* tap_env = getenv("POCKETPCX_SOUND_TAP");
    std::thread tap_thr;
    if (tap_env && tap_env[0]) {
        g_tap_stop.store(false, std::memory_order_relaxed);
        tap_thr = std::thread(tap_loop, std::string(tap_env));
    }
    auto stop_tap = [&]() {
        g_tap_stop.store(true, std::memory_order_release);
        g_tap_wake.fetch_add(1, std::memory_order_release);
        futex(g_tap_wake, FUTEX_WAKE, 1);
        if (tap_thr.joinable()) tap_thr.join();
    };
    g_shared->latency = 0;
    g_shared->wanted = 0;
    g_shared->alive = 1;
    std::unique_ptr<Device> out, in;
    uint64_t last_out = now_ns(), last_in = 0, last_look = 0, clock_at = now_ns(), retry_out = 0, retry_in = 0;
    for (;;) {
        uint32_t seen = g_shared->wake;
        uint64_t now = now_ns();
        bool plays = false, records = false;
        for (Stream& s : g_shared->streams) {
            uint32_t pid = s.pid;
            if (!pid) continue;
            if (now - last_look > 1000000000ull && kill(static_cast<pid_t>(pid), 0) != 0 && errno == ESRCH) {
                s.running = 0;
                s.pid.compare_exchange_strong(pid, 0);
                continue;
            }
            if (s.running) (s.recording ? records : plays) = true;
        }
        if (now - last_look > 1000000000ull) last_look = now;
        if (plays) last_out = now;
        if (records) last_in = now;
        if (g_failed.exchange(false)) out.reset(), in.reset();
        // The system's audio sleeps when nothing has played for some seconds.
        if (out && now - last_out > 3000000000ull) out.reset();
        if (in && now - last_in > 1000000000ull) in.reset();
        if (!file && plays && !out && now >= retry_out && !(out = open_device(false))) retry_out = now + 2000000000ull;
        if (!file && records && !in && now >= retry_in && !(in = open_device(true))) retry_in = now + 2000000000ull;
        if (!plays && !records && now - std::max(last_out, last_in) > 10000000000ull) {
            wav.header();
            g_shared->alive = 0;
            // Something may have started just now, and found this process alive.
            bool runs = false;
            for (Stream& s : g_shared->streams) runs |= s.pid && s.running;
            if (!runs) {
                stop_tap();
                return 0;
            }
            g_shared->alive = 1;
        }
        // Without a device the time still passes, for whoever plays or records.
        bool pace_out = plays && !out, pace_in = records && !in;
        if (pace_out || pace_in) {
            if (now > clock_at + 200000000ull) clock_at = now;
            while (clock_at <= now) {
                clock_at += uint64_t(kPeriod) * 1000000000 / kRate;
                Frame period[kPeriod];
                if (pace_out) mix(period, kPeriod), wav.add(period, kPeriod);
                if (pace_in) record(nullptr, kPeriod);
                ticked();
            }
            if (file) wav.header();
            timespec ts{0, static_cast<long>(clock_at - now_ns() < 20000000 ? clock_at - now_ns() : 1000000)};
            futex(g_shared->wake, FUTEX_WAIT, seen, &ts);
            continue;
        }
        timespec ts{0, 250000000};
        futex(g_shared->wake, FUTEX_WAIT, seen, &ts);
    }
}
