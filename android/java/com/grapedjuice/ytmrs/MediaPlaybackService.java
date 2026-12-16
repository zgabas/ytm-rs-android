package com.grapedjuice.ytmrs;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MediaPlaybackService extends Service {
    private static final String TAG = "MediaPlaybackService";
    private static final String CHANNEL_ID = "ytm_playback";
    private static final int NOTIF_ID = 4101;

    static final String ACTION_PLAY_PAUSE = "com.grapedjuice.ytmrs.MEDIA_TOGGLE";
    static final String ACTION_NEXT = "com.grapedjuice.ytmrs.MEDIA_NEXT";
    static final String ACTION_PREV = "com.grapedjuice.ytmrs.MEDIA_PREV";
    static final String ACTION_LIKE = "com.grapedjuice.ytmrs.MEDIA_LIKE";
    static final String ACTION_SYNC = "com.grapedjuice.ytmrs.MEDIA_SYNC";
    static final String ACTION_STOP_SERVICE = "com.grapedjuice.ytmrs.MEDIA_STOP";

    private static final int EVT_PLAY = 0;
    private static final int EVT_PAUSE = 1;
    private static final int EVT_TOGGLE = 2;
    private static final int EVT_NEXT = 3;
    private static final int EVT_PREVIOUS = 4;
    private static final int EVT_SEEK_TO = 5;
    private static final int EVT_TOGGLE_LIKE = 6;

    private static final Object LOCK = new Object();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService COVER_EXEC = Executors.newSingleThreadExecutor();

    private static volatile MediaPlaybackService instance;
    private static boolean hasTrack;
    private static String sTitle = "";
    private static String sArtist = "";
    private static String sAlbum = "";
    private static String sCoverPath = "";
    private static String sDecodedCoverPath = "";
    private static Bitmap sCoverBitmap;
    private static long sDurationMs;
    private static long sPositionMs;
    private static boolean sPlaying;
    private static boolean sLoading;
    private static boolean sLiked;
    private static boolean sSessionEnabled = true;

    private MediaSession session;
    private NotificationManager notifManager;
    private boolean isForeground;

    public static void updateMetadata(
            Context context,
            String title,
            String artist,
            String album,
            String coverPath,
            long durationMs
    ) {
        final String pathChanged;
        synchronized (LOCK) {
            hasTrack = !TextUtils.isEmpty(title);
            sTitle = title != null ? title : "";
            sArtist = artist != null ? artist : "";
            sAlbum = album != null ? album : "";
            sDurationMs = Math.max(0L, durationMs);
            String nextPath = coverPath != null ? coverPath : "";
            if (!nextPath.equals(sCoverPath)) {
                sCoverPath = nextPath;
                if (TextUtils.isEmpty(nextPath)) {
                    sDecodedCoverPath = "";
                    sCoverBitmap = null;
                    pathChanged = null;
                } else {
                    pathChanged = nextPath;
                }
            } else {
                pathChanged = null;
            }
        }
        if (pathChanged != null) {
            decodeCoverAsync(context.getApplicationContext(), pathChanged);
        }
        dispatchRefresh(context.getApplicationContext());
    }

    public static void updateCover(Context context, String coverPath) {
        final String next = coverPath != null ? coverPath : "";
        boolean changed;
        synchronized (LOCK) {
            changed = !next.equals(sCoverPath);
            sCoverPath = next;
            if (TextUtils.isEmpty(next)) {
                sDecodedCoverPath = "";
                sCoverBitmap = null;
            }
        }
        if (changed && !TextUtils.isEmpty(next)) {
            decodeCoverAsync(context.getApplicationContext(), next);
        }
        dispatchRefresh(context.getApplicationContext());
    }

    public static void updatePlayback(
            Context context,
            boolean playing,
            boolean loading,
            long positionMs,
            long durationMs,
            boolean liked
    ) {
        boolean shouldAskNotifPerm = false;
        synchronized (LOCK) {
            if (!sPlaying && playing && sSessionEnabled) {
                shouldAskNotifPerm = true;
            }
            sPlaying = playing;
            sLoading = loading;
            sPositionMs = Math.max(0L, positionMs);
            if (durationMs > 0L) {
                sDurationMs = durationMs;
            }
            sLiked = liked;
        }
        if (shouldAskNotifPerm) {
            NotificationPermissionActivity.requestIfNeeded(context);
        }
        dispatchRefresh(context.getApplicationContext());
    }

    public static void setEnabled(Context context, boolean enabled) {
        synchronized (LOCK) {
            sSessionEnabled = enabled;
        }
        Context appCtx = context.getApplicationContext();
        if (!enabled) {
            stopService(appCtx);
        } else {
            dispatchRefresh(appCtx);
        }
    }

    public static void stopService(Context context) {
        synchronized (LOCK) {
            sPlaying = false;
            sLoading = false;
        }
        Context appCtx = context.getApplicationContext();
        MediaPlaybackService svc = instance;
        if (svc != null) {
            MAIN.post(svc::shutdownService);
        } else {
            Intent stopIntent = new Intent(appCtx, MediaPlaybackService.class);
            stopIntent.setAction(ACTION_STOP_SERVICE);
            try {
                appCtx.stopService(stopIntent);
            } catch (Throwable ignored) {
            }
        }
    }

    private static Bitmap decodeBitmapSampled(String path) throws Exception {
        byte[] data;
        if (path.startsWith("http://") || path.startsWith("https://")) {
            HttpURLConnection conn = (HttpURLConnection) new URL(path).openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            try (InputStream in = conn.getInputStream()) {
                data = readUpTo(in, 8 * 1024 * 1024);
            } finally {
                conn.disconnect();
            }
        } else {
            try (InputStream in = new FileInputStream(path)) {
                data = readUpTo(in, 8 * 1024 * 1024);
            }
        }
        if (data == null) {
            return null;
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
        while (maxDim / sample > 512) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeByteArray(data, 0, data.length, opts);
    }

    private static byte[] readUpTo(InputStream in, int maxBytes) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) {
            buf.write(chunk, 0, n);
            if (buf.size() > maxBytes) {
                return null;
            }
        }
        return buf.toByteArray();
    }

    private static void decodeCoverAsync(Context appCtx, String path) {
        COVER_EXEC.execute(() -> {
            Bitmap decoded = null;
            try {
                decoded = decodeBitmapSampled(path);
            } catch (Throwable t) {
                Log.w(TAG, "Failed to decode cover: " + path, t);
            }
            boolean applied = false;
            synchronized (LOCK) {
                if (path.equals(sCoverPath)) {
                    sDecodedCoverPath = path;
                    sCoverBitmap = decoded;
                    applied = true;
                }
            }
            if (applied) {
                dispatchRefresh(appCtx);
            }
        });
    }

    private static void dispatchRefresh(Context appCtx) {
        boolean activeTrack;
        boolean wantForeground;
        boolean enabled;
        synchronized (LOCK) {
            activeTrack = hasTrack;
            wantForeground = sPlaying || sLoading;
            enabled = sSessionEnabled;
        }
        if (!enabled || !activeTrack) {
            return;
        }
        MediaPlaybackService svc = instance;
        if (svc != null) {
            MAIN.post(svc::refreshState);
            return;
        }
        if (!wantForeground) {
            return;
        }
        Intent intent = new Intent(appCtx, MediaPlaybackService.class);
        intent.setAction(ACTION_SYNC);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                appCtx.startForegroundService(intent);
            } else {
                appCtx.startService(intent);
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to start MediaPlaybackService", t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        notifManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        ensureChannel();

        session = new MediaSession(this, "ytm-rs");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                AndroidBridge.nativeOnMediaEvent(EVT_PLAY, 0L);
            }

            @Override
            public void onPause() {
                AndroidBridge.nativeOnMediaEvent(EVT_PAUSE, 0L);
            }

            @Override
            public void onStop() {
                AndroidBridge.nativeOnMediaEvent(EVT_PAUSE, 0L);
            }

            @Override
            public void onSkipToNext() {
                AndroidBridge.nativeOnMediaEvent(EVT_NEXT, 0L);
            }

            @Override
            public void onSkipToPrevious() {
                AndroidBridge.nativeOnMediaEvent(EVT_PREVIOUS, 0L);
            }

            @Override
            public void onSeekTo(long pos) {
                AndroidBridge.nativeOnMediaEvent(EVT_SEEK_TO, pos);
            }

            @Override
            public void onCustomAction(String action, Bundle extras) {
                if (ACTION_LIKE.equals(action)) {
                    AndroidBridge.nativeOnMediaEvent(EVT_TOGGLE_LIKE, 0L);
                }
            }
        });
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_STOP_SERVICE.equals(action)) {
            shutdownService();
            return START_NOT_STICKY;
        }
        if (ACTION_PLAY_PAUSE.equals(action)) {
            AndroidBridge.nativeOnMediaEvent(EVT_TOGGLE, 0L);
        } else if (ACTION_NEXT.equals(action)) {
            AndroidBridge.nativeOnMediaEvent(EVT_NEXT, 0L);
        } else if (ACTION_PREV.equals(action)) {
            AndroidBridge.nativeOnMediaEvent(EVT_PREVIOUS, 0L);
        } else if (ACTION_LIKE.equals(action)) {
            AndroidBridge.nativeOnMediaEvent(EVT_TOGGLE_LIKE, 0L);
        }

        // Start foreground immediately if started via startForegroundService so Android never throws.
        refreshState();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        instance = null;
        if (session != null) {
            try {
                session.setActive(false);
                session.release();
            } catch (Throwable ignored) {
            }
            session = null;
        }
        isForeground = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void shutdownService() {
        if (isForeground) {
            try {
                stopForeground(true);
            } catch (Throwable ignored) {
            }
            isForeground = false;
        }
        if (notifManager != null) {
            notifManager.cancel(NOTIF_ID);
        }
        if (session != null) {
            try {
                session.setActive(false);
            } catch (Throwable ignored) {
            }
        }
        stopSelf();
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26 && notifManager != null) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID,
                    "Playback controls",
                    NotificationManager.IMPORTANCE_LOW
            );
            ch.setDescription("Now playing controls and lock screen media player");
            ch.setShowBadge(false);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            notifManager.createNotificationChannel(ch);
        }
    }

    private void refreshState() {
        if (session == null) {
            return;
        }
        String title;
        String artist;
        String album;
        Bitmap art;
        long durationMs;
        long positionMs;
        boolean playing;
        boolean loading;
        boolean liked;
        boolean activeTrack;
        boolean enabled;

        synchronized (LOCK) {
            title = sTitle;
            artist = sArtist;
            album = sAlbum;
            art = sCoverBitmap;
            durationMs = sDurationMs;
            positionMs = sPositionMs;
            playing = sPlaying;
            loading = sLoading;
            liked = sLiked;
            activeTrack = hasTrack;
            enabled = sSessionEnabled;
        }

        if (!enabled || !activeTrack) {
            shutdownService();
            return;
        }

        MediaMetadata.Builder meta = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, artist);
        if (!TextUtils.isEmpty(album)) {
            meta.putString(MediaMetadata.METADATA_KEY_ALBUM, album);
        }
        if (durationMs > 0L) {
            meta.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs);
        }
        if (art != null && !art.isRecycled()) {
            meta.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art);
        }
        session.setMetadata(meta.build());

        long actions = PlaybackState.ACTION_PLAY
                | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_STOP;
        if (durationMs > 0L) {
            actions |= PlaybackState.ACTION_SEEK_TO;
        }
        int stateCode = loading
                ? PlaybackState.STATE_BUFFERING
                : (playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED);
        int likeRes = liked ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline;

        PlaybackState.Builder ps = new PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, positionMs, playing ? 1.0f : 0.0f)
                .addCustomAction(new PlaybackState.CustomAction.Builder(
                        ACTION_LIKE,
                        liked ? "Unlike" : "Like",
                        likeRes
                ).build());
        session.setPlaybackState(ps.build());
        if (!session.isActive()) {
            session.setActive(true);
        }

        Notification notif = buildNotification(title, artist, album, art, playing, liked, likeRes);
        if (playing || loading) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
                } else {
                    startForeground(NOTIF_ID, notif);
                }
                isForeground = true;
            } catch (Throwable t) {
                Log.w(TAG, "startForeground failed", t);
                if (notifManager != null) {
                    notifManager.notify(NOTIF_ID, notif);
                }
            }
        } else {
            if (isForeground) {
                try {
                    stopForeground(Service.STOP_FOREGROUND_DETACH);
                } catch (Throwable ignored) {
                }
                isForeground = false;
            }
            if (notifManager != null) {
                try {
                    notifManager.notify(NOTIF_ID, notif);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private Notification buildNotification(
            String title,
            String artist,
            String album,
            Bitmap art,
            boolean playing,
            boolean liked,
            int likeRes
    ) {
        Notification.MediaStyle style = new Notification.MediaStyle()
                .setMediaSession(session.getSessionToken())
                .setShowActionsInCompactView(1, 2, 3);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setStyle(style)
                .setSmallIcon(R.drawable.ic_notif_music)
                .setContentTitle(title)
                .setContentText(artist)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .setOngoing(playing);

        if (!TextUtils.isEmpty(album)) {
            b.setSubText(album);
        }
        if (art != null && !art.isRecycled()) {
            b.setLargeIcon(art);
        }

        PendingIntent openApp = openAppIntent();
        if (openApp != null) {
            b.setContentIntent(openApp);
        }

        b.addAction(makeAction(R.drawable.ic_prev, "Previous", ACTION_PREV, 1));
        b.addAction(makeAction(
                playing ? R.drawable.ic_pause : R.drawable.ic_play,
                playing ? "Pause" : "Play",
                ACTION_PLAY_PAUSE,
                2
        ));
        b.addAction(makeAction(R.drawable.ic_next, "Next", ACTION_NEXT, 3));
        b.addAction(makeAction(likeRes, liked ? "Unlike" : "Like", ACTION_LIKE, 4));
        return b.build();
    }

    private Notification.Action makeAction(int iconRes, String title, String action, int requestCode) {
        Intent i = new Intent(this, MediaPlaybackService.class);
        i.setAction(action);
        PendingIntent pi = PendingIntent.getService(
                this,
                requestCode,
                i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
        return new Notification.Action.Builder(Icon.createWithResource(this, iconRes), title, pi).build();
    }

    private PendingIntent openAppIntent() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (launch == null) {
            return null;
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(
                this,
                0,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }
}
