package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;
import android.view.SurfaceView;

/**
 * What one engine plugs into the shared in-game menu.
 *
 * The overlay owns the generic cards (super resolution, screenshot, menu settings); the host
 * answers the engine-specific ones (game menu, input mode, exit) and supplies the header data.
 * Every callback runs on the UI thread.
 */
public interface KireiMenuHost {
    /** Game title for the panel header. */
    String title();

    /** Second header line, e.g. "KRKR · 本次 12 分钟". */
    String subtitle();

    /** Small cover for the header, or null. */
    Bitmap cover();

    /** The surface the game renders into; used for the panel blur and screenshots. May be null. */
    SurfaceView surface();

    /** Stable per-game key for remembered settings (button position, super resolution). */
    String gameKey();

    /** The six cards of the main page, in display order. */
    KireiMenuCard[] cards();

    /** A host card was tapped. The panel has already started closing when {@code card.closesPanel}. */
    void onCardTapped(KireiMenuCard card);

    /** Super resolution was switched or its tier changed; engines apply it at the next frame. */
    default void onUpscaleChanged(boolean enabled, int tier) { }
}
