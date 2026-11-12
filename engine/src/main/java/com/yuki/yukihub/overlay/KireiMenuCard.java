package com.yuki.yukihub.overlay;

/** One card of the card-table panel. Mutable so hosts can update labels and states in place. */
public final class KireiMenuCard {
    /** Card identities. The overlay handles UPSCALE, SCREENSHOT and SETTINGS itself. */
    public enum Id { GAME_MENU, UPSCALE, INPUT_MODE, SCREENSHOT, SETTINGS, EXIT, KEY }

    /** Icons hosts may switch a card to. */
    public static final int ICON_TOUCH = KireiIcons.TOUCH;
    public static final int ICON_MOUSE = KireiIcons.MOUSE;
    public static final int ICON_PLAY = KireiIcons.PLAY;
    public static final int ICON_LIST = KireiIcons.LIST;
    public static final int ICON_CHECK = KireiIcons.CHECK;
    public static final int ICON_NEXT = KireiIcons.CHEVRON;
    public static final int ICON_FAST = KireiIcons.FAST;
    public static final int ICON_ESCAPE = KireiIcons.ESCAPE;

    public final Id id;
    public String label;
    public int icon;
    /** Filled with the accent color (a feature that is switched on). */
    public boolean on;
    /** Red label and icon; reserved for exit. */
    public final boolean danger;
    /** Small corner tag such as "BETA", or null. */
    public final String badge;
    /** Tapping closes the panel before the action runs. */
    public final boolean closesPanel;
    /** For {@link Id#KEY} cards: the host's own key code. */
    public int code;

    public KireiMenuCard(Id id, String label, int icon, boolean danger, String badge, boolean closesPanel) {
        this.id = id;
        this.label = label;
        this.icon = icon;
        this.danger = danger;
        this.badge = badge;
        this.closesPanel = closesPanel;
    }

    /** A key on the host's key page (see {@link KireiMenuHost#keyCards()}). */
    public static KireiMenuCard key(String label, int icon, int code, boolean closesPanel) {
        KireiMenuCard card = new KireiMenuCard(Id.KEY, label, icon, false, null, closesPanel);
        card.code = code;
        return card;
    }

    /** The standard six-card layout; hosts adjust labels or states afterwards. */
    public static KireiMenuCard[] standardCards() {
        return new KireiMenuCard[] {
                new KireiMenuCard(Id.GAME_MENU, "游戏菜单", KireiIcons.LIST, false, null, true),
                new KireiMenuCard(Id.UPSCALE, "超分辨率", KireiIcons.SPARKLE, false, "BETA", false),
                new KireiMenuCard(Id.INPUT_MODE, "触屏模式", KireiIcons.TOUCH, false, null, true),
                new KireiMenuCard(Id.SCREENSHOT, "截图", KireiIcons.CAMERA, false, null, true),
                new KireiMenuCard(Id.SETTINGS, "画面与引擎", KireiIcons.SLIDERS, false, null, false),
                new KireiMenuCard(Id.EXIT, "退出", KireiIcons.EXIT, true, null, true),
        };
    }
}
