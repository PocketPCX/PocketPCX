package com.pocketpcx.desktop.engine;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.SafUtils;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.setup.ResumableDownloader;
import java.io.File;
import java.util.List;

/** Central Engine Manager for Mode A, Mode B (QEMU), GPU, Audio, and Firmware packs. */
public class EngineManagerActivity extends Activity {
    private static final int REQ_IMPORT_PACK = 601;
    private static final String ENGINE_PACK_NAME = "PocketPCX-QEMU-EnginePack-arm64-v9.2.0.zip";
    private static final String ENGINE_PACK_URL =
            "https://drive.usercontent.google.com/download?id=19Vs_3dQOPqploouiYX8m5Xq0XtB-MdBX&export=download&confirm=t";
    private static final String ENGINE_PACK_VIEW_URL =
            "https://drive.google.com/file/d/19Vs_3dQOPqploouiYX8m5Xq0XtB-MdBX/view?usp=drivesdk";
    private static final String ENGINE_PACK_FALLBACK_URL = "https://t.me/PocketPCX";
    private static final long ENGINE_PACK_BYTES = 16975368L;
    private static final String ENGINE_PACK_SHA256 =
            "367af1a90461748fdaee92a464e8cd6ddf211c99ad44cde2b7c17b838cf6a51f";

    private LinearLayout listBox;
    private LinearLayout dlBox;
    private TextView summaryView;
    private TextView dlText;
    private ProgressBar dlBar;
    private Button dlBtn;
    private Button dlCancelBtn;
    private volatile ResumableDownloader activeDownloader;
    private volatile boolean dlRunning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "Engine Manager", "PocketPCX • QEMU • GPU • Audio • Firmware");

        boolean bundledQemu = EnginePackManager.hasBundledQemu(this);
        LinearLayout top = UiKit.heroCard(this,
                Color.parseColor(bundledQemu ? "#0D2B22" : "#132544"),
                Color.parseColor(bundledQemu ? "#081A14" : "#0B1424"),
                Color.parseColor(bundledQemu ? "#1E6B47" : "#2A4978"));
        if (bundledQemu) {
            top.addView(UiKit.badge(this, "BUILT-IN • ANDROID 10–16 W^X SAFE", UiKit.OK));
            top.addView(UiKit.spacer(this, 6));
        }
        top.addView(UiKit.text(this,
                bundledQemu ? "All Engines Built-In" : "Modular Engine Packs", 19, Color.WHITE, true));
        summaryView = UiKit.text(this, "Inspecting installed engines...", 12, Color.parseColor("#C2D1E8"), false);
        top.addView(summaryView);
        top.addView(UiKit.text(this,
                bundledQemu
                        ? "QEMU 9.2.0 + all 16 BIOS/UEFI ROMs & keymaps are built into this APK (no root, no download needed)."
                        : "Windows 11 ARM64? Use Mode A on Home — NO QEMU Engine Pack needed.",
                11, UiKit.ACCENT_ALT, false));

        // Only show external Engine Pack download when QEMU is NOT built into nativeLibraryDir
        dlBtn = UiKit.primaryButton(this, "↓   Download & Install QEMU Pack (17 MB)");
        dlBtn.setOnClickListener(v -> startEnginePackDownload());
        if (bundledQemu) dlBtn.setVisibility(View.GONE);
        top.addView(dlBtn);

        // Live download progress box
        dlBox = new LinearLayout(this);
        dlBox.setOrientation(LinearLayout.VERTICAL);
        dlBox.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 4));
        dlBox.setVisibility(View.GONE);
        dlText = UiKit.mono(this, "", 10, Color.parseColor("#D4E1F5"));
        dlBox.addView(dlText);
        dlBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        dlBar.setMax(1000);
        dlBox.addView(dlBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 10)));
        dlCancelBtn = UiKit.chipButton(this, "Cancel Download", UiKit.SURFACE_ALT, UiKit.ERR);
        dlCancelBtn.setOnClickListener(v -> {
            ResumableDownloader d = activeDownloader;
            if (d != null) d.cancel();
            dlText.setText("Cancelling...");
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 34));
        clp.topMargin = UiKit.dp(this, 6);
        dlBox.addView(dlCancelBtn, clp);
        top.addView(dlBox);

        LinearLayout actions = UiKit.row(this);
        actions.setPadding(0, UiKit.dp(this, 8), 0, 0);
        Button imp = UiKit.chipButton(this, bundledQemu ? "＋ Firmware" : "＋ Import ZIP", UiKit.SURFACE_ALT, Color.WHITE);
        imp.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT_PACK);
        });
        actions.addView(imp, new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f));

        Button ver = UiKit.chipButton(this, "Verify All", UiKit.SURFACE_ALT, UiKit.TEXT);
        ver.setOnClickListener(v -> { refresh(); Toast.makeText(this, "Engines re-verified", Toast.LENGTH_SHORT).show(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f);
        lp.leftMargin = UiKit.dp(this, 8);
        actions.addView(ver, lp);

        Button rep = UiKit.chipButton(this, "Repair", UiKit.SURFACE_ALT, UiKit.OK);
        rep.setOnClickListener(v -> {
            EnginePackManager.repairDirectoriesAndPerms(this);
            Toast.makeText(this, "Legacy /files/qemu_engine/ cleaned & sandbox repaired", Toast.LENGTH_SHORT).show();
            refresh();
        });
        actions.addView(rep, lp);
        top.addView(actions);

        LinearLayout guideRow = UiKit.row(this);
        guideRow.setPadding(0, UiKit.dp(this, 8), 0, 0);
        if (!bundledQemu) {
            Button driveBtn = UiKit.chipButton(this, "Open in Drive", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
            driveBtn.setOnClickListener(v -> openUrl(ENGINE_PACK_VIEW_URL));
            guideRow.addView(driveBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f));
        }

        Button guideBtn = UiKit.chipButton(this, "? Mode B Setup Guide", UiKit.SURFACE_ALT, Color.WHITE);
        guideBtn.setOnClickListener(v -> showModeBGuide());
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f);
        if (!bundledQemu) glp.leftMargin = UiKit.dp(this, 8);
        guideRow.addView(guideBtn, glp);
        top.addView(guideRow);
        body.addView(top);

        body.addView(UiKit.sectionHeader(this, "Installed Components"));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox);

        refresh();

        if (getIntent() != null) {
            if (getIntent().getBooleanExtra("auto_download", false)) {
                body.post(this::startEnginePackDownload);
            } else if (getIntent().getBooleanExtra("open_guide", false)) {
                body.post(this::showModeBGuide);
            }
        }
    }

    private void startEnginePackDownload() {
        if (dlRunning) return;
        dlRunning = true;
        dlBtn.setEnabled(false);
        dlBtn.setText("Downloading QEMU Pack...");
        dlBox.setVisibility(View.VISIBLE);
        dlCancelBtn.setVisibility(View.VISIBLE);
        dlBar.setIndeterminate(true);
        dlText.setText("Connecting to Google Drive...");

        final File zipDest = new File(getCacheDir(), ENGINE_PACK_NAME);
        final ResumableDownloader dl = new ResumableDownloader();
        activeDownloader = dl;

        new Thread(() -> {
            final int[] conns = {0, 0};
            final String[] mode = {""};
            try {
                dl.runDownload(ENGINE_PACK_URL, zipDest, ENGINE_PACK_BYTES, ENGINE_PACK_SHA256, 4,
                        new ResumableDownloader.Listener() {
                            @Override public void onState(String phase) {
                                runOnUiThread(() -> {
                                    if ("VERIFYING".equals(phase)) {
                                        dlBar.setIndeterminate(true);
                                        dlText.setText("Verifying SHA-256 checksum...");
                                    } else if ("CONNECTING".equals(phase)) {
                                        dlText.setText("Connecting to Google Drive...");
                                    } else if ("ERROR".equals(phase)) {
                                        dlBar.setIndeterminate(false);
                                    }
                                });
                            }

                            @Override public void onDetail(int active, int planned, String m, int retries) {
                                conns[0] = active;
                                conns[1] = planned;
                                mode[0] = m != null ? m : "";
                            }

                            @Override public void onProgress(long done, long total, long speed, long eta) {
                                int pct = total > 0 ? (int) Math.min(1000L, (done * 1000L) / total) : 0;
                                String line = UiKit.formatBytes(done) + " / " + UiKit.formatBytes(total)
                                        + (speed > 0 ? " • " + UiKit.formatBytes(speed) + "/s" : "")
                                        + (eta > 0 ? " • " + eta + "s" : "")
                                        + (conns[0] > 0 ? " • " + conns[0] + "x" : "");
                                runOnUiThread(() -> {
                                    dlBar.setIndeterminate(false);
                                    dlBar.setProgress(pct);
                                    dlText.setText(line);
                                });
                            }

                            @Override public void onComplete(File file, String sha256) {
                                runOnUiThread(() -> {
                                    dlBar.setIndeterminate(true);
                                    dlCancelBtn.setVisibility(View.GONE);
                                    dlText.setText("SHA-256 OK — Installing QEMU Engine Pack...");
                                });
                                String msg = EnginePackManager.importPackZip(EngineManagerActivity.this, file);
                                file.delete();
                                runOnUiThread(() -> {
                                    finishDlUi();
                                    refresh();
                                    if (!msg.startsWith("ERROR:")) {
                                        new AlertDialog.Builder(EngineManagerActivity.this)
                                                .setTitle("QEMU Engine Pack Ready")
                                                .setMessage(msg + "\n\nNext steps to boot Mode B:\n" +
                                                        "1. Check that QEMU shows READY below.\n" +
                                                        "2. Home → Disk Manager → Create QCOW2 disk & attach to Mode B.\n" +
                                                        "3. Home → ISO Manager → Import a bootable .ISO & mount in Mode B.\n" +
                                                        "4. Home → tap Mode B.")
                                                .setPositiveButton("Got it", null)
                                                .show();
                                    } else {
                                        dlText.setText(msg);
                                        dlBox.setVisibility(View.VISIBLE);
                                        Toast.makeText(EngineManagerActivity.this, msg, Toast.LENGTH_LONG).show();
                                    }
                                });
                            }

                            @Override public void onError(String message) {
                                runOnUiThread(() -> {
                                    finishDlUi();
                                    dlBox.setVisibility(View.VISIBLE);
                                    dlCancelBtn.setVisibility(View.GONE);
                                    dlText.setText("Error: " + message);
                                    Toast.makeText(EngineManagerActivity.this, "Download failed: " + message, Toast.LENGTH_LONG).show();
                                });
                            }
                        });
            } catch (Throwable t) {
                runOnUiThread(() -> {
                    finishDlUi();
                    dlBox.setVisibility(View.VISIBLE);
                    dlCancelBtn.setVisibility(View.GONE);
                    dlText.setText("Error: " + t.getMessage());
                });
            } finally {
                activeDownloader = null;
                dlRunning = false;
            }
        }, "PocketPCX-QemuPackDL").start();
    }

    private void finishDlUi() {
        dlRunning = false;
        activeDownloader = null;
        dlBtn.setEnabled(true);
        dlBtn.setText("↓   Download & Install QEMU Pack (17 MB)");
        dlBox.setVisibility(View.GONE);
    }

    private void showModeBGuide() {
        boolean bundledQemu = EnginePackManager.hasBundledQemu(this);
        String guide = bundledQemu
                ? "Good news — QEMU 9.2.0 is built right into PocketPCX!\n" +
                  "• Runs from nativeLibraryDir (Android 10–16 SELinux W^X safe, NO root needed).\n" +
                  "• All 16 BIOS/UEFI ROMs and keymaps/en-us are bundled automatically.\n" +
                  "• Do NOT download or import the old v6.0.0 Engine Pack ZIP.\n\n" +
                  "Mode B (QEMU Virtual PC) — Step by Step:\n" +
                  "1. Check below that QEMU x86_64, QEMU AArch64, and qemu-img show READY.\n" +
                  "   (If you upgraded from v6.0.0, tap \"Repair\" once to remove old /files/qemu_engine/ copies.)\n" +
                  "2. Tools & Advanced → Disk Manager → \"＋ Create Virtual HDD / SSD\" (QCOW2).\n" +
                  "   Tap the new disk → \"Attach to Mode B QEMU Profile\".\n" +
                  "3. Tools & Advanced → ISO Manager → \"＋ Import ISO / ESD / WIM\".\n" +
                  "   Pick a bootable .ISO file (e.g. Alpine Linux ARM64, FreeDOS, ReactOS, Debian).\n" +
                  "   Tap it → \"Boot / Mount in Mode B (QEMU)\".\n" +
                  "4. Home → tap \"Virtual PC\" (Mode B) to boot!\n\n" +
                  "Windows 11 ARM64 users:\n" +
                  "• For fast native speed, use Mode A (\"Start Windows Desktop\") on Home instead of QEMU TCG."
                : "Windows 11 ARM64 users:\n" +
                  "• You do NOT need QEMU. Go back to Home and use Mode A directly.\n\n" +
                  "Mode B (QEMU Virtual PC) — Step by Step:\n" +
                  "1. Tap \"Download & Install QEMU Pack (17 MB)\" above.\n" +
                  "2. Tap \"Verify All\" to confirm QEMU shows READY.\n" +
                  "3. Disk Manager → create QCOW2 disk & attach to Mode B.\n" +
                  "4. ISO Manager → import bootable .ISO & mount in Mode B.\n" +
                  "5. Home → tap \"Virtual PC\" (Mode B) to boot!\n\n" +
                  "Note: On Android 10–16, external /files/ execution is blocked by SELinux W^X. Update to the official APK with built-in QEMU.";
        ScrollView sv = new ScrollView(this);
        TextView tv = UiKit.text(this, guide, 12, UiKit.TEXT, false);
        int pad = UiKit.dp(this, 16);
        tv.setPadding(pad, pad, pad, pad);
        sv.addView(tv);
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Mode B (QEMU) Setup Guide")
                .setView(sv)
                .setNeutralButton("Telegram", (d, w) -> openUrl(ENGINE_PACK_FALLBACK_URL))
                .setNegativeButton("Close", null);
        if (!bundledQemu) {
            b.setPositiveButton("Download Now", (d, w) -> startEnginePackDownload());
        } else {
            b.setPositiveButton("Got it", null);
        }
        b.show();
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void refresh() {
        listBox.removeAllViews();
        final boolean bundledQemu = EnginePackManager.hasBundledQemu(this);
        new Thread(() -> {
            List<EnginePackManager.EngineStatus> list = EnginePackManager.inspectAll(this);
            int readyCount = 0;
            boolean hasQemu = false;
            for (EnginePackManager.EngineStatus s : list) {
                if (s.valid) readyCount++;
                if (("qemu-x64".equals(s.id) || "qemu-arm64".equals(s.id)) && s.installed) hasQemu = true;
            }
            final int rc = readyCount, tot = list.size();
            final boolean qInst = hasQemu;
            runOnUiThread(() -> {
                summaryView.setText(rc + " of " + tot + " components verified & ready");
                if (!dlRunning && !bundledQemu) {
                    dlBtn.setVisibility(View.VISIBLE);
                    dlBtn.setText(qInst
                            ? "↻   Re-download / Repair QEMU Pack (17 MB)"
                            : "↓   Download & Install QEMU Pack (17 MB)");
                } else if (bundledQemu) {
                    dlBtn.setVisibility(View.GONE);
                }
                for (EnginePackManager.EngineStatus s : list) {
                    LinearLayout c = UiKit.card(this);
                    LinearLayout r = UiKit.row(this);
                    r.addView(UiKit.text(this, s.name, 14, UiKit.TEXT, true),
                            new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                    int bc = s.valid ? UiKit.OK : (s.installed ? UiKit.ERR : UiKit.WARN);
                    String bl = s.valid ? "READY" : (s.installed ? "INVALID" : "MISSING");
                    r.addView(UiKit.badge(this, bl, bc));
                    c.addView(r);

                    c.addView(UiKit.text(this, s.role + "  •  " + s.license, 11, UiKit.MUTED, false));
                    c.addView(UiKit.mono(this,
                            (s.sizeBytes > 0 ? UiKit.formatBytes(s.sizeBytes) + " • " : "") + s.versionOrDetail,
                            10, s.valid ? UiKit.ACCENT_ALT : UiKit.MUTED));

                    LinearLayout btns = UiKit.row(this);
                    btns.setPadding(0, UiKit.dp(this, 6), 0, 0);
                    if (s.installed) {
                        Button shaBtn = UiKit.chipButton(this, "SHA-256", UiKit.SURFACE_ALT, UiKit.TEXT);
                        shaBtn.setOnClickListener(v -> showSha(s));
                        btns.addView(shaBtn);
                    }
                    if (s.removable) {
                        Button rmBtn = UiKit.chipButton(this, "Remove", UiKit.SURFACE_ALT, UiKit.ERR);
                        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        rlp.leftMargin = UiKit.dp(this, 8);
                        rmBtn.setOnClickListener(v -> confirmRemove(s));
                        btns.addView(rmBtn, rlp);
                    } else if (!s.installed) {
                        Button infoBtn = UiKit.chipButton(this, "Download / Guide", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
                        infoBtn.setOnClickListener(v -> showModeBGuide());
                        btns.addView(infoBtn);
                    }
                    if (btns.getChildCount() > 0) c.addView(btns);
                    listBox.addView(c);
                }
            });
        }).start();
    }

    private void showSha(EnginePackManager.EngineStatus s) {
        new Thread(() -> {
            String h = EnginePackManager.verifySha256(new File(s.path));
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle(s.name)
                    .setMessage("Path:\n" + s.path + "\n\nSHA-256:\n" + h)
                    .setPositiveButton("OK", null).show());
        }).start();
    }

    private void confirmRemove(EnginePackManager.EngineStatus s) {
        new AlertDialog.Builder(this)
                .setTitle("Remove " + s.name + "?")
                .setMessage("This deletes the imported engine file from app storage. User virtual disks are NOT touched.")
                .setPositiveButton("Remove", (d, w) -> {
                    new File(s.path).delete();
                    Toast.makeText(this, "Removed " + s.name, Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    @Override
    protected void onDestroy() {
        ResumableDownloader d = activeDownloader;
        if (d != null) d.pause();
        super.onDestroy();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_IMPORT_PACK && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String rawName = SafUtils.resolveDisplayName(this, uri, "engine_pack.zip");
            String name = new File(rawName.replace('\\', '/')).getName();
            if (name.isEmpty() || name.equals(".") || name.equals("..")) name = "engine_pack.zip";
            final String safeName = name;
            new Thread(() -> {
                try {
                    File dst;
                    if (safeName.toLowerCase(java.util.Locale.US).endsWith(".zip")) {
                        File tmp = new File(getCacheDir(), safeName);
                        SafUtils.copyFromUri(this, uri, tmp, null);
                        String msg = EnginePackManager.importPackZip(this, tmp);
                        tmp.delete();
                        runOnUiThread(() -> {
                            refresh();
                            if (!msg.startsWith("ERROR:")) {
                                new AlertDialog.Builder(this)
                                        .setTitle("Engine Pack Imported")
                                        .setMessage(msg + "\n\nNext steps to boot Mode B:\n" +
                                                "1. Wait for \"Verify All\" to show READY.\n" +
                                                "2. Home → Disk Manager → Create QCOW2 disk & attach to Mode B.\n" +
                                                "3. Home → ISO Manager → Import a bootable .ISO & mount in Mode B.\n" +
                                                "4. Home → tap Mode B.")
                                        .setPositiveButton("Got it", null)
                                        .show();
                            } else {
                                Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                            }
                        });
                        return;
                    } else if (safeName.toLowerCase(java.util.Locale.US).endsWith(".fd")
                            || safeName.toLowerCase(java.util.Locale.US).endsWith(".bin")) {
                        dst = new File(SandboxPaths.firmwareDir(this), safeName);
                        SafUtils.copyFromUri(this, uri, dst, null);
                    } else {
                        if (!EnginePackManager.isAllowedPackFile(safeName)) {
                            runOnUiThread(() -> Toast.makeText(this,
                                    "Rejected unsupported engine file: " + safeName, Toast.LENGTH_LONG).show());
                            return;
                        }
                        dst = new File(SandboxPaths.qemuEngineDir(this), safeName);
                        File tmp = new File(SandboxPaths.qemuEngineDir(this), safeName + ".tmp");
                        SafUtils.copyFromUri(this, uri, tmp, null);
                        if (!EnginePackManager.isAarch64Elf(tmp)) {
                            tmp.delete();
                            runOnUiThread(() -> Toast.makeText(this,
                                    "Rejected: " + safeName + " is not a valid ARM64 ELF binary.", Toast.LENGTH_LONG).show());
                            return;
                        }
                        if (dst.exists()) dst.delete();
                        if (!tmp.renameTo(dst)) {
                            tmp.delete();
                            throw new java.io.IOException("Rename failed for " + safeName);
                        }
                        dst.setReadable(true, true);
                        dst.setWritable(true, true);
                        if (safeName.startsWith("qemu-")) dst.setExecutable(true, true);
                    }
                    final File imported = dst;
                    runOnUiThread(() -> {
                        Toast.makeText(this, "Imported & verified: " + imported.getName(), Toast.LENGTH_LONG).show();
                        refresh();
                    });
                } catch (Throwable t) {
                    runOnUiThread(() -> Toast.makeText(this, "Import error: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }
}
