package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * Root & OmniShizuku / Shizuku Power Tools for PocketPCX.
 *
 * Honest capability breakdown:
 * - Detects real Android su root, OmniShizuku, Shizuku, Shizuku+, and Wireless Debugging.
 * - Helps apply the Android 12–16 Phantom Process Killer fix so heavy Mode A / Mode B
 *   sessions are not killed by the OS in the background (via OmniShizuku/ADB/root).
 * - Never fakes PC root or exposes an unrestricted shell execution hole.
 */
public class ShizukuPowerActivity extends Activity {
    private static final String PKG_OMNISHIZUKU = "com.krishna.omnishizuku";
    private static final String PKG_SHIZUKU = "moe.shizuku.privileged.api";
    private static final String PKG_SHIZUKU_PLUS = "com.thejaustin.shizukuplus";

    private static final String URL_OMNISHIZUKU = "https://github.com/krishna3163/OmniShizuku/releases/latest";
    private static final String URL_SHIZUKU = "https://github.com/RikkaApps/Shizuku/releases/latest";

    private static final String CMD_FIX_PHANTOM =
            "device_config set_sync_disabled_for_tests persistent\n" +
            "device_config put activity_manager max_phantom_processes 2147483647";

    private static final String CMD_RESTORE_PHANTOM =
            "device_config set_sync_disabled_for_tests none\n" +
            "device_config put activity_manager max_phantom_processes 32";

    private static final String[] SU_PATHS = {
            "/system/bin/su", "/system/xbin/su", "/sbin/su",
            "/data/local/su", "/data/local/bin/su", "/data/local/xbin/su",
            "/su/bin/su"
    };

    private LinearLayout body;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        body = UiKit.pageRoot(this, "Root & Shizuku Tools", "OmniShizuku • ADB • Background Fix");

        String suPath = findSuBinary();
        boolean hasRoot = suPath != null;
        boolean hasOmni = isPackageInstalled(PKG_OMNISHIZUKU);
        boolean hasShizuku = isPackageInstalled(PKG_SHIZUKU);
        boolean hasShizukuPlus = isPackageInstalled(PKG_SHIZUKU_PLUS);
        boolean wifiAdb = isWirelessDebuggingEnabled();

        // Hero Status Card
        int heroC1 = Color.parseColor(hasRoot ? "#0D2B22" : (hasOmni || hasShizuku || hasShizukuPlus ? "#102847" : "#1C2433"));
        int heroC2 = Color.parseColor(hasRoot ? "#071813" : (hasOmni || hasShizuku || hasShizukuPlus ? "#0A1426" : "#0F141E"));
        int heroBd = Color.parseColor(hasRoot ? "#1E6B47" : (hasOmni || hasShizuku || hasShizukuPlus ? "#2A5894" : "#2D394F"));
        String badgeText = hasRoot ? "ROOTED ANDROID"
                : hasOmni ? "OMNISHIZUKU INSTALLED"
                : (hasShizuku || hasShizukuPlus) ? "SHIZUKU INSTALLED"
                : "NO-ROOT SANDBOX";
        int badgeColor = hasRoot ? UiKit.OK : ((hasOmni || hasShizuku || hasShizukuPlus) ? UiKit.ACCENT : UiKit.WARN);

        LinearLayout hero = UiKit.heroCard(this, heroC1, heroC2, heroBd);
        hero.addView(UiKit.badge(this, badgeText, badgeColor));
        hero.addView(UiKit.spacer(this, 8));
        hero.addView(UiKit.text(this, "Host Power & Stability Bridge", 20, Color.WHITE, true));
        hero.addView(UiKit.text(this,
                "PocketPCX works without root. Connect OmniShizuku, Shizuku, or optional Android root to stop Android 12–16 from killing heavy PC sessions.",
                12, Color.parseColor("#C2D1E8"), false));
        body.addView(hero);

        // Live Environment Status
        LinearLayout statusCard = UiKit.card(this);
        statusCard.addView(UiKit.text(this, "Live Detection Status", 14, UiKit.ACCENT, true));
        addStatusRow(statusCard, "Android Version", "Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")", UiKit.TEXT);
        addStatusRow(statusCard, "Android Root (su)", hasRoot ? ("FOUND • " + suPath) : "NOT ROOTED (standard)", hasRoot ? UiKit.OK : UiKit.MUTED);
        addStatusRow(statusCard, "OmniShizuku", hasOmni ? "INSTALLED" : "NOT INSTALLED", hasOmni ? UiKit.OK : UiKit.MUTED);
        addStatusRow(statusCard, "Shizuku", hasShizuku ? "INSTALLED" : "NOT INSTALLED", hasShizuku ? UiKit.OK : UiKit.MUTED);
        if (hasShizukuPlus) {
            addStatusRow(statusCard, "Shizuku+", "INSTALLED", UiKit.OK);
        }
        addStatusRow(statusCard, "Wireless Debugging", wifiAdb ? "ON" : "OFF / Unknown", wifiAdb ? UiKit.OK : UiKit.WARN);
        body.addView(statusCard);

        // Card 1: OmniShizuku / Shizuku Companion
        LinearLayout compCard = UiKit.card(this);
        compCard.addView(UiKit.text(this, "OmniShizuku & Shizuku Companion", 14, UiKit.ACCENT, true));
        compCard.addView(UiKit.text(this,
                "OmniShizuku runs elevated Android utilities via Wireless Debugging (ADB) with no phone root required. Pair once in Developer Options, then run rish or apply tweaks below.",
                11, UiKit.MUTED, false));

        if (hasOmni) {
            Button openOmni = UiKit.primaryButton(this, "Open OmniShizuku");
            openOmni.setOnClickListener(v -> launchPackage(PKG_OMNISHIZUKU));
            compCard.addView(openOmni);
        } else {
            Button getOmni = UiKit.primaryButton(this, "Get OmniShizuku (Official GitHub)");
            getOmni.setOnClickListener(v -> openUrl(URL_OMNISHIZUKU));
            compCard.addView(getOmni);
        }

        LinearLayout row2 = UiKit.row(this);
        row2.setPadding(0, UiKit.dp(this, 8), 0, 0);
        Button shizBtn = UiKit.chipButton(this, hasShizuku ? "Open Shizuku" : "Get Shizuku", UiKit.SURFACE_ALT, UiKit.TEXT);
        shizBtn.setOnClickListener(v -> {
            if (hasShizuku) launchPackage(PKG_SHIZUKU);
            else openUrl(URL_SHIZUKU);
        });
        row2.addView(shizBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f));

        Button devBtn = UiKit.chipButton(this, "Developer Options", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
        devBtn.setOnClickListener(v -> openDeveloperOptions());
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f);
        dlp.leftMargin = UiKit.dp(this, 8);
        row2.addView(devBtn, dlp);
        compCard.addView(row2);
        body.addView(compCard);

        // Card 2: Android 12–16 Phantom Process Killer Fix
        LinearLayout pfkCard = UiKit.card(this);
        pfkCard.addView(UiKit.text(this, "Fix Background Kills (Android 12–16)", 14, UiKit.OK, true));
        pfkCard.addView(UiKit.text(this,
                "Android 12–16 kills background helper processes after 32 spawned threads/processes (Phantom Process Killer). Raising this limit keeps heavy Mode A Windows & Mode B QEMU sessions stable.",
                11, UiKit.MUTED, false));
        pfkCard.addView(UiKit.spacer(this, 6));
        TextView cmdBox = UiKit.mono(this, CMD_FIX_PHANTOM, 10, Color.parseColor("#A5D6FF"));
        cmdBox.setBackground(UiKit.roundRect(Color.parseColor("#0A111D"), UiKit.BORDER, 10, this));
        cmdBox.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
        pfkCard.addView(cmdBox);

        LinearLayout pfkBtns = UiKit.row(this);
        pfkBtns.setPadding(0, UiKit.dp(this, 8), 0, 0);
        Button copyFix = UiKit.chipButton(this, "Copy Fix Commands", UiKit.SURFACE_ALT, Color.WHITE);
        copyFix.setOnClickListener(v -> copyText("PocketPCX Phantom Fix", CMD_FIX_PHANTOM));
        pfkBtns.addView(copyFix, new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f));

        Button copyUndo = UiKit.chipButton(this, "Copy Restore", UiKit.SURFACE_ALT, UiKit.MUTED);
        copyUndo.setOnClickListener(v -> copyText("Restore Phantom Default", CMD_RESTORE_PHANTOM));
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f);
        ulp.leftMargin = UiKit.dp(this, 8);
        pfkBtns.addView(copyUndo, ulp);
        pfkCard.addView(pfkBtns);

        if (hasRoot) {
            Button applyRoot = UiKit.primaryButton(this, "Apply Fix via Root (su)");
            applyRoot.setBackground(UiKit.pill(UiKit.OK, 0, this));
            applyRoot.setTextColor(Color.parseColor("#06090F"));
            applyRoot.setOnClickListener(v -> confirmAndApplyRootFix(suPath, false));
            pfkCard.addView(applyRoot);

            Button restoreRoot = UiKit.secondaryButton(this, "Restore Android Default via Root (su)");
            restoreRoot.setOnClickListener(v -> confirmAndApplyRootFix(suPath, true));
            pfkCard.addView(restoreRoot);
        }
        body.addView(pfkCard);

        // Card 3: Honest PC Root / Admin Breakdown
        LinearLayout infoCard = UiKit.card(this);
        infoCard.addView(UiKit.text(this, "How Root & Admin Work Inside the PC", 14, UiKit.TEXT, true));
        infoCard.addView(UiKit.text(this,
                "• Mode A (Windows Apps): User-mode programs, files & registry already run with guest Administrator access inside the sandbox.\n" +
                "• Kernel drivers (.sys), BlueStacks, LDPlayer, Hyper-V, Defender & anti-cheat require a real Windows kernel — Android root or OmniShizuku cannot enable them in Mode A.\n" +
                "• Mode B (QEMU Virtual PC): Boots a separate full OS kernel — Linux VMs have real root (sudo su), and Windows VMs have real Administrator & kernel driver support.",
                11, UiKit.MUTED, false));

        Button copyWinCmd = UiKit.secondaryButton(this, "Copy Windows Admin Check (whoami /priv)");
        copyWinCmd.setOnClickListener(v -> copyText("Windows Admin Check", "whoami /priv"));
        infoCard.addView(copyWinCmd);
        body.addView(infoCard);

        // Card 4: Step-by-Step Setup Guide & FAQ
        LinearLayout faqCard = UiKit.card(this);
        faqCard.addView(UiKit.text(this, "FAQ: How to Set Up Shizuku / OmniShizuku", 14, UiKit.ACCENT, true));
        faqCard.addView(UiKit.text(this,
                "1. Does PocketPCX need phone root?\n" +
                "   No. Mode A (Windows) and Mode B (QEMU 9.2.0) both run without root on Android 10–16.\n\n" +
                "2. Will Shizuku / OmniShizuku work with PocketPCX?\n" +
                "   Yes — for Android host stability (stopping Android 12–16 from killing background PC sessions via the Phantom Process Killer fix above). It does NOT install Windows kernel (.sys) drivers or run BlueStacks/LDPlayer inside Mode A.\n\n" +
                "3. How to set up OmniShizuku or Shizuku (No Root, 5 steps):\n" +
                "   • Step 1: Install OmniShizuku (or Shizuku) using the button above.\n" +
                "   • Step 2: Connect your phone to Wi-Fi.\n" +
                "   • Step 3: Tap \"Developer Options\" above and turn ON \"Wireless debugging\".\n" +
                "     (Hidden? Open Android Settings → About Phone → tap Build Number 7 times.)\n" +
                "   • Step 4: Open OmniShizuku/Shizuku → tap Pairing → enter the 6-digit code from Wireless Debugging → tap Start.\n" +
                "   • Step 5: Tap \"Copy Fix Commands\" above and run them in OmniShizuku / rish (or PC ADB) once.\n\n" +
                "4. Why does Shizuku stop after rebooting the phone?\n" +
                "   That is normal on non-rooted phones. Turn Wireless Debugging on and tap Start again (takes 5 seconds).\n\n" +
                "5. Need real PC root or Windows kernel drivers?\n" +
                "   Use Mode B (Virtual PC / QEMU). Linux VMs have real root (sudo su) and Windows VMs have full kernel + driver support.",
                11, UiKit.MUTED, false));
        body.addView(faqCard);
    }

    private void addStatusRow(LinearLayout parent, String label, String val, int valColor) {
        LinearLayout r = UiKit.row(this);
        r.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 4));
        r.addView(UiKit.text(this, label, 12, UiKit.MUTED, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView tv = UiKit.mono(this, val, 10, valColor);
        r.addView(tv);
        parent.addView(r);
    }

    private String findSuBinary() {
        for (String p : SU_PATHS) {
            try {
                File f = new File(p);
                if (f.exists() && f.canExecute()) return p;
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private boolean isPackageInstalled(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean isWirelessDebuggingEnabled() {
        try {
            return Settings.Global.getInt(getContentResolver(), "adb_wifi_enabled", 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }

    private void launchPackage(String pkg) {
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) {
                startActivity(i);
            } else {
                Toast.makeText(this, "Cannot launch " + pkg, Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Launch failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openDeveloperOptions() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_SETTINGS));
            } catch (Throwable ignored) {}
            Toast.makeText(this, "Enable Developer Options in Android Settings first.", Toast.LENGTH_LONG).show();
        }
    }

    private void confirmAndApplyRootFix(String suPath, boolean restore) {
        final String script = restore ? CMD_RESTORE_PHANTOM : CMD_FIX_PHANTOM;
        new AlertDialog.Builder(this)
                .setTitle(restore ? "Restore Default Limit?" : "Apply Phantom Process Fix?")
                .setMessage("This will ask Android root (su) to run:\n\n" + script)
                .setPositiveButton(restore ? "Restore" : "Apply", (d, w) -> runHardcodedRootCmd(suPath, script))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void runHardcodedRootCmd(String suPath, String script) {
        new Thread(() -> {
            String result;
            try {
                Process p = new ProcessBuilder(suPath, "-c", script).redirectErrorStream(true).start();
                boolean ok = p.waitFor(10, TimeUnit.SECONDS);
                if (!ok) {
                    p.destroyForcibly();
                    result = "Timed out waiting for su confirmation.";
                } else {
                    StringBuilder sb = new StringBuilder();
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                        String line;
                        while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    }
                    int code = p.exitValue();
                    result = code == 0
                            ? "Applied successfully!"
                            : ("su exited with code " + code + (sb.length() > 0 ? (": " + sb.toString().trim()) : ""));
                }
            } catch (Throwable t) {
                result = "Root error: " + t.getMessage();
            }
            final String msg = result;
            runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
        }, "ppcx-su-cmd").start();
    }

    private void copyText(String label, String text) {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText(label, text));
            Toast.makeText(this, "Copied: " + label, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Copy failed: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }
}
