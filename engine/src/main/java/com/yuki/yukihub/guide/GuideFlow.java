package com.yuki.yukihub.guide;

import com.yuki.yukihub.guide.GuideModel.Kind;
import com.yuki.yukihub.guide.GuideModel.Route;
import com.yuki.yukihub.guide.GuideModel.Step;
import com.yuki.yukihub.guide.GuideModel.Text;
import com.yuki.yukihub.guide.GuideModel.Walkthrough;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The flowchart of one ending, top to bottom: the choices that lead there, the save points on the
 * way, and at every fork a note of which other endings leave the path there.
 *
 * Only one path is drawn, so the chart stays as narrow as a phone screen however many heroines the
 * game has. Choices that cannot change the ending (either answer works, H scenes, CG variants after
 * the route is settled) are left out.
 */
public final class GuideFlow {
    public enum Type { START, CARD, SAVE, CONDITION, FORK, END }

    public static final class Choice {
        public final Text text;
        /** The first choice after a fork: the one that keeps you on this path. */
        public final boolean decisive;

        Choice(Text text, boolean decisive) {
            this.text = text;
            this.decisive = decisive;
        }
    }

    public static final class Ending {
        public final Text name;
        public final String type;
        public final boolean mine;
        public final boolean bad;
        public final boolean normal;

        Ending(Route r, boolean mine) {
            this.name = r.name;
            this.type = r.type;
            this.mine = mine;
            this.bad = r.isBad();
            this.normal = r.isNormal();
        }
    }

    public static final class Block {
        public final Type type;
        /** START, SAVE, CONDITION: the label. */
        public final String label;
        /** CARD: the choices in order. */
        public final List<Choice> choices;
        /** FORK: endings that branch off to the left and to the right of the path. */
        public final List<Ending> left;
        public final List<Ending> right;
        /** END: this path's ending first, then endings reached by the very same choices. */
        public final List<Ending> endings;

        private Block(Type type, String label, List<Choice> choices, List<Ending> left, List<Ending> right, List<Ending> endings) {
            this.type = type;
            this.label = label;
            this.choices = choices;
            this.left = left;
            this.right = right;
            this.endings = endings;
        }
    }

    private GuideFlow() { }

    /** One token of a path, as the chart compares them. */
    private static final class Token {
        final String key;
        final Step step;

        Token(String key, Step step) {
            this.key = key;
            this.step = step;
        }
    }

    public static List<Block> build(Walkthrough w, Route route) {
        List<Token> mine = tokens(route);
        int order = w.routes.indexOf(route);
        // forks.get(i): routes that leave this path just before token i (i == size: at the end).
        List<List<Route>> forks = new ArrayList<>();
        for (int i = 0; i <= mine.size(); i++) forks.add(new ArrayList<>());
        List<Route> twins = new ArrayList<>();
        for (Route other : w.routes) {
            if (other == route || !other.root.equals(route.root)) continue;
            List<Token> theirs = tokens(other);
            int d = 0;
            while (d < mine.size() && d < theirs.size() && mine.get(d).key.equals(theirs.get(d).key)) d++;
            if (d == mine.size() && d == theirs.size()) twins.add(other);
            else forks.get(d).add(other);
        }

        List<Block> blocks = new ArrayList<>();
        blocks.add(new Block(Type.START, "start".equals(route.root) ? "开始" : "再开", null, null, null, null));
        List<Choice> card = new ArrayList<>();
        boolean afterFork = false;
        for (int i = 0; i <= mine.size(); i++) {
            List<Route> leaving = forks.get(i);
            if (!leaving.isEmpty()) {
                flush(blocks, card);
                card = new ArrayList<>();
                List<Ending> left = new ArrayList<>();
                List<Ending> right = new ArrayList<>();
                for (Route r : leaving) {
                    (w.routes.indexOf(r) < order ? left : right).add(new Ending(r, false));
                }
                // One side alone looks lopsided: share them out.
                if (left.isEmpty() && right.size() > 1) left.add(right.remove(0));
                if (right.isEmpty() && left.size() > 1) right.add(0, left.remove(left.size() - 1));
                blocks.add(new Block(Type.FORK, null, null, Collections.unmodifiableList(left),
                        Collections.unmodifiableList(right), null));
                afterFork = true;
            }
            if (i == mine.size()) break;
            Step step = mine.get(i).step;
            switch (step.kind) {
                case PICK:
                    card.add(new Choice(step.text, afterFork));
                    afterFork = false;
                    break;
                case SAVE:
                    flush(blocks, card);
                    card = new ArrayList<>();
                    blocks.add(new Block(Type.SAVE, "存档 " + saveNumber(step.saveKey), null, null, null, null));
                    break;
                default:
                    flush(blocks, card);
                    card = new ArrayList<>();
                    String label = step.kind == Kind.REQ ? "先通关 " + step.text.primary() : condition(step.text.primary());
                    blocks.add(new Block(Type.CONDITION, label, null, null, null, null));
                    break;
            }
        }
        flush(blocks, card);
        List<Ending> endings = new ArrayList<>();
        endings.add(new Ending(route, true));
        for (Route twin : twins) endings.add(new Ending(twin, false));
        blocks.add(new Block(Type.END, null, null, null, null, Collections.unmodifiableList(endings)));
        return Collections.unmodifiableList(blocks);
    }

    private static void flush(List<Block> blocks, List<Choice> card) {
        if (card.isEmpty()) return;
        blocks.add(new Block(Type.CARD, null, Collections.unmodifiableList(card), null, null, null));
    }

    /** The steps that matter for the ending, keyed so two paths can be compared. */
    private static List<Token> tokens(Route r) {
        int end = r.settled < 0 ? r.steps.size() : r.settled;
        List<Token> out = new ArrayList<>();
        for (int i = 0; i < end; i++) {
            Step s = r.steps.get(i);
            switch (s.kind) {
                case PICK:
                    if (!s.h) out.add(new Token("p:" + GuideModel.norm(s.text.primary()), s));
                    break;
                case SAVE:
                    if (s.saveKey != null) out.add(new Token("s:" + s.saveKey, s));
                    break;
                case COND:
                case REQ:
                    out.add(new Token("c:" + GuideModel.norm(s.text.primary()), s));
                    break;
                default:
                    break;
            }
        }
        return out;
    }

    /** "sv03" → "3". */
    static String saveNumber(String key) {
        if (key == null) return "";
        String digits = key.replaceAll("[^0-9]", "");
        if (digits.isEmpty()) return key;
        return String.valueOf(Integer.parseInt(digits));
    }

    /** "※任意一人通关后" → "任意一人通关后". */
    private static String condition(String text) {
        return text.replaceFirst("^[※＊*\\s]+", "").trim();
    }

    /** One ending per line, at most three; more become "等 N 个" on the last line. */
    public static String names(List<Ending> endings) {
        StringBuilder out = new StringBuilder();
        int shown = endings.size() <= 3 ? endings.size() : 2;
        for (int i = 0; i < shown; i++) {
            if (i > 0) out.append('\n');
            out.append(endings.get(i).name.primary());
        }
        if (endings.size() > shown) out.append("\n等 ").append(endings.size()).append(" 个");
        return out.toString();
    }
}
