package com.yuki.engine.vn;

import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;

/**
 * FVP (Favorite) games through rfvp (librfvp.so). The text encoding is Shift-JIS for original
 * games; Chinese patches re-encode the script (.hcb) as GBK, which is told apart by the bytes of
 * the script itself unless the launcher passes {@code fvp_nls}.
 */
public final class FvpActivity extends VnGameActivity {
    public static final String EXTRA_NLS = "fvp_nls";
    /** Render text at screen resolution (default true). */
    public static final String EXTRA_HIDPI_TEXT = "fvp_hidpi_text";
    /** Fall back to the system CJK font (default true). */
    public static final String EXTRA_SYSTEM_FONT = "fvp_system_font";
    private static final String TAG = "KireiFvp";
    private static final int SAMPLE_BYTES = 4 << 20;
    private static final String SYSTEM_CJK_FONT = "/system/fonts/NotoSansCJK-Regular.ttc";

    private String nls = "sjis";

    @Override
    protected int engineKind() {
        return VnNative.KIND_FVP;
    }

    @Override
    protected String engineLabel() {
        return "FVP";
    }

    @Override
    protected String failureMessage() {
        return "没有找到 .hcb 脚本，无法启动这个 FVP 游戏";
    }

    @Override
    protected String prepareGame(String gameRoot) {
        File root = new File(gameRoot);
        File script = findScript(root);
        if (script == null) return null;
        String requested = getIntent().getStringExtra(EXTRA_NLS);
        if (requested != null && !requested.trim().isEmpty() && !"auto".equalsIgnoreCase(requested.trim())) {
            nls = requested.trim().toLowerCase(Locale.ROOT);
        } else {
            nls = guessEncoding(script);
        }
        Log.i(TAG, "script " + script.getName() + " encoding " + nls);
        return root.getAbsolutePath();
    }

    @Override
    protected String textEncoding() {
        return nls;
    }

    @Override
    protected void onEngineCreated(long handle) {
        // Crisp text at screen resolution; the system CJK font covers glyphs the game font lacks.
        boolean hidpi = getIntent().getBooleanExtra(EXTRA_HIDPI_TEXT, true);
        boolean systemFont = getIntent().getBooleanExtra(EXTRA_SYSTEM_FONT, true);
        String font = systemFont && new File(SYSTEM_CJK_FONT).isFile() ? SYSTEM_CJK_FONT : null;
        VnNative.nativeConfigureText(handle, hidpi, systemFont, font);
    }

    private static File findScript(File root) {
        File[] files = root.listFiles();
        if (files == null) return null;
        File best = null;
        for (File file : files) {
            if (!file.isFile() || !file.getName().toLowerCase(Locale.ROOT).endsWith(".hcb")) continue;
            if (best == null || file.length() > best.length()) best = file;
        }
        return best;
    }

    /**
     * Japanese scripts are full of Shift-JIS hiragana (lead byte 0x82, trail 0x9F-0xF1); GBK
     * Chinese text is full of level-1 hanzi (lead 0xB0-0xD7, trail 0xA1-0xFE) and almost never
     * uses 0x82 as a lead byte.
     */
    static String guessEncoding(File script) {
        long hiragana = 0;
        long hanzi = 0;
        byte[] buffer = new byte[64 * 1024];
        int carry = -1;
        long total = 0;
        try (InputStream in = new FileInputStream(script)) {
            int n;
            while (total < SAMPLE_BYTES && (n = in.read(buffer)) > 0) {
                total += n;
                for (int i = 0; i < n; i++) {
                    int b = buffer[i] & 0xFF;
                    if (carry >= 0) {
                        if (carry == 0x82 && b >= 0x9F && b <= 0xF1) hiragana++;
                        if (carry >= 0xB0 && carry <= 0xD7 && b >= 0xA1 && b <= 0xFE) hanzi++;
                        carry = -1;
                        continue;
                    }
                    if (b >= 0x81) carry = b;
                }
            }
        } catch (IOException error) {
            return "sjis";
        }
        return hiragana * 4 < hanzi ? "gbk" : "sjis";
    }
}
