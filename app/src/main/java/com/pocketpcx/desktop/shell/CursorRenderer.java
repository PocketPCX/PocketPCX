package com.pocketpcx.desktop.shell;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;

/**
 * Shared vector cursor, flashlight spotlight halo, and click ripple renderer used by both
 * {@link PocketNtPanelView} and the live preview in the Cursor & Flashlight Studio.
 */
public final class CursorRenderer {
    public static final String[] STYLE_NAMES = {
            "White", "Black", "Cyan", "Gold", "Red", "Purple", "Cross", "Ring"
    };
    public static final int[] STYLE_FILL = {
            0xFFFFFFFF, // 0 White
            0xFF0A0F1A, // 1 Black
            0xFF00E5FF, // 2 Cyan
            0xFFFBBF24, // 3 Gold
            0xFFFB7185, // 4 Red
            0xFFC084FC, // 5 Purple
            0xFFFFFFFF, // 6 Crosshair
            0xFF38BDF8  // 7 Ring
    };
    public static final int[] STYLE_STROKE = {
            0xFF0A0F1A, // 0 White arrow -> dark outline
            0xFFFFFFFF, // 1 Black arrow -> crisp white outline
            0xFF042F46, // 2 Cyan
            0xFF1C1917, // 3 Gold
            0xFF111827, // 4 Red
            0xFF0F172A, // 5 Purple
            0xFF0A0F1A, // 6 Crosshair outer stroke
            0xFF0A0F1A  // 7 Ring outer stroke
    };

    public static final String[] FLASH_NAMES = {
            "White", "Cyan", "Gold", "Rose", "Lime"
    };
    public static final int[] FLASH_COLORS = {
            0xFFFFF8DC, // 0 Warm White flashlight
            0xFF22D3EE, // 1 Cyan glow
            0xFFFCD34D, // 2 Gold beam
            0xFFFB7185, // 3 Rose glow
            0xFF4ADE80  // 4 Lime glow
    };

    private static final Paint GLOW_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint RIPPLE_PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private CursorRenderer() { }

    public static int flashColor(int idx) {
        if (idx < 0 || idx >= FLASH_COLORS.length) return FLASH_COLORS[0];
        return FLASH_COLORS[idx];
    }

    public static int styleFill(int idx) {
        if (idx < 0 || idx >= STYLE_FILL.length) return STYLE_FILL[0];
        return STYLE_FILL[idx];
    }

    public static int styleStroke(int idx) {
        if (idx < 0 || idx >= STYLE_STROKE.length) return STYLE_STROKE[0];
        return STYLE_STROKE[idx];
    }

    /** Draws a soft radial flashlight / spotlight halo centered slightly into the pointer body. */
    public static void drawSpotlight(Canvas canvas, float px, float py, float dpUnit,
                                     int colorIdx, int sizeDp, int alphaPct, int styleIdx, int scalePct) {
        int base = flashColor(colorIdx);
        int r = Color.red(base), g = Color.green(base), b = Color.blue(base);
        float radius = Math.max(20f, Math.min(140f, sizeDp)) * dpUnit;
        int peakA = Math.round(255f * Math.max(15, Math.min(95, alphaPct)) / 100f);

        // Center beam at pointer tip for Cross/Ring, slightly behind tip for arrows
        float s = Math.max(0.75f, Math.min(2.2f, scalePct / 100f)) * dpUnit;
        float cx = (styleIdx >= 6) ? px : px + 4.5f * s;
        float cy = (styleIdx >= 6) ? py : py + 7.5f * s;

        RadialGradient rg = new RadialGradient(
                cx, cy, radius,
                new int[]{
                        Color.argb(peakA, r, g, b),
                        Color.argb(Math.round(peakA * 0.52f), r, g, b),
                        Color.argb(Math.round(peakA * 0.14f), r, g, b),
                        Color.argb(0, r, g, b)
                },
                new float[]{0f, 0.34f, 0.72f, 1f},
                Shader.TileMode.CLAMP
        );
        GLOW_PAINT.setStyle(Paint.Style.FILL);
        GLOW_PAINT.setShader(rg);
        canvas.drawCircle(cx, cy, radius, GLOW_PAINT);
        GLOW_PAINT.setShader(null);
    }

    /** Draws an expanding fade-out ring at the tap/click location (progress 0..1). */
    public static void drawClickRipple(Canvas canvas, float px, float py, float dpUnit,
                                       float progress, boolean rightClick, int flashColorIdx) {
        if (progress <= 0f || progress >= 1f) return;
        int col = rightClick ? 0xFFFB7185 : (flashColorIdx == 0 ? 0xFF38BDF8 : flashColor(flashColorIdx));
        float eased = 1f - (1f - progress) * (1f - progress);
        float radius = (6f + 26f * eased) * dpUnit;
        int alpha = Math.round(215f * (1f - progress));
        RIPPLE_PAINT.setStyle(Paint.Style.STROKE);
        RIPPLE_PAINT.setStrokeWidth(Math.max(1.4f, (2.8f - 1.6f * progress) * dpUnit));
        RIPPLE_PAINT.setColor(Color.argb(alpha, Color.red(col), Color.green(col), Color.blue(col)));
        canvas.drawCircle(px, py, radius, RIPPLE_PAINT);
    }

    /** Draws the selected arrow/crosshair/ring cursor with hotspot at (px, py). */
    public static void drawCursor(Canvas canvas, float px, float py, float dpUnit,
                                  int styleIdx, int scalePct,
                                  Path path, Paint fillPaint, Paint strokePaint) {
        float scale = Math.max(0.75f, Math.min(2.2f, scalePct / 100f));
        float s = dpUnit * scale;
        int fill = styleFill(styleIdx);
        int stroke = styleStroke(styleIdx);

        if (styleIdx == 6) {
            // Pro dual-contrast crosshair
            float arm = 10f * s;
            float gap = 3.2f * s;
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setColor(stroke);
            strokePaint.setStrokeWidth(Math.max(2.6f, 3.6f * dpUnit));
            canvas.drawLine(px - arm, py, px - gap, py, strokePaint);
            canvas.drawLine(px + gap, py, px + arm, py, strokePaint);
            canvas.drawLine(px, py - arm, px, py - gap, strokePaint);
            canvas.drawLine(px, py + gap, px, py + arm, strokePaint);

            fillPaint.setStyle(Paint.Style.STROKE);
            fillPaint.setStrokeCap(Paint.Cap.ROUND);
            fillPaint.setColor(fill);
            fillPaint.setStrokeWidth(Math.max(1.4f, 1.8f * dpUnit));
            canvas.drawLine(px - arm, py, px - gap, py, fillPaint);
            canvas.drawLine(px + gap, py, px + arm, py, fillPaint);
            canvas.drawLine(px, py - arm, px, py - gap, fillPaint);
            canvas.drawLine(px, py + gap, px, py + arm, fillPaint);

            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xFF00E5FF);
            canvas.drawCircle(px, py, Math.max(1.6f, 1.9f * s), fillPaint);
            return;
        }

        if (styleIdx == 7) {
            // Precision target ring
            float rad = 8.5f * s;
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setColor(stroke);
            strokePaint.setStrokeWidth(Math.max(3.2f, 4.2f * dpUnit));
            canvas.drawCircle(px, py, rad, strokePaint);

            fillPaint.setStyle(Paint.Style.STROKE);
            fillPaint.setColor(fill);
            fillPaint.setStrokeWidth(Math.max(1.6f, 2.2f * dpUnit));
            canvas.drawCircle(px, py, rad, fillPaint);

            fillPaint.setStyle(Paint.Style.FILL);
            fillPaint.setColor(0xFFFFFFFF);
            canvas.drawCircle(px, py, Math.max(2f, 2.3f * s), fillPaint);
            strokePaint.setStrokeWidth(Math.max(1f, 1.1f * dpUnit));
            canvas.drawCircle(px, py, Math.max(2f, 2.3f * s), strokePaint);
            return;
        }

        // Crisp classic arrow polygon with hotspot exactly at (px, py)
        path.reset();
        path.moveTo(px, py);
        path.lineTo(px, py + 17.5f * s);
        path.lineTo(px + 4.3f * s, py + 13.4f * s);
        path.lineTo(px + 7.6f * s, py + 19.6f * s);
        path.lineTo(px + 10.2f * s, py + 18.3f * s);
        path.lineTo(px + 6.9f * s, py + 12.1f * s);
        path.lineTo(px + 12.6f * s, py + 12.1f * s);
        path.close();

        // Subtle outer contrast drop stroke for crispness on both dark & white windows
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setColor(stroke);
        strokePaint.setStrokeWidth(Math.max(1.4f, 1.75f * dpUnit * Math.min(1.35f, scale)));

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(fill);

        canvas.drawPath(path, fillPaint);
        canvas.drawPath(path, strokePaint);
    }
}
