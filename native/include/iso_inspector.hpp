#pragma once
#include <cstdint>
#include <string>

namespace pocketpc {

struct ImageInfo {
    bool valid = false;
    bool isIso9660 = false;
    bool isUdf = false;
    bool isElToritoBootable = false;
    bool isWim = false;
    bool isEsd = false;
    uint64_t fileSize = 0;
    uint32_t logicalBlockSize = 0;
    uint32_t wimImageCount = 0;
    uint32_t wimCompression = 0; // 0=none, 1=XPRESS, 2=LZX, 3=LZMS
    std::string format;          // "ISO9660", "ISO9660+UDF", "WIM", "ESD", "Unknown"
    std::string volumeId;
    std::string systemId;
    std::string compressionName;
    std::string recommendedMode; // "MODE_A_OR_B", "MODE_A_SETUP", "MODE_B_QEMU", "UNSUPPORTED"
    std::string notes;
    std::string error;
};

ImageInfo inspectOsImage(const std::string& path);
std::string imageInfoToJson(const ImageInfo& info);

} // namespace pocketpc
