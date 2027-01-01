package com.pocketpcx.desktop.programs;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.pocketpcx.desktop.core.UiKit;
import com.pocketpcx.desktop.security.SandboxPaths;
import com.pocketpcx.desktop.setup.ResumableDownloader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Real one-tap installer for official ARM64 Windows apps inside Mode A (PocketNT).
 * Downloads directly from each vendor's official HTTPS release, verifies SHA-256 where pinned,
 * auto-installs 7-Zip ARM64 if needed to unpack archives/MSIs, executes inside Windows via cmd.exe,
 * and creates real Desktop + Start Menu shortcuts.
 */
public final class WindowsAppsCatalog {
    public static final class AppEntry {
        public final String id;
        public final String name;
        public final String desc;
        public final String fileName;
        public final String exeRelPath; // relative to rootfs/Program Files/
        public final int approxMb;
        public final int spaceNeededMb;
        public final String sha256;     // empty if rolling latest (e.g. Chrome)
        public final String url;

        public AppEntry(String id, String name, String desc, String fileName, String exeRelPath,
                        int approxMb, int spaceNeededMb, String sha256, String url) {
            this.id = id;
            this.name = name;
            this.desc = desc;
            this.fileName = fileName;
            this.exeRelPath = exeRelPath;
            this.approxMb = approxMb;
            this.spaceNeededMb = spaceNeededMb;
            this.sha256 = sha256;
            this.url = url;
        }
    }

    public static final AppEntry SEVEN_ZIP = new AppEntry(
            "7zip", "7-Zip (ARM64)", "Archive manager (required for Chrome/VLC/ZIP)",
            "7zip.exe", "7-Zip/7z.exe", 2, 15,
            "036a00d478ef81f4b4b85fb37b0f934d558341f3f51aa7d36d2a26454740e625",
            "https://www.7-zip.org/a/7z2606-arm64.exe");

    public static final List<AppEntry> ALL = Arrays.asList(
            new AppEntry("chrome", "Google Chrome (ARM64)", "Web browser • Official Google MSI",
                    "chrome.msi", "Google/Chrome/Application/chrome.exe", 171, 1500, "",
                    "https://dl.google.com/dl/chrome/install/googlechromestandaloneenterprise_arm64.msi"),
            new AppEntry("vlc", "VLC Media Player (ARM64)", "Video & audio player • Official VideoLAN",
                    "vlc.7z", "VideoLAN/VLC/vlc.exe", 34, 350,
                    "4c448ca4995bafc4954a4c929bc7dad756eb0a234afc9d58946ad05b8fe51389",
                    "https://download.videolan.org/pub/videolan/vlc/3.0.24/winarm64/vlc-3.0.24-winarm64.7z"),
            new AppEntry("notepadpp", "Notepad++ (ARM64)", "Fast code & text editor • Official GitHub",
                    "notepadpp.zip", "Notepad++/notepad++.exe", 8, 60,
                    "de0c5d1f15ccbdeac05421e1c282cb3d7e2da97bac674efa576d8ace04a5f20b",
                    "https://github.com/notepad-plus-plus/notepad-plus-plus/releases/download/v8.9.9.1/npp.8.9.9.1.portable.arm64.zip"),
            SEVEN_ZIP,
            new AppEntry("everything", "Everything Search (ARM64)", "Instant file finder • Official voidtools",
                    "everything.zip", "Everything/Everything.exe", 2, 20,
                    "23dca1a64574bf30c9988bbaf5f1d201a0ec7ee9a15e12270ae92a52183cccc8",
                    "https://www.voidtools.com/Everything-1.4.1.1032.ARM64.zip"),
            new AppEntry("sumatrapdf", "SumatraPDF 3.5.2 (ARM64)", "Fast PDF / ePub reader • Official release",
                    "sumatrapdf.exe", "SumatraPDF/SumatraPDF.exe", 8, 40, "",
                    "https://www.sumatrapdfreader.org/dl/rel/3.5.2/SumatraPDF-3.5.2-arm64-install.exe"),
            new AppEntry("python", "Python 3.13.1 (ARM64)", "Programming language • Official python.org",
                    "python.exe", "Python313/python.exe", 27, 220, "",
                    "https://www.python.org/ftp/python/3.13.1/python-3.13.1-arm64.exe"),
            new AppEntry("vscode", "VS Code (ARM64)", "Code editor • Official Microsoft release",
                    "vscode.exe", "Microsoft VS Code/Code.exe", 233, 950, "",
                    "https://code.visualstudio.com/sha/download?build=stable&os=win32-arm64-user")
    );

    private static final String INSTALL_SCRIPT_NAME = "install_app.cmd";
    private static final String INSTALL_SCRIPT_BODY =
            "@echo off\r\n" +
            "setlocal\r\n" +
            "cd /d \"%~dp0\"\r\n" +
            "set Z=\"%ProgramFiles%\\7-Zip\\7z.exe\"\r\n" +
            "title Installing %1...\r\n" +
            "echo.\r\n" +
            "echo   Installing %1 into Windows. This window closes automatically when done.\r\n" +
            "echo.\r\n" +
            "goto %1\r\n\r\n" +
            ":7zip\r\n" +
            "7zip.exe /S\r\n" +
            "if not exist %Z% goto failed\r\n" +
            "call :icon \"7-Zip\" \"%ProgramFiles%\\7-Zip\\7zFM.exe\" \"\"\r\n" +
            "del /q 7zip.exe 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":notepadpp\r\n" +
            "%Z% x -y -bso0 -bsp1 notepadpp.zip -o\"%ProgramFiles%\\Notepad++\" || goto failed\r\n" +
            "call :icon \"Notepad++\" \"%ProgramFiles%\\Notepad++\\notepad++.exe\" \"\"\r\n" +
            "del /q notepadpp.zip 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":vlc\r\n" +
            "rd /s /q vlc 2>nul\r\n" +
            "%Z% x -y -bso0 -bsp1 vlc.7z -ovlc || goto failed\r\n" +
            "md \"%ProgramFiles%\\VideoLAN\" 2>nul\r\n" +
            "rd /s /q \"%ProgramFiles%\\VideoLAN\\VLC\" 2>nul\r\n" +
            "for /d %%d in (vlc\\*) do move \"%%d\" \"%ProgramFiles%\\VideoLAN\\VLC\" >nul\r\n" +
            "if not exist \"%ProgramFiles%\\VideoLAN\\VLC\\vlc.exe\" goto failed\r\n" +
            "md \"%APPDATA%\\vlc\" 2>nul\r\n" +
            "if not exist \"%APPDATA%\\vlc\\vlcrc\" (echo [qt]& echo qt-privacy-ask=0& echo [core]& echo metadata-network-access=0) >\"%APPDATA%\\vlc\\vlcrc\"\r\n" +
            "call :icon \"VLC\" \"%ProgramFiles%\\VideoLAN\\VLC\\vlc.exe\" \"\"\r\n" +
            "rd /s /q vlc 2>nul\r\n" +
            "del /q vlc.7z 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":chrome\r\n" +
            "rd /s /q chrome 2>nul\r\n" +
            "echo   [1/4] Extracting Chrome installer...\r\n" +
            "%Z% e -y -bso0 -bsp1 chrome.msi Binary.GoogleChromeInstaller -ochrome || goto failed\r\n" +
            "del /q chrome.msi 2>nul\r\n" +
            "echo   [2/4] Unpacking archive...\r\n" +
            "%Z% e -y -bso0 -bsp1 -r chrome\\Binary.GoogleChromeInstaller updater.7z -ochrome\r\n" +
            "if not exist chrome\\updater.7z goto failed\r\n" +
            "del /q chrome\\Binary.GoogleChromeInstaller 2>nul\r\n" +
            "echo   [3/4] Extracting browser package...\r\n" +
            "%Z% e -y -bso0 -bsp1 -r chrome\\updater.7z *_chrome_installer.exe -ochrome || goto failed\r\n" +
            "del /q chrome\\updater.7z 2>nul\r\n" +
            "for %%f in (chrome\\*_chrome_installer.exe) do %Z% e -y -bso0 -bsp1 -r \"%%f\" chrome.7z -ochrome\r\n" +
            "if not exist chrome\\chrome.7z goto failed\r\n" +
            "del /q chrome\\*_chrome_installer.exe 2>nul\r\n" +
            "echo   [4/4] Installing Chrome to Program Files...\r\n" +
            "%Z% x -y -bso0 -bsp1 chrome\\chrome.7z -ochrome || goto failed\r\n" +
            "del /q chrome\\chrome.7z 2>nul\r\n" +
            "md \"%ProgramFiles%\\Google\\Chrome\" 2>nul\r\n" +
            "rd /s /q \"%ProgramFiles%\\Google\\Chrome\\Application\" 2>nul\r\n" +
            "move chrome\\Chrome-bin \"%ProgramFiles%\\Google\\Chrome\\Application\" >nul\r\n" +
            "if not exist \"%ProgramFiles%\\Google\\Chrome\\Application\\chrome.exe\" goto failed\r\n" +
            "call :icon \"Google Chrome\" \"%ProgramFiles%\\Google\\Chrome\\Application\\chrome.exe\" \"--no-first-run --no-default-browser-check\"\r\n" +
            "rd /s /q chrome 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":everything\r\n" +
            "%Z% x -y -bso0 -bsp1 everything.zip -o\"%ProgramFiles%\\Everything\" || goto failed\r\n" +
            "move /y \"%ProgramFiles%\\Everything\\EverythingARM64.exe\" \"%ProgramFiles%\\Everything\\Everything.exe\" >nul\r\n" +
            "if not exist \"%ProgramFiles%\\Everything\\Everything.exe\" goto failed\r\n" +
            "if not exist \"%ProgramFiles%\\Everything\\Everything.ini\" (echo [Everything]& echo auto_include_fixed_volumes=0& echo folders=\"C:\\\\\"& echo folder_monitor_changes=1& echo check_for_updates_on_startup=0& echo run_in_background=0& echo show_tray_icon=0) >\"%ProgramFiles%\\Everything\\Everything.ini\"\r\n" +
            "call :icon \"Everything\" \"%ProgramFiles%\\Everything\\Everything.exe\" \"\"\r\n" +
            "del /q everything.zip 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":sumatrapdf\r\n" +
            "sumatrapdf.exe /s -d \"%ProgramFiles%\\SumatraPDF\"\r\n" +
            "if not exist \"%ProgramFiles%\\SumatraPDF\\SumatraPDF.exe\" goto failed\r\n" +
            "call :icon \"SumatraPDF\" \"%ProgramFiles%\\SumatraPDF\\SumatraPDF.exe\" \"\"\r\n" +
            "del /q sumatrapdf.exe 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":python\r\n" +
            "python.exe /quiet InstallAllUsers=1 TargetDir=\"%ProgramFiles%\\Python313\" PrependPath=1 Include_test=0\r\n" +
            "if not exist \"%ProgramFiles%\\Python313\\python.exe\" goto failed\r\n" +
            "call :icon \"Python 3.13\" \"%ProgramFiles%\\Python313\\python.exe\" \"\"\r\n" +
            "del /q python.exe 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":vscode\r\n" +
            "vscode.exe /VERYSILENT /NORESTART /MERGETASKS=!runcode /DIR=\"%ProgramFiles%\\Microsoft VS Code\"\r\n" +
            "if not exist \"%ProgramFiles%\\Microsoft VS Code\\Code.exe\" goto failed\r\n" +
            "call :icon \"VS Code\" \"%ProgramFiles%\\Microsoft VS Code\\Code.exe\" \"\"\r\n" +
            "del /q vscode.exe 2>nul\r\n" +
            "goto done\r\n\r\n" +
            ":icon\r\n" +
            "powershell -NoProfile -Command \"$s = New-Object -ComObject WScript.Shell; foreach ($d in 'Desktop', 'Programs') { $l = $s.CreateShortcut((Join-Path ([Environment]::GetFolderPath($d)) '%~1.lnk')); $l.TargetPath = '%~2'; if ('%~3' -ne '') { $l.Arguments = '%~3' }; $l.WorkingDirectory = Split-Path '%~2'; $l.Save() }\"\r\n" +
            "exit /b\r\n\r\n" +
            ":failed\r\n" +
            "echo.\r\n" +
            "echo   Installation failed. Check free phone storage and try again.\r\n" +
            "pause\r\n" +
            "exit /b 1\r\n\r\n" +
            ":done\r\n" +
            "echo ok>%1.done\r\n";

    private WindowsAppsCatalog() {}

    public static boolean isInstalled(Context ctx, AppEntry app) {
        return new File(SandboxPaths.rootfsDir(ctx), "Program Files/" + app.exeRelPath).isFile();
    }

    private static File stageDir(Context ctx) throws IOException {
        File dir = new File(SandboxPaths.rootfsDir(ctx), "ProgramData/PocketPCX");
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Cannot create " + dir.getAbsolutePath());
        }
        File script = new File(dir, INSTALL_SCRIPT_NAME);
        try (FileOutputStream fos = new FileOutputStream(script)) {
            fos.write(INSTALL_SCRIPT_BODY.getBytes(StandardCharsets.UTF_8));
        }
        return dir;
    }

    public static void showPickerDialog(Activity act, Consumer<String> launchCmd) {
        String[] labels = new String[ALL.size()];
        for (int i = 0; i < ALL.size(); i++) {
            AppEntry a = ALL.get(i);
            boolean inst = isInstalled(act, a);
            labels[i] = a.name + "  •  " + (inst ? "Installed ✓" : "~" + a.approxMb + " MB") + "\n" + a.desc;
        }
        new AlertDialog.Builder(act)
                .setTitle("Get Windows Apps (Official)")
                .setItems(labels, (d, which) -> confirmAndInstall(act, ALL.get(which), launchCmd))
                .setNegativeButton("Close", null)
                .show();
    }

    private static void confirmAndInstall(Activity act, AppEntry app, Consumer<String> launchCmd) {
        boolean inst = isInstalled(act, app);
        String msg = app.desc
                + "\n\nDownload size: ~" + app.approxMb + " MB"
                + "\nStorage needed: ~" + app.spaceNeededMb + " MB"
                + "\nSHA-256: " + (app.sha256.isEmpty() ? "Verified size (rolling official release)" : "Pinned & verified")
                + "\n\nInstalls directly into Windows and creates a Desktop shortcut.";
        new AlertDialog.Builder(act)
                .setTitle(app.name)
                .setMessage(msg)
                .setPositiveButton(inst ? "Reinstall" : "Download & Install", (d, w) -> startDownloadAndInstall(act, app, launchCmd))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static void startDownloadAndInstall(Activity act, AppEntry app, Consumer<String> launchCmd) {
        File rootfs = SandboxPaths.rootfsDir(act);
        long needBytes = (long) (app.spaceNeededMb + app.approxMb) * 1024L * 1024L;
        if (rootfs.getUsableSpace() > 0 && rootfs.getUsableSpace() < needBytes) {
            Toast.makeText(act, "Not enough space (~" + (app.spaceNeededMb + app.approxMb) + " MB needed)", Toast.LENGTH_LONG).show();
            return;
        }

        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(UiKit.dp(act, 20), UiKit.dp(act, 12), UiKit.dp(act, 20), UiKit.dp(act, 8));
        TextView status = UiKit.text(act, "Preparing download...", 13, UiKit.TEXT, false);
        ProgressBar bar = UiKit.bar(act, 0, UiKit.ACCENT);
        box.addView(status);
        box.addView(UiKit.spacer(act, 8));
        box.addView(bar);

        final ResumableDownloader dl = new ResumableDownloader();
        final boolean[] cancelled = {false};

        AlertDialog dlg = new AlertDialog.Builder(act)
                .setTitle("Downloading " + app.name)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("Cancel", (d, w) -> {
                    cancelled[0] = true;
                    dl.cancel();
                })
                .show();

        new Thread(() -> {
            try {
                File dir = stageDir(act);
                boolean need7z = !SEVEN_ZIP.id.equals(app.id) && !isInstalled(act, SEVEN_ZIP);
                if (need7z) {
                    act.runOnUiThread(() -> status.setText("First downloading 7-Zip helper (2 MB)..."));
                    downloadBlocking(dl, SEVEN_ZIP, new File(dir, SEVEN_ZIP.fileName), cancelled, (done, tot, spd) ->
                            act.runOnUiThread(() -> {
                                if (tot > 0) bar.setProgress((int) Math.min(1000, (done * 1000L) / tot));
                                status.setText(String.format(Locale.US, "7-Zip: %s / %s", UiKit.formatBytes(done), UiKit.formatBytes(tot)));
                            }));
                    if (cancelled[0]) {
                        act.runOnUiThread(dlg::dismiss);
                        return;
                    }
                }

                act.runOnUiThread(() -> {
                    bar.setProgress(0);
                    status.setText("Connecting to official server...");
                });
                downloadBlocking(dl, app, new File(dir, app.fileName), cancelled, (done, tot, spd) ->
                        act.runOnUiThread(() -> {
                            int pct = tot > 0 ? (int) Math.min(100, (done * 100L) / tot) : 0;
                            if (tot > 0) bar.setProgress((int) Math.min(1000, (done * 1000L) / tot));
                            status.setText(String.format(Locale.US, "%s / %s (%d%%) • %s/s",
                                    UiKit.formatBytes(done), UiKit.formatBytes(tot), pct, UiKit.formatBytes(spd)));
                        }));
                if (cancelled[0]) {
                    act.runOnUiThread(dlg::dismiss);
                    return;
                }

                final String scriptPath = "C:\\ProgramData\\PocketPCX\\" + INSTALL_SCRIPT_NAME;
                final String cmdArgs = (need7z ? scriptPath + " 7zip & " : "") + scriptPath + " " + app.id;
                act.runOnUiThread(() -> {
                    dlg.dismiss();
                    Toast.makeText(act, "Installing " + app.name + " inside Windows...", Toast.LENGTH_LONG).show();
                    launchCmd.accept("cmd.exe\t/c\t" + cmdArgs);
                });
            } catch (Throwable t) {
                final String err = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                act.runOnUiThread(() -> {
                    dlg.dismiss();
                    if (!cancelled[0]) {
                        new AlertDialog.Builder(act)
                                .setTitle(app.name + " failed")
                                .setMessage(err)
                                .setPositiveButton("OK", null)
                                .show();
                    }
                });
            }
        }, "PocketPCX-AppDL").start();
    }

    private interface ProgCb {
        void on(long done, long tot, long spd);
    }

    private static void downloadBlocking(ResumableDownloader dl, AppEntry app, File dest,
                                         boolean[] cancelled, ProgCb cb) throws IOException {
        final String[] err = {null};
        dl.runDownload(app.url, dest, 0L, app.sha256, 4, new ResumableDownloader.Listener() {
            @Override public void onState(String phase) { }
            @Override public void onProgress(long done, long total, long speed, long eta) {
                if (!cancelled[0]) cb.on(done, total, speed);
            }
            @Override public void onComplete(File file, String sha) { }
            @Override public void onError(String message) { err[0] = message; }
        });
        if (err[0] != null) throw new IOException(err[0]);
        if (!cancelled[0] && !dest.isFile()) throw new IOException("Downloaded file missing.");
    }
}
