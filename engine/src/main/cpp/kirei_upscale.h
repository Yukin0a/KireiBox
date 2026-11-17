#pragma once

// KireiBox super resolution: the game's own frame texture (its native pixels) is rebuilt straight
// at the size the picture has on screen (edge-adaptive upscale after FSR 1 EASU, or an Anime4K
// network that doubles it for the high and anime tiers), sharpened after FSR 1 RCAS, and drawn
// pixel for pixel over the picture right after the engine's own draw call of it. Everything the engine draws afterwards (virtual mouse cursor, native menus, its own
// UI) lands on top as usual, and frames the engine presents itself (TVPDrawSceneOnce) carry it too.
//
// Change detection never stalls the CPU: each frame's copy is compared on the GPU and the answer
// is read one or two frames later; a still picture is not rebuilt.
// Everything except setMode() runs on the GL thread.
namespace kirei_upscale {

enum Tier : int {
    kTierClear = 0,  // edge-adaptive upscale + light sharpening; least GPU
    kTierHigh = 1,   // Anime4K CNN x2 S (4 convolutions trained on anime line art), fitted to the
                     // screen + a touch of sharpening; about the GPU the EWA filter it replaced took
    kTierAnime = 2,  // the same with Anime4K CNN x2 M (8 convolutions); most GPU.
                     // Both fall back to kTierClear where the network cannot run.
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
void setMode(bool enabled, int tier);
bool enabled();

// GL thread, once per presented frame: where the game picture is now (texture == 0: none).
void setGameFrame(const Frame& frame);

// GL thread, after each swap of the engine: the next draw of the game picture starts a new frame.
void endFrame();

// GL thread, inside an engine draw call: true when this call draws the game picture to the screen.
bool isGameDraw();

// GL thread, right after the engine drew the game picture: rebuilds the result when needed and
// draws it pixel for pixel over the picture, before the engine draws anything that goes on top.
void drawOverGame();

// GL thread: the engine's own binding calls, followed so no draw needs a glGet.
void noteActiveTexture(unsigned int unit);
void noteBindTexture(unsigned int target, unsigned int texture);
void noteBindFramebuffer(unsigned int target, unsigned int framebuffer);

// GL thread, right before an engine presents a frame whose picture is already on screen, scaled up
// from gameWidth x gameHeight (engines without an accessible game texture: ONScripter, Artemis).
// Learns where and how the engine put it there, rebuilds the game's pixels from the screen and
// draws the result over the picture; while disabled leaves the engine's picture alone and frees
// the textures. False: the device's graphics driver cannot run it.
bool drawOverScreen(int gameWidth, int gameHeight);

/**
 * Screen engines: how the engine scales its picture onto the screen, learnt from the screen
 * (kirei_screen_fit::Model). kOther: the game's pixels cannot be recovered; nothing is drawn.
 */
int screenModel();

// GL thread, while disabled: frees the textures of an earlier run.
void releaseIdle();

// GL thread: a new context was created; forget objects of the old one without deleting them.
void onContextCreated();

// 1 = available, 0 = not available, -1 = not checked yet.
int availability();

// Average GPU time of one rebuild in milliseconds over recent runs, or -1 when unknown.
float averageGpuMs();

}  // namespace kirei_upscale
