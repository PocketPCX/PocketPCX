package com.pocketpcx.desktop.setup;

import java.util.ArrayList;
import java.util.List;

/**
 * Verified catalog of OFFICIAL OS installation media and download portals.
 * - Windows 11 26H2 ARM64 & x64 ESDs come directly from Microsoft's official CDN
 *   (dl.delivery.mp.microsoft.com) with exact byte lengths and SHA-256 checksums.
 * - Windows 10 & Windows 11 ISO portal links open official Microsoft pages in the built-in browser.
 * - Windows 12 is honestly marked as NOT officially released by Microsoft (as of Dec 2026).
 * - Zero piracy, zero unofficial mirrors, zero pre-bundled copyrighted files.
 */
public final class OsImageCatalog {
    public enum Kind {
        DIRECT_ESD_MODE_A,   // Direct Microsoft CDN ESD -> Mode A libpntsetup.so
        DIRECT_ESD_MODE_B,   // Direct Microsoft CDN ESD (x64) -> Mode B / reference
        DIRECT_ISO_MODE_B,   // Free open-source direct ISO -> Mode B QEMU
        OFFICIAL_PORTAL,     // Official Microsoft download portal (dynamic token/browser)
        UNRELEASED_INFO      // Honest status entry (Windows 12)
    }

    public static final class Entry {
        public final String id;
        public final String title;
        public final String subtitle;
        public final String arch;
        public final String language;
        public final String fileName;
        public final String url;
        public final long sizeBytes;
        public final String sha256;
        public final Kind kind;
        public final boolean recommended;
        public final String note;

        public Entry(String id, String title, String subtitle, String arch, String language,
                     String fileName, String url, long sizeBytes, String sha256,
                     Kind kind, boolean recommended, String note) {
            this.id = id; this.title = title; this.subtitle = subtitle; this.arch = arch;
            this.language = language; this.fileName = fileName; this.url = url;
            this.sizeBytes = sizeBytes; this.sha256 = sha256; this.kind = kind;
            this.recommended = recommended; this.note = note;
        }
    }

    private static final String MS_CDN = "http://dl.delivery.mp.microsoft.com/filestreamingservice/files/";
    private static final String B_ARM64 = "26300.10251.261209-2346.26h2_ge_release_svc_refresh_CLIENTCONSUMER_RET_A64FRE_";
    private static final String B_X64   = "26300.10251.261209-2346.26h2_ge_release_svc_refresh_CLIENTCONSUMER_RET_x64FRE_";

    private OsImageCatalog() {}

    public static List<Entry> win11Arm64Esds() {
        List<Entry> list = new ArrayList<>();
        list.add(arm("en", "English (US)", "a59019b7-e04b-4a43-8182-4b30dbd9e1f2", "en-us", 6439436127L,
                "72a1aa95966f4b077f97a048dcdbdc09166a9bb0b8a43effd384f3976783c77a", true));
        list.add(arm("zh", "简体中文 (Chinese Simplified)", "46ffa33a-ee7f-4ca7-83c8-1505e8816c76", "zh-cn", 6661209114L,
                "b67c917daca0104ec1c01e35048f569026539d7f4ed082997d9200b7b055a795", false));
        list.add(arm("de", "Deutsch (German)", "a5341bd8-e05a-461c-931a-7191a97b8cff", "de-de", 6469342677L,
                "f3edbd771e9999ba9ad546b6f67d8064c3f1275866fad9bdcbcd770a0b09d082", false));
        list.add(arm("es", "Español (Spanish)", "c28d1a93-6df8-48e5-b904-a8d0d7d6aa4f", "es-es", 6472373109L,
                "ac16534403a3ffd83823090d0eed03b4f7db6ee8ea6d0fe9c90bb344603a97ac", false));
        list.add(arm("fr", "Français (French)", "5957d0b6-ace4-4fb7-91d8-030be41ec3dc", "fr-fr", 6489542634L,
                "a5df3a17177b51e7448dd14daa98b5a2e471bd10355f49e9c50106ebb4e72323", false));
        list.add(arm("ja", "日本語 (Japanese)", "bafa0a96-ff13-47cd-bc61-bae4222b259c", "ja-jp", 6563094951L,
                "03da463568f6b75b148de76ea78956222dcb8ad4bffd6c3e7d9118537a699f95", false));
        list.add(arm("ko", "한국어 (Korean)", "9c068c8a-3956-42f8-a3cd-fdcab3b80e42", "ko-kr", 6378238619L,
                "23a47a31e87698c77409a1d4f1fa5d564be7099dc898ad6e6e3cd630301ae62c", false));
        list.add(arm("ru", "Русский (Russian)", "be2c279f-ab4e-424e-8e25-4267630d575b", "ru-ru", 6404653397L,
                "d9d61be7bc21bfd3150a61bbbaf0207acd4320783191d7ae966bb611f0c8cee4", false));
        list.add(arm("ar", "العربية (Arabic)", "de43fd8e-d02d-4b22-be2e-6fa35c8bc643", "ar-sa", 6404823326L,
                "718d317583ab6503a5bb588c8a299886cc4dc0e3358687e8f08dc6d822d994b6", false));
        list.add(arm("pt", "Português (Brasil)", "a88db6c5-2f70-4f5e-8d0f-ac2d045622e4", "pt-br", 6418435708L,
                "703d180e7926c5f8925437f409908ed5168343c4369187a2a384d568e7796f4b", false));
        list.add(arm("it", "Italiano (Italian)", "b493fa05-4ff4-48d3-8b3c-c64d9caabaf0", "it-it", 6374838915L,
                "5ec780825ed3d7b1380c446d849beb4ace7f30486cdb645ff1c678322e99c582", false));
        list.add(arm("tr", "Türkçe (Turkish)", "79dc69d6-8580-4965-b023-f091077d6696", "tr-tr", 6351591531L,
                "a89b36e5f53dbf3a81fa53f565be3b677870065ec876894d2a651bdb7cfe4896", false));
        list.add(arm("pl", "Polski (Polish)", "1cfacdf1-461a-46dc-85e5-3525163417a0", "pl-pl", 6369858361L,
                "65fbe204df1e8ae1a985dc5d989757803cbfbac5c073ada3e1bf1a1a7d8c23c4", false));
        list.add(arm("uk", "Українська (Ukrainian)", "9d89dfaf-70d5-461e-b036-18877d0acb77", "uk-ua", 6338432100L,
                "eaa6eeb71b622603cbf01f8aa12fe6e94c74a848b26137a08ce9ca955300adb3", false));
        list.add(arm("th", "ไทย (Thai)", "2a1acf89-fc64-4fcf-a79d-6752d9fc0dd5", "th-th", 6351661769L,
                "f66209077f76c5a3bc8bffffb0e2a4bf5f677ef52e0ff93580c6ebbe1fd63bd0", false));
        list.add(arm("nl", "Nederlands (Dutch)", "221af3d8-60f4-4b57-ab72-0d2ac96f2302", "nl-nl", 6336109980L,
                "cfc6595e4ca10a4e924056151dc30236b07361fc2a5505eb24ec4515656740b8", false));
        list.add(arm("cs", "Čeština (Czech)", "d92b1ee1-4bbe-4281-b9b6-004e64028c81", "cs-cz", 6340174013L,
                "e974ab13e42a1ede215644d3866fb3496e52dc906269337e0bc3b2af6393d08e", false));
        list.add(arm("ro", "Română (Romanian)", "bad3e093-79e6-4e07-bb73-f28bc27b1e5f", "ro-ro", 6292128484L,
                "33364f7b034f7ea403fd6fd42314ff755196d8c352dfa008063e2d08ce4857be", false));
        list.add(arm("zh-Hant", "繁體中文 (Chinese Traditional)", "b5ffe614-0f60-46e5-9374-e6ebfe4873c2", "zh-tw", 6558194981L,
                "982b22a43059c6800b8026e8b1ca1942b3a97663843d2fab0ee23151b690e757", false));
        return list;
    }

    public static List<Entry> othersAndPortals() {
        List<Entry> list = new ArrayList<>();
        // Direct official Microsoft Windows 11 26H2 x64 ESD (Mode B / PC)
        list.add(new Entry("win11-x64-en", "Windows 11 26H2 (x64 ESD)",
                "Official Microsoft CDN • English (US) • For x64 PC / Reference",
                "x64", "English (US)", "Windows11-26H2-x64-en-us.esd",
                MS_CDN + "f426e8f6-75bf-45ff-9a27-57e3abdaecf4/" + B_X64 + "en-us.esd",
                6602654831L, "54a32bd227eb029767a100f1119b425183ca0a4b9825bc0417d151a0545eec95",
                Kind.DIRECT_ESD_MODE_B, false,
                "x64 ESD requires conversion or Mode B x86_64 virtualization (very slow on phone). Prefer Windows 11 ARM64 for phones."));

        // Official Microsoft Windows 11 ARM64 ISO portal
        list.add(new Entry("portal-win11-arm64", "Windows 11 ARM64 ISO (Official Portal)",
                "microsoft.com • Multi-edition bootable ISO (~5.2 GB)",
                "ARM64", "All Languages", "Win11_Arm64.iso",
                "https://www.microsoft.com/en-us/software-download/windows11arm64",
                0L, "", Kind.OFFICIAL_PORTAL, false,
                "Opens Microsoft's official download page in the built-in browser. Links expire in 24h."));

        // Official Microsoft Windows 10 ISO portal
        list.add(new Entry("portal-win10", "Windows 10",
                "Official Microsoft ISO • x64 / x86 • Uses Mode B (QEMU)",
                "x64 / x86", "All Languages", "Win10.iso",
                "https://www.microsoft.com/en-us/software-download/windows10ISO",
                0L, "", Kind.OFFICIAL_PORTAL, false,
                "Microsoft does not offer a permanent direct Windows 10 ESD/ARM64 link to consumers. Open the official Microsoft portal to generate a temporary 24h ISO download link, then import the ISO here for Mode B (QEMU x86_64). Requires your own Windows license."));

        // Honest Windows 9 Status (never released by Microsoft)
        list.add(new Entry("win9-status", "Windows 9",
                "Never released by Microsoft (skipped from 8.1 to 10 in 2015)",
                "N/A", "N/A", "",
                "", 0L, "", Kind.UNRELEASED_INFO, false,
                "Microsoft never released Windows 9. They jumped directly from Windows 8.1 to Windows 10 in 2015. Avoid any website claiming to offer a 'Windows 9 ISO' — those files are fake or unsafe."));

        // Windows 8.1 (End of Support Jan 2023; Microsoft removed public ISO download)
        list.add(new Entry("win81-import", "Windows 8.1",
                "End of Support (Jan 2023) • Import your own legal ISO • Mode B (QEMU)",
                "x64 / x86", "Any", "Win8.1.iso",
                "", 0L, "", Kind.OFFICIAL_PORTAL, false,
                "Windows 8.1 reached End of Support on January 10, 2023, and Microsoft no longer provides public ISO downloads. If you already have your own legal Windows 8.1 ISO file, tap 'Import ISO / ESD' to boot it via Mode B (QEMU)."));

        // Official Windows 12 Honest Status
        list.add(new Entry("win12-status", "Windows 12 — Not Released Yet",
                "Microsoft has NOT announced or released Windows 12 (as of Dec 2026)",
                "N/A", "N/A", "",
                "", 0L, "", Kind.UNRELEASED_INFO, false,
                "WARNING: No official Windows 12 ISO or ESD exists. Avoid third-party sites claiming 'Windows 12 ISO download' — they are fake, modified, or unsafe. Use official Windows 11 26H2 ARM64 above instead."));

        // Official Kali Linux ARM64 NetInst ISO (Mode B QEMU — real Linux root inside VM)
        list.add(new Entry("kali-arm64", "Kali Linux 2026.4 ARM64 (NetInst)",
                "Official cdimage.kali.org • 583 MB ISO • Real Linux root (sudo su) in QEMU",
                "ARM64", "Multi-Language", "kali-linux-2026.4-installer-netinst-arm64.iso",
                "https://cdimage.kali.org/current/kali-linux-2026.4-installer-netinst-arm64.iso",
                611627008L, "7093eb60074304067c3e50a0b44dfea146970846b055355d9ed3348d7c266eda",
                Kind.DIRECT_ISO_MODE_B, false,
                "Official Kali Linux ARM64 NetInstaller (verified SHA-256). Runs inside Mode B (QEMU 9.2.0) with full isolated Linux root (sudo su) — no phone root needed.\n\nTips:\n• Create a 16–20 GB dynamic QCOW2 disk in Disk Manager first.\n• Requires internet during install to download selected Kali tools.\n• Note: Phone Wi-Fi monitor mode & USB passthrough are not supported inside QEMU user-mode NAT. Use only for legal learning and authorized testing."));

        // Free & Open-Source direct ISO for Mode B (fast test!)
        list.add(new Entry("alpine-arm64", "Alpine Linux 3.21 ARM64",
                "Official dl-cdn.alpinelinux.org • Fast 75 MB ISO • Free & Open Source",
                "ARM64", "English", "alpine-virt-3.21.0-aarch64.iso",
                "https://dl-cdn.alpinelinux.org/alpine/v3.21/releases/aarch64/alpine-virt-3.21.0-aarch64.iso",
                78817280L, "", Kind.DIRECT_ISO_MODE_B, false,
                "Lightweight official ISO (75.2 MB) to test Mode B QEMU ARM64 boot quickly without downloading 6+ GB."));

        // ReactOS (open-source Windows-compatible OS)
        list.add(new Entry("reactos-portal", "ReactOS 0.4.15 (Windows-Compatible)",
                "Official reactos.org • Free & Open Source NT-design OS",
                "x86", "English", "ReactOS-0.4.15.iso",
                "https://reactos.org/download/",
                0L, "", Kind.OFFICIAL_PORTAL, false,
                "Open-source Windows-compatible OS for testing Mode B (QEMU)."));
        return list;
    }

    private static Entry arm(String lang, String label, String uuid, String culture, long size, String sha256, boolean rec) {
        return new Entry(
                "win11-arm64-" + lang,
                "Windows 11 26H2 ARM64 — " + label,
                "Official Microsoft Server • Direct Resumable ESD • Mode A Native + Prism x64/x86",
                "ARM64", label,
                "Windows11-26H2-Arm64-" + culture + ".esd",
                MS_CDN + uuid + "/" + B_ARM64 + culture + ".esd",
                size, sha256,
                Kind.DIRECT_ESD_MODE_A, rec,
                "Verified exact SHA-256 checksum. Requires ~14 GB free space total (6.4 GB download + extracted C: drive) and a valid Windows 11 license.");
    }
}
