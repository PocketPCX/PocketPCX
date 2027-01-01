# PocketPCX (`com.pocketpcx.desktop`) — Test & Verification Report

Build Host: Linux x86_64 (4 cores, 15 GiB RAM) • Android SDK 35 / Build-Tools 35.0.0 • NDK 27.2.12479018 • CMake 3.22.1 • Zig 0.17.0 • OpenJDK 21

Status legend:
- **PASS** = Actually built, executed, and verified in this environment.
- **PARTIAL** = Implemented and compiles cleanly; runtime completion requires an external asset/binary or further integration work.
- **FAIL** = Known broken.
- **NOT TESTED** = No physical ARM64 Android device connected to this build VM.

## Host-Verified Build & Automated Tests

| Component / Test | Status | Evidence |
| --- | --- | --- |
| Reference architecture analysis (`everettjf/PocketNT` commit `f63ca8e`) | **PASS** | `docs/ARCHITECTURE_ANALYSIS.md` (`base (1).apk` itself was absent on disk; matched exact 4 libs, 16+ guest assets, 19 Java classes against upstream source) |
| C++20 `libpocketpcx_core` host unit tests (18 assertions) | **PASS** | SHA-256 FIPS 180-4 vectors, PE32/PE32+/ARM64/x64/x86/DOS-16 + DLL import table parsing, ISO9660+El Torito+ESD/WIM inspection, RAW/VHD Fixed/QCOW2 v3 creation+inspection+resize, `/proc` metrics, Vulkan probe — `ALL 18 NATIVE CORE CHECKS PASSED!` |
| C++20 `libpocketpcx_core.so` Android ARM64 NDK build | **PASS** | `ELF 64-bit LSB shared object, ARM aarch64` (1.4 MB stripped) |
| Mode A `libpocketnt.so` (user-mode NT kernel) | **PASS** | `ELF 64-bit LSB executable, ARM aarch64, statically linked` (5.0 MB stripped) |
| Mode A `libpntgpu.so` (Vulkan 1.3 D3D11 daemon) | **PASS** | `ELF 64-bit LSB pie executable, ARM aarch64` (940 KB stripped) |
| Mode A `libpntsetup.so` (ISO/WIM/ESD unpacker) | **PASS** | `ELF 64-bit LSB executable, ARM aarch64, statically linked` (817 KB stripped) |
| Mode A `libpntsound.so` (AAudio daemon) | **PASS** | `ELF 64-bit LSB pie executable, ARM aarch64` (329 KB stripped) |
| Mode A `libpntvk.so` & `libpntgl.so` | **PASS** | `ELF 64-bit LSB pie executable, ARM aarch64` (557 KB / 670 KB stripped) |
| Windows guest binaries (`pntshell.exe` + 18 `pnt*.dll` ARM64/x64/x86) | **PASS** | Cross-compiled with Zig 0.17.0; `file` confirmed valid PE32+ Aarch64, PE32+ x86-64, PE32 Intel 80386 |
| Android resource link (`aapt2`) & Java compilation (`javac --release 17`) | **PASS** | 0 errors (3 backward-compatible deprecation warnings) |
| `PocketPCX-debug-arm64.apk` (6.7 MB) | **PASS** | `apksigner verify`: Scheme v2=true, v3=true • SHA-256: `a6730d7832105925336f24ac7d0197a8aaee59cf464ce5732f663f588e9137d1` |
| `PocketPCX-release-arm64.apk` (6.7 MB) | **PASS** | `apksigner verify`: Scheme v2=true, v3=true • SHA-256: `019512c7df5465f721208079829ab4872abf19738a6a1795e13a7f22a35636fb` (signed with debug keystore; replace via `POCKETPCX_KEYSTORE` for Play/production distribution) |

## Feature / Runtime Matrix (Honest Status)

| Feature | Status | Notes |
| --- | --- | --- |
| Splash, Home Hub, Compatibility Check, Settings, Help/Licenses | **PARTIAL** | Implemented & compiled into APK; physical Android launch **NOT TESTED** |
| Mode A Windows execution (`libpocketnt.so` + `pntshell.exe` + `pnt*.dll`) | **PARTIAL** | Real native binaries compiled & packaged; `DesktopHostActivity` deploys guest assets & invokes kernel, **requires user-supplied Windows 11 ARM64 media & Android phone**; shared-memory Android display surface bridge from `libpocketnt.so` should be expanded for interactive touch inside `DesktopHostActivity` (upstream `app/` uses `PanelView`/`Session`) |
| Mode B QEMU (`QemuLauncher`, `QmpClient`, `VncClient`) | **PARTIAL** | Real subprocess launcher, real JSON QMP client, and real RFB 3.8 framebuffer client implemented & compiled; **QEMU ARM64 binary itself is NOT bundled** (see `scripts/build_qemu_android.sh`) |
| Virtual Disk Manager (RAW, VHD Fixed, QCOW2 v3) | **PASS** (core) / **NOT TESTED** (on-device UI) | Native creation, header inspection, and RAW resize passed host unit tests |
| ISO/ESD/WIM Verifier & SHA-256 | **PASS** (core) / **NOT TESTED** (on-device UI) | Native inspection passed host unit tests |
| PE32/PE32+/ARM64/x64/x86/DOS Analyzer & DLL imports | **PASS** (core) / **NOT TESTED** (on-device UI) | Native parser passed host unit tests |
| PC File Explorer (C:/D:/SAF/ZIP) | **PARTIAL** | Implemented & compiled with Zip-Slip protection; on-device SAF test **NOT TESTED** |
| Multi-Tab HTTPS WebView Browser | **PARTIAL** | Implemented & compiled; on-device TLS/rendering **NOT TESTED** |
| Task Manager (`/proc/stat`, `/proc/meminfo`, `statvfs`, thermal) | **PASS** (core) / **NOT TESTED** (on-device UI) | Native metrics verified on Linux host |
| External HDMI/USB-C Display & USB Optical Discovery | **PARTIAL** | Uses real Android `DisplayManager`/`Presentation` & `UsbManager`; hardware **NOT TESTED** |
| APK installation, first launch, Windows setup, EXE launch, mouse, keyboard, audio, persistence, shutdown/restart | **NOT TESTED** | Requires a real ARM64 Android 10+ phone (no device attached to this VM) |

## Known Remaining Gaps Before Production Release
1. **Mode A interactive framebuffer window**: `DesktopHostActivity` launches `libpocketnt.so` and streams stdout/stderr logs cleanly; integrating PocketNT's full shared-memory display & touch IPC (`PanelView` / `Session` from `engine/pocketnt/`) will render the live Explorer/Taskbar window directly inside the activity.
2. **Mode B QEMU binary pack**: Cross-compile `qemu-system-x86_64` / `qemu-system-aarch64` via `scripts/build_qemu_android.sh` (GLib/Pixman/Meson) or import a verified ARM64 QEMU Engine Pack.
3. **Production signing key**: Supply your own release keystore (`POCKETPCX_KEYSTORE`, `POCKETPCX_KS_PASS`) instead of the debug keystore.
4. **On-device testing**: Run `tests/integration/ON_DEVICE_CHECKLIST.md` on a real ARM64 Android 10+ device with legally licensed Windows 11 ARM64 media.
