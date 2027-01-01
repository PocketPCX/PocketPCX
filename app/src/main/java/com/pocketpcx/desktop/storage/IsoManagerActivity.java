package com.pocketpcx.desktop.storage;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.SafUtils;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import com.pocketpcx.desktop.setup.OsDownloadHubActivity;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.List;
import java.util.Locale;

/** Dedicated ISO / ESD / WIM Manager with SAF import, header inspection, rename, delete confirm, mount/boot, and recent history. */
public class IsoManagerActivity extends Activity {
    private static final int REQ_IMPORT_ISO = 701;
    private static final String PREF_RECENTS = "recent_isos_json";
    private LinearLayout listBox, recentBox;
    private TextView storageView, importStatus;
    private ProgressBar importBar;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "ISO Manager", "Import, verify, mount & manage OS images");

        LinearLayout hero = UiKit.heroCard(this,
                Color.parseColor("#112645"), Color.parseColor("#0A1322"), Color.parseColor("#2A4978"));
        storageView = UiKit.mono(this, "Checking storage...", 11, Color.parseColor("#C2D1E8"));
        hero.addView(storageView);

        LinearLayout row = UiKit.row(this);
        row.setPadding(0, UiKit.dp(this, 8), 0, 0);
        Button imp = UiKit.chipButton(this, "＋ Import ISO / ESD / WIM", UiKit.ACCENT, Color.WHITE);
        imp.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT_ISO);
        });
        row.addView(imp, new LinearLayout.LayoutParams(0, UiKit.dp(this, 38), 1f));

        Button getBtn = UiKit.chipButton(this, "↓ Get Official", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
        getBtn.setOnClickListener(v -> startActivity(new Intent(this, OsDownloadHubActivity.class)));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 38));
        glp.leftMargin = UiKit.dp(this, 8);
        row.addView(getBtn, glp);
        hero.addView(row);

        importBar = UiKit.bar(this, 0, UiKit.ACCENT);
        importBar.setVisibility(View.GONE);
        hero.addView(importBar);
        importStatus = UiKit.mono(this, "", 10, Color.parseColor("#C2D1E8"));
        importStatus.setVisibility(View.GONE);
        hero.addView(importStatus);
        body.addView(hero);

        body.addView(UiKit.sectionHeader(this, "Stored OS Images"));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox);

        body.addView(UiKit.sectionHeader(this, "Recent ISO History"));
        recentBox = new LinearLayout(this);
        recentBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(recentBox);

        refresh();
    }

    private void refresh() {
        long freeBytes = 0;
        try {
            JSONObject m = new JSONObject(NativeCore.readMetrics(SandboxPaths.root(this).getAbsolutePath()));
            freeBytes = m.optLong("storageFreeBytes", 0);
        } catch (Throwable ignored) {}
        storageView.setText("Free Storage: " + UiKit.formatBytes(freeBytes)
                + (freeBytes < 8L * 1024 * 1024 * 1024 ? "  ⚠ Low for Windows images" : "  •  OK"));

        listBox.removeAllViews();
        File[] files = SandboxPaths.isosDir(this).listFiles();
        if (files == null || files.length == 0) {
            listBox.addView(UiKit.text(this, "No ISO/ESD/WIM images stored yet.", 12, UiKit.MUTED, false));
        } else {
            for (File f : files) {
                if (!f.isFile()) continue;
                boolean partial = f.getName().endsWith(".part");
                LinearLayout c = UiKit.card(this);
                LinearLayout top = UiKit.row(this);
                top.addView(UiKit.text(this, f.getName(), 13, UiKit.TEXT, true),
                        new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                String arch = detectArchHint(f.getName());
                top.addView(UiKit.badge(this, partial ? "PARTIAL" : arch,
                        partial ? UiKit.WARN : UiKit.ACCENT));
                c.addView(top);
                c.addView(UiKit.mono(this, UiKit.formatBytes(f.length()) + (partial ? " • Resume in Get OS" : ""), 10, UiKit.MUTED));
                c.setOnClickListener(v -> showActions(f));
                listBox.addView(c);
            }
        }

        recentBox.removeAllViews();
        try {
            JSONArray arr = new JSONArray(getPrefs().getString(PREF_RECENTS, "[]"));
            if (arr.length() == 0) {
                recentBox.addView(UiKit.text(this, "No recent ISO activity.", 11, UiKit.MUTED, false));
            } else {
                for (int i = arr.length() - 1; i >= 0; i--) {
                    recentBox.addView(UiKit.mono(this, "  • " + arr.getString(i), 10, UiKit.MUTED));
                }
            }
        } catch (Throwable ignored) {}
    }

    private String detectArchHint(String name) {
        String l = name.toLowerCase(Locale.US);
        if (l.contains("arm64") || l.contains("a64") || l.contains("aarch64")) return "ARM64";
        if (l.contains("x64") || l.contains("x86_64") || l.contains("amd64")) return "x64";
        if (l.contains("x86") || l.contains("i386") || l.contains("32bit")) return "x86";
        return "IMG";
    }

    private void showActions(File f) {
        String[] opts = {
                "Inspect Details & SHA-256",
                "Boot / Mount in Mode B (QEMU)",
                "Unmount ISO from Mode B",
                "Rename",
                "Delete"
        };
        new AlertDialog.Builder(this).setTitle(f.getName())
                .setItems(opts, (d, i) -> {
                    if (i == 0) inspectDetails(f);
                    else if (i == 1) mountAndBootModeB(f);
                    else if (i == 2) unmountFromModeB(f);
                    else if (i == 3) renameDialog(f);
                    else if (i == 4) confirmDelete(f);
                }).show();
    }

    private void unmountFromModeB(File f) {
        List<VmProfile> all = VmProfile.loadAll(this);
        for (VmProfile p : all) {
            if ("MODE_B_QEMU".equals(p.engineMode)) {
                p.isoPath = "";
                VmProfile.upsert(this, p);
                Toast.makeText(this, "Unmounted ISO from Mode B (now boots virtual disk).", Toast.LENGTH_LONG).show();
                return;
            }
        }
        Toast.makeText(this, "No Mode B QEMU profile found.", Toast.LENGTH_SHORT).show();
    }

    private void inspectDetails(File f) {
        Toast.makeText(this, "Inspecting image...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String json = NativeCore.inspectImage(f.getAbsolutePath());
            String sha = NativeCore.sha256File(f.getAbsolutePath());
            String msg;
            try {
                JSONObject o = new JSONObject(json);
                msg = "Format: " + o.optString("format") + "\n"
                        + "Valid: " + o.optBoolean("valid") + "\n"
                        + "Size: " + UiKit.formatBytes(f.length()) + "\n"
                        + "Arch Hint: " + detectArchHint(f.getName()) + "\n"
                        + "Bootable (El Torito): " + o.optBoolean("isElToritoBootable") + "\n"
                        + "Volume ID: " + o.optString("volumeId") + "\n"
                        + "WIM/ESD Compression: " + o.optString("compressionName") + "\n"
                        + "Recommended: " + o.optString("recommendedMode") + "\n\n"
                        + "SHA-256:\n" + sha;
            } catch (Throwable t) {
                msg = json;
            }
            final String out = msg;
            recordRecent(f.getName());
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle(f.getName())
                    .setMessage(out)
                    .setPositiveButton("OK", null).show());
        }).start();
    }

    private void mountAndBootModeB(File f) {
        recordRecent(f.getName());
        List<VmProfile> all = VmProfile.loadAll(this);
        VmProfile target = null;
        for (VmProfile p : all) {
            if ("MODE_B_QEMU".equals(p.engineMode)) {
                target = p;
                break;
            }
        }
        if (target == null) {
            Toast.makeText(this, "Create a Mode B QEMU profile first.", Toast.LENGTH_SHORT).show();
            return;
        }
        final VmProfile modeB = target;
        final String hint = detectArchHint(f.getName());
        final boolean isArmDetected = "ARM64".equals(hint);
        final String[] choices = {
                "ARM64 (aarch64 + UEFI AAVMF)" + (isArmDetected ? "  [Recommended]" : ""),
                "x86_64 (SeaBIOS — Linux / Win10 / ReactOS)" + (!isArmDetected ? "  [Recommended]" : ""),
                "x86_64 (UEFI OVMF — Modern x64)"
        };
        new AlertDialog.Builder(this)
                .setTitle("Boot " + f.getName())
                .setItems(choices, (d, which) -> {
                    modeB.isoPath = f.getAbsolutePath();
                    if (which == 0) {
                        modeB.guestArch = "aarch64";
                        modeB.firmware = "UEFI_AAVMF";
                    } else if (which == 1) {
                        modeB.guestArch = "x86_64";
                        modeB.firmware = "SEABIOS";
                    } else {
                        modeB.guestArch = "x86_64";
                        modeB.firmware = "UEFI_OVMF";
                    }
                    VmProfile.upsert(this, modeB);
                    Intent i = new Intent(this, DesktopHostActivity.class);
                    i.putExtra("profile_id", modeB.id);
                    startActivity(i);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void renameDialog(File f) {
        EditText et = new EditText(this);
        et.setText(f.getName());
        new AlertDialog.Builder(this).setTitle("Rename ISO")
                .setView(et)
                .setPositiveButton("Rename", (d, w) -> {
                    String n = SafUtils.sanitizeFileName(et.getText().toString(), f.getName());
                    if (f.renameTo(new File(f.getParentFile(), n))) {
                        recordRecent(n);
                        refresh();
                    } else {
                        Toast.makeText(this, "Rename failed", Toast.LENGTH_SHORT).show();
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    private void confirmDelete(File f) {
        new AlertDialog.Builder(this)
                .setTitle("Delete ISO?")
                .setMessage("Permanently delete '" + f.getName() + "' (" + UiKit.formatBytes(f.length()) + ")?")
                .setPositiveButton("Delete", (d, w) -> {
                    f.delete();
                    Toast.makeText(this, "Deleted", Toast.LENGTH_SHORT).show();
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private void recordRecent(String name) {
        try {
            JSONArray arr = new JSONArray(getPrefs().getString(PREF_RECENTS, "[]"));
            JSONArray next = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.getString(i);
                if (!s.equals(name)) next.put(s);
            }
            next.put(name);
            while (next.length() > 6) next.remove(0);
            getPrefs().edit().putString(PREF_RECENTS, next.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private SharedPreferences getPrefs() {
        return getSharedPreferences("pocketpcx_settings", MODE_PRIVATE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_IMPORT_ISO && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String name = SafUtils.resolveDisplayName(this, uri, "image_" + System.currentTimeMillis() + ".iso");
            File dest = SafUtils.uniqueFile(SandboxPaths.isosDir(this), name);
            importBar.setVisibility(View.VISIBLE);
            importBar.setIndeterminate(true);
            importStatus.setVisibility(View.VISIBLE);
            importStatus.setText("Importing " + dest.getName() + "...");
            new Thread(() -> {
                try {
                    SafUtils.copyFromUri(this, uri, dest,
                            b -> runOnUiThread(() -> importStatus.setText("Copying " + dest.getName() + ": " + UiKit.formatBytes(b))));
                    recordRecent(dest.getName());
                    runOnUiThread(() -> {
                        importBar.setIndeterminate(false);
                        importBar.setProgress(1000);
                        importStatus.setText("Imported: " + dest.getName());
                        refresh();
                    });
                } catch (Throwable t) {
                    runOnUiThread(() -> {
                        importBar.setVisibility(View.GONE);
                        importStatus.setText("Error: " + t.getMessage());
                    });
                }
            }).start();
        }
    }
}
