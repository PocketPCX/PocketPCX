# Official OS Image Sources & Download Policy — PocketPCX

All OS downloads inside **PocketPCX** (`setup/OsImageCatalog.java` + `setup/ResumableDownloader.java`) come exclusively from **official Microsoft CDN / vendor portals / open-source releases**. Zero piracy mirrors, zero modified ISOs, zero bundled copyrighted OS files.

## 1. Windows 11 26H2 ARM64 (RECOMMENDED for Android ARM64 Phones — Mode A)
- **Source**: Official Microsoft Update / Delivery CDN (`http://dl.delivery.mp.microsoft.com/filestreamingservice/files/...`)
- **Format**: Solid ESD (extracted directly on-device by `libpntsetup.so`)
- **Verified Endpoint (English US)**: `HTTP/1.1 200 OK`, `Accept-Ranges: bytes` (full Pause/Resume), `Content-Length: 6439436127` (**6.44 GB / 6.00 GiB**)
- **SHA-256 (en-US)**: `72a1aa95966f4b077f97a048dcdbdc09166a9bb0b8a43effd384f3976783c77a`
- **Languages included in app**: 19 languages (all with exact byte sizes & SHA-256 checksums)
- **Storage needed**: ~14 GB free (6.4 GB download + extracted `C:` drive)
- **License**: Requires a valid user Windows 11 license

## 2. Windows 11 26H2 x64 (Mode B QEMU / PC Reference)
- **Source**: Official Microsoft Delivery CDN (`dl.delivery.mp.microsoft.com`)
- **Size (en-US)**: `6602654831` bytes (**6.60 GB**)
- **SHA-256 (en-US)**: `54a32bd227eb029767a100f1119b425183ca0a4b9825bc0417d151a0545eec95`
- **Note**: Emulating x64 Windows under TCG on a smartphone CPU is slow; prefer ARM64 on phones.

## 3. Official Microsoft ISO Download Portals (Browser)
- **Windows 11 ARM64 ISO**: `https://www.microsoft.com/en-us/software-download/windows11arm64` (~5.2 GB, dynamic 24h link)
- **Windows 10 ISO (x64 / x86)**: `https://www.microsoft.com/en-us/software-download/windows10ISO` (~5.8 GB, dynamic 24h link)

## 4. Windows 12 Status (As of December 31, 2026)
- **NOT officially announced or released by Microsoft.**
- No official Windows 12 ISO or ESD exists.
- The app explicitly warns users to **avoid fake/modified "Windows 12 ISO" downloads** online.

## 5. Free & Open-Source OS Images (Mode B QEMU)
- **Alpine Linux 3.21 Virt ARM64 ISO**: `https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-virt-3.21.0-aarch64.iso` (`HTTP/2 200`, fast lightweight boot test)
- **ReactOS 0.4.15 (Windows-compatible open-source OS)**: `https://reactos.org/download/`
