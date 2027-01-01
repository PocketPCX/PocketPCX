package com.pocketpcx.desktop.qemu;

import android.content.Context;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Mode B isolated QEMU subprocess builder and launcher (GPL-2.0 process isolation). */
public final class QemuLauncher {
    public static final int VNC_PORT = 5901; // loopback display :1
    public static final int QMP_PORT = 4444; // loopback QMP JSON

    private QemuLauncher() {}

    public static List<String> buildCommand(Context ctx, VmProfile p) {
        List<String> cmd = new ArrayList<>();
        File bin = SandboxPaths.resolveQemuBinary(ctx, p.guestArch);
        cmd.add(bin.getAbsolutePath());

        int safeRam = VmProfile.clampSafeRam(ctx, p.ramMb);
        boolean isArm = p.guestArch != null && (p.guestArch.contains("arm64") || p.guestArch.contains("aarch64"));
        cmd.add("-machine");
        cmd.add(isArm ? "virt,accel=tcg" : "q35,accel=tcg");
        cmd.add("-cpu");
        cmd.add(isArm ? "cortex-a72" : "max");
        cmd.add("-smp");
        cmd.add(String.valueOf(Math.max(1, p.cpuCores)));
        cmd.add("-m");
        cmd.add(safeRam + "M");

        // Firmware directory (provides bios.bin, vgabios-stdvga.bin, QEMU_EFI.fd, OVMF_CODE.fd)
        File fwDir = SandboxPaths.firmwareDir(ctx);
        if (fwDir.isDirectory()) {
            cmd.add("-L");
            cmd.add(fwDir.getAbsolutePath());
        }
        // Firmware selection (only attach if verified file exists)
        if ("UEFI_OVMF".equals(p.firmware) || "UEFI_AAVMF".equals(p.firmware) || isArm) {
            File fw = new File(fwDir, isArm ? "QEMU_EFI.fd" : "OVMF_CODE.fd");
            if (fw.exists()) {
                cmd.add("-bios");
                cmd.add(fw.getAbsolutePath());
            }
        }

        // RTC & safe audio backend (Android has no ALSA/PulseAudio daemon for QEMU subprocesses)
        cmd.add("-rtc");
        cmd.add("base=localtime");
        cmd.add("-audiodev");
        cmd.add("none,id=snd0");

        boolean hasDisk = p.diskPath != null && !p.diskPath.isEmpty() && new File(p.diskPath).isFile();
        boolean hasIso = p.isoPath != null && !p.isoPath.isEmpty() && new File(p.isoPath).isFile()
                && p.isoPath.toLowerCase(java.util.Locale.US).endsWith(".iso");

        if (isArm) {
            // ARM64 'virt' has NO legacy IDE or stdvga bus — use ramfb + xHCI USB + virtio-scsi!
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
                String fmt = p.diskPath.toLowerCase(java.util.Locale.US).endsWith(".qcow2") ? "qcow2" : "raw";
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
                String fmt = p.diskPath.toLowerCase(java.util.Locale.US).endsWith(".qcow2") ? "qcow2" : "raw";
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

        // Networking (loopback-safe user-mode SLIRP)
        if (!"none".equals(p.netDevice)) {
            cmd.add("-netdev");
            cmd.add("user,id=net0");
            cmd.add("-device");
            cmd.add(("virtio-net".equals(p.netDevice) ? "virtio-net-pci" : "e1000") + ",netdev=net0");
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

    private static final String[] BUNDLED_FIRMWARE = {
            "bios.bin", "vgabios-stdvga.bin", "OVMF_CODE.fd", "QEMU_EFI.fd"
    };

    /** Ensures bundled BIOS/UEFI firmware data files are extracted from APK assets before QEMU boot. */
    public static void ensureBundledFirmware(Context ctx) {
        File fwDir = SandboxPaths.firmwareDir(ctx);
        byte[] buf = new byte[65536];
        for (String name : BUNDLED_FIRMWARE) {
            File target = new File(fwDir, name);
            if (target.isFile() && target.length() >= 16384L) continue;
            File tmp = new File(fwDir, name + ".tmp");
            try (java.io.InputStream in = ctx.getAssets().open("firmware/" + name);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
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
            String lower = p.isoPath.toLowerCase(java.util.Locale.US);
            if (lower.endsWith(".esd") || lower.endsWith(".wim")) {
                throw new IllegalStateException(
                        "QEMU Mode B cannot boot .esd / .wim files directly. "
                                + "Use PocketPCX Mode A for Windows 11 ARM64 .esd files, or attach a bootable .iso image.");
            }
        }
        File logFile = new File(SandboxPaths.logsDir(ctx), "qemu_" + p.id + ".log");
        ProcessBuilder pb = new ProcessBuilder(buildCommand(ctx, p));
        File libDir = new File(SandboxPaths.qemuEngineDir(ctx), "lib");
        if (libDir.isDirectory()) {
            pb.environment().put("LD_LIBRARY_PATH", libDir.getAbsolutePath());
        }
        pb.redirectErrorStream(true);
        pb.redirectOutput(logFile);
        try {
            return pb.start();
        } catch (java.io.IOException e) {
            String msg = e.getMessage() != null ? e.getMessage() : "";
            if (msg.contains("error=13") || msg.contains("Permission denied")) {
                throw new java.io.IOException(
                        "Android 10+ W^X blocked executing QEMU from /files/qemu_engine/. "
                                + "Reinstall PocketPCX v6.1.2+ which bundles QEMU inside nativeLibraryDir. (" + msg + ")", e);
            }
            throw e;
        }
    }
}
