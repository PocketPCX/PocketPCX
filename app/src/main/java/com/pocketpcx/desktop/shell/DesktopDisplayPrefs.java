package com.pocketpcx.desktop.shell;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;

import com.pocketpcx.desktop.core.UiKit;

/**
 * Persistent display & pointer preferences for PocketPCX's fullscreen desktop host
 * (modeled after PocketNT's Display settings dialog).
 */
public final class DesktopDisplayPrefs {
    private static final String PREF = "pocketpcx_display";

    public String orientation = "landscape"; // "landscape", "portrait", "auto"
    public String shape = "screen";          // "screen", "16:9", "16:10", "4:3"
    public int scalePct = 75;                // 100, 75, 50, 35, 25, or 0 for custom
    public int customW = 1280;
    public int customH = 720;
    public int dpiMode = 0;                  // 0 = Auto, else 96/120/144/168/192
    public String theme = "follow";          // "follow", "light", "dark"
    public boolean smoothScale = true;
    public boolean stretch = false;
    public boolean zoomTwoFinger = true;
    public boolean threeFingerMenu = true;
    public boolean clearCutout = false;      // false = full immersive screen
    public float pointerSpeed = 1.15f;       // 0.5f .. 2.5f
    public boolean startInTouchpad = false;
    public int edgeMarginPx = -1;            // -1 = Auto (detect phone rounded corners), else 0..140 px
    public int floatingIconDp = 40;          // Floating control button size (⌨ 🖱 ≡): 32..68 dp
    public boolean thermalGuard = false;     // Opt-in thermal warning only (never resizes desktop)
    public int gameControlsMode = 0;         // 0=Off, 1=WASD, 2=Arrows, 3=Hotkeys
    // Cursor / Arrow customization
    public int cursorStyle = 0;              // 0=White, 1=Black, 2=Cyan, 3=Gold, 4=Red, 5=Purple, 6=Crosshair, 7=Ring
    public int cursorScalePct = 100;         // 75..220 %
    public boolean cursorFlashlight = false; // Radial spotlight halo around arrow
    public int cursorFlashColor = 0;         // 0=Warm White, 1=Cyan, 2=Gold, 3=Rose, 4=Lime
    public int cursorFlashSizeDp = 64;       // 36..120 dp
    public int cursorFlashAlpha = 55;        // 25..90 %
    public boolean cursorClickRipple = true; // Animated ring on tap/click
    // Unique vertical Tactile Scroll & Mouse Capsule
    public boolean scrollRailEnabled = true;
    public boolean scrollRailRight = true;
    public float scrollRailYFraction = 0.24f;
    public boolean scrollRailCollapsed = false;
    public boolean scrollRailPadMode = false;

    public static boolean isLowEndDevice(Context ctx) {
        android.app.ActivityManager am = (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        long totalMb = 6144L;
        if (am != null) {
            android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            totalMb = mi.totalMem / (1024L * 1024L);
        }
        int cores = Runtime.getRuntime().availableProcessors();
        // 4 GB RAM phones, <= 6 cores, or 5-6 year old Android 10/11 phones
        return totalMb <= 4800L || cores <= 6 || android.os.Build.VERSION.SDK_INT <= 30;
    }

    public static int recommendedScalePct(Context ctx) {
        return isLowEndDevice(ctx) ? 50 : 75;
    }

    public static DesktopDisplayPrefs load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        DesktopDisplayPrefs p = new DesktopDisplayPrefs();
        int defaultScale = recommendedScalePct(ctx);
        p.orientation = sp.getString("orientation", "landscape");
        p.shape = sp.getString("shape", "screen");
        p.scalePct = sp.contains("scalePct") ? sp.getInt("scalePct", defaultScale) : defaultScale;
        p.customW = sp.getInt("customW", 1280);
        p.customH = sp.getInt("customH", 720);
        p.dpiMode = sp.getInt("dpiMode", 0);
        p.theme = sp.getString("theme", "follow");
        p.smoothScale = sp.getBoolean("smoothScale", true);
        p.stretch = sp.getBoolean("stretch", false);
        p.zoomTwoFinger = sp.getBoolean("zoomTwoFinger", true);
        p.threeFingerMenu = sp.getBoolean("threeFingerMenu", true);
        p.clearCutout = sp.getBoolean("clearCutout", false);
        p.pointerSpeed = sp.getFloat("pointerSpeed", 1.15f);
        p.startInTouchpad = sp.getBoolean("startInTouchpad", false);
        p.edgeMarginPx = sp.getInt("edgeMarginPx", -1);
        p.floatingIconDp = Math.max(32, Math.min(68, sp.getInt("floatingIconDp", 40)));
        p.thermalGuard = sp.getBoolean("thermalGuard", false);
        p.gameControlsMode = Math.max(0, Math.min(3, sp.getInt("gameControlsMode", 0)));
        p.cursorStyle = Math.max(0, Math.min(7, sp.getInt("cursorStyle", 0)));
        p.cursorScalePct = Math.max(75, Math.min(220, sp.getInt("cursorScalePct", 100)));
        p.cursorFlashlight = sp.getBoolean("cursorFlashlight", false);
        p.cursorFlashColor = Math.max(0, Math.min(4, sp.getInt("cursorFlashColor", 0)));
        p.cursorFlashSizeDp = Math.max(36, Math.min(120, sp.getInt("cursorFlashSizeDp", 64)));
        p.cursorFlashAlpha = Math.max(25, Math.min(90, sp.getInt("cursorFlashAlpha", 55)));
        p.cursorClickRipple = sp.getBoolean("cursorClickRipple", true);
        p.scrollRailEnabled = sp.getBoolean("scrollRailEnabled", true);
        p.scrollRailRight = sp.getBoolean("scrollRailRight", true);
        p.scrollRailYFraction = Math.max(0.06f, Math.min(0.82f, sp.getFloat("scrollRailYFraction", 0.24f)));
        p.scrollRailCollapsed = sp.getBoolean("scrollRailCollapsed", false);
        p.scrollRailPadMode = sp.getBoolean("scrollRailPadMode", false);
        return p;
    }

    public void save(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putString("orientation", orientation)
                .putString("shape", shape)
                .putInt("scalePct", scalePct)
                .putInt("customW", customW)
                .putInt("customH", customH)
                .putInt("dpiMode", dpiMode)
                .putString("theme", theme)
                .putBoolean("smoothScale", smoothScale)
                .putBoolean("stretch", stretch)
                .putBoolean("zoomTwoFinger", zoomTwoFinger)
                .putBoolean("threeFingerMenu", threeFingerMenu)
                .putBoolean("clearCutout", clearCutout)
                .putFloat("pointerSpeed", pointerSpeed)
                .putBoolean("startInTouchpad", startInTouchpad)
                .putInt("edgeMarginPx", edgeMarginPx)
                .putInt("floatingIconDp", Math.max(32, Math.min(68, floatingIconDp)))
                .putBoolean("thermalGuard", thermalGuard)
                .putInt("gameControlsMode", Math.max(0, Math.min(3, gameControlsMode)))
                .putInt("cursorStyle", Math.max(0, Math.min(7, cursorStyle)))
                .putInt("cursorScalePct", Math.max(75, Math.min(220, cursorScalePct)))
                .putBoolean("cursorFlashlight", cursorFlashlight)
                .putInt("cursorFlashColor", Math.max(0, Math.min(4, cursorFlashColor)))
                .putInt("cursorFlashSizeDp", Math.max(36, Math.min(120, cursorFlashSizeDp)))
                .putInt("cursorFlashAlpha", Math.max(25, Math.min(90, cursorFlashAlpha)))
                .putBoolean("cursorClickRipple", cursorClickRipple)
                .putBoolean("scrollRailEnabled", scrollRailEnabled)
                .putBoolean("scrollRailRight", scrollRailRight)
                .putFloat("scrollRailYFraction", Math.max(0.06f, Math.min(0.82f, scrollRailYFraction)))
                .putBoolean("scrollRailCollapsed", scrollRailCollapsed)
                .putBoolean("scrollRailPadMode", scrollRailPadMode)
                .apply();
    }

    public int requestedAndroidOrientation() {
        if ("portrait".equals(orientation)) return ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT;
        if ("auto".equals(orientation)) return ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR;
        return ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
    }

    public String resolvedWindowsTheme(Context ctx) {
        if ("light".equals(theme)) return "light";
        if ("dark".equals(theme)) return "dark";
        int night = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        if (night == Configuration.UI_MODE_NIGHT_YES) return "dark";
        if (night == Configuration.UI_MODE_NIGHT_NO) return "light";
        return UiKit.isDark(ctx) ? "dark" : "light";
    }

    /** Computes [width, height, dpi] matching phone screen size, aspect shape, and scale %. */
    public int[] computeResolution(int screenW, int screenH) {
        int baseW = Math.max(screenW, 640);
        int baseH = Math.max(screenH, 400);

        if ("landscape".equals(orientation) && baseH > baseW) {
            int tmp = baseW; baseW = baseH; baseH = tmp;
        } else if ("portrait".equals(orientation) && baseW > baseH) {
            int tmp = baseW; baseW = baseH; baseH = tmp;
        }

        // Fit target aspect ratio inside screen bounds
        if (!"screen".equals(shape)) {
            float targetRatio = "16:9".equals(shape) ? (16f / 9f)
                    : "16:10".equals(shape) ? (16f / 10f)
                    : (4f / 3f);
            if (baseH > baseW) targetRatio = 1f / targetRatio;
            float curRatio = (float) baseW / baseH;
            if (curRatio > targetRatio) {
                baseW = Math.round(baseH * targetRatio);
            } else {
                baseH = Math.round(baseW / targetRatio);
            }
        }

        int w, h;
        if (scalePct == 0) {
            w = customW;
            h = customH;
        } else {
            float f = scalePct / 100f;
            w = Math.round(baseW * f);
            h = Math.round(baseH * f);
        }

        // Clamp safely to PocketNT host bounds and align to even dimensions
        w = Math.max(640, Math.min(3840, (w / 2) * 2));
        h = Math.max(400, Math.min(2160, (h / 2) * 2));

        int dpi;
        if (dpiMode >= 96 && dpiMode <= 240) {
            dpi = dpiMode;
        } else {
            // Auto readable Windows scaling for phone screens
            int minDim = Math.min(w, h);
            dpi = minDim >= 1000 ? 144 : (minDim >= 700 ? 120 : 96);
        }
        return new int[]{w, h, dpi};
    }
}
