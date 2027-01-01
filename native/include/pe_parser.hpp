#pragma once
#include <cstdint>
#include <string>
#include <vector>

namespace pocketpc {

struct PeInfo {
    bool valid = false;
    bool isDosOnly = false;
    bool isWin16Ne = false;
    bool isPe32Plus = false;
    bool isDll = false;
    bool isDotNet = false;
    uint16_t machine = 0;
    uint16_t subsystem = 0;
    uint16_t numberOfSections = 0;
    uint32_t entryPointRva = 0;
    uint64_t imageBase = 0;
    uint64_t fileSize = 0;
    std::string architecture;       // "ARM64", "ARM64EC", "x64", "x86", "ARM32", "DOS-16", "Win16-NE", "Unknown"
    std::string subsystemName;      // "GUI", "Console", "EFI", "Native", "Unknown"
    std::string recommendedEngine;  // "MODE_A_NATIVE", "MODE_A_PRISM_X64", "MODE_A_PRISM_X86", "MODE_B_QEMU", "UNSUPPORTED"
    std::string notes;
    std::string error;
    std::vector<std::string> importedDlls;
    std::vector<std::string> sectionNames;
};

PeInfo analyzePeFile(const std::string& path);
PeInfo analyzePeBytes(const uint8_t* data, size_t size, uint64_t totalFileSize = 0);
std::string peInfoToJson(const PeInfo& info);

} // namespace pocketpc
