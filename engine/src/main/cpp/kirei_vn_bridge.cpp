// JNI bridge for the host-driven Rust engines (SiglusEngine via siglus_rs, FVP via rfvp). Both
// export the same shape of C ABI (<prefix>_android_create/step/resize/set_surface/touch/...);
// this library dlopens the engine library a host names and forwards the calls. Written for
// KireiBox; the C ABI is the one the upstream projects (MPL-2.0) export, no upstream code here.
// Java side: com.yuki.engine.vn.VnNative.

#include <android/log.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <jni.h>

#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>

namespace {

constexpr const char* kTag = "KireiVn";

using CreateSiglusFn = void* (*)(void*, uint32_t, uint32_t, double, const char*);
using CreateRfvpFn = void* (*)(void*, uint32_t, uint32_t, double, const char*, const char*);
using StepFn = int32_t (*)(void*, uint32_t);
using ResizeFn = void (*)(void*, uint32_t, uint32_t);
using SetSurfaceSiglusFn = int32_t (*)(void*, void*, uint32_t, uint32_t);
using SetSurfaceRfvpFn = void (*)(void*, void*, uint32_t, uint32_t);
using TouchFn = void (*)(void*, int32_t, double, double);
using KeySiglusFn = void (*)(void*, int32_t);
using KeyRfvpFn = void (*)(void*, int32_t, int32_t);
using SetIntFn = void (*)(void*, int32_t);
using AddFontFn = int32_t (*)(void*, const char*);
using DestroyFn = void (*)(void*);
using InitContextFn = void (*)(void*, void*);
using MessageboxCallback = void (*)(void*, uint64_t, int32_t, const char*, const char*);
using SetMessageboxFn = void (*)(void*, MessageboxCallback, void*);
using SubmitMessageboxFn = void (*)(void*, uint64_t, int64_t);

enum Kind : int { kSiglus = 0, kRfvp = 1 };

struct Api {
    int kind = -1;
    void* lib = nullptr;
    CreateSiglusFn createSiglus = nullptr;
    CreateRfvpFn createRfvp = nullptr;
    StepFn step = nullptr;
    ResizeFn resize = nullptr;
    SetSurfaceSiglusFn setSurfaceSiglus = nullptr;
    SetSurfaceRfvpFn setSurfaceRfvp = nullptr;
    TouchFn touch = nullptr;
    KeySiglusFn keyDown = nullptr;
    KeySiglusFn keyUp = nullptr;
    KeyRfvpFn keyRfvp = nullptr;
    SetIntFn textHidpi = nullptr;
    SetIntFn systemFont = nullptr;
    AddFontFn addFont = nullptr;
    DestroyFn destroy = nullptr;
    InitContextFn initContext = nullptr;
    SetMessageboxFn setMessagebox = nullptr;
    SubmitMessageboxFn submitMessagebox = nullptr;
};

Api gApi;
std::mutex gLoadMutex;
JavaVM* gVm = nullptr;
jobject gAppContext = nullptr;
jclass gNativeClass = nullptr;
jmethodID gOnMessagebox = nullptr;
// One engine per process; the window the engine currently draws into.
ANativeWindow* gWindow = nullptr;

template <typename T>
T symbol(const std::string& prefix, const char* name) {
    std::string full = prefix + name;
    void* p = dlsym(gApi.lib, full.c_str());
    if (p == nullptr) __android_log_print(ANDROID_LOG_WARN, kTag, "missing %s", full.c_str());
    return reinterpret_cast<T>(p);
}

void replaceWindow(ANativeWindow* window) {
    if (gWindow != nullptr) ANativeWindow_release(gWindow);
    gWindow = window;
}

std::string utf8(JNIEnv* env, jstring s) {
    if (s == nullptr) return {};
    const char* chars = env->GetStringUTFChars(s, nullptr);
    std::string out = chars != nullptr ? chars : "";
    if (chars != nullptr) env->ReleaseStringUTFChars(s, chars);
    return out;
}

// Called by the engine from its own thread; the Java side shows a dialog and answers later.
void onMessagebox(void* userData, uint64_t requestId, int32_t kind, const char* title, const char* message) {
    JNIEnv* env = nullptr;
    bool attached = false;
    if (gVm == nullptr || gNativeClass == nullptr || gOnMessagebox == nullptr) return;
    if (gVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED) {
        if (gVm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    }
    jstring jTitle = env->NewStringUTF(title != nullptr ? title : "");
    jstring jMessage = env->NewStringUTF(message != nullptr ? message : "");
    env->CallStaticVoidMethod(gNativeClass, gOnMessagebox, static_cast<jlong>(reinterpret_cast<intptr_t>(userData)),
                              static_cast<jlong>(requestId), static_cast<jint>(kind), jTitle, jMessage);
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(jTitle);
    env->DeleteLocalRef(jMessage);
    if (attached) gVm->DetachCurrentThread();
}

void* handleOf(jlong handle) {
    return reinterpret_cast<void*>(static_cast<intptr_t>(handle));
}

}  // namespace

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM* vm, void*) {
    gVm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_yuki_engine_vn_VnNative_nativeLoad(JNIEnv* env, jclass clazz, jint kind, jstring library) {
    std::lock_guard<std::mutex> lock(gLoadMutex);
    if (gApi.lib != nullptr) return gApi.kind == kind ? JNI_TRUE : JNI_FALSE;
    std::string name = utf8(env, library);
    gApi.lib = dlopen(name.c_str(), RTLD_NOW);
    if (gApi.lib == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "dlopen %s failed: %s", name.c_str(), dlerror());
        return JNI_FALSE;
    }
    gApi.kind = kind;
    const std::string p = kind == kSiglus ? "siglus_android_" : "rfvp_android_";
    if (kind == kSiglus) {
        gApi.createSiglus = symbol<CreateSiglusFn>(p, "create");
        gApi.setSurfaceSiglus = symbol<SetSurfaceSiglusFn>(p, "set_surface");
        gApi.keyDown = symbol<KeySiglusFn>(p, "key_down");
        gApi.keyUp = symbol<KeySiglusFn>(p, "key_up");
        gApi.setMessagebox = symbol<SetMessageboxFn>(p, "set_native_messagebox_callback");
        gApi.submitMessagebox = symbol<SubmitMessageboxFn>(p, "submit_messagebox_result");
    } else {
        gApi.createRfvp = symbol<CreateRfvpFn>(p, "create");
        gApi.setSurfaceRfvp = symbol<SetSurfaceRfvpFn>(p, "set_surface");
        gApi.keyRfvp = symbol<KeyRfvpFn>(p, "key");
        gApi.textHidpi = symbol<SetIntFn>(p, "set_text_hidpi");
        gApi.systemFont = symbol<SetIntFn>(p, "set_system_font");
        gApi.addFont = symbol<AddFontFn>(p, "add_font");
    }
    gApi.step = symbol<StepFn>(p, "step");
    gApi.resize = symbol<ResizeFn>(p, "resize");
    gApi.touch = symbol<TouchFn>(p, "touch");
    gApi.destroy = symbol<DestroyFn>(p, "destroy");
    gApi.initContext = symbol<InitContextFn>(p, "init_context");
    gNativeClass = static_cast<jclass>(env->NewGlobalRef(clazz));
    gOnMessagebox = env->GetStaticMethodID(clazz, "onMessagebox", "(JJILjava/lang/String;Ljava/lang/String;)V");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        gOnMessagebox = nullptr;
    }
    const bool ok = (gApi.createSiglus != nullptr || gApi.createRfvp != nullptr) && gApi.step != nullptr
            && gApi.touch != nullptr && gApi.destroy != nullptr;
    __android_log_print(ok ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, kTag, "%s %s", name.c_str(),
                        ok ? "ready" : "is missing required symbols");
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeInitContext(JNIEnv* env, jclass, jobject context) {
    if (gApi.initContext == nullptr || gVm == nullptr || context == nullptr || gAppContext != nullptr) return;
    gAppContext = env->NewGlobalRef(context);
    gApi.initContext(gVm, gAppContext);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_yuki_engine_vn_VnNative_nativeCreate(JNIEnv* env, jclass, jobject surface, jint width, jint height,
                                               jdouble scale, jstring gameDir, jstring nls) {
    if (surface == nullptr) return 0;
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr) return 0;
    std::string dir = utf8(env, gameDir);
    std::string encoding = utf8(env, nls);
    void* handle = nullptr;
    if (gApi.createSiglus != nullptr) {
        handle = gApi.createSiglus(window, static_cast<uint32_t>(width), static_cast<uint32_t>(height), scale,
                                   dir.c_str());
        if (handle != nullptr && gApi.setMessagebox != nullptr && gOnMessagebox != nullptr) {
            gApi.setMessagebox(handle, onMessagebox, handle);
        }
    } else if (gApi.createRfvp != nullptr) {
        handle = gApi.createRfvp(window, static_cast<uint32_t>(width), static_cast<uint32_t>(height), scale,
                                 dir.c_str(), encoding.empty() ? "sjis" : encoding.c_str());
    }
    if (handle == nullptr) {
        ANativeWindow_release(window);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "create failed for %s", dir.c_str());
        return 0;
    }
    replaceWindow(window);
    return static_cast<jlong>(reinterpret_cast<intptr_t>(handle));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_yuki_engine_vn_VnNative_nativeStep(JNIEnv*, jclass, jlong handle, jint dtMs) {
    if (handle == 0 || gApi.step == nullptr) return 1;
    return gApi.step(handleOf(handle), static_cast<uint32_t>(dtMs < 0 ? 0 : dtMs));
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeResize(JNIEnv*, jclass, jlong handle, jint width, jint height) {
    if (handle != 0 && gApi.resize != nullptr) {
        gApi.resize(handleOf(handle), static_cast<uint32_t>(width), static_cast<uint32_t>(height));
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_yuki_engine_vn_VnNative_nativeSetSurface(JNIEnv* env, jclass, jlong handle, jobject surface, jint width,
                                                   jint height) {
    if (handle == 0 || surface == nullptr) return JNI_FALSE;
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (window == nullptr) return JNI_FALSE;
    bool ok = false;
    if (gApi.setSurfaceSiglus != nullptr) {
        ok = gApi.setSurfaceSiglus(handleOf(handle), window, static_cast<uint32_t>(width),
                                   static_cast<uint32_t>(height)) != 0;
    } else if (gApi.setSurfaceRfvp != nullptr) {
        gApi.setSurfaceRfvp(handleOf(handle), window, static_cast<uint32_t>(width), static_cast<uint32_t>(height));
        ok = true;
    }
    if (ok) {
        replaceWindow(window);
    } else {
        ANativeWindow_release(window);
    }
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeTouch(JNIEnv*, jclass, jlong handle, jint phase, jdouble x, jdouble y) {
    if (handle != 0 && gApi.touch != nullptr) gApi.touch(handleOf(handle), phase, x, y);
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeKey(JNIEnv*, jclass, jlong handle, jint vk, jboolean down) {
    if (handle == 0) return;
    if (gApi.keyRfvp != nullptr) {
        gApi.keyRfvp(handleOf(handle), vk, down == JNI_TRUE ? 0 : 1);
    } else if (down == JNI_TRUE && gApi.keyDown != nullptr) {
        gApi.keyDown(handleOf(handle), vk);
    } else if (down != JNI_TRUE && gApi.keyUp != nullptr) {
        gApi.keyUp(handleOf(handle), vk);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeSubmitMessagebox(JNIEnv*, jclass, jlong handle, jlong requestId,
                                                         jlong value) {
    if (handle != 0 && gApi.submitMessagebox != nullptr) {
        gApi.submitMessagebox(handleOf(handle), static_cast<uint64_t>(requestId), value);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeConfigureText(JNIEnv* env, jclass, jlong handle, jboolean hidpi,
                                                      jboolean systemFont, jstring fontPath) {
    if (handle == 0) return;
    if (gApi.textHidpi != nullptr) gApi.textHidpi(handleOf(handle), hidpi == JNI_TRUE ? 1 : 0);
    if (gApi.systemFont != nullptr) gApi.systemFont(handleOf(handle), systemFont == JNI_TRUE ? 1 : 0);
    std::string font = utf8(env, fontPath);
    if (!font.empty() && gApi.addFont != nullptr) gApi.addFont(handleOf(handle), font.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeDestroy(JNIEnv*, jclass, jlong handle) {
    if (handle != 0 && gApi.destroy != nullptr) gApi.destroy(handleOf(handle));
    replaceWindow(nullptr);
}
