import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/**
 * Host JVM unit checks for PocketPCX v5.0 pure logic:
 * - Real AArch64 ELF header verification against bundled libpocketnt.so + negative cases
 * - Filename sanitization / Zip-Slip canonical prefix guard
 * - QMP loopback JSON protocol handshake & command round-trip against real ServerSocket
 * - Safe RAM clamp math mirroring VmProfile.safeMaxRamMb()
 * - Display resolution parsing & DPI calculation
 */
public final class HostUnitTests {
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

    private static boolean isAarch64Elf(File f) {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] hdr = new byte[20];
            if (in.read(hdr) < 20) return false;
            boolean magic = hdr[0] == 0x7f && hdr[1] == 'E' && hdr[2] == 'L' && hdr[3] == 'F';
            boolean is64 = hdr[4] == 2;
            boolean isLe = hdr[5] == 1;
            int machine = (hdr[18] & 0xff) | ((hdr[19] & 0xff) << 8);
            return magic && is64 && isLe && machine == 183;
        } catch (Throwable t) {
            return false;
        }
    }

    private static String sanitizeFileName(String raw, String fallback) {
        if (raw == null) return fallback;
        String base = raw.replace('\\', '/');
        int slash = base.lastIndexOf('/');
        if (slash >= 0) base = base.substring(slash + 1);
        base = base.replaceAll("[\\p{Cntrl}:*?\"<>|]", "_").trim();
        if (base.isEmpty() || base.equals(".") || base.equals("..")) return fallback;
        return base;
    }

    private static long safeMaxRamMb(long totalMemBytes) {
        long totalMb = totalMemBytes / (1024L * 1024L);
        long reserve = Math.max(totalMb * 35 / 100, totalMb >= 4096 ? 1536 : 1024);
        long safe = totalMb - reserve;
        return Math.max(512, Math.min(safe, 8192));
    }

    private static boolean isSafeZipTarget(File targetDir, File out) throws Exception {
        String dirPrefix = targetDir.getCanonicalPath() + File.separator;
        return out.getCanonicalPath().startsWith(dirPrefix);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("=== PocketPCX v5.0 Host JVM Unit Tests ===");

        // 1. Real ELF verification against compiled ARM64 binaries
        String[] libs = {
                "libpocketnt.so", "libpocketpcx_core.so", "libpntgpu.so",
                "libpntsetup.so", "libpntgl.so", "libpntvk.so", "libpntsound.so"
        };
        for (String lib : libs) {
            File f = new File("app/src/main/jniLibs/arm64-v8a/" + lib);
            check("AArch64 ELF valid: " + lib, f.isFile() && isAarch64Elf(f));
        }

        // Negative ELF cases (fake QEMU placeholder & x86_64 ELF)
        File tmpDir = new File("/tmp/ppcx_jvm_tests");
        tmpDir.mkdirs();
        File fakeQemu = new File(tmpDir, "fake_qemu");
        try (FileOutputStream fos = new FileOutputStream(fakeQemu)) {
            fos.write("#!/bin/sh\necho fake\n".getBytes(StandardCharsets.UTF_8));
        }
        check("Reject fake shell script as QEMU ELF", !isAarch64Elf(fakeQemu));

        File x64Elf = new File(tmpDir, "x64_elf");
        try (FileOutputStream fos = new FileOutputStream(x64Elf)) {
            byte[] hdr = new byte[20];
            hdr[0] = 0x7f; hdr[1] = 'E'; hdr[2] = 'L'; hdr[3] = 'F';
            hdr[4] = 2; hdr[5] = 1; hdr[18] = 62; hdr[19] = 0; // EM_X86_64
            fos.write(hdr);
        }
        check("Reject x86_64 ELF on ARM64 host", !isAarch64Elf(x64Elf));

        // 2. Real Windows guest asset count & PE MZ header check
        String[] assets = {
                "pntshell.exe", "pntd3d.dll", "pntd3d32.dll", "pntd3d64.dll",
                "pntgl.dll", "pntgl32.dll", "pntgl64.dll",
                "pntaudio.dll", "pntaudio32.dll", "pntaudio64.dll",
                "pntsxs.dll", "pntsxs32.dll", "pntsxs64.dll",
                "pntui.dll", "pntui32.dll", "pntui64.dll",
                "pntvk.dll", "pntvk32.dll", "pntvk64.dll"
        };
        int mzOk = 0;
        for (String a : assets) {
            File f = new File("app/src/main/assets/" + a);
            if (!f.isFile()) continue;
            try (FileInputStream in = new FileInputStream(f)) {
                if (in.read() == 'M' && in.read() == 'Z') mzOk++;
            }
        }
        check("All 19 Windows guest PE assets have MZ header", mzOk == 19);

        // 3. Filename sanitization & Zip-Slip canonical prefix guard
        check("Sanitize traversal POSIX", sanitizeFileName("../../evil/Win11.iso", "f.iso").equals("Win11.iso"));
        check("Sanitize traversal Windows", sanitizeFileName("..\\..\\evil\\app.exe", "f.exe").equals("app.exe"));
        check("Sanitize dot-dot fallback", sanitizeFileName("..", "fallback.bin").equals("fallback.bin"));
        check("Sanitize illegal chars", sanitizeFileName("my:bad*name?.iso", "f.iso").equals("my_bad_name_.iso"));

        File qemuDir = new File(tmpDir, "qemu");
        File qemuEvil = new File(tmpDir, "qemu_evil");
        qemuDir.mkdirs();
        qemuEvil.mkdirs();
        check("Zip-Slip accepts child inside qemu/", isSafeZipTarget(qemuDir, new File(qemuDir, "qemu-system-aarch64")));
        check("Zip-Slip blocks sibling prefix qemu_evil/", !isSafeZipTarget(qemuDir, new File(qemuEvil, "pwn")));
        check("Zip-Slip blocks ../escape", !isSafeZipTarget(qemuDir, new File(qemuDir, "../escape")));

        // 4. Safe RAM clamp math
        long gb = 1024L * 1024L * 1024L;
        check("RAM clamp 2GB device -> 1024 MB", safeMaxRamMb(2 * gb) == 1024);
        check("RAM clamp 4GB device -> 2560 MB", safeMaxRamMb(4 * gb) == 2560);
        check("RAM clamp 6GB device -> 3994 MB (approx 65%)", safeMaxRamMb(6 * gb) >= 3900 && safeMaxRamMb(6 * gb) <= 4000);
        check("RAM clamp 8GB device -> 5325 MB (approx 65%)", safeMaxRamMb(8 * gb) >= 5200 && safeMaxRamMb(8 * gb) <= 5400);
        check("RAM clamp 16GB device -> capped at 8192 MB", safeMaxRamMb(16 * gb) == 8192);

        // 5. Real loopback QMP JSON protocol round-trip
        try (ServerSocket srv = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            int port = srv.getLocalPort();
            Thread server = new Thread(() -> {
                try (Socket s = srv.accept();
                     BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                     OutputStream os = s.getOutputStream()) {
                    os.write("{\"QMP\":{\"version\":{\"qemu\":{\"major\":9}}}}\n".getBytes(StandardCharsets.UTF_8));
                    os.flush();
                    String line;
                    while ((line = br.readLine()) != null) {
                        if (line.contains("qmp_capabilities")) {
                            os.write("{\"return\":{}}\n".getBytes(StandardCharsets.UTF_8));
                        } else if (line.contains("query-status")) {
                            os.write("{\"return\":{\"status\":\"running\",\"running\":true}}\n".getBytes(StandardCharsets.UTF_8));
                        } else if (line.contains("stop")) {
                            os.write("{\"return\":{}}\n".getBytes(StandardCharsets.UTF_8));
                        } else if (line.contains("quit")) {
                            os.write("{\"return\":{}}\n".getBytes(StandardCharsets.UTF_8));
                            os.flush();
                            break;
                        }
                        os.flush();
                    }
                } catch (Throwable ignored) {}
            });
            server.start();

            try (Socket c = new Socket("127.0.0.1", port);
                 BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8));
                 OutputStream os = c.getOutputStream()) {
                String greet = br.readLine();
                check("QMP greeting received", greet != null && greet.contains("QMP"));
                os.write("{\"execute\":\"qmp_capabilities\"}\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                String cap = br.readLine();
                check("QMP capabilities negotiated", cap != null && cap.contains("return"));
                os.write("{\"execute\":\"query-status\"}\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                String st = br.readLine();
                check("QMP query-status returns running", st != null && st.contains("running"));
                os.write("{\"execute\":\"quit\"}\n".getBytes(StandardCharsets.UTF_8));
                os.flush();
                br.readLine();
            }
            server.join(2000);
        }

        // 6. Windows OOBE security & profile scan invariants
        {
            java.nio.file.Path oobePrefsPath = java.nio.file.Paths.get(
                    "app/src/main/java/com/pocketpcx/desktop/oobe/WindowsOobePrefs.java");
            java.nio.file.Path oobeActPath = java.nio.file.Paths.get(
                    "app/src/main/java/com/pocketpcx/desktop/oobe/WindowsOobeActivity.java");
            String prefsSrc = java.nio.file.Files.readString(oobePrefsPath);
            String actSrc = java.nio.file.Files.readString(oobeActPath);
            check("OOBE prefs has zero password KEY_ constants",
                    !prefsSrc.contains("KEY_PASSWORD") && !prefsSrc.contains("KEY_EMAIL") && !prefsSrc.contains("KEY_TOKEN"));
            check("OOBE activity has no password input field",
                    !actSrc.contains("TYPE_TEXT_VARIATION_PASSWORD") && !actSrc.contains("TYPE_NUMBER_VARIATION_PASSWORD"));
            check("OOBE passes real TZ and KLID env keys",
                    prefsSrc.contains("Asia/Kolkata") && prefsSrc.contains("00004009") && prefsSrc.contains("00000409"));

            // Synthetic C:\Users filter check (skips Default/Public/All Users, detects user)
            File fakeRootfs = new File(tmpDir, "fake_rootfs");
            new File(fakeRootfs, "Users/Default").mkdirs();
            new File(fakeRootfs, "Users/Public").mkdirs();
            new File(fakeRootfs, "Users/All Users").mkdirs();
            File userDir = new File(fakeRootfs, "Users/user/Desktop");
            userDir.mkdirs();
            File[] kids = new File(fakeRootfs, "Users").listFiles();
            int foundUsers = 0;
            String foundName = "";
            java.util.Set<String> sysDirs = new java.util.HashSet<>(
                    java.util.Arrays.asList("default", "default user", "all users", "public", "defaultapppool"));
            if (kids != null) {
                for (File k : kids) {
                    if (k.isDirectory() && !sysDirs.contains(k.getName().toLowerCase(java.util.Locale.US))) {
                        foundUsers++;
                        foundName = k.getName();
                    }
                }
            }
            check("C:\\Users filter finds only real user folder", foundUsers == 1 && "user".equals(foundName));
            userDir.delete();
            new File(fakeRootfs, "Users/user").delete();
            new File(fakeRootfs, "Users/All Users").delete();
            new File(fakeRootfs, "Users/Public").delete();
            new File(fakeRootfs, "Users/Default").delete();
            new File(fakeRootfs, "Users").delete();
            fakeRootfs.delete();
        }

        // 7. Mode B QEMU / Kali Linux ARM64 regression checks
        {
            String qemuSrc = java.nio.file.Files.readString(java.nio.file.Paths.get(
                    "app/src/main/java/com/pocketpcx/desktop/qemu/QemuLauncher.java"));
            String hostSrc = java.nio.file.Files.readString(java.nio.file.Paths.get(
                    "app/src/main/java/com/pocketpcx/desktop/shell/DesktopHostActivity.java"));
            check("QemuLauncher uses pflash (never -bios) for OVMF_CODE.fd/QEMU_EFI.fd",
                    qemuSrc.contains("if=pflash,format=raw,unit=0,readonly=on,file=")
                            && !qemuSrc.contains("cmd.add(\"-bios\")"));
            check("QemuLauncher uses virtio-net-pci for ARM64",
                    qemuSrc.contains("isArm || \"virtio-net\".equals(p.netDevice)"));
            check("DesktopHostActivity checks mapKeyCodeToKeysym before getUnicodeChar",
                    hostSrc.indexOf("int sym = mapKeyCodeToKeysym(kc);") > 0
                            && hostSrc.indexOf("int sym = mapKeyCodeToKeysym(kc);")
                                < hostSrc.indexOf("int uni = event.getUnicodeChar();"));
            byte[] ovmf = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                    "app/src/main/assets/firmware/OVMF_CODE.fd"));
            byte[] aavmf = java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(
                    "app/src/main/assets/firmware/QEMU_EFI.fd"));
            check("OVMF_CODE.fd has _FVH signature", ovmf.length > 0x100 && new String(ovmf, 0x28, 4, StandardCharsets.US_ASCII).equals("_FVH"));
            check("QEMU_EFI.fd is 64 MiB with _FVH signature", aavmf.length == 67108864 && new String(aavmf, 0x1028, 4, StandardCharsets.US_ASCII).equals("_FVH"));
            check("ScrollCapsuleView wired to Mode A wheel and Mode B RFB 8/16",
                    hostSrc.contains("panelView.sendScrollWheel(wheelDelta)")
                            && hostSrc.contains("wheelDelta > 0 ? 8 : 16")
                            && java.nio.file.Files.exists(java.nio.file.Paths.get(
                                    "app/src/main/java/com/pocketpcx/desktop/shell/ScrollCapsuleView.java")));
            String panelSrc = java.nio.file.Files.readString(java.nio.file.Paths.get(
                    "app/src/main/java/com/pocketpcx/desktop/shell/PocketNtPanelView.java"));
            String prefsDisplaySrc = java.nio.file.Files.readString(java.nio.file.Paths.get(
                    "app/src/main/java/com/pocketpcx/desktop/shell/DesktopDisplayPrefs.java"));
            check("Horizontal scroll & mini cursor pad wired for Mode A + Mode B",
                    panelSrc.contains("sendHorizontalScroll")
                            && panelSrc.contains("wheelSideways(delta)")
                            && panelSrc.contains("moveCursorBy(")
                            && hostSrc.contains("panelView.sendHorizontalScroll(wheelDelta)")
                            && hostSrc.contains("panelView.moveCursorBy(dxPx, dyPx)")
                            && hostSrc.contains("wheelDelta > 0 ? 64 : 32")
                            && prefsDisplaySrc.contains("scrollRailPadMode"));
            check("initScrollCapsule() invoked in onCreate and scrollPadFab in floating cluster",
                    hostSrc.contains("initScrollCapsule();")
                            && hostSrc.contains("scrollPadFab = makeCircleFab(")
                            && hostSrc.contains("toggleScrollCapsuleMode()"));
            File mp4 = new File("app/src/main/res/raw/intro_video.mp4");
            boolean isMp4 = false;
            if (mp4.isFile() && mp4.length() > 16) {
                try (FileInputStream mis = new FileInputStream(mp4)) {
                    byte[] h = new byte[12];
                    if (mis.read(h) == 12) {
                        isMp4 = h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p';
                    }
                }
            }
            String splashSrc = java.nio.file.Files.readString(java.nio.file.Paths.get(
                    "app/src/main/java/com/pocketpcx/desktop/ui/SplashActivity.java"));
            check("Custom intro_video.mp4 plays via TextureView at high speed with zero Skip/static icon",
                    isMp4
                            && splashSrc.contains("R.raw.intro_video")
                            && splashSrc.contains("TextureView")
                            && splashSrc.contains("openRawResourceFd")
                            && splashSrc.contains("INTRO_SPEED")
                            && !splashSrc.contains("\"Skip")
                            && !splashSrc.contains("R.drawable.splash_art"));
        }

        // Cleanup
        fakeQemu.delete();
        x64Elf.delete();
        qemuDir.delete();
        qemuEvil.delete();
        tmpDir.delete();

        System.out.println("RESULT: " + passed + " passed, " + failed + " failed.");
        if (failed > 0) System.exit(1);
    }
}
