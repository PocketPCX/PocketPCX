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
 * PocketPCX signature Tactile Scroll & Mini Cursor-Pad Capsule.
 *
 * Compact frosted glassmorphic edge rail with two 1-tap modes:
 * 1. Scroll Mode (46 × 252 dp):
 *    - Top grip (⠿): drag vertically anywhere, snap magnetically to Left/Right edge,
 *      or double-tap to tuck into a slim bezel pull-tab (↕).
 *    - Mode pill (⇅ | ⊹): 1 tap switches between Scroll Rail & Mini Cursor Pad.
 *    - ▲ / ▼ vertical nudge buttons (tap = 1 notch, hold = continuous).
 *    - 2D Tactile Roller Track: drag UP/DOWN for vertical scroll with moving horizontal ticks,
 *      OR drag LEFT/RIGHT for horizontal scroll (WM_MOUSEHWHEEL / RFB 32/64) with moving
 *      vertical ticks, glowing puck, haptics, and inertial momentum glide on both axes.
 *    - ◄ / ► horizontal nudge buttons (tap = 1 notch, hold = continuous).
 *    - Split L | R mouse click strip.
 * 2. Mini Cursor-Pad Mode (116 × 244 dp):
 *    - Generous dotted relative trackpad deck with live cyan crosshair puck:
 *      slide to move cursor smoothly, tap = Left click, double-tap = Double click,
 *      long-press = Right click.
 *    - Micro ◄ | ▲ | ▼ | ► scroll strip right beneath the pad.
 *    - Split L | R mouse click strip.
 *
 * Auto-dims to 44% opacity when idle so it stays unobtrusive over the desktop.
 */
public final class ScrollCapsuleView extends View {
    public interface Listener {
        void onScroll(int wheelDelta);
        void onHorizontalScroll(int wheelDelta);
        void onCursorMove(float dxPx, float dyPx);
        void onLeftClick();
        void onRightClick();
        void onPositionChanged(boolean alignRight, float yFraction, boolean collapsed, boolean padMode);
    }

    private static final int ZONE_NONE = 0;
    private static final int ZONE_GRIP = 1;
    private static final int ZONE_MODE = 2;
    private static final int ZONE_UP = 3;
    private static final int ZONE_WHEEL = 4;
    private static final int ZONE_DOWN = 5;
    private static final int ZONE_SCROLL_LEFT = 6;
    private static final int ZONE_SCROLL_RIGHT = 7;
    private static final int ZONE_PAD = 8;
    private static final int ZONE_LEFT = 9;
    private static final int ZONE_RIGHT = 10;
    private static final int ZONE_TAB = 11;

    private static final int AXIS_NONE = 0;
    private static final int AXIS_VERT = 1;
    private static final int AXIS_HORIZ = 2;

    private static final float IDLE_ALPHA = 0.44f;
    private static final long IDLE_DELAY_MS = 2600L;
    private static final long HOLD_INITIAL_MS = 320L;
    private static final long HOLD_REPEAT_MS = 75L;
    private static final long PAD_LONG_PRESS_MS = 380L;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrowPath = new Path();
    private final Path clipPath = new Path();
    private final RectF capsuleRect = new RectF();
    private final RectF pillRect = new RectF();
    private final RectF trackRect = new RectF();
    private final RectF puckRect = new RectF();
    private final RectF tempRect = new RectF();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private Listener listener;
    private boolean alignRight = true;
    private boolean collapsed = false;
    private boolean padMode = false;
    private float yFraction = 0.24f;

    // Live interaction state
    private int activeZone = ZONE_NONE;
    private int wheelAxis = AXIS_NONE;
    private float downRawX, downRawY, downViewX, downViewY;
    private float lastDragX, lastDragY;
    private float scrollAccum = 0f;
    private float tickOffsetY = 0f;
    private float tickOffsetX = 0f;
    private float puckOffsetX = 0f;
    private float puckOffsetY = 0f;
    private float momentumV = 0f;
    private int momentumAxis = AXIS_NONE;
    private boolean momentumRunning = false;
    private long lastFrameNs = 0L;
    private long lastGripTapMs = 0L;
    private VelocityTracker velocityTracker;

    // Hold-to-repeat arrow state
    private boolean holdingArrow = false;
    private int holdDir = 0;
    private boolean holdHoriz = false;

    // Mini cursor-pad feedback state
    private float padPuckX = 0f; // -1..+1 relative to center
    private float padPuckY = 0f;
    private boolean padMoved = false;
    private boolean padLongPressed = false;
    private long lastPadTapMs = 0L;

    private final Runnable dimRunnable = () -> {
        if (activeZone == ZONE_NONE && !momentumRunning) {
            animate().alpha(IDLE_ALPHA).setDuration(320).start();
        }
    };

    private final Runnable holdRunnable = new Runnable() {
        @Override
        public void run() {
            if (!holdingArrow || holdDir == 0) return;
            if (holdHoriz) {
                emitHorizNotch(holdDir);
                tickOffsetX += holdDir * dp(6);
                puckOffsetX = holdDir * 0.42f;
            } else {
                emitVertNotch(holdDir);
                tickOffsetY += holdDir * dp(6);
                puckOffsetY = -holdDir * 0.42f;
            }
            invalidate();
            handler.postDelayed(this, HOLD_REPEAT_MS);
        }
    };

    private final Runnable padLongPressRunnable = () -> {
        if (activeZone != ZONE_PAD || padMoved) return;
        padLongPressed = true;
        if (listener != null) listener.onRightClick();
        try { performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); } catch (Throwable ignored) {}
        invalidate();
    };

    private final Runnable momentumStep = new Runnable() {
        @Override
        public void run() {
            if (!momentumRunning || momentumAxis == AXIS_NONE) return;
            long now = System.nanoTime();
            float dt = lastFrameNs > 0 ? Math.min(0.05f, (now - lastFrameNs) / 1_000_000_000f) : 0.016f;
            lastFrameNs = now;

            float delta = momentumV * dt;
            momentumV *= (float) Math.pow(0.09, dt);
            float notchPx = Math.max(1f, dp(19));

            if (momentumAxis == AXIS_VERT) {
                tickOffsetY += delta;
                puckOffsetY = Math.max(-0.85f, Math.min(0.85f, momentumV / dp(1600)));
                scrollAccum += delta;
                while (Math.abs(scrollAccum) >= notchPx) {
                    int dir = scrollAccum > 0 ? 1 : -1;
                    scrollAccum -= dir * notchPx;
                    emitVertNotch(dir);
                }
            } else {
                tickOffsetX += delta;
                puckOffsetX = Math.max(-0.85f, Math.min(0.85f, momentumV / dp(1400)));
                scrollAccum += delta;
                while (Math.abs(scrollAccum) >= notchPx) {
                    int dir = scrollAccum > 0 ? 1 : -1;
                    scrollAccum -= dir * notchPx;
                    // Dragging right scrolls right (+120); dragging left scrolls left (-120)
                    emitHorizNotch(dir);
                }
            }

            if (Math.abs(momentumV) < dp(35)) {
                momentumRunning = false;
                momentumV = 0f;
                momentumAxis = AXIS_NONE;
                puckOffsetX = 0f;
                puckOffsetY = 0f;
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
        setContentDescription("Scroll and Cursor Capsule");
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public boolean isAlignRight() { return alignRight; }
    public boolean isCollapsed() { return collapsed; }
    public boolean isPadMode() { return padMode; }
    public float getYFraction() { return yFraction; }

    public void configure(boolean alignRight, float yFraction, boolean collapsed, boolean padMode) {
        this.alignRight = alignRight;
        this.yFraction = Math.max(0.06f, Math.min(0.82f, yFraction));
        this.collapsed = collapsed;
        this.padMode = padMode;
        applyLayoutParams();
        requestLayout();
        invalidate();
    }

    public void applyLayoutParams() {
        ViewGroup.LayoutParams raw = getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) raw;
        View parent = getParent() instanceof View ? (View) getParent() : null;
        int ph = parent != null && parent.getHeight() > 0 ? parent.getHeight() : getResources().getDisplayMetrics().heightPixels;
        int bottomReserve = dpInt(98); // keeps capsule clear above the bottom-right [⇅ ⌨ 🖱 ≡] cluster
        int targetH = collapsed ? dpInt(60) : (padMode ? dpInt(244) : dpInt(252));
        int h = collapsed ? targetH : Math.min(targetH, Math.max(dpInt(168), ph - bottomReserve - dpInt(10)));
        int w = collapsed ? dpInt(22) : (padMode ? dpInt(116) : dpInt(46));
        lp.width = w;
        lp.height = h;
        int topMax = Math.max(dpInt(10), ph - h - bottomReserve);
        lp.leftMargin = alignRight ? 0 : dpInt(collapsed ? 0 : 8);
        lp.rightMargin = alignRight ? dpInt(collapsed ? 0 : 8) : 0;
        lp.topMargin = Math.max(dpInt(10), Math.min(topMax, Math.round(ph * yFraction)));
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
        momentumV = 0f;
        momentumAxis = AXIS_NONE;
        removeCallbacks(momentumStep);
    }

    private void emitVertNotch(int dir) {
        if (listener != null) listener.onScroll(dir * 120);
        try { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
    }

    private void emitHorizNotch(int dir) {
        if (listener != null) listener.onHorizontalScroll(dir * 120);
        try { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); } catch (Throwable ignored) {}
    }

    private int zoneFor(float y, float x) {
        if (collapsed) return ZONE_TAB;
        float h = getHeight();
        float w = getWidth();
        if (h <= 0 || w <= 0) return ZONE_NONE;
        if (y < h * 0.10f) return ZONE_GRIP;
        if (y < h * 0.20f) return ZONE_MODE;

        if (padMode) {
            if (y < h * 0.73f) return ZONE_PAD;
            if (y < h * 0.84f) {
                float q = x / w;
                if (q < 0.25f) return ZONE_SCROLL_LEFT;
                if (q < 0.50f) return ZONE_UP;
                if (q < 0.75f) return ZONE_DOWN;
                return ZONE_SCROLL_RIGHT;
            }
            return x < w * 0.5f ? ZONE_LEFT : ZONE_RIGHT;
        } else {
            if (y < h * 0.29f) return ZONE_UP;
            if (y < h * 0.62f) return ZONE_WHEEL;
            if (y < h * 0.71f) return ZONE_DOWN;
            if (y < h * 0.84f) return x < w * 0.5f ? ZONE_SCROLL_LEFT : ZONE_SCROLL_RIGHT;
            return x < w * 0.5f ? ZONE_LEFT : ZONE_RIGHT;
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int act = e.getActionMasked();
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                wake();
                stopMomentum();
                activeZone = zoneFor(e.getY(), e.getX());
                wheelAxis = AXIS_NONE;
                downRawX = e.getRawX();
                downRawY = e.getRawY();
                downViewX = getX();
                downViewY = getY();
                lastDragX = e.getRawX();
                lastDragY = e.getRawY();
                scrollAccum = 0f;
                padMoved = false;
                padLongPressed = false;

                if (activeZone == ZONE_WHEEL) {
                    if (velocityTracker != null) velocityTracker.recycle();
                    velocityTracker = VelocityTracker.obtain();
                    velocityTracker.addMovement(e);
                } else if (activeZone == ZONE_PAD) {
                    updatePadPuck(e.getX(), e.getY());
                    handler.postDelayed(padLongPressRunnable, PAD_LONG_PRESS_MS);
                } else if (activeZone == ZONE_UP || activeZone == ZONE_DOWN) {
                    holdHoriz = false;
                    holdDir = activeZone == ZONE_UP ? 1 : -1;
                    holdingArrow = true;
                    emitVertNotch(holdDir);
                    tickOffsetY += holdDir * dp(6);
                    puckOffsetY = -holdDir * 0.42f;
                    handler.postDelayed(holdRunnable, HOLD_INITIAL_MS);
                } else if (activeZone == ZONE_SCROLL_LEFT || activeZone == ZONE_SCROLL_RIGHT) {
                    holdHoriz = true;
                    holdDir = activeZone == ZONE_SCROLL_RIGHT ? 1 : -1;
                    holdingArrow = true;
                    emitHorizNotch(holdDir);
                    tickOffsetX += holdDir * dp(6);
                    puckOffsetX = holdDir * 0.42f;
                    handler.postDelayed(holdRunnable, HOLD_INITIAL_MS);
                }
                invalidate();
                return true;

            case MotionEvent.ACTION_MOVE:
                if (activeZone == ZONE_WHEEL) {
                    if (velocityTracker != null) velocityTracker.addMovement(e);
                    float dx = e.getRawX() - lastDragX;
                    float dy = e.getRawY() - lastDragY;
                    lastDragX = e.getRawX();
                    lastDragY = e.getRawY();

                    if (wheelAxis == AXIS_NONE) {
                        float tdx = Math.abs(e.getRawX() - downRawX);
                        float tdy = Math.abs(e.getRawY() - downRawY);
                        if (tdx > dp(6) || tdy > dp(6)) {
                            wheelAxis = (tdx > tdy * 1.15f) ? AXIS_HORIZ : AXIS_VERT;
                            scrollAccum = 0f;
                        }
                    }

                    float notchPx = Math.max(1f, dp(wheelAxis == AXIS_HORIZ ? 14 : 18));
                    if (wheelAxis == AXIS_HORIZ) {
                        tickOffsetX += dx;
                        puckOffsetX = Math.max(-0.85f, Math.min(0.85f, puckOffsetX * 0.72f + (dx / Math.max(1f, dp(12))) * 0.55f));
                        puckOffsetY *= 0.6f;
                        scrollAccum += dx;
                        while (Math.abs(scrollAccum) >= notchPx) {
                            int dir = scrollAccum > 0 ? 1 : -1;
                            scrollAccum -= dir * notchPx;
                            emitHorizNotch(dir);
                        }
                    } else {
                        tickOffsetY += dy;
                        puckOffsetY = Math.max(-0.85f, Math.min(0.85f, puckOffsetY * 0.75f + (dy / Math.max(1f, dp(16))) * 0.45f));
                        puckOffsetX *= 0.6f;
                        scrollAccum += dy;
                        while (Math.abs(scrollAccum) >= notchPx) {
                            int dir = scrollAccum > 0 ? 1 : -1;
                            scrollAccum -= dir * notchPx;
                            emitVertNotch(dir);
                        }
                    }
                    invalidate();
                } else if (activeZone == ZONE_PAD) {
                    float dx = e.getRawX() - lastDragX;
                    float dy = e.getRawY() - lastDragY;
                    lastDragX = e.getRawX();
                    lastDragY = e.getRawY();
                    float dist = (float) Math.hypot(e.getRawX() - downRawX, e.getRawY() - downRawY);
                    if (!padMoved && dist > dp(5)) {
                        padMoved = true;
                        handler.removeCallbacks(padLongPressRunnable);
                    }
                    if (padMoved && !padLongPressed && listener != null) {
                        listener.onCursorMove(dx, dy);
                    }
                    updatePadPuck(e.getX(), e.getY());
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
                handler.removeCallbacks(padLongPressRunnable);

                if (activeZone == ZONE_TAB && act == MotionEvent.ACTION_UP) {
                    collapsed = false;
                    applyLayoutParams();
                    notifyPosition();
                } else if (activeZone == ZONE_MODE && act == MotionEvent.ACTION_UP) {
                    padMode = !padMode;
                    setTranslationX(0f);
                    setTranslationY(0f);
                    applyLayoutParams();
                    notifyPosition();
                    try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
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
                        float vx = velocityTracker.getXVelocity();
                        float vy = velocityTracker.getYVelocity();
                        velocityTracker.recycle();
                        velocityTracker = null;
                        if (wheelAxis == AXIS_HORIZ && Math.abs(vx) > dp(220)) {
                            momentumV = vx;
                            momentumAxis = AXIS_HORIZ;
                            momentumRunning = true;
                            lastFrameNs = System.nanoTime();
                            postOnAnimation(momentumStep);
                        } else if (wheelAxis != AXIS_HORIZ && Math.abs(vy) > dp(240)) {
                            momentumV = vy;
                            momentumAxis = AXIS_VERT;
                            momentumRunning = true;
                            lastFrameNs = System.nanoTime();
                            postOnAnimation(momentumStep);
                        } else {
                            puckOffsetX = 0f;
                            puckOffsetY = 0f;
                        }
                    } else {
                        puckOffsetX = 0f;
                        puckOffsetY = 0f;
                    }
                } else if (activeZone == ZONE_PAD && act == MotionEvent.ACTION_UP) {
                    if (!padMoved && !padLongPressed && listener != null) {
                        long now = System.currentTimeMillis();
                        listener.onLeftClick();
                        if (now - lastPadTapMs < 320L) {
                            listener.onLeftClick();
                            lastPadTapMs = 0L;
                        } else {
                            lastPadTapMs = now;
                        }
                        try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                    }
                    padPuckX = 0f;
                    padPuckY = 0f;
                } else if (activeZone == ZONE_LEFT && act == MotionEvent.ACTION_UP) {
                    if (listener != null) listener.onLeftClick();
                    try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                } else if (activeZone == ZONE_RIGHT && act == MotionEvent.ACTION_UP) {
                    if (listener != null) listener.onRightClick();
                    try { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY); } catch (Throwable ignored) {}
                }

                activeZone = ZONE_NONE;
                wheelAxis = AXIS_NONE;
                if (!momentumRunning) {
                    puckOffsetX = 0f;
                    puckOffsetY = 0f;
                    padPuckX = 0f;
                    padPuckY = 0f;
                    scheduleDim();
                }
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }

    private void updatePadPuck(float x, float y) {
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;
        float top = h * 0.21f;
        float bot = h * 0.72f;
        float cx = w * 0.5f;
        float cy = (top + bot) * 0.5f;
        padPuckX = Math.max(-0.88f, Math.min(0.88f, (x - cx) / Math.max(1f, w * 0.42f)));
        padPuckY = Math.max(-0.88f, Math.min(0.88f, (y - cy) / Math.max(1f, (bot - top) * 0.45f)));
    }

    private void notifyPosition() {
        if (listener != null) listener.onPositionChanged(alignRight, yFraction, collapsed, padMode);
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

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            paint.setColor(0xFF7DD3FC);
            paint.setStrokeWidth(dp(1.6f));
            paint.setStrokeCap(Paint.Cap.ROUND);
            drawVertChevron(c, cx, cy - dp(7), dp(4.5f), -1);
            drawVertChevron(c, cx, cy + dp(7), dp(4.5f), 1);
            return;
        }

        // Frosted obsidian capsule shell with cyan accent border
        capsuleRect.set(dp(1.5f), dp(1.5f), w - dp(1.5f), h - dp(1.5f));
        float r = padMode ? dp(18) : w * 0.44f;
        paint.setShader(new LinearGradient(0, 0, w, h,
                new int[]{0xEA0D1628, 0xE8070D1A}, null, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.FILL);
        c.drawRoundRect(capsuleRect, r, r, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(activeZone != ZONE_NONE ? 0xEE38BDF8 : 0x5A7DD3FC);
        c.drawRoundRect(capsuleRect, r, r, paint);

        float cx = w * 0.5f;

        // 1. Top Grip Dots (⠿)
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(activeZone == ZONE_GRIP ? 0xFF7DD3FC : 0x9994A3B8);
        float gy = h * 0.055f;
        for (int dx = -1; dx <= 1; dx++) {
            c.drawCircle(cx + dx * dp(5), gy - dp(2.1f), dp(1.35f), paint);
            c.drawCircle(cx + dx * dp(5), gy + dp(2.1f), dp(1.35f), paint);
        }

        // 2. Mode Switcher Pill (⇅ Scroll | ⊹ Cursor Pad)
        drawModePill(c, w, h);

        if (padMode) {
            drawPadModeBody(c, w, h, cx);
        } else {
            drawScrollModeBody(c, w, h, cx);
        }

        // Bottom Split L | R Mouse Click Strip (shared in both modes)
        float dY = h * 0.845f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(0x4464748B);
        c.drawLine(dp(7), dY, w - dp(7), dY, paint);
        c.drawLine(cx, dY + dp(4), cx, h - dp(7), paint);

        if (activeZone == ZONE_LEFT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x660A84FF);
            tempRect.set(dp(4.5f), dY + dp(2.5f), cx - dp(1.5f), h - dp(5));
            c.drawRoundRect(tempRect, dp(8), dp(8), paint);
        } else if (activeZone == ZONE_RIGHT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x6638BDF8);
            tempRect.set(cx + dp(1.5f), dY + dp(2.5f), w - dp(4.5f), h - dp(5));
            c.drawRoundRect(tempRect, dp(8), dp(8), paint);
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(padMode ? 11.5f : 10.5f));
        paint.setFakeBoldText(true);
        float textY = dY + (h - dp(5) - dY) * 0.5f + dp(4f);
        paint.setColor(activeZone == ZONE_LEFT ? Color.WHITE : 0xDD93C5FD);
        c.drawText("L", cx * 0.52f, textY, paint);
        paint.setColor(activeZone == ZONE_RIGHT ? Color.WHITE : 0xDD67E8F9);
        c.drawText("R", cx + (w - cx) * 0.48f, textY, paint);
    }

    private void drawModePill(Canvas c, float w, float h) {
        float top = h * 0.108f;
        float bot = h * 0.192f;
        float side = padMode ? dp(10) : dp(6.5f);
        pillRect.set(side, top, w - side, bot);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xAA060B16);
        c.drawRoundRect(pillRect, dp(9), dp(9), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.9f));
        paint.setColor(activeZone == ZONE_MODE ? 0xCC38BDF8 : 0x4464748B);
        c.drawRoundRect(pillRect, dp(9), dp(9), paint);

        float midX = (pillRect.left + pillRect.right) * 0.5f;
        // Highlight active half
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xAA0284C7);
        if (!padMode) {
            tempRect.set(pillRect.left + dp(1.5f), pillRect.top + dp(1.5f), midX - dp(0.5f), pillRect.bottom - dp(1.5f));
        } else {
            tempRect.set(midX + dp(0.5f), pillRect.top + dp(1.5f), pillRect.right - dp(1.5f), pillRect.bottom - dp(1.5f));
        }
        c.drawRoundRect(tempRect, dp(7.5f), dp(7.5f), paint);

        float cy = (top + bot) * 0.5f;
        // Left icon: ↕ (scroll)
        float lx = (pillRect.left + midX) * 0.5f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.4f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(!padMode ? Color.WHITE : 0x9994A3B8);
        drawVertChevron(c, lx, cy - dp(3.0f), dp(2.8f), -1);
        drawVertChevron(c, lx, cy + dp(3.0f), dp(2.8f), 1);

        // Right icon: ⊹ (cursor pad crosshair)
        float rx = (midX + pillRect.right) * 0.5f;
        paint.setColor(padMode ? Color.WHITE : 0x9994A3B8);
        c.drawCircle(rx, cy, dp(3.2f), paint);
        paint.setStyle(Paint.Style.FILL);
        c.drawCircle(rx, cy, dp(1.2f), paint);

        if (padMode) {
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(8.5f));
            paint.setFakeBoldText(true);
            paint.setColor(0xCC94A3B8);
            c.drawText("RAIL", lx + dp(13), cy + dp(3f), paint);
            paint.setColor(Color.WHITE);
            c.drawText("PAD", rx + dp(13), cy + dp(3f), paint);
        }
    }

    private void drawScrollModeBody(Canvas c, float w, float h, float cx) {
        // ▲ Up Arrow
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.8f));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        float upY = h * 0.245f;
        if (activeZone == ZONE_UP) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x550A84FF);
            c.drawCircle(cx, upY, dp(10.5f), paint);
            paint.setStyle(Paint.Style.STROKE);
        }
        paint.setColor(activeZone == ZONE_UP ? Color.WHITE : 0xDDE2E8F0);
        drawVertChevron(c, cx, upY, dp(4.8f), -1);

        // 2D Tactile Roller Track
        float tTop = h * 0.298f;
        float tBot = h * 0.612f;
        trackRect.set(dp(7), tTop, w - dp(7), tBot);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, tTop, 0, tBot,
                new int[]{0x99060A14, 0xCC11203B, 0x99060A14}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(trackRect, dp(10), dp(10), paint);
        paint.setShader(null);

        boolean wheelHot = activeZone == ZONE_WHEEL || momentumRunning;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(wheelHot ? 0xDD38BDF8 : 0x44475569);
        c.drawRoundRect(trackRect, dp(10), dp(10), paint);

        c.save();
        clipPath.reset();
        clipPath.addRoundRect(trackRect, dp(10), dp(10), Path.Direction.CW);
        c.clipPath(clipPath);

        float midY = (tTop + tBot) * 0.5f;
        boolean horizActive = (activeZone == ZONE_WHEEL && wheelAxis == AXIS_HORIZ)
                || (momentumRunning && momentumAxis == AXIS_HORIZ);

        if (horizActive) {
            // Vertical scrolling ruler lines for horizontal scroll feedback
            float spacing = dp(6.8f);
            float phase = ((tickOffsetX % spacing) + spacing) % spacing;
            paint.setStrokeWidth(dp(1.2f));
            for (float tx = trackRect.left - spacing + phase; tx <= trackRect.right + spacing; tx += spacing) {
                float d = Math.abs(tx - cx) / Math.max(1f, trackRect.width() * 0.5f);
                int alpha = Math.max(40, Math.round(180 * (1f - d * 0.65f)));
                paint.setColor(Color.argb(alpha, 56, 224, 255));
                float halfH = dp(16) * (1f - d * 0.25f);
                c.drawLine(tx, midY - halfH, tx, midY + halfH, paint);
            }
        } else {
            // Horizontal scrolling ruler lines for vertical scroll feedback
            float spacing = dp(7.5f);
            float phase = ((tickOffsetY % spacing) + spacing) % spacing;
            paint.setStrokeWidth(dp(1.2f));
            for (float ty = tTop - spacing + phase; ty <= tBot + spacing; ty += spacing) {
                float d = Math.abs(ty - midY) / Math.max(1f, (tBot - tTop) * 0.5f);
                int alpha = Math.max(30, Math.round(165 * (1f - d * 0.72f)));
                paint.setColor(Color.argb(alpha, wheelHot ? 100 : 148, wheelHot ? 210 : 163, wheelHot ? 255 : 184));
                float halfW = (wheelHot ? dp(8.5f) : dp(6f)) * (1f - d * 0.25f);
                c.drawLine(cx - halfW, ty, cx + halfW, ty, paint);
            }
        }

        // Glowing 2D puck
        float puckCenterX = cx + puckOffsetX * (trackRect.width() * 0.22f);
        float puckCenterY = midY + puckOffsetY * ((tBot - tTop) * 0.26f);
        float puckW = dp(18);
        float puckH = dp(11);
        puckRect.set(puckCenterX - puckW * 0.5f, puckCenterY - puckH * 0.5f,
                puckCenterX + puckW * 0.5f, puckCenterY + puckH * 0.5f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(wheelHot ? (horizActive ? 0xCC06B6D4 : 0xCC0A84FF) : 0x8838BDF8);
        c.drawRoundRect(puckRect, dp(5.5f), dp(5.5f), paint);
        paint.setColor(0xEEFFFFFF);
        paint.setStrokeWidth(dp(1.1f));
        if (horizActive) {
            c.drawLine(puckCenterX, puckCenterY - dp(3), puckCenterX, puckCenterY + dp(3), paint);
        } else {
            c.drawLine(puckCenterX - dp(4), puckCenterY, puckCenterX + dp(4), puckCenterY, paint);
        }
        c.restore();

        // ▼ Down Arrow
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.8f));
        float dnY = h * 0.665f;
        if (activeZone == ZONE_DOWN) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x550A84FF);
            c.drawCircle(cx, dnY, dp(10.5f), paint);
            paint.setStyle(Paint.Style.STROKE);
        }
        paint.setColor(activeZone == ZONE_DOWN ? Color.WHITE : 0xDDE2E8F0);
        drawVertChevron(c, cx, dnY, dp(4.8f), 1);

        // ◄ | ► Horizontal Scroll Nudge Strip
        float hTop = h * 0.718f;
        float hBot = h * 0.832f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(0x3D64748B);
        c.drawLine(dp(7), hTop, w - dp(7), hTop, paint);
        c.drawLine(cx, hTop + dp(3.5f), cx, hBot - dp(3.5f), paint);

        if (activeZone == ZONE_SCROLL_LEFT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x6606B6D4);
            tempRect.set(dp(4.5f), hTop + dp(2), cx - dp(1), hBot - dp(2));
            c.drawRoundRect(tempRect, dp(6), dp(6), paint);
        } else if (activeZone == ZONE_SCROLL_RIGHT) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x6606B6D4);
            tempRect.set(cx + dp(1), hTop + dp(2), w - dp(4.5f), hBot - dp(2));
            c.drawRoundRect(tempRect, dp(6), dp(6), paint);
        }

        float hMidY = (hTop + hBot) * 0.5f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.7f));
        paint.setColor(activeZone == ZONE_SCROLL_LEFT ? Color.WHITE : 0xDD67E8F9);
        drawHorizChevron(c, cx * 0.54f, hMidY, dp(4.2f), -1);
        paint.setColor(activeZone == ZONE_SCROLL_RIGHT ? Color.WHITE : 0xDD67E8F9);
        drawHorizChevron(c, cx + (w - cx) * 0.46f, hMidY, dp(4.2f), 1);
    }

    private void drawPadModeBody(Canvas c, float w, float h, float cx) {
        // Generous Mini Cursor Trackpad Surface
        float pTop = h * 0.212f;
        float pBot = h * 0.718f;
        trackRect.set(dp(8), pTop, w - dp(8), pBot);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(0, pTop, w, pBot,
                new int[]{0xC8091224, 0xCC11223E, 0xC8070F1E}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(trackRect, dp(12), dp(12), paint);
        paint.setShader(null);

        boolean padHot = activeZone == ZONE_PAD;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(padHot ? 0xEE38BDF8 : 0x55475569);
        c.drawRoundRect(trackRect, dp(12), dp(12), paint);

        // Subtle tactile dot-grid matrix
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(padHot ? 0x557DD3FC : 0x2F94A3B8);
        float step = dp(15);
        for (float dy = pTop + dp(13); dy <= pBot - dp(10); dy += step) {
            for (float dx = trackRect.left + dp(12); dx <= trackRect.right - dp(10); dx += step) {
                c.drawCircle(dx, dy, dp(1.1f), paint);
            }
        }

        // Crosshair / thumb puck inside pad
        float px = cx + padPuckX * (trackRect.width() * 0.36f);
        float py = (pTop + pBot) * 0.5f + padPuckY * ((pBot - pTop) * 0.36f);
        if (padHot) {
            paint.setColor(padLongPressed ? 0x66F59E0B : 0x440A84FF);
            c.drawCircle(px, py, dp(14), paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.4f));
            paint.setColor(padLongPressed ? 0xFFFBBF24 : 0xFF7DD3FC);
            c.drawCircle(px, py, dp(9), paint);
        } else {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.1f));
            paint.setColor(0x667DD3FC);
            c.drawLine(cx - dp(8), (pTop + pBot) * 0.5f, cx + dp(8), (pTop + pBot) * 0.5f, paint);
            c.drawLine(cx, (pTop + pBot) * 0.5f - dp(8), cx, (pTop + pBot) * 0.5f + dp(8), paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(dp(8.5f));
            paint.setFakeBoldText(false);
            paint.setColor(0x8894A3B8);
            c.drawText("TOUCH PAD", cx, pBot - dp(9), paint);
        }

        // Micro ◄ | ▲ | ▼ | ► Scroll Strip
        float sTop = h * 0.735f;
        float sBot = h * 0.832f;
        float qw = w * 0.25f;
        float sMidY = (sTop + sBot) * 0.5f;
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(0.75f));
        paint.setColor(0x3364748B);
        c.drawLine(dp(8), sTop, w - dp(8), sTop, paint);
        for (int i = 1; i <= 3; i++) {
            c.drawLine(qw * i, sTop + dp(3), qw * i, sBot - dp(3), paint);
        }

        int[] zones = {ZONE_SCROLL_LEFT, ZONE_UP, ZONE_DOWN, ZONE_SCROLL_RIGHT};
        for (int i = 0; i < 4; i++) {
            float zx = qw * (i + 0.5f);
            boolean hot = activeZone == zones[i];
            if (hot) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0x6606B6D4);
                tempRect.set(qw * i + dp(2), sTop + dp(2), qw * (i + 1) - dp(2), sBot - dp(2));
                c.drawRoundRect(tempRect, dp(6), dp(6), paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1.6f));
            paint.setColor(hot ? Color.WHITE : 0xDD67E8F9);
            if (i == 0) drawHorizChevron(c, zx, sMidY, dp(4f), -1);
            else if (i == 1) drawVertChevron(c, zx, sMidY, dp(4f), -1);
            else if (i == 2) drawVertChevron(c, zx, sMidY, dp(4f), 1);
            else drawHorizChevron(c, zx, sMidY, dp(4f), 1);
        }
    }

    private void drawVertChevron(Canvas c, float cx, float cy, float size, int dir) {
        arrowPath.reset();
        float tipY = cy + dir * size * 0.52f;
        float baseY = cy - dir * size * 0.42f;
        arrowPath.moveTo(cx - size, baseY);
        arrowPath.lineTo(cx, tipY);
        arrowPath.lineTo(cx + size, baseY);
        c.drawPath(arrowPath, paint);
    }

    private void drawHorizChevron(Canvas c, float cx, float cy, float size, int dir) {
        arrowPath.reset();
        float tipX = cx + dir * size * 0.52f;
        float baseX = cx - dir * size * 0.42f;
        arrowPath.moveTo(baseX, cy - size);
        arrowPath.lineTo(tipX, cy);
        arrowPath.lineTo(baseX, cy + size);
        c.drawPath(arrowPath, paint);
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private int dpInt(float v) {
        return Math.round(dp(v));
    }
}
