package com.pocketpcx.desktop.storage;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;
import com.pocketpcx.desktop.core.SafUtils;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.List;

/** Virtual Disk Manager v5.0: HDD/SSD, Dynamic/Fixed, safe resize, SAF import/export, backup/restore, integrity check, delete confirm. */
public class DiskManagerActivity extends Activity {
    private static final int REQ_IMPORT_DISK = 711;
    private static final int REQ_EXPORT_DISK = 712;
    private LinearLayout listBox, backupBox;
    private File disksDir;
    private File pendingExportFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        disksDir = new File(SandboxPaths.machinesDir(this), "disks");
        if (!disksDir.exists()) disksDir.mkdirs();

        LinearLayout body = UiKit.pageRoot(this, "Virtual Disk Manager", "QCOW2 • VHD • RAW • Backup & Restore");
        Button createBtn = UiKit.primaryButton(this, "＋  Create Virtual HDD / SSD");
        createBtn.setOnClickListener(v -> showCreateDialog());
        body.addView(createBtn);

        Button impBtn = UiKit.secondaryButton(this, "↓  Import Existing Disk (SAF)");
        impBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT_DISK);
        });
        body.addView(impBtn);

        body.addView(UiKit.sectionHeader(this, "Virtual Disks"));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox);

        body.addView(UiKit.sectionHeader(this, "Backups (Tap to Restore)"));
        backupBox = new LinearLayout(this);
        backupBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(backupBox);

        refresh();
    }

    private void refresh() {
        listBox.removeAllViews();
        File[] files = disksDir.listFiles();
        if (files == null || files.length == 0) {
            listBox.addView(UiKit.text(this, "No virtual disks yet.", 12, UiKit.MUTED, false));
        } else {
            for (File f : files) {
                if (!f.isFile()) continue;
                LinearLayout card = UiKit.card(this);
                String json = NativeCore.inspectDisk(f.getAbsolutePath());
                String fmt = "UNKNOWN"; long vsz = 0; int ver = 0;
                try {
                    JSONObject o = new JSONObject(json);
                    fmt = o.optString("format", "UNKNOWN");
                    vsz = o.optLong("virtualSize", f.length());
                    ver = o.optInt("version", 0);
                } catch (Throwable ignored) {}
                LinearLayout hdr = UiKit.row(this);
                hdr.addView(UiKit.text(this, f.getName(), 13, UiKit.TEXT, true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                hdr.addView(UiKit.badge(this, fmt + (ver > 0 ? " v" + ver : ""), UiKit.ACCENT));
                card.addView(hdr);
                card.addView(UiKit.mono(this, "Virtual: " + UiKit.formatBytes(vsz) + " • On-disk: " + UiKit.formatBytes(f.length()), 10, UiKit.MUTED));
                final String detectedFmt = fmt;
                card.setOnClickListener(v -> showActions(f, detectedFmt));
                listBox.addView(card);
            }
        }

        backupBox.removeAllViews();
        File[] bks = SandboxPaths.backupsDir(this).listFiles();
        if (bks == null || bks.length == 0) {
            backupBox.addView(UiKit.text(this, "No backups saved yet.", 12, UiKit.MUTED, false));
        } else {
            for (File bk : bks) {
                if (!bk.isFile()) continue;
                LinearLayout c = UiKit.card(this);
                c.addView(UiKit.text(this, bk.getName(), 12, UiKit.TEXT, true));
                c.addView(UiKit.mono(this, UiKit.formatBytes(bk.length()), 10, UiKit.MUTED));
                c.setOnClickListener(v -> restoreBackup(bk));
                backupBox.addView(c);
            }
        }
    }

    private void showCreateDialog() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 8), UiKit.dp(this, 16), UiKit.dp(this, 8));
        EditText nameEt = new EditText(this); nameEt.setHint("Name (e.g. win11_ssd)");
        EditText sizeEt = new EditText(this); sizeEt.setHint("Size in MB"); sizeEt.setText("4096");
        CheckBox fixedCb = new CheckBox(this); fixedCb.setText("Fixed pre-allocated size (RAW only, slower create)");
        form.addView(nameEt); form.addView(sizeEt); form.addView(fixedCb);

        final String[] fmts = {"qcow2", "vhd", "raw"};
        final String[] labels = {"QCOW2 v3 (Dynamic SSD/HDD — recommended)", "VHD Fixed (Connectix footer)", "RAW Image"};
        final int[] chosen = {0};

        new AlertDialog.Builder(this)
                .setTitle("Create Virtual Disk")
                .setSingleChoiceItems(labels, 0, (d, i) -> chosen[0] = i)
                .setView(form)
                .setPositiveButton("Create", (d, w) -> {
                    String n = SafUtils.sanitizeFileName(nameEt.getText().toString(), "disk_" + System.currentTimeMillis());
                    long mb = 1024;
                    try { mb = Math.max(16, Long.parseLong(sizeEt.getText().toString().trim())); } catch (Throwable ignored) {}
                    String fmt = fmts[chosen[0]];
                    boolean prealloc = fixedCb.isChecked() && "raw".equals(fmt) && mb <= 2048;
                    File out = SafUtils.uniqueFile(disksDir, n + "." + fmt);
                    String res = NativeCore.createDisk(out.getAbsolutePath(), fmt, mb * 1024L * 1024L, prealloc);
                    Toast.makeText(this, "OK".equals(res) ? "Created " + out.getName() : res, Toast.LENGTH_LONG).show();
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void showActions(File f, String fmt) {
        String[] opts = {"Attach to Mode B QEMU Profile", "Check Integrity (Header + SHA-256)",
                "Backup to /backups/", "Export to Android Storage (SAF)", "Resize (+512 MB, RAW only)", "Delete Disk"};
        new AlertDialog.Builder(this).setTitle(f.getName())
                .setItems(opts, (d, i) -> {
                    if (i == 0) {
                        if (!com.pocketpcx.desktop.qemu.QemuLauncher.isValidDiskFile(f.getAbsolutePath())) {
                            Toast.makeText(this,
                                    "Not a virtual disk! Only .qcow2, .raw, .img, .vhd, or .vhdx files can be attached.",
                                    Toast.LENGTH_LONG).show();
                            return;
                        }
                        List<VmProfile> all = VmProfile.loadAll(this);
                        for (VmProfile p : all) {
                            if ("MODE_B_QEMU".equals(p.engineMode)) {
                                p.diskPath = f.getAbsolutePath();
                                VmProfile.upsert(this, p);
                                Toast.makeText(this, "Attached to " + p.name, Toast.LENGTH_SHORT).show();
                                return;
                            }
                        }
                    } else if (i == 1) {
                        Toast.makeText(this, "Checking integrity...", Toast.LENGTH_SHORT).show();
                        new Thread(() -> {
                            String hdr = NativeCore.inspectDisk(f.getAbsolutePath());
                            String sha = NativeCore.sha256File(f.getAbsolutePath());
                            runOnUiThread(() -> new AlertDialog.Builder(this)
                                    .setTitle("Integrity Check: " + f.getName())
                                    .setMessage(hdr + "\n\nSHA-256:\n" + sha)
                                    .setPositiveButton("OK", null).show());
                        }).start();
                    } else if (i == 2) {
                        File bk = new File(SandboxPaths.backupsDir(this), f.getName() + ".bak");
                        copyWithToast(f, bk, "Backed up: " + bk.getName());
                    } else if (i == 3) {
                        pendingExportFile = f;
                        Intent ex = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        ex.addCategory(Intent.CATEGORY_OPENABLE);
                        ex.setType("application/octet-stream");
                        ex.putExtra(Intent.EXTRA_TITLE, f.getName());
                        startActivityForResult(ex, REQ_EXPORT_DISK);
                    } else if (i == 4) {
                        String res = NativeCore.resizeRawDisk(f.getAbsolutePath(), f.length() + 512L * 1024L * 1024L);
                        Toast.makeText(this, "OK".equals(res) ? "Resized +512 MB" : res, Toast.LENGTH_LONG).show();
                        refresh();
                    } else if (i == 5) {
                        // Explicit confirmation before deleting any virtual disk!
                        new AlertDialog.Builder(this)
                                .setTitle("Delete Virtual Disk?")
                                .setMessage("Permanently delete '" + f.getName() + "' (" + UiKit.formatBytes(f.length()) + ")?\n\nThis cannot be undone unless you created a backup.")
                                .setPositiveButton("Delete Permanently", (dd, ww) -> {
                                    f.delete();
                                    Toast.makeText(this, "Disk deleted", Toast.LENGTH_SHORT).show();
                                    refresh();
                                })
                                .setNegativeButton("Cancel", null).show();
                    }
                }).show();
    }

    private void restoreBackup(File bk) {
        String origName = bk.getName().endsWith(".bak")
                ? bk.getName().substring(0, bk.getName().length() - 4) : bk.getName();
        new AlertDialog.Builder(this)
                .setTitle("Restore Backup?")
                .setMessage("Restore '" + bk.getName() + "' as '" + origName + "' inside Virtual Disks?")
                .setPositiveButton("Restore", (d, w) -> {
                    File dst = SafUtils.uniqueFile(disksDir, origName);
                    copyWithToast(bk, dst, "Restored as " + dst.getName());
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void copyWithToast(File src, File dst, String okMsg) {
        new Thread(() -> {
            try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[128 * 1024]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                runOnUiThread(() -> { Toast.makeText(this, okMsg, Toast.LENGTH_LONG).show(); refresh(); });
            } catch (Throwable t) {
                runOnUiThread(() -> Toast.makeText(this, "Error: " + t.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (req == REQ_IMPORT_DISK) {
            String name = SafUtils.resolveDisplayName(this, uri, "disk_" + System.currentTimeMillis() + ".qcow2");
            File dst = SafUtils.uniqueFile(disksDir, name);
            new Thread(() -> {
                try {
                    SafUtils.copyFromUri(this, uri, dst, null);
                    runOnUiThread(() -> { Toast.makeText(this, "Imported: " + dst.getName(), Toast.LENGTH_LONG).show(); refresh(); });
                } catch (Throwable t) {
                    runOnUiThread(() -> Toast.makeText(this, "Import error: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        } else if (req == REQ_EXPORT_DISK && pendingExportFile != null) {
            File src = pendingExportFile;
            pendingExportFile = null;
            new Thread(() -> {
                try {
                    SafUtils.copyToUri(this, src, uri, null);
                    runOnUiThread(() -> Toast.makeText(this, "Exported " + src.getName(), Toast.LENGTH_LONG).show());
                } catch (Throwable t) {
                    runOnUiThread(() -> Toast.makeText(this, "Export error: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }
}
