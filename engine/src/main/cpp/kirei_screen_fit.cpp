#include "kirei_screen_fit.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace kirei_screen_fit {
namespace {

constexpr int kBlack = 8;          // letterbox bars are black; anything brighter is picture
constexpr int kEdgeSlack = 3;      // how far the engine's rounding may move an edge from a plain fit
constexpr int kStep = 4;           // a difference between neighbouring pixels worth looking at
constexpr long kEnough = 200;      // differences needed before saying anything
constexpr int kChain = 8;          // neighbours followed when undoing bilinear
constexpr int kLookEvery = 6;      // frames between looks at the screen
constexpr int kStableLooks = 6;    // looks without news before it stops looking
constexpr int kMaxLooks = 200;

int brightness(const unsigned char* p) {
    return std::max(p[0], std::max(p[1], p[2]));
}

int difference(const unsigned char* a, const unsigned char* b) {
    return std::max(std::abs(a[0] - b[0]), std::max(std::abs(a[1] - b[1]), std::abs(a[2] - b[2])));
}

}  // namespace

void undoLinear(const float* screen, int length, const AxisMap& map, int game, float* out) {
    const float step = map.size / static_cast<float>(game);  // screen pixels per game pixel
    // The screen pixel nearest game pixel i's center: its value, how much of the neighbour it
    // holds, and which neighbour.
    auto observe = [&](int i, float* weight, int* next) {
        const float center = map.origin + (static_cast<float>(i) + 0.5f) * step;
        const int s = std::min(length - 1, std::max(0, static_cast<int>(std::floor(center))));
        const float offset = (static_cast<float>(s) + 0.5f - map.origin) / step - 0.5f - static_cast<float>(i);
        *weight = std::fabs(offset);
        *next = i + (offset > 0.0f ? 1 : -1);
        if (*weight < 1.0e-4f || *next < 0 || *next >= game) {
            *weight = 0.0f;  // clamped to the edge: the sample is this pixel alone
            *next = i;
        }
        return screen[s];
    };
    for (int i = 0; i < game; ++i) {
        float values[kChain];
        float weights[kChain];
        int count = 0;
        int at = i;
        int previous = -1;
        float tail = 0.0f;
        for (;;) {
            float weight = 0.0f;
            int next = i;
            const float value = observe(at, &weight, &next);
            if (weight == 0.0f || count == kChain) {
                tail = value;  // exact, or far enough down the chain that its own sample will do
                break;
            }
            if (next == previous) {
                // Two pixels whose samples hold each other: two equations, two unknowns.
                const float w0 = weights[count - 1];
                const float det = 1.0f - weight - w0;
                tail = det > 0.2f ? ((1.0f - w0) * value - weight * values[count - 1]) / det : value;
                break;
            }
            values[count] = value;
            weights[count] = weight;
            ++count;
            previous = at;
            at = next;
        }
        float r = tail;
        for (int k = count - 1; k >= 0; --k) r = (values[k] - weights[k] * r) / (1.0f - weights[k]);
        out[i] = r;
    }
}

void Axis::reset(int surface, int fitStart, int fitLength, int game) {
    *this = Axis();
    surface_ = surface;
    fitStart_ = fitStart;
    fitLength_ = fitLength;
    game_ = game;
    if (fitStart <= 0 && fitLength >= surface) {  // fills the axis: no bars to measure
        first_ = 0;
        last_ = surface - 1;
    }
}

AxisMap Axis::nearestCandidate(int index) const {
    AxisMap map;
    map.origin = static_cast<float>(first_) + 0.125f * static_cast<float>(index / kNearestSizes - kNearestOrigins / 2);
    map.size = static_cast<float>(last_ - first_ + 1)
            + static_cast<float>(index % kNearestSizes - kNearestSizes / 2) / 3.0f;
    return map;
}

AxisMap Axis::linearCandidate(int index) const {
    AxisMap map;
    map.origin = static_cast<float>(first_) + 0.25f * static_cast<float>(index / kLinearSizes - kLinearOrigins / 2);
    map.size = static_cast<float>(last_ - first_ + 1 + index % kLinearSizes - kLinearSizes / 2);
    return map;
}

bool Axis::nearestRuledOut() const {
    if (changes_ < kEnough) return false;
    long best = interior_[0];
    for (long n : interior_) best = std::min(best, n);
    return best * 10 > changes_;
}

void Axis::measureEdges(const unsigned char* rgba, int stride) {
    int lo = -1;
    int hi = -1;
    for (int i = 0; i < surface_; ++i) {
        if (brightness(rgba + i * stride) > kBlack) {
            if (lo < 0) lo = i;
            hi = i;
        }
    }
    if (lo < 0) return;
    const int fitEnd = fitStart_ + fitLength_ - 1;
    // Only what the engine's rounding (or a stretched picture) can explain; a dark picture edge
    // reads too far in, so the outermost edge seen wins.
    int first = first_;
    int last = last_;
    if (std::abs(lo - fitStart_) <= kEdgeSlack || lo == 0) first = first < 0 ? lo : std::min(first, lo);
    if (std::abs(hi - fitEnd) <= kEdgeSlack || hi == surface_ - 1) last = std::max(last, hi);
    if (first != first_ || last != last_) {
        // Evidence was gathered against the old edges.
        changes_ = 0;
        std::fill(std::begin(interior_), std::end(interior_), 0L);
        std::fill(std::begin(linearError_), std::end(linearError_), 0.0);
        std::fill(std::begin(linearCount_), std::end(linearCount_), 0L);
        first_ = first;
        last_ = last;
    }
}

void Axis::addEvidence(const unsigned char* rgba, int stride) {
    std::vector<int> changed;
    for (int x = first_ + 1; x <= last_; ++x) {
        if (difference(rgba + x * stride, rgba + (x - 1) * stride) > kStep) changed.push_back(x);
    }
    if (changed.empty()) return;
    changes_ += static_cast<long>(changed.size());

    for (int k = 0; k < kNearestCandidates; ++k) {
        const AxisMap map = nearestCandidate(k);
        const float perScreen = static_cast<float>(game_) / map.size;
        // Nearest neighbour: a difference inside one game pixel cannot happen.
        auto pixelAt = [&](int x) {
            return static_cast<int>(std::floor((static_cast<float>(x) + 0.5f - map.origin) * perScreen));
        };
        for (int x : changed) {
            if (pixelAt(x) == pixelAt(x - 1)) ++interior_[k];
        }
    }
    if (!nearestRuledOut()) return;

    // Bilinear: undo it and see how well the result explains the line.
    std::vector<float> channel[3];
    for (int c = 0; c < 3; ++c) {
        channel[c].resize(static_cast<size_t>(surface_));
        for (int i = 0; i < surface_; ++i) channel[c][static_cast<size_t>(i)] = rgba[i * stride + c];
    }
    std::vector<float> game[3];
    for (auto& g : game) g.resize(static_cast<size_t>(game_));
    for (int k = 0; k < kLinearCandidates; ++k) {
        const AxisMap map = linearCandidate(k);
        if (map.size < static_cast<float>(game_)) continue;
        const float perScreen = static_cast<float>(game_) / map.size;
        for (int c = 0; c < 3; ++c) undoLinear(channel[c].data(), surface_, map, game_, game[c].data());
        double error = 0.0;
        for (int x : changed) {
            const float u = (static_cast<float>(x) + 0.5f - map.origin) * perScreen - 0.5f;
            const int k0 = static_cast<int>(std::floor(u));
            const float f = u - static_cast<float>(k0);
            const int a = std::min(game_ - 1, std::max(0, k0));
            const int b = std::min(game_ - 1, std::max(0, k0 + 1));
            for (int c = 0; c < 3; ++c) {
                const float predicted = (1.0f - f) * game[c][static_cast<size_t>(a)] + f * game[c][static_cast<size_t>(b)];
                const float e = predicted - channel[c][static_cast<size_t>(x)];
                error += static_cast<double>(e * e);
            }
        }
        linearError_[k] += error / 3.0;
        linearCount_[k] += static_cast<long>(changed.size());
    }
}

void Axis::addLine(const unsigned char* rgba, int stride) {
    measureEdges(rgba, stride);
    if (edgesKnown() && last_ - first_ + 1 >= game_) addEvidence(rgba, stride);
}

Model Axis::model(AxisMap* map) const {
    if (!edgesKnown() || changes_ < kEnough) return kUnknown;
    int nearest = 0;
    for (int k = 1; k < kNearestCandidates; ++k) {
        if (interior_[k] < interior_[nearest]) nearest = k;
    }
    // A few stray differences: an engine's map can fall between the candidates.
    if (interior_[nearest] * 15 <= changes_) {
        *map = nearestCandidate(nearest);
        return kNearest;
    }
    int linear = -1;
    for (int k = 0; k < kLinearCandidates; ++k) {
        if (linearCount_[k] >= kEnough
                && (linear < 0 || linearError_[k] / linearCount_[k] < linearError_[linear] / linearCount_[linear])) {
            linear = k;
        }
    }
    const double rms = linear < 0 ? -1.0 : std::sqrt(linearError_[linear] / linearCount_[linear]);
    if (rms >= 0.0 && rms < 4.0) {
        *map = linearCandidate(linear);
        return kLinear;
    }
    if (rms > 10.0 && nearestRuledOut()) return kOther;
    return kUnknown;
}

void Calibrator::reset(int surfaceW, int surfaceH, int gameW, int gameH, int fitX, int fitY, int fitW, int fitH) {
    *this = Calibrator();
    surfaceW_ = surfaceW;
    surfaceH_ = surfaceH;
    gameW_ = gameW;
    gameH_ = gameH;
    fitX_ = fitX;
    fitY_ = fitY;
    fitW_ = fitW;
    fitH_ = fitH;
    x_.reset(surfaceW, fitX, fitW, gameW);
    y_.reset(surfaceH, fitY, fitH, gameH);
}

bool Calibrator::matches(int surfaceW, int surfaceH, int gameW, int gameH) const {
    return surfaceW == surfaceW_ && surfaceH == surfaceH_ && gameW == gameW_ && gameH == gameH_;
}

bool Calibrator::wantsLook() {
    if (done_) return false;
    return frame_++ % kLookEvery == 0;
}

int Calibrator::rowAt(int index, int count) const {
    return fitY_ + fitH_ * (index + 1) / (count + 1);
}

int Calibrator::columnAt(int index, int count) const {
    return fitX_ + fitW_ * (index + 1) / (count + 1);
}

void Calibrator::addLook(const unsigned char* rows, int rowCount, const unsigned char* columns, int columnCount) {
    for (int r = 0; r < rowCount; ++r) x_.addLine(rows + static_cast<size_t>(r) * surfaceW_ * 4, 4);
    for (int c = 0; c < columnCount; ++c) y_.addLine(columns + static_cast<size_t>(c) * surfaceH_ * 4, 4);
    ++looks_;
    decide();
}

void Calibrator::decide() {
    AxisMap ax;
    AxisMap ay;
    const Model mx = x_.model(&ax);
    const Model my = y_.model(&ay);
    Model next = kUnknown;
    if (mx == my && (mx == kNearest || mx == kLinear)) {
        next = mx;
    } else if ((mx == kOther || my == kOther) && looks_ >= 3) {
        next = kOther;
    }
    const bool same = next == model_ && (next == kUnknown || next == kOther
            || (ax.origin == mapX_.origin && ax.size == mapX_.size && ay.origin == mapY_.origin && ay.size == mapY_.size));
    model_ = next;
    if (next == kNearest || next == kLinear) {
        mapX_ = ax;
        mapY_ = ay;
    }
    stable_ = same && next != kUnknown ? stable_ + 1 : 0;
    if (stable_ >= kStableLooks || looks_ >= kMaxLooks) done_ = true;
}

void Calibrator::box(int* x, int* y, int* w, int* h) const {
    *x = x_.edgesKnown() ? x_.first() : fitX_;
    *y = y_.edgesKnown() ? y_.first() : fitY_;
    *w = x_.edgesKnown() ? x_.last() - x_.first() + 1 : fitW_;
    *h = y_.edgesKnown() ? y_.last() - y_.first() + 1 : fitH_;
}

}  // namespace kirei_screen_fit
