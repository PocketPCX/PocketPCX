# On-Device Android Integration Test Checklist

Run on a real `arm64-v8a` device running Android 10+ (Android 13+ recommended for Vulkan 1.3):

```bash
adb install -r build-apk/PocketPCX-debug-arm64.apk
adb shell am start -n com.pocketpcx.desktop/.ui.SplashActivity
adb logcat -s AndroidRuntime:E PocketPCX:*
```

1. **Install & First Launch**: Verify `SplashActivity` detects `arm64-v8a`, `Native Core: OK`, and `Mode A Kernel: Ready`, then opens `HomeActivity`.
2. **Diagnostics & GPU Probe**: Open `Diagnostics & Hardware Probe` → confirm all 7 `.so` binaries appear with `exec=true` and Vulkan/GPU probe completes honestly.
3. **Virtual Disk Manager**: Create a `QCOW2 v3`, `VHD Fixed`, and `RAW` disk → verify header inspection matches virtual size; resize RAW +512 MB.
4. **Windows Setup Wizard**: Import a legally licensed Windows 11 ARM64 ESD/WIM/ISO → verify `ISO9660+UDF`/`WIM`/`ESD` + SHA-256 → run `libpntsetup.so` extraction.
5. **Mode A Desktop**: Start Mode A profile → verify `libpocketnt.so` boots `pntshell.exe` with taskbar/Start/Explorer.
6. **File Explorer**: Navigate C:/D:/ISOs/Apps/Logs, create folder, copy/move/rename, compress & extract ZIP, import via SAF, check SHA-256.
7. **App Library & PE Analyzer**: Import ARM64, x64, x86 EXEs → verify accurate arch, subsystem, DLL imports, and security confirmation dialog.
8. **PC Browser**: Open HTTPS site, navigate, add new tab, confirm real rendering.
9. **Task Manager**: Verify live CPU%, RAM used/total, storage free, network kbps, and thermal readout update every 1.2s.
10. **External Display / USB Optical**: Connect HDMI/USB-C display or USB drive → confirm detection in Settings/Diagnostics.
11. **Foreground Service & Stop**: Verify persistent notification (Pause/Resume/Stop) stops session cleanly without orphan processes.
