package com.pocketpcx.desktop.programs;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Real EXE/MSI/DLL/Script compatibility analyzer (native PE32/PE32+ parser) and software library. */
public class AppLibraryActivity extends Activity {
    private static final int REQ_IMPORT_EXE = 401;
    private LinearLayout listBox;
    private TextView infoView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "Windows App Library & PE Analyzer", "Import EXE/MSI/DLL • Inspect PE headers • Verify SHA-256");

        Button impBtn = UiKit.primaryButton(this, "+ Import EXE / MSI / DLL / BAT / PS1");
        impBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT_EXE);
        });
        body.addView(impBtn);

        infoView = UiKit.mono(this, "", 10, UiKit.MUTED);
        body.addView(infoView);

        body.addView(UiKit.sectionHeader(this, "Imported Programs"));
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox);

        body.addView(UiKit.sectionHeader(this, "Official Compatible Software Catalog"));
        addCatalogCard("7-Zip (ARM64 / x64)", "Archive manager • Obtain from https://www.7-zip.org/");
        addCatalogCard("Notepad++ (ARM64 / x64)", "Text & code editor • Obtain from https://notepad-plus-plus.org/");
        addCatalogCard("VLC Media Player (ARM64 / x64)", "Media player • Obtain from https://www.videolan.org/");
        addCatalogCard("Google Chrome (ARM64 MSI)", "Web browser • Obtain from https://www.google.com/chrome/");
        addCatalogCard("Everything (ARM64 / x64)", "File search utility • Obtain from https://www.voidtools.com/");
        refresh();
    }

    private void addCatalogCard(String name, String desc) {
        LinearLayout c = UiKit.card(this);
        c.addView(UiKit.text(this, name, 13, UiKit.TEXT, true));
        c.addView(UiKit.text(this, desc, 11, UiKit.MUTED, false));
        c.addView(UiKit.text(this, "No hardcoded binaries or piracy mirrors — import the official installer after downloading.", 10, UiKit.ACCENT, false));
        ((LinearLayout) listBox.getParent()).addView(c);
    }

    private void refresh() {
        listBox.removeAllViews();
        File[] files = SandboxPaths.libraryDir(this).listFiles();
        if (files == null || files.length == 0) {
            listBox.addView(UiKit.text(this, "No imported EXE/MSI files yet.", 12, UiKit.MUTED, false));
            return;
        }
        for (File f : files) {
            LinearLayout card = UiKit.card(this);
            card.addView(UiKit.text(this, f.getName(), 13, UiKit.TEXT, true));
            card.addView(UiKit.mono(this, UiKit.formatBytes(f.length()), 10, UiKit.MUTED));
            card.setOnClickListener(v -> inspectAndConfirm(f));
            listBox.addView(card);
        }
    }

    private void inspectAndConfirm(File f) {
        String low = f.getName().toLowerCase();
        String sha = NativeCore.sha256File(f.getAbsolutePath());
        if (low.endsWith(".exe") || low.endsWith(".dll")) {
            String json = NativeCore.analyzePe(f.getAbsolutePath());
            try {
                JSONObject o = new JSONObject(json);
                StringBuilder dlls = new StringBuilder();
                JSONArray arr = o.optJSONArray("importedDlls");
                if (arr != null) for (int i = 0; i < Math.min(arr.length(), 12); i++) {
                    if (i > 0) dlls.append(", ");
                    dlls.append(arr.getString(i));
                }
                String msg = "Architecture: " + o.optString("architecture") + "\n" +
                        "PE32+: " + o.optBoolean("isPe32Plus") + "  •  .NET: " + o.optBoolean("isDotNet") + "\n" +
                        "Subsystem: " + o.optString("subsystemName") + "\n" +
                        "DLL? " + o.optBoolean("isDll") + "\n" +
                        "Recommended Engine: " + o.optString("recommendedEngine") + "\n" +
                        "Imported DLLs: " + (dlls.length() > 0 ? dlls : "(none parsed)") + "\n" +
                        "Notes: " + o.optString("notes") + "\n\n" +
                        "SHA-256: " + sha + "\n\n" +
                        "Security confirmation: only launch trusted software.";
                boolean supported = o.optBoolean("valid") && !o.optBoolean("isDll");
                new AlertDialog.Builder(this)
                        .setTitle("PE Inspection: " + f.getName())
                        .setMessage(msg)
                        .setPositiveButton(supported ? "Launch Session" : "OK", (d, w) -> {
                            if (supported) {
                                startActivity(new Intent(this, DesktopHostActivity.class));
                            }
                        })
                        .setNeutralButton("Delete", (d, w) -> { f.delete(); refresh(); })
                        .setNegativeButton("Close", null).show();
            } catch (Throwable t) {
                Toast.makeText(this, "PE parse error: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else {
            new AlertDialog.Builder(this)
                    .setTitle(f.getName())
                    .setMessage("File type: script/archive/installer\nSize: " + UiKit.formatBytes(f.length()) + "\nSHA-256: " + sha)
                    .setPositiveButton("Open Desktop", (d, w) -> startActivity(new Intent(this, DesktopHostActivity.class)))
                    .setNeutralButton("Delete", (d, w) -> { f.delete(); refresh(); })
                    .setNegativeButton("Close", null).show();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_IMPORT_EXE && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String name = "app_" + System.currentTimeMillis() + ".exe";
            File dst = new File(SandboxPaths.libraryDir(this), name);
            try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                refresh();
                inspectAndConfirm(dst);
            } catch (Throwable t) {
                Toast.makeText(this, "Import failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }
}
