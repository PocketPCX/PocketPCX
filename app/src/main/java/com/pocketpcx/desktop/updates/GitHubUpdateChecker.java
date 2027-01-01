package com.pocketpcx.desktop.updates;

import android.content.Context;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Optional GitHub Releases update checker. Never calls a fake URL — stays idle
 * until the user/maintainer configures a real "owner/repo" slug.
 */
public final class GitHubUpdateChecker {
    private static final String PREF = "pocketpcx_updates";
    private static final String KEY_REPO = "github_repo";
    private static final Pattern REPO_PAT = Pattern.compile("^[A-Za-z0-9._-]+/[A-Za-z0-9._-]+$");

    public static final class ReleaseInfo {
        public final boolean ok;
        public final boolean updateAvailable;
        public final String tag;
        public final String name;
        public final String body;
        public final String htmlUrl;
        public final String apkUrl;
        public final String error;

        private ReleaseInfo(boolean ok, boolean updateAvailable, String tag, String name,
                            String body, String htmlUrl, String apkUrl, String error) {
            this.ok = ok; this.updateAvailable = updateAvailable; this.tag = tag;
            this.name = name; this.body = body; this.htmlUrl = htmlUrl;
            this.apkUrl = apkUrl; this.error = error;
        }
    }

    private GitHubUpdateChecker() {}

    public static final String DEFAULT_REPO = "PocketPCX/PocketPCX";

    public static String getRepo(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_REPO, DEFAULT_REPO);
    }

    public static boolean setRepo(Context ctx, String repo) {
        String r = repo == null ? "" : repo.trim();
        if (!r.isEmpty() && !REPO_PAT.matcher(r).matches()) return false;
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString(KEY_REPO, r).apply();
        return true;
    }

    public static ReleaseInfo checkLatest(String repo, String currentVersion) {
        if (repo == null || !REPO_PAT.matcher(repo.trim()).matches()) {
            return new ReleaseInfo(false, false, "", "", "", "", "", "Configure a valid GitHub repo (owner/repo) first.");
        }
        HttpURLConnection conn = null;
        try {
            URL u = new URL("https://api.github.com/repos/" + repo.trim() + "/releases/latest");
            conn = (HttpURLConnection) u.openConnection();
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("User-Agent", "PocketPCX/" + currentVersion);
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(12000);
            int code = conn.getResponseCode();
            if (code != 200) {
                return new ReleaseInfo(false, false, "", "", "", "", "", "GitHub API returned HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append('\n');
            }
            JSONObject o = new JSONObject(sb.toString());
            String tag = o.optString("tag_name", "");
            String name = o.optString("name", tag);
            String body = o.optString("body", "");
            String html = o.optString("html_url", "");
            String apk = "";
            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String dl = a.optString("browser_download_url", "");
                    if (dl.endsWith(".apk")) { apk = dl; break; }
                }
            }
            boolean newer = compareVersions(tag, currentVersion) > 0;
            return new ReleaseInfo(true, newer, tag, name, body, html, apk, "");
        } catch (Throwable t) {
            return new ReleaseInfo(false, false, "", "", "", "", "", t.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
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
