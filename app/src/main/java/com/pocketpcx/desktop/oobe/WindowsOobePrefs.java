package com.pocketpcx.desktop.oobe;

import android.content.Context;
import android.content.SharedPreferences;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Persistent non-credential preferences for PocketPCX Windows 11 First-Time Setup (OOBE).
 *
 * Security invariant: this class NEVER stores Microsoft emails, passwords, MFA codes,
 * session cookies, or authentication tokens. Real Microsoft Account login runs solely
 * inside genuine Windows 11 OOBE in Mode B (QEMU).
 */
public final class WindowsOobePrefs {
    public static final String PREF_NAME = "pocketpcx_oobe";

    public static final String KEY_COMPLETED = "oobe_completed";
    public static final String KEY_DEFERRED = "oobe_deferred";
    public static final String KEY_COMPLETED_AT = "oobe_completed_at";
    public static final String KEY_ROOTFS_FP = "oobe_rootfs_fp";
    public static final String KEY_REGION = "oobe_region_code";
    public static final String KEY_TIMEZONE = "oobe_timezone_id";
    public static final String KEY_KEYBOARD_KLID = "oobe_keyboard_klid";
    public static final String KEY_ACCOUNT_MODE = "oobe_account_mode";
    public static final String KEY_PC_LABEL = "oobe_pc_label";
    public static final String KEY_PRIV_AUTO_UPDATE = "oobe_priv_auto_update";
    public static final String KEY_PRIV_LOCAL_LOGS = "oobe_priv_local_logs";
    public static final String KEY_PRIV_CLIPBOARD = "oobe_priv_clipboard_history";

    public static final String ACCOUNT_MODE_LOCAL_A = "LOCAL_MODE_A";
    public static final String ACCOUNT_MODE_MS_B = "WINDOWS_OOBE_MODE_B";

    private static final Set<String> SYSTEM_USER_DIRS = new HashSet<>(Arrays.asList(
            "default", "default user", "all users", "public", "defaultapppool"
    ));

    public static final class RegionOption {
        public final String code;
        public final String country;
        public final String localeLabel;
        public final String timezoneId;

        public RegionOption(String code, String country, String localeLabel, String timezoneId) {
            this.code = code;
            this.country = country;
            this.localeLabel = localeLabel;
            this.timezoneId = timezoneId;
        }
    }

    public static final class KeyboardOption {
        public final String klid;
        public final String label;
        public final String detail;

        public KeyboardOption(String klid, String label, String detail) {
            this.klid = klid;
            this.label = label;
            this.detail = detail;
        }
    }

    public static final class UserProfileInfo {
        public final String folderName;
        public final String windowsPath;
        public final File diskDir;
        public final long sizeBytes;
        public final boolean hasDesktop;
        public final boolean hasDocuments;
        public final boolean hasDownloads;
        public final boolean hasPictures;
        public final boolean hasAppData;
        public final boolean isPrimaryModeAUser;

        public UserProfileInfo(String folderName, String windowsPath, File diskDir,
                               long sizeBytes, boolean hasDesktop, boolean hasDocuments,
                               boolean hasDownloads, boolean hasPictures, boolean hasAppData,
                               boolean isPrimaryModeAUser) {
            this.folderName = folderName;
            this.windowsPath = windowsPath;
            this.diskDir = diskDir;
            this.sizeBytes = sizeBytes;
            this.hasDesktop = hasDesktop;
            this.hasDocuments = hasDocuments;
            this.hasDownloads = hasDownloads;
            this.hasPictures = hasPictures;
            this.hasAppData = hasAppData;
            this.isPrimaryModeAUser = isPrimaryModeAUser;
        }
    }

    /** Real country/IANA timezone options (passed directly as TZ env var to Mode A). */
    public static final RegionOption[] REGIONS = {
            new RegionOption("IN", "India", "English (India)", "Asia/Kolkata"),
            new RegionOption("US", "United States", "English (United States)", "America/New_York"),
            new RegionOption("US_W", "United States (Pacific)", "English (United States)", "America/Los_Angeles"),
            new RegionOption("GB", "United Kingdom", "English (United Kingdom)", "Europe/London"),
            new RegionOption("CA", "Canada", "English / Français", "America/Toronto"),
            new RegionOption("AU", "Australia", "English (Australia)", "Australia/Sydney"),
            new RegionOption("DE", "Germany", "Deutsch (Deutschland)", "Europe/Berlin"),
            new RegionOption("FR", "France", "Français (France)", "Europe/Paris"),
            new RegionOption("ES", "Spain", "Español (España)", "Europe/Madrid"),
            new RegionOption("BR", "Brazil", "Português (Brasil)", "America/Sao_Paulo"),
            new RegionOption("RU", "Russia", "Русский", "Europe/Moscow"),
            new RegionOption("JP", "Japan", "日本語", "Asia/Tokyo"),
            new RegionOption("CN", "China", "简体中文", "Asia/Shanghai"),
            new RegionOption("SG", "Singapore", "English (Singapore)", "Asia/Singapore"),
            new RegionOption("AE", "United Arab Emirates", "العربية / English", "Asia/Dubai"),
            new RegionOption("ID", "Indonesia", "Bahasa Indonesia", "Asia/Jakarta"),
            new RegionOption("UTC", "Coordinated Universal Time", "Universal (UTC)", "UTC")
    };

    /** Real Windows KLID hex codes (passed directly as POCKETNT_KEYBOARD env var to Mode A). */
    public static final KeyboardOption[] KEYBOARDS = {
            new KeyboardOption("00000409", "US (QWERTY)", "English — United States"),
            new KeyboardOption("00004009", "India", "English — India"),
            new KeyboardOption("00000809", "United Kingdom", "English — UK"),
            new KeyboardOption("00000407", "German (QWERTZ)", "Deutsch — Germany"),
            new KeyboardOption("0000040c", "French (AZERTY)", "Français — France"),
            new KeyboardOption("00000c0a", "Spanish", "Español — Spain"),
            new KeyboardOption("00000416", "Portuguese (ABNT2)", "Português — Brazil"),
            new KeyboardOption("00000419", "Russian", "Русский"),
            new KeyboardOption("00000411", "Japanese", "日本語 (JP)"),
            new KeyboardOption("00000804", "Chinese (Simplified)", "简体中文"),
            new KeyboardOption("00000401", "Arabic (101)", "العربية"),
            new KeyboardOption("0000040d", "Hebrew", "עברית")
    };

    private WindowsOobePrefs() {}

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isCompleted(Context ctx) {
        return prefs(ctx).getBoolean(KEY_COMPLETED, false);
    }

    public static boolean isDeferred(Context ctx) {
        return prefs(ctx).getBoolean(KEY_DEFERRED, false);
    }

    public static long getCompletedAt(Context ctx) {
        return prefs(ctx).getLong(KEY_COMPLETED_AT, 0L);
    }

    public static String getRegionCode(Context ctx) {
        String saved = prefs(ctx).getString(KEY_REGION, "");
        return saved.isEmpty() ? detectDefaultRegion().code : saved;
    }

    public static String getTimezoneId(Context ctx) {
        String saved = prefs(ctx).getString(KEY_TIMEZONE, "");
        return saved.isEmpty() ? detectDefaultRegion().timezoneId : saved;
    }

    public static String getKeyboardKlid(Context ctx) {
        String saved = prefs(ctx).getString(KEY_KEYBOARD_KLID, "");
        return saved.isEmpty() ? detectDefaultKeyboardKlid() : saved;
    }

    public static String getAccountMode(Context ctx) {
        return prefs(ctx).getString(KEY_ACCOUNT_MODE, ACCOUNT_MODE_LOCAL_A);
    }

    public static String getPcLabel(Context ctx) {
        String saved = prefs(ctx).getString(KEY_PC_LABEL, "");
        return saved.isEmpty() ? "PC User" : saved;
    }

    /** Safe Start Menu display username passed via POCKETPCX_USERNAME to libpocketnt.so. */
    public static String getDisplayUsername(Context ctx) {
        return sanitizeLabel(getPcLabel(ctx));
    }

    public static boolean isAutoUpdateEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_PRIV_AUTO_UPDATE, true);
    }

    public static boolean isLocalLogsEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_PRIV_LOCAL_LOGS, true);
    }

    public static boolean isClipboardHistoryEnabled(Context ctx) {
        return prefs(ctx).getBoolean(KEY_PRIV_CLIPBOARD, true);
    }

    public static String computeRootfsFingerprint(File rootfsDir) {
        if (rootfsDir == null) return "";
        File ntdll = new File(rootfsDir, "Windows/System32/ntdll.dll");
        if (!ntdll.isFile()) return "";
        return ntdll.length() + ":" + ntdll.lastModified();
    }

    /**
     * Marks a fresh Mode A Windows installation as needing OOBE on next launch.
     * Existing user files and folders inside C:\Users are never deleted.
     */
    public static void markFreshInstallPending(Context ctx) {
        prefs(ctx).edit()
                .putBoolean(KEY_COMPLETED, false)
                .putBoolean(KEY_DEFERRED, false)
                .putString(KEY_ROOTFS_FP, "")
                .apply();
    }

    /** Defers OOBE without losing the setup status indicator in Home/Settings. */
    public static void markDeferred(Context ctx) {
        prefs(ctx).edit().putBoolean(KEY_DEFERRED, true).apply();
    }

    /** Persists all non-credential OOBE choices and marks setup complete. */
    public static void saveAndComplete(Context ctx, String regionCode, String timezoneId,
                                       String keyboardKlid, String accountMode, String pcLabel,
                                       boolean autoUpdate, boolean localLogs, boolean clipboardHistory) {
        String safeLabel = sanitizeLabel(pcLabel);
        String safeMode = ACCOUNT_MODE_MS_B.equals(accountMode) ? ACCOUNT_MODE_MS_B : ACCOUNT_MODE_LOCAL_A;
        String safeTz = isValidTimezoneId(timezoneId) ? timezoneId : detectDefaultRegion().timezoneId;
        String safeKlid = isValidKlid(keyboardKlid) ? keyboardKlid : "00000409";
        String fp = computeRootfsFingerprint(SandboxPaths.rootfsDir(ctx));

        prefs(ctx).edit()
                .putBoolean(KEY_COMPLETED, true)
                .putBoolean(KEY_DEFERRED, false)
                .putLong(KEY_COMPLETED_AT, System.currentTimeMillis())
                .putString(KEY_ROOTFS_FP, fp)
                .putString(KEY_REGION, regionCode != null ? regionCode : "US")
                .putString(KEY_TIMEZONE, safeTz)
                .putString(KEY_KEYBOARD_KLID, safeKlid)
                .putString(KEY_ACCOUNT_MODE, safeMode)
                .putString(KEY_PC_LABEL, safeLabel)
                .putBoolean(KEY_PRIV_AUTO_UPDATE, autoUpdate)
                .putBoolean(KEY_PRIV_LOCAL_LOGS, localLogs)
                .putBoolean(KEY_PRIV_CLIPBOARD, clipboardHistory)
                .apply();
    }

    /**
     * Returns true when a fresh Windows installation has not yet completed OOBE.
     * Always returns false once completed (survives APK updates cleanly).
     */
    public static boolean shouldShowForFreshLaunch(Context ctx) {
        return !isCompleted(ctx) && !isDeferred(ctx);
    }

    public static String getSetupStatusBadge(Context ctx) {
        if (isCompleted(ctx)) return "SETUP OK";
        if (isDeferred(ctx)) return "SETUP LATER";
        return "FIRST SETUP";
    }

    public static String sanitizeLabel(String raw) {
        if (raw == null) return "PC User";
        String cleaned = raw.replaceAll("[^A-Za-z0-9 ._\\-]", "").trim();
        if (cleaned.length() > 24) cleaned = cleaned.substring(0, 24).trim();
        return cleaned.isEmpty() ? "PC User" : cleaned;
    }

    public static boolean isValidTimezoneId(String tz) {
        if (tz == null || tz.trim().isEmpty()) return false;
        for (RegionOption r : REGIONS) {
            if (r.timezoneId.equals(tz)) return true;
        }
        return false;
    }

    public static boolean isValidKlid(String klid) {
        if (klid == null || klid.length() != 8) return false;
        for (KeyboardOption k : KEYBOARDS) {
            if (k.klid.equalsIgnoreCase(klid)) return true;
        }
        return false;
    }

    public static RegionOption findRegion(String code) {
        if (code != null) {
            for (RegionOption r : REGIONS) {
                if (r.code.equals(code)) return r;
            }
        }
        return detectDefaultRegion();
    }

    public static KeyboardOption findKeyboard(String klid) {
        if (klid != null) {
            for (KeyboardOption k : KEYBOARDS) {
                if (k.klid.equalsIgnoreCase(klid)) return k;
            }
        }
        return KEYBOARDS[0];
    }

    public static RegionOption detectDefaultRegion() {
        String tz = TimeZone.getDefault().getID();
        for (RegionOption r : REGIONS) {
            if (r.timezoneId.equalsIgnoreCase(tz)) return r;
        }
        String country = Locale.getDefault().getCountry();
        if (country != null && !country.isEmpty()) {
            for (RegionOption r : REGIONS) {
                if (r.code.equalsIgnoreCase(country)) return r;
            }
        }
        return REGIONS[1]; // United States fallback
    }

    public static String detectDefaultKeyboardKlid() {
        String country = Locale.getDefault().getCountry();
        if ("IN".equalsIgnoreCase(country)) return "00004009";
        if ("GB".equalsIgnoreCase(country)) return "00000809";
        if ("DE".equalsIgnoreCase(country)) return "00000407";
        if ("FR".equalsIgnoreCase(country)) return "0000040c";
        if ("ES".equalsIgnoreCase(country)) return "00000c0a";
        if ("BR".equalsIgnoreCase(country)) return "00000416";
        if ("RU".equalsIgnoreCase(country)) return "00000419";
        if ("JP".equalsIgnoreCase(country)) return "00000411";
        if ("CN".equalsIgnoreCase(country)) return "00000804";
        if ("IL".equalsIgnoreCase(country)) return "0000040d";
        return "00000409";
    }

    /**
     * Scans the actual Mode A Windows C:\Users directory on disk (zero fabricated profiles).
     */
    public static List<UserProfileInfo> inspectModeAProfiles(File rootfsDir) {
        List<UserProfileInfo> out = new ArrayList<>();
        if (rootfsDir == null) return out;
        File usersDir = new File(rootfsDir, "Users");
        if (!usersDir.isDirectory()) return out;
        File[] children = usersDir.listFiles();
        if (children == null) return out;
        Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File child : children) {
            if (!child.isDirectory()) continue;
            String lower = child.getName().toLowerCase(Locale.US);
            if (SYSTEM_USER_DIRS.contains(lower)) continue;
            boolean hasDesk = new File(child, "Desktop").isDirectory();
            boolean hasDocs = new File(child, "Documents").isDirectory();
            boolean hasDown = new File(child, "Downloads").isDirectory();
            boolean hasPics = new File(child, "Pictures").isDirectory();
            boolean hasAppData = new File(child, "AppData").isDirectory();
            long size = boundedDirSize(child, 1500);
            boolean isPrimary = "user".equalsIgnoreCase(child.getName());
            out.add(new UserProfileInfo(
                    child.getName(),
                    "C:\\Users\\" + child.getName(),
                    child,
                    size,
                    hasDesk, hasDocs, hasDown, hasPics, hasAppData,
                    isPrimary
            ));
        }
        return out;
    }

    private static long boundedDirSize(File dir, int maxFiles) {
        int[] count = {0};
        return walkSize(dir, count, maxFiles);
    }

    private static long walkSize(File f, int[] count, int maxFiles) {
        if (f == null || count[0] >= maxFiles) return 0L;
        if (f.isFile()) {
            count[0]++;
            return f.length();
        }
        File[] list = f.listFiles();
        if (list == null) return 0L;
        long total = 0L;
        for (File c : list) {
            total += walkSize(c, count, maxFiles);
            if (count[0] >= maxFiles) break;
        }
        return total;
    }
}
