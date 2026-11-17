#pragma once

// Screen engines (ONScripter, Artemis) only show their game picture already scaled up on screen.
// Before super resolution can rebuild the game's own pixels from it, this learns from the screen
// itself how the engine put the picture there:
//  - where exactly: engines round the fitted rectangle their own way (ONScripter at 3200x1440 puts
//    an 800x600 game at x=639, 1921 wide, where a plain fit says x=640, 1920 wide), and a pixel off
//    makes every rebuilt pixel the wrong one;
//  - how: nearest neighbour (each game pixel a solid block), bilinear (every screen pixel a blend of
//    two game pixels per axis, which can be undone exactly), or something else (an engine's own
//    sharpening filter, text drawn at screen resolution) where the game's pixels cannot be
//    recovered and super resolution would only make the picture worse.
// Pure CPU code on a few rows and columns read off the screen; no GL here.
namespace kirei_screen_fit {

enum Model : int {
    kUnknown = 0,  // not enough picture seen yet
    kNearest = 1,
    kLinear = 2,
    kOther = 3,
};

/** How the engine maps one axis of the game picture onto the screen. */
struct AxisMap {
    float origin = 0.0f;  // screen coordinate of the picture's first edge (pixel edges are integers)
    float size = 0.0f;    // screen pixels the whole picture spans along the axis
};

/**
 * Maps tried around the measured edges: origin within half a pixel, size within a pixel. Nearest
 * neighbour is cheap to test and gets a fine grid (1/8 px x 1/3 px); bilinear, which has to be
 * undone per candidate, a coarse one (1/4 px x 1 px) and only once nearest is ruled out.
 */
constexpr int kNearestOrigins = 9;
constexpr int kNearestSizes = 7;
constexpr int kNearestCandidates = kNearestOrigins * kNearestSizes;
constexpr int kLinearOrigins = 5;
constexpr int kLinearSizes = 3;
constexpr int kLinearCandidates = kLinearOrigins * kLinearSizes;

class Axis {
public:
    void reset(int surface, int fitStart, int fitLength, int game);
    /** One line across the whole surface along this axis (stride: bytes between pixels). */
    void addLine(const unsigned char* rgba, int stride);
    bool edgesKnown() const { return first_ >= 0 && last_ >= 0; }
    int first() const { return first_; }
    int last() const { return last_; }
    /** Best mapping and model this axis supports so far. */
    Model model(AxisMap* map) const;

private:
    AxisMap nearestCandidate(int index) const;
    AxisMap linearCandidate(int index) const;
    bool nearestRuledOut() const;
    void measureEdges(const unsigned char* rgba, int stride);
    void addEvidence(const unsigned char* rgba, int stride);

    int surface_ = 0;
    int fitStart_ = 0;
    int fitLength_ = 0;
    int game_ = 0;
    int first_ = -1;
    int last_ = -1;
    long changes_ = 0;                // neighbouring screen pixels that differ
    long interior_[kNearestCandidates] = {};  // ... inside one game pixel (impossible with nearest)
    double linearError_[kLinearCandidates] = {};
    long linearCount_[kLinearCandidates] = {};
};

/**
 * Bilinear upscale of `game` samples onto the screen, undone: out[i] for each game pixel from the
 * screen samples along the axis. Each game pixel takes the screen pixel nearest its center, which
 * is a known blend of it and one neighbour; following that chain of neighbours a few steps (or to
 * a pair that sample each other, solved as two equations) gives the pixel back. Same math as the
 * GPU pass in kirei_upscale.cpp.
 */
void undoLinear(const float* screen, int length, const AxisMap& map, int game, float* out);

class Calibrator {
public:
    void reset(int surfaceW, int surfaceH, int gameW, int gameH, int fitX, int fitY, int fitW, int fitH);
    bool matches(int surfaceW, int surfaceH, int gameW, int gameH) const;
    /** Whether to look at the screen this frame; counts frames. */
    bool wantsLook();
    /** rows: count rows of surfaceW pixels; columns: count columns of surfaceH pixels (RGBA). */
    void addLook(const unsigned char* rows, int rowCount, const unsigned char* columns, int columnCount);
    /** Line positions to read: inside the fitted picture, spread over it. */
    int rowAt(int index, int count) const;
    int columnAt(int index, int count) const;

    Model model() const { return model_; }
    /** The picture on screen: integer box to copy, and the maps relative to the box. */
    void box(int* x, int* y, int* w, int* h) const;
    AxisMap mapX() const { return mapX_; }
    AxisMap mapY() const { return mapY_; }

private:
    void decide();

    int surfaceW_ = 0;
    int surfaceH_ = 0;
    int gameW_ = 0;
    int gameH_ = 0;
    int fitX_ = 0;
    int fitY_ = 0;
    int fitW_ = 0;
    int fitH_ = 0;
    Axis x_;
    Axis y_;
    Model model_ = kUnknown;
    AxisMap mapX_;
    AxisMap mapY_;
    int frame_ = 0;
    int looks_ = 0;
    int stable_ = 0;      // looks in a row that changed nothing
    bool done_ = false;
};

}  // namespace kirei_screen_fit
