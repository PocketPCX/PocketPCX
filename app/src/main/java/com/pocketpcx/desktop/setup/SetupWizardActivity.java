package com.pocketpcx.desktop.setup;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.List;

/** Streamlined 1-tap Import ISO / ESD / WIM → Instant Verify → Start PC screen. */
public class SetupWizardActivity extends Activity {
    private static final int REQ_PICK_IMAGE = 201;
    private TextView statusView, reportView;
    private ProgressBar progressBar;
    private Button startNowBtn, extractBtn;
    private File selectedImage;
    private String profileId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        profileId = getIntent().getStringExtra("profile_id");
        LinearLayout body = UiKit.pageRoot(this, "Import ISO / ESD", "Use a file you already downloaded");

        LinearLayout hero = UiKit.heroCard(this,
                Color.parseColor("#132645"), Color.parseColor("#0B1323"), Color.parseColor("#2A4978"));
        hero.addView(UiKit.text(this, "Already have an OS file?", 20, UiKit.TEXT, true));
        hero.addView(UiKit.text(this, "Pick any .ISO, .ESD, or .WIM file to import & boot.", 12, UiKit.MUTED, false));
        Button pickBtn = UiKit.primaryButton(this, "＋   Choose ISO / ESD / WIM File");
        pickBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_PICK_IMAGE);
        });
        hero.addView(pickBtn);

        progressBar = UiKit.bar(this, 0, UiKit.ACCENT);
        progressBar.setVisibility(View.GONE);
        hero.addView(progressBar);

        statusView = UiKit.mono(this, "Waiting for file...", 11, UiKit.MUTED);
        statusView.setPadding(0, UiKit.dp(this, 8), 0, 0);
        hero.addView(statusView);
        body.addView(hero);

        LinearLayout info = UiKit.card(this);
        reportView = UiKit.mono(this, "No file imported yet.", 11, UiKit.MUTED);
        info.addView(reportView);

        extractBtn = UiKit.primaryButton(this, "Install Windows & Start PC (Mode A)");
        extractBtn.setVisibility(View.GONE);
        extractBtn.setOnClickListener(v -> extractAndStart());
        info.addView(extractBtn);

        startNowBtn = UiKit.primaryButton(this, "▶   Attach ISO & Start PC (Mode B)");
        startNowBtn.setBackground(UiKit.pill(UiKit.OK, 0, this));
        startNowBtn.setTextColor(Color.parseColor("#06090F"));
        startNowBtn.setVisibility(View.GONE);
        startNowBtn.setOnClickListener(v -> attachAndStart());
        info.addView(startNowBtn);
        body.addView(info);

        Button getOfficial = UiKit.secondaryButton(this, "Need a file? Download Official Windows →");
        getOfficial.setOnClickListener(v -> startActivity(new Intent(this, OsDownloadHubActivity.class)));
        body.addView(getOfficial);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_PICK_IMAGE && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            progressBar.setVisibility(View.VISIBLE);
            progressBar.setIndeterminate(true);
            statusView.setText("Importing file...");
            new Thread(() -> {
                try {
                    String name = com.pocketpcx.desktop.core.SafUtils.resolveDisplayName(this, uri, "image_" + System.currentTimeMillis() + ".iso");
                    File dest = com.pocketpcx.desktop.core.SafUtils.uniqueFile(SandboxPaths.isosDir(this), name);
                    long copied = com.pocketpcx.desktop.core.SafUtils.copyFromUri(this, uri, dest,
                            c -> runOnUiThread(() -> statusView.setText("Copying " + dest.getName() + ": " + UiKit.formatBytes(c))));
                    selectedImage = dest;
                    runOnUiThread(() -> statusView.setText("Verifying format & SHA-256..."));
                    String json = NativeCore.inspectImage(dest.getAbsolutePath());
                    String sha = NativeCore.sha256File(dest.getAbsolutePath());
                    JSONObject o = new JSONObject(json);
                    boolean ok = o.optBoolean("valid");
                    String fmt = o.optString("format", "Unknown");
                    boolean bootable = o.optBoolean("isElToritoBootable");
                    String rec = o.optString("recommendedMode");

                    String lowerName = dest.getName().toLowerCase(java.util.Locale.US);
                    boolean isIso = lowerName.endsWith(".iso");
                    boolean isEsdOrWim = lowerName.endsWith(".esd") || lowerName.endsWith(".wim");

                    // Only attach actual bootable .iso images to Mode B (QEMU cannot boot .esd/.wim)
                    if (ok && isIso) attachSilently(dest);

                    String summary = "Format: " + fmt + "  •  " + UiKit.formatBytes(dest.length()) + "\n"
                            + "Bootable: " + (bootable ? "YES" : "NO") + "  •  Mode: " + rec + "\n"
                            + (isEsdOrWim ? "Note: .ESD/.WIM installs via Mode A (not directly bootable in QEMU Mode B).\n" : "")
                            + "SHA-256: " + (sha.length() > 20 ? sha.substring(0, 20) + "..." : sha);
                    runOnUiThread(() -> {
                        progressBar.setIndeterminate(false);
                        progressBar.setProgress(1000);
                        statusView.setText(ok ? "READY!" : "Unsupported or corrupted image");
                        statusView.setTextColor(ok ? UiKit.OK : UiKit.WARN);
                        reportView.setText(summary);
                        extractBtn.setVisibility(ok ? View.VISIBLE : View.GONE);
                        startNowBtn.setVisibility(ok && isIso ? View.VISIBLE : View.GONE);
                    });
                } catch (Throwable t) {
                    runOnUiThread(() -> {
                        progressBar.setVisibility(View.GONE);
                        statusView.setText("Error: " + t.getMessage());
                        statusView.setTextColor(UiKit.ERR);
                    });
                }
            }).start();
        }
    }

    private void attachSilently(File img) {
        List<VmProfile> all = VmProfile.loadAll(this);
        for (VmProfile p : all) {
            if ((profileId != null && p.id.equals(profileId)) || (profileId == null && "MODE_B_QEMU".equals(p.engineMode))) {
                p.isoPath = img.getAbsolutePath();
                VmProfile.upsert(this, p);
                return;
            }
        }
    }

    private void attachAndStart() {
        if (selectedImage == null) return;
        attachSilently(selectedImage);
        Intent i = new Intent(this, DesktopHostActivity.class);
        for (VmProfile p : VmProfile.loadAll(this)) {
            if ("MODE_B_QEMU".equals(p.engineMode)) {
                i.putExtra("profile_id", p.id);
                break;
            }
        }
        startActivity(i);
    }

    private void extractAndStart() {
        if (selectedImage == null) return;
        File setupBin = SandboxPaths.nativeBin(this, "libpntsetup.so");
        if (!setupBin.exists() || !setupBin.canExecute()) {
            Toast.makeText(this, "Setup engine missing", Toast.LENGTH_LONG).show();
            return;
        }
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setIndeterminate(true);
        statusView.setText("Reading Windows image...");
        PntSetupRunner.pickArm64Edition(this, selectedImage, edition -> {
            statusView.setText("Installing " + edition.name + "...");
            PntSetupRunner.installEdition(this, selectedImage, edition, SandboxPaths.rootfsDir(this),
                    new PntSetupRunner.InstallListener() {
                        @Override
                        public void onLog(String line) {
                            runOnUiThread(() -> reportView.setText(line));
                        }

                        @Override
                        public void onProgress(long doneBytes, long totalBytes) {
                            runOnUiThread(() -> {
                                if (totalBytes > 0) {
                                    progressBar.setIndeterminate(false);
                                    int pct = (int) Math.min(100, (doneBytes * 100L) / totalBytes);
                                    progressBar.setProgress(pct);
                                    statusView.setText("Extracting: " + UiKit.formatBytes(doneBytes)
                                            + " / " + UiKit.formatBytes(totalBytes) + " (" + pct + "%)");
                                }
                            });
                        }

                        @Override
                        public void onDone() {
                            runOnUiThread(() -> {
                                progressBar.setIndeterminate(false);
                                progressBar.setProgress(100);
                                statusView.setText("DONE — Opening Windows Setup...");
                                com.pocketpcx.desktop.oobe.WindowsOobePrefs.markFreshInstallPending(SetupWizardActivity.this);
                                Intent oobe = new Intent(SetupWizardActivity.this, com.pocketpcx.desktop.oobe.WindowsOobeActivity.class);
                                oobe.putExtra("fresh_install", true);
                                oobe.putExtra("launch_mode", "MODE_A_POCKETNT");
                                startActivity(oobe);
                                finish();
                            });
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> {
                                progressBar.setIndeterminate(false);
                                statusView.setText("Install failed");
                                reportView.setText(message);
                            });
                        }
                    });
        }, errMsg -> {
            progressBar.setIndeterminate(false);
            statusView.setText("Cancelled".equals(errMsg) ? "Cancelled" : "Install failed");
            if (!"Cancelled".equals(errMsg)) reportView.setText(errMsg);
        });
    }
}
