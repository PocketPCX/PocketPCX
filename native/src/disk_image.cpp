#include "disk_image.hpp"
#include <algorithm>
#include <array>
#include <cctype>
#include <cstring>
#include <ctime>
#include <fcntl.h>
#include <fstream>
#include <sstream>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace pocketpc {

namespace {
void putBe16(uint8_t* p, uint16_t v) { p[0] = uint8_t(v >> 8); p[1] = uint8_t(v); }
void putBe32(uint8_t* p, uint32_t v) {
    p[0] = uint8_t(v >> 24); p[1] = uint8_t(v >> 16);
    p[2] = uint8_t(v >> 8);  p[3] = uint8_t(v);
}
void putBe64(uint8_t* p, uint64_t v) {
    putBe32(p, uint32_t(v >> 32));
    putBe32(p + 4, uint32_t(v & 0xffffffffu));
}

uint32_t getBe32(const uint8_t* p) {
    return (uint32_t(p[0]) << 24) | (uint32_t(p[1]) << 16) | (uint32_t(p[2]) << 8) | uint32_t(p[3]);
}
uint64_t getBe64(const uint8_t* p) {
    return (uint64_t(getBe32(p)) << 32) | uint64_t(getBe32(p + 4));
}

std::string toLower(std::string s) {
    for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return s;
}

uint32_t vhdTimestampNow() {
    // VHD epoch: Jan 1, 2000 00:00:00 UTC (946684800 seconds after Unix epoch)
    time_t now = std::time(nullptr);
    if (now < 946684800) return 0;
    return static_cast<uint32_t>(now - 946684800);
}

uint32_t vhdChecksum(const uint8_t* buf, size_t len) {
    uint32_t sum = 0;
    for (size_t i = 0; i < len; ++i) sum += buf[i];
    return ~sum;
}

// Per Microsoft VHD spec Appendix: Calculating CHS Geometry.
void computeVhdGeometry(uint64_t bytes, uint16_t& cyl, uint8_t& heads, uint8_t& spt) {
    uint64_t totalSectors = bytes / 512;
    if (totalSectors > 65535ull * 16 * 255) totalSectors = 65535ull * 16 * 255;

    uint64_t cylinderTimesHeads = 0;
    if (totalSectors >= 65535ull * 16 * 63) {
        spt = 255;
        heads = 16;
        cylinderTimesHeads = totalSectors / spt;
    } else {
        spt = 17;
        cylinderTimesHeads = totalSectors / spt;
        heads = static_cast<uint8_t>((cylinderTimesHeads + 1023) / 1024);
        if (heads < 4) heads = 4;
        if (cylinderTimesHeads >= uint64_t(heads) * 1024 || heads > 16) {
            spt = 31;
            heads = 16;
            cylinderTimesHeads = totalSectors / spt;
        }
        if (cylinderTimesHeads >= uint64_t(heads) * 1024) {
            spt = 63;
            heads = 16;
            cylinderTimesHeads = totalSectors / spt;
        }
    }
    cyl = static_cast<uint16_t>(cylinderTimesHeads / heads);
}

void writePseudoUuid(uint8_t out[16]) {
    int fd = ::open("/dev/urandom", O_RDONLY);
    if (fd >= 0) {
        ssize_t n = ::read(fd, out, 16);
        ::close(fd);
        if (n == 16) {
            out[6] = uint8_t((out[6] & 0x0f) | 0x40); // UUID v4
            out[8] = uint8_t((out[8] & 0x3f) | 0x80);
            return;
        }
    }
    uint64_t t = static_cast<uint64_t>(std::time(nullptr)) ^ 0x504358564844ull;
    putBe64(out, t);
    putBe64(out + 8, t * 0x9e3779b97f4a7c15ull);
    out[6] = uint8_t((out[6] & 0x0f) | 0x40);
    out[8] = uint8_t((out[8] & 0x3f) | 0x80);
}

bool createRaw(const std::string& path, uint64_t sizeBytes, bool preallocate, std::string& err) {
    int fd = ::open(path.c_str(), O_CREAT | O_RDWR | O_TRUNC, 0644);
    if (fd < 0) {
        err = "Failed to create RAW disk file: " + path;
        return false;
    }
    if (::ftruncate(fd, static_cast<off_t>(sizeBytes)) != 0) {
        ::close(fd);
        err = "ftruncate failed while creating RAW disk image";
        return false;
    }
    if (preallocate) {
        // Explicit zero fill for true fixed allocation without fallocate portability issues.
        std::vector<uint8_t> zeros(1024 * 1024, 0);
        uint64_t remaining = sizeBytes;
        ::lseek(fd, 0, SEEK_SET);
        while (remaining > 0) {
            size_t chunk = static_cast<size_t>(std::min<uint64_t>(remaining, zeros.size()));
            ssize_t w = ::write(fd, zeros.data(), chunk);
            if (w <= 0) {
                ::close(fd);
                err = "Disk write failed during fixed-size allocation (storage full?)";
                return false;
            }
            remaining -= static_cast<uint64_t>(w);
        }
    }
    ::close(fd);
    return true;
}

bool createVhdFixed(const std::string& path, uint64_t sizeBytes, std::string& err) {
    // Round up to 512-byte sector boundary.
    uint64_t aligned = ((sizeBytes + 511) / 512) * 512;
    int fd = ::open(path.c_str(), O_CREAT | O_RDWR | O_TRUNC, 0644);
    if (fd < 0) {
        err = "Failed to create VHD disk file: " + path;
        return false;
    }
    if (::ftruncate(fd, static_cast<off_t>(aligned)) != 0) {
        ::close(fd);
        err = "ftruncate failed for VHD data payload";
        return false;
    }

    // Build exact 512-byte Connectix VHD Fixed Disk Footer.
    std::array<uint8_t, 512> footer{};
    std::memcpy(footer.data() + 0, "conectix", 8);          // Cookie
    putBe32(footer.data() + 8, 0x00000002u);                // Features (Reserved)
    putBe32(footer.data() + 12, 0x00010000u);               // File Format Version 1.0
    putBe64(footer.data() + 16, 0xffffffffffffffffull);     // Data Offset (fixed disk)
    putBe32(footer.data() + 24, vhdTimestampNow());         // Timestamp
    std::memcpy(footer.data() + 28, "ppcx", 4);             // Creator Application
    putBe32(footer.data() + 32, 0x00010000u);               // Creator Version
    std::memcpy(footer.data() + 36, "Wi2k", 4);             // Creator Host OS
    putBe64(footer.data() + 40, aligned);                   // Original Size
    putBe64(footer.data() + 48, aligned);                   // Current Size

    uint16_t cyl = 0; uint8_t heads = 0, spt = 0;
    computeVhdGeometry(aligned, cyl, heads, spt);
    putBe16(footer.data() + 56, cyl);
    footer[58] = heads;
    footer[59] = spt;
    putBe32(footer.data() + 60, 2u);                        // Disk Type = 2 (Fixed hard disk)
    putBe32(footer.data() + 64, 0u);                        // Checksum placeholder
    writePseudoUuid(footer.data() + 68);                    // Unique ID
    footer[84] = 0;                                         // Saved state = 0

    uint32_t csum = vhdChecksum(footer.data(), footer.size());
    putBe32(footer.data() + 64, csum);

    if (::lseek(fd, static_cast<off_t>(aligned), SEEK_SET) < 0 ||
        ::write(fd, footer.data(), footer.size()) != static_cast<ssize_t>(footer.size())) {
        ::close(fd);
        err = "Failed to write VHD footer";
        return false;
    }
    ::close(fd);
    return true;
}

bool createQcow2V3(const std::string& path, uint64_t sizeBytes, std::string& err) {
    // Spec-compliant minimal QCOW2 v3 image (64 KiB cluster size):
    // Cluster 0 (0x00000): QCOW2 v3 header (104 bytes)
    // Cluster 1 (0x10000): Refcount table (1 entry pointing to Cluster 2)
    // Cluster 2 (0x20000): Refcount block (clusters 0, 1, 2, 3..L1 marked refcount=1)
    // Cluster 3 (0x30000): L1 table (entries zero = unallocated sparse clusters)
    constexpr uint32_t CLUSTER_BITS = 16;
    constexpr uint64_t CLUSTER_SIZE = 1ull << CLUSTER_BITS; // 65536
    constexpr uint64_t L2_ENTRIES = CLUSTER_SIZE / 8;       // 8192
    constexpr uint64_t L1_SPAN = L2_ENTRIES * CLUSTER_SIZE; // 512 MiB per L1 entry

    uint64_t alignedSize = ((sizeBytes + CLUSTER_SIZE - 1) / CLUSTER_SIZE) * CLUSTER_SIZE;
    if (alignedSize == 0) alignedSize = CLUSTER_SIZE;
    uint64_t l1Count = (alignedSize + L1_SPAN - 1) / L1_SPAN;
    uint64_t l1Bytes = l1Count * 8;
    uint64_t l1Clusters = (l1Bytes + CLUSTER_SIZE - 1) / CLUSTER_SIZE;

    uint64_t refTableOffset = 1 * CLUSTER_SIZE;
    uint64_t refBlockOffset = 2 * CLUSTER_SIZE;
    uint64_t l1TableOffset  = 3 * CLUSTER_SIZE;
    uint64_t totalInitClusters = 3 + l1Clusters;

    // Ensure initial metadata clusters fit in one refcount block (32768 entries * 64 KiB = 2 GiB metadata).
    if (totalInitClusters >= 32768) {
        err = "Requested QCOW2 virtual size exceeds minimal single-refblock header limit";
        return false;
    }

    std::vector<uint8_t> buf(static_cast<size_t>(totalInitClusters * CLUSTER_SIZE), 0);

    // Cluster 0: QCOW2 v3 header
    uint8_t* h = buf.data();
    std::memcpy(h + 0, "QFI\xfb", 4);            // Magic
    putBe32(h + 4, 3);                          // Version 3
    putBe64(h + 8, 0);                          // Backing file offset
    putBe32(h + 16, 0);                         // Backing file size
    putBe32(h + 20, CLUSTER_BITS);              // Cluster bits (16 -> 64 KiB)
    putBe64(h + 24, alignedSize);               // Virtual disk size
    putBe32(h + 32, 0);                         // Crypt method (none)
    putBe32(h + 36, static_cast<uint32_t>(l1Count)); // L1 size (entries)
    putBe64(h + 40, l1TableOffset);             // L1 table offset
    putBe64(h + 48, refTableOffset);            // Refcount table offset
    putBe32(h + 56, 1);                         // Refcount table clusters
    putBe32(h + 60, 0);                         // Number of snapshots
    putBe64(h + 64, 0);                         // Snapshots offset
    putBe64(h + 72, 0);                         // Incompatible features
    putBe64(h + 80, 0);                         // Compatible features
    putBe64(h + 88, 0);                         // Autoclear features
    putBe32(h + 96, 4);                         // Refcount order (4 => 16-bit refcounts)
    putBe32(h + 100, 104);                      // Header length (v3)

    // Cluster 1: Refcount table entry 0 -> Cluster 2
    putBe64(buf.data() + refTableOffset, refBlockOffset);

    // Cluster 2: Refcount block marking initial metadata clusters as refcount = 1
    for (uint64_t c = 0; c < totalInitClusters; ++c) {
        putBe16(buf.data() + refBlockOffset + c * 2, 1);
    }

    // Cluster 3+: L1 table left zeroed (all data clusters unallocated/sparse)

    std::ofstream out(path, std::ios::binary | std::ios::trunc);
    if (!out.is_open()) {
        err = "Failed to open QCOW2 file for writing: " + path;
        return false;
    }
    out.write(reinterpret_cast<const char*>(buf.data()), static_cast<std::streamsize>(buf.size()));
    if (!out.good()) {
        err = "Failed writing QCOW2 metadata clusters";
        return false;
    }
    return true;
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

bool createDiskImage(const std::string& path,
                     const std::string& format,
                     uint64_t sizeBytes,
                     bool preallocate,
                     std::string& outError) {
    if (sizeBytes < 1024 * 1024) {
        outError = "Virtual disk size must be at least 1 MiB";
        return false;
    }
    std::string f = toLower(format);
    if (f == "raw" || f == "img") return createRaw(path, sizeBytes, preallocate, outError);
    if (f == "vhd") return createVhdFixed(path, sizeBytes, outError);
    if (f == "qcow2") return createQcow2V3(path, sizeBytes, outError);
    outError = "Unsupported disk format: " + format + " (expected raw, vhd, or qcow2)";
    return false;
}

DiskInfo inspectDiskImage(const std::string& path) {
    DiskInfo info;
    struct stat st{};
    if (::stat(path.c_str(), &st) != 0) {
        info.format = "UNKNOWN";
        info.error = "Unable to stat file: " + path;
        return info;
    }
    info.fileSize = static_cast<uint64_t>(st.st_size);
    if (info.fileSize < 512) {
        info.format = "UNKNOWN";
        info.error = "File smaller than 512 bytes";
        return info;
    }

    std::ifstream in(path, std::ios::binary);
    if (!in.is_open()) {
        info.format = "UNKNOWN";
        info.error = "Unable to open disk image";
        return info;
    }

    std::array<uint8_t, 512> head{};
    in.read(reinterpret_cast<char*>(head.data()), 512);

    // Check QCOW2
    if (std::memcmp(head.data(), "QFI\xfb", 4) == 0) {
        info.valid = true;
        info.format = "QCOW2";
        info.version = getBe32(head.data() + 4);
        uint32_t cbits = getBe32(head.data() + 20);
        if (cbits >= 9 && cbits <= 21) info.clusterSize = 1u << cbits;
        info.virtualSize = getBe64(head.data() + 24);
        return info;
    }

    // Check VHDX
    if (std::memcmp(head.data(), "vhdxfile", 8) == 0) {
        info.valid = true;
        info.format = "VHDX";
        info.virtualSize = info.fileSize;
        return info;
    }

    // Check VHD header (dynamic) or footer (fixed)
    if (std::memcmp(head.data(), "conectix", 8) == 0) {
        info.valid = true;
        uint32_t type = getBe32(head.data() + 60);
        info.format = (type == 3) ? "VHD_DYNAMIC" : "VHD_FIXED";
        info.virtualSize = getBe64(head.data() + 48);
        return info;
    }

    if (info.fileSize >= 512) {
        std::array<uint8_t, 512> tail{};
        in.seekg(static_cast<std::streamoff>(info.fileSize - 512));
        in.read(reinterpret_cast<char*>(tail.data()), 512);
        if (std::memcmp(tail.data(), "conectix", 8) == 0) {
            info.valid = true;
            uint32_t type = getBe32(tail.data() + 60);
            info.format = (type == 3) ? "VHD_DYNAMIC" : "VHD_FIXED";
            info.virtualSize = getBe64(tail.data() + 48);
            return info;
        }
    }

    // Fallback: RAW image
    info.valid = true;
    info.format = "RAW";
    info.virtualSize = info.fileSize;
    return info;
}

bool resizeRawDiskImage(const std::string& path, uint64_t newSizeBytes, std::string& outError) {
    DiskInfo info = inspectDiskImage(path);
    if (!info.valid || info.format != "RAW") {
        outError = "Only RAW images can be resized directly without qemu-img. Detected format: " + info.format;
        return false;
    }
    if (newSizeBytes <= info.fileSize) {
        outError = "New size must be larger than current size (shrinking risks filesystem corruption)";
        return false;
    }
    int fd = ::open(path.c_str(), O_RDWR);
    if (fd < 0) {
        outError = "Failed to open RAW image for resizing";
        return false;
    }
    if (::ftruncate(fd, static_cast<off_t>(newSizeBytes)) != 0) {
        ::close(fd);
        outError = "ftruncate failed during resize";
        return false;
    }
    ::close(fd);
    return true;
}

std::string diskInfoToJson(const DiskInfo& info) {
    std::ostringstream os;
    os << "{"
       << "\"valid\":" << (info.valid ? "true" : "false") << ","
       << "\"format\":\"" << jsonEscape(info.format) << "\","
       << "\"virtualSize\":" << info.virtualSize << ","
       << "\"fileSize\":" << info.fileSize << ","
       << "\"clusterSize\":" << info.clusterSize << ","
       << "\"version\":" << info.version << ","
       << "\"error\":\"" << jsonEscape(info.error) << "\""
       << "}";
    return os.str();
}

} // namespace pocketpc
