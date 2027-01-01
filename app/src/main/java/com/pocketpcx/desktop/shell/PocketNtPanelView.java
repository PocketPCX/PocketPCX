package com.pocketpcx.desktop.shell;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.HapticFeedbackConstants;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

/**
 * Interactive display surface for Mode A (PocketNT) sessions.
 *
 * Designed for smooth, accurate touch & mouse control:
 * - Direct touch mode (default): tap clicks at exact down coordinate, double-tap double-clicks,
 *   long-press right-clicks (or drags once moved), drag scrolls or drags host-hinted widgets,
 *   two-finger pinch zooms (optional), two-finger swipe scrolls, optional three-finger tap opens menu.
 * - Touchpad mode: sub-pixel accumulated dp-scaled relative motion with zero jumpiness,
 *   host cursor echo suppression during active touches so the arrow never snaps back under your finger,
 *   tap = left click, double-tap-drag = left drag, two-finger tap = right click, two-finger swipe = wheel.
 * - Full external USB/Bluetooth mouse & keyboard + auto-opening Android soft IME when text inputs focus.
 */
public final class PocketNtPanelView extends View {
    public static final int VK_BACK = 0x08;
    public static final int VK_TAB = 0x09;
    public static final int VK_RETURN = 0x0D;
    public static final int VK_SHIFT = 0x10;
    public static final int VK_CONTROL = 0x11;
    public static final int VK_MENU = 0x12; // Alt
    public static final int VK_ESCAPE = 0x1B;
    public static final int VK_SPACE = 0x20;
    public static final int VK_PRIOR = 0x21; // PgUp
    public static final int VK_NEXT = 0x22;  // PgDn
    public static final int VK_END = 0x23;
    public static final int VK_HOME = 0x24;
    public static final int VK_LEFT = 0x25;
    public static final int VK_UP = 0x26;
    public static final int VK_RIGHT = 0x27;
    public static final int VK_DOWN = 0x28;
    public static final int VK_INSERT = 0x2D;
    public static final int VK_DELETE = 0x2E;
    public static final int VK_LWIN = 0x5B;

    private static final int BTN_LEFT = 1;
    private static final int BTN_RIGHT = 2;
    private static final int BTN_MIDDLE = 4;
    private static final int IDC_IBEAM = 32513;

    private final Paint framePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint cursorFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cursorStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint composingBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint composingText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cursorPath = new Path();
    private final RectF dstRect = new RectF();
    private final Rect caretRect = new Rect();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private final ScaleGestureDetector scaleDetector;

    private PocketNtLink link;
    private volatile Bitmap shown;
    private int frameW = 1280;
    private int frameH = 720;
    private int dpi = 96;

    // Display options (matching PocketNT display settings)
    private boolean stretched = false;
    private boolean smoothWhenZoomed = true;
    private boolean zoomable = true;
    private boolean threeFingerMenu = true;
    private float zoom = 1f;
    private float panX = 0f;
    private float panY = 0f;

    // Cursor / touchpad state (float accumulators prevent jitter & rounding drift)
    private boolean touchpadMode = false;
    private float pointerSpeed = 1.15f;
    private float cursorXf = 640f;
    private float cursorYf = 360f;
    private boolean cursorInitialized = false;
    private boolean showLocalCursor = false;
    private long lastLocalCursorMs = 0L;
    private int activeButtons = 0;
    private int pointerShape = 0;
    // Upgraded cursor / flashlight preferences
    private int cursorStyle = 0;
    private int cursorScalePct = 100;
    private boolean cursorFlashlight = false;
    private int cursorFlashColor = 0;
    private int cursorFlashSizeDp = 64;
    private int cursorFlashAlpha = 55;
    private boolean cursorClickRipple = true;
    private long rippleStartMs = 0L;
    private float rippleGx = 0f;
    private float rippleGy = 0f;
    private boolean rippleRight = false;

    // Gesture tracking
    private float downX, downY, lastX, lastY;
    private long downTime;
    private boolean dragging = false;
    private boolean scrolling = false;
    private boolean longPressed = false;
    private boolean multiTouch = false;
    private boolean hostWantsDrag = false;
    private int maxPointers = 0;
    private float scrollAccum = 0f;
    private float twoFingerLastY = 0f;
    private long lastTapUpTime = 0;
    private float lastTapX = -1, lastTapY = -1;
    private long lastLeftTapMs = 0L;
    private boolean touchpadMoved = false;

    // Keyboard latches & IME
    private int latchedMods = 0; // bit 0 = shift, 1 = ctrl, 2 = alt, 3 = win
    private String composing = "";
    private String typedComposing = null;
    private boolean hasCaret = false;
    private boolean autoOpenedIme = false;
    private boolean userForcedIme = false;
    private long lastAutoImeMs = 0L;
    private Runnable onLatchChanged;
    private Runnable onThreeFingerTap;

    private final Runnable hideImeRunnable = () -> {
        if (!hasCaret && autoOpenedIme && !userForcedIme) {
            hideSoftKeyboard();
        }
    };

    private final Runnable longPressRunnable = () -> {
        if (multiTouch || scrolling || dragging || link == null) return;
        if (touchpadMode && touchpadMoved) return;
        longPressed = true;
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        if (!touchpadMode) {
            int[] pt = viewToGuest(downX, downY);
            setLocalCursor(pt[0], pt[1]);
        }
        invalidate();
    };

    public PocketNtPanelView(Context ctx) {
        super(ctx);
        touchSlop = ViewConfiguration.get(ctx).getScaledTouchSlop();
        setFocusable(true);
        setFocusableInTouchMode(true);
        setBackgroundColor(Color.BLACK);

        cursorFill.setColor(Color.WHITE);
        cursorFill.setStyle(Paint.Style.FILL);
        cursorStroke.setColor(Color.BLACK);
        cursorStroke.setStyle(Paint.Style.STROKE);
        cursorStroke.setStrokeWidth(dp(1.3f));
        composingBg.setColor(0xD8111827);
        composingText.setColor(Color.WHITE);
        composingText.setTextSize(dp(13));

        scaleDetector = new ScaleGestureDetector(ctx, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                if (touchpadMode || !zoomable) return false;
                float nextZoom = Math.max(1f, Math.min(4f, zoom * d.getScaleFactor()));
                if (nextZoom != zoom) {
                    zoom = nextZoom;
                    clampPan();
                    invalidate();
                }
                return true;
            }
        });
    }

    public void attach(PocketNtLink link, int dpi) {
        this.link = link;
        this.dpi = dpi > 0 ? dpi : 96;
        invalidate();
    }

    public void setOnLatchChanged(Runnable r) {
        this.onLatchChanged = r;
    }

    public void setOnThreeFingerTap(Runnable r) {
        this.onThreeFingerTap = r;
    }

    public void showFrame(Bitmap bmp, int w, int h) {
        shown = bmp;
        if (w > 0 && h > 0) {
            boolean sizeChanged = (w != frameW || h != frameH);
            frameW = w;
            frameH = h;
            if (!cursorInitialized || sizeChanged) {
                cursorXf = w * 0.5f;
                cursorYf = h * 0.5f;
                cursorInitialized = true;
            } else {
                cursorXf = Math.max(0f, Math.min(frameW - 1, cursorXf));
                cursorYf = Math.max(0f, Math.min(frameH - 1, cursorYf));
            }
        }
        postInvalidateOnAnimation();
    }

    /** Host cursor update: suppressed right after local touch/trackpad motion to prevent jump-back. */
    public void setCursor(int x, int y, int buttons) {
        activeButtons = buttons;
        if ((touchpadMode || showLocalCursor) && (SystemClock.uptimeMillis() - lastLocalCursorMs < 350L)) {
            return;
        }
        if (!touchpadMode && (dragging || longPressed)) {
            return;
        }
        cursorXf = Math.max(0f, Math.min(frameW - 1, x));
        cursorYf = Math.max(0f, Math.min(frameH - 1, y));
        cursorInitialized = true;
        if (showLocalCursor || cursorFlashlight || cursorStyle != 0 || cursorScalePct != 100) {
            postInvalidateOnAnimation();
        }
    }

    private void setLocalCursor(float x, float y) {
        cursorXf = Math.max(0f, Math.min(frameW - 1, x));
        cursorYf = Math.max(0f, Math.min(frameH - 1, y));
        cursorInitialized = true;
        lastLocalCursorMs = SystemClock.uptimeMillis();
    }

    public void setTouchKind(boolean drags) {
        hostWantsDrag = drags;
    }

    public void setPointerShape(int shape) {
        int prev = pointerShape;
        pointerShape = shape;
        if (shape == IDC_IBEAM && prev != IDC_IBEAM
                && (SystemClock.uptimeMillis() - lastLeftTapMs) < 700L) {
            maybeAutoOpenKeyboard();
        }
    }

    public void setCaret(Rect caret) {
        boolean nowHasCaret = caret != null && caret.width() > 0 && caret.height() > 0;
        if (nowHasCaret) caretRect.set(caret);
        else caretRect.setEmpty();

        boolean wasCaret = hasCaret;
        hasCaret = nowHasCaret;
        if (nowHasCaret) {
            handler.removeCallbacks(hideImeRunnable);
            if (!wasCaret) {
                maybeAutoOpenKeyboard();
            }
        } else if (wasCaret && autoOpenedIme && !userForcedIme) {
            handler.removeCallbacks(hideImeRunnable);
            handler.postDelayed(hideImeRunnable, 280L);
        }
        postInvalidate();
    }

    private boolean hasPhysicalKeyboard() {
        Configuration cfg = getResources().getConfiguration();
        return cfg.keyboard != Configuration.KEYBOARD_NOKEYS
                && cfg.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO;
    }

    private void maybeAutoOpenKeyboard() {
        if (hasPhysicalKeyboard()) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastAutoImeMs < 300L) return;
        lastAutoImeMs = now;
        autoOpenedIme = true;
        showSoftKeyboardInternal(false);
    }

    public void setTouchpadMode(boolean on) {
        touchpadMode = on;
        showLocalCursor = on;
        if (on) {
            if (!cursorInitialized) {
                cursorXf = frameW * 0.5f;
                cursorYf = frameH * 0.5f;
                cursorInitialized = true;
            }
            zoom = 1f;
            panX = 0f;
            panY = 0f;
            if (link != null) {
                link.pointer(Math.round(cursorXf), Math.round(cursorYf), 0);
            }
        }
        invalidate();
    }

    public boolean isTouchpadMode() {
        return touchpadMode;
    }

    /** Sends a real Windows wheel scroll notch (+120 up, -120 down) at the current cursor. */
    public void sendScrollWheel(int delta) {
        if (link == null || delta == 0) return;
        link.pointer(Math.round(cursorXf), Math.round(cursorYf), 0);
        link.wheel(delta);
    }

    /** Sends a real Windows horizontal wheel notch (+120 right, -120 left) at the current cursor. */
    public void sendHorizontalScroll(int delta) {
        if (link == null || delta == 0) return;
        link.pointer(Math.round(cursorXf), Math.round(cursorYf), 0);
        link.wheelSideways(delta);
    }

    /** Moves the Mode A Windows cursor smoothly by a relative view-pixel delta from the mini cursor pad. */
    public void moveCursorBy(float dxPx, float dyPx) {
        if (link == null || (dxPx == 0f && dyPx == 0f)) return;
        float guestPerPx = (frameW / Math.max(1f, getWidth())) * 1.35f * pointerSpeed;
        setLocalCursor(cursorXf + dxPx * guestPerPx, cursorYf + dyPx * guestPerPx);
        showLocalCursor = true;
        link.pointer(Math.round(cursorXf), Math.round(cursorYf), 0);
        postInvalidateOnAnimation();
    }

    /** Sends a real Windows Left click at the current cursor position with optional click ripple. */
    public void sendLeftClick() {
        if (link == null) return;
        int gx = Math.round(cursorXf), gy = Math.round(cursorYf);
        showLocalCursor = true;
        link.click(gx, gy, BTN_LEFT);
        if (cursorClickRipple) triggerRippleAtGuest(gx, gy, false);
        invalidate();
    }

    /** Sends a real Windows Right click (context menu) at the current cursor position. */
    public void sendRightClick() {
        if (link == null) return;
        int gx = Math.round(cursorXf), gy = Math.round(cursorYf);
        showLocalCursor = true;
        link.click(gx, gy, BTN_RIGHT);
        if (cursorClickRipple) triggerRippleAtGuest(gx, gy, true);
        invalidate();
    }

    private void triggerRippleAtGuest(int gx, int gy, boolean right) {
        rippleGx = gx;
        rippleGy = gy;
        rippleRight = right;
        rippleStartMs = android.os.SystemClock.uptimeMillis();
    }

    public void setStretched(boolean on) {
        stretched = on;
        invalidate();
    }

    public void setSmoothWhenZoomed(boolean smooth) {
        smoothWhenZoomed = smooth;
        framePaint.setFilterBitmap(smooth);
        invalidate();
    }

    public void setZoomable(boolean on) {
        zoomable = on;
        if (!on) resetZoom();
    }

    public void setThreeFingerMenu(boolean on) {
        threeFingerMenu = on;
    }

    public void setPointerSpeed(float speed) {
        pointerSpeed = Math.max(0.4f, Math.min(3.0f, speed));
    }

    public float getPointerSpeed() {
        return pointerSpeed;
    }

    public void applyCursorPrefs(DesktopDisplayPrefs prefs) {
        if (prefs == null) return;
        cursorStyle = Math.max(0, Math.min(7, prefs.cursorStyle));
        cursorScalePct = Math.max(75, Math.min(220, prefs.cursorScalePct));
        cursorFlashlight = prefs.cursorFlashlight;
        cursorFlashColor = Math.max(0, Math.min(4, prefs.cursorFlashColor));
        cursorFlashSizeDp = Math.max(36, Math.min(120, prefs.cursorFlashSizeDp));
        cursorFlashAlpha = Math.max(25, Math.min(90, prefs.cursorFlashAlpha));
        cursorClickRipple = prefs.cursorClickRipple;
        invalidate();
    }

    private void triggerRipple(float gx, float gy, boolean rightClick) {
        if (!cursorClickRipple) return;
        rippleGx = gx;
        rippleGy = gy;
        rippleRight = rightClick;
        rippleStartMs = SystemClock.uptimeMillis();
        postInvalidateOnAnimation();
    }

    public void resetZoom() {
        zoom = 1f;
        panX = 0f;
        panY = 0f;
        invalidate();
    }

    public void showSoftKeyboard() {
        userForcedIme = true;
        autoOpenedIme = false;
        showSoftKeyboardInternal(true);
    }

    private void showSoftKeyboardInternal(boolean fromUserButton) {
        handler.post(() -> {
            if (!isAttachedToWindow()) return;
            requestFocus();
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                if (fromUserButton) imm.restartInput(this);
                int flags = fromUserButton ? 0 : InputMethodManager.SHOW_IMPLICIT;
                boolean ok = imm.showSoftInput(this, flags);
                if (!ok && fromUserButton && Build.VERSION.SDK_INT >= 30) {
                    WindowInsetsController ctrl = getWindowInsetsController();
                    if (ctrl != null) ctrl.show(WindowInsets.Type.ime());
                } else if (!ok) {
                    handler.postDelayed(() -> {
                        if (!isAttachedToWindow()) return;
                        requestFocus();
                        imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT);
                        if (Build.VERSION.SDK_INT >= 30) {
                            WindowInsetsController ctrl = getWindowInsetsController();
                            if (ctrl != null) ctrl.show(WindowInsets.Type.ime());
                        }
                    }, 80L);
                }
            }
            if (fromUserButton && Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = getWindowInsetsController();
                if (ctrl != null) ctrl.show(WindowInsets.Type.ime());
            }
        });
    }

    public void hideSoftKeyboard() {
        handler.removeCallbacks(hideImeRunnable);
        autoOpenedIme = false;
        userForcedIme = false;
        handler.post(() -> {
            InputMethodManager imm = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && getWindowToken() != null) {
                imm.hideSoftInputFromWindow(getWindowToken(), 0);
            }
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController ctrl = getWindowInsetsController();
                if (ctrl != null) ctrl.hide(WindowInsets.Type.ime());
            }
        });
    }

    public boolean isSoftKeyboardVisible() {
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsets wi = getRootWindowInsets();
            if (wi != null) return wi.isVisible(WindowInsets.Type.ime());
        }
        return autoOpenedIme || userForcedIme;
    }

    public void toggleSoftKeyboard() {
        if (isSoftKeyboardVisible()) hideSoftKeyboard();
        else showSoftKeyboard();
    }

    public void toggleLatch(int vk) {
        int bit = latchBit(vk);
        if (bit == 0 || link == null) return;
        boolean nowOn = (latchedMods & bit) == 0;
        if (nowOn) {
            latchedMods |= bit;
            link.key(vk, true);
        } else {
            latchedMods &= ~bit;
            link.key(vk, false);
        }
        if (onLatchChanged != null) onLatchChanged.run();
    }

    public boolean isLatched(int vk) {
        return (latchedMods & latchBit(vk)) != 0;
    }

    public void clearLatches() {
        if (latchedMods == 0 || link == null) return;
        if ((latchedMods & 1) != 0) link.key(VK_SHIFT, false);
        if ((latchedMods & 2) != 0) link.key(VK_CONTROL, false);
        if ((latchedMods & 4) != 0) link.key(VK_MENU, false);
        if ((latchedMods & 8) != 0) link.key(VK_LWIN, false);
        latchedMods = 0;
        if (onLatchChanged != null) onLatchChanged.run();
    }

    public void sendCtrlAltDel() {
        if (link == null) return;
        link.key(VK_CONTROL, true);
        link.key(VK_MENU, true);
        link.key(VK_DELETE, true);
        link.key(VK_DELETE, false);
        link.key(VK_MENU, false);
        link.key(VK_CONTROL, false);
    }

    private static int latchBit(int vk) {
        if (vk == VK_SHIFT) return 1;
        if (vk == VK_CONTROL) return 2;
        if (vk == VK_MENU) return 4;
        if (vk == VK_LWIN) return 8;
        return 0;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private float updateDstRect() {
        int vw = getWidth(), vh = getHeight();
        if (vw <= 0 || vh <= 0 || frameW <= 0 || frameH <= 0) {
            dstRect.setEmpty();
            return 1f;
        }
        float scale;
        float drawW, drawH;
        if (stretched) {
            drawW = vw * zoom;
            drawH = vh * zoom;
            scale = drawW / frameW;
        } else {
            float sx = (float) vw / frameW;
            float sy = (float) vh / frameH;
            scale = Math.min(sx, sy) * zoom;
            drawW = frameW * scale;
            drawH = frameH * scale;
        }
        float left = (vw - drawW) * 0.5f + panX;
        float top = (vh - drawH) * 0.5f + panY;
        dstRect.set(left, top, left + drawW, top + drawH);
        return scale;
    }

    private void clampPan() {
        if (zoom <= 1.001f) {
            panX = 0f;
            panY = 0f;
            return;
        }
        float vw = getWidth(), vh = getHeight();
        float drawW = stretched ? vw * zoom : frameW * Math.min(vw / frameW, vh / frameH) * zoom;
        float drawH = stretched ? vh * zoom : frameH * Math.min(vw / frameW, vh / frameH) * zoom;
        float maxX = Math.max(0f, (drawW - vw) * 0.5f);
        float maxY = Math.max(0f, (drawH - vh) * 0.5f);
        panX = Math.max(-maxX, Math.min(maxX, panX));
        panY = Math.max(-maxY, Math.min(maxY, panY));
    }

    private int[] viewToGuest(float vx, float vy) {
        if (dstRect.width() <= 0f || dstRect.height() <= 0f) {
            return new int[]{Math.round(cursorXf), Math.round(cursorYf)};
        }
        float nx = (vx - dstRect.left) / dstRect.width();
        float ny = (vy - dstRect.top) / dstRect.height();
        int gx = Math.round(Math.max(0f, Math.min(1f, nx)) * (frameW - 1));
        int gy = Math.round(Math.max(0f, Math.min(1f, ny)) * (frameH - 1));
        return new int[]{gx, gy};
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(Color.BLACK);
        Bitmap bmp = shown;
        if (bmp == null || getWidth() <= 0 || getHeight() <= 0) return;
        float scale = updateDstRect();
        // Crisp 1:1 when unscaled; respect smoothWhenZoomed setting otherwise
        boolean filter = smoothWhenZoomed && Math.abs(scale - 1f) > 0.01f;
        framePaint.setFilterBitmap(filter);
        PocketNtLink.drawFrame(canvas, bmp, dstRect, framePaint);

        if (!composing.isEmpty() && typedComposing == null && !caretRect.isEmpty()) {
            float cx = dstRect.left + caretRect.left * scale;
            float cy = dstRect.top + caretRect.bottom * scale;
            float tw = composingText.measureText(composing);
            float pad = dp(4);
            canvas.drawRoundRect(cx - pad, cy - dp(16), cx + tw + pad, cy + pad, dp(4), dp(4), composingBg);
            canvas.drawText(composing, cx, cy - dp(2), composingText);
        }

        // Expanding tap/click ripple feedback
        if (cursorClickRipple && rippleStartMs > 0L && dstRect.width() > 0f) {
            float elapsed = (SystemClock.uptimeMillis() - rippleStartMs) / 260f;
            if (elapsed < 1f) {
                float rx = dstRect.left + (rippleGx / (float) Math.max(1, frameW - 1)) * dstRect.width();
                float ry = dstRect.top + (rippleGy / (float) Math.max(1, frameH - 1)) * dstRect.height();
                CursorRenderer.drawClickRipple(canvas, rx, ry, dp(1), elapsed, rippleRight, cursorFlashColor);
                postInvalidateOnAnimation();
            } else {
                rippleStartMs = 0L;
            }
        }

        // Draw custom vector cursor & flashlight halo in touchpad mode, external mouse hover, or when user customized arrow/flashlight
        boolean drawCustomOverlay = showLocalCursor || touchpadMode || cursorFlashlight
                || cursorStyle != 0 || cursorScalePct != 100;
        if (drawCustomOverlay && cursorInitialized && dstRect.width() > 0f) {
            float px = dstRect.left + (cursorXf / (float) Math.max(1, frameW - 1)) * dstRect.width();
            float py = dstRect.top + (cursorYf / (float) Math.max(1, frameH - 1)) * dstRect.height();
            float dpUnit = dp(1);
            if (cursorFlashlight) {
                CursorRenderer.drawSpotlight(canvas, px, py, dpUnit,
                        cursorFlashColor, cursorFlashSizeDp, cursorFlashAlpha, cursorStyle, cursorScalePct);
            }
            CursorRenderer.drawCursor(canvas, px, py, dpUnit,
                    cursorStyle, cursorScalePct, cursorPath, cursorFill, cursorStroke);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        clampPan();
        invalidate();
    }

    // ---- Pointer / Mouse / Touch ----------------------------------------------------------

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (link == null) return super.onGenericMotionEvent(e);
        boolean isMouse = (e.getSource() & InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE;
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL) {
            float v = e.getAxisValue(MotionEvent.AXIS_VSCROLL);
            float h = e.getAxisValue(MotionEvent.AXIS_HSCROLL);
            if (v != 0f) link.wheel(Math.round(v * 120f));
            if (h != 0f) link.wheelSideways(Math.round(h * 120f));
            return true;
        }
        if (isMouse && (e.getActionMasked() == MotionEvent.ACTION_HOVER_MOVE
                || e.getActionMasked() == MotionEvent.ACTION_HOVER_ENTER)) {
            int[] pt = viewToGuest(e.getX(), e.getY());
            setLocalCursor(pt[0], pt[1]);
            showLocalCursor = true;
            link.pointer(pt[0], pt[1], mouseButtonsFrom(e));
            invalidate();
            return true;
        }
        return super.onGenericMotionEvent(e);
    }

    private static int mouseButtonsFrom(MotionEvent e) {
        int bs = e.getButtonState();
        int m = 0;
        if ((bs & MotionEvent.BUTTON_PRIMARY) != 0) m |= BTN_LEFT;
        if ((bs & MotionEvent.BUTTON_SECONDARY) != 0) m |= BTN_RIGHT;
        if ((bs & MotionEvent.BUTTON_TERTIARY) != 0) m |= BTN_MIDDLE;
        return m;
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (link == null) return true;
        int tool = e.getToolType(0);
        if (tool == MotionEvent.TOOL_TYPE_MOUSE) {
            int[] pt = viewToGuest(e.getX(), e.getY());
            setLocalCursor(pt[0], pt[1]);
            showLocalCursor = true;
            int buttons = mouseButtonsFrom(e);
            if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                buttons = 0;
            }
            link.pointer(pt[0], pt[1], buttons);
            invalidate();
            return true;
        }

        if (!touchpadMode && zoomable) scaleDetector.onTouchEvent(e);

        int action = e.getActionMasked();
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                requestFocus();
                downX = lastX = e.getX();
                downY = lastY = e.getY();
                downTime = e.getEventTime();
                dragging = false;
                scrolling = false;
                longPressed = false;
                multiTouch = false;
                touchpadMoved = false;
                maxPointers = 1;
                scrollAccum = 0f;
                if (!touchpadMode) {
                    int[] pt = viewToGuest(downX, downY);
                    setLocalCursor(pt[0], pt[1]);
                    link.pointer(pt[0], pt[1], 0);
                }
                handler.postDelayed(longPressRunnable, 420);
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                handler.removeCallbacks(longPressRunnable);
                multiTouch = true;
                maxPointers = Math.max(maxPointers, e.getPointerCount());
                if (e.getPointerCount() >= 2) {
                    twoFingerLastY = (e.getY(0) + e.getY(1)) * 0.5f;
                }
                return true;

            case MotionEvent.ACTION_MOVE: {
                if (multiTouch && e.getPointerCount() >= 2) {
                    float midY = (e.getY(0) + e.getY(1)) * 0.5f;
                    float dy = midY - twoFingerLastY;
                    twoFingerLastY = midY;
                    if (!scaleDetector.isInProgress() && Math.abs(dy) > 1.5f) {
                        scrollAccum += dy;
                        int step = Math.round(scrollAccum * (120f / Math.max(1f, dp(34))));
                        if (step != 0) {
                            link.wheel(step);
                            scrollAccum = 0f;
                        }
                    }
                    lastX = e.getX();
                    lastY = e.getY();
                    return true;
                }

                float dx = e.getX() - lastX;
                float dy = e.getY() - lastY;
                float dist = (float) Math.hypot(e.getX() - downX, e.getY() - downY);
                lastX = e.getX();
                lastY = e.getY();

                if (touchpadMode) {
                    if (dist > touchSlop * 0.6f) {
                        handler.removeCallbacks(longPressRunnable);
                        touchpadMoved = true;
                    }
                    if (!touchpadMoved) return true; // ignore fingertip micro-jitter before intentional move
                    // Smooth resolution-independent mapping: 1 dp of finger move ≈ 1.45 guest px * pointerSpeed
                    float guestPerPx = (frameW / Math.max(1f, getWidth())) * 1.45f * pointerSpeed;
                    setLocalCursor(cursorXf + dx * guestPerPx, cursorYf + dy * guestPerPx);
                    link.pointer(Math.round(cursorXf), Math.round(cursorYf), longPressed ? BTN_LEFT : 0);
                    invalidate();
                    return true;
                }

                if (dist > touchSlop && !dragging && !scrolling) {
                    handler.removeCallbacks(longPressRunnable);
                    if (longPressed || hostWantsDrag) {
                        dragging = true;
                        link.pointer(Math.round(cursorXf), Math.round(cursorYf), BTN_LEFT);
                    } else {
                        scrolling = true;
                    }
                }
                if (dragging) {
                    int[] pt = viewToGuest(e.getX(), e.getY());
                    setLocalCursor(pt[0], pt[1]);
                    link.pointer(pt[0], pt[1], BTN_LEFT);
                } else if (scrolling) {
                    if (zoom > 1.01f) {
                        panX += dx;
                        panY += dy;
                        clampPan();
                        invalidate();
                    } else {
                        scrollAccum += dy;
                        int step = Math.round(scrollAccum * (120f / Math.max(1f, dp(32))));
                        if (step != 0) {
                            link.wheel(step);
                            scrollAccum = 0f;
                        }
                    }
                }
                return true;
            }

            case MotionEvent.ACTION_UP:
                handler.removeCallbacks(longPressRunnable);
                if (multiTouch) {
                    long dur = e.getEventTime() - downTime;
                    if (maxPointers == 3 && dur < 350 && threeFingerMenu && onThreeFingerTap != null) {
                        onThreeFingerTap.run();
                    } else if (maxPointers == 2 && dur < 300) {
                        link.click(Math.round(cursorXf), Math.round(cursorYf), BTN_RIGHT);
                        triggerRipple(cursorXf, cursorYf, true);
                    }
                    multiTouch = false;
                    return true;
                }
                if (dragging) {
                    int[] pt = viewToGuest(e.getX(), e.getY());
                    setLocalCursor(pt[0], pt[1]);
                    link.pointer(pt[0], pt[1], 0);
                    dragging = false;
                    longPressed = false;
                    clearLatches();
                    return true;
                }
                if (longPressed) {
                    if (touchpadMode && touchpadMoved) {
                        link.pointer(Math.round(cursorXf), Math.round(cursorYf), 0);
                    } else {
                        link.click(Math.round(cursorXf), Math.round(cursorYf), BTN_RIGHT);
                        triggerRipple(cursorXf, cursorYf, true);
                    }
                    longPressed = false;
                    clearLatches();
                    return true;
                }
                if (touchpadMode && touchpadMoved) {
                    return true;
                }
                if (!scrolling) {
                    long now = e.getEventTime();
                    if (!touchpadMode) {
                        // Click precisely at downX/downY where the user aimed their fingertip
                        int[] pt = viewToGuest(downX, downY);
                        setLocalCursor(pt[0], pt[1]);
                    }
                    int cx = Math.round(cursorXf);
                    int cy = Math.round(cursorYf);
                    lastLeftTapMs = SystemClock.uptimeMillis();
                    link.click(cx, cy, BTN_LEFT);
                    triggerRipple(cx, cy, false);
                    if (pointerShape == IDC_IBEAM) {
                        maybeAutoOpenKeyboard();
                    }
                    if (now - lastTapUpTime < 320
                            && Math.hypot(downX - lastTapX, downY - lastTapY) < touchSlop * 2.5f) {
                        link.click(cx, cy, BTN_LEFT);
                        lastTapUpTime = 0;
                    } else {
                        lastTapUpTime = now;
                        lastTapX = downX;
                        lastTapY = downY;
                    }
                    clearLatches();
                }
                scrolling = false;
                return true;

            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(longPressRunnable);
                if (dragging) {
                    link.pointer(Math.round(cursorXf), Math.round(cursorYf), 0);
                    dragging = false;
                }
                longPressed = false;
                scrolling = false;
                multiTouch = false;
                touchpadMoved = false;
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    // ---- Hardware Keyboard & Soft IME -----------------------------------------------------

    @Override
    public boolean onCheckIsTextEditor() {
        return true;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_ACTION_NONE;
        return new BaseInputConnection(this, false) {
            @Override
            public boolean setComposingText(CharSequence text, int newCursorPosition) {
                String s = text != null ? text.toString() : "";
                if (typedComposing == null && caretRect.isEmpty() && !s.isEmpty()) typedComposing = "";
                if (typedComposing != null) retypeComposing(s);
                composing = s;
                if (s.isEmpty()) typedComposing = null;
                invalidate();
                return true;
            }

            @Override
            public boolean commitText(CharSequence text, int newCursorPosition) {
                String s = text != null ? text.toString() : "";
                if (typedComposing != null) retypeComposing(s);
                else sendText(s);
                composing = "";
                typedComposing = null;
                invalidate();
                return true;
            }

            @Override
            public boolean finishComposingText() {
                composing = "";
                typedComposing = null;
                invalidate();
                return true;
            }

            @Override
            public boolean deleteSurroundingText(int beforeLength, int afterLength) {
                if (link == null) return false;
                for (int i = 0; i < beforeLength; i++) link.press(VK_BACK);
                for (int i = 0; i < afterLength; i++) link.press(VK_DELETE);
                return true;
            }

            @Override
            public boolean performEditorAction(int actionCode) {
                if (link != null && (actionCode == EditorInfo.IME_ACTION_GO
                        || actionCode == EditorInfo.IME_ACTION_SEARCH
                        || actionCode == EditorInfo.IME_ACTION_SEND
                        || actionCode == EditorInfo.IME_ACTION_DONE
                        || actionCode == EditorInfo.IME_ACTION_UNSPECIFIED)) {
                    link.press(VK_RETURN);
                    return true;
                }
                return super.performEditorAction(actionCode);
            }

            @Override
            public boolean sendKeyEvent(KeyEvent event) {
                return handleKeyEvent(event);
            }
        };
    }

    private void retypeComposing(String s) {
        if (link == null) return;
        int same = 0;
        while (same < typedComposing.length() && same < s.length()
                && typedComposing.charAt(same) == s.charAt(same)) {
            same++;
        }
        int back = typedComposing.codePointCount(same, typedComposing.length());
        for (int i = 0; i < back; i++) link.press(VK_BACK);
        if (same < s.length()) sendText(s.substring(same));
        typedComposing = s;
    }

    private void sendText(String s) {
        if (link == null || s.isEmpty()) return;
        if (latchedMods != 0 && s.length() == 1) {
            int vk = charToVk(s.charAt(0));
            if (vk != 0) {
                link.press(vk);
                clearLatches();
                return;
            }
        }
        String[] lines = s.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].isEmpty()) link.text(lines[i]);
            if (i < lines.length - 1) link.press(VK_RETURN);
        }
    }

    public boolean handleKeyEvent(KeyEvent event) {
        if (link == null) return false;
        int action = event.getAction();
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return false;
        boolean down = action == KeyEvent.ACTION_DOWN;
        int kc = event.getKeyCode();
        int vk = androidKeyToVk(kc);
        if (vk != 0) {
            int unicode = down ? event.getUnicodeChar() : 0;
            link.key(vk, down, unicode >= 32 ? unicode : 0);
            if (!down && latchBit(vk) == 0) clearLatches();
            return true;
        }
        if (down && event.getUnicodeChar() >= 32) {
            link.text(String.valueOf((char) event.getUnicodeChar()));
            clearLatches();
            return true;
        }
        return false;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyDown(keyCode, event);
        }
        return handleKeyEvent(event) || super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_VOLUME_UP
                || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return super.onKeyUp(keyCode, event);
        }
        return handleKeyEvent(event) || super.onKeyUp(keyCode, event);
    }

    private static int charToVk(char c) {
        if (c >= 'a' && c <= 'z') return (c - 'a') + 'A';
        if (c >= 'A' && c <= 'Z') return c;
        if (c >= '0' && c <= '9') return c;
        if (c == ' ') return VK_SPACE;
        return 0;
    }

    public static int androidKeyToVk(int kc) {
        if (kc >= KeyEvent.KEYCODE_A && kc <= KeyEvent.KEYCODE_Z) {
            return 'A' + (kc - KeyEvent.KEYCODE_A);
        }
        if (kc >= KeyEvent.KEYCODE_0 && kc <= KeyEvent.KEYCODE_9) {
            return '0' + (kc - KeyEvent.KEYCODE_0);
        }
        if (kc >= KeyEvent.KEYCODE_F1 && kc <= KeyEvent.KEYCODE_F12) {
            return 0x70 + (kc - KeyEvent.KEYCODE_F1);
        }
        if (kc >= KeyEvent.KEYCODE_NUMPAD_0 && kc <= KeyEvent.KEYCODE_NUMPAD_9) {
            return 0x60 + (kc - KeyEvent.KEYCODE_NUMPAD_0);
        }
        switch (kc) {
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return VK_RETURN;
            case KeyEvent.KEYCODE_DEL: return VK_BACK;
            case KeyEvent.KEYCODE_FORWARD_DEL: return VK_DELETE;
            case KeyEvent.KEYCODE_TAB: return VK_TAB;
            case KeyEvent.KEYCODE_SPACE: return VK_SPACE;
            case KeyEvent.KEYCODE_ESCAPE: return VK_ESCAPE;
            case KeyEvent.KEYCODE_DPAD_LEFT: return VK_LEFT;
            case KeyEvent.KEYCODE_DPAD_UP: return VK_UP;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return VK_RIGHT;
            case KeyEvent.KEYCODE_DPAD_DOWN: return VK_DOWN;
            case KeyEvent.KEYCODE_MOVE_HOME: return VK_HOME;
            case KeyEvent.KEYCODE_MOVE_END: return VK_END;
            case KeyEvent.KEYCODE_PAGE_UP: return VK_PRIOR;
            case KeyEvent.KEYCODE_PAGE_DOWN: return VK_NEXT;
            case KeyEvent.KEYCODE_INSERT: return VK_INSERT;
            case KeyEvent.KEYCODE_SHIFT_LEFT:
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return VK_SHIFT;
            case KeyEvent.KEYCODE_CTRL_LEFT:
            case KeyEvent.KEYCODE_CTRL_RIGHT: return VK_CONTROL;
            case KeyEvent.KEYCODE_ALT_LEFT:
            case KeyEvent.KEYCODE_ALT_RIGHT: return VK_MENU;
            case KeyEvent.KEYCODE_META_LEFT:
            case KeyEvent.KEYCODE_META_RIGHT: return VK_LWIN;
            case KeyEvent.KEYCODE_SEMICOLON: return 0xBA;
            case KeyEvent.KEYCODE_EQUALS: return 0xBB;
            case KeyEvent.KEYCODE_COMMA: return 0xBC;
            case KeyEvent.KEYCODE_MINUS: return 0xBD;
            case KeyEvent.KEYCODE_PERIOD: return 0xBE;
            case KeyEvent.KEYCODE_SLASH: return 0xBF;
            case KeyEvent.KEYCODE_GRAVE: return 0xC0;
            case KeyEvent.KEYCODE_LEFT_BRACKET: return 0xDB;
            case KeyEvent.KEYCODE_BACKSLASH: return 0xDC;
            case KeyEvent.KEYCODE_RIGHT_BRACKET: return 0xDD;
            case KeyEvent.KEYCODE_APOSTROPHE: return 0xDE;
            default: return 0;
        }
    }
}
