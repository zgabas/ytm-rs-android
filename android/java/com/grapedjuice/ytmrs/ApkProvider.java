package com.grapedjuice.ytmrs;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

public final class ApkProvider extends ContentProvider {
    private static volatile File sApkFile;

    public static void setApkFile(File file) {
        sApkFile = file;
    }

    private File resolveApkFile() {
        File file = sApkFile;
        if (file != null && file.isFile()) {
            return file;
        }
        if (getContext() != null) {
            File updates = new File(getContext().getFilesDir(), "updates");
            File[] files = updates.listFiles((dir, name) -> name.endsWith(".apk"));
            if (files != null && files.length > 0) {
                File newest = files[0];
                for (File f : files) {
                    if (f.lastModified() > newest.lastModified()) {
                        newest = f;
                    }
                }
                if (newest.isFile()) {
                    return newest;
                }
            }
        }
        return null;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode == null || !mode.contains("r")) {
            throw new FileNotFoundException("Read mode required");
        }
        String path = uri != null ? uri.getPath() : null;
        File file = resolveApkFile();
        if (file == null || !file.isFile() || path == null || !"/ytm-rs-universal.apk".equals(path)) {
            throw new FileNotFoundException("APK not ready");
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File file = resolveApkFile();
        String[] cols = (projection != null && projection.length > 0)
                ? projection
                : new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE };
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) {
                row[i] = "ytm-rs-universal.apk";
            } else if (OpenableColumns.SIZE.equals(cols[i])) {
                row[i] = file != null ? file.length() : 0L;
            }
        }
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
