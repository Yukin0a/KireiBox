// Mouse mode for Artemis (a NativeActivity: touches go straight from the window to the engine's
// input queue, so Java never sees them). The engine's own imports of the NDK input functions are
// PLT-hooked: in mouse mode a finger moves a cursor like a trackpad and a tap is delivered to the
// engine as a press and release at the cursor, through two small fake events only these hooks
// read. In touch mode every call goes straight through. JNI side of
// com.yuki.yukihub.overlay.KireiNativeCursor.
//
// Artemis reads a touch as: AInputEvent_getType == MOTION, the action from AKeyEvent_getAction
// (& 0xff), the position from AMotionEvent_getX/getY(event, 0); its loop is
// `while (AInputQueue_getEvent(q, &e) >= 0) { preDispatch; handle; finishEvent }`, so both fake
// events are taken in the same pass. ALooper_pollAll is hooked as well, in case a build only
// handles one event per wake-up.

#include <android/input.h>
#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <cmath>
#include <cstring>

#include "krkr_bytehook.h"

namespace {

constexpr const char* kTag = "KireiCursor";
constexpr int32_t kLooperIdInput = 2;  // LOOPER_ID_INPUT of android_native_app_glue
constexpr int64_t kTapMaxNs = 350LL * 1000 * 1000;

KrkrByteHook gHook;
std::atomic<bool> gInstalled{false};
std::atomic<bool> gMouse{false};
std::atomic<float> gX{-1.f};
std::atomic<float> gY{-1.f};
std::atomic<float> gW{0.f};
std::atomic<float> gH{0.f};
std::atomic<float> gSlop{24.f};
std::atomic<float> gSpeed{1.f};

/** What the engine reads from a fake event. */
struct FakeEvent {
    int32_t action;
    float x;
    float y;
};

constexpr int kFakes = 8;
FakeEvent gFake[kFakes];
// Engine input thread only: getEvent and pollAll run on it.
int gHead = 0;
int gCount = 0;
void* gInputSource = nullptr;

struct Pad {
    bool down = false;
    float lastX = 0.f;
    float lastY = 0.f;
    float travel = 0.f;
    int64_t downTime = 0;
    size_t maxPointers = 0;
};
Pad gPad;

bool isFake(const AInputEvent* event) {
    auto p = reinterpret_cast<const char*>(event);
    auto base = reinterpret_cast<const char*>(gFake);
    return p >= base && p < base + sizeof(gFake);
}

const FakeEvent* fake(const AInputEvent* event) { return reinterpret_cast<const FakeEvent*>(event); }

void push(int32_t action, float x, float y) {
    if (gCount >= kFakes) return;
    gFake[(gHead + gCount) % kFakes] = {action, x, y};
    gCount++;
}

AInputEvent* pop() {
    FakeEvent* e = &gFake[gHead];
    gHead = (gHead + 1) % kFakes;
    gCount--;
    return reinterpret_cast<AInputEvent*>(e);
}

float clampTo(float v, float limit) {
    if (limit <= 1.f) return v < 0.f ? 0.f : v;
    return v < 0.f ? 0.f : (v > limit - 1.f ? limit - 1.f : v);
}

void ensureCursor() {
    if (gX.load() >= 0.f && gY.load() >= 0.f) return;
    gX.store(gW.load() / 2.f);
    gY.store(gH.load() / 2.f);
}

/** A real touch in mouse mode: moves the cursor, or becomes a click when it was a tap. */
void track(const AInputEvent* e) {
    const int32_t action = AMotionEvent_getAction(e) & AMOTION_EVENT_ACTION_MASK;
    const size_t count = AMotionEvent_getPointerCount(e);
    if (count == 0) return;
    const float x = AMotionEvent_getX(e, 0);
    const float y = AMotionEvent_getY(e, 0);
    switch (action) {
        case AMOTION_EVENT_ACTION_DOWN:
            ensureCursor();
            gPad.down = true;
            gPad.lastX = x;
            gPad.lastY = y;
            gPad.travel = 0.f;
            gPad.downTime = AMotionEvent_getEventTime(e);
            gPad.maxPointers = 1;
            break;
        case AMOTION_EVENT_ACTION_POINTER_DOWN:
            if (count > gPad.maxPointers) gPad.maxPointers = count;
            break;
        case AMOTION_EVENT_ACTION_MOVE: {
            if (!gPad.down) break;
            const float dx = x - gPad.lastX;
            const float dy = y - gPad.lastY;
            gPad.lastX = x;
            gPad.lastY = y;
            gPad.travel += std::fabs(dx) + std::fabs(dy);
            // One finger drives the cursor; with a second finger down the first may change index.
            if (gPad.maxPointers == 1) {
                const float speed = gSpeed.load();
                gX.store(clampTo(gX.load() + dx * speed, gW.load()));
                gY.store(clampTo(gY.load() + dy * speed, gH.load()));
            }
            break;
        }
        case AMOTION_EVENT_ACTION_UP: {
            const bool tap = gPad.down && gPad.maxPointers == 1 && gPad.travel < gSlop.load()
                    && AMotionEvent_getEventTime(e) - gPad.downTime < kTapMaxNs;
            gPad.down = false;
            if (tap) {
                const float cx = gX.load();
                const float cy = gY.load();
                push(AMOTION_EVENT_ACTION_DOWN, cx, cy);
                push(AMOTION_EVENT_ACTION_UP, cx, cy);
            }
            break;
        }
        case AMOTION_EVENT_ACTION_CANCEL:
            gPad.down = false;
            break;
        default:
            break;
    }
}

template <typename Fn>
Fn previous(void* proxy) {
    return reinterpret_cast<Fn>(gHook.previous(proxy));
}

using GetEventFn = int32_t (*)(AInputQueue*, AInputEvent**);
using PreDispatchFn = int32_t (*)(AInputQueue*, AInputEvent*);
using FinishFn = void (*)(AInputQueue*, AInputEvent*, int);
using GetTypeFn = int32_t (*)(const AInputEvent*);
using KeyIntFn = int32_t (*)(const AInputEvent*);
using AxisFn = float (*)(const AInputEvent*, size_t);
using CountFn = size_t (*)(const AInputEvent*);
using PollAllFn = int (*)(int, int*, int*, void**);

int32_t proxyGetEvent(AInputQueue* queue, AInputEvent** out) {
    auto real = previous<GetEventFn>(reinterpret_cast<void*>(proxyGetEvent));
    int32_t result = -1;
    if (gCount > 0) {
        *out = pop();
        result = 0;
    } else if (real != nullptr) {
        while (true) {
            result = real(queue, out);
            if (result < 0 || !gMouse.load(std::memory_order_relaxed)
                || AInputEvent_getType(*out) != AINPUT_EVENT_TYPE_MOTION) {
                break;
            }
            // The finger is the trackpad's, not the game's: consumed here.
            track(*out);
            AInputQueue_finishEvent(queue, *out, 1);
            if (gCount > 0) {
                *out = pop();
                result = 0;
                break;
            }
        }
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

int32_t proxyPreDispatch(AInputQueue* queue, AInputEvent* event) {
    int32_t result = 0;
    if (!isFake(event)) {
        auto real = previous<PreDispatchFn>(reinterpret_cast<void*>(proxyPreDispatch));
        result = real != nullptr ? real(queue, event) : 0;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

void proxyFinish(AInputQueue* queue, AInputEvent* event, int handled) {
    if (!isFake(event)) {
        auto real = previous<FinishFn>(reinterpret_cast<void*>(proxyFinish));
        if (real != nullptr) real(queue, event, handled);
    }
    gHook.popStack(__builtin_return_address(0));
}

int32_t proxyGetType(const AInputEvent* event) {
    int32_t result = AINPUT_EVENT_TYPE_MOTION;
    if (!isFake(event)) {
        auto real = previous<GetTypeFn>(reinterpret_cast<void*>(proxyGetType));
        result = real != nullptr ? real(event) : 0;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

int32_t proxyKeyAction(const AInputEvent* event) {
    int32_t result;
    if (isFake(event)) {
        result = fake(event)->action;
    } else {
        auto real = previous<KeyIntFn>(reinterpret_cast<void*>(proxyKeyAction));
        result = real != nullptr ? real(event) : 0;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

int32_t proxyKeyCode(const AInputEvent* event) {
    int32_t result = 0;
    if (!isFake(event)) {
        auto real = previous<KeyIntFn>(reinterpret_cast<void*>(proxyKeyCode));
        result = real != nullptr ? real(event) : 0;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

float proxyGetX(const AInputEvent* event, size_t index) {
    float result;
    if (isFake(event)) {
        result = fake(event)->x;
    } else {
        auto real = previous<AxisFn>(reinterpret_cast<void*>(proxyGetX));
        result = real != nullptr ? real(event, index) : 0.f;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

float proxyGetY(const AInputEvent* event, size_t index) {
    float result;
    if (isFake(event)) {
        result = fake(event)->y;
    } else {
        auto real = previous<AxisFn>(reinterpret_cast<void*>(proxyGetY));
        result = real != nullptr ? real(event, index) : 0.f;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

size_t proxyPointerCount(const AInputEvent* event) {
    size_t result = 1;
    if (!isFake(event)) {
        auto real = previous<CountFn>(reinterpret_cast<void*>(proxyPointerCount));
        result = real != nullptr ? real(event) : 0;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

int proxyPollAll(int timeoutMillis, int* outFd, int* outEvents, void** outData) {
    int result;
    if (gCount > 0 && gInputSource != nullptr) {
        // A click is still queued: report the input source ready, so the engine reads it now.
        if (outFd != nullptr) *outFd = -1;
        if (outEvents != nullptr) *outEvents = 0;
        if (outData != nullptr) *outData = gInputSource;
        result = kLooperIdInput;
    } else {
        auto real = previous<PollAllFn>(reinterpret_cast<void*>(proxyPollAll));
        result = real != nullptr ? real(timeoutMillis, outFd, outEvents, outData) : -1;
        if (result == kLooperIdInput && outData != nullptr && *outData != nullptr) gInputSource = *outData;
    }
    gHook.popStack(__builtin_return_address(0));
    return result;
}

bool isArtemisCaller(const char* caller, void*) {
    return caller != nullptr && std::strstr(caller, "/libartemis") != nullptr;
}

bool hook(const char* symbol, void* proxy) {
    if (gHook.hookPartial(isArtemisCaller, symbol, proxy) != nullptr) return true;
    __android_log_print(ANDROID_LOG_WARN, kTag, "hook %s failed", symbol);
    return false;
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_yuki_yukihub_overlay_KireiNativeCursor_nativeInstall(JNIEnv*, jclass) {
    if (gInstalled.load()) return JNI_TRUE;
    if (!gHook.load(kTag)) return JNI_FALSE;
    // The queue hooks decide whether anything is faked; without them nothing else may be hooked.
    if (!hook("AInputQueue_getEvent", reinterpret_cast<void*>(proxyGetEvent))
        || !hook("AInputQueue_preDispatchEvent", reinterpret_cast<void*>(proxyPreDispatch))
        || !hook("AInputQueue_finishEvent", reinterpret_cast<void*>(proxyFinish))
        || !hook("AInputEvent_getType", reinterpret_cast<void*>(proxyGetType))
        || !hook("AKeyEvent_getAction", reinterpret_cast<void*>(proxyKeyAction))
        || !hook("AMotionEvent_getX", reinterpret_cast<void*>(proxyGetX))
        || !hook("AMotionEvent_getY", reinterpret_cast<void*>(proxyGetY))) {
        return JNI_FALSE;
    }
    hook("AKeyEvent_getKeyCode", reinterpret_cast<void*>(proxyKeyCode));
    hook("AMotionEvent_getPointerCount", reinterpret_cast<void*>(proxyPointerCount));
    hook("ALooper_pollAll", reinterpret_cast<void*>(proxyPollAll));
    gInstalled.store(true);
    __android_log_print(ANDROID_LOG_INFO, kTag, "Artemis input hooks installed");
    return JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_yukihub_overlay_KireiNativeCursor_nativeSetMouse(JNIEnv*, jclass, jboolean mouse) {
    gMouse.store(mouse == JNI_TRUE);
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_yukihub_overlay_KireiNativeCursor_nativeConfigure(JNIEnv*, jclass, jfloat width, jfloat height,
                                                               jfloat slop, jfloat speed) {
    gW.store(width);
    gH.store(height);
    gSlop.store(slop);
    gSpeed.store(speed);
    if (gX.load() >= 0.f) gX.store(clampTo(gX.load(), width));
    if (gY.load() >= 0.f) gY.store(clampTo(gY.load(), height));
}

extern "C" JNIEXPORT void JNICALL
Java_com_yuki_yukihub_overlay_KireiNativeCursor_nativeSetCursor(JNIEnv*, jclass, jfloat x, jfloat y) {
    gX.store(clampTo(x, gW.load()));
    gY.store(clampTo(y, gH.load()));
}

/** Cursor position packed as two float bit patterns (x high, y low); x < 0 before first use. */
extern "C" JNIEXPORT jlong JNICALL
Java_com_yuki_yukihub_overlay_KireiNativeCursor_nativeCursor(JNIEnv*, jclass) {
    float x = gX.load();
    float y = gY.load();
    uint32_t xb;
    uint32_t yb;
    std::memcpy(&xb, &x, sizeof(xb));
    std::memcpy(&yb, &y, sizeof(yb));
    return static_cast<jlong>((static_cast<uint64_t>(xb) << 32) | yb);
}
