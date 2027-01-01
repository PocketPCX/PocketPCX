package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.updates.GitHubUpdateChecker;
import com.pocketpcx.desktop.updates.UpdateDialog;

/** Update Manager with automatic GitHub Releases popup, direct APK installer, and Telegram link. */
public class UpdateManagerActivity extends Activity {
    private TextView checkStatus;
    private TextView skippedInfo;
    private Button clearSkipBtn;
    private String currentVersion;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentVersion = GitHubUpdateChecker.getInstalledVersion(this);
        LinearLayout body = UiKit.pageRoot(this, "Update Manager", "PocketPCX v" + currentVersion);

        LinearLayout hero = UiKit.heroCard(this,
                Color.parseColor("#112645"), Color.parseColor("#0A1322"), Color.parseColor("#2A4978"));
        hero.addView(UiKit.badge(this, "CURRENT • v" + currentVersion, UiKit.OK));
        hero.addView(UiKit.spacer(this, 8));
        hero.addView(UiKit.text(this, "PocketPCX v" + currentVersion + " (Build 30)", 20, Color.WHITE, true));
        TextView status = UiKit.text(this,
                "In-app update prompts with multi-version changelogs and direct HTTPS APK installation. Your Windows files stay untouched.",
                12, Color.parseColor("#C2D1E8"), false);
        hero.addView(status);

        Button tgBtn = UiKit.primaryButton(this, "Check Official Channel (@PocketPCX)");
        tgBtn.setOnClickListener(v -> openUrl("https://t.me/PocketPCX"));
        hero.addView(tgBtn);
        body.addView(hero);

        // Automatic Update Check Controls
        LinearLayout autoCard = UiKit.card(this);
        autoCard.addView(UiKit.text(this, "Automatic Update Popup", 14, UiKit.ACCENT, true));
        LinearLayout swRow = UiKit.row(this);
        swRow.setGravity(Gravity.CENTER_VERTICAL);
        swRow.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 4));
        TextView swLabel = UiKit.text(this, "Notify automatically when a new release is out", 12, UiKit.TEXT, false);
        LinearLayout.LayoutParams lblLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        swRow.addView(swLabel, lblLp);
        Switch autoSw = new Switch(this);
        autoSw.setChecked(GitHubUpdateChecker.isAutoCheckEnabled(this));
        autoSw.setOnCheckedChangeListener((btn, checked) -> GitHubUpdateChecker.setAutoCheckEnabled(this, checked));
        swRow.addView(autoSw);
        autoCard.addView(swRow);

        skippedInfo = UiKit.mono(this, "", 10, UiKit.MUTED);
        autoCard.addView(skippedInfo);

        clearSkipBtn = UiKit.secondaryButton(this, "Reset Skipped Version");
        clearSkipBtn.setOnClickListener(v -> {
            GitHubUpdateChecker.clearSkippedVersion(this);
            refreshSkippedUi();
            Toast.makeText(this, "Skipped version cleared.", Toast.LENGTH_SHORT).show();
        });
        autoCard.addView(clearSkipBtn);
        refreshSkippedUi();
        body.addView(autoCard);

        // Configurable GitHub Releases Checker
        LinearLayout ghCard = UiKit.card(this);
        ghCard.addView(UiKit.text(this, "GitHub Releases Update Checker", 14, UiKit.ACCENT, true));
        ghCard.addView(UiKit.text(this,
                "Checks public GitHub Releases (default: PocketPCX/PocketPCX). When a newer APK is found, the update popup opens directly with release notes and Download/Install.",
                11, UiKit.MUTED, false));
        final EditText repoInput = new EditText(this);
        repoInput.setHint("e.g. PocketPCX/PocketPCX");
        repoInput.setTextColor(UiKit.TEXT);
        repoInput.setHintTextColor(UiKit.MUTED);
        repoInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        repoInput.setText(GitHubUpdateChecker.getRepo(this));
        ghCard.addView(repoInput);

        checkStatus = UiKit.mono(this,
                GitHubUpdateChecker.getRepo(this).isEmpty() ? "Status: No GitHub repo configured yet." : "Status: Ready to check.",
                10, UiKit.MUTED);
        checkStatus.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 6));
        ghCard.addView(checkStatus);

        Button checkBtn = UiKit.secondaryButton(this, "Check Latest Release Now");
        checkBtn.setOnClickListener(v -> {
            String repo = repoInput.getText().toString().trim();
            if (!GitHubUpdateChecker.setRepo(this, repo)) {
                Toast.makeText(this, "Enter owner/repo format (or leave blank)", Toast.LENGTH_SHORT).show();
                return;
            }
            if (repo.isEmpty()) {
                checkStatus.setText("Status: Repo cleared.");
                return;
            }
            checkStatus.setText("Checking api.github.com/repos/" + repo + " ...");
            new Thread(() -> {
                GitHubUpdateChecker.ReleaseInfo info = GitHubUpdateChecker.checkUpdates(repo, currentVersion);
                runOnUiThread(() -> {
                    if (!info.ok) {
                        checkStatus.setText("Error: " + info.error);
                        return;
                    }
                    if (info.updateAvailable) {
                        checkStatus.setText("UPDATE AVAILABLE: " + info.tag + "\n" + info.name);
                        UpdateDialog.show(this, info, currentVersion);
                    } else {
                        checkStatus.setText("Up to date! Latest release: " + info.tag);
                    }
                });
            }).start();
        });
        ghCard.addView(checkBtn);
        body.addView(ghCard);

        LinearLayout notes = UiKit.card(this);
        notes.addView(UiKit.text(this, "What's New in v6.4.7", 14, UiKit.TEXT, true));
        notes.addView(UiKit.text(this,
                "• Fixed QEMU 'could not load PC BIOS OVMF_CODE.fd' exit (1): switched both OVMF_CODE.fd and QEMU_EFI.fd to pflash inside internal ext4 storage and blocked stale UEFI_AAVMF on x86_64\n" +
                "• Fixed Kali Linux ARM64 networking: ARM64 Mode B now always uses virtio-net-pci so Kali NetInst gets internet/DHCP cleanly\n" +
                "• Added 1-tap Kali Linux disk auto-setup (KaliSetupHelper): creates a 20 GB dynamic QCOW2 disk (~256 KB initially) & lets you pick Installer vs Installed Disk from Home, Virtual PC, or OS Download Hub\n" +
                "• Fixed Mode B Keyboard & Touch: added floating ⌨ button, KBD/SPC/BKSP keys, real CTRL/ALT latches, and fixed Enter/Backspace/Tab/Esc/Arrow/F1–F12 X11 keysyms\n" +
                "• Extended ARM64 UEFI VNC (90s) & QMP (75s) startup timeouts with honest 'Booting ARM64 UEFI (20–60s)...' status pill\n" +
                "• Preserves v6.4.6 Start Menu username (POCKETPCX_USERNAME) and 1-page Windows 11 Setup (OOBE)",
                12, UiKit.MUTED, false));
        body.addView(notes);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshSkippedUi();
        UpdateDialog.resumePendingInstallIfPermitted(this);
    }

    private void refreshSkippedUi() {
        String sk = GitHubUpdateChecker.getSkippedVersion(this);
        if (sk == null || sk.isEmpty()) {
            skippedInfo.setText("Skipped version: None");
            clearSkipBtn.setVisibility(View.GONE);
        } else {
            skippedInfo.setText("Skipped version: " + sk);
            clearSkipBtn.setVisibility(View.VISIBLE);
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
