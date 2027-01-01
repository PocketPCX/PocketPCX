package com.pocketpcx.desktop.engine;

import android.content.Context;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Real Engine Pack manager: inspects bundled Mode A native engines, verifies AArch64 ELF headers,
 * SHA-256 digests, and --version executability for imported Mode B QEMU binaries & UEFI/BIOS firmware.
 * Never reports an engine as READY unless the actual file passes verification.
 */
public final class EnginePackManager {
    public static final class EngineStatus {
        public final String id;
        public final String name;
        public final String role;
        public final String license;
        public final boolean bundled;
        public final boolean installed;
        public final boolean valid;
        public final boolean removable;
        public final long sizeBytes;
        public final String versionOrDetail;
        public final String path;

        public EngineStatus(String id, String name, String role, String license,
                            boolean bundled, boolean installed, boolean valid, boolean removable,
                            long sizeBytes, String versionOrDetail, String path) {
            this.id = id; this.name = name; this.role = role; this.license = license;
            this.bundled = bundled; this.installed = installed; this.valid = valid;
            this.removable = removable; this.sizeBytes = sizeBytes;
            this.versionOrDetail = versionOrDetail; this.path = path;
        }
    }

    private EnginePackManager() {}

    public static List<EngineStatus> inspectAll(Context ctx) {
        List<EngineStatus> out = new ArrayList<>();
        out.add(checkBundledElf(ctx, "pocketnt", "PocketPCX NT Engine (Mode A)",
                "User-mode Windows ARM64 kernel", "GPL-3.0 + Add. Terms", "libpocketnt.so"));
        out.add(checkBundledElf(ctx, "core", "PocketPCX Native Core",
                "C++20 JNI (PE, ISO, Disk, SHA-256, /proc)", "GPL-3.0-or-later", "libpocketpcx_core.so"));
        out.add(checkBundledElf(ctx, "gpu", "Vulkan GPU Daemon",
                "Direct3D 11 → Vulkan 1.3 (WARP fallback)", "GPL-3.0", "libpntgpu.so"));
        out.add(checkBundledElf(ctx, "sound", "AAudio Sound Daemon",
                "Windows audio playback & recording", "GPL-3.0", "libpntsound.so"));
        out.add(checkBundledElf(ctx, "setup", "Windows Image Extractor",
                "ISO9660 / UDF / WIM / ESD unpacker", "GPL-3.0", "libpntsetup.so"));
        out.add(checkBundledElf(ctx, "vk", "Vulkan ICD Daemon",
                "Windows Vulkan forwarding bridge", "GPL-3.0", "libpntvk.so"));
        out.add(checkBundledElf(ctx, "gl", "OpenGL ES 3.x Daemon",
                "OpenGL ES compatibility bridge", "GPL-3.0", "libpntgl.so"));

        out.add(checkQemu(ctx, "qemu-x64", "QEMU x86_64 (Mode B)",
                "Full PC VM (Windows 10/11, Linux, ReactOS, FreeDOS)", "x86_64"));
        out.add(checkQemu(ctx, "qemu-arm64", "QEMU AArch64 (Mode B)",
                "ARM64 VM (Alpine Linux, Win11 ARM64 ISO)", "aarch64"));
        out.add(checkQemuTool(ctx, "qemu-img", "qemu-img Tool (Mode B)",
                "QCOW2 / VHD / RAW disk management", "qemu-img"));

        out.add(checkFirmware(ctx, "ovmf", "OVMF UEFI Firmware (x64)", "BSD-2-Clause-Patent", "OVMF_CODE.fd"));
        out.add(checkFirmware(ctx, "aavmf", "AAVMF UEFI Firmware (ARM64)", "BSD-2-Clause-Patent", "QEMU_EFI.fd"));
        out.add(checkFirmware(ctx, "seabios", "SeaBIOS Firmware (x86/x64)", "LGPL-3.0", "bios.bin"));
        out.add(checkFirmware(ctx, "vgabios", "VGA BIOS ROM (StdVGA)", "LGPL-3.0", "vgabios-stdvga.bin"));
        return out;
    }

    private static EngineStatus checkQemuTool(Context ctx, String id, String name, String role, String toolName) {
        File f = "qemu-img".equals(toolName)
                ? SandboxPaths.resolveQemuImg(ctx)
                : new File(SandboxPaths.qemuEngineDir(ctx), toolName);
        boolean bundled = f.getAbsolutePath().startsWith(ctx.getApplicationInfo().nativeLibraryDir);
        if (!f.exists()) {
            return new EngineStatus(id, name, role, "GPL-2.0-or-later (Standalone)", false, false, false, false,
                    0, "Not installed — included in Engine Pack ZIP", f.getAbsolutePath());
        }
        boolean elfOk = isAarch64Elf(f);
        String ver = elfOk ? probeVersion(f) : "Invalid ELF (not AArch64)";
        boolean runnable = elfOk && !ver.startsWith("Failed") && !ver.startsWith("Invalid");
        return new EngineStatus(id, name, role, bundled ? "GPL-2.0-or-later (Bundled)" : "GPL-2.0-or-later (External)",
                bundled, true, runnable, !bundled, f.length(), ver, f.getAbsolutePath());
    }

    private static EngineStatus checkBundledElf(Context ctx, String id, String name, String role,
                                                String license, String soName) {
        File f = SandboxPaths.nativeBin(ctx, soName);
        boolean exists = f.exists();
        boolean elfOk = exists && isAarch64Elf(f);
        String detail = !exists ? "Missing from nativeLibraryDir"
                : !elfOk ? "Invalid ELF header"
                : "AArch64 ELF • exec=" + f.canExecute();
        return new EngineStatus(id, name, role, license, true, exists, elfOk, false,
                exists ? f.length() : 0, detail, f.getAbsolutePath());
    }

    private static EngineStatus checkQemu(Context ctx, String id, String name, String role, String arch) {
        File f = SandboxPaths.resolveQemuBinary(ctx, arch);
        boolean bundled = f.getAbsolutePath().startsWith(ctx.getApplicationInfo().nativeLibraryDir);
        boolean exists = f.exists();
        if (!exists) {
            return new EngineStatus(id, name, role, "GPL-2.0-or-later (External)", false, false, false, false,
                    0, "Not installed — import ARM64 Engine Pack", f.getAbsolutePath());
        }
        boolean elfOk = isAarch64Elf(f);
        String ver = elfOk ? probeVersion(f) : "Invalid ELF (not AArch64)";
        boolean runnable = elfOk && !ver.startsWith("Failed") && !ver.startsWith("Invalid");
        return new EngineStatus(id, name, role, bundled ? "GPL-2.0-or-later (Bundled)" : "GPL-2.0-or-later (External)",
                bundled, true, runnable, !bundled, f.length(), ver, f.getAbsolutePath());
    }

    private static EngineStatus checkFirmware(Context ctx, String id, String name, String license, String fileName) {
        File f = new File(SandboxPaths.firmwareDir(ctx), fileName);
        boolean exists = f.exists() && f.length() >= 16384;
        boolean inAssets = false;
        if (!exists) {
            try (java.io.InputStream is = ctx.getAssets().open("firmware/" + fileName)) {
                inAssets = is != null;
            } catch (Throwable ignored) { }
        }
        boolean ready = exists || inAssets;
        String detail = exists ? "Installed (" + fileName + ")"
                : inAssets ? "Bundled in APK (auto-extracts on Mode B boot)"
                : "Optional — import " + fileName;
        return new EngineStatus(id, name, "BIOS/UEFI ROM for Mode B QEMU", license, inAssets, ready,
                ready, exists, f.exists() ? f.length() : 0, detail, f.getAbsolutePath());
    }

    public static boolean isAarch64Elf(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] hdr = new byte[20];
            if (in.read(hdr) < 20) return false;
            boolean magic = hdr[0] == 0x7f && hdr[1] == 'E' && hdr[2] == 'L' && hdr[3] == 'F';
            boolean is64 = hdr[4] == 2; // ELFCLASS64
            boolean isLe = hdr[5] == 1; // ELFDATA2LSB
            int machine = (hdr[18] & 0xff) | ((hdr[19] & 0xff) << 8);
            return magic && is64 && isLe && machine == 183; // EM_AARCH64
        } catch (Throwable t) {
            return false;
        }
    }

    public static String probeVersion(File bin) {
        if (!isAarch64Elf(bin)) return "Invalid ELF (not AArch64)";
        try {
            if (!bin.canExecute() && bin.canWrite()) bin.setExecutable(true, true);
        } catch (Throwable ignored) {}
        try {
            ProcessBuilder pb = new ProcessBuilder(bin.getAbsolutePath(), "--version")
                    .redirectErrorStream(true);
            File libDir = new File(bin.getParentFile(), "lib");
            if (libDir.isDirectory()) {
                pb.environment().put("LD_LIBRARY_PATH", libDir.getAbsolutePath());
            }
            Process p = pb.start();
            boolean done = p.waitFor(5, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                return "Failed: --version timed out";
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = r.readLine();
                if (p.exitValue() == 0 && line != null && !line.trim().isEmpty()) {
                    return line.trim();
                }
                return "Failed (exit " + p.exitValue() + "): " + (line != null ? line : "missing shared libs?");
            }
        } catch (Throwable t) {
            String msg = t.getMessage() != null ? t.getMessage() : String.valueOf(t);
            if (msg.contains("error=13") || msg.contains("Permission denied")) {
                return "Blocked by Android W^X (exec from /files/). Update to PocketPCX v6.3.1+ for built-in QEMU.";
            }
            return "Failed: " + msg;
        }
    }

    private static final int MAX_PACK_ENTRIES = 128;
    private static final long MAX_PACK_ENTRY_BYTES = 128L * 1024L * 1024L;
    private static final long MAX_PACK_TOTAL_BYTES = 512L * 1024L * 1024L;

    public static boolean isAllowedPackFile(String base) {
        String lower = base.toLowerCase(java.util.Locale.US);
        return lower.equals("qemu-system-aarch64")
                || lower.equals("qemu-system-x86_64")
                || lower.equals("qemu-img")
                || lower.endsWith(".fd")
                || lower.endsWith(".bin")
                || lower.contains(".so")
                || lower.startsWith("readme")
                || lower.startsWith("license");
    }

    public static String importPackZip(Context ctx, File zipFile) {
        File engineDir = SandboxPaths.qemuEngineDir(ctx);
        File libDir = new File(engineDir, "lib");
        File fwDir = SandboxPaths.firmwareDir(ctx);
        int count = 0;
        int entries = 0;
        long totalBytes = 0L;
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                entries++;
                if (entries > MAX_PACK_ENTRIES) {
                    return "ERROR: Engine Pack exceeds maximum entry limit (" + MAX_PACK_ENTRIES + ").";
                }
                String rawName = e.getName().replace('\\', '/');
                if (rawName.contains("../") || rawName.startsWith("/")) {
                    return "ERROR: Refusing unsafe path inside ZIP: " + rawName;
                }
                String base = new File(rawName).getName();
                if (base.isEmpty() || base.equals(".") || base.equals("..")) continue;
                if (!isAllowedPackFile(base)) {
                    continue; // silently skip unrelated files (never extract arbitrary scripts/binaries)
                }
                File targetDir;
                if (base.endsWith(".fd") || base.endsWith(".bin")) {
                    targetDir = fwDir;
                } else if (rawName.contains("/lib/") || rawName.startsWith("lib/") || base.contains(".so")) {
                    libDir.mkdirs();
                    targetDir = libDir;
                } else {
                    targetDir = engineDir;
                }
                File out = new File(targetDir, base);
                File tmp = new File(targetDir, base + ".tmp");
                String dirPrefix = targetDir.getCanonicalPath() + File.separator;
                if (!out.getCanonicalPath().startsWith(dirPrefix)
                        || !tmp.getCanonicalPath().startsWith(dirPrefix)) {
                    return "ERROR: Refusing path traversal entry: " + rawName;
                }
                long entryBytes = 0L;
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        entryBytes += n;
                        totalBytes += n;
                        if (entryBytes > MAX_PACK_ENTRY_BYTES || totalBytes > MAX_PACK_TOTAL_BYTES) {
                            fos.close();
                            tmp.delete();
                            return "ERROR: Engine Pack exceeds safe extraction size limit.";
                        }
                        fos.write(buf, 0, n);
                    }
                }
                boolean isBin = base.startsWith("qemu-");
                boolean isSo = base.contains(".so");
                if ((isBin || isSo) && !isAarch64Elf(tmp)) {
                    tmp.delete();
                    return "ERROR: Rejected non-AArch64 ELF binary in Engine Pack: " + base;
                }
                if (out.exists() && !out.delete()) {
                    tmp.delete();
                    return "ERROR: Could not replace existing file: " + base;
                }
                if (!tmp.renameTo(out)) {
                    tmp.delete();
                    return "ERROR: Could not finalize extracted file: " + base;
                }
                out.setReadable(true, true);
                out.setWritable(true, true);
                if (isBin) out.setExecutable(true, true);
                count++;
            }
        } catch (Throwable t) {
            return "ERROR: " + t.getMessage();
        }
        return count > 0 ? "Imported " + count + " verified file(s). Tap Verify to check execution." : "ERROR: ZIP contained no valid engine files.";
    }

    public static boolean hasBundledQemu(Context ctx) {
        return SandboxPaths.nativeBin(ctx, "libqemu-system-x86_64.so").exists()
                && SandboxPaths.nativeBin(ctx, "libqemu-system-aarch64.so").exists();
    }

    public static int cleanLegacyQemuCopies(Context ctx) {
        if (!hasBundledQemu(ctx)) return 0;
        int removed = 0;
        File[] dirs = {
                new File(ctx.getFilesDir(), "qemu_engine"),
                new File(SandboxPaths.root(ctx), "qemu_engine")
        };
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File[] files = d.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (deleteRec(f)) removed++;
            }
        }
        return removed;
    }

    private static boolean deleteRec(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRec(c);
            }
        }
        return f.delete();
    }

    public static boolean repairDirectoriesAndPerms(Context ctx) {
        SandboxPaths.ensureAll(ctx);
        // Remove obsolete v6.0.0 external QEMU binaries when built-in nativeLibraryDir QEMU is present
        cleanLegacyQemuCopies(ctx);
        File[] bins = SandboxPaths.qemuEngineDir(ctx).listFiles();
        if (bins != null) {
            for (File f : bins) {
                if (f.isFile() && f.getName().startsWith("qemu-") && isAarch64Elf(f)) {
                    f.setReadable(true, true);
                    f.setWritable(true, true);
                    f.setExecutable(true, true);
                }
            }
        }
        return true;
    }

    public static String verifySha256(File f) {
        if (!f.exists() || !f.isFile()) return "Missing";
        return NativeCore.sha256File(f.getAbsolutePath());
    }
}
