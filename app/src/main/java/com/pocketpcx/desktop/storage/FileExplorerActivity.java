package com.pocketpcx.desktop.storage;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.NativeCore;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Comparator;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Real PC-style File Explorer for C:, D:, Library, ISOs, Backups, ZIP ops, and Android SAF import. */
public class FileExplorerActivity extends Activity {
    private static final int REQ_IMPORT = 301;
    private File currentDir;
    private File clipboardFile;
    private boolean clipboardCut;
    private String searchQuery = "";
    private LinearLayout listBox;
    private TextView pathLabel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        currentDir = SandboxPaths.sharedDDir(this);

        LinearLayout body = UiKit.pageRoot(this, "PC File Explorer", "This PC • C: • D: • SAF Import/Export • ZIP");

        // Drive shortcuts
        LinearLayout drives = UiKit.row(this);
        addDriveChip(drives, "C: Root", SandboxPaths.rootfsDir(this));
        addDriveChip(drives, "D: Shared", SandboxPaths.sharedDDir(this));
        addDriveChip(drives, "ISOs", SandboxPaths.isosDir(this));
        addDriveChip(drives, "Apps", SandboxPaths.libraryDir(this));
        addDriveChip(drives, "Logs", SandboxPaths.logsDir(this));
        body.addView(drives);
        body.addView(UiKit.spacer(this, 6));

        pathLabel = UiKit.mono(this, currentDir.getAbsolutePath(), 10, UiKit.ACCENT);
        body.addView(pathLabel);

        // Toolbar
        LinearLayout tools = UiKit.row(this);
        tools.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 6));
        Button up = UiKit.chipButton(this, "↑ Up", UiKit.SURFACE_ALT, UiKit.TEXT);
        up.setOnClickListener(v -> {
            File p = currentDir.getParentFile();
            if (p != null && p.getAbsolutePath().startsWith(getFilesDir().getParent())) {
                currentDir = p; refresh();
            }
        });
        tools.addView(up);
        Button mkdir = UiKit.chipButton(this, "+ Folder", UiKit.SURFACE_ALT, UiKit.TEXT);
        mkdir.setOnClickListener(v -> createFolderDialog());
        tools.addView(mkdir);
        Button imp = UiKit.chipButton(this, "Import SAF", UiKit.ACCENT, 0xFF06101E);
        imp.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_IMPORT);
        });
        tools.addView(imp);
        Button paste = UiKit.chipButton(this, "Paste", UiKit.SURFACE_ALT, UiKit.OK);
        paste.setOnClickListener(v -> pasteClipboard());
        tools.addView(paste);
        Button srch = UiKit.chipButton(this, "Search", UiKit.SURFACE_ALT, UiKit.TEXT);
        srch.setOnClickListener(v -> searchDialog());
        tools.addView(srch);
        body.addView(tools);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox);
        refresh();
    }

    private void addDriveChip(LinearLayout bar, String label, File dir) {
        Button b = UiKit.chipButton(this, label, UiKit.SURFACE_ALT, UiKit.TEXT);
        b.setOnClickListener(v -> { currentDir = dir; searchQuery = ""; refresh(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1f);
        lp.rightMargin = UiKit.dp(this, 3);
        bar.addView(b, lp);
    }

    private void refresh() {
        pathLabel.setText(currentDir.getAbsolutePath() + (searchQuery.isEmpty() ? "" : "  [filter: " + searchQuery + "]"));
        listBox.removeAllViews();
        File[] files = currentDir.listFiles();
        if (files == null || files.length == 0) {
            listBox.addView(UiKit.text(this, "(Empty directory)", 12, UiKit.MUTED, false));
            return;
        }
        Arrays.sort(files, Comparator.comparing(File::isDirectory).reversed().thenComparing(f -> f.getName().toLowerCase()));
        for (File f : files) {
            if (!searchQuery.isEmpty() && !f.getName().toLowerCase().contains(searchQuery.toLowerCase())) continue;
            LinearLayout card = UiKit.card(this);
            String prefix = f.isDirectory() ? "📁 " : "📄 ";
            card.addView(UiKit.text(this, prefix + f.getName(), 13, UiKit.TEXT, f.isDirectory()));
            card.addView(UiKit.mono(this, f.isDirectory() ? "Directory" : UiKit.formatBytes(f.length()), 10, UiKit.MUTED));
            card.setOnClickListener(v -> {
                if (f.isDirectory()) { currentDir = f; refresh(); }
                else showFileActions(f);
            });
            card.setOnLongClickListener(v -> { showFileActions(f); return true; });
            listBox.addView(card);
        }
    }

    private void showFileActions(File f) {
        String[] opts = f.getName().toLowerCase().endsWith(".zip")
                ? new String[]{"Properties & SHA-256", "Copy", "Move (Cut)", "Rename", "Extract ZIP Here", "Delete"}
                : new String[]{"Properties & SHA-256", "Copy", "Move (Cut)", "Rename", "Compress to ZIP", "Delete"};
        new AlertDialog.Builder(this)
                .setTitle(f.getName())
                .setItems(opts, (d, idx) -> {
                    switch (idx) {
                        case 0: showProperties(f); break;
                        case 1: clipboardFile = f; clipboardCut = false; Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show(); break;
                        case 2: clipboardFile = f; clipboardCut = true; Toast.makeText(this, "Cut — navigate & Paste", Toast.LENGTH_SHORT).show(); break;
                        case 3: renameDialog(f); break;
                        case 4:
                            if (f.getName().toLowerCase().endsWith(".zip")) extractZip(f);
                            else compressZip(f);
                            break;
                        case 5:
                            new AlertDialog.Builder(this)
                                    .setTitle("Delete '" + f.getName() + "'?")
                                    .setMessage(f.isDirectory() ? "Delete folder and all contents?" : "Permanently delete this file?")
                                    .setPositiveButton("Delete", (dd, ww) -> { deleteRecursive(f); refresh(); })
                                    .setNegativeButton("Cancel", null).show();
                            break;
                    }
                }).show();
    }

    private void showProperties(File f) {
        String sha = f.isFile() ? NativeCore.sha256File(f.getAbsolutePath()) : "N/A (directory)";
        new AlertDialog.Builder(this)
                .setTitle("Properties")
                .setMessage("Path: " + f.getAbsolutePath() + "\nSize: " + UiKit.formatBytes(f.length()) +
                        "\nWritable: " + f.canWrite() + "\nSHA-256:\n" + sha)
                .setPositiveButton("OK", null).show();
    }

    private void createFolderDialog() {
        EditText et = new EditText(this);
        et.setHint("Folder name");
        new AlertDialog.Builder(this).setTitle("Create Folder").setView(et)
                .setPositiveButton("Create", (d, w) -> {
                    String n = sanitizeName(et.getText().toString().trim());
                    if (n != null) { new File(currentDir, n).mkdirs(); refresh(); }
                    else Toast.makeText(this, "Invalid folder name", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Cancel", null).show();
    }

    private void renameDialog(File f) {
        EditText et = new EditText(this);
        et.setText(f.getName());
        new AlertDialog.Builder(this).setTitle("Rename").setView(et)
                .setPositiveButton("Rename", (d, w) -> {
                    String n = sanitizeName(et.getText().toString().trim());
                    if (n != null) { f.renameTo(new File(f.getParentFile(), n)); refresh(); }
                    else Toast.makeText(this, "Invalid filename", Toast.LENGTH_SHORT).show();
                }).setNegativeButton("Cancel", null).show();
    }

    private static String sanitizeName(String n) {
        if (n == null || n.isEmpty() || n.equals(".") || n.equals("..")) return null;
        if (n.contains("/") || n.contains("\\") || n.contains("\0")) return null;
        return n;
    }

    private void searchDialog() {
        EditText et = new EditText(this);
        et.setText(searchQuery);
        et.setHint("Filter filename (leave empty to clear)");
        new AlertDialog.Builder(this).setTitle("Search Directory").setView(et)
                .setPositiveButton("Apply", (d, w) -> { searchQuery = et.getText().toString().trim(); refresh(); })
                .setNegativeButton("Clear", (d, w) -> { searchQuery = ""; refresh(); }).show();
    }

    private void pasteClipboard() {
        if (clipboardFile == null || !clipboardFile.exists()) {
            Toast.makeText(this, "Clipboard empty", Toast.LENGTH_SHORT).show();
            return;
        }
        File dst = new File(currentDir, clipboardFile.getName());
        try {
            if (clipboardCut) {
                clipboardFile.renameTo(dst);
                clipboardFile = null;
            } else {
                copyFile(clipboardFile, dst);
            }
            refresh();
        } catch (Throwable t) {
            Toast.makeText(this, "Error: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void copyFile(File src, File dst) throws Exception {
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private void compressZip(File f) {
        if (!f.isFile()) return;
        File z = new File(currentDir, f.getName() + ".zip");
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(z)); FileInputStream in = new FileInputStream(f)) {
            zos.putNextEntry(new ZipEntry(f.getName()));
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
            zos.closeEntry();
            Toast.makeText(this, "Created " + z.getName(), Toast.LENGTH_SHORT).show();
            refresh();
        } catch (Throwable t) {
            Toast.makeText(this, "ZIP error: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void extractZip(File z) {
        final int MAX_ENTRIES = 4096;
        final long MAX_TOTAL_BYTES = 2L * 1024L * 1024L * 1024L;
        String base = currentDir.getAbsolutePath();
        int entries = 0;
        long totalBytes = 0L;
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(z))) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            String basePrefix = new File(base).getCanonicalPath() + File.separator;
            while ((e = zis.getNextEntry()) != null) {
                entries++;
                if (entries > MAX_ENTRIES) {
                    throw new java.io.IOException("ZIP exceeds maximum entry limit (" + MAX_ENTRIES + ")");
                }
                File out = new File(currentDir, e.getName().replace('\\', '/'));
                if (!out.getCanonicalPath().startsWith(basePrefix)) continue; // Zip Slip guard
                if (e.isDirectory()) out.mkdirs();
                else {
                    if (out.getParentFile() != null) out.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        int n;
                        while ((n = zis.read(buf)) > 0) {
                            totalBytes += n;
                            if (totalBytes > MAX_TOTAL_BYTES) {
                                fos.close();
                                out.delete();
                                throw new java.io.IOException("ZIP exceeds safe 2 GB extraction limit");
                            }
                            fos.write(buf, 0, n);
                        }
                    }
                }
            }
            Toast.makeText(this, "Extracted " + z.getName(), Toast.LENGTH_SHORT).show();
            refresh();
        } catch (Throwable t) {
            Toast.makeText(this, "Extract error: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRecursive(k);
        }
        f.delete();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_IMPORT && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            String name = com.pocketpcx.desktop.core.SafUtils.resolveDisplayName(this, uri, "imported_" + System.currentTimeMillis());
            File dst = com.pocketpcx.desktop.core.SafUtils.uniqueFile(currentDir, name);
            new Thread(() -> {
                try {
                    com.pocketpcx.desktop.core.SafUtils.copyFromUri(this, uri, dst, null);
                    runOnUiThread(() -> {
                        Toast.makeText(this, "Imported: " + dst.getName(), Toast.LENGTH_SHORT).show();
                        refresh();
                    });
                } catch (Throwable t) {
                    runOnUiThread(() -> Toast.makeText(this, "Import error: " + t.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }
}
