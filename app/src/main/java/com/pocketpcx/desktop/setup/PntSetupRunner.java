package com.pocketpcx.desktop.setup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;

import com.pocketpcx.desktop.security.SandboxPaths;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Correct wrapper for PocketNT's {@code libpntsetup.so} CLI (see engine/pocketnt/setup/main.cpp):
 * - {@code libpntsetup.so list IMAGE} -> tab-separated: index, id, name, lang, arch, build, kind
 * - {@code libpntsetup.so install IMAGE EDITION_INDEX OUT} -> streams total/done/packed/error/ok
 */
public final class PntSetupRunner {
    public static final int ARCH_X64 = 9;
    public static final int ARCH_ARM64 = 12;

    public static final class Edition {
        public final int index;
        public final String id;
        public final String name;
        public final String language;
        public final int arch;
        public final int build;
        public final String kind;

        public Edition(int index, String id, String name, String language, int arch, int build, String kind) {
            this.index = index;
            this.id = id;
            this.name = name;
            this.language = language;
            this.arch = arch;
            this.build = build;
            this.kind = kind;
        }

        public boolean isDesktopWindows() {
            String k = kind != null ? kind.toLowerCase(java.util.Locale.US) : "";
            String n = name != null ? name.toLowerCase(java.util.Locale.US) : "";
            String i = id != null ? id.toLowerCase(java.util.Locale.US) : "";
            if (k.contains("windowspe") || k.contains("winpe")) return false;
            if (n.contains("windows pe") || n.contains("windows setup") || n.contains("winpe")) return false;
            if (i.contains("windowspe") || i.contains("winpe") || i.contains("winsetup")) return false;
            return true;
        }

        public boolean isRecommended() {
            String n = name != null ? name.toLowerCase(java.util.Locale.US) : "";
            return isDesktopWindows() && (n.contains("pro") || (n.contains("home") && !n.contains("single language")));
        }

        public String displayLabel() {
            String archStr = arch == ARCH_ARM64 ? "ARM64" : (arch == ARCH_X64 ? "x64" : "arch " + arch);
            String base = (name.isEmpty() ? id : name) + " (" + archStr + ")";
            if (!isDesktopWindows()) return base + " — Setup Only";
            if (isRecommended()) return base + "  ★ Recommended";
            return base;
        }
    }

    public interface InstallListener {
        void onLog(String line);
        void onProgress(long doneBytes, long totalBytes);
        void onDone();
        void onError(String message);
    }

    private PntSetupRunner() {}

    /** Parses tab-separated lines emitted by {@code libpntsetup.so list IMAGE}. */
    public static List<Edition> parseEditions(List<String> lines) {
        List<Edition> out = new ArrayList<>();
        for (String line : lines) {
            if (line == null || line.trim().isEmpty() || line.startsWith("error ")) continue;
            String[] f = line.split("\t", -1);
            if (f.length < 5) continue;
            try {
                int idx = Integer.parseInt(f[0].trim());
                String id = f[1].trim();
                String name = f[2].trim();
                String lang = f[3].trim();
                int arch = Integer.parseInt(f[4].trim());
                int build = f.length > 5 && !f[5].trim().isEmpty() ? Integer.parseInt(f[5].trim()) : 0;
                String kind = f.length > 6 ? f[6].trim() : "";
                out.add(new Edition(idx, id, name, lang, arch, build, kind));
            } catch (NumberFormatException ignored) { }
        }
        return out;
    }

    public static List<Edition> filterArm64(List<Edition> all) {
        List<Edition> arm = new ArrayList<>();
        for (Edition e : all) {
            if (e.arch == ARCH_ARM64) arm.add(e);
        }
        return arm;
    }

    /** Returns only full Windows desktop ARM64 editions (excludes Windows PE & Windows Setup which show black/setup screens). */
    public static List<Edition> filterDesktopArm64(List<Edition> all) {
        List<Edition> desk = new ArrayList<>();
        for (Edition e : all) {
            if (e.arch == ARCH_ARM64 && e.isDesktopWindows()) desk.add(e);
        }
        return desk;
    }

    /** Lists editions inside an ESD/WIM/ISO; throws IllegalStateException with exact error text on failure. */
    public static List<Edition> listEditions(Context ctx, File image) throws Exception {
        File setupBin = SandboxPaths.nativeBin(ctx, "libpntsetup.so");
        if (!setupBin.exists() || !setupBin.canExecute()) {
            throw new IllegalStateException("Setup engine (libpntsetup.so) is missing.");
        }
        if (image == null || !image.isFile()) {
            throw new IllegalStateException("Image file not found: " + (image == null ? "(null)" : image.getName()));
        }
        ProcessBuilder pb = new ProcessBuilder(setupBin.getAbsolutePath(), "list", image.getAbsolutePath())
                .redirectErrorStream(true);
        pb.environment().put("TMPDIR", ctx.getCacheDir().getAbsolutePath());
        Process p = pb.start();
        List<String> lines = new ArrayList<>();
        String errorLine = null;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                line = sanitizeBrand(line);
                lines.add(line);
                if (line.startsWith("error ")) errorLine = line.substring(6).trim();
            }
        }
        int rc = p.waitFor();
        if (rc != 0) {
            String detail = errorLine != null ? errorLine : (!lines.isEmpty() ? lines.get(lines.size() - 1) : "exit code " + rc);
            throw new IllegalStateException(detail);
        }
        List<Edition> editions = parseEditions(lines);
        if (editions.isEmpty()) {
            throw new IllegalStateException("No installable Windows editions found in " + image.getName());
        }
        return editions;
    }

    /**
     * Prompts the user to pick a full desktop ARM64 edition (Home / Home SL / Pro).
     * Excludes Windows PE and Windows Setup so users don't accidentally install a non-desktop image.
     */
    public static void pickArm64Edition(Activity act, File image,
                                        java.util.function.Consumer<Edition> onPicked,
                                        java.util.function.Consumer<String> onError) {
        new Thread(() -> {
            try {
                List<Edition> all = listEditions(act, image);
                List<Edition> arm = filterArm64(all);
                if (arm.isEmpty()) {
                    act.runOnUiThread(() -> onError.accept(
                            "This image contains no ARM64 edition (found " + all.size()
                                    + " non-ARM64 edition(s)). Mode A requires Windows 11 ARM64. "
                                    + "Use Mode B (QEMU x86_64) for x64/x86 ISOs."));
                    return;
                }
                List<Edition> desktop = filterDesktopArm64(all);
                if (desktop.isEmpty()) {
                    act.runOnUiThread(() -> onError.accept(
                            "This file only contains Windows PE / Windows Setup (not a full Windows desktop).\n"
                                    + "Please download or import the official Windows 11 ARM64 ESD/ISO containing Home or Pro."));
                    return;
                }
                if (desktop.size() == 1) {
                    Edition only = desktop.get(0);
                    act.runOnUiThread(() -> onPicked.accept(only));
                    return;
                }
                String[] labels = new String[desktop.size()];
                for (int i = 0; i < desktop.size(); i++) labels[i] = desktop.get(i).displayLabel();
                act.runOnUiThread(() -> new AlertDialog.Builder(act)
                        .setTitle("Select Full Windows Edition")
                        .setItems(labels, (d, which) -> onPicked.accept(desktop.get(which)))
                        .setNegativeButton("Cancel", (d, w) -> onError.accept("Cancelled"))
                        .show());
            } catch (Throwable t) {
                String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                act.runOnUiThread(() -> onError.accept(msg));
            }
        }, "PocketPCX-SetupList").start();
    }

    /** Runs {@code libpntsetup.so install IMAGE EDITION_INDEX OUT} with real progress & error parsing. */
    public static void installEdition(Context ctx, File image, Edition edition, File outDir, InstallListener listener) {
        new Thread(() -> {
            try {
                File setupBin = SandboxPaths.nativeBin(ctx, "libpntsetup.so");
                if (!setupBin.exists() || !setupBin.canExecute()) {
                    listener.onError("Setup engine (libpntsetup.so) is missing.");
                    return;
                }
                if (!outDir.exists()) outDir.mkdirs();

                ProcessBuilder pb = new ProcessBuilder(
                        setupBin.getAbsolutePath(),
                        "install",
                        image.getAbsolutePath(),
                        String.valueOf(edition.index),
                        outDir.getAbsolutePath())
                        .redirectErrorStream(true);
                pb.environment().put("TMPDIR", ctx.getCacheDir().getAbsolutePath());
                Process p = pb.start();

                long total = 0;
                String lastError = null;
                String lastLine = null;
                boolean sawOk = false;

                try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        line = sanitizeBrand(line);
                        lastLine = line;
                        if (line.startsWith("total ")) {
                            try {
                                total = Long.parseLong(line.substring(6).trim());
                                listener.onProgress(0, total);
                            } catch (NumberFormatException ignored) { }
                        } else if (line.startsWith("done ")) {
                            try {
                                long done = Long.parseLong(line.substring(5).trim());
                                listener.onProgress(done, total);
                            } catch (NumberFormatException ignored) { }
                        } else if (line.startsWith("packed ")) {
                            listener.onLog("Verifying & packing (" + line.substring(7).trim() + ")...");
                        } else if (line.startsWith("error ")) {
                            lastError = line.substring(6).trim();
                            listener.onLog("Error: " + lastError);
                        } else if (line.equals("ok")) {
                            sawOk = true;
                        } else if (!line.trim().isEmpty()) {
                            listener.onLog(line);
                        }
                    }
                }
                int rc = p.waitFor();
                if (rc == 0 && (sawOk || new File(outDir, "Windows/System32/ntdll.dll").isFile())) {
                    listener.onDone();
                } else {
                    String msg = lastError != null ? lastError
                            : (lastLine != null && !lastLine.trim().isEmpty() ? lastLine : "Installer exited with code " + rc);
                    listener.onError(msg);
                }
            } catch (Throwable t) {
                listener.onError(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            }
        }, "PocketPCX-SetupInstall").start();
    }

    private static String sanitizeBrand(String s) {
        if (s == null) return null;
        return s.replaceAll("(?i)Pocket[ _-]?NT", "PocketPCX");
    }
}
