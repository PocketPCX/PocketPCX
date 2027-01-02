# PocketPCX (`com.pocketpcx.desktop`)

**Version**: `6.4.12` (`versionCode=35`) | **ABI**: `arm64-v8a` | **License**: **GNU GPL v3.0-or-later** + Section 7 Additional Terms

> **Open Source Attribution**: **Based on PocketNT, https://github.com/everettjf/PocketNT**
> Copyright (c) everettjf and contributors. Licensed under GNU GPL v3.0 + Section 7 Additional Terms (`third_party/POCKETNT_ADDITIONAL_TERMS.md`).
> PocketPCX is an independent project with its own name, icon, and application ID (`com.pocketpcx.desktop`), not affiliated with Microsoft, Google, or upstream PocketNT authors.

A real, dual-engine PC environment inside an Android ARM64 APK (Android 8.0+ / API 26 min, Android 10+ recommended, no root required).

- **Mode A (PocketPCX NT Engine, derived from PocketNT — GPL-3.0)**: User-mode NT kernel (`libpocketnt.so`) executing unmodified Windows 11 ARM64 programs natively on ARM64 CPUs, plus x64 & x86 via Microsoft Prism inside the user's own licensed Windows 11 ARM64 image, with Vulkan Direct3D 11 (`libpntgpu.so`), AAudio (`libpntsound.so`, modified with `POCKETPCX_SOUND_TAP` audio streaming socket), OpenGL ES 3.x (`libpntgl.so`), Vulkan ICD (`libpntvk.so`), and Windows guest shell/drivers (`pntshell.exe`, `pnt*.dll`).
- **Mode B (QEMU Virtual PC, GPL-2.0 Isolated Subprocess)**: Full-system PC virtualization (`libqemu-system-aarch64.so` / `libqemu-system-x86_64.so` / `libqemu-img.so` bundled inside `nativeLibraryDir` for Android 10+ W^X compliance — fixes `error=13, Permission denied`) controlled over loopback QMP JSON and RFB 3.8 (VNC) live framebuffer sockets, with bundled SeaBIOS/VGA BIOS/OVMF/AAVMF firmware ROMs.
- **Native Core (`libpocketpcx_core.so`, C++20 JNI)**: Real PE32/PE32+/ARM64/x64/x86/DOS analyzer with DLL import parsing, ISO9660/El Torito/UDF/WIM/ESD inspector, RAW/VHD/QCOW2 v3 virtual disk creator & inspector, FIPS 180-4 SHA-256 hasher, dynamic Vulkan hardware probe, and live `/proc` + thermal telemetry.

## Download Latest APK (1 Tap)
- **Download `PocketPCX v6.4.12` ARM64:** https://github.com/PocketPCX/PocketPCX/raw/releases/v6.4.12/PocketPCX-v6.4.12-release-arm64.apk
- **All Releases:** https://github.com/PocketPCX/PocketPCX/releases/latest
- **Official Telegram Channel:** https://t.me/PocketPCX

## Summary of Modifications in PocketPCX (GPL-3.0 Section 5(a) Notice)
Modifications added on top of upstream PocketNT (`commit f63ca8e`, Dec 31, 2026):
1. Independent branding, icon, splash screen, and package ID (`com.pocketpcx.desktop`).
2. **Clean Fullscreen Fast Intro Video & Seamless App Icon (`v6.4.12`)**: rebuilt `SplashActivity` using `TextureView` + `MediaPlayer` + `AssetFileDescriptor` (fixes hidden `VideoView` playback failure), playing the custom mascot animation at `2.15×` speed (`~3.7s`, `4.6s` safety cap) with zero static icon flash, zero `Skip` button, and zero overlapping bottom badges; rebuilt all mipmap and adaptive icon assets edge-to-edge with a smooth wave gradient backdrop and centered safe-zone framing for Circle/Squircle/Rounded/Square launchers.
3. **Custom App Icon & Animated Intro Video (`v6.4.11`)**: refreshed all launcher mipmap densities (`mdpi`–`xxxhdpi`), Android adaptive icon (`ic_launcher_fg_img.png` + royal-blue gradient `ic_launcher_bg.xml`), and static fallback `splash_art.jpg` with the new PocketPCX artwork; upgraded `SplashActivity` to play the 8-second `1080×1920` animated mascot video (`res/raw/intro_video.mp4`, stored uncompressed with `-0 mp4`).
3. **Floating Scroll & Pad Button + Attachment Fix (`v6.4.10`)**: fixed missing `initScrollCapsule()` call in `DesktopHostActivity.onCreate()` so the Scroll & Cursor-Pad capsule renders immediately; added dedicated crisp vector circular toggle button (`scrollPadFab`) directly inside the bottom-right floating cluster (tap = show/hide capsule, long-press = switch `RAIL` ↔ `PAD`) for both Mode A and Mode B; added `98 dp` bottom clearance clamping so the capsule never overlaps the floating buttons on short landscape screens.
3. **Tactile 2D Scroll & Mini Cursor-Pad Capsule (`v6.4.9`)**: `ScrollCapsuleView` upgraded with a 1-tap `⇅ RAIL | ⊹ PAD` pill — Scroll Rail mode (`46 × 252 dp`) adds **Left ↔ Right horizontal scroll** (sideways roller drag with vertical ticks + inertial momentum, plus dedicated `◄`/`►` nudge buttons) mapped to real `WM_MOUSEHWHEEL` (Mode A) and RFB wheel bits `32`/`64` (Mode B); Mini Cursor-Pad mode (`116 × 244 dp`) expands into a dotted relative trackpad with live crosshair puck, tap/double-tap/long-press clicks, micro `◄ | ▲ | ▼ | ►` scroll strip, and `L | R` buttons; persists mode, snap edge, height, and collapse state.
3. **Unique Vertical Tactile Scroll & Mouse Capsule (`v6.4.8`)**: `ScrollCapsuleView` — frosted glassmorphic vertical edge rail with engraved moving roller ticks, glowing puck, haptics, inertial momentum glide, `▲`/`▼` nudge buttons, micro split `L | R` click strip, magnetic Left/Right edge snap, double-tap collapse tab (`↕`), auto-dim when idle, and real Mode A (`PocketNtLink.wheel`) + Mode B (`RFB wheel bits 8/16`) support; toggleable via `≡ → More Tools → Scroll & Pad`.
3. **Mode B QEMU & Kali Linux ARM64 Complete Fix (`v6.4.7`)**: switched `OVMF_CODE.fd` / `QEMU_EFI.fd` to `if=pflash,readonly=on` inside internal ext4 storage (fixes `qemu: could not load PC BIOS OVMF_CODE.fd` exit 1); forced `virtio-net-pci` on ARM64; added `KaliSetupHelper` (1-tap 20 GB dynamic QCOW2 auto-setup & Installer/Disk boot picker wired into Home, Virtual PC, and OS Download Hub); added Mode B floating `⌨` button, `KBD`/`SPC`/`BKSP`, real `CTRL`/`ALT` latches, and fixed X11 keysym ordering (`Enter=0xff0d`, `BackSpace=0xff08`, `F1–F12`); bumped VNC/QMP startup deadlines (90s/75s).
3. **Real Start Menu Username & Single-Page OOBE (`v6.4.6`)**: patched `engine/pocketnt/kernel/src/boot.cpp` with sanitized `POCKETPCX_USERNAME` override so the Windows 11 Start Menu displays the user's chosen name (while preserving `C:\Users\user` & logon SID); redesigned `WindowsOobeActivity` into a single-page setup screen with live Start Menu preview; added direct 1-tap **Kali Linux 2026.4 ARM64 (Mode B)** card on Home and empty Mode B CTA.
3. **Windows 11 First-Time Setup (OOBE) & Profile Inspector (`v6.4.5`)**: `WindowsOobeActivity`, `WindowsOobePrefs`, and `WindowsProfileActivity` with real Region/TZ (`TZ`) and Keyboard (`POCKETNT_KEYBOARD` KLID) injection into Mode A, genuine Mode B Microsoft Account routing (zero fake logins or credential collection), real `C:\Users\*` folder inspection, and privacy toggles honored by `ClipboardHistory`, `DesktopHostActivity`, and `HomeActivity`.
3. **Root & OmniShizuku Power Tools (`v6.4.0`)**: dedicated `ShizukuPowerActivity` with live Android `su`, `OmniShizuku`, `Shizuku`, `Shizuku+`, and Wireless Debugging detection; Android 12–16 Phantom Process Killer fix commands (+ confirmation-gated root apply when rooted); honest Mode A vs Mode B root/admin guide.
4. **Improved Taskbar Center & In-Desktop Updates (`v6.4.0`)**: reliable timed right-click (`Part::Clock`) opening Windows' **Icons in the middle** menu from both `≡ → More Tools → Taskbar` and Display Settings; `Updates` & `Root Tools` tiles inside `≡ → More Tools`; fixed update check caching so updates appear reliably inside Windows desktop too.
5. **In-App Auto-Update Dialog (`v6.3.0`)**: sleek dark rounded modal popping over the desktop/home when a newer GitHub Release is published, with formatted multi-version scrollable changelog, `Skip this version` / `Later` / `Update` actions, HTTPS APK download with progress bar & ZIP/APK magic verification, and safe `UpdateApkProvider` Android PackageInstaller handoff.
6. **Minimal Home Dashboard & Tools Hub (`v6.2.0`)**: Hero card + clean 2×2 grid (`Virtual PC`, `File Manager`, `Tools & Advanced`, `Settings`), with all power-user modules cleanly organized inside `ToolsActivity`.
7. Mode B QEMU 9.2.0 ARM64 integration, built-in `nativeLibraryDir` bundling (fixes Android 10–16 W^X `error=13`), auto-extracted BIOS/UEFI firmware + `keymaps/en-us`, `QemuLauncher` / `VncClient` / `QmpClient` retry loops, and `isValidDiskFile()` guard.
8. Unified `≡` menu (`s menu` socket bridge linking Windows taskbar `≡` and floating `≡`), redesigned boxed 3×3 `QuickControlDialog` with crisp Canvas vector icons, active glow badges, `More Tools` page, and adaptive **System / Dark / Light (White)** theme switch.
8. `Arrow & Flashlight Studio` (`CursorRenderer` / `CursorStudioDialog`): 8 pointer styles, size slider (`75%–220%`), radial flashlight spotlight halo, and tap click ripple.
9. `v6.0` additions: On-Screen Game Controls Overlay, Custom Vulkan Driver Manager, Quick Backup & Restore, Android Share Sheet, Clipboard History, opt-in Thermal Alert (`70°C`, no auto-resize), expanded official ARM64 Windows apps, and configurable GitHub Releases Update Checker.
10. Multi-threaded resumable HTTP Range downloader (`ResumableDownloader.java`), `Connect to TV` Wi-Fi thin-client server (`TvStreamServer.java`) + live audio tap socket in `engine/pocketnt/driver/sound/main.cpp`, C++20 native core (`native/`), File Explorer / ISO Manager / Disk Manager, Diagnostics, and ZIP / ELF / permission security hardening.

> Zero fake Windows desktops. Zero copyrighted Microsoft binaries. Zero piracy or activation bypasses.

## Quick Start (Build from Source)
To build the APK with built-in Mode B QEMU 9.2.0, download `PocketPCX-QEMU-EnginePack-arm64-v9.2.0.zip` from [Releases](https://github.com/PocketPCX/PocketPCX/releases/latest) (or compile via `./scripts/build_qemu_android.sh`) and extract:
- `qemu-system-x86_64` → `app/src/main/jniLibs/arm64-v8a/libqemu-system-x86_64.so`
- `qemu-system-aarch64` → `app/src/main/jniLibs/arm64-v8a/libqemu-system-aarch64.so`
- `qemu-img` → `app/src/main/jniLibs/arm64-v8a/libqemu-img.so`
- `bios.bin`, `vgabios-stdvga.bin`, `OVMF_CODE.fd`, `QEMU_EFI.fd` → `app/src/main/assets/firmware/`

```bash
chmod +x scripts/*.sh
./scripts/test_native.sh     # Runs C++20 host unit tests
./scripts/test_java.sh       # Runs host JVM unit tests
./scripts/test_qemu_pack.sh  # Verifies QEMU Engine Pack ZIP & launchers
./scripts/build_apk.sh       # Produces signed ARM64 Debug & Release APKs
```

*(Note: For production distribution, supply your own private keystore via `POCKETPCX_KEYSTORE` and `POCKETPCX_KS_PASS` env vars — never commit keystores to Git.)*

See [docs/LICENSES.md](docs/LICENSES.md), [third_party/POCKETNT_ADDITIONAL_TERMS.md](third_party/POCKETNT_ADDITIONAL_TERMS.md), [docs/ARCHITECTURE_ANALYSIS.md](docs/ARCHITECTURE_ANALYSIS.md), [docs/MODULES.md](docs/MODULES.md), [docs/BUILD.md](docs/BUILD.md), [docs/INSTALL.md](docs/INSTALL.md), and [docs/V5_TEST_REPORT.md](docs/V5_TEST_REPORT.md).
