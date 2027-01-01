package com.pocketpcx.desktop.updates;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Zero-dependency read-only ContentProvider that safely exposes downloaded
 * update APKs inside cacheDir/updates/ to Android's package installer.
 */
public final class UpdateApkProvider extends ContentProvider {
    public static final String AUTHORITY = "com.pocketpcx.desktop.updateprovider";
    private static final String SUBDIR = "updates";
    private static final String APK_MIME = "application/vnd.android.package-archive";

    public static File updatesDir(Context ctx) {
        File d = new File(ctx.getCacheDir(), SUBDIR);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static Uri uriForApk(File apkFile) {
        return new Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(SUBDIR)
                .appendPath(apkFile.getName())
                .build();
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    private File resolveSafeApk(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null || uri == null) throw new FileNotFoundException("Missing context or URI");
        String seg = uri.getLastPathSegment();
        if (seg == null || seg.contains("/") || seg.contains("\\") || seg.contains("..") || !seg.endsWith(".apk")) {
            throw new FileNotFoundException("Invalid update APK name");
        }
        try {
            File base = updatesDir(ctx).getCanonicalFile();
            File target = new File(base, seg).getCanonicalFile();
            String basePath = base.getPath() + File.separator;
            if (!target.getPath().startsWith(basePath) || !target.isFile()) {
                throw new FileNotFoundException("Update APK not found");
            }
            return target;
        } catch (IOException e) {
            throw new FileNotFoundException(e.getMessage());
        }
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !mode.equals("r")) {
            throw new SecurityException("Read-only provider");
        }
        return ParcelFileDescriptor.open(resolveSafeApk(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return APK_MIME;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        try {
            File f = resolveSafeApk(uri);
            String[] cols = (projection != null && projection.length > 0)
                    ? projection
                    : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            MatrixCursor mc = new MatrixCursor(cols, 1);
            Object[] row = new Object[cols.length];
            for (int i = 0; i < cols.length; i++) {
                if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
                else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
                else row[i] = null;
            }
            mc.addRow(row);
            return mc;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) { throw new UnsupportedOperationException(); }
}
