package com.pocketpcx.desktop.security;

import android.content.Context;
import java.io.File;

/** Canonical app-sandbox directory layout for PocketPC X. No root required. */
public final class SandboxPaths {
    private SandboxPaths() {}

    public static File root(Context ctx) {
        File ext = ctx.getExternalFilesDir(null);
        return ext != null ? ext : ctx.getFilesDir();
    }

    public static File machinesDir(Context ctx)   { return ensure(new File(root(ctx), "machines")); }
    public static File isosDir(Context ctx)       { return ensure(new File(root(ctx), "isos")); }
    public static File firmwareDir(Context ctx)   { return ensure(new File(root(ctx), "firmware")); }
    public static File sharedDDir(Context ctx)    { return ensure(new File(root(ctx), "shared_d")); }
    public static File libraryDir(Context ctx)    { return ensure(new File(root(ctx), "library")); }
    public static File backupsDir(Context ctx)    { return ensure(new File(root(ctx), "backups")); }
    public static File qemuEngineDir(Context ctx) { return ensure(new File(ctx.getFilesDir(), "qemu_engine")); }
    public static File logsDir(Context ctx)       { return ensure(new File(root(ctx), "logs")); }
    public static File rootfsDir(Context ctx)     { return ensure(new File(ctx.getFilesDir(), "rootfs")); }
    public static File guestAssetsDir(Context ctx){ return ensure(new File(ctx.getFilesDir(), "guest_assets")); }

    public static File nativeBin(Context ctx, String name) {
        return new File(ctx.getApplicationInfo().nativeLibraryDir, name);
    }

    public static boolean hasPocketNtKernel(Context ctx) {
        File f = nativeBin(ctx, "libpocketnt.so");
        return f.exists() && f.canExecute();
    }

    public static boolean isArmArch(String arch) {
        return arch != null && (arch.contains("aarch64") || arch.contains("arm64"));
    }

    public static boolean hasQemuBinary(Context ctx, String arch) {
        File f = resolveQemuBinary(ctx, arch);
        return f.exists() && f.canExecute();
    }

    public static File resolveQemuBinary(Context ctx, String arch) {
        boolean isArm = isArmArch(arch);
        String libName = isArm ? "libqemu-system-aarch64.so" : "libqemu-system-x86_64.so";
        File bundled = nativeBin(ctx, libName);
        if (bundled.exists() && bundled.canExecute()) return bundled;
        String binName = isArm ? "qemu-system-aarch64" : "qemu-system-x86_64";
        File internal = new File(qemuEngineDir(ctx), binName);
        if (internal.exists()) return internal;
        // Legacy fallback for previously imported packs on externalFilesDir
        File legacy = new File(new File(root(ctx), "qemu_engine"), binName);
        return legacy.exists() ? legacy : internal;
    }

    public static File resolveQemuImg(Context ctx) {
        File bundled = nativeBin(ctx, "libqemu-img.so");
        if (bundled.exists() && bundled.canExecute()) return bundled;
        return new File(qemuEngineDir(ctx), "qemu-img");
    }

    public static void ensureAll(Context ctx) {
        machinesDir(ctx); isosDir(ctx); firmwareDir(ctx); sharedDDir(ctx);
        libraryDir(ctx); backupsDir(ctx); qemuEngineDir(ctx); logsDir(ctx);
        rootfsDir(ctx); guestAssetsDir(ctx);
        // Ensure standard Windows-like shared D: folders exist.
        ensure(new File(sharedDDir(ctx), "Desktop"));
        ensure(new File(sharedDDir(ctx), "Downloads"));
        ensure(new File(sharedDDir(ctx), "Documents"));
        ensure(new File(sharedDDir(ctx), "Pictures"));
        ensure(new File(sharedDDir(ctx), "Music"));
        ensure(new File(sharedDDir(ctx), "Videos"));
    }

    private static File ensure(File d) {
        if (!d.exists()) d.mkdirs();
        return d;
    }
}
