# PocketPCX v4.0 → v5.0 Complete Pre-Upgrade Audit Report

**Date**: December 31, 2026  
**Project**: `/home/antigravity/PocketPCX` (`com.pocketpcx.desktop`, v4.0.0 / `versionCode=4`)  
**ABI**: `arm64-v8a` | **minSdk**: 26 | **targetSdk**: 35

## 1. Existing Component Inventory (30 Java classes, 7 native `.so`, 19 guest Windows binaries)

### Native Libraries (`app/src/main/jniLibs/arm64-v8a/`) — Total 9.6 MB
| Binary | Size | Status | Role |
| --- | --- | --- | --- |
| `libpocketnt.so` | 5.0 MB | Present (static AArch64 ELF) | Mode A user-mode NT kernel (GPL-3.0) |
| `libpocketpcx_core.so` | 1.4 MB | Present (shared AArch64 ELF) | C++20 JNI core (SHA-256, PE, ISO/WIM/ESD, VHD/QCOW2/RAW, `/proc`, Vulkan probe) |
| `libpntgpu.so` | 940 KB | Present (PIE AArch64 ELF) | Vulkan 1.3 Direct3D 11 daemon (`--probe` supported) |
| `libpntsetup.so` | 817 KB | Present (static AArch64 ELF) | ISO9660/UDF/WIM/ESD extractor |
| `libpntgl.so` | 670 KB | Present (PIE AArch64 ELF) | OpenGL ES 3.x daemon |
| `libpntvk.so` | 557 KB | Present (PIE AArch64 ELF) | Vulkan ICD daemon |
| `libpntsound.so` | 329 KB | Present (PIE AArch64 ELF) | AAudio playback/recording daemon |
| `libqemu-system-*.so` | — | **MISSING** | Mode B QEMU executable not bundled in v4.0 |

### Windows Guest Assets (`app/src/main/assets/`) — Total 7.4 MB
- `pntshell.exe` (ARM64) + 18 DLLs: `pntd3d`, `pntgl`, `pntaudio`, `pntsxs`, `pntui`, `pntvk` (each for ARM64, x64, x86).

## 2. Bugs, Risks & Gaps Found in v4.0

| # | Severity | File / Area | Finding | v5.0 Fix |
| --- | --- | --- | --- | --- |
| 1 | **HIGH** | `storage/DiskManagerActivity.java` | Line 125: `f.delete()` deletes a user's virtual disk **immediately without confirmation**! | Explicit AlertDialog confirmation + disk backup/restore + SAF import/export + HDD/SSD metadata + integrity check |
| 2 | **HIGH** | `storage/FileExplorerActivity.java` | Line 141: `deleteRecursive(f)` deletes files/folders **without confirmation**! | Explicit confirmation dialog + SAF export + Android-to-PC/PC-to-Android flow |
| 3 | **HIGH** | `setup/SetupWizardActivity.java` & `FileExplorerActivity.java` | SAF imports ignore `OpenableColumns.DISPLAY_NAME`, renaming files to `imported_<timestamp>.iso` (losing real filename/extension & breaking `.esd`/`.wim` detection!) | Add `SafUtils.resolveDisplayName()` with path-traversal sanitization |
| 4 | **HIGH** | `qemu/` & `security/SandboxPaths.java` | `hasQemuBinary()` checks `qemu_engine/` only by `exists() && canExecute()` without validating ELF architecture, SHA-256, or running `--version`. Also **no Engine Manager** exists for Install/Update/Repair/Verify/Remove or offline Engine Pack import. | Add `EnginePackManager` + `EngineManagerActivity` with real AArch64 ELF magic check, SHA-256 verification, `--version` probe, firmware import, repair, and removal |
| 5 | **MEDIUM** | `ui/DiagnosticsActivity.java` | Read-only screen — missing **Run Diagnostics**, **Export Diagnostic Report**, **Copy Error Details**, Audio status, and Network status. | Upgrade with real Run/Export/Copy buttons (strips private paths/user data), full Audio/Network/QEMU/Mode A report |
| 6 | **MEDIUM** | `setup/OsDownloadHubActivity.java` | Android 13+ (`API 33+`) requires runtime `POST_NOTIFICATIONS` permission for foreground download notifications; v4.0 never requested it. | Check & request `POST_NOTIFICATIONS` cleanly with clear rationale before downloading |
| 7 | **MEDIUM** | `core/UiKit.java` | Hardcoded Dark theme only; no Light theme support. | Add persistent **Dark / Light theme** switcher in `UiKit` + `SettingsActivity` |
| 8 | **MEDIUM** | `storage/` & `setup/` | No dedicated **ISO Manager** (browse, rename, delete w/ confirm, architecture detection, recent ISO history, integrity check, storage check). | Create dedicated `IsoManagerActivity` + persistent recent-ISO history |
| 9 | **MEDIUM** | `ui/HomeActivity.java` | Dashboard doesn't cleanly expose the 8 primary v5.0 modules (`Mode A`, `Mode B`, `ISO Manager`, `Virtual Disk Manager`, `Engine Manager`, `Performance Settings`, `File Manager`, `Help & Support`). | Reorganize into the crisp 8-card v5.0 dashboard while keeping the hero CTA, custom branding, background download banner, and `@PocketPCX` Telegram link |
| 10 | **MEDIUM** | `ui/SettingsActivity.java` / `updates/` | No dedicated **Update Manager** screen showing current version (`v5.0.0`), manual update check/guidance, integrity policy, and release notes. | Create `UpdateManagerActivity` (honest local/manual update verification; never silently touches user disks) |
| 11 | **LOW** | `app/src/main/java/.../ui/SplashActivity.java` & `UiKit.java` | Uses deprecated API 35 `setStatusBarColor`/`setNavigationBarColor`, `getRealMetrics`, `TRIM_MEMORY_RUNNING_LOW`. | Safe backward-compatible wrappers (API 26–35) — keep clean compilation |

## 3. Mode B QEMU Binary Evaluation (Honest Engineering Decision)
- Verified `packages.termux.dev` hosts real GPL-2.0 `qemu-system-x86-64-headless` (`1:11.1.4`, ~25 MB installed), `qemu-system-aarch64-headless` (`1:11.1.4`, ~30 MB installed), and `qemu-utils` (`qemu-img`).
- **Why we do NOT naively unpack Termux `.deb` binaries directly into the APK**: Termux binaries hardcode `/data/data/com.termux/files/usr/lib` (`DT_RUNPATH`) and dynamically link ~25 shared libraries (`glib`, `pixman`, `libslirp`, `gnutls`, `dtc`, etc.). Dropping them directly into `com.pocketpcx.desktop` without relocating paths/libs would crash immediately at `execve`!
- **Proper v5.0 Solution**:
  1. Ship a **real Engine Manager + Offline Engine Pack Importer** (`EnginePackManager.java` + `EngineManagerActivity.java`) supporting `.tar.gz`/`.zip`/raw ELF import of a properly packaged ARM64 QEMU Engine Pack + EDK2/SeaBIOS firmware (`OVMF_CODE.fd`, `QEMU_EFI.fd`).
  2. Validate every imported binary with **real AArch64 ELF header check (`\x7fELF`, `e_machine=0xB7`), SHA-256 checksum, and `qemu-system-* --version` execution check**!
  3. Never bundle fake/placeholder QEMU binaries or pretend QEMU booted without passing verification.
