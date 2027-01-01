package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.updates.GitHubUpdateChecker;

/** Update Manager with real configurable GitHub Releases checker + official Telegram channel link. */
public class UpdateManagerActivity extends Activity {
    private static final String CURRENT_VERSION = "6.1.3";
    private TextView checkStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "Update Manager", "PocketPCX v" + CURRENT_VERSION);

        LinearLayout hero = UiKit.heroCard(this,
                Color.parseColor("#112645"), Color.parseColor("#0A1322"), Color.parseColor("#2A4978"));
        hero.addView(UiKit.badge(this, "CURRENT • v" + CURRENT_VERSION, UiKit.OK));
        hero.addView(UiKit.spacer(this, 8));
        hero.addView(UiKit.text(this, "PocketPCX v" + CURRENT_VERSION + " (Build 16)", 20, Color.WHITE, true));
        TextView status = UiKit.text(this, "Verified official updates only. Virtual disks & Windows files are never replaced.", 12, Color.parseColor("#C2D1E8"), false);
        hero.addView(status);

        Button tgBtn = UiKit.primaryButton(this, "Check Official Channel (@PocketPCX)");
        tgBtn.setOnClickListener(v -> openUrl("https://t.me/PocketPCX"));
        hero.addView(tgBtn);
        body.addView(hero);

        // Configurable GitHub Releases Checker
        LinearLayout ghCard = UiKit.card(this);
        ghCard.addView(UiKit.text(this, "GitHub Releases Update Checker", 14, UiKit.ACCENT, true));
        ghCard.addView(UiKit.text(this,
                "Optional: enter your public GitHub repo (owner/repo) to check for newer APK releases automatically.",
                11, UiKit.MUTED, false));
        final EditText repoInput = new EditText(this);
        repoInput.setHint("e.g. username/PocketPCX");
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

        Button checkBtn = UiKit.secondaryButton(this, "Save Repo & Check Latest Release");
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
                GitHubUpdateChecker.ReleaseInfo info = GitHubUpdateChecker.checkLatest(repo, CURRENT_VERSION);
                runOnUiThread(() -> {
                    if (!info.ok) {
                        checkStatus.setText("Error: " + info.error);
                        return;
                    }
                    if (info.updateAvailable) {
                        checkStatus.setText("UPDATE AVAILABLE: " + info.tag + "\n" + info.name);
                        Button dl = UiKit.primaryButton(this, "Open Release " + info.tag);
                        dl.setOnClickListener(x -> openUrl(!info.apkUrl.isEmpty() ? info.apkUrl : info.htmlUrl));
                        ghCard.addView(dl);
                    } else {
                        checkStatus.setText("Up to date! Latest release: " + info.tag);
                    }
                });
            }).start();
        });
        ghCard.addView(checkBtn);
        body.addView(ghCard);

        LinearLayout notes = UiKit.card(this);
        notes.addView(UiKit.text(this, "What's New in v6.1.3", 14, UiKit.TEXT, true));
        notes.addView(UiKit.text(this,
                "• Bundled ALL missing QEMU option ROMs (efi-e1000, efi-virtio, pxe-*, vgabios-ramfb, kvmvapic, linuxboot_dma, bios-256k)\n" +
                "• Added automatic retry loops for both QMP & VNC/RFB (no more instant ECONNREFUSED on slow boots)\n" +
                "• Added RFB DesktopSize (-223) dynamic resolution support + aspect-ratio preserving display\n" +
                "• Live QEMU log tailing & clear exit code diagnostics right on screen (143/137/139/1)\n" +
                "• Faster TCG x86_64 profile (smm=off, qemu64+SSE4.2, capped 4 vCPUs) + single-thread input executor\n" +
                "• GitHub Update Checker now defaults to PocketPCX/PocketPCX out of the box",
                12, UiKit.MUTED, false));
        body.addView(notes);
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }
}
