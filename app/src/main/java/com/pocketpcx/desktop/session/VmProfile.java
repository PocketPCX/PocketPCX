package com.pocketpcx.desktop.session;

import android.app.ActivityManager;
import android.content.Context;
import com.pocketpcx.desktop.security.SandboxPaths;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Persistent virtual PC hardware profile with strict Android RAM guardrails. */
public final class VmProfile {
    public String id;
    public String name;
    public String engineMode;     // "MODE_A_POCKETNT" or "MODE_B_QEMU"
    public String guestArch;      // "arm64" or "x86_64"
    public String preset;         // "BATTERY", "BALANCED", "PERFORMANCE", "MAX"
    public int cpuCores;
    public int ramMb;
    public String firmware;       // "SEABIOS", "UEFI_OVMF", "UEFI_AAVMF"
    public String diskPath;
    public String isoPath;
    public String displayRes;     // "1280x720", "1600x900", "1920x1080"
    public String graphicsMode;   // "AUTO", "HARDWARE", "SOFTWARE"
    public String soundDevice;    // "aaudio", "hda", "ac97", "sb16", "none"
    public String netDevice;      // "socket", "virtio-net", "e1000", "none"
    public int targetFps;
    public long createdAt;

    public static long safeMaxRamMb(Context ctx) {
        ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) return 1024;
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        long totalMb = mi.totalMem / (1024L * 1024L);
        // Reserve at least 35% (min 1536 MB on 4GB+ devices) for Android OS + compositor + foreground service.
        long reserve = Math.max(totalMb * 35 / 100, totalMb >= 4096 ? 1536 : 1024);
        long safe = totalMb - reserve;
        return Math.max(512, Math.min(safe, 8192));
    }

    public static int clampSafeRam(Context ctx, int requestedMb) {
        int safe = (int) safeMaxRamMb(ctx);
        return Math.max(512, Math.min(requestedMb, safe));
    }

    public static VmProfile createDefault(Context ctx, String name, String engineMode, String preset) {
        VmProfile p = new VmProfile();
        p.id = UUID.randomUUID().toString().substring(0, 8);
        p.name = name;
        p.engineMode = engineMode;
        p.guestArch = "MODE_A_POCKETNT".equals(engineMode) ? "arm64" : "x86_64";
        p.preset = preset;
        int hostCores = Math.max(1, Runtime.getRuntime().availableProcessors());
        switch (preset) {
            case "BATTERY":
                p.cpuCores = Math.max(1, Math.min(2, hostCores));
                p.ramMb = clampSafeRam(ctx, 1024);
                p.displayRes = "1280x720";
                p.targetFps = 30;
                break;
            case "PERFORMANCE":
                p.cpuCores = Math.max(1, Math.min(6, hostCores));
                p.ramMb = clampSafeRam(ctx, 4096);
                p.displayRes = "1920x1080";
                p.targetFps = 60;
                break;
            case "MAX":
                p.cpuCores = hostCores;
                p.ramMb = clampSafeRam(ctx, 8192);
                p.displayRes = "1920x1080";
                p.targetFps = 60;
                break;
            default:
                p.cpuCores = Math.max(1, Math.min(4, hostCores));
                p.ramMb = clampSafeRam(ctx, 2048);
                p.displayRes = "1280x720";
                p.targetFps = 60;
                break;
        }
        p.firmware = "arm64".equals(p.guestArch) ? "UEFI_AAVMF" : "SEABIOS";
        p.diskPath = "";
        p.isoPath = "";
        p.graphicsMode = "AUTO";
        p.soundDevice = "MODE_A_POCKETNT".equals(engineMode) ? "aaudio" : "hda";
        p.netDevice = "MODE_A_POCKETNT".equals(engineMode) ? "socket" : "e1000";
        p.createdAt = System.currentTimeMillis();
        return p;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id); o.put("name", name); o.put("engineMode", engineMode);
            o.put("guestArch", guestArch); o.put("preset", preset);
            o.put("cpuCores", cpuCores); o.put("ramMb", ramMb);
            o.put("firmware", firmware); o.put("diskPath", diskPath);
            o.put("isoPath", isoPath); o.put("displayRes", displayRes);
            o.put("graphicsMode", graphicsMode); o.put("soundDevice", soundDevice);
            o.put("netDevice", netDevice); o.put("targetFps", targetFps);
            o.put("createdAt", createdAt);
        } catch (Throwable ignored) {}
        return o;
    }

    public static VmProfile fromJson(JSONObject o) {
        VmProfile p = new VmProfile();
        p.id = o.optString("id", "default");
        p.name = o.optString("name", "PocketPCX");
        p.engineMode = o.optString("engineMode", "MODE_A_POCKETNT");
        p.guestArch = o.optString("guestArch", "arm64");
        p.preset = o.optString("preset", "BALANCED");
        p.cpuCores = Math.max(1, o.optInt("cpuCores", 2));
        p.ramMb = Math.max(512, o.optInt("ramMb", 2048));
        String fw = o.optString("firmware", "SEABIOS");
        boolean isArm = p.guestArch.contains("arm64") || p.guestArch.contains("aarch64");
        if (isArm) fw = "UEFI_AAVMF";
        else if ("UEFI_AAVMF".equals(fw)) fw = "SEABIOS";
        p.firmware = fw;
        p.diskPath = o.optString("diskPath", "");
        p.isoPath = o.optString("isoPath", "");
        p.displayRes = o.optString("displayRes", "1280x720");
        p.graphicsMode = o.optString("graphicsMode", "AUTO");
        p.soundDevice = o.optString("soundDevice", "aaudio");
        p.netDevice = o.optString("netDevice", isArm ? "virtio-net" : "e1000");
        p.targetFps = Math.max(15, o.optInt("targetFps", 60));
        p.createdAt = o.optLong("createdAt", System.currentTimeMillis());
        return p;
    }

    private static File storeFile(Context ctx) {
        return new File(SandboxPaths.machinesDir(ctx), "profiles.json");
    }

    public static List<VmProfile> loadAll(Context ctx) {
        List<VmProfile> list = new ArrayList<>();
        File f = storeFile(ctx);
        if (!f.exists()) {
            VmProfile a = createDefault(ctx, "Windows 11 Desktop (Mode A)", "MODE_A_POCKETNT", "BALANCED");
            VmProfile b = createDefault(ctx, "Virtual PC (Mode B - QEMU)", "MODE_B_QEMU", "BALANCED");
            list.add(a);
            list.add(b);
            saveAll(ctx, list);
            return list;
        }
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) f.length()];
            int n = in.read(data);
            if (n > 0) {
                JSONArray arr = new JSONArray(new String(data, 0, n, StandardCharsets.UTF_8));
                for (int i = 0; i < arr.length(); i++) {
                    list.add(fromJson(arr.getJSONObject(i)));
                }
            }
        } catch (Throwable ignored) {}
        return list;
    }

    public static void saveAll(Context ctx, List<VmProfile> list) {
        try {
            JSONArray arr = new JSONArray();
            for (VmProfile p : list) arr.put(p.toJson());
            try (FileOutputStream out = new FileOutputStream(storeFile(ctx))) {
                out.write(arr.toString(2).getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) {}
    }

    public static void upsert(Context ctx, VmProfile profile) {
        List<VmProfile> list = loadAll(ctx);
        boolean found = false;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(profile.id)) {
                list.set(i, profile);
                found = true;
                break;
            }
        }
        if (!found) list.add(profile);
        saveAll(ctx, list);
    }
}
