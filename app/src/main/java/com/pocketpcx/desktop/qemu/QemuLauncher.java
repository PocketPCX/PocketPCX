package com.pocketpcx.desktop.qemu;

import android.content.Context;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Mode B isolated QEMU 9.2.0 subprocess builder and launcher (GPL-2.0 process isolation).
 * Uses bundled nativeLibraryDir binaries (libqemu-system-*.so) for Android 10–16 SELinux W^X
 * compliance and auto-extracts SeaBIOS/OVMF/AAVMF firmware and option ROMs from APK assets.
 */
public final class QemuLauncher {
    public static final int VNC_PORT = 5901; // loopback display :1
    public static final int QMP_PORT = 4444; // loopback QMP JSON

    private static final String[] BUNDLED_FIRMWARE = {
            "bios.bin", "bios-256k.bin",
            "vgabios.bin", "vgabios-stdvga.bin", "vgabios-ramfb.bin",
            "efi-e1000.rom", "efi-e1000e.rom", "efi-virtio.rom",
            "pxe-e1000.rom", "pxe-virtio.rom",
            "kvmvapic.bin", "linuxboot_dma.bin", "multiboot_dma.bin",
            "OVMF_CODE.fd", "QEMU_EFI.fd",
            "keymaps/en-us"
    };

    public static boolean isValidDiskFile(String path) {
        if (path == null || path.trim().isEmpty()) return false;
        File f = new File(path);
        if (!f.isFile()) return false;
        String lower = path.toLowerCase(Locale.US);
        return lower.endsWith(".qcow2") || lower.endsWith(".raw")
                || lower.endsWith(".img") || lower.endsWith(".vhd") || lower.endsWith(".vhdx");
    }

    private QemuLauncher() {}

    public static File logFile(Context ctx, VmProfile p) {
        return new File(SandboxPaths.logsDir(ctx), "qemu_" + p.id + ".log");
    }

    public static int safeTcgCores(int requested) {
        // Software TCG above 4 vCPUs on ARM64 phones increases lock contention without speeding boot
        return Math.max(1, Math.min(4, requested));
    }

    public static List<String> buildCommand(Context ctx, VmProfile p) {
        List<String> cmd = new ArrayList<>();
        File bin = SandboxPaths.resolveQemuBinary(ctx, p.guestArch);
        cmd.add(bin.getAbsolutePath());

        int safeRam = VmProfile.clampSafeRam(ctx, p.ramMb);
        int cores = safeTcgCores(p.cpuCores);
        boolean isArm = p.guestArch != null && (p.guestArch.contains("arm64") || p.guestArch.contains("aarch64"));

        cmd.add("-machine");
        cmd.add(isArm ? "virt,accel=tcg" : "q35,accel=tcg,smm=off");
        cmd.add("-cpu");
        // Balanced x86_64 CPU profile: Windows 10/11 & Linux x64 compatible without heavy AVX-512 TCG overhead
        cmd.add(isArm ? "cortex-a72" : "qemu64,+ssse3,+sse4.1,+sse4.2,+popcnt,+cx16,+lahf_lm");
        cmd.add("-smp");
        cmd.add(String.valueOf(cores));
        cmd.add("-m");
        cmd.add(safeRam + "M");

        // Firmware & option ROM directory (internal ext4 avoids FUSE/scoped-storage issues)
        File fwDir = internalFirmwareDir(ctx);
        if (fwDir.isDirectory()) {
            cmd.add("-L");
            cmd.add(fwDir.getAbsolutePath());
        }
        // Firmware selection:
        // - ARM64 virt MUST use QEMU_EFI.fd (64 MiB) via pflash
        // - x86_64 q35 UEFI_OVMF MUST use OVMF_CODE.fd (3.5 MiB split EDK2) via pflash
        //   (passing -bios OVMF_CODE.fd fails with "could not load PC BIOS" on QEMU 9.2.0!)
        // - x86_64 SeaBIOS loads bios-256k.bin automatically via -L (even if stale UEFI_AAVMF is saved)
        if (isArm) {
            File fw = new File(fwDir, "QEMU_EFI.fd");
            if (fw.exists()) {
                cmd.add("-drive");
                cmd.add("if=pflash,format=raw,unit=0,readonly=on,file=" + fw.getAbsolutePath());
            }
        } else if ("UEFI_OVMF".equals(p.firmware)) {
            File fw = new File(fwDir, "OVMF_CODE.fd");
            if (fw.exists()) {
                cmd.add("-drive");
                cmd.add("if=pflash,format=raw,unit=0,readonly=on,file=" + fw.getAbsolutePath());
            }
        }

        // Prevent hanging on missing stdin/serial/monitor channels in Android subprocess
        cmd.add("-serial");
        cmd.add("none");
        cmd.add("-monitor");
        cmd.add("none");

        // RTC & safe audio backend (Android has no ALSA/PulseAudio daemon for QEMU subprocesses)
        cmd.add("-rtc");
        cmd.add("base=localtime");
        cmd.add("-audiodev");
        cmd.add("none,id=snd0");

        boolean hasDisk = isValidDiskFile(p.diskPath);
        boolean hasIso = p.isoPath != null && !p.isoPath.isEmpty() && new File(p.isoPath).isFile()
                && p.isoPath.toLowerCase(Locale.US).endsWith(".iso");

        if (isArm) {
            // ARM64 'virt' has NO legacy IDE or stdvga bus — use ramfb + xHCI USB + virtio-scsi
            cmd.add("-device");
            cmd.add("ramfb");
            cmd.add("-device");
            cmd.add("qemu-xhci,id=xhci");
            cmd.add("-device");
            cmd.add("usb-kbd");
            cmd.add("-device");
            cmd.add("usb-tablet");
            cmd.add("-device");
            cmd.add("virtio-scsi-pci,id=scsi0");

            if (hasDisk) {
                String fmt = p.diskPath.toLowerCase(Locale.US).endsWith(".qcow2") ? "qcow2" : "raw";
                cmd.add("-drive");
                cmd.add("if=none,id=hd0,file=" + p.diskPath + ",format=" + fmt);
                cmd.add("-device");
                cmd.add("scsi-hd,drive=hd0,bootindex=" + (hasIso ? "2" : "1"));
            }
            if (hasIso) {
                cmd.add("-drive");
                cmd.add("if=none,id=cd0,media=cdrom,readonly=on,file=" + p.isoPath);
                cmd.add("-device");
                cmd.add("scsi-cd,drive=cd0,bootindex=1");
            }
        } else {
            // x86_64 'q35' display + input + storage
            cmd.add("-vga");
            cmd.add("std");
            cmd.add("-usb");
            cmd.add("-device");
            cmd.add("usb-tablet");
            if (hasDisk) {
                String fmt = p.diskPath.toLowerCase(Locale.US).endsWith(".qcow2") ? "qcow2" : "raw";
                cmd.add("-drive");
                cmd.add("file=" + p.diskPath + ",format=" + fmt + ",if=ide,index=0,media=disk");
            }
            if (hasIso) {
                cmd.add("-cdrom");
                cmd.add(p.isoPath);
                cmd.add("-boot");
                cmd.add("order=dc,menu=on");
            } else {
                cmd.add("-boot");
                cmd.add("order=cd,menu=on");
            }
        }

        // Networking (loopback-safe user-mode SLIRP; ARM64 virt uses virtio-net-pci natively)
        if (!"none".equals(p.netDevice)) {
            cmd.add("-netdev");
            cmd.add("user,id=net0");
            cmd.add("-device");
            String nic = (isArm || "virtio-net".equals(p.netDevice)) ? "virtio-net-pci" : "e1000";
            cmd.add(nic + ",netdev=net0");
        }

        // Strictly loopback-only VNC & QMP sockets
        cmd.add("-display");
        cmd.add("none");
        cmd.add("-vnc");
        cmd.add("127.0.0.1:" + (VNC_PORT - 5900));
        cmd.add("-qmp");
        cmd.add("tcp:127.0.0.1:" + QMP_PORT + ",server,nowait");
        return cmd;
    }

    public static String summarize(Context ctx, VmProfile p) {
        int safeRam = VmProfile.clampSafeRam(ctx, p.ramMb);
        int cores = safeTcgCores(p.cpuCores);
        boolean hasIso = p.isoPath != null && !p.isoPath.isEmpty() && new File(p.isoPath).isFile();
        boolean hasDisk = isValidDiskFile(p.diskPath);
        String diskLabel = hasDisk ? new File(p.diskPath).getName()
                : (p.diskPath != null && !p.diskPath.isEmpty() ? "ignored-invalid(" + new File(p.diskPath).getName() + ")" : "none");
        return "arch=" + p.guestArch + " • RAM=" + safeRam + "MB • vCPU=" + cores
                + " • fw=" + p.firmware
                + " • iso=" + (hasIso ? new File(p.isoPath).getName() : "none")
                + " • disk=" + diskLabel;
    }

    public static File internalFirmwareDir(Context ctx) {
        File d = new File(ctx.getFilesDir(), "qemu_firmware");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Ensures bundled BIOS/UEFI firmware, option ROMs, and keymaps are extracted to internal ext4 before boot. */
    public static void ensureBundledFirmware(Context ctx) {
        File fwDir = internalFirmwareDir(ctx);
        byte[] buf = new byte[65536];
        for (String name : BUNDLED_FIRMWARE) {
            File target = new File(fwDir, name);
            if (target.isFile() && target.length() >= 512L) continue;
            File parent = target.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            File tmp = new File(parent != null ? parent : fwDir, target.getName() + ".tmp");
            try (InputStream in = ctx.getAssets().open("firmware/" + name);
                 FileOutputStream out = new FileOutputStream(tmp)) {
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            } catch (Throwable ignored) {
                tmp.delete();
                continue;
            }
            if (target.exists()) target.delete();
            if (!tmp.renameTo(target)) tmp.delete();
        }
    }

    public static Process launch(Context ctx, VmProfile p) throws Exception {
        ensureBundledFirmware(ctx);
        if (!SandboxPaths.hasQemuBinary(ctx, p.guestArch)) {
            throw new IllegalStateException("QEMU binary for " + p.guestArch +
                    " is not available in nativeLibraryDir or " +
                    SandboxPaths.qemuEngineDir(ctx).getAbsolutePath());
        }
        if (p.isoPath != null && !p.isoPath.isEmpty()) {
            String lower = p.isoPath.toLowerCase(Locale.US);
            if (lower.endsWith(".esd") || lower.endsWith(".wim")) {
                throw new IllegalStateException(
                        "QEMU Mode B cannot boot .esd / .wim files directly. "
                                + "Use PocketPCX Mode A for Windows 11 ARM64 .esd files, or attach a bootable .iso image.");
            }
        }
        File log = logFile(ctx, p);
        // Truncate previous log so errors always reflect the current launch
        try (FileOutputStream clear = new FileOutputStream(log, false)) {
            clear.flush();
        } catch (Throwable ignored) { }

        ProcessBuilder pb = new ProcessBuilder(buildCommand(ctx, p));
        pb.directory(ctx.getFilesDir());
        File libDir = new File(SandboxPaths.qemuEngineDir(ctx), "lib");
        if (libDir.isDirectory()) {
            pb.environment().put("LD_LIBRARY_PATH", libDir.getAbsolutePath());
        }
        pb.redirectInput(ProcessBuilder.Redirect.from(new File("/dev/null")));
        pb.redirectErrorStream(true);
        pb.redirectOutput(log);
        try {
            return pb.start();
        } catch (IOException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "";
            if (msg.contains("error=13") || msg.contains("Permission denied")) {
                throw new IOException(
                        "Android 10+ W^X blocked executing QEMU from /files/qemu_engine/. "
                                + "Install PocketPCX v6.1.3+ which bundles QEMU inside nativeLibraryDir. (" + msg + ")", e);
            }
            throw e;
        }
    }
}
