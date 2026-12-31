#include <jni.h>

#include <android/log.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <string>
#include <vector>

#include "hook.h"
#include "memory.h"

#define LOG_TAG "NyxFFPanel"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

jlong to_jlong(uintptr_t value) {
    return static_cast<jlong>(value);
}

uintptr_t from_jlong(jlong value) {
    return static_cast<uintptr_t>(value);
}

} // namespace

extern "C" {

JNIEXPORT jstring JNICALL
Java_com_nyx_ffpanel_NativeBridge_stringFromJNI(JNIEnv* env, jclass) {
    return env->NewStringUTF("Nyx native core loaded");
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_attach(JNIEnv*, jclass, jint pid) {
    if (!nyx::pid_alive(pid)) return JNI_FALSE;
    nyx::set_target_pid(pid);
    nyx::start_guard_thread(pid);
    LOGI("attached pid=%d", pid);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_detach(JNIEnv*, jclass) {
    nyx::stop_guard_thread();
    nyx::restore_all_patches();
    nyx::set_target_pid(0);
}

JNIEXPORT jlong JNICALL
Java_com_nyx_ffpanel_NativeBridge_moduleBase(JNIEnv* env, jclass, jint pid, jstring name) {
    if (!name) return 0;
    const char* chars = env->GetStringUTFChars(name, nullptr);
    if (!chars) return 0;
    uintptr_t base = nyx::module_base(pid, chars);
    env->ReleaseStringUTFChars(name, chars);
    return to_jlong(base);
}

JNIEXPORT jlong JNICALL
Java_com_nyx_ffpanel_NativeBridge_moduleEnd(JNIEnv* env, jclass, jint pid, jstring name) {
    if (!name) return 0;
    const char* chars = env->GetStringUTFChars(name, nullptr);
    if (!chars) return 0;
    uintptr_t end = nyx::module_end(pid, chars);
    env->ReleaseStringUTFChars(name, chars);
    return to_jlong(end);
}

JNIEXPORT jlongArray JNICALL
Java_com_nyx_ffpanel_NativeBridge_scanAob(JNIEnv* env, jclass, jint pid,
                                          jlong start, jlong end, jstring pattern) {
    if (!pattern) return nullptr;
    const char* chars = env->GetStringUTFChars(pattern, nullptr);
    if (!chars) return nullptr;
    std::vector<uintptr_t> hits = nyx::scan_aob(pid, from_jlong(start), from_jlong(end), chars);
    env->ReleaseStringUTFChars(pattern, chars);
    jlongArray array = env->NewLongArray(static_cast<jsize>(hits.size()));
    if (!array) return nullptr;
    for (size_t i = 0; i < hits.size(); ++i) {
        jlong v = to_jlong(hits[i]);
        env->SetLongArrayRegion(array, static_cast<jsize>(i), 1, &v);
    }
    return array;
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_loadConfig(JNIEnv* env, jclass, jstring text) {
    if (!text) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(text, nullptr);
    if (!chars) return JNI_FALSE;
    bool ok = nyx::load_config(chars);
    env->ReleaseStringUTFChars(text, chars);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_setFeature(JNIEnv* env, jclass, jstring key, jboolean enabled) {
    if (!key) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(key, nullptr);
    if (!chars) return JNI_FALSE;
    bool ok = nyx::set_feature(chars, enabled == JNI_TRUE);
    env->ReleaseStringUTFChars(key, chars);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_getFeature(JNIEnv* env, jclass, jstring key) {
    if (!key) return JNI_FALSE;
    const char* chars = env->GetStringUTFChars(key, nullptr);
    if (!chars) return JNI_FALSE;
    bool on = nyx::feature_enabled(chars);
    env->ReleaseStringUTFChars(key, chars);
    return on ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_applyPatch(JNIEnv* env, jclass, jstring key,
                                             jlong address, jstring hex) {
    if (!key || !hex) return JNI_FALSE;
    const char* h = env->GetStringUTFChars(hex, nullptr);
    std::string hex_text = h ? h : "";
    env->ReleaseStringUTFChars(hex, h);
    std::vector<uint8_t> bytes;
    if (!nyx::parse_hex(hex_text, bytes)) return JNI_FALSE;
    std::vector<bool> mask(bytes.size(), false);
    const char* k = env->GetStringUTFChars(key, nullptr);
    if (!k) return JNI_FALSE;
    bool ok = nyx::apply_patch(k, from_jlong(address), bytes, mask);
    env->ReleaseStringUTFChars(key, k);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_restorePatch(JNIEnv* env, jclass, jstring key) {
    if (!key) return JNI_FALSE;
    const char* k = env->GetStringUTFChars(key, nullptr);
    if (!k) return JNI_FALSE;
    bool ok = nyx::restore_patch(k);
    env->ReleaseStringUTFChars(key, k);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_nyx_ffpanel_NativeBridge_addrForRva(JNIEnv*, jclass, jlong rva) {
    int pid = nyx::target_pid();
    if (pid <= 0) return 0;
    uintptr_t base = nyx::module_base(pid, nyx::config().module);
    return base ? to_jlong(base + from_jlong(rva)) : 0;
}

JNIEXPORT jfloat JNICALL
Java_com_nyx_ffpanel_NativeBridge_readFloat(JNIEnv*, jclass, jlong address) {
    float value = 0.0f;
    nyx::read_value(nyx::target_pid(), from_jlong(address), value);
    return value;
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_writeFloat(JNIEnv*, jclass, jlong address, jfloat value) {
    return nyx::write_value(nyx::target_pid(), from_jlong(address), value) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_nyx_ffpanel_NativeBridge_readInt(JNIEnv*, jclass, jlong address) {
    int32_t value = 0;
    nyx::read_value(nyx::target_pid(), from_jlong(address), value);
    return value;
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_writeInt(JNIEnv*, jclass, jlong address, jint value) {
    return nyx::write_value(nyx::target_pid(), from_jlong(address), value) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_nyx_ffpanel_NativeBridge_collectEsp(JNIEnv* env, jclass,
                                             jfloatArray out, jint maxTargets,
                                             jint width, jint height) {
    if (!out || maxTargets <= 0) return 0;
    auto targets = nyx::collect_esp_targets(width, height);
    jsize count = static_cast<jsize>(std::min<size_t>(targets.size(), static_cast<size_t>(maxTargets)));
    std::vector<float> buffer(static_cast<size_t>(count) * 6);
    for (jsize i = 0; i < count; ++i) {
        const auto& t = targets[static_cast<size_t>(i)];
        size_t o = static_cast<size_t>(i) * 6;
        buffer[o + 0] = t.screen_x;
        buffer[o + 1] = t.screen_y;
        buffer[o + 2] = t.width;
        buffer[o + 3] = t.height;
        buffer[o + 4] = t.health;
        buffer[o + 5] = t.distance;
    }
    env->SetFloatArrayRegion(out, 0, count * 6, buffer.data());
    return count;
}

JNIEXPORT jfloatArray JNICALL
Java_com_nyx_ffpanel_NativeBridge_findAimTarget(JNIEnv* env, jclass,
                                                jint width, jint height) {
    float x = 0, y = 0;
    if (!nyx::find_aim_target(width, height, x, y)) return nullptr;
    float coords[2] = {x, y};
    jfloatArray array = env->NewFloatArray(2);
    if (array) env->SetFloatArrayRegion(array, 0, 2, coords);
    return array;
}

JNIEXPORT jstring JNICALL
Java_com_nyx_ffpanel_NativeBridge_status(JNIEnv* env, jclass) {
    return env->NewStringUTF(nyx::engine_status().c_str());
}

JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_setAimbot(JNIEnv*, jclass, jboolean v) {
    nyx::set_feature("aimbot", v == JNI_TRUE);
}
JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_setAimlock(JNIEnv*, jclass, jboolean v) {
    nyx::set_feature("aimlock", v == JNI_TRUE);
}
JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_setEsp(JNIEnv*, jclass, jboolean v) {
    nyx::set_feature("esp", v == JNI_TRUE);
}
JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_setNoRecoil(JNIEnv*, jclass, jboolean v) {
    nyx::set_feature("norecoil", v == JNI_TRUE);
}
JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_setSpeed(JNIEnv*, jclass, jboolean v) {
    nyx::set_feature("speed", v == JNI_TRUE);
}
JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_setAntiban(JNIEnv*, jclass, jboolean v) {
    nyx::set_feature("antiban", v == JNI_TRUE);
}
JNIEXPORT void JNICALL
Java_com_nyx_ffpanel_NativeBridge_setFov(JNIEnv*, jclass, jint v) {
    nyx::set_fov(v);
}

JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_getAimbot(JNIEnv*, jclass) {
    return nyx::feature_enabled("aimbot") ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_getAimlock(JNIEnv*, jclass) {
    return nyx::feature_enabled("aimlock") ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_getEsp(JNIEnv*, jclass) {
    return nyx::feature_enabled("esp") ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_getNoRecoil(JNIEnv*, jclass) {
    return nyx::feature_enabled("norecoil") ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_getSpeed(JNIEnv*, jclass) {
    return nyx::feature_enabled("speed") ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jboolean JNICALL
Java_com_nyx_ffpanel_NativeBridge_getAntiban(JNIEnv*, jclass) {
    return nyx::feature_enabled("antiban") ? JNI_TRUE : JNI_FALSE;
}
JNIEXPORT jint JNICALL
Java_com_nyx_ffpanel_NativeBridge_getFov(JNIEnv*, jclass) { return nyx::fov(); }

} // extern "C"
