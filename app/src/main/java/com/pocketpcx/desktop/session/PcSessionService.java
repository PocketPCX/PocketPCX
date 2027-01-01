package com.pocketpcx.desktop.session;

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
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.ui.HomeActivity;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Persistent foreground session service with WakeLock, notifications, pause/resume/stop, and LMK guard. */
public class PcSessionService extends Service {
    public static final String ACTION_START = "com.pocketpcx.desktop.ACTION_START";
    public static final String ACTION_PAUSE = "com.pocketpcx.desktop.ACTION_PAUSE";
    public static final String ACTION_RESUME = "com.pocketpcx.desktop.ACTION_RESUME";
    public static final String ACTION_STOP = "com.pocketpcx.desktop.ACTION_STOP";
    private static final String CHANNEL_ID = "pocketpcx_session";
    private static final int NOTIF_ID = 1001;

    private static volatile String activeState = "STOPPED";
    private static volatile String activeProfileName = "";
    private static volatile String activeMode = "";
    private static volatile Process activeProcess;
    private static volatile Runnable pauseHook;
    private static volatile Runnable resumeHook;
    private static volatile Runnable stopHook;

    private PowerManager.WakeLock wakeLock;

    public static String getState() { return activeState; }
    public static String getProfileName() { return activeProfileName; }
    public static String getMode() { return activeMode; }

    public static void bindProcess(Process p, String name, String mode,
                                   Runnable onPause, Runnable onResume, Runnable onStop) {
        activeProcess = p;
        activeProfileName = name;
        activeMode = mode;
        pauseHook = onPause;
        resumeHook = onResume;
        stopHook = onStop;
        activeState = "RUNNING";
    }

    public static void markStopped(Context ctx, String reason) {
        activeState = "STOPPED";
        activeProcess = null;
        appendLog(ctx, "Session stopped: " + reason);
    }

    public static void onHostMemoryPressure(Context ctx, int level) {
        appendLog(ctx, "Host memory pressure signal (trim level=" + level + ")");
        if ("RUNNING".equals(activeState) && pauseHook != null && level >= 15) {
            pauseHook.run();
            activeState = "PAUSED_LOW_MEM";
            appendLog(ctx, "Auto-paused active session to prevent Android LMK crash.");
        }
    }

    public static void startSession(Context ctx, String profileName, String mode) {
        Intent i = new Intent(ctx, PcSessionService.class);
        i.setAction(ACTION_START);
        i.putExtra("name", profileName);
        i.putExtra("mode", mode);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stopSession(Context ctx) {
        Intent i = new Intent(ctx, PcSessionService.class);
        i.setAction(ACTION_STOP);
        ctx.startService(i);
    }

    public static void appendLog(Context ctx, String msg) {
        try {
            File f = new File(SandboxPaths.logsDir(ctx), "session.log");
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            try (FileWriter fw = new FileWriter(f, true)) {
                fw.write("[" + ts + "] " + msg + "\n");
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ensureChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            if (stopHook != null) try { stopHook.run(); } catch (Throwable ignored) {}
            if (activeProcess != null) {
                activeProcess.destroy();
                activeProcess = null;
            }
            activeState = "STOPPED";
            releaseWakeLock();
            appendLog(this, "Session stopped by user.");
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(action)) {
            if (pauseHook != null) try { pauseHook.run(); } catch (Throwable ignored) {}
            activeState = "PAUSED";
            appendLog(this, "Session paused by user.");
            startForeground(NOTIF_ID, buildNotification("Paused: " + activeProfileName));
            return START_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            if (resumeHook != null) try { resumeHook.run(); } catch (Throwable ignored) {}
            activeState = "RUNNING";
            appendLog(this, "Session resumed by user.");
            startForeground(NOTIF_ID, buildNotification("Running: " + activeProfileName));
            return START_STICKY;
        }

        if (intent != null) {
            String n = intent.getStringExtra("name");
            String m = intent.getStringExtra("mode");
            if (n != null) activeProfileName = n;
            if (m != null) activeMode = m;
        }
        activeState = "RUNNING";
        acquireWakeLock();
        appendLog(this, "Session started: " + activeProfileName + " (" + activeMode + ")");
        startForeground(NOTIF_ID, buildNotification("Running: " + activeProfileName));
        return START_STICKY;
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketPCX::SessionWake");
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
                NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "PocketPCX Session", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Keeps active desktop and virtual machine sessions alive.");
                nm.createNotificationChannel(ch);
            }
        }
    }

    private Notification buildNotification(String statusText) {
        Intent open = new Intent(this, HomeActivity.class);
        PendingIntent piOpen = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, PcSessionService.class).setAction(ACTION_STOP);
        PendingIntent piStop = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);

        String toggleAction = "RUNNING".equals(activeState) ? ACTION_PAUSE : ACTION_RESUME;
        String toggleLabel = "RUNNING".equals(activeState) ? "Pause" : "Resume";
        Intent toggle = new Intent(this, PcSessionService.class).setAction(toggleAction);
        PendingIntent piToggle = PendingIntent.getService(this, 2, toggle, PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("PocketPCX")
                .setContentText(statusText)
                .setContentIntent(piOpen)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, toggleLabel, piToggle).build())
                .addAction(new Notification.Action.Builder(null, "Stop", piStop).build())
                .build();
    }

    @Override public void onDestroy() { releaseWakeLock(); super.onDestroy(); }
    @Override public IBinder onBind(Intent intent) { return null; }
}
