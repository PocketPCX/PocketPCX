package com.pocketpcx.desktop.oobe;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.network.NetworkMonitor;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.VmProfile;
import com.pocketpcx.desktop.setup.OsDownloadHubActivity;
import com.pocketpcx.desktop.shell.DesktopHostActivity;
import com.pocketpcx.desktop.storage.IsoManagerActivity;

import java.io.File;
import java.util.List;

/**
 * Single-page Windows 11-inspired First-Time Setup (OOBE) for PocketPCX.
 *
 * Everything is cleanly configurable on ONE screen right at the start:
 * - Start Menu Display Username (real POCKETPCX_USERNAME env var for Mode A Start Menu)
 * - Region / Timezone (real TZ env var) & Keyboard Layout (real POCKETNT_KEYBOARD KLID)
 * - Live Network status & Wi-Fi settings shortcut
 * - Account Mode: Local Mode A vs Genuine Microsoft Account in Mode B (QEMU Windows OOBE)
 * - Real Privacy switches (zero fake password forms, zero credential storage)
 */
public class WindowsOobeActivity extends Activity {
    private boolean isFreshInstall = false;
    private boolean dark;

    private String selectedRegionCode;
    private String selectedTimezoneId;
    private String selectedKlid;
    private String selectedAccountMode;
    private String displayUsername;
    private boolean privAutoUpdate;
    private boolean privLocalLogs;
    private boolean privClipboard;

    private TextView previewNameTv;
    private TextView regionValueTv;
    private TextView keyboardValueTv;
    private TextView netBadgeTv;
    private TextView netDetailTv;
    private LinearLayout modeAPill;
    private LinearLayout modeBPill;
    private TextView modeATitleTv;
    private TextView modeBTitleTv;
    private LinearLayout accountNoteBox;
    private Button saveLaunchBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiKit.loadTheme(this);
        dark = UiKit.isDark(this);

        if (savedInstanceState != null) {
            selectedRegionCode = savedInstanceState.getString("region", WindowsOobePrefs.getRegionCode(this));
            selectedTimezoneId = savedInstanceState.getString("tz", WindowsOobePrefs.getTimezoneId(this));
            selectedKlid = savedInstanceState.getString("klid", WindowsOobePrefs.getKeyboardKlid(this));
            selectedAccountMode = savedInstanceState.getString("acctMode", WindowsOobePrefs.getAccountMode(this));
            displayUsername = savedInstanceState.getString("pcLabel", WindowsOobePrefs.getPcLabel(this));
            privAutoUpdate = savedInstanceState.getBoolean("pUpd", WindowsOobePrefs.isAutoUpdateEnabled(this));
            privLocalLogs = savedInstanceState.getBoolean("pLog", WindowsOobePrefs.isLocalLogsEnabled(this));
            privClipboard = savedInstanceState.getBoolean("pClip", WindowsOobePrefs.isClipboardHistoryEnabled(this));
        } else {
            selectedRegionCode = WindowsOobePrefs.getRegionCode(this);
            selectedTimezoneId = WindowsOobePrefs.getTimezoneId(this);
            selectedKlid = WindowsOobePrefs.getKeyboardKlid(this);
            selectedAccountMode = WindowsOobePrefs.getAccountMode(this);
            displayUsername = WindowsOobePrefs.getPcLabel(this);
            privAutoUpdate = WindowsOobePrefs.isAutoUpdateEnabled(this);
            privLocalLogs = WindowsOobePrefs.isLocalLogsEnabled(this);
            privClipboard = WindowsOobePrefs.isClipboardHistoryEnabled(this);
        }

        isFreshInstall = getIntent().getBooleanExtra("fresh_install", !WindowsOobePrefs.isCompleted(this));
        String modeExtra = getIntent().getStringExtra("launch_mode");
        if (modeExtra != null && "MODE_B_QEMU".equals(modeExtra)) {
            selectedAccountMode = WindowsOobePrefs.ACCOUNT_MODE_MS_B;
        }

        buildSinglePage();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshNetworkStatus();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("region", selectedRegionCode);
        out.putString("tz", selectedTimezoneId);
        out.putString("klid", selectedKlid);
        out.putString("acctMode", selectedAccountMode);
        out.putString("pcLabel", displayUsername);
        out.putBoolean("pUpd", privAutoUpdate);
        out.putBoolean("pLog", privLocalLogs);
        out.putBoolean("pClip", privClipboard);
    }

    @SuppressWarnings("deprecation")
    private void buildSinglePage() {
        int topBg = dark ? Color.parseColor("#0A1529") : Color.parseColor("#E8F2FF");
        int midBg = dark ? Color.parseColor("#07101F") : Color.parseColor("#F4F8FF");
        int botBg = dark ? Color.parseColor("#050912") : Color.parseColor("#EEF4FC");

        getWindow().setStatusBarColor(topBg);
        getWindow().setNavigationBarColor(botBg);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topBg, midBg, botBg}));

        // Minimal top header bar
        LinearLayout topBar = UiKit.row(this);
        topBar.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10), UiKit.dp(this, 16), UiKit.dp(this, 6));
        topBar.addView(UiKit.text(this, "Windows 11 Setup", 13,
                dark ? Color.parseColor("#93C5FD") : Color.parseColor("#0055B3"), true));
        TextView badge = UiKit.badge(this, isFreshInstall ? "QUICK SETUP" : "PROFILE",
                isFreshInstall ? UiKit.ACCENT : UiKit.SURFACE_ALT);
        if (!isFreshInstall) badge.setTextColor(UiKit.TEXT);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.leftMargin = UiKit.dp(this, 8);
        topBar.addView(badge, bLp);
        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));

        Button themeBtn = UiKit.chipButton(this, dark ? "☀ Light" : "☾ Dark", UiKit.SURFACE_ALT, UiKit.TEXT);
        themeBtn.setOnClickListener(v -> {
            UiKit.setDark(this, !dark);
            recreate();
        });
        topBar.addView(themeBtn);

        Button skipBtn = UiKit.chipButton(this, "Skip", Color.TRANSPARENT, UiKit.MUTED);
        skipBtn.setOnClickListener(v -> {
            if (!WindowsOobePrefs.isCompleted(this)) WindowsOobePrefs.markDeferred(this);
            finish();
        });
        topBar.addView(skipBtn);
        root.addView(topBar);

        // Single scrollable page
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout centerWrap = new LinearLayout(this);
        centerWrap.setOrientation(LinearLayout.VERTICAL);
        centerWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        centerWrap.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 4), UiKit.dp(this, 16), UiKit.dp(this, 18));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                land ? UiKit.dp(this, 700) : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        centerWrap.addView(col, colLp);

        // 1. Compact Welcome Hero
        LinearLayout heroRow = UiKit.row(this);
        heroRow.setPadding(UiKit.dp(this, 2), UiKit.dp(this, 4), UiKit.dp(this, 2), UiKit.dp(this, 12));
        PrismEmblemView emblem = new PrismEmblemView(this, dark);
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(UiKit.dp(this, 46), UiKit.dp(this, 46));
        eLp.rightMargin = UiKit.dp(this, 12);
        heroRow.addView(emblem, eLp);
        LinearLayout hTxt = new LinearLayout(this);
        hTxt.setOrientation(LinearLayout.VERTICAL);
        TextView title = UiKit.text(this, "Let's set up your PC", 22, UiKit.TEXT, true);
        title.setLetterSpacing(-0.02f);
        hTxt.addView(title);
        hTxt.addView(UiKit.text(this, "All settings on one page • Start instantly", 12, UiKit.MUTED, false));
        heroRow.addView(hTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(heroRow);

        // 2. Profile Username Card (Live Start Menu Preview!)
        LinearLayout nameCard = fluentCard();
        LinearLayout nHead = UiKit.row(this);
        nHead.addView(UiKit.text(this, "Your Profile Name (Start Menu)", 13, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        nHead.addView(UiKit.badge(this, "LIVE USERNAME", UiKit.OK));
        nameCard.addView(nHead);

        EditText nameInput = new EditText(this);
        nameInput.setSingleLine(true);
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        nameInput.setHint("Enter your name (e.g. DevLabsX)");
        nameInput.setText(displayUsername);
        nameInput.setTextColor(UiKit.TEXT);
        nameInput.setHintTextColor(UiKit.MUTED);
        nameInput.setBackground(UiKit.roundRect(UiKit.SURFACE_ALT, UiKit.ACCENT, 12, this));
        nameInput.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 11), UiKit.dp(this, 14), UiKit.dp(this, 11));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        inLp.topMargin = UiKit.dp(this, 8);
        nameCard.addView(nameInput, inLp);

        // Live Windows 11 Start Menu footer preview
        LinearLayout previewBar = UiKit.row(this);
        previewBar.setBackground(UiKit.roundRect(
                dark ? Color.parseColor("#1B2028") : Color.parseColor("#EAF0F8"),
                dark ? Color.parseColor("#323B48") : Color.parseColor("#CBD5E1"),
                10, this));
        previewBar.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 8), UiKit.dp(this, 12), UiKit.dp(this, 8));
        LinearLayout.LayoutParams pvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pvLp.topMargin = UiKit.dp(this, 8);
        TextView avatar = UiKit.text(this, "👤", 13, Color.WHITE, false);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
        previewBar.addView(avatar, new LinearLayout.LayoutParams(UiKit.dp(this, 24), UiKit.dp(this, 24)));
        previewNameTv = UiKit.text(this, "  " + WindowsOobePrefs.sanitizeLabel(displayUsername), 12, UiKit.TEXT, true);
        previewBar.addView(previewNameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        previewBar.addView(UiKit.text(this, "Start Menu Preview  ⏻", 11, UiKit.MUTED, false));
        nameCard.addView(previewBar, pvLp);

        TextView pathNote = UiKit.text(this,
                "Shown in the Windows 11 Start Menu (USERNAME). Home folder stays C:\\Users\\user so apps never break.",
                10, UiKit.MUTED, false);
        pathNote.setPadding(0, UiKit.dp(this, 6), 0, 0);
        nameCard.addView(pathNote);

        nameInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                displayUsername = s.toString();
                previewNameTv.setText("  " + WindowsOobePrefs.sanitizeLabel(displayUsername));
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        col.addView(nameCard);

        // 3. Compact 2-column Region & Keyboard pickers
        LinearLayout rkRow = UiKit.row(this);
        LinearLayout regTile = pickerTile("Region & Timezone",
                WindowsOobePrefs.findRegion(selectedRegionCode).country, true);
        regionValueTv = (TextView) regTile.getTag();
        regTile.setOnClickListener(v -> showRegionPicker());
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rLp.rightMargin = UiKit.dp(this, 5);
        rLp.bottomMargin = UiKit.dp(this, 10);
        rkRow.addView(regTile, rLp);

        LinearLayout kbTile = pickerTile("Keyboard Layout",
                WindowsOobePrefs.findKeyboard(selectedKlid).label, false);
        keyboardValueTv = (TextView) kbTile.getTag();
        kbTile.setOnClickListener(v -> showKeyboardPicker());
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        kLp.leftMargin = UiKit.dp(this, 5);
        kLp.bottomMargin = UiKit.dp(this, 10);
        rkRow.addView(kbTile, kLp);
        col.addView(rkRow);

        // 4. Compact Account Mode Selector (Zero Fake Password Screens!)
        LinearLayout acctCard = fluentCard();
        acctCard.addView(UiKit.text(this, "Account Mode", 13, UiKit.TEXT, true));
        LinearLayout pillRow = UiKit.row(this);
        pillRow.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 8));

        modeAPill = modePill("Local Profile (Mode A)", "Fast Native", true);
        modeATitleTv = (TextView) modeAPill.getTag();
        modeAPill.setOnClickListener(v -> {
            selectedAccountMode = WindowsOobePrefs.ACCOUNT_MODE_LOCAL_A;
            refreshAccountUi();
        });
        LinearLayout.LayoutParams maLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        maLp.rightMargin = UiKit.dp(this, 5);
        pillRow.addView(modeAPill, maLp);

        modeBPill = modePill("Microsoft Account", "Mode B • QEMU", false);
        modeBTitleTv = (TextView) modeBPill.getTag();
        modeBPill.setOnClickListener(v -> {
            selectedAccountMode = WindowsOobePrefs.ACCOUNT_MODE_MS_B;
            refreshAccountUi();
        });
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mbLp.leftMargin = UiKit.dp(this, 5);
        pillRow.addView(modeBPill, mbLp);
        acctCard.addView(pillRow);

        accountNoteBox = new LinearLayout(this);
        accountNoteBox.setOrientation(LinearLayout.VERTICAL);
        acctCard.addView(accountNoteBox);
        col.addView(acctCard);

        // 5. Compact Live Network Card
        LinearLayout netCard = fluentCard();
        LinearLayout netRow = UiKit.row(this);
        netBadgeTv = UiKit.badge(this, "CHECK", UiKit.SURFACE_ALT);
        netRow.addView(netBadgeTv);
        netDetailTv = UiKit.text(this, "  Checking network...", 12, UiKit.TEXT, true);
        netRow.addView(netDetailTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button wifiBtn = UiKit.chipButton(this, "Wi-Fi", UiKit.SURFACE_ALT, UiKit.ACCENT_ALT);
        wifiBtn.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS)); }
            catch (Throwable t) { Toast.makeText(this, "Open Android Wi-Fi Settings", Toast.LENGTH_SHORT).show(); }
        });
        netRow.addView(wifiBtn);
        Button refBtn = UiKit.chipButton(this, "↻", UiKit.SURFACE_ALT, UiKit.TEXT);
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 30));
        rfLp.leftMargin = UiKit.dp(this, 4);
        refBtn.setOnClickListener(v -> refreshNetworkStatus());
        netRow.addView(refBtn, rfLp);
        netCard.addView(netRow);
        col.addView(netCard);

        // 6. Compact Privacy Switches
        LinearLayout privCard = fluentCard();
        LinearLayout pHead = UiKit.row(this);
        pHead.addView(UiKit.text(this, "Privacy & Security", 13, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pHead.addView(UiKit.badge(this, "NO TELEMETRY", UiKit.OK));
        privCard.addView(pHead);
        privCard.addView(compactSwitch("Auto-check GitHub updates", privAutoUpdate, v -> privAutoUpdate = v));
        privCard.addView(compactSwitch("Keep local engine logs on device", privLocalLogs, v -> privLocalLogs = v));
        privCard.addView(compactSwitch("Local clipboard history (last 10)", privClipboard, v -> privClipboard = v));
        TextView lockNote = UiKit.text(this, "Passwords & MFA codes are never logged, stored, or intercepted by PocketPCX.",
                10, UiKit.MUTED, false);
        lockNote.setPadding(0, UiKit.dp(this, 4), 0, 0);
        privCard.addView(lockNote);
        col.addView(privCard);

        scroll.addView(centerWrap);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Subtle entrance animation
        col.setAlpha(0f);
        col.setTranslationY(UiKit.dp(this, 14));
        col.animate().alpha(1f).translationY(0f).setDuration(260)
                .setInterpolator(new DecelerateInterpolator()).start();

        // Bottom single CTA bar
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 10), UiKit.dp(this, 16), UiKit.dp(this, 14));
        footer.setBackgroundColor(dark ? Color.parseColor("#CC060B16") : Color.parseColor("#E6FFFFFF"));

        saveLaunchBtn = UiKit.primaryButton(this, "");
        saveLaunchBtn.setBackground(UiKit.pill(UiKit.OK, 0, this));
        saveLaunchBtn.setTextColor(Color.parseColor("#06090F"));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 48));
        btnLp.topMargin = 0;
        saveLaunchBtn.setLayoutParams(btnLp);
        saveLaunchBtn.setOnClickListener(v -> completeAndLaunch());
        footer.addView(saveLaunchBtn);
        root.addView(footer);

        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int iTop, iBot, iL, iR;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                iTop = sys.top; iBot = sys.bottom; iL = sys.left; iR = sys.right;
            } else {
                iTop = insets.getSystemWindowInsetTop();
                iBot = insets.getSystemWindowInsetBottom();
                iL = insets.getSystemWindowInsetLeft();
                iR = insets.getSystemWindowInsetRight();
            }
            topBar.setPadding(UiKit.dp(this, 16) + iL, UiKit.dp(this, 10) + iTop, UiKit.dp(this, 16) + iR, UiKit.dp(this, 6));
            footer.setPadding(UiKit.dp(this, 16) + iL, UiKit.dp(this, 10), UiKit.dp(this, 16) + iR, UiKit.dp(this, 12) + iBot);
            return insets;
        });

        setContentView(root);
        root.requestApplyInsets();
        refreshNetworkStatus();
        refreshAccountUi();
    }

    private void showRegionPicker() {
        String[] labels = new String[WindowsOobePrefs.REGIONS.length];
        for (int i = 0; i < labels.length; i++) {
            WindowsOobePrefs.RegionOption r = WindowsOobePrefs.REGIONS[i];
            labels[i] = r.country + "  (" + r.timezoneId + ")";
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Region & Timezone")
                .setItems(labels, (d, which) -> {
                    WindowsOobePrefs.RegionOption r = WindowsOobePrefs.REGIONS[which];
                    selectedRegionCode = r.code;
                    selectedTimezoneId = r.timezoneId;
                    regionValueTv.setText(r.country);
                }).show();
    }

    private void showKeyboardPicker() {
        String[] labels = new String[WindowsOobePrefs.KEYBOARDS.length];
        for (int i = 0; i < labels.length; i++) {
            WindowsOobePrefs.KeyboardOption k = WindowsOobePrefs.KEYBOARDS[i];
            labels[i] = k.label + "  •  " + k.detail;
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Keyboard Layout")
                .setItems(labels, (d, which) -> {
                    WindowsOobePrefs.KeyboardOption k = WindowsOobePrefs.KEYBOARDS[which];
                    selectedKlid = k.klid;
                    keyboardValueTv.setText(k.label);
                }).show();
    }

    private void refreshNetworkStatus() {
        if (netBadgeTv == null || netDetailTv == null) return;
        NetworkMonitor.Status ns = NetworkMonitor.inspect(this);
        netBadgeTv.setText(ns.connected ? (ns.validatedInternet ? "ONLINE" : "LIMITED") : "OFFLINE");
        netBadgeTv.setBackground(UiKit.pill(
                ns.connected ? (ns.validatedInternet ? UiKit.OK : UiKit.WARN) : UiKit.ERR, 0, this));
        netBadgeTv.setTextColor(Color.parseColor("#06090F"));
        netDetailTv.setText("  " + ns.transport + (ns.metered ? " (Metered)" : ""));
    }

    private void refreshAccountUi() {
        boolean isMsB = WindowsOobePrefs.ACCOUNT_MODE_MS_B.equals(selectedAccountMode);
        stylePill(modeAPill, modeATitleTv, !isMsB);
        stylePill(modeBPill, modeBTitleTv, isMsB);

        accountNoteBox.removeAllViews();
        if (isMsB) {
            accountNoteBox.addView(UiKit.text(this,
                    "Sign in with your real Microsoft Account (email, Authenticator, MFA) directly inside Windows 11 Setup in Mode B (QEMU). PocketPCX never collects passwords.\nNote: QEMU has no emulated TPM 2.0 / Secure Boot keys and runs slower than Mode A.",
                    11, UiKit.MUTED, false));
            Button msWeb = UiKit.secondaryButton(this, "↗  Open account.microsoft.com");
            msWeb.setOnClickListener(v -> {
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://account.microsoft.com/"))); }
                catch (Throwable t) { Toast.makeText(this, "https://account.microsoft.com/", Toast.LENGTH_LONG).show(); }
            });
            accountNoteBox.addView(msWeb);
            saveLaunchBtn.setText(hasModeBMedia() ? "▶  Save & Boot Windows Setup (Mode B)" : "Save & Attach Windows ISO  →");
        } else {
            accountNoteBox.addView(UiKit.text(this,
                    "Mode A shows your custom profile name in the Start Menu and runs fast native Windows apps. Microsoft Account cloud login is only available inside Mode B (QEMU).",
                    11, UiKit.MUTED, false));
            saveLaunchBtn.setText(hasModeARootfs() ? "▶  Save & Start Windows Desktop" : "Save & Get Windows 11 Image  →");
        }
    }

    private void stylePill(LinearLayout pill, TextView titleTv, boolean active) {
        int fill = active
                ? (dark ? Color.parseColor("#132D54") : Color.parseColor("#E3F0FF"))
                : UiKit.SURFACE_ALT;
        int stroke = active ? UiKit.ACCENT : UiKit.BORDER;
        pill.setBackground(UiKit.roundRect(fill, stroke, 12, this));
        titleTv.setTextColor(active ? (dark ? Color.WHITE : Color.parseColor("#004A99")) : UiKit.TEXT);
    }

    private void completeAndLaunch() {
        WindowsOobePrefs.saveAndComplete(
                this,
                selectedRegionCode,
                selectedTimezoneId,
                selectedKlid,
                selectedAccountMode,
                displayUsername,
                privAutoUpdate,
                privLocalLogs,
                privClipboard
        );

        boolean isMsB = WindowsOobePrefs.ACCOUNT_MODE_MS_B.equals(selectedAccountMode);
        if (isMsB) {
            if (hasModeBMedia()) launchProfile("MODE_B_QEMU");
            else startActivity(new Intent(this, IsoManagerActivity.class));
        } else {
            if (hasModeARootfs()) launchProfile("MODE_A_POCKETNT");
            else startActivity(new Intent(this, OsDownloadHubActivity.class));
        }
        finish();
    }

    private void launchProfile(String engineMode) {
        Intent i = new Intent(this, DesktopHostActivity.class);
        List<VmProfile> all = VmProfile.loadAll(this);
        for (VmProfile p : all) {
            if (engineMode.equals(p.engineMode)) {
                i.putExtra("profile_id", p.id);
                break;
            }
        }
        startActivity(i);
    }

    private boolean hasModeARootfs() {
        return new File(SandboxPaths.rootfsDir(this), "Windows/System32/ntdll.dll").isFile();
    }

    private boolean hasModeBMedia() {
        for (VmProfile p : VmProfile.loadAll(this)) {
            if ("MODE_B_QEMU".equals(p.engineMode)) {
                boolean hasIso = p.isoPath != null && !p.isoPath.isEmpty() && new File(p.isoPath).isFile();
                boolean hasDisk = p.diskPath != null && !p.diskPath.isEmpty() && new File(p.diskPath).isFile();
                return hasIso || hasDisk;
            }
        }
        return false;
    }

    private LinearLayout fluentCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(UiKit.roundRect(
                dark ? Color.parseColor("#CC111A2B") : Color.parseColor("#EBFFFFFF"),
                dark ? Color.parseColor("#2A3B5C") : Color.parseColor("#CFE0F5"),
                16, this));
        c.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 12), UiKit.dp(this, 14), UiKit.dp(this, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiKit.dp(this, 10);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout pickerTile(String label, String value, boolean isLeft) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(UiKit.roundRect(
                dark ? Color.parseColor("#CC111A2B") : Color.parseColor("#EBFFFFFF"),
                dark ? Color.parseColor("#2A3B5C") : Color.parseColor("#CFE0F5"),
                14, this));
        c.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        c.addView(UiKit.text(this, label, 10, UiKit.MUTED, false));
        TextView val = UiKit.text(this, value + "  ▾", 13, UiKit.TEXT, true);
        val.setSingleLine(true);
        val.setPadding(0, UiKit.dp(this, 3), 0, 0);
        c.addView(val);
        c.setTag(val);
        return c;
    }

    private LinearLayout modePill(String title, String sub, boolean active) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
        TextView t = UiKit.text(this, title, 12, UiKit.TEXT, true);
        t.setSingleLine(true);
        c.addView(t);
        c.addView(UiKit.text(this, sub, 10, UiKit.MUTED, false));
        c.setTag(t);
        return c;
    }

    private LinearLayout compactSwitch(String label, boolean initial,
                                       java.util.function.Consumer<Boolean> onChange) {
        LinearLayout r = UiKit.row(this);
        r.setPadding(0, UiKit.dp(this, 5), 0, UiKit.dp(this, 3));
        r.addView(UiKit.text(this, label, 12, UiKit.TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((btn, checked) -> onChange.accept(checked));
        r.addView(sw);
        r.setOnClickListener(v -> sw.toggle());
        return r;
    }

    private static final class PrismEmblemView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean dark;

        PrismEmblemView(Context ctx, boolean dark) {
            super(ctx);
            this.dark = dark;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float size = Math.min(w, h) * 0.88f;
            float gap = size * 0.10f;
            float pane = (size - gap) / 2f;
            float r = pane * 0.24f;
            float x0 = (w - size) / 2f;
            float y0 = (h - size) / 2f;
            drawPane(c, new RectF(x0, y0, x0 + pane, y0 + pane), r, Color.parseColor("#64D2FF"), Color.parseColor("#0A84FF"));
            drawPane(c, new RectF(x0 + pane + gap, y0, x0 + size, y0 + pane), r, Color.parseColor("#38BDF8"), Color.parseColor("#0055B3"));
            drawPane(c, new RectF(x0, y0 + pane + gap, x0 + pane, y0 + size), r, Color.parseColor("#38BDF8"), Color.parseColor("#2563EB"));
            drawPane(c, new RectF(x0 + pane + gap, y0 + pane + gap, x0 + size, y0 + size), r, Color.parseColor("#0A84FF"), Color.parseColor("#5E5CE6"));
        }

        private void drawPane(Canvas c, RectF rf, float radius, int sCol, int eCol) {
            p.setShader(new LinearGradient(rf.left, rf.top, rf.right, rf.bottom, sCol, eCol, Shader.TileMode.CLAMP));
            c.drawRoundRect(rf, radius, radius, p);
            p.setShader(null);
        }
    }
}
