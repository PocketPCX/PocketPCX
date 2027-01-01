package com.pocketpcx.desktop.shell;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * PocketPCX Quick Control Hub — modern 3x3 boxed tile menu with crisp vector Canvas icons,
 * active-state glow borders, smooth page switch ("More Tools"), and zero plain-text list clutter.
 */
public final class QuickControlDialog {

    public static final int ICON_APPS = 1;
    public static final int ICON_KEYBOARD = 2;
    public static final int ICON_MOUSE = 3;
    public static final int ICON_DISPLAY = 4;
    public static final int ICON_TV = 5;
    public static final int ICON_SUN = 6;
    public static final int ICON_CURSOR = 7;
    public static final int ICON_KEYS = 8;
    public static final int ICON_SLEEP = 9;
    public static final int ICON_BUILTIN = 10;
    public static final int ICON_SOUND = 11;
    public static final int ICON_GAMEPAD = 12;
    public static final int ICON_CLIPBOARD = 13;
    public static final int ICON_RUN = 14;
    public static final int ICON_ZOOM = 15;
    public static final int ICON_LOGS = 16;
    public static final int ICON_RESTART = 17;
    public static final int ICON_HOME = 18;
    public static final int ICON_STOP = 19;
    public static final int ICON_THEME = 20;
    public static final int ICON_TASKBAR = 21;
    public static final int ICON_UPDATE = 22;
    public static final int ICON_SHIELD = 23;

    public static final class TileItem {
        public final String label;
        public final String badge; // optional tiny pill text (e.g. "ON", "WASD"), may be null
        public final int iconId;
        public final int gradStart;
        public final int gradEnd;
        public final boolean active;
        public final boolean enabled;
        public final Runnable action;

        public TileItem(String label, String badge, int iconId, int gradStart, int gradEnd,
                        boolean active, boolean enabled, Runnable action) {
            this.label = label;
            this.badge = badge;
            this.iconId = iconId;
            this.gradStart = gradStart;
            this.gradEnd = gradEnd;
            this.active = active;
            this.enabled = enabled;
            this.action = action;
        }
    }

    private QuickControlDialog() { }

    public static Dialog show(Context ctx, String title, String subtitle,
                              List<TileItem> primaryTiles,
                              List<TileItem> moreTiles,
                              Runnable onStopExit) {
        return show(ctx, title, subtitle, primaryTiles, moreTiles, onStopExit, false);
    }

    public static Dialog show(Context ctx, String title, String subtitle,
                              List<TileItem> primaryTiles,
                              List<TileItem> moreTiles,
                              Runnable onStopExit,
                              boolean lightMode) {
        final Dialog dlg = new Dialog(ctx);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);

        // Adaptive glass card palette (Dark obsidian vs frosted Light/White)
        final int[] cardGrad = lightMode
                ? new int[]{0xF7FFFFFF, 0xF7F1F5F9}
                : new int[]{0xF4162135, 0xF50C1322};
        final int cardStroke = lightMode ? 0x5564748B : 0x4594A3B8;
        final int txtPrimary = lightMode ? 0xFF0F172A : 0xFFFFFFFF;
        final int txtMuted = lightMode ? 0xFF475569 : 0xFF94A3B8;
        final int btnFill = lightMode ? 0x160F172A : 0x20FFFFFF;
        final int btnStroke = lightMode ? 0x2C64748B : 0x35FFFFFF;
        final int btnTxt = lightMode ? 0xFF0F172A : 0xFFE2E8F0;
        final int dividerCol = lightMode ? 0x220F172A : 0x2894A3B8;

        // Outer glass-styled card
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, cardGrad);
        cardBg.setCornerRadius(dp(ctx, 22));
        cardBg.setStroke(Math.max(1, dp(ctx, 1)), cardStroke);
        card.setBackground(cardBg);
        card.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 14));
        card.setElevation(dp(ctx, 12));

        // ---- Header ----
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(ctx, 2), dp(ctx, 0), dp(ctx, 0), dp(ctx, 10));

        final TextView backBtn = new TextView(ctx);
        backBtn.setText("‹");
        backBtn.setTextSize(22);
        backBtn.setTypeface(Typeface.DEFAULT_BOLD);
        backBtn.setTextColor(txtPrimary);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setBackground(roundBox(ctx, btnFill, btnStroke, 10));
        backBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32));
        blp.rightMargin = dp(ctx, 8);
        header.addView(backBtn, blp);

        final TextView brandBadge = new TextView(ctx);
        brandBadge.setText("PCX");
        brandBadge.setTextSize(10);
        brandBadge.setTypeface(Typeface.DEFAULT_BOLD);
        brandBadge.setTextColor(Color.WHITE);
        brandBadge.setGravity(Gravity.CENTER);
        GradientDrawable bdg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF0EA5E9, 0xFF2563EB});
        bdg.setCornerRadius(dp(ctx, 9));
        brandBadge.setBackground(bdg);
        LinearLayout.LayoutParams bdlp = new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 30));
        bdlp.rightMargin = dp(ctx, 10);
        header.addView(brandBadge, bdlp);

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        final TextView titleTv = new TextView(ctx);
        titleTv.setText(title);
        titleTv.setTextSize(14);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setTextColor(txtPrimary);
        titleTv.setSingleLine(true);
        titleCol.addView(titleTv);

        final TextView subTv = new TextView(ctx);
        subTv.setText(subtitle);
        subTv.setTextSize(10);
        subTv.setTextColor(txtMuted);
        subTv.setSingleLine(true);
        titleCol.addView(subTv);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView closeBtn = new TextView(ctx);
        closeBtn.setText("✕");
        closeBtn.setTextSize(13);
        closeBtn.setTypeface(Typeface.DEFAULT_BOLD);
        closeBtn.setTextColor(btnTxt);
        closeBtn.setGravity(Gravity.CENTER);
        closeBtn.setBackground(roundBox(ctx, btnFill, btnStroke, 16));
        closeBtn.setOnClickListener(v -> dlg.dismiss());
        header.addView(closeBtn, new LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)));
        card.addView(header);

        // ---- Body Pages inside ScrollView (safe for small screens) ----
        ScrollView sv = new ScrollView(ctx);
        sv.setVerticalScrollBarEnabled(false);
        FrameLayout pageHost = new FrameLayout(ctx);

        final LinearLayout page1 = new LinearLayout(ctx);
        page1.setOrientation(LinearLayout.VERTICAL);
        addTileGrid(ctx, page1, primaryTiles, dlg, lightMode);

        // Subtle divider + More button
        View div1 = new View(ctx);
        div1.setBackgroundColor(dividerCol);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(ctx, 1)));
        divLp.topMargin = dp(ctx, 10);
        divLp.bottomMargin = dp(ctx, 9);
        page1.addView(div1, divLp);

        LinearLayout moreBtn = new LinearLayout(ctx);
        moreBtn.setOrientation(LinearLayout.HORIZONTAL);
        moreBtn.setGravity(Gravity.CENTER);
        moreBtn.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        moreBtn.setBackground(roundBox(ctx, btnFill, btnStroke, 14));
        TextView moreDots = new TextView(ctx);
        moreDots.setText("•••   More Tools & Controls");
        moreDots.setTextSize(12.5f);
        moreDots.setTypeface(Typeface.DEFAULT_BOLD);
        moreDots.setTextColor(txtPrimary);
        moreBtn.addView(moreDots);
        applyPressScale(moreBtn);
        page1.addView(moreBtn);

        final LinearLayout page2 = new LinearLayout(ctx);
        page2.setOrientation(LinearLayout.VERTICAL);
        page2.setVisibility(View.GONE);
        addTileGrid(ctx, page2, moreTiles, dlg, lightMode);

        if (onStopExit != null) {
            LinearLayout stopBox = new LinearLayout(ctx);
            stopBox.setOrientation(LinearLayout.HORIZONTAL);
            stopBox.setGravity(Gravity.CENTER);
            stopBox.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            stopBox.setBackground(roundBox(ctx,
                    lightMode ? 0x1FDC2626 : 0x30DC2626,
                    lightMode ? 0x99DC2626 : 0x80F87171, 14));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 10);

            VectorIcon stopIcon = new VectorIcon(ctx, ICON_STOP, lightMode ? 0xFFDC2626 : 0xFFFCA5A5);
            LinearLayout.LayoutParams silp = new LinearLayout.LayoutParams(dp(ctx, 16), dp(ctx, 16));
            silp.rightMargin = dp(ctx, 8);
            stopBox.addView(stopIcon, silp);

            TextView stopTv = new TextView(ctx);
            stopTv.setText("Stop PC & Exit");
            stopTv.setTextSize(12.5f);
            stopTv.setTypeface(Typeface.DEFAULT_BOLD);
            stopTv.setTextColor(lightMode ? 0xFFB91C1C : 0xFFFECACA);
            stopBox.addView(stopTv);
            applyPressScale(stopBox);
            stopBox.setOnClickListener(v -> {
                dlg.dismiss();
                onStopExit.run();
            });
            page2.addView(stopBox, slp);
        }

        pageHost.addView(page1);
        pageHost.addView(page2);
        sv.addView(pageHost);
        card.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Page navigation
        moreBtn.setOnClickListener(v -> {
            page1.setVisibility(View.GONE);
            page2.setVisibility(View.VISIBLE);
            backBtn.setVisibility(View.VISIBLE);
            brandBadge.setVisibility(View.GONE);
            titleTv.setText("More Tools");
            subTv.setText("Apps, Audio, Theme & System");
            sv.scrollTo(0, 0);
        });
        backBtn.setOnClickListener(v -> {
            page2.setVisibility(View.GONE);
            page1.setVisibility(View.VISIBLE);
            backBtn.setVisibility(View.GONE);
            brandBadge.setVisibility(View.VISIBLE);
            titleTv.setText(title);
            subTv.setText(subtitle);
            sv.scrollTo(0, 0);
        });

        dlg.setContentView(card);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int targetW = Math.min(dp(ctx, 356), Math.round(dm.widthPixels * 0.90f));
            WindowManager.LayoutParams wlp = w.getAttributes();
            wlp.width = targetW;
            wlp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            wlp.dimAmount = lightMode ? 0.34f : 0.42f;
            wlp.gravity = Gravity.CENTER;
            w.setAttributes(wlp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }

        // Subtle crisp pop-in animation
        card.setScaleX(0.94f);
        card.setScaleY(0.94f);
        card.setAlpha(0f);
        dlg.show();
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(150L).start();
        return dlg;
    }

    private static void addTileGrid(Context ctx, LinearLayout parent, List<TileItem> items, Dialog dlg, boolean lightMode) {
        if (items == null || items.isEmpty()) return;
        int cols = 3;
        int gap = dp(ctx, 7);
        int tileH = items.size() > 9 ? dp(ctx, 88) : dp(ctx, 96);
        for (int i = 0; i < items.size(); i += cols) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = gap;
            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        0, tileH, 1f);
                if (c > 0) tlp.leftMargin = gap;
                if (idx < items.size()) {
                    row.addView(buildTile(ctx, items.get(idx), dlg, lightMode), tlp);
                } else {
                    View spacer = new View(ctx);
                    row.addView(spacer, tlp);
                }
            }
            parent.addView(row, rlp);
        }
    }

    private static View buildTile(Context ctx, TileItem item, Dialog dlg, boolean lightMode) {
        FrameLayout box = new FrameLayout(ctx);
        int fill = item.active
                ? Color.argb(lightMode ? 38 : 62, Color.red(item.gradEnd), Color.green(item.gradEnd), Color.blue(item.gradEnd))
                : (lightMode ? 0xFFE8EEF5 : 0x16FFFFFF);
        int stroke = item.active
                ? Color.argb(215, Color.red(item.gradEnd), Color.green(item.gradEnd), Color.blue(item.gradEnd))
                : (lightMode ? 0x3364748B : 0x2A94A3B8);
        GradientDrawable tileBg = roundBox(ctx, fill, stroke, 16);
        box.setBackground(tileBg);
        box.setAlpha(item.enabled ? 1f : 0.42f);

        LinearLayout inner = new LinearLayout(ctx);
        inner.setOrientation(LinearLayout.VERTICAL);
        inner.setGravity(Gravity.CENTER);
        inner.setPadding(dp(ctx, 5), dp(ctx, 7), dp(ctx, 5), dp(ctx, 5));

        // Colorful rounded squircle icon badge
        FrameLayout iconWrap = new FrameLayout(ctx);
        GradientDrawable ibg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{item.gradStart, item.gradEnd});
        ibg.setCornerRadius(dp(ctx, 13));
        iconWrap.setBackground(ibg);
        iconWrap.setElevation(dp(ctx, 2));
        VectorIcon iv = new VectorIcon(ctx, item.iconId, Color.WHITE);
        FrameLayout.LayoutParams ivlp = new FrameLayout.LayoutParams(dp(ctx, 23), dp(ctx, 23), Gravity.CENTER);
        iconWrap.addView(iv, ivlp);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42));
        wlp.bottomMargin = dp(ctx, 5);
        inner.addView(iconWrap, wlp);

        TextView label = new TextView(ctx);
        label.setText(item.label);
        label.setTextSize(10.6f);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        label.setTextColor(lightMode ? 0xFF0F172A : 0xFFF8FAFC);
        label.setGravity(Gravity.CENTER);
        label.setMaxLines(2);
        label.setLineSpacing(0f, 1.05f);
        inner.addView(label);

        box.addView(inner, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Tiny status pill in top-right when badge text exists (e.g. ON, WASD, DARK, LIGHT)
        if (item.badge != null && !item.badge.isEmpty()) {
            TextView pill = new TextView(ctx);
            pill.setText(item.badge);
            pill.setTextSize(7.5f);
            pill.setTypeface(Typeface.DEFAULT_BOLD);
            pill.setTextColor(item.active ? 0xFFFFFFFF : (lightMode ? 0xFF1E293B : 0xFFE2E8F0));
            pill.setPadding(dp(ctx, 5), dp(ctx, 1), dp(ctx, 5), dp(ctx, 1));
            pill.setBackground(roundBox(ctx,
                    item.active ? Color.argb(220, Color.red(item.gradStart), Color.green(item.gradStart), Color.blue(item.gradStart))
                            : (lightMode ? 0xD8FFFFFF : 0x550F172A),
                    item.active ? 0xAAFFFFFF : (lightMode ? 0x5564748B : 0x44FFFFFF),
                    8));
            FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.TOP | Gravity.END);
            plp.topMargin = dp(ctx, 5);
            plp.rightMargin = dp(ctx, 5);
            box.addView(pill, plp);
        }

        if (item.enabled && item.action != null) {
            applyPressScale(box);
            box.setOnClickListener(v -> {
                dlg.dismiss();
                item.action.run();
            });
        }
        return box;
    }

    private static void applyPressScale(View v) {
        v.setOnTouchListener((view, ev) -> {
            int act = ev.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.94f).scaleY(0.94f).setDuration(70L).start();
            } else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(100L).start();
            }
            return false;
        });
    }

    private static GradientDrawable roundBox(Context ctx, int fill, int stroke, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setColor(fill);
        gd.setCornerRadius(dp(ctx, radiusDp));
        gd.setStroke(Math.max(1, dp(ctx, 1)), stroke);
        return gd;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /** Crisp procedural Canvas vector icons — uniform sharpness across every Android device. */
    static final class VectorIcon extends View {
        private final int id;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pf = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rf = new RectF();

        VectorIcon(Context ctx, int id, int color) {
            super(ctx);
            this.id = id;
            p.setColor(color);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            pf.setColor(color);
            pf.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float s = Math.min(w, h) / 24f;
            float ox = (w - 24f * s) * 0.5f;
            float oy = (h - 24f * s) * 0.5f;
            p.setStrokeWidth(Math.max(1.8f, 2.0f * s));
            c.save();
            c.translate(ox, oy);
            switch (id) {
                case ICON_APPS: // Download tray
                    c.drawLine(12 * s, 4 * s, 12 * s, 14 * s, p);
                    path.reset();
                    path.moveTo(8 * s, 10.5f * s);
                    path.lineTo(12 * s, 14.5f * s);
                    path.lineTo(16 * s, 10.5f * s);
                    c.drawPath(path, p);
                    path.reset();
                    path.moveTo(5 * s, 15.5f * s);
                    path.lineTo(5 * s, 19 * s);
                    path.lineTo(19 * s, 19 * s);
                    path.lineTo(19 * s, 15.5f * s);
                    c.drawPath(path, p);
                    break;
                case ICON_KEYBOARD:
                    rf.set(2.5f * s, 6.5f * s, 21.5f * s, 17.5f * s);
                    c.drawRoundRect(rf, 2.5f * s, 2.5f * s, p);
                    for (int row = 0; row < 2; row++) {
                        float y = (10f + row * 3f) * s;
                        for (int col = 0; col < 4; col++) {
                            float x = (6.2f + col * 3.8f) * s;
                            c.drawCircle(x, y, 0.9f * s, pf);
                        }
                    }
                    c.drawLine(8 * s, 15.3f * s, 16 * s, 15.3f * s, p);
                    break;
                case ICON_MOUSE:
                    rf.set(6.5f * s, 3.5f * s, 17.5f * s, 20.5f * s);
                    c.drawRoundRect(rf, 5.5f * s, 5.5f * s, p);
                    c.drawLine(12 * s, 7f * s, 12 * s, 10.5f * s, p);
                    break;
                case ICON_DISPLAY:
                    rf.set(3 * s, 4.5f * s, 21 * s, 16 * s);
                    c.drawRoundRect(rf, 2f * s, 2f * s, p);
                    c.drawLine(12 * s, 16 * s, 12 * s, 19.5f * s, p);
                    c.drawLine(8 * s, 19.5f * s, 16 * s, 19.5f * s, p);
                    break;
                case ICON_TV:
                    rf.set(2.5f * s, 5f * s, 18.5f * s, 16.5f * s);
                    c.drawRoundRect(rf, 2f * s, 2f * s, p);
                    c.drawLine(8 * s, 19.5f * s, 14 * s, 19.5f * s, p);
                    path.reset();
                    path.moveTo(15.5f * s, 10.5f * s);
                    path.lineTo(21.5f * s, 10.5f * s);
                    path.moveTo(19f * s, 8f * s);
                    path.lineTo(21.5f * s, 10.5f * s);
                    path.lineTo(19f * s, 13f * s);
                    c.drawPath(path, p);
                    break;
                case ICON_SUN:
                    c.drawCircle(12 * s, 12 * s, 4.2f * s, p);
                    for (int a = 0; a < 8; a++) {
                        double rad = Math.toRadians(a * 45);
                        float x1 = (float) (12 + Math.cos(rad) * 7.2) * s;
                        float y1 = (float) (12 + Math.sin(rad) * 7.2) * s;
                        float x2 = (float) (12 + Math.cos(rad) * 9.5) * s;
                        float y2 = (float) (12 + Math.sin(rad) * 9.5) * s;
                        c.drawLine(x1, y1, x2, y2, p);
                    }
                    break;
                case ICON_CURSOR: // Arrow + glow spark
                    c.drawCircle(8.5f * s, 8.5f * s, 4.5f * s, p);
                    path.reset();
                    path.moveTo(7 * s, 6 * s);
                    path.lineTo(7 * s, 19 * s);
                    path.lineTo(10.5f * s, 15.8f * s);
                    path.lineTo(13.2f * s, 20.2f * s);
                    path.lineTo(15.2f * s, 19f * s);
                    path.lineTo(12.6f * s, 14.8f * s);
                    path.lineTo(17.2f * s, 14.8f * s);
                    path.close();
                    c.drawPath(path, pf);
                    break;
                case ICON_KEYS: // Command/control keys
                    rf.set(3.5f * s, 5.5f * s, 20.5f * s, 18.5f * s);
                    c.drawRoundRect(rf, 2.5f * s, 2.5f * s, p);
                    c.drawLine(7 * s, 10 * s, 11 * s, 10 * s, p);
                    c.drawLine(13 * s, 10 * s, 17 * s, 10 * s, p);
                    c.drawLine(7 * s, 14 * s, 17 * s, 14 * s, p);
                    break;
                case ICON_SLEEP: // Crescent moon
                    path.reset();
                    path.moveTo(15.5f * s, 4.5f * s);
                    path.cubicTo(11f * s, 5f * s, 8f * s, 9f * s, 8.8f * s, 13.8f * s);
                    path.cubicTo(9.5f * s, 17.8f * s, 13.2f * s, 20.2f * s, 17.2f * s, 19.2f * s);
                    path.cubicTo(15f * s, 18.6f * s, 13.2f * s, 16.5f * s, 13.2f * s, 13.5f * s);
                    path.cubicTo(13.2f * s, 9.6f * s, 15.2f * s, 6.8f * s, 18f * s, 5.2f * s);
                    c.drawPath(path, p);
                    break;
                case ICON_BUILTIN: // 2x2 Windows-style squares
                    rf.set(4 * s, 4 * s, 10.8f * s, 10.8f * s);
                    c.drawRoundRect(rf, 1.5f * s, 1.5f * s, p);
                    rf.set(13.2f * s, 4 * s, 20 * s, 10.8f * s);
                    c.drawRoundRect(rf, 1.5f * s, 1.5f * s, p);
                    rf.set(4 * s, 13.2f * s, 10.8f * s, 20 * s);
                    c.drawRoundRect(rf, 1.5f * s, 1.5f * s, p);
                    rf.set(13.2f * s, 13.2f * s, 20 * s, 20 * s);
                    c.drawRoundRect(rf, 1.5f * s, 1.5f * s, p);
                    break;
                case ICON_SOUND:
                    path.reset();
                    path.moveTo(4 * s, 9.5f * s);
                    path.lineTo(8 * s, 9.5f * s);
                    path.lineTo(13 * s, 5.5f * s);
                    path.lineTo(13 * s, 18.5f * s);
                    path.lineTo(8 * s, 14.5f * s);
                    path.lineTo(4 * s, 14.5f * s);
                    path.close();
                    c.drawPath(path, p);
                    rf.set(13.5f * s, 8.5f * s, 17.5f * s, 15.5f * s);
                    c.drawArc(rf, -50, 100, false, p);
                    rf.set(13.5f * s, 5.5f * s, 20.5f * s, 18.5f * s);
                    c.drawArc(rf, -55, 110, false, p);
                    break;
                case ICON_GAMEPAD:
                    rf.set(2.5f * s, 7f * s, 21.5f * s, 17.5f * s);
                    c.drawRoundRect(rf, 5f * s, 5f * s, p);
                    c.drawLine(7.5f * s, 10f * s, 7.5f * s, 14.5f * s, p);
                    c.drawLine(5.2f * s, 12.2f * s, 9.8f * s, 12.2f * s, p);
                    c.drawCircle(15.5f * s, 11f * s, 1.1f * s, pf);
                    c.drawCircle(17.8f * s, 13.4f * s, 1.1f * s, pf);
                    break;
                case ICON_CLIPBOARD:
                    rf.set(5 * s, 5.5f * s, 19 * s, 20 * s);
                    c.drawRoundRect(rf, 2f * s, 2f * s, p);
                    rf.set(8.5f * s, 3.5f * s, 15.5f * s, 7.2f * s);
                    c.drawRoundRect(rf, 1.2f * s, 1.2f * s, p);
                    c.drawLine(8.5f * s, 11.5f * s, 15.5f * s, 11.5f * s, p);
                    c.drawLine(8.5f * s, 15f * s, 13.5f * s, 15f * s, p);
                    break;
                case ICON_RUN:
                    path.reset();
                    path.moveTo(7 * s, 5 * s);
                    path.lineTo(19 * s, 12 * s);
                    path.lineTo(7 * s, 19 * s);
                    path.close();
                    c.drawPath(path, pf);
                    break;
                case ICON_ZOOM:
                    c.drawCircle(10.8f * s, 10.8f * s, 6f * s, p);
                    c.drawLine(15.2f * s, 15.2f * s, 20 * s, 20 * s, p);
                    c.drawLine(8.3f * s, 10.8f * s, 13.3f * s, 10.8f * s, p);
                    break;
                case ICON_LOGS:
                    rf.set(3.5f * s, 4.5f * s, 20.5f * s, 19.5f * s);
                    c.drawRoundRect(rf, 2f * s, 2f * s, p);
                    path.reset();
                    path.moveTo(7 * s, 9.5f * s);
                    path.lineTo(10 * s, 12 * s);
                    path.lineTo(7 * s, 14.5f * s);
                    c.drawPath(path, p);
                    c.drawLine(11.5f * s, 14.5f * s, 16.5f * s, 14.5f * s, p);
                    break;
                case ICON_RESTART:
                    rf.set(4.5f * s, 4.5f * s, 19.5f * s, 19.5f * s);
                    c.drawArc(rf, -50, 290, false, p);
                    path.reset();
                    path.moveTo(15.5f * s, 4.5f * s);
                    path.lineTo(19.5f * s, 4.5f * s);
                    path.lineTo(19.5f * s, 8.8f * s);
                    c.drawPath(path, p);
                    break;
                case ICON_HOME:
                    path.reset();
                    path.moveTo(4 * s, 11.5f * s);
                    path.lineTo(12 * s, 4.5f * s);
                    path.lineTo(20 * s, 11.5f * s);
                    c.drawPath(path, p);
                    path.reset();
                    path.moveTo(6.5f * s, 10.5f * s);
                    path.lineTo(6.5f * s, 19.5f * s);
                    path.lineTo(17.5f * s, 19.5f * s);
                    path.lineTo(17.5f * s, 10.5f * s);
                    c.drawPath(path, p);
                    break;
                case ICON_STOP:
                    rf.set(5 * s, 5 * s, 19 * s, 19 * s);
                    c.drawRoundRect(rf, 2.5f * s, 2.5f * s, pf);
                    break;
                case ICON_THEME:
                    // Crisp half-filled circle (System / Dark / Light contrast icon)
                    c.drawCircle(12 * s, 12 * s, 7.5f * s, p);
                    rf.set(4.5f * s, 4.5f * s, 19.5f * s, 19.5f * s);
                    c.drawArc(rf, 90, 180, true, pf);
                    break;
                case ICON_TASKBAR:
                    // Crisp display frame + bottom taskbar with centered icons
                    rf.set(3.5f * s, 5 * s, 20.5f * s, 19 * s);
                    c.drawRoundRect(rf, 2.2f * s, 2.2f * s, p);
                    c.drawLine(3.5f * s, 14.2f * s, 20.5f * s, 14.2f * s, p);
                    c.drawCircle(9.2f * s, 16.6f * s, 0.9f * s, pf);
                    c.drawCircle(12.0f * s, 16.6f * s, 0.9f * s, pf);
                    c.drawCircle(14.8f * s, 16.6f * s, 0.9f * s, pf);
                    break;
                case ICON_UPDATE:
                    // Clean downward arrow into bottom tray
                    c.drawLine(12 * s, 4.5f * s, 12 * s, 14.8f * s, p);
                    path.reset();
                    path.moveTo(7.8f * s, 11 * s);
                    path.lineTo(12 * s, 15.2f * s);
                    path.lineTo(16.2f * s, 11 * s);
                    c.drawPath(path, p);
                    c.drawLine(5 * s, 19 * s, 19 * s, 19 * s, p);
                    break;
                case ICON_SHIELD:
                    // Shield outline with small inner dot (Root & Shizuku tools)
                    path.reset();
                    path.moveTo(12 * s, 3.8f * s);
                    path.lineTo(19 * s, 6.6f * s);
                    path.lineTo(19 * s, 12.2f * s);
                    path.quadTo(19 * s, 17.6f * s, 12 * s, 20.4f * s);
                    path.quadTo(5 * s, 17.6f * s, 5 * s, 12.2f * s);
                    path.lineTo(5 * s, 6.6f * s);
                    path.close();
                    c.drawPath(path, p);
                    c.drawCircle(12 * s, 11.8f * s, 1.5f * s, pf);
                    break;
                default:
                    c.drawCircle(12 * s, 12 * s, 5 * s, p);
                    break;
            }
            c.restore();
        }
    }
}
