#include "kirei_upscale.h"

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
constexpr int kUnits = 4;                // texture units a pass may bind
constexpr int kDiffSlots = 4;            // change queries in flight
constexpr int kHotFrames = 8;            // keep rebuilding this many frames after a change
// Share of the network's rebuilt detail added to the plain upscale. At full strength the small
// network turns the game's anti-aliased lines into hard pixel stairs (looks over-sharpened);
// about half keeps the cleaner edges without that.
constexpr float kDetailStrength = 0.5f;

// VN-SR C08 2x, GLES build, unmodified (third_party/vnsr). The text is mpv user-shader syntax;
// this file is the host that runs it.
constexpr const char kVnsrSource[] =
#include "vnsr_c08_x2.inc"
        ;

std::atomic<bool> gEnabled{false};
std::atomic<int> gSize{kSize2x};

// One triangle covering the viewport; no vertex buffers, so the engine's attribute state is never
// touched.
constexpr const char* kVertex = R"(#version 300 es
void main() {
    vec2 p = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
)";

// Engine texture -> our own copy of the picture, rows in the texture's own order, so the result
// can stand in for the engine texture without any flip.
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

// Network result -> the size the picture has on screen, one axis per pass. Mitchell-Netravali
// (B = C = 1/3) stretched by the scale factor: an anti-aliased downscale with only a faint
// negative lobe, so it adds no halos of its own on top of the network (Lanczos rang visibly).
constexpr const char* kResample = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform float uScale;      // source texels per target pixel along this axis
uniform int uLength;       // source size along this axis
uniform bool uHorizontal;
uniform bool uClamp;
out vec4 outColor;
float mitchell(float x) {
    x = abs(x);
    if (x >= 2.0) return 0.0;
    float x2 = x * x;
    float x3 = x2 * x;
    if (x < 1.0) return (7.0 * x3 - 12.0 * x2 + 16.0 / 3.0) / 6.0;
    return (-7.0 / 3.0 * x3 + 12.0 * x2 - 20.0 * x + 32.0 / 3.0) / 6.0;
}
void main() {
    ivec2 o = ivec2(gl_FragCoord.xy);
    float c = (float(uHorizontal ? o.x : o.y) + 0.5) * uScale - 0.5;
    float stretch = max(uScale, 1.0);
    float radius = 2.0 * stretch;
    int first = int(floor(c - radius)) + 1;
    int last = int(floor(c + radius));
    vec4 sum = vec4(0.0);
    float weights = 0.0;
    for (int i = first; i <= last; ++i) {
        float w = mitchell((float(i) - c) / stretch);
        int at = clamp(i, 0, uLength - 1);
        sum += w * texelFetch(uSrc, uHorizontal ? ivec2(at, o.y) : ivec2(o.x, at), 0);
        weights += w;
    }
    vec4 color = sum / weights;
    outColor = uClamp ? clamp(color, 0.0, 1.0) : color;
}
)";

// Display texture -> screen, one texel per pixel. Screen rows go up; flip when the texture's first
// row is the top of the picture.
constexpr const char* kBlit = R"(#version 300 es
precision highp float;
uniform highp sampler2D uSrc;
uniform ivec2 uOrigin;
uniform int uHeight;
uniform bool uFlip;
out vec4 outColor;
void main() {
    ivec2 p = ivec2(gl_FragCoord.xy) - uOrigin;
    if (uFlip) p.y = uHeight - 1 - p.y;
    outColor = texelFetch(uSrc, p, 0);
}
)";

struct Pass {
    std::string save;                 // "MAIN" = the 2x output
    std::vector<std::string> binds;
    std::string body;
    bool output = false;
    int lastUse = -1;                 // last pass that reads `save`
    GLuint program = 0;
    GLint outPt = -1;
    GLint strength = -1;              // output pass: share of the rebuilt detail
    std::vector<GLint> sizeLoc;
    std::vector<GLint> ptLoc;
};

struct Target {
    GLuint texture = 0;
    GLuint fbo = 0;
    int width = 0;
    int height = 0;
    bool busy = false;
};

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
std::vector<Pass> gPasses;
GLuint gCopy = 0;
GLuint gDiff = 0;
GLuint gResample = 0;
GLint gResampleScale = -1;
GLint gResampleLength = -1;
GLint gResampleHorizontal = -1;
GLint gResampleClamp = -1;
GLuint gBlit = 0;
GLint gBlitOrigin = -1;
GLint gBlitHeight = -1;
GLint gBlitFlip = -1;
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

std::vector<Target> gPool;  // RGBA16F network features, reused by size
Image gInput[2];            // copies of the game frame: [gReference] fed the last network run
int gReference = 0;
unsigned gGeneration = 1;   // bumps with every network run
Image gDiffTarget;          // R8; only its query matters
Image gOut2;                // 2x result, RGBA8
Image gOut4;                // 4x result, RGBA8
Image gDisplay;             // result at screen size
Image gResampleTmp;         // RGBA16F, screen width x result height: between the two resample passes
int gResultSize = -1;       // size the display texture was built from, -1 = none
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

bool directive(const std::string& line, const char* name, std::string* value) {
    const size_t n = std::strlen(name);
    if (line.compare(0, n, name) != 0) return false;
    if (value != nullptr) {
        size_t begin = n;
        while (begin < line.size() && line[begin] == ' ') ++begin;
        size_t end = line.size();
        while (end > begin && (line[end - 1] == ' ' || line[end - 1] == '\r')) --end;
        *value = line.substr(begin, end - begin);
    }
    return true;
}

// Splits the mpv user shader into passes. Only what VN-SR uses matters: every intermediate has
// the input's size and four channels, and the pass saving MAIN writes the 2x result.
bool parsePasses() {
    gPasses.clear();
    const std::string source(kVnsrSource);
    size_t at = 0;
    while (at < source.size()) {
        size_t end = source.find('\n', at);
        if (end == std::string::npos) end = source.size();
        const std::string line = source.substr(at, end - at);
        at = end + 1;
        std::string value;
        if (directive(line, "//!DESC", nullptr)) {
            gPasses.emplace_back();
        } else if (gPasses.empty()) {
            continue;
        } else if (directive(line, "//!BIND", &value)) {
            gPasses.back().binds.push_back(value);
        } else if (directive(line, "//!SAVE", &value)) {
            gPasses.back().save = value;
            gPasses.back().output = value == "MAIN";
        } else if (!directive(line, "//!", nullptr)) {
            gPasses.back().body += line;
            gPasses.back().body += '\n';
        }
    }
    if (gPasses.empty() || !gPasses.back().output) return false;
    for (size_t i = 0; i < gPasses.size(); ++i) {
        if (gPasses[i].save.empty() || gPasses[i].binds.empty() || gPasses[i].binds.size() > kUnits) return false;
        if (gPasses[i].output != (i + 1 == gPasses.size())) return false;
        for (size_t j = i + 1; j < gPasses.size(); ++j) {
            for (const std::string& bind : gPasses[j].binds) {
                if (bind == gPasses[i].save) gPasses[i].lastUse = static_cast<int>(j);
            }
        }
    }
    return true;
}

// Feature passes run at mediump, as the network was built for half floats; the output pass needs
// highp for its pixel arithmetic at 2560 wide.
//
// Every feature pass reads its inputs only as `X_tex(X_pos+p*X_pt)` with whole-texel offsets p, on
// a target the size of X. Those reads become texelFetch at integer coordinates: on phones mediump
// is a real 16-bit float, which cannot address single texels of a 1280 (let alone 2560) wide
// texture, and the network then read neighbouring cells -- a coarse mosaic. Emulators run
// mediump at 32 bits and never showed it.
bool buildPass(Pass* pass) {
    std::string fs = "#version 300 es\n";
    fs += pass->output ? "precision highp float;\n" : "precision mediump float;\n";
    fs += "precision highp int;\n";
    fs += "uniform highp vec2 kirei_out_pt;\nout vec4 kirei_color;\n";
    std::string body = pass->body;
    for (const std::string& name : pass->binds) {
        fs += "uniform " + std::string(pass->output ? "highp" : "mediump") + " sampler2D kirei_" + name + ";\n";
        fs += "uniform highp vec2 " + name + "_size;\n";
        fs += "uniform highp vec2 " + name + "_pt;\n";
        fs += "#define " + name + "_tex(p) texture(kirei_" + name + ", (p))\n";
        fs += "#define " + name + "_pos (gl_FragCoord.xy * kirei_out_pt)\n";
        fs += "vec4 kirei_fetch_" + name + "(vec2 p) {\n"
              "    highp ivec2 at = ivec2(gl_FragCoord.xy) + ivec2(p);\n"
              "    return texelFetch(kirei_" + name + ", clamp(at, ivec2(0), textureSize(kirei_" + name +
              ", 0) - 1), 0);\n}\n";
        const std::string read = name + "_tex(" + name + "_pos+p*" + name + "_pt)";
        const std::string fetch = "kirei_fetch_" + name + "(p)";
        for (size_t at = body.find(read); at != std::string::npos; at = body.find(read, at + fetch.size())) {
            body.replace(at, read.size(), fetch);
        }
    }
    if (pass->output) {
        // The output pass adds the network's residual to a bilinear upscale; scale that residual.
        const std::string add = "+residual";
        const size_t at = body.find(add);
        if (at == std::string::npos) {
            __android_log_print(ANDROID_LOG_ERROR, kTag, "VN-SR output pass has no residual to scale");
            return false;
        }
        body.replace(at, add.size(), "+residual*kirei_strength");
        fs += "uniform highp float kirei_strength;\n";
    }
    if (!pass->output && body.find("_pos") != std::string::npos) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "VN-SR pass reads at a position it cannot fetch exactly");
        return false;
    }
    fs += body;
    fs += "void main() { kirei_color = hook(); }\n";
    pass->program = link(fs);
    if (pass->program == 0) return false;
    glUseProgram(pass->program);
    pass->outPt = glGetUniformLocation(pass->program, "kirei_out_pt");
    pass->strength = glGetUniformLocation(pass->program, "kirei_strength");
    for (size_t i = 0; i < pass->binds.size(); ++i) {
        const std::string& name = pass->binds[i];
        glUniform1i(glGetUniformLocation(pass->program, ("kirei_" + name).c_str()), static_cast<GLint>(i));
        pass->sizeLoc.push_back(glGetUniformLocation(pass->program, (name + "_size").c_str()));
        pass->ptLoc.push_back(glGetUniformLocation(pass->program, (name + "_pt").c_str()));
    }
    return true;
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
    if (!hasExtension("GL_EXT_color_buffer_half_float") && !hasExtension("GL_EXT_color_buffer_float")) {
        __android_log_print(ANDROID_LOG_WARN, kTag, "super resolution needs half-float render targets");
        return false;
    }
    if (!parsePasses()) {
        __android_log_print(ANDROID_LOG_ERROR, kTag, "VN-SR shader not understood");
        return false;
    }
    for (Pass& pass : gPasses) {
        if (!buildPass(&pass)) return false;
    }
    gCopy = link(kCopy);
    gDiff = link(kDiff);
    gResample = link(kResample);
    gBlit = link(kBlit);
    if (gCopy == 0 || gDiff == 0 || gResample == 0 || gBlit == 0) return false;
    glUseProgram(gBlit);
    glUniform1i(glGetUniformLocation(gBlit, "uSrc"), 0);
    gBlitOrigin = glGetUniformLocation(gBlit, "uOrigin");
    gBlitHeight = glGetUniformLocation(gBlit, "uHeight");
    gBlitFlip = glGetUniformLocation(gBlit, "uFlip");
    glUseProgram(gCopy);
    glUniform1i(glGetUniformLocation(gCopy, "uSrc"), 0);
    glUseProgram(gDiff);
    glUniform1i(glGetUniformLocation(gDiff, "uCur"), 0);
    glUniform1i(glGetUniformLocation(gDiff, "uPrev"), 1);
    glUseProgram(gResample);
    glUniform1i(glGetUniformLocation(gResample, "uSrc"), 0);
    gResampleScale = glGetUniformLocation(gResample, "uScale");
    gResampleLength = glGetUniformLocation(gResample, "uLength");
    gResampleHorizontal = glGetUniformLocation(gResample, "uHorizontal");
    gResampleClamp = glGetUniformLocation(gResample, "uClamp");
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
    __android_log_print(ANDROID_LOG_INFO, kTag, "VN-SR ready on %s: %zu passes, timer=%d", version,
                        gPasses.size(), gTimer ? 1 : 0);
    return true;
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

int acquire(int width, int height) {
    for (size_t i = 0; i < gPool.size(); ++i) {
        Target& target = gPool[i];
        if (!target.busy && target.width == width && target.height == height) {
            target.busy = true;
            return static_cast<int>(i);
        }
    }
    Target target;
    target.width = width;
    target.height = height;
    const bool made = makeTexture(&target.texture, &target.fbo, GL_RGBA16F, width, height, GL_NEAREST);
    target.busy = true;
    gPool.push_back(target);  // kept even when unusable, so releasePool() deletes it
    return made ? static_cast<int>(gPool.size() - 1) : -1;
}

void releasePool() {
    for (Target& target : gPool) {
        glDeleteFramebuffers(1, &target.fbo);
        glDeleteTextures(1, &target.texture);
    }
    gPool.clear();
}

void forgetQueries() {
    for (DiffQuery& slot : gDiffQueries) slot.pending = false;
}

void releaseAll() {
    releasePool();
    deleteImage(&gInput[0]);
    deleteImage(&gInput[1]);
    deleteImage(&gDiffTarget);
    deleteImage(&gOut2);
    deleteImage(&gOut4);
    deleteImage(&gDisplay);
    deleteImage(&gResampleTmp);
    gResultSize = -1;
    gHot = 0;
    forgetQueries();
}

void draw(GLuint fbo, int width, int height) {
    glBindFramebuffer(GL_DRAW_FRAMEBUFFER, fbo);
    glViewport(0, 0, width, height);
    glDrawArrays(GL_TRIANGLES, 0, 3);
}

// One 2x network run: `input` (linear-filtered) -> `output`, twice its size.
bool runNetwork(const Image& input, const Image& output) {
    const int width = input.width;
    const int height = input.height;
    const float w = static_cast<float>(width);
    const float h = static_cast<float>(height);
    std::vector<int> savedAt(gPasses.size(), -1);  // pool index holding each pass's result
    for (Target& target : gPool) target.busy = false;
    for (size_t p = 0; p < gPasses.size(); ++p) {
        const Pass& pass = gPasses[p];
        // The target first: creating one binds it to unit 0, which must not displace an input
        // bound below (the pass would then read its own output).
        int index = -1;
        if (!pass.output) {
            index = acquire(width, height);
            if (index < 0) return false;
            savedAt[p] = index;
        }
        glUseProgram(pass.program);
        for (size_t b = 0; b < pass.binds.size(); ++b) {
            const std::string& name = pass.binds[b];
            GLuint texture = 0;
            if (name == "MAIN") {
                texture = input.texture;
            } else {
                for (size_t q = 0; q < p; ++q) {
                    if (gPasses[q].save == name && savedAt[q] >= 0) texture = gPool[static_cast<size_t>(savedAt[q])].texture;
                }
            }
            if (texture == 0) return false;
            glActiveTexture(GL_TEXTURE0 + static_cast<GLenum>(b));
            glBindTexture(GL_TEXTURE_2D, texture);
            glUniform2f(pass.sizeLoc[b], w, h);
            glUniform2f(pass.ptLoc[b], 1.0f / w, 1.0f / h);
        }
        glActiveTexture(GL_TEXTURE0);
        if (pass.output) {
            glUniform2f(pass.outPt, 1.0f / static_cast<float>(output.width), 1.0f / static_cast<float>(output.height));
            glUniform1f(pass.strength, kDetailStrength);
            draw(output.fbo, output.width, output.height);
        } else {
            glUniform2f(pass.outPt, 1.0f / w, 1.0f / h);
            draw(gPool[static_cast<size_t>(index)].fbo, width, height);
        }
        // Hand back what no later pass reads.
        for (size_t q = 0; q <= p; ++q) {
            if (savedAt[q] >= 0 && gPasses[q].lastUse <= static_cast<int>(p)) {
                gPool[static_cast<size_t>(savedAt[q])].busy = false;
                savedAt[q] = -1;
            }
        }
    }
    return true;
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

/** Network result -> gDisplay (width x height): horizontal pass, then vertical. */
bool resample(const Image& result, int width, int height) {
    if (!ensureImage(&gResampleTmp, GL_RGBA16F, width, result.height, GL_NEAREST)) return false;
    glUseProgram(gResample);
    glBindTexture(GL_TEXTURE_2D, result.texture);
    glUniform1f(gResampleScale, static_cast<float>(result.width) / static_cast<float>(width));
    glUniform1i(gResampleLength, result.width);
    glUniform1i(gResampleHorizontal, 1);
    glUniform1i(gResampleClamp, 0);
    draw(gResampleTmp.fbo, width, result.height);
    glBindTexture(GL_TEXTURE_2D, gResampleTmp.texture);
    glUniform1f(gResampleScale, static_cast<float>(result.height) / static_cast<float>(height));
    glUniform1i(gResampleLength, result.height);
    glUniform1i(gResampleHorizontal, 0);
    glUniform1i(gResampleClamp, 1);
    draw(gDisplay.fbo, width, height);
    return true;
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

/**
 * Brings the display texture (the result filtered down to exactly the on-screen size) up to date
 * with the engine texture of this frame. Runs once per frame, inside the caller's saved state.
 * True: the display texture is usable.
 */
bool prepare(const Frame& frame, const Placement& place) {
    const int size = gSize.load();
    const int w = frame.width;
    const int h = frame.height;

    if (gInput[0].texture != 0 && (gInput[0].width != w || gInput[0].height != h)) releaseAll();
    bool ok = ensureImage(&gInput[0], GL_RGBA8, w, h, GL_LINEAR)
            && ensureImage(&gInput[1], GL_RGBA8, w, h, GL_LINEAR)
            && ensureImage(&gDiffTarget, GL_R8, w, h, GL_NEAREST)
            && ensureImage(&gOut2, GL_RGBA8, 2 * w, 2 * h, GL_LINEAR);
    if (ok && size == kSize4x) {
        ok = ensureImage(&gOut4, GL_RGBA8, 4 * w, 4 * h, GL_LINEAR);
    } else if (ok && gOut4.texture != 0) {
        // Back to 2K: drop the 4K-sized buffers.
        deleteImage(&gOut4);
        releasePool();
    }
    if (ok && (gDisplay.width != place.width || gDisplay.height != place.height)) {
        gResultSize = -1;
        ok = ensureImage(&gDisplay, GL_RGBA8, place.width, place.height, GL_NEAREST);
    }

    if (ok) {
        // 1. Copy the game frame.
        const int current = 1 - gReference;
        glUseProgram(gCopy);
        glBindTexture(GL_TEXTURE_2D, frame.texture);
        glBindSampler(0, gSampler);
        draw(gInput[current].fbo, w, h);
        glBindSampler(0, 0);

        // 2. Rebuild when the size changed, a change was reported, or the picture is animating.
        //    The comparison for this frame is answered in a later one, so nothing waits here.
        bool run = gResultSize != size || gHot > 0;
        if (pollChanges()) run = true;
        if (gResultSize >= 0) issueDiff(gInput[current], gInput[gReference]);

        // 3. Network, then down to screen size.
        if (run) {
            const int slot = gTimerNext;
            const bool timing = gTimer && !gTimerPending[slot];
            if (timing) glBeginQuery(kTimeElapsed, gTimerQueries[slot]);
            ok = runNetwork(gInput[current], gOut2);
            if (ok && size == kSize4x) ok = runNetwork(gOut2, gOut4);
            if (timing) {
                glEndQuery(kTimeElapsed);
                gTimerPending[slot] = true;
                gTimerNext = 1 - slot;
            }
            if (ok) {
                const Image& result = size == kSize4x ? gOut4 : gOut2;
                ok = resample(result, place.width, place.height);
            }
            gReference = current;
            ++gGeneration;
            gResultSize = ok ? size : -1;
            if (gHot > 0) --gHot;
            ++gRuns;
        }
        if (gTimer) {
            collectTimer(0);
            collectTimer(1);
        }
    }
    if (++gFrames % 600 == 0) {
        __android_log_print(ANDROID_LOG_INFO, kTag, "network ran in %d of the last 600 frames", gRuns);
        gRuns = 0;
    }
    if (!ok) {
        // Most likely out of memory for the 4K buffers: free everything and fall back to 2K.
        releaseAll();
        if (size == kSize4x) gSize.store(kSize2x);
        __android_log_print(ANDROID_LOG_WARN, kTag, "buffers failed at size=%d", size);
    }
    if (!gLoggedFrame && ok && gResultSize >= 0) {
        gLoggedFrame = true;
        __android_log_print(ANDROID_LOG_INFO, kTag,
                            "first frame: game %dx%d (texture %dx%d flip=%d) shown %dx%d at %d,%d size=%d",
                            w, h, frame.textureWidth, frame.textureHeight, frame.flipY ? 1 : 0,
                            place.width, place.height, place.x, place.y, size);
    }
    return ok && gResultSize >= 0;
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
    gSize.store(size == kSize4x ? kSize4x : kSize2x);
    gEnabled.store(enabled);
    __android_log_print(ANDROID_LOG_INFO, kTag, "mode: %s %s", enabled ? "on" : "off", size == kSize4x ? "4K" : "2K");
}

bool enabled() {
    return gEnabled.load();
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
    glDisable(GL_BLEND);
    glDisable(GL_SCISSOR_TEST);
    glDisable(GL_DEPTH_TEST);
    glDisable(GL_STENCIL_TEST);
    glDisable(GL_CULL_FACE);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    for (int i = 0; i < kUnits; ++i) glBindSampler(static_cast<GLuint>(i), 0);
    glBindVertexArray(gVao);
    glActiveTexture(GL_TEXTURE0);

    if (gPreparedFrame != gFrameId) {
        gPreparedFrame = gFrameId;
        gReady = prepare(frame, place);
    }
    if (gReady && gDisplay.width == place.width && gDisplay.height == place.height) {
        // Pixel for pixel onto the engine's picture: no second filtering pass.
        glUseProgram(gBlit);
        glBindTexture(GL_TEXTURE_2D, gDisplay.texture);
        glUniform2i(gBlitOrigin, place.x, place.y);
        glUniform1i(gBlitHeight, place.height);
        glUniform1i(gBlitFlip, frame.flipY ? 0 : 1);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, 0);
        glViewport(place.x, place.y, place.width, place.height);
        glDrawArrays(GL_TRIANGLES, 0, 3);
    }
    state.restore();
}

void onContextCreated() {
    // The old context and its objects are gone with it.
    gAvailable = -1;
    gPasses.clear();
    gCopy = gDiff = gResample = gBlit = 0;
    gVao = gSampler = 0;
    for (DiffQuery& slot : gDiffQueries) slot = DiffQuery();
    gTimerQueries[0] = gTimerQueries[1] = 0;
    gTimerPending[0] = gTimerPending[1] = false;
    gPool.clear();
    gInput[0] = gInput[1] = Image();
    gDiffTarget = gOut2 = gOut4 = gDisplay = gResampleTmp = Image();
    gResultSize = -1;
    gHot = 0;
    gFrame = Frame();
    gTracked = false;
    gReady = false;
}

void releaseIdle() {
    gReady = false;
    if (gAvailable != 1 || (gPool.empty() && gOut2.texture == 0 && gInput[0].texture == 0 && gDisplay.texture == 0)) return;
    releaseAll();
    __android_log_print(ANDROID_LOG_INFO, kTag, "released textures");
}

}  // namespace kirei_upscale
