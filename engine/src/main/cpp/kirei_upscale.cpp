#include "kirei_upscale.h"

#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/log.h>

#include <atomic>
#include <cmath>
#include <cstdio>

namespace kirei_upscale {
namespace {

constexpr const char* kTag = "KireiUpscale";

std::atomic<bool> gEnabled{false};
std::atomic<int> gTier{kTierStandard};

// GL objects of the current context. Only touched on the GL thread.
int gAvailable = -1;
GLuint gEasu = 0;
GLuint gBicubic = 0;
GLuint gRcas = 0;
GLuint gVao = 0;
GLuint gCopyTex = 0;
GLuint gCopyFbo = 0;
GLuint gUpTex = 0;
GLuint gUpFbo = 0;
int gTargetW = 0;
int gTargetH = 0;
bool gLoggedFrame = false;

// One triangle covering the viewport; no vertex buffers, so the engine's attribute state is never
// touched.
constexpr const char* kVertex = R"(#version 300 es
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
)";

// Shared by both upscalers: the copied picture is the engine's bilinear upscale of the game
// frame, and bilinear interpolation passes through its samples, so reading it at the game's own
// pixel centers gives back the game's pixels.
constexpr const char* kSourceTap = R"(
uniform sampler2D uSrc;
uniform vec2 uSourceSize;
uniform vec2 uRatio;
out vec4 outColor;
vec3 tap(vec2 p) {
    p = clamp(p, vec2(0.0), uSourceSize - 1.0);
    return texture(uSrc, (p + 0.5) / uSourceSize).rgb;
}
)";

// Edge-adaptive upscale after AMD FidelityFX Super Resolution 1 EASU: a 12-tap Lanczos-like
// kernel stretched along the local edge direction, clamped to the nearest 2x2 to avoid ringing.
constexpr const char* kEasuBody = R"(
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
    vec2 pp = gl_FragCoord.xy * uRatio - 0.5;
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

// Catmull-Rom over the 4x4 neighbourhood, clamped to the nearest 2x2.
constexpr const char* kBicubicBody = R"(
vec4 weights(float x) {
    float x2 = x * x;
    float x3 = x2 * x;
    return vec4(-0.5 * x3 + x2 - 0.5 * x, 1.5 * x3 - 2.5 * x2 + 1.0,
                -1.5 * x3 + 2.0 * x2 + 0.5 * x, 0.5 * x3 - 0.5 * x2);
}

void main() {
    vec2 pp = gl_FragCoord.xy * uRatio - 0.5;
    vec2 fp = floor(pp);
    vec2 t = pp - fp;
    vec4 wx = weights(t.x);
    vec4 wy = weights(t.y);
    vec3 acc = vec3(0.0);
    for (int y = 0; y < 4; y++) {
        vec3 row = tap(fp + vec2(-1.0, float(y - 1))) * wx.x
                 + tap(fp + vec2(0.0, float(y - 1))) * wx.y
                 + tap(fp + vec2(1.0, float(y - 1))) * wx.z
                 + tap(fp + vec2(2.0, float(y - 1))) * wx.w;
        acc += row * wy[y];
    }
    vec3 f = tap(fp);
    vec3 g = tap(fp + vec2(1.0, 0.0));
    vec3 j = tap(fp + vec2(0.0, 1.0));
    vec3 k = tap(fp + vec2(1.0, 1.0));
    outColor = vec4(clamp(acc, min(min(f, g), min(j, k)), max(max(f, g), max(j, k))), 1.0);
}
)";

// Robust contrast-adaptive sharpening after FSR 1 RCAS: the sharpening lobe is limited so no
// channel leaves the range of its four neighbours.
constexpr const char* kRcas = R"(#version 300 es
precision highp float;
uniform sampler2D uSrc;
uniform vec2 uOrigin;
uniform ivec2 uMax;
uniform float uStrength;
uniform float uLimit;
out vec4 outColor;
vec3 px(ivec2 p) { return texelFetch(uSrc, clamp(p, ivec2(0), uMax), 0).rgb; }
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy - uOrigin);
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

GLuint compile(GLenum type, const char* const* parts, int count) {
    GLuint shader = glCreateShader(type);
    glShaderSource(shader, count, parts, nullptr);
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

GLuint link(const char* const* fragmentParts, int count) {
    const char* vertexParts[] = {kVertex};
    GLuint vs = compile(GL_VERTEX_SHADER, vertexParts, 1);
    GLuint fs = compile(GL_FRAGMENT_SHADER, fragmentParts, count);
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
    const char* header = "#version 300 es\nprecision highp float;\n";
    const char* easu[] = {header, kSourceTap, kEasuBody};
    const char* bicubic[] = {header, kSourceTap, kBicubicBody};
    const char* rcas[] = {kRcas};
    gEasu = link(easu, 3);
    gBicubic = link(bicubic, 3);
    gRcas = link(rcas, 1);
    if (gEasu == 0 || gBicubic == 0 || gRcas == 0) return false;
    glGenVertexArrays(1, &gVao);
    gAvailable = 1;
    __android_log_print(ANDROID_LOG_INFO, kTag, "super resolution ready on %s", version);
    return true;
}

void makeTarget(GLuint* texture, GLuint* framebuffer, int width, int height, GLint filter) {
    if (*texture == 0) glGenTextures(1, texture);
    if (*framebuffer == 0) glGenFramebuffers(1, framebuffer);
    glBindTexture(GL_TEXTURE_2D, *texture);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glBindFramebuffer(GL_FRAMEBUFFER, *framebuffer);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, *texture, 0);
}

/** Everything the pass changes, so the engine's cached GL state stays true. */
struct SavedState {
    GLint program = 0;
    GLint vao = 0;
    GLint activeTexture = GL_TEXTURE0;
    GLint texture0 = 0;
    GLint sampler0 = 0;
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
        glActiveTexture(GL_TEXTURE0);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &texture0);
        glGetIntegerv(GL_SAMPLER_BINDING, &sampler0);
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
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(texture0));
        glBindSampler(0, static_cast<GLuint>(sampler0));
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

void drawRcas(GLuint source, int width, int height, int originX, int originY, float strength, float limit) {
    glUseProgram(gRcas);
    glBindTexture(GL_TEXTURE_2D, source);
    glUniform1i(glGetUniformLocation(gRcas, "uSrc"), 0);
    glUniform2f(glGetUniformLocation(gRcas, "uOrigin"), static_cast<float>(originX), static_cast<float>(originY));
    glUniform2i(glGetUniformLocation(gRcas, "uMax"), width - 1, height - 1);
    glUniform1f(glGetUniformLocation(gRcas, "uStrength"), strength);
    glUniform1f(glGetUniformLocation(gRcas, "uLimit"), limit);
    glDrawArrays(GL_TRIANGLES, 0, 3);
}

}  // namespace

void setMode(bool enabled, int tier) {
    gTier.store(tier < kTierSharpen || tier > kTierQuality ? kTierStandard : tier);
    gEnabled.store(enabled);
}

int availability() {
    return gAvailable;
}

void onContextCreated() {
    // The old context and its objects are gone with it.
    gAvailable = -1;
    gEasu = gBicubic = gRcas = 0;
    gVao = 0;
    gCopyTex = gCopyFbo = gUpTex = gUpFbo = 0;
    gTargetW = gTargetH = 0;
}

bool renderFrame(int sourceWidth, int sourceHeight) {
    if (!gEnabled.load() || sourceWidth <= 0 || sourceHeight <= 0) return true;
    if (!initialize()) return false;
    EGLDisplay display = eglGetCurrentDisplay();
    EGLSurface surface = eglGetCurrentSurface(EGL_DRAW);
    EGLint surfaceW = 0;
    EGLint surfaceH = 0;
    if (display == EGL_NO_DISPLAY || surface == EGL_NO_SURFACE
            || !eglQuerySurface(display, surface, EGL_WIDTH, &surfaceW)
            || !eglQuerySurface(display, surface, EGL_HEIGHT, &surfaceH)
            || surfaceW <= 0 || surfaceH <= 0) {
        return true;
    }
    // The engine fits the game into the surface, keeping its aspect, centered.
    const float fit = std::fmin(static_cast<float>(surfaceW) / sourceWidth,
                                static_cast<float>(surfaceH) / sourceHeight);
    const int width = static_cast<int>(std::lround(sourceWidth * fit));
    const int height = static_cast<int>(std::lround(sourceHeight * fit));
    const int x = (surfaceW - width) / 2;
    const int y = (surfaceH - height) / 2;
    if (width < 16 || height < 16) return true;
    const int tier = gTier.load();
    const bool upscale = tier != kTierSharpen && fit >= 1.05f;

    SavedState state;
    state.save();
    glDisable(GL_BLEND);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glBindSampler(0, 0);
    glBindVertexArray(gVao);

    if (width != gTargetW || height != gTargetH) {
        makeTarget(&gCopyTex, &gCopyFbo, width, height, GL_LINEAR);
        makeTarget(&gUpTex, &gUpFbo, width, height, GL_NEAREST);
        gTargetW = width;
        gTargetH = height;
    }

    // 1. The engine's picture, as it is on screen.
    glBindFramebuffer(GL_READ_FRAMEBUFFER, 0);
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, gCopyFbo);
    glBlitFramebuffer(x, y, x + width, y + height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);

    GLuint sharpenSource = gCopyTex;
    // RCAS lobe: strength scales it, the limit caps it (FSR uses 0.1875).
    float strength = 1.0f;
    float limit = 0.22f;
    if (upscale) {
        // 2. Rebuild the game pixels and upscale them again with a better filter.
        GLuint program = tier == kTierStandard ? gBicubic : gEasu;
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, gUpFbo);
        glViewport(0, 0, width, height);
        glUseProgram(program);
        glBindTexture(GL_TEXTURE_2D, gCopyTex);
        glUniform1i(glGetUniformLocation(program, "uSrc"), 0);
        glUniform2f(glGetUniformLocation(program, "uSourceSize"),
                    static_cast<float>(sourceWidth), static_cast<float>(sourceHeight));
        glUniform2f(glGetUniformLocation(program, "uRatio"),
                    static_cast<float>(sourceWidth) / width, static_cast<float>(sourceHeight) / height);
        glDrawArrays(GL_TRIANGLES, 0, 3);
        sharpenSource = gUpTex;
        strength = tier == kTierStandard ? 0.7f : 1.0f;
        limit = tier == kTierStandard ? 0.1875f : (tier == kTierAnime ? 0.22f : 0.25f);
    }

    // 3. Sharpen back into the picture's place on screen.
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
    glViewport(x, y, width, height);
    drawRcas(sharpenSource, width, height, x, y, strength, limit);

    state.restore();
    if (!gLoggedFrame) {
        gLoggedFrame = true;
        __android_log_print(ANDROID_LOG_INFO, kTag, "first frame: game %dx%d shown %dx%d at %d,%d tier=%d upscale=%d err=0x%x",
                            sourceWidth, sourceHeight, width, height, x, y, tier, upscale ? 1 : 0, glGetError());
    }
    return true;
}

}  // namespace kirei_upscale
