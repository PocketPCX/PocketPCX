#pragma once
#include <cstdint>
#include <string>

namespace pocketpc {

struct GpuProbeResult {
    bool vulkanAvailable = false;
    bool hardwareAccelerated = false;
    bool isSoftwareRenderer = false;
    uint32_t vulkanApiMajor = 0;
    uint32_t vulkanApiMinor = 0;
    uint32_t vulkanApiPatch = 0;
    uint32_t vendorId = 0;
    uint32_t deviceId = 0;
    std::string deviceName;
    std::string deviceType; // "INTEGRATED_GPU", "DISCRETE_GPU", "CPU", "VIRTUAL_GPU", "OTHER", "UNKNOWN"
    std::string activeBackend; // "VULKAN_HW", "VULKAN_SW", "GLES_FALLBACK", "SOFTWARE_ONLY"
    std::string notes;
};

GpuProbeResult probeGpuCapabilities();
std::string gpuProbeToJson(const GpuProbeResult& r);

} // namespace pocketpc
