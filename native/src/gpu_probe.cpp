#include "gpu_probe.hpp"
#include <algorithm>
#include <cctype>
#include <cstring>
#include <dlfcn.h>
#include <sstream>
#include <vector>

namespace pocketpc {

namespace {
// Minimal Vulkan ABI structs/constants so we can dynamically probe libvulkan.so with zero link-time lock-in.
using VkResult = int32_t;
using VkInstance = void*;
using VkPhysicalDevice = void*;
using VkFlags = uint32_t;
using PFN_vkGetInstanceProcAddr = void* (*)(VkInstance, const char*);

constexpr VkResult VK_SUCCESS = 0;
constexpr int VK_STRUCTURE_TYPE_APPLICATION_INFO = 0;
constexpr int VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO = 1;

struct VkApplicationInfo {
    int sType;
    const void* pNext;
    const char* pApplicationName;
    uint32_t applicationVersion;
    const char* pEngineName;
    uint32_t engineVersion;
    uint32_t apiVersion;
};

struct VkInstanceCreateInfo {
    int sType;
    const void* pNext;
    VkFlags flags;
    const VkApplicationInfo* pApplicationInfo;
    uint32_t enabledLayerCount;
    const char* const* ppEnabledLayerNames;
    uint32_t enabledExtensionCount;
    const char* const* ppEnabledExtensionNames;
};

struct VkPhysicalDeviceLimits {
    uint8_t opaque[504];
};

struct VkPhysicalDeviceSparseProperties {
    uint32_t fields[5];
};

struct VkPhysicalDeviceProperties {
    uint32_t apiVersion;
    uint32_t driverVersion;
    uint32_t vendorID;
    uint32_t deviceID;
    uint32_t deviceType; // 0=OTHER,1=INTEGRATED,2=DISCRETE,3=VIRTUAL,4=CPU
    char deviceName[256];
    uint8_t pipelineCacheUUID[16];
    VkPhysicalDeviceLimits limits;
    VkPhysicalDeviceSparseProperties sparseProperties;
};

using PFN_vkCreateInstance = VkResult (*)(const VkInstanceCreateInfo*, const void*, VkInstance*);
using PFN_vkDestroyInstance = void (*)(VkInstance, const void*);
using PFN_vkEnumeratePhysicalDevices = VkResult (*)(VkInstance, uint32_t*, VkPhysicalDevice*);
using PFN_vkGetPhysicalDeviceProperties = void (*)(VkPhysicalDevice, VkPhysicalDeviceProperties*);

const char* vkDeviceTypeStr(uint32_t t) {
    switch (t) {
        case 1: return "INTEGRATED_GPU";
        case 2: return "DISCRETE_GPU";
        case 3: return "VIRTUAL_GPU";
        case 4: return "CPU";
        default: return "OTHER";
    }
}

std::string toLower(std::string s) {
    for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    return s;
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

GpuProbeResult probeGpuCapabilities() {
    GpuProbeResult r;
    r.deviceType = "UNKNOWN";
    r.activeBackend = "SOFTWARE_ONLY";

#ifdef __ANDROID__
    void* lib = ::dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
#else
    void* lib = ::dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
    if (!lib) lib = ::dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
#endif

    if (!lib) {
        r.notes = "Vulkan loader (libvulkan.so) not found on this device. Falling back to OpenGL ES / software rendering.";
        r.activeBackend = "GLES_FALLBACK";
        return r;
    }

    auto getProc = reinterpret_cast<PFN_vkGetInstanceProcAddr>(::dlsym(lib, "vkGetInstanceProcAddr"));
    if (!getProc) {
        ::dlclose(lib);
        r.notes = "vkGetInstanceProcAddr missing in libvulkan.so.";
        r.activeBackend = "GLES_FALLBACK";
        return r;
    }

    auto createInst = reinterpret_cast<PFN_vkCreateInstance>(getProc(nullptr, "vkCreateInstance"));
    if (!createInst) {
        ::dlclose(lib);
        r.notes = "vkCreateInstance unavailable.";
        r.activeBackend = "GLES_FALLBACK";
        return r;
    }

    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "PocketPCX Probe";
    app.applicationVersion = 1;
    app.pEngineName = "PocketPCX";
    app.engineVersion = 1;
    app.apiVersion = (1u << 22) | (1u << 12); // Vulkan 1.1 baseline query

    VkInstanceCreateInfo ci{};
    ci.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ci.pApplicationInfo = &app;

    VkInstance inst = nullptr;
    if (createInst(&ci, nullptr, &inst) != VK_SUCCESS || !inst) {
        ::dlclose(lib);
        r.notes = "vkCreateInstance failed. Vulkan unavailable; software rendering fallback will be used.";
        r.activeBackend = "SOFTWARE_ONLY";
        return r;
    }

    auto destroyInst = reinterpret_cast<PFN_vkDestroyInstance>(getProc(inst, "vkDestroyInstance"));
    auto enumDevs = reinterpret_cast<PFN_vkEnumeratePhysicalDevices>(getProc(inst, "vkEnumeratePhysicalDevices"));
    auto getProps = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(getProc(inst, "vkGetPhysicalDeviceProperties"));

    uint32_t count = 0;
    if (enumDevs && getProps && enumDevs(inst, &count, nullptr) == VK_SUCCESS && count > 0) {
        std::vector<VkPhysicalDevice> devs(count);
        if (enumDevs(inst, &count, devs.data()) == VK_SUCCESS && count > 0) {
            VkPhysicalDeviceProperties best{};
            bool picked = false;
            for (uint32_t i = 0; i < count; ++i) {
                VkPhysicalDeviceProperties props{};
                getProps(devs[i], &props);
                if (!picked || (best.deviceType == 4 && props.deviceType != 4) ||
                    (props.deviceType == 2 && best.deviceType != 2)) {
                    best = props;
                    picked = true;
                }
            }
            if (picked) {
                r.vulkanAvailable = true;
                r.vulkanApiMajor = (best.apiVersion >> 22) & 0x7f;
                r.vulkanApiMinor = (best.apiVersion >> 12) & 0x3ff;
                r.vulkanApiPatch = best.apiVersion & 0xfff;
                r.vendorId = best.vendorID;
                r.deviceId = best.deviceID;
                r.deviceName = best.deviceName;
                r.deviceType = vkDeviceTypeStr(best.deviceType);

                std::string low = toLower(r.deviceName);
                bool sw = (best.deviceType == 4) ||
                          low.find("swiftshader") != std::string::npos ||
                          low.find("llvmpipe") != std::string::npos ||
                          low.find("lavapipe") != std::string::npos;
                r.isSoftwareRenderer = sw;
                r.hardwareAccelerated = !sw;
                r.activeBackend = sw ? "VULKAN_SW" : "VULKAN_HW";
                if (sw) {
                    r.notes = "Vulkan initialized on a software renderer (" + r.deviceName + "). Hardware GPU acceleration is NOT active.";
                } else {
                    r.notes = "Hardware Vulkan GPU detected (" + r.deviceName + ", Vulkan " +
                              std::to_string(r.vulkanApiMajor) + "." + std::to_string(r.vulkanApiMinor) +
                              "). Mode A D3D11 acceleration requires Vulkan 1.3 (Android 13+) and passing libpntgpu.so --probe.";
                }
            }
        }
    } else {
        r.notes = "No Vulkan physical devices reported. Software fallback active.";
    }

    if (destroyInst) destroyInst(inst, nullptr);
    ::dlclose(lib);
    return r;
}

std::string gpuProbeToJson(const GpuProbeResult& r) {
    std::ostringstream os;
    os << "{"
       << "\"vulkanAvailable\":" << (r.vulkanAvailable ? "true" : "false") << ","
       << "\"hardwareAccelerated\":" << (r.hardwareAccelerated ? "true" : "false") << ","
       << "\"isSoftwareRenderer\":" << (r.isSoftwareRenderer ? "true" : "false") << ","
       << "\"vulkanApiVersion\":\"" << r.vulkanApiMajor << "." << r.vulkanApiMinor << "." << r.vulkanApiPatch << "\","
       << "\"vendorId\":" << r.vendorId << ","
       << "\"deviceId\":" << r.deviceId << ","
       << "\"deviceName\":\"" << jsonEscape(r.deviceName) << "\","
       << "\"deviceType\":\"" << jsonEscape(r.deviceType) << "\","
       << "\"activeBackend\":\"" << jsonEscape(r.activeBackend) << "\","
       << "\"notes\":\"" << jsonEscape(r.notes) << "\""
       << "}";
    return os.str();
}

} // namespace pocketpc
