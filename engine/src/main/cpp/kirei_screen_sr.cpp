// Super resolution for engines whose game picture is only reachable on screen (ONScripter,
// Artemis): right before the engine presents a frame, kirei_upscale rebuilds the game's pixels
// from the back buffer and draws its upscale over the picture. JNI side of
// com.yuki.yukihub.overlay.KireiScreenUpscale.

#include <EGL/egl.h>
#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <cstring>

#include "kirei_upscale.h"
#include "krkr_bytehook.h"

namespace {

constexpr const char* kTag = "KireiScreenSR";

enum Engine : int {
    // SDL batches its draws and runs them inside SDL_RenderPresent, then swaps through an
    // eglSwapBuffers pointer it looked up with dlsym: SDL's dlsym is hooked to hand out a wrapper.
    // Must be installed before SDL initializes video.
    kEngineOns = 0,
    kEngineArtemis = 1,  // libartemis* calls eglSwapBuffers itself
};

KrkrByteHook gHook;
std::atomic<bool> gInstalled{false};
std::atomic<int> gGameWidth{0};
std::atomic<int> gGameHeight{0};
std::atomic<bool> gUnsupported{false};
void* gStub = nullptr;

void beforePresent() {
    static bool logged = false;
    if (!logged) {
        logged = true;
        __android_log_print(ANDROID_LOG_INFO, kTag, "first present: game %dx%d", gGameWidth.load(), gGameHeight.load());
    }
    if (gUnsupported.load(std::memory_order_relaxed)) return;
    if (!kirei_upscale::drawOverScreen(gGameWidth.load(std::memory_order_relaxed),
                                       gGameHeight.load(std::memory_order_relaxed))) {
        gUnsupported.store(true);
        __android_log_print(ANDROID_LOG_WARN, kTag, "graphics driver cannot run super resolution");
    }
}

using SwapBuffersFn = EGLBoolean (*)(EGLDisplay, EGLSurface);
using DlsymFn = void* (*)(void*, const char*);

std::atomic<SwapBuffersFn> gSdlSwap{nullptr};

// What SDL calls instead of eglSwapBuffers: its frame is complete here.
EGLBoolean sdlSwapBuffers(EGLDisplay display, EGLSurface surface) {
    beforePresent();
    SwapBuffersFn real = gSdlSwap.load();
    return real != nullptr ? real(display, surface) : EGL_FALSE;
}

void* hookedDlsym(void* handle, const char* symbol) {
    auto original = reinterpret_cast<DlsymFn>(gHook.previous(reinterpret_cast<void*>(hookedDlsym)));
    void* result = original != nullptr ? original(handle, symbol) : nullptr;
    if (result != nullptr && symbol != nullptr && std::strcmp(symbol, "eglSwapBuffers") == 0) {
        gSdlSwap.store(reinterpret_cast<SwapBuffersFn>(result));
        result = reinterpret_cast<void*>(sdlSwapBuffers);
        __android_log_print(ANDROID_LOG_INFO, kTag, "SDL swap routed through super resolution");
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

EGLBoolean hookedSwapBuffers(EGLDisplay display, EGLSurface surface) {
    auto original = reinterpret_cast<SwapBuffersFn>(gHook.previous(reinterpret_cast<void*>(hookedSwapBuffers)));
    beforePresent();
    const EGLBoolean result = original != nullptr ? original(display, surface) : EGL_FALSE;
    gHook.popStack(__builtin_return_address(0));
    return result;
}

bool isSdlCaller(const char* caller, void*) {
    return caller != nullptr && std::strstr(caller, "/libSDL2.so") != nullptr;
}

bool isArtemisCaller(const char* caller, void*) {
    return caller != nullptr && std::strstr(caller, "libartemis") != nullptr;
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_yuki_yukihub_overlay_KireiScreenUpscale_nativeInstall(JNIEnv*, jclass, jint engine) {
    if (gInstalled.load()) return JNI_TRUE;
    if (!gHook.load(kTag)) return JNI_FALSE;
    if (engine == kEngineOns) {
        gStub = gHook.hookPartial(isSdlCaller, "dlsym", reinterpret_cast<void*>(hookedDlsym));
    } else if (engine == kEngineArtemis) {
        gStub = gHook.hookPartial(isArtemisCaller, "eglSwapBuffers", reinterpret_cast<void*>(hookedSwapBuffers));
    }
    gInstalled.store(gStub != nullptr);
    __android_log_print(gStub != nullptr ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, kTag,
                        "present hook for engine %d %s", engine, gStub != nullptr ? "installed" : "failed");
    return gStub != nullptr ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_yukihub_overlay_KireiScreenUpscale_nativeSet(JNIEnv*, jclass, jboolean enabled, jint tier,
                                                           jint gameWidth, jint gameHeight) {
    // An unknown size (0) keeps the one already known.
    if (gameWidth > 0 && gameHeight > 0) {
        gGameWidth.store(gameWidth);
        gGameHeight.store(gameHeight);
    }
    kirei_upscale::setMode(enabled == JNI_TRUE, tier);
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_yukihub_overlay_KireiScreenUpscale_nativeSetPlain(JNIEnv*, jclass, jboolean on, jint gameWidth,
                                                                jint gameHeight) {
    if (gameWidth > 0 && gameHeight > 0) {
        gGameWidth.store(gameWidth);
        gGameHeight.store(gameHeight);
    }
    kirei_upscale::setPlainScreen(on == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_yuki_yukihub_overlay_KireiScreenUpscale_nativeUnsupported(JNIEnv*, jclass) {
    return gUnsupported.load() ? JNI_TRUE : JNI_FALSE;
}
