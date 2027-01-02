package com.pocketpcx.desktop.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;

/** About page, honest architecture summary, and full GPL-3.0 + PocketNT open-source attribution. */
public class HelpLicensesActivity extends Activity {
    private static final String UPSTREAM_URL = "https://github.com/everettjf/PocketNT";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout body = UiKit.pageRoot(this, "About & Legal Credits", "PocketPCX v6.4.12 • com.pocketpcx.desktop");

        // Primary Legal & Open Source Credits (placed prominently per GPL-3.0 & upstream request)
        LinearLayout credits = UiKit.heroCard(this,
                Color.parseColor("#132544"), Color.parseColor("#0B1424"), Color.parseColor("#2A4978"));
        credits.addView(UiKit.badge(this, "GPL-3.0 OPEN SOURCE", UiKit.ACCENT));
        credits.addView(UiKit.spacer(this, 6));
        credits.addView(UiKit.text(this, "Legal & Open Source Credits", 16, Color.WHITE, true));
        credits.addView(UiKit.text(this,
                "Based on PocketNT, " + UPSTREAM_URL + "\n" +
                "Copyright (c) everettjf and contributors\n" +
                "License: GNU GPL v3.0 + Section 7 Additional Terms\n\n" +
                "PocketPCX keeps its own independent brand, icon, and package ID (com.pocketpcx.desktop). " +
                "All PocketPCX source code — including the upstream engine and all modifications — is licensed under GPL-3.0-or-later.",
                11, Color.parseColor("#D4E1F5"), false));

        Button upstreamBtn = UiKit.primaryButton(this, "Open PocketNT on GitHub");
        upstreamBtn.setOnClickListener(v -> openUrl(UPSTREAM_URL));
        credits.addView(upstreamBtn);

        LinearLayout licRow = UiKit.row(this);
        licRow.setPadding(0, UiKit.dp(this, 6), 0, 0);
        Button gplBtn = UiKit.chipButton(this, "GPL-3.0 License", UiKit.SURFACE_ALT, UiKit.TEXT);
        gplBtn.setOnClickListener(v -> showAssetLicense("GNU General Public License v3.0", "licenses/GPL-3.0-LICENSE.txt"));
        licRow.addView(gplBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 38), 1f));

        Button termsBtn = UiKit.chipButton(this, "Section 7 Terms", UiKit.SURFACE_ALT, UiKit.TEXT);
        termsBtn.setOnClickListener(v -> showAssetLicense("Upstream Additional Terms (Section 7)", "licenses/POCKETNT_ADDITIONAL_TERMS.md"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 38), 1f);
        lp.leftMargin = UiKit.dp(this, 8);
        licRow.addView(termsBtn, lp);
        credits.addView(licRow);
        body.addView(credits);

        // Community & Diagnostics
        LinearLayout tg = UiKit.card(this);
        tg.addView(UiKit.text(this, "PocketPCX Support & Diagnostics", 14, UiKit.ACCENT_ALT, true));
        tg.addView(UiKit.text(this, "Updates, downloads & community support.", 11, UiKit.MUTED, false));
        Button tgBtn = UiKit.primaryButton(this, "✈  Join @PocketPCX (t.me/PocketPCX)");
        tgBtn.setOnClickListener(v -> openUrl("https://t.me/PocketPCX"));
        tg.addView(tgBtn);
        Button diagBtn = UiKit.secondaryButton(this, "Open Diagnostics & Error Logs");
        diagBtn.setOnClickListener(v -> startActivity(new Intent(this, DiagnosticsActivity.class)));
        tg.addView(diagBtn);
        body.addView(tg);

        // Component Breakdown
        LinearLayout arch = UiKit.card(this);
        arch.addView(UiKit.text(this, "Open-Source Component Breakdown", 14, UiKit.ACCENT, true));
        arch.addView(UiKit.text(this,
                "Mode A (User-Mode NT Engine — derived from PocketNT, GPL-3.0):\n" +
                "• Native binaries: libpocketnt.so, libpntgpu.so, libpntsetup.so, libpntsound.so (modified with audio tap socket), libpntgl.so, libpntvk.so\n" +
                "• Guest components: pntshell.exe and pnt*.dll\n" +
                "• Runs unmodified Windows 11 ARM64 apps directly on ARM64 Android using seccomp/SIGSYS syscall translation, plus x64/x86 via Microsoft's Prism translator inside your user-supplied Windows image.\n\n" +
                "PocketPCX Additions (GPL-3.0-or-later):\n" +
                "• Mode B QEMU 9.2.0 ARM64 integration, Engine Pack manager & QMP/VNC bridge\n" +
                "• Multi-threaded resumable HTTP Range downloader & OS catalog\n" +
                "• Connect to TV Wi-Fi thin-client server + live TV audio streaming\n" +
                "• One-tap ARM64 Windows apps catalog, display scaling & corner margin controls\n" +
                "• C++20 native core (libpocketpcx_core.so), File/ISO/Disk managers, Diagnostics & security hardening\n\n" +
                "Mode B External Engine:\n" +
                "• QEMU — GPL-2.0-or-later (isolated external subprocess, NOT linked into APK)\n" +
                "• Wine (LGPL-2.1), Box64/Box86 (MIT), DOSBox (GPL-2.0): evaluated only, not bundled.",
                11, UiKit.TEXT, false));
        body.addView(arch);

        // FAQ & Known Limits (answers to common user questions)
        LinearLayout faq = UiKit.card(this);
        faq.addView(UiKit.text(this, "FAQ & Known Limitations", 14, UiKit.ACCENT, true));
        faq.addView(UiKit.text(this,
                "• Desktop Orientation (Landscape / Portrait / Auto):\n" +
                "  Open the floating ☰ menu on the desktop → Display Settings → Orientation (how the desktop lies): Landscape, Portrait, or Auto (phone).\n\n" +
                "• Steam Account Creation Error:\n" +
                "  If Steam shows an error while creating an account inside Windows, create the account on Steam's website in your phone's browser first, then sign in inside Steam.\n\n" +
                "• IDM Browser Integration:\n" +
                "  IDM's browser integration requires its own Windows network driver, which does not run in Mode A (upstream issue #700). Downloads started directly inside IDM work without it.\n\n" +
                "• Drivers, libusbK & Driver Signature Enforcement:\n" +
                "  Mode A has no Windows kernel, so there is nothing to turn off and kernel drivers cannot be installed. USB device support is planned upstream (issue #453).\n\n" +
                "• BlueStacks & LDPlayer:\n" +
                "  They require hardware virtualization and Windows kernel drivers, so they do not work in Mode A.\n\n" +
                "• Touch & Multi-Touch:\n" +
                "  Today your finger acts as the mouse pointer. Native Windows multi-touch for Windows apps is planned upstream (issue #698).\n\n" +
                "• x64 Linux Note (Desktop Hosts Only):\n" +
                "  32-bit installers on x64 Linux need Linux 5.9+ and CPU fsgsbase (run: grep -c fsgsbase /proc/cpuinfo).",
                11, UiKit.TEXT, false));

        LinearLayout issueRow = UiKit.row(this);
        issueRow.setPadding(0, UiKit.dp(this, 6), 0, 0);
        Button usbIssue = UiKit.chipButton(this, "USB #453", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
        usbIssue.setOnClickListener(v -> openUrl("https://github.com/everettjf/PocketNT/issues/453"));
        issueRow.addView(usbIssue, new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f));

        Button touchIssue = UiKit.chipButton(this, "Touch #698", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
        touchIssue.setOnClickListener(v -> openUrl("https://github.com/everettjf/PocketNT/issues/698"));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f);
        ilp.leftMargin = UiKit.dp(this, 6);
        issueRow.addView(touchIssue, ilp);

        Button idmIssue = UiKit.chipButton(this, "IDM #700", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
        idmIssue.setOnClickListener(v -> openUrl("https://github.com/everettjf/PocketNT/issues/700"));
        issueRow.addView(idmIssue, ilp);
        faq.addView(issueRow);
        body.addView(faq);

        // Honest Security Boundaries
        LinearLayout sec = UiKit.card(this);
        sec.addView(UiKit.text(this, "Honest Security Boundaries", 14, UiKit.WARN, true));
        sec.addView(UiKit.text(this,
                "• No root required.\n" +
                "• Zero copyrighted Windows files or activation tools are bundled.\n" +
                "• In Mode A, Windows internal ACLs/tokens/app containers are NOT enforced — run only trusted Windows programs.\n" +
                "• Independent PocketPCX project. Not affiliated with Microsoft, Google, or upstream authors.",
                11, UiKit.MUTED, false));
        body.addView(sec);
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show();
        }
    }

    private void showAssetLicense(String title, String assetPath) {
        String text;
        try (InputStream is = getAssets().open(assetPath);
             BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            text = sb.toString();
        } catch (Throwable t) {
            text = "Could not load " + assetPath + ": " + t.getMessage();
        }
        ScrollView sv = new ScrollView(this);
        TextView tv = UiKit.mono(this, text, 10, UiKit.TEXT);
        int pad = UiKit.dp(this, 14);
        tv.setPadding(pad, pad, pad, pad);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(sv)
                .setPositiveButton("Close", null)
                .show();
    }
}
