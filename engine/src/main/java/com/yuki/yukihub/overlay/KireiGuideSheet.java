package com.yuki.yukihub.overlay;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import com.yuki.yukihub.guide.GuideClient;
import com.yuki.yukihub.guide.GuideFlow;
import com.yuki.yukihub.guide.GuideModel;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The walkthrough sheet of the in-game menu: every route of the game with its heroine's picture,
 * then, for the one picked, the choices that lead there as a top-down chart.
 *
 * Plain views on a solid sheet, sized like a phone screen even on wide displays, in the menu's
 * own black/white/gray palette.
 */
@SuppressLint("ViewConstructor")
final class KireiGuideSheet extends FrameLayout {
    interface Listener {
        /** Back from the route list: return to the menu. */
        void onGuideBack();
    }

    private static final String OTHER = "\u0000other";

    private final KireiOverlayPalette palette;
    private final Listener listener;
    private final float dp;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final GuideClient client;
    private final KireiGuideImages images;

    private final TextView title;
    private final TextView subtitle;
    private final LinearLayout sources;
    private final ScrollView scroll;
    private final LinearLayout content;

    private String loadedKey;
    private String nextmoeId;
    private String refs;
    private String gameTitle = "";
    private GuideClient.Result result;
    private int source;
    /** Character key on the chart page, or null on the list. */
    private String character;
    private String routeKey;
    private int loadToken;

    KireiGuideSheet(Context context, KireiOverlayPalette palette, Listener listener) {
        super(context);
        this.palette = palette;
        this.listener = listener;
        this.dp = context.getResources().getDisplayMetrics().density;
        File cache = context.getCacheDir();
        this.client = new GuideClient(cache);
        this.images = new KireiGuideImages(cache);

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
        header.setPadding(px(6), px(6), px(12), px(6));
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
        String key = nextmoeId + "|" + refs;
        character = null;
        if (key.equals(loadedKey) && result != null && result.status == GuideClient.Status.OK) {
            showList();
            return;
        }
        this.nextmoeId = nextmoeId;
        this.refs = refs;
        loadedKey = key;
        load(false);
    }

    /** Chart → list. False on the list itself. */
    boolean goBack() {
        if (character == null) return false;
        character = null;
        showList();
        return true;
    }

    void release() {
        loadToken++;
        worker.shutdownNow();
        images.release();
    }

    // ---- loading -------------------------------------------------------------------------------

    private void load(boolean refresh) {
        int token = ++loadToken;
        result = null;
        showStatus("正在查找攻略…", true, false);
        String id = nextmoeId;
        String r = refs;
        worker.execute(() -> {
            GuideClient.Result loaded = client.load(id, r, refresh);
            main.post(() -> {
                if (token != loadToken) return;
                result = loaded;
                source = 0;
                switch (loaded.status) {
                    case OK:
                        showList();
                        break;
                    case NONE:
                        showStatus("NextMoe 上还没有这部作品的攻略。", false, false);
                        break;
                    case UNMATCHED:
                        showStatus("这款游戏还没对应到 NextMoe 的作品，查不到攻略。\n在游戏详情里选好封面来源后再试。", false, false);
                        break;
                    case LIMITED:
                        showStatus("查询太频繁了，过一会儿再试。", false, true);
                        break;
                    default:
                        showStatus("网络不通，没能取到攻略。", false, true);
                        break;
                }
            });
        });
    }

    private void showStatus(String message, boolean busy, boolean retry) {
        title.setText("攻略");
        subtitle.setText(gameTitle);
        sources.setVisibility(GONE);
        content.removeAllViews();
        LinearLayout box = new LinearLayout(getContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(px(12), px(36), px(12), px(36));
        if (busy) {
            ProgressBar spinner = new ProgressBar(getContext());
            spinner.setIndeterminateTintList(ColorStateList.valueOf(palette.subText));
            box.addView(spinner, new LinearLayout.LayoutParams(px(28), px(28)));
        }
        TextView text = label(14f, palette.subText, false);
        text.setSingleLine(false);
        text.setGravity(Gravity.CENTER);
        text.setLineSpacing(0f, 1.25f);
        text.setText(message);
        LinearLayout.LayoutParams textLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        textLp.topMargin = busy ? px(14) : 0;
        box.addView(text, textLp);
        if (retry) {
            TextView again = pill("重试", true);
            again.setOnClickListener(v -> load(true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = px(16);
            box.addView(again, lp);
        }
        content.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private GuideModel.Walkthrough walkthrough() {
        return result.walkthroughs.get(Math.min(source, result.walkthroughs.size() - 1));
    }

    // ---- route list ----------------------------------------------------------------------------

    private void showList() {
        if (result == null || result.status != GuideClient.Status.OK) return;
        GuideModel.Walkthrough w = walkthrough();
        title.setText("攻略");
        subtitle.setText(gameTitle.isEmpty() ? "选择角色" : gameTitle);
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
            View cell = cell(w, keys.get(i));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i % columns != 0) lp.leftMargin = px(10);
            row.addView(cell, lp);
        }
        if (row != null) {
            for (int pad = keys.size() % columns; pad != 0 && pad < columns; pad++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, 1, 1f);
                lp.leftMargin = px(10);
                row.addView(new View(getContext()), lp);
            }
        }
        content.addView(note("中文为机器翻译，以游戏内为准 · 整理自 " + w.sourceName() + "，经 NextMoe"), wrapRow(18, 0));
        scroll.scrollTo(0, 0);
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
            if (picture != null) {
                int target = Math.max(px(96), getWidth() / 3);
                images.load(picture.url, target, portrait::setBitmap);
            }
        }
        meta.setText(routes.size() == 1 ? routes.get(0).name.primary() : routes.size() + " 个结局");
        cell.setOnClickListener(v -> showChart(key, null));
        cell.setContentDescription(name.getText());
        return cell;
    }

    private static GuideModel.Character character(GuideModel.Walkthrough w, String key) {
        for (GuideModel.Character c : w.characters) if (c.key.equals(key)) return c;
        return null;
    }

    private void fillSources() {
        sources.removeAllViews();
        boolean several = result.walkthroughs.size() > 1;
        sources.setVisibility(several && character == null ? VISIBLE : GONE);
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

    private void showChart(String key, String preferredRoute) {
        GuideModel.Walkthrough w = walkthrough();
        List<GuideModel.Route> routes = OTHER.equals(key) ? w.unattachedRoutes() : w.routesOf(key);
        if (routes.isEmpty()) return;
        GuideModel.Route route = routes.get(0);
        for (GuideModel.Route r : routes) if (r.key.equals(preferredRoute)) route = r;
        character = key;
        routeKey = route.key;
        GuideModel.Character c = OTHER.equals(key) ? null : character(w, key);
        title.setText(c == null ? "其他结局" : c.name.primary());
        sources.setVisibility(GONE);
        content.removeAllViews();

        if (routes.size() > 1) {
            HorizontalScrollView tabsScroll = new HorizontalScrollView(getContext());
            tabsScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout tabs = new LinearLayout(getContext());
            tabs.setOrientation(LinearLayout.HORIZONTAL);
            for (GuideModel.Route r : routes) {
                TextView tab = pill(r.name.primary(), r.key.equals(routeKey));
                tab.setOnClickListener(v -> showChart(key, r.key));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = px(8);
                tabs.addView(tab, lp);
            }
            tabsScroll.addView(tabs);
            content.addView(tabsScroll, wrapRow(0, 14));
        }

        List<GuideFlow.Block> blocks = GuideFlow.build(w, route);
        int choices = 0;
        for (GuideFlow.Block b : blocks) if (b.type == GuideFlow.Type.CARD) choices += b.choices.size();
        subtitle.setText(choices == 0 ? route.name.primary() : "照着选 " + choices + " 个选项 · " + route.name.primary());

        KireiGuideFlowView flow = new KireiGuideFlowView(getContext(), palette);
        flow.setBlocks(blocks);
        content.addView(flow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        String updated = w.updatedOn == null ? "" : "（" + w.updatedOn + "）";
        content.addView(note("已略去不影响结局的选项：两个都行的、H 场景里的、进线后只差 CG 的。\n"
                + "中文为机器翻译，以游戏内为准 · 整理自 " + w.sourceName() + updated + "，经 NextMoe"), wrapRow(16, 0));
        scroll.scrollTo(0, 0);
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
