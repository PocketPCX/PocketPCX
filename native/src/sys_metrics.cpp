#include "sys_metrics.hpp"
#include <atomic>
#include <dirent.h>
#include <fstream>
#include <mutex>
#include <sstream>
#include <sys/statvfs.h>
#include <unistd.h>

namespace pocketpc {

namespace {
std::mutex g_cpuMutex;
uint64_t g_prevTotal = 0;
uint64_t g_prevIdle = 0;

double sampleCpuUsage() {
    std::ifstream in("/proc/stat");
    if (!in.is_open()) return -1.0;
    std::string tag;
    uint64_t user = 0, nice = 0, sys = 0, idle = 0, iowait = 0, irq = 0, softirq = 0, steal = 0;
    if (!(in >> tag >> user >> nice >> sys >> idle >> iowait >> irq >> softirq >> steal) || tag != "cpu") {
        return -1.0;
    }
    uint64_t idleAll = idle + iowait;
    uint64_t nonIdle = user + nice + sys + irq + softirq + steal;
    uint64_t total = idleAll + nonIdle;

    std::lock_guard<std::mutex> lock(g_cpuMutex);
    if (g_prevTotal == 0) {
        g_prevTotal = total;
        g_prevIdle = idleAll;
        return -1.0;
    }
    uint64_t dt = total - g_prevTotal;
    uint64_t di = idleAll - g_prevIdle;
    g_prevTotal = total;
    g_prevIdle = idleAll;
    if (dt == 0) return -1.0;
    return 100.0 * double(dt - di) / double(dt);
}

void readMeminfo(SystemMetrics& m) {
    std::ifstream in("/proc/meminfo");
    if (!in.is_open()) return;
    std::string key;
    uint64_t valKb = 0;
    std::string unit;
    while (in >> key >> valKb >> unit) {
        uint64_t bytes = valKb * 1024ull;
        if (key == "MemTotal:") m.totalRamBytes = bytes;
        else if (key == "MemAvailable:") m.availRamBytes = bytes;
        else if (key == "SwapTotal:") m.swapTotalBytes = bytes;
        else if (key == "SwapFree:") m.swapFreeBytes = bytes;
    }
    if (m.totalRamBytes >= m.availRamBytes) {
        m.usedRamBytes = m.totalRamBytes - m.availRamBytes;
    }
}

std::string readCpuModel() {
    std::ifstream in("/proc/cpuinfo");
    if (!in.is_open()) return "";
    std::string line;
    std::string model, hardware;
    while (std::getline(in, line)) {
        if (line.rfind("model name", 0) == 0 || line.rfind("Hardware", 0) == 0) {
            auto pos = line.find(':');
            if (pos != std::string::npos) {
                std::string v = line.substr(pos + 1);
                while (!v.empty() && (v.front() == ' ' || v.front() == '\t')) v.erase(v.begin());
                if (line.rfind("model name", 0) == 0) model = v;
                else hardware = v;
            }
        }
    }
    return !hardware.empty() ? hardware : model;
}

void readThermal(SystemMetrics& m) {
    DIR* dir = ::opendir("/sys/class/thermal");
    if (!dir) return;
    double best = -1.0;
    std::string bestType;
    while (dirent* ent = ::readdir(dir)) {
        std::string name(ent->d_name);
        if (name.rfind("thermal_zone", 0) != 0) continue;
        std::string base = "/sys/class/thermal/" + name;
        std::ifstream tin(base + "/temp");
        long raw = 0;
        if (!(tin >> raw)) continue;
        double c = (raw > 1000 || raw < -1000) ? (double(raw) / 1000.0) : double(raw);
        if (c <= 0.0 || c > 150.0) continue;
        std::ifstream tyin(base + "/type");
        std::string type;
        std::getline(tyin, type);
        if (c > best) {
            best = c;
            bestType = type.empty() ? name : type;
        }
    }
    ::closedir(dir);
    if (best > 0.0) {
        m.thermalCelsius = best;
        m.thermalSource = bestType;
    }
}

std::string jsonEscape(const std::string& s) {
    std::string out;
    for (unsigned char c : s) {
        if (c == '"') out += "\\\"";
        else if (c == '\\') out += "\\\\";
        else if (c >= 0x20) out += static_cast<char>(c);
    }
    return out;
}
} // namespace

SystemMetrics readSystemMetrics(const std::string& storagePath) {
    SystemMetrics m;
    long n = ::sysconf(_SC_NPROCESSORS_ONLN);
    m.cpuCores = n > 0 ? static_cast<int>(n) : 1;
    m.cpuUsagePercent = sampleCpuUsage();
    readMeminfo(m);
    m.cpuModel = readCpuModel();
    readThermal(m);

    if (!storagePath.empty()) {
        struct statvfs st{};
        if (::statvfs(storagePath.c_str(), &st) == 0) {
            m.storageTotalBytes = uint64_t(st.f_blocks) * uint64_t(st.f_frsize);
            m.storageFreeBytes = uint64_t(st.f_bavail) * uint64_t(st.f_frsize);
        }
    }
    m.valid = (m.totalRamBytes > 0);
    return m;
}

std::string systemMetricsToJson(const SystemMetrics& m) {
    std::ostringstream os;
    os << "{"
       << "\"valid\":" << (m.valid ? "true" : "false") << ","
       << "\"cpuCores\":" << m.cpuCores << ","
       << "\"cpuUsagePercent\":" << m.cpuUsagePercent << ","
       << "\"totalRamBytes\":" << m.totalRamBytes << ","
       << "\"availRamBytes\":" << m.availRamBytes << ","
       << "\"usedRamBytes\":" << m.usedRamBytes << ","
       << "\"swapTotalBytes\":" << m.swapTotalBytes << ","
       << "\"swapFreeBytes\":" << m.swapFreeBytes << ","
       << "\"storageTotalBytes\":" << m.storageTotalBytes << ","
       << "\"storageFreeBytes\":" << m.storageFreeBytes << ","
       << "\"thermalCelsius\":" << m.thermalCelsius << ","
       << "\"thermalSource\":\"" << jsonEscape(m.thermalSource) << "\","
       << "\"cpuModel\":\"" << jsonEscape(m.cpuModel) << "\""
       << "}";
    return os.str();
}

} // namespace pocketpc
