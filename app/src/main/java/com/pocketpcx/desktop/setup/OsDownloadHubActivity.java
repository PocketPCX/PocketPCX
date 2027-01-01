package com.pocketpcx.desktop.setup;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.EngineManagerActivity;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.shell.DesktopDisplayPrefs;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import com.pocketpcx.desktop.storage.IsoManagerActivity;
import com.pocketpcx.desktop.ui.BrowserActivity;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Clean, unified OS Download & Setup Hub.
 * - Every OS card (Windows 11 ARM64, Windows 11 x64, Windows 10, Windows 9, Windows 8.1,
 *   Alpine Linux ARM64, ReactOS, Windows 12) uses the same hero-card style.
 * - Direct-download cards show live inline progress bar, real speed, ETA, parallel connections,
 *   and Pause / Resume / Stop buttons RIGHT inside that card.
 * - Honest status for Windows 9 (never released), Windows 8.1 (End of Support, import only),
 *   and Windows 12 (not released yet). No fake downloads, no piracy.
 */
public class OsDownloadHubActivity extends Activity {
    private static final long INSTALL_EXTRA_BYTES = 6_800_000_000L; // ~6.3 GiB for extracted Windows 11 Home/Pro + safety

    private static final class CardViews {
        final String fileName;
        final OsImageCatalog.Entry entry;
        LinearLayout dlBox;
        ProgressBar bar;
        TextView stats;
        TextView statusBadge;
        Button primaryBtn;
        Button pauseResumeBtn;
        Button stopBtn;
        String defaultBadgeText;
        int defaultBadgeColor;

        CardViews(String fileName, OsImageCatalog.Entry entry) {
            this.fileName = fileName;
            this.entry = entry;
        }
    }

    private LinearLayout body;
    private LinearLayout installCard;
    private TextView installTitle, installStats, installPhase;
    private ProgressBar installBar;
    private Button installToggleBtn;
    private Button installCancelBtn;

    private final Map<String, CardViews> cardMap = new HashMap<>();
    private int selectedArmIdx = 0;
    private boolean installActive = false;
    private boolean installFailed = false;
    private File lastInstallImage = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        DownloadForegroundService.setUiListener(s -> runOnUiThread(() -> updateCards(s)));
    }

    @Override
    protected void onPause() {
        DownloadForegroundService.setUiListener(null);
        super.onPause();
    }

    private long getFreeStorageBytes() {
        try {
            android.os.StatFs sf = new android.os.StatFs(SandboxPaths.rootfsDir(this).getAbsolutePath());
            return sf.getAvailableBytes();
        } catch (Throwable t) {
            return SandboxPaths.rootfsDir(this).getFreeSpace();
        }
    }

    private long getTotalRamMb() {
        try {
            android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
            if (am != null) {
                android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return mi.totalMem / (1024L * 1024L);
            }
        } catch (Throwable ignored) { }
        return 0L;
    }

    private long getHostPageSize() {
        try {
            return android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE);
        } catch (Throwable t) {
            return 4096L;
        }
    }

    private Button makeCleanChip(String text, int bg, int fg) {
        Button b = UiKit.chipButton(this, text, bg, fg);
        b.setSingleLine(true);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setIncludeFontPadding(false);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(UiKit.dp(this, 10), 0, UiKit.dp(this, 10), 0);
        b.setTextSize(12);
        return b;
    }

    private void render() {
        cardMap.clear();
        body = UiKit.pageRoot(this, "Windows & ISO", "Choose your OS — download, pause, resume, or import");

        // 1. Compact Device Readiness Bar
        long freeBytes = getFreeStorageBytes();
        long totalRamMb = getTotalRamMb();
        long pageSize = getHostPageSize();
        boolean lowRam = DesktopDisplayPrefs.isLowEndDevice(this);
        boolean pageOk = pageSize == 4096L;
        boolean winInstalled = new File(SandboxPaths.rootfsDir(this), "Windows/System32/ntdll.dll").isFile()
                && new File(SandboxPaths.rootfsDir(this), "Windows/explorer.exe").isFile();
        boolean spaceOk = winInstalled ? freeBytes >= 1_500_000_000L : freeBytes >= 13_000_000_000L;

        LinearLayout readyCard = UiKit.card(this);
        LinearLayout rTop = UiKit.row(this);
        String rInfo = String.format(Locale.US, "RAM: %.1f GB  •  Free: %s  •  Page: %d KB",
                totalRamMb / 1024f, UiKit.formatBytes(freeBytes), pageSize / 1024);
        rTop.addView(UiKit.text(this, rInfo, 11, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        String rBadge = !pageOk ? "16 KB" : (!spaceOk ? "LOW SPACE" : "READY");
        int rColor = !pageOk ? UiKit.ERR : (!spaceOk ? UiKit.WARN : UiKit.OK);
        rTop.addView(UiKit.badge(this, rBadge, rColor));
        readyCard.addView(rTop);
        if (!pageOk) {
            readyCard.addView(UiKit.text(this,
                    "This phone uses 16 KB pages. Mode A requires 4 KB — use Mode B (QEMU).",
                    11, UiKit.ERR, false));
        } else if (!spaceOk) {
            readyCard.addView(UiKit.text(this,
                    "Windows 11 needs ~13 GB free before download (6 GB file + 6.5 GB install).",
                    11, UiKit.WARN, false));
        } else if (lowRam) {
            readyCard.addView(UiKit.text(this,
                    "4 GB / older phone detected — auto-tuned to smooth 50% display scale.",
                    11, UiKit.ACCENT_ALT, false));
        }
        long isoUsed = folderBytes(SandboxPaths.isosDir(this));
        if (isoUsed > 50_000_000L || !spaceOk) {
            Button cleanBtn = makeCleanChip(
                    isoUsed > 0 ? "Free Space / Manage Downloads (" + UiKit.formatBytes(isoUsed) + ")" : "Free Space Tips",
                    UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
            cleanBtn.setOnClickListener(v -> showStorageCleanupDialog());
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 38));
            cl.topMargin = UiKit.dp(this, 8);
            readyCard.addView(cleanBtn, cl);
        }
        body.addView(readyCard);

        // 2. Active Install Card (shown only while installing Windows rootfs or showing install error)
        installCard = UiKit.card(this);
        installCard.setVisibility(installActive || installFailed ? View.VISIBLE : View.GONE);
        LinearLayout aHdr = UiKit.row(this);
        installTitle = UiKit.text(this, "", 13, UiKit.TEXT, true);
        aHdr.addView(installTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        installPhase = UiKit.badge(this, "INSTALL", UiKit.ACCENT);
        aHdr.addView(installPhase);
        installCard.addView(aHdr);
        installBar = UiKit.bar(this, 0, UiKit.ACCENT);
        installCard.addView(installBar);
        installStats = UiKit.mono(this, "", 11, UiKit.MUTED);
        installStats.setPadding(0, UiKit.dp(this, 6), 0, 0);
        installCard.addView(installStats);
        LinearLayout aBtns = UiKit.row(this);
        aBtns.setPadding(0, UiKit.dp(this, 8), 0, 0);
        installToggleBtn = makeCleanChip("Retry Install", UiKit.SURFACE_ALT, UiKit.TEXT);
        installToggleBtn.setOnClickListener(v -> {
            if (installFailed && lastInstallImage != null && lastInstallImage.exists()) {
                installOrBoot(lastInstallImage);
            }
        });
        aBtns.addView(installToggleBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 40), 1f));
        installCancelBtn = makeCleanChip("Free Space", UiKit.SURFACE_ALT, UiKit.ERR);
        installCancelBtn.setOnClickListener(v -> {
            if (installFailed) showStorageCleanupDialog();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 40));
        clp.leftMargin = UiKit.dp(this, 8);
        aBtns.addView(installCancelBtn, clp);
        installCard.addView(aBtns);
        body.addView(installCard);

        // 3. Hero Card: Windows 11 ARM64 (Mode A — Best for Phone)
        List<OsImageCatalog.Entry> armList = OsImageCatalog.win11Arm64Esds();
        final OsImageCatalog.Entry win11Arm = armList.get(Math.min(selectedArmIdx, armList.size() - 1));
        body.addView(buildHeroOsCard(
                win11Arm,
                "Windows 11 ARM64",
                win11Arm.language + "  •  " + UiKit.formatBytes(win11Arm.sizeBytes) + "  •  Full Home / Pro Desktop",
                "BEST FOR PHONE", UiKit.OK,
                "OFFICIAL MICROSOFT", UiKit.ACCENT,
                Color.parseColor("#0F2342"), Color.parseColor("#0B1424"), Color.parseColor("#244572"),
                "Download Official Windows 11",
                "Install & Start PC  →",
                "Language (" + armList.size() + ")", v -> showLangPicker(armList),
                "Import ISO / ESD", v -> startActivity(new Intent(this, SetupWizardActivity.class))
        ));

        // 4. Unified Hero Cards for Windows 11 x64, Windows 10, Windows 9, Windows 8.1, Alpine, ReactOS, Windows 12
        for (OsImageCatalog.Entry e : OsImageCatalog.othersAndPortals()) {
            if ("win11-x64-en".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "Windows 11 x64",
                        "English (US)  •  " + UiKit.formatBytes(e.sizeBytes) + "  •  Mode B (QEMU x86_64)",
                        "MODE B • QEMU", Color.parseColor("#0EA5E9"),
                        "OFFICIAL MICROSOFT", UiKit.ACCENT,
                        Color.parseColor("#11213A"), Color.parseColor("#0A1322"), Color.parseColor("#223F6B"),
                        "Download Windows 11 x64",
                        "Open in Mode B (QEMU)  →",
                        "Info", v -> showInfoDialog(e),
                        "Import ISO / ESD", v -> startActivity(new Intent(this, SetupWizardActivity.class))
                ));
            } else if ("portal-win10".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "Windows 10",
                        "x64 / x86  •  Official Microsoft Portal  •  Mode B (QEMU)",
                        "MODE B • QEMU", Color.parseColor("#0EA5E9"),
                        "OFFICIAL SITE", Color.parseColor("#2563EB"),
                        Color.parseColor("#12243E"), Color.parseColor("#0B1320"), Color.parseColor("#26436E"),
                        "Open Official Windows 10 Page",
                        "Import Win 10 ISO",
                        "Import Win 10 ISO", v -> startActivity(new Intent(this, SetupWizardActivity.class)),
                        "Info", v -> showInfoDialog(e)
                ));
            } else if ("win9-status".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "Windows 9",
                        "Microsoft skipped Windows 9 (went from 8.1 to 10 in 2015)",
                        "NOT RELEASED", UiKit.WARN,
                        "OFFICIAL INFO", UiKit.SURFACE_ALT,
                        Color.parseColor("#261C12"), Color.parseColor("#14100C"), Color.parseColor("#4D351E"),
                        "Why No Windows 9?",
                        "",
                        "Info", v -> showInfoDialog(e),
                        null, null
                ));
            } else if ("win81-import".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "Windows 8.1",
                        "x64 / x86  •  End of Support (2023)  •  Import your own ISO",
                        "MODE B • QEMU", Color.parseColor("#0EA5E9"),
                        "IMPORT ONLY", UiKit.WARN,
                        Color.parseColor("#16233B"), Color.parseColor("#0C1320"), Color.parseColor("#2C4266"),
                        "Import Windows 8.1 ISO",
                        "",
                        "Info", v -> showInfoDialog(e),
                        "Open QEMU Hub", v -> startActivity(new Intent(this, EngineManagerActivity.class))
                ));
            } else if ("kali-arm64".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "Kali Linux 2026.4 ARM64",
                        "NetInst  •  " + UiKit.formatBytes(e.sizeBytes) + "  •  Real Linux root (sudo su)",
                        "REAL ROOT", Color.parseColor("#6366F1"),
                        "MODE B • QEMU", Color.parseColor("#0EA5E9"),
                        Color.parseColor("#131D3F"), Color.parseColor("#090E21"), Color.parseColor("#2E4380"),
                        "Download Kali Linux (583 MB)",
                        "Boot in Mode B (QEMU)  →",
                        "Info / Tips", v -> showInfoDialog(e),
                        "Disk Manager", v -> startActivity(new Intent(this, com.pocketpcx.desktop.storage.DiskManagerActivity.class))
                ));
            } else if ("alpine-arm64".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "Alpine Linux 3.21 ARM64",
                        "English  •  " + UiKit.formatBytes(e.sizeBytes) + "  •  Fast QEMU Test OS",
                        "FAST TEST", UiKit.OK,
                        "OPEN SOURCE", Color.parseColor("#059669"),
                        Color.parseColor("#0F2A22"), Color.parseColor("#091714"), Color.parseColor("#1E5443"),
                        "Download Alpine Linux (75 MB)",
                        "Boot in Mode B (QEMU)  →",
                        "Info", v -> showInfoDialog(e),
                        "Manage ISOs", v -> startActivity(new Intent(this, IsoManagerActivity.class))
                ));
            } else if ("reactos-portal".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "ReactOS 0.4.15",
                        "x86  •  Free Windows-compatible OS  •  Mode B (QEMU)",
                        "OPEN SOURCE", Color.parseColor("#059669"),
                        "MODE B • QEMU", Color.parseColor("#0EA5E9"),
                        Color.parseColor("#112536"), Color.parseColor("#0A141E"), Color.parseColor("#234763"),
                        "Open Official ReactOS Page",
                        "",
                        "Import ISO", v -> startActivity(new Intent(this, SetupWizardActivity.class)),
                        "Info", v -> showInfoDialog(e)
                ));
            } else if ("win12-status".equals(e.id)) {
                body.addView(buildHeroOsCard(
                        e,
                        "Windows 12",
                        "Not released by Microsoft yet (avoid fake download sites)",
                        "NOT RELEASED", UiKit.WARN,
                        "OFFICIAL INFO", UiKit.SURFACE_ALT,
                        Color.parseColor("#261C12"), Color.parseColor("#14100C"), Color.parseColor("#4D351E"),
                        "Official Status / Warning",
                        "",
                        "Info", v -> showInfoDialog(e),
                        null, null
                ));
            }
        }

        updateCards(DownloadForegroundService.getSnapshot());
    }

    private View buildHeroOsCard(
            OsImageCatalog.Entry e,
            String title,
            String subtitle,
            String badge1Text, int badge1Color,
            String badge2Text, int badge2Color,
            int gradTop, int gradBot, int stroke,
            String downloadLabel,
            String readyLabel,
            String sec1Label, View.OnClickListener sec1Click,
            String sec2Label, View.OnClickListener sec2Click
    ) {
        LinearLayout card = UiKit.heroCard(this, gradTop, gradBot, stroke);

        LinearLayout badges = UiKit.row(this);
        TextView b1 = UiKit.badge(this, badge1Text, badge1Color);
        badges.addView(b1);
        TextView b2 = UiKit.badge(this, badge2Text, badge2Color);
        LinearLayout.LayoutParams b2lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        b2lp.leftMargin = UiKit.dp(this, 6);
        badges.addView(b2, b2lp);
        card.addView(badges);

        card.addView(UiKit.spacer(this, 10));
        card.addView(UiKit.text(this, title, 20, UiKit.TEXT, true));
        TextView subTv = UiKit.text(this, subtitle, 12, UiKit.MUTED, false);
        subTv.setPadding(0, UiKit.dp(this, 2), 0, 0);
        card.addView(subTv);

        boolean isDirect = (e.kind == OsImageCatalog.Kind.DIRECT_ESD_MODE_A
                || e.kind == OsImageCatalog.Kind.DIRECT_ESD_MODE_B
                || e.kind == OsImageCatalog.Kind.DIRECT_ISO_MODE_B);

        if (isDirect) {
            File target = new File(SandboxPaths.isosDir(this), e.fileName);
            boolean done = target.exists() && e.sizeBytes > 0 && target.length() == e.sizeBytes;
            long part = ResumableDownloader.partialSize(target);

            CardViews cv = new CardViews(e.fileName, e);
            cv.statusBadge = b1;
            cv.defaultBadgeText = badge1Text;
            cv.defaultBadgeColor = badge1Color;

            // Inline live progress box (shown right inside THIS card during Download / Pause / Error)
            cv.dlBox = new LinearLayout(this);
            cv.dlBox.setOrientation(LinearLayout.VERTICAL);
            cv.dlBox.setPadding(0, UiKit.dp(this, 10), 0, 0);
            cv.dlBox.setVisibility(View.GONE);
            cv.bar = UiKit.bar(this, 0, UiKit.ACCENT);
            cv.dlBox.addView(cv.bar);
            cv.stats = UiKit.mono(this, "", 11, UiKit.MUTED);
            cv.stats.setPadding(0, UiKit.dp(this, 6), 0, 0);
            cv.dlBox.addView(cv.stats);

            LinearLayout ctrlRow = UiKit.row(this);
            ctrlRow.setPadding(0, UiKit.dp(this, 8), 0, 0);
            cv.pauseResumeBtn = makeCleanChip("Pause", UiKit.ACCENT, Color.WHITE);
            cv.pauseResumeBtn.setOnClickListener(v -> {
                DownloadForegroundService.Snapshot s = DownloadForegroundService.getSnapshot();
                if ("DOWNLOADING".equals(s.phase) || "CONNECTING".equals(s.phase)) {
                    DownloadForegroundService.pauseDownload(this);
                } else {
                    DownloadForegroundService.resumeDownload(this);
                }
            });
            ctrlRow.addView(cv.pauseResumeBtn, new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1f));

            cv.stopBtn = makeCleanChip("Stop", UiKit.SURFACE_ALT, UiKit.ERR);
            cv.stopBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle("Stop download?")
                    .setMessage("Cancel downloading " + e.fileName + " and remove partial data?")
                    .setPositiveButton("Stop", (d, w) -> DownloadForegroundService.cancelDownload(this))
                    .setNegativeButton("Keep", null)
                    .show());
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(UiKit.dp(this, 84), UiKit.dp(this, 42));
            slp.leftMargin = UiKit.dp(this, 8);
            ctrlRow.addView(cv.stopBtn, slp);
            cv.dlBox.addView(ctrlRow);
            card.addView(cv.dlBox);

            // Primary action button (Download / Resume / Install & Start PC)
            cv.primaryBtn = UiKit.primaryButton(this,
                    done ? readyLabel
                            : (part > 0 ? "Resume (" + UiKit.formatBytes(part) + " done)" : downloadLabel));
            cv.primaryBtn.setSingleLine(true);
            cv.primaryBtn.setEllipsize(TextUtils.TruncateAt.END);
            if (done) {
                cv.primaryBtn.setBackground(UiKit.pill(UiKit.OK, 0, this));
                cv.primaryBtn.setTextColor(Color.parseColor("#06090F"));
            }
            cv.primaryBtn.setOnClickListener(v -> {
                File f = new File(SandboxPaths.isosDir(this), e.fileName);
                boolean readyNow = f.exists() && e.sizeBytes > 0 && f.length() == e.sizeBytes;
                if (readyNow) {
                    if (e.kind == OsImageCatalog.Kind.DIRECT_ESD_MODE_A) installOrBoot(f);
                    else openDownloadedForModeB(e, f);
                } else {
                    confirmDownload(e);
                }
            });
            card.addView(cv.primaryBtn);
            cardMap.put(e.fileName, cv);
        } else {
            Button primary = UiKit.primaryButton(this, downloadLabel);
            primary.setSingleLine(true);
            primary.setEllipsize(TextUtils.TruncateAt.END);
            if (e.kind == OsImageCatalog.Kind.UNRELEASED_INFO) {
                primary.setBackground(UiKit.pill(UiKit.SURFACE_ALT, Color.parseColor("#5C4327"), this));
                primary.setTextColor(UiKit.WARN);
                primary.setOnClickListener(v -> showInfoDialog(e));
            } else if (e.url == null || e.url.isEmpty()) {
                // Import-only (Windows 8.1)
                primary.setOnClickListener(v -> startActivity(new Intent(this, SetupWizardActivity.class)));
            } else {
                primary.setOnClickListener(v -> {
                    Intent i = new Intent(this, BrowserActivity.class);
                    i.putExtra("url", e.url);
                    startActivity(i);
                });
            }
            card.addView(primary);
        }

        if (sec1Label != null && sec1Click != null) {
            LinearLayout subBtns = UiKit.row(this);
            subBtns.setPadding(0, UiKit.dp(this, 8), 0, 0);
            Button s1 = makeCleanChip(sec1Label, UiKit.SURFACE_ALT, UiKit.TEXT);
            s1.setOnClickListener(sec1Click);
            subBtns.addView(s1, new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1f));
            if (sec2Label != null && sec2Click != null) {
                Button s2 = makeCleanChip(sec2Label, UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
                s2.setOnClickListener(sec2Click);
                LinearLayout.LayoutParams s2lp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 42), 1f);
                s2lp.leftMargin = UiKit.dp(this, 8);
                subBtns.addView(s2, s2lp);
            }
            card.addView(subBtns);
        }

        return card;
    }

    private void openDownloadedForModeB(OsImageCatalog.Entry e, File f) {
        if (!SandboxPaths.hasQemuBinary(this, "x86_64") && !SandboxPaths.hasQemuBinary(this, "aarch64")) {
            Toast.makeText(this, "Install QEMU Engine Pack to boot " + e.title, Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, EngineManagerActivity.class));
            return;
        }
        if ("kali-arm64".equals(e.id)) {
            com.pocketpcx.desktop.qemu.KaliSetupHelper.launchKali(this, f);
            return;
        }
        startActivity(new Intent(this, IsoManagerActivity.class));
    }

    private void showInfoDialog(OsImageCatalog.Entry e) {
        new AlertDialog.Builder(this)
                .setTitle(e.title)
                .setMessage(e.note + (e.url == null || e.url.isEmpty() ? "" : "\n\nSource:\n" + e.url))
                .setPositiveButton("OK", null)
                .show();
    }

    private void updateCards(DownloadForegroundService.Snapshot s) {
        String activeFile = (s != null && !"IDLE".equals(s.phase)) ? s.fileName : "";
        for (CardViews cv : cardMap.values()) {
            boolean isThis = !activeFile.isEmpty() && activeFile.equals(cv.fileName);
            File f = new File(SandboxPaths.isosDir(this), cv.fileName);
            boolean readyNow = f.exists() && cv.entry.sizeBytes > 0 && f.length() == cv.entry.sizeBytes;
            long part = ResumableDownloader.partialSize(f);

            if (isThis && !"DONE".equals(s.phase)) {
                cv.dlBox.setVisibility(View.VISIBLE);
                cv.primaryBtn.setVisibility(View.GONE);
                int pct = s.totalBytes > 0 ? (int) Math.min(100, (s.doneBytes * 100L) / s.totalBytes) : 0;
                cv.bar.setProgress(s.totalBytes > 0 ? (int) Math.min(1000, (s.doneBytes * 1000L) / s.totalBytes) : 0);

                if ("DOWNLOADING".equals(s.phase)) {
                    cv.statusBadge.setText("DOWNLOADING");
                    cv.statusBadge.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
                    String connText = s.plannedConnections > 1
                            ? String.format(Locale.US, "%d/%d conn", s.activeConnections, s.plannedConnections) : "1 conn";
                    String modeText = (s.mode == null || s.mode.isEmpty()) ? "" : " • " + s.mode;
                    cv.stats.setText(String.format(Locale.US, "%s / %s (%d%%) • %s/s • ETA %s\n%s%s",
                            UiKit.formatBytes(s.doneBytes), UiKit.formatBytes(s.totalBytes), pct,
                            UiKit.formatBytes(s.speedBps), UiKit.formatEta(s.etaSec), connText, modeText));
                    cv.pauseResumeBtn.setText("Pause");
                } else if ("PAUSED".equals(s.phase)) {
                    cv.statusBadge.setText("PAUSED");
                    cv.statusBadge.setBackground(UiKit.pill(UiKit.WARN, 0, this));
                    cv.stats.setText("Paused at " + pct + "% (" + UiKit.formatBytes(s.doneBytes) + ") • Ready to resume");
                    cv.pauseResumeBtn.setText("Resume");
                } else if ("ERROR".equals(s.phase)) {
                    cv.statusBadge.setText("ERROR");
                    cv.statusBadge.setBackground(UiKit.pill(UiKit.ERR, 0, this));
                    cv.stats.setText(s.message);
                    cv.pauseResumeBtn.setText("Retry");
                } else {
                    cv.statusBadge.setText(s.phase);
                    cv.statusBadge.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
                    cv.stats.setText(s.message == null || s.message.isEmpty() ? "Connecting..." : s.message);
                    cv.pauseResumeBtn.setText("Pause");
                }
            } else {
                cv.dlBox.setVisibility(View.GONE);
                cv.primaryBtn.setVisibility(View.VISIBLE);
                cv.statusBadge.setText(readyNow ? "DOWNLOADED" : cv.defaultBadgeText);
                cv.statusBadge.setBackground(UiKit.pill(readyNow ? UiKit.OK : cv.defaultBadgeColor, 0, this));
                if (readyNow) {
                    cv.primaryBtn.setBackground(UiKit.pill(UiKit.OK, 0, this));
                    cv.primaryBtn.setTextColor(Color.parseColor("#06090F"));
                    cv.primaryBtn.setText(cv.entry.kind == OsImageCatalog.Kind.DIRECT_ESD_MODE_A
                            ? "Install & Start PC  →"
                            : ((cv.entry.id.startsWith("alpine") || cv.entry.id.startsWith("kali"))
                                    ? "Boot in Mode B (QEMU)  →" : "Open in Mode B (QEMU)  →"));
                } else {
                    cv.primaryBtn.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
                    cv.primaryBtn.setTextColor(Color.WHITE);
                    if (part > 0) {
                        cv.primaryBtn.setText("Resume (" + UiKit.formatBytes(part) + " done)");
                    } else if (cv.entry.kind == OsImageCatalog.Kind.DIRECT_ESD_MODE_A) {
                        cv.primaryBtn.setText("Download Official Windows 11");
                    } else if ("win11-x64-en".equals(cv.entry.id)) {
                        cv.primaryBtn.setText("Download Windows 11 x64");
                    } else if ("kali-arm64".equals(cv.entry.id)) {
                        cv.primaryBtn.setText("Download Kali Linux (583 MB)");
                    } else {
                        cv.primaryBtn.setText("Download Alpine Linux (75 MB)");
                    }
                }
            }
        }
    }

    private void showLangPicker(List<OsImageCatalog.Entry> list) {
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) labels[i] = list.get(i).language;
        new AlertDialog.Builder(this)
                .setTitle("Language")
                .setSingleChoiceItems(labels, selectedArmIdx, (d, i) -> {
                    selectedArmIdx = i;
                    d.dismiss();
                    render();
                }).setNegativeButton("Cancel", null).show();
    }

    private void confirmDownload(OsImageCatalog.Entry e) {
        long freeBytes = getFreeStorageBytes();
        long pageSize = getHostPageSize();
        long neededBytes = e.kind == OsImageCatalog.Kind.DIRECT_ESD_MODE_A
                ? (e.sizeBytes + INSTALL_EXTRA_BYTES)
                : (e.sizeBytes > 0 ? e.sizeBytes + 500_000_000L : 0L);

        if (e.kind == OsImageCatalog.Kind.DIRECT_ESD_MODE_A && pageSize != 4096L) {
            new AlertDialog.Builder(this)
                    .setTitle("Mode A Not Supported Here")
                    .setMessage("This phone uses " + (pageSize / 1024) + " KB memory pages. Mode A requires 4 KB pages.\n\nTo avoid wasting 6 GB of data, please use Mode B (QEMU) instead.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        if (neededBytes > 0 && freeBytes < neededBytes) {
            long shortBytes = neededBytes - freeBytes;
            String msg = "Free space: " + UiKit.formatBytes(freeBytes) + "\n"
                    + "Total needed: " + UiKit.formatBytes(neededBytes) + "\n"
                    + "Please free up at least " + UiKit.formatBytes(shortBytes) + " more before downloading so install doesn't fail.";
            new AlertDialog.Builder(this)
                    .setTitle("Not Enough Storage")
                    .setMessage(msg)
                    .setPositiveButton("Manage Downloads", (d, w) -> showStorageCleanupDialog())
                    .setNegativeButton("Close", null)
                    .show();
            return;
        }

        boolean metered = ResumableDownloader.isMetered(this);
        String msg = "From: Official server\nSize: " + (e.sizeBytes > 0 ? UiKit.formatBytes(e.sizeBytes) : "Auto")
                + "\nFree space: " + UiKit.formatBytes(freeBytes)
                + (neededBytes > 0 ? " (need ~" + UiKit.formatBytes(neededBytes) + ")" : "")
                + "\nFast multi-thread download with Pause / Resume / Stop."
                + (metered ? "\n\n⚠ Mobile data detected — Wi-Fi recommended." : "");
        new AlertDialog.Builder(this)
                .setTitle("Download " + e.title + "?")
                .setMessage(msg)
                .setPositiveButton("Download", (d, w) -> {
                    if (android.os.Build.VERSION.SDK_INT >= 33 &&
                            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 801);
                    }
                    DownloadForegroundService.startDownload(this, e);
                })
                .setNegativeButton("Cancel", null).show();
    }

    private long folderBytes(File dir) {
        if (dir == null || !dir.isDirectory()) return 0L;
        long total = 0L;
        File[] list = dir.listFiles();
        if (list == null) return 0L;
        for (File f : list) {
            if (f.isFile()) total += f.length();
            else if (f.isDirectory()) total += folderBytes(f);
        }
        return total;
    }

    private void showStorageCleanupDialog() {
        File dir = SandboxPaths.isosDir(this);
        File[] files = dir.listFiles();
        if (files == null || files.length == 0) {
            new AlertDialog.Builder(this)
                    .setTitle("Free Space Tips")
                    .setMessage("No downloaded images found in PocketPCX.\n\n"
                            + "Free space: " + UiKit.formatBytes(getFreeStorageBytes()) + "\n"
                            + "Windows 11 ARM64 needs ~6.5 GB free to extract (on top of the 6 GB ESD file).\n\n"
                            + "Clear large videos/apps/cache in Android Settings -> Storage, then tap Retry.")
                    .setPositiveButton("Open Storage Settings", (d, w) -> {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
                        } catch (Throwable ignored) { }
                    })
                    .setNegativeButton("Close", null)
                    .show();
            return;
        }
        String[] labels = new String[files.length];
        for (int i = 0; i < files.length; i++) {
            labels[i] = files[i].getName() + " (" + UiKit.formatBytes(files[i].length()) + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle("Tap a file to delete (Free Space)")
                .setItems(labels, (d, idx) -> {
                    File target = files[idx];
                    new AlertDialog.Builder(this)
                            .setTitle("Delete " + target.getName() + "?")
                            .setMessage("This frees " + UiKit.formatBytes(target.length()) + ". Installed Windows is NOT deleted.")
                            .setPositiveButton("Delete", (d2, w2) -> {
                                long freed = target.length();
                                boolean ok = target.delete();
                                File meta = new File(target.getParentFile(), target.getName() + ".meta");
                                if (meta.exists()) { freed += meta.length(); meta.delete(); }
                                Toast.makeText(this, ok ? "Deleted! Freed " + UiKit.formatBytes(freed) : "Could not delete", Toast.LENGTH_SHORT).show();
                                render();
                            })
                            .setNegativeButton("Cancel", null)
                            .show();
                })
                .setNeutralButton("Android Storage", (d, w) -> {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS));
                    } catch (Throwable ignored) { }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void installOrBoot(File file) {
        if (installActive) return;
        File setupBin = SandboxPaths.nativeBin(this, "libpntsetup.so");
        if (!setupBin.exists() || !setupBin.canExecute()) {
            Toast.makeText(this, "Setup engine missing", Toast.LENGTH_LONG).show();
            return;
        }
        lastInstallImage = file;
        installActive = true;
        installFailed = false;
        installCard.setVisibility(View.VISIBLE);
        installTitle.setText("Reading Windows image...");
        installPhase.setText("INSTALL");
        installPhase.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
        installBar.setIndeterminate(true);
        installStats.setText("Checking full Windows desktop editions...");
        installToggleBtn.setText("Installing...");
        installToggleBtn.setEnabled(false);
        installCancelBtn.setText("Cancel");

        PntSetupRunner.pickArm64Edition(this, file, edition -> {
            installTitle.setText("Installing " + edition.name + "...");
            installStats.setText("Preparing rootfs...");
            PntSetupRunner.installEdition(this, file, edition, SandboxPaths.rootfsDir(this),
                    new PntSetupRunner.InstallListener() {
                        @Override
                        public void onLog(String line) {
                            runOnUiThread(() -> installStats.setText(line));
                        }

                        @Override
                        public void onProgress(long doneBytes, long totalBytes) {
                            runOnUiThread(() -> {
                                if (totalBytes > 0) {
                                    installBar.setIndeterminate(false);
                                    int permille = (int) Math.min(1000, (doneBytes * 1000L) / totalBytes);
                                    int pct = permille / 10;
                                    installBar.setProgress(permille);
                                    installStats.setText(String.format(Locale.US,
                                            "Extracting: %s / %s (%d%%)",
                                            UiKit.formatBytes(doneBytes),
                                            UiKit.formatBytes(totalBytes), pct));
                                }
                            });
                        }

                        @Override
                        public void onDone() {
                            runOnUiThread(() -> {
                                installActive = false;
                                installFailed = false;
                                installBar.setIndeterminate(false);
                                installBar.setProgress(1000);
                                installPhase.setText("DONE");
                                installPhase.setBackground(UiKit.pill(UiKit.OK, 0, OsDownloadHubActivity.this));
                                installTitle.setText("Windows Installed!");
                                installStats.setText("Ready to boot full Windows desktop.");
                                installToggleBtn.setEnabled(true);
                                installToggleBtn.setText("Start PC");

                                com.pocketpcx.desktop.oobe.WindowsOobePrefs.markFreshInstallPending(OsDownloadHubActivity.this);
                                final Intent next = new Intent(OsDownloadHubActivity.this, com.pocketpcx.desktop.oobe.WindowsOobeActivity.class);
                                next.putExtra("fresh_install", true);
                                next.putExtra("launch_mode", "MODE_A_POCKETNT");

                                long installerSize = file.exists() ? file.length() : 0L;
                                if (installerSize > 500_000_000L) {
                                    new AlertDialog.Builder(OsDownloadHubActivity.this)
                                            .setTitle("Windows Installed!")
                                            .setMessage("Delete " + file.getName() + " (" + UiKit.formatBytes(installerSize)
                                                    + ") to free phone storage?\n\nYou don't need it anymore to run Windows.")
                                            .setPositiveButton("Free " + UiKit.formatBytes(installerSize) + " & Continue", (d, w) -> {
                                                file.delete();
                                                startActivity(next);
                                            })
                                            .setNegativeButton("Keep & Continue", (d, w) ->
                                                    startActivity(next))
                                            .show();
                                } else {
                                    startActivity(next);
                                }
                            });
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> {
                                installActive = false;
                                installFailed = true;
                                installBar.setIndeterminate(false);
                                installPhase.setText("FAILED");
                                installPhase.setBackground(UiKit.pill(UiKit.ERR, 0, OsDownloadHubActivity.this));
                                installTitle.setText("Install Failed");
                                String friendly = message;
                                if (message != null && message.toLowerCase(Locale.US).contains("not enough space")) {
                                    friendly = message + "\n\nTip: Free up storage on your phone, then tap Retry Install. Tap Free Space to delete unused downloads.";
                                }
                                installStats.setText(friendly);
                                installToggleBtn.setEnabled(true);
                                installToggleBtn.setText("Retry Install");
                                installCancelBtn.setText("Free Space");
                            });
                        }
                    });
        }, errMsg -> {
            installActive = false;
            installFailed = !"Cancelled".equals(errMsg);
            installBar.setIndeterminate(false);
            installToggleBtn.setEnabled(true);
            if ("Cancelled".equals(errMsg)) {
                installCard.setVisibility(View.GONE);
            } else {
                installPhase.setText("FAILED");
                installPhase.setBackground(UiKit.pill(UiKit.ERR, 0, this));
                installTitle.setText("Install Failed");
                installStats.setText(errMsg);
                installToggleBtn.setText("Retry Install");
                installCancelBtn.setText("Free Space");
            }
        });
    }
}
