package com.pocketpcx.desktop.shell;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.net.Credentials;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Client side of PocketNT's session host protocol (see engine/pocketnt/kernel/src/win32k/host.cpp).
 *
 * Connects to an abstract Unix stream socket exposed by {@code libpocketnt.so --session <name>},
 * receives shared-memory framebuffers via SCM_RIGHTS, copies dirty rectangles into a double-buffered
 * {@link Bitmap} (swapping Windows BGRA into Android Bitmap order via setPixels), acknowledges each
 * dirty rect with {@code g\n}, and sends ordered input/control lines back to the host.
 */
public final class PocketNtLink {
    private static final String TAG = "PocketPCX-Link";

    public interface Listener {
        default void onConnected() { }
        default void onFrame(Bitmap frame, int width, int height) { }
        default void onCaret(Rect caret, Rect window) { }
        default void onTouchKind(boolean drags, int x, int y) { }
        default void onPointerShape(int shape) { }
        default void onCursor(int x, int y, int buttons) { }
        default void onCursorClip(Rect clip) { }
        default void onShellReady() { }
        default void onMenuRequested() { }
        default void onTaskbarButton(int thousandths) { }
        default void onClipboard(String text) { }
        default void onStayAwake(boolean on) { }
        default void onRecording() { }
        default void onEnded(boolean restart) { }
        default void onLost() { }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final List<Bitmap> DRAWN = new ArrayList<>();

    private final String socketName;
    private final Listener listener;
    private final ExecutorService out = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "PocketPCX-LinkOut");
        t.setDaemon(true);
        return t;
    });
    private final Object connectedLock = new Object();

    private volatile boolean open = true;
    private volatile boolean ended = false;
    private volatile boolean paused = false;
    private volatile LocalSocket socket;

    private int width;
    private int height;
    private int dpi;

    private IntBuffer shared;
    private int frameW;
    private int frameH;
    private int stride;
    private int[] copyBuf = new int[0];
    private volatile Bitmap frame;
    private Bitmap next;
    private volatile long frameSeq = 0L;
    private Rect lastDirty = new Rect();

    public PocketNtLink(String socketName, int width, int height, int dpi, Listener listener) {
        this.socketName = socketName;
        this.width = Math.max(0, width);
        this.height = Math.max(0, height);
        this.dpi = Math.max(0, dpi);
        this.listener = listener != null ? listener : new Listener() { };
        Thread reader = new Thread(this::runLoop, "PocketPCX-LinkIn");
        reader.setDaemon(true);
        reader.start();
    }

    public boolean isConnected() {
        return socket != null && open && !ended;
    }

    public boolean isEnded() {
        return ended;
    }

    public boolean isPaused() {
        return paused;
    }

    public Bitmap currentFrame() {
        return frame;
    }

    public long getFrameSeq() {
        return frameSeq;
    }

    /** Copies the current front framebuffer into reusable safely under DRAWN lock for TV encoding. */
    public Bitmap snapshotFrame(Bitmap reusable, int maxW) {
        synchronized (DRAWN) {
            Bitmap src = frame;
            if (src == null || src.isRecycled()) return null;
            int w = src.getWidth();
            int h = src.getHeight();
            if (w <= 0 || h <= 0) return null;
            int outW = (maxW > 0 && w > maxW) ? maxW : w;
            int outH = (outW == w) ? h : Math.max(1, Math.round(h * (outW / (float) w)));
            if (reusable == null || reusable.isRecycled() || reusable.getWidth() != outW || reusable.getHeight() != outH) {
                reusable = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888);
                reusable.setHasAlpha(false);
            }
            Canvas c = new Canvas(reusable);
            if (outW == w && outH == h) {
                c.drawBitmap(src, 0, 0, null);
            } else {
                Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
                c.drawBitmap(src, null, new Rect(0, 0, outW, outH), p);
            }
            return reusable;
        }
    }

    public int getFrameWidth() {
        return frameW;
    }

    public int getFrameHeight() {
        return frameH;
    }

    public void setSize(int w, int h, int nextDpi) {
        synchronized (this) {
            if (w == width && h == height && nextDpi == dpi) return;
            width = Math.max(0, w);
            height = Math.max(0, h);
            dpi = Math.max(0, nextDpi);
        }
        send(helloLine());
    }

    private synchronized String helloLine() {
        return "z " + width + " " + height + (dpi > 0 ? " " + dpi : "");
    }

    /**
     * Safely sends SIGSTOP/SIGCONT to the private process group of our own child host process.
     * Verifies peer UID == myUid, PPID == myPid, and PGID == peer PID before signalling.
     */
    public boolean signalGroup(boolean stop) {
        LocalSocket s = socket;
        if (s == null || !open) return false;
        try {
            Credentials host = s.getPeerCredentials();
            int pid = host.getPid();
            if (pid <= 1 || host.getUid() != android.os.Process.myUid()) return false;
            try (BufferedReader br = new BufferedReader(new FileReader("/proc/" + pid + "/stat"))) {
                String stat = br.readLine();
                if (stat == null) return false;
                int closeParen = stat.lastIndexOf(')');
                if (closeParen < 0 || closeParen + 2 >= stat.length()) return false;
                String[] fields = stat.substring(closeParen + 2).split(" ", 5);
                if (fields.length < 4) return false;
                int ppid = Integer.parseInt(fields[1]);
                int pgrp = Integer.parseInt(fields[2]);
                if (ppid != android.os.Process.myPid() || pgrp != pid) return false;
            }
            Os.kill(-pid, stop ? OsConstants.SIGSTOP : OsConstants.SIGCONT);
            paused = stop;
            return true;
        } catch (IOException | ErrnoException | RuntimeException e) {
            Log.w(TAG, "signalGroup(" + stop + ") failed: " + e.getMessage());
            return false;
        }
    }

    /**
     * Draws a frame inside View.onDraw(), keeping the bitmap pinned until HWUI has sampled it
     * on the next async main-thread barrier so the link thread never overwrites an in-flight frame.
     */
    public static void drawFrame(Canvas canvas, Bitmap bmp, RectF dst, Paint paint) {
        if (bmp == null || bmp.isRecycled()) return;
        synchronized (DRAWN) {
            DRAWN.add(bmp);
        }
        Message release = Message.obtain(MAIN, () -> {
            synchronized (DRAWN) {
                DRAWN.remove(bmp);
                DRAWN.notifyAll();
            }
        });
        release.setAsynchronous(true);
        MAIN.sendMessage(release);
        canvas.drawBitmap(bmp, null, dst, paint);
    }

    public void close() {
        open = false;
        LocalSocket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) { }
        }
        synchronized (connectedLock) {
            connectedLock.notifyAll();
        }
        synchronized (DRAWN) {
            DRAWN.notifyAll();
        }
        out.shutdownNow();
    }

    // ---- Input & Control Lines ------------------------------------------------------------

    public void pointer(int x, int y, int buttons) {
        send("m " + x + " " + y + " " + buttons);
    }

    public void pointer(int x, int y, int buttons, int dx, int dy) {
        send("m " + x + " " + y + " " + buttons + " " + dx + " " + dy);
    }

    public void click(int x, int y, int buttonMask) {
        pointer(x, y, 0);
        pointer(x, y, buttonMask);
        pointer(x, y, 0);
    }

    public void wheel(int delta) {
        if (delta != 0) send("w " + delta);
    }

    public void wheelSideways(int delta) {
        if (delta != 0) send("h " + delta);
    }

    public void focus() {
        send("f");
    }

    public void key(int vk, boolean down) {
        if (vk > 0) send("k " + vk + " " + (down ? 1 : 0));
    }

    public void key(int vk, boolean down, int unicode) {
        if (vk > 0) send("k " + vk + " " + (down ? 1 : 0) + (unicode != 0 ? " " + unicode : ""));
    }

    public void press(int vk) {
        key(vk, true);
        key(vk, false);
    }

    public void text(String s) {
        if (s == null || s.isEmpty()) return;
        send("t " + s.replace("\r", "").replace("\n", ""));
    }

    public void clipboard(String s) {
        if (s == null) return;
        send("p " + s.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n"));
    }

    public void startProgram(String program) {
        if (program == null || program.trim().isEmpty()) return;
        send("r\t" + program.trim());
    }

    public void closeWindow(long hwnd) {
        send("x " + hwnd);
    }

    public void networkChanged(long networkId) {
        send("N " + networkId);
    }

    public void battery(int state) {
        send("B " + state);
    }

    private void send(String line) {
        if (!open) return;
        try {
            out.execute(() -> {
                try {
                    synchronized (connectedLock) {
                        while (open && socket == null) connectedLock.wait(200);
                    }
                    LocalSocket s = socket;
                    if (s == null || !open) return;
                    OutputStream os = s.getOutputStream();
                    os.write((line + "\n").getBytes(StandardCharsets.UTF_8));
                    os.flush();
                } catch (IOException e) {
                    if (open) Log.i(TAG, "send failed: " + e.getMessage());
                } catch (InterruptedException ignored) { }
            });
        } catch (RuntimeException ignored) {
            // Executor already shut down
        }
    }

    // ---- Reader Loop ----------------------------------------------------------------------

    private void runLoop() {
        while (open && !ended) {
            LocalSocket s = new LocalSocket(LocalSocket.SOCKET_STREAM);
            boolean wasConnected = false;
            try {
                s.connect(new LocalSocketAddress(socketName, LocalSocketAddress.Namespace.ABSTRACT));
                s.getOutputStream().write((helloLine() + "\ng\n").getBytes(StandardCharsets.UTF_8));
                s.getOutputStream().flush();
                synchronized (connectedLock) {
                    socket = s;
                    connectedLock.notifyAll();
                }
                wasConnected = true;
                listener.onConnected();
                readLoop(s);
            } catch (IOException | RuntimeException e) {
                if (wasConnected && open) Log.i(TAG, "link closed: " + e.getMessage());
            } finally {
                socket = null;
                try {
                    s.close();
                } catch (IOException ignored) { }
            }
            if (wasConnected && open && !ended) {
                listener.onLost();
            }
            if (open && !ended) {
                try {
                    Thread.sleep(wasConnected ? 150 : 60);
                } catch (InterruptedException ignored) {
                    break;
                }
            }
        }
    }

    private void readLoop(LocalSocket s) throws IOException {
        InputStream in = s.getInputStream();
        ByteArrayOutputStream line = new ByteArrayOutputStream(256);
        byte[] buf = new byte[8192];
        FileDescriptor pendingFd = null;
        try {
            int n;
            while (open && (n = in.read(buf)) > 0) {
                FileDescriptor[] ancillary = s.getAncillaryFileDescriptors();
                if (ancillary != null && ancillary.length > 0) {
                    if (pendingFd != null) closeQuietly(pendingFd);
                    pendingFd = ancillary[0];
                }
                for (int i = 0; i < n; i++) {
                    if (buf[i] != '\n') {
                        line.write(buf[i]);
                        continue;
                    }
                    String text = line.toString(StandardCharsets.UTF_8.name());
                    line.reset();
                    if (text.startsWith("f ")) {
                        mapFrame(text, pendingFd);
                        pendingFd = null;
                    } else {
                        handleMessage(text);
                    }
                }
            }
        } finally {
            if (pendingFd != null) closeQuietly(pendingFd);
        }
    }

    private void mapFrame(String line, FileDescriptor fd) throws IOException {
        if (fd == null) throw new IOException("missing shared-memory frame fd");
        int[] v = parseNumbers(line);
        if (v.length < 4 || v[0] <= 0 || v[1] <= 0 || v[2] <= 0 || v[3] < 0) {
            closeQuietly(fd);
            throw new IOException("invalid frame header: " + line);
        }
        int w = v[0], h = v[1], byteStride = v[2], offset = v[3];
        long totalBytes = (long) offset + (long) byteStride * (long) h;
        try (FileInputStream fis = new FileInputStream(fd)) {
            Buffer mapped = fis.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, totalBytes);
            mapped.position(offset);
            shared = ((ByteBuffer) mapped).slice().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        } finally {
            closeQuietly(fd);
        }
        synchronized (DRAWN) {
            frameW = w;
            frameH = h;
            stride = byteStride / 4;
            next = allocBitmap(w, h);
            frame = allocBitmap(w, h);
            lastDirty = new Rect();
            frameSeq++;
        }
    }

    private static Bitmap allocBitmap(int w, int h) {
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        b.setHasAlpha(false);
        return b;
    }

    private void handleMessage(String line) {
        if (line.length() < 2) return;
        try {
            switch (line.charAt(0)) {
                case 'd': {
                    int[] v = parseNumbers(line);
                    if (v.length >= 4) copyDirty(v[0], v[1], v[2], v[3]);
                    break;
                }
                case 'i': {
                    int[] v = parseNumbers(line);
                    if (v.length >= 8) {
                        listener.onCaret(
                                new Rect(v[0], v[1], v[0] + v[2], v[1] + v[3]),
                                new Rect(v[4], v[5], v[4] + v[6], v[5] + v[7]));
                    } else if (v.length >= 4) {
                        listener.onCaret(new Rect(v[0], v[1], v[0] + v[2], v[1] + v[3]), new Rect());
                    }
                    break;
                }
                case 'g': {
                    int[] v = parseNumbers(line);
                    if (v.length >= 3) listener.onTouchKind(v[0] == 2, v[1], v[2]);
                    break;
                }
                case 'q': {
                    int[] v = parseNumbers(line);
                    if (v.length >= 1) listener.onPointerShape(v[0]);
                    break;
                }
                case 'c': {
                    int[] v = parseNumbers(line);
                    if (v.length >= 3) listener.onCursor(v[0], v[1], v[2]);
                    break;
                }
                case 'k': {
                    int[] v = parseNumbers(line);
                    if (v.length >= 4) listener.onCursorClip(new Rect(v[0], v[1], v[2], v[3]));
                    break;
                }
                case 'h':
                    listener.onShellReady();
                    break;
                case 's': {
                    String payload = line.length() > 2 ? line.substring(2).trim() : "";
                    if (payload.equals("menu") || payload.startsWith("menu ")) {
                        listener.onMenuRequested();
                    } else if (payload.startsWith("taskbar ")) {
                        try {
                            int pos = Integer.parseInt(payload.substring(8).trim());
                            listener.onTaskbarButton(pos);
                        } catch (NumberFormatException ignored) { }
                    }
                    break;
                }
                case 'p':
                    listener.onClipboard(unescape(line.substring(2)));
                    break;
                case 'y': {
                    int[] v = parseNumbers(line);
                    if (v.length >= 1) listener.onStayAwake(v[0] != 0);
                    break;
                }
                case 'a':
                    listener.onRecording();
                    break;
                case 'x': {
                    int[] v = parseNumbers(line);
                    ended = true;
                    listener.onEnded(v.length >= 1 && v[0] != 0);
                    break;
                }
                default:
                    break;
            }
        } catch (Throwable t) {
            Log.w(TAG, "message error for [" + line + "]: " + t.getMessage());
        }
    }

    private void copyDirty(int x, int y, int w, int h) {
        if (shared == null || frame == null || next == null) return;
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x + w > frameW) w = frameW - x;
        if (y + h > frameH) h = frameH - y;
        if (w <= 0 || h <= 0) {
            send("g");
            return;
        }
        int needed = w * h;
        if (copyBuf.length < needed) copyBuf = new int[needed];
        for (int row = 0; row < h; row++) {
            int pos = (y + row) * stride + x;
            if (pos < 0 || pos + w > shared.limit()) break;
            shared.position(pos);
            shared.get(copyBuf, row * w, w);
        }
        // Acknowledge immediately so the host may compose the next frame while we swap bitmaps.
        send("g");

        Rect changed = new Rect(x, y, x + w, y + h);
        synchronized (DRAWN) {
            while (open && DRAWN.contains(next)) {
                try {
                    DRAWN.wait(100);
                } catch (InterruptedException e) {
                    return;
                }
            }
            if (!open) return;
            if (!changed.contains(lastDirty) && !lastDirty.isEmpty()) {
                Canvas carry = new Canvas(next);
                carry.clipRect(lastDirty);
                carry.clipOutRect(changed);
                carry.drawBitmap(frame, 0, 0, null);
            }
            next.setPixels(copyBuf, 0, w, x, y, w, h);
            Bitmap prev = frame;
            frame = next;
            next = prev;
            lastDirty = changed;
            frameSeq++;
        }
        listener.onFrame(frame, frameW, frameH);
    }

    private static int[] parseNumbers(String line) {
        if (line.length() < 3) return new int[0];
        String[] parts = line.substring(2).trim().split("\\s+");
        int[] out = new int[parts.length];
        for (int i = 0; i < parts.length; i++) {
            out[i] = Integer.parseInt(parts[i]);
        }
        return out;
    }

    private static String unescape(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char next = s.charAt(++i);
                sb.append(next == 'n' ? '\n' : next);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static void closeQuietly(FileDescriptor fd) {
        try {
            Os.close(fd);
        } catch (ErrnoException ignored) { }
    }
}
