package com.pocketpcx.desktop.shell;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Interactive Cursor & Flashlight Studio dialog with a live split Dark/Light preview canvas,
 * 8 pointer styles (including Black, White, Neon colors, Crosshair, Ring), arrow size slider,
 * radial flashlight spotlight beam controls, and tap-to-test click ripple.
 */
public final class CursorStudioDialog {

    private CursorStudioDialog() { }

    public interface OnApplied {
        void onSaved(DesktopDisplayPrefs updated);
    }

    public static void show(Context ctx, OnApplied callback) {
        final DesktopDisplayPrefs draft = DesktopDisplayPrefs.load(ctx);
        final Dialog dlg = new Dialog(ctx);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlg.setCanceledOnTouchOutside(true);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xF6162135, 0xF70C1322});
        cardBg.setCornerRadius(dp(ctx, 20));
        cardBg.setStroke(Math.max(1, dp(ctx, 1)), 0x4594A3B8);
        card.setBackground(cardBg);
        card.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));

        // Header
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        hdr.setPadding(dp(ctx, 2), 0, 0, dp(ctx, 8));

        LinearLayout titleCol = new LinearLayout(ctx);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        TextView title = new TextView(ctx);
        title.setText("Arrow & Flashlight Studio");
        title.setTextSize(14.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        titleCol.addView(title);
        TextView sub = new TextView(ctx);
        sub.setText("Tap preview box to test ripple • Black/White & Glow");
        sub.setTextSize(10f);
        sub.setTextColor(0xFF94A3B8);
        titleCol.addView(sub);
        hdr.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextSize(13f);
        close.setTypeface(Typeface.DEFAULT_BOLD);
        close.setTextColor(0xFFE2E8F0);
        close.setGravity(Gravity.CENTER);
        close.setBackground(roundBox(ctx, 0x20FFFFFF, 0x35FFFFFF, 16));
        close.setOnClickListener(v -> dlg.dismiss());
        hdr.addView(close, new LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32)));
        card.addView(hdr);

        ScrollView sv = new ScrollView(ctx);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout form = new LinearLayout(ctx);
        form.setOrientation(LinearLayout.VERTICAL);

        // Live Split Dark / Light Preview Box
        final PreviewBox preview = new PreviewBox(ctx, draft);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 96));
        plp.bottomMargin = dp(ctx, 10);
        form.addView(preview, plp);

        // ---- Arrow Style Grid (2 rows x 4) ----
        form.addView(secLabel(ctx, "ARROW STYLE & COLOR"));
        final List<LinearLayout> styleChips = new ArrayList<>();
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(ctx);
            r.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(ctx, 5);
            for (int col = 0; col < 4; col++) {
                final int idx = row * 4 + col;
                LinearLayout chip = new LinearLayout(ctx);
                chip.setOrientation(LinearLayout.VERTICAL);
                chip.setGravity(Gravity.CENTER);
                chip.setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6));

                View swatch = new View(ctx);
                GradientDrawable sw = new GradientDrawable();
                sw.setShape(GradientDrawable.OVAL);
                sw.setColor(CursorRenderer.styleFill(idx));
                sw.setStroke(Math.max(2, dp(ctx, 2)), CursorRenderer.styleStroke(idx));
                swatch.setBackground(sw);
                chip.addView(swatch, new LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)));

                TextView lbl = new TextView(ctx);
                lbl.setText(CursorRenderer.STYLE_NAMES[idx]);
                lbl.setTextSize(9.5f);
                lbl.setTypeface(Typeface.DEFAULT_BOLD);
                lbl.setTextColor(0xFFF1F5F9);
                lbl.setPadding(0, dp(ctx, 3), 0, 0);
                chip.addView(lbl);

                styleChips.add(chip);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (col > 0) clp.leftMargin = dp(ctx, 5);
                r.addView(chip, clp);
            }
            form.addView(r, rlp);
        }

        Runnable refreshStyleChips = () -> {
            for (int i = 0; i < styleChips.size(); i++) {
                boolean act = i == draft.cursorStyle;
                styleChips.get(i).setBackground(roundBox(ctx,
                        act ? 0x380EA5E9 : 0x16FFFFFF,
                        act ? 0xFF38BDF8 : 0x2A94A3B8, 10));
            }
        };
        refreshStyleChips.run();
        for (int i = 0; i < styleChips.size(); i++) {
            final int idx = i;
            styleChips.get(i).setOnClickListener(v -> {
                draft.cursorStyle = idx;
                refreshStyleChips.run();
                preview.invalidate();
            });
        }

        // ---- Arrow Size Slider (75..220%) ----
        final TextView sizeLbl = secLabel(ctx, "ARROW SIZE: " + draft.cursorScalePct + "%");
        form.addView(sizeLbl);
        SeekBar sizeSeek = new SeekBar(ctx);
        sizeSeek.setMax(145); // 75..220
        sizeSeek.setProgress(Math.max(0, Math.min(145, draft.cursorScalePct - 75)));
        sizeSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                draft.cursorScalePct = 75 + p;
                sizeLbl.setText("ARROW SIZE: " + draft.cursorScalePct + "%");
                preview.invalidate();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        form.addView(sizeSeek);

        // ---- Flashlight Glow Controls ----
        final LinearLayout flashBox = new LinearLayout(ctx);
        flashBox.setOrientation(LinearLayout.VERTICAL);
        flashBox.setBackground(roundBox(ctx, 0x14FFFFFF, 0x2894A3B8, 14));
        flashBox.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
        LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fblp.topMargin = dp(ctx, 8);

        CheckBox cbFlash = new CheckBox(ctx);
        cbFlash.setText("Flashlight Glow / Spotlight Halo");
        cbFlash.setTextSize(12.5f);
        cbFlash.setTypeface(Typeface.DEFAULT_BOLD);
        cbFlash.setTextColor(Color.WHITE);
        cbFlash.setChecked(draft.cursorFlashlight);
        flashBox.addView(cbFlash);

        final LinearLayout flashDetails = new LinearLayout(ctx);
        flashDetails.setOrientation(LinearLayout.VERTICAL);
        flashDetails.setVisibility(draft.cursorFlashlight ? View.VISIBLE : View.GONE);

        flashDetails.addView(secLabel(ctx, "BEAM COLOR"));
        LinearLayout colorRow = new LinearLayout(ctx);
        colorRow.setOrientation(LinearLayout.HORIZONTAL);
        final List<LinearLayout> colorChips = new ArrayList<>();
        for (int i = 0; i < CursorRenderer.FLASH_NAMES.length; i++) {
            final int ci = i;
            LinearLayout cc = new LinearLayout(ctx);
            cc.setOrientation(LinearLayout.HORIZONTAL);
            cc.setGravity(Gravity.CENTER);
            cc.setPadding(dp(ctx, 4), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6));
            View dot = new View(ctx);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(CursorRenderer.FLASH_COLORS[i]);
            dg.setStroke(dp(ctx, 1), 0x80000000);
            dot.setBackground(dg);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(ctx, 11), dp(ctx, 11));
            dlp.rightMargin = dp(ctx, 4);
            cc.addView(dot, dlp);
            TextView tv = new TextView(ctx);
            tv.setText(CursorRenderer.FLASH_NAMES[i]);
            tv.setTextSize(9f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setTextColor(0xFFF1F5F9);
            cc.addView(tv);
            colorChips.add(cc);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) clp.leftMargin = dp(ctx, 4);
            colorRow.addView(cc, clp);
            cc.setOnClickListener(v -> {
                draft.cursorFlashColor = ci;
                for (int j = 0; j < colorChips.size(); j++) {
                    boolean act = j == draft.cursorFlashColor;
                    colorChips.get(j).setBackground(roundBox(ctx,
                            act ? 0x3A38BDF8 : 0x16FFFFFF,
                            act ? CursorRenderer.FLASH_COLORS[j] : 0x2A94A3B8, 9));
                }
                preview.invalidate();
            });
        }
        for (int j = 0; j < colorChips.size(); j++) {
            boolean act = j == draft.cursorFlashColor;
            colorChips.get(j).setBackground(roundBox(ctx,
                    act ? 0x3A38BDF8 : 0x16FFFFFF,
                    act ? CursorRenderer.FLASH_COLORS[j] : 0x2A94A3B8, 9));
        }
        flashDetails.addView(colorRow);

        final TextView beamLbl = secLabel(ctx, "BEAM SIZE: " + draft.cursorFlashSizeDp + " dp");
        flashDetails.addView(beamLbl);
        SeekBar beamSeek = new SeekBar(ctx);
        beamSeek.setMax(84); // 36..120
        beamSeek.setProgress(Math.max(0, Math.min(84, draft.cursorFlashSizeDp - 36)));
        beamSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                draft.cursorFlashSizeDp = 36 + p;
                beamLbl.setText("BEAM SIZE: " + draft.cursorFlashSizeDp + " dp");
                preview.invalidate();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        flashDetails.addView(beamSeek);

        final TextView alphaLbl = secLabel(ctx, "GLOW BRIGHTNESS: " + draft.cursorFlashAlpha + "%");
        flashDetails.addView(alphaLbl);
        SeekBar alphaSeek = new SeekBar(ctx);
        alphaSeek.setMax(65); // 25..90
        alphaSeek.setProgress(Math.max(0, Math.min(65, draft.cursorFlashAlpha - 25)));
        alphaSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                draft.cursorFlashAlpha = 25 + p;
                alphaLbl.setText("GLOW BRIGHTNESS: " + draft.cursorFlashAlpha + "%");
                preview.invalidate();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        flashDetails.addView(alphaSeek);

        flashBox.addView(flashDetails);
        cbFlash.setOnCheckedChangeListener((b, checked) -> {
            draft.cursorFlashlight = checked;
            flashDetails.setVisibility(checked ? View.VISIBLE : View.GONE);
            preview.invalidate();
        });
        form.addView(flashBox, fblp);

        // Click Ripple Toggle
        CheckBox cbRipple = new CheckBox(ctx);
        cbRipple.setText("Click ripple ring animation on tap");
        cbRipple.setTextSize(12f);
        cbRipple.setTextColor(0xFFE2E8F0);
        cbRipple.setChecked(draft.cursorClickRipple);
        cbRipple.setOnCheckedChangeListener((b, checked) -> {
            draft.cursorClickRipple = checked;
            preview.invalidate();
        });
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crlp.topMargin = dp(ctx, 6);
        form.addView(cbRipple, crlp);

        sv.addView(form);
        card.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Footer buttons
        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(ctx, 10), 0, 0);

        TextView resetBtn = new TextView(ctx);
        resetBtn.setText("Reset");
        resetBtn.setTextSize(12f);
        resetBtn.setTypeface(Typeface.DEFAULT_BOLD);
        resetBtn.setTextColor(0xFFCBD5E1);
        resetBtn.setGravity(Gravity.CENTER);
        resetBtn.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        resetBtn.setBackground(roundBox(ctx, 0x1AFFFFFF, 0x3594A3B8, 12));
        resetBtn.setOnClickListener(v -> {
            draft.cursorStyle = 0;
            draft.cursorScalePct = 100;
            draft.cursorFlashlight = false;
            draft.cursorFlashColor = 0;
            draft.cursorFlashSizeDp = 64;
            draft.cursorFlashAlpha = 55;
            draft.cursorClickRipple = true;
            cbFlash.setChecked(false);
            cbRipple.setChecked(true);
            sizeSeek.setProgress(25);
            beamSeek.setProgress(28);
            alphaSeek.setProgress(30);
            refreshStyleChips.run();
            preview.invalidate();
        });
        footer.addView(resetBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        View gap = new View(ctx);
        footer.addView(gap, new LinearLayout.LayoutParams(dp(ctx, 8), 1));

        TextView applyBtn = new TextView(ctx);
        applyBtn.setText("Apply Arrow & Glow");
        applyBtn.setTextSize(12.5f);
        applyBtn.setTypeface(Typeface.DEFAULT_BOLD);
        applyBtn.setTextColor(Color.WHITE);
        applyBtn.setGravity(Gravity.CENTER);
        applyBtn.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        GradientDrawable abg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xFF0284C7, 0xFF2563EB});
        abg.setCornerRadius(dp(ctx, 12));
        applyBtn.setBackground(abg);
        applyBtn.setOnClickListener(v -> {
            draft.save(ctx);
            dlg.dismiss();
            if (callback != null) callback.onSaved(draft);
        });
        footer.addView(applyBtn, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(footer);

        dlg.setContentView(card);
        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            WindowManager.LayoutParams wlp = w.getAttributes();
            wlp.width = Math.min(dp(ctx, 372), Math.round(dm.widthPixels * 0.92f));
            wlp.height = Math.min(dp(ctx, 560), Math.round(dm.heightPixels * 0.90f));
            wlp.dimAmount = 0.48f;
            w.setAttributes(wlp);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dlg.show();
    }

    private static TextView secLabel(Context ctx, String s) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextSize(9.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(0xFF94A3B8);
        tv.setPadding(dp(ctx, 2), dp(ctx, 7), 0, dp(ctx, 4));
        return tv;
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

    /** Interactive split Dark / Light canvas previewing live arrow + flashlight + click ripple. */
    private static final class PreviewBox extends View {
        private final DesktopDisplayPrefs prefs;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float cursorX = -1f, cursorY = -1f;
        private long rippleMs = 0L;

        PreviewBox(Context ctx, DesktopDisplayPrefs prefs) {
            super(ctx);
            this.prefs = prefs;
            txt.setTextSize(dp(ctx, 9));
            txt.setTypeface(Typeface.DEFAULT_BOLD);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN
                    || e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                cursorX = Math.max(8, Math.min(getWidth() - 8, e.getX()));
                cursorY = Math.max(8, Math.min(getHeight() - 8, e.getY()));
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && prefs.cursorClickRipple) {
                    rippleMs = SystemClock.uptimeMillis();
                }
                invalidate();
                return true;
            }
            return super.onTouchEvent(e);
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            float rad = dp(getContext(), 14);
            float dpUnit = getResources().getDisplayMetrics().density;

            // Clip rounded rect
            path.reset();
            path.addRoundRect(0, 0, w, h, rad, rad, Path.Direction.CW);
            c.save();
            c.clipPath(path);

            // Left half: Dark desktop • Right half: Light Windows app
            bg.setColor(0xFF0F172A);
            c.drawRect(0, 0, w * 0.5f, h, bg);
            bg.setColor(0xFFF1F5F9);
            c.drawRect(w * 0.5f, 0, w, h, bg);

            txt.setColor(0x88FFFFFF);
            c.drawText("DARK", dpUnit * 10, dpUnit * 16, txt);
            txt.setColor(0x880F172A);
            c.drawText("LIGHT", w * 0.5f + dpUnit * 10, dpUnit * 16, txt);

            float px = cursorX >= 0 ? cursorX : w * 0.5f - dpUnit * 4;
            float py = cursorY >= 0 ? cursorY : h * 0.44f;

            if (prefs.cursorClickRipple && rippleMs > 0L) {
                float elapsed = (SystemClock.uptimeMillis() - rippleMs) / 260f;
                if (elapsed < 1f) {
                    CursorRenderer.drawClickRipple(c, px, py, dpUnit, elapsed, false, prefs.cursorFlashColor);
                    postInvalidateOnAnimation();
                } else {
                    rippleMs = 0L;
                }
            }
            if (prefs.cursorFlashlight) {
                CursorRenderer.drawSpotlight(c, px, py, dpUnit,
                        prefs.cursorFlashColor, prefs.cursorFlashSizeDp, prefs.cursorFlashAlpha,
                        prefs.cursorStyle, prefs.cursorScalePct);
            }
            CursorRenderer.drawCursor(c, px, py, dpUnit,
                    prefs.cursorStyle, prefs.cursorScalePct, path, fill, stroke);
            c.restore();

            // Crisp border
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeWidth(Math.max(1f, dpUnit));
            stroke.setColor(0x5594A3B8);
            c.drawRoundRect(0, 0, w, h, rad, rad, stroke);
        }
    }
}
