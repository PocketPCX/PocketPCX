package com.pocketpcx.desktop.shell;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;

/** Persistent local clipboard history (last 10 text items) for quick Phone ↔ Windows pasting. */
public final class ClipboardHistory {
    private static final String PREF = "pocketpcx_clip";
    private static final String KEY = "history";
    private static final int MAX_ITEMS = 10;
    private static final int MAX_LEN = 4000;

    private ClipboardHistory() {}

    public static List<String> get(Context ctx) {
        List<String> out = new ArrayList<>();
        String raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && i < MAX_ITEMS; i++) {
                String s = arr.optString(i, "");
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public static void add(Context ctx, String text) {
        if (!com.pocketpcx.desktop.oobe.WindowsOobePrefs.isClipboardHistoryEnabled(ctx)) return;
        if (text == null) return;
        String t = text.trim();
        if (t.isEmpty()) return;
        if (t.length() > MAX_LEN) t = t.substring(0, MAX_LEN);
        List<String> cur = get(ctx);
        cur.remove(t);
        cur.add(0, t);
        while (cur.size() > MAX_ITEMS) cur.remove(cur.size() - 1);
        JSONArray arr = new JSONArray();
        for (String s : cur) arr.put(s);
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        sp.edit().putString(KEY, arr.toString()).apply();
    }

    public static void clear(Context ctx) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().remove(KEY).apply();
    }
}
