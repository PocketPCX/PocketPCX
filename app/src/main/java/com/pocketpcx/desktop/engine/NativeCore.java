package com.pocketpcx.desktop.engine;

/** JNI bridge to PocketPC X's C++20 native core (libpocketpcx_core.so). */
public final class NativeCore {
    private static final boolean LOADED;
    private static final String LOAD_ERROR;

    static {
        boolean ok = false;
        String err = "";
        try {
            System.loadLibrary("pocketpcx_core");
            ok = true;
        } catch (Throwable t) {
            err = t.getClass().getSimpleName() + ": " + t.getMessage();
        }
        LOADED = ok;
        LOAD_ERROR = err;
    }

    private NativeCore() {}

    public static boolean isLoaded() { return LOADED; }
    public static String getLoadError() { return LOAD_ERROR; }

    public static String version() {
        return LOADED ? nativeGetVersion() : "UNAVAILABLE (" + LOAD_ERROR + ")";
    }

    public static String analyzePe(String path) {
        return LOADED ? nativeAnalyzePe(path) : "{\"valid\":false,\"error\":\"Native core not loaded\"}";
    }

    public static String inspectImage(String path) {
        return LOADED ? nativeInspectImage(path) : "{\"valid\":false,\"error\":\"Native core not loaded\"}";
    }

    public static String sha256File(String path) {
        return LOADED ? nativeSha256File(path) : "";
    }

    public static String createDisk(String path, String format, long sizeBytes, boolean preallocate) {
        return LOADED ? nativeCreateDisk(path, format, sizeBytes, preallocate) : "ERROR:Native core not loaded";
    }

    public static String inspectDisk(String path) {
        return LOADED ? nativeInspectDisk(path) : "{\"valid\":false,\"error\":\"Native core not loaded\"}";
    }

    public static String resizeRawDisk(String path, long newSizeBytes) {
        return LOADED ? nativeResizeRawDisk(path, newSizeBytes) : "ERROR:Native core not loaded";
    }

    public static String readMetrics(String storagePath) {
        return LOADED ? nativeReadMetrics(storagePath) : "{\"valid\":false}";
    }

    public static String probeGpu() {
        return LOADED ? nativeProbeGpu() : "{\"vulkanAvailable\":false,\"hardwareAccelerated\":false,\"activeBackend\":\"SOFTWARE_ONLY\",\"notes\":\"Native core not loaded\"}";
    }

    private static native String nativeGetVersion();
    private static native String nativeAnalyzePe(String path);
    private static native String nativeInspectImage(String path);
    private static native String nativeSha256File(String path);
    private static native String nativeCreateDisk(String path, String format, long sizeBytes, boolean preallocate);
    private static native String nativeInspectDisk(String path);
    private static native String nativeResizeRawDisk(String path, long newSizeBytes);
    private static native String nativeReadMetrics(String storagePath);
    private static native String nativeProbeGpu();
}
