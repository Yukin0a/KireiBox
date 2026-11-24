package com.yuki.engine.vn;

import android.util.Log;

import com.yuri.onscripter.ONScripter;

import java.io.File;

/**
 * RealLive, AVG32 and UK2 games (VisualArt's engines) through siglus_rs's game_launcher, which
 * ships in libsiglus.so. The launcher detects which of the three a folder is; each step renders a
 * frame in software that the bridge copies into the window. Text uses the device's CJK font.
 */
public final class FramebufferVnActivity extends VnGameActivity {
    /** Engine name for the menu ("RealLive", "AVG32", "UK2"). */
    public static final String EXTRA_ENGINE_LABEL = "fb_engine_label";
    /** Text encoding: "auto" (default), "sjis", "gbk", "big5", "utf8" ... */
    public static final String EXTRA_NLS = "fb_nls";
    private static final String TAG = "KireiFbVn";

    @Override
    protected int engineKind() {
        return VnNative.KIND_FRAMEBUFFER;
    }

    @Override
    protected String engineLabel() {
        String label = getIntent().getStringExtra(EXTRA_ENGINE_LABEL);
        return label == null || label.isEmpty() ? "RealLive" : label;
    }

    @Override
    protected String failureMessage() {
        return "没有找到 Gameexe.ini / SEEN.TXT，无法启动这个游戏";
    }

    @Override
    protected String prepareGame(String gameRoot) {
        File font = ONScripter.systemCjkFont();
        if (font != null && !VnNative.nativeAddFontFile(font.getAbsolutePath())) {
            Log.w(TAG, "font not taken: " + font);
        }
        return new File(gameRoot).isDirectory() ? gameRoot : null;
    }

    @Override
    protected String textEncoding() {
        String nls = getIntent().getStringExtra(EXTRA_NLS);
        return nls == null || nls.trim().isEmpty() ? "auto" : nls.trim();
    }
}
