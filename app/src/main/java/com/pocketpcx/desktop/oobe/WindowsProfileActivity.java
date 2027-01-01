package com.pocketpcx.desktop.oobe;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import com.pocketpcx.desktop.storage.FileExplorerActivity;
import com.pocketpcx.desktop.storage.IsoManagerActivity;

import java.io.File;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/**
 * Real Windows Account, User Profile & Setup Status Inspector.
 *
 * Displays actual Mode A C:\Users\* folders on disk (zero fabricated profiles),
 * explains Mode B's official Windows-managed Microsoft Account lifecycle,
 * and lets users re-run First-Time Setup (OOBE) without deleting data.
 */
public class WindowsProfileActivity extends Activity {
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
        LinearLayout body = UiKit.pageRoot(this, "Windows Account & Setup", "Real profile status, region & OOBE");

        boolean done = WindowsOobePrefs.isCompleted(this);
        boolean deferred = WindowsOobePrefs.isDeferred(this);
        String badgeText = WindowsOobePrefs.getSetupStatusBadge(this);
        int badgeColor = done ? UiKit.OK : (deferred ? UiKit.WARN : UiKit.ACCENT);

        // 1. Setup Status Hero Card
        LinearLayout hero = UiKit.heroCard(this,
                Color.parseColor(done ? "#0B3322" : "#0F2A54"),
                Color.parseColor(done ? "#081C15" : "#0A1529"),
                Color.parseColor(done ? "#1E6B47" : "#2A528A"));
        LinearLayout hRow = UiKit.row(this);
        hRow.addView(UiKit.text(this, done ? "First-Time Setup Complete" : "First-Time Setup Pending", 19, Color.WHITE, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        hRow.addView(UiKit.badge(this, badgeText, badgeColor));
        hero.addView(hRow);

        String sub = done && WindowsOobePrefs.getCompletedAt(this) > 0
                ? "Completed " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(new Date(WindowsOobePrefs.getCompletedAt(this)))
                    + " • Existing accounts & files are preserved across updates."
                : "Run the Windows 11-style setup wizard to configure region, keyboard, network, privacy & account mode.";
        TextView hSub = UiKit.text(this, sub, 12, Color.parseColor("#C2D1E8"), false);
        hSub.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 6));
        hero.addView(hSub);

        Button rerunBtn = UiKit.primaryButton(this,
                done ? "Re-run First-Time Setup (OOBE)" : "▶   Start First-Time Setup (OOBE)");
        if (!done) {
            rerunBtn.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
            rerunBtn.setTextColor(Color.WHITE);
        }
        rerunBtn.setOnClickListener(v -> {
            Intent i = new Intent(this, WindowsOobeActivity.class);
            i.putExtra("fresh_install", !done);
            startActivity(i);
        });
        hero.addView(rerunBtn);
        body.addView(hero);

        // 2. Saved Preferences (Real env vars)
        WindowsOobePrefs.RegionOption reg = WindowsOobePrefs.findRegion(WindowsOobePrefs.getRegionCode(this));
        WindowsOobePrefs.KeyboardOption kb = WindowsOobePrefs.findKeyboard(WindowsOobePrefs.getKeyboardKlid(this));
        boolean isMsB = WindowsOobePrefs.ACCOUNT_MODE_MS_B.equals(WindowsOobePrefs.getAccountMode(this));

        LinearLayout prefCard = UiKit.card(this);
        prefCard.addView(UiKit.text(this, "Applied Setup Settings", 14, UiKit.TEXT, true));
        prefCard.addView(UiKit.mono(this,
                "Start Menu Name: " + WindowsOobePrefs.getDisplayUsername(this) + "  (POCKETPCX_USERNAME)\n"
                        + "Home Folder:     C:\\Users\\user  (preserved for compatibility)\n"
                        + "Region / TZ:     " + reg.country + "  (TZ=" + reg.timezoneId + ")\n"
                        + "Keyboard:        " + kb.label + "  (POCKETNT_KEYBOARD=" + kb.klid + ")\n"
                        + "Account Mode:    " + (isMsB ? "Mode B — Official Windows OOBE" : "Mode A — Local Profile") + "\n"
                        + "Auto-Updates:    " + (WindowsOobePrefs.isAutoUpdateEnabled(this) ? "On" : "Manual only")
                        + "  •  Logs: " + (WindowsOobePrefs.isLocalLogsEnabled(this) ? "Local" : "Minimal")
                        + "  •  Clip: " + (WindowsOobePrefs.isClipboardHistoryEnabled(this) ? "On" : "Off"),
                11, UiKit.MUTED));
        body.addView(prefCard);

        // 3. Real Mode A Windows User Profile Inspector
        File rootfs = SandboxPaths.rootfsDir(this);
        boolean hasRootfs = new File(rootfs, "Windows/System32/ntdll.dll").isFile();
        LinearLayout modeACard = UiKit.card(this);
        LinearLayout maHead = UiKit.row(this);
        maHead.addView(UiKit.text(this, "Mode A — Windows User Profiles", 14, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        maHead.addView(UiKit.badge(this, hasRootfs ? "INSTALLED" : "NOT INSTALLED", hasRootfs ? UiKit.OK : UiKit.WARN));
        modeACard.addView(maHead);

        if (hasRootfs) {
            List<WindowsOobePrefs.UserProfileInfo> profiles = WindowsOobePrefs.inspectModeAProfiles(rootfs);
            if (profiles.isEmpty()) {
                modeACard.addView(UiKit.text(this,
                        "No user folder exists in C:\\Users yet. Launch Mode A once so Windows creates C:\\Users\\user automatically.",
                        12, UiKit.MUTED, false));
            } else {
                for (WindowsOobePrefs.UserProfileInfo info : profiles) {
                    LinearLayout rowCard = new LinearLayout(this);
                    rowCard.setOrientation(LinearLayout.VERTICAL);
                    rowCard.setBackground(UiKit.roundRect(UiKit.SURFACE_ALT, UiKit.BORDER_SOFT, 12, this));
                    rowCard.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
                    LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rLp.topMargin = UiKit.dp(this, 8);
                    rowCard.setLayoutParams(rLp);

                    LinearLayout topR = UiKit.row(this);
                    topR.addView(UiKit.text(this, "👤  " + info.folderName, 14, UiKit.TEXT, true),
                            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    topR.addView(UiKit.badge(this,
                            info.isPrimaryModeAUser ? "ACTIVE LOCAL" : "FOUND",
                            info.isPrimaryModeAUser ? UiKit.OK : UiKit.ACCENT));
                    rowCard.addView(topR);

                    String folders = buildFolderList(info);
                    rowCard.addView(UiKit.mono(this,
                            "Path: " + info.windowsPath + "\n"
                                    + "Size: " + UiKit.formatBytes(info.sizeBytes) + " (preserved across restarts)\n"
                                    + "Folders: " + folders,
                            10, UiKit.MUTED));
                    modeACard.addView(rowCard);
                }
            }
            Button fmBtn = UiKit.secondaryButton(this, "Open Files in File Manager");
            fmBtn.setOnClickListener(v -> startActivity(new Intent(this, FileExplorerActivity.class)));
            modeACard.addView(fmBtn);
        } else {
            modeACard.addView(UiKit.text(this,
                    "Install Windows 11 ARM64 in Mode A first to inspect real C:\\Users\\* account folders.",
                    12, UiKit.MUTED, false));
        }

        TextView maLimit = UiKit.text(this,
                "Mode A limitation: User-mode NT kernel uses local account \"user\" (USERNAME=user) without Winlogon, CloudAP, or TPM. Microsoft Account cloud sign-in is NOT supported in Mode A.",
                10, UiKit.WARN, false);
        maLimit.setPadding(0, UiKit.dp(this, 8), 0, 0);
        modeACard.addView(maLimit);
        body.addView(modeACard);

        // 4. Mode B Virtual PC (Real Microsoft Account via Windows OOBE)
        VmProfile modeBProfile = null;
        for (VmProfile p : VmProfile.loadAll(this)) {
            if ("MODE_B_QEMU".equals(p.engineMode)) {
                modeBProfile = p;
                break;
            }
        }
        LinearLayout modeBCard = UiKit.card(this);
        LinearLayout mbHead = UiKit.row(this);
        mbHead.addView(UiKit.text(this, "Mode B — Microsoft Account (QEMU)", 14, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        mbHead.addView(UiKit.badge(this, "GENUINE OOBE", UiKit.ACCENT));
        modeBCard.addView(mbHead);

        if (modeBProfile != null) {
            boolean hasIso = modeBProfile.isoPath != null && !modeBProfile.isoPath.isEmpty() && new File(modeBProfile.isoPath).isFile();
            boolean hasDisk = modeBProfile.diskPath != null && !modeBProfile.diskPath.isEmpty() && new File(modeBProfile.diskPath).isFile();
            modeBCard.addView(UiKit.mono(this,
                    "Profile:  " + modeBProfile.name + "\n"
                            + "Arch/FW:  " + modeBProfile.guestArch + " / " + modeBProfile.firmware + "\n"
                            + "ISO:      " + (hasIso ? new File(modeBProfile.isoPath).getName() : "(none attached)") + "\n"
                            + "Disk:     " + (hasDisk ? new File(modeBProfile.diskPath).getName() : "(none attached)"),
                    10, UiKit.MUTED));
            final VmProfile target = modeBProfile;
            Button bootBtn = UiKit.secondaryButton(this, hasIso || hasDisk
                    ? "▶  Launch Mode B Virtual PC"
                    : "Attach Windows ISO in ISO Manager");
            bootBtn.setOnClickListener(v -> {
                if (hasIso || hasDisk) {
                    Intent i = new Intent(this, DesktopHostActivity.class);
                    i.putExtra("profile_id", target.id);
                    startActivity(i);
                } else {
                    startActivity(new Intent(this, IsoManagerActivity.class));
                }
            });
            modeBCard.addView(bootBtn);
        }

        modeBCard.addView(UiKit.text(this,
                "In Mode B, Windows itself creates and manages your Microsoft Account profile (C:\\Users\\<Name>) inside the virtual disk and preserves it across VM restarts. PocketPCX never inspects, intercepts, or stores Microsoft passwords or MFA tokens.\n\n"
                        + "Known limitations: QEMU runs without emulated TPM 2.0 / Secure Boot keys, and software TCG is slower than Mode A.",
                11, UiKit.MUTED, false));

        Button msBtn = UiKit.secondaryButton(this, "↗  Manage Account on account.microsoft.com");
        msBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://account.microsoft.com/")));
            } catch (Throwable t) {
                Toast.makeText(this, "https://account.microsoft.com/", Toast.LENGTH_LONG).show();
            }
        });
        modeBCard.addView(msBtn);
        body.addView(modeBCard);
    }

    private String buildFolderList(WindowsOobePrefs.UserProfileInfo info) {
        StringBuilder sb = new StringBuilder();
        if (info.hasDesktop) sb.append("Desktop, ");
        if (info.hasDocuments) sb.append("Documents, ");
        if (info.hasDownloads) sb.append("Downloads, ");
        if (info.hasPictures) sb.append("Pictures, ");
        if (info.hasAppData) sb.append("AppData, ");
        if (sb.length() == 0) return "(created on first boot)";
        return sb.substring(0, sb.length() - 2);
    }
}
