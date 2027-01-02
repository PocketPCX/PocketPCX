package com.pocketpcx.desktop.updates;

import android.content.Context;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Real GitHub Releases update checker with multi-release changelog support,
 * "Skip this version" persistence, session dismissal, and HTTPS APK download.
 */
public final class GitHubUpdateChecker {
    private static final String PREF = "pocketpcx_updates";
    private static final String KEY_REPO = "github_repo";
    private static final String KEY_SKIPPED_TAG = "skipped_version_tag";
    private static final String KEY_AUTO_CHECK = "auto_check_enabled";
    private static final String KEY_LAST_CHECK_MS = "last_auto_check_ms";
    private static final long AUTO_CHECK_COOLDOWN_MS = 2 * 60 * 1000L; // 2 min cooldown across checks
    private static final int MAX_REDIRECTS = 6;
    private static final Pattern REPO_PAT = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$");
    private static final Pattern BODY_APK_PAT = Pattern.compile(
            "https://(?:github\\.com|raw\\.githubusercontent\\.com)/[A-Za-z0-9._-]+/[A-Za-z0-9._-]+/[^\\s)\"\\]<>]+\\.apk");

    public static final String DEFAULT_REPO = "PocketPCX/PocketPCX";
    public static final String DEFAULT_RELEASES_URL = "https://github.com/PocketPCX/PocketPCX/releases/latest";
    public static final String FALLBACK_VERSION = "6.4.11";

    private static volatile boolean dismissedThisSession = false;
    private static volatile boolean checkInFlight = false;
    private static volatile ReleaseInfo cachedLatestInfo = null;
    private static volatile long lastSuccessMsInMemory = 0L;

    public static final class ReleaseEntry {
        public final String tag;
        public final String name;
        public final String body;
        public final String htmlUrl;
        public final String apkUrl;
        public final String apkName;
        public final long apkSizeBytes;

        public ReleaseEntry(String tag, String name, String body, String htmlUrl,
                            String apkUrl, String apkName, long apkSizeBytes) {
            this.tag = tag == null ? "" : tag;
            this.name = name == null ? "" : name;
            this.body = body == null ? "" : body;
            this.htmlUrl = htmlUrl == null ? "" : htmlUrl;
            this.apkUrl = apkUrl == null ? "" : apkUrl;
            this.apkName = apkName == null ? "" : apkName;
            this.apkSizeBytes = apkSizeBytes;
        }
    }

    public static final class ReleaseInfo {
        public final boolean ok;
        public final boolean updateAvailable;
        public final String tag;
        public final String name;
        public final String body;
        public final String htmlUrl;
        public final String apkUrl;
        public final String apkName;
        public final long apkSizeBytes;
        public final List<ReleaseEntry> entries;
        public final String error;

        public ReleaseInfo(boolean ok, boolean updateAvailable, String tag, String name,
                           String body, String htmlUrl, String apkUrl, String apkName,
                           long apkSizeBytes, List<ReleaseEntry> entries, String error) {
            this.ok = ok;
            this.updateAvailable = updateAvailable;
            this.tag = tag == null ? "" : tag;
            this.name = name == null ? "" : name;
            this.body = body == null ? "" : body;
            this.htmlUrl = htmlUrl == null ? "" : htmlUrl;
            this.apkUrl = apkUrl == null ? "" : apkUrl;
            this.apkName = apkName == null ? "" : apkName;
            this.apkSizeBytes = apkSizeBytes;
            this.entries = entries == null ? Collections.emptyList() : entries;
            this.error = error == null ? "" : error;
        }
    }

    public interface DownloadProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
        boolean isCancelled();
    }

    private GitHubUpdateChecker() {}

    public static String getInstalledVersion(Context ctx) {
        try {
            String vn = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            if (vn != null && !vn.trim().isEmpty()) return vn.trim();
        } catch (Throwable ignored) {}
        return FALLBACK_VERSION;
    }

    public static String getRepo(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_REPO, DEFAULT_REPO);
    }

    public static boolean setRepo(Context ctx, String repo) {
        String r = repo == null ? "" : repo.trim();
        if (!r.isEmpty() && !REPO_PAT.matcher(r).matches()) return false;
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_REPO, r).apply();
        cachedLatestInfo = null;
        lastSuccessMsInMemory = 0L;
        return true;
    }

    public static boolean isAutoCheckEnabled(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_CHECK, true);
    }

    public static void setAutoCheckEnabled(Context ctx, boolean enabled) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_CHECK, enabled).apply();
    }

    public static String getSkippedVersion(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_SKIPPED_TAG, "");
    }

    public static void skipVersion(Context ctx, String tag) {
        String clean = formatVersionDisplay(tag);
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_SKIPPED_TAG, clean).apply();
    }

    public static void clearSkippedVersion(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY_SKIPPED_TAG).apply();
    }

    public static boolean isVersionSkipped(Context ctx, String tag) {
        String skipped = getSkippedVersion(ctx);
        if (skipped.isEmpty()) return false;
        return compareVersions(tag, skipped) <= 0;
    }

    public static void dismissForSession() {
        dismissedThisSession = true;
    }

    public static boolean isDismissedThisSession() {
        return dismissedThisSession;
    }

    public static ReleaseInfo getCachedUpdate(String currentVersion) {
        ReleaseInfo c = cachedLatestInfo;
        if (c == null || !c.ok || !c.updateAvailable) return null;
        if (compareVersions(c.tag, currentVersion) <= 0) return null;
        return c;
    }

    public static boolean tryBeginAutoCheck(Context ctx) {
        if (!isAutoCheckEnabled(ctx) || dismissedThisSession || checkInFlight) return false;
        String repo = getRepo(ctx);
        if (repo == null || !REPO_PAT.matcher(repo.trim()).matches()) return false;
        long now = System.currentTimeMillis();
        long last = Math.max(lastSuccessMsInMemory,
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getLong(KEY_LAST_CHECK_MS, 0L));
        if (last > 0 && now - last < AUTO_CHECK_COOLDOWN_MS) return false;
        checkInFlight = true;
        return true;
    }

    public static void finishAutoCheck(Context ctx, ReleaseInfo info) {
        checkInFlight = false;
        if (info != null && info.ok) {
            cachedLatestInfo = info;
            long now = System.currentTimeMillis();
            lastSuccessMsInMemory = now;
            if (ctx != null) {
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_CHECK_MS, now).apply();
            }
        }
    }

    public static void recordManualResult(Context ctx, ReleaseInfo info) {
        if (info != null && info.ok) {
            cachedLatestInfo = info;
            long now = System.currentTimeMillis();
            lastSuccessMsInMemory = now;
            if (ctx != null) {
                ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putLong(KEY_LAST_CHECK_MS, now).apply();
            }
        }
    }

    public static String formatVersionDisplay(String tag) {
        if (tag == null) return "";
        String c = tag.trim();
        if (c.startsWith("v") || c.startsWith("V")) c = c.substring(1);
        return c.trim();
    }

    /** Backwards-compatible latest release lookup (returns multi-release changelog when available). */
    public static ReleaseInfo checkLatest(String repo, String currentVersion) {
        return checkUpdates(repo, currentVersion);
    }

    /** Fetches recent GitHub releases so users see changelogs across skipped versions too. */
    public static ReleaseInfo checkUpdates(String repo, String currentVersion) {
        if (repo == null || !REPO_PAT.matcher(repo.trim()).matches()) {
            return errorInfo("Configure a valid GitHub repo (owner/repo) first.");
        }
        String r = repo.trim();
        String listJson = httpGet("https://api.github.com/repos/" + r + "/releases?per_page=8", currentVersion);
        if (listJson != null) {
            ReleaseInfo parsed = parseReleaseListJson(listJson, currentVersion);
            if (parsed.ok) return parsed;
        }
        String singleJson = httpGet("https://api.github.com/repos/" + r + "/releases/latest", currentVersion);
        if (singleJson != null) {
            return parseSingleReleaseJson(singleJson, currentVersion);
        }
        return errorInfo("Could not reach GitHub Releases API for " + r);
    }

    public static ReleaseInfo parseReleaseListJson(String json, String currentVersion) {
        try {
            JSONArray arr = new JSONArray(json);
            List<ReleaseEntry> valid = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (o.optBoolean("draft", false) || o.optBoolean("prerelease", false)) continue;
                ReleaseEntry entry = parseEntry(o);
                if (!entry.tag.isEmpty()) valid.add(entry);
            }
            if (valid.isEmpty()) {
                return errorInfo("No published releases found.");
            }
            valid.sort((a, b) -> compareVersions(b.tag, a.tag));
            ReleaseEntry latest = valid.get(0);
            boolean newer = compareVersions(latest.tag, currentVersion) > 0;

            List<ReleaseEntry> notes = new ArrayList<>();
            for (ReleaseEntry e : valid) {
                if (compareVersions(e.tag, currentVersion) > 0) {
                    notes.add(e);
                }
            }
            if (notes.isEmpty()) notes.add(latest);
            // Keep changelog compact & readable (max 6 releases)
            if (notes.size() > 6) notes = new ArrayList<>(notes.subList(0, 6));

            return new ReleaseInfo(true, newer, latest.tag, latest.name, latest.body,
                    latest.htmlUrl, latest.apkUrl, latest.apkName, latest.apkSizeBytes, notes, "");
        } catch (Throwable t) {
            return errorInfo("Failed to parse releases: " + t.getMessage());
        }
    }

    public static ReleaseInfo parseSingleReleaseJson(String json, String currentVersion) {
        try {
            JSONObject o = new JSONObject(json);
            ReleaseEntry latest = parseEntry(o);
            if (latest.tag.isEmpty()) return errorInfo("Release tag missing.");
            boolean newer = compareVersions(latest.tag, currentVersion) > 0;
            return new ReleaseInfo(true, newer, latest.tag, latest.name, latest.body,
                    latest.htmlUrl, latest.apkUrl, latest.apkName, latest.apkSizeBytes,
                    Collections.singletonList(latest), "");
        } catch (Throwable t) {
            return errorInfo("Failed to parse release: " + t.getMessage());
        }
    }

    private static ReleaseEntry parseEntry(JSONObject o) {
        String tag = o.optString("tag_name", "");
        String name = o.optString("name", tag);
        String body = o.optString("body", "");
        String html = o.optString("html_url", "");
        String bestUrl = "";
        String bestName = "";
        long bestSize = 0L;
        int bestScore = -1;

        JSONArray assets = o.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) continue;
                String dl = a.optString("browser_download_url", "");
                String aname = a.optString("name", "");
                String lower = (aname.isEmpty() ? dl : aname).toLowerCase(Locale.US);
                if (!lower.endsWith(".apk") || !dl.startsWith("https://")) continue;

                int score = 1;
                if (lower.contains("arm64")) score += 4;
                if (lower.contains("release")) score += 3;
                if (lower.contains("debug")) score -= 2;
                if (score > bestScore) {
                    bestScore = score;
                    bestUrl = dl;
                    bestName = aname.isEmpty() ? ("PocketPCX-" + formatVersionDisplay(tag) + ".apk") : aname;
                    bestSize = a.optLong("size", 0L);
                }
            }
        }
        // Fallback: detect direct HTTPS APK URL linked in release notes (e.g., releases branch on GitHub)
        if (bestUrl.isEmpty() && !body.isEmpty()) {
            java.util.regex.Matcher m = BODY_APK_PAT.matcher(body);
            while (m.find()) {
                String candidate = m.group();
                String lower = candidate.toLowerCase(Locale.US);
                int score = 1;
                if (lower.contains("arm64")) score += 4;
                if (lower.contains("release")) score += 3;
                if (lower.contains("debug")) score -= 2;
                if (score > bestScore) {
                    bestScore = score;
                    bestUrl = candidate;
                    int slash = candidate.lastIndexOf('/');
                    bestName = slash >= 0 ? candidate.substring(slash + 1) : ("PocketPCX-" + formatVersionDisplay(tag) + ".apk");
                }
            }
        }
        return new ReleaseEntry(tag, name, body, html, bestUrl, bestName, bestSize);
    }

    private static ReleaseInfo errorInfo(String msg) {
        return new ReleaseInfo(false, false, "", "", "", "", "", "", 0L, Collections.emptyList(), msg);
    }

    private static String httpGet(String urlStr, String currentVersion) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(urlStr);
            if (!"https".equalsIgnoreCase(u.getProtocol())) return null;
            conn = (HttpURLConnection) u.openConnection();
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "PocketPCX/" + currentVersion);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            if (conn.getResponseCode() != 200) return null;
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Downloads a release APK over HTTPS into destFile via a temp .part file, checking ZIP/APK magic. */
    public static void downloadApk(String urlStr, File destFile, String currentVersion,
                                   DownloadProgressListener listener) throws IOException {
        if (urlStr == null || !urlStr.startsWith("https://")) {
            throw new IOException("Only HTTPS update downloads are allowed.");
        }
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Could not create update directory.");
        }
        File part = new File(destFile.getAbsolutePath() + ".part");
        if (part.exists()) part.delete();

        String current = urlStr;
        HttpURLConnection conn = null;
        try {
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                URL u = new URL(current);
                if (!"https".equalsIgnoreCase(u.getProtocol())) {
                    throw new IOException("Redirected to non-HTTPS URL.");
                }
                conn = (HttpURLConnection) u.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("User-Agent", "PocketPCX/" + currentVersion);
                conn.setRequestProperty("Accept", "application/octet-stream");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    conn = null;
                    if (loc == null || loc.isEmpty()) throw new IOException("Empty redirect location.");
                    current = new URL(u, loc).toString();
                    continue;
                }
                if (code != 200) {
                    throw new IOException("Download failed with HTTP " + code);
                }
                break;
            }
            if (conn == null) throw new IOException("Too many redirects.");

            long total = conn.getContentLengthLong();
            long readTotal = 0L;
            byte[] buf = new byte[32 * 1024];
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(part))) {
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (listener != null && listener.isCancelled()) {
                        throw new IOException("Download cancelled.");
                    }
                    out.write(buf, 0, n);
                    readTotal += n;
                    if (listener != null) listener.onProgress(readTotal, total);
                }
                out.flush();
            }
            if (total > 0 && readTotal != total) {
                throw new IOException("Incomplete download (" + readTotal + " / " + total + " bytes).");
            }
            if (!isValidApkHeader(part)) {
                throw new IOException("Downloaded file is not a valid APK package.");
            }
            if (destFile.exists() && !destFile.delete()) {
                throw new IOException("Could not replace old cached APK.");
            }
            if (!part.renameTo(destFile)) {
                throw new IOException("Could not finalize downloaded APK.");
            }
        } catch (IOException ioe) {
            if (part.exists()) part.delete();
            throw ioe;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static boolean isValidApkHeader(File f) {
        if (f == null || !f.exists() || f.length() < 1024) return false;
        byte[] sig = new byte[4];
        try (FileInputStream fis = new FileInputStream(f)) {
            if (fis.read(sig) != 4) return false;
            return sig[0] == 'P' && sig[1] == 'K' && sig[2] == 3 && sig[3] == 4;
        } catch (IOException e) {
            return false;
        }
    }

    public static int compareVersions(String a, String b) {
        int[] pa = parseSemver(a);
        int[] pb = parseSemver(b);
        for (int i = 0; i < 3; i++) {
            if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
        }
        return 0;
    }

    private static int[] parseSemver(String s) {
        int[] out = {0, 0, 0};
        if (s == null) return out;
        String c = s.trim();
        if (c.startsWith("v") || c.startsWith("V")) c = c.substring(1);
        String[] parts = c.split("[^0-9]+");
        for (int i = 0; i < 3 && i < parts.length; i++) {
            if (!parts[i].isEmpty()) {
                try { out[i] = Integer.parseInt(parts[i]); } catch (NumberFormatException ignored) {}
            }
        }
        return out;
    }
}
