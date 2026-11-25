package com.yuki.yukihub.guide;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A NextMoe walkthrough turned into one ordered list of steps per ending.
 *
 * NextMoe sends a choice graph: entries, saves and endings are nodes, and each segment is a run of
 * steps from one node to the next. A segment that starts at a save means "load that save", so the
 * path to an ending is the path to the save plus this segment. Resolving that once per ending gives
 * flat lists the flowchart can compare.
 */
public final class GuideModel {
    private static final Pattern NOISE = Pattern.compile("[\\s\\u3000…・.。、！!？?「」『』()（）☆★]");
    private static final Pattern ROUTE_HEAD = Pattern.compile("(ルート|ルート|線|route)", Pattern.CASE_INSENSITIVE);
    private static final Pattern AFTER_HEAD = Pattern.compile("(アフター|AFTER)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DATE_HEAD = Pattern.compile("^([0-9０-９]+月[0-9０-９]+日|chapter)", Pattern.CASE_INSENSITIVE);
    private static final int MAX_DEPTH = 64;

    private GuideModel() { }

    /** Text in the walkthrough's language plus its Chinese, which is null when NextMoe has none. */
    public static final class Text {
        public final String zh;
        public final String ja;

        public Text(String zh, String ja) {
            this.zh = blankToNull(zh);
            this.ja = ja == null ? "" : ja;
        }

        /** What to show first: Chinese when there is some, otherwise the original. */
        public String primary() {
            return zh != null ? zh : ja;
        }

        /** The original under the Chinese, or null when only the original is shown. */
        public String secondary() {
            return zh != null && !ja.isEmpty() && !zh.equals(ja) ? ja : null;
        }
    }

    public static final class Character {
        public final String key;
        public final Text name;
        public final String characterId;

        Character(String key, Text name, String characterId) {
            this.key = key;
            this.name = name;
            this.characterId = characterId;
        }
    }

    public enum Kind { PICK, ANY, SAVE, COND, REQ, ROUTE, OTHER }

    public static final class Step {
        public final Kind kind;
        public final Text text;
        public final String saveKey;
        /** A choice inside an H scene (sagaoz marks them with ★): never decides the route. */
        public final boolean h;
        /** Where this step comes from in the chart; equal ids mean the very same step. */
        final String id;

        Step(Kind kind, Text text, String saveKey, boolean h, String id) {
            this.kind = kind;
            this.text = text;
            this.saveKey = saveKey;
            this.h = h;
            this.id = id;
        }
    }

    public static final class Route {
        public final String key;
        public final Text name;
        /** heroine, true, normal, bad … as NextMoe names it. */
        public final String type;
        public final List<String> characterKeys;
        /** The entry the path starts from: "start", or e.g. "restart" once an ending unlocks it. */
        public final String root;
        public final List<Step> steps;
        /**
         * Index of the first step after which nothing decides the ending any more (only H scenes and
         * CG variants follow), or -1 when the walkthrough gives no such point.
         */
        public final int settled;

        Route(String key, Text name, String type, List<String> characterKeys, String root, List<Step> steps, int settled) {
            this.key = key;
            this.name = name;
            this.type = type;
            this.characterKeys = characterKeys;
            this.root = root;
            this.steps = steps;
            this.settled = settled;
        }

        public boolean isBad() {
            return "bad".equals(type);
        }

        public boolean isNormal() {
            return "normal".equals(type);
        }
    }

    public static final class Walkthrough {
        public final String id;
        public final String workId;
        public final String source;
        public final String sourceUrl;
        public final String updatedOn;
        public final List<Character> characters;
        public final List<Route> routes;

        Walkthrough(String id, String workId, String source, String sourceUrl, String updatedOn,
                    List<Character> characters, List<Route> routes) {
            this.id = id;
            this.workId = workId;
            this.source = source;
            this.sourceUrl = sourceUrl;
            this.updatedOn = updatedOn;
            this.characters = characters;
            this.routes = routes;
        }

        /** Routes that belong to {@code characterKey}, in the walkthrough's order. */
        public List<Route> routesOf(String characterKey) {
            List<Route> out = new ArrayList<>();
            for (Route r : routes) if (r.characterKeys.contains(characterKey)) out.add(r);
            return out;
        }

        /** Endings that belong to no character (normal and bad ends). */
        public List<Route> unattachedRoutes() {
            List<Route> out = new ArrayList<>();
            for (Route r : routes) if (r.characterKeys.isEmpty()) out.add(r);
            return out;
        }

        /** A readable name for where the walkthrough was taken from. */
        public String sourceName() {
            return sourceLabel(source);
        }
    }

    /** A readable name for a walkthrough source id. */
    public static String sourceLabel(String source) {
        if ("seiya".equals(source)) return "誠也の部屋";
        if ("sagaoz_foolmaker".equals(source)) return "sagaoz";
        return source == null || source.isEmpty() ? "NextMoe" : source;
    }

    /** Parses GET /v2/catalog/walkthroughs/{id}. Throws when the chart cannot be followed. */
    public static Walkthrough parse(JSONObject detail) throws JSONException {
        JSONObject chart = detail.getJSONObject("chart");
        Map<String, JSONObject> segments = new LinkedHashMap<>();
        for (JSONObject s : objects(chart.optJSONArray("segments"))) segments.put(s.getString("key"), s);
        Map<String, JSONObject> endings = new LinkedHashMap<>();
        for (JSONObject e : objects(chart.optJSONArray("endings"))) endings.put(e.getString("key"), e);
        Map<String, JSONObject> entries = new HashMap<>();
        for (JSONObject e : objects(chart.optJSONArray("entries"))) entries.put(e.getString("key"), e);

        Map<String, String[]> saveAt = new HashMap<>();
        Map<String, String> segmentToEnding = new HashMap<>();
        Set<String> collectSaves = new HashSet<>();
        for (JSONObject s : segments.values()) {
            JSONArray steps = s.optJSONArray("steps");
            for (int i = 0; steps != null && i < steps.length(); i++) {
                JSONObject st = steps.getJSONObject(i);
                String key = str(st, "save_key");
                if ("save".equals(st.optString("step_type")) && key != null && !saveAt.containsKey(key)) {
                    saveAt.put(key, new String[] {s.getString("key"), String.valueOf(i)});
                }
            }
            JSONObject to = s.getJSONObject("to_node");
            JSONObject from = s.getJSONObject("from_node");
            if ("ending".equals(to.optString("node_type"))) {
                String ending = str(to, "key");
                if (ending != null && !segmentToEnding.containsKey(ending)) segmentToEnding.put(ending, s.getString("key"));
            }
            if ("collect".equals(to.optString("node_type")) && "save".equals(from.optString("node_type"))) {
                String save = str(from, "key");
                if (save != null) collectSaves.add(save);
            }
        }

        Resolver resolver = new Resolver(segments, endings, entries, saveAt, segmentToEnding);
        List<Route> routes = new ArrayList<>();
        for (JSONObject e : endings.values()) {
            if (e.optBoolean("after")) continue;
            String segKey = segmentToEnding.get(e.getString("key"));
            if (segKey == null) continue;
            JSONObject seg = segments.get(segKey);
            String[] root = new String[1];
            List<Step> steps = resolver.prefix(seg.getJSONObject("from_node"), root, 0);
            steps.addAll(resolver.segmentSteps(seg, -1));
            List<String> chars = new ArrayList<>();
            JSONArray ck = e.optJSONArray("character_keys");
            for (int i = 0; ck != null && i < ck.length(); i++) chars.add(ck.getString(i));
            routes.add(new Route(e.getString("key"), text(e, "name"), e.optString("ending_type", ""),
                    Collections.unmodifiableList(chars), root[0], Collections.unmodifiableList(steps), -1));
        }

        List<Route> settledRoutes = new ArrayList<>(routes.size());
        for (Route r : routes) {
            int lastBranch = lastBranch(r, routes);
            int settled = -1;
            for (int i = lastBranch + 1; i < r.steps.size(); i++) {
                Step st = r.steps.get(i);
                if (st.kind == Kind.ROUTE || (st.kind == Kind.SAVE && collectSaves.contains(st.saveKey))) {
                    settled = i;
                    break;
                }
            }
            settledRoutes.add(new Route(r.key, r.name, r.type, r.characterKeys, r.root, r.steps, settled));
        }

        List<Character> characters = new ArrayList<>();
        for (JSONObject c : objects(detail.optJSONArray("characters"))) {
            String zh = localized(c);
            String display = c.optString("display_name", c.optString("name", ""));
            characters.add(new Character(c.getString("key"), new Text(zh, display), str(c, "character_id")));
        }
        return new Walkthrough(detail.optString("id"), detail.optString("work_id"), detail.optString("source"),
                str(detail, "source_url"), str(detail, "source_updated_on"),
                Collections.unmodifiableList(characters), Collections.unmodifiableList(settledRoutes));
    }

    /**
     * Index in {@code r}'s steps of the last choice where some other ending's path leaves it, or -1.
     * Paths are compared step by step while they share chart steps, then by choice text, because
     * walkthroughs often repeat the same choices in separate segments.
     */
    static int lastBranch(Route r, List<Route> all) {
        List<Integer> mine = choiceIndexes(r);
        int last = -1;
        for (Route q : all) {
            if (q == r || !q.root.equals(r.root)) continue;
            int common = 0;
            int limit = Math.min(r.steps.size(), q.steps.size());
            while (common < limit && r.steps.get(common).id.equals(q.steps.get(common).id)) common++;
            List<Integer> a = from(mine, common);
            List<Integer> b = from(choiceIndexes(q), common);
            int n = 0;
            while (n < a.size() && n < b.size() && sameChoice(r.steps.get(a.get(n)), q.steps.get(b.get(n)))) n++;
            if (n < a.size() && n < b.size()) last = Math.max(last, a.get(n));
        }
        return last;
    }

    private static boolean sameChoice(Step a, Step b) {
        return a.kind == b.kind && norm(a.text.primary()).equals(norm(b.text.primary()));
    }

    private static List<Integer> choiceIndexes(Route r) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < r.steps.size(); i++) {
            Kind k = r.steps.get(i).kind;
            if (k == Kind.PICK || k == Kind.ANY) out.add(i);
        }
        return out;
    }

    private static List<Integer> from(List<Integer> list, int min) {
        List<Integer> out = new ArrayList<>();
        for (int i : list) if (i >= min) out.add(i);
        return out;
    }

    /** Follows saves and endings back to an entry. */
    private static final class Resolver {
        final Map<String, JSONObject> segments;
        final Map<String, JSONObject> endings;
        final Map<String, JSONObject> entries;
        final Map<String, String[]> saveAt;
        final Map<String, String> segmentToEnding;

        Resolver(Map<String, JSONObject> segments, Map<String, JSONObject> endings, Map<String, JSONObject> entries,
                 Map<String, String[]> saveAt, Map<String, String> segmentToEnding) {
            this.segments = segments;
            this.endings = endings;
            this.entries = entries;
            this.saveAt = saveAt;
            this.segmentToEnding = segmentToEnding;
        }

        List<Step> prefix(JSONObject node, String[] root, int depth) throws JSONException {
            if (depth > MAX_DEPTH) throw new JSONException("walkthrough chart loops");
            String type = node.optString("node_type");
            String key = str(node, "key");
            if ("entry".equals(type)) {
                root[0] = key == null ? "start" : key;
                List<Step> out = new ArrayList<>();
                JSONObject entry = key == null ? null : entries.get(key);
                String unlock = entry == null ? null : str(entry, "unlocked_by_ending_key");
                if (unlock != null && endings.containsKey(unlock)) {
                    out.add(new Step(Kind.REQ, text(endings.get(unlock), "name"), null, false, "entry:" + key));
                }
                return out;
            }
            if ("save".equals(type)) {
                String[] at = saveAt.get(key);
                if (at == null) throw new JSONException("save " + key + " is never reached");
                JSONObject seg = segments.get(at[0]);
                List<Step> out = prefix(seg.getJSONObject("from_node"), root, depth + 1);
                out.addAll(segmentSteps(seg, Integer.parseInt(at[1])));
                return out;
            }
            if ("ending".equals(type)) {
                String segKey = segmentToEnding.get(key);
                if (segKey == null) throw new JSONException("ending " + key + " is never reached");
                JSONObject seg = segments.get(segKey);
                List<Step> out = prefix(seg.getJSONObject("from_node"), root, depth + 1);
                out.addAll(segmentSteps(seg, -1));
                return out;
            }
            throw new JSONException("unknown node " + type);
        }

        /** Steps of one segment, up to and including {@code upTo} (-1 = all). */
        List<Step> segmentSteps(JSONObject seg, int upTo) throws JSONException {
            String segKey = seg.getString("key");
            List<Step> out = new ArrayList<>();
            String condition = str(seg, "condition");
            if (condition != null) {
                String zh = localizedIn(seg.optJSONObject("condition_localized"));
                out.add(new Step(Kind.COND, new Text(zh, condition), null, false, segKey + ":cond"));
            }
            JSONArray required = seg.optJSONArray("requires_ending_keys");
            for (int i = 0; required != null && i < required.length(); i++) {
                JSONObject ending = endings.get(required.getString(i));
                if (ending != null) out.add(new Step(Kind.REQ, text(ending, "name"), null, false, segKey + ":req" + i));
            }
            JSONArray steps = seg.optJSONArray("steps");
            int end = steps == null ? 0 : (upTo < 0 ? steps.length() : Math.min(steps.length(), upTo + 1));
            for (int i = 0; i < end; i++) {
                Step step = step(steps.getJSONObject(i), segKey + ":" + i);
                if (step != null) out.add(step);
            }
            return out;
        }
    }

    private static Step step(JSONObject st, String id) {
        String type = st.optString("step_type");
        String raw = st.optString("text", "");
        if (st.isNull("text")) raw = "";
        switch (type) {
            case "save":
                return new Step(Kind.SAVE, new Text(null, ""), str(st, "save_key"), false, id);
            case "choice": {
                if (st.optBoolean("achievement")) return null;
                JSONArray alternatives = st.optJSONArray("alternatives");
                boolean any = alternatives != null && alternatives.length() > 0;
                return new Step(any ? Kind.ANY : Kind.PICK, new Text(localized(st), raw), null,
                        raw.startsWith("★"), id);
            }
            case "heading": {
                boolean route = ROUTE_HEAD.matcher(raw).find() && !AFTER_HEAD.matcher(raw).find()
                        && !DATE_HEAD.matcher(raw).find();
                return new Step(route ? Kind.ROUTE : Kind.OTHER, new Text(localized(st), raw), null, false, id);
            }
            default:
                return new Step(Kind.OTHER, new Text(localized(st), raw), null, false, id);
        }
    }

    /** Letters only, so "……そうだね！" and "そうだね" compare equal. */
    public static String norm(String s) {
        return s == null ? "" : NOISE.matcher(s).replaceAll("");
    }

    private static Text text(JSONObject o, String field) {
        return new Text(localized(o), o.optString(field, ""));
    }

    private static String localized(JSONObject o) {
        return localizedIn(o.optJSONObject("localized"));
    }

    private static String localizedIn(JSONObject localized) {
        if (localized == null) return null;
        JSONObject zh = localized.optJSONObject("zh-Hans");
        return zh == null ? null : blankToNull(zh.optString("value", null));
    }

    public static String str(JSONObject o, String field) {
        if (o == null || o.isNull(field)) return null;
        return blankToNull(o.optString(field, null));
    }

    private static String blankToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s;
    }

    public static List<JSONObject> objects(JSONArray array) {
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; array != null && i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o != null) out.add(o);
        }
        return out;
    }
}
