package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.network.NetworkMonitor;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.PcSessionService;
import com.pocketpcx.desktop.session.VmProfile;
import org.json.JSONObject;
import java.util.List;

/** Real Task Manager & Performance Dashboard backed by /proc/stat, /proc/meminfo, statvfs, and thermal zones. */
public class PerformanceActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView cpuText, ramText, storageText, thermalText, netText, sessText;
    private ProgressBar cpuBar, ramBar, storageBar;
    private boolean alive;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!alive) return;
            sample();
            handler.postDelayed(this, 1200);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "Task Manager & Performance", "Live measurements from Linux /proc & Android APIs");

        LinearLayout cpuCard = UiKit.card(this);
        cpuCard.addView(UiKit.text(this, "CPU Utilization", 13, UiKit.TEXT, true));
        cpuText = UiKit.mono(this, "Sampling /proc/stat...", 11, UiKit.ACCENT);
        cpuCard.addView(cpuText);
        cpuBar = UiKit.bar(this, 0, UiKit.ACCENT);
        cpuCard.addView(cpuBar);
        body.addView(cpuCard);

        LinearLayout ramCard = UiKit.card(this);
        ramCard.addView(UiKit.text(this, "Memory (RAM)", 13, UiKit.TEXT, true));
        ramText = UiKit.mono(this, "Reading /proc/meminfo...", 11, UiKit.OK);
        ramCard.addView(ramText);
        ramBar = UiKit.bar(this, 0, UiKit.OK);
        ramCard.addView(ramBar);
        body.addView(ramCard);

        LinearLayout stCard = UiKit.card(this);
        stCard.addView(UiKit.text(this, "Storage", 13, UiKit.TEXT, true));
        storageText = UiKit.mono(this, "Reading statvfs...", 11, UiKit.WARN);
        stCard.addView(storageText);
        storageBar = UiKit.bar(this, 0, UiKit.WARN);
        stCard.addView(storageBar);
        body.addView(stCard);

        LinearLayout extra = UiKit.card(this);
        extra.addView(UiKit.text(this, "Thermals, Network & Active Session", 13, UiKit.TEXT, true));
        thermalText = UiKit.mono(this, "", 11, UiKit.MUTED);
        netText = UiKit.mono(this, "", 11, UiKit.MUTED);
        sessText = UiKit.mono(this, "", 11, UiKit.TEXT);
        extra.addView(thermalText);
        extra.addView(netText);
        extra.addView(sessText);
        body.addView(extra);

        body.addView(UiKit.sectionHeader(this, "Performance Presets (Apply to All Profiles)"));
        String[] presets = {"BATTERY", "BALANCED", "PERFORMANCE", "MAX"};
        String[] labels = {"Battery Saver (Low heat / 1GB target / 30fps)",
                "Balanced (2GB target / 60fps)",
                "Performance (4GB target / 1080p / 60fps)",
                "Maximum Available (Device Safe Cap: " + VmProfile.safeMaxRamMb(this) + " MB)"};
        for (int i = 0; i < presets.length; i++) {
            final String pName = presets[i];
            Button b = UiKit.secondaryButton(this, labels[i]);
            b.setOnClickListener(v -> applyPreset(pName));
            body.addView(b);
        }
    }

    private void applyPreset(String preset) {
        List<VmProfile> all = VmProfile.loadAll(this);
        for (VmProfile p : all) {
            VmProfile d = VmProfile.createDefault(this, p.name, p.engineMode, preset);
            p.preset = d.preset;
            p.cpuCores = d.cpuCores;
            p.ramMb = d.ramMb;
            p.displayRes = d.displayRes;
            p.targetFps = d.targetFps;
        }
        VmProfile.saveAll(this, all);
        Toast.makeText(this, "Applied preset: " + preset + " (RAM clamped safely)", Toast.LENGTH_SHORT).show();
    }

    private void sample() {
        try {
            JSONObject m = new JSONObject(NativeCore.readMetrics(SandboxPaths.root(this).getAbsolutePath()));
            double cpu = m.optDouble("cpuUsagePercent", -1.0);
            int cores = m.optInt("cpuCores", 0);
            String model = m.optString("cpuModel", "");
            cpuText.setText((cpu >= 0 ? String.format("%.1f%%", cpu) : "Calibrating...") + "  •  " + cores + " cores  " + model);
            cpuBar.setProgress(cpu >= 0 ? (int) Math.round(cpu) : 0);

            long totR = m.optLong("totalRamBytes", 1);
            long usedR = m.optLong("usedRamBytes", 0);
            int ramPct = (int) Math.round(100.0 * usedR / Math.max(1L, totR));
            ramText.setText(UiKit.formatBytes(usedR) + " / " + UiKit.formatBytes(totR) + " (" + ramPct + "%) • Safe VM cap: " + VmProfile.safeMaxRamMb(this) + " MB");
            ramBar.setProgress(ramPct);

            long totS = m.optLong("storageTotalBytes", 1);
            long freeS = m.optLong("storageFreeBytes", 0);
            long usedS = Math.max(0, totS - freeS);
            int stPct = (int) Math.round(100.0 * usedS / Math.max(1L, totS));
            storageText.setText(UiKit.formatBytes(usedS) + " used / " + UiKit.formatBytes(totS) + " total (" + UiKit.formatBytes(freeS) + " free)");
            storageBar.setProgress(stPct);

            double tc = m.optDouble("thermalCelsius", -1.0);
            thermalText.setText(tc > 0
                    ? String.format("Thermal: %.1f°C (%s)", tc, m.optString("thermalSource"))
                    : "Thermal: Unavailable without root/sensor permission");
        } catch (Throwable t) {
            cpuText.setText("Error reading metrics: " + t.getMessage());
        }
        NetworkMonitor.Status ns = NetworkMonitor.inspect(this);
        netText.setText("Network: " + ns.transport + " • ↓ " + ns.downKbps + " kbps  ↑ " + ns.upKbps + " kbps");
        sessText.setText("Active Session: " + PcSessionService.getState() +
                (PcSessionService.getProfileName().isEmpty() ? "" : " — " + PcSessionService.getProfileName()));
    }

    @Override protected void onResume() { super.onResume(); alive = true; handler.post(tick); }
    @Override protected void onPause() { alive = false; handler.removeCallbacks(tick); super.onPause(); }
}
