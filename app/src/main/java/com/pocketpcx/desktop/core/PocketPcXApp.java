package com.pocketpcx.desktop.core;

import android.app.Application;
import android.content.ComponentCallbacks2;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.PcSessionService;

/** Application entry point for PocketPC X (com.pocketpcx.desktop). */
public class PocketPcXApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        SandboxPaths.ensureAll(this);
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            PcSessionService.onHostMemoryPressure(this, level);
        }
    }
}
