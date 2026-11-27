package com.yuki.yukihub.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.MotionEvent;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.yuki.yukihub.guide.GuideClient;
import com.yuki.yukihub.guide.GuideFlow;
import com.yuki.yukihub.guide.GuideModel;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The walkthrough sheet of the in-game menu: every route of the game with its heroine's picture,
 * then, for the one picked, the choices that lead there as a top-down chart. When the library
 * matched the wrong work, the player searches NextMoe and picks the right one; that choice is
 * remembered for this game.
 *
 * Plain views on a solid sheet, sized like a phone screen even on wide displays, in the menu's
 * own black/white/gray palette.
 */
@SuppressLint("ViewConstructor")
final class KireiGuideSheet extends FrameLayout {
    interface Listener {
        /** Back from the route list: return to the menu. */
        void onGuideBack();

        /** The search field needs (or no longer needs) the keyboard, so the sheet's window must take focus. */
        void onGuideKeyboard(boolean wanted);
    }

    private static final String OTHER = "\u0000other";
    private static final int PAGE_STATUS = 0;
    private static final int PAGE_LIST = 1;
    private static final int PAGE_CHART = 2;
    private static final int PAGE_SEARCH = 3;
    private static final int PAGE_ENDINGS = 4;
    private static final int MAX_COUNTED = 6;
    private static final PathInterpolator EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);

    private final KireiOverlayPalette palette;
    private final KireiOverlayPrefs prefs;
    private final Listener listener;
    private final float dp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final GuideClient client;
    private final KireiGuideImages images;

    private final TextView title;
    private final TextView subtitle;
    private final LinearLayout sources;
    private final IconView searchButton;
    private final ScrollView scroll;
    private final LinearLayout content;

    private int page = PAGE_STATUS;
    private String autoNextmoe;
    private String autoRefs;
    private String loadedKey;
    private String gameTitle = "";
    private GuideClient.Result result;
    private int source;
    private String character;
    private String routeKey;
    private int loadToken;
    private int searchToken;
    private EditText searchField;
    private String lastQuery;
    private static final int PROGRESS_STEPS = 1000;
    private ProgressBar progressBar;
    private TextView progressLabel;
    /** Under the route grid: why some pictures did not load, when that happens. */
    private TextView imageNote;
    /** Direction of the next page change: 1 forward (slides in from the right), -1 back, 0 fade. */
    private int nextDirection;
    /** Each heroine's color, from her picture, by character key. */
    private final Map<String, Integer> accents = new HashMap<>();

    KireiGuideSheet(Context context, KireiOverlayPalette palette, KireiOverlayPrefs prefs, Listener listener) {
        super(context);
        this.palette = palette;
        this.prefs = prefs;
        this.listener = listener;
        this.dp = context.getResources().getDisplayMetrics().density;
        this.client = new GuideClient(context.getCacheDir());
        this.images = new KireiGuideImages(client);

        GradientDrawable background = new GradientDrawable();
        background.setColor(palette.panelSolid | 0xFF000000);
        background.setCornerRadius(20 * dp);
        background.setStroke(Math.max(1, Math.round(0.75f * dp)), palette.panelStroke);
        setBackground(background);
        setClipToOutline(true);
        setClickable(true);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        addView(root, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(px(6), px(6), px(8), px(6));
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(58)));

        IconView back = new IconView(context, KireiIcons.BACK);
        back.setOnClickListener(v -> {
            if (!goBack()) listener.onGuideBack();
        });
        back.setContentDescription("返回");
        header.addView(back, new LinearLayout.LayoutParams(px(44), px(44)));

        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(px(2), 0, px(8), 0);
        title = label(17f, palette.text, true);
        subtitle = label(12f, palette.subText, false);
        titles.addView(title);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        sources = new LinearLayout(context);
        sources.setOrientation(LinearLayout.HORIZONTAL);
        sources.setPadding(px(2), px(2), px(2), px(2));
        sources.setBackground(round(palette.cardFill, 9));
        header.addView(sources, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        searchButton = new IconView(context, KireiIcons.SEARCH);
        searchButton.setContentDescription("搜索攻略");
        searchButton.setOnClickListener(v -> showSearch());
        LinearLayout.LayoutParams searchLp = new LinearLayout.LayoutParams(px(44), px(44));
        searchLp.leftMargin = px(4);
        header.addView(searchButton, searchLp);

        View divider = new View(context);
        divider.setBackgroundColor(palette.divider);
        root.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(0.5f * dp))));

        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFillViewport(true);
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(px(16), px(14), px(16), px(18));
        scroll.addView(content, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    /** Opens on the route list; loads (or reuses) the guide for this game. */
    void open(String nextmoeId, String refs, String gameTitle) {
        this.gameTitle = gameTitle == null ? "" : gameTitle;
        this.autoNextmoe = nextmoeId;
        this.autoRefs = refs;
        character = null;
        String key = effectiveKey();
        if (key.equals(loadedKey) && result != null) {
            showResult();
            return;
        }
        load(false);
    }

    /** Chart or search → back a step. False on the list or a status page. */
    boolean goBack() {
        nextDirection = -1;
        if (page == PAGE_CHART) {
            if (routesFor(walkthrough(), character).size() > 1) {
                showEndings(character);
            } else {
                character = null;
                showList();
            }
            return true;
        }
        if (page == PAGE_ENDINGS) {
            character = null;
            showList();
            return true;
        }
        if (page == PAGE_SEARCH) {
            leaveSearch();
            showResult();
            return true;
        }
        nextDirection = 0;
        return false;
    }

    /** The sheet is going away: let go of the keyboard. */
    void dropKeyboard() {
        if (page == PAGE_SEARCH) leaveSearch();
    }

    void release() {
        loadToken++;
        searchToken++;
        worker.shutdownNow();
        images.release();
    }

    // ---- loading -------------------------------------------------------------------------------

    private String manualWork() {
        return prefs.guideWork();
    }

    private String effectiveKey() {
        String manual = manualWork();
        return manual != null ? "manual:" + manual : autoNextmoe + "|" + autoRefs;
    }

    private void load(boolean refresh) {
        int token = ++loadToken;
        result = null;
        loadedKey = effectiveKey();
        showStatus("正在查找攻略…", true, false, false);
        String manual = manualWork();
        String id = manual != null ? manual : autoNextmoe;
        String refs = manual != null ? null : autoRefs;
        worker.execute(() -> {
            GuideClient.Result loaded = client.load(id, refs, refresh, (fraction, what) -> main.post(() -> {
                if (token != loadToken || progressBar == null) return;
                progressBar.setProgress(Math.round(fraction * PROGRESS_STEPS), true);
                progressLabel.setText(what + "…");
            }));
            main.post(() -> {
                if (token != loadToken) return;
                result = loaded;
                source = 0;
                if (page != PAGE_SEARCH) showResult();
            });
        });
    }

    /** The page the current result calls for. */
    private void showResult() {
        if (result == null) {
            showStatus("正在查找攻略…", true, false, false);
            return;
        }
        switch (result.status) {
            case OK:
                showList();
                break;
            case NONE: {
                String name = result.workTitle == null ? "这部作品" : "「" + result.workTitle.primary() + "」";
                showStatus("NextMoe 上还没有" + name + "的攻略。\n如果对应错了作品，可以搜索换一部。", false, false, true);
                break;
            }
            case UNMATCHED:
                showStatus("这款游戏还没对应到 NextMoe 的作品。\n搜索作品名，选对之后就能看攻略。", false, false, true);
                break;
            case LIMITED:
                showStatus("查询太频繁了，过一会儿再试。", false, true, false);
                break;
            default:
                showStatus("网络不通，没能取到攻略。", false, true, false);
                break;
        }
    }

    private void showStatus(String message, boolean busy, boolean retry, boolean search) {
        page = PAGE_STATUS;
        title.setText("攻略");
        subtitle.setText(gameTitle);
        sources.setVisibility(GONE);
        searchButton.setVisibility(busy ? GONE : VISIBLE);
        content.removeAllViews();
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(px(12), px(36), px(12), px(36));
        TextView text = label(14f, palette.subText, false);
        text.setSingleLine(false);
        text.setGravity(Gravity.CENTER);
        text.setLineSpacing(0f, 1.25f);
        text.setText(message);
        box.addView(text, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        progressBar = null;
        progressLabel = null;
        if (busy) {
            progressBar = new ProgressBar(getContext(), null, android.R.attr.progressBarStyleHorizontal);
            progressBar.setIndeterminate(false);
            progressBar.setMax(PROGRESS_STEPS);
            progressBar.setProgress(0);
            progressBar.setProgressTintList(ColorStateList.valueOf(palette.text));
            progressBar.setProgressBackgroundTintList(ColorStateList.valueOf(palette.cardPressed));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(px(220), px(6));
            barLp.topMargin = px(16);
            box.addView(progressBar, barLp);
            progressLabel = label(12f, palette.faintText, false);
            progressLabel.setText(" ");
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            labelLp.topMargin = px(8);
            box.addView(progressLabel, labelLp);
        }
        if (retry) box.addView(pillButton("重试", true, v -> load(true)), buttonLp());
        if (search) box.addView(pillButton("搜索攻略", true, v -> showSearch()), buttonLp());
        if (!busy && manualWork() != null) box.addView(pillButton("恢复自动匹配", false, v -> choose(null)), buttonLp());
        content.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        enter();
    }

    private GuideModel.Walkthrough walkthrough() {
        return result.walkthroughs.get(Math.min(source, result.walkthroughs.size() - 1));
    }

    // ---- route list ----------------------------------------------------------------------------

    private void showList() {
        if (result == null || result.status != GuideClient.Status.OK) {
            showResult();
            return;
        }
        page = PAGE_LIST;
        GuideModel.Walkthrough w = walkthrough();
        workHeader();
        searchButton.setVisibility(VISIBLE);
        fillSources();
        content.removeAllViews();
        if (result.stale) content.addView(note("没连上网，显示的是上次保存的攻略。"), wrapRow(0, 10));

        List<String> keys = new ArrayList<>();
        for (GuideModel.Character c : w.characters) if (!w.routesOf(c.key).isEmpty()) keys.add(c.key);
        if (!w.unattachedRoutes().isEmpty()) keys.add(OTHER);

        int columns = getWidth() > 0 && getWidth() - px(32) >= px(500) ? 4 : 3;
        LinearLayout row = null;
        for (int i = 0; i < keys.size(); i++) {
            if (i % columns == 0) {
                row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                content.addView(row, wrapRow(i == 0 ? 0 : 14, 0));
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % columns != 0) lp.leftMargin = px(10);
            row.addView(cell(w, keys.get(i)), lp);
        }
        if (row != null) {
            for (int pad = keys.size() % columns; pad != 0 && pad < columns; pad++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                lp.leftMargin = px(10);
                row.addView(new View(getContext()), lp);
            }
        }
        imageNote = note("");
        imageNote.setVisibility(GONE);
        content.addView(imageNote, wrapRow(14, 0));
        content.addView(note("数据来自 " + w.sourceName()), wrapRow(10, 0));
        scroll.scrollTo(0, 0);
        enter();
    }

    private View cell(GuideModel.Walkthrough w, String key) {
        LinearLayout cell = new LinearLayout(getContext());
        cell.setOrientation(LinearLayout.VERTICAL);
        KireiGuidePortraitView portrait = new KireiGuidePortraitView(getContext(), palette);
        cell.addView(portrait, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView name = label(14f, palette.text, true);
        TextView meta = label(11.5f, palette.subText, false);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = px(7);
        cell.addView(name, nameLp);
        cell.addView(meta);
        List<GuideModel.Route> routes;
        if (OTHER.equals(key)) {
            routes = w.unattachedRoutes();
            name.setText("其他结局");
            portrait.setInitial("…");
        } else {
            GuideModel.Character c = character(w, key);
            routes = w.routesOf(key);
            name.setText(c.name.primary());
            portrait.setInitial(c.name.primary());
            GuideClient.Portrait picture = c.characterId == null ? null : result.portraits.get(c.characterId);
            loadPortrait(w, key, portrait);
        }
        meta.setText(routes.size() == 1 ? routes.get(0).name.primary() : routes.size() + " 个结局");
        cell.setOnClickListener(v -> openCharacter(key));
        cell.setContentDescription(name.getText());
        pressable(cell);
        stagger(cell);
        return cell;
    }

    private static GuideModel.Character character(GuideModel.Walkthrough w, String key) {
        for (GuideModel.Character c : w.characters) if (c.key.equals(key)) return c;
        return null;
    }

    private void fillSources() {
        sources.removeAllViews();
        boolean several = result.walkthroughs.size() > 1;
        sources.setVisibility(several && page == PAGE_LIST ? VISIBLE : GONE);
        if (!several) return;
        for (int i = 0; i < result.walkthroughs.size(); i++) {
            int index = i;
            TextView tab = label(12.5f, palette.text, i == source);
            tab.setText(result.walkthroughs.get(i).sourceName());
            tab.setPadding(px(10), px(4), px(10), px(4));
            tab.setBackground(i == source ? round(palette.cardPressed, 7) : null);
            if (i != source) tab.setTextColor(palette.subText);
            tab.setOnClickListener(v -> {
                if (source == index) return;
                source = index;
                showList();
            });
            sources.addView(tab);
        }
    }

    // ---- chart ---------------------------------------------------------------------------------

    private static List<GuideModel.Route> routesFor(GuideModel.Walkthrough w, String key) {
        return OTHER.equals(key) ? w.unattachedRoutes() : w.routesOf(key);
    }

    /** One ending: straight to its chart. Several: pick one from cards first. */
    private void openCharacter(String key) {
        nextDirection = 1;
        List<GuideModel.Route> routes = routesFor(walkthrough(), key);
        if (routes.size() == 1) showChart(key, routes.get(0).key);
        else if (!routes.isEmpty()) showEndings(key);
    }

    private String characterName(GuideModel.Walkthrough w, String key) {
        GuideModel.Character c = OTHER.equals(key) ? null : character(w, key);
        return c == null ? "其他结局" : c.name.primary();
    }

    // ---- endings -------------------------------------------------------------------------------

    private void showEndings(String key) {
        GuideModel.Walkthrough w = walkthrough();
        List<GuideModel.Route> routes = routesFor(w, key);
        page = PAGE_ENDINGS;
        character = key;
        workHeader();
        sources.setVisibility(GONE);
        searchButton.setVisibility(GONE);
        content.removeAllViews();
        List<TextView> chips = new ArrayList<>();
        List<View> cards = new ArrayList<>();
        content.addView(hero(w, key, 84, routes.size() + " 个结局，选一个看怎么走", null), wrapRow(0, 16));

        LinearLayout row = null;
        for (int i = 0; i < routes.size(); i++) {
            if (i % 2 == 0) {
                row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                content.addView(row, wrapRow(i == 0 ? 0 : 10, 0));
            }
            GuideModel.Route route = routes.get(i);
            View card = endingCard(w, route, chips, cards);
            card.setOnClickListener(v -> {
                nextDirection = 1;
                showChart(key, route.key);
            });
            pressable(card);
            stagger(card);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            if (i % 2 == 1) lp.leftMargin = px(10);
            row.addView(card, lp);
        }
        if (routes.size() % 2 == 1 && row != null) {
            // Fills the row's height like the cards beside it. A spacer of fixed height made the row "not all
            // match-parent", and a wrap-content row then ignores its match-parent cards when it measures itself:
            // with an odd number of endings the last row collapsed to the spacer's 1 px and the card vanished.
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lp.leftMargin = px(10);
            row.addView(new View(getContext()), lp);
        }
        content.addView(note("数据来自 " + w.sourceName()), wrapRow(18, 0));
        scroll.scrollTo(0, 0);
        enter();
        Runnable paint = () -> {
            int accent = accentOf(key);
            for (int i = 0; i < routes.size(); i++) colorEndingCard(routes.get(i), accent, chips.get(i), cards.get(i));
        };
        paint.run();
        whenAccent(w, key, paint);
    }

    private View endingCard(GuideModel.Walkthrough w, GuideModel.Route route, List<TextView> chips, List<View> cards) {
        LinearLayout card = new LinearLayout(getContext());
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(px(14), px(12), px(14), px(14));
        TextView chip = label(11f, palette.text, true);
        chip.setText(typeLabel(route.type));
        chip.setPadding(px(8), px(3), px(8), px(3));
        card.addView(chip, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView name = label(16f, palette.text, true);
        name.setSingleLine(false);
        name.setMaxLines(2);
        name.setText(route.name.primary());
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = px(10);
        card.addView(name, nameLp);
        List<GuideFlow.Block> blocks = GuideFlow.build(w, route);
        TextView count = label(12f, palette.subText, false);
        count.setText(choiceLine(choiceCount(blocks)));
        LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        countLp.topMargin = px(6);
        card.addView(count, countLp);
        for (GuideFlow.Block b : blocks) {
            if (b.type != GuideFlow.Type.CONDITION) continue;
            TextView condition = label(12f, KireiGuideColors.CONDITION, false);
            condition.setSingleLine(false);
            condition.setMaxLines(2);
            condition.setText(b.label);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = px(4);
            card.addView(condition, lp);
        }
        chips.add(chip);
        cards.add(card);
        return card;
    }

    private void colorEndingCard(GuideModel.Route route, int accent, TextView chip, View card) {
        int color = KireiGuideColors.ending(route.type, accent, palette);
        chip.setBackground(round(color, 99));
        chip.setTextColor(KireiGuideColors.onColor(color));
        GradientDrawable bg = round(KireiGuideColors.tint(color, 0.12f), 16);
        bg.setStroke(Math.max(1, Math.round(dp)), KireiGuideColors.tint(color, 0.45f));
        card.setBackground(bg);
    }

    private static String typeLabel(String type) {
        if ("bad".equals(type)) return "BAD END";
        if ("normal".equals(type)) return "普通结局";
        if ("true".equals(type)) return "真结局";
        return "结局";
    }

    private static String choiceLine(int choices) {
        return choices == 0 ? "不用选选项，照常推进就到" : "照着选 " + choices + " 个选项";
    }

    /** Every page under the search bar says the same thing on top: 攻略 and the matched work. */
    private void workHeader() {
        title.setText("攻略");
        String work = result == null || result.workTitle == null ? gameTitle : result.workTitle.primary();
        subtitle.setText(manualWork() != null ? work + " · 手动选择" : work);
    }

    private static int choiceCount(List<GuideFlow.Block> blocks) {
        int n = 0;
        for (GuideFlow.Block b : blocks) if (b.type == GuideFlow.Type.CARD) n += b.choices.size();
        return n;
    }

    // ---- chart ---------------------------------------------------------------------------------

    private void showChart(String key, String preferredRoute) {
        GuideModel.Walkthrough w = walkthrough();
        List<GuideModel.Route> routes = routesFor(w, key);
        if (routes.isEmpty()) return;
        GuideModel.Route route = routes.get(0);
        for (GuideModel.Route r : routes) if (r.key.equals(preferredRoute)) route = r;
        page = PAGE_CHART;
        character = key;
        routeKey = route.key;
        workHeader();
        sources.setVisibility(GONE);
        searchButton.setVisibility(GONE);
        content.removeAllViews();

        List<GuideFlow.Block> blocks = GuideFlow.build(w, route);
        int choices = choiceCount(blocks);
        TextView endingChip = label(12f, palette.text, true);
        endingChip.setText(route.name.primary());
        endingChip.setPadding(px(10), px(4), px(10), px(4));
        content.addView(hero(w, key, 60, choiceLine(choices), endingChip), wrapRow(0, 14));

        KireiGuideFlowView flow = new KireiGuideFlowView(getContext(), palette);
        flow.setBlocks(blocks);
        content.addView(flow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        content.addView(note("数据来自 " + w.sourceName()), wrapRow(16, 0));
        scroll.scrollTo(0, 0);
        enter();
        stagger(flow);
        GuideModel.Route shown = route;
        Runnable paint = () -> {
            int accent = accentOf(key);
            flow.setAccent(accent);
            int color = KireiGuideColors.ending(shown.type, accent, palette);
            endingChip.setBackground(round(color, 99));
            endingChip.setTextColor(KireiGuideColors.onColor(color));
        };
        paint.run();
        whenAccent(w, key, paint);
    }

    /** The heroine's picture beside her name and one line; {@code extra} (e.g. a chip) under it. */
    private View hero(GuideModel.Walkthrough w, String key, int pictureDp, String line, View extra) {
        LinearLayout hero = new LinearLayout(getContext());
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        KireiGuidePortraitView portrait = new KireiGuidePortraitView(getContext(), palette);
        portrait.setInitial(characterName(w, key));
        hero.addView(portrait, new LinearLayout.LayoutParams(px(pictureDp), ViewGroup.LayoutParams.WRAP_CONTENT));
        if (!OTHER.equals(key)) loadPortrait(w, key, portrait);
        LinearLayout texts = new LinearLayout(getContext());
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(px(14), 0, 0, 0);
        TextView name = label(19f, palette.text, true);
        name.setText(characterName(w, key));
        texts.addView(name);
        GuideModel.Character c = OTHER.equals(key) ? null : character(w, key);
        String original = c == null ? null : c.name.secondary();
        if (original != null) {
            TextView ja = label(12f, palette.faintText, false);
            ja.setText(original);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = px(3);
            texts.addView(ja, lp);
        }
        TextView sub = label(13f, palette.subText, false);
        sub.setText(line);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = px(6);
        texts.addView(sub, subLp);
        if (extra != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = px(8);
            texts.addView(extra, lp);
        }
        hero.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return hero;
    }

    // ---- pictures and colors -------------------------------------------------------------------

    private GuideClient.Portrait picture(GuideModel.Walkthrough w, String key) {
        GuideModel.Character c = OTHER.equals(key) ? null : character(w, key);
        return c == null ? null : result.portraitFor(c);
    }

    private void loadPortrait(GuideModel.Walkthrough w, String key, KireiGuidePortraitView view) {
        GuideClient.Portrait p = picture(w, key);
        if (p == null) return;
        images.load(p, Math.max(px(96), getWidth() / 3), new KireiGuideImages.Callback() {
            @Override
            public void onImage(Bitmap bitmap) {
                view.setBitmap(bitmap);
                rememberAccent(key, bitmap);
            }

            @Override
            public void onFailed() {
                showImageNote();
            }
        });
    }

    /** Some picture could not be had from any source: say why, once, under the grid. */
    private void showImageNote() {
        if (imageNote == null || page != PAGE_LIST) return;
        String why = client.lastImageError;
        imageNote.setText("有立绘没加载出来" + (why == null ? "" : "（" + why + "）") + "，联网后重新打开会再试");
        if (imageNote.getVisibility() != VISIBLE) {
            imageNote.setAlpha(0f);
            imageNote.setVisibility(VISIBLE);
            imageNote.animate().alpha(1f).setDuration(200L).start();
        }
    }

    private void rememberAccent(String key, Bitmap bitmap) {
        if (accents.containsKey(key)) return;
        accents.put(key, KireiGuideColors.accentFrom(bitmap, palette.dark, KireiGuideColors.FALLBACK));
    }

    private int accentOf(String key) {
        Integer c = accents.get(key);
        return c == null ? KireiGuideColors.FALLBACK : c;
    }

    /** Runs {@code then} once the heroine's color is known (at once when it already is). */
    private void whenAccent(GuideModel.Walkthrough w, String key, Runnable then) {
        if (accents.containsKey(key) || OTHER.equals(key)) return;
        GuideClient.Portrait p = picture(w, key);
        if (p == null) return;
        int pageNow = page;
        images.load(p, Math.max(px(96), getWidth() / 3), bitmap -> {
            rememberAccent(key, bitmap);
            if (page == pageNow && key.equals(character)) then.run();
        });
    }

    // ---- search --------------------------------------------------------------------------------

    private void showSearch() {
        nextDirection = 1;
        page = PAGE_SEARCH;
        title.setText("搜索攻略");
        subtitle.setText("找到这款游戏对应的作品，点一下就换过去");
        sources.setVisibility(GONE);
        searchButton.setVisibility(GONE);
        content.removeAllViews();

        LinearLayout bar = new LinearLayout(getContext());
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        searchField = new EditText(getContext());
        searchField.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        searchField.setTextColor(palette.text);
        searchField.setHintTextColor(palette.faintText);
        searchField.setHint("作品名，日文原名最准");
        searchField.setSingleLine(true);
        searchField.setInputType(InputType.TYPE_CLASS_TEXT);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        searchField.setBackground(round(palette.cardPressed, 12));
        searchField.setPadding(px(14), px(10), px(14), px(10));
        String initial = lastQuery != null ? lastQuery
                : (result != null && result.workTitle != null ? result.workTitle.ja : gameTitle);
        searchField.setText(initial);
        searchField.setSelection(searchField.getText().length());
        searchField.setOnEditorActionListener((v, action, event) -> {
            runSearch();
            return true;
        });
        bar.addView(searchField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams goLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        goLp.leftMargin = px(10);
        bar.addView(pillButton("搜索", true, v -> runSearch()), goLp);
        content.addView(bar, wrapRow(0, 12));

        LinearLayout results = new LinearLayout(getContext());
        results.setOrientation(LinearLayout.VERTICAL);
        results.setTag("results");
        content.addView(results, wrapRow(0, 0));
        if (manualWork() != null) {
            LinearLayout.LayoutParams lp = buttonLp();
            lp.gravity = Gravity.CENTER_HORIZONTAL;
            content.addView(pillButton("恢复自动匹配", false, v -> choose(null)), lp);
        }
        content.addView(note("数据来自 NextMoe"), wrapRow(18, 0));
        scroll.scrollTo(0, 0);
        enter();

        listener.onGuideKeyboard(true);
        main.postDelayed(() -> {
            if (page != PAGE_SEARCH || searchField == null) return;
            searchField.requestFocus();
            InputMethodManager ime = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (ime != null) ime.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT);
        }, 180L);
        if (!TextUtils.isEmpty(initial)) runSearch();
    }

    private void leaveSearch() {
        searchToken++;
        if (searchField != null) {
            InputMethodManager ime = (InputMethodManager) getContext().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (ime != null) ime.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
            searchField.clearFocus();
        }
        searchField = null;
        listener.onGuideKeyboard(false);
    }

    private LinearLayout results() {
        return (LinearLayout) content.findViewWithTag("results");
    }

    private void runSearch() {
        if (searchField == null) return;
        String query = searchField.getText().toString().trim();
        if (query.isEmpty()) return;
        lastQuery = query;
        int token = ++searchToken;
        LinearLayout results = results();
        results.removeAllViews();
        results.addView(note("正在搜索…"), wrapRow(8, 8));
        worker.execute(() -> {
            List<GuideClient.WorkHit> hits;
            try {
                hits = client.search(query);
            } catch (IOException error) {
                main.post(() -> showSearchMessage(token, "没连上 NextMoe，稍后再试。"));
                return;
            }
            List<GuideClient.WorkHit> found = hits;
            main.post(() -> showHits(token, found));
        });
    }

    private void showSearchMessage(int token, String message) {
        if (token != searchToken || page != PAGE_SEARCH) return;
        LinearLayout results = results();
        results.removeAllViews();
        results.addView(note(message), wrapRow(8, 8));
    }

    private void showHits(int token, List<GuideClient.WorkHit> hits) {
        if (token != searchToken || page != PAGE_SEARCH) return;
        if (hits.isEmpty()) {
            showSearchMessage(token, "没有找到，换个名字试试（日文原名更准）。");
            return;
        }
        LinearLayout results = results();
        results.removeAllViews();
        String current = result == null ? null : result.workId;
        List<TextView> counts = new ArrayList<>();
        for (int i = 0; i < hits.size(); i++) {
            GuideClient.WorkHit hit = hits.get(i);
            LinearLayout row = new LinearLayout(getContext());
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(px(14), px(10), px(14), px(10));
            row.setBackground(round(palette.cardFill, 12));
            LinearLayout texts = new LinearLayout(getContext());
            texts.setOrientation(LinearLayout.VERTICAL);
            TextView name = label(15f, palette.text, false);
            name.setText(hit.title.primary());
            TextView meta = label(12f, palette.subText, false);
            String second = hit.title.secondary();
            String year = hit.year == null ? "" : hit.year;
            meta.setText(second == null ? year : (year.isEmpty() ? second : second + " · " + year));
            texts.addView(name);
            if (meta.getText().length() > 0) {
                LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                metaLp.topMargin = px(3);
                texts.addView(meta, metaLp);
            }
            row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView count = label(12f, palette.faintText, false);
            count.setText(hit.id.equals(current) ? "当前" : (i < MAX_COUNTED ? "…" : ""));
            LinearLayout.LayoutParams countLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            countLp.leftMargin = px(10);
            row.addView(count, countLp);
            counts.add(count);
            row.setOnClickListener(v -> choose(hit.id));
            pressable(row);
            stagger(row);
            results.addView(row, wrapRow(i == 0 ? 0 : 8, 0));
        }
        // Whether each of the first few has a guide: one small call each, in order.
        worker.execute(() -> {
            for (int i = 0; i < Math.min(MAX_COUNTED, hits.size()); i++) {
                if (token != searchToken) return;
                int n = client.walkthroughCount(hits.get(i).id);
                int index = i;
                boolean isCurrent = hits.get(i).id.equals(current);
                main.post(() -> {
                    if (token != searchToken) return;
                    String text = n < 0 ? "" : (n == 0 ? "暂无攻略" : n + " 份攻略");
                    if (isCurrent) text = text.isEmpty() ? "当前" : "当前 · " + text;
                    TextView view = counts.get(index);
                    view.setText(text);
                    view.setTextColor(n > 0 ? palette.text : palette.faintText);
                });
            }
        });
    }

    /** Uses {@code workId} for this game from now on; null goes back to the library's own match. */
    private void choose(String workId) {
        String auto = autoNextmoe;
        prefs.saveGuideWork(workId == null || workId.equals(auto) ? null : workId);
        if (page == PAGE_SEARCH) leaveSearch();
        character = null;
        load(false);
    }

    // ---- motion --------------------------------------------------------------------------------

    private int staggerIndex;

    /** The new page slides in from the side it was reached from, or fades in. */
    private void enter() {
        int direction = nextDirection;
        nextDirection = 0;
        staggerIndex = 0;
        content.animate().cancel();
        content.setAlpha(0f);
        content.setTranslationX(direction * px(36));
        content.animate().alpha(1f).translationX(0f).setDuration(direction == 0 ? 180L : 260L)
                .setInterpolator(EASE).start();
        title.setAlpha(0.4f);
        subtitle.setAlpha(0.4f);
        title.animate().alpha(1f).setDuration(220L).start();
        subtitle.animate().alpha(1f).setDuration(260L).start();
    }

    /** Items of a page rise into place one after another. */
    private void stagger(View view) {
        int index = staggerIndex++;
        view.setAlpha(0f);
        view.setTranslationY(px(12));
        view.animate().alpha(1f).translationY(0f).setStartDelay(60L + Math.min(index, 10) * 35L)
                .setDuration(280L).setInterpolator(new DecelerateInterpolator(1.8f)).start();
    }

    /** Sinks a little under the finger, like a button. */
    @SuppressLint("ClickableViewAccessibility")
    private static void pressable(View view) {
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    v.animate().scaleX(0.97f).scaleY(0.97f).setStartDelay(0L).setDuration(90L).start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().scaleX(1f).scaleY(1f).setStartDelay(0L).setDuration(160L).start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    // ---- small views ---------------------------------------------------------------------------

    private TextView label(float sizeSp, int color, boolean bold) {
        TextView t = new TextView(getContext());
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        t.setTextColor(color);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView note(String text) {
        TextView t = label(11.5f, palette.faintText, false);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(0f, 1.3f);
        t.setText(text);
        return t;
    }

    /** A capsule: filled white-on-black when selected, quiet gray otherwise. */
    private TextView pill(String text, boolean selected) {
        TextView t = label(13f, selected ? palette.onText : palette.text, selected);
        t.setText(text);
        t.setPadding(px(14), px(7), px(14), px(7));
        t.setBackground(round(selected ? palette.onFill : palette.cardPressed, 99));
        return t;
    }

    private TextView pillButton(String text, boolean primary, View.OnClickListener onClick) {
        TextView t = pill(text, primary);
        t.setPadding(px(18), px(9), px(18), px(9));
        t.setOnClickListener(onClick);
        return t;
    }

    private LinearLayout.LayoutParams buttonLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(14);
        return lp;
    }

    private GradientDrawable round(int color, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusDp * dp);
        return d;
    }

    private LinearLayout.LayoutParams wrapRow(int topDp, int bottomDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = px(topDp);
        lp.bottomMargin = px(bottomDp);
        return lp;
    }

    private int px(float value) {
        return Math.round(value * dp);
    }

    /** A line icon button, drawn like the menu's own icons. */
    @SuppressLint("ViewConstructor")
    private final class IconView extends View {
        private final int icon;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        IconView(Context context, int icon) {
            super(context);
            this.icon = icon;
            paint.setStrokeWidth(1.8f * dp);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setColor(palette.text);
            setClickable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            paint.setAlpha(isPressed() ? 110 : 255);
            KireiIcons.draw(canvas, icon, getWidth() / 2f, getHeight() / 2f, 22 * dp, paint);
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }
    }
}
