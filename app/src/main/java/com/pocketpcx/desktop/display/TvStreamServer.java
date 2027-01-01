package com.pocketpcx.desktop.display;

import android.graphics.Bitmap;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Lightweight local Wi-Fi TV Thin-Client server (zero TV storage required).
 *
 * Opens a tiny authenticated HTTP server on the phone (ports 8080..8090):
 * - GET  /                 : Minimal dark HTML5 TV receiver (PIN gate -> fullscreen live desktop).
 * - POST /pair             : Verifies 4-digit pairing PIN and issues a random session token.
 * - GET  /stream?t=TOKEN   : Real multipart MJPEG stream of the live Windows framebuffer (NOT phone mirror!).
 * - POST /input?t=TOKEN    : Forwards mouse/keyboard/wheel events from TV back to the Windows engine.
 * - GET  /status?t=TOKEN   : Real frame dimensions, connected TV count, and measured FPS.
 *
 * Zero CPU overhead when no TV is connected; stops cleanly when closed.
 */
public final class TvStreamServer {

    public interface FrameSource {
        /** Returns a copy of the latest framebuffer scaled to maxW, or null if not ready. */
        Bitmap capture(Bitmap reusable, int maxW);
        /** Monotonically increasing frame counter so idle screens aren't re-encoded. */
        long frameSeq();
        int guestWidth();
        int guestHeight();
    }

    public interface InputSink {
        void onPointer(int x, int y, int buttons);
        void onWheel(int delta);
        void onKey(int vk, boolean down);
        void onText(String text);
    }

    public interface Listener {
        void onClientsChanged(int count, int fps);
        void onError(String message);
    }

    private static final String BOUNDARY = "pocketpcxframe";
    private static final byte[] BOUNDARY_BYTES =
            ("--" + BOUNDARY + "\r\nContent-Type: image/jpeg\r\nContent-Length: ").getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CRLF2 = "\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CRLF = "\r\n".getBytes(StandardCharsets.US_ASCII);

    private static final int MAX_HEADER_BYTES = 16384;
    private static final int MAX_BODY_BYTES = 8192;
    private static final int[] PORTS = {8080, 8081, 8082, 8083, 8084, 8085, 8086, 8087, 8088, 8089, 8090};

    private final FrameSource frameSource;
    private final InputSink inputSink;
    private final Listener listener;
    private final String soundTapSockName;
    private final String pin;
    private final String token;
    private final byte[] pinBytes;
    private final byte[] tokenBytes;

    private volatile boolean running = false;
    private volatile boolean hdMode = false; // false = Fast (1280px, Q72), true = HD (1920px, Q82)
    private volatile boolean mutePhoneWhenTvAudio = true;
    private volatile boolean audioTapConnected = false;
    private volatile int port = 0;
    private volatile String localIp = "";
    private volatile int measuredFps = 0;

    private ServerSocket serverSocket;
    private android.net.LocalServerSocket audioTapServer;
    private volatile android.net.LocalSocket audioTapSocket;
    private Thread acceptThread;
    private Thread encodeThread;
    private Thread audioTapThread;
    private ExecutorService clientPool;
    private final Set<StreamClient> streamClients = new CopyOnWriteArraySet<>();
    private final Set<AudioClient> audioClients = new CopyOnWriteArraySet<>();
    private final AtomicInteger failedPinAttempts = new AtomicInteger(0);
    private volatile long pinLockoutUntilMs = 0L;

    public TvStreamServer(FrameSource frameSource, InputSink inputSink, Listener listener) {
        this(frameSource, inputSink, null, listener);
    }

    public TvStreamServer(FrameSource frameSource, InputSink inputSink, String soundTapSockName, Listener listener) {
        this.frameSource = frameSource;
        this.inputSink = inputSink;
        this.soundTapSockName = (soundTapSockName != null && !soundTapSockName.isEmpty()) ? soundTapSockName : null;
        this.listener = listener;
        SecureRandom rng = new SecureRandom();
        this.pin = String.format(Locale.US, "%04d", rng.nextInt(10000));
        byte[] tok = new byte[16];
        rng.nextBytes(tok);
        StringBuilder hex = new StringBuilder(32);
        for (byte b : tok) hex.append(String.format(Locale.US, "%02x", b & 0xff));
        this.token = hex.toString();
        this.pinBytes = this.pin.getBytes(StandardCharsets.UTF_8);
        this.tokenBytes = this.token.getBytes(StandardCharsets.UTF_8);
    }

    public boolean start() {
        if (running) return true;
        localIp = findLocalIpv4();
        ServerSocket ss = null;
        for (int candidate : PORTS) {
            try {
                ServerSocket s = new ServerSocket();
                s.setReuseAddress(true);
                s.bind(new java.net.InetSocketAddress("0.0.0.0", candidate), 16);
                ss = s;
                port = candidate;
                break;
            } catch (IOException ignored) { }
        }
        if (ss == null) {
            if (listener != null) listener.onError("Could not open local port (8080–8090 busy).");
            return false;
        }
        serverSocket = ss;
        running = true;
        clientPool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "PocketPCX-TvHttp");
            t.setDaemon(true);
            return t;
        });

        acceptThread = new Thread(this::acceptLoop, "PocketPCX-TvAccept");
        acceptThread.setDaemon(true);
        acceptThread.start();

        encodeThread = new Thread(this::encodeLoop, "PocketPCX-TvEncode");
        encodeThread.setDaemon(true);
        encodeThread.start();

        if (soundTapSockName != null) {
            audioTapThread = new Thread(this::audioTapLoop, "PocketPCX-TvAudioTap");
            audioTapThread.setDaemon(true);
            audioTapThread.start();
        }
        return true;
    }

    public void stop() {
        running = false;
        // Restore phone speaker immediately before tearing down tap socket
        sendTapControl(false);
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (IOException ignored) { }
        }
        android.net.LocalServerSocket ats = audioTapServer;
        audioTapServer = null;
        if (ats != null) {
            try { ats.close(); } catch (IOException ignored) { }
        }
        android.net.LocalSocket asock = audioTapSocket;
        audioTapSocket = null;
        if (asock != null) {
            try { asock.close(); } catch (IOException ignored) { }
        }
        audioTapConnected = false;
        for (StreamClient sc : streamClients) {
            sc.close();
        }
        streamClients.clear();
        for (AudioClient ac : audioClients) {
            ac.close();
        }
        audioClients.clear();
        if (acceptThread != null) acceptThread.interrupt();
        if (encodeThread != null) encodeThread.interrupt();
        if (audioTapThread != null) audioTapThread.interrupt();
        if (clientPool != null) {
            clientPool.shutdownNow();
            clientPool = null;
        }
        measuredFps = 0;
        notifyClients();
    }

    public boolean isRunning() { return running; }
    public int getPort() { return port; }
    public String getPin() { return pin; }
    public String getLocalIp() { return localIp; }
    public String getUrl() {
        String ip = localIp.isEmpty() ? findLocalIpv4() : localIp;
        localIp = ip;
        return ip.isEmpty() ? "" : ("http://" + ip + ":" + port);
    }
    public int getClientCount() { return streamClients.size(); }
    public int getAudioClientCount() { return audioClients.size(); }
    public boolean isAudioTapConnected() { return audioTapConnected; }
    public int getMeasuredFps() { return measuredFps; }
    public boolean isHdMode() { return hdMode; }
    public void setHdMode(boolean hd) { this.hdMode = hd; }
    public boolean isMutePhoneWhenTvAudio() { return mutePhoneWhenTvAudio; }

    public void setMutePhoneWhenTvAudio(boolean mute) {
        this.mutePhoneWhenTvAudio = mute;
        syncTapMute();
    }

    private void syncTapMute() {
        sendTapControl(mutePhoneWhenTvAudio && !audioClients.isEmpty());
    }

    private void sendTapControl(boolean muteLocal) {
        android.net.LocalSocket s = audioTapSocket;
        if (s == null) return;
        final byte b = (byte) (muteLocal ? 'M' : 'U');
        ExecutorService pool = clientPool;
        if (pool != null && !pool.isShutdown()) {
            pool.execute(() -> {
                try {
                    OutputStream os = s.getOutputStream();
                    os.write(b);
                    os.flush();
                } catch (IOException ignored) { }
            });
        } else {
            try {
                OutputStream os = s.getOutputStream();
                os.write(b);
                os.flush();
            } catch (IOException ignored) { }
        }
    }

    private void audioTapLoop() {
        while (running) {
            android.net.LocalServerSocket lss = null;
            try {
                lss = new android.net.LocalServerSocket(soundTapSockName);
                audioTapServer = lss;
                while (running) {
                    android.net.LocalSocket sock = lss.accept();
                    try {
                        if (sock.getPeerCredentials().getUid() != android.os.Process.myUid()) {
                            sock.close();
                            continue;
                        }
                    } catch (IOException e) {
                        sock.close();
                        continue;
                    }
                    audioTapSocket = sock;
                    audioTapConnected = true;
                    // Apply current mute state immediately on connect
                    try {
                        sock.getOutputStream().write(mutePhoneWhenTvAudio && !audioClients.isEmpty() ? 'M' : 'U');
                        sock.getOutputStream().flush();
                    } catch (IOException ignored) { }

                    byte[] buf = new byte[4096]; // 1024 stereo int16 frames (~21 ms)
                    try (InputStream is = sock.getInputStream()) {
                        int n;
                        while (running && (n = is.read(buf)) >= 0) {
                            if (n == 0 || audioClients.isEmpty()) continue;
                            for (AudioClient ac : audioClients) {
                                if (!ac.sendPcm(buf, n)) {
                                    audioClients.remove(ac);
                                    ac.close();
                                    syncTapMute();
                                    notifyClients();
                                }
                            }
                        }
                    } catch (IOException ignored) {
                    } finally {
                        audioTapConnected = false;
                        if (audioTapSocket == sock) audioTapSocket = null;
                        try { sock.close(); } catch (IOException ignored) { }
                    }
                }
            } catch (IOException e) {
                if (!running) break;
                try { Thread.sleep(500); } catch (InterruptedException ie) { break; }
            } finally {
                if (lss != null) {
                    try { lss.close(); } catch (IOException ignored) { }
                }
                if (audioTapServer == lss) audioTapServer = null;
                audioTapConnected = false;
            }
        }
    }

    private static final class AudioClient {
        final Socket socket;
        final OutputStream out;
        volatile boolean alive = true;

        AudioClient(Socket socket, OutputStream out) {
            this.socket = socket;
            this.out = out;
        }

        synchronized boolean sendPcm(byte[] buf, int len) {
            if (!alive) return false;
            try {
                out.write(buf, 0, len);
                out.flush();
                return true;
            } catch (IOException e) {
                alive = false;
                return false;
            }
        }

        void close() {
            alive = false;
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    /** Refreshes the detected Wi-Fi/Hotspot IPv4 address (e.g. if user turns on Hotspot after opening dialog). */
    public String refreshLocalIp() {
        localIp = findLocalIpv4();
        return localIp;
    }

    private void notifyClients() {
        if (listener != null) listener.onClientsChanged(streamClients.size(), measuredFps);
    }

    // ---- Accept & HTTP Loop ---------------------------------------------------------------

    private void acceptLoop() {
        while (running && serverSocket != null) {
            try {
                Socket sock = serverSocket.accept();
                sock.setTcpNoDelay(true);
                sock.setSoTimeout(15000);
                ExecutorService pool = clientPool;
                if (pool == null || pool.isShutdown()) {
                    sock.close();
                    break;
                }
                pool.execute(() -> handleHttp(sock));
            } catch (SocketException se) {
                if (!running) break;
            } catch (IOException ioe) {
                if (!running) break;
            }
        }
    }

    private void handleHttp(Socket sock) {
        boolean keepAliveForStream = false;
        try {
            InputStream in = new BufferedInputStream(sock.getInputStream(), 4096);
            OutputStream out = sock.getOutputStream();

            String requestLine = readAsciiLine(in, 2048);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            if (parts.length < 2) {
                sendSimple(out, "400 Bad Request", "text/plain", "Bad Request");
                return;
            }
            String method = parts[0].trim().toUpperCase(Locale.US);
            String rawTarget = parts[1].trim();
            String path = rawTarget;
            String query = "";
            int qIdx = rawTarget.indexOf('?');
            if (qIdx >= 0) {
                path = rawTarget.substring(0, qIdx);
                query = rawTarget.substring(qIdx + 1);
            }

            Map<String, String> headers = new HashMap<>();
            int headerBytes = 0;
            String hLine;
            while ((hLine = readAsciiLine(in, 2048)) != null && !hLine.isEmpty()) {
                headerBytes += hLine.length();
                if (headerBytes > MAX_HEADER_BYTES) {
                    sendSimple(out, "431 Request Header Fields Too Large", "text/plain", "Headers too large");
                    return;
                }
                int colon = hLine.indexOf(':');
                if (colon > 0) {
                    headers.put(hLine.substring(0, colon).trim().toLowerCase(Locale.US),
                            hLine.substring(colon + 1).trim());
                }
            }

            int contentLen = 0;
            String clVal = headers.get("content-length");
            if (clVal != null) {
                try { contentLen = Integer.parseInt(clVal); } catch (NumberFormatException ignored) { }
            }
            if (contentLen < 0 || contentLen > MAX_BODY_BYTES) {
                sendSimple(out, "413 Payload Too Large", "text/plain", "Body too large");
                return;
            }
            byte[] bodyBytes = new byte[contentLen];
            int read = 0;
            while (read < contentLen) {
                int r = in.read(bodyBytes, read, contentLen - read);
                if (r < 0) break;
                read += r;
            }
            String body = new String(bodyBytes, 0, read, StandardCharsets.UTF_8);

            Map<String, String> qParams = parseQuery(query);
            String suppliedToken = qParams.get("t");
            if (suppliedToken == null || suppliedToken.isEmpty()) {
                suppliedToken = extractCookie(headers.get("cookie"), "pcx_tok");
            }
            boolean authed = isTokenValid(suppliedToken);

            // Allow one-step QR/direct link ?pin=XXXX
            String pinParam = qParams.get("pin");
            if (!authed && "GET".equals(method) && "/".equals(path) && pinParam != null && checkPin(pinParam)) {
                sendHtmlWithCookie(out, buildViewerHtml(token), token);
                return;
            }

            if ("GET".equals(method) && "/".equals(path)) {
                if (authed) {
                    sendSimple(out, "200 OK", "text/html; charset=utf-8", buildViewerHtml(token));
                } else {
                    sendSimple(out, "200 OK", "text/html; charset=utf-8", buildPinHtml(false));
                }
                return;
            }

            if ("POST".equals(method) && "/pair".equals(path)) {
                if (System.currentTimeMillis() < pinLockoutUntilMs) {
                    sendSimple(out, "429 Too Many Requests", "text/html; charset=utf-8",
                            buildPinHtml(true, "Too many attempts. Wait 30s."));
                    return;
                }
                Map<String, String> form = parseQuery(body);
                String entered = form.get("pin");
                if (checkPin(entered)) {
                    failedPinAttempts.set(0);
                    sendHtmlWithCookie(out, buildViewerHtml(token), token);
                } else {
                    int fails = failedPinAttempts.incrementAndGet();
                    if (fails >= 8) {
                        pinLockoutUntilMs = System.currentTimeMillis() + 30_000L;
                        failedPinAttempts.set(0);
                    }
                    sendSimple(out, "403 Forbidden", "text/html; charset=utf-8",
                            buildPinHtml(true, "Wrong PIN. Check your phone screen."));
                }
                return;
            }

            if (!authed) {
                sendSimple(out, "401 Unauthorized", "text/plain", "PIN required");
                return;
            }

            if ("GET".equals(method) && "/status".equals(path)) {
                String json = String.format(Locale.US,
                        "{\"w\":%d,\"h\":%d,\"clients\":%d,\"fps\":%d,\"hd\":%s,\"audio\":%s,\"audioTap\":%s,\"mutePhone\":%s}",
                        frameSource.guestWidth(), frameSource.guestHeight(),
                        streamClients.size(), measuredFps, hdMode ? "true" : "false",
                        soundTapSockName != null ? "true" : "false",
                        audioTapConnected ? "true" : "false",
                        mutePhoneWhenTvAudio ? "true" : "false");
                sendSimple(out, "200 OK", "application/json", json);
                return;
            }

            if ("POST".equals(method) && "/quality".equals(path)) {
                String mode = qParams.get("m");
                if ("hd".equals(mode)) hdMode = true;
                else if ("fast".equals(mode)) hdMode = false;
                sendSimple(out, "200 OK", "application/json", "{\"hd\":" + (hdMode ? "true" : "false") + "}");
                return;
            }

            if ("POST".equals(method) && "/input".equals(path)) {
                handleInput(body);
                sendSimple(out, "200 OK", "text/plain", "ok");
                return;
            }

            if ("GET".equals(method) && "/audio".equals(path)) {
                if (soundTapSockName == null) {
                    sendSimple(out, "404 Not Found", "text/plain", "TV audio unavailable in this mode");
                    return;
                }
                sock.setSoTimeout(0);
                sock.setTcpNoDelay(true);
                sock.setSendBufferSize(64 * 1024);
                String hdr = "HTTP/1.1 200 OK\r\n"
                        + "Cache-Control: no-store, no-cache, must-revalidate, max-age=0\r\n"
                        + "Pragma: no-cache\r\n"
                        + "Connection: close\r\n"
                        + "X-Sample-Rate: 48000\r\n"
                        + "X-Channels: 2\r\n"
                        + "Content-Type: application/octet-stream\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                out.flush();

                AudioClient ac = new AudioClient(sock, out);
                audioClients.add(ac);
                keepAliveForStream = true;
                syncTapMute();
                notifyClients();

                try {
                    byte[] drain = new byte[64];
                    while (running && ac.alive && in.read(drain) >= 0) {
                        // wait for EOF / client disconnect
                    }
                } catch (IOException ignored) {
                } finally {
                    audioClients.remove(ac);
                    ac.close();
                    syncTapMute();
                    notifyClients();
                }
                return;
            }

            if ("GET".equals(method) && "/stream".equals(path)) {
                sock.setSoTimeout(0);
                sock.setSendBufferSize(256 * 1024);
                String hdr = "HTTP/1.1 200 OK\r\n"
                        + "Cache-Control: no-store, no-cache, must-revalidate, max-age=0\r\n"
                        + "Pragma: no-cache\r\n"
                        + "Connection: close\r\n"
                        + "Content-Type: multipart/x-mixed-replace; boundary=" + BOUNDARY + "\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                out.flush();

                StreamClient client = new StreamClient(sock, out);
                streamClients.add(client);
                keepAliveForStream = true;
                notifyClients();

                // Block this worker thread neatly until socket closes or server stops
                try {
                    byte[] drain = new byte[64];
                    while (running && client.alive && in.read(drain) >= 0) {
                        // wait for EOF / client disconnect
                    }
                } catch (IOException ignored) {
                } finally {
                    streamClients.remove(client);
                    client.close();
                    notifyClients();
                }
                return;
            }

            sendSimple(out, "404 Not Found", "text/plain", "Not Found");
        } catch (IOException ignored) {
        } finally {
            if (!keepAliveForStream) {
                try { sock.close(); } catch (IOException ignored) { }
            }
        }
    }

    private void handleInput(String body) {
        if (inputSink == null || body == null || body.isEmpty()) return;
        String[] lines = body.split("\n");
        for (String raw : lines) {
            if (raw.endsWith("\r")) raw = raw.substring(0, raw.length() - 1);
            if (raw.isEmpty()) continue;
            try {
                char op = raw.charAt(0);
                if (op == 't' && raw.length() > 2 && raw.charAt(1) == ' ') {
                    inputSink.onText(raw.substring(2));
                    continue;
                }
                String line = raw.trim();
                if (line.isEmpty()) continue;
                op = line.charAt(0);
                if (op == 'm') {
                    String[] p = line.split(" ");
                    if (p.length >= 4) {
                        int x = Integer.parseInt(p[1]);
                        int y = Integer.parseInt(p[2]);
                        int btn = Integer.parseInt(p[3]);
                        inputSink.onPointer(x, y, btn);
                    }
                } else if (op == 'w') {
                    String[] p = line.split(" ");
                    if (p.length >= 2) {
                        inputSink.onWheel(Integer.parseInt(p[1]));
                    }
                } else if (op == 'k') {
                    String[] p = line.split(" ");
                    if (p.length >= 3) {
                        inputSink.onKey(Integer.parseInt(p[1]), "1".equals(p[2]));
                    }
                }
            } catch (NumberFormatException ignored) { }
        }
    }

    // ---- Single-Encoder Broadcast Thread --------------------------------------------------

    private void encodeLoop() {
        Bitmap staging = null;
        ByteArrayOutputStream jpegBuf = new ByteArrayOutputStream(128 * 1024);
        long lastSeq = -1L;
        long lastSendMs = 0L;
        int framesThisSec = 0;
        long fpsWindowStart = System.currentTimeMillis();

        while (running) {
            if (streamClients.isEmpty()) {
                measuredFps = 0;
                framesThisSec = 0;
                lastSeq = -1L;
                try { Thread.sleep(160); } catch (InterruptedException e) { break; }
                continue;
            }

            long loopStart = System.currentTimeMillis();
            boolean hd = hdMode;
            long seq = frameSource.frameSeq();
            boolean idleKeepAlive = (loopStart - lastSendMs) >= 900L;

            if (seq != lastSeq || idleKeepAlive || lastSendMs == 0L) {
                int maxW = hd ? 1920 : 1280;
                int quality = hd ? 82 : 70;
                Bitmap captured = frameSource.capture(staging, maxW);
                if (captured != null) {
                    staging = captured;
                    jpegBuf.reset();
                    boolean ok = staging.compress(Bitmap.CompressFormat.JPEG, quality, jpegBuf);
                    if (ok && jpegBuf.size() > 0) {
                        byte[] jpeg = jpegBuf.toByteArray();
                        byte[] lenBytes = Integer.toString(jpeg.length).getBytes(StandardCharsets.US_ASCII);
                        for (StreamClient sc : streamClients) {
                            if (!sc.sendFrame(lenBytes, jpeg)) {
                                streamClients.remove(sc);
                                sc.close();
                                notifyClients();
                            }
                        }
                        lastSeq = seq;
                        lastSendMs = loopStart;
                        framesThisSec++;
                    }
                }
            }

            long now = System.currentTimeMillis();
            if (now - fpsWindowStart >= 1000L) {
                int newFps = framesThisSec;
                framesThisSec = 0;
                fpsWindowStart = now;
                if (newFps != measuredFps) {
                    measuredFps = newFps;
                    notifyClients();
                }
            }

            // Target ~20 FPS (Fast) / ~15 FPS (HD) — smooth on Wi-Fi without overheating phone
            long targetInterval = hd ? 66L : 50L;
            long elapsed = System.currentTimeMillis() - loopStart;
            long sleepMs = Math.max(8L, targetInterval - elapsed);
            try { Thread.sleep(sleepMs); } catch (InterruptedException e) { break; }
        }
        if (staging != null && !staging.isRecycled()) {
            staging.recycle();
        }
    }

    private static final class StreamClient {
        final Socket socket;
        final OutputStream out;
        volatile boolean alive = true;

        StreamClient(Socket socket, OutputStream out) {
            this.socket = socket;
            this.out = out;
        }

        synchronized boolean sendFrame(byte[] lenBytes, byte[] jpeg) {
            if (!alive) return false;
            try {
                out.write(BOUNDARY_BYTES);
                out.write(lenBytes);
                out.write(CRLF2);
                out.write(jpeg);
                out.write(CRLF);
                out.flush();
                return true;
            } catch (IOException e) {
                alive = false;
                return false;
            }
        }

        void close() {
            alive = false;
            try { socket.close(); } catch (IOException ignored) { }
        }
    }

    // ---- Security & Network Helpers -------------------------------------------------------

    private boolean checkPin(String supplied) {
        if (supplied == null) return false;
        String clean = supplied.trim();
        return MessageDigest.isEqual(clean.getBytes(StandardCharsets.UTF_8), pinBytes);
    }

    private boolean isTokenValid(String supplied) {
        if (supplied == null || supplied.isEmpty()) return false;
        return MessageDigest.isEqual(supplied.getBytes(StandardCharsets.UTF_8), tokenBytes);
    }

    private static String readAsciiLine(InputStream in, int maxLen) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b == '\r') continue;
            bos.write(b);
            if (bos.size() > maxLen) throw new IOException("line too long");
        }
        if (b == -1 && bos.size() == 0) return null;
        return bos.toString(StandardCharsets.US_ASCII.name());
    }

    private static void sendSimple(OutputStream out, String status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static void sendHtmlWithCookie(OutputStream out, String html, String tok) throws IOException {
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        String hdr = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: text/html; charset=utf-8\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Set-Cookie: pcx_tok=" + tok + "; Path=/; SameSite=Lax\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static Map<String, String> parseQuery(String q) {
        Map<String, String> map = new HashMap<>();
        if (q == null || q.isEmpty()) return map;
        for (String pair : q.split("&")) {
            int eq = pair.indexOf('=');
            try {
                if (eq > 0) {
                    map.put(URLDecoder.decode(pair.substring(0, eq), "UTF-8"),
                            URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
                }
            } catch (Exception ignored) { }
        }
        return map;
    }

    private static String extractCookie(String header, String name) {
        if (header == null) return null;
        String prefix = name + "=";
        for (String part : header.split(";")) {
            String p = part.trim();
            if (p.startsWith(prefix)) return p.substring(prefix.length());
        }
        return null;
    }

    public static String findLocalIpv4() {
        String fallback = "";
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            if (ifaces == null) return "";
            List<NetworkInterface> list = Collections.list(ifaces);
            for (NetworkInterface ni : list) {
                try {
                    if (!ni.isUp() || ni.isLoopback() || ni.isVirtual()) continue;
                } catch (SocketException e) {
                    continue;
                }
                String name = ni.getName() != null ? ni.getName().toLowerCase(Locale.US) : "";
                boolean preferred = name.startsWith("wlan") || name.startsWith("ap")
                        || name.startsWith("swlan") || name.startsWith("eth") || name.startsWith("rndis");
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress addr = addrs.nextElement();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress() || addr.isLinkLocalAddress()) {
                        continue;
                    }
                    String ip = addr.getHostAddress();
                    if (ip == null) continue;
                    boolean privateLan = ip.startsWith("192.168.") || ip.startsWith("10.")
                            || ip.matches("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*");
                    if (preferred && privateLan) return ip;
                    if (fallback.isEmpty() && privateLan) fallback = ip;
                }
            }
        } catch (Throwable ignored) { }
        return fallback;
    }

    // ---- TV Browser Pages (Minimal, Dark, Remote-Friendly) --------------------------------

    private static String buildPinHtml(boolean err) {
        return buildPinHtml(err, "Wrong PIN. Check your phone.");
    }

    private static String buildPinHtml(boolean err, String msg) {
        return "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>PocketPCX TV</title>"
                + "<style>"
                + "html,body{margin:0;height:100%;background:#070b14;color:#f1f5f9;font-family:system-ui,-apple-system,sans-serif;display:flex;align-items:center;justify-content:center;overflow:hidden}"
                + ".card{background:#0f172a;border:1px solid #1e293b;border-radius:20px;padding:34px 38px;text-align:center;width:min(360px,88vw);box-shadow:0 24px 60px rgba(0,0,0,.6)}"
                + "h1{margin:0 0 6px;font-size:24px;font-weight:700;letter-spacing:-.02em}"
                + "p{margin:0 0 22px;color:#94a3b8;font-size:14px}"
                + "input{width:100%;box-sizing:border-box;padding:14px;font-size:28px;letter-spacing:10px;text-align:center;border-radius:12px;border:1px solid #334155;background:#020617;color:#fff;outline:none}"
                + "input:focus{border-color:#0a84ff}"
                + "button{margin-top:16px;width:100%;padding:13px;font-size:16px;font-weight:600;border:0;border-radius:12px;background:#0a84ff;color:#fff;cursor:pointer}"
                + ".err{margin-top:12px;color:#f87171;font-size:13px}"
                + "</style></head><body><div class='card'>"
                + "<h1>PocketPCX TV</h1><p>Enter the 4-digit PIN shown on your phone</p>"
                + "<form method='POST' action='/pair'>"
                + "<input name='pin' type='tel' inputmode='numeric' maxlength='4' pattern='[0-9]{4}' placeholder='••••' autofocus required>"
                + "<button type='submit'>Connect</button></form>"
                + (err ? "<div class='err'>" + msg + "</div>" : "")
                + "</div></body></html>";
    }

    private static String buildViewerHtml(String tok) {
        return "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>PocketPCX TV Desktop</title>"
                + "<style>"
                + "html,body{margin:0;padding:0;width:100%;height:100%;background:#000;overflow:hidden;user-select:none;font-family:system-ui,sans-serif}"
                + "#scr{width:100vw;height:100vh;object-fit:contain;display:block;cursor:default}"
                + "#bar{position:fixed;top:12px;right:12px;display:flex;gap:8px;align-items:center;background:rgba(15,23,42,.82);backdrop-filter:blur(8px);padding:6px 12px;border-radius:999px;border:1px solid rgba(255,255,255,.15);color:#e2e8f0;font-size:12px;opacity:0;transition:opacity .25s;z-index:10}"
                + "#bar.show{opacity:1}"
                + "#bar button{background:#1e293b;color:#fff;border:1px solid #334155;border-radius:999px;padding:4px 10px;font-size:12px;cursor:pointer}"
                + "#bar button.on{background:#0a84ff;border-color:#38bdf8}"
                + "#dot{width:8px;height:8px;border-radius:50%;background:#22c55e;display:inline-block}"
                + "#audhint{position:fixed;bottom:22px;left:50%;transform:translateX(-50%);background:rgba(10,132,255,.92);color:#fff;border:1px solid rgba(255,255,255,.35);border-radius:999px;padding:10px 20px;font-size:14px;font-weight:600;cursor:pointer;box-shadow:0 10px 30px rgba(0,0,0,.5);z-index:12;display:none}"
                + "</style></head><body>"
                + "<img id='scr' src='/stream?t=" + tok + "' alt='PC Desktop'>"
                + "<button id='audhint'>🔊 Click / Press OK for TV Sound</button>"
                + "<div id='bar' class='show'><span id='dot'></span><span id='st'>Connected</span>"
                + "<button id='abtn'>🔇 Sound</button>"
                + "<button id='qbtn'>HD</button>"
                + "<button id='fsbtn'>Fullscreen</button>"
                + "</div>"
                + "<script>"
                + "(function(){"
                + "const T='" + tok + "',img=document.getElementById('scr'),bar=document.getElementById('bar'),st=document.getElementById('st'),dot=document.getElementById('dot'),abtn=document.getElementById('abtn'),ahint=document.getElementById('audhint'),qbtn=document.getElementById('qbtn'),fsbtn=document.getElementById('fsbtn');"
                + "let gw=1280,gh=720,hd=false,hideT=null,btnMask=0,moveTimer=null,pendingMove=null;"
                + "let audioOn=false,audioCtx=null,audioAbort=null,audioAvailable=false,nextPlayTime=0,userTriedAudio=false;"
                + "function showBar(){bar.classList.add('show');clearTimeout(hideT);hideT=setTimeout(()=>bar.classList.remove('show'),2500);}"
                + "showBar();"
                + "function updateAudioUi(){"
                + " abtn.textContent=audioOn?'🔊 Sound':'🔇 Sound';"
                + " abtn.classList.toggle('on',audioOn);"
                + " ahint.style.display=(audioAvailable&&!audioOn)?'block':'none';"
                + "}"
                + "async function startAudio(){"
                + " if(audioOn)return;userTriedAudio=true;"
                + " try{"
                + "  const AC=window.AudioContext||window.webkitAudioContext;"
                + "  if(!AC){st.textContent='TV browser has no Web Audio';return;}"
                + "  if(!audioCtx){try{audioCtx=new AC({sampleRate:48000});}catch(e){audioCtx=new AC();}}"
                + "  if(audioCtx.state==='suspended')await audioCtx.resume();"
                + "  audioOn=true;nextPlayTime=0;updateAudioUi();"
                + "  const ctrl=new AbortController();audioAbort=ctrl;"
                + "  const resp=await fetch('/audio?t='+T,{signal:ctrl.signal,cache:'no-store'});"
                + "  if(!resp.ok||!resp.body){throw new Error('HTTP '+resp.status);}"
                + "  const reader=resp.body.getReader();"
                + "  let carry=new Uint8Array(0);"
                + "  while(audioOn&&audioAbort===ctrl){"
                + "   const {done,value}=await reader.read();"
                + "   if(done)break;"
                + "   if(!value||value.length===0)continue;"
                + "   let buf=value;"
                + "   if(carry.length>0){const m=new Uint8Array(carry.length+value.length);m.set(carry,0);m.set(value,carry.length);buf=m;}"
                + "   const usable=buf.length-(buf.length%4);"
                + "   carry=buf.slice(usable);"
                + "   if(usable<4)continue;"
                + "   const frames=usable>>2;"
                + "   const dv=new DataView(buf.buffer,buf.byteOffset,usable);"
                + "   const ab=audioCtx.createBuffer(2,frames,48000);"
                + "   const L=ab.getChannelData(0),R=ab.getChannelData(1);"
                + "   for(let i=0;i<frames;i++){const o=i<<2;L[i]=dv.getInt16(o,true)/32768;R[i]=dv.getInt16(o+2,true)/32768;}"
                + "   const now=audioCtx.currentTime;"
                + "   if(nextPlayTime<now+0.02||nextPlayTime>now+0.30)nextPlayTime=now+0.07;"
                + "   const src=audioCtx.createBufferSource();src.buffer=ab;src.connect(audioCtx.destination);src.start(nextPlayTime);"
                + "   nextPlayTime+=ab.duration;"
                + "  }"
                + " }catch(e){"
                + "  if(e&&e.name==='AbortError')return;"
                + " }finally{"
                + "  if(audioAbort&&audioAbort.signal.aborted){audioOn=false;updateAudioUi();return;}"
                + "  audioOn=false;audioAbort=null;updateAudioUi();"
                + " }"
                + "}"
                + "function stopAudio(){audioOn=false;if(audioAbort){try{audioAbort.abort();}catch(e){}audioAbort=null;}updateAudioUi();}"
                + "abtn.addEventListener('click',e=>{e.stopPropagation();if(audioOn)stopAudio();else startAudio();});"
                + "ahint.addEventListener('click',e=>{e.stopPropagation();startAudio();});"
                + "window.addEventListener('pointerdown',()=>{if(audioAvailable&&!audioOn&&!userTriedAudio)startAudio();},{passive:true});"
                + "async function poll(){"
                + " try{const r=await fetch('/status?t='+T);if(r.ok){const j=await r.json();gw=j.w||gw;gh=j.h||gh;hd=!!j.hd;audioAvailable=!!j.audio;qbtn.textContent=hd?'Fast':'HD';st.textContent=gw+'x'+gh+' · '+j.fps+' FPS';dot.style.background='#22c55e';updateAudioUi();}}"
                + " catch(e){st.textContent='Reconnecting...';dot.style.background='#f59e0b';}"
                + "}setInterval(poll,2000);poll();"
                + "function send(line){fetch('/input?t='+T,{method:'POST',body:line,keepalive:true}).catch(()=>{});}"
                + "function coords(e){"
                + " const r=img.getBoundingClientRect();const nw=img.naturalWidth||gw,nh=img.naturalHeight||gh;"
                + " const sc=Math.min(r.width/nw,r.height/nh);const dw=nw*sc,dh=nh*sc;"
                + " const ox=r.left+(r.width-dw)/2,oy=r.top+(r.height-dh)/2;"
                + " const nx=Math.max(0,Math.min(1,(e.clientX-ox)/dw));const ny=Math.max(0,Math.min(1,(e.clientY-oy)/dh));"
                + " return [Math.round(nx*(gw-1)),Math.round(ny*(gh-1))];"
                + "}"
                + "function bmask(e){let m=0;if(e.buttons&1)m|=1;if(e.buttons&2)m|=2;if(e.buttons&4)m|=4;return m;}"
                + "img.addEventListener('mousemove',e=>{showBar();const c=coords(e);pendingMove='m '+c[0]+' '+c[1]+' '+bmask(e);if(!moveTimer){moveTimer=setTimeout(()=>{if(pendingMove){send(pendingMove);pendingMove=null;}moveTimer=null;},22);}});"
                + "img.addEventListener('mousedown',e=>{e.preventDefault();showBar();const c=coords(e);btnMask=bmask(e);send('m '+c[0]+' '+c[1]+' '+btnMask);});"
                + "img.addEventListener('mouseup',e=>{e.preventDefault();const c=coords(e);btnMask=bmask(e);send('m '+c[0]+' '+c[1]+' '+btnMask);});"
                + "img.addEventListener('contextmenu',e=>e.preventDefault());"
                + "img.addEventListener('wheel',e=>{e.preventDefault();const d=e.deltaY<0?120:-120;send('w '+d);},{passive:false});"
                + "window.addEventListener('keydown',e=>{if(e.target.tagName==='BUTTON')return;if(audioAvailable&&!audioOn&&!userTriedAudio){startAudio();}if(e.key==='F11'){return;}e.preventDefault();if(e.key&&e.key.length===1&&!e.ctrlKey&&!e.altKey&&!e.metaKey){send('t '+e.key);}else if(e.keyCode){send('k '+e.keyCode+' 1');}});"
                + "window.addEventListener('keyup',e=>{if(e.target.tagName==='BUTTON')return;if(e.key&&e.key.length===1&&!e.ctrlKey&&!e.altKey&&!e.metaKey)return;if(e.keyCode){send('k '+e.keyCode+' 0');}});"
                + "qbtn.addEventListener('click',()=>{fetch('/quality?t='+T+'&m='+(hd?'fast':'hd'),{method:'POST'}).then(poll);});"
                + "fsbtn.addEventListener('click',()=>{const el=document.documentElement;if(!document.fullscreenElement){(el.requestFullscreen||el.webkitRequestFullscreen||function(){}).call(el);}else{(document.exitFullscreen||document.webkitExitFullscreen||function(){}).call(document);}});"
                + "img.addEventListener('error',()=>{st.textContent='Retrying...';dot.style.background='#ef4444';setTimeout(()=>{img.src='/stream?t='+T+'&_='+Date.now();},1200);});"
                + "})();</script></body></html>";
    }
}
