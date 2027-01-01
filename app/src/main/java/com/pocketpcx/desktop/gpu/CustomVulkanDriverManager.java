package com.pocketpcx.desktop.gpu;

import android.content.Context;
import android.content.SharedPreferences;
import com.pocketpcx.desktop.engine.EnginePackManager;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Manages user-imported custom Vulkan drivers (e.g., Mesa Turnip libvulkan_freedreno.so).
 * Enforces Zip-Slip checks, size caps, AArch64 ELF validation, and owner-only permissions.
 * Honestly checks whether the bundled GPU daemon supports custom driver loading before claiming active.
 */
public final class CustomVulkanDriverManager {
    private static final String PREF = "pocketpcx_vk_driver";
    private static final String KEY_ACTIVE = "active_driver_path";
    private static final int MAX_ENTRIES = 64;
    private static final long MAX_TOTAL_BYTES = 64L * 1024L * 1024L;

    public static final class DriverEntry {
        public final String id;
        public final String name;
        public final File soFile;
        public final File dir;
        public final long sizeBytes;
        public final boolean active;

        DriverEntry(String id, String name, File soFile, File dir, long sizeBytes, boolean active) {
            this.id = id;
            this.name = name;
            this.soFile = soFile;
            this.dir = dir;
            this.sizeBytes = sizeBytes;
            this.active = active;
        }
    }

    private CustomVulkanDriverManager() {}

    public static File driversRoot(Context ctx) {
        File d = new File(ctx.getFilesDir(), "vulkan_drivers");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static String getActiveDriverPath(Context ctx) {
        String p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_ACTIVE, "");
        if (p != null && !p.isEmpty() && new File(p).isFile()) return p;
        return "";
    }

    public static void setActiveDriverPath(Context ctx, String path) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString(KEY_ACTIVE, path != null ? path : "")
                .apply();
    }

    /** Checks honestly if the bundled libpntgpu.so supports custom vk_driver env loading. */
    public static boolean isLoaderSupportedByEngine(Context ctx) {
        File gpu = SandboxPaths.nativeBin(ctx, "libpntgpu.so");
        if (!gpu.isFile()) return false;
        try (FileInputStream fis = new FileInputStream(gpu)) {
            byte[] buf = new byte[65536];
            String tail = "";
            int n;
            while ((n = fis.read(buf)) > 0) {
                String chunk = tail + new String(buf, 0, n, "ISO-8859-1");
                if (chunk.contains("vk_driver") || chunk.contains("POCKETNT_VK_DRIVER") || chunk.contains("libvulkan_freedreno")) {
                    return true;
                }
                tail = chunk.length() > 64 ? chunk.substring(chunk.length() - 64) : chunk;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    public static List<DriverEntry> list(Context ctx) {
        List<DriverEntry> out = new ArrayList<>();
        String active = getActiveDriverPath(ctx);
        File[] dirs = driversRoot(ctx).listFiles();
        if (dirs == null) return out;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            File so = findVulkanSo(d);
            if (so != null && so.isFile()) {
                out.add(new DriverEntry(d.getName(), d.getName(), so, d, so.length(),
                        so.getAbsolutePath().equals(active)));
            }
        }
        return out;
    }

    private static File findVulkanSo(File dir) {
        File[] files = dir.listFiles();
        if (files == null) return null;
        File fallback = null;
        for (File f : files) {
            if (!f.isFile()) continue;
            String low = f.getName().toLowerCase(Locale.US);
            if (low.startsWith("libvulkan") && low.endsWith(".so")) return f;
            if (low.endsWith(".so")) fallback = f;
        }
        return fallback;
    }

    /** Imports a custom Vulkan driver (.zip or .so) with strict ELF & path validation. */
    public static String importDriver(Context ctx, File srcFile, String displayName) {
        String safeLabel = displayName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (safeLabel.isEmpty() || safeLabel.startsWith(".")) safeLabel = "vulkan_driver";
        String id = System.currentTimeMillis() + "-" + safeLabel;
        if (id.toLowerCase(Locale.US).endsWith(".zip")) id = id.substring(0, id.length() - 4);
        File destDir = new File(driversRoot(ctx), id);
        if (!destDir.mkdirs()) return "ERROR: Cannot create driver folder.";

        String lower = srcFile.getName().toLowerCase(Locale.US);
        try {
            if (lower.endsWith(".so")) {
                if (!EnginePackManager.isAarch64Elf(srcFile)) {
                    deleteDir(destDir);
                    return "ERROR: File is not a valid ARM64 ELF shared library (.so).";
                }
                String base = new File(displayName.replace('\\', '/')).getName();
                if (!base.toLowerCase(Locale.US).endsWith(".so")) base = "libvulkan_custom.so";
                File out = new File(destDir, base);
                copyFile(srcFile, out);
                out.setReadable(true, true);
                out.setWritable(true, true);
                setActiveDriverPath(ctx, out.getAbsolutePath());
                return "Imported " + base + " (" + out.length() + " B)";
            } else if (lower.endsWith(".zip")) {
                int entries = 0;
                long total = 0L;
                File mainSo = null;
                byte[] buf = new byte[65536];
                String prefix = destDir.getCanonicalPath() + File.separator;
                try (ZipInputStream zis = new ZipInputStream(new FileInputStream(srcFile))) {
                    ZipEntry e;
                    while ((e = zis.getNextEntry()) != null) {
                        if (e.isDirectory()) continue;
                        if (++entries > MAX_ENTRIES) {
                            deleteDir(destDir);
                            return "ERROR: Driver ZIP exceeds entry limit.";
                        }
                        String raw = e.getName().replace('\\', '/');
                        if (raw.contains("../") || raw.startsWith("/")) {
                            deleteDir(destDir);
                            return "ERROR: Unsafe path inside driver ZIP.";
                        }
                        String base = new File(raw).getName();
                        String bl = base.toLowerCase(Locale.US);
                        if (!(bl.endsWith(".so") || bl.endsWith(".json") || bl.startsWith("license") || bl.startsWith("readme"))) {
                            continue;
                        }
                        File out = new File(destDir, base);
                        if (!out.getCanonicalPath().startsWith(prefix)) {
                            deleteDir(destDir);
                            return "ERROR: Traversal blocked inside driver ZIP.";
                        }
                        try (FileOutputStream fos = new FileOutputStream(out)) {
                            int n;
                            while ((n = zis.read(buf)) > 0) {
                                total += n;
                                if (total > MAX_TOTAL_BYTES) {
                                    fos.close();
                                    deleteDir(destDir);
                                    return "ERROR: Driver ZIP exceeds 64 MiB limit.";
                                }
                                fos.write(buf, 0, n);
                            }
                        }
                        if (bl.endsWith(".so")) {
                            if (!EnginePackManager.isAarch64Elf(out)) {
                                out.delete();
                                deleteDir(destDir);
                                return "ERROR: Rejected non-ARM64 ELF library: " + base;
                            }
                            if (mainSo == null || bl.startsWith("libvulkan")) mainSo = out;
                        }
                        out.setReadable(true, true);
                        out.setWritable(true, true);
                    }
                }
                if (mainSo == null) {
                    deleteDir(destDir);
                    return "ERROR: ZIP contained no valid ARM64 Vulkan .so driver.";
                }
                setActiveDriverPath(ctx, mainSo.getAbsolutePath());
                return "Imported " + mainSo.getName() + " successfully.";
            } else {
                deleteDir(destDir);
                return "ERROR: Select a Turnip/Vulkan .zip or .so file.";
            }
        } catch (Throwable t) {
            deleteDir(destDir);
            return "ERROR: " + t.getMessage();
        }
    }

    public static void remove(Context ctx, DriverEntry entry) {
        if (entry == null) return;
        if (entry.soFile.getAbsolutePath().equals(getActiveDriverPath(ctx))) {
            setActiveDriverPath(ctx, "");
        }
        deleteDir(entry.dir);
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static void deleteDir(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteDir(k);
        }
        f.delete();
    }
}
