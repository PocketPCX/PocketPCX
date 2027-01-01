package com.pocketpcx.desktop.core;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Safe Android Storage Access Framework utilities preserving filenames and preventing path traversal. */
public final class SafUtils {
    public interface CopyProgress {
        void onBytes(long copiedBytes);
    }

    private SafUtils() {}

    public static String resolveDisplayName(Context ctx, Uri uri, String fallback) {
        String name = null;
        try (Cursor c = ctx.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = c.getString(idx);
            }
        } catch (Throwable ignored) {}
        if (name == null || name.trim().isEmpty()) {
            String seg = uri.getLastPathSegment();
            if (seg != null && !seg.trim().isEmpty()) name = seg;
        }
        return sanitizeFileName(name != null ? name : fallback, fallback);
    }

    public static String sanitizeFileName(String raw, String fallback) {
        if (raw == null) return fallback;
        String base = raw.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[\\p{Cntrl}:*?\"<>|]", "_").trim();
        if (base.isEmpty() || base.equals(".") || base.equals("..")) return fallback;
        return base;
    }

    public static File uniqueFile(File dir, String fileName) {
        File f = new File(dir, fileName);
        if (!f.exists()) return f;
        int dot = fileName.lastIndexOf('.');
        String stem = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File cand = new File(dir, stem + " (" + i + ")" + ext);
            if (!cand.exists()) return cand;
        }
        return new File(dir, stem + "_" + System.currentTimeMillis() + ext);
    }

    public static long copyFromUri(Context ctx, Uri uri, File dest, CopyProgress cb) throws Exception {
        long copied = 0, last = 0;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(dest)) {
            if (in == null) throw new IllegalStateException("Cannot open input stream for URI");
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                copied += n;
                if (cb != null) {
                    long now = System.currentTimeMillis();
                    if (now - last >= 250) {
                        last = now;
                        cb.onBytes(copied);
                    }
                }
            }
            out.getFD().sync();
        }
        return copied;
    }

    public static long copyToUri(Context ctx, File src, Uri destUri, CopyProgress cb) throws Exception {
        long copied = 0, last = 0;
        try (FileInputStream in = new FileInputStream(src);
             OutputStream out = ctx.getContentResolver().openOutputStream(destUri)) {
            if (out == null) throw new IllegalStateException("Cannot open output stream for URI");
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                copied += n;
                if (cb != null) {
                    long now = System.currentTimeMillis();
                    if (now - last >= 250) {
                        last = now;
                        cb.onBytes(copied);
                    }
                }
            }
            out.flush();
        }
        return copied;
    }
}
