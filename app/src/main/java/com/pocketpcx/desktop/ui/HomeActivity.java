package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.SafUtils;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.EngineManagerActivity;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.programs.AppLibraryActivity;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.PcSessionService;
import com.pocketpcx.desktop.session.VmProfile;
import com.pocketpcx.desktop.setup.DownloadForegroundService;
import com.pocketpcx.desktop.setup.OsDownloadHubActivity;
import com.pocketpcx.desktop.setup.SetupWizardActivity;
import com.pocketpcx.desktop.shell.ClipboardHistory;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import com.pocketpcx.desktop.storage.DiskManagerActivity;
import com.pocketpcx.desktop.storage.FileExplorerActivity;
import com.pocketpcx.desktop.storage.IsoManagerActivity;
import com.pocketpcx.desktop.updates.GitHubUpdateChecker;
import com.pocketpcx.desktop.updates.UpdateDialog;
import org.json.JSONObject;
import java.io.File;
import java.util.List;

/** PocketPCX v6.3.0 Main Dashboard — Dual-engine ARM64 PC platform hub. */
public class HomeActivity extends Activity {
    private LinearLayout body;
    private LinearLayout bgDlBanner;
    private TextView bgDlText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        render();
        handleIncomingShare(getIntent());
        if (com.pocketpcx.desktop.oobe.WindowsOobePrefs.isAutoUpdateEnabled(this)) {
            body.postDelayed(() -> UpdateDialog.checkAndShowIfAvailable(
                    this, GitHubUpdateChecker.getInstalledVersion(this), false), 1500);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingShare(intent);
    }

    @SuppressWarnings("deprecation")
    private void handleIncomingShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        intent.setAction(null); // avoid re-handling on rotation
        Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        String sharedText = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (stream != null) {
            String raw = SafUtils.resolveDisplayName(this, stream, "shared_file");
            String safe = new File(raw.replace('\\', '/')).getName().replaceAll("[^A-Za-z0-9._() -]", "_");
            if (safe.isEmpty() || safe.equals(".") || safe.equals("..")) safe = "shared_" + System.currentTimeMillis();
            final String fname = safe;
            boolean hasRootfs = new File(SandboxPaths.rootfsDir(this), "Windows/System32/ntdll.dll").exists();
            final File dstDir = hasRootfs
                    ? new File(SandboxPaths.rootfsDir(this), "Users/Public/Downloads")
                    : new File(SandboxPaths.sharedDDir(this), "Downloads");
            new Thread(() -> {
                try {
                    if (!dstDir.exists()) dstDir.mkdirs();
                    File dst = new File(dstDir, fname);
                    SafUtils.copyFromUri(this, stream, dst, null);
                    String label = hasRootfs ? "C:\\Users\\Public\\Downloads\\" + fname : "D:\\Downloads\\" + fname;
                    runOnUiThread(() -> Toast.makeText(this, "Sent to PC: " + label, Toast.LENGTH_LONG).show());
                } catch (Throwable t) {
                    runOnUiThread(() -> Toast.makeText(this, "Share to PC failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        } else if (sharedText != null && !sharedText.trim().isEmpty()) {
            ClipboardHistory.add(this, sharedText);
            Toast.makeText(this, "Saved to PC Clipboard History (open ≡ → Clipboard History)", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
        DownloadForegroundService.setUiListener(s -> runOnUiThread(() -> updateDlBanner(s)));
        UpdateDialog.resumePendingInstallIfPermitted(this);
        if (body != null && com.pocketpcx.desktop.oobe.WindowsOobePrefs.isAutoUpdateEnabled(this)) {
            body.postDelayed(() -> UpdateDialog.checkAndShowIfAvailable(
                    this, GitHubUpdateChecker.getInstalledVersion(this), false), 900);
        }
    }

    @Override
    protected void onPause() {
        DownloadForegroundService.setUiListener(null);
        super.onPause();
    }

    private void render() {
        body = UiKit.pageRoot(this, "PocketPCX", "v6.4.12  •  ARM64 PC Platform");

        boolean hasRootfs = new File(SandboxPaths.rootfsDir(this), "Windows/System32/ntdll.dll").exists();
        boolean hasQemu = SandboxPaths.hasQemuBinary(this, "x86_64") || SandboxPaths.hasQemuBinary(this, "aarch64");
        boolean hasIso = hasAnyIso();
        long freeBytes = 0, totalRam = 0;
        try {
            JSONObject m = new JSONObject(NativeCore.readMetrics(SandboxPaths.root(this).getAbsolutePath()));
            freeBytes = m.optLong("storageFreeBytes", 0);
            totalRam = m.optLong("totalRamBytes", 0);
        } catch (Throwable ignored) {}

        // Live background download pill
        bgDlBanner = UiKit.card(this);
        bgDlBanner.setVisibility(View.GONE);
        bgDlText = UiKit.mono(this, "", 11, UiKit.ACCENT_ALT);
        bgDlBanner.addView(bgDlText);
        bgDlBanner.setOnClickListener(v -> startActivity(new Intent(this, OsDownloadHubActivity.class)));
        body.addView(bgDlBanner);

        // Compact status pills
        LinearLayout pills = UiKit.row(this);
        pills.setPadding(0, 0, 0, UiKit.dp(this, 10));
        pills.addView(UiKit.badge(this, "RAM " + UiKit.formatBytes(totalRam), UiKit.SURFACE_ALT));
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.leftMargin = UiKit.dp(this, 6);
        pills.addView(UiKit.badge(this, "FREE " + UiKit.formatBytes(freeBytes), UiKit.SURFACE_ALT), gap);
        pills.addView(UiKit.badge(this, hasRootfs ? "WIN READY" : (hasIso ? "ISO READY" : "SETUP"),
                hasRootfs ? UiKit.OK : (hasIso ? UiKit.ACCENT : UiKit.WARN)), gap);
        body.addView(pills);

        // Primary Hero Card
        LinearLayout hero = UiKit.heroCard(this,
                Color.parseColor(hasRootfs ? "#0B3322" : "#0F2A54"),
                Color.parseColor(hasRootfs ? "#081C15" : "#0A1529"),
                Color.parseColor(hasRootfs ? "#1E6B47" : "#2A528A"));
        hero.addView(UiKit.text(this,
                hasRootfs ? "Windows PC Ready" : (hasIso ? "OS Image Ready" : "Get Started"),
                22, Color.WHITE, true));
        hero.addView(UiKit.text(this,
                hasRootfs ? "Launch your Windows desktop."
                        : (hasIso ? "Start PC or install Windows to C:." : "Download official Windows 11 or import an ISO."),
                12, Color.parseColor("#C2D1E8"), false));

        Button cta = UiKit.primaryButton(this,
                hasRootfs ? "▶   Start Windows Desktop" : "↓   Download Windows 11 (6.4 GB)");
        if (hasRootfs) {
            cta.setBackground(UiKit.pill(UiKit.OK, 0, this));
            cta.setTextColor(Color.parseColor("#06090F"));
        }
        cta.setOnClickListener(v -> launchMode("MODE_A_POCKETNT", hasRootfs));
        hero.addView(cta);

        Button impBtn = UiKit.secondaryButton(this, "＋   Import Existing ISO / ESD");
        impBtn.setOnClickListener(v -> startActivity(new Intent(this, SetupWizardActivity.class)));
        hero.addView(impBtn);
        body.addView(hero);

        if ("RUNNING".equals(PcSessionService.getState())) {
            Button stopBtn = UiKit.secondaryButton(this, "■  Stop Running PC (" + PcSessionService.getProfileName() + ")");
            stopBtn.setTextColor(UiKit.ERR);
            stopBtn.setOnClickListener(v -> {
                PcSessionService.stopSession(this);
                body.postDelayed(this::render, 300);
            });
            body.addView(stopBtn);
        }

        // Clean minimal Home grid (all power-user modules live inside Tools & Advanced)
        body.addView(UiKit.sectionHeader(this, "Workspace"));
        addRow("Virtual PC", hasQemu ? "Mode B • Kali / Linux QEMU" : "Mode B • Needs Engine", "▣", "#3B2810", () -> launchMode("MODE_B_QEMU", true),
               "File Manager", "Android ↔ PC Files", "▤", "#103547", () -> open(FileExplorerActivity.class));
        addRow("Tools & Advanced", "ISO, Disk, Engine, Apps", "⚙", "#232C3F", () -> open(ToolsActivity.class),
               "Settings", "Theme, Arrow & Backup", "☰", "#1D2638", () -> open(SettingsActivity.class));

        File kaliIso = com.pocketpcx.desktop.qemu.KaliSetupHelper.findKaliIso(this);
        File kaliDisk = com.pocketpcx.desktop.qemu.KaliSetupHelper.findKaliDisk(this);
        boolean kaliReady = kaliIso != null || kaliDisk != null;
        addFooterActionRow(
                kaliReady ? "Kali Linux ARM64  •  READY" : "Kali Linux 2026.4 ARM64 (Mode B)",
                kaliReady ? "Tap to boot Kali in QEMU (1-tap disk setup & root)" : "583 MB official ISO • Real Linux root in QEMU",
                "🐉", "#0E3440", () -> {
                    if (kaliReady) com.pocketpcx.desktop.qemu.KaliSetupHelper.launchKali(this, kaliIso);
                    else open(OsDownloadHubActivity.class);
                });

        addFooterActionRow("System Update", "Check & install latest APK", "↓", "#0F3D2E",
                () -> UpdateDialog.checkAndShowIfAvailable(this, GitHubUpdateChecker.getInstalledVersion(this), true));
        addFooterActionRow("Help & Legal Credits", "FAQ, GPL-3.0 Licenses & GitHub", "ⓘ", "#163829",
                () -> open(HelpLicensesActivity.class));
        addFooterUrlRow("Official Telegram", "@PocketPCX • Updates", "https://t.me/PocketPCX");
        updateDlBanner(DownloadForegroundService.getSnapshot());
    }

    private void addFooterActionRow(String title, String sub, String icon, String colorHex, Runnable onClick) {
        LinearLayout c = UiKit.row(this);
        c.setBackground(UiKit.roundRect(UiKit.SURFACE, UiKit.BORDER, 16, this));
        c.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = UiKit.dp(this, 8);
        c.setLayoutParams(clp);
        c.addView(UiKit.iconTile(this, icon, Color.parseColor(colorHex)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams collp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        collp.leftMargin = UiKit.dp(this, 12);
        col.addView(UiKit.text(this, title, 13, UiKit.TEXT, true));
        col.addView(UiKit.text(this, sub, 11, UiKit.MUTED, false));
        c.addView(col, collp);
        c.addView(UiKit.text(this, "›", 18, UiKit.MUTED, true));
        c.setOnClickListener(v -> onClick.run());
        body.addView(c);
    }

    private void launchMode(String mode, boolean ready) {
        if ("MODE_A_POCKETNT".equals(mode) && !ready) {
            open(OsDownloadHubActivity.class);
            return;
        }
        if ("MODE_A_POCKETNT".equals(mode)
                && ready
                && com.pocketpcx.desktop.oobe.WindowsOobePrefs.shouldShowForFreshLaunch(this)) {
            Intent oobe = new Intent(this, com.pocketpcx.desktop.oobe.WindowsOobeActivity.class);
            oobe.putExtra("fresh_install", true);
            oobe.putExtra("launch_mode", mode);
            startActivity(oobe);
            return;
        }
        List<VmProfile> all = VmProfile.loadAll(this);
        Intent i = new Intent(this, DesktopHostActivity.class);
        for (VmProfile p : all) {
            if (mode.equals(p.engineMode)) {
                if ("MODE_B_QEMU".equals(mode)) {
                    boolean hasIso = p.isoPath != null && !p.isoPath.isEmpty() && new File(p.isoPath).isFile();
                    boolean hasDisk = com.pocketpcx.desktop.qemu.QemuLauncher.isValidDiskFile(p.diskPath);
                    if (!hasIso && !hasDisk) {
                        File kaliIso = com.pocketpcx.desktop.qemu.KaliSetupHelper.findKaliIso(this);
                        File kaliDisk = com.pocketpcx.desktop.qemu.KaliSetupHelper.findKaliDisk(this);
                        if (kaliIso != null || kaliDisk != null) {
                            com.pocketpcx.desktop.qemu.KaliSetupHelper.launchKali(this, kaliIso);
                            return;
                        }
                        if (hasAnyIso()) {
                            open(IsoManagerActivity.class);
                            Toast.makeText(this, "Select a downloaded ISO to boot in Mode B.", Toast.LENGTH_LONG).show();
                            return;
                        }
                        open(OsDownloadHubActivity.class);
                        Toast.makeText(this, "Download Kali Linux or import an ISO for Mode B.", Toast.LENGTH_LONG).show();
                        return;
                    }
                }
                i.putExtra("profile_id", p.id);
                break;
            }
        }
        startActivity(i);
    }

    private void open(Class<?> cls) {
        startActivity(new Intent(this, cls));
    }

    private boolean hasAnyIso() {
        File[] files = SandboxPaths.isosDir(this).listFiles();
        if (files == null) return false;
        for (File f : files) {
            if (f.isFile() && !f.getName().endsWith(".part") && f.length() > 1024 * 1024) return true;
        }
        return false;
    }

    private void updateDlBanner(DownloadForegroundService.Snapshot s) {
        if (bgDlBanner == null) return;
        if ("DOWNLOADING".equals(s.phase) || "CONNECTING".equals(s.phase) || "VERIFYING".equals(s.phase) || "PAUSED".equals(s.phase)) {
            int pct = s.totalBytes > 0 ? (int) Math.min(100, (s.doneBytes * 100L) / s.totalBytes) : 0;
            bgDlBanner.setVisibility(View.VISIBLE);
            String extra = "DOWNLOADING".equals(s.phase)
                    ? " • " + s.activeConnections + "/" + Math.max(1, s.plannedConnections) + "x • " + UiKit.formatBytes(s.speedBps) + "/s"
                    : "";
            bgDlText.setText("↓ " + s.phase + " • " + pct + "%" + extra + " • " + s.fileName);
        } else {
            bgDlBanner.setVisibility(View.GONE);
        }
    }

    private void addRow(String t1, String s1, String i1, String c1, Runnable a1,
                        String t2, String s2, String i2, String c2, Runnable a2) {
        LinearLayout r = UiKit.row(this);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = UiKit.dp(this, 5);
        lp1.bottomMargin = UiKit.dp(this, 10);
        r.addView(tile(t1, s1, i1, c1, a1), lp1);

        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = UiKit.dp(this, 5);
        lp2.bottomMargin = UiKit.dp(this, 10);
        r.addView(tile(t2, s2, i2, c2, a2), lp2);
        body.addView(r);
    }

    private LinearLayout tile(String title, String sub, String icon, String hex, Runnable onClick) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(UiKit.roundRect(UiKit.SURFACE, UiKit.BORDER, 18, this));
        c.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 14));
        c.addView(UiKit.iconTile(this, icon, Color.parseColor(hex)));
        c.addView(UiKit.spacer(this, 8));
        c.addView(UiKit.text(this, title, 14, UiKit.TEXT, true));
        c.addView(UiKit.text(this, sub, 11, UiKit.MUTED, false));
        c.setOnClickListener(v -> onClick.run());
        return c;
    }

    private void addFooterUrlRow(String title, String sub, String url) {
        LinearLayout c = UiKit.card(this);
        LinearLayout r = UiKit.row(this);
        r.addView(UiKit.iconTile(this, "✈", Color.parseColor("#0B3A5E")));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(UiKit.text(this, title, 13, UiKit.TEXT, true));
        col.addView(UiKit.text(this, sub, 11, UiKit.ACCENT_ALT, false));
        r.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(UiKit.text(this, "↗", 16, UiKit.ACCENT_ALT, true));
        c.addView(r);
        c.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
            } catch (Throwable t) {
                Toast.makeText(this, url, Toast.LENGTH_LONG).show();
            }
        });
        body.addView(c);
    }
}
