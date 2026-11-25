package com.yuki.yukihub.guide;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Loads a game's walkthroughs from NextMoe's public catalog (no account, no key) and keeps them,
 * with the character pictures, in the cache directory. The app fills it quietly when a game is
 * matched, so the in-game sheet usually opens offline, and the anonymous quota (30 calls a minute,
 * 1,000 a day per address) is spent about once a fortnight per game.
 *
 * Blocking: call it off the UI thread.
 */
public final class GuideClient {
    private static final String BASE = "https://api.nextmoe.dev/v2/catalog/";
    private static final String USER_AGENT = "KireiBox (https://github.com/Yukin0a/KireiBox)";
    private static final long FRESH_MS = 14L * 24 * 60 * 60 * 1000;
    private static final long EMPTY_FRESH_MS = 24L * 60 * 60 * 1000;
    private static final int MAX_WALKTHROUGHS = 3;
    /** 3: pictures come with the work's roster plus each character's Bangumi id as a second source. */
    private static final int CACHE_VERSION = 3;
    /** Bangumi's own image host is often unreachable from mainland China; this mirror serves it (as the app's covers do). */
    private static final String BANGUMI_MIRROR = "https://imagesp.yurari.moe/bangumi/";
    /** Image hosts (like the app's own cover downloads) answer browsers more reliably than bots. */
    private static final String BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36";
    private static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;

    public enum Status { OK, NONE, UNMATCHED, LIMITED, ERROR }

    /** Download progress; called on the loading thread. */
    public interface Progress {
        /**
         * @param fraction how far along, 0..1; never goes backwards
         * @param what what is being downloaded right now, e.g. "正在下载「誠也の部屋」的攻略"
         */
        void onProgress(float fraction, String what);
    }

    /**
     * Splits the download into stages of fixed share (work, catalog, each walkthrough, roster,
     * each picture), so the bar only moves forward even though the step count is only known late.
     */
    private static final class Counter {
        final Progress listener;
        float last;

        Counter(Progress listener) {
            this.listener = listener;
        }

        void report(float fraction, String what) {
            last = Math.max(last, Math.min(1f, fraction));
            if (listener != null) listener.onProgress(last, what);
        }

        /** Step {@code index} of {@code count} inside the stage spanning {@code from}..{@code to}. */
        void report(float from, float to, int index, int count, String what) {
            report(from + (to - from) * index / Math.max(1, count), what);
        }
    }

    /** A character's picture: the catalog image when it is safe to show, else the full figure. */
    /**
     * Where a character's picture can be had: NextMoe's catalog image, and the same character on
     * Bangumi as a second source for networks that cannot reach NextMoe's image host.
     */
    public static final class Portrait {
        /** NextMoe's image, or null. */
        public final String url;
        /** The character's Bangumi id, or null. */
        public final String bangumiId;

        Portrait(String url, String bangumiId) {
            this.url = url;
            this.bangumiId = bangumiId;
        }

        /** Stable cache key whichever source ends up serving it. */
        public String key() {
            return url != null ? url : "bangumi-character:" + bangumiId;
        }
    }

    /** A NextMoe work found by {@link #search}. */
    public static final class WorkHit {
        public final String id;
        public final GuideModel.Text title;
        public final String year;

        WorkHit(String id, GuideModel.Text title, String year) {
            this.id = id;
            this.title = title;
            this.year = year;
        }
    }

    public static final class Result {
        public final Status status;
        public final String workId;
        /** The matched work's name, so a wrong match shows; null when unknown. */
        public final GuideModel.Text workTitle;
        public final List<GuideModel.Walkthrough> walkthroughs;
        /** By catalog character id. */
        public final Map<String, Portrait> portraits;
        /** The work's roster names (letters only) with their pictures, for characters without a usable id. */
        final Map<String, Portrait> portraitsByName;
        /** True when this came from an old cache because the network failed. */
        public final boolean stale;

        Result(Status status, String workId, GuideModel.Text workTitle, List<GuideModel.Walkthrough> walkthroughs,
               Map<String, Portrait> portraits, boolean stale) {
            this.status = status;
            this.workId = workId;
            this.workTitle = workTitle;
            this.walkthroughs = walkthroughs;
            this.portraits = portraits;
            this.portraitsByName = new HashMap<>();
            this.stale = stale;
        }

        private Portrait unique(String n, boolean suffix) {
            Portrait found = null;
            int matches = 0;
            for (Map.Entry<String, Portrait> e : portraitsByName.entrySet()) {
                if (suffix ? e.getKey().endsWith(n) : e.getKey().startsWith(n)) {
                    found = e.getValue();
                    matches++;
                }
            }
            return matches == 1 ? found : null;
        }

        /**
         * The picture for a walkthrough character: by catalog id, else by name against the work's
         * roster ("一葉" finds "渚 一葉" when no one else ends that way). Null when nothing fits.
         */
        public Portrait portraitFor(GuideModel.Character c) {
            if (c == null) return null;
            Portrait byId = c.characterId == null ? null : portraits.get(c.characterId);
            if (byId != null) return byId;
            for (String name : new String[] {c.name.ja, c.name.zh}) {
                String n = GuideModel.norm(name);
                if (n.isEmpty()) continue;
                Portrait exact = portraitsByName.get(n);
                if (exact != null) return exact;
                // A given name ("一葉" → "渚一葉") first; a family name only when that finds nothing,
                // so "一葉の父" never makes "一葉" ambiguous.
                Portrait byGiven = unique(n, true);
                if (byGiven != null) return byGiven;
                Portrait byFamily = unique(n, false);
                if (byFamily != null) return byFamily;
            }
            return null;
        }

        static Result of(Status status) {
            return new Result(status, null, null, Collections.emptyList(), Collections.emptyMap(), false);
        }
    }

    private final File dir;

    public GuideClient(File cacheDir) {
        this.dir = new File(cacheDir, "kirei-guide");
    }

    /**
     * @param nextmoeId the game's NextMoe work id when the library knows it
     * @param refs      comma-separated {@code source:id} refs (vndb:v123, bangumi:456) to resolve otherwise
     */
    public Result load(String nextmoeId, String refs, boolean refresh) {
        return load(nextmoeId, refs, refresh, null);
    }

    /** As {@link #load(String, String, boolean)}; a fresh download also fetches the character pictures. */
    public Result load(String nextmoeId, String refs, boolean refresh, Progress progress) {
        String key = nextmoeId != null && !nextmoeId.isEmpty() ? "nextmoe:" + nextmoeId : (refs == null ? "" : refs);
        if (key.isEmpty()) return Result.of(Status.UNMATCHED);
        File file = new File(dir, "work-" + sha1(key) + ".json");
        JSONObject cached = read(file);
        if (cached != null && !refresh) {
            long age = System.currentTimeMillis() - cached.optLong("at");
            boolean empty = !"ok".equals(cached.optString("status"));
            if (age >= 0 && age < (empty ? EMPTY_FRESH_MS : FRESH_MS)) return fromCache(cached, false);
        }
        try {
            Counter counter = new Counter(progress);
            counter.report(0.02f, "正在查找作品");
            JSONObject fetched = fetch(nextmoeId, refs, counter);
            write(file, fetched);
            Result result = fromCache(fetched, false);
            prefetchPortraits(result, counter);
            return result;
        } catch (LimitedException limited) {
            return cached != null ? fromCache(cached, true) : Result.of(Status.LIMITED);
        } catch (IOException | JSONException error) {
            return cached != null ? fromCache(cached, true) : Result.of(Status.ERROR);
        }
    }

    /** True when a recent enough answer for this game is already cached: loading it needs no network. */
    public boolean isFresh(String nextmoeId, String refs) {
        String key = nextmoeId != null && !nextmoeId.isEmpty() ? "nextmoe:" + nextmoeId : (refs == null ? "" : refs);
        if (key.isEmpty()) return true;
        JSONObject cached = read(new File(dir, "work-" + sha1(key) + ".json"));
        if (cached == null) return false;
        long age = System.currentTimeMillis() - cached.optLong("at");
        boolean empty = !"ok".equals(cached.optString("status"));
        return age >= 0 && age < (empty ? EMPTY_FRESH_MS : FRESH_MS);
    }

    private JSONObject fetch(String nextmoeId, String refs, Counter counter) throws IOException, JSONException {
        JSONObject out = new JSONObject().put("v", CACHE_VERSION).put("at", System.currentTimeMillis());
        String workId = nextmoeId;
        JSONObject work = null;
        if (workId == null || workId.isEmpty()) {
            JSONArray works = get("works?nsfw=true&refs=" + enc(refs)).optJSONArray("items");
            work = works != null && works.length() > 0 ? works.getJSONObject(0) : null;
            workId = work == null ? null : work.optString("id", null);
        }
        if (workId == null || workId.isEmpty()) return out.put("status", "unmatched");
        out.put("work", workId);
        if (work == null) {
            counter.report(0.06f, "正在读取作品信息");
            work = get("works/" + enc(workId) + "?nsfw=true");
        }
        GuideModel.Text title = workTitle(work);
        if (title != null) out.put("title_ja", title.ja).put("title_zh", title.zh);
        counter.report(0.1f, "正在读取攻略目录");
        JSONArray list = get("walkthroughs?nsfw=true&limit=20&work_id=" + enc(workId)).optJSONArray("items");
        List<JSONObject> items = GuideModel.objects(list);
        // 誠也の部屋 first: it carries route headings and affection notes; then sagaoz; then the rest.
        Collections.sort(items, (a, b) -> rank(a.optString("source")) - rank(b.optString("source")));
        int planned = Math.min(MAX_WALKTHROUGHS, items.size());
        int tried = 0;
        JSONArray details = new JSONArray();
        Set<String> characterIds = new LinkedHashSet<>();
        for (JSONObject item : items) {
            if (details.length() >= MAX_WALKTHROUGHS) break;
            counter.report(0.15f, 0.6f, Math.min(tried++, planned), planned,
                    "正在下载「" + GuideModel.sourceLabel(item.optString("source")) + "」的攻略");
            JSONObject detail = get("walkthroughs/" + enc(item.getString("id")) + "?nsfw=true");
            try {
                GuideModel.parse(detail);
            } catch (JSONException broken) {
                continue;
            }
            details.put(detail);
            for (JSONObject c : GuideModel.objects(detail.optJSONArray("characters"))) {
                String id = GuideModel.str(c, "character_id");
                if (id != null) characterIds.add(id);
            }
        }
        out.put("walkthroughs", details);
        if (details.length() == 0) return out.put("status", "none");
        // The work's roster names everyone (walkthroughs sometimes point at another record of the
        // same person); one batch read then brings each one's picture and Bangumi id.
        counter.report(0.62f, "正在下载角色表");
        Set<String> ids = new LinkedHashSet<>(characterIds);
        JSONArray roster = get("works/" + enc(workId) + "/characters?nsfw=true&limit=100").optJSONArray("items");
        for (JSONObject c : GuideModel.objects(roster)) {
            String id = GuideModel.str(c, "id");
            if (id != null) ids.add(id);
        }
        JSONArray characters = new JSONArray();
        List<String> all = new ArrayList<>(ids);
        for (int from = 0; from < all.size(); from += 100) {
            String batch = String.join(",", all.subList(from, Math.min(all.size(), from + 100)));
            JSONArray got = get("characters?nsfw=true&include=image,refs&ids=" + enc(batch)).optJSONArray("items");
            for (JSONObject c : GuideModel.objects(got)) characters.put(slimCharacter(c));
        }
        out.put("characters", characters);
        return out.put("status", "ok");
    }

    private static JSONObject slimCharacter(JSONObject c) throws JSONException {
        String bangumi = null;
        for (JSONObject ref : GuideModel.objects(c.optJSONArray("refs"))) {
            if ("bangumi".equals(ref.optString("source"))) bangumi = GuideModel.str(ref, "external_id");
        }
        return new JSONObject()
                .put("id", c.optString("id"))
                .put("name", c.optString("display_name", ""))
                .put("image", c.optJSONObject("image"))
                .put("bangumi", bangumi);
    }

    private static int rank(String source) {
        if ("seiya".equals(source)) return 0;
        if ("sagaoz_foolmaker".equals(source)) return 1;
        return 2;
    }

    private static Result fromCache(JSONObject cached, boolean stale) {
        String status = cached.optString("status");
        if ("unmatched".equals(status)) return Result.of(Status.UNMATCHED);
        String workId = cached.optString("work", null);
        String titleJa = GuideModel.str(cached, "title_ja");
        GuideModel.Text title = titleJa == null ? null : new GuideModel.Text(GuideModel.str(cached, "title_zh"), titleJa);
        if (!"ok".equals(status)) return new Result(Status.NONE, workId, title, Collections.emptyList(), Collections.emptyMap(), stale);
        List<GuideModel.Walkthrough> walkthroughs = new ArrayList<>();
        for (JSONObject detail : GuideModel.objects(cached.optJSONArray("walkthroughs"))) {
            try {
                walkthroughs.add(GuideModel.parse(detail));
            } catch (JSONException ignored) {
                // A chart that cannot be followed is skipped, the others still show.
            }
        }
        if (walkthroughs.isEmpty()) return new Result(Status.NONE, workId, title, walkthroughs, Collections.emptyMap(), stale);
        Map<String, Portrait> portraits = new HashMap<>();
        Map<String, Portrait> byName = new HashMap<>();
        for (JSONObject c : GuideModel.objects(cached.optJSONArray("characters"))) {
            // The catalog image only: "figure" is a design sheet of several poses, not one picture.
            Portrait p = portrait(c.optJSONObject("image"), GuideModel.str(c, "bangumi"));
            if (p == null) continue;
            portraits.put(c.optString("id"), p);
            String name = GuideModel.norm(c.optString("name", ""));
            if (!name.isEmpty()) byName.put(name, p);
        }
        Result result = new Result(Status.OK, workId, title, Collections.unmodifiableList(walkthroughs),
                Collections.unmodifiableMap(portraits), stale);
        result.portraitsByName.putAll(byName);
        return result;
    }

    /** Works matching {@code query}, best first. Throws when NextMoe cannot be reached. */
    public List<WorkHit> search(String query) throws IOException {
        try {
            List<WorkHit> hits = new ArrayList<>();
            JSONArray items = get("works?nsfw=true&limit=10&q=" + enc(query)).optJSONArray("items");
            for (JSONObject item : GuideModel.objects(items)) {
                GuideModel.Text title = workTitle(item);
                String id = GuideModel.str(item, "id");
                if (id == null || title == null) continue;
                String date = GuideModel.str(item, "release_date");
                hits.add(new WorkHit(id, title, date == null || date.length() < 4 ? null : date.substring(0, 4)));
            }
            return hits;
        } catch (JSONException error) {
            throw new IOException(error);
        }
    }

    /** How many walkthroughs NextMoe has for a work; -1 when it cannot say right now. */
    public int walkthroughCount(String workId) {
        try {
            JSONArray items = get("walkthroughs?nsfw=true&limit=20&work_id=" + enc(workId)).optJSONArray("items");
            return items == null ? 0 : items.length();
        } catch (IOException | JSONException error) {
            return -1;
        }
    }

    /** Why the last picture could not be had (host and reason), or null; for the sheet's note. */
    public volatile String lastImageError;

    /**
     * A character's picture from the cache directory, downloading it once: NextMoe's image first,
     * then the same character on Bangumi through the mirror, then Bangumi directly. Null when no
     * source answers; {@link #lastImageError} then says why.
     */
    public byte[] imageBytes(Portrait p) {
        File file = new File(dir, "img/" + sha1Full(p.key()));
        if (file.isFile()) {
            try {
                return Files.readAllBytes(file.toPath());
            } catch (IOException ignored) {
                // Download again.
            }
        }
        if (p.url != null) {
            for (int attempt = 0; attempt < 2; attempt++) {
                byte[] bytes = download(p.url, file, 0, null);
                if (bytes != null) return bytes;
            }
        }
        if (p.bangumiId != null) {
            String original = bangumiImage(p.bangumiId);
            if (original != null) {
                byte[] bytes = download(BANGUMI_MIRROR + original, file, 0, "https://bgm.tv/");
                if (bytes == null) bytes = download(original, file, 0, "https://bgm.tv/");
                if (bytes != null) return bytes;
            }
        }
        return null;
    }

    /** Bangumi answers its character image address with a redirect; null when it gives none. */
    private String bangumiImage(String id) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL("https://api.bgm.tv/v0/characters/" + enc(id) + "/image?type=medium").openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(10_000);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            int code = connection.getResponseCode();
            String location = connection.getHeaderField("Location");
            if (code >= 300 && code < 400 && location != null && location.startsWith("http")) return location;
            lastImageError = "api.bgm.tv HTTP " + code;
            return null;
        } catch (IOException | RuntimeException error) {
            lastImageError = "api.bgm.tv " + reason(error);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static String reason(Exception error) {
        if (error instanceof java.net.UnknownHostException) return "域名解析失败";
        if (error instanceof java.net.SocketTimeoutException) return "连接超时";
        if (error instanceof javax.net.ssl.SSLException) return "安全连接失败";
        if (error instanceof java.net.ConnectException) return "连不上";
        return error.getClass().getSimpleName();
    }

    /** One GET; follows up to three redirects by hand, since the system will not switch protocols. */
    private byte[] download(String url, File file, int hops, String referer) {
        if (hops > 3) return null;
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(20_000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", BROWSER_USER_AGENT);
            connection.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8");
            if (referer != null) connection.setRequestProperty("Referer", referer);
            int code = connection.getResponseCode();
            if (code >= 300 && code < 400) {
                String next = connection.getHeaderField("Location");
                connection.disconnect();
                connection = null;
                return next == null ? null : download(new URL(new URL(url), next).toString(), file, hops + 1, referer);
            }
            if (code != 200) {
                lastImageError = new URL(url).getHost() + " HTTP " + code;
                return null;
            }
            byte[] bytes;
            try (InputStream in = connection.getInputStream()) {
                bytes = readCapped(in);
            }
            if (bytes == null) return null;
            File parent = file.getParentFile();
            if (parent != null && (parent.isDirectory() || parent.mkdirs())) {
                File temp = new File(file.getPath() + ".part");
                try (FileOutputStream out = new FileOutputStream(temp)) {
                    out.write(bytes);
                }
                if (!temp.renameTo(file)) temp.delete();
            }
            return bytes;
        } catch (IOException | RuntimeException error) {
            String host;
            try {
                host = new URL(url).getHost();
            } catch (IOException bad) {
                host = url;
            }
            lastImageError = host + " " + reason(error);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** Downloads the pictures of every character with a route, so the sheet shows them offline. */
    public void prefetchPortraits(Result result) {
        prefetchPortraits(result, null);
    }

    private void prefetchPortraits(Result result, Counter counter) {
        if (result.status != Status.OK) return;
        Map<String, Portrait> wanted = new java.util.LinkedHashMap<>();
        Map<String, String> names = new java.util.HashMap<>();
        for (GuideModel.Walkthrough w : result.walkthroughs) {
            for (GuideModel.Character c : w.characters) {
                Portrait p = result.portraitFor(c);
                if (p != null && !w.routesOf(c.key).isEmpty()) {
                    wanted.put(p.key(), p);
                    if (c.name != null && !names.containsKey(p.key())) names.put(p.key(), c.name.primary());
                }
            }
        }
        int index = 0;
        for (Portrait p : wanted.values()) {
            if (Thread.currentThread().isInterrupted()) return;
            if (counter != null) {
                String name = names.get(p.key());
                counter.report(0.7f, 1f, index, wanted.size(),
                        name == null || name.isEmpty() ? "正在下载角色立绘" : "正在下载「" + name + "」的立绘");
            }
            imageBytes(p);
            index++;
        }
        if (counter != null) counter.report(1f, "下载完成");
    }

    private static GuideModel.Text workTitle(JSONObject work) {
        if (work == null) return null;
        String original = GuideModel.str(work, "display_name");
        if (original == null) return null;
        JSONObject localized = work.optJSONObject("localized");
        JSONObject zh = localized == null ? null : localized.optJSONObject("zh-Hans");
        return new GuideModel.Text(zh == null ? null : GuideModel.str(zh, "value"), original);
    }

    private static byte[] readCapped(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) {
            out.write(buffer, 0, n);
            if (out.size() > MAX_IMAGE_BYTES) return null;
        }
        return out.toByteArray();
    }

    /**
     * Pictures the catalog rates safe or suggestive: this is the player's own game, so its usual
     * character art is fine; only explicit images stay off the menu.
     */
    static Portrait portrait(JSONObject image, String bangumiId) {
        String url = image == null ? null : GuideModel.str(image, "url");
        String sexual = image == null ? null : GuideModel.str(image, "sexual");
        if (url != null && (!url.startsWith("http") || "explicit".equals(sexual))) url = null;
        if ("explicit".equals(sexual)) return null;
        if (url == null && bangumiId == null) return null;
        return new Portrait(url, bangumiId);
    }

    private static final class LimitedException extends IOException {
        LimitedException() {
            super("NextMoe rate limit");
        }
    }

    private static JSONObject get(String path) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(BASE + path).openConnection();
        connection.setConnectTimeout(10_000);
        connection.setReadTimeout(15_000);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", USER_AGENT);
        try {
            int code = connection.getResponseCode();
            if (code == 429) throw new LimitedException();
            if (code == 404) return new JSONObject();
            if (code < 200 || code >= 300) throw new IOException("NextMoe HTTP " + code);
            try (InputStream in = connection.getInputStream()) {
                return new JSONObject(new String(readAll(in), StandardCharsets.UTF_8));
            }
        } finally {
            connection.disconnect();
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    private static JSONObject read(File file) {
        if (!file.isFile()) return null;
        try {
            JSONObject o = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            return o.optInt("v") == CACHE_VERSION ? o : null;
        } catch (IOException | JSONException error) {
            return null;
        }
    }

    private void write(File file, JSONObject data) {
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        File temp = new File(file.getPath() + ".part");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(data.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException error) {
            temp.delete();
            return;
        }
        if (!temp.renameTo(file)) temp.delete();
    }

    private static String enc(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static String sha1(String value) {
        return sha1Full(value).substring(0, 20);
    }

    private static String sha1Full(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder();
            for (byte b : digest) out.append(String.format("%02x", b));
            return out.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
