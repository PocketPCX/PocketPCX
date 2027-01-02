package com.pocketpcx.desktop.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Display;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.display.ExternalDisplayManager;
import com.pocketpcx.desktop.gpu.GpuEngine;
import com.pocketpcx.desktop.network.NetworkMonitor;
import com.pocketpcx.desktop.shell.DesktopDisplayPrefs;
import com.pocketpcx.desktop.sound.SoundEngine;
import java.util.ArrayList;
import java.util.List;

/** Persistent Settings screen for GPU, Audio, Display, Network, Security, and Updates. */
public class SettingsActivity extends Activity {
    private TextView gpuLabel, volLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "PC Settings", "Graphics, Audio, Display, Network & Security");

        // Graphics
        LinearLayout gCard = UiKit.card(this);
        gCard.addView(UiKit.text(this, "Graphics Profile", 13, UiKit.TEXT, true));
        gpuLabel = UiKit.mono(this, "Selected: " + GpuEngine.getMode(this), 11, UiKit.ACCENT);
        gCard.addView(gpuLabel);
        Button gBtn = UiKit.secondaryButton(this, "Change Graphics Mode");
        gBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Select Graphics Profile")
                .setItems(GpuEngine.MODES, (d, i) -> {
                    GpuEngine.setMode(this, GpuEngine.MODES[i]);
                    gpuLabel.setText("Selected: " + GpuEngine.MODES[i]);
                }).show());
        gCard.addView(gBtn);
        body.addView(gCard);

        // Audio
        LinearLayout aCard = UiKit.card(this);
        aCard.addView(UiKit.text(this, "Audio & Microphone", 13, UiKit.TEXT, true));
        volLabel = UiKit.mono(this, "Media Volume: " + SoundEngine.getMediaVolumePercent(this) +
                "% • AAudio Daemon: " + (SoundEngine.hasSoundDaemon(this) ? "Ready" : "Missing") +
                " • Mic: " + (SoundEngine.hasMicPermission(this) ? "Granted" : "Denied"), 11, UiKit.MUTED);
        aCard.addView(volLabel);
        for (String dev : SoundEngine.listOutputDevices(this)) {
            aCard.addView(UiKit.mono(this, "  • " + dev, 10, UiKit.TEXT));
        }
        Button vUp = UiKit.secondaryButton(this, "Volume +15%");
        vUp.setOnClickListener(v -> {
            SoundEngine.setMediaVolumePercent(this, SoundEngine.getMediaVolumePercent(this) + 15);
            volLabel.setText("Media Volume: " + SoundEngine.getMediaVolumePercent(this) + "%");
        });
        aCard.addView(vUp);
        Button mic = UiKit.secondaryButton(this, "Request Microphone Permission");
        mic.setOnClickListener(v -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 501));
        aCard.addView(mic);
        body.addView(aCard);

        // Display
        LinearLayout dCard = UiKit.card(this);
        dCard.addView(UiKit.text(this, "Displays (Phone / HDMI / USB-C)", 13, UiKit.TEXT, true));
        List<Display> displays = ExternalDisplayManager.listDisplays(this);
        for (Display d : displays) {
            dCard.addView(UiKit.mono(this, "  • " + ExternalDisplayManager.describeDisplay(d), 10, UiKit.TEXT));
        }
        List<Display> ext = ExternalDisplayManager.listExternalDisplays(this);
        Button extBtn = UiKit.secondaryButton(this, ext.isEmpty() ? "No External Display Connected" : "Project Status to External Display");
        extBtn.setOnClickListener(v -> {
            if (ext.isEmpty()) Toast.makeText(this, "Connect an HDMI / USB-C display first", Toast.LENGTH_SHORT).show();
            else ExternalDisplayManager.showStatusOnExternal(this, ext.get(0), "Active Desktop Output");
        });
        dCard.addView(extBtn);
        body.addView(dCard);

        // Desktop & Icon Size (persistent, synced with Display Settings on desktop)
        LinearLayout iCard = UiKit.card(this);
        final DesktopDisplayPrefs dPrefs = DesktopDisplayPrefs.load(this);
        iCard.addView(UiKit.text(this, "Desktop & Icon Size", 13, UiKit.TEXT, true));
        iCard.addView(UiKit.text(this, "Windows desktop icons & text (DPI)", 11, UiKit.MUTED, false));
        int[] dpis = {0, 96, 120, 144, 168, 192, 216, 240};
        String[] dpiLabels = {"Auto", "100%", "125%", "150%", "175%", "200%", "225%", "250%"};
        final List<Button> dpiBtns = new ArrayList<>();
        LinearLayout dr1 = UiKit.row(this);
        LinearLayout dr2 = UiKit.row(this);
        dr1.setPadding(0, UiKit.dp(this, 6), 0, 0);
        dr2.setPadding(0, UiKit.dp(this, 4), 0, 0);
        for (int i = 0; i < dpis.length; i++) {
            final int dv = dpis[i];
            Button b = UiKit.chipButton(this, dpiLabels[i], UiKit.SURFACE_ALT, UiKit.TEXT);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setTextSize(11);
            b.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
            boolean initAct = dv == dPrefs.dpiMode;
            b.setBackground(UiKit.pill(initAct ? UiKit.ACCENT : UiKit.SURFACE_ALT, 0, this));
            b.setTextColor(initAct ? Color.WHITE : UiKit.TEXT);
            b.setOnClickListener(v -> {
                dPrefs.dpiMode = dv;
                dPrefs.save(this);
                for (int j = 0; j < dpiBtns.size(); j++) {
                    boolean act = dpis[j] == dPrefs.dpiMode;
                    dpiBtns.get(j).setBackground(UiKit.pill(act ? UiKit.ACCENT : UiKit.SURFACE_ALT, 0, this));
                    dpiBtns.get(j).setTextColor(act ? Color.WHITE : UiKit.TEXT);
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1f);
            if (i % 4 > 0) dlp.leftMargin = UiKit.dp(this, 4);
            dpiBtns.add(b);
            (i < 4 ? dr1 : dr2).addView(b, dlp);
        }
        iCard.addView(dr1);
        iCard.addView(dr2);

        final TextView fabLbl = UiKit.text(this, "Floating button icon size (⌨ 🖱 ≡): " + dPrefs.floatingIconDp + " dp", 11, UiKit.MUTED, false);
        fabLbl.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 2));
        iCard.addView(fabLbl);
        SeekBar fabSeek = new SeekBar(this);
        fabSeek.setMax(36); // 32..68 dp
        fabSeek.setProgress(Math.max(0, Math.min(36, dPrefs.floatingIconDp - 32)));
        fabSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                dPrefs.floatingIconDp = 32 + p;
                fabLbl.setText("Floating button icon size (⌨ 🖱 ≡): " + dPrefs.floatingIconDp + " dp");
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {
                dPrefs.save(SettingsActivity.this);
            }
        });
        iCard.addView(fabSeek);

        Button cursorBtn = UiKit.secondaryButton(this, "➤  Arrow & Flashlight Studio (Style, Size & Glow)");
        cursorBtn.setOnClickListener(v -> com.pocketpcx.desktop.shell.CursorStudioDialog.show(this, updated -> {
            String fl = updated.cursorFlashlight ? (" + " + com.pocketpcx.desktop.shell.CursorRenderer.FLASH_NAMES[updated.cursorFlashColor] + " Glow") : "";
            Toast.makeText(this,
                    "Saved Arrow: " + com.pocketpcx.desktop.shell.CursorRenderer.STYLE_NAMES[updated.cursorStyle]
                            + " " + updated.cursorScalePct + "%" + fl,
                    Toast.LENGTH_SHORT).show();
        }));
        iCard.addView(cursorBtn);
        body.addView(iCard);

        // Network
        LinearLayout nCard = UiKit.card(this);
        nCard.addView(UiKit.text(this, "Network & DNS", 13, UiKit.TEXT, true));
        NetworkMonitor.Status ns = NetworkMonitor.inspect(this);
        nCard.addView(UiKit.mono(this, "Transport: " + ns.transport + " • Internet Validated: " + ns.validatedInternet +
                " • Metered: " + ns.metered + "\nDNS: " + ns.dnsServers, 10, UiKit.MUTED));
        body.addView(nCard);

        // Appearance (Dark / Light Theme)
        LinearLayout tCard = UiKit.card(this);
        tCard.addView(UiKit.text(this, "Appearance", 13, UiKit.TEXT, true));
        boolean dark = UiKit.isDark(this);
        Button themeBtn = UiKit.secondaryButton(this, dark ? "Switch to Light Theme" : "Switch to Dark Theme");
        themeBtn.setOnClickListener(v -> {
            UiKit.setDark(this, !dark);
            recreate();
        });
        tCard.addView(themeBtn);
        body.addView(tCard);

        // Custom Vulkan Driver Manager (Turnip / Adreno) + Thermal Guard
        LinearLayout vkCard = UiKit.card(this);
        vkCard.addView(UiKit.text(this, "Custom Vulkan Driver & Thermal Guard", 13, UiKit.TEXT, true));
        String activeVk = com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.getActiveDriverPath(this);
        boolean vkSupported = com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.isLoaderSupportedByEngine(this);
        vkCard.addView(UiKit.text(this,
                "Active driver: " + (activeVk.isEmpty() ? "System Default" : new java.io.File(activeVk).getName()) +
                "\nEngine loader status: " + (vkSupported ? "Supported by libpntgpu.so"
                        : "Stored & ELF-verified; bundled libpntgpu.so currently uses System Vulkan"),
                10, vkSupported ? UiKit.OK : UiKit.WARN, false));
        Button impVkBtn = UiKit.secondaryButton(this, "＋  Import Vulkan Driver (.zip / .so)");
        impVkBtn.setOnClickListener(v -> {
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(android.content.Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, 701);
        });
        vkCard.addView(impVkBtn);
        Button manageVkBtn = UiKit.secondaryButton(this, "Manage Installed Drivers / Reset");
        manageVkBtn.setOnClickListener(v -> showVulkanDriversDialog());
        vkCard.addView(manageVkBtn);

        android.widget.CheckBox tgCheck = new android.widget.CheckBox(this);
        tgCheck.setText("Thermal Alert (warn only at 70°C — never resizes desktop)");
        tgCheck.setTextColor(UiKit.TEXT);
        tgCheck.setChecked(dPrefs.thermalGuard);
        tgCheck.setOnCheckedChangeListener((btn, checked) -> {
            dPrefs.thermalGuard = checked;
            dPrefs.save(this);
        });
        vkCard.addView(tgCheck);
        body.addView(vkCard);

        // Quick Backup & Restore
        LinearLayout bkCard = UiKit.card(this);
        bkCard.addView(UiKit.text(this, "Quick Backup & Restore", 13, UiKit.TEXT, true));
        bkCard.addView(UiKit.text(this,
                "Backs up settings, desktop shortcuts & app metadata (skips multi-GB Windows system files).",
                10, UiKit.MUTED, false));
        Button bkBtn = UiKit.secondaryButton(this, "⊕  Create Backup Now");
        bkBtn.setOnClickListener(v -> new Thread(() -> {
            String msg = com.pocketpcx.desktop.storage.QuickBackupManager.createBackup(this);
            runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
        }).start());
        bkCard.addView(bkBtn);
        Button rsBtn = UiKit.secondaryButton(this, "↺  Restore / Manage Backups");
        rsBtn.setOnClickListener(v -> showBackupsDialog());
        bkCard.addView(rsBtn);
        body.addView(bkCard);

        // Security & Updates
        LinearLayout sCard = UiKit.card(this);
        sCard.addView(UiKit.text(this, "Security, Engines & Updates", 13, UiKit.TEXT, true));
        sCard.addView(UiKit.text(this,
                "• App Sandbox: Active (no root)\n" +
                "• EXE Consent Gate: Always On\n" +
                "• Hidden Telemetry: Disabled\n" +
                "• Mode A Note: Windows internal ACLs/containers are not enforced\n" +
                "• Current Version: PocketPCX v6.4.12 (Build 35)",
                11, UiKit.MUTED, false));
        Button oobeBtn = UiKit.secondaryButton(this, "Windows Account & Setup (OOBE)");
        oobeBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, com.pocketpcx.desktop.oobe.WindowsProfileActivity.class)));
        sCard.addView(oobeBtn);
        Button updBtn = UiKit.secondaryButton(this, "Open Update Manager");
        updBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, UpdateManagerActivity.class)));
        sCard.addView(updBtn);
        Button cleanBtn = UiKit.secondaryButton(this, "Storage Cleaner (Free Space Safely)");
        cleanBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, com.pocketpcx.desktop.storage.StorageCleanerActivity.class)));
        sCard.addView(cleanBtn);
        Button shizBtn = UiKit.secondaryButton(this, "Root & Shizuku Tools (OmniShizuku)");
        shizBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, ShizukuPowerActivity.class)));
        sCard.addView(shizBtn);
        Button engBtn = UiKit.secondaryButton(this, "Open Engine Manager");
        engBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, com.pocketpcx.desktop.engine.EngineManagerActivity.class)));
        sCard.addView(engBtn);
        Button tgBtn = UiKit.secondaryButton(this, "✈  Official Telegram: @PocketPCX");
        tgBtn.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://t.me/PocketPCX")));
            } catch (Throwable t) {
                Toast.makeText(this, "https://t.me/PocketPCX", Toast.LENGTH_LONG).show();
            }
        });
        sCard.addView(tgBtn);
        body.addView(sCard);

        // About & Open Source Credits
        LinearLayout aboutCard = UiKit.card(this);
        aboutCard.addView(UiKit.text(this, "About & Open Source Credits", 13, UiKit.TEXT, true));
        aboutCard.addView(UiKit.text(this,
                "PocketPCX v6.4.12 (Build 35) • com.pocketpcx.desktop\n" +
                "Based on PocketNT, https://github.com/everettjf/PocketNT\n" +
                "Licensed under GNU GPL v3.0 + Section 7 Additional Terms.",
                11, UiKit.MUTED, false));
        Button creditsBtn = UiKit.secondaryButton(this, "View Full Licenses & Attribution");
        creditsBtn.setOnClickListener(v -> startActivity(new android.content.Intent(this, HelpLicensesActivity.class)));
        aboutCard.addView(creditsBtn);
        Button ghBtn = UiKit.secondaryButton(this, "Open PocketNT GitHub (Upstream)");
        ghBtn.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/everettjf/PocketNT")));
            } catch (Throwable t) {
                Toast.makeText(this, "https://github.com/everettjf/PocketNT", Toast.LENGTH_LONG).show();
            }
        });
        aboutCard.addView(ghBtn);
        body.addView(aboutCard);
    }

    private void showVulkanDriversDialog() {
        final List<com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.DriverEntry> list =
                com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.list(this);
        String[] opts = new String[list.size() + 1];
        opts[0] = "System Default Vulkan" + (com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.getActiveDriverPath(this).isEmpty() ? "  ✓" : "");
        for (int i = 0; i < list.size(); i++) {
            com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.DriverEntry e = list.get(i);
            opts[i + 1] = e.soFile.getName() + " (" + UiKit.formatBytes(e.sizeBytes) + ")" + (e.active ? "  ✓" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("Custom Vulkan Drivers")
                .setItems(opts, (d, which) -> {
                    if (which == 0) {
                        com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.setActiveDriverPath(this, "");
                        recreate();
                    } else {
                        final com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.DriverEntry e = list.get(which - 1);
                        new AlertDialog.Builder(this)
                                .setTitle(e.soFile.getName())
                                .setItems(new String[]{"Use this driver", "Delete driver"}, (d2, w2) -> {
                                    if (w2 == 0) com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.setActiveDriverPath(this, e.soFile.getAbsolutePath());
                                    else com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.remove(this, e);
                                    recreate();
                                }).show();
                    }
                })
                .setNegativeButton("Close", null).show();
    }

    private void showBackupsDialog() {
        final List<java.io.File> list = com.pocketpcx.desktop.storage.QuickBackupManager.listBackups(this);
        if (list.isEmpty()) {
            Toast.makeText(this, "No backups yet. Tap Create Backup Now.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            labels[i] = list.get(i).getName() + " (" + UiKit.formatBytes(list.get(i).length()) + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle("Quick Backups")
                .setItems(labels, (d, which) -> {
                    final java.io.File f = list.get(which);
                    new AlertDialog.Builder(this)
                            .setTitle(f.getName())
                            .setItems(new String[]{"Restore backup", "Delete backup"}, (d2, w2) -> {
                                if (w2 == 0) {
                                    new Thread(() -> {
                                        String msg = com.pocketpcx.desktop.storage.QuickBackupManager.restoreBackup(this, f);
                                        runOnUiThread(() -> {
                                            Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                                            recreate();
                                        });
                                    }).start();
                                } else {
                                    f.delete();
                                    Toast.makeText(this, "Deleted " + f.getName(), Toast.LENGTH_SHORT).show();
                                }
                            }).show();
                })
                .setNegativeButton("Close", null).show();
    }

    @Override
    protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 701 && res == RESULT_OK && data != null && data.getData() != null) {
            android.net.Uri uri = data.getData();
            String raw = com.pocketpcx.desktop.core.SafUtils.resolveDisplayName(this, uri, "driver.zip");
            final String safe = new java.io.File(raw.replace('\\', '/')).getName();
            new Thread(() -> {
                java.io.File tmp = new java.io.File(getCacheDir(), safe);
                try {
                    com.pocketpcx.desktop.core.SafUtils.copyFromUri(this, uri, tmp, null);
                    String msg = com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.importDriver(this, tmp, safe);
                    tmp.delete();
                    runOnUiThread(() -> {
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        recreate();
                    });
                } catch (Throwable t) {
                    tmp.delete();
                    runOnUiThread(() -> Toast.makeText(this, "Driver import failed: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }
}
