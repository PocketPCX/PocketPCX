#pragma once
#include <cstdint>
#include <string>

namespace pocketpc {

struct DiskInfo {
    bool valid = false;
    std::string format;       // "RAW", "VHD_FIXED", "VHD_DYNAMIC", "QCOW2", "VHDX", "UNKNOWN"
    uint64_t virtualSize = 0; // Logical disk capacity in bytes
    uint64_t fileSize = 0;    // Actual on-disk file size in bytes
    uint32_t clusterSize = 0;
    uint32_t version = 0;
    std::string error;
};

// Creates a real, spec-compliant virtual disk image.
// format: "raw", "vhd", "qcow2"
// sizeBytes: logical capacity (rounded up to 512-byte sector / 64 KiB cluster boundary)
// preallocate: if true on RAW, writes zero blocks (subject to safety guard on host callers).
bool createDiskImage(const std::string& path,
                     const std::string& format,
                     uint64_t sizeBytes,
                     bool preallocate,
                     std::string& outError);

DiskInfo inspectDiskImage(const std::string& path);
bool resizeRawDiskImage(const std::string& path, uint64_t newSizeBytes, std::string& outError);
std::string diskInfoToJson(const DiskInfo& info);

} // namespace pocketpc
