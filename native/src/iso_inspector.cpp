#include "iso_inspector.hpp"
#include <algorithm>
#include <array>
#include <cstring>
#include <fstream>
#include <sstream>

namespace pocketpc {

namespace {
uint16_t u16le(const uint8_t* p) { return uint16_t(p[0]) | (uint16_t(p[1]) << 8); }
uint32_t u32le(const uint8_t* p) {
    return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}

std::string trimAscii(const uint8_t* p, size_t n) {
    std::string s(reinterpret_cast<const char*>(p), n);
    while (!s.empty() && (s.back() == ' ' || s.back() == '\0')) s.pop_back();
    size_t start = 0;
    while (start < s.size() && s[start] == ' ') ++start;
    return s.substr(start);
}

std::string jsonEscape(const std::string& s) {
    std::string out;
    for (unsigned char c : s) {
        if (c == '"') out += "\\\"";
        else if (c == '\\') out += "\\\\";
        else if (c == '\n') out += "\\n";
        else if (c == '\r') out += "\\r";
        else if (c == '\t') out += "\\t";
        else if (c >= 0x20) out += static_cast<char>(c);
    }
    return out;
}
} // namespace

ImageInfo inspectOsImage(const std::string& path) {
    ImageInfo info;
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in.is_open()) {
        info.error = "Unable to open image file: " + path;
        info.format = "Unknown";
        info.recommendedMode = "UNSUPPORTED";
        return info;
    }

    std::streamsize sz = in.tellg();
    if (sz < 208) {
        info.error = "File too small to be a valid ISO, WIM, or ESD image";
        info.format = "Unknown";
        info.recommendedMode = "UNSUPPORTED";
        return info;
    }
    info.fileSize = static_cast<uint64_t>(sz);

    // 1. Check Microsoft WIM / ESD magic ("MSWIM\0\0\0") at offset 0.
    std::array<uint8_t, 208> hdr{};
    in.seekg(0);
    in.read(reinterpret_cast<char*>(hdr.data()), static_cast<std::streamsize>(hdr.size()));
    if (std::memcmp(hdr.data(), "MSWIM\0\0\0", 8) == 0) {
        uint32_t cbSize = u32le(hdr.data() + 8);
        uint32_t flags = u32le(hdr.data() + 16);
        uint32_t imgCount = u32le(hdr.data() + 44);
        info.valid = (cbSize >= 208);
        info.isWim = true;
        info.wimImageCount = imgCount;

        // Compression flags per WIM spec:
        // FLAG_HEADER_COMPRESSION (0x2), FLAG_HEADER_COMPRESS_XPRESS (0x20000),
        // FLAG_HEADER_COMPRESS_LZX (0x40000), FLAG_HEADER_COMPRESS_LZMS (0x80000)
        if (flags & 0x00080000u) {
            info.wimCompression = 3;
            info.compressionName = "LZMS (Solid/ESD)";
            info.isEsd = true;
            info.format = "ESD";
        } else if (flags & 0x00040000u) {
            info.wimCompression = 2;
            info.compressionName = "LZX (WIM)";
            info.format = "WIM";
        } else if (flags & 0x00020000u) {
            info.wimCompression = 1;
            info.compressionName = "XPRESS (WIM)";
            info.format = "WIM";
        } else {
            info.wimCompression = 0;
            info.compressionName = "Uncompressed";
            info.format = "WIM";
        }

        info.recommendedMode = "MODE_A_SETUP";
        info.notes = "Valid Microsoft " + info.format + " image (" + info.compressionName +
                     ", " + std::to_string(imgCount) + " edition index(es)). "
                     "Ready for Mode A (libpntsetup.so) extraction — requires ARM64 Windows 11 image for Mode A native execution.";
        return info;
    }

    // 2. Scan ISO9660 volume descriptors starting at sector 16 (offset 32768).
    constexpr uint64_t SECTOR = 2048;
    if (info.fileSize >= 17 * SECTOR) {
        std::array<uint8_t, SECTOR> sec{};
        for (int i = 0; i < 32; ++i) {
            uint64_t off = uint64_t(16 + i) * SECTOR;
            if (off + SECTOR > info.fileSize) break;
            in.seekg(static_cast<std::streamoff>(off));
            in.read(reinterpret_cast<char*>(sec.data()), static_cast<std::streamsize>(SECTOR));
            if (in.gcount() != static_cast<std::streamsize>(SECTOR)) break;

            if (std::memcmp(sec.data() + 1, "CD001", 5) == 0) {
                uint8_t type = sec[0];
                if (type == 1 && !info.isIso9660) {
                    info.isIso9660 = true;
                    info.systemId = trimAscii(sec.data() + 8, 32);
                    info.volumeId = trimAscii(sec.data() + 40, 32);
                    info.logicalBlockSize = u16le(sec.data() + 128);
                } else if (type == 0) {
                    std::string bootSys = trimAscii(sec.data() + 7, 32);
                    if (bootSys.find("EL TORITO") != std::string::npos) {
                        info.isElToritoBootable = true;
                    }
                } else if (type == 255) {
                    // Volume Descriptor Set Terminator; keep checking next sector briefly for UDF BEA01
                    break;
                }
            }
        }

        // Check for UDF Volume Recognition Sequence (BEA01 / NSR02 / NSR03)
        for (int i = 0; i < 16; ++i) {
            uint64_t off = uint64_t(16 + i) * SECTOR;
            if (off + SECTOR > info.fileSize) break;
            in.seekg(static_cast<std::streamoff>(off));
            in.read(reinterpret_cast<char*>(sec.data()), static_cast<std::streamsize>(SECTOR));
            if (in.gcount() != static_cast<std::streamsize>(SECTOR)) break;
            if (std::memcmp(sec.data() + 1, "BEA01", 5) == 0 ||
                std::memcmp(sec.data() + 1, "NSR02", 5) == 0 ||
                std::memcmp(sec.data() + 1, "NSR03", 5) == 0) {
                info.isUdf = true;
                break;
            }
        }
    }

    if (info.isIso9660 || info.isUdf) {
        info.valid = true;
        info.format = (info.isIso9660 && info.isUdf) ? "ISO9660+UDF" : (info.isUdf ? "UDF" : "ISO9660");
        if (info.isElToritoBootable) {
            info.recommendedMode = "MODE_A_OR_B";
            info.notes = "Valid bootable " + info.format + " disc image (El Torito boot catalog detected). "
                         "Compatible with Mode B (QEMU boot) and, if it contains Windows 11 ARM64 sources/install.{wim,esd}, Mode A setup.";
        } else {
            info.recommendedMode = "MODE_A_SETUP";
            info.notes = "Valid " + info.format + " data image (no El Torito boot record detected). "
                         "Mount as virtual drive E: or inspect for sources/install.{wim,esd}.";
        }
        return info;
    }

    info.format = "Unknown";
    info.recommendedMode = "UNSUPPORTED";
    info.error = "Unrecognized OS image format (expected ISO9660, UDF, WIM, or ESD).";
    return info;
}

std::string imageInfoToJson(const ImageInfo& info) {
    std::ostringstream os;
    os << "{"
       << "\"valid\":" << (info.valid ? "true" : "false") << ","
       << "\"isIso9660\":" << (info.isIso9660 ? "true" : "false") << ","
       << "\"isUdf\":" << (info.isUdf ? "true" : "false") << ","
       << "\"isElToritoBootable\":" << (info.isElToritoBootable ? "true" : "false") << ","
       << "\"isWim\":" << (info.isWim ? "true" : "false") << ","
       << "\"isEsd\":" << (info.isEsd ? "true" : "false") << ","
       << "\"fileSize\":" << info.fileSize << ","
       << "\"logicalBlockSize\":" << info.logicalBlockSize << ","
       << "\"wimImageCount\":" << info.wimImageCount << ","
       << "\"wimCompression\":" << info.wimCompression << ","
       << "\"format\":\"" << jsonEscape(info.format) << "\","
       << "\"volumeId\":\"" << jsonEscape(info.volumeId) << "\","
       << "\"systemId\":\"" << jsonEscape(info.systemId) << "\","
       << "\"compressionName\":\"" << jsonEscape(info.compressionName) << "\","
       << "\"recommendedMode\":\"" << jsonEscape(info.recommendedMode) << "\","
       << "\"notes\":\"" << jsonEscape(info.notes) << "\","
       << "\"error\":\"" << jsonEscape(info.error) << "\""
       << "}";
    return os.str();
}

} // namespace pocketpc
