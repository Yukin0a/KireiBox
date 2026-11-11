package com.yuki.yukihub.overlay;

/**
 * Black, white, gray and purple colors of the in-game menu, for the dark and light panel.
 * The floating button looks the same in both themes.
 */
final class KireiOverlayPalette {
    static final int ACCENT = 0xFF7F77DD;
    static final int ACCENT_LIGHT = 0xFFAFA9EC;
    static final int ACCENT_DEEP = 0xFF534AB7;
    static final int ACCENT_DARKEST = 0xFF3C3489;

    static final int FAB_FILL = 0x8C14141A;
    static final int FAB_STROKE = ACCENT;
    static final int FAB_OPEN_FILL = ACCENT;
    static final int FAB_OPEN_STROKE = ACCENT_LIGHT;
    static final int FAB_ICON = 0xFFFFFFFF;

    final boolean dark;
    /** Laid over the blurred game snapshot. */
    final int panelTint;
    /** Used instead when no snapshot could be taken. */
    final int panelSolid;
    final int panelStroke;
    final int text;
    final int subText;
    final int icon;
    final int cardFill;
    final int cardStroke;
    final int cardPressed;
    final int danger;
    final int badgeFill;
    final int badgeText;
    final int segmentFill;
    final int divider;
    final int toastFill;
    final int toastText;

    private KireiOverlayPalette(boolean dark) {
        this.dark = dark;
        if (dark) {
            panelTint = 0x8C141418;
            panelSolid = 0xEB18181E;
            panelStroke = 0x1FFFFFFF;
            text = 0xFFECECF1;
            subText = ACCENT_LIGHT;
            icon = 0xFFCECBF6;
            cardFill = 0x12FFFFFF;
            cardStroke = 0x1AFFFFFF;
            cardPressed = 0x24FFFFFF;
            danger = 0xFFF09595;
            badgeFill = ACCENT_DEEP;
            badgeText = 0xFFFFFFFF;
            segmentFill = 0x12FFFFFF;
            divider = 0x14FFFFFF;
            toastFill = 0xE618181E;
            toastText = 0xFFECECF1;
        } else {
            panelTint = 0xA6FAFAFC;
            panelSolid = 0xF5FAFAFC;
            panelStroke = 0x14000000;
            text = 0xFF1F1F24;
            subText = ACCENT_DEEP;
            icon = ACCENT_DEEP;
            cardFill = 0x0A000000;
            cardStroke = 0x12000000;
            cardPressed = 0x1A000000;
            danger = 0xFFA32D2D;
            badgeFill = ACCENT_DEEP;
            badgeText = 0xFFFFFFFF;
            segmentFill = 0x0D000000;
            divider = 0x14000000;
            toastFill = 0xF2FAFAFC;
            toastText = 0xFF1F1F24;
        }
    }

    static KireiOverlayPalette of(boolean dark) {
        return new KireiOverlayPalette(dark);
    }
}
