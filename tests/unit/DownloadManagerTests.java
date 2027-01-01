import com.pocketpcx.desktop.setup.ResumableDownloader;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * End-to-end host JVM integration test suite exercising the ACTUAL ResumableDownloader.java
 * against a live embedded HTTP/1.1 server AND the real Microsoft Windows 11 CDN endpoint.
 */
public final class DownloadManagerTests {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("  [PASS] " + name);
        } else {
            failed++;
            System.out.println("  [FAIL] " + name);
        }
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(64);
        for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    private static void rmTree(File f) {
        if (!f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) rmTree(k);
        f.delete();
    }

    private static final class RecordingListener implements ResumableDownloader.Listener {
        final AtomicReference<String> lastPhase = new AtomicReference<>("");
        final AtomicReference<String> completedSha = new AtomicReference<>(null);
        final AtomicReference<File> completedFile = new AtomicReference<>(null);
        final AtomicReference<String> errorMsg = new AtomicReference<>(null);
        final AtomicReference<Boolean> rangeSupported = new AtomicReference<>(null);
        final AtomicInteger maxActive = new AtomicInteger(0);
        final AtomicInteger maxPlanned = new AtomicInteger(0);
        final AtomicInteger maxRetries = new AtomicInteger(0);

        @Override public void onState(String phase) { lastPhase.set(phase); }
        @Override public void onProgress(long done, long total, long speed, long eta) { }
        @Override public void onComplete(File file, String sha) {
            completedFile.set(file);
            completedSha.set(sha);
        }
        @Override public void onError(String message) { errorMsg.set(message); }
        @Override public void onDetail(int active, int planned, String mode, int retries) {
            maxActive.accumulateAndGet(active, Math::max);
            maxPlanned.accumulateAndGet(planned, Math::max);
            maxRetries.accumulateAndGet(retries, Math::max);
        }
        @Override public void onRangeCheck(boolean ok, String detail) { rangeSupported.set(ok); }
    }

    private static void handleRange(HttpExchange ex, byte[] payload, boolean allowRange,
                                    int slowBytesPerChunk, int slowSleepMs, AtomicInteger rangeHits) throws IOException {
        String method = ex.getRequestMethod();
        String range = ex.getRequestHeaders().getFirst("Range");
        ex.getResponseHeaders().set("ETag", "\"test-etag-v1\"");
        ex.getResponseHeaders().set("Accept-Ranges", allowRange ? "bytes" : "none");

        if ("HEAD".equalsIgnoreCase(method)) {
            ex.sendResponseHeaders(200, -1);
            ex.close();
            return;
        }

        if (allowRange && range != null && range.startsWith("bytes=")) {
            if (rangeHits != null) rangeHits.incrementAndGet();
            String spec = range.substring("bytes=".length()).trim();
            int dash = spec.indexOf('-');
            int start = Integer.parseInt(spec.substring(0, dash));
            int end = dash + 1 < spec.length() && !spec.substring(dash + 1).isEmpty()
                    ? Integer.parseInt(spec.substring(dash + 1))
                    : payload.length - 1;
            end = Math.min(end, payload.length - 1);
            if (start >= payload.length || end < start) {
                ex.getResponseHeaders().set("Content-Range", "bytes */" + payload.length);
                ex.sendResponseHeaders(416, -1);
                ex.close();
                return;
            }
            int len = end - start + 1;
            ex.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + end + "/" + payload.length);
            ex.sendResponseHeaders(206, len);
            try (OutputStream os = ex.getResponseBody()) {
                if (slowBytesPerChunk > 0) {
                    int off = start;
                    while (off <= end) {
                        int n = Math.min(slowBytesPerChunk, end - off + 1);
                        os.write(payload, off, n);
                        os.flush();
                        off += n;
                        try { Thread.sleep(slowSleepMs); } catch (InterruptedException ignored) { break; }
                    }
                } else {
                    os.write(payload, start, len);
                }
            } catch (IOException ignored) { }
            ex.close();
            return;
        }

        ex.sendResponseHeaders(200, payload.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(payload);
        } catch (IOException ignored) { }
        ex.close();
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== PocketPCX v5.0 Download Manager Integration Tests ===");

        // 1. Pure helper unit tests
        ResumableDownloader.ContentRangeInfo cr1 = ResumableDownloader.parseContentRange("bytes 0-1023/6439436127");
        check("parseContentRange valid 64-bit", cr1 != null && cr1.start == 0 && cr1.end == 1023 && cr1.total == 6439436127L);
        ResumableDownloader.ContentRangeInfo cr2 = ResumableDownloader.parseContentRange("bytes 10-19/*");
        check("parseContentRange wildcard total", cr2 != null && cr2.start == 10 && cr2.end == 19 && cr2.total == -1L);
        check("parseContentRange rejects end >= total", ResumableDownloader.parseContentRange("bytes 0-100/100") == null);
        check("parseContentRange rejects end < start", ResumableDownloader.parseContentRange("bytes 50-10/100") == null);
        check("parseContentRange rejects garbage", ResumableDownloader.parseContentRange("items 0-5/10") == null);

        check("chooseConnectionCount <4MiB -> 1", ResumableDownloader.chooseConnectionCount(2 * 1024 * 1024, true, 8) == 1);
        check("chooseConnectionCount 5MiB -> 4", ResumableDownloader.chooseConnectionCount(5 * 1024 * 1024, true, 8) == 4);
        check("chooseConnectionCount 100MiB -> 6", ResumableDownloader.chooseConnectionCount(100L * 1024 * 1024, true, 8) == 6);
        check("chooseConnectionCount 6GiB -> 8", ResumableDownloader.chooseConnectionCount(6L * 1024 * 1024 * 1024, true, 8) == 8);
        check("chooseConnectionCount no Range -> 1", ResumableDownloader.chooseConnectionCount(6L * 1024 * 1024 * 1024, false, 8) == 1);

        List<ResumableDownloader.Segment> segs = ResumableDownloader.buildSegments(5 * 1024 * 1024 + 3, 4);
        long segSum = 0;
        for (ResumableDownloader.Segment s : segs) segSum += s.length();
        check("buildSegments covers exact odd byte count", segs.size() == 4 && segSum == 5 * 1024 * 1024 + 3);
        check("computeBackoffMs Retry-After honored", ResumableDownloader.computeBackoffMs(0, 3) == 3000L);
        long b0 = ResumableDownloader.computeBackoffMs(0, -1);
        long b2 = ResumableDownloader.computeBackoffMs(2, -1);
        check("computeBackoffMs exponential growth", b0 >= 1000 && b0 < 1300 && b2 >= 4000 && b2 < 4300);
        check("isRetryableHttpCode 503/429/502 true, 404/403 false",
                ResumableDownloader.isRetryableHttpCode(503) && ResumableDownloader.isRetryableHttpCode(429)
                        && !ResumableDownloader.isRetryableHttpCode(404) && !ResumableDownloader.isRetryableHttpCode(403));

        // Build deterministic 5 MiB test payload
        final int PAYLOAD_LEN = 5 * 1024 * 1024 + 137;
        final byte[] payload = new byte[PAYLOAD_LEN];
        new Random(42L).nextBytes(payload);
        final String expectedSha = sha256(payload);

        File tmp = new File("/tmp/ppcx_dl_int_tests");
        rmTree(tmp);
        tmp.mkdirs();

        // Embedded real multi-threaded HTTP/1.1 server
        AtomicInteger rangeHits = new AtomicInteger(0);
        AtomicInteger failCount = new AtomicInteger(0);
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        java.util.concurrent.ExecutorService srvExec = Executors.newFixedThreadPool(12);
        srv.setExecutor(srvExec);
        int port = srv.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;

        srv.createContext("/parallel", ex -> handleRange(ex, payload, true, 0, 0, rangeHits));
        srv.createContext("/norange", ex -> handleRange(ex, payload, false, 0, 0, null));
        srv.createContext("/slow", ex -> handleRange(ex, payload, true, 32 * 1024, 45, null));
        srv.createContext("/retry", ex -> {
            String r = ex.getRequestHeaders().getFirst("Range");
            if (!"HEAD".equalsIgnoreCase(ex.getRequestMethod()) && r != null && !r.equals("bytes=0-0")) {
                if (failCount.incrementAndGet() <= 2) {
                    ex.getResponseHeaders().set("Retry-After", "1");
                    ex.sendResponseHeaders(503, -1);
                    ex.close();
                    return;
                }
            }
            handleRange(ex, payload, true, 0, 0, null);
        });
        srv.start();

        try {
            // 2. Real 4-connection parallel HTTP Range download
            File fPar = new File(tmp, "win_par.esd");
            RecordingListener lPar = new RecordingListener();
            rangeHits.set(0);
            new ResumableDownloader().runDownload(base + "/parallel", fPar, PAYLOAD_LEN, expectedSha, 8, lPar);
            boolean parOk = "DONE".equals(lPar.lastPhase.get())
                    && expectedSha.equals(lPar.completedSha.get())
                    && lPar.maxPlanned.get() == 4
                    && Boolean.TRUE.equals(lPar.rangeSupported.get())
                    && rangeHits.get() >= 5
                    && fPar.length() == PAYLOAD_LEN
                    && !ResumableDownloader.partFile(fPar).exists()
                    && !ResumableDownloader.metaFile(fPar).exists();
            if (!parOk) System.out.println("  [diag par] phase=" + lPar.lastPhase.get() + " shaOk=" + expectedSha.equals(lPar.completedSha.get()) + " planned=" + lPar.maxPlanned.get() + " rng=" + lPar.rangeSupported.get() + " hits=" + rangeHits.get() + " len=" + fPar.length() + " err=" + lPar.errorMsg.get());
            check("Parallel Range download succeeded (4x)", parOk);

            // 3. Single-stream fallback when Accept-Ranges: none
            File fNo = new File(tmp, "win_norange.esd");
            RecordingListener lNo = new RecordingListener();
            new ResumableDownloader().runDownload(base + "/norange", fNo, PAYLOAD_LEN, expectedSha, 8, lNo);
            boolean noOk = "DONE".equals(lNo.lastPhase.get())
                    && expectedSha.equals(lNo.completedSha.get())
                    && Boolean.FALSE.equals(lNo.rangeSupported.get())
                    && lNo.maxPlanned.get() == 1
                    && fNo.length() == PAYLOAD_LEN;
            if (!noOk) System.out.println("  [diag no] phase=" + lNo.lastPhase.get() + " shaOk=" + expectedSha.equals(lNo.completedSha.get()) + " rng=" + lNo.rangeSupported.get() + " planned=" + lNo.maxPlanned.get() + " len=" + fNo.length() + " err=" + lNo.errorMsg.get());
            check("Non-Range server falls back to single-stream cleanly", noOk);

            // 4. Transient HTTP 503 retry recovery
            File fRet = new File(tmp, "win_retry.esd");
            RecordingListener lRet = new RecordingListener();
            failCount.set(0);
            new ResumableDownloader().runDownload(base + "/retry", fRet, PAYLOAD_LEN, expectedSha, 8, lRet);
            check("HTTP 503 transient errors recovered via backoff retry", "DONE".equals(lRet.lastPhase.get())
                    && expectedSha.equals(lRet.completedSha.get())
                    && failCount.get() >= 2
                    && lRet.maxRetries.get() >= 1);

            // 5. Real pause & resume with persistent .part.meta
            File fPr = new File(tmp, "win_resume.esd");
            ResumableDownloader dl1 = new ResumableDownloader();
            RecordingListener lPr1 = new RecordingListener();
            AtomicBoolean pausedFired = new AtomicBoolean(false);
            Thread t = new Thread(() -> {
                try {
                    dl1.runDownload(base + "/slow", fPr, PAYLOAD_LEN, expectedSha, 8, lPr1);
                } catch (IOException ignored) { }
                if ("PAUSED".equals(lPr1.lastPhase.get())) pausedFired.set(true);
            });
            t.start();
            Thread.sleep(280);
            dl1.pause();
            t.join(5000);
            long savedPartial = ResumableDownloader.partialSize(fPr);
            boolean pauseOk = pausedFired.get() && ResumableDownloader.metaFile(fPr).exists()
                    && savedPartial > 0 && savedPartial < PAYLOAD_LEN && !fPr.exists();
            if (!pauseOk) System.out.println("  [diag pause] pausedFired=" + pausedFired.get() + " phase=" + lPr1.lastPhase.get() + " meta=" + ResumableDownloader.metaFile(fPr).exists() + " saved=" + savedPartial + " destExists=" + fPr.exists() + " err=" + lPr1.errorMsg.get());
            check("Pause persists non-zero .part.meta progress", pauseOk);

            // Resume with a brand-new downloader instance
            RecordingListener lPr2 = new RecordingListener();
            new ResumableDownloader().runDownload(base + "/parallel", fPr, PAYLOAD_LEN, expectedSha, 8, lPr2);
            check("Resume from .part.meta completes exact SHA-256",
                    "DONE".equals(lPr2.lastPhase.get())
                            && expectedSha.equals(lPr2.completedSha.get())
                            && fPr.length() == PAYLOAD_LEN
                            && !ResumableDownloader.metaFile(fPr).exists());

            // 6. Corrupt SHA-256 rejection & quarantine (dest must NOT exist)
            File fBad = new File(tmp, "win_corrupt.esd");
            RecordingListener lBad = new RecordingListener();
            new ResumableDownloader().runDownload(base + "/parallel", fBad, PAYLOAD_LEN,
                    "0000000000000000000000000000000000000000000000000000000000000000", 8, lBad);
            check("Corrupt SHA-256 quarantined and NEVER marked DONE",
                    lBad.completedFile.get() == null
                            && lBad.errorMsg.get() != null
                            && !fBad.exists()
                            && new File(tmp, "win_corrupt.esd.corrupt").exists());

            // 7. Legacy v4 single-stream .part migration (no .part.meta)
            File fMig = new File(tmp, "win_legacy.esd");
            try (FileOutputStream fos = new FileOutputStream(ResumableDownloader.partFile(fMig))) {
                fos.write(payload, 0, 500_000);
            }
            RecordingListener lMig = new RecordingListener();
            new ResumableDownloader().runDownload(base + "/parallel", fMig, PAYLOAD_LEN, expectedSha, 8, lMig);
            check("Legacy .part file migrated and completed accurately",
                    "DONE".equals(lMig.lastPhase.get())
                            && expectedSha.equals(lMig.completedSha.get())
                            && fMig.length() == PAYLOAD_LEN);

            // 8. Real live Microsoft CDN probeServer() check
            String msUrl = "http://dl.delivery.mp.microsoft.com/filestreamingservice/files/"
                    + "a59019b7-e04b-4a43-8182-4b30dbd9e1f2/"
                    + "26300.10251.261209-2346.26h2_ge_release_svc_refresh_CLIENTCONSUMER_RET_A64FRE_en-us.esd";
            ResumableDownloader.ProbeResult msProbe = ResumableDownloader.probeServer(msUrl);
            check("Live Microsoft CDN probe confirms Range + exact 6439436127 B",
                    msProbe.rangeSupported && msProbe.totalBytes == 6439436127L);
            System.out.println("  [info] MS CDN probe: " + msProbe.detail + " | ETag=" + msProbe.etag);
        } finally {
            srv.stop(0);
            srvExec.shutdownNow();
            rmTree(tmp);
        }

        System.out.println("RESULT: " + passed + " passed, " + failed + " failed.");
        if (failed > 0) System.exit(1);
    }
}
