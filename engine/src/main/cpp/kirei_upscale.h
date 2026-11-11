#pragma once

// KireiBox super resolution: the game's own frame texture is rebuilt at 2× (or twice, 4×) by the
// VN-SR network (third_party/vnsr, MIT), filtered down to the size the picture has on screen, and
// swapped in for the engine texture only inside the engine's own draw call of the game picture.
// Everything the engine draws afterwards (virtual mouse cursor, native menus, its own UI) lands
// on top as usual, and frames the engine presents itself (TVPDrawSceneOnce) carry the result too.
//
// Change detection never stalls the CPU: each frame's copy is compared on the GPU and the answer
// is read one or two frames later. While the picture keeps changing the network runs every frame.
// Everything except setMode() runs on the GL thread.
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

// GL thread, once per presented frame: where the game picture is now (texture == 0: none).
void setGameFrame(const Frame& frame);

// GL thread, after each swap of the engine: the next draw of the game picture starts a new frame.
void endFrame();

// GL thread, inside an engine draw call, before it reaches the driver. Returns the texture to
// bind on unit 0 in place of the engine's game texture for this one call, or 0 to leave it.
unsigned int substituteForDraw();

// The engine texture the substitute replaces (to bind back after the call).
unsigned int gameTexture();

// GL thread: the engine's own binding calls, followed so no draw needs a glGet.
void noteActiveTexture(unsigned int unit);
void noteBindTexture(unsigned int target, unsigned int texture);
void noteBindFramebuffer(unsigned int target, unsigned int framebuffer);

// GL thread, while disabled: frees the textures of an earlier run.
void releaseIdle();

// GL thread: a new context was created; forget objects of the old one without deleting them.
void onContextCreated();

// 1 = available, 0 = not available, -1 = not checked yet.
int availability();

// Average GPU time of the network in milliseconds over recent runs, or -1 when unknown.
float averageGpuMs();

}  // namespace kirei_upscale
