package com.pocketpcx.desktop.setup;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.File;

/**
 * Persistent foreground service keeping 5–10 GB OS image downloads running
 * even when the user switches apps, closes the screen, or leaves OsDownloadHubActivity.
 */
public class DownloadForegroundService extends Service {
    public static final String ACTION_START  = "com.pocketpcx.desktop.DL_START";
    public static final String ACTION_PAUSE  = "com.pocketpcx.desktop.DL_PAUSE";
    public static final String ACTION_RESUME = "com.pocketpcx.desktop.DL_RESUME";
    public static final String ACTION_CANCEL = "com.pocketpcx.desktop.DL_CANCEL";

    private static final String CHANNEL_ID = "pocketpcx_downloads";
    private static final int NOTIF_ID = 2002;

    public static final class Snapshot {
        public String phase = "IDLE"; // IDLE, CONNECTING, DOWNLOADING, VERIFYING, PAUSED, DONE, ERROR
        public String title = "";
        public String fileName = "";
        public String url = "";
        public String sha256 = "";
        public long doneBytes;
        public long totalBytes;
        public long speedBps;
        public long etaSec;
        public int activeConnections;
        public int plannedConnections;
        public int retryCount;
        public String mode = ""; // "HTTP Range (8x)", "Single-Stream", etc.
        public String message = "";
        public File finishedFile;
    }

    public interface UiListener {
        void onUpdate(Snapshot s);
    }

    private static final Snapshot STATE = new Snapshot();
    private static volatile UiListener uiListener;
    private static volatile ResumableDownloader activeDownloader;
    private PowerManager.WakeLock wakeLock;

    public static Snapshot getSnapshot() {
        Snapshot copy = new Snapshot();
        synchronized (STATE) {
            copy.phase = STATE.phase;
            copy.title = STATE.title;
            copy.fileName = STATE.fileName;
            copy.url = STATE.url;
            copy.sha256 = STATE.sha256;
            copy.doneBytes = STATE.doneBytes;
            copy.totalBytes = STATE.totalBytes;
            copy.speedBps = STATE.speedBps;
            copy.etaSec = STATE.etaSec;
            copy.activeConnections = STATE.activeConnections;
            copy.plannedConnections = STATE.plannedConnections;
            copy.retryCount = STATE.retryCount;
            copy.mode = STATE.mode;
            copy.message = STATE.message;
            copy.finishedFile = STATE.finishedFile;
        }
        return copy;
    }

    public static void setUiListener(UiListener l) {
        uiListener = l;
        if (l != null) l.onUpdate(getSnapshot());
    }

    public static void startDownload(Context ctx, OsImageCatalog.Entry e) {
        Intent i = new Intent(ctx, DownloadForegroundService.class);
        i.setAction(ACTION_START);
        i.putExtra("title", e.title);
        i.putExtra("fileName", e.fileName);
        i.putExtra("url", e.url);
        i.putExtra("sizeBytes", e.sizeBytes);
        i.putExtra("sha256", e.sha256);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void pauseDownload(Context ctx) {
        Intent i = new Intent(ctx, DownloadForegroundService.class).setAction(ACTION_PAUSE);
        ctx.startService(i);
    }

    public static void resumeDownload(Context ctx) {
        Intent i = new Intent(ctx, DownloadForegroundService.class).setAction(ACTION_RESUME);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void cancelDownload(Context ctx) {
        Intent i = new Intent(ctx, DownloadForegroundService.class).setAction(ACTION_CANCEL);
        ctx.startService(i);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_PAUSE.equals(action)) {
            if (activeDownloader != null) activeDownloader.pause();
            updatePhase("PAUSED", "Paused — tap Resume anytime");
            updateNotification();
            return START_NOT_STICKY;
        }
        if (ACTION_CANCEL.equals(action)) {
            if (activeDownloader != null) activeDownloader.cancel();
            updatePhase("IDLE", "Cancelled");
            releaseWakeLock();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            Snapshot s = getSnapshot();
            if (!s.url.isEmpty() && !s.fileName.isEmpty()) {
                beginWork(s.title, s.fileName, s.url, s.totalBytes, s.sha256);
            }
            return START_STICKY;
        }
        if (ACTION_START.equals(action) && intent != null) {
            String title = intent.getStringExtra("title");
            String fileName = intent.getStringExtra("fileName");
            String url = intent.getStringExtra("url");
            long size = intent.getLongExtra("sizeBytes", 0L);
            String sha = intent.getStringExtra("sha256");
            if (title != null && fileName != null && url != null) {
                beginWork(title, fileName, url, size, sha != null ? sha : "");
            }
        }
        return START_STICKY;
    }

    private void beginWork(String title, String fileName, String url, long size, String sha) {
        if (activeDownloader != null && activeDownloader.isRunning()) {
            activeDownloader.pause();
        }
        synchronized (STATE) {
            STATE.title = title;
            STATE.fileName = fileName;
            STATE.url = url;
            STATE.totalBytes = size;
            STATE.sha256 = sha;
            STATE.speedBps = 0;
            STATE.etaSec = 0;
            STATE.activeConnections = 0;
            STATE.plannedConnections = 0;
            STATE.retryCount = 0;
            STATE.mode = "Probing";
            STATE.phase = "CONNECTING";
            STATE.message = "Checking Range support on server...";
            STATE.finishedFile = null;
        }
        acquireWakeLock();
        startForeground(NOTIF_ID, buildNotification());
        notifyUi();

        final File dest = new File(SandboxPaths.isosDir(this), fileName);
        final ResumableDownloader dl = new ResumableDownloader();
        activeDownloader = dl;

        dl.start(this, url, dest, size, sha, new ResumableDownloader.Listener() {
            private long lastNotifMs = 0;

            @Override
            public void onState(String phase) {
                updatePhase(phase,
                        "VERIFYING".equals(phase) ? "Verifying SHA-256..."
                                : "PAUSED".equals(phase) ? "Paused — safe to resume"
                                : "DONE".equals(phase) ? "Verified & Ready!"
                                : "CONNECTING".equals(phase) ? "Checking server..." : "");
                updateNotification();
            }

            @Override
            public void onProgress(long done, long total, long speed, long eta) {
                synchronized (STATE) {
                    STATE.doneBytes = done;
                    if (total > 0) STATE.totalBytes = total;
                    STATE.speedBps = speed;
                    STATE.etaSec = eta;
                    STATE.message = "";
                }
                notifyUi();
                long now = System.currentTimeMillis();
                if (now - lastNotifMs >= 1000) {
                    lastNotifMs = now;
                    updateNotification();
                }
            }

            @Override
            public void onDetail(int activeConnections, int plannedConnections, String mode, int retryCount) {
                synchronized (STATE) {
                    STATE.activeConnections = activeConnections;
                    STATE.plannedConnections = plannedConnections;
                    STATE.mode = mode == null ? "" : mode;
                    STATE.retryCount = retryCount;
                }
                notifyUi();
            }

            @Override
            public void onRangeCheck(boolean rangeSupported, String detail) {
                synchronized (STATE) {
                    if (!rangeSupported) {
                        STATE.mode = "Single-Stream";
                    }
                    STATE.message = detail;
                }
                notifyUi();
            }

            @Override
            public void onComplete(File file, String actualSha) {
                synchronized (STATE) {
                    STATE.phase = "DONE";
                    STATE.finishedFile = file;
                    STATE.doneBytes = file.length();
                    STATE.totalBytes = file.length();
                    STATE.speedBps = 0;
                    STATE.etaSec = 0;
                    STATE.activeConnections = 0;
                    STATE.message = "SHA-256 OK";
                }
                notifyUi();
                updateNotification();
                releaseWakeLock();
                stopForeground(STOP_FOREGROUND_DETACH);
            }

            @Override
            public void onError(String msg) {
                synchronized (STATE) {
                    STATE.activeConnections = 0;
                    STATE.speedBps = 0;
                    STATE.etaSec = 0;
                }
                updatePhase("ERROR", msg);
                updateNotification();
                releaseWakeLock();
            }
        });
    }

    private void updatePhase(String phase, String msg) {
        synchronized (STATE) {
            STATE.phase = phase;
            STATE.message = msg;
        }
        notifyUi();
    }

    private static void notifyUi() {
        UiListener l = uiListener;
        if (l != null) l.onUpdate(getSnapshot());
    }

    private void updateNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification());
    }

    private Notification buildNotification() {
        Snapshot s = getSnapshot();
        Intent open = new Intent(this, OsDownloadHubActivity.class);
        PendingIntent piOpen = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);

        int pct = s.totalBytes > 0 ? (int) Math.min(100, (s.doneBytes * 100L) / s.totalBytes) : 0;
        String text;
        if ("DOWNLOADING".equals(s.phase)) {
            String connTag = s.plannedConnections > 1
                    ? " • " + s.activeConnections + "/" + s.plannedConnections + "x"
                    : " • 1x";
            text = UiKit.formatBytes(s.doneBytes) + " / " + UiKit.formatBytes(s.totalBytes)
                    + " (" + pct + "%)" + connTag + " • " + UiKit.formatBytes(s.speedBps) + "/s • ETA " + UiKit.formatEta(s.etaSec);
        } else if ("VERIFYING".equals(s.phase)) {
            text = "Verifying SHA-256 checksum...";
        } else if ("DONE".equals(s.phase)) {
            text = "Complete! Tap to install & start PC.";
        } else if ("PAUSED".equals(s.phase)) {
            text = "Paused at " + pct + "% — tap Resume to continue.";
        } else {
            text = s.message.isEmpty() ? s.phase : s.message;
        }

        Notification.Builder nb = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(s.fileName.isEmpty() ? "PocketPCX Download" : s.fileName)
                .setContentText(text)
                .setContentIntent(piOpen)
                .setOnlyAlertOnce(true)
                .setOngoing("DOWNLOADING".equals(s.phase) || "CONNECTING".equals(s.phase) || "VERIFYING".equals(s.phase));

        if ("DOWNLOADING".equals(s.phase) || "CONNECTING".equals(s.phase)) {
            nb.setProgress(100, pct, s.totalBytes <= 0);
            PendingIntent piPause = PendingIntent.getService(this, 1,
                    new Intent(this, DownloadForegroundService.class).setAction(ACTION_PAUSE),
                    PendingIntent.FLAG_IMMUTABLE);
            nb.addAction(new Notification.Action.Builder(null, "Pause", piPause).build());
        } else if ("PAUSED".equals(s.phase) || "ERROR".equals(s.phase)) {
            nb.setProgress(100, pct, false);
            PendingIntent piRes = PendingIntent.getService(this, 2,
                    new Intent(this, DownloadForegroundService.class).setAction(ACTION_RESUME),
                    PendingIntent.FLAG_IMMUTABLE);
            nb.addAction(new Notification.Action.Builder(null, "Resume", piRes).build());
        }
        return nb.build();
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketPCX::BgDownload");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire(4 * 60 * 60 * 1000L);
        } catch (Throwable ignored) {}
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Throwable ignored) {}
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "OS Image Downloads", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Keeps large Windows/ISO downloads running in background.");
                nm.createNotificationChannel(ch);
            }
        }
    }

    @Override public void onDestroy() { super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
