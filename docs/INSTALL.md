# PocketPCX — Installation Instructions

## Requirements
- Android 10 (API 29) or newer (Android 13+ / API 33+ recommended for Vulkan 1.3 Direct3D 11 acceleration).
- **64-bit ARM (`arm64-v8a`)** smartphone or tablet. No root required.
- ~14 GB free storage if installing a Windows 11 ARM64 environment for Mode A.
- A legally licensed copy of Windows 11 ARM64 (ESD/WIM/ISO) for Mode A, or compatible OS ISO for Mode B.

## Install APK
```bash
adb install -r build-apk/PocketPCX-debug-arm64.apk
```
Or copy `PocketPCX-debug-arm64.apk` to your phone and install via the file manager (allow "Install unknown apps").

## First-Time Windows Setup (Mode A)
1. Open **PocketPCX** → verify Device & Engine Readiness on **My PC**.
2. Tap **Windows Setup & ISO Wizard** → select your legally licensed Windows 11 ARM64 ESD/WIM/ISO via Android SAF.
3. Verify header validity + SHA-256 digest.
4. Tap **Extract for Mode A (`libpntsetup.so`)**.
5. Return to **My PC** and tap **▶ Start PC** on your Mode A profile.

## First-Time Virtual PC Setup (Mode B — QEMU)
1. Build or import an ARM64 QEMU Engine Pack into `<externalFilesDir>/qemu_engine/` (see `scripts/build_qemu_android.sh`).
2. Create a virtual disk in **Virtual Disk Manager** (QCOW2 v3 recommended).
3. Select and verify your OS ISO in **Windows Setup & ISO Wizard** → **Attach ISO to Mode B**.
4. Tap **▶ Start PC** to boot via real QEMU + live VNC framebuffer + QMP control.
