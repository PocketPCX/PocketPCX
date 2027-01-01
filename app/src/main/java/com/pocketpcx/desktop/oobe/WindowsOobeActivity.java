package com.pocketpcx.desktop.oobe;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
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
 * Polished Windows 11-inspired First-Time Setup (OOBE) experience for PocketPCX.
 *
 * Strictly zero fake authentication:
 * - Never renders a fake Microsoft password screen or collects/stores Microsoft credentials.
 * - Region (TZ), Keyboard (POCKETNT_KEYBOARD KLID), and Privacy toggles are all real & applied.
 * - Microsoft Account sign-in routes users to genuine Windows OOBE inside Mode B (QEMU).
 * - Local profile mode honestly explains Mode A's user-mode NT profile (C:/Users/user).
 */
public class WindowsOobeActivity extends Activity {
    private static final int TOTAL_STEPS = 7; // 0..6
    private static final String[] STEP_NAMES = {
            "Welcome", "Region", "Keyboard", "Network", "Account", "Privacy", "Ready"
    };

    private int step = 0;
    private boolean isFreshInstall = false;
    private String requestedLaunchMode = "";

    // Real user selections (zero credentials!)
    private String selectedRegionCode;
    private String selectedTimezoneId;
    private String selectedKlid;
    private String selectedAccountMode;
    private String pcLabel;
    private boolean privAutoUpdate;
    private boolean privLocalLogs;
    private boolean privClipboard;

    private FrameLayout contentSlot;
    private LinearLayout dotsRow;
    private Button backBtn;
    private Button nextBtn;
    private TextView stepCaption;
    private boolean dark;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiKit.loadTheme(this);
        dark = UiKit.isDark(this);

        if (savedInstanceState != null) {
            step = savedInstanceState.getInt("step", 0);
            selectedRegionCode = savedInstanceState.getString("region", WindowsOobePrefs.getRegionCode(this));
            selectedTimezoneId = savedInstanceState.getString("tz", WindowsOobePrefs.getTimezoneId(this));
            selectedKlid = savedInstanceState.getString("klid", WindowsOobePrefs.getKeyboardKlid(this));
            selectedAccountMode = savedInstanceState.getString("acctMode", WindowsOobePrefs.getAccountMode(this));
            pcLabel = savedInstanceState.getString("pcLabel", WindowsOobePrefs.getPcLabel(this));
            privAutoUpdate = savedInstanceState.getBoolean("pUpd", WindowsOobePrefs.isAutoUpdateEnabled(this));
            privLocalLogs = savedInstanceState.getBoolean("pLog", WindowsOobePrefs.isLocalLogsEnabled(this));
            privClipboard = savedInstanceState.getBoolean("pClip", WindowsOobePrefs.isClipboardHistoryEnabled(this));
        } else {
            selectedRegionCode = WindowsOobePrefs.getRegionCode(this);
            selectedTimezoneId = WindowsOobePrefs.getTimezoneId(this);
            selectedKlid = WindowsOobePrefs.getKeyboardKlid(this);
            selectedAccountMode = WindowsOobePrefs.getAccountMode(this);
            pcLabel = WindowsOobePrefs.getPcLabel(this);
            privAutoUpdate = WindowsOobePrefs.isAutoUpdateEnabled(this);
            privLocalLogs = WindowsOobePrefs.isLocalLogsEnabled(this);
            privClipboard = WindowsOobePrefs.isClipboardHistoryEnabled(this);
        }

        isFreshInstall = getIntent().getBooleanExtra("fresh_install", !WindowsOobePrefs.isCompleted(this));
        String modeExtra = getIntent().getStringExtra("launch_mode");
        if (modeExtra != null && !modeExtra.isEmpty()) {
            requestedLaunchMode = modeExtra;
            if ("MODE_B_QEMU".equals(modeExtra)) selectedAccountMode = WindowsOobePrefs.ACCOUNT_MODE_MS_B;
        }

        buildShell();
        renderStep(0);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("step", step);
        out.putString("region", selectedRegionCode);
        out.putString("tz", selectedTimezoneId);
        out.putString("klid", selectedKlid);
        out.putString("acctMode", selectedAccountMode);
        out.putString("pcLabel", pcLabel);
        out.putBoolean("pUpd", privAutoUpdate);
        out.putBoolean("pLog", privLocalLogs);
        out.putBoolean("pClip", privClipboard);
    }

    @SuppressWarnings("deprecation")
    private void buildShell() {
        int topBg = dark ? Color.parseColor("#0A1529") : Color.parseColor("#E8F2FF");
        int midBg = dark ? Color.parseColor("#07101F") : Color.parseColor("#F4F8FF");
        int botBg = dark ? Color.parseColor("#050912") : Color.parseColor("#EEF4FC");

        getWindow().setStatusBarColor(topBg);
        getWindow().setNavigationBarColor(botBg);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topBg, midBg, botBg}));

        // Minimal Fluent top bar
        LinearLayout topBar = UiKit.row(this);
        topBar.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 12), UiKit.dp(this, 16), UiKit.dp(this, 8));

        TextView brand = UiKit.text(this, "PocketPCX Setup", 13, dark ? Color.parseColor("#93C5FD") : Color.parseColor("#0055B3"), true);
        brand.setLetterSpacing(0.02f);
        topBar.addView(brand);

        TextView statusBadge = UiKit.badge(this,
                isFreshInstall ? "FRESH SETUP" : "RECONFIGURE",
                isFreshInstall ? UiKit.ACCENT : UiKit.SURFACE_ALT);
        if (!isFreshInstall) statusBadge.setTextColor(UiKit.TEXT);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sLp.leftMargin = UiKit.dp(this, 8);
        topBar.addView(statusBadge, sLp);

        View spacer = new View(this);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        Button themeBtn = UiKit.chipButton(this, dark ? "☀ Light" : "☾ Dark", UiKit.SURFACE_ALT, UiKit.TEXT);
        themeBtn.setOnClickListener(v -> {
            UiKit.setDark(this, !dark);
            recreate();
        });
        topBar.addView(themeBtn);

        Button skipBtn = UiKit.chipButton(this, "Skip", Color.TRANSPARENT, UiKit.MUTED);
        LinearLayout.LayoutParams skLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        skLp.leftMargin = UiKit.dp(this, 4);
        skipBtn.setOnClickListener(v -> {
            if (!WindowsOobePrefs.isCompleted(this)) {
                WindowsOobePrefs.markDeferred(this);
            }
            finish();
        });
        topBar.addView(skipBtn, skLp);
        root.addView(topBar);

        // Progress dots + step caption
        LinearLayout progressWrap = new LinearLayout(this);
        progressWrap.setOrientation(LinearLayout.VERTICAL);
        progressWrap.setGravity(Gravity.CENTER_HORIZONTAL);
        progressWrap.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 2), UiKit.dp(this, 16), UiKit.dp(this, 6));

        dotsRow = UiKit.row(this);
        dotsRow.setGravity(Gravity.CENTER);
        progressWrap.addView(dotsRow);

        stepCaption = UiKit.text(this, "", 11, UiKit.MUTED, false);
        stepCaption.setPadding(0, UiKit.dp(this, 4), 0, 0);
        progressWrap.addView(stepCaption);
        root.addView(progressWrap);

        // Animated main card slot
        contentSlot = new FrameLayout(this);
        root.addView(contentSlot, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom Windows 11-style navigation bar
        LinearLayout nav = UiKit.row(this);
        nav.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 10), UiKit.dp(this, 18), UiKit.dp(this, 16));
        nav.setBackgroundColor(dark ? Color.parseColor("#B3060B16") : Color.parseColor("#D9FFFFFF"));

        backBtn = UiKit.secondaryButton(this, "←  Back");
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 46), 1f);
        bLp.rightMargin = UiKit.dp(this, 8);
        bLp.topMargin = 0;
        backBtn.setLayoutParams(bLp);
        backBtn.setOnClickListener(v -> {
            if (step > 0) {
                step--;
                renderStep(-1);
            }
        });
        nav.addView(backBtn);

        nextBtn = UiKit.primaryButton(this, "Continue  →");
        LinearLayout.LayoutParams nLp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 46), 1.4f);
        nLp.leftMargin = UiKit.dp(this, 8);
        nLp.topMargin = 0;
        nextBtn.setLayoutParams(nLp);
        nextBtn.setOnClickListener(v -> {
            if (step < TOTAL_STEPS - 1) {
                step++;
                renderStep(1);
            } else {
                completeAndLaunch();
            }
        });
        nav.addView(nextBtn);
        root.addView(nav);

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
            nav.setPadding(UiKit.dp(this, 18) + iL, UiKit.dp(this, 10), UiKit.dp(this, 18) + iR, UiKit.dp(this, 14) + iBot);
            return insets;
        });

        setContentView(root);
        root.requestApplyInsets();
    }

    private void updateDots() {
        dotsRow.removeAllViews();
        for (int i = 0; i < TOTAL_STEPS; i++) {
            View dot = new View(this);
            boolean active = i == step;
            boolean done = i < step;
            int w = UiKit.dp(this, active ? 22 : 7);
            int h = UiKit.dp(this, 7);
            int color = active ? UiKit.ACCENT : (done ? UiKit.OK : (dark ? Color.parseColor("#2A3A57") : Color.parseColor("#C7D6EA")));
            dot.setBackground(UiKit.pill(color, 0, this));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            lp.leftMargin = UiKit.dp(this, 3);
            lp.rightMargin = UiKit.dp(this, 3);
            dotsRow.addView(dot, lp);
        }
        stepCaption.setText("Step " + (step + 1) + " of " + TOTAL_STEPS + "  •  " + STEP_NAMES[step]);
        backBtn.setVisibility(step == 0 ? View.INVISIBLE : View.VISIBLE);

        if (step == 0) {
            nextBtn.setText("Get started  →");
            nextBtn.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
            nextBtn.setTextColor(Color.WHITE);
        } else if (step == TOTAL_STEPS - 1) {
            nextBtn.setText(computeFinishLabel());
            nextBtn.setBackground(UiKit.pill(UiKit.OK, 0, this));
            nextBtn.setTextColor(Color.parseColor("#06090F"));
        } else {
            nextBtn.setText("Next  →");
            nextBtn.setBackground(UiKit.pill(UiKit.ACCENT, 0, this));
            nextBtn.setTextColor(Color.WHITE);
        }
    }

    private boolean isLandscape() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private void renderStep(int direction) {
        updateDots();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);

        int padH = UiKit.dp(this, isLandscape() ? 28 : 18);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setPadding(padH, UiKit.dp(this, 8), padH, UiKit.dp(this, 20));
        inner.setGravity(Gravity.CENTER_HORIZONTAL);

        LinearLayout page;
        switch (step) {
            case 0: page = buildWelcomeStep(); break;
            case 1: page = buildRegionStep(); break;
            case 2: page = buildKeyboardStep(); break;
            case 3: page = buildNetworkStep(); break;
            case 4: page = buildAccountStep(); break;
            case 5: page = buildPrivacyStep(); break;
            default: page = buildReadyStep(); break;
        }

        // Wrap in max-width container so tablets & landscape look balanced like real Windows 11 OOBE
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(
                isLandscape() ? UiKit.dp(this, 760) : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        inner.addView(page, pLp);
        scroll.addView(inner);

        contentSlot.removeAllViews();
        contentSlot.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (direction != 0) {
            float offset = UiKit.dp(this, 36) * direction;
            scroll.setTranslationX(offset);
            scroll.setAlpha(0f);
            scroll.animate()
                    .translationX(0f)
                    .alpha(1f)
                    .setDuration(240)
                    .setInterpolator(new DecelerateInterpolator(1.6f))
                    .start();
        }
    }

    // ---- Step 0: Welcome -----------------------------------------------------------------------

    private LinearLayout buildWelcomeStep() {
        boolean land = isLandscape();
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(land ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        wrap.setGravity(Gravity.CENTER);
        wrap.setPadding(0, UiKit.dp(this, land ? 18 : 26), 0, UiKit.dp(this, 10));

        // Glowing 4-pane original PocketPCX prism emblem
        PrismEmblemView emblem = new PrismEmblemView(this, dark);
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(
                UiKit.dp(this, land ? 160 : 124), UiKit.dp(this, land ? 160 : 124));
        if (land) eLp.rightMargin = UiKit.dp(this, 32);
        else eLp.bottomMargin = UiKit.dp(this, 22);
        wrap.addView(emblem, eLp);
        emblem.setScaleX(0.86f);
        emblem.setScaleY(0.86f);
        emblem.setAlpha(0.2f);
        emblem.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(420)
                .setInterpolator(new DecelerateInterpolator()).start();

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(land ? Gravity.START : Gravity.CENTER_HORIZONTAL);

        TextView title = UiKit.text(this, "Let's set up your PC", land ? 30 : 28, UiKit.TEXT, true);
        title.setLetterSpacing(-0.025f);
        title.setGravity(land ? Gravity.START : Gravity.CENTER);
        copy.addView(title);

        TextView sub = UiKit.text(this,
                "Configure region, keyboard, network, privacy, and choose how your Windows account is set up — with zero password interception.",
                13, UiKit.MUTED, false);
        sub.setGravity(land ? Gravity.START : Gravity.CENTER);
        sub.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 18));
        copy.addView(sub);

        boolean hasRootfs = hasModeARootfs();
        boolean hasQemu = SandboxPaths.hasQemuBinary(this, "x86_64") || SandboxPaths.hasQemuBinary(this, "aarch64");
        LinearLayout badges = UiKit.row(this);
        badges.setGravity(land ? Gravity.START : Gravity.CENTER);
        badges.addView(UiKit.badge(this, hasRootfs ? "MODE A READY" : "MODE A SETUP", hasRootfs ? UiKit.OK : UiKit.WARN));
        LinearLayout.LayoutParams g = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        g.leftMargin = UiKit.dp(this, 8);
        badges.addView(UiKit.badge(this, hasQemu ? "MODE B QEMU READY" : "NO QEMU", hasQemu ? UiKit.ACCENT : UiKit.ERR), g);
        copy.addView(badges);

        LinearLayout securityCard = fluentCard();
        LinearLayout.LayoutParams scLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        scLp.topMargin = UiKit.dp(this, 20);
        securityCard.setLayoutParams(scLp);
        securityCard.addView(UiKit.text(this, "Genuine & Privacy-First Setup", 13, UiKit.TEXT, true));
        securityCard.addView(UiKit.text(this,
                "• Microsoft Account sign-in happens ONLY inside real Windows 11 OOBE (Mode B QEMU).\n"
                        + "• PocketPCX never asks for, stores, or logs Microsoft passwords or MFA codes.\n"
                        + "• Existing Windows user profiles and files are preserved across updates.",
                11, UiKit.MUTED, false));
        copy.addView(securityCard);

        wrap.addView(copy, land
                ? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return wrap;
    }

    // ---- Step 1: Region & Timezone -------------------------------------------------------------

    private LinearLayout buildRegionStep() {
        LinearLayout col = stepHeader("Is this the right country or region?",
                "Select your country and timezone. Applied directly as TZ to Mode A Windows.");

        for (WindowsOobePrefs.RegionOption r : WindowsOobePrefs.REGIONS) {
            boolean selected = r.code.equals(selectedRegionCode);
            LinearLayout card = optionRow(r.country, r.localeLabel + "  •  " + r.timezoneId, selected);
            card.setOnClickListener(v -> {
                selectedRegionCode = r.code;
                selectedTimezoneId = r.timezoneId;
                renderStep(0);
            });
            col.addView(card);
        }
        return col;
    }

    // ---- Step 2: Keyboard Layout ---------------------------------------------------------------

    private LinearLayout buildKeyboardStep() {
        LinearLayout col = stepHeader("Is this the right keyboard layout?",
                "Applied directly via POCKETNT_KEYBOARD (Windows KLID) for Mode A sessions.");

        for (WindowsOobePrefs.KeyboardOption k : WindowsOobePrefs.KEYBOARDS) {
            boolean selected = k.klid.equalsIgnoreCase(selectedKlid);
            LinearLayout card = optionRow(k.label, k.detail + "  •  KLID " + k.klid, selected);
            card.setOnClickListener(v -> {
                selectedKlid = k.klid;
                renderStep(0);
            });
            col.addView(card);
        }
        return col;
    }

    // ---- Step 3: Network Connection ------------------------------------------------------------

    private LinearLayout buildNetworkStep() {
        LinearLayout col = stepHeader("Let's connect you to a network",
                "Internet is required for official Microsoft Account sign-in inside Windows 11 OOBE (Mode B) and package downloads.");

        NetworkMonitor.Status ns = NetworkMonitor.inspect(this);
        LinearLayout statusCard = fluentCard();
        LinearLayout r = UiKit.row(this);
        TextView dot = UiKit.badge(this,
                ns.connected ? (ns.validatedInternet ? "ONLINE" : "LIMITED") : "OFFLINE",
                ns.connected ? (ns.validatedInternet ? UiKit.OK : UiKit.WARN) : UiKit.ERR);
        r.addView(dot);
        TextView title = UiKit.text(this, "  " + ns.transport, 15, UiKit.TEXT, true);
        r.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        statusCard.addView(r);

        String details = ns.connected
                ? (ns.validatedInternet ? "Internet verified via Android " + ns.transport : "Connected to " + ns.transport + ", awaiting internet validation")
                  + (ns.metered ? "  •  Metered (mobile data charges may apply)" : "  •  Unmetered")
                  + (ns.dnsServers.isEmpty() ? "" : "\nDNS: " + ns.dnsServers.get(0))
                : "No active internet connection detected. You can continue offline with a local profile (Mode A) or connect Wi-Fi now.";
        TextView dtv = UiKit.mono(this, details, 11, UiKit.MUTED);
        dtv.setPadding(0, UiKit.dp(this, 8), 0, 0);
        statusCard.addView(dtv);

        LinearLayout btnRow = UiKit.row(this);
        btnRow.setPadding(0, UiKit.dp(this, 10), 0, 0);
        Button wifiBtn = UiKit.secondaryButton(this, "Open Wi-Fi Settings");
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wLp.rightMargin = UiKit.dp(this, 6);
        wLp.topMargin = 0;
        wifiBtn.setLayoutParams(wLp);
        wifiBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
            } catch (Throwable t) {
                Toast.makeText(this, "Open Android Settings → Network & Internet", Toast.LENGTH_SHORT).show();
            }
        });
        btnRow.addView(wifiBtn);

        Button refBtn = UiKit.secondaryButton(this, "Refresh");
        LinearLayout.LayoutParams rfLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f);
        rfLp.leftMargin = UiKit.dp(this, 6);
        rfLp.topMargin = 0;
        refBtn.setLayoutParams(rfLp);
        refBtn.setOnClickListener(v -> renderStep(0));
        btnRow.addView(refBtn);
        statusCard.addView(btnRow);
        col.addView(statusCard);

        LinearLayout info = fluentCard();
        info.addView(UiKit.text(this, "How Virtual Networking Works", 13, UiKit.TEXT, true));
        info.addView(UiKit.text(this,
                "• Mode A (Native Windows): shares Android Wi-Fi/cellular directly over standard sockets.\n"
                        + "• Mode B (QEMU Virtual PC): uses user-mode SLIRP NAT so guest Windows receives internet without root.",
                11, UiKit.MUTED, false));
        col.addView(info);
        return col;
    }

    // ---- Step 4: REAL Account Setup (NO fake login!) -------------------------------------------

    private LinearLayout buildAccountStep() {
        LinearLayout col = stepHeader("Choose how to sign in to Windows",
                "PocketPCX NEVER collects, intercepts, or stores Microsoft passwords.");

        boolean msSelected = WindowsOobePrefs.ACCOUNT_MODE_MS_B.equals(selectedAccountMode);
        boolean localSelected = !msSelected;

        // Option 1: Official Microsoft Account inside Mode B QEMU
        LinearLayout msCard = selectableCard(msSelected);
        LinearLayout msHead = UiKit.row(this);
        msHead.addView(UiKit.text(this, msSelected ? "◉  " : "○  ", 16, msSelected ? UiKit.ACCENT : UiKit.MUTED, true));
        msHead.addView(UiKit.text(this, "Microsoft Account (Official Windows OOBE)", 14, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        msHead.addView(UiKit.badge(this, "MODE B", UiKit.ACCENT));
        msCard.addView(msHead);
        msCard.addView(UiKit.text(this,
                "Sign in directly inside genuine Windows 11 Setup running in QEMU. Supports your existing Microsoft email, passwordless Authenticator, passkeys, and MFA — handled 100% by Microsoft Windows.",
                12, UiKit.MUTED, false));

        LinearLayout secPillRow = UiKit.row(this);
        secPillRow.setPadding(0, UiKit.dp(this, 8), 0, UiKit.dp(this, 4));
        secPillRow.addView(UiKit.badge(this, "ZERO CREDENTIALS TOUCHED BY APP", UiKit.OK));
        msCard.addView(secPillRow);

        TextView tpmNote = UiKit.text(this,
                "Limitation: Mode B QEMU currently runs without emulated TPM 2.0 / Secure Boot keys, and TCG software CPU emulation is slower than Mode A. Windows 11 Setup may display hardware compatibility prompts unless your image supports it. PocketPCX does not bypass Windows licensing or activation.",
                10, UiKit.WARN, false);
        tpmNote.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 6));
        msCard.addView(tpmNote);

        Button msWebBtn = UiKit.secondaryButton(this, "↗  Open Official account.microsoft.com");
        msWebBtn.setOnClickListener(v -> {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://account.microsoft.com/")));
            } catch (Throwable t) {
                Toast.makeText(this, "https://account.microsoft.com/", Toast.LENGTH_LONG).show();
            }
        });
        msCard.addView(msWebBtn);
        msCard.setOnClickListener(v -> {
            selectedAccountMode = WindowsOobePrefs.ACCOUNT_MODE_MS_B;
            renderStep(0);
        });
        col.addView(msCard);

        // Option 2: Real Local Profile in Mode A
        LinearLayout localCard = selectableCard(localSelected);
        LinearLayout lHead = UiKit.row(this);
        lHead.addView(UiKit.text(this, localSelected ? "◉  " : "○  ", 16, localSelected ? UiKit.ACCENT : UiKit.MUTED, true));
        lHead.addView(UiKit.text(this, "Local Account (Fast Native Mode A)", 14, UiKit.TEXT, true),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        lHead.addView(UiKit.badge(this, "MODE A", UiKit.OK));
        localCard.addView(lHead);
        localCard.addView(UiKit.text(this,
                "Uses Mode A's real Windows local profile: C:\\Users\\user (USERNAME=user, preserved across restarts).\n\n"
                        + "Honest limitation: Mode A is a user-mode NT compatibility engine without Winlogon, CloudAP, or TPM — so Microsoft Account sign-in is NOT supported in Mode A.",
                12, UiKit.MUTED, false));

        if (localSelected) {
            TextView lblHint = UiKit.text(this, "Friendly PC label (PocketPCX display only — does not rename C:\\Users\\user):",
                    11, UiKit.TEXT, true);
            lblHint.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 4));
            localCard.addView(lblHint);

            EditText labelEdit = new EditText(this);
            labelEdit.setSingleLine(true);
            labelEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
            labelEdit.setHint("My PocketPCX");
            labelEdit.setText(pcLabel);
            labelEdit.setTextColor(UiKit.TEXT);
            labelEdit.setHintTextColor(UiKit.MUTED);
            labelEdit.setBackground(UiKit.roundRect(UiKit.SURFACE_ALT, UiKit.BORDER, 10, this));
            labelEdit.setPadding(UiKit.dp(this, 12), UiKit.dp(this, 10), UiKit.dp(this, 12), UiKit.dp(this, 10));
            labelEdit.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    pcLabel = s.toString();
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            });
            localCard.addView(labelEdit);
        }
        localCard.setOnClickListener(v -> {
            selectedAccountMode = WindowsOobePrefs.ACCOUNT_MODE_LOCAL_A;
            renderStep(0);
        });
        col.addView(localCard);

        return col;
    }

    // ---- Step 5: Privacy -----------------------------------------------------------------------

    private LinearLayout buildPrivacyStep() {
        LinearLayout col = stepHeader("Choose privacy settings for your PC",
                "Every toggle below is real and immediately honored by PocketPCX.");

        col.addView(privacyToggle("Auto-check app updates",
                "Checks GitHub Releases (PocketPCX/PocketPCX) for new APK versions on launch. You can still check manually anytime.",
                privAutoUpdate, val -> privAutoUpdate = val));
        col.addView(privacyToggle("Local engine logs",
                "Keeps local session & error logs on this phone for Diagnostics. Never uploaded externally.",
                privLocalLogs, val -> privLocalLogs = val));
        col.addView(privacyToggle("Local clipboard history",
                "Remembers up to 10 copied text snippets locally for quick Phone ↔ Windows pasting.",
                privClipboard, val -> privClipboard = val));

        LinearLayout locked = fluentCard();
        LinearLayout r = UiKit.row(this);
        LinearLayout tcol = new LinearLayout(this);
        tcol.setOrientation(LinearLayout.VERTICAL);
        tcol.addView(UiKit.text(this, "Password / Credential Logging & Telemetry", 13, UiKit.TEXT, true));
        tcol.addView(UiKit.text(this,
                "Hard-disabled in source code. PocketPCX never intercepts, logs, or transmits Microsoft or local passwords.",
                11, UiKit.MUTED, false));
        r.addView(tcol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        r.addView(UiKit.badge(this, "ALWAYS OFF", UiKit.OK));
        locked.addView(r);
        col.addView(locked);
        return col;
    }

    // ---- Step 6: Ready / Summary ---------------------------------------------------------------

    private LinearLayout buildReadyStep() {
        LinearLayout col = stepHeader("Almost there — ready to launch",
                "Review your setup. You can update these settings anytime in Settings → Windows Account & Setup.");

        WindowsOobePrefs.RegionOption reg = WindowsOobePrefs.findRegion(selectedRegionCode);
        WindowsOobePrefs.KeyboardOption kb = WindowsOobePrefs.findKeyboard(selectedKlid);
        NetworkMonitor.Status ns = NetworkMonitor.inspect(this);
        boolean isMsB = WindowsOobePrefs.ACCOUNT_MODE_MS_B.equals(selectedAccountMode);

        LinearLayout sum = fluentCard();
        sum.addView(summaryRow("Region & TZ", reg.country + " (" + reg.timezoneId + ")"));
        sum.addView(summaryRow("Keyboard", kb.label + " (KLID " + kb.klid + ")"));
        sum.addView(summaryRow("Network", ns.connected ? ns.transport + (ns.validatedInternet ? " • Online" : " • Limited") : "Offline"));
        sum.addView(summaryRow("Account Mode", isMsB
                ? "Microsoft Account (Official Windows OOBE in Mode B)"
                : "Local Profile C:\\Users\\user (Mode A)"));
        if (!isMsB) {
            sum.addView(summaryRow("PC Label", WindowsOobePrefs.sanitizeLabel(pcLabel)));
        }
        sum.addView(summaryRow("Auto-Updates", privAutoUpdate ? "Enabled (GitHub Releases)" : "Manual only"));
        sum.addView(summaryRow("Local Logs", privLocalLogs ? "On-device only" : "Minimal"));
        sum.addView(summaryRow("Clipboard History", privClipboard ? "Local (last 10)" : "Off"));
        sum.addView(summaryRow("Credentials", "Never stored by PocketPCX"));
        col.addView(sum);

        LinearLayout note = fluentCard();
        note.addView(UiKit.text(this, isMsB ? "What happens next (Mode B)" : "What happens next (Mode A)", 13, UiKit.TEXT, true));
        note.addView(UiKit.text(this, isMsB
                ? (hasModeBMedia()
                    ? "QEMU will boot your attached Windows ISO / virtual disk so Microsoft's own Windows 11 OOBE and account sign-in can run securely inside the VM."
                    : "No Windows ISO or disk is attached to Mode B yet. Next, we'll open ISO Manager so you can attach a bootable Windows ISO and start genuine OOBE.")
                : (hasModeARootfs()
                    ? "Mode A will launch your Windows desktop with TZ=" + reg.timezoneId + " and POCKETNT_KEYBOARD=" + kb.klid + ". Existing files in C:\\Users\\user are preserved."
                    : "No Windows 11 ARM64 rootfs is installed in Mode A yet. Next, we'll open the OS Download Hub so you can download or import an official image."),
                11, UiKit.MUTED, false));
        col.addView(note);
        return col;
    }

    private String computeFinishLabel() {
        boolean isMsB = WindowsOobePrefs.ACCOUNT_MODE_MS_B.equals(selectedAccountMode);
        if (isMsB) {
            return hasModeBMedia() ? "Boot Windows Setup (Mode B)  →" : "Attach Windows ISO  →";
        }
        return hasModeARootfs() ? "Launch Windows Desktop  →" : "Get Windows 11 Image  →";
    }

    private void completeAndLaunch() {
        WindowsOobePrefs.saveAndComplete(
                this,
                selectedRegionCode,
                selectedTimezoneId,
                selectedKlid,
                selectedAccountMode,
                pcLabel,
                privAutoUpdate,
                privLocalLogs,
                privClipboard
        );

        boolean isMsB = WindowsOobePrefs.ACCOUNT_MODE_MS_B.equals(selectedAccountMode);
        if (isMsB) {
            if (hasModeBMedia()) {
                launchProfile("MODE_B_QEMU");
            } else {
                startActivity(new Intent(this, IsoManagerActivity.class));
            }
        } else {
            if (hasModeARootfs()) {
                launchProfile("MODE_A_POCKETNT");
            } else {
                startActivity(new Intent(this, OsDownloadHubActivity.class));
            }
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

    // ---- Fluent UI helpers ---------------------------------------------------------------------

    private LinearLayout stepHeader(String title, String subtitle) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = UiKit.text(this, title, 23, UiKit.TEXT, true);
        t.setLetterSpacing(-0.02f);
        col.addView(t);
        TextView s = UiKit.text(this, subtitle, 12, UiKit.MUTED, false);
        s.setPadding(0, UiKit.dp(this, 6), 0, UiKit.dp(this, 14));
        col.addView(s);
        return col;
    }

    private LinearLayout fluentCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(UiKit.roundRect(
                dark ? Color.parseColor("#CC111A2B") : Color.parseColor("#E6FFFFFF"),
                dark ? Color.parseColor("#2A3B5C") : Color.parseColor("#CFE0F5"),
                18, this));
        c.setPadding(UiKit.dp(this, 16), UiKit.dp(this, 14), UiKit.dp(this, 16), UiKit.dp(this, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiKit.dp(this, 10);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout selectableCard(boolean selected) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int fill = selected
                ? (dark ? Color.parseColor("#13284A") : Color.parseColor("#E6F2FF"))
                : (dark ? Color.parseColor("#CC111A2B") : Color.parseColor("#E6FFFFFF"));
        int stroke = selected ? UiKit.ACCENT : (dark ? Color.parseColor("#24334E") : Color.parseColor("#D0DEF0"));
        c.setBackground(UiKit.roundRect(fill, stroke, 16, this));
        c.setPadding(UiKit.dp(this, 15), UiKit.dp(this, 13), UiKit.dp(this, 15), UiKit.dp(this, 13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = UiKit.dp(this, 9);
        c.setLayoutParams(lp);
        return c;
    }

    private LinearLayout optionRow(String title, String sub, boolean selected) {
        LinearLayout c = selectableCard(selected);
        LinearLayout r = UiKit.row(this);
        r.addView(UiKit.text(this, selected ? "◉" : "○", 16, selected ? UiKit.ACCENT : UiKit.MUTED, true));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = UiKit.dp(this, 12);
        txt.addView(UiKit.text(this, title, 14, UiKit.TEXT, true));
        txt.addView(UiKit.text(this, sub, 11, UiKit.MUTED, false));
        r.addView(txt, tLp);
        if (selected) r.addView(UiKit.badge(this, "SELECTED", UiKit.ACCENT));
        c.addView(r);
        return c;
    }

    private LinearLayout privacyToggle(String title, String desc, boolean initial,
                                       java.util.function.Consumer<Boolean> onChange) {
        LinearLayout c = fluentCard();
        LinearLayout r = UiKit.row(this);
        LinearLayout tcol = new LinearLayout(this);
        tcol.setOrientation(LinearLayout.VERTICAL);
        tcol.addView(UiKit.text(this, title, 13, UiKit.TEXT, true));
        tcol.addView(UiKit.text(this, desc, 11, UiKit.MUTED, false));
        r.addView(tcol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((btn, checked) -> onChange.accept(checked));
        r.addView(sw);
        c.addView(r);
        c.setOnClickListener(v -> sw.toggle());
        return c;
    }

    private LinearLayout summaryRow(String label, String value) {
        LinearLayout r = UiKit.row(this);
        r.setPadding(0, UiKit.dp(this, 5), 0, UiKit.dp(this, 5));
        TextView k = UiKit.text(this, label, 12, UiKit.MUTED, false);
        r.addView(k, new LinearLayout.LayoutParams(UiKit.dp(this, 118), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView v = UiKit.text(this, value, 12, UiKit.TEXT, true);
        r.addView(v, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return r;
    }

    /** Original glowing 4-pane prism emblem (Windows 11-inspired Fluent depth, PocketPCX brand). */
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
            float cx = w / 2f, cy = h / 2f;

            // Soft radial ambient glow
            p.setShader(new android.graphics.RadialGradient(
                    cx, cy, w * 0.50f,
                    dark ? new int[]{0x660A84FF, 0x2264D2FF, 0x00000000}
                         : new int[]{0x550A84FF, 0x2260A5FA, 0x00FFFFFF},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, w * 0.50f, p);
            p.setShader(null);

            float size = Math.min(w, h) * 0.58f;
            float gap = size * 0.08f;
            float pane = (size - gap) / 2f;
            float r = pane * 0.24f;
            float x0 = cx - size / 2f;
            float y0 = cy - size / 2f;

            int[] cTop = {Color.parseColor("#64D2FF"), Color.parseColor("#0A84FF")};
            int[] cBot = {Color.parseColor("#38BDF8"), Color.parseColor("#2563EB")};

            drawPane(c, new RectF(x0, y0, x0 + pane, y0 + pane), r, cTop[0], cTop[1]);
            drawPane(c, new RectF(x0 + pane + gap, y0, x0 + size, y0 + pane), r, Color.parseColor("#38BDF8"), Color.parseColor("#0055B3"));
            drawPane(c, new RectF(x0, y0 + pane + gap, x0 + pane, y0 + size), r, cBot[0], cBot[1]);
            drawPane(c, new RectF(x0 + pane + gap, y0 + pane + gap, x0 + size, y0 + size), r, Color.parseColor("#0A84FF"), Color.parseColor("#5E5CE6"));
        }

        private void drawPane(Canvas c, RectF rf, float radius, int startCol, int endCol) {
            p.setShader(new LinearGradient(rf.left, rf.top, rf.right, rf.bottom, startCol, endCol, Shader.TileMode.CLAMP));
            c.drawRoundRect(rf, radius, radius, p);
            p.setShader(null);
        }
    }
}
