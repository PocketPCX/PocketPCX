package com.pocketpcx.desktop.storage;

import android.content.Context;
import android.content.SharedPreferences;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.json.JSONObject;

/**
 * Quick Backup & Restore for PocketPCX display/app preferences, Desktop shortcuts, and app metadata.
 * Deliberately skips multi-GB Windows system files so backups finish in seconds.
 */
public final class QuickBackupManager {
    private static final int MAX_ENTRIES = 2048;
    private static final long MAX_BYTES = 128L * 1024L * 1024L;

    private QuickBackupManager() {}

    public static List<File> listBackups(Context ctx) {
        List<File> out = new ArrayList<>();
        File[] files = SandboxPaths.backupsDir(ctx).listFiles();
        if (files == null) return out;
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        for (File f : files) {
            if (f.isFile() && f.getName().endsWith(".zip")) out.add(f);
        }
        return out;
    }

    public static String createBackup(Context ctx) {
        String ts = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date());
        File out = new File(SandboxPaths.backupsDir(ctx), "PocketPCX-backup-" + ts + ".zip");
        long[] total = {0L};
        int[] count = {0};
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
            // 1. Display & desktop preferences
            SharedPreferences sp = ctx.getSharedPreferences("pocketpcx_display", Context.MODE_PRIVATE);
            JSONObject prefs = new JSONObject();
            for (Map.Entry<String, ?> e : sp.getAll().entrySet()) {
                prefs.put(e.getKey(), e.getValue());
            }
            byte[] pb = prefs.toString(2).getBytes("UTF-8");
            zos.putNextEntry(new ZipEntry("prefs/pocketpcx_display.json"));
            zos.write(pb);
            zos.closeEntry();
            count[0]++;
            total[0] += pb.length;

            // 2. Shared D: Desktop shortcuts / small files
            addDir(zos, new File(SandboxPaths.sharedDDir(ctx), "Desktop"), "shared_desktop/", total, count);

            // 3. Windows Public Desktop shortcuts (if rootfs installed)
            File pubDesk = new File(SandboxPaths.rootfsDir(ctx), "Users/Public/Desktop");
            if (pubDesk.isDirectory()) addDir(zos, pubDesk, "win_public_desktop/", total, count);

            // 4. App catalog metadata (skip big downloaded installers)
            File appData = new File(SandboxPaths.rootfsDir(ctx), "ProgramData/PocketPCX");
            if (appData.isDirectory()) {
                File[] files = appData.listFiles();
                if (files != null) {
                    for (File f : files) {
                        if (f.isFile() && (f.getName().endsWith(".done") || f.getName().endsWith(".cmd"))) {
                            addFile(zos, f, "app_meta/" + f.getName(), total, count);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            out.delete();
            return "ERROR: " + t.getMessage();
        }
        String sha = NativeCore.sha256File(out.getAbsolutePath());
        String shortSha = sha != null && sha.length() >= 12 ? sha.substring(0, 12) : "n/a";
        return "Backup saved: " + out.getName() + " (" + count[0] + " files, SHA-256 " + shortSha + "...)";
    }

    public static String restoreBackup(Context ctx, File zipFile) {
        if (zipFile == null || !zipFile.isFile()) return "ERROR: Backup file missing.";
        int entries = 0;
        long total = 0L;
        byte[] buf = new byte[32768];
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zipFile))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                if (++entries > MAX_ENTRIES) return "ERROR: Backup exceeds entry limit.";
                String raw = e.getName().replace('\\', '/');
                if (raw.contains("../") || raw.startsWith("/")) return "ERROR: Unsafe path in backup ZIP.";

                if ("prefs/pocketpcx_display.json".equals(raw)) {
                    StringBuilder sb = new StringBuilder();
                    int n;
                    while ((n = zis.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_BYTES) return "ERROR: Backup exceeds size limit.";
                        sb.append(new String(buf, 0, n, "UTF-8"));
                    }
                    JSONObject o = new JSONObject(sb.toString());
                    SharedPreferences.Editor ed = ctx.getSharedPreferences("pocketpcx_display", Context.MODE_PRIVATE).edit();
                    java.util.Iterator<String> it = o.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        Object v = o.get(k);
                        if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
                        else if (v instanceof Integer) ed.putInt(k, (Integer) v);
                        else if (v instanceof Number) ed.putFloat(k, ((Number) v).floatValue());
                        else if (v instanceof String) ed.putString(k, (String) v);
                    }
                    ed.apply();
                } else {
                    File baseDir = null;
                    String rel = null;
                    if (raw.startsWith("shared_desktop/")) {
                        baseDir = new File(SandboxPaths.sharedDDir(ctx), "Desktop");
                        rel = raw.substring("shared_desktop/".length());
                    } else if (raw.startsWith("win_public_desktop/")) {
                        baseDir = new File(SandboxPaths.rootfsDir(ctx), "Users/Public/Desktop");
                        rel = raw.substring("win_public_desktop/".length());
                    } else if (raw.startsWith("app_meta/")) {
                        baseDir = new File(SandboxPaths.rootfsDir(ctx), "ProgramData/PocketPCX");
                        rel = raw.substring("app_meta/".length());
                    }
                    if (baseDir == null || rel == null || rel.isEmpty()) continue;
                    baseDir.mkdirs();
                    File out = new File(baseDir, rel);
                    if (!out.getCanonicalPath().startsWith(baseDir.getCanonicalPath() + File.separator)) {
                        return "ERROR: Path traversal blocked in backup ZIP.";
                    }
                    File parent = out.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) {
                            total += n;
                            if (total > MAX_BYTES) return "ERROR: Backup exceeds size limit.";
                            fos.write(buf, 0, n);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            return "ERROR: " + t.getMessage();
        }
        return "Restored " + entries + " item(s) from " + zipFile.getName();
    }

    private static void addDir(ZipOutputStream zos, File dir, String prefix, long[] total, int[] count) throws Exception {
        if (dir == null || !dir.isDirectory()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (count[0] >= MAX_ENTRIES || total[0] >= MAX_BYTES) return;
            if (f.isDirectory()) {
                addDir(zos, f, prefix + f.getName() + "/", total, count);
            } else if (f.isFile() && f.length() <= 16L * 1024L * 1024L) {
                addFile(zos, f, prefix + f.getName(), total, count);
            }
        }
    }

    private static void addFile(ZipOutputStream zos, File f, String entryName, long[] total, int[] count) throws Exception {
        if (total[0] + f.length() > MAX_BYTES || count[0] >= MAX_ENTRIES) return;
        zos.putNextEntry(new ZipEntry(entryName));
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) {
                zos.write(buf, 0, n);
                total[0] += n;
            }
        }
        zos.closeEntry();
        count[0]++;
    }
}
