package com.yuki.yukihub.overlay;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/**
 * One entry of a game's own menu (KRKR Window.menu), shown on the panel's game-menu page.
 * {@code path} holds the raw child indices from the menu root; the engine clicks by it.
 */
public final class KireiGameMenuItem {
    private static final Pattern ACCELERATOR = Pattern.compile("\\s*[(（]&[A-Za-z0-9][)）]");

    public final String title;
    public final boolean checked;
    public final boolean enabled;
    public final boolean radio;
    public final boolean separator;
    public final int[] path;
    public final List<KireiGameMenuItem> children;

    private KireiGameMenuItem(String title, boolean checked, boolean enabled, boolean radio,
                              boolean separator, int[] path, List<KireiGameMenuItem> children) {
        this.title = title;
        this.checked = checked;
        this.enabled = enabled;
        this.radio = radio;
        this.separator = separator;
        this.path = path;
        this.children = children;
    }

    public boolean hasChildren() {
        return !children.isEmpty();
    }

    /** Parses the engine bridge JSON; returns an empty list for "" and null for bad input. */
    public static List<KireiGameMenuItem> parse(String json) {
        if (json == null) return null;
        if (json.isEmpty()) return Collections.emptyList();
        try {
            return parseArray(new JSONArray(json), new int[0]);
        } catch (JSONException error) {
            return null;
        }
    }

    private static List<KireiGameMenuItem> parseArray(JSONArray array, int[] parentPath) throws JSONException {
        List<KireiGameMenuItem> items = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.getJSONObject(i);
            int[] path = new int[parentPath.length + 1];
            System.arraycopy(parentPath, 0, path, 0, parentPath.length);
            path[parentPath.length] = object.getInt("i");
            String raw = object.optString("t", "");
            boolean separator = "-".equals(raw);
            JSONArray sub = object.optJSONArray("s");
            List<KireiGameMenuItem> children = sub == null
                    ? Collections.emptyList()
                    : parseArray(sub, path);
            items.add(new KireiGameMenuItem(cleanTitle(raw), object.optInt("c") == 1,
                    object.optInt("e", 1) == 1, object.optInt("r") == 1, separator, path, children));
        }
        // No separator at the edges or twice in a row.
        for (int i = items.size() - 1; i >= 0; i--) {
            boolean edge = i == 0 || i == items.size() - 1;
            if (items.get(i).separator && (edge || items.get(i - 1).separator)) items.remove(i);
        }
        return items;
    }

    /** "ファイル(&F)" → "ファイル", "Save && Quit" → "Save & Quit". */
    static String cleanTitle(String raw) {
        String text = ACCELERATOR.matcher(raw).replaceAll("");
        StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&') {
                if (i + 1 < text.length() && text.charAt(i + 1) == '&') {
                    out.append('&');
                    i++;
                }
                continue;
            }
            out.append(c);
        }
        String result = out.toString().trim();
        return result.isEmpty() ? raw : result;
    }
}
