package com.pocketpcx.desktop.network;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import com.pocketpcx.desktop.engine.NativeCore;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/** Real Android connectivity inspector and SHA-256-verified HTTPS downloader. */
public final class NetworkMonitor {
    public static final class Status {
        public boolean connected;
        public boolean validatedInternet;
        public boolean metered;
        public String transport = "Offline";
        public int downKbps;
        public int upKbps;
        public List<String> dnsServers = new ArrayList<>();
    }

    public interface DownloadCallback {
        void onProgress(long downloaded, long total);
        void onComplete(File file, String sha256);
        void onError(String message);
    }

    private NetworkMonitor() {}

    public static Status inspect(Context ctx) {
        Status s = new Status();
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return s;
            Network net = cm.getActiveNetwork();
            if (net == null) return s;
            NetworkCapabilities caps = cm.getNetworkCapabilities(net);
            if (caps != null) {
                s.connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
                s.validatedInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
                s.metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
                s.downKbps = caps.getLinkDownstreamBandwidthKbps();
                s.upKbps = caps.getLinkUpstreamBandwidthKbps();
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) s.transport = "Wi-Fi";
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) s.transport = "Cellular";
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) s.transport = "Ethernet";
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) s.transport = "VPN";
                else s.transport = "Other";
            }
            LinkProperties lp = cm.getLinkProperties(net);
            if (lp != null) {
                for (InetAddress addr : lp.getDnsServers()) {
                    if (addr.getHostAddress() != null) s.dnsServers.add(addr.getHostAddress());
                }
            }
        } catch (Throwable ignored) { }
        return s;
    }

    public static void downloadVerified(String httpsUrl, File dest, String expectedSha256, DownloadCallback cb) {
        new Thread(() -> {
            HttpURLConnection conn = null;
            File tmp = new File(dest.getParentFile(), dest.getName() + ".part");
            try {
                if (!httpsUrl.startsWith("https://")) {
                    cb.onError("Refused non-HTTPS URL for security: " + httpsUrl);
                    return;
                }
                conn = (HttpURLConnection) new URL(httpsUrl).openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    cb.onError("HTTP error " + code);
                    return;
                }
                long total = conn.getContentLengthLong();
                long done = 0;
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        cb.onProgress(done, total);
                    }
                }
                String actual = NativeCore.sha256File(tmp.getAbsolutePath());
                if (expectedSha256 != null && !expectedSha256.isEmpty() && !expectedSha256.equalsIgnoreCase(actual)) {
                    tmp.delete();
                    cb.onError("SHA-256 mismatch! Expected " + expectedSha256 + " got " + actual);
                    return;
                }
                if (dest.exists()) dest.delete();
                if (!tmp.renameTo(dest)) {
                    cb.onError("Failed to finalize downloaded file");
                    return;
                }
                cb.onComplete(dest, actual);
            } catch (Throwable t) {
                if (tmp.exists()) tmp.delete();
                cb.onError(t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName());
            } finally {
                if (conn != null) conn.disconnect();
            }
        }).start();
    }
}
