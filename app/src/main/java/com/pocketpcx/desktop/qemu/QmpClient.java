package com.pocketpcx.desktop.qemu;

import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;

/** Real QEMU Machine Protocol (QMP) JSON client over loopback TCP. */
public final class QmpClient {
    private final String host;
    private final int port;
    private Socket socket;
    private BufferedReader reader;
    private OutputStream writer;

    public QmpClient(String host, int port) {
        this.host = host;
        this.port = port;
    }

    public synchronized boolean connect(int timeoutMs) {
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress(host, port), timeoutMs);
            socket.setSoTimeout(5000);
            reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            writer = socket.getOutputStream();
            // Read greeting
            String greeting = reader.readLine();
            if (greeting == null || !greeting.contains("QMP")) return false;
            // Negotiate capabilities
            String resp = executeRaw("{\"execute\":\"qmp_capabilities\"}");
            return resp != null && resp.contains("return");
        } catch (Throwable t) {
            close();
            return false;
        }
    }

    public synchronized String execute(String command) {
        return executeRaw("{\"execute\":\"" + command + "\"}");
    }

    public synchronized String executeRaw(String json) {
        if (writer == null || reader == null) return null;
        try {
            writer.write((json + "\n").getBytes(StandardCharsets.UTF_8));
            writer.flush();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("\"return\"") || line.contains("\"error\"")) return line;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public synchronized String queryStatus() {
        String r = execute("query-status");
        if (r == null) return "disconnected";
        try {
            JSONObject obj = new JSONObject(r);
            JSONObject ret = obj.optJSONObject("return");
            if (ret != null) return ret.optString("status", "unknown");
        } catch (Throwable ignored) {}
        return "unknown";
    }

    public void pause() { execute("stop"); }
    public void resume() { execute("cont"); }
    public void powerdown() { execute("system_powerdown"); }
    public void reset() { execute("system_reset"); }
    public void quit() { execute("quit"); }

    public synchronized void close() {
        try { if (socket != null) socket.close(); } catch (Throwable ignored) {}
        socket = null; reader = null; writer = null;
    }
}
