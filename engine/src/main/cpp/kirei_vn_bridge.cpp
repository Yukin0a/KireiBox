// JNI bridge for the host-driven Rust engines (SiglusEngine via siglus_rs, FVP via rfvp). Both
// export the same shape of C ABI (<prefix>_android_create/step/resize/set_surface/touch/...);
// this library dlopens the engine library a host names and forwards the calls. A third kind,
// kFramebuffer, drives siglus_rs's software-rendered engines (RealLive, AVG32, UK2) through its
// game_fb_* API: each step yields an RGBA frame that is copied into the window here. Written for
// KireiBox; the C ABI is the one the upstream projects (MPL-2.0) export, no upstream code here.
// Java side: com.yuki.engine.vn.VnNative.

#include <android/log.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <jni.h>

#include <algorithm>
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

enum Kind : int { kSiglus = 0, kRfvp = 1, kFramebuffer = 2 };

using FbOpenFn = void* (*)(const char*, const char*, const char*, char**);
using FbStepFn = int32_t (*)(void*, uint32_t);
using FbFrameFn = const uint8_t* (*)(void*, uint32_t*, uint32_t*);
using FbXyFn = void (*)(void*, int32_t, int32_t);
using FbButtonFn = void (*)(void*, int32_t, int32_t);
using FbKeyFn = void (*)(void*, uint32_t, int32_t);
using FbCloseFn = void (*)(void*);
using StringFreeFn = void (*)(char*);
using AddFontFileFn = int32_t (*)(const char*);

struct FbApi {
    FbOpenFn open = nullptr;
    FbStepFn step = nullptr;
    FbFrameFn frame = nullptr;
    FbXyFn move = nullptr;
    FbButtonFn button = nullptr;
    FbKeyFn key = nullptr;
    FbCloseFn close = nullptr;
    StringFreeFn freeString = nullptr;
    AddFontFileFn addFontFile = nullptr;
};

// One framebuffer game: the engine instance, the window its frames go to and the sizes the touch
// coordinates are mapped between.
struct FbGame {
    void* game = nullptr;
    ANativeWindow* window = nullptr;
    uint32_t surfaceW = 1;
    uint32_t surfaceH = 1;
    uint32_t frameW = 0;
    uint32_t frameH = 0;
    uint32_t bufferW = 0;
    uint32_t bufferH = 0;
};

FbApi gFb;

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

FbGame* fbOf(jlong handle) {
    return gApi.kind == kFramebuffer ? reinterpret_cast<FbGame*>(static_cast<intptr_t>(handle)) : nullptr;
}

// Copies the engine's current frame into the window at the frame's own size; the compositor scales
// it to the (letterboxed) view. Alpha is forced opaque.
void presentFrame(FbGame* fb) {
    uint32_t w = 0;
    uint32_t h = 0;
    const uint8_t* pixels = gFb.frame(fb->game, &w, &h);
    if (pixels == nullptr || w == 0 || h == 0) return;
    fb->frameW = w;
    fb->frameH = h;
    if (fb->window == nullptr) return;
    if (fb->bufferW != w || fb->bufferH != h) {
        ANativeWindow_setBuffersGeometry(fb->window, static_cast<int32_t>(w), static_cast<int32_t>(h),
                                         WINDOW_FORMAT_RGBA_8888);
        fb->bufferW = w;
        fb->bufferH = h;
    }
    ANativeWindow_Buffer buffer;
    if (ANativeWindow_lock(fb->window, &buffer, nullptr) != 0) return;
    const uint32_t rows = std::min<uint32_t>(h, static_cast<uint32_t>(buffer.height));
    const uint32_t cols = std::min<uint32_t>(w, static_cast<uint32_t>(buffer.width));
    auto* dst = static_cast<uint8_t*>(buffer.bits);
    for (uint32_t y = 0; y < rows; ++y) {
        const auto* src = reinterpret_cast<const uint32_t*>(pixels + static_cast<size_t>(y) * w * 4);
        auto* out = reinterpret_cast<uint32_t*>(dst + static_cast<size_t>(y) * buffer.stride * 4);
        for (uint32_t x = 0; x < cols; ++x) out[x] = src[x] | 0xFF000000u;
    }
    ANativeWindow_unlockAndPost(fb->window);
}

void fbPointer(FbGame* fb, double x, double y) {
    if (fb->frameW == 0 || fb->frameH == 0 || gFb.move == nullptr) return;
    const double gx = x * fb->frameW / std::max<uint32_t>(1, fb->surfaceW);
    const double gy = y * fb->frameH / std::max<uint32_t>(1, fb->surfaceH);
    gFb.move(fb->game, static_cast<int32_t>(std::clamp(gx, 0.0, fb->frameW - 1.0)),
             static_cast<int32_t>(std::clamp(gy, 0.0, fb->frameH - 1.0)));
}

// Windows virtual keys from the host to game_fb_key codes.
uint32_t fbKeyCode(int vk) {
    switch (vk) {
        case 0x0D: return 1;   // Enter
        case 0x1B: return 2;   // Escape
        case 0x20: return 3;   // Space
        case 0x26: return 4;   // Up
        case 0x28: return 5;   // Down
        case 0x25: return 6;   // Left
        case 0x27: return 7;   // Right
        case 0x21: return 8;   // PageUp
        case 0x22: return 9;   // PageDown
        case 0x11: return 14;  // Ctrl (skip)
        case 0x10: return 15;  // Shift
        default: return 0;
    }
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
    if (kind == kFramebuffer) {
        gFb.open = symbol<FbOpenFn>("game_fb_", "open");
        gFb.step = symbol<FbStepFn>("game_fb_", "step");
        gFb.frame = symbol<FbFrameFn>("game_fb_", "frame");
        gFb.move = symbol<FbXyFn>("game_fb_", "pointer_move");
        gFb.button = symbol<FbButtonFn>("game_fb_", "pointer_button");
        gFb.key = symbol<FbKeyFn>("game_fb_", "key");
        gFb.close = symbol<FbCloseFn>("game_fb_", "close");
        gFb.freeString = symbol<StringFreeFn>("game_", "string_free");
        gFb.addFontFile = symbol<AddFontFileFn>("game_", "add_font_file");
        // The audio backend needs the Android context, set up through the Siglus host ABI.
        gApi.initContext = symbol<InitContextFn>("siglus_android_", "init_context");
        const bool ok = gFb.open != nullptr && gFb.step != nullptr && gFb.frame != nullptr && gFb.close != nullptr;
        __android_log_print(ok ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, kTag, "%s framebuffer %s", name.c_str(),
                            ok ? "ready" : "is missing required symbols");
        return ok ? JNI_TRUE : JNI_FALSE;
    }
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
    if (gApi.kind == kFramebuffer) {
        char* error = nullptr;
        // The engine (RealLive, AVG32 or UK2) is detected from the folder.
        void* game = gFb.open(dir.c_str(), nullptr, encoding.empty() ? "auto" : encoding.c_str(), &error);
        if (game == nullptr) {
            __android_log_print(ANDROID_LOG_ERROR, kTag, "game_fb_open %s failed: %s", dir.c_str(),
                                error != nullptr ? error : "unknown");
            if (error != nullptr && gFb.freeString != nullptr) gFb.freeString(error);
            ANativeWindow_release(window);
            return 0;
        }
        auto* fb = new FbGame();
        fb->game = game;
        fb->window = window;
        fb->surfaceW = static_cast<uint32_t>(std::max(1, static_cast<int>(width)));
        fb->surfaceH = static_cast<uint32_t>(std::max(1, static_cast<int>(height)));
        return static_cast<jlong>(reinterpret_cast<intptr_t>(fb));
    }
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
    if (FbGame* fb = fbOf(handle)) {
        const int32_t status = gFb.step(fb->game, static_cast<uint32_t>(dtMs < 0 ? 0 : dtMs));
        presentFrame(fb);
        return status;
    }
    if (handle == 0 || gApi.step == nullptr) return 1;
    return gApi.step(handleOf(handle), static_cast<uint32_t>(dtMs < 0 ? 0 : dtMs));
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeResize(JNIEnv*, jclass, jlong handle, jint width, jint height) {
    if (FbGame* fb = fbOf(handle)) {
        fb->surfaceW = static_cast<uint32_t>(std::max(1, static_cast<int>(width)));
        fb->surfaceH = static_cast<uint32_t>(std::max(1, static_cast<int>(height)));
        return;
    }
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
    if (FbGame* fb = fbOf(handle)) {
        if (fb->window != nullptr) ANativeWindow_release(fb->window);
        fb->window = window;
        fb->bufferW = 0;
        fb->bufferH = 0;
        fb->surfaceW = static_cast<uint32_t>(std::max(1, static_cast<int>(width)));
        fb->surfaceH = static_cast<uint32_t>(std::max(1, static_cast<int>(height)));
        return JNI_TRUE;
    }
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
    if (FbGame* fb = fbOf(handle)) {
        // One finger is the left button; phase 4 (a second finger) is a right click.
        fbPointer(fb, x, y);
        if (gFb.button == nullptr) return;
        if (phase == 0) gFb.button(fb->game, 0, 1);
        if (phase == 2 || phase == 3) gFb.button(fb->game, 0, 0);
        if (phase == 4) {
            gFb.button(fb->game, 1, 1);
            gFb.button(fb->game, 1, 0);
        }
        return;
    }
    if (handle != 0 && gApi.touch != nullptr) gApi.touch(handleOf(handle), phase, x, y);
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_engine_vn_VnNative_nativeKey(JNIEnv*, jclass, jlong handle, jint vk, jboolean down) {
    if (FbGame* fb = fbOf(handle)) {
        const uint32_t code = fbKeyCode(vk);
        if (code != 0 && gFb.key != nullptr) gFb.key(fb->game, code, down == JNI_TRUE ? 1 : 0);
        return;
    }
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
    if (FbGame* fb = fbOf(handle)) {
        gFb.close(fb->game);
        if (fb->window != nullptr) ANativeWindow_release(fb->window);
        delete fb;
        return;
    }
    if (handle != 0 && gApi.destroy != nullptr) gApi.destroy(handleOf(handle));
    replaceWindow(nullptr);
}

// The framebuffer game's picture size as (width << 32 | height), 0 before the first frame.
extern "C" JNIEXPORT jlong JNICALL
Java_com_yuki_engine_vn_VnNative_nativeFrameSize(JNIEnv*, jclass, jlong handle) {
    FbGame* fb = fbOf(handle);
    if (fb == nullptr || fb->frameW == 0) return 0;
    return (static_cast<jlong>(fb->frameW) << 32) | static_cast<jlong>(fb->frameH);
}

// Registers a font file (the system CJK font) for the framebuffer engines' text. Before opening.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_yuki_engine_vn_VnNative_nativeAddFontFile(JNIEnv* env, jclass, jstring path) {
    if (gFb.addFontFile == nullptr) return JNI_FALSE;
    std::string file = utf8(env, path);
    return !file.empty() && gFb.addFontFile(file.c_str()) == 0 ? JNI_TRUE : JNI_FALSE;
}
