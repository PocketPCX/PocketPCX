#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="/tmp/ppcx_dl_test"
rm -rf "$OUT"
mkdir -p "$OUT/shims/android/content" "$OUT/shims/android/net" "$OUT/shims/android/os" "$OUT/shims/org/json" "$OUT/classes"

# Minimal host-only compile/run shims for Android classes & org.json so the REAL ResumableDownloader.java runs on JVM.
cat > "$OUT/shims/android/content/Context.java" <<'EOF'
package android.content;
public class Context {
    public static final String CONNECTIVITY_SERVICE = "connectivity";
    public static final String POWER_SERVICE = "power";
    public Object getSystemService(String name) { return null; }
}
EOF
cat > "$OUT/shims/android/net/Network.java" <<'EOF'
package android.net;
public class Network {}
EOF
cat > "$OUT/shims/android/net/NetworkCapabilities.java" <<'EOF'
package android.net;
public class NetworkCapabilities {
    public static final int NET_CAPABILITY_NOT_METERED = 11;
    public boolean hasCapability(int c) { return true; }
}
EOF
cat > "$OUT/shims/android/net/ConnectivityManager.java" <<'EOF'
package android.net;
public class ConnectivityManager {
    public Network getActiveNetwork() { return null; }
    public NetworkCapabilities getNetworkCapabilities(Network n) { return null; }
}
EOF
cat > "$OUT/shims/android/os/PowerManager.java" <<'EOF'
package android.os;
public class PowerManager {
    public static final int PARTIAL_WAKE_LOCK = 1;
    public WakeLock newWakeLock(int f, String tag) { return new WakeLock(); }
    public static class WakeLock {
        public void setReferenceCounted(boolean r) {}
        public void acquire(long ms) {}
        public boolean isHeld() { return false; }
        public void release() {}
    }
}
EOF
cat > "$OUT/shims/org/json/JSONArray.java" <<'EOF'
package org.json;
import java.util.*;
public class JSONArray {
    final List<Object> items = new ArrayList<>();
    public JSONArray() {}
    JSONArray(List<Object> list) { items.addAll(list); }
    public JSONArray put(Object v) { items.add(v); return this; }
    public int length() { return items.size(); }
    public JSONObject getJSONObject(int i) { return (JSONObject) items.get(i); }
    public String toString() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(JSONObject.stringify(items.get(i)));
        }
        return sb.append(']').toString();
    }
}
EOF
cat > "$OUT/shims/org/json/JSONObject.java" <<'EOF'
package org.json;
import java.util.*;
public class JSONObject {
    final Map<String, Object> map = new LinkedHashMap<>();
    public JSONObject() {}
    public JSONObject(String json) {
        Parser p = new Parser(json);
        Object o = p.parseValue();
        if (o instanceof JSONObject) map.putAll(((JSONObject) o).map);
        else throw new RuntimeException("Expected object");
    }
    public JSONObject put(String k, Object v) { map.put(k, v); return this; }
    public JSONObject put(String k, long v) { map.put(k, Long.valueOf(v)); return this; }
    public JSONObject put(String k, int v) { map.put(k, Integer.valueOf(v)); return this; }
    public long optLong(String k, long d) {
        Object v = map.get(k);
        return v instanceof Number ? ((Number) v).longValue() : d;
    }
    public long getLong(String k) { return ((Number) map.get(k)).longValue(); }
    public int optInt(String k, int d) {
        Object v = map.get(k);
        return v instanceof Number ? ((Number) v).intValue() : d;
    }
    public String optString(String k, String d) {
        Object v = map.get(k);
        return v instanceof String ? (String) v : d;
    }
    public JSONArray optJSONArray(String k) {
        Object v = map.get(k);
        return v instanceof JSONArray ? (JSONArray) v : null;
    }
    public String toString() {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(stringify(e.getKey())).append(':').append(stringify(e.getValue()));
        }
        return sb.append('}').toString();
    }
    static String stringify(Object v) {
        if (v == null) return "null";
        if (v instanceof String) {
            String s = (String) v;
            return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
        return String.valueOf(v);
    }
    static class Parser {
        final String s; int i = 0;
        Parser(String s) { this.s = s; }
        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
        Object parseValue() {
            ws();
            char c = s.charAt(i);
            if (c == '{') return parseObj();
            if (c == '[') return parseArr();
            if (c == '"') return parseStr();
            int start = i;
            while (i < s.length() && ",}] \t\r\n".indexOf(s.charAt(i)) < 0) i++;
            String tok = s.substring(start, i);
            if (tok.equals("null")) return null;
            if (tok.equals("true")) return Boolean.TRUE;
            if (tok.equals("false")) return Boolean.FALSE;
            return Long.parseLong(tok);
        }
        JSONObject parseObj() {
            JSONObject o = new JSONObject(); i++; ws();
            if (s.charAt(i) == '}') { i++; return o; }
            while (true) {
                ws(); String k = parseStr(); ws(); i++; // ':'
                o.map.put(k, parseValue()); ws();
                char c = s.charAt(i++);
                if (c == '}') return o;
            }
        }
        JSONArray parseArr() {
            JSONArray a = new JSONArray(); i++; ws();
            if (s.charAt(i) == ']') { i++; return a; }
            while (true) {
                a.items.add(parseValue()); ws();
                char c = s.charAt(i++);
                if (c == ']') return a;
            }
        }
        String parseStr() {
            i++; StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    char e = s.charAt(i++);
                    sb.append(e == 'n' ? '\n' : e);
                } else sb.append(c);
            }
            return sb.toString();
        }
    }
}
EOF

javac -d "$OUT/classes" \
  $(find "$OUT/shims" -name '*.java') \
  "$ROOT/app/src/main/java/com/pocketpcx/desktop/engine/NativeCore.java" \
  "$ROOT/app/src/main/java/com/pocketpcx/desktop/setup/ResumableDownloader.java" \
  "$ROOT/tests/unit/DownloadManagerTests.java"

java -cp "$OUT/classes" DownloadManagerTests
