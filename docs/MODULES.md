# PocketPCX — 12 Modular Subsystems

Each module maps cleanly to a documented package under `app/src/main/java/com/pocketpcx/desktop/` and corresponding native/engine layers:

| # | Module | Directory | Android Package | Responsibility |
|---|---|---|---|---|
| 1 | `pocketpc-engine` | `engine/` + `native/` | `com.pocketpcx.desktop.engine` | Dual-mode engine controller (Mode A PocketPCX NT Engine + Mode B QEMU), JNI bridge to `libpocketpcx_core.so` |
| 2 | `pocketpc-gpu` | `gpu/` | `com.pocketpcx.desktop.gpu` | Vulkan/GLES probe, `libpntgpu.so --probe`, Auto/HW/SW/Low/Balanced/High graphics profiles |
| 3 | `pocketpc-sound` | `sound/` | `com.pocketpcx.desktop.sound` | AudioManager, Bluetooth/speaker routing, volume control, mic permission, `libpntsound.so` bridge |
| 4 | `pocketpc-setup` | `setup/` | `com.pocketpcx.desktop.setup` | ISO/ESD/WIM import, native ISO9660/UDF/WIM header verification, SHA-256, Mode A/B setup wizard |
| 5 | `pocketpc-shell` | `shell/` | `com.pocketpcx.desktop.shell` | Desktop host (Mode A `libpocketnt.so` + `pntshell.exe`, Mode B QEMU live VNC `SurfaceView`), taskbar/controls |
| 6 | `pocketpc-input` | `input/` | `com.pocketpcx.desktop.input` | Floating touchpad, gestures (tap, double-tap, long-press, 2-finger scroll, pinch), QWERTY/Fn/Numpad keyboard, BT/USB HID |
| 7 | `pocketpc-display` | `display/` | `com.pocketpcx.desktop.display` | `DisplayManager` external HDMI/USB-C `Presentation`, resolution/scaling profiles, fullscreen |
| 8 | `pocketpc-network` | `network/` | `com.pocketpcx.desktop.network` | `ConnectivityManager` status, DNS inspection, verified SHA-256 download manager, real multi-tab WebView PC browser |
| 9 | `pocketpc-storage` | `storage/` | `com.pocketpcx.desktop.storage` | Virtual disks (RAW/VHD/QCOW2), PC File Explorer (C:/D:/Downloads/SAF/ZIP), USB optical (`UsbManager`) |
| 10 | `pocketpc-programs` | `programs/` | `com.pocketpcx.desktop.programs` | PE analyzer dialog, EXE/MSI/DLL/BAT/CMD/PS1 launcher, official software catalog (7-Zip, Notepad++, VLC, Chrome, Everything) |
| 11 | `pocketpc-services` | `session/` | `com.pocketpcx.desktop.session` | `PcSessionService` (ForegroundService, WakeLock, pause/resume/stop, `onTrimMemory` LMK guard, logs) |
| 12 | `pocketpc-security` | `security/` | `com.pocketpcx.desktop.security` | Sandbox paths, SHA-256 verification, EXE execution consent dialog, zero piracy/activation bypass |
| + | `pocketpc-updates` | `updates/` | `com.pocketpcx.desktop.updates` | Authenticated update metadata check, SHA-256 download verification, rollback staging |

All modules expose explicit, documented Java/Kotlin and JNI interfaces with zero placeholder implementations.
