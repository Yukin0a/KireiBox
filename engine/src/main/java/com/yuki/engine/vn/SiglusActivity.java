package com.yuki.engine.vn;

import android.system.Os;
import android.util.Log;

import java.io.File;
import java.util.Locale;

/**
 * SiglusEngine games through siglus_rs (libsiglus.so).
 *
 * Translation patches sometimes ship the translated scenes as {@code scene.chs} +
 * {@code Gameexe.chs} in the game root while the original data (g00, bgm, koe, mov ...) stays in
 * a sub folder such as {@code StartData/GameData/data}. The engine then opens that data folder and
 * layers the root over it the way Select.ini appends do (patched libsiglus reads the layering from
 * SIGLUS_APPEND_DIRS / SIGLUS_SCENE_FILE), so nothing is written into the game folder.
 */
public final class SiglusActivity extends VnGameActivity {
    /** Optional: which scene file of a translation patch to run (e.g. "scene.chj"). */
    public static final String EXTRA_SCENE = "siglus_scene";
    /**
     * When a translation patch was copied next to the original Scene.pck: true runs the original,
     * false (default) runs the patch's scene.chs/cht/chj.
     */
    public static final String EXTRA_PREFER_ORIGINAL = "siglus_prefer_original";
    private static final String TAG = "KireiSiglus";
    private static final String[] SCENE_NAMES = {"scene.pck"};
    private static final String[] LOCALIZED_SCENES = {"scene.chs", "scene.cht", "scene.chj"};
    private static final int DATA_SEARCH_DEPTH = 3;

    @Override
    protected int engineKind() {
        return VnNative.KIND_SIGLUS;
    }

    @Override
    protected String engineLabel() {
        return "Siglus";
    }

    @Override
    protected String failureMessage() {
        return "没有找到 Scene.pck，无法启动这个 Siglus 游戏";
    }

    @Override
    protected String prepareGame(String gameRoot) {
        File root = new File(gameRoot);
        try {
            Os.unsetenv("SIGLUS_APPEND_DIRS");
            Os.unsetenv("SIGLUS_SCENE_FILE");
            String scene = findChild(root, SCENE_NAMES);
            String requested = getIntent().getStringExtra(EXTRA_SCENE);
            String localized = requested != null && new File(root, requested).isFile()
                    ? requested
                    : findChild(root, LOCALIZED_SCENES);
            boolean preferOriginal = getIntent().getBooleanExtra(EXTRA_PREFER_ORIGINAL, false);
            if (scene != null && (localized == null || preferOriginal)) return root.getAbsolutePath();
            if (localized == null) return null;
            Os.setenv("SIGLUS_SCENE_FILE", localized, true);
            File data = findOriginalData(root, 0);
            if (data == null) {
                // Everything is in the root; only the scene name differs.
                return root.getAbsolutePath();
            }
            // Original data opens as the game; the patched root is searched first.
            Os.setenv("SIGLUS_APPEND_DIRS", root.getAbsolutePath() + "|", true);
            Log.i(TAG, "translation layout: " + localized + " over " + data);
            return data.getAbsolutePath();
        } catch (Exception error) {
            Log.w(TAG, "prepare failed", error);
            return root.getAbsolutePath();
        }
    }

    /** The original game's own folder below the root: it has Gameexe.dat and a g00 folder. */
    private static File findOriginalData(File dir, int depth) {
        if (depth > 0 && findChild(dir, new String[] {"gameexe.dat"}) != null
                && new File(dir, "g00").isDirectory()) {
            return dir;
        }
        if (depth >= DATA_SEARCH_DEPTH) return null;
        File[] children = dir.listFiles(File::isDirectory);
        if (children == null) return null;
        for (File child : children) {
            String name = child.getName().toLowerCase(Locale.ROOT);
            if (name.equals("g00") || name.equals("koe") || name.equals("bgm") || name.equals("mov")
                    || name.equals("savedata") || name.startsWith(".")) {
                continue;
            }
            File found = findOriginalData(child, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    /** The real (case as on disk) name of the first child matching one of {@code lowerNames}. */
    private static String findChild(File dir, String[] lowerNames) {
        String[] names = dir.list();
        if (names == null) return null;
        for (String wanted : lowerNames) {
            for (String name : names) {
                if (name.toLowerCase(Locale.ROOT).equals(wanted)) return name;
            }
        }
        return null;
    }
}
