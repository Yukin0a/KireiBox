#include <android/log.h>
#include <aaudio/AAudio.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <jni.h>

#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <cstdint>
#include <atomic>
#include <sys/mman.h>
#include <sys/uio.h>
#include <unistd.h>
#include <time.h>

#include "krkr_bytehook.h"
#include "kirei_upscale.h"
#include <EGL/egl.h>
#include <GLES3/gl3.h>

namespace {

constexpr const char* kTag = "KrkrBridge";
constexpr const char* kGetSceneSymbol = "_ZN12TVPMainScene11GetInstanceEv";
constexpr const char* kStartupSymbol = "_ZN12TVPMainScene11startupFromERKSs";
constexpr const char* kUpdateSymbol = "_ZN12TVPMainScene6updateEf";
constexpr const char* kConsoleLogUtf16Symbol = "_ZN3TJS13TVPConsoleLogEPKDs";
constexpr size_t kUiFormContainerOffset = 0x348;
constexpr size_t kUiFormCountVtableOffset = 0x238;

using GetScene = void* (*)();

// Forward declaration so LegacyCowString's constructor can increment the
// leak counter; the definition lives with the other globals below.
extern std::atomic<int> gLeakedCowStringCount;

// libgame was built against the old GNU libstdc++ copy-on-write string ABI.
// Its startupFrom symbol receives a one-word string object that points to the
// character data; the three words immediately before that data are length,
// capacity and reference count. Passing std::__ndk1::string here corrupts the
// engine, despite the same mangled "Ss" spelling in the game symbol.
//
// OWNERSHIP: startupFrom retains this legacy string object after returning.
// The KRKR process is short-lived (one launch per process invocation),
// so the one allocation per launch is intentionally leaked. A debug counter
// is tracked below for diagnostic visibility.
struct LegacyCowString {
    char* data = nullptr;

    explicit LegacyCowString(const std::string& value) {
        constexpr size_t kHeaderSize = sizeof(size_t) * 3;
        const size_t size = value.size();
        auto* header = static_cast<unsigned char*>(std::malloc(kHeaderSize + size + 1));
        if (header == nullptr) return;
        auto* words = reinterpret_cast<size_t*>(header);
        words[0] = size;
        words[1] = size;
        words[2] = 1;
        data = reinterpret_cast<char*>(header + kHeaderSize);
        std::memcpy(data, value.data(), size);
        data[size] = '\0';
        gLeakedCowStringCount.fetch_add(1, std::memory_order_relaxed);
    }

    // startupFrom retains this legacy string object after returning. The old
    // bridge intentionally leaked the one allocation per process launch; the
    // KRKR process is short-lived, so preserve that ownership contract.
    ~LegacyCowString() = default;

    LegacyCowString(const LegacyCowString&) = delete;
    LegacyCowString& operator=(const LegacyCowString&) = delete;
};

using StartupFrom = void (*)(void*, const LegacyCowString&);
using Update = void (*)(void*, float);
using UiFormCount = int (*)(void*);
using OpenFn = int (*)(const char*, int, ...);
using ConsoleLogUtf16 = void (*)(const char16_t*);
using AAudioOpenStream = aaudio_result_t (*)(AAudioStreamBuilder*, AAudioStream**);
using AAudioStreamCommand = aaudio_result_t (*)(AAudioStream*);

struct GameApi {
    std::string library;
    void* handle = nullptr;
    GetScene getScene = nullptr;
    StartupFrom startupFrom = nullptr;
    Update update = nullptr;
};

JavaVM* gVm = nullptr;
jclass gBridgeClass = nullptr;
jmethodID gConsoleLineMethod = nullptr;
std::mutex gMutex;
GameApi gGame;
std::string gPathPrefix;
KrkrByteHook gByteHook;
void* gOpenStub = nullptr;
void* gOpen64Stub = nullptr;
void* gConsoleLogStub = nullptr;
std::atomic<bool> gConsoleLogHookInstalled{false};
std::atomic<Update> gOriginalSceneUpdate{nullptr};
void** gSceneUpdateSlot = nullptr;
std::atomic<int> gLeakedCowStringCount{0};
std::atomic<bool> gGameReadyReported{false};
std::atomic<int> gLastLaunchReadiness{-1};
std::mutex gAudioMutex;
AAudioOpenStream gOriginalAAudioOpenStream = nullptr;
AAudioStreamCommand gOriginalAAudioClose = nullptr;
AAudioStreamCommand gOriginalAAudioStart = nullptr;
AAudioStream* gAAudioStream = nullptr;
bool gAAudioPaused = false;
bool gAudioForegroundRequested = true;
int64_t gFirstSceneUpdateNs = 0;
constexpr int64_t kMenuShrinkWaitNs = 1200LL * 1000LL * 1000LL;

bool setWritablePointer(void** slot, void* value);

bool supportedGameLibrary(const char* library) {
    return library != nullptr
            && (std::strcmp(library, "libgame.so") == 0
                    || std::strcmp(library, "libgame134.so") == 0
                    || std::strcmp(library, "libgame126.so") == 0);
}

bool isKrkrGameCaller(const char* callerPathName, void*) {
    return callerPathName != nullptr
            && (std::strstr(callerPathName, "libgame.so") != nullptr
                    || std::strstr(callerPathName, "libgame134.so") != nullptr
                    || std::strstr(callerPathName, "libgame126.so") != nullptr);
}

void notifyConsoleLine(const char16_t* text) {
    if (gVm == nullptr || gBridgeClass == nullptr || gConsoleLineMethod == nullptr || text == nullptr) return;
    size_t length = 0;
    while (text[length] != 0 && length < 4096) ++length;
    if (length == 0) return;

    JNIEnv* env = nullptr;
    bool attached = false;
    if (gVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (gVm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    }
    jstring line = env->NewString(
            reinterpret_cast<const jchar*>(text),
            static_cast<jsize>(length));
    if (line != nullptr) {
        env->CallStaticVoidMethod(gBridgeClass, gConsoleLineMethod, line);
        env->DeleteLocalRef(line);
    }
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    if (attached) gVm->DetachCurrentThread();
}

void hookedConsoleLogUtf16(const char16_t* text) {
    auto original = reinterpret_cast<ConsoleLogUtf16>(gByteHook.previous(gConsoleLogStub));
    if (original != nullptr) original(text);
    notifyConsoleLine(text);
    gByteHook.popStack(__builtin_return_address(0));
}

bool installConsoleLogHook() {
    if (gConsoleLogHookInstalled.load()) return true;
    if (!gByteHook.load(kTag)) return false;
    if (gConsoleLogStub == nullptr) {
        gConsoleLogStub = gByteHook.hookPartial(
                isKrkrGameCaller,
                kConsoleLogUtf16Symbol,
                reinterpret_cast<void*>(hookedConsoleLogUtf16));
    }
    const bool installed = gConsoleLogStub != nullptr;
    gConsoleLogHookInstalled.store(installed);
    __android_log_print(
            installed ? ANDROID_LOG_INFO : ANDROID_LOG_WARN,
            kTag,
            "TVPConsoleLog UTF-16 hook %s stub=%p",
            installed ? "installed" : "unavailable",
            gConsoleLogStub);
    return installed;
}

bool installArm64BranchHook(void* target, void* replacement, void** original) {
#if defined(__aarch64__)
    if (target == nullptr || replacement == nullptr || original == nullptr) return false;
    const uint32_t instruction = *static_cast<const uint32_t*>(target);
    if ((instruction & 0xFC000000u) != 0x14000000u) {
        __android_log_print(ANDROID_LOG_ERROR, kTag,
                            "native branch hook rejected instruction=%08x", instruction);
        return false;
    }
    int64_t originalImmediate = static_cast<int64_t>(instruction & 0x03FFFFFFu);
    if ((originalImmediate & (1LL << 25)) != 0) originalImmediate |= ~((1LL << 26) - 1LL);
    const uintptr_t targetAddress = reinterpret_cast<uintptr_t>(target);
    const uintptr_t originalAddress = static_cast<uintptr_t>(
            static_cast<int64_t>(targetAddress) + (originalImmediate << 2));
    const int64_t replacementDelta = static_cast<int64_t>(reinterpret_cast<uintptr_t>(replacement))
            - static_cast<int64_t>(targetAddress);
    if ((replacementDelta & 0x3LL) != 0
            || replacementDelta < -(1LL << 27)
            || replacementDelta >= (1LL << 27)) {
        __android_log_print(ANDROID_LOG_ERROR, kTag,
                            "native branch hook rejected delta=%lld",
                            static_cast<long long>(replacementDelta));
        return false;
    }
    const uint32_t redirect = 0x14000000u
            | (static_cast<uint32_t>(replacementDelta >> 2) & 0x03FFFFFFu);
    const long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) return false;
    const uintptr_t page = targetAddress & ~static_cast<uintptr_t>(pageSize - 1);
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(pageSize),
                 PROT_READ | PROT_WRITE | PROT_EXEC) != 0) return false;
    std::memcpy(target, &redirect, sizeof(redirect));
    __builtin___clear_cache(reinterpret_cast<char*>(target),
                            reinterpret_cast<char*>(target) + sizeof(redirect));
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(pageSize),
                 PROT_READ | PROT_EXEC) != 0) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "native branch text protection restore failed");
    }
    *original = reinterpret_cast<void*>(originalAddress);
    return true;
#else
    (void) target;
    (void) replacement;
    (void) original;
    return false;
#endif
}

aaudio_result_t hookedAAudioOpenStream(AAudioStreamBuilder* builder, AAudioStream** stream) {
    if (gOriginalAAudioOpenStream == nullptr) return AAUDIO_ERROR_INTERNAL;
    const aaudio_result_t result = gOriginalAAudioOpenStream(builder, stream);
    AAudioStream* opened = result == AAUDIO_OK && stream != nullptr ? *stream : nullptr;
    {
        std::lock_guard<std::mutex> lock(gAudioMutex);
        gAAudioStream = opened;
        gAAudioPaused = opened != nullptr && !gAudioForegroundRequested;
    }
    __android_log_print(opened != nullptr ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kTag,
                        "captured KRKR AAudio stream=%p result=%d", opened, result);
    return result;
}

aaudio_result_t hookedAAudioStart(AAudioStream* stream) {
    {
        std::lock_guard<std::mutex> lock(gAudioMutex);
        if (gAAudioStream == stream && !gAudioForegroundRequested) {
            gAAudioPaused = true;
            __android_log_print(ANDROID_LOG_INFO, kTag,
                                "suppressed KRKR AAudio start while background stream=%p", stream);
            return AAUDIO_OK;
        }
    }
    if (gOriginalAAudioStart == nullptr) return AAUDIO_ERROR_INTERNAL;
    const aaudio_result_t result = gOriginalAAudioStart(stream);
    {
        std::lock_guard<std::mutex> lock(gAudioMutex);
        if (gAAudioStream != stream) return result;
        gAAudioPaused = result != AAUDIO_OK;
    }
    return result;
}

aaudio_result_t hookedAAudioClose(AAudioStream* stream) {
    {
        std::lock_guard<std::mutex> lock(gAudioMutex);
        if (gAAudioStream == stream) {
            gAAudioStream = nullptr;
            gAAudioPaused = false;
        }
    }
    return gOriginalAAudioClose == nullptr ? AAUDIO_ERROR_INTERNAL : gOriginalAAudioClose(stream);
}

bool prepareAAudioCapture() {
    if (gOriginalAAudioOpenStream != nullptr) return true;
    void* aaudioHandle = dlopen("libaaudio.so", RTLD_NOW | RTLD_LOCAL);
    void* openTarget = aaudioHandle == nullptr
            ? nullptr : dlsym(aaudioHandle, "AAudioStreamBuilder_openStream");
    void* closeTarget = aaudioHandle == nullptr
            ? nullptr : dlsym(aaudioHandle, "AAudioStream_close");
    void* startTarget = aaudioHandle == nullptr
            ? nullptr : dlsym(aaudioHandle, "AAudioStream_requestStart");
    const bool openInstalled = installArm64BranchHook(
            openTarget, reinterpret_cast<void*>(hookedAAudioOpenStream),
            reinterpret_cast<void**>(&gOriginalAAudioOpenStream));
    const bool closeInstalled = installArm64BranchHook(
            closeTarget, reinterpret_cast<void*>(hookedAAudioClose),
            reinterpret_cast<void**>(&gOriginalAAudioClose));
    const bool startInstalled = installArm64BranchHook(
            startTarget, reinterpret_cast<void*>(hookedAAudioStart),
            reinterpret_cast<void**>(&gOriginalAAudioStart));
    __android_log_print(openInstalled ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, kTag,
                        "KRKR pre-load AAudio capture open=%d close=%d start=%d target=%p",
                        openInstalled, closeInstalled, startInstalled, openTarget);
    return openInstalled && startInstalled;
}

std::string takeString(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

bool resolveGameLocked(const char* library) {
    if (!supportedGameLibrary(library)) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "unsupported game library: %s",
                            library == nullptr ? "(null)" : library);
        return false;
    }
    if (gGame.handle != nullptr) {
        if (gGame.library == library) return true;
        __android_log_print(ANDROID_LOG_ERROR, kTag, "refusing to switch game library %s -> %s",
                            gGame.library.c_str(), library);
        return false;
    }

    void* handle = dlopen(library, RTLD_NOW | RTLD_LOCAL);
    if (handle == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "dlopen %s failed: %s", library, dlerror());
        return false;
    }
    auto getScene = reinterpret_cast<GetScene>(dlsym(handle, kGetSceneSymbol));
    auto startupFrom = reinterpret_cast<StartupFrom>(dlsym(handle, kStartupSymbol));
    auto update = reinterpret_cast<Update>(dlsym(handle, kUpdateSymbol));
    if (getScene == nullptr || startupFrom == nullptr || update == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag,
                            "required KRKR symbols missing in %s scene=%p startup=%p update=%p error=%s", library,
                            reinterpret_cast<void*>(getScene), reinterpret_cast<void*>(startupFrom),
                            reinterpret_cast<void*>(update), dlerror());
        dlclose(handle);
        return false;
    }
    gGame.library = library;
    gGame.handle = handle;
    gGame.getScene = getScene;
    gGame.startupFrom = startupFrom;
    gGame.update = update;
    __android_log_print(ANDROID_LOG_INFO, kTag, "initialized %s scene=%p startup=%p update=%p", library,
                        reinterpret_cast<void*>(getScene), reinterpret_cast<void*>(startupFrom),
                        reinterpret_cast<void*>(update));
    return true;
}

bool setAudioForegroundLocked(bool foreground) {
    std::lock_guard<std::mutex> audioLock(gAudioMutex);
    gAudioForegroundRequested = foreground;
    if (foreground && !gAAudioPaused) return true;
    if (gAAudioStream == nullptr) {
        return true;
    }
    void* aaudioHandle = dlopen("libaaudio.so", RTLD_NOW | RTLD_LOCAL);
    auto requestPause = reinterpret_cast<AAudioStreamCommand>(
            aaudioHandle == nullptr ? nullptr : dlsym(aaudioHandle, "AAudioStream_requestPause"));
    if (requestPause == nullptr || gOriginalAAudioStart == nullptr) return false;

    if (!foreground) {
        if (gAAudioPaused) return true;
        const aaudio_result_t result = requestPause(gAAudioStream);
        gAAudioPaused = result == AAUDIO_OK;
        __android_log_print(gAAudioPaused ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kTag,
                            "KRKR AAudio pause stream=%p result=%d", gAAudioStream, result);
        return gAAudioPaused;
    }

    const aaudio_result_t result = gOriginalAAudioStart(gAAudioStream);
    gAAudioPaused = result != AAUDIO_OK;
    __android_log_print(!gAAudioPaused ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kTag,
                        "KRKR AAudio resume stream=%p result=%d", gAAudioStream, result);
    return !gAAudioPaused;
}

bool setWritablePointer(void** slot, void* value) {
    if (slot == nullptr) return false;
    const long pageSize = sysconf(_SC_PAGESIZE);
    if (pageSize <= 0) return false;
    const uintptr_t address = reinterpret_cast<uintptr_t>(slot);
    const uintptr_t page = address & ~static_cast<uintptr_t>(pageSize - 1);
    if (mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(pageSize),
                 PROT_READ | PROT_WRITE) != 0) return false;
    *slot = value;
    __builtin___clear_cache(reinterpret_cast<char*>(slot), reinterpret_cast<char*>(slot + 1));
    return mprotect(reinterpret_cast<void*>(page), static_cast<size_t>(pageSize), PROT_READ) == 0;
}

void notifyGameReady() {
    if (gVm == nullptr) return;
    JNIEnv* env = nullptr;
    bool attached = false;
    if (gVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (gVm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    }
    jclass bridge = env->FindClass("bridge/NativeBridge");
    if (bridge != nullptr) {
        jmethodID callback = env->GetStaticMethodID(bridge, "onKrkrGameReady", "()V");
        if (callback != nullptr) env->CallStaticVoidMethod(bridge, callback);
        env->DeleteLocalRef(bridge);
    }
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (attached) gVm->DetachCurrentThread();
}

void hookedSceneUpdate(void* scene, float dt) {
    Update original = gOriginalSceneUpdate.load();
    if (original != nullptr) original(scene, dt);
    if (gGameReadyReported.load()) return;

    timespec now{};
    clock_gettime(CLOCK_MONOTONIC, &now);
    const int64_t nowNs = static_cast<int64_t>(now.tv_sec) * 1000LL * 1000LL * 1000LL + now.tv_nsec;
    if (gFirstSceneUpdateNs == 0) {
        // doStartup schedules this update immediately after calling
        // TVPGameMainMenu::shrinkWithTime(1.0f). Do not expose that menu while
        // its move/fade action is still running.
        gFirstSceneUpdateNs = nowNs;
        __android_log_print(ANDROID_LOG_INFO, kTag, "TVPMainScene first update; waiting for menu shrink");
        return;
    }
    if (nowNs - gFirstSceneUpdateNs < kMenuShrinkWaitNs) return;

    if (!gGameReadyReported.exchange(true)) {
        if (gSceneUpdateSlot != nullptr) {
            // Restore after the one-off transition window so the hook has no
            // steady-state per-frame cost.
            setWritablePointer(gSceneUpdateSlot, reinterpret_cast<void*>(original));
        }
        const int leakedCount = gLeakedCowStringCount.load(std::memory_order_relaxed);
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "TVPMainScene startup completed; menu shrink finished; leakedCowStrings=%d",
                            leakedCount);
        notifyGameReady();
    }
}

bool installGameReadySignal(void* scene) {
    if (scene == nullptr || gGame.update == nullptr) return false;
    if (gSceneUpdateSlot != nullptr) return true;
    auto** vtable = *reinterpret_cast<void***>(scene);
    if (vtable == nullptr) return false;
    for (size_t index = 0; index < 256; ++index) {
        if (vtable[index] != reinterpret_cast<void*>(gGame.update)) continue;
        gOriginalSceneUpdate.store(gGame.update);
        if (!setWritablePointer(&vtable[index], reinterpret_cast<void*>(hookedSceneUpdate))) {
            gOriginalSceneUpdate.store(nullptr);
            __android_log_print(ANDROID_LOG_ERROR, kTag, "TVPMainScene update vtable patch failed index=%zu", index);
            return false;
        }
        gSceneUpdateSlot = &vtable[index];
        gGameReadyReported.store(false);
        gFirstSceneUpdateNs = 0;
        __android_log_print(ANDROID_LOG_INFO, kTag, "TVPMainScene ready signal installed vtableIndex=%zu", index);
        return true;
    }
    __android_log_print(ANDROID_LOG_ERROR, kTag, "TVPMainScene update not found in vtable");
    return false;
}

bool isLaunchSceneReady(void* scene) {
    if (scene == nullptr) return false;
    auto* uiForms = *reinterpret_cast<void**>(reinterpret_cast<uintptr_t>(scene) + kUiFormContainerOffset);
    if (uiForms == nullptr) return false;
    auto** vtable = *reinterpret_cast<void***>(uiForms);
    if (vtable == nullptr) return false;
    auto count = reinterpret_cast<UiFormCount>(
            vtable[kUiFormCountVtableOffset / sizeof(*vtable)]);
    const int formCount = count(uiForms);
    const int previous = gLastLaunchReadiness.exchange(formCount);
    if (previous != formCount) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "launch UI forms ready count=%d", formCount);
    }
    return formCount > 0;
}

bool pathMatchesPrefix(const char* path) {
    std::lock_guard<std::mutex> lock(gMutex);
    return path != nullptr && !gPathPrefix.empty()
            && std::strncmp(path, gPathPrefix.c_str(), gPathPrefix.size()) == 0;
}

int callOriginal(OpenFn original, const char* path, int flags, mode_t mode) {
    if (original == nullptr) return -1;
    if ((flags & O_CREAT) != 0) return original(path, flags, mode);
    return original(path, flags);
}

int callJavaOpen(const char* path, int flags) {
    if (gVm == nullptr || path == nullptr) return -1;
    JNIEnv* env = nullptr;
    bool attached = false;
    if (gVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (gVm->AttachCurrentThread(&env, nullptr) != JNI_OK) return -1;
        attached = true;
    }

    int fd = -1;
    jclass clazz = env->FindClass("bridge/NativeBridge");
    if (clazz != nullptr) {
        jmethodID method = env->GetStaticMethodID(clazz, "open", "(Ljava/lang/String;I)I");
        if (method != nullptr) {
            jstring javaPath = env->NewStringUTF(path);
            if (javaPath != nullptr) {
                fd = env->CallStaticIntMethod(clazz, method, javaPath, flags);
                env->DeleteLocalRef(javaPath);
            }
        }
        env->DeleteLocalRef(clazz);
    }
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        fd = -1;
    }
    if (attached) gVm->DetachCurrentThread();
    return fd;
}

int hookOpenCommon(void* hookStub, const char* path, int flags, va_list arguments) {
    mode_t mode = 0;
    if ((flags & O_CREAT) != 0) mode = static_cast<mode_t>(va_arg(arguments, int));
    auto original = reinterpret_cast<OpenFn>(gByteHook.previous(hookStub));
    if (!pathMatchesPrefix(path)) return callOriginal(original, path, flags, mode);

    const int fd = callJavaOpen(path, flags);
    if (fd >= 0) return fd;
    return callOriginal(original, path, flags, mode);
}

int hookedOpen(const char* path, int flags, ...) {
    va_list arguments;
    va_start(arguments, flags);
    const int result = hookOpenCommon(gOpenStub, path, flags, arguments);
    va_end(arguments);
    gByteHook.popStack(__builtin_return_address(0));
    return result;
}

int hookedOpen64(const char* path, int flags, ...) {
    va_list arguments;
    va_start(arguments, flags);
    const int result = hookOpenCommon(gOpen64Stub, path, flags, arguments);
    va_end(arguments);
    gByteHook.popStack(__builtin_return_address(0));
    return result;
}

// ---------------------------------------------------------------------------
// In-game menu bridge. KireiBox draws its own floating menu, so the
// Kirikiroid2 TVPGameMainMenu bar (exit / keyboard / mouse / window / game
// menu) is hidden once the game runs, and the overlay drives the engine through
// exported symbols. Everything here runs on the Cocos GL thread.
// ---------------------------------------------------------------------------
constexpr const char* kGameMenuVtableSymbol = "_ZTV15TVPGameMainMenu";
constexpr size_t kSceneScanBytes = 0x1000;

enum MenuCommand : int {
    kMenuAttach = 0,
    kMenuOpenGameMenu = 1,
    kMenuExit = 2,
    kMenuToggleMouse = 3,
    kMenuQueryMouse = 4,
};

using NodeSetVisible = void (*)(void*, bool);
using NodeOnExit = void (*)(void*);
using NodeGetChildren = void* (*)(void*);
using SeekWidgetByName = void* (*)(void*, const LegacyCowString&);
using WidgetReleaseUp = void (*)(void*);
using SceneAction = void (*)(void*);
using SceneQuery = bool (*)(const void*);

struct MenuApi {
    bool resolved = false;
    uintptr_t menuVptr = 0;
    NodeSetVisible setVisible = nullptr;
    NodeOnExit onExit = nullptr;
    NodeGetChildren getChildren = nullptr;
    SeekWidgetByName seekWidget = nullptr;
    WidgetReleaseUp releaseUp = nullptr;
    SceneAction toggleMouse = nullptr;
    SceneQuery isMouseMode = nullptr;
    void* menu = nullptr;
    void* gameMenuButton = nullptr;
    void* exitButton = nullptr;
};

MenuApi gMenu;

uintptr_t untagPointer(uintptr_t value) {
    // Heap pointers carry a top-byte tag on Android 11+; syscalls want it stripped.
    return value & ((static_cast<uintptr_t>(1) << 56) - 1);
}

// Reads one word without faulting on garbage: the scene scan below looks at
// arbitrary members, most of which are not pointers.
bool readWord(uintptr_t address, uintptr_t* out) {
    iovec local{out, sizeof(*out)};
    iovec remote{reinterpret_cast<void*>(untagPointer(address)), sizeof(*out)};
    return process_vm_readv(getpid(), &local, 1, &remote, 1, 0) == static_cast<ssize_t>(sizeof(*out));
}

bool resolveMenuApi(void* handle) {
    if (gMenu.resolved) return true;
    if (handle == nullptr) return false;
    auto* vtable = static_cast<unsigned char*>(dlsym(handle, kGameMenuVtableSymbol));
    gMenu.setVisible = reinterpret_cast<NodeSetVisible>(dlsym(handle, "_ZN7cocos2d4Node10setVisibleEb"));
    gMenu.onExit = reinterpret_cast<NodeOnExit>(dlsym(handle, "_ZN7cocos2d4Node6onExitEv"));
    gMenu.getChildren = reinterpret_cast<NodeGetChildren>(dlsym(handle, "_ZN7cocos2d4Node11getChildrenEv"));
    gMenu.seekWidget = reinterpret_cast<SeekWidgetByName>(
            dlsym(handle, "_ZN7cocos2d2ui6Helper16seekWidgetByNameEPNS0_6WidgetERKSs"));
    gMenu.releaseUp = reinterpret_cast<WidgetReleaseUp>(dlsym(handle, "_ZN7cocos2d2ui6Widget14releaseUpEventEv"));
    gMenu.toggleMouse = reinterpret_cast<SceneAction>(
            dlsym(handle, "_ZN12TVPMainScene24toggleVirtualMouseCursorEv"));
    gMenu.isMouseMode = reinterpret_cast<SceneQuery>(dlsym(handle, "_ZNK12TVPMainScene18isVirtualMouseModeEv"));
    if (vtable == nullptr || gMenu.setVisible == nullptr || gMenu.onExit == nullptr
            || gMenu.getChildren == nullptr || gMenu.seekWidget == nullptr || gMenu.releaseUp == nullptr
            || gMenu.toggleMouse == nullptr || gMenu.isMouseMode == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "menu bridge symbols missing vtable=%p", vtable);
        return false;
    }
    // Objects point two words into their vtable (offset-to-top, typeinfo).
    gMenu.menuVptr = reinterpret_cast<uintptr_t>(vtable) + 2 * sizeof(void*);
    gMenu.resolved = true;
    return true;
}

// TVPMainScene::_gameMenu has no accessor; find the member whose object has
// the TVPGameMainMenu vtable. Works for every bundled engine version.
void* findGameMenu(void* scene) {
    const uintptr_t base = reinterpret_cast<uintptr_t>(scene);
    for (size_t offset = 0; offset < kSceneScanBytes; offset += sizeof(void*)) {
        uintptr_t candidate = 0;
        if (!readWord(base + offset, &candidate) || candidate == 0 || (candidate & 7u) != 0) continue;
        uintptr_t vptr = 0;
        if (!readWord(candidate, &vptr) || vptr != gMenu.menuVptr) continue;
        __android_log_print(ANDROID_LOG_INFO, kTag, "native game menu found at scene+0x%zx", offset);
        return reinterpret_cast<void*>(candidate);
    }
    return nullptr;
}

// The CSB root is the menu node's only child; the buttons live below it.
void* findMenuButton(const char* name) {
    if (gMenu.menu == nullptr) return nullptr;
    auto* children = static_cast<void**>(gMenu.getChildren(gMenu.menu));
    if (children == nullptr) return nullptr;
    auto** begin = static_cast<void**>(children[0]);
    auto** end = static_cast<void**>(children[1]);
    if (begin == nullptr || end <= begin) return nullptr;
    // Cached per button, so each name string is allocated once per process.
    static_assert(sizeof(LegacyCowString) == sizeof(char*), "COW string must be one word");
    auto* legacyName = new LegacyCowString(name);
    if (legacyName->data == nullptr) return nullptr;
    void* button = gMenu.seekWidget(begin[0], *legacyName);
    __android_log_print(button != nullptr ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kTag,
                        "native menu button %s=%p", name, button);
    return button;
}

bool attachMenu(void* scene) {
    if (gMenu.menu != nullptr) return true;
    void* menu = findGameMenu(scene);
    if (menu == nullptr) return false;
    gMenu.menu = menu;
    // Hide the bar and pause its touch listeners (handler drag and background
    // tap) recursively. It stays alive because the scene keeps calling into it
    // (KEY_MENU toggles it, KEY_BACK checks isShrinked).
    gMenu.setVisible(menu, false);
    gMenu.onExit(menu);
    gMenu.gameMenuButton = findMenuButton("btn_gamemenu");
    gMenu.exitButton = findMenuButton("btn_exit");
    __android_log_print(ANDROID_LOG_INFO, kTag, "native game menu hidden; KireiBox menu attached");
    return true;
}

int runMenuCommand(int command) {
    void* handle = nullptr;
    GetScene getScene = nullptr;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        handle = gGame.handle;
        getScene = gGame.getScene;
    }
    if (getScene == nullptr || !resolveMenuApi(handle)) return -1;
    void* scene = getScene();
    if (scene == nullptr) return -1;
    switch (command) {
        case kMenuAttach:
            return attachMenu(scene) ? 1 : 0;
        case kMenuOpenGameMenu:
        case kMenuExit: {
            if (!attachMenu(scene)) return -1;
            void* button = command == kMenuExit ? gMenu.exitButton : gMenu.gameMenuButton;
            if (button == nullptr) return -1;
            gMenu.releaseUp(button);
            return 1;
        }
        case kMenuToggleMouse:
            gMenu.toggleMouse(scene);
            return gMenu.isMouseMode(scene) ? 1 : 0;
        case kMenuQueryMouse:
            return gMenu.isMouseMode(scene) ? 1 : 0;
        default:
            return -1;
    }
}

// ---------------------------------------------------------------------------
// Game menu tree (Window.menu) for the KireiBox menu page.
//
// The engine exports nothing that reaches the TJS menu, but the hidden
// "btn_gamemenu" builds TVPInGameMenuForm::create(title, rootItem) through
// libgame's PLT (1.3.4 and 1.3.9). Hooking that call hands us the root
// tTJSNI_MenuItem; the form it built is popped again before it is ever drawn.
// Items are then read with fault-safe reads at the field offsets of
// tTJSNI_MenuItem (checked against GetCaption/GetChecked/GetGroup/GetRadio in
// both binaries) and clicked through the item's TJS object (fireClick), which
// is what the engine's own menu form does via OnClick().
// 1.2.6 has no PLT entry: the hook never fires and the native form opens as
// before.
// ---------------------------------------------------------------------------
constexpr const char* kMenuFormCreateSymbol = "_ZN17TVPInGameMenuForm6createERKSsP15tTJSNI_MenuItem";
constexpr const char* kPopUIFormSymbol = "_ZN12TVPMainScene9popUIFormEPN7cocos2d4NodeENS_9eLeaveAniE";
constexpr uintptr_t kItemChildrenBegin = 0x08;
constexpr uintptr_t kItemChildrenEnd = 0x10;
constexpr uintptr_t kItemOwner = 0x30;
constexpr uintptr_t kItemParent = 0x48;
constexpr uintptr_t kItemCaption = 0x68;
constexpr uintptr_t kItemFlags = 0x78;  // attached, checked, enabled, radio, visible
constexpr uintptr_t kItemGroup = 0x80;
constexpr uintptr_t kStringLong = 0x08;
constexpr uintptr_t kStringShort = 0x10;
constexpr uintptr_t kStringLength = 0x3c;
constexpr int kStringShortMax = 21;
constexpr size_t kMenuMaxChildren = 256;
constexpr int kMenuMaxDepth = 6;

using MenuFormCreate = void* (*)(const LegacyCowString&, void*);
using ScenePopForm = void (*)(void*, void*, int);
// iTJSDispatch2::FuncCall, vtable slot 2.
using TjsFuncCall = int32_t (*)(void*, uint32_t, const char16_t*, uint32_t*, void*, int32_t, void**, void*);

void* gMenuFormCreateStub = nullptr;
ScenePopForm gPopUIForm = nullptr;
bool gMenuCapture = false;
bool gMenuHookSeen = false;
void* gCapturedMenu = nullptr;
void* gCapturedForm = nullptr;
void* gMenuRoot = nullptr;

void* hookedMenuFormCreate(const LegacyCowString& title, void* item) {
    auto original = reinterpret_cast<MenuFormCreate>(gByteHook.previous(gMenuFormCreateStub));
    void* form = original != nullptr ? original(title, item) : nullptr;
    gMenuHookSeen = true;
    if (gMenuCapture) {
        gCapturedMenu = item;
        gCapturedForm = form;
    }
    gByteHook.popStack(__builtin_return_address(0));
    return form;
}

bool readBytes(uintptr_t address, void* out, size_t size) {
    iovec local{out, size};
    iovec remote{reinterpret_cast<void*>(untagPointer(address)), size};
    return process_vm_readv(getpid(), &local, 1, &remote, 1, 0) == static_cast<ssize_t>(size);
}

bool installMenuFormHook(void* handle) {
    if (gMenuFormCreateStub != nullptr) return true;
    if (gPopUIForm == nullptr && handle != nullptr) {
        gPopUIForm = reinterpret_cast<ScenePopForm>(dlsym(handle, kPopUIFormSymbol));
    }
    if (gPopUIForm == nullptr || !gByteHook.load(kTag)) return false;
    gMenuFormCreateStub = gByteHook.hookPartial(
            isKrkrGameCaller, kMenuFormCreateSymbol, reinterpret_cast<void*>(hookedMenuFormCreate));
    __android_log_print(ANDROID_LOG_INFO, kTag, "menu form hook stub=%p", gMenuFormCreateStub);
    return gMenuFormCreateStub != nullptr;
}

struct MenuItemView {
    uintptr_t vptr = 0;
    uintptr_t childrenBegin = 0;
    uintptr_t childrenEnd = 0;
    uintptr_t owner = 0;
    uintptr_t parent = 0;
    uintptr_t caption = 0;
    uint8_t flags[5] = {};
    int32_t group = 0;
};

bool readMenuItem(uintptr_t item, MenuItemView* out) {
    return item != 0
            && readWord(item, &out->vptr)
            && readWord(item + kItemChildrenBegin, &out->childrenBegin)
            && readWord(item + kItemChildrenEnd, &out->childrenEnd)
            && readWord(item + kItemOwner, &out->owner)
            && readWord(item + kItemParent, &out->parent)
            && readWord(item + kItemCaption, &out->caption)
            && readBytes(item + kItemFlags, out->flags, sizeof(out->flags))
            && readBytes(item + kItemGroup, &out->group, sizeof(out->group));
}

size_t childCount(const MenuItemView& view) {
    if (view.childrenEnd < view.childrenBegin) return SIZE_MAX;
    const uintptr_t bytes = view.childrenEnd - view.childrenBegin;
    if (bytes % sizeof(void*) != 0) return SIZE_MAX;
    return bytes / sizeof(void*);
}

// A child is accepted only with the root's vtable and a back pointer to its
// parent, so a layout mismatch reads as "no menu" instead of garbage.
bool childAt(uintptr_t parent, const MenuItemView& parentView, size_t index, uintptr_t* child,
             MenuItemView* childView) {
    if (index >= childCount(parentView)) return false;
    if (!readWord(parentView.childrenBegin + index * sizeof(void*), child)) return false;
    return readMenuItem(*child, childView) && childView->vptr == parentView.vptr
            && untagPointer(childView->parent) == untagPointer(parent);
}

std::u16string readCaption(uintptr_t string) {
    std::u16string text;
    if (string == 0) return text;
    uintptr_t longString = 0;
    int32_t length = 0;
    if (!readWord(string + kStringLong, &longString)
            || !readBytes(string + kStringLength, &length, sizeof(length))
            || length <= 0 || length > 1024) {
        return text;
    }
    if (longString == 0 && length > kStringShortMax) return text;
    text.resize(static_cast<size_t>(length));
    const uintptr_t source = longString != 0 ? longString : string + kStringShort;
    if (!readBytes(source, &text[0], text.size() * sizeof(char16_t))) text.clear();
    return text;
}

void appendJsonString(std::string* out, const std::u16string& text) {
    out->push_back('"');
    for (size_t i = 0; i < text.size(); ++i) {
        uint32_t code = text[i];
        if (code >= 0xD800 && code <= 0xDBFF && i + 1 < text.size()
                && text[i + 1] >= 0xDC00 && text[i + 1] <= 0xDFFF) {
            code = 0x10000 + ((code - 0xD800) << 10) + (text[i + 1] - 0xDC00);
            ++i;
        } else if (code >= 0xD800 && code <= 0xDFFF) {
            code = 0xFFFD;
        }
        if (code == '"' || code == '\\') {
            out->push_back('\\');
            out->push_back(static_cast<char>(code));
        } else if (code < 0x20) {
            char escape[8];
            std::snprintf(escape, sizeof(escape), "\\u%04x", code);
            out->append(escape);
        } else if (code < 0x80) {
            out->push_back(static_cast<char>(code));
        } else if (code < 0x800) {
            out->push_back(static_cast<char>(0xC0 | (code >> 6)));
            out->push_back(static_cast<char>(0x80 | (code & 0x3F)));
        } else if (code < 0x10000) {
            out->push_back(static_cast<char>(0xE0 | (code >> 12)));
            out->push_back(static_cast<char>(0x80 | ((code >> 6) & 0x3F)));
            out->push_back(static_cast<char>(0x80 | (code & 0x3F)));
        } else {
            out->push_back(static_cast<char>(0xF0 | (code >> 18)));
            out->push_back(static_cast<char>(0x80 | ((code >> 12) & 0x3F)));
            out->push_back(static_cast<char>(0x80 | ((code >> 6) & 0x3F)));
            out->push_back(static_cast<char>(0x80 | (code & 0x3F)));
        }
    }
    out->push_back('"');
}

// [{"i":index,"t":caption,"c":checked,"e":enabled,"r":radio,"s":[children]}...]
// Hidden items and "+" placeholders are left out, like the engine's own form.
bool appendMenuChildren(std::string* out, uintptr_t item, const MenuItemView& view, int depth) {
    const size_t count = childCount(view);
    if (count == SIZE_MAX || count > kMenuMaxChildren) return false;
    out->push_back('[');
    bool first = true;
    for (size_t i = 0; i < count; ++i) {
        uintptr_t child = 0;
        MenuItemView childView;
        if (!childAt(item, view, i, &child, &childView)) return false;
        const bool visible = childView.flags[4] != 0;
        const std::u16string caption = readCaption(childView.caption);
        if (!visible || caption.empty() || caption == u"+") continue;
        if (!first) out->push_back(',');
        first = false;
        char head[32];
        std::snprintf(head, sizeof(head), "{\"i\":%zu,\"t\":", i);
        out->append(head);
        appendJsonString(out, caption);
        char flags[64];
        std::snprintf(flags, sizeof(flags), ",\"c\":%d,\"e\":%d,\"r\":%d",
                      childView.flags[1] != 0 ? 1 : 0, childView.flags[2] != 0 ? 1 : 0,
                      (childView.flags[3] != 0 || childView.group > 0) ? 1 : 0);
        out->append(flags);
        if (childCount(childView) > 0 && depth + 1 < kMenuMaxDepth) {
            out->append(",\"s\":");
            if (!appendMenuChildren(out, child, childView, depth + 1)) return false;
        }
        out->push_back('}');
    }
    out->push_back(']');
    return true;
}

// Builds the engine menu form off-screen to learn the root item, then removes
// the form in the same GL frame. Returns null when the engine showed its own
// form instead (hook unavailable) or has no menu; *noMenu tells them apart.
void* captureMenuRoot(void* scene, void* handle, bool* noMenu) {
    *noMenu = false;
    if (!attachMenu(scene) || gMenu.gameMenuButton == nullptr) return nullptr;
    const bool hooked = installMenuFormHook(handle);
    gCapturedMenu = nullptr;
    gCapturedForm = nullptr;
    gMenuCapture = hooked;
    gMenu.releaseUp(gMenu.gameMenuButton);
    gMenuCapture = false;
    if (gCapturedForm != nullptr && gPopUIForm != nullptr) {
        gPopUIForm(scene, gCapturedForm, 0 /* eLeaveAniNone */);
    }
    void* root = gCapturedMenu;
    gCapturedMenu = nullptr;
    gCapturedForm = nullptr;
    // The button only builds a form when the menu has children.
    if (root == nullptr && hooked && gMenuHookSeen) *noMenu = true;
    return root;
}

bool resolveScene(void** scene, void** handle) {
    GetScene getScene = nullptr;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        *handle = gGame.handle;
        getScene = gGame.getScene;
    }
    if (getScene == nullptr || !resolveMenuApi(*handle)) return false;
    *scene = getScene();
    return *scene != nullptr;
}

// Returns the JSON tree, "" when the game has no menu, or null when the
// engine opened its own menu form (or nothing could be read).
jstring menuTreeJson(JNIEnv* env) {
    void* scene = nullptr;
    void* handle = nullptr;
    if (!resolveScene(&scene, &handle)) return nullptr;
    bool noMenu = false;
    void* root = captureMenuRoot(scene, handle, &noMenu);
    if (root == nullptr) return noMenu ? env->NewStringUTF("") : nullptr;
    MenuItemView view;
    if (!readMenuItem(reinterpret_cast<uintptr_t>(root), &view)) return nullptr;
    std::string json;
    json.reserve(2048);
    if (!appendMenuChildren(&json, reinterpret_cast<uintptr_t>(root), view, 0)) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "menu tree layout check failed");
        gMenuRoot = nullptr;
        return nullptr;
    }
    gMenuRoot = root;
    return env->NewStringUTF(json.c_str());
}

// Clicks the item at raw child indices from the root read by the last tree
// call. 1 = clicked, 0 = the item rejected it, -1 = not available.
int clickMenuItem(JNIEnv* env, jintArray path) {
    if (gMenuRoot == nullptr || path == nullptr) return -1;
    const jsize depth = env->GetArrayLength(path);
    if (depth <= 0 || depth > kMenuMaxDepth) return -1;
    jint indices[kMenuMaxDepth];
    env->GetIntArrayRegion(path, 0, depth, indices);
    uintptr_t item = reinterpret_cast<uintptr_t>(gMenuRoot);
    MenuItemView view;
    if (!readMenuItem(item, &view)) return -1;
    for (jsize level = 0; level < depth; ++level) {
        uintptr_t child = 0;
        MenuItemView childView;
        if (indices[level] < 0 || !childAt(item, view, static_cast<size_t>(indices[level]), &child, &childView)) {
            return -1;
        }
        item = child;
        view = childView;
    }
    if (view.owner == 0) return -1;
    uintptr_t vtable = 0;
    uintptr_t funcCall = 0;
    if (!readWord(view.owner, &vtable) || !readWord(vtable + 2 * sizeof(void*), &funcCall) || funcCall == 0) {
        return -1;
    }
    auto call = reinterpret_cast<TjsFuncCall>(funcCall);
    auto* owner = reinterpret_cast<void*>(view.owner);
    int32_t result = call(owner, 0, u"fireClick", nullptr, nullptr, 0, nullptr, owner);
    __android_log_print(ANDROID_LOG_INFO, kTag, "menu item fireClick result=%d", result);
    return result >= 0 ? 1 : 0;
}

// ---------------------------------------------------------------------------
// Super resolution input: the game picture is the texture of the Sprite under
// the visible TVPWindowLayer (a ScrollView) -> its scroll container ->
// PrimaryLayerArea, a plain Node whose size is the window size divided by the
// window zoom, i.e. the game's own pixels. Found by vtable in the cocos scene
// graph every frame (the nodes may be replaced at any time). GL thread only.
// ---------------------------------------------------------------------------
constexpr const char* kWindowLayerVtableSymbol = "_ZTV14TVPWindowLayer";
constexpr int kSceneSearchDepth = 5;

using NodeContentSize = const float* (*)(const void*);
using NodeIsVisible = bool (*)(const void*);
using SpriteGetTexture = void* (*)(const void*);
using SpriteIsFlipped = bool (*)(const void*);
using TextureGetName = GLuint (*)(const void*);
using TextureGetPixels = int (*)(const void*);

struct UpscaleApi {
    bool resolved = false;
    uintptr_t windowVptr = 0;
    uintptr_t nodeVptr = 0;
    uintptr_t spriteVptr = 0;
    NodeGetChildren getChildren = nullptr;
    NodeContentSize contentSize = nullptr;
    NodeIsVisible isVisible = nullptr;
    SpriteGetTexture getTexture = nullptr;
    SpriteIsFlipped isFlippedY = nullptr;
    TextureGetName textureName = nullptr;
    TextureGetPixels pixelsWide = nullptr;
    TextureGetPixels pixelsHigh = nullptr;
    int loggedWidth = 0;
    int loggedHeight = 0;
};

UpscaleApi gUpscale;

uintptr_t vtableAddressPoint(void* handle, const char* symbol) {
    auto* vtable = static_cast<unsigned char*>(dlsym(handle, symbol));
    return vtable == nullptr ? 0 : reinterpret_cast<uintptr_t>(vtable) + 2 * sizeof(void*);
}

bool resolveUpscaleApi(void* handle) {
    if (gUpscale.resolved) return true;
    if (handle == nullptr) return false;
    gUpscale.windowVptr = vtableAddressPoint(handle, kWindowLayerVtableSymbol);
    gUpscale.nodeVptr = vtableAddressPoint(handle, "_ZTVN7cocos2d4NodeE");
    gUpscale.spriteVptr = vtableAddressPoint(handle, "_ZTVN7cocos2d6SpriteE");
    gUpscale.getChildren = reinterpret_cast<NodeGetChildren>(dlsym(handle, "_ZN7cocos2d4Node11getChildrenEv"));
    gUpscale.contentSize = reinterpret_cast<NodeContentSize>(dlsym(handle, "_ZNK7cocos2d4Node14getContentSizeEv"));
    gUpscale.isVisible = reinterpret_cast<NodeIsVisible>(dlsym(handle, "_ZNK7cocos2d4Node9isVisibleEv"));
    gUpscale.getTexture = reinterpret_cast<SpriteGetTexture>(dlsym(handle, "_ZNK7cocos2d6Sprite10getTextureEv"));
    gUpscale.isFlippedY = reinterpret_cast<SpriteIsFlipped>(dlsym(handle, "_ZNK7cocos2d6Sprite10isFlippedYEv"));
    gUpscale.textureName = reinterpret_cast<TextureGetName>(dlsym(handle, "_ZNK7cocos2d9Texture2D7getNameEv"));
    gUpscale.pixelsWide = reinterpret_cast<TextureGetPixels>(dlsym(handle, "_ZNK7cocos2d9Texture2D13getPixelsWideEv"));
    gUpscale.pixelsHigh = reinterpret_cast<TextureGetPixels>(dlsym(handle, "_ZNK7cocos2d9Texture2D13getPixelsHighEv"));
    if (gUpscale.windowVptr == 0 || gUpscale.nodeVptr == 0 || gUpscale.spriteVptr == 0
            || gUpscale.getChildren == nullptr || gUpscale.contentSize == nullptr || gUpscale.isVisible == nullptr
            || gUpscale.getTexture == nullptr || gUpscale.textureName == nullptr
            || gUpscale.pixelsWide == nullptr || gUpscale.pixelsHigh == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "upscale symbols missing");
        return false;
    }
    gUpscale.resolved = true;
    return true;
}

bool childRange(void* node, uintptr_t* begin, uintptr_t* end) {
    auto* children = static_cast<void**>(gUpscale.getChildren(node));
    return children != nullptr
            && readWord(reinterpret_cast<uintptr_t>(children), begin)
            && readWord(reinterpret_cast<uintptr_t>(children) + sizeof(void*), end)
            && *end >= *begin && (*end - *begin) / sizeof(void*) <= 512;
}

/** First child of `node` whose vtable is `vptr` (visible ones preferred when asked). */
void* childWithVtable(void* node, uintptr_t vptr, bool visibleOnly) {
    uintptr_t begin = 0;
    uintptr_t end = 0;
    if (!childRange(node, &begin, &end)) return nullptr;
    for (uintptr_t at = begin; at < end; at += sizeof(void*)) {
        uintptr_t child = 0;
        uintptr_t childVptr = 0;
        if (!readWord(at, &child) || child == 0 || !readWord(child, &childVptr) || childVptr != vptr) continue;
        auto* childNode = reinterpret_cast<void*>(child);
        if (!visibleOnly || gUpscale.isVisible(childNode)) return childNode;
    }
    return nullptr;
}

void* findWindowLayer(void* node, int depth) {
    uintptr_t begin = 0;
    uintptr_t end = 0;
    if (!childRange(node, &begin, &end)) return nullptr;
    void* fallback = nullptr;
    for (uintptr_t at = begin; at < end; at += sizeof(void*)) {
        uintptr_t child = 0;
        uintptr_t vptr = 0;
        if (!readWord(at, &child) || child == 0 || !readWord(child, &vptr)) continue;
        auto* childNode = reinterpret_cast<void*>(child);
        if (vptr == gUpscale.windowVptr) {
            if (gUpscale.isVisible(childNode)) return childNode;
            if (fallback == nullptr) fallback = childNode;
            continue;
        }
        if (depth + 1 < kSceneSearchDepth) {
            void* found = findWindowLayer(childNode, depth + 1);
            if (found != nullptr) return found;
        }
    }
    return fallback;
}

bool findGameFrame(kirei_upscale::Frame* frame) {
    void* scene = nullptr;
    void* handle = nullptr;
    if (!resolveScene(&scene, &handle) || !resolveUpscaleApi(handle)) return false;
    void* layer = findWindowLayer(scene, 0);
    if (layer == nullptr) return false;
    void* area = nullptr;
    uintptr_t begin = 0;
    uintptr_t end = 0;
    if (childRange(layer, &begin, &end)) {
        for (uintptr_t at = begin; at < end && area == nullptr; at += sizeof(void*)) {
            uintptr_t container = 0;
            if (readWord(at, &container) && container != 0) {
                area = childWithVtable(reinterpret_cast<void*>(container), gUpscale.nodeVptr, false);
            }
        }
    }
    if (area == nullptr) return false;
    void* sprite = childWithVtable(area, gUpscale.spriteVptr, true);
    void* texture = sprite == nullptr ? nullptr : gUpscale.getTexture(sprite);
    if (texture == nullptr) return false;
    const float* size = gUpscale.contentSize(area);
    if (size == nullptr) return false;
    frame->width = static_cast<int>(std::lround(size[0]));
    frame->height = static_cast<int>(std::lround(size[1]));
    frame->texture = gUpscale.textureName(texture);
    frame->textureWidth = gUpscale.pixelsWide(texture);
    frame->textureHeight = gUpscale.pixelsHigh(texture);
    frame->flipY = gUpscale.isFlippedY != nullptr && gUpscale.isFlippedY(sprite);
    if (frame->width != gUpscale.loggedWidth || frame->height != gUpscale.loggedHeight) {
        gUpscale.loggedWidth = frame->width;
        gUpscale.loggedHeight = frame->height;
        __android_log_print(ANDROID_LOG_INFO, kTag, "game picture %dx%d in texture %u (%dx%d)",
                            frame->width, frame->height, frame->texture, frame->textureWidth, frame->textureHeight);
    }
    return true;
}

// Once per presented frame (GL thread): follows the game picture and frees the buffers when off.
// 1 = fine, 0 = this device cannot run the pass.
int upscaleTick() {
    kirei_upscale::endFrame();
    if (!kirei_upscale::enabled()) {
        kirei_upscale::releaseIdle();
        return 1;
    }
    kirei_upscale::Frame frame;
    if (!findGameFrame(&frame)) frame = kirei_upscale::Frame();
    kirei_upscale::setGameFrame(frame);
    return kirei_upscale::availability() == 0 ? 0 : 1;
}

// The game picture is swapped for the super resolution result inside the engine's own draw call,
// so whatever the engine draws later (virtual cursor, menus) stays on top. These PLT hooks only
// see libgame's GL calls; the bindings are followed so a draw never has to ask the driver.
using GlActiveTextureFn = void (*)(GLenum);
using GlBindTextureFn = void (*)(GLenum, GLuint);
using GlBindFramebufferFn = void (*)(GLenum, GLuint);
using GlDrawArraysFn = void (*)(GLenum, GLint, GLsizei);
using GlDrawElementsFn = void (*)(GLenum, GLsizei, GLenum, const void*);
using EglSwapBuffersFn = EGLBoolean (*)(EGLDisplay, EGLSurface);

std::atomic<bool> gUpscaleHooksInstalled{false};
void* gActiveTextureStub = nullptr;
void* gBindTextureStub = nullptr;
void* gBindFramebufferStub = nullptr;
void* gDrawArraysStub = nullptr;
void* gDrawElementsStub = nullptr;
void* gSwapBuffersStub = nullptr;

void hookedActiveTexture(GLenum unit) {
    auto original = reinterpret_cast<GlActiveTextureFn>(gByteHook.previous(reinterpret_cast<void*>(hookedActiveTexture)));
    kirei_upscale::noteActiveTexture(unit);
    if (original != nullptr) original(unit);
    gByteHook.popStack(__builtin_return_address(0));
}

void hookedBindTexture(GLenum target, GLuint texture) {
    auto original = reinterpret_cast<GlBindTextureFn>(gByteHook.previous(reinterpret_cast<void*>(hookedBindTexture)));
    kirei_upscale::noteBindTexture(target, texture);
    if (original != nullptr) original(target, texture);
    gByteHook.popStack(__builtin_return_address(0));
}

void hookedBindFramebuffer(GLenum target, GLuint framebuffer) {
    auto original = reinterpret_cast<GlBindFramebufferFn>(gByteHook.previous(reinterpret_cast<void*>(hookedBindFramebuffer)));
    kirei_upscale::noteBindFramebuffer(target, framebuffer);
    if (original != nullptr) original(target, framebuffer);
    gByteHook.popStack(__builtin_return_address(0));
}

void hookedDrawArrays(GLenum mode, GLint first, GLsizei count) {
    auto original = reinterpret_cast<GlDrawArraysFn>(gByteHook.previous(reinterpret_cast<void*>(hookedDrawArrays)));
    const GLuint substitute = kirei_upscale::substituteForDraw();
    if (substitute != 0) glBindTexture(GL_TEXTURE_2D, substitute);
    if (original != nullptr) original(mode, first, count);
    if (substitute != 0) glBindTexture(GL_TEXTURE_2D, kirei_upscale::gameTexture());
    gByteHook.popStack(__builtin_return_address(0));
}

void hookedDrawElements(GLenum mode, GLsizei count, GLenum type, const void* indices) {
    auto original = reinterpret_cast<GlDrawElementsFn>(gByteHook.previous(reinterpret_cast<void*>(hookedDrawElements)));
    const GLuint substitute = kirei_upscale::substituteForDraw();
    if (substitute != 0) glBindTexture(GL_TEXTURE_2D, substitute);
    if (original != nullptr) original(mode, count, type, indices);
    if (substitute != 0) glBindTexture(GL_TEXTURE_2D, kirei_upscale::gameTexture());
    gByteHook.popStack(__builtin_return_address(0));
}

// TVPForceSwapBuffer: frames the engine presents itself, outside GLSurfaceView's loop.
EGLBoolean hookedSwapBuffers(EGLDisplay display, EGLSurface surface) {
    auto original = reinterpret_cast<EglSwapBuffersFn>(gByteHook.previous(reinterpret_cast<void*>(hookedSwapBuffers)));
    upscaleTick();
    const EGLBoolean result = original != nullptr ? original(display, surface) : EGL_FALSE;
    gByteHook.popStack(__builtin_return_address(0));
    return result;
}

bool installUpscaleHooks() {
    if (gUpscaleHooksInstalled.load()) return true;
    if (!gByteHook.load(kTag)) return false;
    // Bookkeeping first, draws last: a draw proxy must never run before the bindings it reads
    // are followed.
    auto hook = [](void** stub, const char* symbol, void* proxy) {
        if (*stub == nullptr) *stub = gByteHook.hookPartial(isKrkrGameCaller, symbol, proxy);
        return *stub != nullptr;
    };
    bool ok = hook(&gActiveTextureStub, "glActiveTexture", reinterpret_cast<void*>(hookedActiveTexture))
            && hook(&gBindTextureStub, "glBindTexture", reinterpret_cast<void*>(hookedBindTexture))
            && hook(&gBindFramebufferStub, "glBindFramebuffer", reinterpret_cast<void*>(hookedBindFramebuffer))
            && hook(&gSwapBuffersStub, "eglSwapBuffers", reinterpret_cast<void*>(hookedSwapBuffers))
            && hook(&gDrawArraysStub, "glDrawArrays", reinterpret_cast<void*>(hookedDrawArrays))
            && hook(&gDrawElementsStub, "glDrawElements", reinterpret_cast<void*>(hookedDrawElements));
    gUpscaleHooksInstalled.store(ok);
    __android_log_print(ok ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, kTag, "upscale GL hooks %s",
                        ok ? "installed" : "incomplete");
    return ok;
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_initialize(JNIEnv* env, jclass, jstring gameLibrary) {
    const std::string library = takeString(env, gameLibrary);
    bool resolved = false;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        resolved = resolveGameLocked(library.c_str());
    }
    if (resolved) {
        installConsoleLogHook();
    }
    return resolved ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_prepareAudioCapture(JNIEnv*, jclass) {
    return prepareAAudioCapture() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_isConsoleLogHookInstalled(JNIEnv*, jclass) {
    return gConsoleLogHookInstalled.load() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_launch(JNIEnv* env, jclass, jstring gameLibrary, jstring path, jboolean useMaps) {
    const std::string library = takeString(env, gameLibrary);
    const std::string gamePath = takeString(env, path);
    if (gamePath.empty()) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "launch rejected: empty path");
        return JNI_FALSE;
    }

    GetScene getScene = nullptr;
    StartupFrom startupFrom = nullptr;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (!resolveGameLocked(library.c_str())) return JNI_FALSE;
        getScene = gGame.getScene;
        startupFrom = gGame.startupFrom;
    }
    void* scene = getScene();
    if (scene == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "launch rejected: TVPMainScene unavailable");
        return JNI_FALSE;
    }
    // The original bridge accepted this argument but did not read it before
    // dispatching startupFrom. Preserve the ABI while making that explicit.
    (void) useMaps;
    LegacyCowString legacyPath(gamePath);
    if (legacyPath.data == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "launch rejected: allocate path failed");
        return JNI_FALSE;
    }
    startupFrom(scene, legacyPath);
    const bool readySignal = installGameReadySignal(scene);
    __android_log_print(ANDROID_LOG_INFO, kTag, "started %s from %s readySignal=%d", library.c_str(), gamePath.c_str(), readySignal);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_isLaunchSceneReady(JNIEnv* env, jclass, jstring gameLibrary) {
    const std::string library = takeString(env, gameLibrary);
    GetScene getScene = nullptr;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        if (!resolveGameLocked(library.c_str())) return JNI_FALSE;
        getScene = gGame.getScene;
    }
    return isLaunchSceneReady(getScene()) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_bridge_NativeBridge_interceptor(JNIEnv* env, jclass, jstring prefix) {
    const std::string value = takeString(env, prefix);
    std::lock_guard<std::mutex> lock(gMutex);
    gPathPrefix = value;
    __android_log_print(ANDROID_LOG_INFO, kTag, "SAF open prefix=%s", gPathPrefix.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_bridge_NativeBridge_relocate(JNIEnv*, jclass) {
    std::string library;
    {
        std::lock_guard<std::mutex> lock(gMutex);
        library = gGame.library;
        if (gPathPrefix.empty()) {
            __android_log_print(ANDROID_LOG_WARN, kTag, "SAF open hook skipped: empty prefix");
            return;
        }
    }
    if (library.empty() || !gByteHook.load(kTag)) return;

    if (gOpenStub == nullptr) {
        gOpenStub = gByteHook.hookPartial(isKrkrGameCaller, "open", reinterpret_cast<void*>(hookedOpen));
    }
    if (gOpen64Stub == nullptr) {
        gOpen64Stub = gByteHook.hookPartial(isKrkrGameCaller, "open64", reinterpret_cast<void*>(hookedOpen64));
    }
    __android_log_print((gOpenStub != nullptr || gOpen64Stub != nullptr) ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR,
                        kTag, "SAF open hooks %s open=%p open64=%p", library.c_str(), gOpenStub, gOpen64Stub);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_write(JNIEnv* env, jclass, jstring path, jbyteArray bytes) {
    const std::string outputPath = takeString(env, path);
    if (outputPath.empty() || bytes == nullptr) return JNI_FALSE;
    FILE* file = std::fopen(outputPath.c_str(), "wb");
    if (file == nullptr) return JNI_FALSE;
    const jsize length = env->GetArrayLength(bytes);
    jbyte* data = env->GetByteArrayElements(bytes, nullptr);
    if (data == nullptr) {
        std::fclose(file);
        return JNI_FALSE;
    }
    const size_t written = std::fwrite(data, 1, static_cast<size_t>(length), file);
    env->ReleaseByteArrayElements(bytes, data, JNI_ABORT);
    const int closeResult = std::fclose(file);
    return (written == static_cast<size_t>(length) && closeResult == 0) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_setAudioForeground(JNIEnv*, jclass, jboolean foreground) {
    std::lock_guard<std::mutex> lock(gMutex);
    return setAudioForegroundLocked(foreground == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_bridge_NativeBridge_krMenuCommand(JNIEnv*, jclass, jint command) {
    return runMenuCommand(command);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_bridge_NativeBridge_krUpscaleSet(JNIEnv*, jclass, jboolean enabled, jint tier) {
    if (enabled == JNI_TRUE && !installUpscaleHooks()) {
        kirei_upscale::setMode(false, tier);
        return JNI_FALSE;
    }
    kirei_upscale::setMode(enabled == JNI_TRUE, tier);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jfloat JNICALL
Java_bridge_NativeBridge_krUpscaleGpuMs(JNIEnv*, jclass) {
    return kirei_upscale::averageGpuMs();
}

extern "C" JNIEXPORT jint JNICALL
Java_bridge_NativeBridge_krUpscaleFrame(JNIEnv*, jclass) {
    return upscaleTick();
}

extern "C" JNIEXPORT void JNICALL
Java_bridge_NativeBridge_krUpscaleContextCreated(JNIEnv*, jclass) {
    kirei_upscale::onContextCreated();
}

extern "C" JNIEXPORT jstring JNICALL
Java_bridge_NativeBridge_krMenuTree(JNIEnv* env, jclass) {
    return menuTreeJson(env);
}

extern "C" JNIEXPORT jint JNICALL
Java_bridge_NativeBridge_krMenuClick(JNIEnv* env, jclass, jintArray path) {
    return clickMenuItem(env, path);
}

// JNI_OnLoad is invoked when libkrkr_bridge.so is loaded via System.loadLibrary("krkr_bridge")
// in Kirikiroid134/139 (KirikiroidLauncherBaseActivity.onLoadNativeLibraries). This must only
// happen in the :kirikiri2 process, where the engine module's classes are visible to the
// application class loader. Loading this library from a non-application context (e.g. an
// isolated native process) will cause FindClass("bridge/NativeBridge") to fail and JNI_OnLoad
// to return JNI_ERR.
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    gVm = vm;
    // NativeBridge is also exported by the legacy inline-hook library. Bind
    // our bridge methods eagerly, before that library is dlopen'ed by the exit
    // guard, so JNI's lazy symbol lookup can never select the legacy bridge.
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) {
        return JNI_ERR;
    }
    jclass bridge = env->FindClass("bridge/NativeBridge");
    if (bridge == nullptr) {
        env->ExceptionClear();
        __android_log_print(ANDROID_LOG_ERROR, kTag,
                            "NativeBridge class unavailable for RegisterNatives; "
                            "ensure libkrkr_bridge.so is only loaded by the :kirikiri2 process "
                            "where the engine module's ClassLoader can resolve bridge/NativeBridge");
        return JNI_ERR;
    }
    gBridgeClass = reinterpret_cast<jclass>(env->NewGlobalRef(bridge));
    gConsoleLineMethod = env->GetStaticMethodID(
            bridge, "onKrkrConsoleLine", "(Ljava/lang/String;)V");
    if (gBridgeClass == nullptr || gConsoleLineMethod == nullptr) {
        env->ExceptionClear();
        if (gBridgeClass != nullptr) {
            env->DeleteGlobalRef(gBridgeClass);
            gBridgeClass = nullptr;
        }
        env->DeleteLocalRef(bridge);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "KR console callback binding failed");
        return JNI_ERR;
    }
    JNINativeMethod methods[] = {
            {const_cast<char*>("prepareAudioCapture"), const_cast<char*>("()Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_prepareAudioCapture)},
            {const_cast<char*>("initialize"), const_cast<char*>("(Ljava/lang/String;)Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_initialize)},
            {const_cast<char*>("isConsoleLogHookInstalled"), const_cast<char*>("()Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_isConsoleLogHookInstalled)},
            {const_cast<char*>("launch"), const_cast<char*>("(Ljava/lang/String;Ljava/lang/String;Z)Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_launch)},
            {const_cast<char*>("isLaunchSceneReady"), const_cast<char*>("(Ljava/lang/String;)Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_isLaunchSceneReady)},
            {const_cast<char*>("interceptor"), const_cast<char*>("(Ljava/lang/String;)V"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_interceptor)},
            {const_cast<char*>("relocate"), const_cast<char*>("()V"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_relocate)},
            {const_cast<char*>("write"), const_cast<char*>("(Ljava/lang/String;[B)Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_write)},
            {const_cast<char*>("setAudioForeground"), const_cast<char*>("(Z)Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_setAudioForeground)},
            {const_cast<char*>("krMenuCommand"), const_cast<char*>("(I)I"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_krMenuCommand)},
            {const_cast<char*>("krMenuTree"), const_cast<char*>("()Ljava/lang/String;"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_krMenuTree)},
            {const_cast<char*>("krMenuClick"), const_cast<char*>("([I)I"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_krMenuClick)},
            {const_cast<char*>("krUpscaleSet"), const_cast<char*>("(ZI)Z"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_krUpscaleSet)},
            {const_cast<char*>("krUpscaleGpuMs"), const_cast<char*>("()F"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_krUpscaleGpuMs)},
            {const_cast<char*>("krUpscaleFrame"), const_cast<char*>("()I"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_krUpscaleFrame)},
            {const_cast<char*>("krUpscaleContextCreated"), const_cast<char*>("()V"),
             reinterpret_cast<void*>(Java_bridge_NativeBridge_krUpscaleContextCreated)},
    };
    if (env->RegisterNatives(bridge, methods, sizeof(methods) / sizeof(methods[0])) != JNI_OK) {
        env->ExceptionClear();
        env->DeleteLocalRef(bridge);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "RegisterNatives failed");
        return JNI_ERR;
    }
    env->DeleteLocalRef(bridge);
    __android_log_print(ANDROID_LOG_INFO, kTag, "NativeBridge methods bound explicitly");
    return JNI_VERSION_1_6;
}
