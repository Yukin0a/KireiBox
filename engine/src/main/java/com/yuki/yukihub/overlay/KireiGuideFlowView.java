package com.yuki.yukihub.overlay;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import com.yuki.yukihub.guide.GuideFlow;
import com.yuki.yukihub.guide.GuideFlow.Block;
import com.yuki.yukihub.guide.GuideFlow.Choice;
import com.yuki.yukihub.guide.GuideFlow.Ending;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One ending's route as a top-down chart: a single column of choice cards joined by a thin line,
 * save points as small pills on it, and at each fork a dashed note on the side naming the endings
 * that leave there. Black, white and gray only; a bad end is the one red thing.
 */
final class KireiGuideFlowView extends View {
    private final KireiOverlayPalette palette;
    private final float dp;
    private final float sp;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint choicePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint decisivePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint originalPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint pillPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint stubPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint endPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint numberPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    /** The heroine's own color: her choices to make and her ending. */
    private int accent = KireiGuideColors.FALLBACK;
    private final RectF rect = new RectF();

    private List<Block> blocks = Collections.emptyList();
    private final List<Op> ops = new ArrayList<>();
    private final List<float[]> lines = new ArrayList<>();
    private int laidOutWidth = -1;
    private float contentHeight;

    /** One thing to draw, positioned by {@link #layout(int)}. */
    private static final class Op {
        static final int PILL = 0;
        static final int CONDITION = 1;
        static final int CARD = 2;
        static final int STUB = 3;
        static final int END = 4;

        final int kind;
        final RectF box = new RectF();
        final List<StaticLayout> texts = new ArrayList<>();
        /** CARD: each row's original (null when there is none), top, step number and whether it decides. */
        final List<StaticLayout> originals = new ArrayList<>();
        final List<Float> rowTops = new ArrayList<>();
        final List<Integer> numbers = new ArrayList<>();
        final List<Boolean> decisive = new ArrayList<>();
        Ending ending;

        Op(int kind) {
            this.kind = kind;
        }
    }

    KireiGuideFlowView(Context context, KireiOverlayPalette palette) {
        super(context);
        this.palette = palette;
        this.dp = context.getResources().getDisplayMetrics().density;
        this.sp = dp * context.getResources().getConfiguration().fontScale;
        int lineColor = (palette.subText & 0x00FFFFFF) | 0x66000000;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(1.25f * dp);
        line.setColor(lineColor);
        dash.setStyle(Paint.Style.STROKE);
        dash.setStrokeWidth(1f * dp);
        dash.setColor(lineColor);
        dash.setPathEffect(new DashPathEffect(new float[] {4 * dp, 3 * dp}, 0));
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(Math.max(1f, 0.75f * dp));
        choicePaint.setTextSize(15f * sp);
        choicePaint.setColor(palette.text);
        decisivePaint.setTextSize(15f * sp);
        decisivePaint.setColor(palette.text);
        decisivePaint.setTypeface(Typeface.DEFAULT_BOLD);
        originalPaint.setTextSize(11.5f * sp);
        originalPaint.setColor(palette.faintText);
        pillPaint.setTextSize(12f * sp);
        stubPaint.setTextSize(11.5f * sp);
        stubPaint.setColor(palette.subText);
        endPaint.setTextSize(14f * sp);
        endPaint.setTypeface(Typeface.DEFAULT_BOLD);
        numberPaint.setTextSize(11.5f * sp);
        numberPaint.setTypeface(Typeface.DEFAULT_BOLD);
        numberPaint.setTextAlign(Paint.Align.CENTER);
    }

    void setAccent(int color) {
        if (accent == color) return;
        accent = color;
        invalidate();
    }

    void setBlocks(List<Block> blocks) {
        this.blocks = blocks;
        laidOutWidth = -1;
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        if (width != laidOutWidth) layout(width);
        setMeasuredDimension(width, (int) Math.ceil(contentHeight));
    }

    private void layout(int width) {
        laidOutWidth = width;
        ops.clear();
        lines.clear();
        float w = width;
        float cx = w / 2f;
        float side = w >= 340 * dp ? 72 * dp : 58 * dp;
        float colW = Math.min(w - 2 * side, 280 * dp);
        float stubW = Math.min((w - colW) / 2f - 8 * dp, 160 * dp);
        float leftCx = (w - colW) / 4f - 2 * dp;
        float rightCx = w - leftCx;
        float gap = 14 * dp;
        float y = 6 * dp;
        float trunkFrom = -1f;
        float stubBottom = 0f;
        int step = 0;

        for (Block block : blocks) {
            if (block.type == GuideFlow.Type.FORK) {
                float forkY = Math.max(y + gap * 0.6f, stubBottom + 12 * dp);
                if (trunkFrom >= 0) lines.add(new float[] {cx, trunkFrom, cx, forkY});
                float from = block.left.isEmpty() ? cx : leftCx;
                float to = block.right.isEmpty() ? cx : rightCx;
                lines.add(new float[] {from, forkY, to, forkY});
                float top = forkY + 12 * dp;
                if (!block.left.isEmpty()) stubBottom = Math.max(stubBottom, stub(block.left, leftCx, top, stubW, forkY));
                if (!block.right.isEmpty()) stubBottom = Math.max(stubBottom, stub(block.right, rightCx, top, stubW, forkY));
                trunkFrom = forkY;
                y = forkY;
                continue;
            }
            float top = trunkFrom < 0 ? y : y + gap;
            if (trunkFrom >= 0) lines.add(new float[] {cx, trunkFrom, cx, top});
            switch (block.type) {
                case START:
                case SAVE: {
                    Op op = new Op(Op.PILL);
                    StaticLayout text = text(block.label, pillPaint, (int) (colW - 24 * dp), Layout.Alignment.ALIGN_CENTER, 1);
                    float pw = Math.min(colW, text.getLineWidth(0) + 26 * dp);
                    op.texts.add(text);
                    op.box.set(cx - pw / 2f, top, cx + pw / 2f, top + 26 * dp);
                    ops.add(op);
                    y = op.box.bottom;
                    break;
                }
                case CONDITION: {
                    Op op = new Op(Op.CONDITION);
                    StaticLayout text = text(block.label, pillPaint, (int) (colW - 28 * dp), Layout.Alignment.ALIGN_CENTER, 3);
                    float pw = Math.min(colW, maxLine(text) + 28 * dp);
                    op.texts.add(text);
                    op.box.set(cx - pw / 2f, top, cx + pw / 2f, top + text.getHeight() + 12 * dp);
                    ops.add(op);
                    y = op.box.bottom;
                    break;
                }
                case CARD: {
                    Op op = new Op(Op.CARD);
                    int inner = (int) (colW - 60 * dp);
                    float rowY = top;
                    for (Choice choice : block.choices) {
                        op.rowTops.add(rowY);
                        StaticLayout main = text(choice.text.primary(), choice.decisive ? decisivePaint : choicePaint,
                                inner, Layout.Alignment.ALIGN_NORMAL, 4);
                        String second = choice.text.secondary();
                        StaticLayout original = second == null ? null
                                : text(second, originalPaint, inner, Layout.Alignment.ALIGN_NORMAL, 3);
                        op.texts.add(main);
                        op.originals.add(original);
                        op.numbers.add(++step);
                        op.decisive.add(choice.decisive);
                        rowY += 11 * dp + main.getHeight() + (original == null ? 0 : 2 * dp + original.getHeight()) + 11 * dp;
                    }
                    op.box.set(cx - colW / 2f, top, cx + colW / 2f, rowY);
                    ops.add(op);
                    y = rowY;
                    break;
                }
                case END: {
                    float ey = top;
                    for (Ending ending : block.endings) {
                        Op op = new Op(Op.END);
                        op.ending = ending;
                        StaticLayout text = text(ending.name.primary(), endPaint, (int) (colW - 36 * dp), Layout.Alignment.ALIGN_CENTER, 2);
                        float pw = Math.min(colW, maxLine(text) + 40 * dp);
                        op.texts.add(text);
                        op.box.set(cx - pw / 2f, ey, cx + pw / 2f, ey + Math.max(36 * dp, text.getHeight() + 16 * dp));
                        ops.add(op);
                        ey = op.box.bottom + 8 * dp;
                    }
                    y = ey - 8 * dp;
                    break;
                }
                default:
                    break;
            }
            trunkFrom = y;
        }
        contentHeight = Math.max(y, stubBottom) + 10 * dp;
    }

    /** A dashed note hanging from the fork line; returns its bottom. */
    private float stub(List<Ending> endings, float centerX, float top, float width, float forkY) {
        Op op = new Op(Op.STUB);
        StaticLayout text = text(GuideFlow.names(endings), stubPaint, (int) (width - 16 * dp), Layout.Alignment.ALIGN_CENTER, 6);
        float sw = Math.min(width, maxLine(text) + 18 * dp);
        op.texts.add(text);
        op.box.set(centerX - sw / 2f, top, centerX + sw / 2f, top + text.getHeight() + 12 * dp);
        ops.add(op);
        lines.add(new float[] {centerX, forkY, centerX, top});
        return op.box.bottom;
    }

    private static float maxLine(StaticLayout layout) {
        float max = 0f;
        for (int i = 0; i < layout.getLineCount(); i++) max = Math.max(max, layout.getLineWidth(i));
        return max;
    }

    private static StaticLayout text(String text, TextPaint paint, int width, Layout.Alignment align, int maxLines) {
        String value = text == null ? "" : text;
        return StaticLayout.Builder.obtain(value, 0, value.length(), paint, Math.max(1, width))
                .setAlignment(align)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setLineSpacing(0f, 1.08f)
                .setIncludePad(false)
                .build();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        for (float[] l : lines) canvas.drawLine(l[0], l[1], l[2], l[3], line);
        for (Op op : ops) {
            switch (op.kind) {
                case Op.PILL:
                    fill.setColor(palette.cardPressed);
                    canvas.drawRoundRect(op.box, op.box.height() / 2f, op.box.height() / 2f, fill);
                    pillPaint.setColor(palette.subText);
                    drawCentered(canvas, op.texts.get(0), op.box);
                    break;
                case Op.CONDITION:
                    fill.setColor(KireiGuideColors.tint(KireiGuideColors.CONDITION, 0.14f));
                    canvas.drawRoundRect(op.box, 12 * dp, 12 * dp, fill);
                    pillPaint.setColor(KireiGuideColors.CONDITION);
                    drawCentered(canvas, op.texts.get(0), op.box);
                    break;
                case Op.STUB:
                    canvas.drawRoundRect(op.box, 10 * dp, 10 * dp, dash);
                    drawCentered(canvas, op.texts.get(0), op.box);
                    break;
                case Op.CARD:
                    drawCard(canvas, op);
                    break;
                case Op.END:
                    drawEnd(canvas, op);
                    break;
                default:
                    break;
            }
        }
    }

    private void drawCard(Canvas canvas, Op op) {
        float radius = 14 * dp;
        fill.setColor(palette.cardFill);
        canvas.drawRoundRect(op.box, radius, radius, fill);
        stroke.setColor(palette.cardStroke);
        canvas.drawRoundRect(op.box, radius, radius, stroke);
        for (int i = 0; i < op.texts.size(); i++) {
            float rowTop = op.rowTops.get(i);
            if (i > 0) {
                fill.setColor(palette.divider);
                rect.set(op.box.left + 14 * dp, rowTop, op.box.right, rowTop + Math.max(1f, 0.5f * dp));
                canvas.drawRect(rect, fill);
            }
            StaticLayout main = op.texts.get(i);
            float cy = rowTop + 11 * dp + Math.min(main.getHeight(), main.getLineBottom(0)) / 2f;
            float cxBadge = op.box.left + 14 * dp + 11 * dp;
            boolean key = op.decisive.get(i);
            if (key) {
                fill.setColor(accent);
                canvas.drawCircle(cxBadge, cy, 11 * dp, fill);
                numberPaint.setColor(KireiGuideColors.onColor(accent));
            } else {
                stroke.setColor(palette.faintText);
                canvas.drawCircle(cxBadge, cy, 10.5f * dp, stroke);
                numberPaint.setColor(palette.subText);
            }
            Paint.FontMetrics m = numberPaint.getFontMetrics();
            canvas.drawText(String.valueOf(op.numbers.get(i)), cxBadge, cy - (m.ascent + m.descent) / 2f, numberPaint);
            canvas.save();
            canvas.translate(op.box.left + 46 * dp, rowTop + 11 * dp);
            main.draw(canvas);
            StaticLayout original = op.originals.get(i);
            if (original != null) {
                canvas.translate(0f, main.getHeight() + 2 * dp);
                original.draw(canvas);
            }
            canvas.restore();
        }
    }

    private void drawEnd(Canvas canvas, Op op) {
        Ending e = op.ending;
        float radius = op.box.height() / 2f;
        if (!e.mine) {
            canvas.drawRoundRect(op.box, radius, radius, dash);
            endPaint.setColor(palette.subText);
        } else if (e.normal) {
            fill.setColor(palette.cardPressed);
            canvas.drawRoundRect(op.box, radius, radius, fill);
            endPaint.setColor(palette.text);
        } else {
            int color = KireiGuideColors.ending(e.type, accent, palette);
            fill.setColor(color);
            canvas.drawRoundRect(op.box, radius, radius, fill);
            endPaint.setColor(KireiGuideColors.onColor(color));
        }
        drawCentered(canvas, op.texts.get(0), op.box);
    }

    private static void drawCentered(Canvas canvas, StaticLayout text, RectF box) {
        canvas.save();
        canvas.translate(box.centerX() - text.getWidth() / 2f, box.centerY() - text.getHeight() / 2f);
        text.draw(canvas);
        canvas.restore();
    }
}
