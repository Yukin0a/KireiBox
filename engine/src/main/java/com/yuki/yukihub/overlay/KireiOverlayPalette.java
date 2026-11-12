package com.yuki.yukihub.overlay;

/**
 * Black, white and gray colors of the in-game menu, for the dark and light panel. Purple is only
 * a small accent (the button ring while in use, the BETA tag); switched-on states are monochrome:
 * white on the dark panel, near-black on the light one.
 */
final class KireiOverlayPalette {
    static final int ACCENT = 0xFF7F77DD;
    static final int ACCENT_DEEP = 0xFF534AB7;

    static final int FAB_FILL = 0x9914141A;
    static final int FAB_STROKE = 0xB37F77DD;
    static final int FAB_ICON = 0xFFFFFFFF;
    /** Tucked away at the edge: no accent, just a faint gray glass dot. */
    static final int FAB_QUIET_FILL = 0x4D16161A;
    static final int FAB_QUIET_STROKE = 0x2EFFFFFF;
    static final int FAB_QUIET_ICON = 0xB3FFFFFF;
    static final int FAB_OPEN_FILL = 0xF5F4F4F6;
    static final int FAB_OPEN_STROKE = 0x33000000;
    static final int FAB_OPEN_ICON = 0xFF18181E;

    final boolean dark;
    /** Laid over the blurred game snapshot. */
    final int panelTint;
    /** Used until (or instead of) the snapshot. */
    final int panelSolid;
    final int panelStroke;
    final int text;
    final int subText;
    final int faintText;
    /** Live stats in the header: fine, high, critical. */
    final int statOk;
    final int statWarn;
    final int statHigh;
    final int icon;
    final int cardFill;
    final int cardStroke;
    final int cardPressed;
    /** Switched-on card, selected segment, switch track. */
    final int onFill;
    final int onText;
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
            panelTint = 0x9E121216;
            panelSolid = 0xF0161619;
            panelStroke = 0x1FFFFFFF;
            text = 0xFFF2F2F5;
            subText = 0xFFA4A4AE;
            faintText = 0xFF7C7C86;
            statOk = 0xFFFFFFFF;
            statWarn = 0xFFF5C451;
            statHigh = 0xFFF07A7A;
            icon = 0xFFE4E4EA;
            cardFill = 0x14FFFFFF;
            cardStroke = 0x14FFFFFF;
            cardPressed = 0x29FFFFFF;
            onFill = 0xFFF2F2F5;
            onText = 0xFF141418;
            danger = 0xFFF09595;
            badgeFill = ACCENT_DEEP;
            badgeText = 0xFFFFFFFF;
            segmentFill = 0x14FFFFFF;
            divider = 0x17FFFFFF;
            toastFill = 0xEB18181E;
            toastText = 0xFFF2F2F5;
        } else {
            panelTint = 0xB3F7F7F9;
            panelSolid = 0xF7F7F7F9;
            panelStroke = 0x14000000;
            text = 0xFF18181D;
            subText = 0xFF6A6A74;
            faintText = 0xFF8E8E98;
            statOk = 0xFF18181D;
            statWarn = 0xFFB7791F;
            statHigh = 0xFFD33A3A;
            icon = 0xFF2A2A31;
            cardFill = 0x0D000000;
            cardStroke = 0x0F000000;
            cardPressed = 0x1F000000;
            onFill = 0xFF1C1C21;
            onText = 0xFFF7F7F9;
            danger = 0xFFB0302F;
            badgeFill = ACCENT_DEEP;
            badgeText = 0xFFFFFFFF;
            segmentFill = 0x0F000000;
            divider = 0x14000000;
            toastFill = 0xF2F7F7F9;
            toastText = 0xFF18181D;
        }
    }

    static KireiOverlayPalette of(boolean dark) {
        return new KireiOverlayPalette(dark);
    }
}
