#pragma once

// KireiBox super resolution: the game's own frame texture is rebuilt at 2× (or twice, 4×) by the
// VN-SR network (third_party/vnsr, MIT) and drawn over the engine's scaled picture after each
// engine frame, before the swap. The network only runs when the game frame changed; otherwise
// the cached result is drawn again. Everything except setMode() runs on the GL thread.
namespace kirei_upscale {

enum Size : int {
    kSize2x = 0,  // 720p game -> 2560x1440 ("2K")
    kSize4x = 1,  // 720p game -> 5120x2880, shown at screen size ("4K")
};

/** The game picture as the engine holds it. */
struct Frame {
    unsigned int texture = 0;  // GL name of the engine texture with the game frame
    int textureWidth = 0;      // texture size in pixels (may be larger than the picture)
    int textureHeight = 0;
    int width = 0;             // the game picture's native size
    int height = 0;
    bool flipY = false;        // the texture's first row is the picture's bottom row
};

// Any thread. The next frame picks it up.
void setMode(bool enabled, int size);
bool enabled();

// GL thread, after the engine rendered a frame. Returns false when the pass cannot run on this
// context (no OpenGL ES 3 or no half-float render targets); the caller may report that once.
bool renderFrame(const Frame& frame);

// GL thread, while disabled: frees the textures of an earlier run.
void releaseIdle();

// GL thread: a new context was created; forget objects of the old one without deleting them.
void onContextCreated();

// 1 = available, 0 = not available, -1 = not checked yet.
int availability();

// Average GPU time of the network in milliseconds over recent runs, or -1 when unknown.
float averageGpuMs();

}  // namespace kirei_upscale
