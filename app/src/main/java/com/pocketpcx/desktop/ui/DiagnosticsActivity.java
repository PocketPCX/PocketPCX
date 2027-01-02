package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.EngineManagerActivity;
import com.pocketpcx.desktop.engine.EnginePackManager;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.gpu.GpuEngine;
import com.pocketpcx.desktop.network.NetworkMonitor;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.sound.SoundEngine;
import com.pocketpcx.desktop.storage.UsbOpticalManager;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Diagnostics v5.0: Run, Copy, Export sanitized report, Engine/GPU/Audio/Net/USB checks & logs. */
public class DiagnosticsActivity extends Activity {
    private TextView reportView;
    private String lastReport = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "Diagnostics", "Hardware, Engines, Vulkan, Audio & Network");

        LinearLayout actions = UiKit.row(this);
        Button runBtn = UiKit.chipButton(this, "Run Probe", UiKit.ACCENT, android.graphics.Color.WHITE);
        runBtn.setOnClickListener(v -> runProbe());
        actions.addView(runBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f);
        lp.leftMargin = UiKit.dp(this, 6);
        Button copyBtn = UiKit.chipButton(this, "Copy", UiKit.SURFACE_ALT, UiKit.TEXT);
        copyBtn.setOnClickListener(v -> copyReport());
        actions.addView(copyBtn, lp);

        Button expBtn = UiKit.chipButton(this, "Export", UiKit.SURFACE_ALT, UiKit.OK);
        expBtn.setOnClickListener(v -> exportReport());
        actions.addView(expBtn, lp);
        body.addView(actions);
        body.addView(UiKit.spacer(this, 8));

        Button repairBtn = UiKit.secondaryButton(this, "Repair / Manage Missing Engines →");
        repairBtn.setOnClickListener(v -> startActivity(new Intent(this, EngineManagerActivity.class)));
        body.addView(repairBtn);

        LinearLayout card = UiKit.card(this);
        reportView = UiKit.mono(this, "Running diagnostics...", 10, UiKit.TEXT);
        card.addView(reportView);
        body.addView(card);

        runProbe();
    }

    private void runProbe() {
        reportView.setText("Probing hardware, Vulkan, engines, audio, network & USB...");
        new Thread(() -> {
            StringBuilder sb = new StringBuilder();
            String ts = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
            sb.append("PocketPCX v6.4.12 Diagnostic Report (sanitized)\n");
            sb.append("Generated: ").append(ts).append("\n\n");
            sb.append("[DEVICE]\n");
            sb.append("Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
            sb.append("ABI: ").append(Build.SUPPORTED_ABIS.length > 0 ? Build.SUPPORTED_ABIS[0] : "unknown").append("\n");
            sb.append("Model: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append("\n");
            try {
                long ps = android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
                sb.append("Page Size: ").append(ps / 1024).append(" KB")
                        .append(ps == 4096 ? " (Mode A OK)\n" : " (WARNING: Mode A requires 4 KB pages)\n");
            } catch (Throwable ignored) {}

            try {
                JSONObject m = new JSONObject(NativeCore.readMetrics(SandboxPaths.root(this).getAbsolutePath()));
                sb.append("CPU: ").append(m.optInt("cpuCores")).append(" cores ").append(m.optString("cpuModel")).append("\n");
                sb.append("RAM: ").append(UiKit.formatBytes(m.optLong("availRamBytes")))
                        .append(" avail / ").append(UiKit.formatBytes(m.optLong("totalRamBytes"))).append(" total\n");
                sb.append("Storage Free: ").append(UiKit.formatBytes(m.optLong("storageFreeBytes"))).append("\n");
                double temp = m.optDouble("thermalCelsius", -1);
                sb.append("Thermal: ").append(temp > 0 ? String.format(Locale.US, "%.1f °C (%s)", temp, m.optString("thermalSource")) : "Not exposed by device").append("\n");
            } catch (Throwable t) {
                sb.append("Metrics error: ").append(t.getMessage()).append("\n");
            }

            sb.append("\n[GPU & VULKAN]\n");
            GpuEngine.Status gs = GpuEngine.probe(this);
            sb.append("Backend: ").append(gs.activeBackend).append("\n");
            sb.append("Vulkan: ").append(gs.vulkanAvailable).append(" (").append(gs.vulkanVersion).append(")\n");
            sb.append("HW Accelerated: ").append(gs.hardwareAccelerated).append(" • SW Renderer: ").append(gs.isSoftwareRenderer).append("\n");
            sb.append("Device: ").append(gs.deviceName).append(" [").append(gs.deviceType).append("]\n");
            sb.append("libpntgpu --probe: ").append(gs.pntGpuReport).append("\n");
            String customVk = com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.getActiveDriverPath(this);
            boolean vkLoaderOk = com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.isLoaderSupportedByEngine(this);
            sb.append("Custom Vulkan Driver: ").append(customVk.isEmpty() ? "None (System Default)" : new java.io.File(customVk).getName())
                    .append(" • Daemon Loader Supported: ").append(vkLoaderOk).append("\n");

            sb.append("\n[ENGINES]\n");
            sb.append("Native Core: ").append(NativeCore.version()).append("\n");
            for (EnginePackManager.EngineStatus e : EnginePackManager.inspectAll(this)) {
                sb.append("• ").append(e.name).append(": ")
                        .append(e.valid ? "READY" : (e.installed ? "INVALID" : "MISSING"))
                        .append(" — ").append(e.versionOrDetail).append("\n");
            }

            sb.append("\n[AUDIO]\n");
            sb.append("AAudio Daemon: ").append(SoundEngine.hasSoundDaemon(this) ? "READY" : "MISSING").append("\n");
            sb.append("Volume: ").append(SoundEngine.getMediaVolumePercent(this)).append("%\n");
            sb.append("Mic Permission: ").append(SoundEngine.hasMicPermission(this) ? "GRANTED" : "DENIED").append("\n");
            sb.append("Outputs: ").append(SoundEngine.listOutputDevices(this)).append("\n");

            sb.append("\n[NETWORK]\n");
            NetworkMonitor.Status ns = NetworkMonitor.inspect(this);
            sb.append("Transport: ").append(ns.transport).append(" • Validated: ").append(ns.validatedInternet)
                    .append(" • Metered: ").append(ns.metered).append("\n");

            sb.append("\n[USB HOST]\n");
            List<String> usb = UsbOpticalManager.listUsbDevices(this);
            sb.append(usb.isEmpty() ? "No USB host devices attached.\n" : usb.toString() + "\n");

            sb.append("\n[RECENT LOG]\n");
            File lf = new File(SandboxPaths.logsDir(this), "session.log");
            if (lf.exists()) {
                try (BufferedReader br = new BufferedReader(new FileReader(lf))) {
                    String line; int n = 0;
                    while ((line = br.readLine()) != null && n < 20) {
                        sb.append(line).append("\n"); n++;
                    }
                } catch (Throwable ignored) {}
            } else {
                sb.append("(No session events yet)\n");
            }

            File crashLog = new File(SandboxPaths.logsDir(this), "last_crash.log");
            if (crashLog.isFile() && crashLog.length() > 0) {
                sb.append("\n[LAST CRASH LOG]\n");
                try (java.io.BufferedReader br = new java.io.BufferedReader(new java.io.FileReader(crashLog))) {
                    String ln; int count = 0;
                    while ((ln = br.readLine()) != null && count < 45) {
                        sb.append(ln).append("\n");
                        count++;
                    }
                } catch (Throwable ignored) {}
            }

            lastReport = sb.toString();
            runOnUiThread(() -> reportView.setText(lastReport));
        }).start();
    }

    private void copyReport() {
        if (lastReport.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("PocketPCX Diagnostics", lastReport));
            Toast.makeText(this, "Copied sanitized report to clipboard", Toast.LENGTH_SHORT).show();
        }
    }

    private void exportReport() {
        if (lastReport.isEmpty()) return;
        File out = new File(SandboxPaths.logsDir(this), "diagnostic_report.txt");
        try (FileWriter fw = new FileWriter(out)) {
            fw.write(lastReport);
            Toast.makeText(this, "Saved: " + out.getName() + " (in Logs)", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Export error: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }
}
