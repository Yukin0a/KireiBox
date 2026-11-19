#include "kirei_upscale.h"

#include "kirei_anime4k_shaders.h"
#include "kirei_screen_fit.h"

#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace kirei_upscale {
namespace {

constexpr const char* kTag = "KireiUpscale";
constexpr GLenum kTimeElapsed = 0x88BF;  // GL_TIME_ELAPSED_EXT (EXT_disjoint_timer_query)
constexpr GLenum kGpuDisjoint = 0x8FBB;  // GL_GPU_DISJOINT_EXT
constexpr int kUnits = 8;                // texture units a pass may bind (Anime4K's last layer reads 7)
constexpr int kDiffSlots = 4;            // change queries in flight
constexpr int kHotFrames = 8;            // keep rebuilding this many frames after a change

std::atomic<bool> gEnabled{false};
std::atomic<int> gScreenModel{kirei_screen_fit::kUnknown};
std::atomic<int> gTier{kTierClear};

// One triangle covering the viewport; no vertex buffers, so the engine's attribute state is never
// touched.
constexpr const char* kVertex = R"(#version 300 es
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
)";

// Engine texture -> our own copy of the picture, rows in the texture's own order.
constexpr const char* kCopy = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
out vec4 outColor;
void main() {
    outColor = vec4(texelFetch(uSrc, ivec2(gl_FragCoord.xy), 0).rgb, 1.0);
}
)";

// Lets only pixels that differ from the reference through; an occlusion query counts them.
constexpr const char* kDiff = R"(#version 300 es
precision highp float;
uniform highp sampler2D uCur;
uniform highp sampler2D uPrev;
out vec4 outColor;
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    if (texelFetch(uCur, p, 0) == texelFetch(uPrev, p, 0)) discard;
    outColor = vec4(1.0);
}
)";

// Game pixels -> the size the picture has on screen, in one step. Edge-adaptive after AMD
// FidelityFX Super Resolution 1 EASU (MIT): a 12-tap Lanczos-like kernel stretched along the local
// edge direction, clamped to the nearest 2x2 so it cannot ring. Reads the game's own pixels with
// texelFetch, so nothing depends on float precision.
constexpr const char* kEasu = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform vec2 uRatio;   // game pixels per screen pixel
uniform bool uFlip;    // the copy's first row is the top of the picture; screen rows go up
out vec4 outColor;
ivec2 gMax;
vec3 tap(vec2 p) {
    return texelFetch(uSrc, clamp(ivec2(p), ivec2(0), gMax), 0).rgb;
}
float luma(vec3 c) { return c.g + 0.5 * (c.r + c.b); }

void edge(inout vec2 dir, inout float len, float w, float lA, float lB, float lC, float lD, float lE) {
    float dirX = lD - lB;
    float lenX = clamp(abs(dirX) / max(max(abs(lD - lC), abs(lC - lB)), 1.0e-5), 0.0, 1.0);
    lenX *= lenX;
    float dirY = lE - lA;
    float lenY = clamp(abs(dirY) / max(max(abs(lE - lC), abs(lC - lA)), 1.0e-5), 0.0, 1.0);
    lenY *= lenY;
    dir += vec2(dirX, dirY) * w;
    len += (lenX + lenY) * w;
}

vec2 gDir;
vec2 gLen2;
float gLob;
float gClp;

void accumulate(inout vec3 acc, inout float wsum, vec2 off, vec3 c) {
    vec2 v = vec2(off.x * gDir.x + off.y * gDir.y, off.x * -gDir.y + off.y * gDir.x);
    v *= gLen2;
    float d2 = min(dot(v, v), gClp);
    float wB = 0.4 * d2 - 1.0;
    float wA = gLob * d2 - 1.0;
    wB *= wB;
    wA *= wA;
    wB = 1.5625 * wB - 0.5625;
    float w = wB * wA;
    acc += c * w;
    wsum += w;
}

void main() {
    gMax = textureSize(uSrc, 0) - 1;
    vec2 frag = gl_FragCoord.xy;
    // Output row 0 is the bottom of the screen picture; map it to the copy's row order.
    if (uFlip) frag.y = float(textureSize(uSrc, 0).y) / uRatio.y - frag.y;
    vec2 pp = frag * uRatio - 0.5;
    vec2 fp = floor(pp);
    vec2 t = pp - fp;
    vec3 b = tap(fp + vec2(0.0, -1.0));
    vec3 c = tap(fp + vec2(1.0, -1.0));
    vec3 e = tap(fp + vec2(-1.0, 0.0));
    vec3 f = tap(fp);
    vec3 g = tap(fp + vec2(1.0, 0.0));
    vec3 h = tap(fp + vec2(2.0, 0.0));
    vec3 i = tap(fp + vec2(-1.0, 1.0));
    vec3 j = tap(fp + vec2(0.0, 1.0));
    vec3 k = tap(fp + vec2(1.0, 1.0));
    vec3 l = tap(fp + vec2(2.0, 1.0));
    vec3 n = tap(fp + vec2(0.0, 2.0));
    vec3 o = tap(fp + vec2(1.0, 2.0));
    float lb = luma(b), lc = luma(c), le = luma(e), lf = luma(f), lg = luma(g), lh = luma(h);
    float li = luma(i), lj = luma(j), lk = luma(k), ll = luma(l), ln = luma(n), lo = luma(o);

    vec2 dir = vec2(0.0);
    float len = 0.0;
    edge(dir, len, (1.0 - t.x) * (1.0 - t.y), lb, le, lf, lg, lj);
    edge(dir, len, t.x * (1.0 - t.y), lc, lf, lg, lh, lk);
    edge(dir, len, (1.0 - t.x) * t.y, lf, li, lj, lk, ln);
    edge(dir, len, t.x * t.y, lg, lj, lk, ll, lo);

    float dirR = dot(dir, dir);
    bool zro = dirR < (1.0 / 32768.0);
    dirR = zro ? 1.0 : inversesqrt(dirR);
    dir.x = zro ? 1.0 : dir.x;
    dir *= dirR;
    len = len * 0.5;
    len *= len;
    float stretch = dot(dir, dir) / max(abs(dir.x), abs(dir.y));
    gDir = dir;
    gLen2 = vec2(1.0 + (stretch - 1.0) * len, 1.0 - 0.5 * len);
    gLob = 0.5 + ((1.0 / 4.0 - 0.04) - 0.5) * len;
    gClp = 1.0 / gLob;

    vec3 acc = vec3(0.0);
    float wsum = 0.0;
    accumulate(acc, wsum, vec2(0.0, -1.0) - t, b);
    accumulate(acc, wsum, vec2(1.0, -1.0) - t, c);
    accumulate(acc, wsum, vec2(-1.0, 1.0) - t, i);
    accumulate(acc, wsum, vec2(0.0, 1.0) - t, j);
    accumulate(acc, wsum, vec2(0.0, 0.0) - t, f);
    accumulate(acc, wsum, vec2(-1.0, 0.0) - t, e);
    accumulate(acc, wsum, vec2(1.0, 1.0) - t, k);
    accumulate(acc, wsum, vec2(2.0, 1.0) - t, l);
    accumulate(acc, wsum, vec2(2.0, 0.0) - t, h);
    accumulate(acc, wsum, vec2(1.0, 0.0) - t, g);
    accumulate(acc, wsum, vec2(1.0, 2.0) - t, o);
    accumulate(acc, wsum, vec2(0.0, 2.0) - t, n);
    vec3 mn = min(min(f, g), min(j, k));
    vec3 mx = max(max(f, g), max(j, k));
    vec3 color = abs(wsum) > 1.0e-5 ? acc / wsum : f;
    outColor = vec4(clamp(color, mn, mx), 1.0);
}
)";

// Robust contrast-adaptive sharpening after FSR 1 RCAS (MIT): the sharpening lobe is limited so no
// channel leaves the range of its four neighbours.
constexpr const char* kRcas = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform float uStrength;
uniform float uLimit;
out vec4 outColor;
ivec2 gMax;
vec3 px(ivec2 p) { return texelFetch(uSrc, clamp(p, ivec2(0), gMax), 0).rgb; }
void main() {
    gMax = textureSize(uSrc, 0) - 1;
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec3 b = px(p + ivec2(0, -1));
    vec3 d = px(p + ivec2(-1, 0));
    vec3 e = px(p);
    vec3 f = px(p + ivec2(1, 0));
    vec3 h = px(p + ivec2(0, 1));
    vec3 mn4 = min(min(b, d), min(f, h));
    vec3 mx4 = max(max(b, d), max(f, h));
    vec3 hitMin = min(mn4, e) / (4.0 * mx4 + 1.0e-5);
    vec3 hitMax = (1.0 - max(mx4, e)) / (4.0 * min(mn4, e) - 4.0 - 1.0e-5);
    vec3 lobeRGB = max(-hitMin, hitMax);
    float lobe = max(-uLimit, min(max(lobeRGB.r, max(lobeRGB.g, lobeRGB.b)), 0.0) * uStrength);
    vec3 c = (lobe * (b + d + f + h) + e) / (4.0 * lobe + 1.0);
    outColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}
)";

// Engines without an accessible game texture, scaling with nearest neighbour (ONScripter): the
// picture copied off the screen -> the game's own pixel grid. Each game pixel takes the one
// screen pixel under its center, which is exactly the game's. Where the picture sits and how wide
// it is comes from kirei_screen_fit, measured on the screen: engines round it their own way.
constexpr const char* kNative = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform vec2 uOrigin;  // the picture's first edge inside the copy, in screen pixels
uniform vec2 uScale;   // screen pixels per game pixel
out vec4 outColor;
void main() {
    ivec2 size = textureSize(uSrc, 0);
    ivec2 p = clamp(ivec2(floor(uOrigin + gl_FragCoord.xy * uScale)), ivec2(0), size - 1);
    outColor = vec4(texelFetch(uSrc, p, 0).rgb, 1.0);
}
)";

// Engines scaling with bilinear filtering: the copy -> the game's own pixels along one axis (run
// twice, x then y). Picking the screen pixel nearest each game pixel's center, as for nearest
// neighbour, leaves up to a third of a neighbour mixed in and the rebuilt picture as soft as the
// engine's. That mix is known exactly, so it is undone: kirei_screen_fit::undoLinear, same math.
constexpr const char* kUnlinear = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform int uAxis;      // 0: along x, 1: along y
uniform float uOrigin;  // the picture's first edge inside the source, in source pixels
uniform float uSize;    // source pixels the picture spans along the axis
uniform int uGame;      // game pixels along the axis
out vec4 outColor;
ivec2 gAt;
int gLength;
vec3 observe(int i, out float weight, out int next) {
    float step = uSize / float(uGame);
    int s = clamp(int(floor(uOrigin + (float(i) + 0.5) * step)), 0, gLength - 1);
    float offset = (float(s) + 0.5 - uOrigin) / step - 0.5 - float(i);
    weight = abs(offset);
    next = i + (offset > 0.0 ? 1 : -1);
    if (weight < 1.0e-4 || next < 0 || next >= uGame) {
        weight = 0.0;
        next = i;
    }
    return texelFetch(uSrc, uAxis == 0 ? ivec2(s, gAt.y) : ivec2(gAt.x, s), 0).rgb;
}
void main() {
    gAt = ivec2(gl_FragCoord.xy);
    ivec2 size = textureSize(uSrc, 0);
    gLength = uAxis == 0 ? size.x : size.y;
    vec3 values[8];
    float weights[8];
    int count = 0;
    int at = uAxis == 0 ? gAt.x : gAt.y;
    int previous = -1;
    vec3 tail = vec3(0.0);
    for (int guard = 0; guard < 10; ++guard) {
        float weight;
        int next;
        vec3 value = observe(at, weight, next);
        if (weight == 0.0 || count == 8) {
            tail = value;
            break;
        }
        if (next == previous) {
            float w0 = weights[count - 1];
            float det = 1.0 - weight - w0;
            tail = det > 0.2 ? ((1.0 - w0) * value - weight * values[count - 1]) / det : value;
            break;
        }
        values[count] = value;
        weights[count] = weight;
        ++count;
        previous = at;
        at = next;
    }
    vec3 r = tail;
    for (int k = 7; k >= 0; --k) {
        if (k < count) r = (values[k] - weights[k] * r) / (1.0 - weights[k]);
    }
    outColor = vec4(r, 1.0);
}
)";

// Bilinear engines, after kUnlinear: undoing a blur amplifies whatever does not match the model
// (an engine drawing part of the picture its own way, a driver rounding differently), and where
// it goes wrong it is worse than not trying: dark and white seams along edges, speckles. So every
// rebuilt game pixel is checked: blurred again the way the engine does it, it has to give back the
// screen pixels around its center. Where it does not, the result slides over to the screen pixel
// nearest that center, which is never sharper than the engine's own picture but cannot ring.
constexpr const char* kCheck = R"(#version 300 es
precision highp float;
uniform highp sampler2D uScreen;   // the picture copied off the screen
uniform highp sampler2D uRebuilt;  // kUnlinear's game pixels, unclamped
uniform vec2 uOrigin;              // the picture's first edge inside the copy, screen pixels
uniform vec2 uStep;                // screen pixels per game pixel
out vec4 outColor;
ivec2 gScreenMax;
ivec2 gGameMax;
vec3 rebuilt(ivec2 p) { return texelFetch(uRebuilt, clamp(p, ivec2(0), gGameMax), 0).rgb; }
// The engine's bilinear sample at screen pixel q, from the rebuilt game pixels.
vec3 predict(ivec2 q) {
    vec2 u = (vec2(q) + 0.5 - uOrigin) / uStep - 0.5;
    vec2 f = floor(u);
    vec2 t = u - f;
    ivec2 b = ivec2(f);
    return mix(mix(rebuilt(b), rebuilt(b + ivec2(1, 0)), t.x),
               mix(rebuilt(b + ivec2(0, 1)), rebuilt(b + ivec2(1, 1)), t.x), t.y);
}
float miss(ivec2 q) {
    q = clamp(q, ivec2(0), gScreenMax);
    vec3 d = abs(predict(q) - texelFetch(uScreen, q, 0).rgb);
    return max(d.r, max(d.g, d.b));
}
void main() {
    gScreenMax = textureSize(uScreen, 0) - 1;
    gGameMax = textureSize(uRebuilt, 0) - 1;
    ivec2 p = ivec2(gl_FragCoord.xy);
    ivec2 s = clamp(ivec2(floor(uOrigin + (vec2(p) + 0.5) * uStep)), ivec2(0), gScreenMax);
    float worst = max(miss(s), max(max(miss(s + ivec2(-1, 0)), miss(s + ivec2(1, 0))),
                                   max(miss(s + ivec2(0, -1)), miss(s + ivec2(0, 1)))));
    // Within 4/255 is rounding; from 8/255 on the rebuild is not trusted at all.
    float distrust = clamp((worst - 4.0 / 255.0) / (4.0 / 255.0), 0.0, 1.0);
    vec3 nearest = texelFetch(uScreen, s, 0).rgb;
    outColor = vec4(clamp(mix(rebuilt(p), nearest, distrust), 0.0, 1.0), 1.0);
}
)";

// Display texture -> screen, one texel per pixel (rows already in screen order).
constexpr const char* kBlit = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform ivec2 uOrigin;
out vec4 outColor;
void main() {
    outColor = texelFetch(uSrc, ivec2(gl_FragCoord.xy) - uOrigin, 0);
}
)";

// Anime4K input: the game frame with its first row at the top of the picture, as the network
// was trained (its 3x3 kernels are not symmetric). Linear filtering: depth-to-space adds the
// network's detail onto a bilinear upscale of it.
constexpr const char* kOrient = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform bool uFlipRows;
out vec4 outColor;
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    if (uFlipRows) p.y = textureSize(uSrc, 0).y - 1 - p.y;
    outColor = vec4(texelFetch(uSrc, p, 0).rgb, 1.0);
}
)";

// Anime4K depth-to-space (after its mpv shader, MIT): each game pixel's four outputs become the
// detail of its 2x2 block, added onto the bilinear upscale.
constexpr const char* kDepthToSpace = R"(#version 300 es
precision highp float;
uniform highp sampler2D uMain;
uniform highp sampler2D uLast;
out vec4 outColor;
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy);
    vec4 detail = texelFetch(uLast, p / 2, 0);
    float d = detail[(p.y & 1) * 2 + (p.x & 1)];
    vec2 uv = (vec2(p) + 0.5) / vec2(textureSize(uLast, 0) * 2);
    outColor = vec4(clamp(texture(uMain, uv).rgb + d, 0.0, 1.0), 1.0);
}
)";

// The network's 2x picture -> screen size, a reduction by at most 2: Catmull-Rom on the 2x grid,
// widened only for reductions beyond 4/3. Phones show most games at about 1.5x (2x -> 1.5x is a
// reduction by 4/3), where widening the kernel by the full ratio, as before, threw away about
// 0.75 dB of the network's detail against a true HD frame without visible aliasing to remove.
constexpr const char* kDown = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform vec2 uRatio;   // source pixels per screen pixel (above 1 here)
uniform bool uFlip;    // the source's first row is the top of the picture
out vec4 outColor;
float cr(float x) {
    x = abs(x);
    if (x < 1.0) return (1.5 * x - 2.5) * x * x + 1.0;
    if (x < 2.0) return ((-0.5 * x + 2.5) * x - 4.0) * x + 2.0;
    return 0.0;
}
void main() {
    ivec2 last = textureSize(uSrc, 0) - 1;
    vec2 frag = gl_FragCoord.xy;
    if (uFlip) frag.y = float(textureSize(uSrc, 0).y) / uRatio.y - frag.y;
    vec2 pp = frag * uRatio - 0.5;
    vec2 widen = max(vec2(1.0), uRatio * 0.75);
    vec2 support = 2.0 * widen;
    ivec2 lo = ivec2(ceil(pp - support));
    ivec2 hi = ivec2(floor(pp + support));
    vec3 sum = vec3(0.0);
    float wsum = 0.0;
    for (int y = lo.y; y <= hi.y; ++y) {
        float wy = cr((float(y) - pp.y) / widen.y);
        if (wy == 0.0) continue;
        for (int x = lo.x; x <= hi.x; ++x) {
            float w = wy * cr((float(x) - pp.x) / widen.x);
            sum += texelFetch(uSrc, clamp(ivec2(x, y), ivec2(0), last), 0).rgb * w;
            wsum += w;
        }
    }
    outColor = vec4(clamp(sum / wsum, 0.0, 1.0), 1.0);
}
)";

struct Image {
    GLuint texture = 0;
    GLuint fbo = 0;
    int width = 0;
    int height = 0;
};

struct DiffQuery {
    GLuint query = 0;
    bool pending = false;
    unsigned generation = 0;  // reference the copy was compared against
};

int gAvailable = -1;
GLuint gCopy = 0;
GLuint gDiff = 0;
GLuint gEasu = 0;
GLint gEasuRatio = -1;
GLint gEasuFlip = -1;
GLuint gRcas = 0;
GLint gRcasStrength = -1;
GLint gRcasLimit = -1;
GLuint gNative = 0;
GLint gNativeOrigin = -1;
GLint gNativeScale = -1;
GLuint gCheck = 0;
GLint gCheckOrigin = -1;
GLint gCheckStep = -1;
GLuint gUnlinear = 0;
GLint gUnlinearAxis = -1;
GLint gUnlinearOrigin = -1;
GLint gUnlinearSize = -1;
GLint gUnlinearGame = -1;
GLuint gBlit = 0;
GLint gBlitOrigin = -1;
GLuint gVao = 0;
GLuint gSampler = 0;  // nearest + clamp: makes the engine texture complete whatever its own filter
DiffQuery gDiffQueries[kDiffSlots];
bool gTimer = false;
GLuint gTimerQueries[2] = {};
bool gTimerPending[2] = {};
int gTimerNext = 0;
double gGpuMsSum = 0.0;
int gGpuMsCount = 0;
std::atomic<float> gGpuMsAverage{-1.0f};

Image gInput[2];            // copies of the game frame: [gReference] fed the last rebuild
int gReference = 0;
unsigned gGeneration = 1;   // bumps with every rebuild
Image gDiffTarget;          // R8; only its query matters
Image gUp;                  // EASU result at screen size
Image gDisplay;             // sharpened result at screen size, rows in screen order
Image gScreen;              // screen path: the engine's picture copied off the screen
Image gUnlinearX;           // screen path, bilinear engines: undone along x only
Image gUnlinearXY;          // ... and along y, before the check
Image gNativeFrame;         // screen path: the game pixels rebuilt from it
kirei_screen_fit::Calibrator gCalibration;
std::vector<unsigned char> gLookRows;
std::vector<unsigned char> gLookColumns;
bool gHalfFloat = false;    // half-float render targets available
// Screen path, bilinear engines: whether this GPU undoes the bilinear filtering the way the CPU
// reference does (kirei_screen_fit::undoLinear). 0: not checked yet, 1: it does, -1: it does not,
// and the game's pixels are rebuilt conservatively (the screen pixel nearest each one) instead.
int gGpuTrust = 0;
int gGpuTrustWait = 0;

// Anime4K (compiled on first use): the high tier runs the small network (S, 4 convolutions), the
// anime tier the medium one (M, 8); they share the passes around them and the buffers.
constexpr int kMaxPasses = 8;
struct Cnn {
    const kirei_anime4k::Network* network;
    int state = -1;         // 1 = ready, 0 = cannot run here, -1 = not tried
    GLuint programs[kMaxPasses] = {};
};
Cnn gCnnS{&kirei_anime4k::kS};
Cnn gCnnM{&kirei_anime4k::kM};
int gA4kState = -1;         // shared passes: 1 = ready, 0 = cannot run here, -1 = not tried
GLuint gOrient = 0;
GLint gOrientFlip = -1;
GLuint gDepthToSpace = 0;
GLuint gDown = 0;
GLint gDownRatio = -1;
GLint gDownFlip = -1;
Image gA4kMain;             // game frame, first row at the top, linear filtering
Image gA4kLayer[kMaxPasses];  // RGBA16F network activations at game size
Image gA4kOut;              // 2x result, first row at the top
int gResultTier = -1;       // tier the display texture was built with, -1 = none
int gHot = 0;               // frames left to rebuild without waiting for a change report

// Game picture of the current frame (GL thread).
Frame gFrame;
unsigned gFrameId = 1;
unsigned gPreparedFrame = 0;
bool gLoggedFrame = false;
bool gLoggedLayout = false;
int gRuns = 0;
int gFrames = 0;

GLuint compile(GLenum type, const std::string& source) {
    GLuint shader = glCreateShader(type);
    const char* text = source.c_str();
    glShaderSource(shader, 1, &text, nullptr);
    glCompileShader(shader);
    GLint ok = GL_FALSE;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[1024] = {};
        glGetShaderInfoLog(shader, sizeof(log), nullptr, log);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "shader compile failed: %s", log);
        glDeleteShader(shader);
        return 0;
    }
    return shader;
}

GLuint link(const std::string& fragment) {
    GLuint vs = compile(GL_VERTEX_SHADER, kVertex);
    GLuint fs = compile(GL_FRAGMENT_SHADER, fragment);
    if (vs == 0 || fs == 0) {
        if (vs != 0) glDeleteShader(vs);
        if (fs != 0) glDeleteShader(fs);
        return 0;
    }
    GLuint program = glCreateProgram();
    glAttachShader(program, vs);
    glAttachShader(program, fs);
    glLinkProgram(program);
    glDeleteShader(vs);
    glDeleteShader(fs);
    GLint ok = GL_FALSE;
    glGetProgramiv(program, GL_LINK_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[1024] = {};
        glGetProgramInfoLog(program, sizeof(log), nullptr, log);
        __android_log_print(ANDROID_LOG_ERROR, kTag, "program link failed: %s", log);
        glDeleteProgram(program);
        return 0;
    }
    return program;
}

void deleteImage(Image* image) {
    if (image->fbo != 0) glDeleteFramebuffers(1, &image->fbo);
    if (image->texture != 0) glDeleteTextures(1, &image->texture);
    *image = Image();
}

bool makeTexture(GLuint* texture, GLuint* fbo, GLenum format, int width, int height, GLint filter) {
    glGenTextures(1, texture);
    glBindTexture(GL_TEXTURE_2D, *texture);
    glTexStorage2D(GL_TEXTURE_2D, 1, format, width, height);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenFramebuffers(1, fbo);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, *fbo);
    glFramebufferTexture2D(GL_DRAW_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, *texture, 0);
    const GLenum status = glCheckFramebufferStatus(GL_DRAW_FRAMEBUFFER);
    if (status != GL_FRAMEBUFFER_COMPLETE || glGetError() == GL_OUT_OF_MEMORY) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "target 0x%x %dx%d unusable: 0x%x", format, width, height, status);
        return false;
    }
    return true;
}

bool ensureImage(Image* image, GLenum format, int width, int height, GLint filter) {
    if (image->texture != 0 && image->width == width && image->height == height) return true;
    deleteImage(image);
    image->width = width;
    image->height = height;
    return makeTexture(&image->texture, &image->fbo, format, width, height, filter);
}


void draw(GLuint fbo, int width, int height) {
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
    glViewport(0, 0, width, height);
    glDrawArrays(GL_TRIANGLES, 0, 3);
}


void collectTimer(int slot) {
    if (!gTimerPending[slot]) return;
    GLuint available = 0;
    glGetQueryObjectuiv(gTimerQueries[slot], GL_QUERY_RESULT_AVAILABLE, &available);
    if (available == 0) return;
    gTimerPending[slot] = false;
    GLint disjoint = 0;
    glGetIntegerv(kGpuDisjoint, &disjoint);
    GLuint nanos = 0;
    glGetQueryObjectuiv(gTimerQueries[slot], GL_QUERY_RESULT, &nanos);
    if (disjoint != 0) return;
    gGpuMsSum += nanos / 1.0e6;
    if (++gGpuMsCount >= 10) {
        gGpuMsAverage.store(static_cast<float>(gGpuMsSum / gGpuMsCount));
        __android_log_print(ANDROID_LOG_INFO, kTag, "network %.2f ms on GPU (avg of %d)",
                            gGpuMsSum / gGpuMsCount, gGpuMsCount);
        gGpuMsSum = 0.0;
        gGpuMsCount = 0;
    }
}


bool hasExtension(const char* name) {
    GLint count = 0;
    glGetIntegerv(GL_NUM_EXTENSIONS, &count);
    for (GLint i = 0; i < count; ++i) {
        const char* ext = reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS, static_cast<GLuint>(i)));
        if (ext != nullptr && std::strcmp(ext, name) == 0) return true;
    }
    return false;
}

bool initialize() {
    if (gAvailable >= 0) return gAvailable == 1;
    gAvailable = 0;
    const char* version = reinterpret_cast<const char*>(glGetString(GL_VERSION));
    int major = 0;
    int minor = 0;
    if (version == nullptr || std::sscanf(version, "OpenGL ES %d.%d", &major, &minor) < 1 || major < 3) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "super resolution needs OpenGL ES 3, context is %s",
                            version == nullptr ? "unknown" : version);
        return false;
    }
    gCopy = link(kCopy);
    gDiff = link(kDiff);
    gEasu = link(kEasu);
    gRcas = link(kRcas);
    gBlit = link(kBlit);
    gNative = link(kNative);
    if (gNative == 0 || gDiff == 0 || gEasu == 0 || gRcas == 0 || gBlit == 0) return false;
    glUseProgram(gCopy);
    glUniform1i(glGetUniformLocation(gCopy, "uSrc"), 0);
    glUseProgram(gDiff);
    glUniform1i(glGetUniformLocation(gDiff, "uCur"), 0);
    glUniform1i(glGetUniformLocation(gDiff, "uPrev"), 1);
    glUseProgram(gEasu);
    glUniform1i(glGetUniformLocation(gEasu, "uSrc"), 0);
    gEasuRatio = glGetUniformLocation(gEasu, "uRatio");
    gEasuFlip = glGetUniformLocation(gEasu, "uFlip");
    glUseProgram(gRcas);
    glUniform1i(glGetUniformLocation(gRcas, "uSrc"), 0);
    gRcasStrength = glGetUniformLocation(gRcas, "uStrength");
    gRcasLimit = glGetUniformLocation(gRcas, "uLimit");
    glUseProgram(gBlit);
    glUniform1i(glGetUniformLocation(gBlit, "uSrc"), 0);
    glUseProgram(gNative);
    glUniform1i(glGetUniformLocation(gNative, "uSrc"), 0);
    gNativeOrigin = glGetUniformLocation(gNative, "uOrigin");
    gNativeScale = glGetUniformLocation(gNative, "uScale");
    gBlitOrigin = glGetUniformLocation(gBlit, "uOrigin");
    gUnlinear = link(kUnlinear);  // optional: without it bilinear engines keep their own picture
    gCheck = gUnlinear != 0 ? link(kCheck) : 0;
    if (gCheck == 0 && gUnlinear != 0) {
        glDeleteProgram(gUnlinear);
        gUnlinear = 0;
    }
    if (gCheck != 0) {
        glUseProgram(gCheck);
        glUniform1i(glGetUniformLocation(gCheck, "uScreen"), 0);
        glUniform1i(glGetUniformLocation(gCheck, "uRebuilt"), 1);
        gCheckOrigin = glGetUniformLocation(gCheck, "uOrigin");
        gCheckStep = glGetUniformLocation(gCheck, "uStep");
    }
    if (gUnlinear != 0) {
        glUseProgram(gUnlinear);
        glUniform1i(glGetUniformLocation(gUnlinear, "uSrc"), 0);
        gUnlinearAxis = glGetUniformLocation(gUnlinear, "uAxis");
        gUnlinearOrigin = glGetUniformLocation(gUnlinear, "uOrigin");
        gUnlinearSize = glGetUniformLocation(gUnlinear, "uSize");
        gUnlinearGame = glGetUniformLocation(gUnlinear, "uGame");
    }
    gHalfFloat = hasExtension("GL_EXT_color_buffer_half_float") || hasExtension("GL_EXT_color_buffer_float");
    glGenVertexArrays(1, &gVao);
    glGenSamplers(1, &gSampler);
    glSamplerParameteri(gSampler, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glSamplerParameteri(gSampler, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glSamplerParameteri(gSampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glSamplerParameteri(gSampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    for (DiffQuery& slot : gDiffQueries) glGenQueries(1, &slot.query);
    gTimer = hasExtension("GL_EXT_disjoint_timer_query");
    if (gTimer) glGenQueries(2, gTimerQueries);
    gAvailable = 1;
    __android_log_print(ANDROID_LOG_INFO, kTag, "EASU + RCAS ready on %s, timer=%d", version, gTimer ? 1 : 0);
    return true;
}

/** Everything the pass changes, so the engine's cached GL state stays true. */
struct SavedState {
    GLint program = 0;
    GLint vao = 0;
    GLint activeTexture = GL_TEXTURE0;
    GLint textures[kUnits] = {};
    GLint samplers[kUnits] = {};
    GLint readFbo = 0;
    GLint drawFbo = 0;
    GLint viewport[4] = {};
    GLboolean colorMask[4] = {GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE};
    GLboolean blend = GL_FALSE;
    GLboolean scissor = GL_FALSE;
    GLboolean depth = GL_FALSE;
    GLboolean stencil = GL_FALSE;
    GLboolean cull = GL_FALSE;

    void save() {
        glGetIntegerv(GL_CURRENT_PROGRAM, &program);
        glGetIntegerv(GL_VERTEX_ARRAY_BINDING, &vao);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &activeTexture);
        for (int i = 0; i < kUnits; ++i) {
            glActiveTexture(GL_TEXTURE0 + static_cast<GLenum>(i));
            glGetIntegerv(GL_TEXTURE_BINDING_2D, &textures[i]);
            glGetIntegerv(GL_SAMPLER_BINDING, &samplers[i]);
        }
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &readFbo);
        glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &drawFbo);
        glGetIntegerv(GL_VIEWPORT, viewport);
        glGetBooleanv(GL_COLOR_WRITEMASK, colorMask);
        blend = glIsEnabled(GL_BLEND);
        scissor = glIsEnabled(GL_SCISSOR_TEST);
        depth = glIsEnabled(GL_DEPTH_TEST);
        stencil = glIsEnabled(GL_STENCIL_TEST);
        cull = glIsEnabled(GL_CULL_FACE);
    }

    static void toggle(GLenum cap, GLboolean on) {
        if (on) glEnable(cap); else glDisable(cap);
    }

    void restore() const {
        glUseProgram(static_cast<GLuint>(program));
        glBindVertexArray(static_cast<GLuint>(vao));
        for (int i = 0; i < kUnits; ++i) {
            glActiveTexture(GL_TEXTURE0 + static_cast<GLenum>(i));
            glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(textures[i]));
            glBindSampler(static_cast<GLuint>(i), static_cast<GLuint>(samplers[i]));
        }
        glActiveTexture(static_cast<GLenum>(activeTexture));
        glBindFramebuffer(GL_READ_FRAMEBUFFER, static_cast<GLuint>(readFbo));
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, static_cast<GLuint>(drawFbo));
        glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
        glColorMask(colorMask[0], colorMask[1], colorMask[2], colorMask[3]);
        toggle(GL_BLEND, blend);
        toggle(GL_SCISSOR_TEST, scissor);
        toggle(GL_DEPTH_TEST, depth);
        toggle(GL_STENCIL_TEST, stencil);
        toggle(GL_CULL_FACE, cull);
    }
};

// The engine fits the game into the surface, keeping its aspect.
bool shownSize(const Frame& frame, int* width, int* height) {
    EGLDisplay display = eglGetCurrentDisplay();
    EGLSurface surface = eglGetCurrentSurface(EGL_DRAW);
    EGLint surfaceW = 0;
    EGLint surfaceH = 0;
    if (display == EGL_NO_DISPLAY || surface == EGL_NO_SURFACE
            || !eglQuerySurface(display, surface, EGL_WIDTH, &surfaceW)
            || !eglQuerySurface(display, surface, EGL_HEIGHT, &surfaceH)
            || surfaceW <= 0 || surfaceH <= 0) {
        return false;
    }
    const float fit = std::fmin(static_cast<float>(surfaceW) / static_cast<float>(frame.width),
                                static_cast<float>(surfaceH) / static_cast<float>(frame.height));
    *width = std::max(1, static_cast<int>(std::lround(static_cast<float>(frame.width) * fit)));
    *height = std::max(1, static_cast<int>(std::lround(static_cast<float>(frame.height) * fit)));
    return true;
}

/** Reads the change reports that are ready, without waiting. True: changed since the reference. */
bool pollChanges() {
    bool changed = false;
    for (DiffQuery& slot : gDiffQueries) {
        if (!slot.pending) continue;
        GLuint available = 0;
        glGetQueryObjectuiv(slot.query, GL_QUERY_RESULT_AVAILABLE, &available);
        if (available == 0) continue;
        slot.pending = false;
        GLuint any = 0;
        glGetQueryObjectuiv(slot.query, GL_QUERY_RESULT, &any);
        if (any == 0) continue;
        // Something moved: keep rebuilding every frame for a while.
        gHot = kHotFrames;
        if (slot.generation == gGeneration) changed = true;
    }
    return changed;
}

void issueDiff(const Image& current, const Image& reference) {
    DiffQuery* slot = nullptr;
    for (DiffQuery& candidate : gDiffQueries) {
        if (!candidate.pending) {
            slot = &candidate;
            break;
        }
    }
    if (slot == nullptr) return;
    glUseProgram(gDiff);
    glBindTexture(GL_TEXTURE_2D, current.texture);
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, reference.texture);
    glActiveTexture(GL_TEXTURE0);
    glBeginQuery(GL_ANY_SAMPLES_PASSED_CONSERVATIVE, slot->query);
    draw(gDiffTarget.fbo, gDiffTarget.width, gDiffTarget.height);
    glEndQuery(GL_ANY_SAMPLES_PASSED_CONSERVATIVE);
    slot->pending = true;
    slot->generation = gGeneration;
}

// Where the engine shows the picture: fitted into the surface, keeping its aspect, centered.
struct Placement {
    int x = 0;
    int y = 0;
    int width = 0;
    int height = 0;
};

bool placement(const Frame& frame, Placement* out) {
    EGLDisplay display = eglGetCurrentDisplay();
    EGLSurface surface = eglGetCurrentSurface(EGL_DRAW);
    EGLint surfaceW = 0;
    EGLint surfaceH = 0;
    if (display == EGL_NO_DISPLAY || surface == EGL_NO_SURFACE
            || !eglQuerySurface(display, surface, EGL_WIDTH, &surfaceW)
            || !eglQuerySurface(display, surface, EGL_HEIGHT, &surfaceH)
            || surfaceW <= 0 || surfaceH <= 0) {
        return false;
    }
    int w = 0;
    int h = 0;
    if (!shownSize(frame, &w, &h)) return false;
    out->width = w;
    out->height = h;
    out->x = (surfaceW - w) / 2;
    out->y = (surfaceH - h) / 2;
    return true;
}


/** The passes every network shares. */
bool initAnime4k() {
    if (gA4kState >= 0) return gA4kState == 1;
    gA4kState = 0;
    if (!hasExtension("GL_EXT_color_buffer_half_float") && !hasExtension("GL_EXT_color_buffer_float")) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "Anime4K needs half-float render targets; using EASU");
        return false;
    }
    gOrient = link(kOrient);
    gDepthToSpace = link(kDepthToSpace);
    gDown = link(kDown);
    if (gOrient == 0 || gDepthToSpace == 0 || gDown == 0) return false;
    glUseProgram(gOrient);
    glUniform1i(glGetUniformLocation(gOrient, "uSrc"), 0);
    gOrientFlip = glGetUniformLocation(gOrient, "uFlipRows");
    glUseProgram(gDepthToSpace);
    glUniform1i(glGetUniformLocation(gDepthToSpace, "uMain"), 0);
    glUniform1i(glGetUniformLocation(gDepthToSpace, "uLast"), 1);
    glUseProgram(gDown);
    glUniform1i(glGetUniformLocation(gDown, "uSrc"), 0);
    gDownRatio = glGetUniformLocation(gDown, "uRatio");
    gDownFlip = glGetUniformLocation(gDown, "uFlip");
    gA4kState = 1;
    return true;
}

bool initCnn(Cnn* cnn) {
    if (!initAnime4k()) return false;
    if (cnn->state >= 0) return cnn->state == 1;
    cnn->state = 0;
    const kirei_anime4k::Network& network = *cnn->network;
    if (network.passCount > kMaxPasses) return false;
    for (int i = 0; i < network.passCount; ++i) {
        const kirei_anime4k::Pass& pass = network.passes[i];
        cnn->programs[i] = link(pass.source);
        if (cnn->programs[i] == 0) return false;
        glUseProgram(cnn->programs[i]);
        for (int b = 0; b < pass.bindCount; ++b) {
            char name[8];
            std::snprintf(name, sizeof(name), "uIn%d", b);
            glUniform1i(glGetUniformLocation(cnn->programs[i], name), b);
        }
    }
    cnn->state = 1;
    __android_log_print(ANDROID_LOG_INFO, kTag, "Anime4K %s ready (%d passes)", network.name, network.passCount);
    return true;
}

void releaseAnime4k() {
    deleteImage(&gA4kMain);
    for (Image& layer : gA4kLayer) deleteImage(&layer);
    deleteImage(&gA4kOut);
}

/** Runs the network on the copy of this frame; the result lands in gA4kOut. False: no buffers. */
bool runAnime4k(const Cnn& cnn, const Image& input, bool flipRows, int w, int h) {
    const kirei_anime4k::Network& network = *cnn.network;
    bool ok = ensureImage(&gA4kMain, GL_RGBA8, w, h, GL_LINEAR)
            && ensureImage(&gA4kOut, GL_RGBA8, 2 * w, 2 * h, GL_NEAREST);
    for (int i = 0; ok && i < network.passCount; ++i) ok = ensureImage(&gA4kLayer[i], GL_RGBA16F, w, h, GL_NEAREST);
    if (!ok) {
        releaseAnime4k();
        return false;
    }
    glUseProgram(gOrient);
    glBindTexture(GL_TEXTURE_2D, input.texture);
    glUniform1i(gOrientFlip, flipRows ? 1 : 0);
    draw(gA4kMain.fbo, w, h);
    for (int i = 0; i < network.passCount; ++i) {
        const kirei_anime4k::Pass& pass = network.passes[i];
        glUseProgram(cnn.programs[i]);
        for (int b = 0; b < pass.bindCount; ++b) {
            glActiveTexture(GL_TEXTURE0 + static_cast<GLenum>(b));
            const int from = pass.binds[b];
            glBindTexture(GL_TEXTURE_2D, from == 0 ? gA4kMain.texture : gA4kLayer[from - 1].texture);
        }
        glActiveTexture(GL_TEXTURE0);
        draw(gA4kLayer[i].fbo, w, h);
    }
    glUseProgram(gDepthToSpace);
    glBindTexture(GL_TEXTURE_2D, gA4kMain.texture);
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, gA4kLayer[network.passCount - 1].texture);
    glActiveTexture(GL_TEXTURE0);
    draw(gA4kOut.fbo, 2 * w, 2 * h);
    return true;
}

void forgetQueries() {
    for (DiffQuery& slot : gDiffQueries) slot.pending = false;
}

/** Everything the upscale itself uses; the screen engines' copy of the game pixels stays. */
void releaseUpscale() {
    deleteImage(&gInput[0]);
    deleteImage(&gInput[1]);
    deleteImage(&gDiffTarget);
    deleteImage(&gUp);
    deleteImage(&gDisplay);
    releaseAnime4k();
    gResultTier = -1;
    gHot = 0;
    forgetQueries();
}

void releaseAll() {
    releaseUpscale();
    deleteImage(&gScreen);
    deleteImage(&gUnlinearX);
    deleteImage(&gUnlinearXY);
    deleteImage(&gNativeFrame);
}

/**
 * Brings the display texture (the game picture rebuilt at exactly its on-screen size) up to date
 * with the engine texture of this frame. Runs once per frame, inside the caller's saved state.
 * True: the display texture is usable.
 */
bool prepare(const Frame& frame, const Placement& place) {
    const int tier = gTier.load();
    const int w = frame.width;
    const int h = frame.height;

    if (gInput[0].texture != 0 && (gInput[0].width != w || gInput[0].height != h)) releaseAll();
    bool ok = ensureImage(&gInput[0], GL_RGBA8, w, h, GL_NEAREST)
            && ensureImage(&gInput[1], GL_RGBA8, w, h, GL_NEAREST)
            && ensureImage(&gDiffTarget, GL_R8, w, h, GL_NEAREST);
    if (ok && (gDisplay.width != place.width || gDisplay.height != place.height)) {
        gResultTier = -1;
        ok = ensureImage(&gUp, GL_RGBA8, place.width, place.height, GL_NEAREST)
                && ensureImage(&gDisplay, GL_RGBA8, place.width, place.height, GL_NEAREST);
    }

    if (ok) {
        // 1. Copy the game frame.
        const int current = 1 - gReference;
        glUseProgram(gCopy);
        glBindTexture(GL_TEXTURE_2D, frame.texture);
        glBindSampler(0, gSampler);
        draw(gInput[current].fbo, w, h);
        glBindSampler(0, 0);

        // 2. Rebuild when the tier changed, a change was reported, or the picture is animating.
        //    The comparison for this frame is answered in a later one, so nothing waits here.
        bool run = gResultTier != tier || gHot > 0;
        if (pollChanges()) run = true;
        if (gResultTier >= 0) issueDiff(gInput[current], gInput[gReference]);

        // 3. High / anime: the network doubles the picture, which is then fitted to the screen.
        //    Clear (and wherever the network cannot run): EASU straight to screen size. Either way
        //    RCAS last.
        if (run) {
            const int slot = gTimerNext;
            const bool timing = gTimer && !gTimerPending[slot];
            if (timing) glBeginQuery(kTimeElapsed, gTimerQueries[slot]);
            const float ratioX = static_cast<float>(w) / static_cast<float>(place.width);
            const float ratioY = static_cast<float>(h) / static_cast<float>(place.height);
            const bool upscale = ratioX <= 1.0f && ratioY <= 1.0f;
            Cnn* cnn = tier == kTierAnime ? &gCnnM : tier == kTierHigh ? &gCnnS : nullptr;
            bool network = false;
            if (cnn != nullptr && upscale && initCnn(cnn)) {
                network = runAnime4k(*cnn, gInput[current], frame.flipY, w, h);
                if (network) {
                    const float ax = static_cast<float>(2 * w) / static_cast<float>(place.width);
                    const float ay = static_cast<float>(2 * h) / static_cast<float>(place.height);
                    const bool down = ax > 1.0f || ay > 1.0f;
                    glUseProgram(down ? gDown : gEasu);
                    glBindTexture(GL_TEXTURE_2D, gA4kOut.texture);
                    glUniform2f(down ? gDownRatio : gEasuRatio, ax, ay);
                    glUniform1i(down ? gDownFlip : gEasuFlip, 1);
                    draw(gUp.fbo, place.width, place.height);
                }
            }
            if (!network) {
                glUseProgram(gEasu);
                glBindTexture(GL_TEXTURE_2D, gInput[current].texture);
                glUniform2f(gEasuRatio, ratioX, ratioY);
                glUniform1i(gEasuFlip, frame.flipY ? 0 : 1);
                draw(gUp.fbo, place.width, place.height);
            }
            // RCAS lobe: strength scales it, the limit caps it (FSR uses 0.1875). The network's
            // lines are already sharp and only get a touch: measured against a true HD frame, 0.3
            // gains about 0.3 dB, more starts to cost structure (SSIM).
            glUseProgram(gRcas);
            glBindTexture(GL_TEXTURE_2D, gUp.texture);
            glUniform1f(gRcasStrength, network ? 0.3f : 0.7f);
            glUniform1f(gRcasLimit, 0.1875f);
            draw(gDisplay.fbo, place.width, place.height);
            if (timing) {
                glEndQuery(kTimeElapsed);
                gTimerPending[slot] = true;
                gTimerNext = 1 - slot;
            }
            gReference = current;
            ++gGeneration;
            gResultTier = tier;
            if (gHot > 0) --gHot;
        }
        if (gTimer) {
            collectTimer(0);
            collectTimer(1);
        }
    }
    if (!ok) {
        releaseAll();
        __android_log_print(ANDROID_LOG_WARN, kTag, "buffers failed");
    }
    if (!gLoggedFrame && ok && gResultTier >= 0) {
        gLoggedFrame = true;
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "first frame: game %dx%d (texture %dx%d flip=%d) shown %dx%d at %d,%d tier=%d",
                            w, h, frame.textureWidth, frame.textureHeight, frame.flipY ? 1 : 0,
                            place.width, place.height, place.x, place.y, tier);
    }
    return ok && gResultTier >= 0;
}

// What the engine has bound, followed through its own calls (no glGet on every draw).
GLuint gActiveUnit = GL_TEXTURE0;
GLuint gBoundUnit0 = 0;
GLuint gDrawFbo = 0;
bool gTracked = false;  // false until seeded from the driver
bool gReady = false;

void seedTracking() {
    GLint value = 0;
    glGetIntegerv(GL_ACTIVE_TEXTURE, &value);
    gActiveUnit = static_cast<GLuint>(value);
    glActiveTexture(GL_TEXTURE0);
    glGetIntegerv(GL_TEXTURE_BINDING_2D, &value);
    gBoundUnit0 = static_cast<GLuint>(value);
    glActiveTexture(gActiveUnit);
    glGetIntegerv(GL_DRAW_FRAMEBUFFER_BINDING, &value);
    gDrawFbo = static_cast<GLuint>(value);
    gTracked = true;
}

}  // namespace

void noteActiveTexture(unsigned int unit) {
    gActiveUnit = unit;
}

void noteBindTexture(unsigned int target, unsigned int texture) {
    if (target == GL_TEXTURE_2D && gActiveUnit == GL_TEXTURE0) gBoundUnit0 = texture;
}

void noteBindFramebuffer(unsigned int target, unsigned int framebuffer) {
    if (target == GL_FRAMEBUFFER || target == GL_DRAW_FRAMEBUFFER) gDrawFbo = framebuffer;
}

void setMode(bool enabled, int size) {
    const int tier = size == kTierHigh || size == kTierAnime ? size : kTierClear;
    gTier.store(tier);
    gEnabled.store(enabled);
    static const char* const kNames[] = {"clear (EASU)", "high (Anime4K S)", "anime (Anime4K M)"};
    __android_log_print(ANDROID_LOG_INFO, kTag, "mode: %s %s", enabled ? "on" : "off", kNames[tier]);
}

bool enabled() {
    return gEnabled.load();
}

int screenModel() {
    return gScreenModel.load();
}

int availability() {
    return gAvailable;
}

float averageGpuMs() {
    return gGpuMsAverage.load();
}

void setGameFrame(const Frame& frame) {
    if (frame.texture != gFrame.texture && !gLoggedLayout && frame.texture != 0) {
        gLoggedLayout = true;
        __android_log_print(ANDROID_LOG_INFO, kTag, "game picture %dx%d in texture %u (%dx%d) flip=%d",
                            frame.width, frame.height, frame.texture, frame.textureWidth, frame.textureHeight,
                            frame.flipY ? 1 : 0);
    }
    gFrame = frame;
}

void endFrame() {
    ++gFrameId;
}

bool isGameDraw() {
    if (!gEnabled.load(std::memory_order_relaxed) || gFrame.texture == 0 || gAvailable == 0) return false;
    if (!gTracked) seedTracking();
    return gActiveUnit == GL_TEXTURE0 && gBoundUnit0 == gFrame.texture && gDrawFbo == 0;
}

namespace {

void setupPassState() {
    glDisable(GL_BLEND);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    for (int i = 0; i < kUnits; ++i) glBindSampler(static_cast<GLuint>(i), 0);
    glBindVertexArray(gVao);
    glActiveTexture(GL_TEXTURE0);
}

/** Rebuilds when needed and draws the result pixel for pixel over the picture. Saved state set up. */
void drawResult(const Frame& frame, const Placement& place) {
    if (gPreparedFrame != gFrameId) {
        gPreparedFrame = gFrameId;
        gReady = prepare(frame, place);
    }
    if (gReady && gDisplay.width == place.width && gDisplay.height == place.height) {
        // Pixel for pixel onto the engine's picture: no second filtering pass.
        glUseProgram(gBlit);
        glBindTexture(GL_TEXTURE_2D, gDisplay.texture);
        glUniform2i(gBlitOrigin, place.x, place.y);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        glViewport(place.x, place.y, place.width, place.height);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }
}

EGLContext gScreenContext = EGL_NO_CONTEXT;

}  // namespace

void drawOverGame() {
    const Frame frame = gFrame;
    if (frame.width < 16 || frame.height < 16
            || frame.textureWidth < frame.width || frame.textureHeight < frame.height) {
        return;
    }
    Placement place;
    if (!placement(frame, &place)) return;

    SavedState state;
    state.save();
    if (!initialize()) {
        state.restore();
        return;
    }
    setupPassState();
    drawResult(frame, place);
    state.restore();
}

namespace {

/** A few rows and columns of the engine's finished frame, for kirei_screen_fit. */
void lookAtScreen(int surfaceW, int surfaceH) {
    constexpr int kLines = 6;
    gLookRows.resize(static_cast<size_t>(kLines) * surfaceW * 4);
    gLookColumns.resize(static_cast<size_t>(kLines) * surfaceH * 4);
    GLint packBuffer = 0;
    GLint packAlignment = 4;
    glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &packBuffer);
    glGetIntegerv(GL_PACK_ALIGNMENT, &packAlignment);
    glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
    glPixelStorei(GL_PACK_ALIGNMENT, 1);
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    for (int i = 0; i < kLines; ++i) {
        glReadPixels(0, gCalibration.rowAt(i, kLines), surfaceW, 1, GL_RGBA, GL_UNSIGNED_BYTE,
                     gLookRows.data() + static_cast<size_t>(i) * surfaceW * 4);
        glReadPixels(gCalibration.columnAt(i, kLines), 0, 1, surfaceH, GL_RGBA, GL_UNSIGNED_BYTE,
                     gLookColumns.data() + static_cast<size_t>(i) * surfaceH * 4);
    }
    glPixelStorei(GL_PACK_ALIGNMENT, packAlignment);
    glBindBuffer(GL_PIXEL_PACK_BUFFER, static_cast<GLuint>(packBuffer));
    const int before = gCalibration.model();
    gCalibration.addLook(gLookRows.data(), kLines, gLookColumns.data(), kLines);
    if (gCalibration.model() != before) {
        int x = 0, y = 0, w = 0, h = 0;
        gCalibration.box(&x, &y, &w, &h);
        static const char* const kModels[] = {"unknown", "nearest", "bilinear", "neither (filtered)"};
        __android_log_print(ANDROID_LOG_INFO, kTag, "screen picture: %s, %dx%d at %d,%d (x %.3f+%.3f, y %.3f+%.3f)",
                            kModels[gCalibration.model()], w, h, x, y, gCalibration.mapX().origin,
                            gCalibration.mapX().size, gCalibration.mapY().origin, gCalibration.mapY().size);
    }
}

}  // namespace

namespace {

/** One row (h == 1) or column (w == 1) of a render target, as 0..255 floats, RGBA. */
bool readLine(GLuint fbo, bool isFloat, int x, int y, int w, int h, std::vector<float>* out) {
    while (glGetError() != GL_NO_ERROR) {}
    glBindFramebuffer(GL_READ_FRAMEBUFFER, fbo);
    const size_t n = static_cast<size_t>(w) * h * 4;
    out->assign(n, 0.0f);
    if (isFloat) {
        glReadPixels(x, y, w, h, GL_RGBA, GL_FLOAT, out->data());
        for (float& v : *out) v *= 255.0f;
    } else {
        std::vector<unsigned char> bytes(n);
        glReadPixels(x, y, w, h, GL_RGBA, GL_UNSIGNED_BYTE, bytes.data());
        for (size_t i = 0; i < n; ++i) (*out)[i] = bytes[i];
    }
    return glGetError() == GL_NO_ERROR;
}

/**
 * Checks the GPU's bilinear undo (both kUnlinear passes, just run on this frame) against the CPU
 * reference on a few rows and columns. Undoing a blur amplifies small differences, and a driver
 * that rounds or orders the math differently shows up as seams and speckles; the CPU code is the
 * one checked against true game pixels. 1: they agree, -1: they do not, 0: too little picture.
 */
int verifyUnlinear(const Placement& place, float originX, float originY, const kirei_screen_fit::AxisMap& mapX,
                   const kirei_screen_fit::AxisMap& mapY, int gameWidth, int gameHeight) {
    GLint packBuffer = 0;
    glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &packBuffer);
    glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
    const bool isFloat = gHalfFloat;
    std::vector<float> in;
    std::vector<float> gpu;
    std::vector<float> line;
    std::vector<float> cpu;
    long edges = 0;
    double worst[2] = {0.0, 0.0};
    double squares[2] = {0.0, 0.0};
    long count[2] = {0, 0};
    bool ok = true;
    for (int axis = 0; axis < 2 && ok; ++axis) {
        const int length = axis == 0 ? place.width : place.height;
        const int game = axis == 0 ? gameWidth : gameHeight;
        kirei_screen_fit::AxisMap map;
        map.origin = axis == 0 ? originX : originY;
        map.size = axis == 0 ? mapX.size : mapY.size;
        for (int k = 1; k <= 3 && ok; ++k) {
            if (axis == 0) {
                const int row = place.height * k / 4;
                ok = readLine(gScreen.fbo, false, 0, row, place.width, 1, &in)
                        && readLine(gUnlinearX.fbo, isFloat, 0, row, gameWidth, 1, &gpu);
            } else {
                const int column = gameWidth * k / 4;
                ok = readLine(gUnlinearX.fbo, isFloat, column, 0, 1, place.height, &in)
                        && readLine(gUnlinearXY.fbo, isFloat, column, 0, 1, gameHeight, &gpu);
            }
            if (!ok) break;
            line.resize(static_cast<size_t>(length));
            cpu.resize(static_cast<size_t>(game));
            for (int c = 0; c < 3; ++c) {
                for (int i = 0; i < length; ++i) {
                    line[static_cast<size_t>(i)] = in[static_cast<size_t>(i) * 4 + c];
                    if (axis == 0 && i > 0 && std::fabs(line[static_cast<size_t>(i)] - line[static_cast<size_t>(i - 1)]) > 8.0f) {
                        ++edges;
                    }
                }
                kirei_screen_fit::undoLinear(line.data(), length, map, game, cpu.data());
                for (int i = 0; i < game; ++i) {
                    float expected = cpu[static_cast<size_t>(i)];
                    if (!isFloat) expected = std::min(255.0f, std::max(0.0f, expected));
                    const double d = std::fabs(expected - gpu[static_cast<size_t>(i) * 4 + c]);
                    worst[axis] = std::max(worst[axis], d);
                    squares[axis] += d * d;
                    ++count[axis];
                }
            }
        }
    }
    glBindBuffer(GL_PIXEL_PACK_BUFFER, static_cast<GLuint>(packBuffer));
    if (!ok) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "bilinear undo: GPU result unreadable; rebuilding conservatively");
        return -1;
    }
    if (edges < 100) return 0;
    const bool agree = worst[0] <= 6.0 && worst[1] <= 6.0;
    __android_log_print(agree ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, kTag,
                        "bilinear undo on GPU vs CPU: x rms %.2f max %.1f, y rms %.2f max %.1f -> %s",
                        std::sqrt(squares[0] / std::max(1L, count[0])), worst[0],
                        std::sqrt(squares[1] / std::max(1L, count[1])), worst[1],
                        agree ? "trusted" : "NOT trusted, rebuilding conservatively");
    return agree ? 1 : -1;
}

}  // namespace

bool drawOverScreen(int gameWidth, int gameHeight) {
    // These engines never say when their context is replaced; notice it here.
    EGLContext context = eglGetCurrentContext();
    if (context == EGL_NO_CONTEXT) return true;
    if (context != gScreenContext) {
        if (gScreenContext != EGL_NO_CONTEXT) onContextCreated();
        gScreenContext = context;
    }
    endFrame();
    // Off: the engine's own picture stays exactly as it drew it.
    if (!gEnabled.load(std::memory_order_relaxed)) {
        releaseIdle();
        return true;
    }
    if (gameWidth < 16 || gameHeight < 16) return true;
    Frame probe;
    probe.width = gameWidth;
    probe.height = gameHeight;
    Placement fit;
    if (!placement(probe, &fit)) return true;
    // Shown at (or below) the game's own size: nothing to rebuild.
    if (fit.width <= gameWidth || fit.height <= gameHeight) return true;
    EGLint surfaceW = 0;
    EGLint surfaceH = 0;
    eglQuerySurface(eglGetCurrentDisplay(), eglGetCurrentSurface(EGL_DRAW), EGL_WIDTH, &surfaceW);
    eglQuerySurface(eglGetCurrentDisplay(), eglGetCurrentSurface(EGL_DRAW), EGL_HEIGHT, &surfaceH);

    SavedState state;
    state.save();
    if (!initialize()) {
        state.restore();
        return false;
    }
    if (!gCalibration.matches(surfaceW, surfaceH, gameWidth, gameHeight)) {
        gCalibration.reset(surfaceW, surfaceH, gameWidth, gameHeight, fit.x, fit.y, fit.width, fit.height);
        gReady = false;
        gGpuTrust = 0;
        gGpuTrustWait = 0;
    }
    if (gCalibration.wantsLook()) lookAtScreen(surfaceW, surfaceH);
    const int model = gCalibration.model();
    gScreenModel.store(model);
    const bool linear = model == kirei_screen_fit::kLinear && gUnlinear != 0;
    if (model != kirei_screen_fit::kNearest && !linear) {
        // Not learnt yet, or the game's pixels cannot be recovered: the engine's picture stays.
        state.restore();
        return true;
    }
    Placement place;
    gCalibration.box(&place.x, &place.y, &place.width, &place.height);
    const kirei_screen_fit::AxisMap mapX = gCalibration.mapX();
    const kirei_screen_fit::AxisMap mapY = gCalibration.mapY();
    setupPassState();
    bool ok = ensureImage(&gScreen, GL_RGBA8, place.width, place.height, GL_NEAREST)
            && ensureImage(&gNativeFrame, GL_RGBA8, gameWidth, gameHeight, GL_NEAREST)
            && (!linear || (ensureImage(&gUnlinearX, gHalfFloat ? GL_RGBA16F : GL_RGBA8, gameWidth, place.height,
                                        GL_NEAREST)
                            && ensureImage(&gUnlinearXY, gHalfFloat ? GL_RGBA16F : GL_RGBA8, gameWidth, gameHeight,
                                           GL_NEAREST)));
    if (ok) {
        // 1. The engine's picture as it is on screen (rows bottom-up, like the screen).
        glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, gScreen.fbo);
        glBlitFramebuffer(place.x, place.y, place.x + place.width, place.y + place.height,
                          0, 0, place.width, place.height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        // 2. Back to the game's own pixels.
        const float originX = mapX.origin - static_cast<float>(place.x);
        const float originY = mapY.origin - static_cast<float>(place.y);
        bool rebuilt = false;
        if (linear && gGpuTrust >= 0) {
            glUseProgram(gUnlinear);
            glBindTexture(GL_TEXTURE_2D, gScreen.texture);
            glUniform1i(gUnlinearAxis, 0);
            glUniform1f(gUnlinearOrigin, originX);
            glUniform1f(gUnlinearSize, mapX.size);
            glUniform1i(gUnlinearGame, gameWidth);
            draw(gUnlinearX.fbo, gameWidth, place.height);
            glBindTexture(GL_TEXTURE_2D, gUnlinearX.texture);
            glUniform1i(gUnlinearAxis, 1);
            glUniform1f(gUnlinearOrigin, originY);
            glUniform1f(gUnlinearSize, mapY.size);
            glUniform1i(gUnlinearGame, gameHeight);
            draw(gUnlinearXY.fbo, gameWidth, gameHeight);
            // Once per game (a picture with enough edges), the GPU's result against the CPU's.
            if (gGpuTrust == 0 && gGpuTrustWait-- <= 0) {
                gGpuTrust = verifyUnlinear(place, originX, originY, mapX, mapY, gameWidth, gameHeight);
                gGpuTrustWait = 30;
            }
            if (gGpuTrust >= 0) {
                // Only what the screen confirms is kept.
                glUseProgram(gCheck);
                glBindTexture(GL_TEXTURE_2D, gScreen.texture);
                glActiveTexture(GL_TEXTURE1);
                glBindTexture(GL_TEXTURE_2D, gUnlinearXY.texture);
                glActiveTexture(GL_TEXTURE0);
                glUniform2f(gCheckOrigin, originX, originY);
                glUniform2f(gCheckStep, mapX.size / static_cast<float>(gameWidth),
                            mapY.size / static_cast<float>(gameHeight));
                draw(gNativeFrame.fbo, gameWidth, gameHeight);
                rebuilt = true;
            }
        }
        if (!rebuilt) {
            // Nearest-neighbour engines: exact. Bilinear ones on a GPU that failed the check: the
            // screen pixel nearest each game pixel, never sharper than the engine's own picture,
            // and never worse.
            glUseProgram(gNative);
            glBindTexture(GL_TEXTURE_2D, gScreen.texture);
            glUniform2f(gNativeOrigin, originX, originY);
            glUniform2f(gNativeScale, mapX.size / static_cast<float>(gameWidth),
                        mapY.size / static_cast<float>(gameHeight));
            draw(gNativeFrame.fbo, gameWidth, gameHeight);
        }
        // 3. The same rebuild as for engines that hand over their texture, over the measured
        //    picture.
        Frame frame;
        frame.texture = gNativeFrame.texture;
        frame.textureWidth = frame.width = gameWidth;
        frame.textureHeight = frame.height = gameHeight;
        frame.flipY = true;  // first row is the bottom of the picture
        drawResult(frame, place);
    }
    state.restore();
    return true;
}

void onContextCreated() {
    // The old context and its objects are gone with it.
    gAvailable = -1;
    gCopy = gDiff = gEasu = gRcas = gBlit = gNative = gUnlinear = gCheck = 0;
    gVao = gSampler = 0;
    for (DiffQuery& slot : gDiffQueries) slot = DiffQuery();
    gTimerQueries[0] = gTimerQueries[1] = 0;
    gTimerPending[0] = gTimerPending[1] = false;
    gInput[0] = gInput[1] = Image();
    gDiffTarget = gUp = gDisplay = gScreen = gUnlinearX = gUnlinearXY = gNativeFrame = Image();
    gCalibration = kirei_screen_fit::Calibrator();
    gGpuTrust = 0;
    gGpuTrustWait = 0;
    gScreenModel.store(kirei_screen_fit::kUnknown);
    gA4kState = -1;
    for (Cnn* cnn : {&gCnnS, &gCnnM}) {
        cnn->state = -1;
        for (GLuint& program : cnn->programs) program = 0;
    }
    gOrient = gDepthToSpace = gDown = 0;
    gA4kMain = gA4kOut = Image();
    for (Image& layer : gA4kLayer) layer = Image();
    gResultTier = -1;
    gHot = 0;
    gFrame = Frame();
    gTracked = false;
    gReady = false;
}

void releaseIdle() {
    gReady = false;
    if (gAvailable != 1 || (gInput[0].texture == 0 && gDisplay.texture == 0 && gScreen.texture == 0)) return;
    releaseAll();
    __android_log_print(ANDROID_LOG_INFO, kTag, "released textures");
}

}  // namespace kirei_upscale
