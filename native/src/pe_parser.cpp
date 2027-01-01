#include "pe_parser.hpp"
#include <algorithm>
#include <cstring>
#include <fstream>
#include <sstream>

namespace pocketpc {

namespace {
uint16_t u16(const uint8_t* p) {
    return uint16_t(p[0]) | (uint16_t(p[1]) << 8);
}
uint32_t u32(const uint8_t* p) {
    return uint32_t(p[0]) | (uint32_t(p[1]) << 8) | (uint32_t(p[2]) << 16) | (uint32_t(p[3]) << 24);
}
uint64_t u64(const uint8_t* p) {
    return uint64_t(u32(p)) | (uint64_t(u32(p + 4)) << 32);
}

struct Section {
    std::string name;
    uint32_t virtualSize;
    uint32_t virtualAddress;
    uint32_t rawSize;
    uint32_t rawPointer;
};

bool rvaToOffset(const std::vector<Section>& secs, uint32_t rva, size_t fileLen, size_t& outOff) {
    for (const auto& s : secs) {
        uint32_t span = std::max(s.virtualSize, s.rawSize);
        if (rva >= s.virtualAddress && rva < s.virtualAddress + span) {
            uint64_t off = uint64_t(s.rawPointer) + (rva - s.virtualAddress);
            if (off < fileLen) {
                outOff = static_cast<size_t>(off);
                return true;
            }
        }
    }
    return false;
}

std::string jsonEscape(const std::string& s) {
    std::string out;
    out.reserve(s.size() + 8);
    for (unsigned char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out += static_cast<char>(c);
                }
        }
    }
    return out;
}

const char* machineName(uint16_t m) {
    switch (m) {
        case 0x014c: return "x86";
        case 0x8664: return "x64";
        case 0xaa64: return "ARM64";
        case 0xa641: return "ARM64EC";
        case 0x01c0:
        case 0x01c4: return "ARM32";
        default: return "Unknown";
    }
}

const char* subsystemLabel(uint16_t s) {
    switch (s) {
        case 1: return "Native";
        case 2: return "Windows GUI";
        case 3: return "Windows Console";
        case 10: return "EFI Application";
        case 11: return "EFI Boot Driver";
        case 12: return "EFI Runtime Driver";
        case 16: return "Windows Boot App";
        default: return "Other/Unknown";
    }
}
} // namespace

PeInfo analyzePeBytes(const uint8_t* data, size_t size, uint64_t totalFileSize) {
    PeInfo info;
    info.fileSize = totalFileSize ? totalFileSize : size;
    if (size < 64) {
        info.error = "File too small to be a DOS/PE executable";
        info.recommendedEngine = "UNSUPPORTED";
        return info;
    }
    if (data[0] != 'M' || data[1] != 'Z') {
        info.error = "Missing MZ executable signature";
        info.recommendedEngine = "UNSUPPORTED";
        return info;
    }

    uint32_t e_lfanew = u32(data + 0x3c);
    if (e_lfanew == 0 || uint64_t(e_lfanew) + 4 > size) {
        info.isDosOnly = true;
        info.architecture = "DOS-16";
        info.subsystemName = "MS-DOS 16-bit";
        info.recommendedEngine = "MODE_B_QEMU";
        info.notes = "Pure 16-bit MS-DOS MZ binary. Not supported by 64-bit Windows/Prism; run in Mode B (QEMU + FreeDOS) or DOSBox.";
        return info;
    }

    if (data[e_lfanew] == 'N' && data[e_lfanew + 1] == 'E') {
        info.isWin16Ne = true;
        info.architecture = "Win16-NE";
        info.subsystemName = "Windows 16-bit (NE)";
        info.recommendedEngine = "MODE_B_QEMU";
        info.notes = "16-bit Windows NE executable. Requires a 32-bit Windows or DOSBox/Mode B guest.";
        return info;
    }

    if (data[e_lfanew] != 'P' || data[e_lfanew + 1] != 'E' || data[e_lfanew + 2] != 0 || data[e_lfanew + 3] != 0) {
        info.isDosOnly = true;
        info.architecture = "DOS-16";
        info.subsystemName = "MS-DOS / Unknown Header";
        info.recommendedEngine = "MODE_B_QEMU";
        info.notes = "No valid PE\\0\\0 header found after MZ stub.";
        return info;
    }

    if (uint64_t(e_lfanew) + 24 > size) {
        info.error = "Truncated COFF file header";
        info.recommendedEngine = "UNSUPPORTED";
        return info;
    }

    const uint8_t* coff = data + e_lfanew + 4;
    info.machine = u16(coff);
    info.numberOfSections = u16(coff + 2);
    uint16_t sizeOfOptional = u16(coff + 16);
    uint16_t characteristics = u16(coff + 18);
    info.isDll = (characteristics & 0x2000) != 0;
    info.architecture = machineName(info.machine);

    const uint8_t* opt = coff + 20;
    if (uint64_t(e_lfanew) + 24 + sizeOfOptional > size || sizeOfOptional < 2) {
        info.error = "Truncated PE optional header";
        info.recommendedEngine = "UNSUPPORTED";
        return info;
    }

    uint16_t optMagic = u16(opt);
    uint32_t importRva = 0, importSize = 0;
    uint32_t clrRva = 0, clrSize = 0;

    if (optMagic == 0x20b && sizeOfOptional >= 112) {
        info.isPe32Plus = true;
        info.entryPointRva = u32(opt + 16);
        info.imageBase = u64(opt + 24);
        info.subsystem = u16(opt + 68);
        uint32_t numDirs = u32(opt + 108);
        const uint8_t* dirs = opt + 112;
        if (numDirs > 1 && sizeOfOptional >= 112 + 2 * 8) {
            importRva = u32(dirs + 8);
            importSize = u32(dirs + 12);
        }
        if (numDirs > 14 && sizeOfOptional >= 112 + 15 * 8) {
            clrRva = u32(dirs + 14 * 8);
            clrSize = u32(dirs + 14 * 8 + 4);
        }
    } else if (optMagic == 0x10b && sizeOfOptional >= 96) {
        info.isPe32Plus = false;
        info.entryPointRva = u32(opt + 16);
        info.imageBase = u32(opt + 28);
        info.subsystem = u16(opt + 68);
        uint32_t numDirs = u32(opt + 92);
        const uint8_t* dirs = opt + 96;
        if (numDirs > 1 && sizeOfOptional >= 96 + 2 * 8) {
            importRva = u32(dirs + 8);
            importSize = u32(dirs + 12);
        }
        if (numDirs > 14 && sizeOfOptional >= 96 + 15 * 8) {
            clrRva = u32(dirs + 14 * 8);
            clrSize = u32(dirs + 14 * 8 + 4);
        }
    } else {
        info.error = "Unsupported PE optional header magic";
        info.recommendedEngine = "UNSUPPORTED";
        return info;
    }

    info.isDotNet = (clrRva != 0 && clrSize != 0);
    info.subsystemName = subsystemLabel(info.subsystem);

    // Parse section headers
    std::vector<Section> secs;
    size_t secTableOff = static_cast<size_t>(e_lfanew) + 24 + sizeOfOptional;
    uint16_t maxSecs = std::min<uint16_t>(info.numberOfSections, 96);
    for (uint16_t i = 0; i < maxSecs; ++i) {
        size_t off = secTableOff + size_t(i) * 40;
        if (off + 40 > size) break;
        const uint8_t* sp = data + off;
        char nameBuf[9] = {};
        std::memcpy(nameBuf, sp, 8);
        Section s{
            std::string(nameBuf),
            u32(sp + 8),
            u32(sp + 12),
            u32(sp + 16),
            u32(sp + 20)
        };
        info.sectionNames.push_back(s.name);
        secs.push_back(s);
    }

    // Parse imported DLL names (best effort, bounded)
    if (importRva != 0 && importSize >= 20) {
        size_t impOff = 0;
        if (rvaToOffset(secs, importRva, size, impOff)) {
            for (int i = 0; i < 128 && impOff + 20 <= size; ++i, impOff += 20) {
                uint32_t nameRva = u32(data + impOff + 12);
                uint32_t firstThunk = u32(data + impOff + 16);
                if (nameRva == 0 && firstThunk == 0) break;
                size_t nameOff = 0;
                if (rvaToOffset(secs, nameRva, size, nameOff)) {
                    size_t end = nameOff;
                    while (end < size && end - nameOff < 256 && data[end] != 0) ++end;
                    if (end > nameOff) {
                        info.importedDlls.emplace_back(reinterpret_cast<const char*>(data + nameOff), end - nameOff);
                    }
                }
            }
        }
    }

    info.valid = true;
    switch (info.machine) {
        case 0xaa64:
        case 0xa641:
            info.recommendedEngine = "MODE_A_NATIVE";
            info.notes = info.isDotNet
                ? "ARM64 .NET PE binary — runs natively in Mode A (requires .NET runtime installed in Windows rootfs)."
                : "ARM64 native PE binary — executes directly on ARM64 CPU in PocketPCX Mode A with zero instruction translation.";
            break;
        case 0x8664:
            info.recommendedEngine = "MODE_A_PRISM_X64";
            info.notes = "x64 (AMD64) PE32+ binary — runs in Mode A via Microsoft Prism (xtajit64.dll) inside your Windows 11 ARM64 image, or in Mode B (QEMU x86_64).";
            break;
        case 0x014c:
            info.recommendedEngine = "MODE_A_PRISM_X86";
            info.notes = "32-bit x86 PE32 binary — runs in Mode A via Microsoft WoW64 + Prism (xtajit.dll) inside your Windows 11 ARM64 image, or in Mode B (QEMU).";
            break;
        default:
            info.recommendedEngine = "UNSUPPORTED";
            info.notes = "Unsupported COFF machine architecture for Android ARM64 execution.";
            break;
    }

    if (info.isDll) {
        info.notes += " (Dynamic-link library — cannot execute standalone; must be loaded by a host EXE or rundll32.exe.)";
    }
    return info;
}

PeInfo analyzePeFile(const std::string& path) {
    PeInfo info;
    std::ifstream in(path, std::ios::binary | std::ios::ate);
    if (!in.is_open()) {
        info.error = "Unable to open file: " + path;
        info.recommendedEngine = "UNSUPPORTED";
        return info;
    }
    std::streamsize sz = in.tellg();
    if (sz <= 0) {
        info.error = "File is empty";
        info.recommendedEngine = "UNSUPPORTED";
        return info;
    }
    // Cap header/import scan read at 16 MiB so huge installers stay instant and safe on RAM.
    size_t readLen = static_cast<size_t>(std::min<int64_t>(sz, 16 * 1024 * 1024));
    std::vector<uint8_t> buf(readLen);
    in.seekg(0);
    in.read(reinterpret_cast<char*>(buf.data()), static_cast<std::streamsize>(readLen));
    return analyzePeBytes(buf.data(), static_cast<size_t>(in.gcount()), static_cast<uint64_t>(sz));
}

std::string peInfoToJson(const PeInfo& info) {
    std::ostringstream os;
    os << "{";
    os << "\"valid\":" << (info.valid ? "true" : "false") << ",";
    os << "\"isDosOnly\":" << (info.isDosOnly ? "true" : "false") << ",";
    os << "\"isWin16Ne\":" << (info.isWin16Ne ? "true" : "false") << ",";
    os << "\"isPe32Plus\":" << (info.isPe32Plus ? "true" : "false") << ",";
    os << "\"isDll\":" << (info.isDll ? "true" : "false") << ",";
    os << "\"isDotNet\":" << (info.isDotNet ? "true" : "false") << ",";
    os << "\"machine\":" << info.machine << ",";
    os << "\"subsystem\":" << info.subsystem << ",";
    os << "\"numberOfSections\":" << info.numberOfSections << ",";
    os << "\"entryPointRva\":" << info.entryPointRva << ",";
    os << "\"imageBase\":" << info.imageBase << ",";
    os << "\"fileSize\":" << info.fileSize << ",";
    os << "\"architecture\":\"" << jsonEscape(info.architecture) << "\",";
    os << "\"subsystemName\":\"" << jsonEscape(info.subsystemName) << "\",";
    os << "\"recommendedEngine\":\"" << jsonEscape(info.recommendedEngine) << "\",";
    os << "\"notes\":\"" << jsonEscape(info.notes) << "\",";
    os << "\"error\":\"" << jsonEscape(info.error) << "\",";
    os << "\"sections\":[";
    for (size_t i = 0; i < info.sectionNames.size(); ++i) {
        if (i) os << ",";
        os << "\"" << jsonEscape(info.sectionNames[i]) << "\"";
    }
    os << "],\"importedDlls\":[";
    for (size_t i = 0; i < info.importedDlls.size(); ++i) {
        if (i) os << ",";
        os << "\"" << jsonEscape(info.importedDlls[i]) << "\"";
    }
    os << "]}";
    return os.str();
}

} // namespace pocketpc
