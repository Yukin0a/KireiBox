package com.yuki.yukihub.overlay;

import android.graphics.Bitmap;
import android.view.SurfaceView;

import java.util.List;

/**
 * What one engine plugs into the shared in-game menu.
 *
 * The overlay owns the generic cards (super resolution, screenshot, menu settings); the host
 * answers the engine-specific ones (game menu, input mode, exit) and supplies the header data.
 * Every callback runs on the UI thread.
 */
public interface KireiMenuHost {
    /** Receives a game's own menu; see {@link #loadGameMenu}. */
    interface GameMenuCallback {
        void onGameMenu(List<KireiGameMenuItem> items);
    }

    /** Game title for the panel header. */
    String title();

    /** Second header line, e.g. "KRKR · 本次 12:05". Read once a second while the panel is open. */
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

    /**
     * Keys shown as a card grid when the game menu card is tapped (e.g. ONScripter's on-screen
     * keys), or null for none. Takes precedence over {@link #hasGameMenu()}.
     */
    default KireiMenuCard[] keyCards() {
        return null;
    }

    /** A key card was tapped. The panel has already started closing when {@code card.closesPanel}. */
    default void onKeyTapped(KireiMenuCard card) { }

    /** Super resolution was switched or its tier changed; engines apply it at the next frame. */
    default void onUpscaleChanged(boolean enabled, int tier) { }

    /** Average GPU time of the super resolution pass in ms, or -1 when unknown. Any thread. */
    default float upscaleGpuMs() { return -1f; }

    /**
     * True when the game menu card opens the game's own menu on the panel ({@link #loadGameMenu});
     * false sends the card to {@link #onCardTapped} instead.
     */
    default boolean hasGameMenu() {
        return false;
    }

    /**
     * Reads the game's own menu. Delivers the items, an empty list when the game has none, or null
     * when the engine showed its own menu instead.
     */
    default void loadGameMenu(GameMenuCallback callback) {
        callback.onGameMenu(null);
    }

    /** Clicks a game-menu entry; {@code done} runs on the UI thread afterwards. */
    default void clickGameMenuItem(KireiGameMenuItem item, Runnable done) {
        done.run();
    }
}
