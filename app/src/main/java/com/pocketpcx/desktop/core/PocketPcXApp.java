package com.pocketpcx.desktop.core;

import android.app.Application;
import android.content.ComponentCallbacks2;
import android.os.Build;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.PcSessionService;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Application entry point for PocketPC X (com.pocketpcx.desktop). */
public class PocketPcXApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        SandboxPaths.ensureAll(this);
        installCrashLogger();
    }

    private void installCrashLogger() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, ex) -> {
            try {
                File out = new File(SandboxPaths.logsDir(this), "last_crash.log");
                StringWriter sw = new StringWriter();
                ex.printStackTrace(new PrintWriter(sw));
                String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
                try (FileWriter fw = new FileWriter(out, false)) {
                    fw.write("PocketPCX Crash Report\n");
                    fw.write("Time: " + ts + "\n");
                    fw.write("Android: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")\n");
                    fw.write("Device: " + Build.MANUFACTURER + " " + Build.MODEL + "\n");
                    fw.write("Thread: " + (thread != null ? thread.getName() : "unknown") + "\n\n");
                    fw.write(sw.toString());
                }
            } catch (Throwable ignored) { }
            if (prev != null) prev.uncaughtException(thread, ex);
        });
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            PcSessionService.onHostMemoryPressure(this, level);
        }
    }
}
