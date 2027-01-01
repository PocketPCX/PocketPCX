#!/usr/bin/env bash
# Automated host verification for Mode B QEMU ARM64 Engine Pack, EnginePackManager, and QemuLauncher.
# Honest about environment limits: marks on-device Bionic execution & Windows ISO boot NOT TESTED if no adb device.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ZIP="${1:-$ROOT/build-apk/PocketPCX-QEMU-EnginePack-arm64-v9.2.0.zip}"
EXPECTED_SHA="367af1a90461748fdaee92a464e8cd6ddf211c99ad44cde2b7c17b838cf6a51f"

TMP="$(mktemp -d /tmp/ppcx_qemu_test.XXXXXX)"
trap 'rm -rf "$TMP"' EXIT

PASS=0
FAIL=0
NOT_TESTED=0

ok()   { echo "[PASS] $1"; PASS=$((PASS + 1)); }
bad()  { echo "[FAIL] $1"; FAIL=$((FAIL + 1)); }
skip() { echo "[NOT TESTED] $1"; NOT_TESTED=$((NOT_TESTED + 1)); }

echo "=== PocketPCX QEMU Engine Pack Verification ==="
echo "Archive: $ZIP"

# 1. Archive existence, integrity, and SHA-256
if [[ ! -f "$ZIP" ]]; then
  bad "Engine Pack ZIP missing at $ZIP"
  echo "RESULT: $PASS passed, $FAIL failed, $NOT_TESTED not tested."
  exit 1
fi
ok "Engine Pack ZIP exists ($(stat -c%s "$ZIP") bytes)"

if unzip -t "$ZIP" >/dev/null 2>&1; then
  ok "unzip -t CRC integrity check passed"
else
  bad "unzip -t failed"
fi

ACTUAL_SHA="$(sha256sum "$ZIP" | awk '{print $1}')"
if [[ "$ACTUAL_SHA" == "$EXPECTED_SHA" ]]; then
  ok "SHA-256 matches expected ($ACTUAL_SHA)"
else
  bad "SHA-256 mismatch: expected=$EXPECTED_SHA actual=$ACTUAL_SHA"
fi

# 2. Entry inventory, Zip-Slip, and size caps (matching EnginePackManager)
python3 - "$ZIP" <<'PY'
import sys, zipfile

path = sys.argv[1]
expected = {
    "qemu-system-aarch64",
    "qemu-system-x86_64",
    "qemu-img",
    "QEMU_EFI.fd",
    "OVMF_CODE.fd",
    "bios.bin",
    "vgabios-stdvga.bin",
    "README-ENGINE-PACK.txt",
}
max_entries = 128
max_entry = 128 * 1024 * 1024
max_total = 512 * 1024 * 1024

with zipfile.ZipFile(path) as z:
    infos = [i for i in z.infolist() if not i.is_dir()]
    if len(infos) > max_entries:
        sys.exit(f"Too many entries: {len(infos)}")
    names = set()
    total = 0
    for i in infos:
        n = i.filename
        if ".." in n.replace("\\", "/").split("/") or n.startswith("/") or "\\" in n:
            sys.exit(f"Unsafe path in ZIP: {n}")
        if i.file_size > max_entry:
            sys.exit(f"Entry exceeds 128 MiB: {n} ({i.file_size})")
        total += i.file_size
        base = n.split("/")[-1]
        names.add(base)
    if total > max_total:
        sys.exit(f"Total uncompressed exceeds 512 MiB: {total}")
    missing = expected - names
    extra = names - expected
    if missing:
        sys.exit(f"Missing expected files: {sorted(missing)}")
    if extra:
        sys.exit(f"Unexpected extra files: {sorted(extra)}")
    print(f"OK inventory={len(infos)} total_uncompressed={total}")
PY
if [[ $? -eq 0 ]]; then
  ok "ZIP inventory (8/8 expected files), no Zip-Slip, within size caps"
else
  bad "ZIP inventory/safety check failed"
fi

# 3. Extract and inspect ELFs & firmware
EXTRACT="$TMP/extracted"
mkdir -p "$EXTRACT"
unzip -q -j "$ZIP" -d "$EXTRACT"

ALLOWED_LIBS="libc.so libm.so libdl.so libz.so"
for bin in qemu-system-aarch64 qemu-system-x86_64 qemu-img; do
  f="$EXTRACT/$bin"
  if [[ ! -f "$f" ]]; then
    bad "$bin missing after extraction"
    continue
  fi
  finfo="$(file -b "$f")"
  if echo "$finfo" | grep -q "ELF 64-bit LSB pie executable, ARM aarch64"; then
    ok "$bin is ARM aarch64 64-bit LSB PIE ELF"
  else
    bad "$bin unexpected file type: $finfo"
  fi
  interp="$(readelf -l "$f" 2>/dev/null | awk '/Requesting program interpreter/{print $NF}' | tr -d '[]')"
  if [[ "$interp" == "/system/bin/linker64" ]]; then
    ok "$bin uses Android Bionic linker (/system/bin/linker64)"
  else
    bad "$bin unexpected interpreter: '$interp'"
  fi
  needed="$(readelf -d "$f" 2>/dev/null | awk -F'[][]' '/\(NEEDED\)/{print $2}')"
  bad_lib=""
  for lib in $needed; do
    if ! echo " $ALLOWED_LIBS " | grep -q " $lib "; then
      bad_lib="$bad_lib $lib"
    fi
  done
  if [[ -z "$bad_lib" && -n "$needed" ]]; then
    ok "$bin DT_NEEDED strictly Bionic system libs ($(echo $needed | tr '\n' ' '))"
  else
    bad "$bin unexpected DT_NEEDED:$bad_lib (all: $needed)"
  fi
  rpath="$(readelf -d "$f" 2>/dev/null | grep -E '\((RPATH|RUNPATH)\)' || true)"
  if [[ -z "$rpath" ]]; then
    ok "$bin has no Termux/Linux RPATH/RUNPATH"
  else
    bad "$bin has unexpected RPATH/RUNPATH: $rpath"
  fi
done

check_min_size() {
  local name="$1" min_bytes="$2"
  local f="$EXTRACT/$name"
  local sz
  sz="$(stat -c%s "$f" 2>/dev/null || echo 0)"
  if (( sz >= min_bytes )); then
    ok "Firmware $name size OK ($sz >= $min_bytes bytes)"
  else
    bad "Firmware $name too small ($sz < $min_bytes bytes)"
  fi
}
check_min_size "QEMU_EFI.fd"      16777216
check_min_size "OVMF_CODE.fd"      1048576
check_min_size "bios.bin"            65536
check_min_size "vgabios-stdvga.bin"  16384

# 4. JVM verification of REAL EnginePackManager.java and QemuLauncher.java
JOUT="$TMP/jvm"
mkdir -p "$JOUT/shims/android/content/pm" "$JOUT/shims/android/os" "$JOUT/shims/com/pocketpcx/desktop/security" "$JOUT/shims/com/pocketpcx/desktop/session" "$JOUT/shims/com/pocketpcx/desktop/engine" "$JOUT/classes"

cat > "$JOUT/shims/android/content/pm/ApplicationInfo.java" <<'EOF'
package android.content.pm;
public class ApplicationInfo {
    public String nativeLibraryDir = "/tmp/nonexistent_nativelib";
}
EOF

cat > "$JOUT/shims/android/content/Context.java" <<'EOF'
package android.content;
import android.content.pm.ApplicationInfo;
import java.io.File;
public class Context {
    public File filesDir;
    public ApplicationInfo appInfo = new ApplicationInfo();
    public Context(File filesDir) { this.filesDir = filesDir; }
    public File getFilesDir() { return filesDir; }
    public ApplicationInfo getApplicationInfo() { return appInfo; }
}
EOF

cat > "$JOUT/shims/com/pocketpcx/desktop/engine/NativeCore.java" <<'EOF'
package com.pocketpcx.desktop.engine;
public final class NativeCore {
    public static String sha256File(String p) { return "stub"; }
}
EOF

cat > "$JOUT/shims/com/pocketpcx/desktop/security/SandboxPaths.java" <<'EOF'
package com.pocketpcx.desktop.security;
import android.content.Context;
import java.io.File;
public final class SandboxPaths {
    public static File qemuEngineDir(Context c) { File d = new File(c.getFilesDir(), "qemu_engine"); d.mkdirs(); return d; }
    public static File firmwareDir(Context c) { File d = new File(c.getFilesDir(), "firmware"); d.mkdirs(); return d; }
    public static File logsDir(Context c) { File d = new File(c.getFilesDir(), "logs"); d.mkdirs(); return d; }
    public static File nativeBin(Context c, String n) { return new File(c.getApplicationInfo().nativeLibraryDir, n); }
    public static void ensureAll(Context c) { qemuEngineDir(c); firmwareDir(c); logsDir(c); }
    public static File resolveQemuBinary(Context c, String arch) {
        boolean isArm = arch != null && (arch.contains("arm64") || arch.contains("aarch64"));
        return new File(qemuEngineDir(c), isArm ? "qemu-system-aarch64" : "qemu-system-x86_64");
    }
    public static boolean hasQemuBinary(Context c, String arch) { return resolveQemuBinary(c, arch).isFile(); }
}
EOF

cat > "$JOUT/shims/com/pocketpcx/desktop/session/VmProfile.java" <<'EOF'
package com.pocketpcx.desktop.session;
import android.content.Context;
public final class VmProfile {
    public String id = "testvm";
    public String guestArch = "arm64";
    public int cpuCores = 4;
    public int ramMb = 2048;
    public String firmware = "UEFI_AAVMF";
    public String diskPath = "";
    public String isoPath = "";
    public String netDevice = "virtio-net";
    public static int clampSafeRam(Context c, int mb) { return Math.max(512, Math.min(mb, 4096)); }
}
EOF

cat > "$JOUT/QemuPackHostTest.java" <<'EOF'
import android.content.Context;
import com.pocketpcx.desktop.engine.EnginePackManager;
import com.pocketpcx.desktop.qemu.QemuLauncher;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public class QemuPackHostTest {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok) {
        if (ok) { System.out.println("[PASS] " + name); pass++; }
        else { System.out.println("[FAIL] " + name); fail++; }
    }
    static File makeZip(File f, Map<String, byte[]> entries) throws Exception {
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue());
                z.closeEntry();
            }
        }
        return f;
    }
    public static void main(String[] args) throws Exception {
        File packZip = new File(args[0]);
        File tmpRoot = new File(args[1]);
        File filesDir = new File(tmpRoot, "app_files");
        filesDir.mkdirs();
        Context ctx = new Context(filesDir);

        // Allowlist checks
        check("Allowlist accepts qemu-system-aarch64", EnginePackManager.isAllowedPackFile("qemu-system-aarch64"));
        check("Allowlist accepts QEMU_EFI.fd", EnginePackManager.isAllowedPackFile("QEMU_EFI.fd"));
        check("Allowlist rejects arbitrary script evil.sh", !EnginePackManager.isAllowedPackFile("evil.sh"));
        check("Allowlist rejects payload.apk", !EnginePackManager.isAllowedPackFile("payload.apk"));

        // Import real Engine Pack ZIP through EnginePackManager.importPackZip()
        String res = EnginePackManager.importPackZip(ctx, packZip);
        check("EnginePackManager.importPackZip() imported all 8 files (" + res + ")",
                res.startsWith("Imported 8 verified file(s)"));

        File qArm = new File(SandboxPaths.qemuEngineDir(ctx), "qemu-system-aarch64");
        File qX64 = new File(SandboxPaths.qemuEngineDir(ctx), "qemu-system-x86_64");
        File qImg = new File(SandboxPaths.qemuEngineDir(ctx), "qemu-img");
        check("isAarch64Elf() true for all 3 imported QEMU binaries",
                EnginePackManager.isAarch64Elf(qArm) && EnginePackManager.isAarch64Elf(qX64) && EnginePackManager.isAarch64Elf(qImg));

        // Verify owner-only exec perms (no group/other exec bit)
        Set<java.nio.file.attribute.PosixFilePermission> perms =
                Files.getPosixFilePermissions(qArm.toPath());
        check("qemu-system-aarch64 has owner-only execute permission",
                perms.contains(java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE)
                && !perms.contains(java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE)
                && !perms.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE));

        // Reject forged Zip-Slip archive
        File slipZip = makeZip(new File(tmpRoot, "slip.zip"),
                Collections.singletonMap("../evil.bin", new byte[]{1,2,3}));
        String slipRes = EnginePackManager.importPackZip(ctx, slipZip);
        check("Zip-Slip Engine Pack rejected (" + slipRes + ")", slipRes.startsWith("ERROR:"));

        // Reject forged non-ELF binary inside Engine Pack
        File fakeElfZip = makeZip(new File(tmpRoot, "fake.zip"),
                Collections.singletonMap("qemu-system-aarch64", "#!/bin/sh\necho fake\n".getBytes()));
        File ctx2Dir = new File(tmpRoot, "app_files2");
        ctx2Dir.mkdirs();
        String fakeRes = EnginePackManager.importPackZip(new Context(ctx2Dir), fakeElfZip);
        check("Fake non-ELF qemu-system-aarch64 rejected (" + fakeRes + ")", fakeRes.startsWith("ERROR:"));

        // Skip arbitrary non-allowlisted file inside Engine Pack
        File scriptZip = makeZip(new File(tmpRoot, "script.zip"),
                Collections.singletonMap("evil.sh", "echo pwned".getBytes()));
        File ctx3Dir = new File(tmpRoot, "app_files3");
        ctx3Dir.mkdirs();
        String scriptRes = EnginePackManager.importPackZip(new Context(ctx3Dir), scriptZip);
        check("Non-allowlisted evil.sh skipped cleanly (" + scriptRes + ")",
                scriptRes.startsWith("ERROR:") && !new File(SandboxPaths.qemuEngineDir(new Context(ctx3Dir)), "evil.sh").exists());

        // QemuLauncher command line checks (ARM64 virt)
        File fakeDisk = new File(tmpRoot, "win.qcow2");
        Files.write(fakeDisk.toPath(), new byte[1]);
        File fakeIso = new File(tmpRoot, "win11_arm64.iso");
        Files.write(fakeIso.toPath(), new byte[1]);

        VmProfile pArm = new VmProfile();
        pArm.guestArch = "arm64";
        pArm.diskPath = fakeDisk.getAbsolutePath();
        pArm.isoPath = fakeIso.getAbsolutePath();
        List<String> cmdArm = QemuLauncher.buildCommand(ctx, pArm);
        String joinedArm = String.join(" ", cmdArm);
        check("ARM64 cmd uses virt + ramfb + xhci + usb-kbd/tablet + virtio-scsi",
                joinedArm.contains("-machine virt,accel=tcg")
                && joinedArm.contains("-device ramfb")
                && joinedArm.contains("-device qemu-xhci,id=xhci")
                && joinedArm.contains("-device usb-kbd")
                && joinedArm.contains("-device usb-tablet")
                && joinedArm.contains("-device virtio-scsi-pci,id=scsi0")
                && joinedArm.contains("scsi-hd,drive=hd0,bootindex=2")
                && joinedArm.contains("scsi-cd,drive=cd0,bootindex=1")
                && joinedArm.contains("format=qcow2"));
        check("ARM64 cmd attaches QEMU_EFI.fd, loopback VNC/QMP, rtc, audiodev=none",
                joinedArm.contains("QEMU_EFI.fd")
                && joinedArm.contains("-rtc base=localtime")
                && joinedArm.contains("-audiodev none,id=snd0")
                && joinedArm.contains("-vnc 127.0.0.1:1")
                && joinedArm.contains("-qmp tcp:127.0.0.1:4444,server,nowait"));

        // QemuLauncher rejects .esd and .wim cleanly
        VmProfile pEsd = new VmProfile();
        pEsd.guestArch = "arm64";
        pEsd.isoPath = new File(tmpRoot, "win11.esd").getAbsolutePath();
        boolean esdRejected = false;
        try { QemuLauncher.launch(ctx, pEsd); }
        catch (IllegalStateException ex) { esdRejected = ex.getMessage().contains(".esd"); }
        check("QemuLauncher.launch() rejects .esd files with clear error", esdRejected);

        VmProfile pWim = new VmProfile();
        pWim.guestArch = "arm64";
        pWim.isoPath = new File(tmpRoot, "install.wim").getAbsolutePath();
        boolean wimRejected = false;
        try { QemuLauncher.launch(ctx, pWim); }
        catch (IllegalStateException ex) { wimRejected = ex.getMessage().contains(".wim"); }
        check("QemuLauncher.launch() rejects .wim files with clear error", wimRejected);

        // x86_64 cmd check
        VmProfile pX64 = new VmProfile();
        pX64.guestArch = "x86_64";
        pX64.firmware = "UEFI_OVMF";
        pX64.diskPath = fakeDisk.getAbsolutePath();
        pX64.isoPath = fakeIso.getAbsolutePath();
        String joinedX64 = String.join(" ", QemuLauncher.buildCommand(ctx, pX64));
        check("x86_64 cmd uses q35 + OVMF_CODE.fd + format=qcow2 IDE + loopback VNC/QMP",
                joinedX64.contains("-machine q35,accel=tcg")
                && joinedX64.contains("OVMF_CODE.fd")
                && joinedX64.contains("format=qcow2,if=ide,index=0,media=disk")
                && joinedX64.contains("-vnc 127.0.0.1:1"));

        System.out.println("JVM_RESULT: " + pass + " passed, " + fail + " failed.");
        if (fail > 0) System.exit(1);
    }
}
EOF

javac --release 17 -d "$JOUT/classes" \
  $(find "$JOUT/shims" -name '*.java') \
  "$ROOT/app/src/main/java/com/pocketpcx/desktop/engine/EnginePackManager.java" \
  "$ROOT/app/src/main/java/com/pocketpcx/desktop/qemu/QemuLauncher.java" \
  "$JOUT/QemuPackHostTest.java"

JVM_OUT="$(java -cp "$JOUT/classes" QemuPackHostTest "$ZIP" "$TMP/jvm_work")"
echo "$JVM_OUT"
JVM_PASS=$(echo "$JVM_OUT" | grep -c '^\[PASS\]' || true)
JVM_FAIL=$(echo "$JVM_OUT" | grep -c '^\[FAIL\]' || true)
PASS=$((PASS + JVM_PASS))
FAIL=$((FAIL + JVM_FAIL))

# 5. Honest on-device execution status
if command -v adb >/dev/null 2>&1 && adb devices 2>/dev/null | awk 'NR>1 && $2=="device"{found=1} END{exit !found}'; then
  skip "adb device detected, automated on-device QEMU --version / ISO boot runner not executed in this script"
else
  skip "qemu-system-aarch64 --version execution (no ARM64 Android device attached; host is $(uname -m) glibc)"
  skip "qemu-system-x86_64 --version execution (no ARM64 Android device attached; host is $(uname -m) glibc)"
  skip "qemu-img --version execution (no ARM64 Android device attached; host is $(uname -m) glibc)"
  skip "Mode B Windows ARM64 ISO boot via QEMU (requires ARM64 Android device + licensed user ISO)"
fi

echo "=== SUMMARY: $PASS passed, $FAIL failed, $NOT_TESTED not tested ==="
if (( FAIL > 0 )); then exit 1; fi
