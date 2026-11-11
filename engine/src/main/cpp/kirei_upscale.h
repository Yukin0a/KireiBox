#pragma once

// KireiBox super resolution: a GLES 3 pass over the engine's finished frame.
//
// The engine draws its game picture (sourceW × sourceH) bilinear-scaled and centered into the
// default framebuffer. After the engine's frame, and before the swap, this pass copies that
// picture region, rebuilds the native-resolution pixels by sampling it at the game's own pixel
// centers, upscales them again with an edge-adaptive filter and sharpens the result back into
// the same region. Everything runs on the thread that owns the GL context.
namespace kirei_upscale {

enum Tier : int {
    kTierSharpen = 0,   // contrast-adaptive sharpening only
    kTierStandard = 1,  // Catmull-Rom upscale + light sharpening
    kTierAnime = 2,     // edge-adaptive upscale + sharpening
    kTierQuality = 3,   // edge-adaptive upscale + strong sharpening
};

// Any thread. The next frame picks it up.
void setMode(bool enabled, int tier);

// GL thread, after the engine rendered a frame. Returns false when the pass is unavailable on
// this context (no OpenGL ES 3); the caller may report that once.
bool renderFrame(int sourceWidth, int sourceHeight);

// GL thread: a new context was created; forget objects of the old one without deleting them.
void onContextCreated();

// 1 = ES 3 available, 0 = not available, -1 = not checked yet.
int availability();

}  // namespace kirei_upscale
