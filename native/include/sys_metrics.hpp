#pragma once
#include <cstdint>
#include <string>

namespace pocketpc {

struct SystemMetrics {
    int cpuCores = 0;
    double cpuUsagePercent = -1.0; // -1 if first sample / unreadable
    uint64_t totalRamBytes = 0;
    uint64_t availRamBytes = 0;
    uint64_t usedRamBytes = 0;
    uint64_t swapTotalBytes = 0;
    uint64_t swapFreeBytes = 0;
    uint64_t storageTotalBytes = 0;
    uint64_t storageFreeBytes = 0;
    double thermalCelsius = -1.0; // -1 if inaccessible without root
    std::string thermalSource;
    std::string cpuModel;
    bool valid = false;
};

SystemMetrics readSystemMetrics(const std::string& storagePath);
std::string systemMetricsToJson(const SystemMetrics& m);

} // namespace pocketpc
