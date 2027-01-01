# Milestone 1 — PocketNT APK Architecture Analysis (`base (1).apk` Reference)

> **Important Provenance Note**: The file `base (1).apk` was **not** present in the build workspace (`/home/antigravity` or `/home/antigravity/upload`). Therefore, this analysis verifies the **exact observed component inventory** against the real upstream open-source **PocketNT** repository (`everettjf/PocketNT`, GPL-3.0 + Additional Terms, commit `f63ca8e`), which produces the exact same native libraries, guest Windows binaries, and Android Java components listed in the specification. No proprietary binaries, private keys, or copyrighted Windows files are copied.

## 1. Observed Native Libraries (`lib/arm64-v8a/`)

| Library | Upstream Source | Build Target | Verified Architecture & Role |
| --- | --- | --- | --- |
| `libpocketnt.so` | `engine/pocketnt/kernel/src/*.cpp` + `nt/*.cpp` + `win32k/*.cpp` | Static ARM64 ELF (`-static -ffixed-x18 --image-base=0x1F00000000`) | Clean-room user-mode NT kernel. Runs as an executable invoked via `ProcessBuilder` from `nativeLibraryDir`. Traps ARM64 `svc #0` from Windows DLLs using Linux `seccomp` + `SIGSYS`. Resolves syscall numbers dynamically from `ntdll.dll`/`win32u.dll`. Hosts shared-memory `win32k`, registry journal, zygote spawner, sockets, ALPC/RPC, ISO9660, and USB optical bridge. |
| `libpntgpu.so` | `engine/pocketnt/driver/gpu/*.cpp` | Android ARM64 API 33 executable (`-static-libstdc++ -lvulkan -lnativewindow`) | Standalone Vulkan 1.3 Direct3D 11 translation daemon. Supports `--probe` mode (isolated crash-safe GPU test). Falls back to Microsoft WARP software renderer on Android < 13 or incompatible GPUs. |
| `libpntsetup.so` | `engine/pocketnt/setup/*.cpp` | Static ARM64 ELF | Native C++ Windows image unpacker supporting ISO9660, UDF, WIM, and ESD (LZMS, LZX, XPRESS, SHA-1). |
| `libpntsound.so` | `engine/pocketnt/driver/sound/*.cpp` | Android ARM64 executable (`-laaudio`) | Standalone AAudio playback and recording daemon serving Windows audio streams. |
| `libpntvk.so` *(0.5.x upstream)* | `engine/pocketnt/driver/vulkan/*.cpp` | Android ARM64 API 33 executable | Standalone Vulkan ICD forwarding daemon. |
| `libpntgl.so` *(0.5.x upstream)* | `engine/pocketnt/driver/gl/*.cpp` | Android ARM64 API 29 executable | Standalone OpenGL ES 3.x daemon for GL 3+ probing/acceleration. |

> **Critical Insight**: Despite `.so` filenames, these are **standalone executable ELF binaries** packaged under `lib/arm64-v8a/` with `android:extractNativeLibs="true"` so Android extracts them with `+x` execute permissions into `ApplicationInfo.nativeLibraryDir` (bypassing Android 10+ W^X restrictions on `filesDir`!). They are **NOT** loaded via `System.loadLibrary()`.

## 2. Observed Windows Guest Assets (`assets/`)

Cross-compiled with **Zig 0.17.0** (`-target {aarch64,x86_64,x86}-windows-gnu`) and deployed into the user's `C:\Windows\System32` / `C:\Windows\SysWOW64`:

| Guest Asset(s) | Architectures | Source | Role |
| --- | --- | --- | --- |
| `pntshell.exe` | ARM64 (and x64 variant) | `shell/*.cpp` | Custom Windows desktop shell: taskbar, Start menu, search, window switcher, notification area, tray, logon bootstrap. |
| `pntd3d{,32,64}.dll` | ARM64, x86, x64 | `driver/umd/*.cpp` | Direct3D 11 user-mode display driver forwarding to `libpntgpu.so`. |
| `pntgl{,32,64}.dll` | ARM64, x86, x64 | `driver/glicd/*.cpp` | OpenGL ICD loaded by `opengl32.dll`. |
| `pntaudio{,32,64}.dll` | ARM64, x86, x64 | `driver/audio/*.cpp` | Windows audio driver shim forwarding to `libpntsound.so`. |
| `pntsxs{,32,64}.dll` | ARM64, x86, x64 | `driver/sxs/cache.cpp` | Side-by-side (WinSxS) assembly cache for MSVC runtimes. |
| `pntui{,32,64}.dll` | ARM64, x86, x64 | `driver/ui/tracker.cpp` | UI scroll/window state tracker helper. |

## 3. Observed Android Component Mapping

| Observed Reference Class | PocketNT Role | PocketPCX Replacement (`com.pocketpcx.desktop`) |
| --- | --- | --- |
| `MainActivity` | Primary session & desktop host | `ui.HomeActivity` (My PC Hub) + `shell.DesktopHostActivity` (Live Desktop) |
| `PanelActivity` / `PanelView` | Detached program window | `shell.DesktopHostActivity` (multi-mode view surface) |
| `Session` | Spawns & manages `libpocketnt.so` + shared-mem display | `session.PocketNtSession` + `qemu.QemuLauncher` |
| `SessionService` | Foreground service + WakeLock + notification | `session.PcSessionService` |
| `WindowsImage` | Downloads/tracks official Win11 ARM64 image metadata | `setup.WindowsImageVerifier` (native ISO9660/UDF/WIM/ESD check + SHA-256) |
| `WindowsApps` / `Programs` | Catalog & 1-tap verified installer workflow | `programs.AppLibraryActivity` + `programs.ProgramCatalog` |
| `WindowsDocuments` / `WindowsFiles` | SAF DocumentsProvider + file bridge | `storage.FileExplorerActivity` + `storage.SafBridge` |
| `ExternalKeyboard` / `SoftKeys` / `ScreenKeys` | Hardware + on-screen QWERTY/Fn/game key bars | `input.SoftKeyboardPanel` + `input.ExternalHidHandler` + `input.KeyMap` |
| `ExternalOutput` | `Presentation` on HDMI/USB-C external `Display` | `display.ExternalDisplayManager` |
| `UsbOptical` / `UsbOpticalBridge` | Rootless `UsbManager` optical drive (ATAPI/SCSI MMC) | `storage.UsbOpticalManager` |
| `Setup` | First-run Windows media setup wizard | `setup.SetupWizardActivity` |
| `Gpu` | Isolated `libpntgpu.so --probe` + caching | `gpu.GpuEngine` (JNI Vulkan probe + `libpntgpu.so --probe`) |
| `Updates` | Authenticated app update check | `updates.UpdateManager` |

## 4. Why PocketPCX Uses a Dual-Engine Architecture

- **Mode A (`pocketpc-engine` / PocketNT)**: Native ARM64 execution + Microsoft Prism x64/x86 translation, Direct3D 11 → Vulkan, AAudio, sockets/HTTPS, real Explorer & apps. Best performance and compatibility for Windows 11 ARM64 users.
- **Mode B (`qemu` subprocess)**: True hardware PC virtualization (SeaBIOS/OVMF/AAVMF, PCI, SATA/NVMe, virtio, VGA, SLIRP net) for booting unmodified ISOs (Windows 10/11/PE, Linux, FreeDOS, ReactOS). Isolated as an external GPL-2.0 executable process for license compliance and crash safety.
- **Evaluated alternatives not bundled**: Wine (LGPL-2.1, requires glibc/X11 rootfs), Box64 (MIT, Linux glibc only), Box86 (MIT, 32-bit ARM host unsupported on modern 64-bit-only SoCs).

## 5. License & Compliance
- PocketNT source is **GPL-3.0** + `ADDITIONAL-TERMS.md` (Section 7):
  - Application ID is `com.pocketpcx.desktop` (NOT `com.pocketnt.app`).
  - Original icon created for PocketPCX (NOT PocketNT's icon).
  - Full source and license notices retained under `engine/pocketnt/` and `third_party/`.
  - `Updates` and diagnostics reference PocketPCX, not PocketNT's repo.
