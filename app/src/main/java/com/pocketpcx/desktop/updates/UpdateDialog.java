package com.pocketpcx.desktop.updates;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import com.pocketpcx.desktop.core.UiKit;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Clean, modern in-app update dialog modeled after the user's reference video:
 * - Dark rounded modal floating over the desktop or home screen
 * - "<App> <version> is out" + "You have <current>. Windows and your files stay..."
 * - Scrollable multi-version changelog parsed cleanly from GitHub Releases markdown
 * - Pinned bottom bar: "Skip this version" | "Later" | "Update"
 * - Direct HTTPS APK download with progress bar + safe Android PackageInstaller handoff
 */
public final class UpdateDialog {
    private static WeakReference<Dialog> activeDialogRef = new WeakReference<>(null);
    private static File pendingInstallApk = null;

    private UpdateDialog() {}

    /**
     * Checks GitHub Releases on a background thread and opens the update dialog
     * when a newer version is available.
     *
     * @param ignoreSkipAndDismiss true when triggered manually from Update Manager
     */
    public static void checkAndShowIfAvailable(Activity activity, String currentVersion,
                                               boolean ignoreSkipAndDismiss) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (!ignoreSkipAndDismiss) {
            if (GitHubUpdateChecker.isDismissedThisSession()) return;
            GitHubUpdateChecker.ReleaseInfo cached = GitHubUpdateChecker.getCachedUpdate(currentVersion);
            if (cached != null) {
                if (!GitHubUpdateChecker.isVersionSkipped(activity, cached.tag)) {
                    show(activity, cached, currentVersion);
                }
                return;
            }
            if (!GitHubUpdateChecker.tryBeginAutoCheck(activity)) return;
        }
        final String repo = GitHubUpdateChecker.getRepo(activity);
        if (repo == null || repo.trim().isEmpty()) {
            if (!ignoreSkipAndDismiss) GitHubUpdateChecker.finishAutoCheck(activity, null);
            return;
        }

        new Thread(() -> {
            GitHubUpdateChecker.ReleaseInfo info = GitHubUpdateChecker.checkUpdates(repo, currentVersion);
            if (!ignoreSkipAndDismiss) {
                GitHubUpdateChecker.finishAutoCheck(activity, info);
            } else {
                GitHubUpdateChecker.recordManualResult(activity, info);
            }
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (!info.ok) {
                    if (ignoreSkipAndDismiss) {
                        Toast.makeText(activity, "Update check failed: " + info.error, Toast.LENGTH_LONG).show();
                    }
                    return;
                }
                if (!info.updateAvailable) {
                    if (ignoreSkipAndDismiss) {
                        Toast.makeText(activity, "You're up to date (v" + currentVersion + ")", Toast.LENGTH_SHORT).show();
                    }
                    return;
                }
                if (!ignoreSkipAndDismiss) {
                    if (GitHubUpdateChecker.isDismissedThisSession()) return;
                    if (GitHubUpdateChecker.isVersionSkipped(activity, info.tag)) return;
                }
                show(activity, info, currentVersion);
            });
        }, "ppcx-update-check").start();
    }

    /** If the user granted "Install unknown apps" permission, resume installing the cached APK. */
    public static void resumePendingInstallIfPermitted(Activity activity) {
        if (pendingInstallApk == null || activity == null || activity.isFinishing()) return;
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            return;
        }
        File f = pendingInstallApk;
        pendingInstallApk = null;
        if (f.exists() && GitHubUpdateChecker.isValidApkHeader(f)) {
            launchPackageInstaller(activity, f);
        }
    }

    public static void show(Activity activity, GitHubUpdateChecker.ReleaseInfo info, String currentVersion) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || info == null) return;
        Dialog existing = activeDialogRef.get();
        if (existing != null && existing.isShowing()) {
            return;
        }

        final String latestVer = GitHubUpdateChecker.formatVersionDisplay(info.tag);
        final String curVer = GitHubUpdateChecker.formatVersionDisplay(currentVersion);

        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCanceledOnTouchOutside(false);

        DisplayMetrics dm = activity.getResources().getDisplayMetrics();
        int maxW = Math.min(dm.widthPixels - UiKit.dp(activity, 28), UiKit.dp(activity, 460));
        int maxScrollH = Math.max(UiKit.dp(activity, 150), (int) (dm.heightPixels * 0.48f));

        // Root rounded neutral-dark card matching the sleek reference popup
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1F1F1F"));
        bg.setCornerRadius(UiKit.dp(activity, 24));
        bg.setStroke(UiKit.dp(activity, 1), Color.parseColor("#343434"));
        card.setBackground(bg);
        int padH = UiKit.dp(activity, 22);
        card.setPadding(padH, UiKit.dp(activity, 20), padH, UiKit.dp(activity, 12));

        // Header title
        TextView title = new TextView(activity);
        title.setText("PocketPCX " + (latestVer.isEmpty() ? info.tag : latestVer) + " is out");
        title.setTextSize(20);
        title.setTextColor(Color.parseColor("#F5F5F5"));
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        card.addView(title);

        // Safety reassurance subtitle + clear download source hint
        boolean hasDirectApk = info.apkUrl != null && !info.apkUrl.isEmpty();
        TextView sub = new TextView(activity);
        sub.setText("You have " + curVer + ". Windows and your files stay. Installing ends Windows, so save your work there first.\n"
                + (hasDirectApk
                    ? ("Direct APK download ready" + (info.apkSizeBytes > 0 ? " (" + UiKit.formatBytes(info.apkSizeBytes) + ")" : "") + ".")
                    : "Tap Update to open the GitHub Release page and download the .apk under Assets."));
        sub.setTextSize(13.2f);
        sub.setTextColor(Color.parseColor("#D0D0D0"));
        sub.setLineSpacing(0f, 1.22f);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = UiKit.dp(activity, 10);
        subLp.bottomMargin = UiKit.dp(activity, 12);
        card.addView(sub, subLp);

        // Scrollable changelog container
        ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setScrollbarFadingEnabled(false);
        LinearLayout notesLayout = new LinearLayout(activity);
        notesLayout.setOrientation(LinearLayout.VERTICAL);
        notesLayout.setPadding(0, 0, UiKit.dp(activity, 4), UiKit.dp(activity, 6));

        List<GitHubUpdateChecker.ReleaseEntry> entries = info.entries;
        if (entries.isEmpty()) {
            appendReleaseNotes(activity, notesLayout, latestVer, info.body);
        } else {
            for (int i = 0; i < entries.size(); i++) {
                GitHubUpdateChecker.ReleaseEntry e = entries.get(i);
                if (i > 0) {
                    View gap = new View(activity);
                    gap.setLayoutParams(new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(activity, 12)));
                    notesLayout.addView(gap);
                }
                appendReleaseNotes(activity, notesLayout,
                        GitHubUpdateChecker.formatVersionDisplay(e.tag), e.body);
            }
        }
        scroll.addView(notesLayout);

        // Measure notes height up front so tall changelogs scroll cleanly with zero flicker
        notesLayout.measure(
                View.MeasureSpec.makeMeasureSpec(Math.max(100, maxW - padH * 2), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int desiredScrollH = Math.min(notesLayout.getMeasuredHeight(), maxScrollH);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                desiredScrollH > 0 ? desiredScrollH : ViewGroup.LayoutParams.WRAP_CONTENT);
        card.addView(scroll, scrollLp);

        // Subtle divider above bottom actions
        View div = new View(activity);
        div.setBackgroundColor(Color.parseColor("#2E2E2E"));
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(activity, 1));
        divLp.topMargin = UiKit.dp(activity, 10);
        card.addView(div, divLp);

        // Bottom 3-button row: [Skip this version]        [Later]  [Update]
        LinearLayout bar = new LinearLayout(activity);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = UiKit.dp(activity, 4);

        TextView skipBtn = makeActionText(activity, "Skip this version", "#C9C9C9", false);
        skipBtn.setOnClickListener(v -> {
            GitHubUpdateChecker.skipVersion(activity, info.tag);
            dialog.dismiss();
            Toast.makeText(activity, "Skipped PocketPCX " + latestVer, Toast.LENGTH_SHORT).show();
        });
        bar.addView(skipBtn);

        View spacer = new View(activity);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(0, 1, 1f);
        bar.addView(spacer, spLp);

        TextView laterBtn = makeActionText(activity, "Later", "#D6D6D6", false);
        laterBtn.setOnClickListener(v -> {
            GitHubUpdateChecker.dismissForSession();
            dialog.dismiss();
        });
        bar.addView(laterBtn);

        TextView updateBtn = makeActionText(activity, "Update", "#FFFFFF", true);
        LinearLayout.LayoutParams updLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        updLp.leftMargin = UiKit.dp(activity, 6);
        updateBtn.setOnClickListener(v -> {
            dialog.dismiss();
            startUpdateFlow(activity, info, currentVersion);
        });
        bar.addView(updateBtn, updLp);

        card.addView(bar, barLp);

        dialog.setContentView(card);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.55f);
        }
        activeDialogRef = new WeakReference<>(dialog);
        dialog.show();
    }

    private static TextView makeActionText(Activity activity, String label, String hexColor, boolean bold) {
        TextView tv = new TextView(activity);
        tv.setText(label);
        tv.setTextSize(14);
        tv.setTextColor(Color.parseColor(hexColor));
        tv.setTypeface(Typeface.create("sans-serif-medium", bold ? Typeface.BOLD : Typeface.NORMAL));
        int pxH = UiKit.dp(activity, 10);
        int pxV = UiKit.dp(activity, 12);
        tv.setPadding(pxH, pxV, pxH, pxV);
        return tv;
    }

    private static void appendReleaseNotes(Activity activity, LinearLayout parent, String verLabel, String rawBody) {
        // Version header (e.g., "6.3.0")
        if (verLabel != null && !verLabel.isEmpty()) {
            TextView vh = new TextView(activity);
            vh.setText(verLabel);
            vh.setTextSize(14.5f);
            vh.setTextColor(Color.parseColor("#FFFFFF"));
            vh.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            vh.setPadding(0, UiKit.dp(activity, 4), 0, UiKit.dp(activity, 6));
            parent.addView(vh);
        }

        String body = rawBody == null ? "" : rawBody.replace("\r\n", "\n").trim();
        if (body.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setText("• Bug fixes and stability improvements.");
            empty.setTextSize(13);
            empty.setTextColor(Color.parseColor("#DCDCDC"));
            parent.addView(empty);
            return;
        }

        int bulletIndent = UiKit.dp(activity, 12);
        String[] lines = body.split("\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.equals("---") || line.equals("***")) continue;

            // Markdown section header: ## Heading / ### Heading
            if (line.startsWith("#")) {
                String hText = line.replaceFirst("^#+\\s*", "").trim();
                if (hText.isEmpty() || hText.equalsIgnoreCase(verLabel)
                        || hText.equalsIgnoreCase("PocketPCX v" + verLabel)
                        || hText.equalsIgnoreCase("PocketPCX " + verLabel)) {
                    continue;
                }
                TextView sh = new TextView(activity);
                sh.setText(stripInlineMarkdown(hText));
                sh.setTextSize(13.5f);
                sh.setTextColor(Color.parseColor("#FFFFFF"));
                sh.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                sh.setPadding(0, UiKit.dp(activity, 10), 0, UiKit.dp(activity, 4));
                parent.addView(sh);
                continue;
            }

            // Bullet line: - text / * text / • text
            boolean isBullet = line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ");
            String content = isBullet ? line.substring(2).trim() : line;

            TextView tv = new TextView(activity);
            SpannableStringBuilder ssb = new SpannableStringBuilder();
            if (isBullet) ssb.append("•  ");
            appendInlineMarkdown(ssb, content);
            if (isBullet) {
                ssb.setSpan(new LeadingMarginSpan.Standard(0, bulletIndent),
                        0, ssb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            tv.setText(ssb);
            tv.setTextSize(13.2f);
            tv.setTextColor(Color.parseColor("#E0E0E0"));
            tv.setLineSpacing(0f, 1.22f);
            tv.setPadding(isBullet ? UiKit.dp(activity, 4) : 0, UiKit.dp(activity, 2), 0, UiKit.dp(activity, 4));
            parent.addView(tv);
        }
    }

    private static String stripInlineMarkdown(String s) {
        return s.replace("**", "").replace("`", "").trim();
    }

    /** Formats **bold** and `code` spans cleanly without raw markdown characters. */
    private static void appendInlineMarkdown(SpannableStringBuilder out, String text) {
        int i = 0;
        int len = text.length();
        while (i < len) {
            if (i + 1 < len && text.charAt(i) == '*' && text.charAt(i + 1) == '*') {
                int end = text.indexOf("**", i + 2);
                if (end > i + 2) {
                    int start = out.length();
                    out.append(text, i + 2, end);
                    out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new ForegroundColorSpan(Color.parseColor("#FFFFFF")), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if (text.charAt(i) == '`') {
                int end = text.indexOf('`', i + 1);
                if (end > i + 1) {
                    int start = out.length();
                    out.append(text, i + 1, end);
                    out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new ForegroundColorSpan(Color.parseColor("#A5D6FF")), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            out.append(text.charAt(i));
            i++;
        }
    }

    private static void startUpdateFlow(Activity activity, GitHubUpdateChecker.ReleaseInfo info, String currentVersion) {
        if (info.apkUrl == null || info.apkUrl.isEmpty()) {
            String url = (info.htmlUrl != null && !info.htmlUrl.isEmpty())
                    ? info.htmlUrl
                    : GitHubUpdateChecker.DEFAULT_RELEASES_URL;
            openUrl(activity, url);
            return;
        }
        downloadAndInstall(activity, info, currentVersion);
    }

    private static void downloadAndInstall(Activity activity, GitHubUpdateChecker.ReleaseInfo info, String currentVersion) {
        final String ver = GitHubUpdateChecker.formatVersionDisplay(info.tag);
        final String fname = (info.apkName != null && info.apkName.endsWith(".apk"))
                ? info.apkName.replaceAll("[^A-Za-z0-9._-]", "_")
                : ("PocketPCX-" + ver + ".apk");
        final File updatesDir = UpdateApkProvider.updatesDir(activity);
        File[] oldApks = updatesDir.listFiles();
        if (oldApks != null) {
            for (File old : oldApks) {
                if (old.isFile() && !old.getName().equals(fname)) old.delete();
            }
        }
        final File dst = new File(updatesDir, fname);
        final AtomicBoolean cancelled = new AtomicBoolean(false);

        final Dialog dlDialog = new Dialog(activity);
        dlDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dlDialog.setCancelable(false);

        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1F1F1F"));
        bg.setCornerRadius(UiKit.dp(activity, 20));
        bg.setStroke(UiKit.dp(activity, 1), Color.parseColor("#343434"));
        box.setBackground(bg);
        int p = UiKit.dp(activity, 20);
        box.setPadding(p, p, p, UiKit.dp(activity, 12));

        TextView head = new TextView(activity);
        head.setText("Downloading PocketPCX " + ver);
        head.setTextSize(17);
        head.setTextColor(Color.parseColor("#F5F5F5"));
        head.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        box.addView(head);

        ProgressBar pb = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        pb.setIndeterminate(info.apkSizeBytes <= 0);
        pb.setMax(100);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = UiKit.dp(activity, 14);
        pbLp.bottomMargin = UiKit.dp(activity, 8);
        box.addView(pb, pbLp);

        TextView status = new TextView(activity);
        status.setText(info.apkSizeBytes > 0
                ? ("Starting... (0 / " + UiKit.formatBytes(info.apkSizeBytes) + ")")
                : "Connecting to GitHub Releases...");
        status.setTextSize(12.5f);
        status.setTextColor(Color.parseColor("#CFCFCF"));
        box.addView(status);

        LinearLayout btns = new LinearLayout(activity);
        btns.setOrientation(LinearLayout.HORIZONTAL);
        btns.setGravity(Gravity.END);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = UiKit.dp(activity, 10);

        if (info.htmlUrl != null && !info.htmlUrl.isEmpty()) {
            TextView browserBtn = makeActionText(activity, "Open in browser", "#A5D6FF", false);
            browserBtn.setOnClickListener(v -> {
                cancelled.set(true);
                dlDialog.dismiss();
                openUrl(activity, info.htmlUrl);
            });
            btns.addView(browserBtn);
        }

        TextView cancelBtn = makeActionText(activity, "Cancel", "#D6D6D6", false);
        cancelBtn.setOnClickListener(v -> {
            cancelled.set(true);
            dlDialog.dismiss();
        });
        btns.addView(cancelBtn);
        box.addView(btns, blp);

        dlDialog.setContentView(box);
        Window w = dlDialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int mw = Math.min(activity.getResources().getDisplayMetrics().widthPixels - UiKit.dp(activity, 36),
                    UiKit.dp(activity, 400));
            w.setLayout(mw, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dlDialog.show();

        new Thread(() -> {
            try {
                final long[] lastUi = {0L};
                GitHubUpdateChecker.downloadApk(info.apkUrl, dst, currentVersion,
                        new GitHubUpdateChecker.DownloadProgressListener() {
                            @Override
                            public void onProgress(long downloaded, long total) {
                                long now = System.currentTimeMillis();
                                if (now - lastUi[0] < 120 && (total <= 0 || downloaded < total)) return;
                                lastUi[0] = now;
                                activity.runOnUiThread(() -> {
                                    if (!dlDialog.isShowing()) return;
                                    if (total > 0) {
                                        int pct = (int) Math.min(100, (downloaded * 100L) / total);
                                        pb.setIndeterminate(false);
                                        pb.setProgress(pct);
                                        status.setText(UiKit.formatBytes(downloaded) + " / "
                                                + UiKit.formatBytes(total) + "  (" + pct + "%)");
                                    } else {
                                        pb.setIndeterminate(true);
                                        status.setText(UiKit.formatBytes(downloaded) + " downloaded...");
                                    }
                                });
                            }

                            @Override
                            public boolean isCancelled() {
                                return cancelled.get();
                            }
                        });
                activity.runOnUiThread(() -> {
                    if (dlDialog.isShowing()) dlDialog.dismiss();
                    if (!cancelled.get()) {
                        installApk(activity, dst);
                    }
                });
            } catch (Throwable t) {
                activity.runOnUiThread(() -> {
                    if (dlDialog.isShowing()) dlDialog.dismiss();
                    if (!cancelled.get()) {
                        Toast.makeText(activity, "Download failed: " + t.getMessage(), Toast.LENGTH_LONG).show();
                        if (info.htmlUrl != null && !info.htmlUrl.isEmpty()) {
                            openUrl(activity, info.htmlUrl);
                        }
                    }
                });
            }
        }, "ppcx-apk-download").start();
    }

    private static void installApk(Activity activity, File apkFile) {
        if (activity == null || activity.isFinishing()) return;
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            pendingInstallApk = apkFile;
            showUnknownAppsDialog(activity);
            return;
        }
        launchPackageInstaller(activity, apkFile);
    }

    private static void showUnknownAppsDialog(Activity activity) {
        final Dialog d = new Dialog(activity);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#1F1F1F"));
        bg.setCornerRadius(UiKit.dp(activity, 20));
        bg.setStroke(UiKit.dp(activity, 1), Color.parseColor("#343434"));
        box.setBackground(bg);
        int p = UiKit.dp(activity, 20);
        box.setPadding(p, p, p, UiKit.dp(activity, 12));

        TextView title = new TextView(activity);
        title.setText("Allow app updates");
        title.setTextSize(17);
        title.setTextColor(Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        box.addView(title);

        TextView msg = new TextView(activity);
        msg.setText("Turn on \"Allow from this source\" once so PocketPCX can install the downloaded update over your existing app. Your Windows files stay safe.");
        msg.setTextSize(13.2f);
        msg.setTextColor(Color.parseColor("#D0D0D0"));
        msg.setLineSpacing(0f, 1.2f);
        msg.setPadding(0, UiKit.dp(activity, 8), 0, UiKit.dp(activity, 10));
        box.addView(msg);

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        TextView cancel = makeActionText(activity, "Cancel", "#C9C9C9", false);
        cancel.setOnClickListener(v -> { pendingInstallApk = null; d.dismiss(); });
        row.addView(cancel);
        TextView open = makeActionText(activity, "Open Settings", "#FFFFFF", true);
        open.setOnClickListener(v -> {
            d.dismiss();
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                activity.startActivity(i);
            } catch (Throwable t) {
                Toast.makeText(activity, "Open Settings → Install unknown apps → PocketPCX", Toast.LENGTH_LONG).show();
            }
        });
        row.addView(open);
        box.addView(row);

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int mw = Math.min(activity.getResources().getDisplayMetrics().widthPixels - UiKit.dp(activity, 36),
                    UiKit.dp(activity, 400));
            w.setLayout(mw, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    private static void launchPackageInstaller(Activity activity, File apkFile) {
        try {
            Uri uri = UpdateApkProvider.uriForApk(apkFile);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(activity, "No Android package installer available.", Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(activity, "Install error: " + t.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static void openUrl(Activity activity, String url) {
        if (url == null || url.isEmpty()) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Throwable t) {
            Toast.makeText(activity, url, Toast.LENGTH_LONG).show();
        }
    }
}
