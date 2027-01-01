package com.pocketpcx.desktop.gpu;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/** Graphics engine probe and profile manager (never reports HW acceleration unless verified). */
public final class GpuEngine {
    public static final String[] MODES = {"AUTO", "HARDWARE", "SOFTWARE", "LOW", "BALANCED", "HIGH"};

    public static final class Status {
        public boolean vulkanAvailable;
        public boolean hardwareAccelerated;
        public boolean isSoftwareRenderer;
        public boolean pntGpuProbePassed;
        public String vulkanVersion = "N/A";
        public String deviceName = "Unknown";
        public String deviceType = "UNKNOWN";
        public String activeBackend = "SOFTWARE_ONLY";
        public String pntGpuReport = "Not probed";
        public String notes = "";
    }

    private GpuEngine() {}

    public static Status probe(Context ctx) {
        Status s = new Status();
        try {
            JSONObject obj = new JSONObject(NativeCore.probeGpu());
            s.vulkanAvailable = obj.optBoolean("vulkanAvailable", false);
            s.hardwareAccelerated = obj.optBoolean("hardwareAccelerated", false);
            s.isSoftwareRenderer = obj.optBoolean("isSoftwareRenderer", false);
            s.vulkanVersion = obj.optString("vulkanApiVersion", "N/A");
            s.deviceName = obj.optString("deviceName", "Unknown");
            s.deviceType = obj.optString("deviceType", "UNKNOWN");
            s.activeBackend = obj.optString("activeBackend", "SOFTWARE_ONLY");
            s.notes = obj.optString("notes", "");
        } catch (Throwable t) {
            s.notes = "GPU probe failed: " + t.getMessage();
        }

        // Safely probe isolated libpntgpu.so --probe (Vulkan 1.3 D3D11 daemon requires Android 13 / API 33+).
        File pntGpu = SandboxPaths.nativeBin(ctx, "libpntgpu.so");
        if (Build.VERSION.SDK_INT >= 33 && pntGpu.exists() && pntGpu.canExecute()) {
            try {
                Process p = new ProcessBuilder(pntGpu.getAbsolutePath(), "--probe")
                        .redirectErrorStream(true).start();
                boolean done = p.waitFor(8, TimeUnit.SECONDS);
                if (!done) {
                    p.destroyForcibly();
                    s.pntGpuReport = "Timed out after 8s (driver safety guard)";
                } else {
                    BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = r.readLine()) != null) sb.append(line).append("\n");
                    int code = p.exitValue();
                    s.pntGpuReport = sb.toString().trim();
                    s.pntGpuProbePassed = (code == 0 && s.hardwareAccelerated);
                }
            } catch (Throwable t) {
                s.pntGpuReport = "Probe exception: " + t.getMessage();
            }
        } else if (Build.VERSION.SDK_INT < 33) {
            s.pntGpuReport = "Requires Android 13+ (Vulkan 1.3); Mode A uses Microsoft WARP software renderer.";
        } else {
            s.pntGpuReport = "libpntgpu.so not present in nativeLibraryDir.";
        }
        return s;
    }

    public static String getMode(Context ctx) {
        return ctx.getSharedPreferences("pocketpcx_settings", Context.MODE_PRIVATE).getString("gpu_mode", "AUTO");
    }

    public static void setMode(Context ctx, String mode) {
        SharedPreferences.Editor e = ctx.getSharedPreferences("pocketpcx_settings", Context.MODE_PRIVATE).edit();
        e.putString("gpu_mode", mode).apply();
    }
}
