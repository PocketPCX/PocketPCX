package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.EngineManagerActivity;
import com.pocketpcx.desktop.programs.AppLibraryActivity;
import com.pocketpcx.desktop.storage.DiskManagerActivity;
import com.pocketpcx.desktop.storage.IsoManagerActivity;
import com.pocketpcx.desktop.storage.StorageCleanerActivity;

/** Grouped power-user tools hub keeping the main Home dashboard calm and minimal. */
public class ToolsActivity extends Activity {
    private LinearLayout body;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        body = UiKit.pageRoot(this, "Tools & Advanced", "Storage, Engines, Performance & Apps");

        body.addView(UiKit.sectionHeader(this, "Virtual PC & Storage"));
        addRow("ISO Manager", "Import & Boot Images", "◎", "#1F2942", () -> open(IsoManagerActivity.class),
               "Disk Manager", "QCOW2 / VHD / RAW", "⛁", "#2B2246", () -> open(DiskManagerActivity.class));
        addRow("Engine Manager", "Mode A & QEMU 9.2", "⚙", "#232C3F", () -> open(EngineManagerActivity.class),
               "Performance", "RAM, CPU & GPU", "∿", "#3A2612", () -> open(PerformanceActivity.class));

        body.addView(UiKit.sectionHeader(this, "Apps, Web & Maintenance"));
        addRow("App Library", "EXE / MSI / PE", "◧", "#1B2F4A", () -> open(AppLibraryActivity.class),
               "Browser", "Web & HTTPS", "◉", "#0E2D4D", () -> open(BrowserActivity.class));
        addRow("Diagnostics", "Probe & Logs", "⌕", "#24324A", () -> open(DiagnosticsActivity.class),
               "Updates", "GitHub Releases", "↓", "#163829", () -> open(UpdateManagerActivity.class));

        body.addView(UiKit.sectionHeader(this, "Power & Host Control"));
        addRow("Root & Shizuku", "OmniShizuku & ADB Fix", "◈", "#2C2454", () -> open(ShizukuPowerActivity.class),
               "Storage Cleaner", "Free Space Safely", "⌧", "#163829", () -> open(StorageCleanerActivity.class));
        addRow("Account & Setup", "OOBE & C:\\Users Profile", "👤", "#13325A", () -> open(com.pocketpcx.desktop.oobe.WindowsProfileActivity.class),
               "First-Time OOBE", "Win11 Setup Wizard", "✦", "#1B2E4B", () -> open(com.pocketpcx.desktop.oobe.WindowsOobeActivity.class));
    }

    private void open(Class<?> cls) {
        startActivity(new Intent(this, cls));
    }

    private void addRow(String t1, String s1, String i1, String c1, Runnable a1,
                        String t2, String s2, String i2, String c2, Runnable a2) {
        LinearLayout r = UiKit.row(this);
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = UiKit.dp(this, 5);
        lp1.bottomMargin = UiKit.dp(this, 10);
        r.addView(tile(t1, s1, i1, c1, a1), lp1);

        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp2.leftMargin = UiKit.dp(this, 5);
        lp2.bottomMargin = UiKit.dp(this, 10);
        r.addView(tile(t2, s2, i2, c2, a2), lp2);
        body.addView(r);
    }

    private LinearLayout tile(String title, String sub, String icon, String hex, Runnable onClick) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(UiKit.roundRect(UiKit.SURFACE, UiKit.BORDER, 18, this));
        c.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 14), UiKit.dp(this, 14));
        c.addView(UiKit.iconTile(this, icon, Color.parseColor(hex)));
        c.addView(UiKit.spacer(this, 8));
        c.addView(UiKit.text(this, title, 14, UiKit.TEXT, true));
        c.addView(UiKit.text(this, sub, 11, UiKit.MUTED, false));
        c.setOnClickListener(v -> onClick.run());
        return c;
    }
}
