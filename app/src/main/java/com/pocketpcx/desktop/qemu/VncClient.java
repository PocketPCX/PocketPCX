package com.pocketpcx.desktop.qemu;

import android.graphics.Bitmap;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Minimal real RFB 3.8 (VNC) client for Mode B QEMU live guest display and input forwarding. */
public final class VncClient {
    public interface Listener {
        void onConnected(int width, int height, String desktopName);
        void onFrame(Bitmap bitmap);
        void onDisconnected(String reason);
    }

    private final String host;
    private final int port;
    private final Listener listener;
    private volatile boolean running;
    private Socket socket;
    private DataOutputStream out;
    private Bitmap framebuffer;
    private int width, height;

    public VncClient(String host, int port, Listener listener) {
        this.host = host;
        this.port = port;
        this.listener = listener;
    }

    public void start() {
        if (running) return;
        running = true;
        new Thread(this::loop, "PocketPCX-RFB").start();
    }

    public void stop() {
        running = false;
        try { if (socket != null) socket.close(); } catch (Throwable ignored) {}
    }

    public synchronized void sendPointer(int x, int y, int buttonMask) {
        if (out == null) return;
        try {
            out.writeByte(5);
            out.writeByte(buttonMask);
            out.writeShort(Math.max(0, Math.min(width, x)));
            out.writeShort(Math.max(0, Math.min(height, y)));
            out.flush();
        } catch (Throwable ignored) {}
    }

    public synchronized void sendKey(int keysym, boolean down) {
        if (out == null) return;
        try {
            out.writeByte(4);
            out.writeByte(down ? 1 : 0);
            out.writeShort(0);
            out.writeInt(keysym);
            out.flush();
        } catch (Throwable ignored) {}
    }

    private void loop() {
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), 5000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(socket.getOutputStream());

            byte[] ver = new byte[12];
            in.readFully(ver);
            out.write("RFB 003.008\n".getBytes(StandardCharsets.US_ASCII));
            out.flush();

            int numSec = in.readUnsignedByte();
            if (numSec == 0) {
                int len = in.readInt();
                byte[] msg = new byte[len];
                in.readFully(msg);
                listener.onDisconnected("RFB error: " + new String(msg, StandardCharsets.UTF_8));
                return;
            }
            byte[] secTypes = new byte[numSec];
            in.readFully(secTypes);
            out.writeByte(1); // None auth (strictly bound to loopback 127.0.0.1)
            out.flush();
            if (in.readInt() != 0) {
                listener.onDisconnected("RFB security handshake rejected");
                return;
            }

            out.writeByte(1); // Shared flag
            out.flush();

            width = in.readUnsignedShort();
            height = in.readUnsignedShort();
            in.skipBytes(16); // server pixel format
            int nameLen = in.readInt();
            byte[] nameBytes = new byte[Math.max(0, Math.min(256, nameLen))];
            in.readFully(nameBytes);
            String desktopName = new String(nameBytes, StandardCharsets.UTF_8);

            // Request 32-bit little-endian true-color pixel format (BGRX)
            out.writeByte(0); out.write(new byte[3]);
            out.writeByte(32); out.writeByte(24); out.writeByte(0); out.writeByte(1);
            out.writeShort(255); out.writeShort(255); out.writeShort(255);
            out.writeByte(16); out.writeByte(8); out.writeByte(0);
            out.write(new byte[3]);
            // Request Raw encoding (0)
            out.writeByte(2); out.writeByte(0); out.writeShort(1); out.writeInt(0);
            out.flush();

            framebuffer = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            int[] rowBuf = new int[width * height];
            listener.onConnected(width, height, desktopName);

            requestUpdate(false);
            while (running) {
                int msgType = in.readUnsignedByte();
                if (msgType == 0) { // FramebufferUpdate
                    in.readUnsignedByte();
                    int rects = in.readUnsignedShort();
                    for (int i = 0; i < rects; i++) {
                        int rx = in.readUnsignedShort();
                        int ry = in.readUnsignedShort();
                        int rw = in.readUnsignedShort();
                        int rh = in.readUnsignedShort();
                        int enc = in.readInt();
                        if (enc == 0 && rw > 0 && rh > 0) {
                            byte[] raw = new byte[rw * rh * 4];
                            in.readFully(raw);
                            for (int py = 0; py < rh && (ry + py) < height; py++) {
                                for (int px = 0; px < rw && (rx + px) < width; px++) {
                                    int si = (py * rw + px) * 4;
                                    int b = raw[si] & 0xff;
                                    int g = raw[si + 1] & 0xff;
                                    int r = raw[si + 2] & 0xff;
                                    rowBuf[(ry + py) * width + (rx + px)] = 0xff000000 | (r << 16) | (g << 8) | b;
                                }
                            }
                        }
                    }
                    framebuffer.setPixels(rowBuf, 0, width, 0, 0, width, height);
                    listener.onFrame(framebuffer);
                    requestUpdate(true);
                } else if (msgType == 1) { // SetColourMapEntries
                    in.skipBytes(1); in.skipBytes(2); int n = in.readUnsignedShort(); in.skipBytes(n * 6);
                } else if (msgType == 2) {
                    // Bell
                } else if (msgType == 3) { // ServerCutText
                    in.skipBytes(3); int n = in.readInt(); in.skipBytes(n);
                }
            }
        } catch (Throwable t) {
            if (running) listener.onDisconnected(t.getMessage() != null ? t.getMessage() : "Connection closed");
        } finally {
            running = false;
            try { if (socket != null) socket.close(); } catch (Throwable ignored) {}
        }
    }

    private synchronized void requestUpdate(boolean incremental) throws Exception {
        if (out == null) return;
        out.writeByte(3);
        out.writeByte(incremental ? 1 : 0);
        out.writeShort(0); out.writeShort(0);
        out.writeShort(width); out.writeShort(height);
        out.flush();
    }
}
