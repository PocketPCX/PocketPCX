package com.pocketpcx.desktop.setup;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.PowerManager;

import com.pocketpcx.desktop.engine.NativeCore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Intelligent multi-threaded HTTP Range downloader engineered for multi-GB OS images (Windows ESD / ISO).
 *
 * Key guarantees:
 * 1. Probes server for real {@code Accept-Ranges: bytes} AND verifies HTTP {@code 206 Partial Content}
 *    with a valid {@code Content-Range} header before spawning 4–8 parallel Range connections.
 * 2. Automatically falls back to single-stream download when Range is unsupported or size is unknown.
 * 3. Persists per-segment progress atomically in {@code <file>.part.meta} for exact crash-safe resume
 *    (and stays backward-compatible with legacy single-stream {@code .part} files).
 * 4. Retries transient network/HTTP errors with exponential backoff + jitter and honors {@code Retry-After}.
 * 5. Uses positional {@link FileChannel#write(ByteBuffer, long)} with 256 KiB buffers and HTTP keep-alive reuse.
 * 6. Never marks an incomplete, size-mismatched, or SHA-256-mismatched file as completed.
 * 7. Reports real measured speed (B/s), ETA, active connection count, and mode — never faked or inflated.
 */
public final class ResumableDownloader {
    public static final int MIN_PARALLEL_BYTES = 4 * 1024 * 1024;   // 4 MiB
    public static final int DEFAULT_MAX_CONNECTIONS = 8;
    public static final int IO_BUFFER_BYTES = 256 * 1024;           // 256 KiB per worker
    public static final int MAX_RETRIES = 6;
    public static final int CONNECT_TIMEOUT_MS = 20_000;
    public static final int READ_TIMEOUT_MS = 35_000;
    private static final int META_VERSION = 2;
    private static final long MIN_FREE_MARGIN_BYTES = 64L * 1024L * 1024L;
    private static final Pattern CONTENT_RANGE_PATTERN =
            Pattern.compile("^bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)$", Pattern.CASE_INSENSITIVE);

    static {
        // Allow up to 10 pooled HTTP/1.1 keep-alive connections across parallel workers & retries.
        System.setProperty("http.keepAlive", "true");
        System.setProperty("http.maxConnections", "10");
    }

    public interface Listener {
        void onState(String phase); // "CONNECTING", "DOWNLOADING", "VERIFYING", "PAUSED", "DONE", "ERROR"
        void onProgress(long doneBytes, long totalBytes, long speedBytesPerSec, long etaSec);
        void onComplete(File file, String sha256);
        void onError(String message);

        default void onDetail(int activeConnections, int plannedConnections, String mode, int retryCount) { }
        default void onRangeCheck(boolean rangeSupported, String detail) { }
    }

    public static final class ContentRangeInfo {
        public final long start;
        public final long end;
        public final long total; // -1 if '*'

        public ContentRangeInfo(long start, long end, long total) {
            this.start = start;
            this.end = end;
            this.total = total;
        }
    }

    public static final class Segment {
        public final int id;
        public final long start;
        public final long end;
        public final AtomicLong downloaded;

        public Segment(int id, long start, long end, long downloaded) {
            this.id = id;
            this.start = start;
            this.end = end;
            long len = Math.max(0L, end - start + 1L);
            this.downloaded = new AtomicLong(Math.max(0L, Math.min(downloaded, len)));
        }

        public long length() { return Math.max(0L, end - start + 1L); }
        public boolean isComplete() { return downloaded.get() >= length(); }
        public long nextPosition() { return start + downloaded.get(); }
    }

    public static final class ProbeResult {
        public final boolean rangeSupported;
        public final long totalBytes; // -1 if unknown
        public final String etag;
        public final String lastModified;
        public final String finalUrl;
        public final String detail;

        public ProbeResult(boolean rangeSupported, long totalBytes, String etag,
                           String lastModified, String finalUrl, String detail) {
            this.rangeSupported = rangeSupported;
            this.totalBytes = totalBytes;
            this.etag = etag == null ? "" : etag;
            this.lastModified = lastModified == null ? "" : lastModified;
            this.finalUrl = finalUrl;
            this.detail = detail;
        }
    }

    private volatile boolean cancelled;
    private volatile boolean paused;
    private volatile int requestedMaxConnections = DEFAULT_MAX_CONNECTIONS;
    private Thread worker;

    public boolean isRunning() { return worker != null && worker.isAlive(); }
    public void pause() { paused = true; }
    public void cancel() { cancelled = true; paused = false; }

    public void setMaxConnections(int maxConnections) {
        this.requestedMaxConnections = Math.max(1, Math.min(DEFAULT_MAX_CONNECTIONS, maxConnections));
    }

    public static boolean isMetered(Context ctx) {
        ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        Network net = cm.getActiveNetwork();
        if (net == null) return false;
        NetworkCapabilities caps = cm.getNetworkCapabilities(net);
        return caps != null && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
    }

    public static File partFile(File dest) {
        return new File(dest.getParentFile(), dest.getName() + ".part");
    }

    public static File metaFile(File dest) {
        return new File(dest.getParentFile(), dest.getName() + ".part.meta");
    }

    /** Returns actual persisted bytes downloaded so far (reading .part.meta segments when present). */
    public static long partialSize(File dest) {
        if (dest.exists() && dest.length() > 0 && !partFile(dest).exists()) return dest.length();
        File meta = metaFile(dest);
        if (meta.exists()) {
            try {
                JSONObject o = new JSONObject(readUtf8(meta));
                JSONArray arr = o.optJSONArray("segments");
                if (arr != null && arr.length() > 0) {
                    long sum = 0;
                    for (int i = 0; i < arr.length(); i++) {
                        sum += Math.max(0L, arr.getJSONObject(i).optLong("done", 0L));
                    }
                    return sum;
                }
            } catch (Throwable ignored) { }
        }
        File part = partFile(dest);
        return part.exists() ? part.length() : 0L;
    }

    // ---- Pure Helpers (tested on host JVM) ------------------------------------------------

    public static ContentRangeInfo parseContentRange(String header) {
        if (header == null) return null;
        Matcher m = CONTENT_RANGE_PATTERN.matcher(header.trim());
        if (!m.matches()) return null;
        try {
            long start = Long.parseLong(m.group(1));
            long end = Long.parseLong(m.group(2));
            String totalStr = m.group(3);
            long total = "*".equals(totalStr) ? -1L : Long.parseLong(totalStr);
            if (start < 0 || end < start) return null;
            if (total >= 0 && end >= total) return null;
            return new ContentRangeInfo(start, end, total);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Chooses 4–8 parallel connections based on file size and Range capability (or 1 fallback). */
    public static int chooseConnectionCount(long totalBytes, boolean rangeSupported, int maxCap) {
        int cap = Math.max(1, Math.min(DEFAULT_MAX_CONNECTIONS, maxCap));
        if (!rangeSupported || totalBytes < MIN_PARALLEL_BYTES || cap == 1) return 1;
        int desired;
        if (totalBytes >= 512L * 1024L * 1024L) {
            desired = 8;
        } else if (totalBytes >= 64L * 1024L * 1024L) {
            desired = 6;
        } else {
            desired = 4;
        }
        return Math.max(1, Math.min(cap, desired));
    }

    public static List<Segment> buildSegments(long totalBytes, int count) {
        int n = Math.max(1, count);
        List<Segment> segs = new ArrayList<>(n);
        long base = totalBytes / n;
        long rem = totalBytes % n;
        long offset = 0;
        for (int i = 0; i < n; i++) {
            long len = base + (i < rem ? 1L : 0L);
            if (len <= 0) break;
            segs.add(new Segment(i, offset, offset + len - 1L, 0L));
            offset += len;
        }
        return segs;
    }

    public static boolean allSegmentsComplete(List<Segment> segs, long totalBytes) {
        if (segs == null || segs.isEmpty()) return false;
        long sum = 0;
        for (Segment s : segs) {
            if (!s.isComplete()) return false;
            sum += s.downloaded.get();
        }
        return totalBytes <= 0 || sum == totalBytes;
    }

    public static long computeBackoffMs(int attempt, long retryAfterSec) {
        if (retryAfterSec > 0 && retryAfterSec <= 60) {
            return retryAfterSec * 1000L;
        }
        long exp = Math.min(30_000L, 1000L * (1L << Math.min(attempt, 5)));
        long jitter = ThreadLocalRandom.current().nextLong(0L, 250L);
        return exp + jitter;
    }

    public static boolean isRetryableHttpCode(int code) {
        return code == 408 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504;
    }

    private static long parseRetryAfterSec(HttpURLConnection conn) {
        String ra = conn.getHeaderField("Retry-After");
        if (ra == null) return -1L;
        try {
            return Long.parseLong(ra.trim());
        } catch (NumberFormatException e) {
            return -1L;
        }
    }

    /** Probes server with HEAD + (when needed) Range bytes=0-0 GET to verify real Range support. */
    public static ProbeResult probeServer(String urlStr) throws IOException {
        String finalUrl = urlStr;
        long totalBytes = -1L;
        String etag = "";
        String lastMod = "";
        String acceptRanges = "";

        // Step 1: HEAD probe (fast, zero payload)
        HttpURLConnection head = openConnection(urlStr, "HEAD");
        try {
            int code = head.getResponseCode();
            finalUrl = head.getURL() != null ? head.getURL().toString() : urlStr;
            if (code >= 200 && code < 300) {
                long cl = head.getContentLengthLong();
                if (cl > 0) totalBytes = cl;
                acceptRanges = safeStr(head.getHeaderField("Accept-Ranges"));
                etag = safeStr(head.getHeaderField("ETag"));
                lastMod = safeStr(head.getHeaderField("Last-Modified"));
            }
        } catch (IOException ignored) {
            // Fall through to Range GET verification.
        } finally {
            head.disconnect();
        }

        // Step 2: Explicitly verify actual 206 + Content-Range response via bytes=0-0
        if ("none".equalsIgnoreCase(acceptRanges.trim())) {
            return new ProbeResult(false, totalBytes, etag, lastMod, finalUrl,
                    "Server advertised Accept-Ranges: none — using single-stream");
        }

        HttpURLConnection rng = openConnection(finalUrl, "GET");
        rng.setRequestProperty("Range", "bytes=0-0");
        try {
            int code = rng.getResponseCode();
            finalUrl = rng.getURL() != null ? rng.getURL().toString() : finalUrl;
            if (etag.isEmpty()) etag = safeStr(rng.getHeaderField("ETag"));
            if (lastMod.isEmpty()) lastMod = safeStr(rng.getHeaderField("Last-Modified"));
            String hdrAccept = safeStr(rng.getHeaderField("Accept-Ranges"));
            if (!hdrAccept.isEmpty()) acceptRanges = hdrAccept;

            if (code == 206) {
                ContentRangeInfo cr = parseContentRange(rng.getHeaderField("Content-Range"));
                if (cr != null && cr.start == 0 && cr.end == 0) {
                    if (cr.total > 0) totalBytes = cr.total;
                    // Drain the single byte cleanly so keep-alive connection returns to pool.
                    drainQuietly(rng.getInputStream());
                    boolean ok = totalBytes > 0 && !"none".equalsIgnoreCase(acceptRanges.trim());
                    return new ProbeResult(ok, totalBytes, etag, lastMod, finalUrl,
                            ok ? "Verified HTTP 206 + Content-Range (" + totalBytes + " B)"
                                    : "206 received without total size — using single-stream");
                }
            }
            if (code == 200) {
                long cl = rng.getContentLengthLong();
                if (cl > 0) totalBytes = cl;
                return new ProbeResult(false, totalBytes, etag, lastMod, finalUrl,
                        "Server ignored Range (returned HTTP 200) — falling back to single-stream");
            }
            if (code == 416) {
                return new ProbeResult(false, totalBytes, etag, lastMod, finalUrl,
                        "HTTP 416 during probe — falling back to single-stream");
            }
            return new ProbeResult(false, totalBytes, etag, lastMod, finalUrl,
                    "Range probe returned HTTP " + code + " — falling back to single-stream");
        } finally {
            rng.disconnect();
        }
    }

    // ---- Download Entry Point -------------------------------------------------------------

    public void start(Context ctx, String urlStr, File dest, long expectedSize, String expectedSha256, Listener listener) {
        if (isRunning()) return;
        cancelled = false;
        paused = false;

        final int maxConns = requestedMaxConnections;
        worker = new Thread(() -> {
            PowerManager.WakeLock wl = null;
            try {
                PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketPCX::OsDownload");
                    wl.setReferenceCounted(false);
                    wl.acquire(4 * 60 * 60 * 1000L);
                }
                runDownload(urlStr, dest, expectedSize, expectedSha256, maxConns, listener);
            } catch (Throwable t) {
                if (!cancelled && !paused) {
                    listener.onError(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
                } else {
                    listener.onState("PAUSED");
                }
            } finally {
                if (wl != null && wl.isHeld()) wl.release();
            }
        }, "PocketPCX-OSDL");
        worker.start();
    }

    /** Direct synchronous execution (useful for host JVM integration tests without Android Context). */
    public void runDownload(String urlStr, File dest, long expectedSize, String expectedSha256,
                            int maxConns, Listener listener) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create download directory: " + parent.getAbsolutePath());
        }
        File part = partFile(dest);
        File meta = metaFile(dest);

        // If a completed file already exists, verify size & SHA-256 before claiming DONE.
        if (dest.exists() && !part.exists() && !meta.exists()) {
            if (expectedSize > 0 && dest.length() != expectedSize) {
                // Corrupt/truncated final file — never mark complete.
                listener.onError("Existing file size mismatch (" + dest.length() + " / " + expectedSize + " B).");
                return;
            }
            if (dest.length() > 0) {
                verifyAndFinish(dest, expectedSize, expectedSha256, listener, true);
                return;
            }
        }

        listener.onState("CONNECTING");
        listener.onDetail(0, 0, "Probing", 0);

        ProbeResult probe = probeWithRetry(urlStr, listener);
        if (cancelled || paused) {
            listener.onState("PAUSED");
            return;
        }
        listener.onRangeCheck(probe.rangeSupported, probe.detail);

        long totalBytes = expectedSize > 0 ? expectedSize : probe.totalBytes;
        if (expectedSize > 0 && probe.totalBytes > 0 && probe.totalBytes != expectedSize) {
            listener.onError("Server file size mismatch (expected " + expectedSize
                    + " B, server reports " + probe.totalBytes + " B).");
            return;
        }

        // Check free disk space before writing/preallocating.
        long alreadyOnDisk = part.exists() ? part.length() : 0L;
        if (totalBytes > 0 && parent != null) {
            long usable = parent.getUsableSpace();
            long needed = Math.max(0L, totalBytes - alreadyOnDisk) + MIN_FREE_MARGIN_BYTES;
            if (usable > 0 && usable < needed) {
                listener.onError("Not enough storage space. Need ~"
                        + formatShort(needed) + " free, have " + formatShort(usable) + ".");
                return;
            }
        }

        // Decide single-stream vs multi-threaded (4–8 connections)
        if (!probe.rangeSupported || totalBytes <= 0) {
            runSingleStreamFallback(probe.finalUrl, part, meta, dest, totalBytes,
                    expectedSize, expectedSha256, listener);
            return;
        }

        // Load or initialize persistent per-segment state
        List<Segment> segments = loadOrCreateSegments(meta, part, probe, totalBytes, maxConns);
        if (allSegmentsComplete(segments, totalBytes) && part.length() == totalBytes) {
            finalizeAndVerify(part, meta, dest, expectedSize, expectedSha256, listener);
            return;
        }

        int plannedConns = segments.size();
        String modeLabel = plannedConns > 1 ? "HTTP Range (" + plannedConns + "x)" : "Single-Stream";
        runParallelSegments(probe, part, meta, dest, segments, totalBytes,
                expectedSize, expectedSha256, modeLabel, listener);
    }

    private ProbeResult probeWithRetry(String urlStr, Listener listener) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt <= 3; attempt++) {
            if (cancelled || paused) throw new IOException("Paused");
            try {
                return probeServer(urlStr);
            } catch (IOException e) {
                last = e;
                if (attempt == 3) break;
                long delay = computeBackoffMs(attempt, -1L);
                listener.onDetail(0, requestedMaxConnections, "Retrying probe", attempt + 1);
                sleepInterruptibly(delay);
            }
        }
        throw last != null ? last : new IOException("Connection probe failed");
    }

    private List<Segment> loadOrCreateSegments(File meta, File part, ProbeResult probe,
                                               long totalBytes, int maxConns) throws IOException {
        // 1. Resume from existing .part.meta if validator still matches
        if (meta.exists() && part.exists()) {
            try {
                JSONObject o = new JSONObject(readUtf8(meta));
                long savedTotal = o.optLong("totalSize", -1L);
                String savedEtag = o.optString("etag", "");
                String savedLm = o.optString("lastModified", "");
                boolean sizeOk = savedTotal == totalBytes && part.length() == totalBytes;
                boolean etagOk = savedEtag.isEmpty() || probe.etag.isEmpty() || savedEtag.equals(probe.etag);
                boolean lmOk = savedLm.isEmpty() || probe.lastModified.isEmpty() || savedLm.equals(probe.lastModified);
                JSONArray arr = o.optJSONArray("segments");
                if (sizeOk && etagOk && lmOk && arr != null && arr.length() > 0) {
                    List<Segment> loaded = new ArrayList<>(arr.length());
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject so = arr.getJSONObject(i);
                        loaded.add(new Segment(
                                so.optInt("id", i),
                                so.getLong("start"),
                                so.getLong("end"),
                                so.optLong("done", 0L)));
                    }
                    return loaded;
                }
            } catch (Throwable ignored) {
                // Corrupt metadata — start fresh below.
            }
        }

        // 2. Legacy v4/v5 single-stream .part migration (no .part.meta yet)
        if (!meta.exists() && part.exists() && part.length() > 0 && part.length() < totalBytes) {
            long existing = part.length();
            List<Segment> migrated = new ArrayList<>();
            migrated.add(new Segment(0, 0L, existing - 1L, existing));
            long remaining = totalBytes - existing;
            int tailCount = chooseConnectionCount(remaining, true, maxConns);
            long base = remaining / tailCount;
            long rem = remaining % tailCount;
            long off = existing;
            for (int i = 0; i < tailCount; i++) {
                long len = base + (i < rem ? 1L : 0L);
                if (len <= 0) break;
                migrated.add(new Segment(i + 1, off, off + len - 1L, 0L));
                off += len;
            }
            saveMetaAtomic(meta, probe, totalBytes, migrated);
            return migrated;
        }

        // 3. Fresh download — create 4–8 balanced segments
        int numConns = chooseConnectionCount(totalBytes, probe.rangeSupported, maxConns);
        if (part.exists()) part.delete();
        List<Segment> fresh = buildSegments(totalBytes, numConns);
        try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
            raf.setLength(totalBytes);
        }
        saveMetaAtomic(meta, probe, totalBytes, fresh);
        return fresh;
    }

    private void runParallelSegments(ProbeResult probe, File part, File meta, File dest,
                                     List<Segment> segments, long totalBytes,
                                     long expectedSize, String expectedSha256,
                                     String modeLabel, Listener listener) throws IOException {
        List<Segment> pending = new ArrayList<>();
        long initialDone = 0;
        for (Segment s : segments) {
            initialDone += s.downloaded.get();
            if (!s.isComplete()) pending.add(s);
        }

        final AtomicLong totalDone = new AtomicLong(initialDone);
        final AtomicInteger activeConns = new AtomicInteger(0);
        final AtomicInteger totalRetries = new AtomicInteger(0);
        final AtomicBoolean abort = new AtomicBoolean(false);
        final AtomicBoolean fallbackSingle = new AtomicBoolean(false);
        final AtomicReference<String> fatalError = new AtomicReference<>(null);
        final Object metaLock = new Object();

        listener.onState("DOWNLOADING");
        listener.onDetail(0, pending.size(), modeLabel, 0);

        final RandomAccessFile raf = new RandomAccessFile(part, "rw");
        final FileChannel channel = raf.getChannel();
        final CountDownLatch latch = new CountDownLatch(pending.size());
        final ExecutorService pool = Executors.newFixedThreadPool(pending.size());

        // Real-time speed/ETA/persistence monitor thread
        final AtomicBoolean monitoring = new AtomicBoolean(true);
        final long startDone = initialDone;
        Thread monitor = new Thread(() -> {
            long lastTs = System.currentTimeMillis();
            long lastBytes = startDone;
            long lastMetaTs = lastTs;
            long emaSpeed = 0;
            while (monitoring.get() && !cancelled && !paused) {
                try {
                    Thread.sleep(400);
                } catch (InterruptedException e) {
                    break;
                }
                long now = System.currentTimeMillis();
                long done = totalDone.get();
                long dt = Math.max(1L, now - lastTs);
                long delta = Math.max(0L, done - lastBytes);
                long instSpeed = (delta * 1000L) / dt;
                emaSpeed = emaSpeed == 0 ? instSpeed : (emaSpeed * 3L + instSpeed) / 4L;
                long eta = (totalBytes > 0 && emaSpeed > 0) ? Math.max(0L, (totalBytes - done) / emaSpeed) : 0L;

                listener.onProgress(done, totalBytes, emaSpeed, eta);
                listener.onDetail(activeConns.get(), pending.size(), modeLabel, totalRetries.get());

                lastTs = now;
                lastBytes = done;
                if (now - lastMetaTs >= 1500) {
                    synchronized (metaLock) {
                        saveMetaAtomic(meta, probe, totalBytes, segments);
                    }
                    lastMetaTs = now;
                }
            }
        }, "PocketPCX-DLMon");
        monitor.setDaemon(true);
        monitor.start();

        try {
            for (final Segment seg : pending) {
                pool.execute(() -> {
                    try {
                        downloadSegment(probe.finalUrl, seg, totalBytes, channel,
                                totalDone, activeConns, totalRetries, abort, fallbackSingle, fatalError);
                    } finally {
                        latch.countDown();
                    }
                });
            }
            latch.await();
        } catch (InterruptedException e) {
            abort.set(true);
        } finally {
            monitoring.set(false);
            pool.shutdownNow();
            try {
                monitor.join(1000);
            } catch (InterruptedException ignored) { }
            try {
                channel.force(true);
            } catch (Throwable ignored) { }
            try {
                channel.close();
                raf.close();
            } catch (Throwable ignored) { }
            synchronized (metaLock) {
                saveMetaAtomic(meta, probe, totalBytes, segments);
            }
        }

        if (cancelled || paused) {
            listener.onProgress(totalDone.get(), totalBytes, 0, 0);
            listener.onDetail(0, pending.size(), modeLabel, totalRetries.get());
            listener.onState("PAUSED");
            return;
        }

        if (fallbackSingle.get()) {
            // Server stopped honoring Range mid-download — cleanly fall back to single-stream.
            listener.onRangeCheck(false, "Server rejected parallel Range mid-transfer — switched to single-stream");
            runSingleStreamFallback(probe.finalUrl, part, meta, dest, totalBytes,
                    expectedSize, expectedSha256, listener);
            return;
        }

        String err = fatalError.get();
        if (err != null) {
            listener.onError(err);
            return;
        }

        if (!allSegmentsComplete(segments, totalBytes) || part.length() != totalBytes) {
            listener.onError("Download incomplete (" + totalDone.get() + " / " + totalBytes
                    + " B). Progress saved — tap Resume to continue.");
            return;
        }

        listener.onProgress(totalBytes, totalBytes, 0, 0);
        listener.onDetail(0, pending.size(), modeLabel, totalRetries.get());
        finalizeAndVerify(part, meta, dest, expectedSize, expectedSha256, listener);
    }

    private void downloadSegment(String urlStr, Segment seg, long totalBytes, FileChannel channel,
                                 AtomicLong totalDone, AtomicInteger activeConns, AtomicInteger totalRetries,
                                 AtomicBoolean abort, AtomicBoolean fallbackSingle,
                                 AtomicReference<String> fatalError) {
        byte[] buf = new byte[IO_BUFFER_BYTES];
        ByteBuffer writeBuf = ByteBuffer.wrap(buf);
        int attempt = 0;

        while (!seg.isComplete() && !cancelled && !paused && !abort.get()) {
            long startPos = seg.nextPosition();
            if (startPos > seg.end) break;

            HttpURLConnection conn = null;
            boolean countedActive = false;
            long retryAfter = -1L;
            try {
                conn = openConnection(urlStr, "GET");
                conn.setRequestProperty("Range", "bytes=" + startPos + "-" + seg.end);
                int code = conn.getResponseCode();
                retryAfter = parseRetryAfterSec(conn);

                if (code == 200) {
                    // Server ignored Range header on a segment request!
                    if (seg.id == 0 && startPos == 0) {
                        fallbackSingle.set(true);
                        abort.set(true);
                        return;
                    }
                    fallbackSingle.set(true);
                    abort.set(true);
                    return;
                }
                if (isRetryableHttpCode(code)) {
                    throw new RetryableException("HTTP " + code, retryAfter);
                }
                if (code != 206) {
                    fatalError.compareAndSet(null, "Server returned HTTP " + code + " for segment " + seg.id);
                    abort.set(true);
                    return;
                }

                ContentRangeInfo cr = parseContentRange(conn.getHeaderField("Content-Range"));
                if (cr == null || cr.start != startPos || cr.end < startPos
                        || (cr.total > 0 && cr.total != totalBytes)) {
                    fatalError.compareAndSet(null,
                            "Invalid Content-Range header for segment " + seg.id + ": "
                                    + conn.getHeaderField("Content-Range"));
                    abort.set(true);
                    return;
                }

                activeConns.incrementAndGet();
                countedActive = true;
                attempt = 0; // Reset retry counter on healthy 206 stream

                try (InputStream in = conn.getInputStream()) {
                    long pos = startPos;
                    while (pos <= seg.end && !cancelled && !paused && !abort.get()) {
                        long remaining = seg.end - pos + 1L;
                        int want = (int) Math.min(buf.length, remaining);
                        int n = in.read(buf, 0, want);
                        if (n < 0) break;
                        if (n == 0) continue;

                        writeBuf.clear();
                        writeBuf.limit(n);
                        long writePos = pos;
                        while (writeBuf.hasRemaining()) {
                            int w = channel.write(writeBuf, writePos);
                            writePos += w;
                        }
                        pos += n;
                        seg.downloaded.addAndGet(n);
                        totalDone.addAndGet(n);
                    }
                }

                if (!seg.isComplete() && !cancelled && !paused && !abort.get()) {
                    throw new RetryableException("Segment " + seg.id + " ended early", -1L);
                }
            } catch (RetryableException re) {
                attempt++;
                totalRetries.incrementAndGet();
                if (attempt > MAX_RETRIES) {
                    fatalError.compareAndSet(null, re.getMessage() + " after " + MAX_RETRIES + " retries.");
                    abort.set(true);
                    return;
                }
                sleepInterruptibly(computeBackoffMs(attempt - 1, re.retryAfterSec));
            } catch (IOException ioe) {
                if (cancelled || paused || abort.get()) return;
                attempt++;
                totalRetries.incrementAndGet();
                if (attempt > MAX_RETRIES) {
                    fatalError.compareAndSet(null, "Network error on segment " + seg.id + ": " + ioe.getMessage());
                    abort.set(true);
                    return;
                }
                sleepInterruptibly(computeBackoffMs(attempt - 1, retryAfter));
            } finally {
                if (countedActive) activeConns.decrementAndGet();
                if (conn != null) conn.disconnect();
            }
        }
    }

    private void runSingleStreamFallback(String urlStr, File part, File meta, File dest,
                                         long knownTotal, long expectedSize, String expectedSha256,
                                         Listener listener) throws IOException {
        // Clear multi-segment metadata if falling back cleanly
        if (meta.exists()) meta.delete();
        if (part.exists()) part.delete();

        listener.onState("DOWNLOADING");
        listener.onDetail(1, 1, "Single-Stream", 0);

        int retries = 0;
        long done = 0;
        long total = knownTotal;
        long lastTs = System.currentTimeMillis();
        long lastBytes = 0;
        long emaSpeed = 0;

        byte[] buf = new byte[IO_BUFFER_BYTES];
        ByteBuffer writeBuf = ByteBuffer.wrap(buf);

        while (!cancelled && !paused) {
            HttpURLConnection conn = null;
            try {
                conn = openConnection(urlStr, "GET");
                if (done > 0) {
                    conn.setRequestProperty("Range", "bytes=" + done + "-");
                }
                int code = conn.getResponseCode();
                if (isRetryableHttpCode(code)) {
                    throw new RetryableException("HTTP " + code, parseRetryAfterSec(conn));
                }
                if (code == 416 && total > 0 && done >= total) {
                    break;
                }
                if (code != 200 && code != 206) {
                    listener.onError("Server returned HTTP " + code);
                    return;
                }
                boolean append = (code == 206 && done > 0);
                if (!append) done = 0;
                long cl = conn.getContentLengthLong();
                if (total <= 0 && cl > 0) total = done + cl;

                try (InputStream in = conn.getInputStream();
                     RandomAccessFile raf = new RandomAccessFile(part, "rw");
                     FileChannel ch = raf.getChannel()) {
                    while (!cancelled && !paused) {
                        int n = in.read(buf);
                        if (n < 0) break;
                        if (n == 0) continue;
                        writeBuf.clear();
                        writeBuf.limit(n);
                        long wp = done;
                        while (writeBuf.hasRemaining()) wp += ch.write(writeBuf, wp);
                        done += n;

                        long now = System.currentTimeMillis();
                        long dt = now - lastTs;
                        if (dt >= 400) {
                            long inst = ((done - lastBytes) * 1000L) / Math.max(1L, dt);
                            emaSpeed = emaSpeed == 0 ? inst : (emaSpeed * 3L + inst) / 4L;
                            long eta = (total > 0 && emaSpeed > 0) ? (total - done) / emaSpeed : 0;
                            listener.onProgress(done, total, emaSpeed, eta);
                            listener.onDetail(1, 1, "Single-Stream", retries);
                            lastTs = now;
                            lastBytes = done;
                        }
                    }
                    ch.force(true);
                }

                if (cancelled || paused) {
                    listener.onDetail(0, 1, "Single-Stream", retries);
                    listener.onState("PAUSED");
                    return;
                }
                if (total > 0 && done < total) {
                    throw new RetryableException("Stream ended early (" + done + " / " + total + " B)", -1L);
                }
                break;
            } catch (IOException e) {
                if (cancelled || paused) {
                    listener.onState("PAUSED");
                    return;
                }
                retries++;
                if (retries > MAX_RETRIES) {
                    listener.onError("Download failed after " + MAX_RETRIES + " retries: " + e.getMessage());
                    return;
                }
                long ra = (e instanceof RetryableException) ? ((RetryableException) e).retryAfterSec : -1L;
                listener.onDetail(0, 1, "Single-Stream (retry)", retries);
                sleepInterruptibly(computeBackoffMs(retries - 1, ra));
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        if (cancelled || paused) {
            listener.onState("PAUSED");
            return;
        }
        if (done <= 0 || (expectedSize > 0 && done != expectedSize)) {
            listener.onError("Incomplete download (" + done + " / " + expectedSize + " B).");
            return;
        }
        listener.onProgress(done, total > 0 ? total : done, 0, 0);
        listener.onDetail(0, 1, "Single-Stream", retries);
        finalizeAndVerify(part, meta, dest, expectedSize, expectedSha256, listener);
    }

    private void finalizeAndVerify(File part, File meta, File dest, long expectedSize,
                                   String expectedSha256, Listener listener) {
        if (expectedSize > 0 && part.length() != expectedSize) {
            listener.onError("File size verification failed (" + part.length() + " / " + expectedSize + " B).");
            return;
        }
        if (part.length() <= 0) {
            listener.onError("Downloaded file is empty — refusing to mark complete.");
            return;
        }
        // Verify SHA-256 BEFORE renaming .part -> dest so a corrupt image never appears at the final path.
        listener.onState("VERIFYING");
        String actual;
        try {
            actual = computeSha256(part);
        } catch (Throwable t) {
            listener.onError("SHA-256 read error: " + t.getMessage());
            return;
        }
        if (expectedSha256 != null && !expectedSha256.isEmpty() && !expectedSha256.equalsIgnoreCase(actual)) {
            File bad = new File(dest.getParentFile(), dest.getName() + ".corrupt");
            if (bad.exists()) bad.delete();
            part.renameTo(bad);
            if (meta.exists()) meta.delete();
            listener.onError("SHA-256 mismatch! Incomplete/corrupt file quarantined as " + bad.getName()
                    + "\nExpected: " + expectedSha256 + "\nActual: " + actual);
            return;
        }
        if (dest.exists()) dest.delete();
        if (!part.renameTo(dest)) {
            listener.onError("Failed to finalize downloaded file rename.");
            return;
        }
        if (meta.exists()) meta.delete();
        listener.onState("DONE");
        listener.onComplete(dest, actual);
    }

    private void verifyAndFinish(File file, long expectedSize, String expectedSha256,
                                 Listener listener, boolean preExisting) {
        if (expectedSize > 0 && file.length() != expectedSize) {
            listener.onError("Size verification failed (" + file.length() + " / " + expectedSize + " B).");
            return;
        }
        listener.onState("VERIFYING");
        String actual;
        try {
            actual = computeSha256(file);
        } catch (Throwable t) {
            listener.onError("SHA-256 read error: " + t.getMessage());
            return;
        }
        if (expectedSha256 != null && !expectedSha256.isEmpty()) {
            if (!expectedSha256.equalsIgnoreCase(actual)) {
                // Never keep a corrupt file marked as completed; move aside so user can re-download cleanly.
                File bad = new File(file.getParentFile(), file.getName() + ".corrupt");
                if (bad.exists()) bad.delete();
                file.renameTo(bad);
                listener.onError("SHA-256 mismatch! File quarantined as " + bad.getName()
                        + "\nExpected: " + expectedSha256 + "\nActual: " + actual);
                return;
            }
        }
        listener.onState("DONE");
        listener.onComplete(file, actual);
    }

    /** Uses native C++20 FIPS 180-4 SHA-256 on Android; falls back to Java MessageDigest on host JVM. */
    private static String computeSha256(File file) throws Exception {
        try {
            String s = NativeCore.sha256File(file.getAbsolutePath());
            if (s != null && s.length() == 64 && !s.startsWith("ERROR")) return s;
        } catch (UnsatisfiedLinkError ignored) { }
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buf = new byte[IO_BUFFER_BYTES];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        byte[] d = md.digest();
        StringBuilder sb = new StringBuilder(64);
        for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    // ---- Metadata & HTTP Helpers ----------------------------------------------------------

    private static void saveMetaAtomic(File meta, ProbeResult probe, long totalBytes, List<Segment> segs) {
        try {
            JSONObject root = new JSONObject();
            root.put("version", META_VERSION);
            root.put("url", probe.finalUrl);
            root.put("totalSize", totalBytes);
            root.put("etag", probe.etag);
            root.put("lastModified", probe.lastModified);
            root.put("numSegments", segs.size());
            JSONArray arr = new JSONArray();
            for (Segment s : segs) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("start", s.start);
                o.put("end", s.end);
                o.put("done", s.downloaded.get());
                arr.put(o);
            }
            root.put("segments", arr);
            File tmp = new File(meta.getParentFile(), meta.getName() + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
                fos.getFD().sync();
            }
            if (!tmp.renameTo(meta)) {
                meta.delete();
                tmp.renameTo(meta);
            }
        } catch (Throwable ignored) { }
    }

    private static HttpURLConnection openConnection(String urlStr, String method) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setInstanceFollowRedirects(true);
        conn.setUseCaches(false);
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "PocketPCX/5.0 (Android; MultiRange)");
        conn.setRequestProperty("Connection", "keep-alive");
        conn.setRequestProperty("Accept-Encoding", "identity"); // keep raw byte offsets accurate!
        return conn;
    }

    private static void drainQuietly(InputStream in) {
        if (in == null) return;
        try {
            byte[] buf = new byte[64];
            while (in.read(buf) > 0) { }
            in.close();
        } catch (IOException ignored) { }
    }

    private static String readUtf8(File f) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        }
        return bos.toString(StandardCharsets.UTF_8.name());
    }

    private static String safeStr(String s) {
        return s == null ? "" : s;
    }

    private static void sleepInterruptibly(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            try {
                Thread.sleep(Math.min(100L, end - System.currentTimeMillis()));
            } catch (InterruptedException ignored) {
                return;
            }
        }
    }

    private static String formatShort(long b) {
        double gb = b / (1024.0 * 1024.0 * 1024.0);
        if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb);
        return String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0));
    }

    private static final class RetryableException extends IOException {
        final long retryAfterSec;
        RetryableException(String msg, long retryAfterSec) {
            super(msg);
            this.retryAfterSec = retryAfterSec;
        }
    }
}
