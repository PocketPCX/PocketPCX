package com.pocketpcx.desktop.shell;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

/**
 * PocketPCX signature Vertical Tactile Scroll & Mouse Capsule.
 *
 * Distinct vertical glassmorphic edge rail (NOT a bulky bottom horizontal bar):
 * - Top grip (⠿): drag vertically anywhere, snap magnetically to Left/Right edge,
 *   or double-tap to collapse into a slim bezel pull-tab (↕).
 * - Precision ▲ / ▼ nudge buttons (tap = 1 notch, hold = continuous scroll).
 * - Tactile roller track with engraved moving ticks, glowing puck, haptics,
 *   and inertial momentum glide when flicked up/down.
 * - Micro split L / R quick-click buttons for effortless left/right mouse clicks.
 * - Auto-dims to 42% opacity when idle so it never distracts from the desktop.
 */
public final class ScrollCapsuleView extends View {
    public interface Listener {
        void onScroll(int wheelDelta);
        void onLeftClick();
        void onRightClick();
        void onPositionChanged(boolean alignRight, float yFraction, boolean collapsed);
    }

    private static final int ZONE_NONE = 0;
    private static final int ZONE_GRIP = 1;
    private static final int ZONE_UP = 2;
    private static final int ZONE_WHEEL = 3;
    private static final int ZONE_DOWN = 4;
    private static final int ZONE_LEFT = 5;
    private static final int ZONE_RIGHT = 6;
    private static final int ZONE_TAB = 7;

    private static final float IDLE_ALPHA = 0.44f;
    private static final long IDLE_DELAY_MS = 2600L;
    private static final long HOLD_INITIAL_MS = 320L;
    private static final long HOLD_REPEAT_MS = 75L;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();
    private final RectF capsuleRect = new RectF();
    private final RectF trackRect = new RectF();
    private final RectF puckRect = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private boolean alignRight = true;
    private boolean collapsed = false;
    private float yFraction = 0.36f;

    // Live interaction state
    private int activeZone = ZONE_NONE;
    private float downRawX, downRawY, downViewX, downViewY;
    private float lastDragY;
    private float scrollAccum = 0f;
    private float tickOffset = 0f;       // animated ruler lines on roller track
    private float puckOffset = 0f;       // -1..+1 elastic visual displacement
    private float momentumVy = 0f;       // px/sec inertial scroll velocity
    private long lastGripTapMs = 0L;
    private VelocityTracker velocityTracker;
    private boolean momentumRunning = false;
    private long lastFrameNs = 0L;
    private boolean holdingArrow = false;
    private int holdDir = 0;

    private final Runnable dimRunnable = () -> {
        if (activeZone == ZONE_NONE && !momentumRunning) {
            animate().alpha(IDLE_ALPHA).setDuration(320).start();
        }
    };

    private final Runnable holdRunnable = new Runnable() {
        @Override
        public void run() {
            if (!holdingArrow || holdDir == 0) return;
            emitNotch(holdDir);
            tickOffset += holdDir * dp(6);
            puckOffset = -holdDir * 0.42f;
            invalidate();
            handler.postDelayed(this, HOLD_REPEAT_MS);
        }
    };

    private final Runnable momentumStep = new Runnable() {
        @Override
        public void run() {
            if (!momentumRunning) return;
            long now = System.nanoTime();
            float dt = lastFrameNs > 0 ? Math.min(0.05f, (now - lastFrameNs) / 1_000_000_000f) : 0.016f;
            lastFrameNs = now;

            // Friction decay
            float dy = momentumVy * dt;
            momentumVy *= (float) Math.pow(0.09, dt);
            tickOffset += dy;
            puckOffset = Math.max(-0.85f, Math.min(0.85f, momentumVy / dp(1600)));

            // Natural scroll: drag/flick UP = scroll DOWN (-120), drag/flick DOWN = scroll UP (+120)
            scrollAccum += dy;
            float notchPx = Math.max(1f, dp(19));
            while (Math.abs(scrollAccum) >= notchPx) {
                int dir = scrollAccum > 0 ? 1 : -1;
                scrollAccum -= dir * notchPx;
                emitNotch(dir);
            }

            if (Math.abs(momentumVy) < dp(35)) {
                momentumRunning = false;
                momentumVy = 0f;
                puckOffset = 0f;
                scheduleDim();
            } else {
                postOnAnimation(this);
            }
            invalidate();
        }
    };

    public ScrollCapsuleView(Context ctx) {
        super(ctx);
        setAlpha(IDLE_ALPHA);
        setClickable(true);
        setFocusable(false);
        setHapticFeedbackEnabled(true);
        setContentDescription("Scroll Rail");
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public boolean isAlignRight() { return alignRight; }
    public boolean isCollapsed() { return collapsed; }
    public float getYFraction() { return yFraction; }

    public void configure(boolean alignRight, float yFraction, boolean collapsed) {
        this.alignRight = alignRight;
        this.yFraction = Math.max(0.06f, Math.min(0.82f, yFraction));
        this.collapsed = collapsed;
        applyLayoutParams();
        requestLayout();
        invalidate();
    }

    public void applyLayoutParams() {
        ViewGroup.LayoutParams raw = getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
        int w = collapsed ? dpInt(22) : dpInt(42);
        int h = collapsed ? dpInt(58) : dpInt(212);
        lp.width = w;
        lp.height = h;
        View parent = getParent() instanceof View ? (View) getParent() : null;
        int ph = parent != null && parent.getHeight() > 0 ? parent.getHeight() : getResources().getDisplayMetrics().heightPixels;
        int topMax = Math.max(dpInt(16), ph - h - dpInt(56));
        lp.leftMargin = alignRight ? 0 : dpInt(collapsed ? 0 : 8);
        lp.rightMargin = alignRight ? dpInt(collapsed ? 0 : 8) : 0;
        lp.topMargin = Math.max(dpInt(14), Math.min(topMax, Math.round(ph * yFraction)));
        lp.gravity = android.view.Gravity.TOP | (alignRight ? android.view.Gravity.END : android.view.Gravity.START);
        setLayoutParams(lp);
    }

    public void wake() {
        handler.removeCallbacks(dimRunnable);
        animate().alpha(1f).setDuration(120).start();
    }

    private void scheduleDim() {
        handler.removeCallbacks(dimRunnable);
        handler.postDelayed(dimRunnable, IDLE_DELAY_MS);
    }

    private void stopMomentum() {
        momentumRunning = false;
        momentumVy = 0f;
        removeCallbacks(momentumStep);
    }

    private void emitNotch(int dir) {
        if (listener != null) {
            listener.onScroll(dir * 120);
        }
        try {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        } catch (Throwable ignored) {}
    }

    private int zoneFor(float y, float x) {
        if (collapsed) return ZONE_TAB;
        float h = getHeight();
        float w = getWidth();
        if (h <= 0 || w <= 0) return ZONE_NONE;
        if (y < h * 0.13f) return ZONE_GRIP;
        if (y < h * 0.25f) return ZONE_UP;
        if (y < h * 0.70f) return ZONE_WHEEL;
        if (y < h * 0.82f) return ZONE_DOWN;
        return x < w * 0.5f ? ZONE_LEFT : ZONE_RIGHT;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                wake();
                stopMomentum();
                activeZone = zoneFor(e.getY(), e.getX());
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                downViewX = getX();
                downViewY = getY();
                lastDragY = e.getRawY();
                scrollAccum = 0f;

                if (activeZone == ZONE_WHEEL) {
                    if (velocityTracker != null) velocityTracker.recycle();
                    velocityTracker = VelocityTracker.obtain();
                    velocityTracker.addMovement(e);
                } else if (activeZone == ZONE_UP || activeZone == ZONE_DOWN) {
                    holdDir = activeZone == ZONE_UP ? 1 : -1;
                    holdingArrow = true;
                    emitNotch(holdDir);
                    tickOffset += holdDir * dp(6);
                    puckOffset = -holdDir * 0.42f;
                    handler.postDelayed(holdRunnable, HOLD_INITIAL_MS);
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (activeZone == ZONE_WHEEL) {
                    if (velocityTracker != null) velocityTracker.addMovement(e);
                    float dy = e.getRawY() - lastDragY;
                    lastDragY = e.getRawY();
                    tickOffset += dy;
                    puckOffset = Math.max(-0.85f, Math.min(0.85f, puckOffset * 0.75f + (dy / Math.max(1f, dp(16))) * 0.45f));

                    // Sliding finger DOWN scrolls UP (+120); sliding UP scrolls DOWN (-120) — natural roller feel
                    scrollAccum += dy;
                    float notchPx = Math.max(1f, dp(18));
                    while (Math.abs(scrollAccum) >= notchPx) {
                        int dir = scrollAccum > 0 ? 1 : -1;
                        scrollAccum -= dir * notchPx;
                        emitNotch(dir);
                    }
                    invalidate();
                } else if (activeZone == ZONE_GRIP) {
                    View parent = getParent() instanceof View ? (View) getParent() : null;
                    if (parent != null) {
                        float ny = Math.max(dp(12), Math.min(parent.getHeight() - getHeight() - dp(50),
                                downViewY + (e.getRawY() - downRawY)));
                        float nx = Math.max(0f, Math.min(parent.getWidth() - getWidth(),
                                downViewX + (e.getRawX() - downRawX)));
                        setX(nx);
                        setY(ny);
                    }
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                holdingArrow = false;
                handler.removeCallbacks(holdRunnable);

                if (activeZone == ZONE_TAB && act == MotionEvent.ACTION_UP) {
                    collapsed = false;
                    applyLayoutParams();
                    notifyPosition();
                } else if (activeZone == ZONE_GRIP && act == MotionEvent.ACTION_UP) {
                    float moveDist = (float) Math.hypot(e.getRawX() - downRawX, e.getRawY() - downRawY);
                    if (moveDist < dp(10)) {
                        long now = System.currentTimeMillis();
                        if (now - lastGripTapMs < 360L) {
                            collapsed = true;
                            applyLayoutParams();
                            notifyPosition();
                            lastGripTapMs = 0L;
                        } else {
                            lastGripTapMs = now;
                        }
                    } else {
                        View parent = getParent() instanceof View ? (View) getParent() : null;
                        if (parent != null && parent.getWidth() > 0 && parent.getHeight() > 0) {
                            alignRight = (getX() + getWidth() * 0.5f) >= (parent.getWidth() * 0.5f);
                            yFraction = Math.max(0.06f, Math.min(0.82f, getY() / (float) parent.getHeight()));
                            setTranslationX(0f);
                            setTranslationY(0f);
                            applyLayoutParams();
                            notifyPosition();
                        }
                    }
                } else if (activeZone == ZONE_WHEEL) {
                    if (velocityTracker != null) {
                        velocityTracker.addMovement(e);
                        velocityTracker.computeCurrentVelocity(1000, dp(4200));
                        float vy = velocityTracker.getYVelocity();
                        velocityTracker.recycle();
                        velocityTracker = null;
                        if (Math.abs(vy) > dp(240)) {
                            momentumVy = vy;
                            momentumRunning = true;
                            lastFrameNs = System.nanoTime();
                            postOnAnimation(momentumStep);
                        } else {
                            puckOffset = 0f;
                        }
                    } else {
                        puckOffset = 0f;
                    }
                } else if (activeZone == ZONE_LEFT && act == MotionEvent.ACTION_UP) {
                    if (listener != null) listener.onLeftClick();
                    try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                } else if (activeZone == ZONE_RIGHT && act == MotionEvent.ACTION_UP) {
                    if (listener != null) listener.onRightClick();
                    try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                }

                activeZone = ZONE_NONE;
                if (!momentumRunning) {
                    puckOffset = 0f;
                    scheduleDim();
                }
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void notifyPosition() {
        if (listener != null) listener.onPositionChanged(alignRight, yFraction, collapsed);
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacksAndMessages(null);
        stopMomentum();
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (collapsed) {
            float rad = dp(10);
            float[] radii = alignRight
                    ? new float[]{rad, rad, 0, 0, 0, 0, rad, rad}
                    : new float[]{0, 0, rad, rad, rad, rad, 0, 0};
            Path p = new Path();
            p.addRoundRect(new RectF(0.5f, 1f, w - 0.5f, h - 1f), radii, Path.Direction.CW);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xD90A1324);
            c.drawPath(p, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.2f));
            paint.setColor(0xAA38BDF8);
            c.drawPath(p, paint);

            // Double vertical chevrons (↕)
            float cx = w * 0.5f;
            float cy = h * 0.5f;
            paint.setColor(0xFF7DD3FC);
            paint.setStrokeWidth(dp(1.6f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            drawChevron(c, cx, cy - dp(7), dp(4.5f), -1);
            drawChevron(c, cx, cy + dp(7), dp(4.5f), 1);
            return;
        }

        // Frosted obsidian capsule shell with subtle cyan edge accent
        capsuleRect.set(dp(1.5f), dp(1.5f), w - dp(1.5f), h - dp(1.5f));
        float r = w * 0.46f;
        paint.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xE80D1628, 0xE6080E1B}, null, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        c.drawRoundRect(capsuleRect, r, r, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(activeZone != ZONE_NONE ? 0xDD38BDF8 : 0x557DD3FC);
        c.drawRoundRect(capsuleRect, r, r, paint);

        float cx = w * 0.5f;

        // 1. Top Grip Dots (⠿ — drag to reposition / double-tap to tuck away)
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(activeZone == ZONE_GRIP ? 0xFF7DD3FC : 0x9994A3B8);
        float gy = h * 0.068f;
        for (int dx = -1; dx <= 1; dx++) {
            c.drawCircle(cx + dx * dp(4.8f), gy - dp(2.2f), dp(1.35f), paint);
            c.drawCircle(cx + dx * dp(4.8f), gy + dp(2.2f), dp(1.35f), paint);
        }

        // 2. Up Arrow (▲)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.9f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        if (activeZone == ZONE_UP) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x550A84FF);
            c.drawCircle(cx, h * 0.19f, dp(11), paint);
            paint.setStyle(Paint.Style.STROKE);
        }
        paint.setColor(activeZone == ZONE_UP ? Color.WHITE : 0xDDE2E8F0);
        drawChevron(c, cx, h * 0.19f, dp(5), -1);

        // 3. Signature Tactile Roller Track with engraved moving ticks + glowing puck
        float tTop = h * 0.27f;
        float tBot = h * 0.68f;
        trackRect.set(dp(7), tTop, w - dp(7), tBot);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, tTop, 0, tBot,
                new int[]{0x99060A14, 0xCC11203B, 0x99060A14}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(trackRect, dp(9), dp(9), paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(activeZone == ZONE_WHEEL || momentumRunning ? 0xCC38BDF8 : 0x44475569);
        c.drawRoundRect(trackRect, dp(9), dp(9), paint);

        // Engraved scrolling ticks clipped inside track
        c.save();
        Path clip = new Path();
        clip.addRoundRect(trackRect, dp(9), dp(9), Path.Direction.CW);
        c.clipPath(clip);

        float spacing = dp(7.5f);
        float phase = ((tickOffset % spacing) + spacing) % spacing;
        paint.setStrokeWidth(dp(1.2f));
        for (float ty = tTop - spacing + phase; ty <= tBot + spacing; ty += spacing) {
            float midDist = Math.abs(ty - (tTop + tBot) * 0.5f) / Math.max(1f, (tBot - tTop) * 0.5f);
            int alpha = Math.max(30, Math.round(165 * (1f - midDist * 0.72f)));
            boolean hot = activeZone == ZONE_WHEEL || momentumRunning;
            paint.setColor(Color.argb(alpha, hot ? 100 : 148, hot ? 210 : 163, hot ? 255 : 184));
            float halfW = (hot ? dp(7.5f) : dp(5.5f)) * (1f - midDist * 0.25f);
            c.drawLine(cx - halfW, ty, cx + halfW, ty, paint);
        }

        // Glowing neon puck floating over the roller track
        float trackH = tBot - tTop;
        float puckCenterY = (tTop + tBot) * 0.5f + puckOffset * (trackH * 0.28f);
        float puckH = dp(12);
        puckRect.set(trackRect.left + dp(2.5f), puckCenterY - puckH * 0.5f,
                trackRect.right - dp(2.5f), puckCenterY + puckH * 0.5f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(activeZone == ZONE_WHEEL || momentumRunning ? 0xCC0A84FF : 0x8838BDF8);
        c.drawRoundRect(puckRect, dp(6), dp(6), paint);
        paint.setColor(0xEEFFFFFF);
        c.drawLine(cx - dp(4), puckCenterY, cx + dp(4), puckCenterY, paint);
        c.restore();

        // 4. Down Arrow (▼)
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.9f));
        if (activeZone == ZONE_DOWN) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x550A84FF);
            c.drawCircle(cx, h * 0.76f, dp(11), paint);
            paint.setStyle(Paint.Style.STROKE);
        }
        paint.setColor(activeZone == ZONE_DOWN ? Color.WHITE : 0xDDE2E8F0);
        drawChevron(c, cx, h * 0.76f, dp(5), 1);

        // 5. Divider + Micro Split L | R Click Buttons
        float dY = h * 0.825f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(0x4464748B);
        c.drawLine(dp(6), dY, w - dp(6), dY, paint);
        c.drawLine(cx, dY + dp(4), cx, h - dp(8), paint);

        if (activeZone == ZONE_LEFT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x660A84FF);
            c.drawRoundRect(new RectF(dp(4), dY + dp(3), cx - dp(1), h - dp(5)), dp(8), dp(8), paint);
        } else if (activeZone == ZONE_RIGHT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x6638BDF8);
            c.drawRoundRect(new RectF(cx + dp(1), dY + dp(3), w - dp(4), h - dp(5)), dp(8), dp(8), paint);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(10.5f));
        paint.setFakeBoldText(true);
        paint.setColor(activeZone == ZONE_LEFT ? Color.WHITE : 0xDD93C5FD);
        float textY = dY + (h - dp(5) - dY) * 0.5f + dp(3.8f);
        c.drawText("L", cx * 0.52f, textY, paint);
        paint.setColor(activeZone == ZONE_RIGHT ? Color.WHITE : 0xDD67E8F9);
        c.drawText("R", cx + (w - cx) * 0.48f, textY, paint);
    }

    private void drawChevron(Canvas c, float cx, float cy, float size, int dir) {
        arrowPath.reset();
        float tipY = cy + dir * size * 0.52f;
        float baseY = cy - dir * size * 0.42f;
        arrowPath.moveTo(cx - size, baseY);
        arrowPath.lineTo(cx, tipY);
        arrowPath.lineTo(cx + size, baseY);
        c.drawPath(arrowPath, paint);
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private int dpInt(float v) {
        return Math.round(dp(v));
    }
}
