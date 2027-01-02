package com.pocketpcx.desktop.shell;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.system.Os;
import android.system.OsConstants;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.engine.EngineManagerActivity;
import com.pocketpcx.desktop.gpu.GpuEngine;
import com.pocketpcx.desktop.qemu.QemuLauncher;
import com.pocketpcx.desktop.qemu.QmpClient;
import com.pocketpcx.desktop.qemu.VncClient;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.session.PcSessionService;
import com.pocketpcx.desktop.session.VmProfile;
import com.pocketpcx.desktop.setup.OsDownloadHubActivity;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Fullscreen Immersive Dual-Mode Desktop Host (PocketNT-style UI):
 * - Edge-to-edge desktop with zero permanent top/bottom chrome bars.
 * - Floating circular Mouse/Touchpad toggle + Menu button in the bottom-right corner.
 * - Complete Display Settings dialog (Orientation, Aspect Shape, Render Scale %, Custom WxH,
 *   DPI, Theme, Smooth Scaling, Stretch, 2-Finger Zoom, 3-Finger Menu, Safe-Area Cutout, Pointer Speed).
 * - Mode A: libpocketnt.so + PocketNtLink + PocketNtPanelView + live pocketnt.log tail.
 * - Mode B: isolated QEMU subprocess + QmpClient + VncClient.
 */
public class DesktopHostActivity extends Activity {
    private static final String[][] MODE_A_GUEST_ASSETS = {
            {"pntshell.exe", "System32/pntshell.exe"},
            {"pntd3d.dll", "System32/pntd3d.dll"},
            {"pntaudio.dll", "System32/pntaudio.dll"},
            {"pntd3d64.dll", "System32/pntd3d64.dll"},
            {"pntaudio64.dll", "System32/pntaudio64.dll"},
            {"pntsxs.dll", "System32/pntsxs.dll"},
            {"pntsxs64.dll", "System32/pntsxs64.dll"},
            {"pntui.dll", "System32/pntui.dll"},
            {"pntui64.dll", "System32/pntui64.dll"},
            {"pntgl.dll", "System32/pntgl.dll"},
            {"pntgl64.dll", "System32/pntgl64.dll"},
            {"pntshell.exe", "SysWOW64/pntshell.exe"},
            {"pntd3d32.dll", "SysWOW64/pntd3d.dll"},
            {"pntaudio32.dll", "SysWOW64/pntaudio.dll"},
            {"pntsxs32.dll", "SysWOW64/pntsxs.dll"},
            {"pntui32.dll", "SysWOW64/pntui.dll"},
            {"pntgl32.dll", "SysWOW64/pntgl.dll"},
    };

    private VmProfile profile;
    private DesktopDisplayPrefs displayPrefs;
    private FrameLayout root;
    private FrameLayout displayContainer;
    private PocketNtPanelView panelView;
    private PocketNtLink ntLink;
    private SurfaceView surface;

    // Minimal overlays
    private TextView bootChip;
    private ScrollView logScroll;
    private TextView consoleLog;
    private LinearLayout softKeyBar;
    private View floatingCluster;
    private TextView scrollPadFab;
    private TextView keyboardFab;
    private TextView mouseToggleFab;
    private TextView menuFab;
    private View gameOverlay;
    private ScrollCapsuleView scrollCapsule;
    private boolean thermalWarned = false;
    private Button actionCtaBtn;

    private Process activeProc;
    private QmpClient qmp;
    private VncClient vnc;
    private com.pocketpcx.desktop.display.TvStreamServer tvServer;
    private String soundTapSockName;
    private volatile Bitmap lastFrame;
    private volatile long modeBFrameSeq = 0L;
    private volatile int modeBLastX = 320;
    private volatile int modeBLastY = 240;
    private volatile float modeBCursorXf = 320f;
    private volatile float modeBCursorYf = 240f;
    private final Rect modeBDstRect = new Rect();
    private final java.util.concurrent.ExecutorService modeBInputExec =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "PocketPCX-ModeBInput");
                t.setDaemon(true);
                return t;
            });
    private volatile boolean stopping = false;
    private volatile boolean shellLaunchSent = false;
    private volatile boolean logTailRunning = false;
    private boolean modeB = false;
    private boolean modeBPaused = false;
    private volatile boolean modeBCtrlLatch = false;
    private volatile boolean modeBAltLatch = false;
    private boolean shellIsReady = false;
    private boolean keepScreenOn = false;
    private android.app.Dialog quickMenuDialog;
    private int guestW = 1280;
    private int guestH = 720;
    private int guestDpi = 120;
    private final List<Button> latchButtons = new ArrayList<>();
    private final List<Integer> latchVks = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        displayPrefs = DesktopDisplayPrefs.load(this);
        setRequestedOrientation(displayPrefs.requestedAndroidOrientation());

        String id = getIntent().getStringExtra("profile_id");
        List<VmProfile> all = VmProfile.loadAll(this);
        profile = all.isEmpty()
                ? VmProfile.createDefault(this, "PocketPCX", "MODE_A_POCKETNT", "BALANCED")
                : all.get(0);
        if (id != null) {
            for (VmProfile p : all) {
                if (p.id.equals(id)) {
                    profile = p;
                    break;
                }
            }
        }
        modeB = !"MODE_A_POCKETNT".equals(profile.engineMode);
        recomputeGuestSize();

        // Allow drawing edge-to-edge into display cutout area when clearCutout=false
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = displayPrefs.clearCutout
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // 1. Fullscreen display surface
        displayContainer = new FrameLayout(this);
        displayContainer.setBackgroundColor(Color.BLACK);
        if (!modeB) {
            panelView = new PocketNtPanelView(this);
            panelView.setOnLatchChanged(this::refreshLatchButtons);
            panelView.setOnThreeFingerTap(this::showQuickMenu);
            applyPanelPrefs();
            displayContainer.addView(panelView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            surface = new SurfaceView(this);
            surface.setFocusable(true);
            surface.setFocusableInTouchMode(true);
            surface.setOnTouchListener(this::handleTouchModeB);
            surface.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder holder) {
                    if (lastFrame != null) drawFrameModeB(lastFrame);
                }
                @Override public void surfaceChanged(SurfaceHolder holder, int fmt, int w, int h) {
                    if (lastFrame != null) drawFrameModeB(lastFrame);
                }
                @Override public void surfaceDestroyed(SurfaceHolder holder) { }
            });
            displayContainer.addView(surface, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        root.addView(displayContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2. Collapsible bottom PC special-keys bar (hidden by default for clean fullscreen!)
        softKeyBar = new LinearLayout(this);
        softKeyBar.setOrientation(LinearLayout.HORIZONTAL);
        softKeyBar.setBackgroundColor(0xE00D1526);
        softKeyBar.setPadding(UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4), UiKit.dp(this, 4));
        softKeyBar.setVisibility(View.GONE);
        buildSoftKeyBar();
        FrameLayout.LayoutParams keyLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        root.addView(softKeyBar, keyLp);

        // 3. Real engine log overlay drawer (auto-hides once Windows desktop comes up)
        logScroll = new ScrollView(this);
        logScroll.setBackgroundColor(0xCC06090F);
        consoleLog = UiKit.mono(this, "", 10, Color.parseColor("#CBD5E1"));
        consoleLog.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
        logScroll.addView(consoleLog);
        FrameLayout.LayoutParams logLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 120), Gravity.BOTTOM);
        root.addView(logScroll, logLp);

        // 4. Action CTA button for error/setup-required states (hidden during normal run)
        actionCtaBtn = UiKit.primaryButton(this, "");
        actionCtaBtn.setVisibility(View.GONE);
        FrameLayout.LayoutParams ctaLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        root.addView(actionCtaBtn, ctaLp);

        // 5. Tiny translucent boot status pill (auto-hides when shell is ready)
        bootChip = new TextView(this);
        bootChip.setText("Starting PC...");
        bootChip.setTextSize(11);
        bootChip.setTextColor(Color.WHITE);
        bootChip.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        bootChip.setBackground(UiKit.pill(0xB80B1220, 0x6638BDF8, this));
        bootChip.setPadding(UiKit.dp(this, 14), UiKit.dp(this, 6), UiKit.dp(this, 14), UiKit.dp(this, 6));
        FrameLayout.LayoutParams chipLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        chipLp.topMargin = UiKit.dp(this, 14);
        root.addView(bootChip, chipLp);

        // 5b. Tactile Scroll & Mini Cursor-Pad Capsule (anchored along edge, clear of bottom-right buttons)
        initScrollCapsule();

        // 6. PocketNT-style compact floating circular buttons (bottom-right)
        floatingCluster = buildFloatingControls();
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        fabLp.rightMargin = UiKit.dp(this, 12);
        fabLp.bottomMargin = UiKit.dp(this, 48); // sits cleanly just above the Windows taskbar!
        root.addView(floatingCluster, fabLp);

        // Safe-area cutout insets (only applied when user enables "Keep clear of camera & gesture bar")
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            applyCutoutPadding(insets);
            return insets;
        });

        setContentView(root);
        applyImmersiveMode();
        root.requestApplyInsets();
        rebuildGameControlsOverlay();
        startThermalMonitor();

        if (!modeB) {
            startModeA();
        } else {
            startModeB();
        }

        root.postDelayed(() -> com.pocketpcx.desktop.updates.UpdateDialog.checkAndShowIfAvailable(
                this, com.pocketpcx.desktop.updates.GitHubUpdateChecker.getInstalledVersion(this), false), 3000);
    }

    private View buildFloatingControls() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        int szPx = UiKit.dp(this, displayPrefs.floatingIconDp);
        // Dedicated Scroll & Mini Cursor-Pad toggle button right inside the bottom-right cluster
        scrollPadFab = makeCircleFab("");
        scrollPadFab.setContentDescription("Toggle Scroll & Cursor Pad");
        scrollPadFab.setOnClickListener(v -> toggleScrollCapsule());
        scrollPadFab.setOnLongClickListener(v -> {
            toggleScrollCapsuleMode();
            return true;
        });
        updateScrollPadFabVisual();
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(szPx, szPx);
        slp.rightMargin = UiKit.dp(this, 8);
        row.addView(scrollPadFab, slp);

        if (!modeB) {
            keyboardFab = makeCircleFab("⌨");
            keyboardFab.setContentDescription("Toggle Keyboard");
            keyboardFab.setOnClickListener(v -> {
                if (panelView != null) {
                    panelView.toggleSoftKeyboard();
                }
            });
            LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(szPx, szPx);
            klp.rightMargin = UiKit.dp(this, 8);
            row.addView(keyboardFab, klp);

            mouseToggleFab = makeCircleFab("🖱");
            mouseToggleFab.setContentDescription("Toggle Mouse / Touchpad");
            mouseToggleFab.setOnClickListener(v -> toggleTouchpad());
            updateMouseFabVisual();
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(szPx, szPx);
            mlp.rightMargin = UiKit.dp(this, 8);
            row.addView(mouseToggleFab, mlp);
        }

        menuFab = makeCircleFab("≡");
        menuFab.setContentDescription("PC Menu");
        menuFab.setOnClickListener(v -> showQuickMenu());
        row.addView(menuFab, new LinearLayout.LayoutParams(szPx, szPx));
        applyFloatingButtonSize();
        return row;
    }

    private void applyFloatingButtonSize() {
        int dp = Math.max(32, Math.min(68, displayPrefs.floatingIconDp));
        int szPx = UiKit.dp(this, dp);
        float iconSp = Math.max(13f, dp * 0.40f);
        float menuSp = Math.max(15f, dp * 0.475f);
        if (scrollPadFab != null) {
            ViewGroup.LayoutParams lp = scrollPadFab.getLayoutParams();
            if (lp != null) { lp.width = szPx; lp.height = szPx; scrollPadFab.setLayoutParams(lp); }
            updateScrollPadFabVisual();
        }
        if (keyboardFab != null) {
            ViewGroup.LayoutParams lp = keyboardFab.getLayoutParams();
            if (lp != null) { lp.width = szPx; lp.height = szPx; keyboardFab.setLayoutParams(lp); }
            keyboardFab.setTextSize(iconSp);
        }
        if (mouseToggleFab != null) {
            ViewGroup.LayoutParams lp = mouseToggleFab.getLayoutParams();
            if (lp != null) { lp.width = szPx; lp.height = szPx; mouseToggleFab.setLayoutParams(lp); }
            mouseToggleFab.setTextSize(iconSp);
        }
        if (menuFab != null) {
            ViewGroup.LayoutParams lp = menuFab.getLayoutParams();
            if (lp != null) { lp.width = szPx; lp.height = szPx; menuFab.setLayoutParams(lp); }
            menuFab.setTextSize(menuSp);
        }
    }

    private TextView makeCircleFab(String glyph) {
        TextView tv = new TextView(this);
        tv.setText(glyph);
        tv.setTextSize(16);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(makeCircleBg(0x9A0E1522, 0x66FFFFFF));
        tv.setElevation(UiKit.dp(this, 4));
        return tv;
    }

    private GradientDrawable makeCircleBg(int fill, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fill);
        gd.setStroke(Math.max(1, UiKit.dp(this, 1)), stroke);
        return gd;
    }

    private void updateScrollPadFabVisual() {
        if (scrollPadFab == null) return;
        final boolean on = displayPrefs.scrollRailEnabled;
        final boolean pad = displayPrefs.scrollRailPadMode;
        final int fill = on ? (pad ? 0xDD06B6D4 : 0xDD0284C7) : 0x9A0E1522;
        final int stroke = on ? 0xCCFFFFFF : 0x66FFFFFF;
        final int strokePx = Math.max(1, UiKit.dp(this, 1));
        scrollPadFab.setBackground(new android.graphics.drawable.Drawable() {
            private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path path = new android.graphics.Path();

            @Override
            public void draw(android.graphics.Canvas c) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = Math.min(b.width(), b.height()) * 0.5f - strokePx * 0.5f;
                p.setStyle(android.graphics.Paint.Style.FILL);
                p.setColor(fill);
                c.drawCircle(cx, cy, r, p);
                p.setStyle(android.graphics.Paint.Style.STROKE);
                p.setStrokeWidth(strokePx);
                p.setColor(stroke);
                c.drawCircle(cx, cy, r, p);

                // Crisp 4-way scroll/cursor vector icon (works on every Android font)
                float s = r * 0.44f;
                float arm = s * 0.34f;
                p.setColor(Color.WHITE);
                p.setStrokeWidth(Math.max(1.6f, r * 0.085f));
                p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                p.setStrokeJoin(android.graphics.Paint.Join.ROUND);

                if (on && pad) {
                    // Mini cursor crosshair puck icon when PAD mode is active
                    float pr = s * 0.62f;
                    c.drawCircle(cx, cy, pr, p);
                    c.drawLine(cx - s, cy, cx - pr * 0.55f, cy, p);
                    c.drawLine(cx + pr * 0.55f, cy, cx + s, cy, p);
                    c.drawLine(cx, cy - s, cx, cy - pr * 0.55f, p);
                    c.drawLine(cx, cy + pr * 0.55f, cx, cy + s, p);
                    p.setStyle(android.graphics.Paint.Style.FILL);
                    c.drawCircle(cx, cy, Math.max(1.5f, r * 0.09f), p);
                } else {
                    // 4-way scroll arrows (▲▼◄►)
                    c.drawLine(cx, cy - s, cx, cy + s, p);
                    c.drawLine(cx - s, cy, cx + s, cy, p);
                    path.reset();
                    // Up
                    path.moveTo(cx - arm, cy - s + arm);
                    path.lineTo(cx, cy - s);
                    path.lineTo(cx + arm, cy - s + arm);
                    // Down
                    path.moveTo(cx - arm, cy + s - arm);
                    path.lineTo(cx, cy + s);
                    path.lineTo(cx + arm, cy + s - arm);
                    // Left
                    path.moveTo(cx - s + arm, cy - arm);
                    path.lineTo(cx - s, cy);
                    path.lineTo(cx - s + arm, cy + arm);
                    // Right
                    path.moveTo(cx + s - arm, cy - arm);
                    path.lineTo(cx + s, cy);
                    path.lineTo(cx + s - arm, cy + arm);
                    c.drawPath(path, p);
                }
            }

            @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
            @Override public void setColorFilter(android.graphics.ColorFilter cf) { p.setColorFilter(cf); }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        });
    }

    private void updateMouseFabVisual() {
        if (mouseToggleFab == null || panelView == null) return;
        boolean on = panelView.isTouchpadMode();
        mouseToggleFab.setBackground(makeCircleBg(on ? 0xDD0A84FF : 0x9A0E1522, on ? 0xCCFFFFFF : 0x66FFFFFF));
    }

    private void updateKeyboardFabVisual(boolean visible) {
        if (keyboardFab == null) return;
        keyboardFab.setBackground(makeCircleBg(visible ? 0xDD0A84FF : 0x9A0E1522, visible ? 0xCCFFFFFF : 0x66FFFFFF));
    }

    private void applyPanelPrefs() {
        if (panelView == null) return;
        panelView.setStretched(displayPrefs.stretch);
        panelView.setSmoothWhenZoomed(displayPrefs.smoothScale);
        panelView.setZoomable(displayPrefs.zoomTwoFinger);
        panelView.setThreeFingerMenu(displayPrefs.threeFingerMenu);
        panelView.setPointerSpeed(displayPrefs.pointerSpeed);
        panelView.applyCursorPrefs(displayPrefs);
        if (displayPrefs.startInTouchpad != panelView.isTouchpadMode()) {
            panelView.setTouchpadMode(displayPrefs.startInTouchpad);
        }
        updateMouseFabVisual();
    }

    private void applyCutoutPadding(WindowInsets insets) {
        if (Build.VERSION.SDK_INT >= 30) {
            boolean imeUp = insets.isVisible(WindowInsets.Type.ime());
            updateKeyboardFabVisual(imeUp);
            int imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom;
            int winH = getWindowManager().getCurrentWindowMetrics().getBounds().height();
            int[] loc = new int[2];
            root.getLocationOnScreen(loc);
            int rootBottomGap = Math.max(0, winH - (loc[1] + root.getHeight()));
            int imeOverlap = imeUp ? Math.max(0, imeBottom - rootBottomGap) : 0;
            // Keep bottom floating pills cleanly tucked above the keyboard when IME is open
            if (floatingCluster != null && floatingCluster.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) floatingCluster.getLayoutParams();
                int targetBottom = imeUp ? (imeOverlap + UiKit.dp(this, 8)) : UiKit.dp(this, 48);
                if (lp.bottomMargin != targetBottom) {
                    lp.bottomMargin = targetBottom;
                    floatingCluster.setLayoutParams(lp);
                }
            }
        }
        if (!displayPrefs.clearCutout) {
            displayContainer.setPadding(0, 0, 0, 0);
            return;
        }
        int t, b, l, r;
        if (Build.VERSION.SDK_INT >= 30) {
            Insets sys = insets.getInsets(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            t = sys.top; b = sys.bottom; l = sys.left; r = sys.right;
        } else {
            t = getLegacyInsetTop(insets);
            b = getLegacyInsetBottom(insets);
            l = getLegacyInsetLeft(insets);
            r = getLegacyInsetRight(insets);
        }
        displayContainer.setPadding(l, t, r, b);
    }

    @SuppressWarnings("deprecation")
    private int getLegacyInsetTop(WindowInsets i) { return i.getSystemWindowInsetTop(); }
    @SuppressWarnings("deprecation")
    private int getLegacyInsetBottom(WindowInsets i) { return i.getSystemWindowInsetBottom(); }
    @SuppressWarnings("deprecation")
    private int getLegacyInsetLeft(WindowInsets i) { return i.getSystemWindowInsetLeft(); }
    @SuppressWarnings("deprecation")
    private int getLegacyInsetRight(WindowInsets i) { return i.getSystemWindowInsetRight(); }

    private void applyImmersiveMode() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController ctrl = getWindow().getInsetsController();
            if (ctrl != null) {
                ctrl.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                ctrl.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            applyLegacyImmersive();
        }
    }

    @SuppressWarnings("deprecation")
    private void applyLegacyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveMode();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyImmersiveMode();
        if (scrollCapsule != null && root != null) {
            root.postDelayed(() -> {
                if (scrollCapsule != null) scrollCapsule.applyLayoutParams();
            }, 200L);
        }
        if (!modeB && ntLink != null && ntLink.isConnected()) {
            applyRotatedGuestSize();
            // Android 11+ getCurrentWindowMetrics() can lag by one frame right after rotation
            if (root != null) {
                root.postDelayed(this::applyRotatedGuestSize, 180L);
            }
        }
    }

    private void applyRotatedGuestSize() {
        if (modeB || ntLink == null || !ntLink.isConnected()) return;
        int prevW = guestW, prevH = guestH, prevDpi = guestDpi;
        recomputeGuestSize();
        if (guestW != prevW || guestH != prevH || guestDpi != prevDpi) {
            ntLink.setSize(guestW, guestH, guestDpi);
            ntLink.startProgram("pntshell.exe\tedge\t" + resolveEdgeMarginPx() + "\t" + displayPrefs.resolvedWindowsTheme(this));
        }
    }

    private int[] getPhysicalScreenSize() {
        DisplayMetrics dm = new DisplayMetrics();
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Rect b = getWindowManager().getCurrentWindowMetrics().getBounds();
            return new int[]{Math.max(640, b.width()), Math.max(400, b.height())};
        }
        getLegacyRealMetrics(dm);
        return new int[]{Math.max(640, dm.widthPixels), Math.max(400, dm.heightPixels)};
    }

    @SuppressWarnings("deprecation")
    private void getLegacyRealMetrics(DisplayMetrics dm) {
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
    }

    private void recomputeGuestSize() {
        int[] scr = getPhysicalScreenSize();
        int[] computed = displayPrefs.computeResolution(scr[0], scr[1]);
        guestW = computed[0];
        guestH = computed[1];
        guestDpi = computed[2];
    }

    private int resolveEdgeMarginPx() {
        if (displayPrefs.edgeMarginPx >= 0) return Math.min(140, displayPrefs.edgeMarginPx);
        int[] scr = getPhysicalScreenSize();
        int detectedPx = 0;
        if (Build.VERSION.SDK_INT >= 31 && root != null) {
            WindowInsets wi = root.getRootWindowInsets();
            if (wi != null) {
                android.view.RoundedCorner bl = wi.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_LEFT);
                android.view.RoundedCorner br = wi.getRoundedCorner(android.view.RoundedCorner.POSITION_BOTTOM_RIGHT);
                if (bl != null) detectedPx = Math.max(detectedPx, bl.getRadius());
                if (br != null) detectedPx = Math.max(detectedPx, br.getRadius());
            }
        }
        if (detectedPx > 0) {
            return Math.max(16, Math.min(120, Math.round(detectedPx * (guestW / (float) Math.max(1, scr[0]))) + 6));
        }
        return 32;
    }

    // ---- Floating Quick Menu & PocketNT-style Display Settings Dialog ---------------------

    private void showQuickMenu() {
        if (quickMenuDialog != null && quickMenuDialog.isShowing()) {
            quickMenuDialog.dismiss();
            return;
        }
        boolean tp = panelView != null && panelView.isTouchpadMode();
        boolean tvOn = tvServer != null && tvServer.isRunning();
        boolean keysShown = softKeyBar.getVisibility() == View.VISIBLE;
        boolean logsShown = logScroll.getVisibility() == View.VISIBLE;
        boolean isPaused = modeB ? modeBPaused : (ntLink != null && ntLink.isPaused());
        boolean flashOn = displayPrefs.cursorFlashlight;

        List<QuickControlDialog.TileItem> primary = new ArrayList<>();
        primary.add(new QuickControlDialog.TileItem(
                "Get Apps", modeB ? "Mode A" : null, QuickControlDialog.ICON_APPS,
                0xFF059669, 0xFF10B981, false, !modeB, () -> {
                    if (ntLink == null || !ntLink.isConnected()) {
                        Toast.makeText(this, "Wait for Windows to finish loading first", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    com.pocketpcx.desktop.programs.WindowsAppsCatalog.showPickerDialog(this, cmd -> ntLink.startProgram(cmd));
                }));
        primary.add(new QuickControlDialog.TileItem(
                "Keyboard", null, QuickControlDialog.ICON_KEYBOARD,
                0xFF1D4ED8, 0xFF3B82F6, false, true,
                () -> {
                    if (!modeB) { if (panelView != null) panelView.showSoftKeyboard(); }
                    else { softKeyBar.setVisibility(View.VISIBLE); toggleSoftKeyboardModeB(); }
                }));
        primary.add(new QuickControlDialog.TileItem(
                tp ? "Touchpad" : "Mouse", tp ? "ON" : null, QuickControlDialog.ICON_MOUSE,
                0xFF6D28D9, 0xFFA855F7, tp, !modeB, this::toggleTouchpad));
        primary.add(new QuickControlDialog.TileItem(
                "Display", guestW + "×" + guestH, QuickControlDialog.ICON_DISPLAY,
                0xFFC2410C, 0xFFF97316, false, true, this::showDisplaySettingsDialog));
        primary.add(new QuickControlDialog.TileItem(
                "TV Screen", tvOn ? ("● " + tvServer.getClientCount()) : null, QuickControlDialog.ICON_TV,
                0xFF0369A1, 0xFF38BDF8, tvOn, true, this::showTvConnectDialog));
        primary.add(new QuickControlDialog.TileItem(
                "Keep On", keepScreenOn ? "ON" : null, QuickControlDialog.ICON_SUN,
                0xFFB45309, 0xFFF59E0B, keepScreenOn, true, this::toggleKeepScreenOn));
        primary.add(new QuickControlDialog.TileItem(
                "Arrow & Glow", flashOn ? "GLOW" : CursorRenderer.STYLE_NAMES[Math.max(0, Math.min(7, displayPrefs.cursorStyle))],
                QuickControlDialog.ICON_CURSOR,
                0xFFBE123C, 0xFFFB7185, flashOn, !modeB, this::showCursorSettingsDialog));
        primary.add(new QuickControlDialog.TileItem(
                "PC Keys", keysShown ? "ON" : null, QuickControlDialog.ICON_KEYS,
                0xFF0F766E, 0xFF14B8A6, keysShown, true,
                () -> softKeyBar.setVisibility(keysShown ? View.GONE : View.VISIBLE)));
        primary.add(new QuickControlDialog.TileItem(
                isPaused ? "Resume PC" : "Sleep / Pause", isPaused ? "PAUSED" : null,
                QuickControlDialog.ICON_SLEEP,
                0xFF3730A3, 0xFF6366F1, isPaused, true, this::togglePause));

        List<QuickControlDialog.TileItem> more = new ArrayList<>();
        more.add(new QuickControlDialog.TileItem(
                "Scroll & Pad", displayPrefs.scrollRailEnabled ? (displayPrefs.scrollRailPadMode ? "PAD" : "RAIL") : "OFF",
                QuickControlDialog.ICON_MOUSE,
                0xFF0284C7, 0xFF38BDF8, displayPrefs.scrollRailEnabled, true, this::toggleScrollCapsule));
        more.add(new QuickControlDialog.TileItem(
                "Built-in Apps", null, QuickControlDialog.ICON_BUILTIN,
                0xFF1D4ED8, 0xFF3B82F6, false, !modeB, this::showBuiltinAppsDialog));
        more.add(new QuickControlDialog.TileItem(
                "Sound", null, QuickControlDialog.ICON_SOUND,
                0xFF047857, 0xFF10B981, false, true, this::showSoundDialog));
        String gm = gameModeLabel(displayPrefs.gameControlsMode);
        more.add(new QuickControlDialog.TileItem(
                "Game Pad", displayPrefs.gameControlsMode > 0 ? gm : null,
                QuickControlDialog.ICON_GAMEPAD,
                0xFF6D28D9, 0xFF8B5CF6, displayPrefs.gameControlsMode > 0, true, this::showGameControlsPicker));
        more.add(new QuickControlDialog.TileItem(
                "Clipboard", null, QuickControlDialog.ICON_CLIPBOARD,
                0xFF0E7490, 0xFF22D3EE, false, !modeB, this::showClipboardHistoryDialog));
        more.add(new QuickControlDialog.TileItem(
                "Run...", null, QuickControlDialog.ICON_RUN,
                0xFFC2410C, 0xFFFB923C, false, !modeB, this::showRunDialog));
        more.add(new QuickControlDialog.TileItem(
                "Reset Zoom", null, QuickControlDialog.ICON_ZOOM,
                0xFF0F766E, 0xFF2DD4BF, false, !modeB,
                () -> { if (panelView != null) panelView.resetZoom(); }));
        more.add(new QuickControlDialog.TileItem(
                logsShown ? "Hide Logs" : "Show Logs", logsShown ? "ON" : null,
                QuickControlDialog.ICON_LOGS,
                0xFF334155, 0xFF64748B, logsShown, true,
                () -> logScroll.setVisibility(logsShown ? View.GONE : View.VISIBLE)));
        String themeBadge = "light".equals(displayPrefs.theme) ? "WHITE"
                : "dark".equals(displayPrefs.theme) ? "DARK" : "AUTO";
        more.add(new QuickControlDialog.TileItem(
                "Theme", themeBadge, QuickControlDialog.ICON_THEME,
                0xFF475569, 0xFF94A3B8, !"follow".equals(displayPrefs.theme), true, this::showThemePickerDialog));
        more.add(new QuickControlDialog.TileItem(
                "Taskbar", "CENTER", QuickControlDialog.ICON_TASKBAR,
                0xFF0E7490, 0xFF22D3EE, false, !modeB, this::openTaskbarAlignMenu));
        more.add(new QuickControlDialog.TileItem(
                "Updates", "CHECK", QuickControlDialog.ICON_UPDATE,
                0xFF059669, 0xFF34D399, false, true, () -> com.pocketpcx.desktop.updates.UpdateDialog.checkAndShowIfAvailable(
                        this, com.pocketpcx.desktop.updates.GitHubUpdateChecker.getInstalledVersion(this), true)));
        more.add(new QuickControlDialog.TileItem(
                "Root Tools", "SHIZUKU", QuickControlDialog.ICON_SHIELD,
                0xFF4F46E5, 0xFF818CF8, false, true,
                () -> startActivity(new Intent(this, com.pocketpcx.desktop.ui.ShizukuPowerActivity.class))));
        more.add(new QuickControlDialog.TileItem(
                "Restart PC", null, QuickControlDialog.ICON_RESTART,
                0xFFB45309, 0xFFFBBF24, false, true, this::triggerReset));
        more.add(new QuickControlDialog.TileItem(
                "Back to Hub", null, QuickControlDialog.ICON_HOME,
                0xFF0369A1, 0xFF38BDF8, false, true, this::finish));

        String modeTag = modeB ? "Mode B (QEMU)" : "Mode A";
        boolean menuLight = "light".equals(displayPrefs.resolvedWindowsTheme(this));
        quickMenuDialog = QuickControlDialog.show(
                this,
                profile.name,
                modeTag + "  •  " + guestW + "×" + guestH + " @ " + guestDpi + " DPI",
                primary,
                more,
                this::stopAndExit,
                menuLight);
        quickMenuDialog.setOnDismissListener(d -> {
            if (quickMenuDialog == d) quickMenuDialog = null;
        });
    }

    private void openTaskbarAlignMenu() {
        if (modeB || ntLink == null) {
            Toast.makeText(this, "Available in Mode A Windows desktop.", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] options = {
                "Center Taskbar Icons  (Windows 11 style)",
                "Left Taskbar Icons  (Classic style)",
                "Open Live Taskbar Menu  (\"Icons in the middle\")"
        };
        new AlertDialog.Builder(this)
                .setTitle("Taskbar Position")
                .setItems(options, (d, which) -> {
                    if (which == 0) {
                        applyTaskbarAlignment(true);
                    } else if (which == 1) {
                        applyTaskbarAlignment(false);
                    } else {
                        openLiveTaskbarContextMenu();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void applyTaskbarAlignment(boolean center) {
        if (ntLink == null || !ntLink.isConnected()) {
            Toast.makeText(this, "Wait for Windows to finish loading first.", Toast.LENGTH_SHORT).show();
            return;
        }
        final String val = center ? "1" : "0";
        Toast.makeText(this,
                center ? "Centering taskbar icons..." : "Moving taskbar icons to the left...",
                Toast.LENGTH_SHORT).show();
        // Write real Windows 11 TaskbarAl registry key (HKCU\...\Explorer\Advanced\TaskbarAl)
        ntLink.startProgram("--no-console\treg.exe\tadd\tHKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\Advanced\t/v\tTaskbarAl\t/t\tREG_DWORD\t/d\t" + val + "\t/f");
        // Restart only pntshell.exe after reg flush; kernel host.cpp automatically relaunches it & reads TaskbarAl
        root.postDelayed(() -> {
            if (ntLink != null && ntLink.isConnected()) {
                ntLink.startProgram("--no-console\ttaskkill.exe\t/f\t/im\tpntshell.exe");
            }
        }, 500);
        // Re-apply edge margin & theme once the relaunched taskbar is up
        root.postDelayed(() -> {
            if (ntLink != null && ntLink.isConnected()) {
                ntLink.startProgram("pntshell.exe\tedge\t" + resolveEdgeMarginPx() + "\t" + displayPrefs.resolvedWindowsTheme(this));
            }
        }, 1800);
    }

    private void openLiveTaskbarContextMenu() {
        // Right-click empty taskbar area near horizontal center (clear of bottom-right floating circles)
        final float scale = guestDpi / 96f;
        final int tx = Math.max(120, guestW / 2);
        final int ty = Math.max(0, guestH - Math.max(12, Math.round(20f * scale)));
        root.postDelayed(() -> {
            if (ntLink != null) ntLink.pointer(tx, ty, 0);
        }, 200);
        root.postDelayed(() -> {
            if (ntLink != null) ntLink.pointer(tx, ty, 2);
        }, 245);
        root.postDelayed(() -> {
            if (ntLink != null) {
                ntLink.pointer(tx, ty, 0);
                Toast.makeText(this, "Tap \"Icons in the middle\" to toggle Center / Left", Toast.LENGTH_LONG).show();
            }
        }, 325);
    }

    private void showThemePickerDialog() {
        String[] labels = {"System (Auto)", "Dark Mode", "Light (White) Mode"};
        String[] values = {"follow", "dark", "light"};
        int checked = "dark".equals(displayPrefs.theme) ? 1 : ("light".equals(displayPrefs.theme) ? 2 : 0);
        new AlertDialog.Builder(this)
                .setTitle("System Theme (Menu & Windows)")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    displayPrefs.theme = values[which];
                    displayPrefs.save(this);
                    String resolved = displayPrefs.resolvedWindowsTheme(this);
                    if ("dark".equals(values[which])) {
                        UiKit.setDark(this, true);
                    } else if ("light".equals(values[which])) {
                        UiKit.setDark(this, false);
                    } else {
                        int night = getResources().getConfiguration().uiMode
                                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
                        UiKit.setDark(this, night != android.content.res.Configuration.UI_MODE_NIGHT_NO);
                    }
                    if (!modeB && ntLink != null && ntLink.isConnected()) {
                        ntLink.startProgram("pntshell.exe\tedge\t" + resolveEdgeMarginPx() + "\t" + resolved);
                    }
                    d.dismiss();
                    Toast.makeText(this, "Theme: " + labels[which], Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void toggleKeepScreenOn() {
        keepScreenOn = !keepScreenOn;
        if (keepScreenOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            Toast.makeText(this, "Screen will stay on", Toast.LENGTH_SHORT).show();
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            Toast.makeText(this, "Normal screen timeout restored", Toast.LENGTH_SHORT).show();
        }
    }

    private void showCursorSettingsDialog() {
        CursorStudioDialog.show(this, updated -> {
            displayPrefs = updated;
            if (panelView != null) panelView.applyCursorPrefs(updated);
            String fl = updated.cursorFlashlight ? (" + " + CursorRenderer.FLASH_NAMES[updated.cursorFlashColor] + " Glow") : "";
            Toast.makeText(this,
                    "Arrow: " + CursorRenderer.STYLE_NAMES[updated.cursorStyle] + " " + updated.cursorScalePct + "%" + fl,
                    Toast.LENGTH_SHORT).show();
        });
    }

    private TextView tvDialogStatusView;

    private void showTvConnectDialog() {
        if (tvServer == null || !tvServer.isRunning()) {
            tvServer = new com.pocketpcx.desktop.display.TvStreamServer(
                    new com.pocketpcx.desktop.display.TvStreamServer.FrameSource() {
                        @Override
                        public Bitmap capture(Bitmap reusable, int maxW) {
                            if (!modeB) {
                                return ntLink != null ? ntLink.snapshotFrame(reusable, maxW) : null;
                            }
                            Bitmap src = lastFrame;
                            if (src == null || src.isRecycled()) return null;
                            int w = src.getWidth(), h = src.getHeight();
                            if (w <= 0 || h <= 0) return null;
                            int outW = (maxW > 0 && w > maxW) ? maxW : w;
                            int outH = (outW == w) ? h : Math.max(1, Math.round(h * (outW / (float) w)));
                            if (reusable == null || reusable.isRecycled()
                                    || reusable.getWidth() != outW || reusable.getHeight() != outH) {
                                reusable = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
                                reusable.setHasAlpha(false);
                            }
                            Canvas c = new Canvas(reusable);
                            c.drawBitmap(src, null, new Rect(0, 0, outW, outH), null);
                            return reusable;
                        }

                        @Override
                        public long frameSeq() {
                            if (!modeB) return ntLink != null ? ntLink.getFrameSeq() : 0L;
                            return modeBFrameSeq;
                        }

                        @Override public int guestWidth() { return guestW; }
                        @Override public int guestHeight() { return guestH; }
                    },
                    new com.pocketpcx.desktop.display.TvStreamServer.InputSink() {
                        @Override
                        public void onPointer(int x, int y, int buttons) {
                            if (!modeB && ntLink != null) ntLink.pointer(x, y, buttons);
                            else if (modeB && vnc != null) new Thread(() -> vnc.sendPointer(x, y, buttons)).start();
                        }

                        @Override
                        public void onWheel(int delta) {
                            if (!modeB && ntLink != null) ntLink.wheel(delta);
                        }

                        @Override
                        public void onKey(int vk, boolean down) {
                            if (!modeB && ntLink != null) ntLink.key(vk, down);
                            else if (modeB && vnc != null) {
                                int sym = mapVkToKeysym(vk);
                                if (sym > 0) new Thread(() -> vnc.sendKey(sym, down)).start();
                            }
                        }

                        @Override
                        public void onText(String text) {
                            if (!modeB && ntLink != null) ntLink.text(text);
                            else if (modeB && vnc != null && text != null) {
                                new Thread(() -> {
                                    for (int i = 0; i < text.length(); i++) {
                                        int cp = text.charAt(i);
                                        vnc.sendKey(cp, true);
                                        vnc.sendKey(cp, false);
                                    }
                                }).start();
                            }
                        }
                    },
                    modeB ? null : soundTapSockName,
                    new com.pocketpcx.desktop.display.TvStreamServer.Listener() {
                        @Override
                        public void onClientsChanged(int count, int fps) {
                            runOnUiThread(() -> {
                                if (tvDialogStatusView != null) {
                                    tvDialogStatusView.setText(count > 0
                                            ? "● Connected (" + count + " TV)  •  " + fps + " FPS"
                                            : "Waiting for TV to connect...");
                                    tvDialogStatusView.setTextColor(count > 0 ? Color.parseColor("#22C55E") : UiKit.MUTED);
                                }
                            });
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> Toast.makeText(DesktopHostActivity.this, message, Toast.LENGTH_LONG).show());
                        }
                    }
            );
            if (!tvServer.start()) {
                tvServer = null;
                return;
            }
        } else {
            tvServer.refreshLocalIp();
        }

        final com.pocketpcx.desktop.display.TvStreamServer srv = tvServer;
        final String url = srv.getUrl();
        final boolean hasNetwork = !url.isEmpty();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 10), UiKit.dp(this, 20), UiKit.dp(this, 6));

        if (hasNetwork) {
            box.addView(UiKit.text(this, "Open in Smart TV browser (same Wi-Fi / Hotspot):", 12, UiKit.MUTED, false));
            TextView urlTv = UiKit.mono(this, url, 17, UiKit.ACCENT_ALT);
            urlTv.setPadding(0, UiKit.dp(this, 4), 0, UiKit.dp(this, 8));
            box.addView(urlTv);

            TextView pinTv = UiKit.mono(this, "PIN: " + srv.getPin(), 16, UiKit.TEXT);
            pinTv.setPadding(0, 0, 0, UiKit.dp(this, 8));
            box.addView(pinTv);
        } else {
            TextView warn = UiKit.text(this,
                    "No Wi-Fi / Hotspot IP detected.\nConnect phone & TV to the same Wi-Fi (or turn on phone Hotspot), then reopen this option.",
                    13, UiKit.WARN, false);
            warn.setPadding(0, 0, 0, UiKit.dp(this, 8));
            box.addView(warn);
        }

        int curCount = srv.getClientCount();
        tvDialogStatusView = UiKit.text(this,
                curCount > 0 ? "● Connected (" + curCount + " TV)  •  " + srv.getMeasuredFps() + " FPS"
                        : "Waiting for TV to connect...",
                12, curCount > 0 ? Color.parseColor("#22C55E") : UiKit.MUTED, true);
        box.addView(tvDialogStatusView);

        CheckBox hdCheck = makeCheck("HD quality (1080p, uses more Wi-Fi)", srv.isHdMode());
        hdCheck.setOnCheckedChangeListener((b, checked) -> srv.setHdMode(checked));
        box.addView(hdCheck);

        if (!modeB) {
            CheckBox muteCheck = makeCheck("Mute phone speaker while TV sound plays", srv.isMutePhoneWhenTvAudio());
            muteCheck.setOnCheckedChangeListener((b, checked) -> srv.setMutePhoneWhenTvAudio(checked));
            box.addView(muteCheck);

            TextView tip = UiKit.text(this, "On TV, tap 'Sound' (or press OK) once to hear audio.", 11, UiKit.MUTED, false);
            tip.setPadding(0, UiKit.dp(this, 2), 0, 0);
            box.addView(tip);
        }

        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Connect to TV")
                .setView(box)
                .setPositiveButton("Close", null)
                .setNegativeButton("Stop TV", (d, w) -> {
                    stopTvServer();
                    Toast.makeText(this, "TV Mode stopped", Toast.LENGTH_SHORT).show();
                });
        if (hasNetwork) {
            b.setNeutralButton("Copy Link", (d, w) -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("PocketPCX TV", url + "/?pin=" + srv.getPin()));
                    Toast.makeText(this, "Copied TV link with PIN", Toast.LENGTH_SHORT).show();
                }
            });
        }
        AlertDialog dlg = b.create();
        dlg.setOnDismissListener(d -> tvDialogStatusView = null);
        dlg.show();
    }

    private void stopTvServer() {
        if (tvServer != null) {
            tvServer.stop();
            tvServer = null;
        }
        tvDialogStatusView = null;
    }

    private static int mapVkToKeysym(int vk) {
        if (vk >= 'A' && vk <= 'Z') return vk + 32;
        if (vk >= '0' && vk <= '9') return vk;
        switch (vk) {
            case 0x08: return 0xff08; // Backspace
            case 0x09: return 0xff09; // Tab
            case 0x0D: return 0xff0d; // Enter
            case 0x10: return 0xffe1; // Shift
            case 0x11: return 0xffe3; // Ctrl
            case 0x12: return 0xffe9; // Alt
            case 0x1B: return 0xff1b; // Esc
            case 0x20: return 0x0020; // Space
            case 0x25: return 0xff51; // Left
            case 0x26: return 0xff52; // Up
            case 0x27: return 0xff53; // Right
            case 0x28: return 0xff54; // Down
            case 0x2E: return 0xffff; // Delete
            case 0x5B: return 0xffeb; // Win
            default: return 0;
        }
    }

    private void showBuiltinAppsDialog() {
        if (ntLink == null || !ntLink.isConnected()) {
            Toast.makeText(this, "Session not connected yet", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = {
                "File Explorer", "Command Prompt (cmd.exe)", "PowerShell",
                "Notepad", "Task Manager", "Control Panel", "Registry Editor", "Paint"
        };
        String[] cmds = {
                "explorer.exe", "cmd.exe", "powershell.exe",
                "notepad.exe", "taskmgr.exe", "control.exe", "regedit.exe", "mspaint.exe"
        };
        new AlertDialog.Builder(this)
                .setTitle("Windows Built-in Apps")
                .setItems(labels, (d, i) -> ntLink.startProgram(cmds[i]))
                .setNegativeButton("Close", null)
                .show();
    }

    private void showSoundDialog() {
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        int cur = am != null ? am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) : 0;
        int max = am != null ? Math.max(1, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)) : 1;
        int pct = (cur * 100) / max;
        boolean daemonOk = com.pocketpcx.desktop.sound.SoundEngine.hasSoundDaemon(this);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dp(this, 20), UiKit.dp(this, 10), UiKit.dp(this, 20), UiKit.dp(this, 8));
        final TextView info = UiKit.text(this,
                "Media Volume: " + pct + "%\n"
                        + "Audio Engine (libpntsound.so): " + (daemonOk ? "Ready (AAudio)" : "Missing") + "\n\n"
                        + "Note: Windows audio activates automatically when an app (Chrome, VLC, YouTube, etc.) plays sound.",
                12, UiKit.MUTED, false);
        box.addView(info);

        SeekBar vol = new SeekBar(this);
        vol.setMax(max);
        vol.setProgress(cur);
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                if (fromUser && am != null) {
                    am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, p, 0);
                    info.setText("Media Volume: " + ((p * 100) / max) + "%\n"
                            + "Audio Engine (libpntsound.so): " + (daemonOk ? "Ready (AAudio)" : "Missing") + "\n\n"
                            + "Note: Windows audio activates automatically when an app (Chrome, VLC, YouTube, etc.) plays sound.");
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        box.addView(UiKit.spacer(this, 10));
        box.addView(vol);

        new AlertDialog.Builder(this)
                .setTitle("Sound & Volume")
                .setView(box)
                .setPositiveButton("Test Speaker", (d, w) -> {
                    new Thread(() -> {
                        try {
                            android.media.ToneGenerator tg = new android.media.ToneGenerator(
                                    android.media.AudioManager.STREAM_MUSIC, 80);
                            tg.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 280);
                            Thread.sleep(350);
                            tg.release();
                        } catch (Throwable ignored) { }
                    }).start();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showDisplaySettingsDialog() {
        final int[] scr = getPhysicalScreenSize();
        final DesktopDisplayPrefs draft = DesktopDisplayPrefs.load(this);

        ScrollView sv = new ScrollView(this);
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(UiKit.dp(this, 18), UiKit.dp(this, 10), UiKit.dp(this, 18), UiKit.dp(this, 10));
        sv.addView(form);

        // Live resolution preview header
        final TextView preview = UiKit.mono(this, "", 12, UiKit.ACCENT_ALT);
        preview.setPadding(0, 0, 0, UiKit.dp(this, 8));
        form.addView(preview);

        // Orientation
        form.addView(sectionLabel("Orientation (how the desktop lies)"));
        RadioGroup orientGroup = new RadioGroup(this);
        orientGroup.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton rbLand = makeRadio("Landscape");
        RadioButton rbPort = makeRadio("Portrait");
        RadioButton rbAuto = makeRadio("Auto (phone)");
        orientGroup.addView(rbLand);
        orientGroup.addView(rbPort);
        orientGroup.addView(rbAuto);
        if ("portrait".equals(draft.orientation)) rbPort.setChecked(true);
        else if ("auto".equals(draft.orientation)) rbAuto.setChecked(true);
        else rbLand.setChecked(true);
        form.addView(orientGroup);

        // Aspect Shape
        form.addView(sectionLabel("Desktop shape"));
        RadioGroup shapeGroup = new RadioGroup(this);
        shapeGroup.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton rbScr = makeRadio("Screen");
        RadioButton rb169 = makeRadio("16:9");
        RadioButton rb1610 = makeRadio("16:10");
        RadioButton rb43 = makeRadio("4:3");
        shapeGroup.addView(rbScr);
        shapeGroup.addView(rb169);
        shapeGroup.addView(rb1610);
        shapeGroup.addView(rb43);
        if ("16:9".equals(draft.shape)) rb169.setChecked(true);
        else if ("16:10".equals(draft.shape)) rb1610.setChecked(true);
        else if ("4:3".equals(draft.shape)) rb43.setChecked(true);
        else rbScr.setChecked(true);
        form.addView(shapeGroup);

        // Render resolution scale presets + custom
        form.addView(sectionLabel("Render resolution"));
        int[] scales = {100, 75, 50, 35, 25, 0};
        String[] scaleLabels = {"Native", "75%", "50%", "35%", "25%", "Custom"};
        final List<Button> scaleBtns = new ArrayList<>();
        final LinearLayout customRow = UiKit.row(this);
        final EditText etW = new EditText(this);
        final EditText etH = new EditText(this);
        etW.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        etH.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        etW.setText(String.valueOf(draft.customW));
        etH.setText(String.valueOf(draft.customH));
        etW.setHint("Width");
        etH.setHint("Height");
        customRow.addView(etW, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        customRow.addView(UiKit.text(this, "  ×  ", 14, UiKit.MUTED, false));
        customRow.addView(etH, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        customRow.setVisibility(draft.scalePct == 0 ? View.VISIBLE : View.GONE);

        Runnable refreshPreview = () -> {
            if (draft.scalePct == 0) {
                try { draft.customW = Integer.parseInt(etW.getText().toString().trim()); } catch (NumberFormatException ignored) {}
                try { draft.customH = Integer.parseInt(etH.getText().toString().trim()); } catch (NumberFormatException ignored) {}
            }
            int[] res = draft.computeResolution(scr[0], scr[1]);
            preview.setText("Render resolution: " + res[0] + " × " + res[1] + "  @  " + res[2] + " DPI");
            for (int i = 0; i < scaleBtns.size(); i++) {
                boolean active = scales[i] == draft.scalePct;
                scaleBtns.get(i).setBackground(UiKit.pill(active ? UiKit.ACCENT : UiKit.SURFACE_ALT, 0, this));
                scaleBtns.get(i).setTextColor(active ? Color.WHITE : UiKit.TEXT);
            }
        };

        LinearLayout sRow1 = UiKit.row(this);
        LinearLayout sRow2 = UiKit.row(this);
        sRow2.setPadding(0, UiKit.dp(this, 6), 0, 0);
        for (int i = 0; i < scales.length; i++) {
            final int pct = scales[i];
            Button b = UiKit.chipButton(this, scaleLabels[i], UiKit.SURFACE_ALT, UiKit.TEXT);
            b.setTextSize(12);
            b.setOnClickListener(v -> {
                draft.scalePct = pct;
                customRow.setVisibility(pct == 0 ? View.VISIBLE : View.GONE);
                refreshPreview.run();
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 36), 1f);
            if (i % 3 != 0) blp.leftMargin = UiKit.dp(this, 6);
            scaleBtns.add(b);
            if (i < 3) sRow1.addView(b, blp);
            else sRow2.addView(b, blp);
        }
        form.addView(sRow1);
        form.addView(sRow2);
        form.addView(customRow);

        // UI Scale / DPI selector (up to 250% in 2 clean rows)
        form.addView(sectionLabel("Desktop icon & text size (DPI)"));
        int[] dpis = {0, 96, 120, 144, 168, 192, 216, 240};
        String[] dpiLabels = {"Auto", "100%", "125%", "150%", "175%", "200%", "225%", "250%"};
        final List<Button> dpiBtns = new ArrayList<>();
        LinearLayout dRow1 = UiKit.row(this);
        LinearLayout dRow2 = UiKit.row(this);
        dRow2.setPadding(0, UiKit.dp(this, 4), 0, 0);
        for (int i = 0; i < dpis.length; i++) {
            final int dv = dpis[i];
            Button b = UiKit.chipButton(this, dpiLabels[i], UiKit.SURFACE_ALT, UiKit.TEXT);
            b.setMinWidth(0);
            b.setMinimumWidth(0);
            b.setTextSize(11);
            b.setPadding(UiKit.dp(this, 6), UiKit.dp(this, 4), UiKit.dp(this, 6), UiKit.dp(this, 4));
            b.setOnClickListener(v -> {
                draft.dpiMode = dv;
                for (int j = 0; j < dpiBtns.size(); j++) {
                    boolean act = dpis[j] == draft.dpiMode;
                    dpiBtns.get(j).setBackground(UiKit.pill(act ? UiKit.ACCENT : UiKit.SURFACE_ALT, 0, this));
                    dpiBtns.get(j).setTextColor(act ? Color.WHITE : UiKit.TEXT);
                }
                refreshPreview.run();
            });
            boolean initAct = dv == draft.dpiMode;
            b.setBackground(UiKit.pill(initAct ? UiKit.ACCENT : UiKit.SURFACE_ALT, 0, this));
            b.setTextColor(initAct ? Color.WHITE : UiKit.TEXT);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(0, UiKit.dp(this, 34), 1f);
            if (i % 4 > 0) dlp.leftMargin = UiKit.dp(this, 4);
            dpiBtns.add(b);
            (i < 4 ? dRow1 : dRow2).addView(b, dlp);
        }
        form.addView(dRow1);
        form.addView(dRow2);

        orientGroup.setOnCheckedChangeListener((g, cid) -> {
            draft.orientation = cid == rbPort.getId() ? "portrait" : cid == rbAuto.getId() ? "auto" : "landscape";
            refreshPreview.run();
        });
        shapeGroup.setOnCheckedChangeListener((g, cid) -> {
            draft.shape = cid == rb169.getId() ? "16:9" : cid == rb1610.getId() ? "16:10" : cid == rb43.getId() ? "4:3" : "screen";
            refreshPreview.run();
        });

        // Theme
        form.addView(sectionLabel("Windows theme"));
        RadioGroup themeGroup = new RadioGroup(this);
        themeGroup.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton tFollow = makeRadio("Follow Android");
        RadioButton tLight = makeRadio("Light");
        RadioButton tDark = makeRadio("Dark");
        themeGroup.addView(tFollow);
        themeGroup.addView(tLight);
        themeGroup.addView(tDark);
        if ("light".equals(draft.theme)) tLight.setChecked(true);
        else if ("dark".equals(draft.theme)) tDark.setChecked(true);
        else tFollow.setChecked(true);
        themeGroup.setOnCheckedChangeListener((g, cid) ->
                draft.theme = cid == tLight.getId() ? "light" : cid == tDark.getId() ? "dark" : "follow");
        form.addView(themeGroup);

        // Pointer speed slider (0.5x .. 2.5x)
        final TextView speedLabel = sectionLabel(String.format(Locale.US, "Pointer speed: %.2f×", draft.pointerSpeed));
        form.addView(speedLabel);
        SeekBar speedSeek = new SeekBar(this);
        speedSeek.setMax(20); // 0.50 + i * 0.10
        speedSeek.setProgress(Math.max(0, Math.min(20, Math.round((draft.pointerSpeed - 0.5f) * 10f))));
        speedSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                draft.pointerSpeed = 0.5f + p * 0.1f;
                speedLabel.setText(String.format(Locale.US, "Pointer speed: %.2f×", draft.pointerSpeed));
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        form.addView(speedSeek);

        // Floating control icon size slider (32..68 dp)
        final TextView iconSizeLabel = sectionLabel("Floating icon size (⌨ 🖱 ≡): " + draft.floatingIconDp + " dp");
        form.addView(iconSizeLabel);
        SeekBar iconSizeSeek = new SeekBar(this);
        iconSizeSeek.setMax(36); // 32 + p
        iconSizeSeek.setProgress(Math.max(0, Math.min(36, draft.floatingIconDp - 32)));
        iconSizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                draft.floatingIconDp = 32 + p;
                iconSizeLabel.setText("Floating icon size (⌨ 🖱 ≡): " + draft.floatingIconDp + " dp");
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        form.addView(iconSizeSeek);

        // Taskbar corner margin slider (0 = Auto rounded-corner detection, 1..140 px)
        final TextView edgeLabel = sectionLabel(draft.edgeMarginPx < 0
                ? "Taskbar corner margin: Auto"
                : "Taskbar corner margin: " + draft.edgeMarginPx + " px");
        form.addView(edgeLabel);
        SeekBar edgeSeek = new SeekBar(this);
        edgeSeek.setMax(140);
        edgeSeek.setProgress(draft.edgeMarginPx < 0 ? 0 : Math.min(140, draft.edgeMarginPx));
        edgeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                draft.edgeMarginPx = (p == 0) ? -1 : p;
                edgeLabel.setText(draft.edgeMarginPx < 0
                        ? "Taskbar corner margin: Auto"
                        : "Taskbar corner margin: " + draft.edgeMarginPx + " px");
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        form.addView(edgeSeek);

        final AlertDialog[] dispRef = new AlertDialog[1];
        if (!modeB) {
            Button tbCenterBtn = UiKit.secondaryButton(this, "Center / Left Taskbar Icons (Taskbar Menu)");
            tbCenterBtn.setOnClickListener(v -> {
                if (dispRef[0] != null) dispRef[0].dismiss();
                openTaskbarAlignMenu();
            });
            form.addView(tbCenterBtn);
        }

        // Checkboxes (matching PocketNT display settings)
        CheckBox cbSmooth = makeCheck("Smooth scaling when zoomed", draft.smoothScale);
        CheckBox cbStretch = makeCheck("Stretch picture over whole screen", draft.stretch);
        CheckBox cbZoom = makeCheck("Zoom with two fingers", draft.zoomTwoFinger);
        CheckBox cbThree = makeCheck("Three-finger tap opens menu", draft.threeFingerMenu);
        CheckBox cbCutout = makeCheck("Keep clear of camera, corners & gesture bar", draft.clearCutout);
        form.addView(cbSmooth);
        form.addView(cbStretch);
        form.addView(cbZoom);
        form.addView(cbThree);
        form.addView(cbCutout);

        refreshPreview.run();

        String orientTitle = "portrait".equals(displayPrefs.orientation) ? "Portrait"
                : "auto".equals(displayPrefs.orientation) ? "Auto" : "Landscape";
        dispRef[0] = new AlertDialog.Builder(this)
                .setTitle("Display  •  " + orientTitle)
                .setView(sv)
                .setPositiveButton("Apply", (d, w) -> {
                    draft.smoothScale = cbSmooth.isChecked();
                    draft.stretch = cbStretch.isChecked();
                    draft.zoomTwoFinger = cbZoom.isChecked();
                    draft.threeFingerMenu = cbThree.isChecked();
                    draft.clearCutout = cbCutout.isChecked();
                    if (draft.scalePct == 0) {
                        try { draft.customW = Integer.parseInt(etW.getText().toString().trim()); } catch (NumberFormatException ignored) {}
                        try { draft.customH = Integer.parseInt(etH.getText().toString().trim()); } catch (NumberFormatException ignored) {}
                    }
                    draft.save(this);
                    displayPrefs = draft;
                    setRequestedOrientation(displayPrefs.requestedAndroidOrientation());
                    if (Build.VERSION.SDK_INT >= 28) {
                        WindowManager.LayoutParams lp = getWindow().getAttributes();
                        lp.layoutInDisplayCutoutMode = displayPrefs.clearCutout
                                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                        getWindow().setAttributes(lp);
                    }
                    root.requestApplyInsets();
                    applyPanelPrefs();
                    applyFloatingButtonSize();
                    recomputeGuestSize();
                    if (!modeB && ntLink != null && ntLink.isConnected()) {
                        ntLink.setSize(guestW, guestH, guestDpi);
                        ntLink.startProgram("pntshell.exe\tedge\t" + resolveEdgeMarginPx() + "\t" + displayPrefs.resolvedWindowsTheme(this));
                        if (root != null) root.postDelayed(this::applyRotatedGuestSize, 220L);
                    }
                    Toast.makeText(this, "Applied: " + guestW + "×" + guestH + " @ " + guestDpi + " DPI",
                            Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private TextView sectionLabel(String s) {
        TextView tv = UiKit.text(this, s, 12, UiKit.MUTED, true);
        tv.setPadding(0, UiKit.dp(this, 10), 0, UiKit.dp(this, 4));
        return tv;
    }

    private RadioButton makeRadio(String label) {
        RadioButton rb = new RadioButton(this);
        rb.setText(label);
        rb.setTextSize(12);
        rb.setTextColor(UiKit.TEXT);
        return rb;
    }

    private CheckBox makeCheck(String label, boolean checked) {
        CheckBox cb = new CheckBox(this);
        cb.setText(label);
        cb.setTextSize(13);
        cb.setTextColor(UiKit.TEXT);
        cb.setChecked(checked);
        return cb;
    }

    // ---- Soft Keys Bar --------------------------------------------------------------------

    private void buildSoftKeyBar() {
        softKeyBar.removeAllViews();
        latchButtons.clear();
        latchVks.clear();

        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = UiKit.row(this);

        if (!modeB) {
            String[] labels = {"KBD", "ESC", "TAB", "CTRL", "ALT", "WIN", "SHF", "ENT", "←", "↑", "↓", "→", "C+A+D", "✕"};
            int[] vks = {
                    -2, PocketNtPanelView.VK_ESCAPE, PocketNtPanelView.VK_TAB,
                    PocketNtPanelView.VK_CONTROL, PocketNtPanelView.VK_MENU,
                    PocketNtPanelView.VK_LWIN, PocketNtPanelView.VK_SHIFT,
                    PocketNtPanelView.VK_RETURN, PocketNtPanelView.VK_LEFT,
                    PocketNtPanelView.VK_UP, PocketNtPanelView.VK_DOWN,
                    PocketNtPanelView.VK_RIGHT, -1, -3
            };
            for (int i = 0; i < labels.length; i++) {
                final int vk = vks[i];
                Button kb = makeCompactKey(labels[i], vk == -3 ? UiKit.ERR : UiKit.SURFACE_ALT);
                if (vk == PocketNtPanelView.VK_CONTROL || vk == PocketNtPanelView.VK_MENU
                        || vk == PocketNtPanelView.VK_LWIN || vk == PocketNtPanelView.VK_SHIFT) {
                    latchButtons.add(kb);
                    latchVks.add(vk);
                }
                kb.setOnClickListener(v -> {
                    if (vk == -3) { softKeyBar.setVisibility(View.GONE); return; }
                    if (panelView == null) return;
                    if (vk == -2) panelView.showSoftKeyboard();
                    else if (vk == -1) panelView.sendCtrlAltDel();
                    else if (vk == PocketNtPanelView.VK_CONTROL || vk == PocketNtPanelView.VK_MENU
                            || vk == PocketNtPanelView.VK_LWIN || vk == PocketNtPanelView.VK_SHIFT) {
                        panelView.toggleLatch(vk);
                    } else if (ntLink != null) {
                        ntLink.press(vk);
                        panelView.clearLatches();
                    }
                });
                row.addView(kb);
            }
        } else {
            String[] labels = {"KBD", "ESC", "TAB", "CTRL", "ALT", "WIN", "SPC", "BKSP", "ENT", "←", "↑", "↓", "→", "C+A+D", "✕"};
            int[] keysyms = {-2, 0xff1b, 0xff09, 0xffe3, 0xffe9, 0xffeb, 0x0020, 0xff08, 0xff0d, 0xff51, 0xff52, 0xff54, 0xff53, -1, -3};
            for (int i = 0; i < labels.length; i++) {
                final int sym = keysyms[i];
                Button kb = makeCompactKey(labels[i], sym == -3 ? UiKit.ERR : UiKit.SURFACE_ALT);
                kb.setOnClickListener(v -> {
                    if (sym == -3) { softKeyBar.setVisibility(View.GONE); return; }
                    if (sym == -2) { toggleSoftKeyboardModeB(); return; }
                    if (sym == 0xffe3) {
                        modeBCtrlLatch = !modeBCtrlLatch;
                        kb.setBackground(UiKit.chipButton(this, "", modeBCtrlLatch ? UiKit.ACCENT : UiKit.SURFACE_ALT, Color.WHITE).getBackground());
                        return;
                    }
                    if (sym == 0xffe9) {
                        modeBAltLatch = !modeBAltLatch;
                        kb.setBackground(UiKit.chipButton(this, "", modeBAltLatch ? UiKit.ACCENT : UiKit.SURFACE_ALT, Color.WHITE).getBackground());
                        return;
                    }
                    sendKeySymModeB(sym);
                });
                row.addView(kb);
            }
        }
        hsv.addView(row);
        softKeyBar.addView(hsv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private Button makeCompactKey(String label, int bg) {
        Button b = UiKit.chipButton(this, label, bg, Color.WHITE);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setTextSize(11);
        b.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 6), UiKit.dp(this, 10), UiKit.dp(this, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 32));
        lp.rightMargin = UiKit.dp(this, 4);
        b.setLayoutParams(lp);
        return b;
    }

    private void refreshLatchButtons() {
        if (panelView == null) return;
        for (int i = 0; i < latchButtons.size(); i++) {
            boolean on = panelView.isLatched(latchVks.get(i));
            latchButtons.get(i).setBackground(UiKit.pill(on ? UiKit.ACCENT : UiKit.SURFACE_ALT, 0, this));
        }
    }

    private void toggleTouchpad() {
        if (panelView == null) return;
        boolean next = !panelView.isTouchpadMode();
        panelView.setTouchpadMode(next);
        displayPrefs.startInTouchpad = next;
        displayPrefs.save(this);
        updateMouseFabVisual();
        Toast.makeText(this, next ? "Mouse / Touchpad ON" : "Direct Touch ON", Toast.LENGTH_SHORT).show();
    }

    private void showRunDialog() {
        if (ntLink == null || !ntLink.isConnected()) {
            Toast.makeText(this, "Session not connected yet", Toast.LENGTH_SHORT).show();
            return;
        }
        EditText input = new EditText(this);
        input.setHint("e.g. cmd.exe or explorer.exe or C:\\path\\app.exe");
        input.setSingleLine(true);
        new AlertDialog.Builder(this)
                .setTitle("Run Program")
                .setView(input)
                .setPositiveButton("Run", (d, w) -> {
                    String cmd = input.getText().toString().trim();
                    if (!cmd.isEmpty() && ntLink != null) {
                        ntLink.startProgram(cmd);
                        appendLog("[Run] " + cmd);
                    }
                })
                .setNeutralButton("Sync Clipboard", (d, w) -> pushAndroidClipboard())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pushAndroidClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || ntLink == null) return;
        ClipData cd = cm.getPrimaryClip();
        if (cd != null && cd.getItemCount() > 0 && cd.getItemAt(0).getText() != null) {
            ntLink.clipboard(cd.getItemAt(0).getText().toString());
            Toast.makeText(this, "Clipboard sent to Windows", Toast.LENGTH_SHORT).show();
        }
    }

    private void togglePause() {
        if (!modeB) {
            if (ntLink == null || !ntLink.isConnected()) return;
            boolean targetPause = !ntLink.isPaused();
            boolean ok = ntLink.signalGroup(targetPause);
            if (ok) {
                setBootChip(targetPause ? "Paused" : null);
                Toast.makeText(this, targetPause ? "PC Paused" : "PC Resumed", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Pause unavailable", Toast.LENGTH_SHORT).show();
            }
        } else if (qmp != null) {
            boolean targetPause = !modeBPaused;
            new Thread(() -> {
                if (targetPause) qmp.pause();
                else qmp.resume();
                modeBPaused = targetPause;
                runOnUiThread(() -> setBootChip(targetPause ? "Paused" : null));
            }).start();
        }
    }

    private void triggerReset() {
        if (!modeB) {
            new AlertDialog.Builder(this)
                    .setTitle("Restart PC?")
                    .setPositiveButton("Restart", (d, w) -> {
                        stopEnginesOnly();
                        stopping = false;
                        shellIsReady = false;
                        logScroll.setVisibility(View.VISIBLE);
                        startModeA();
                    })
                    .setNegativeButton("Cancel", null)
                    .show();
        } else if (qmp != null) {
            new Thread(() -> {
                qmp.reset();
                appendLog("[QMP] System reset requested.");
            }).start();
        }
    }

    private void setBootChip(String text) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || bootChip == null) return;
            if (text == null || text.isEmpty()) {
                bootChip.setVisibility(View.GONE);
            } else {
                bootChip.setText(text);
                bootChip.setVisibility(View.VISIBLE);
            }
        });
    }

    private void appendLog(String line) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || consoleLog == null || logScroll == null) return;
            if (consoleLog.length() > 12000) {
                CharSequence cur = consoleLog.getText();
                consoleLog.setText(cur.subSequence(cur.length() - 6000, cur.length()));
            }
            consoleLog.append(line + "\n");
            logScroll.post(() -> {
                if (!isFinishing() && !isDestroyed() && logScroll != null) {
                    logScroll.fullScroll(View.FOCUS_DOWN);
                }
            });
        });
    }

    private void showCenterAction(String text, View.OnClickListener onClick) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed() || actionCtaBtn == null) return;
            actionCtaBtn.setText(text);
            actionCtaBtn.setOnClickListener(onClick);
            actionCtaBtn.setVisibility(View.VISIBLE);
        });
    }

    // ---- Mode A (PocketNT) ----------------------------------------------------------------

    private void deployGuestAssetsIfNeeded(File rootfs) {
        int updated = 0;
        for (String[] entry : MODE_A_GUEST_ASSETS) {
            String assetName = entry[0];
            File target = new File(rootfs, "Windows/" + entry[1]);
            File parent = target.getParentFile();
            if (parent == null || !parent.isDirectory()) continue;
            File tmp = new File(parent, target.getName() + ".new");
            try (InputStream in = getAssets().open(assetName)) {
                byte[] bytes = readAllBytes(in);
                if (target.isFile() && target.length() == bytes.length
                        && Arrays.equals(bytes, readFileBytes(target))) {
                    continue;
                }
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    fos.write(bytes);
                }
                if (!tmp.renameTo(target)) {
                    tmp.delete();
                    throw new IOException("rename failed: " + target.getName());
                }
                updated++;
            } catch (Throwable t) {
                if (tmp.exists()) tmp.delete();
                appendLog("[assets] Skip " + assetName + " -> " + entry[1] + ": " + t.getMessage());
            }
        }
        if (updated > 0) appendLog("[assets] Updated " + updated + " guest components.");
    }

    private static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static byte[] readFileBytes(File f) throws IOException {
        try (FileInputStream fis = new FileInputStream(f)) {
            return readAllBytes(fis);
        }
    }

    private void startModeA() {
        long pageSize = 4096;
        try {
            pageSize = Os.sysconf(OsConstants._SC_PAGESIZE);
        } catch (Throwable ignored) { }
        if (pageSize != 4096) {
            setBootChip("Mode A unsupported (" + (pageSize / 1024) + " KB pages)");
            appendLog("[INCOMPATIBLE] Kernel uses " + (pageSize / 1024) + " KB pages. Mode A requires 4 KB.");
            showCenterAction("Open Engine Manager (Mode B / QEMU) →", v -> {
                startActivity(new Intent(this, EngineManagerActivity.class));
                finish();
            });
            return;
        }

        File kernel = SandboxPaths.nativeBin(this, "libpocketnt.so");
        File rootfs = SandboxPaths.rootfsDir(this);
        File ntdll = new File(rootfs, "Windows/System32/ntdll.dll");

        if (!kernel.exists() || !kernel.canExecute()) {
            setBootChip("Mode A kernel missing");
            appendLog("[ERROR] libpocketnt.so missing from nativeLibraryDir.");
            return;
        }
        if (!ntdll.exists()) {
            setBootChip("Setup required");
            appendLog("[SETUP REQUIRED] No Windows 11 ARM64 rootfs found.");
            showCenterAction("Download Windows 11 / 10 OS Image →", v -> {
                startActivity(new Intent(this, OsDownloadHubActivity.class));
                finish();
            });
            return;
        }
        File explorer = new File(rootfs, "Windows/explorer.exe");
        if (!explorer.isFile()) {
            setBootChip("Full Windows missing (PE detected)");
            appendLog("[INCOMPLETE INSTALL] Windows PE / Setup was installed instead of Home or Pro (Windows/explorer.exe missing).");
            showCenterAction("Install Windows 11 Home / Pro →", v -> {
                startActivity(new Intent(this, OsDownloadHubActivity.class));
                finish();
            });
            return;
        }

        deployGuestAssetsIfNeeded(rootfs);
        final File shellExe = new File(rootfs, "Windows/System32/pntshell.exe");
        final File logFile = new File(SandboxPaths.logsDir(this), "pocketnt.log");
        try {
            File prevLog = new File(SandboxPaths.logsDir(this), "pocketnt.prev.log");
            if (prevLog.exists()) prevLog.delete();
            if (logFile.exists()) logFile.renameTo(prevLog);
        } catch (Throwable ignored) { }

        String socketName = "pocketpcx." + android.os.Process.myPid() + "." + System.nanoTime();
        boolean forceSoftwareGpu = "SOFTWARE".equalsIgnoreCase(profile.graphicsMode);
        if (!forceSoftwareGpu && "AUTO".equalsIgnoreCase(profile.graphicsMode)) {
            GpuEngine.Status gs = GpuEngine.probe(this);
            if (!gs.vulkanAvailable || gs.isSoftwareRenderer) {
                forceSoftwareGpu = true;
                appendLog("[GPU] Software fallback active (POCKETNT_GPU=0).");
            }
        }
        final boolean disableGpu = forceSoftwareGpu;
        final String shellTheme = displayPrefs.resolvedWindowsTheme(this);
        shellLaunchSent = false;
        logTailRunning = true;
        shellIsReady = false;

        runOnUiThread(() -> getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
        PcSessionService.startSession(this, profile.name, "MODE_A_POCKETNT");
        setBootChip("Starting Windows " + guestW + "×" + guestH + "...");
        appendLog("[Mode A] " + guestW + "×" + guestH + " @ " + guestDpi + " DPI (" + shellTheme + ")");

        // Tail pocketnt.log live (throttle heavily once desktop is live and log drawer is hidden)
        new Thread(() -> {
            long offset = 0;
            while (logTailRunning && !stopping) {
                try {
                    if (shellIsReady && logScroll.getVisibility() != View.VISIBLE) {
                        Thread.sleep(2500);
                        continue;
                    }
                    if (logFile.isFile() && logFile.length() > offset) {
                        try (RandomAccessFile raf = new RandomAccessFile(logFile, "r")) {
                            raf.seek(offset);
                            String line;
                            int batch = 0;
                            while ((line = raf.readLine()) != null && batch < 40) {
                                appendLog(line.replaceAll("(?i)Pocket[ _-]?NT", "PocketPCX"));
                                batch++;
                            }
                            offset = raf.getFilePointer();
                        }
                    }
                    Thread.sleep(400);
                } catch (InterruptedException e) {
                    break;
                } catch (Throwable ignored) {
                    try { Thread.sleep(600); } catch (InterruptedException e) { break; }
                }
            }
        }, "PocketPCX-LogTail").start();

        ntLink = new PocketNtLink(socketName, guestW, guestH, guestDpi, new PocketNtLink.Listener() {
            @Override
            public void onConnected() {
                if (!shellLaunchSent && ntLink != null) {
                    shellLaunchSent = true;
                    String shellCmd = shellExe.isFile()
                            ? "pntshell.exe\tedge\t" + resolveEdgeMarginPx() + "\t" + shellTheme
                            : "notepad.exe";
                    ntLink.startProgram(shellCmd);
                    ntLink.focus();
                }
                setBootChip("Loading desktop...");
            }

            @Override
            public void onFrame(Bitmap frame, int width, int height) {
                guestW = width;
                guestH = height;
                if (panelView != null) panelView.showFrame(frame, width, height);
            }

            @Override
            public void onCursor(int x, int y, int buttons) {
                if (panelView != null) panelView.setCursor(x, y, buttons);
            }

            @Override
            public void onTouchKind(boolean drags, int x, int y) {
                if (panelView != null) panelView.setTouchKind(drags);
            }

            @Override
            public void onPointerShape(int shape) {
                if (panelView != null) panelView.setPointerShape(shape);
            }

            @Override
            public void onCaret(Rect caret, Rect window) {
                if (panelView != null) panelView.setCaret(caret);
            }

            @Override
            public void onShellReady() {
                shellIsReady = true;
                runOnUiThread(() -> {
                    bootChip.setVisibility(View.GONE);
                    logScroll.setVisibility(View.GONE);
                    applyImmersiveMode();
                });
            }

            @Override
            public void onMenuRequested() {
                // Taskbar ≡ button inside Windows opens the exact same PocketPCX Quick Control Hub
                runOnUiThread(DesktopHostActivity.this::showQuickMenu);
            }

            @Override
            public void onClipboard(String text) {
                runOnUiThread(() -> {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("PocketPCX", text));
                });
            }

            @Override
            public void onStayAwake(boolean on) {
                runOnUiThread(() -> {
                    keepScreenOn = on;
                    if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
            }

            @Override
            public void onEnded(boolean restart) {
                appendLog("[Session] Ended (restart=" + restart + ").");
                if (restart && !stopping) {
                    runOnUiThread(() -> {
                        stopEnginesOnly();
                        stopping = false;
                        startModeA();
                    });
                }
            }

            @Override
            public void onLost() {
                if (!stopping) {
                    appendLog("[Session] Connection lost.");
                    setBootChip("Disconnected");
                }
            }
        });
        if (panelView != null) panelView.attach(ntLink, guestDpi);

        new Thread(() -> {
            try {
                List<String> cmd = new ArrayList<>();
                cmd.add(kernel.getAbsolutePath());
                cmd.add("--root");
                cmd.add(rootfs.getAbsolutePath());
                cmd.add("--drive");
                cmd.add("D=" + SandboxPaths.sharedDDir(this).getAbsolutePath() + "=Phone");
                cmd.add("--log");
                cmd.add(logFile.getAbsolutePath());
                cmd.add("-v");
                cmd.add("--no-console");
                cmd.add("--session");
                cmd.add(socketName);

                ProcessBuilder pb = new ProcessBuilder(cmd)
                        .directory(getFilesDir())
                        .redirectErrorStream(true);
                pb.environment().put("TMPDIR", getCacheDir().getAbsolutePath());
                pb.environment().put("POCKETNT_SCREEN_SIZE", guestW + "x" + guestH);
                pb.environment().put("POCKETNT_PRIVATE_GROUP", "1");
                pb.environment().put("POCKETNT_DPI", String.valueOf(guestDpi));
                pb.environment().put("POCKETNT_LOG_LIMIT",
                        com.pocketpcx.desktop.oobe.WindowsOobePrefs.isLocalLogsEnabled(this) ? "2000000" : "250000");
                pb.environment().put("POCKETNT_LOGTIME", "1");
                String oobeTz = com.pocketpcx.desktop.oobe.WindowsOobePrefs.getTimezoneId(this);
                String oobeKb = com.pocketpcx.desktop.oobe.WindowsOobePrefs.getKeyboardKlid(this);
                String oobeUser = com.pocketpcx.desktop.oobe.WindowsOobePrefs.getDisplayUsername(this);
                if (oobeTz != null && !oobeTz.isEmpty()) pb.environment().put("TZ", oobeTz);
                if (oobeKb != null && !oobeKb.isEmpty()) pb.environment().put("POCKETNT_KEYBOARD", oobeKb);
                if (oobeUser != null && !oobeUser.isEmpty()) pb.environment().put("POCKETPCX_USERNAME", oobeUser);
                soundTapSockName = "pocketpcx.audio." + android.os.Process.myPid() + "." + System.nanoTime();
                pb.environment().put("POCKETPCX_SOUND_TAP", soundTapSockName);
                if (disableGpu) pb.environment().put("POCKETNT_GPU", "0");
                String customVk = com.pocketpcx.desktop.gpu.CustomVulkanDriverManager.getActiveDriverPath(this);
                if (!customVk.isEmpty()) {
                    pb.environment().put("POCKETNT_VK_DRIVER", customVk);
                }

                final Process proc = pb.start();
                activeProc = proc;
                final PocketNtLink linkRef = ntLink;
                PcSessionService.bindProcess(proc, profile.name, "MODE_A_POCKETNT",
                        () -> { if (linkRef != null) linkRef.signalGroup(true); },
                        () -> { if (linkRef != null) linkRef.signalGroup(false); },
                        this::stopAndExit);
                try (BufferedReader r = new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (stopping || proc != activeProc) break;
                        appendLog(line);
                    }
                }
                int rc = proc.waitFor();
                if (!stopping && proc == activeProc) {
                    appendLog("[Mode A] Kernel exited (" + rc + ")");
                    PcSessionService.markStopped(this, "exit " + rc);
                    setBootChip("Exited (" + rc + ")");
                }
            } catch (Throwable t) {
                if (!stopping && activeProc != null) {
                    appendLog("[ERROR] " + t.getMessage());
                    PcSessionService.markStopped(this, t.getMessage());
                    setBootChip("Error");
                }
            }
        }, "PocketPCX-ModeA").start();
    }

    // ---- Mode B (QEMU) --------------------------------------------------------------------

    private void startModeB() {
        appendLog("[Mode B] Preparing QEMU command...");
        if (!SandboxPaths.hasQemuBinary(this, profile.guestArch)) {
            setBootChip("QEMU binary missing");
            appendLog("[Mode B] QEMU (" + profile.guestArch + ") was not found.");
            appendLog("• Windows 11 ARM64? Use Mode A on Home (native speed, no QEMU needed).");
            appendLog("• Check Engine Manager for bundled libqemu-system-*.so status.");
            showCenterAction("Open Engine Manager →", v -> {
                startActivity(new Intent(this, EngineManagerActivity.class));
                finish();
            });
            return;
        }

        // Log concise launch summary & honest speed guidance
        appendLog("[Mode B] " + QemuLauncher.summarize(this, profile));
        appendLog("[Mode B] Note: Software TCG emulation is slower than Mode A. Use Mode A for Windows 11 ARM64 apps; Mode B for Linux/FreeDOS/x86 ISOs.");
        boolean hasIso = profile.isoPath != null && !profile.isoPath.isEmpty() && new File(profile.isoPath).isFile();
        boolean hasDisk = QemuLauncher.isValidDiskFile(profile.diskPath);
        if (profile.diskPath != null && !profile.diskPath.trim().isEmpty() && !hasDisk) {
            appendLog("[Mode B] Ignoring invalid disk file (" + new File(profile.diskPath).getName() + ") — only .qcow2/.raw/.img/.vhd/.vhdx disks are valid.");
        }
        if (!hasIso && !hasDisk) {
            appendLog("[Mode B] No ISO or disk attached — booting SeaBIOS / UEFI screen.");
            appendLog("• Tip: Kali Linux 2026.4 ARM64 (583 MB) is available in OS Download Hub (real root inside QEMU).");
            showCenterAction("Download Kali Linux / OS Hub →", v -> {
                startActivity(new Intent(this, OsDownloadHubActivity.class));
                finish();
            });
        }

        lastFrame = null;
        modeBFrameSeq = 0L;
        PcSessionService.startSession(this, profile.name, "MODE_B_QEMU");
        setBootChip("Extracting firmware...");
        new Thread(() -> {
            final File qemuLog = QemuLauncher.logFile(this, profile);
            try {
                if (activeProc != null) {
                    try { activeProc.destroy(); } catch (Throwable ignored) {}
                    activeProc = null;
                }
                final Process proc = QemuLauncher.launch(this, profile);
                activeProc = proc;
                setBootChip("Starting QEMU VM...");

                // Start live qemu_<id>.log tailer so warnings/errors appear immediately on screen
                logTailRunning = true;
                new Thread(() -> tailQemuLog(qemuLog), "PocketPCX-QemuLog").start();

                qmp = new QmpClient("127.0.0.1", QemuLauncher.QMP_PORT);
                PcSessionService.bindProcess(proc, profile.name, "MODE_B_QEMU",
                        () -> { if (qmp != null) qmp.pause(); },
                        () -> { if (qmp != null) qmp.resume(); },
                        () -> {
                            if (qmp != null) qmp.quit();
                            proc.destroy();
                        });

                // Start VNC/RFB immediately with retry loop so we never miss the first BIOS/OS frame
                boolean isArmGuest = profile.guestArch != null
                        && (profile.guestArch.contains("arm64") || profile.guestArch.contains("aarch64"));
                setBootChip(isArmGuest ? "Booting ARM64 UEFI (20–60s)..." : "Connecting display...");
                vnc = new VncClient("127.0.0.1", QemuLauncher.VNC_PORT, new VncClient.Listener() {
                    @Override public void onConnected(int w, int h, String name) {
                        guestW = w;
                        guestH = h;
                        appendLog("[RFB] Connected (" + w + "×" + h + (name != null && !name.isEmpty() ? " • " + name : "") + ")");
                        runOnUiThread(() -> {
                            bootChip.setVisibility(View.GONE);
                            logScroll.setVisibility(View.GONE);
                        });
                    }
                    @Override public void onFrame(Bitmap bmp) {
                        lastFrame = bmp;
                        modeBFrameSeq++;
                        drawFrameModeB(bmp);
                    }
                    @Override public void onDisconnected(String reason) {
                        if (!stopping) {
                            appendLog("[RFB] Disconnected: " + reason);
                        }
                    }
                });
                vnc.setRetryPolicy(() -> !stopping && proc == activeProc && proc.isAlive());
                vnc.start();

                // Retry QMP connection cleanly while QEMU finishes TCG/firmware initialization
                new Thread(() -> {
                    boolean qmpOk = false;
                    long deadline = System.currentTimeMillis() + 75_000L;
                    while (!stopping && proc == activeProc && proc.isAlive() && System.currentTimeMillis() < deadline) {
                        if (qmp != null && qmp.connect(1200)) {
                            qmpOk = true;
                            break;
                        }
                        try { Thread.sleep(450L); } catch (InterruptedException e) { break; }
                    }
                    if (!stopping && proc == activeProc) {
                        appendLog("[QMP] " + (qmpOk && qmp != null ? "Connected (" + qmp.queryStatus() + ")" : "Not ready (check QEMU log below)"));
                    }
                }, "PocketPCX-QmpInit").start();

                int rc = proc.waitFor();
                logTailRunning = false;
                if (!stopping && proc == activeProc) {
                    dumpQemuLogTail(qemuLog, 20);
                    String reason = explainQemuExitCode(rc);
                    appendLog("[Mode B] QEMU exited (" + rc + ")" + (reason.isEmpty() ? "" : " — " + reason));
                    setBootChip("VM exited (" + rc + ")");
                    PcSessionService.markStopped(this, "exit " + rc);
                }
            } catch (Throwable t) {
                logTailRunning = false;
                if (!stopping) {
                    appendLog("[ERROR] Mode B: " + t.getMessage());
                    dumpQemuLogTail(qemuLog, 20);
                    setBootChip("Mode B Error");
                    PcSessionService.markStopped(this, t.getMessage());
                }
            }
        }, "PocketPCX-ModeB").start();
    }

    private void tailQemuLog(File logFile) {
        long pos = 0L;
        while (logTailRunning && !stopping) {
            try {
                if (logFile.isFile() && logFile.length() > pos) {
                    try (RandomAccessFile raf = new RandomAccessFile(logFile, "r")) {
                        raf.seek(pos);
                        String line;
                        while ((line = raf.readLine()) != null) {
                            String trimmed = line.trim();
                            if (!trimmed.isEmpty()) appendLog("[QEMU] " + trimmed);
                        }
                        pos = raf.getFilePointer();
                    }
                }
                Thread.sleep(350L);
            } catch (InterruptedException e) {
                break;
            } catch (Throwable ignored) {
                try { Thread.sleep(500L); } catch (InterruptedException e) { break; }
            }
        }
    }

    private void dumpQemuLogTail(File logFile, int maxLines) {
        if (!logFile.isFile() || logFile.length() == 0L) return;
        try {
            List<String> lines = new ArrayList<>();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(logFile)))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String t = line.trim();
                    if (!t.isEmpty()) lines.add(t);
                }
            }
            int start = Math.max(0, lines.size() - maxLines);
            for (int i = start; i < lines.size(); i++) {
                appendLog("[QEMU] " + lines.get(i));
            }
        } catch (Throwable ignored) { }
    }

    private static String explainQemuExitCode(int rc) {
        switch (rc) {
            case 0: return "clean shutdown";
            case 1: return "QEMU config/BIOS/ISO error (see [QEMU] lines above)";
            case 134: return "SIGABRT (QEMU assertion/abort — see [QEMU] log)";
            case 137: return "SIGKILL (Android killed VM — try lower RAM like 512–1024 MB)";
            case 139: return "SIGSEGV (crash inside QEMU TCG — try different firmware/ISO)";
            case 143: return "SIGTERM (VM stopped by Android system/user/low-memory)";
            default: return "";
        }
    }

    private void drawFrameModeB(Bitmap bmp) {
        if (surface == null || bmp == null || bmp.isRecycled()) return;
        SurfaceHolder holder = surface.getHolder();
        if (holder == null || holder.getSurface() == null || !holder.getSurface().isValid()) return;
        Canvas c = null;
        try {
            c = holder.lockCanvas();
            if (c != null) {
                int cw = c.getWidth(), ch = c.getHeight();
                int bw = bmp.getWidth(), bh = bmp.getHeight();
                c.drawColor(Color.BLACK);
                if (cw > 0 && ch > 0 && bw > 0 && bh > 0) {
                    float scale = Math.min(cw / (float) bw, ch / (float) bh);
                    int dw = Math.max(1, Math.round(bw * scale));
                    int dh = Math.max(1, Math.round(bh * scale));
                    int left = (cw - dw) / 2;
                    int top = (ch - dh) / 2;
                    modeBDstRect.set(left, top, left + dw, top + dh);
                    android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG);
                    c.drawBitmap(bmp, null, modeBDstRect, p);
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) {
                try { holder.unlockCanvasAndPost(c); } catch (Throwable ignored) { }
            }
        }
    }

    private void postModeBInput(Runnable r) {
        if (stopping || modeBInputExec.isShutdown()) return;
        try {
            modeBInputExec.execute(r);
        } catch (Throwable ignored) { }
    }

    @SuppressWarnings("deprecation")
    private void toggleSoftKeyboardModeB() {
        if (surface == null) return;
        try {
            surface.requestFocus();
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.toggleSoftInput(android.view.inputmethod.InputMethodManager.SHOW_FORCED, 0);
            }
        } catch (Throwable ignored) { }
    }

    private void initScrollCapsule() {
        scrollCapsule = new ScrollCapsuleView(this);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                UiKit.dp(this, displayPrefs.scrollRailPadMode ? 116 : 46),
                UiKit.dp(this, displayPrefs.scrollRailPadMode ? 244 : 252),
                Gravity.TOP | Gravity.END);
        scrollCapsule.setLayoutParams(lp);
        scrollCapsule.configure(displayPrefs.scrollRailRight, displayPrefs.scrollRailYFraction,
                displayPrefs.scrollRailCollapsed, displayPrefs.scrollRailPadMode);
        scrollCapsule.setVisibility(displayPrefs.scrollRailEnabled ? View.VISIBLE : View.GONE);
        scrollCapsule.setListener(new ScrollCapsuleView.Listener() {
            @Override
            public void onScroll(int wheelDelta) {
                if (!modeB) {
                    if (panelView != null) panelView.sendScrollWheel(wheelDelta);
                } else {
                    final VncClient vncRef = vnc;
                    if (vncRef == null) return;
                    final int gx = Math.max(0, Math.min(Math.max(1, guestW - 1), modeBLastX));
                    final int gy = Math.max(0, Math.min(Math.max(1, guestH - 1), modeBLastY));
                    final int btn = wheelDelta > 0 ? 8 : 16; // RFB wheel up = bit 3 (8), down = bit 4 (16)
                    postModeBInput(() -> {
                        vncRef.sendPointer(gx, gy, btn);
                        vncRef.sendPointer(gx, gy, 0);
                    });
                }
            }

            @Override
            public void onHorizontalScroll(int wheelDelta) {
                if (!modeB) {
                    if (panelView != null) panelView.sendHorizontalScroll(wheelDelta);
                } else {
                    final VncClient vncRef = vnc;
                    if (vncRef == null) return;
                    final int gx = Math.max(0, Math.min(Math.max(1, guestW - 1), modeBLastX));
                    final int gy = Math.max(0, Math.min(Math.max(1, guestH - 1), modeBLastY));
                    final int btn = wheelDelta > 0 ? 64 : 32; // RFB wheel right = bit 6 (64), left = bit 5 (32)
                    postModeBInput(() -> {
                        vncRef.sendPointer(gx, gy, btn);
                        vncRef.sendPointer(gx, gy, 0);
                    });
                }
            }

            @Override
            public void onCursorMove(float dxPx, float dyPx) {
                if (!modeB) {
                    if (panelView != null) panelView.moveCursorBy(dxPx, dyPx);
                } else {
                    final VncClient vncRef = vnc;
                    if (vncRef == null) return;
                    int viewW = modeBDstRect.width() > 0 ? modeBDstRect.width() : Math.max(1, root != null ? root.getWidth() : 1);
                    int viewH = modeBDstRect.height() > 0 ? modeBDstRect.height() : Math.max(1, root != null ? root.getHeight() : 1);
                    float maxX = Math.max(1, guestW - 1);
                    float maxY = Math.max(1, guestH - 1);
                    float sens = 1.35f * Math.max(0.4f, Math.min(3.0f, displayPrefs.pointerSpeed));
                    modeBCursorXf = Math.max(0f, Math.min(maxX, modeBCursorXf + dxPx * (guestW / (float) viewW) * sens));
                    modeBCursorYf = Math.max(0f, Math.min(maxY, modeBCursorYf + dyPx * (guestH / (float) viewH) * sens));
                    final int gx = Math.round(modeBCursorXf);
                    final int gy = Math.round(modeBCursorYf);
                    modeBLastX = gx;
                    modeBLastY = gy;
                    postModeBInput(() -> vncRef.sendPointer(gx, gy, 0));
                }
            }

            @Override
            public void onLeftClick() {
                if (!modeB) {
                    if (panelView != null) panelView.sendLeftClick();
                } else {
                    final VncClient vncRef = vnc;
                    if (vncRef == null) return;
                    final int gx = Math.max(0, Math.min(Math.max(1, guestW - 1), modeBLastX));
                    final int gy = Math.max(0, Math.min(Math.max(1, guestH - 1), modeBLastY));
                    postModeBInput(() -> {
                        vncRef.sendPointer(gx, gy, 1);
                        vncRef.sendPointer(gx, gy, 0);
                    });
                }
            }

            @Override
            public void onRightClick() {
                if (!modeB) {
                    if (panelView != null) panelView.sendRightClick();
                } else {
                    final VncClient vncRef = vnc;
                    if (vncRef == null) return;
                    final int gx = Math.max(0, Math.min(Math.max(1, guestW - 1), modeBLastX));
                    final int gy = Math.max(0, Math.min(Math.max(1, guestH - 1), modeBLastY));
                    postModeBInput(() -> {
                        vncRef.sendPointer(gx, gy, 4); // RFB right button = bit 2 (4)
                        vncRef.sendPointer(gx, gy, 0);
                    });
                }
            }

            @Override
            public void onPositionChanged(boolean alignRight, float yFraction, boolean collapsed, boolean padMode) {
                displayPrefs.scrollRailRight = alignRight;
                displayPrefs.scrollRailYFraction = yFraction;
                displayPrefs.scrollRailCollapsed = collapsed;
                displayPrefs.scrollRailPadMode = padMode;
                displayPrefs.save(DesktopHostActivity.this);
                updateScrollPadFabVisual();
            }
        });
        root.addView(scrollCapsule);
        root.post(() -> { if (scrollCapsule != null) scrollCapsule.applyLayoutParams(); });
    }

    private void toggleScrollCapsule() {
        displayPrefs.scrollRailEnabled = !displayPrefs.scrollRailEnabled;
        if (displayPrefs.scrollRailEnabled) displayPrefs.scrollRailCollapsed = false;
        displayPrefs.save(this);
        if (scrollCapsule != null) {
            scrollCapsule.configure(displayPrefs.scrollRailRight, displayPrefs.scrollRailYFraction,
                    displayPrefs.scrollRailCollapsed, displayPrefs.scrollRailPadMode);
            scrollCapsule.setVisibility(displayPrefs.scrollRailEnabled ? View.VISIBLE : View.GONE);
            if (displayPrefs.scrollRailEnabled) {
                scrollCapsule.bringToFront();
                if (floatingCluster != null) floatingCluster.bringToFront();
                scrollCapsule.wake();
            }
        }
        updateScrollPadFabVisual();
        Toast.makeText(this, displayPrefs.scrollRailEnabled
                ? (displayPrefs.scrollRailPadMode ? "Mini Cursor Pad ON (long-press button for Rail)" : "Scroll Rail ON (long-press button for Pad)")
                : "Scroll & Pad hidden", Toast.LENGTH_SHORT).show();
    }

    private void toggleScrollCapsuleMode() {
        displayPrefs.scrollRailEnabled = true;
        displayPrefs.scrollRailCollapsed = false;
        displayPrefs.scrollRailPadMode = !displayPrefs.scrollRailPadMode;
        displayPrefs.save(this);
        if (scrollCapsule != null) {
            scrollCapsule.configure(displayPrefs.scrollRailRight, displayPrefs.scrollRailYFraction,
                    false, displayPrefs.scrollRailPadMode);
            scrollCapsule.setVisibility(View.VISIBLE);
            scrollCapsule.bringToFront();
            if (floatingCluster != null) floatingCluster.bringToFront();
            scrollCapsule.wake();
        }
        updateScrollPadFabVisual();
        Toast.makeText(this, displayPrefs.scrollRailPadMode
                ? "Mini Cursor Pad ON — slide to move, tap to click"
                : "Scroll Rail ON — Up/Down & Left/Right scroll", Toast.LENGTH_SHORT).show();
    }

    private boolean handleTouchModeB(View v, MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) v.requestFocus();
        if (vnc == null || v.getWidth() == 0 || v.getHeight() == 0) return false;
        int left = modeBDstRect.width() > 0 ? modeBDstRect.left : 0;
        int top = modeBDstRect.height() > 0 ? modeBDstRect.top : 0;
        int dw = modeBDstRect.width() > 0 ? modeBDstRect.width() : v.getWidth();
        int dh = modeBDstRect.height() > 0 ? modeBDstRect.height() : v.getHeight();
        float nx = Math.max(0f, Math.min(1f, (e.getX() - left) / (float) Math.max(1, dw)));
        float ny = Math.max(0f, Math.min(1f, (e.getY() - top) / (float) Math.max(1, dh)));
        final int gx = Math.round(nx * Math.max(1, guestW - 1));
        final int gy = Math.round(ny * Math.max(1, guestH - 1));
        modeBCursorXf = gx;
        modeBCursorYf = gy;
        modeBLastX = gx;
        modeBLastY = gy;
        final int act = e.getActionMasked();
        final int mask = (act == MotionEvent.ACTION_DOWN || act == MotionEvent.ACTION_MOVE) ? 1 : 0;
        final VncClient vncRef = vnc;
        postModeBInput(() -> vncRef.sendPointer(gx, gy, mask));
        return true;
    }

    private void sendKeySymModeB(int sym) {
        final VncClient vncRef = vnc;
        if (vncRef == null) return;
        final boolean useCtrl = modeBCtrlLatch;
        final boolean useAlt = modeBAltLatch;
        modeBCtrlLatch = false;
        modeBAltLatch = false;
        postModeBInput(() -> {
            if (sym == -1) {
                vncRef.sendKey(0xffe3, true); vncRef.sendKey(0xffe9, true); vncRef.sendKey(0xffff, true);
                vncRef.sendKey(0xffff, false); vncRef.sendKey(0xffe9, false); vncRef.sendKey(0xffe3, false);
            } else {
                if (useCtrl) vncRef.sendKey(0xffe3, true);
                if (useAlt) vncRef.sendKey(0xffe9, true);
                vncRef.sendKey(sym, true);
                vncRef.sendKey(sym, false);
                if (useAlt) vncRef.sendKey(0xffe9, false);
                if (useCtrl) vncRef.sendKey(0xffe3, false);
            }
        });
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (!modeB && panelView != null && ntLink != null && ntLink.isConnected()) {
            int kc = event.getKeyCode();
            if (kc != KeyEvent.KEYCODE_BACK && kc != KeyEvent.KEYCODE_VOLUME_UP
                    && kc != KeyEvent.KEYCODE_VOLUME_DOWN) {
                if (panelView.handleKeyEvent(event)) return true;
            }
        }
        final VncClient vncRef = vnc;
        if (vncRef != null && (event.getAction() == KeyEvent.ACTION_DOWN || event.getAction() == KeyEvent.ACTION_UP)) {
            int kc = event.getKeyCode();
            // Check special X11 keysyms FIRST so Enter sends 0xff0d (NOT 0x0a) and Backspace sends 0xff08
            int sym = mapKeyCodeToKeysym(kc);
            if (sym == 0) {
                int uni = event.getUnicodeChar();
                if (uni >= 0x20) sym = uni;
            }
            if (sym > 0) {
                boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
                final boolean useCtrl = down && modeBCtrlLatch;
                final boolean useAlt = down && modeBAltLatch;
                if (down && (useCtrl || useAlt)) {
                    modeBCtrlLatch = false;
                    modeBAltLatch = false;
                }
                final int finalSym = sym;
                postModeBInput(() -> {
                    if (useCtrl) vncRef.sendKey(0xffe3, true);
                    if (useAlt) vncRef.sendKey(0xffe9, true);
                    vncRef.sendKey(finalSym, down);
                    if (useAlt) vncRef.sendKey(0xffe9, false);
                    if (useCtrl) vncRef.sendKey(0xffe3, false);
                });
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }

    private static int mapKeyCodeToKeysym(int kc) {
        switch (kc) {
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return 0xff0d;
            case KeyEvent.KEYCODE_DEL: return 0xff08;
            case KeyEvent.KEYCODE_FORWARD_DEL: return 0xffff;
            case KeyEvent.KEYCODE_TAB: return 0xff09;
            case KeyEvent.KEYCODE_ESCAPE: return 0xff1b;
            case KeyEvent.KEYCODE_SPACE: return 0x0020;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 0xff51;
            case KeyEvent.KEYCODE_DPAD_UP: return 0xff52;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 0xff53;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 0xff54;
            case KeyEvent.KEYCODE_MOVE_HOME: return 0xff50;
            case KeyEvent.KEYCODE_MOVE_END: return 0xff57;
            case KeyEvent.KEYCODE_PAGE_UP: return 0xff55;
            case KeyEvent.KEYCODE_PAGE_DOWN: return 0xff56;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return 0xffe1;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return 0xffe2;
            case KeyEvent.KEYCODE_CTRL_LEFT: return 0xffe3;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return 0xffe4;
            case KeyEvent.KEYCODE_ALT_LEFT: return 0xffe9;
            case KeyEvent.KEYCODE_ALT_RIGHT: return 0xffea;
            case KeyEvent.KEYCODE_F1: return 0xffbe;
            case KeyEvent.KEYCODE_F2: return 0xffbf;
            case KeyEvent.KEYCODE_F3: return 0xffc0;
            case KeyEvent.KEYCODE_F4: return 0xffc1;
            case KeyEvent.KEYCODE_F5: return 0xffc2;
            case KeyEvent.KEYCODE_F6: return 0xffc3;
            case KeyEvent.KEYCODE_F7: return 0xffc4;
            case KeyEvent.KEYCODE_F8: return 0xffc5;
            case KeyEvent.KEYCODE_F9: return 0xffc6;
            case KeyEvent.KEYCODE_F10: return 0xffc7;
            case KeyEvent.KEYCODE_F11: return 0xffc8;
            case KeyEvent.KEYCODE_F12: return 0xffc9;
            default: return 0;
        }
    }

    private void stopEnginesOnly() {
        stopping = true;
        logTailRunning = false;
        shellLaunchSent = false;
        stopTvServer();
        if (ntLink != null) { ntLink.close(); ntLink = null; }
        if (vnc != null) { vnc.stop(); vnc = null; }
        if (qmp != null) {
            final QmpClient oldQmp = qmp;
            qmp = null;
            new Thread(() -> {
                oldQmp.quit();
                oldQmp.close();
            }).start();
        }
        if (activeProc != null) {
            activeProc.destroy();
            activeProc = null;
        }
    }

    private void stopAndExit() {
        stopEnginesOnly();
        PcSessionService.stopSession(this);
        finish();
    }

    private String gameModeLabel(int mode) {
        switch (mode) {
            case 1: return "WASD";
            case 2: return "Arrows";
            case 3: return "Hotkeys";
            default: return "Off";
        }
    }

    private void showGameControlsPicker() {
        String[] labels = {"Off", "WASD + Space / Shift / Esc", "Arrows + Enter / Space / Esc", "PC Hotkeys (Ctrl+C/V, Alt+Tab, F5, F11)"};
        new AlertDialog.Builder(this)
                .setTitle("Game Controls Overlay")
                .setSingleChoiceItems(labels, displayPrefs.gameControlsMode, (d, which) -> {
                    displayPrefs.gameControlsMode = which;
                    displayPrefs.save(this);
                    rebuildGameControlsOverlay();
                    d.dismiss();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void rebuildGameControlsOverlay() {
        if (root == null) return;
        if (gameOverlay != null) {
            root.removeView(gameOverlay);
            gameOverlay = null;
        }
        int mode = displayPrefs.gameControlsMode;
        if (mode == 0) return;

        FrameLayout wrap = new FrameLayout(this);
        if (mode == 1 || mode == 2) {
            // Left D-Pad (WASD or Arrow keys)
            LinearLayout pad = new LinearLayout(this);
            pad.setOrientation(LinearLayout.VERTICAL);
            pad.setGravity(Gravity.CENTER_HORIZONTAL);
            int u = mode == 1 ? 0x57 : PocketNtPanelView.VK_UP;
            int l = mode == 1 ? 0x41 : PocketNtPanelView.VK_LEFT;
            int dn = mode == 1 ? 0x53 : PocketNtPanelView.VK_DOWN;
            int r = mode == 1 ? 0x44 : PocketNtPanelView.VK_RIGHT;
            pad.addView(makeHoldKeyBtn(mode == 1 ? "W" : "▲", u));
            LinearLayout mid = new LinearLayout(this);
            mid.setOrientation(LinearLayout.HORIZONTAL);
            mid.addView(makeHoldKeyBtn(mode == 1 ? "A" : "◀", l));
            mid.addView(makeHoldKeyBtn(mode == 1 ? "S" : "▼", dn));
            mid.addView(makeHoldKeyBtn(mode == 1 ? "D" : "▶", r));
            pad.addView(mid);
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            plp.leftMargin = UiKit.dp(this, 10);
            plp.bottomMargin = UiKit.dp(this, 56);
            wrap.addView(pad, plp);

            // Right Action buttons
            LinearLayout act = new LinearLayout(this);
            act.setOrientation(LinearLayout.HORIZONTAL);
            act.addView(makeHoldKeyBtn("ESC", PocketNtPanelView.VK_ESCAPE));
            act.addView(makeHoldKeyBtn(mode == 1 ? "SHF" : "ENT",
                    mode == 1 ? PocketNtPanelView.VK_SHIFT : PocketNtPanelView.VK_RETURN));
            act.addView(makeHoldKeyBtn("SPC", 0x20));
            FrameLayout.LayoutParams alp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END);
            alp.rightMargin = UiKit.dp(this, 10);
            alp.bottomMargin = UiKit.dp(this, 106);
            wrap.addView(act, alp);
        } else {
            // Hotkeys strip
            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.addView(makeComboBtn("Ctrl+C", PocketNtPanelView.VK_CONTROL, 0x43));
            bar.addView(makeComboBtn("Ctrl+V", PocketNtPanelView.VK_CONTROL, 0x56));
            bar.addView(makeComboBtn("Alt+Tab", PocketNtPanelView.VK_MENU, PocketNtPanelView.VK_TAB));
            bar.addView(makeHoldKeyBtn("F5", 0x74));
            bar.addView(makeHoldKeyBtn("F11", 0x7A));
            FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.START);
            hlp.leftMargin = UiKit.dp(this, 10);
            hlp.bottomMargin = UiKit.dp(this, 56);
            wrap.addView(bar, hlp);
        }
        gameOverlay = wrap;
        root.addView(gameOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (scrollCapsule != null) scrollCapsule.bringToFront();
        if (floatingCluster != null) floatingCluster.bringToFront();
    }

    private TextView makeHoldKeyBtn(String label, int vk) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(12);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(UiKit.roundRect(Color.argb(145, 22, 33, 52), Color.argb(190, 120, 160, 220), 10, this));
        int sz = UiKit.dp(this, 44);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sz, sz);
        lp.setMargins(UiKit.dp(this, 3), UiKit.dp(this, 3), UiKit.dp(this, 3), UiKit.dp(this, 3));
        tv.setLayoutParams(lp);
        tv.setOnTouchListener((v, ev) -> {
            int act = ev.getActionMasked();
            if (act == android.view.MotionEvent.ACTION_DOWN) {
                v.setAlpha(0.65f);
                sendGuestKey(vk, true);
                return true;
            } else if (act == android.view.MotionEvent.ACTION_UP || act == android.view.MotionEvent.ACTION_CANCEL) {
                v.setAlpha(1.0f);
                sendGuestKey(vk, false);
                return true;
            }
            return false;
        });
        return tv;
    }

    private TextView makeComboBtn(String label, int modVk, int keyVk) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(11);
        tv.setTextColor(Color.WHITE);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(UiKit.dp(this, 10), UiKit.dp(this, 8), UiKit.dp(this, 10), UiKit.dp(this, 8));
        tv.setBackground(UiKit.roundRect(Color.argb(150, 22, 33, 52), Color.argb(190, 120, 160, 220), 10, this));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, UiKit.dp(this, 40));
        lp.setMargins(UiKit.dp(this, 3), UiKit.dp(this, 3), UiKit.dp(this, 3), UiKit.dp(this, 3));
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> {
            sendGuestKey(modVk, true);
            sendGuestKey(keyVk, true);
            sendGuestKey(keyVk, false);
            sendGuestKey(modVk, false);
        });
        return tv;
    }

    private void sendGuestKey(int vk, boolean down) {
        if (!modeB && ntLink != null) {
            ntLink.key(vk, down);
        } else if (modeB && vnc != null) {
            int keysym = mapVkToKeysym(vk);
            if (keysym > 0) new Thread(() -> vnc.sendKey(keysym, down)).start();
        }
    }

    private void showClipboardHistoryDialog() {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (cs != null && cs.length() > 0) ClipboardHistory.add(this, cs.toString());
            }
        } catch (Throwable ignored) {}
        final List<String> hist = ClipboardHistory.get(this);
        if (hist.isEmpty()) {
            Toast.makeText(this, "Clipboard history is empty. Copy text on phone or use Share to PocketPCX.", Toast.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[hist.size()];
        for (int i = 0; i < hist.size(); i++) {
            String s = hist.get(i).replace('\n', ' ');
            labels[i] = s.length() > 54 ? s.substring(0, 54) + "…" : s;
        }
        new AlertDialog.Builder(this)
                .setTitle("Clipboard History (tap to paste)")
                .setItems(labels, (d, which) -> {
                    String txt = hist.get(which);
                    if (ntLink != null && ntLink.isConnected()) {
                        ntLink.text(txt);
                        Toast.makeText(this, "Sent to Windows", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(this, "Wait for Windows to finish loading", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Clear", (d, w) -> {
                    ClipboardHistory.clear(this);
                    Toast.makeText(this, "Clipboard history cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void startThermalMonitor() {
        new Thread(() -> {
            while (!stopping) {
                try {
                    Thread.sleep(45_000L);
                    if (stopping || !displayPrefs.thermalGuard) continue;
                    org.json.JSONObject m = new org.json.JSONObject(
                            com.pocketpcx.desktop.engine.NativeCore.readMetrics(SandboxPaths.root(this).getAbsolutePath()));
                    double temp = m.optDouble("thermalCelsius", -1);
                    // Warn-only at 70C (SoC/CPU thermal zones normally run 43-55C).
                    // Never auto-resize the live desktop mid-session — resizing causes zoom & crashes.
                    if (temp >= 70.0 && !thermalWarned) {
                        thermalWarned = true;
                        final double tVal = temp;
                        runOnUiThread(() -> Toast.makeText(this,
                                String.format(Locale.US, "Thermal Alert: %.1f°C — consider lowering resolution in Display Settings", tVal),
                                Toast.LENGTH_LONG).show());
                    } else if (temp > 0 && temp < 60.0) {
                        thermalWarned = false;
                    }
                } catch (InterruptedException e) {
                    break;
                } catch (Throwable ignored) {}
            }
        }, "PocketPCX-Thermal").start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        com.pocketpcx.desktop.updates.UpdateDialog.resumePendingInstallIfPermitted(this);
        if (root != null && com.pocketpcx.desktop.oobe.WindowsOobePrefs.isAutoUpdateEnabled(this)) {
            root.postDelayed(() -> com.pocketpcx.desktop.updates.UpdateDialog.checkAndShowIfAvailable(
                    this, com.pocketpcx.desktop.updates.GitHubUpdateChecker.getInstalledVersion(this), false), 1200);
        }
    }

    @Override
    protected void onDestroy() {
        stopEnginesOnly();
        modeBInputExec.shutdownNow();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        super.onDestroy();
    }
}
