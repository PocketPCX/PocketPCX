# PocketPCX v5.0.1 — Final Production Audit, Release & Testing Report

**Date**: December 31, 2026 | **Package**: `com.pocketpcx.desktop` | **Version**: `5.0.1` (`versionCode=6`) | **ABI**: `arm64-v8a` | **minSdk**: `26` | **targetSdk**: `35`

## Verified Deliverables

| Artifact | Size | Verification | SHA-256 |
| --- | --- | --- | --- |
| `build-apk/PocketPCX-v5.0.1-debug-arm64.apk` | 7.6 MB (`7,957,309 B`) | `zipalign` OK, `apksigner` v2=true, v3=true, `application-label:'PocketPCX'`, 7 `.so` libs, 19 `assets/pnt*` | `611656a6c91a32efbb4b60875b90a44fd446fab559458cff79a6c9f414c5b87d` |
| `build-apk/PocketPCX-v5.0.1-release-arm64.apk` | 7.6 MB (`7,957,309 B`) | `zipalign` OK, `apksigner` v2=true, v3=true, `application-label:'PocketPCX'`, 7 `.so` libs, 19 `assets/pnt*` | `5c3c8c79f8e27ec069429e0e3ff7edeb4519c076ae472b72c8538c3d1c0dd45a` |
| `build-apk/PocketPCX-QEMU-EnginePack-arm64-v9.2.0.zip` | 17 MB (`16,975,368 B`) | `unzip -t` OK, 8/8 files, AArch64 Bionic PIE ELF + `readelf -d` + firmware check | `367af1a90461748fdaee92a464e8cd6ddf211c99ad44cde2b7c17b838cf6a51f` |
| `build-apk/SHA256SUMS-v5.0.1.txt` | — | Checksum manifest for all v5.0.1 release files | — |

> **Signing note**: No user-provided production keystore (`POCKETPCX_KEYSTORE` / `env:POCKETPCX_KS_PASS`) was configured, so both APKs were signed with the local debug keystore (`CN=PocketPC X Debug`). `scripts/build_apk.sh` enforces `env:POCKETPCX_KS_PASS` and refuses empty passwords when `POCKETPCX_KEYSTORE` is set; zero production secrets are hardcoded. For production release signing, follow [RELEASE_SIGNING.md](RELEASE_SIGNING.md).
>
> **Upgrade note**: Install v5.0.1 **over** the existing app (do not uninstall) so downloaded Windows images, installed apps, and settings remain intact.

## What Changed in v5.0.1

### 1. Mode B — QEMU ARM64 `virt` Hardware & Boot Fixes
- [`QemuLauncher.java`](../app/src/main/java/com/pocketpcx/desktop/qemu/QemuLauncher.java):
  - Replaced broken legacy IDE / `-vga std` flags on ARM64 `-machine virt,accel=tcg` with proper ARM64 virtual hardware: `-device ramfb`, `-device qemu-xhci,id=xhci`, `-device usb-kbd`, `-device usb-tablet`, `-device virtio-scsi-pci,id=scsi0`, `scsi-hd` / `scsi-cd` with auto `qcow2`/`raw` format detection, and forced `QEMU_EFI.fd` when `isArm` is true.
  - Added `-rtc base=localtime` and `-audiodev none,id=snd0` (safe on Android without ALSA/PulseAudio).
  - Kept `x86_64` (`q35,accel=tcg`) with explicit `format=qcow2|raw,if=ide,index=0,media=disk`.
  - Loopback-only control/display sockets (`-vnc 127.0.0.1:1`, `-qmp tcp:127.0.0.1:4444,server,nowait`).
  - `launch()` cleanly rejects `.esd` / `.wim` files with an `IllegalStateException` directing users to PocketPCX Mode A or a bootable `.iso`.
- [`SetupWizardActivity.java`](../app/src/main/java/com/pocketpcx/desktop/setup/SetupWizardActivity.java):
  - Only calls `attachSilently()` and shows the Mode B button for actual `.iso` images (`ok && isIso`). `.esd` / `.wim` files clearly explain they install via Mode A only; invalid images report `"Unsupported or corrupted image"`.

### 2. Production Security Hardening
- [`EnginePackManager.java`](../app/src/main/java/com/pocketpcx/desktop/engine/EnginePackManager.java):
  - Replaced world-executable `setExecutable(true, false)` with owner-only `setExecutable(true, true)` + `setReadable(true, true)` / `setWritable(true, true)`.
  - Added `isAllowedPackFile()` allowlist (`qemu-system-aarch64`, `qemu-system-x86_64`, `qemu-img`, `*.fd`, `*.bin`, `*.so*`, `readme*`, `license*`) so arbitrary scripts/APKs inside imported ZIPs are never extracted.
  - Added zip-bomb caps (`MAX_PACK_ENTRIES=128`, `MAX_PACK_ENTRY_BYTES=128 MiB`, `MAX_PACK_TOTAL_BYTES=512 MiB`), rejects `../` and leading `/`, normalizes backslashes, verifies canonical paths, extracts to `.tmp`, verifies `isAarch64Elf()` on `qemu-*` and `*.so*` **before** atomic rename and owner-only `+x`.
  - `probeVersion()` and `repairDirectoriesAndPerms()` verify `isAarch64Elf()` before executing or applying `+x`.
- [`EngineManagerActivity.java`](../app/src/main/java/com/pocketpcx/desktop/engine/EngineManagerActivity.java):
  - Sanitizes SAF `rawName` (strips path separators / `..`), checks `isAllowedPackFile()` and `isAarch64Elf()` on `.tmp` before atomic rename and owner-only `+x` on single binary imports.
- [`FileExplorerActivity.java`](../app/src/main/java/com/pocketpcx/desktop/storage/FileExplorerActivity.java):
  - Added `sanitizeName()` rejecting `/`, `\`, `\0`, `.`, `..` in `createFolderDialog()` and `renameDialog()`.
  - Added zip-bomb caps (`MAX_ENTRIES=4096`, `MAX_TOTAL_BYTES=2 GiB`) and backslash normalization in `extractZip()`.

### 3. Test Suite Cleanup & New QEMU Engine Pack Verification
- Added [`scripts/test_qemu_pack.sh`](../scripts/test_qemu_pack.sh): verifies Engine Pack CRC/SHA-256, 8/8 inventory, Zip-Slip & size caps, AArch64 Bionic PIE ELF headers (`/system/bin/linker64`), strict `DT_NEEDED` system library checks (no Termux/glibc/RPATH), firmware sizes, and runs host JVM tests directly against the real `EnginePackManager.java` and `QemuLauncher.java`.
- Fixed non-daemon `ExecutorService` shutdown in [`tests/unit/DownloadManagerTests.java`](../tests/unit/DownloadManagerTests.java) so `scripts/test_downloader.sh` exits immediately with code `0`.

## Automated Host Test Summary (Re-run on v5.0.1)

| Test Suite | Command | Result |
| --- | --- | --- |
| Native C++20 core | `bash scripts/test_native.sh` | **18 / 18 PASS** |
| Host JVM unit tests (ELF, PE, Zip-Slip, RAM clamp, loopback QMP) | `bash scripts/test_java.sh` | **25 / 25 PASS** |
| Multi-threaded downloader + live Microsoft CDN probe | `bash scripts/test_downloader.sh` | **22 / 22 PASS** |
| QEMU Engine Pack + `EnginePackManager` + `QemuLauncher` | `bash scripts/test_qemu_pack.sh` | **35 / 35 PASS**, **4 `NOT TESTED`** (on-device) |
| ARM64 Debug + Release APK build & verification | `bash scripts/build_apk.sh` | **PASS** (0 errors, 5 pre-existing deprecation warnings, `zipalign` OK, v2=true, v3=true) |

## Mode B Genuine Android ARM64 QEMU 9.2.0 Engine Pack Details

Built from official upstream sources via [`scripts/build_qemu_android.sh`](../scripts/build_qemu_android.sh) using **Android NDK r27.2.12479018 (`aarch64-linux-android29-clang`)** with static companion libraries (`libffi 3.4.6`, `pcre2 10.44`, `glib 2.80.5`, `pixman 0.43.4` NEON, `libslirp 4.8.0`) and bundled internal `libfdt`.

- One Bionic patch applied cleanly and persisted in `build_qemu_android.sh`: `#ifdef __ANDROID__` guard in `backends/hostmem-shm.c` (Android lacks POSIX `shm_open`/`shm_unlink`; uses `memfd`/`file`).

| File | Uncompressed Size | Target Dir | Verified ELF / `DT_NEEDED` |
| --- | --- | --- | --- |
| `qemu-system-aarch64` | 34,997,616 B | `qemu_engine/` | `ARM aarch64` PIE, `/system/bin/linker64`, `libz.so libm.so libdl.so libc.so` |
| `qemu-system-x86_64` | 29,417,528 B | `qemu_engine/` | `ARM aarch64` PIE, `/system/bin/linker64`, `libz.so libm.so libdl.so libc.so` |
| `qemu-img` | 2,774,152 B | `qemu_engine/` | `ARM aarch64` PIE, `/system/bin/linker64`, `libz.so libm.so libc.so` |
| `QEMU_EFI.fd` | 67,108,864 B | `firmware/` | EDK2 AAVMF UEFI (BSD-2-Clause-Patent) |
| `OVMF_CODE.fd` | 3,653,632 B | `firmware/` | EDK2 OVMF UEFI (BSD-2-Clause-Patent) |
| `bios.bin` | 262,144 B | `firmware/` | SeaBIOS (LGPL-3.0) |
| `vgabios-stdvga.bin` | 39,424 B | `firmware/` | StdVGA ROM (LGPL-3.0) |
| `README-ENGINE-PACK.txt` | 467 B | `qemu_engine/` | Provenance & license notices |

- Total uncompressed size: `138,253,827` B (well within `512 MiB` Engine Pack cap).
- Zero Termux paths, zero glibc dependencies, zero `RPATH`/`RUNPATH`.

## Packaged APK Verification (`aapt2` / `apksigner` / `zipalign`)

- **Package**: `com.pocketpcx.desktop`
- **Version**: `versionCode='6'`, `versionName='5.0.1'`
- **SDK**: `minSdkVersion='26'`, `targetSdkVersion='35'`, `compileSdkVersion='35'`
- **ABI**: `arm64-v8a` (7 `.so` libraries: `libpntgl.so`, `libpntgpu.so`, `libpntsetup.so`, `libpntsound.so`, `libpntvk.so`, `libpocketnt.so`, `libpocketpcx_core.so`)
- **Windows guest assets**: 19 `assets/pnt*` files
- **Build warnings**: 5 pre-existing non-fatal `javac` deprecation warnings (`getRealMetrics`, `TRIM_MEMORY_RUNNING_LOW`, `setStatusBarColor`, `setNavigationBarColor`, `SHOW_FORCED`).

## Download Manager Verification Summary (Preserved from v5.0.0)

- **Live Microsoft CDN probe** (`dl.delivery.mp.microsoft.com`, Windows 11 26H2 ARM64 en-US ESD):
  - `HTTP 206 Partial Content` + `Content-Range`, exact length `6,439,436,127 B`, `ETag="0kCPPlqcObJ3SznJtrSyuoaeF0M="`.
- **Alpine Linux CDN** (`dl-cdn.alpinelinux.org`, `alpine-virt-3.21.0-aarch64.iso`): `HTTP 200` / `206`, `78,817,280 B`.
- **Adaptive 4–8 parallel Range connections**, automatic single-stream fallback, persistent `.part.meta` resume, exponential backoff retries, SHA-256 verification before atomic rename, corrupt file quarantine as `.corrupt`.

## Complete Honest Feature Status Matrix (`PASS` vs `NOT TESTED`)

> No Android device is attached to this Linux `x86_64` glibc build VM (`adb devices -l` is empty). No untested on-device feature is marked `PASS`.

| Feature | Status | Evidence / Notes |
| --- | --- | --- |
| Mode A Windows 11 ARM64 desktop boot | **PASS** (prior user screenshot) | Booted edge-to-edge with taskbar & clock |
| Taskbar rounded-corner margin (`edgeMarginPx`) | **PASS** (prior user screenshot) | Start icon cleanly shifted away from rounded corner |
| Google Chrome ARM64 install & live search (`WindowsAppsCatalog`) | **PASS** (prior user screenshot) | Live Google Search results rendered on device |
| `Connect to TV` Wi-Fi thin-client video & connection | **PASS** (prior user report) | Smooth live connection & MJPEG stream on Smart TV |
| Host builds, `zipalign`, `apksigner` v2/v3, 4 automated test suites | **PASS** | 18/18 native, 25/25 JVM, 22/22 downloader, 35/35 QEMU pack |
| `qemu-system-aarch64` / `qemu-system-x86_64` / `qemu-img --version` execution | **`NOT TESTED`** | Host is `x86_64` glibc (cannot execute Android ARM64 Bionic ELF) |
| Mode B Windows ARM64 ISO boot via QEMU | **`NOT TESTED`** | Requires physical ARM64 Android device + user-supplied licensed ISO |
| On-device Engine Pack import & `EngineManagerActivity` runtime probe | **`NOT TESTED`** | Host JVM import test passed; Android SELinux W^X / `execve()` requires physical device |
| Android 10+ W^X note (`targetSdk 35`) | **Known limitation** | Strict SELinux may block `execve()` from `getFilesDir()`; `SandboxPaths.resolveQemuBinary()` checks `nativeLibraryDir` first if bundled as `libqemu-system-*.so` |
| Mode A TV audio streaming (`POCKETPCX_SOUND_TAP` + Web Audio API) | **`NOT TESTED`** | Built into `libpntsound.so` & `TvStreamServer.java`; needs on-device + Smart TV test |
| Mode A auto soft keyboard (`setCaret()` + `IDC_IBEAM` + `⌨` pill) | **`NOT TESTED`** | Implemented in `PocketNtPanelView.java` + `DesktopHostActivity.java`; needs device test |
| Mode A `WinPE` / `Windows Setup` filter & `explorer.exe` check | **`NOT TESTED`** | Implemented in `PntSetupRunner.java` + `DesktopHostActivity.java`; needs device test |
| Other 4 Windows apps (VLC, Notepad++, 7-Zip, Everything) | **`NOT TESTED`** | Vendor URLs verified `HTTP 200`; install/run on device not yet verified |
| Windows Built-in Apps launcher & Sound diagnostics dialog | **`NOT TESTED`** | Needs device test |
| Pre-flight storage guard, unified OS hero cards, 4 GB RAM auto-scale (50%) | **`NOT TESTED`** | Needs device test (especially Android 10/11 / 4 GB RAM phones) |
| v5.0.1 security hardening on-device (`EngineManager`, `FileExplorer`, `SetupWizard`) | **`NOT TESTED`** | Engine Pack Zip-Slip / fake-ELF / allowlist / owner-only `+x` verified on host JVM |
| Idle log-tail throttling (`400 ms` → `2500 ms`) | **`NOT TESTED`** | Needs device test |
| Production release keystore signing | **`NOT TESTED`** | No production keystore supplied; signed with local debug keystore |
