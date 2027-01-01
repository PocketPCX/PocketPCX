#!/usr/bin/env bash
# Mode B: Cross-Compile Genuine Android ARM64 QEMU 9.2.0 Engine Pack (GPL-2.0 Isolated Subprocess)
# Builds against Android NDK r27+ Bionic (aarch64-linux-android29) with static companion libs
# (libffi, pcre2, glib-2.0, pixman-1, libslirp) so binaries ONLY dynamically link standard Android
# system libraries (libc.so, libm.so, libdl.so, libz.so, liblog.so). ZERO Termux dependencies.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="${QEMU_WORK_DIR:-/tmp/ppcx_qemu_build}"
SRC="$WORK/src"
BLD="$WORK/build"
PREFIX="$WORK/prefix-arm64"
OUT_DIR="$ROOT/build-apk"
PACK_STAGE="$WORK/pack"
PACK_ZIP="$OUT_DIR/PocketPCX-QEMU-EnginePack-arm64-v9.2.0.zip"

API=29
ARCH="aarch64-linux-android"
TARGET="${ARCH}${API}"
NDK="${ANDROID_NDK_HOME:-/opt/android-sdk/ndk/27.2.12479018}"
TC="$NDK/toolchains/llvm/prebuilt/linux-x86_64"
SYSROOT="$TC/sysroot"
CC="$TC/bin/${TARGET}-clang"
CXX="$TC/bin/${TARGET}-clang++"
AR="$TC/bin/llvm-ar"
RANLIB="$TC/bin/llvm-ranlib"
STRIP="$TC/bin/llvm-strip"
NM="$TC/bin/llvm-nm"
JOBS="$(nproc)"

QEMU_VER="9.2.0"
LIBFFI_VER="3.4.6"
PCRE2_VER="10.44"
GLIB_VER="2.80.5"
PIXMAN_VER="0.43.4"
SLIRP_VER="4.8.0"

[[ -x "$CC" ]] || { echo "Missing NDK compiler: $CC" >&2; exit 1; }
command -v meson >/dev/null || { echo "Missing meson" >&2; exit 1; }
command -v ninja >/dev/null || { echo "Missing ninja" >&2; exit 1; }

mkdir -p "$SRC" "$BLD" "$PREFIX/lib/pkgconfig" "$PREFIX/include" "$OUT_DIR"

fetch() {
  local url="$1" file="$2"
  if [[ ! -f "$SRC/$file" ]]; then
    echo "[fetch] $file"
    curl -fL --retry 3 -o "$SRC/$file" "$url"
  fi
}

# Create Android ARM64 meson cross-file
CROSS="$WORK/android-arm64.cross"
cat > "$CROSS" <<EOF
[binaries]
c = '$CC'
cpp = '$CXX'
ar = '$AR'
strip = '$STRIP'
ranlib = '$RANLIB'
nm = '$NM'
pkg-config = '/usr/bin/pkg-config'

[built-in options]
c_args = ['-fPIC', '-O2', '-I$PREFIX/include']
cpp_args = ['-fPIC', '-O2', '-I$PREFIX/include']
c_link_args = ['-L$PREFIX/lib', '-llog']
cpp_link_args = ['-L$PREFIX/lib', '-llog']

[properties]
needs_exe_wrapper = true
pkg_config_libdir = '$PREFIX/lib/pkgconfig'

[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'aarch64'
endian = 'little'
EOF

export PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig"
export PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig"

# 1. libffi (static)
fetch "https://github.com/libffi/libffi/releases/download/v${LIBFFI_VER}/libffi-${LIBFFI_VER}.tar.gz" "libffi-${LIBFFI_VER}.tar.gz"
if [[ ! -f "$PREFIX/lib/libffi.a" ]]; then
  echo "[build] libffi $LIBFFI_VER"
  rm -rf "$BLD/libffi" && mkdir -p "$BLD/libffi"
  tar -xf "$SRC/libffi-${LIBFFI_VER}.tar.gz" -C "$BLD/libffi" --strip-components=1
  (
    cd "$BLD/libffi"
    CC="$CC" CXX="$CXX" AR="$AR" RANLIB="$RANLIB" STRIP="$STRIP" \
    CFLAGS="-fPIC -O2" \
    ./configure --host="$ARCH" --prefix="$PREFIX" --enable-static --disable-shared --disable-docs
    make -j"$JOBS"
    make install
  )
fi

# 2. pcre2 (static, 8-bit)
fetch "https://github.com/PCRE2Project/pcre2/releases/download/pcre2-${PCRE2_VER}/pcre2-${PCRE2_VER}.tar.gz" "pcre2-${PCRE2_VER}.tar.gz"
if [[ ! -f "$PREFIX/lib/libpcre2-8.a" ]]; then
  echo "[build] pcre2 $PCRE2_VER"
  rm -rf "$BLD/pcre2" && mkdir -p "$BLD/pcre2"
  tar -xf "$SRC/pcre2-${PCRE2_VER}.tar.gz" -C "$BLD/pcre2" --strip-components=1
  (
    cd "$BLD/pcre2"
    CC="$CC" CXX="$CXX" AR="$AR" RANLIB="$RANLIB" STRIP="$STRIP" \
    CFLAGS="-fPIC -O2" \
    ./configure --host="$ARCH" --prefix="$PREFIX" --enable-static --disable-shared --disable-cpp --disable-pcre2grep-libz --disable-pcre2grep-libbz2 --disable-pcre2test-libreadline
    make -j"$JOBS"
    make install
  )
fi

# 3. glib-2.0 (static)
fetch "https://download.gnome.org/sources/glib/2.80/glib-${GLIB_VER}.tar.xz" "glib-${GLIB_VER}.tar.xz"
if [[ ! -f "$PREFIX/lib/libglib-2.0.a" ]]; then
  echo "[build] glib $GLIB_VER"
  rm -rf "$BLD/glib-src" "$BLD/glib" && mkdir -p "$BLD/glib-src"
  tar -xf "$SRC/glib-${GLIB_VER}.tar.xz" -C "$BLD/glib-src" --strip-components=1
  meson setup "$BLD/glib" "$BLD/glib-src" \
    --cross-file="$CROSS" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dlibmount=disabled \
    -Dselinux=disabled \
    -Dtests=false \
    -Dglib_debug=disabled \
    -Dglib_assert=false \
    -Dglib_checks=false \
    -Dnls=disabled \
    -Dman-pages=disabled \
    -Dintrospection=disabled \
    -Dxattr=false \
    -Dlibelf=disabled \
    -Dbsymbolic_functions=false
  ninja -C "$BLD/glib" -j"$JOBS"
  ninja -C "$BLD/glib" install
fi

# 4. pixman-1 (static)
fetch "https://www.cairographics.org/releases/pixman-${PIXMAN_VER}.tar.gz" "pixman-${PIXMAN_VER}.tar.gz"
if [[ ! -f "$PREFIX/lib/libpixman-1.a" ]]; then
  echo "[build] pixman $PIXMAN_VER"
  rm -rf "$BLD/pixman-src" "$BLD/pixman" && mkdir -p "$BLD/pixman-src"
  tar -xf "$SRC/pixman-${PIXMAN_VER}.tar.gz" -C "$BLD/pixman-src" --strip-components=1
  meson setup "$BLD/pixman" "$BLD/pixman-src" \
    --cross-file="$CROSS" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release \
    -Dtests=disabled \
    -Ddemos=disabled \
    -Dopenmp=disabled \
    -Dgtk=disabled \
    -Dlibpng=disabled \
    -Da64-neon=enabled
  ninja -C "$BLD/pixman" -j"$JOBS"
  ninja -C "$BLD/pixman" install
fi

# 5. libslirp (static user-mode NAT networking)
fetch "https://gitlab.freedesktop.org/slirp/libslirp/-/archive/v${SLIRP_VER}/libslirp-v${SLIRP_VER}.tar.gz" "libslirp-v${SLIRP_VER}.tar.gz"
if [[ ! -f "$PREFIX/lib/libslirp.a" ]]; then
  echo "[build] libslirp $SLIRP_VER"
  rm -rf "$BLD/slirp-src" "$BLD/slirp" && mkdir -p "$BLD/slirp-src"
  tar -xf "$SRC/libslirp-v${SLIRP_VER}.tar.gz" -C "$BLD/slirp-src" --strip-components=1
  meson setup "$BLD/slirp" "$BLD/slirp-src" \
    --cross-file="$CROSS" \
    --prefix="$PREFIX" \
    --default-library=static \
    --buildtype=release
  ninja -C "$BLD/slirp" -j"$JOBS"
  ninja -C "$BLD/slirp" install
fi

# 6. QEMU 9.2.0 (aarch64-softmmu + x86_64-softmmu + qemu-img)
fetch "https://download.qemu.org/qemu-${QEMU_VER}.tar.xz" "qemu-${QEMU_VER}.tar.xz"
if [[ ! -d "$BLD/qemu-src" ]]; then
  echo "[extract] qemu $QEMU_VER"
  mkdir -p "$BLD/qemu-src"
  tar -xf "$SRC/qemu-${QEMU_VER}.tar.xz" -C "$BLD/qemu-src" --strip-components=1
fi

# Android Bionic lacks POSIX shm_open/shm_unlink; guard hostmem-shm.c cleanly
if ! grep -q "POSIX shm_open is unavailable on Android Bionic" "$BLD/qemu-src/backends/hostmem-shm.c"; then
  python3 - "$BLD/qemu-src/backends/hostmem-shm.c" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
old = """    fd = shm_open(shm_name->str, oflag, mode);
    if (fd < 0) {
        error_setg_errno(errp, errno,
                         "failed to create POSIX shared memory");
        return false;
    }

    /*
     * We have the file descriptor, so we no longer need to expose the
     * POSIX shared memory object. However it will remain allocated as long as
     * there are file descriptors pointing to it.
     */
    shm_unlink(shm_name->str);"""
new = """#ifdef __ANDROID__
    (void)oflag; (void)mode; (void)backend_name; (void)shm_name; (void)fd; (void)ram_flags;
    error_setg(errp, "POSIX shm_open is unavailable on Android Bionic; use memory-backend-memfd or memory-backend-file");
    return false;
#else
""" + old + "\n#endif"
assert old in s, "hostmem-shm.c anchor not found"
open(p, "w").write(s.replace(old, new, 1))
PY
fi

echo "[build] QEMU $QEMU_VER (aarch64-softmmu, x86_64-softmmu, qemu-img)"
mkdir -p "$BLD/qemu"
(
  cd "$BLD/qemu"
  if [[ ! -f build.ninja ]]; then
  AR="$AR" NM="$NM" RANLIB="$RANLIB" STRIP="$STRIP" \
  PKG_CONFIG="/usr/bin/pkg-config" \
  PKG_CONFIG_LIBDIR="$PREFIX/lib/pkgconfig" \
  PKG_CONFIG_PATH="$PREFIX/lib/pkgconfig" \
  "$BLD/qemu-src/configure" \
    --cross-prefix="llvm-" \
    --cc="$CC" \
    --cxx="$CXX" \
    --host-cc="/usr/bin/gcc" \
    --cpu=aarch64 \
    --target-list=aarch64-softmmu,x86_64-softmmu \
    --enable-tcg \
    --disable-kvm \
    --enable-slirp \
    --enable-vnc \
    --enable-tools \
    --disable-gtk \
    --disable-sdl \
    --disable-curses \
    --disable-dbus-display \
    --disable-docs \
    --disable-guest-agent \
    --disable-werror \
    --disable-iconv \
    --disable-gettext \
    --disable-zstd \
    --disable-curl \
    --disable-gnutls \
    --disable-gcrypt \
    --disable-nettle \
    --disable-libusb \
    --disable-capstone \
    --disable-spice \
    --disable-alsa \
    --disable-pa \
    --disable-pipewire \
    --disable-jack \
    --disable-oss \
    --disable-brlapi \
    --disable-smartcard \
    --disable-usb-redir \
    --disable-vhost-user \
    --disable-vhost-net \
    --disable-vhost-crypto \
    --disable-vhost-vdpa \
    --disable-vhost-user-blk-server \
    --disable-virglrenderer \
    --disable-opengl \
    --disable-bzip2 \
    --disable-lzo \
    --disable-snappy \
    --disable-vde \
    --disable-linux-io-uring \
    --disable-seccomp \
    --disable-numa \
    --disable-selinux \
    --disable-attr \
    --disable-cap-ng \
    --disable-libssh \
    --disable-libnfs \
    --disable-libiscsi \
    --disable-glusterfs \
    --disable-rbd \
    --disable-dmg \
    --disable-qcow1 \
    --disable-vdi \
    --disable-vvfat \
    --disable-qed \
    --disable-parallels \
    --enable-fdt=internal \
    --extra-cflags="-fPIC -O2 -I$PREFIX/include" \
    --extra-ldflags="-L$PREFIX/lib -llog -lz -lm" \
    || { echo "QEMU configure failed"; exit 1; }
  fi

  # Build targets + qemu-img
  ninja -j"$JOBS" qemu-system-aarch64 qemu-system-x86_64 qemu-img
)

# 7. Stage & package self-contained Engine Pack ZIP
echo "[pack] Staging Engine Pack ZIP..."
rm -rf "$PACK_STAGE"
mkdir -p "$PACK_STAGE"

for bin in qemu-system-aarch64 qemu-system-x86_64 qemu-img; do
  cp "$BLD/qemu/$bin" "$PACK_STAGE/$bin"
  "$STRIP" "$PACK_STAGE/$bin"
  chmod +x "$PACK_STAGE/$bin"
done

# Real open-source firmware & option ROMs from QEMU's pc-bios/
PCB="$BLD/qemu-src/pc-bios"
if [[ -f "$PCB/edk2-aarch64-code.fd.bz2" ]]; then
  bunzip2 -c "$PCB/edk2-aarch64-code.fd.bz2" > "$PACK_STAGE/QEMU_EFI.fd"
fi
if [[ -f "$PCB/edk2-x86_64-code.fd.bz2" ]]; then
  bunzip2 -c "$PCB/edk2-x86_64-code.fd.bz2" > "$PACK_STAGE/OVMF_CODE.fd"
fi
for rom in bios.bin bios-256k.bin vgabios.bin vgabios-stdvga.bin vgabios-ramfb.bin \
           efi-e1000.rom efi-e1000e.rom efi-virtio.rom pxe-e1000.rom pxe-virtio.rom \
           kvmvapic.bin linuxboot_dma.bin multiboot_dma.bin; do
  [[ -f "$PCB/$rom" ]] && cp "$PCB/$rom" "$PACK_STAGE/$rom"
done
if [[ -f "$PCB/keymaps/en-us" ]]; then
  mkdir -p "$PACK_STAGE/keymaps"
  cp "$PCB/keymaps/en-us" "$PACK_STAGE/keymaps/en-us"
fi

cat > "$PACK_STAGE/README-ENGINE-PACK.txt" <<EOF
PocketPCX v5.0 Mode B — Android ARM64 QEMU ${QEMU_VER} Engine Pack
Built natively against Android NDK r27 Bionic (API ${API}, aarch64-linux-android).
Static companion libraries: libffi ${LIBFFI_VER}, pcre2 ${PCRE2_VER}, glib ${GLIB_VER}, pixman ${PIXMAN_VER}, libslirp ${SLIRP_VER}.
Dynamic deps: standard Android system libraries only (no Termux paths).
Licenses: QEMU (GPL-2.0-or-later), SeaBIOS (LGPL-3.0), EDK2 OVMF/AAVMF (BSD-2-Clause-Patent),
          GLib/Pixman/PCRE2/libffi/libslirp (LGPL/MIT/BSD).
EOF

rm -f "$PACK_ZIP"
(cd "$PACK_STAGE" && zip -9 -q -r "$PACK_ZIP" .)

echo "[verify] ELF headers & dynamic dependencies:"
for bin in qemu-system-aarch64 qemu-system-x86_64 qemu-img; do
  echo "--- $bin ---"
  file "$PACK_STAGE/$bin"
  readelf -d "$PACK_STAGE/$bin" | grep -E "NEEDED|RPATH|RUNPATH" || true
done

echo "[done] Engine Pack:"
ls -lh "$PACK_ZIP"
sha256sum "$PACK_ZIP"
