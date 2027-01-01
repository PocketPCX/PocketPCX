#include "disk_image.hpp"
#include "gpu_probe.hpp"
#include "iso_inspector.hpp"
#include "pe_parser.hpp"
#include "sha256.hpp"
#include "sys_metrics.hpp"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <unistd.h>
#include <vector>

using namespace pocketpc;

static int g_pass = 0;
#define CHECK(cond, msg) do { if (!(cond)) { std::fprintf(stderr, "FAIL: %s\n", msg); return 1; } ++g_pass; } while (0)

static void putU16(std::vector<uint8_t>& b, size_t o, uint16_t v) { b[o] = v & 0xff; b[o+1] = (v >> 8) & 0xff; }
static void putU32(std::vector<uint8_t>& b, size_t o, uint32_t v) {
    b[o] = v & 0xff; b[o+1] = (v >> 8) & 0xff; b[o+2] = (v >> 16) & 0xff; b[o+3] = (v >> 24) & 0xff;
}

static std::vector<uint8_t> makeMinimalPe(uint16_t machine, bool pe32plus, const char* dllName = nullptr) {
    std::vector<uint8_t> b(1024, 0);
    b[0] = 'M'; b[1] = 'Z';
    putU32(b, 0x3c, 0x80);
    b[0x80] = 'P'; b[0x81] = 'E'; b[0x82] = 0; b[0x83] = 0;
    size_t coff = 0x84;
    putU16(b, coff, machine);
    putU16(b, coff + 2, 1); // 1 section
    uint16_t optSize = pe32plus ? 240 : 224;
    putU16(b, coff + 16, optSize);
    putU16(b, coff + 18, 0x0102); // executable image

    size_t opt = coff + 20;
    putU16(b, opt, pe32plus ? 0x20b : 0x10b);
    putU32(b, opt + 16, 0x1000); // entry point
    putU16(b, opt + 68, 2);      // GUI subsystem
    size_t dirBase = pe32plus ? (opt + 112) : (opt + 96);
    putU32(b, dirBase - 4, 16);  // 16 data directories
    if (dllName) {
        putU32(b, dirBase + 8, 0x1000); // import dir RVA
        putU32(b, dirBase + 12, 40);
    }

    size_t sec = opt + optSize;
    std::memcpy(&b[sec], ".rdata\0\0", 8);
    putU32(b, sec + 8, 0x200);
    putU32(b, sec + 12, 0x1000); // VA
    putU32(b, sec + 16, 0x200);  // raw size
    putU32(b, sec + 20, 0x200);  // raw ptr

    if (dllName) {
        // Import descriptor at file offset 0x200 (RVA 0x1000)
        putU32(b, 0x200 + 12, 0x1040); // Name RVA -> offset 0x240
        putU32(b, 0x200 + 16, 0x1060);
        std::memcpy(&b[0x240], dllName, std::strlen(dllName));
    }
    return b;
}

int main() {
    // 1. SHA-256 FIPS 180-4 vectors
    CHECK(Sha256::hashBytes(nullptr, 0) == "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", "SHA-256 empty");
    const char* abc = "abc";
    CHECK(Sha256::hashBytes(reinterpret_cast<const uint8_t*>(abc), 3) == "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "SHA-256 abc");

    // 2. PE analyzer (ARM64, x64, x86, import DLL, DOS-16)
    auto armPe = makeMinimalPe(0xaa64, true, "KERNEL32.dll");
    auto ai = analyzePeBytes(armPe.data(), armPe.size());
    CHECK(ai.valid && ai.architecture == "ARM64" && ai.recommendedEngine == "MODE_A_NATIVE", "PE ARM64");
    CHECK(ai.importedDlls.size() == 1 && ai.importedDlls[0] == "KERNEL32.dll", "PE import DLL parse");

    auto x64Pe = makeMinimalPe(0x8664, true, "USER32.dll");
    auto xi = analyzePeBytes(x64Pe.data(), x64Pe.size());
    CHECK(xi.valid && xi.architecture == "x64" && xi.recommendedEngine == "MODE_A_PRISM_X64", "PE x64");

    auto x86Pe = makeMinimalPe(0x014c, false, "NTDLL.dll");
    auto i32 = analyzePeBytes(x86Pe.data(), x86Pe.size());
    CHECK(i32.valid && i32.architecture == "x86" && i32.recommendedEngine == "MODE_A_PRISM_X86", "PE x86");

    std::vector<uint8_t> dos(128, 0);
    dos[0] = 'M'; dos[1] = 'Z';
    auto di = analyzePeBytes(dos.data(), dos.size());
    CHECK(di.isDosOnly && di.architecture == "DOS-16" && di.recommendedEngine == "MODE_B_QEMU", "DOS-16 MZ");

    // 3. ISO9660 + El Torito + WIM/ESD inspection
    std::string tmpIso = "/tmp/ppcx_test.iso";
    {
        std::vector<uint8_t> iso(20 * 2048, 0);
        // Sector 16: PVD
        uint8_t* pvd = iso.data() + 16 * 2048;
        pvd[0] = 1;
        std::memcpy(pvd + 1, "CD001", 5);
        std::memcpy(pvd + 8, "WINDOWS_TEST", 12);
        std::memcpy(pvd + 40, "POCKETPCX_VOL", 13);
        pvd[128] = 0x00; pvd[129] = 0x08; // 2048
        // Sector 17: El Torito boot record
        uint8_t* br = iso.data() + 17 * 2048;
        br[0] = 0;
        std::memcpy(br + 1, "CD001", 5);
        std::memcpy(br + 7, "EL TORITO SPECIFICATION", 23);
        // Sector 18: Terminator
        uint8_t* tm = iso.data() + 18 * 2048;
        tm[0] = 255;
        std::memcpy(tm + 1, "CD001", 5);
        std::ofstream o(tmpIso, std::ios::binary);
        o.write(reinterpret_cast<const char*>(iso.data()), static_cast<std::streamsize>(iso.size()));
    }
    auto isoInfo = inspectOsImage(tmpIso);
    CHECK(isoInfo.valid && isoInfo.isIso9660 && isoInfo.isElToritoBootable && isoInfo.volumeId == "POCKETPCX_VOL", "ISO9660 El Torito");
    ::unlink(tmpIso.c_str());

    std::string tmpEsd = "/tmp/ppcx_test.esd";
    {
        std::vector<uint8_t> esd(256, 0);
        std::memcpy(esd.data(), "MSWIM\0\0\0", 8);
        putU32(esd, 8, 208);
        putU32(esd, 16, 0x00080002u); // LZMS + compressed
        putU32(esd, 44, 2);           // 2 images
        std::ofstream o(tmpEsd, std::ios::binary);
        o.write(reinterpret_cast<const char*>(esd.data()), static_cast<std::streamsize>(esd.size()));
    }
    auto esdInfo = inspectOsImage(tmpEsd);
    CHECK(esdInfo.valid && esdInfo.isWim && esdInfo.isEsd && esdInfo.wimImageCount == 2, "ESD/WIM LZMS");
    ::unlink(tmpEsd.c_str());

    // 4. Virtual disk creation & inspection (RAW, VHD Fixed, QCOW2 v3)
    std::string err;
    std::string tmpRaw = "/tmp/ppcx_test.raw";
    CHECK(createDiskImage(tmpRaw, "raw", 16ull * 1024 * 1024, false, err), "Create RAW sparse");
    auto rInfo = inspectDiskImage(tmpRaw);
    CHECK(rInfo.valid && rInfo.format == "RAW" && rInfo.virtualSize == 16ull * 1024 * 1024, "Inspect RAW");
    CHECK(resizeRawDiskImage(tmpRaw, 32ull * 1024 * 1024, err), "Resize RAW");
    rInfo = inspectDiskImage(tmpRaw);
    CHECK(rInfo.virtualSize == 32ull * 1024 * 1024, "Verify resized RAW");
    ::unlink(tmpRaw.c_str());

    std::string tmpVhd = "/tmp/ppcx_test.vhd";
    CHECK(createDiskImage(tmpVhd, "vhd", 16ull * 1024 * 1024, false, err), "Create VHD fixed");
    auto vInfo = inspectDiskImage(tmpVhd);
    CHECK(vInfo.valid && vInfo.format == "VHD_FIXED" && vInfo.virtualSize == 16ull * 1024 * 1024, "Inspect VHD fixed");
    ::unlink(tmpVhd.c_str());

    std::string tmpQcow = "/tmp/ppcx_test.qcow2";
    CHECK(createDiskImage(tmpQcow, "qcow2", 1024ull * 1024 * 1024, false, err), "Create QCOW2 v3 1GiB");
    auto qInfo = inspectDiskImage(tmpQcow);
    CHECK(qInfo.valid && qInfo.format == "QCOW2" && qInfo.version == 3 && qInfo.clusterSize == 65536 && qInfo.virtualSize == 1024ull * 1024 * 1024, "Inspect QCOW2 v3");
    ::unlink(tmpQcow.c_str());

    // 5. System metrics & GPU probe
    auto m = readSystemMetrics("/");
    CHECK(m.valid && m.cpuCores >= 1 && m.totalRamBytes > 0 && m.storageTotalBytes > 0, "Real /proc system metrics");
    auto g = probeGpuCapabilities();
    std::printf("[info] GPU probe: backend=%s dev=%s\n", g.activeBackend.c_str(), g.deviceName.c_str());
    std::printf("[info] System metrics: %s\n", systemMetricsToJson(m).c_str());
    std::printf("ALL %d NATIVE CORE CHECKS PASSED!\n", g_pass);
    return 0;
}
