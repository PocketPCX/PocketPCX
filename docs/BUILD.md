# PocketPCX — Build Instructions

## Prerequisites
- Linux or macOS host (x86_64 or arm64)
- JDK 17 or 21
- Android SDK (`platforms;android-35`, `build-tools;35.0.0`)
- Android NDK (`ndk;27.2.12479018` or r29) + CMake 3.22+ + Ninja
- [Zig 0.17.0](https://ziglang.org/download/) (for cross-compiling `pntshell.exe` and `pnt*.dll`)

## 1. Run Native Core Unit Tests
```bash
chmod +x scripts/*.sh
./scripts/test_native.sh
```

## 2. Build Mode A (PocketPCX NT Engine & Windows Guest Binaries)
```bash
export ANDROID_HOME=/opt/android-sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/27.2.12479018
cd engine/pocketnt
./scripts/build_kernel.sh
./scripts/build_shell.sh
./scripts/build_driver.sh
```
Copy outputs into `app/src/main/jniLibs/arm64-v8a/` (`libpocketnt.so`, `libpntgpu.so`, `libpntsetup.so`, `libpntsound.so`, `libpntvk.so`, `libpntgl.so`) and `app/src/main/assets/` (`pntshell.exe`, `pnt*.dll`).

## 3. Build Signed ARM64 Debug & Release APKs
```bash
./scripts/build_apk.sh
```
Outputs:
- `build-apk/PocketPCX-debug-arm64.apk`
- `build-apk/PocketPCX-release-arm64.apk` (signed with debug keystore unless `POCKETPCX_KEYSTORE` / `POCKETPCX_KS_PASS` are provided for production signing)

## 4. Android Studio
Open `/home/antigravity/PocketPCX/` in Android Studio (`settings.gradle`, `build.gradle`, `app/build.gradle`, `native/CMakeLists.txt`).

## 5. Optional Mode B QEMU ARM64 Engine Pack
See `./scripts/build_qemu_android.sh`.
