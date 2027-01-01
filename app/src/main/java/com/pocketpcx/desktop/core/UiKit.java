package com.pocketpcx.desktop.core;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Locale;

/**
 * PocketPCX v5.0 Design System — Professional Dark & Light themes with crisp desktop clarity.
 */
public final class UiKit {
    private static final String PREF_THEME = "ui_theme_dark";

    public static int BG          = Color.parseColor("#06090F");
    public static int BG_ELEVATED = Color.parseColor("#0B101B");
    public static int SURFACE     = Color.parseColor("#111723");
    public static int SURFACE_ALT = Color.parseColor("#1B2436");
    public static int BORDER      = Color.parseColor("#243047");
    public static int BORDER_SOFT = Color.parseColor("#1A2438");

    public static int ACCENT      = Color.parseColor("#0A84FF");
    public static int ACCENT_ALT  = Color.parseColor("#64D2FF");
    public static int ACCENT_DARK = Color.parseColor("#0055B3");
    public static int INDIGO      = Color.parseColor("#5E5CE6");
    public static int TEXT        = Color.parseColor("#F5F7FA");
    public static int MUTED       = Color.parseColor("#8E9AAF");
    public static int OK          = Color.parseColor("#30D158");
    public static int WARN        = Color.parseColor("#FF9F0A");
    public static int ERR         = Color.parseColor("#FF453A");

    private UiKit() {}

    public static boolean isDark(Context ctx) {
        return ctx.getSharedPreferences("pocketpcx_settings", Context.MODE_PRIVATE)
                .getBoolean(PREF_THEME, true);
    }

    public static void setDark(Context ctx, boolean dark) {
        ctx.getSharedPreferences("pocketpcx_settings", Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_THEME, dark).apply();
        applyPalette(dark);
    }

    public static void loadTheme(Context ctx) {
        applyPalette(isDark(ctx));
    }

    private static void applyPalette(boolean dark) {
        if (dark) {
            BG          = Color.parseColor("#06090F");
            BG_ELEVATED = Color.parseColor("#0B101B");
            SURFACE     = Color.parseColor("#111723");
            SURFACE_ALT = Color.parseColor("#1B2436");
            BORDER      = Color.parseColor("#243047");
            BORDER_SOFT = Color.parseColor("#1A2438");
            TEXT        = Color.parseColor("#F5F7FA");
            MUTED       = Color.parseColor("#8E9AAF");
            ACCENT_ALT  = Color.parseColor("#64D2FF");
        } else {
            BG          = Color.parseColor("#F3F6FB");
            BG_ELEVATED = Color.parseColor("#FFFFFF");
            SURFACE     = Color.parseColor("#FFFFFF");
            SURFACE_ALT = Color.parseColor("#E6ECF5");
            BORDER      = Color.parseColor("#CFD9E8");
            BORDER_SOFT = Color.parseColor("#DCE4F0");
            TEXT        = Color.parseColor("#0F172A");
            MUTED       = Color.parseColor("#52617A");
            ACCENT_ALT  = Color.parseColor("#0066CC");
        }
    }

    public static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable roundRect(int fill, int stroke, int radiusDp, Context ctx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) gd.setStroke(Math.max(1, dp(ctx, 1) / 2 + 1), stroke);
        return gd;
    }

    public static GradientDrawable gradientCard(int startColor, int endColor, int stroke, int radiusDp, Context ctx) {
        GradientDrawable gd = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{startColor, endColor});
        gd.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) gd.setStroke(Math.max(1, dp(ctx, 1) / 2 + 1), stroke);
        return gd;
    }

    public static GradientDrawable pill(int fill, int stroke, Context ctx) {
        return roundRect(fill, stroke, 999, ctx);
    }

    @SuppressWarnings("deprecation")
    public static LinearLayout pageRoot(Activity act, String title, String subtitle) {
        loadTheme(act);
        boolean dark = isDark(act);
        act.getWindow().setStatusBarColor(BG);
        act.getWindow().setNavigationBarColor(BG);

        LinearLayout outer = new LinearLayout(act);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                dark ? new int[]{Color.parseColor("#0A1222"), BG, BG}
                     : new int[]{Color.parseColor("#E9EFF8"), BG, BG}));

        LinearLayout top = new LinearLayout(act);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(act, 16), dp(act, 14), dp(act, 16), dp(act, 12));
        top.setBackgroundColor(dark ? Color.parseColor("#B30A0F1A") : Color.parseColor("#E6FFFFFF"));

        boolean isRoot = act.getClass().getSimpleName().equals("HomeActivity")
                || act.getClass().getSimpleName().equals("SplashActivity");
        if (!isRoot) {
            Button back = chipButton(act, "‹ Back", SURFACE_ALT, ACCENT_ALT);
            back.setOnClickListener(v -> act.finish());
            top.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(act, 34)));
        }

        LinearLayout titles = new LinearLayout(act);
        titles.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp.leftMargin = isRoot ? 0 : dp(act, 12);
        TextView t = text(act, title, isRoot ? 26 : 19, TEXT, true);
        t.setLetterSpacing(-0.02f);
        titles.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView sub = text(act, subtitle, 12, MUTED, false);
            sub.setPadding(0, dp(act, 1), 0, 0);
            titles.addView(sub);
        }
        top.addView(titles, tp);
        outer.addView(top);

        View divider = new View(act);
        divider.setBackgroundColor(BORDER_SOFT);
        outer.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        ScrollView scroll = new ScrollView(act);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(act);
        body.setOrientation(LinearLayout.VERTICAL);
        final int baseTopL = dp(act, 16), baseTopT = dp(act, 12), baseTopR = dp(act, 16), baseTopB = dp(act, 12);
        top.setPadding(baseTopL, baseTopT, baseTopR, baseTopB);
        final int baseBodyL = dp(act, 16), baseBodyT = dp(act, 14), baseBodyR = dp(act, 16), baseBodyB = dp(act, 32);
        body.setPadding(baseBodyL, baseBodyT, baseBodyR, baseBodyB);
        scroll.setClipToPadding(false);
        scroll.addView(body);
        outer.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        outer.setOnApplyWindowInsetsListener((v, insets) -> {
            int insetTop, insetBottom, insetLeft, insetRight;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets sys = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars()
                                | android.view.WindowInsets.Type.displayCutout());
                insetTop = sys.top;
                insetBottom = sys.bottom;
                insetLeft = sys.left;
                insetRight = sys.right;
            } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetBottom = insets.getSystemWindowInsetBottom();
                insetLeft = insets.getSystemWindowInsetLeft();
                insetRight = insets.getSystemWindowInsetRight();
            }
            top.setPadding(baseTopL + insetLeft, baseTopT + insetTop, baseTopR + insetRight, baseTopB);
            body.setPadding(baseBodyL + insetLeft, baseBodyT, baseBodyR + insetRight, baseBodyB + insetBottom);
            return insets;
        });
        act.setContentView(outer);
        outer.requestApplyInsets();
        return body;
    }

    public static LinearLayout card(Context ctx) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(roundRect(SURFACE, BORDER, 18, ctx));
        c.setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 12);
        c.setLayoutParams(lp);
        return c;
    }

    public static LinearLayout heroCard(Context ctx, int c1, int c2, int stroke) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(gradientCard(c1, c2, stroke, 22, ctx));
        c.setPadding(dp(ctx, 18), dp(ctx, 18), dp(ctx, 18), dp(ctx, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(ctx, 14);
        c.setLayoutParams(lp);
        return c;
    }

    public static TextView iconTile(Context ctx, String symbol, int bgColor) {
        TextView tv = text(ctx, symbol, 16, Color.WHITE, true);
        tv.setGravity(Gravity.CENTER);
        tv.setBackground(roundRect(bgColor, 0, 11, ctx));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36));
        lp.rightMargin = dp(ctx, 12);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static TextView text(Context ctx, String s, int sp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTextColor(color);
        tv.setLineSpacing(dp(ctx, 2), 1.0f);
        if (bold) tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        else tv.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        return tv;
    }

    public static TextView mono(Context ctx, String s, int sp, int color) {
        TextView tv = text(ctx, s, sp, color, false);
        tv.setTypeface(Typeface.MONOSPACE);
        return tv;
    }

    public static TextView sectionHeader(Context ctx, String title) {
        TextView tv = text(ctx, title.toUpperCase(Locale.US), 11, MUTED, true);
        tv.setLetterSpacing(0.09f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 12);
        lp.bottomMargin = dp(ctx, 8);
        lp.leftMargin = dp(ctx, 4);
        tv.setLayoutParams(lp);
        return tv;
    }

    public static TextView badge(Context ctx, String label, int color) {
        int fg = (color == SURFACE_ALT) ? TEXT
                : (color == INDIGO || color == ERR || color == ACCENT) ? Color.WHITE
                : Color.parseColor("#06090F");
        TextView tv = text(ctx, label, 10, fg, true);
        tv.setBackground(pill(color, 0, ctx));
        tv.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        return tv;
    }

    public static Button primaryButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setBackground(pill(ACCENT, 0, ctx));
        b.setPadding(dp(ctx, 18), dp(ctx, 11), dp(ctx, 18), dp(ctx, 11));
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 8);
        b.setLayoutParams(lp);
        return b;
    }

    public static Button secondaryButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(TEXT);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setBackground(pill(SURFACE_ALT, BORDER, ctx));
        b.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10));
        b.setStateListAnimator(null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(ctx, 8);
        b.setLayoutParams(lp);
        return b;
    }

    public static Button chipButton(Context ctx, String label, int bg, int fg) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setBackground(pill(bg, bg == SURFACE_ALT ? BORDER : 0, ctx));
        b.setPadding(dp(ctx, 12), dp(ctx, 5), dp(ctx, 12), dp(ctx, 5));
        b.setStateListAnimator(null);
        return b;
    }

    public static LinearLayout row(Context ctx) {
        LinearLayout r = new LinearLayout(ctx);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    public static View spacer(Context ctx, int dpH) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, dpH)));
        return v;
    }

    public static ProgressBar bar(Context ctx, int percent, int color) {
        ProgressBar pb = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(1000);
        pb.setProgress(Math.max(0, Math.min(1000, percent * 10)));
        GradientDrawable bg = roundRect(BORDER_SOFT, 0, 999, ctx);
        GradientDrawable fg = roundRect(color, 0, 999, ctx);
        ClipDrawable clip = new ClipDrawable(fg, Gravity.START, ClipDrawable.HORIZONTAL);
        pb.setProgressDrawable(new LayerDrawable(new Drawable[]{bg, clip}));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 7));
        lp.topMargin = dp(ctx, 8);
        pb.setLayoutParams(lp);
        return pb;
    }

    public static String formatBytes(long b) {
        if (b < 0) return "N/A";
        if (b < 1024) return b + " B";
        double v = b;
        String[] u = {"B", "KB", "MB", "GB", "TB"};
        int i = 0;
        while (v >= 1024 && i < u.length - 1) { v /= 1024.0; i++; }
        return String.format(Locale.US, "%.2f %s", v, u[i]);
    }

    public static String formatEta(long seconds) {
        if (seconds <= 0 || seconds > 864000) return "--";
        long h = seconds / 3600;
        long m = (seconds % 3600) / 60;
        long s = seconds % 60;
        if (h > 0) return String.format(Locale.US, "%dh %02dm", h, m);
        if (m > 0) return String.format(Locale.US, "%dm %02ds", m, s);
        return s + "s";
    }
}
