package com.grapedjuice.ytmrs;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

public final class ApkProvider extends ContentProvider {
    private static volatile File sApkFile;

    public static void setApkFile(File file) {
        sApkFile = file;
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
        File file = sApkFile;
        if (file == null && getContext() != null) {
            File candidate = new File(new File(getContext().getFilesDir(), "updates"), "ytm-rs-universal.apk");
            if (candidate.isFile()) {
                file = candidate;
            }
        }
        if (file == null || !file.isFile() || path == null || !"/ytm-rs-universal.apk".equals(path)) {
            throw new FileNotFoundException("APK not ready");
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        return null;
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
