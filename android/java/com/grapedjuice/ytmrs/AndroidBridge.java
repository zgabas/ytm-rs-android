package com.grapedjuice.ytmrs;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.webkit.CookieManager;

public final class AndroidBridge {
    static {
        try {
            System.loadLibrary("ytm_rs");
        } catch (UnsatisfiedLinkError e) {
            android.util.Log.e("AndroidBridge", "Failed to load libytm_rs.so", e);
        }
    }

    private AndroidBridge() {}

    public static native void nativeOnLoginResult(long callbackId, int status, String value);
    public static native void nativeOnMediaEvent(int kind, long arg);

    public static float[] getSystemInsetsDp(Context context) {
        DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float density = dm.density > 0f ? dm.density : 1f;

        int topPx = 0;
        int bottomPx = 0;

        Resources res = context.getResources();
        int statusId = res.getIdentifier("status_bar_height", "dimen", "android");
        if (statusId > 0) {
            topPx = res.getDimensionPixelSize(statusId);
        }
        int navId = res.getIdentifier("navigation_bar_height", "dimen", "android");
        if (navId > 0) {
            bottomPx = res.getDimensionPixelSize(navId);
        }

        // Most modern Android devices use gesture navigation (~16-24dp pill) or 3-button nav (~48dp);
        // cap bottom inset so gesture-nav devices keep comfortable space without wasting half a bar.
        float topDp = topPx / density;
        float bottomDp = Math.min(bottomPx / density, 48.0f);
        return new float[] { topDp, bottomDp };
    }

    public static void openLoginWebView(
            Context context,
            long callbackId,
            String url,
            String homeUrl,
            String cookieName,
            String title
    ) {
        Intent intent = new Intent(context, LoginWebViewActivity.class);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        intent.putExtra(LoginWebViewActivity.EXTRA_CALLBACK_ID, callbackId);
        intent.putExtra(LoginWebViewActivity.EXTRA_URL, url);
        intent.putExtra(LoginWebViewActivity.EXTRA_HOME_URL, homeUrl);
        intent.putExtra(LoginWebViewActivity.EXTRA_COOKIE_NAME, cookieName);
        intent.putExtra(LoginWebViewActivity.EXTRA_TITLE, title);
        context.startActivity(intent);
    }

    public static void clearWebViewCookies() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable ignored) {
        }
    }

    public static void updateMediaMetadata(
            Context context,
            String title,
            String artist,
            String album,
            String coverPath,
            long durationMs
    ) {
        MediaPlaybackService.updateMetadata(context, title, artist, album, coverPath, durationMs);
    }

    public static void updateMediaCover(Context context, String coverPath) {
        MediaPlaybackService.updateCover(context, coverPath);
    }

    public static void updateMediaPlayback(
            Context context,
            boolean playing,
            boolean loading,
            long positionMs,
            long durationMs,
            boolean liked
    ) {
        MediaPlaybackService.updatePlayback(context, playing, loading, positionMs, durationMs, liked);
    }

    public static void setMediaEnabled(Context context, boolean enabled) {
        MediaPlaybackService.setEnabled(context, enabled);
    }

    public static void stopMediaService(Context context) {
        MediaPlaybackService.stopService(context);
    }

    /**
     * Launch Android's package installer for a verified APK under app storage.
     * Returns 0 when the installer UI started, 1 when unknown-sources permission
     * was opened first, or -1 on error.
     */
    public static int installApk(Context context, String apkPath) {
        try {
            if (apkPath == null || apkPath.isEmpty()) {
                return -1;
            }
            java.io.File apk = new java.io.File(apkPath);
            if (!apk.isFile()) {
                return -1;
            }
            ApkProvider.setApkFile(apk);
            if (Build.VERSION.SDK_INT >= 26 && !context.getPackageManager().canRequestPackageInstalls()) {
                Intent perm = new Intent(
                        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + context.getPackageName())
                );
                perm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(perm);
                return 1;
            }
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(
                    Uri.parse("content://com.grapedjuice.ytmrs.apkprovider/ytm-rs-universal.apk"),
                    "application/vnd.android.package-archive"
            );
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            context.startActivity(intent);
            return 0;
        } catch (Throwable e) {
            android.util.Log.e("AndroidBridge", "installApk failed", e);
            return -1;
        }
    }
}
