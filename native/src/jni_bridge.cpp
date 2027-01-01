#include <jni.h>
#include <string>
#include "pe_parser.hpp"
#include "iso_inspector.hpp"
#include "disk_image.hpp"
#include "sha256.hpp"
#include "sys_metrics.hpp"
#include "gpu_probe.hpp"

namespace {
std::string jstrToStd(JNIEnv* env, jstring js) {
    if (!js) return "";
    const char* c = env->GetStringUTFChars(js, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(js, c);
    return out;
}

jstring stdToJstr(JNIEnv* env, const std::string& s) {
    return env->NewStringUTF(s.c_str());
}
} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeGetVersion(JNIEnv* env, jclass) {
    return stdToJstr(env, "PocketPCX Native Core 1.0.0 (C++20)");
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeAnalyzePe(JNIEnv* env, jclass, jstring path) {
    auto info = pocketpc::analyzePeFile(jstrToStd(env, path));
    return stdToJstr(env, pocketpc::peInfoToJson(info));
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeInspectImage(JNIEnv* env, jclass, jstring path) {
    auto info = pocketpc::inspectOsImage(jstrToStd(env, path));
    return stdToJstr(env, pocketpc::imageInfoToJson(info));
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeSha256File(JNIEnv* env, jclass, jstring path) {
    bool ok = false;
    std::string hex = pocketpc::Sha256::hashFile(jstrToStd(env, path), &ok, nullptr);
    return stdToJstr(env, ok ? hex : "");
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeCreateDisk(
        JNIEnv* env, jclass, jstring path, jstring format, jlong sizeBytes, jboolean preallocate) {
    std::string err;
    bool ok = pocketpc::createDiskImage(
            jstrToStd(env, path),
            jstrToStd(env, format),
            static_cast<uint64_t>(sizeBytes),
            preallocate == JNI_TRUE,
            err);
    return stdToJstr(env, ok ? "OK" : ("ERROR:" + err));
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeInspectDisk(JNIEnv* env, jclass, jstring path) {
    auto info = pocketpc::inspectDiskImage(jstrToStd(env, path));
    return stdToJstr(env, pocketpc::diskInfoToJson(info));
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeResizeRawDisk(JNIEnv* env, jclass, jstring path, jlong newSizeBytes) {
    std::string err;
    bool ok = pocketpc::resizeRawDiskImage(
            jstrToStd(env, path),
            static_cast<uint64_t>(newSizeBytes),
            err);
    return stdToJstr(env, ok ? "OK" : ("ERROR:" + err));
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeReadMetrics(JNIEnv* env, jclass, jstring storagePath) {
    auto m = pocketpc::readSystemMetrics(jstrToStd(env, storagePath));
    return stdToJstr(env, pocketpc::systemMetricsToJson(m));
}

JNIEXPORT jstring JNICALL
Java_com_pocketpcx_desktop_engine_NativeCore_nativeProbeGpu(JNIEnv* env, jclass) {
    auto r = pocketpc::probeGpuCapabilities();
    return stdToJstr(env, pocketpc::gpuProbeToJson(r));
}

} // extern "C"
