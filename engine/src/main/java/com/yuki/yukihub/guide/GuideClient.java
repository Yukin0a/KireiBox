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
    private static final int CACHE_VERSION = 1;
    private static final int MAX_IMAGE_BYTES = 4 * 1024 * 1024;

    public enum Status { OK, NONE, UNMATCHED, LIMITED, ERROR }

    /** Download progress; called on the loading thread. {@code total} can grow as the chart reveals more. */
    public interface Progress {
        void onProgress(int done, int total);
    }

    /** Counts calls as they finish. */
    private static final class Counter {
        final Progress listener;
        int done;
        int total;

        Counter(Progress listener, int total) {
            this.listener = listener;
            this.total = total;
        }

        void add(int more) {
            total += more;
            report();
        }

        void step() {
            done++;
            report();
        }

        void report() {
            if (listener != null) listener.onProgress(Math.min(done, total), Math.max(1, total));
        }
    }

    /** A character's picture: the catalog image when it is safe to show, else the full figure. */
    public static final class Portrait {
        public final String url;
        public final int width;
        public final int height;

        Portrait(String url, int width, int height) {
            this.url = url;
            this.width = width;
            this.height = height;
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
        /** True when this came from an old cache because the network failed. */
        public final boolean stale;

        Result(Status status, String workId, GuideModel.Text workTitle, List<GuideModel.Walkthrough> walkthroughs,
               Map<String, Portrait> portraits, boolean stale) {
            this.status = status;
            this.workId = workId;
            this.workTitle = workTitle;
            this.walkthroughs = walkthroughs;
            this.portraits = portraits;
            this.stale = stale;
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
            Counter counter = new Counter(progress, 3);
            counter.report();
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
        counter.step();
        if (workId == null || workId.isEmpty()) return out.put("status", "unmatched");
        out.put("work", workId);
        if (work == null) work = get("works/" + enc(workId) + "?nsfw=true");
        counter.step();
        GuideModel.Text title = workTitle(work);
        if (title != null) out.put("title_ja", title.ja).put("title_zh", title.zh);
        JSONArray list = get("walkthroughs?nsfw=true&limit=20&work_id=" + enc(workId)).optJSONArray("items");
        List<JSONObject> items = GuideModel.objects(list);
        // 誠也の部屋 first: it carries route headings and affection notes; then sagaoz; then the rest.
        Collections.sort(items, (a, b) -> rank(a.optString("source")) - rank(b.optString("source")));
        counter.step();
        counter.add(Math.min(MAX_WALKTHROUGHS, items.size()) + 1);
        JSONArray details = new JSONArray();
        Set<String> characterIds = new LinkedHashSet<>();
        for (JSONObject item : items) {
            if (details.length() >= MAX_WALKTHROUGHS) break;
            JSONObject detail = get("walkthroughs/" + enc(item.getString("id")) + "?nsfw=true");
            counter.step();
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
        JSONArray characters = new JSONArray();
        if (!characterIds.isEmpty()) {
            List<String> ids = new ArrayList<>(characterIds);
            for (int from = 0; from < ids.size(); from += 100) {
                String batch = String.join(",", ids.subList(from, Math.min(ids.size(), from + 100)));
                JSONArray got = get("characters?nsfw=true&ids=" + enc(batch)).optJSONArray("items");
                for (JSONObject c : GuideModel.objects(got)) {
                    characters.put(new JSONObject()
                            .put("id", c.optString("id"))
                            .put("image", c.optJSONObject("image"))
                            .put("figure", c.optJSONObject("figure")));
                }
            }
        }
        counter.step();
        out.put("characters", characters);
        return out.put("status", "ok");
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
        for (JSONObject c : GuideModel.objects(cached.optJSONArray("characters"))) {
            Portrait p = portrait(c.optJSONObject("image"));
            if (p == null) p = portrait(c.optJSONObject("figure"));
            if (p != null) portraits.put(c.optString("id"), p);
        }
        return new Result(Status.OK, workId, title, Collections.unmodifiableList(walkthroughs),
                Collections.unmodifiableMap(portraits), stale);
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

    /** A picture's bytes from the cache directory, downloading it once; null when it cannot be had. */
    public byte[] imageBytes(String url) {
        File file = new File(dir, "img/" + sha1Full(url));
        if (file.isFile()) {
            try {
                return Files.readAllBytes(file.toPath());
            } catch (IOException ignored) {
                // Download again.
            }
        }
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            if (connection.getResponseCode() != 200) return null;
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
        Set<String> wanted = new LinkedHashSet<>();
        for (GuideModel.Walkthrough w : result.walkthroughs) {
            for (GuideModel.Character c : w.characters) {
                Portrait p = c.characterId == null ? null : result.portraits.get(c.characterId);
                if (p != null && !w.routesOf(c.key).isEmpty()) wanted.add(p.url);
            }
        }
        if (counter != null) counter.add(wanted.size());
        for (String url : wanted) {
            if (Thread.currentThread().isInterrupted()) return;
            imageBytes(url);
            if (counter != null) counter.step();
        }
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

    /** Only pictures the catalog rates safe; anything suggestive or explicit stays off the menu. */
    static Portrait portrait(JSONObject image) {
        if (image == null) return null;
        String url = GuideModel.str(image, "url");
        String sexual = GuideModel.str(image, "sexual");
        if (url == null || !url.startsWith("https://")) return null;
        if (sexual != null && !"safe".equals(sexual)) return null;
        return new Portrait(url, image.optInt("width"), image.optInt("height"));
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
