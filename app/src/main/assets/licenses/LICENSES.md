# PocketPCX — Third-Party Licenses & Attribution

**Based on PocketNT, https://github.com/everettjf/PocketNT**

- **Upstream PocketNT** (`https://github.com/everettjf/PocketNT`, commit `f63ca8e`) — **GPL-3.0** + Section 7 Additional Terms (`third_party/POCKETNT_ADDITIONAL_TERMS.md`).
  - Copyright (c) everettjf and contributors.
  - Integrated in `engine/pocketnt/` and compiled as `libpocketnt.so`, `libpntgpu.so`, `libpntsetup.so`, `libpntsound.so` (modified by PocketPCX with an authenticated `POCKETPCX_SOUND_TAP` audio socket), `libpntvk.so`, `libpntgl.so`, `pntshell.exe`, and `pnt*.dll`.
  - Section 7 compliance: PocketPCX uses its own name (`PocketPCX`), original icon artwork, and distinct application ID (`com.pocketpcx.desktop`).
- **QEMU 9.2.0** (`https://www.qemu.org/`) — **GPL-2.0-or-later** (bundled as standalone ARM64 subprocess executables `libqemu-system-x86_64.so`, `libqemu-system-aarch64.so`, `libqemu-img.so` in `nativeLibraryDir` for Android 10+ W^X compliance; NOT linked into PocketPCX/PocketNT). Build script: `scripts/build_qemu_android.sh`.
- **QEMU Firmware ROMs** (bundled in `assets/firmware/`, extracted on first Mode B boot):
  - **SeaBIOS** (`bios.bin`) & **VGA BIOS** (`vgabios-stdvga.bin`) — **LGPL-3.0**.
  - **OVMF / AAVMF UEFI** (`OVMF_CODE.fd`, `QEMU_EFI.fd`) — **BSD-2-Clause-Patent**.
- **Wine** (`https://www.winehq.org/`) — LGPL-2.1-or-later (evaluated only, NOT bundled).
- **Box64** (`https://github.com/ptitSeb/box64`) — MIT (evaluated only, NOT bundled).
- **Box86** (`https://github.com/ptitSeb/box86`) — MIT (evaluated only, NOT bundled).
- **DOSBox / DOSBox Staging** — GPL-2.0-or-later (evaluated only, NOT bundled).
- **Limbo PC Emulator** — GPL-2.0 (architectural reference only, NOT copied).

## PocketPCX License
First-party **PocketPCX** (`com.pocketpcx.desktop`) source code and all modifications to upstream PocketNT are licensed under **GNU GPL v3.0-or-later** (see `LICENSE`).
The complete corresponding source code is packaged separately as `PocketPCX-v6.1.3-source-GPL3.tar.gz` (published at https://github.com/PocketPCX/PocketPCX).
No copyrighted Microsoft Windows OS files, signing keys, or proprietary binaries are bundled.
