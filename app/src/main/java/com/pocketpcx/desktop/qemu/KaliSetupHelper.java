package com.pocketpcx.desktop.qemu;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import com.pocketpcx.desktop.core.SafUtils;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import com.pocketpcx.desktop.shell.DesktopHostActivity;

import java.io.File;
import java.util.List;
import java.util.Locale;

/**
 * One-tap Kali Linux 2026.4 ARM64 launcher & disk auto-setup helper for Mode B (QEMU).
 * Prevents users from booting Kali NetInst without a QCOW2 virtual disk attached and
 * always configures ARM64 virtio-net-pci + UEFI_AAVMF correctly.
 */
public final class KaliSetupHelper {
    private static final long DEFAULT_KALI_DISK_BYTES = 20L * 1024L * 1024L * 1024L; // 20 GiB dynamic (~256 KB on disk)

    private KaliSetupHelper() {}

    public static File findKaliIso(Context ctx) {
        File[] files = SandboxPaths.isosDir(ctx).listFiles();
        if (files == null) return null;
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.US);
            if (f.isFile() && !n.endsWith(".part") && n.contains("kali") && n.endsWith(".iso")
                    && f.length() > 100L * 1024L * 1024L) {
                return f;
            }
        }
        return null;
    }

    public static File findKaliDisk(Context ctx) {
        File disksDir = new File(SandboxPaths.machinesDir(ctx), "disks");
        File[] files = disksDir.listFiles();
        if (files == null) return null;
        File fallback = null;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase(Locale.US);
            if (!QemuLauncher.isValidDiskFile(f.getAbsolutePath())) continue;
            if (n.contains("kali")) return f;
            if (fallback == null) fallback = f;
        }
        return fallback;
    }

    private static VmProfile findModeBProfile(Context ctx) {
        List<VmProfile> all = VmProfile.loadAll(ctx);
        for (VmProfile p : all) {
            if ("MODE_B_QEMU".equals(p.engineMode)) return p;
        }
        return null;
    }

    public static void launchKali(Activity act, File kaliIso) {
        final VmProfile modeB = findModeBProfile(act);
        if (modeB == null) {
            Toast.makeText(act, "No Mode B QEMU profile found.", Toast.LENGTH_SHORT).show();
            return;
        }

        final File existingDisk = QemuLauncher.isValidDiskFile(modeB.diskPath)
                ? new File(modeB.diskPath)
                : findKaliDisk(act);
        final boolean hasIso = kaliIso != null && kaliIso.isFile();

        // Case 1: Both ISO and a valid disk already exist -> let user choose Installer vs Installed Disk
        if (hasIso && existingDisk != null) {
            String[] opts = {
                    "Boot Kali Installer (ISO + " + existingDisk.getName() + ")",
                    "Boot Installed Kali Disk Only (" + existingDisk.getName() + ")"
            };
            new AlertDialog.Builder(act)
                    .setTitle("Kali Linux ARM64 (Mode B QEMU)")
                    .setItems(opts, (d, which) -> {
                        boolean useIso = (which == 0);
                        bootModeB(act, modeB, existingDisk, useIso ? kaliIso : null);
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }

        // Case 2: Installed disk exists, no ISO -> boot straight into installed Kali
        if (existingDisk != null) {
            bootModeB(act, modeB, existingDisk, null);
            return;
        }

        // Case 3: ISO exists, NO virtual disk yet -> offer 1-tap 20 GB dynamic QCOW2 creation!
        if (hasIso) {
            new AlertDialog.Builder(act)
                    .setTitle("Create Virtual Disk for Kali?")
                    .setMessage("Kali Linux runs separately in Mode B (QEMU), NOT inside Windows.\n\n"
                            + "No virtual disk is attached yet. Create a 20 GB dynamic QCOW2 disk (~256 KB on phone storage initially) so Kali can install?\n\n"
                            + "Tip: First ARM64 UEFI boot takes 20–60s. Tap ⌨ for keyboard & special keys.")
                    .setPositiveButton("Create 20 GB Disk & Boot", (d, w) -> createDiskAndBoot(act, modeB, kaliIso))
                    .setNeutralButton("Boot ISO Only (No Disk)", (d, w) -> bootModeB(act, modeB, null, kaliIso))
                    .setNegativeButton("Cancel", null)
                    .show();
        }
    }

    private static void createDiskAndBoot(Activity act, VmProfile modeB, File kaliIso) {
        Toast.makeText(act, "Creating 20 GB dynamic QCOW2 disk...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File disksDir = new File(SandboxPaths.machinesDir(act), "disks");
            if (!disksDir.exists()) disksDir.mkdirs();
            File out = SafUtils.uniqueFile(disksDir, "kali_arm64.qcow2");
            String res;
            try {
                res = NativeCore.createDisk(out.getAbsolutePath(), "qcow2", DEFAULT_KALI_DISK_BYTES, false);
            } catch (Throwable t) {
                res = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            }
            final String finalRes = res;
            act.runOnUiThread(() -> {
                if ("OK".equals(finalRes) && out.isFile()) {
                    Toast.makeText(act, "Created " + out.getName() + " — booting Kali...", Toast.LENGTH_SHORT).show();
                    bootModeB(act, modeB, out, kaliIso);
                } else {
                    new AlertDialog.Builder(act)
                            .setTitle("Disk Creation Failed")
                            .setMessage("Could not create QCOW2 disk: " + finalRes)
                            .setPositiveButton("OK", null)
                            .show();
                }
            });
        }, "PocketPCX-KaliDisk").start();
    }

    private static void bootModeB(Activity act, VmProfile modeB, File disk, File iso) {
        modeB.guestArch = "aarch64";
        modeB.firmware = "UEFI_AAVMF";
        modeB.netDevice = "virtio-net";
        modeB.diskPath = disk != null ? disk.getAbsolutePath() : "";
        modeB.isoPath = iso != null ? iso.getAbsolutePath() : "";
        VmProfile.upsert(act, modeB);

        Intent i = new Intent(act, DesktopHostActivity.class);
        i.putExtra("profile_id", modeB.id);
        act.startActivity(i);
    }
}
