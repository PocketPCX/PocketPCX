package com.pocketpcx.desktop.sound;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import com.pocketpcx.desktop.security.SandboxPaths;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Audio engine inspecting Android audio devices, volume, BT/mic readiness, and libpntsound.so. */
public final class SoundEngine {
    private SoundEngine() {}

    public static boolean hasSoundDaemon(Context ctx) {
        File f = SandboxPaths.nativeBin(ctx, "libpntsound.so");
        return f.exists() && f.canExecute();
    }

    public static boolean hasMicPermission(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    public static int getMediaVolumePercent(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return 0;
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        return Math.round(100f * cur / max);
    }

    public static void setMediaVolumePercent(Context ctx, int pct) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        int target = Math.max(0, Math.min(max, Math.round(max * (pct / 100f))));
        am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
    }

    public static List<String> listOutputDevices(Context ctx) {
        List<String> out = new ArrayList<>();
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return out;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            String type;
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER: type = "Built-in Speaker"; break;
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES: type = "Wired Headphones"; break;
                case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
                case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: type = "Bluetooth Audio"; break;
                case AudioDeviceInfo.TYPE_USB_DEVICE:
                case AudioDeviceInfo.TYPE_USB_HEADSET: type = "USB Audio"; break;
                case AudioDeviceInfo.TYPE_HDMI: type = "HDMI Audio"; break;
                default: type = "Audio Output #" + d.getType(); break;
            }
            String name = d.getProductName() != null ? d.getProductName().toString() : "";
            out.add(name.isEmpty() ? type : type + " (" + name + ")");
        }
        return out;
    }
}
