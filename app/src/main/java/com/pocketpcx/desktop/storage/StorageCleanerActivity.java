package com.pocketpcx.desktop.storage;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.EnginePackManager;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Real, safe Storage Analyzer & Cleaner for PocketPCX.
 * Explains exact storage usage (Windows C: vs ISO/ESD copies vs junk/cache/APKs)
 * and lets users safely reclaim gigabytes without risking their Windows installation or files.
 */
public class StorageCleanerActivity extends Activity {
    private LinearLayout body;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        scanAndRender();
    }

    @Override
    protected void onResume() {
        super.onResume();
        scanAndRender();
    }

    private void scanAndRender() {
        body = UiKit.pageRoot(this, "Storage Cleaner", "Analyze Usage & Free Space Safely");
        body.addView(UiKit.text(this, "Scanning PocketPCX folders...", 12, UiKit.MUTED, false));

        new Thread(() -> {
            final long rootfsBytes = dirSize(SandboxPaths.rootfsDir(this));
            final long sharedBytes = dirSize(SandboxPaths.sharedDDir(this));
            final long disksBytes = dirSize(new File(SandboxPaths.machinesDir(this), "disks"));
            final long backupsBytes = dirSize(SandboxPaths.backupsDir(this));

            final List<File> isoFiles = listRegularFiles(SandboxPaths.isosDir(this), false);
            long isoBytes = 0;
            for (File f : isoFiles) isoBytes += f.length();

            final List<File> partials = findPartialFiles();
            long partialBytes = 0;
            for (File f : partials) partialBytes += f.length();

            final long cacheBytes = dirSize(getCacheDir())
                    + (getExternalCacheDir() != null ? dirSize(getExternalCacheDir()) : 0);
            final long logsBytes = dirSize(SandboxPaths.logsDir(this));
            final long legacyQemuBytes = EnginePackManager.hasBundledQemu(this)
                    ? (dirSize(new File(getFilesDir(), "qemu_engine"))
                       + dirSize(new File(SandboxPaths.root(this), "qemu_engine")))
                    : 0;

            final long safeJunkBytes = cacheBytes + partialBytes + logsBytes + legacyQemuBytes;
            final long totalUsed = rootfsBytes + sharedBytes + disksBytes + backupsBytes
                    + isoBytes + safeJunkBytes;
            final long freeBytes = SandboxPaths.root(this).getFreeSpace();
            final boolean winInstalled = new File(SandboxPaths.rootfsDir(this), "Windows/System32/ntdll.dll").isFile();

            final long fIsoBytes = isoBytes;
            final long fPartialBytes = partialBytes;
            final int fPartialCount = partials.size();
            final int fIsoCount = isoFiles.size();

            runOnUiThread(() -> renderResults(totalUsed, freeBytes, safeJunkBytes, cacheBytes,
                    fPartialBytes, fPartialCount, logsBytes, legacyQemuBytes,
                    fIsoBytes, fIsoCount, winInstalled, backupsBytes,
                    rootfsBytes, sharedBytes, disksBytes));
        }, "ppcx-storage-scan").start();
    }

    private void renderResults(long totalUsed, long freeBytes, long safeJunkBytes, long cacheBytes,
                               long partialBytes, int partialCount, long logsBytes, long legacyQemuBytes,
                               long isoBytes, int isoCount, boolean winInstalled, long backupsBytes,
                               long rootfsBytes, long sharedBytes, long disksBytes) {
        body = UiKit.pageRoot(this, "Storage Cleaner", "Analyze Usage & Free Space Safely");

        // Hero summary
        LinearLayout hero = UiKit.heroCard(this,
                Color.parseColor("#112645"), Color.parseColor("#0A1322"), Color.parseColor("#2A4978"));
        hero.addView(UiKit.badge(this, "TOTAL USED • " + UiKit.formatBytes(totalUsed), UiKit.ACCENT));
        hero.addView(UiKit.spacer(this, 8));
        hero.addView(UiKit.text(this, "Phone Free: " + UiKit.formatBytes(freeBytes), 19, Color.WHITE, true));
        hero.addView(UiKit.text(this,
                "Never use Android's \"Clear Data\" button — it deletes your installed Windows PC & files! Use the safe options below instead.",
                11, Color.parseColor("#FCD34D"), false));

        if (safeJunkBytes > 0) {
            Button cleanAll = UiKit.primaryButton(this, "Clean Safe Junk (" + UiKit.formatBytes(safeJunkBytes) + ")");
            cleanAll.setBackground(UiKit.pill(UiKit.OK, 0, this));
            cleanAll.setTextColor(Color.parseColor("#06090F"));
            cleanAll.setOnClickListener(v -> cleanSafeJunk());
            hero.addView(cleanAll);
        } else {
            hero.addView(UiKit.spacer(this, 6));
            hero.addView(UiKit.badge(this, "JUNK CLEAN • 0 B", UiKit.OK));
        }
        body.addView(hero);

        // Safe junk breakdown
        body.addView(UiKit.sectionHeader(this, "Safe to Clean (Zero Data Loss)"));
        addItemCard("Cache & Old Update APKs",
                "Temporary installer files & cached update downloads.",
                cacheBytes, UiKit.OK, cacheBytes > 0 ? "Clean" : null,
                () -> {
                    clearDirContents(getCacheDir());
                    if (getExternalCacheDir() != null) clearDirContents(getExternalCacheDir());
                    toastDone("Cleared app cache & old update APKs");
                });
        addItemCard("Incomplete Downloads (.part / .tmp)",
                partialCount + " leftover interrupted download file(s).",
                partialBytes, UiKit.OK, partialBytes > 0 ? "Delete" : null,
                () -> {
                    int n = 0;
                    for (File f : findPartialFiles()) if (f.delete()) n++;
                    toastDone("Removed " + n + " incomplete temp file(s)");
                });
        addItemCard("Diagnostic & Session Logs",
                "Old runtime logs inside /logs/.",
                logsBytes, UiKit.OK, logsBytes > 0 ? "Clear" : null,
                () -> {
                    clearDirContents(SandboxPaths.logsDir(this));
                    toastDone("Cleared old logs");
                });
        if (legacyQemuBytes > 0) {
            addItemCard("Old v6.0 QEMU Copies",
                    "Unused legacy /files/qemu_engine/ files (QEMU is built-in now).",
                    legacyQemuBytes, UiKit.WARN, "Remove",
                    () -> {
                        int n = EnginePackManager.cleanLegacyQemuCopies(this);
                        toastDone("Removed " + n + " legacy QEMU file(s)");
                    });
        }

        // Big optional savings (ISO/ESD + backups)
        body.addView(UiKit.sectionHeader(this, "Optional Big Cleanup (Confirm First)"));
        String isoHint = winInstalled
                ? "Windows is already installed on C:! Deleting the old " + isoCount + " ISO/ESD file(s) frees huge space safely."
                : isoCount + " image file(s). Keep if you still need to install Windows.";
        addItemCard("Imported ISO / ESD Images",
                isoHint, isoBytes, winInstalled && isoBytes > 0 ? UiKit.WARN : UiKit.MUTED,
                isoBytes > 0 ? "Manage / Delete" : null,
                () -> {
                    if (winInstalled) confirmDeleteIsos(isoBytes, isoCount);
                    else startActivity(new Intent(this, IsoManagerActivity.class));
                });
        addItemCard("Backups Folder",
                "Saved desktop/disk backups inside /backups/.",
                backupsBytes, UiKit.MUTED, backupsBytes > 0 ? "Delete All" : null,
                () -> confirmDeleteBackups(backupsBytes));

        // Protected folders (cannot accidentally delete)
        body.addView(UiKit.sectionHeader(this, "Protected (Never Auto-Deleted)"));
        addProtectedCard("Windows C: Drive (Installed OS)",
                "Unpacked Windows 11 system files & installed apps (~8–10 GB is normal).", rootfsBytes);
        addProtectedCard("Shared D: Drive (Your Files)",
                "Desktop, Downloads, Documents, Pictures, Music & Videos.", sharedBytes);
        addProtectedCard("QEMU Virtual Disks (Mode B)",
                "Manage or remove individual disks safely inside Disk Manager.", disksBytes);
    }

    private void addItemCard(String title, String desc, long bytes, int badgeColor, String btnText, Runnable action) {
        LinearLayout c = UiKit.card(this);
        LinearLayout r = UiKit.row(this);
        r.addView(UiKit.text(this, title, 14, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(UiKit.badge(this, UiKit.formatBytes(bytes), bytes > 0 ? badgeColor : UiKit.SURFACE_ALT));
        c.addView(r);
        c.addView(UiKit.text(this, desc, 11, UiKit.MUTED, false));
        if (btnText != null) {
            Button b = UiKit.secondaryButton(this, btnText);
            b.setOnClickListener(v -> action.run());
            c.addView(b);
        }
        body.addView(c);
    }

    private void addProtectedCard(String title, String desc, long bytes) {
        LinearLayout c = UiKit.card(this);
        LinearLayout r = UiKit.row(this);
        r.addView(UiKit.text(this, title, 13, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(UiKit.badge(this, UiKit.formatBytes(bytes), UiKit.SURFACE_ALT));
        c.addView(r);
        c.addView(UiKit.text(this, desc, 11, UiKit.MUTED, false));
        body.addView(c);
    }

    private void cleanSafeJunk() {
        new Thread(() -> {
            clearDirContents(getCacheDir());
            if (getExternalCacheDir() != null) clearDirContents(getExternalCacheDir());
            for (File f : findPartialFiles()) f.delete();
            clearDirContents(SandboxPaths.logsDir(this));
            EnginePackManager.cleanLegacyQemuCopies(this);
            runOnUiThread(() -> {
                Toast.makeText(this, "Safe junk cleaned! Refreshing...", Toast.LENGTH_SHORT).show();
                scanAndRender();
            });
        }, "ppcx-clean-safe").start();
    }

    private void confirmDeleteIsos(long bytes, int count) {
        new AlertDialog.Builder(this)
                .setTitle("Delete " + count + " ISO / ESD file(s)?")
                .setMessage("This frees " + UiKit.formatBytes(bytes) + ".\n\n"
                        + "Windows is already installed on C:, so your Windows desktop, apps, and files stay completely safe. "
                        + "Only delete if you don't plan to reinstall Windows from this ISO later.")
                .setPositiveButton("Delete ISOs", (d, w) -> {
                    clearDirContents(SandboxPaths.isosDir(this));
                    toastDone("Deleted old ISO/ESD files (" + UiKit.formatBytes(bytes) + " freed)");
                })
                .setNeutralButton("Open ISO Manager", (d, w) ->
                        startActivity(new Intent(this, IsoManagerActivity.class)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmDeleteBackups(long bytes) {
        new AlertDialog.Builder(this)
                .setTitle("Delete all backups?")
                .setMessage("Removes " + UiKit.formatBytes(bytes) + " from /backups/. Your live Windows PC stays untouched.")
                .setPositiveButton("Delete", (d, w) -> {
                    clearDirContents(SandboxPaths.backupsDir(this));
                    toastDone("Cleared backups folder");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void toastDone(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        scanAndRender();
    }

    private List<File> findPartialFiles() {
        List<File> out = new ArrayList<>();
        File[] dirs = {
                SandboxPaths.isosDir(this),
                SandboxPaths.machinesDir(this),
                SandboxPaths.firmwareDir(this),
                new File(getFilesDir(), "qemu_engine")
        };
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File[] files = d.listFiles();
            if (files == null) continue;
            for (File f : files) {
                String n = f.getName().toLowerCase();
                if (f.isFile() && (n.endsWith(".part") || n.endsWith(".tmp") || n.endsWith(".download"))) {
                    out.add(f);
                }
            }
        }
        return out;
    }

    private List<File> listRegularFiles(File dir, boolean includePart) {
        List<File> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (!f.isFile()) continue;
            String n = f.getName().toLowerCase();
            if (!includePart && (n.endsWith(".part") || n.endsWith(".tmp"))) continue;
            out.add(f);
        }
        return out;
    }

    private long dirSize(File f) {
        if (f == null || !f.exists()) return 0;
        if (f.isFile()) return f.length();
        long sum = 0;
        File[] list = f.listFiles();
        if (list != null) {
            for (File c : list) sum += dirSize(c);
        }
        return sum;
    }

    private void clearDirContents(File dir) {
        if (dir == null || !dir.isDirectory()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File c : list) deleteRec(c);
    }

    private void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] list = f.listFiles();
            if (list != null) {
                for (File c : list) deleteRec(c);
            }
        }
        f.delete();
    }
}
