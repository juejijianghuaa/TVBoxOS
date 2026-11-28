package com.github.tvbox.osc.util;

import android.text.TextUtils;

import com.github.catvod.net.OkHttp;
import com.orhanobut.hawk.Hawk;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.Response;

/**
 * TMDB 元数据与视觉资产（海报 / 横版剧照 / ClearArt 艺术字 / 演职员 / 推荐）客户端。
 * 复用系统 OkHttp 网络栈（自动继承代理、DoH 与自定义 SSL 配置）。
 */
public class TmdbHelper {

    public static final String DEFAULT_API = "https://api.tmdb.org";
    public static final String DEFAULT_IMG = "https://images.tmdb.org/t/p";
    public static final String DEFAULT_KEY = "2894d9a1baf7812b451de03c801b0281";

    private static final long REQUEST_TIMEOUT_MS = 6000L;
    private static final long FAIL_RETRY_INTERVAL_MS = 60_000L;
    private static final int MAX_CACHE_ENTRIES = 120;

    private static final Pattern TMDB_ID_PATTERN = Pattern.compile("tmdb-(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern TMDB_TAG_PATTERN = Pattern.compile("\\[tmdb-\\d+\\]", Pattern.CASE_INSENSITIVE);
    private static final Pattern BRACKETS_PATTERN = Pattern.compile("\\[[^\\]]+\\]|【[^】]+】|\\([^)]*\\)|（[^）]*）");
    private static final Pattern YEAR_PATTERN = Pattern.compile("\\b(19|20)\\d{2}\\b.*$");
    private static final Pattern SUFFIX_PATTERN = Pattern.compile(
            "(?:\\.|\\s+)(?:2160p|1080p|720p|4K|WEB-DL|BluRay|H265|H264|AAC|SONYHD|更\\d*|更新至?\\d*|全集|完结|全\\d+集|\\d+集全|第\\s*[0-9零一二三四五六七八九十百千]+\\s*[季集话期卷部]|EP?\\d+|HD|BD|超清|高清|蓝光|国语|中字).*$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_SEASON_PATTERN = Pattern.compile("第\\s*[0-9零一二三四五六七八九十百千]+\\s*[季部]$");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");

    private String api = DEFAULT_API;
    private String img = DEFAULT_IMG;
    private String key = DEFAULT_KEY;

    private final Map<String, JSONObject> cache = new ConcurrentHashMap<>();
    private final Map<String, Long> failTime = new ConcurrentHashMap<>();

    private static final class Holder {
        static final TmdbHelper INSTANCE = new TmdbHelper();
    }

    public static TmdbHelper get() {
        return Holder.INSTANCE;
    }

    private TmdbHelper() {
    }

    public synchronized void syncConfigFromHawk() {
        String newApi = normalizeHost(Hawk.get(HawkConfig.TMDB_API_HOST, DEFAULT_API), DEFAULT_API);
        String newImg = normalizeHost(Hawk.get(HawkConfig.TMDB_IMG_HOST, DEFAULT_IMG), DEFAULT_IMG);
        String rawKey = Hawk.get(HawkConfig.TMDB_API_KEY, DEFAULT_KEY);
        String newKey = TextUtils.isEmpty(rawKey) || TextUtils.isEmpty(rawKey.trim()) ? DEFAULT_KEY : rawKey.trim();

        if (!newApi.equals(api) || !newImg.equals(img) || !newKey.equals(key)) {
            api = newApi;
            img = newImg;
            key = newKey;
            clearCache();
        }
    }

    public void clearCache() {
        cache.clear();
        failTime.clear();
    }

    public void forget(String title) {
        if (TextUtils.isEmpty(title)) return;
        String trimmed = title.trim();
        String prefix = trimmed + "\n";
        for (String key : new ArrayList<>(cache.keySet())) {
            if (trimmed.equals(key) || key.startsWith(prefix)) {
                cache.remove(key);
            }
        }
        for (String key : new ArrayList<>(failTime.keySet())) {
            if (trimmed.equals(key) || key.startsWith(prefix)) {
                failTime.remove(key);
            }
        }
    }

    /**
     * 判断两个标题是否只是集数后缀抖动（如 "庆余年" vs "庆余年 第1集"），避免切集闪烁与重复请求。
     */
    public static boolean isSameTitle(String oldTitle, String newTitle) {
        if (TextUtils.isEmpty(oldTitle) || TextUtils.isEmpty(newTitle)) return false;
        String a = oldTitle.trim();
        String b = newTitle.trim();
        if (a.equals(b)) return true;
        String shorter = a.length() <= b.length() ? a : b;
        String longer = a.length() <= b.length() ? b : a;
        if (shorter.length() < 2 || !longer.startsWith(shorter)) return false;
        String rawSuffix = longer.substring(shorter.length());
        String rest = rawSuffix.replaceAll("^[:：\\-—_|·\\s]+", "").trim();
        if (rest.isEmpty()) return true;
        boolean hadSeparator = rest.length() != rawSuffix.trim().length();
        if (hadSeparator && rest.matches("^[0-9零一二三四五六七八九十百千]+$")) return true;
        return rest.matches("^第[0-9零一二三四五六七八九十百千]+[集话期卷季部]?.*$")
                || rest.matches("^[0-9]+[集话期卷季].*$");
    }

    public JSONObject getDetail(String title, String year) {
        if (TextUtils.isEmpty(title) || TextUtils.isEmpty(title.trim())) return null;
        syncConfigFromHawk();

        String rawTitle = title.trim();
        String safeYear = TextUtils.isEmpty(year) || "0".equals(year) || "null".equalsIgnoreCase(year) ? "" : year.trim();
        String cacheKey = safeYear.isEmpty() ? rawTitle : (rawTitle + "\n" + safeYear);
        JSONObject cached = cache.get(cacheKey);
        if (cached != null) {
            boolean emptyResult = cached.optString("poster").isEmpty()
                    && cached.optString("backdrop").isEmpty()
                    && cached.optString("logo").isEmpty();
            if (emptyResult) {
                Long failAt = failTime.get(cacheKey);
                if (failAt != null && System.currentTimeMillis() - failAt < FAIL_RETRY_INTERVAL_MS) {
                    return null;
                }
                cache.remove(cacheKey);
                failTime.remove(cacheKey);
            } else {
                return cached;
            }
        }

        Matcher idMatcher = TMDB_ID_PATTERN.matcher(rawTitle);
        if (idMatcher.find()) {
            JSONObject direct = fetchDirectDetail(idMatcher.group(1));
            if (direct != null) {
                putCache(cacheKey, direct);
                return direct;
            }
        }

        String cleaned = cleanTitle(rawTitle);
        if (!TextUtils.isEmpty(cleaned)) {
            JSONObject res = searchMulti(cleaned, safeYear);
            if (res == null && !TextUtils.isEmpty(safeYear)) {
                res = searchMulti(cleaned, null);
            }
            if (res == null) {
                String baseSeasonTitle = TRAILING_SEASON_PATTERN.matcher(cleaned).replaceAll("").trim();
                if (!baseSeasonTitle.isEmpty() && !baseSeasonTitle.equals(cleaned)) {
                    res = searchMulti(baseSeasonTitle, safeYear);
                    if (res == null && !TextUtils.isEmpty(safeYear)) {
                        res = searchMulti(baseSeasonTitle, null);
                    }
                }
            }
            if (res != null) {
                putCache(cacheKey, res);
                return res;
            }
        }

        putCache(cacheKey, new JSONObject());
        failTime.put(cacheKey, System.currentTimeMillis());
        return null;
    }

    private void putCache(String keyName, JSONObject value) {
        if (cache.size() >= MAX_CACHE_ENTRIES) {
            cache.clear();
            failTime.clear();
        }
        cache.put(keyName, value);
    }

    private JSONObject fetchDirectDetail(String tmdbId) {
        for (String type : new String[]{"movie", "tv"}) {
            JSONObject parsed = fetchDetail(type, tmdbId);
            if (parsed != null) return parsed;
        }
        return null;
    }

    private JSONObject searchMulti(String cleanTitle, String year) {
        try {
            HttpUrl base = HttpUrl.parse(api);
            if (base == null) return null;
            HttpUrl.Builder urlBuilder = base.newBuilder()
                    .addPathSegment("3")
                    .addPathSegment("search")
                    .addPathSegment("multi")
                    .addQueryParameter("api_key", key)
                    .addQueryParameter("language", "zh-CN")
                    .addQueryParameter("query", cleanTitle);
            if (!TextUtils.isEmpty(year) && !"0".equals(year) && !"null".equals(year)) {
                urlBuilder.addQueryParameter("year", year);
            }
            String resStr = requestString(urlBuilder.build().toString());
            if (TextUtils.isEmpty(resStr)) return null;
            JSONObject json = new JSONObject(resStr);
            JSONArray results = json.optJSONArray("results");
            if (results != null) {
                for (int i = 0; i < results.length(); i++) {
                    JSONObject item = results.optJSONObject(i);
                    if (item == null) continue;
                    String mediaType = item.optString("media_type");
                    if ("person".equals(mediaType)) continue;

                    String tmdbId = item.optString("id");
                    if (!TextUtils.isEmpty(tmdbId) && ("movie".equals(mediaType) || "tv".equals(mediaType))) {
                        JSONObject detail = fetchDetail(mediaType, tmdbId);
                        if (detail != null) return detail;
                    }
                    JSONObject parsed = parseDetail(item);
                    if (parsed != null) return parsed;
                }
            }
        } catch (Exception e) {
            LOG.e("TmdbHelper searchMulti error: " + e.getMessage());
        }
        return null;
    }

    private JSONObject fetchDetail(String mediaType, String tmdbId) {
        try {
            HttpUrl base = HttpUrl.parse(api);
            if (base == null) return null;
            String url = base.newBuilder()
                    .addPathSegment("3")
                    .addPathSegment(mediaType)
                    .addPathSegment(tmdbId)
                    .addQueryParameter("api_key", key)
                    .addQueryParameter("language", "zh-CN")
                    .addQueryParameter("append_to_response", "credits,images,reviews,recommendations")
                    .addQueryParameter("include_image_language", "zh,zh-CN,zh-TW,en,null")
                    .build().toString();
            String resStr = requestString(url);
            if (!TextUtils.isEmpty(resStr)) {
                JSONObject json = new JSONObject(resStr);
                if (!json.has("status_code")) {
                    return parseDetail(json);
                }
            }
        } catch (Exception e) {
            LOG.e("TmdbHelper fetchDetail error: " + e.getMessage());
        }
        return null;
    }

    private String requestString(String url) {
        try (Response res = OkHttp.client(REQUEST_TIMEOUT_MS).newCall(
                new okhttp3.Request.Builder()
                        .url(url)
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/122 Safari/537.36")
                        .build()
        ).execute()) {
            if (res.isSuccessful() && res.body() != null) {
                return res.body().string();
            }
        } catch (Exception e) {
            LOG.e("TmdbHelper request failed: " + e.getMessage());
        }
        return "";
    }

    private JSONObject parseDetail(JSONObject json) {
        if (json == null) return null;
        String posterPath = json.optString("poster_path", "");
        String backdropPath = json.optString("backdrop_path", "");
        JSONObject images = json.optJSONObject("images");

        if (TextUtils.isEmpty(posterPath)) {
            posterPath = pickPosterPath(images);
        }
        if (TextUtils.isEmpty(posterPath) && TextUtils.isEmpty(backdropPath)) {
            return null;
        }

        // 竖版海报固定 w780，横版剧照用 w1280 兼顾清晰度与盒子内存安全
        String posterUrl = TextUtils.isEmpty(posterPath) ? "" : (img + "/w780" + posterPath);
        String backdropUrl = TextUtils.isEmpty(backdropPath) ? "" : (img + "/w1280" + backdropPath);
        String logoPath = pickLogoPath(images);
        String logoUrl = TextUtils.isEmpty(logoPath) ? "" : (img + "/w500" + logoPath);

        String title = json.optString("title", json.optString("name", ""));
        String overview = json.optString("overview", "");
        String date = json.optString("release_date", json.optString("first_air_date", ""));
        String year = date.length() >= 4 ? date.substring(0, 4) : "";

        double vote = json.optDouble("vote_average", 0.0);
        String score = vote > 0 ? String.format(Locale.US, "%.1f", vote) : "";

        String area = extractAreas(json);
        String genres = extractGenres(json);
        String tagline = extractTagline(json);

        JSONArray actorsArr = new JSONArray();
        JSONArray directorsArr = new JSONArray();
        List<String> actorNames = new ArrayList<>();
        List<String> directorNames = new ArrayList<>();
        extractCredits(json, actorsArr, directorsArr, actorNames, directorNames);

        JSONArray photosArr = new JSONArray();
        JSONArray photosLargeArr = new JSONArray();
        extractBackdropPhotos(images, backdropPath, photosArr, photosLargeArr);

        JSONArray recsArr = extractRecommendations(json);
        JSONArray commentsArr = extractReviews(json);

        JSONObject result = new JSONObject();
        try {
            result.put("source", "tmdb");
            result.put("title", title);
            result.put("poster", posterUrl);
            result.put("backdrop", backdropUrl);
            result.put("logo", logoUrl);
            result.put("intro", overview);
            result.put("overview", overview);
            result.put("actor", TextUtils.join(" / ", actorNames));
            result.put("director", TextUtils.join(" / ", directorNames));
            result.put("year", year);
            result.put("area", area);
            result.put("genres", genres);
            result.put("type", genres);
            result.put("score", score);
            result.put("tagline", tagline);
            result.put("actors", actorsArr);
            result.put("directors", directorsArr);
            result.put("photos", photosArr);
            result.put("photos_large", photosLargeArr);
            result.put("recommendations", recsArr);
            result.put("comments", commentsArr);
        } catch (Exception ignored) {
        }
        return result;
    }

    private String pickPosterPath(JSONObject images) {
        if (images == null) return "";
        JSONArray posters = images.optJSONArray("posters");
        if (posters == null || posters.length() == 0) return "";
        String fallback = "";
        for (int i = 0; i < posters.length(); i++) {
            JSONObject item = posters.optJSONObject(i);
            if (item == null) continue;
            String p = item.optString("file_path", "");
            if (TextUtils.isEmpty(p)) continue;
            if (fallback.isEmpty()) fallback = p;
            if (isChineseLang(item.optString("iso_639_1", ""))) return p;
        }
        return fallback;
    }

    private String pickLogoPath(JSONObject images) {
        if (images == null) return "";
        JSONArray logos = images.optJSONArray("logos");
        if (logos == null || logos.length() == 0) return "";
        String enRaster = "";
        String anyRaster = "";
        String zhSvg = "";
        String enSvg = "";
        String anySvg = "";
        for (int i = 0; i < logos.length(); i++) {
            JSONObject item = logos.optJSONObject(i);
            if (item == null) continue;
            String p = item.optString("file_path", "");
            if (TextUtils.isEmpty(p)) continue;
            boolean isSvg = p.toLowerCase(Locale.US).endsWith(".svg");
            String lang = item.optString("iso_639_1", "");
            if (isSvg) {
                if (isChineseLang(lang)) {
                    if (zhSvg.isEmpty()) zhSvg = p;
                } else if ("en".equalsIgnoreCase(lang)) {
                    if (enSvg.isEmpty()) enSvg = p;
                } else if (anySvg.isEmpty()) {
                    anySvg = p;
                }
                continue;
            }
            if (isChineseLang(lang)) return p;
            if (enRaster.isEmpty() && "en".equalsIgnoreCase(lang)) enRaster = p;
            if (anyRaster.isEmpty()) anyRaster = p;
        }
        if (!enRaster.isEmpty()) return enRaster;
        if (!anyRaster.isEmpty()) return anyRaster;
        if (!zhSvg.isEmpty()) return zhSvg;
        return !enSvg.isEmpty() ? enSvg : anySvg;
    }

    private boolean isChineseLang(String lang) {
        return "zh".equalsIgnoreCase(lang)
                || "zh-CN".equalsIgnoreCase(lang)
                || "zh-TW".equalsIgnoreCase(lang)
                || "cn".equalsIgnoreCase(lang);
    }

    private String extractAreas(JSONObject json) {
        List<String> areas = new ArrayList<>();
        JSONArray prodCountries = json.optJSONArray("production_countries");
        if (prodCountries != null) {
            for (int i = 0; i < prodCountries.length(); i++) {
                JSONObject country = prodCountries.optJSONObject(i);
                if (country != null) {
                    String name = country.optString("name", "").trim();
                    if (!name.isEmpty() && !areas.contains(name)) areas.add(name);
                }
            }
        }
        if (areas.isEmpty()) {
            JSONArray originCountry = json.optJSONArray("origin_country");
            if (originCountry != null) {
                for (int i = 0; i < originCountry.length(); i++) {
                    String name = originCountry.optString(i, "").trim();
                    if (!name.isEmpty() && !areas.contains(name)) areas.add(name);
                }
            }
        }
        return TextUtils.join(" / ", areas);
    }

    private String extractGenres(JSONObject json) {
        List<String> genres = new ArrayList<>();
        JSONArray genreArr = json.optJSONArray("genres");
        if (genreArr != null) {
            for (int i = 0; i < genreArr.length(); i++) {
                JSONObject genre = genreArr.optJSONObject(i);
                if (genre != null) {
                    String name = genre.optString("name", "").trim();
                    if (!name.isEmpty() && !genres.contains(name)) genres.add(name);
                }
            }
        }
        return TextUtils.join(" / ", genres);
    }

    private String extractTagline(JSONObject json) {
        String tagline = json.optString("tagline", "").trim();
        if (!tagline.isEmpty()) return tagline;
        JSONObject reviewsObj = json.optJSONObject("reviews");
        if (reviewsObj != null) {
            JSONArray revList = reviewsObj.optJSONArray("results");
            if (revList != null && revList.length() > 0) {
                JSONObject firstRev = revList.optJSONObject(0);
                if (firstRev != null) {
                    String content = firstRev.optString("content", "").replace("\r", " ").replace("\n", " ").trim();
                    if (!content.isEmpty()) {
                        return content.length() > 60 ? content.substring(0, 60) + "..." : content;
                    }
                }
            }
        }
        return "";
    }

    private void extractCredits(JSONObject json, JSONArray actorsArr, JSONArray directorsArr,
                                List<String> actorNames, List<String> directorNames) {
        JSONObject credits = json.optJSONObject("credits");
        if (credits != null) {
            JSONArray cast = credits.optJSONArray("cast");
            if (cast != null) {
                int limit = Math.min(cast.length(), 12);
                for (int i = 0; i < limit; i++) {
                    JSONObject member = cast.optJSONObject(i);
                    if (member == null) continue;
                    String name = member.optString("name", "").trim();
                    if (name.isEmpty() || actorNames.contains(name)) continue;
                    actorNames.add(name);
                    JSONObject item = new JSONObject();
                    try {
                        item.put("name", name);
                        item.put("character", member.optString("character", ""));
                        String profile = member.optString("profile_path", "");
                        item.put("avatar", TextUtils.isEmpty(profile) ? "" : (img + "/w185" + profile));
                        actorsArr.put(item);
                    } catch (Exception ignored) {
                    }
                }
            }
            JSONArray crew = credits.optJSONArray("crew");
            if (crew != null) {
                for (int i = 0; i < crew.length(); i++) {
                    JSONObject member = crew.optJSONObject(i);
                    if (member == null) continue;
                    String job = member.optString("job", "");
                    if (!"Director".equalsIgnoreCase(job) && !"Series Director".equalsIgnoreCase(job)) continue;
                    String name = member.optString("name", "").trim();
                    if (name.isEmpty() || directorNames.contains(name)) continue;
                    directorNames.add(name);
                    JSONObject item = new JSONObject();
                    try {
                        item.put("name", name);
                        item.put("character", "导演");
                        String profile = member.optString("profile_path", "");
                        item.put("avatar", TextUtils.isEmpty(profile) ? "" : (img + "/w185" + profile));
                        directorsArr.put(item);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        if (directorNames.isEmpty()) {
            JSONArray createdBy = json.optJSONArray("created_by");
            if (createdBy != null) {
                for (int i = 0; i < createdBy.length(); i++) {
                    JSONObject creator = createdBy.optJSONObject(i);
                    if (creator == null) continue;
                    String name = creator.optString("name", "").trim();
                    if (name.isEmpty() || directorNames.contains(name)) continue;
                    directorNames.add(name);
                    JSONObject item = new JSONObject();
                    try {
                        item.put("name", name);
                        item.put("character", "主创");
                        String profile = creator.optString("profile_path", "");
                        item.put("avatar", TextUtils.isEmpty(profile) ? "" : (img + "/w185" + profile));
                        directorsArr.put(item);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private void extractBackdropPhotos(JSONObject images, String mainBackdropPath,
                                       JSONArray photosArr, JSONArray photosLargeArr) {
        List<String> paths = new ArrayList<>();
        if (!TextUtils.isEmpty(mainBackdropPath)) {
            paths.add(mainBackdropPath);
        }
        if (images != null) {
            JSONArray backdrops = images.optJSONArray("backdrops");
            if (backdrops != null) {
                int limit = Math.min(backdrops.length(), 12);
                for (int i = 0; i < limit; i++) {
                    JSONObject item = backdrops.optJSONObject(i);
                    if (item == null) continue;
                    String p = item.optString("file_path", "");
                    if (!TextUtils.isEmpty(p) && !paths.contains(p)) {
                        paths.add(p);
                    }
                }
            }
        }
        for (String p : paths) {
            photosArr.put(img + "/w780" + p);
            photosLargeArr.put(img + "/w1280" + p);
        }
    }

    private JSONArray extractRecommendations(JSONObject json) {
        JSONArray recsArr = new JSONArray();
        JSONObject recsObj = json.optJSONObject("recommendations");
        if (recsObj == null) return recsArr;
        JSONArray results = recsObj.optJSONArray("results");
        if (results == null) return recsArr;
        int limit = Math.min(results.length(), 12);
        for (int i = 0; i < limit; i++) {
            JSONObject r = results.optJSONObject(i);
            if (r == null) continue;
            String title = r.optString("title", r.optString("name", "")).trim();
            if (title.isEmpty()) continue;
            JSONObject item = new JSONObject();
            try {
                item.put("title", title);
                String poster = r.optString("poster_path", "");
                item.put("poster", TextUtils.isEmpty(poster) ? "" : (img + "/w342" + poster));
                double vote = r.optDouble("vote_average", 0.0);
                item.put("score", vote > 0 ? String.format(Locale.US, "%.1f", vote) : "");
                recsArr.put(item);
            } catch (Exception ignored) {
            }
        }
        return recsArr;
    }

    private JSONArray extractReviews(JSONObject json) {
        JSONArray commentsArr = new JSONArray();
        JSONObject reviewsObj = json.optJSONObject("reviews");
        if (reviewsObj == null) return commentsArr;
        JSONArray results = reviewsObj.optJSONArray("results");
        if (results == null) return commentsArr;
        int limit = Math.min(results.length(), 6);
        for (int i = 0; i < limit; i++) {
            JSONObject rev = results.optJSONObject(i);
            if (rev == null) continue;
            String content = rev.optString("content", "").trim();
            if (content.isEmpty()) continue;
            JSONObject cItem = new JSONObject();
            try {
                cItem.put("name", rev.optString("author", "TMDB 影评"));
                cItem.put("score", 0);
                cItem.put("votes", 0);
                String createdAt = rev.optString("created_at", "");
                cItem.put("time", createdAt.length() >= 10 ? createdAt.substring(0, 10) : createdAt);
                cItem.put("content", content.length() > 300 ? content.substring(0, 300) + "..." : content);
                commentsArr.put(cItem);
            } catch (Exception ignored) {
            }
        }
        return commentsArr;
    }

    public static String cleanTitle(String s) {
        if (s == null) return "";
        s = TMDB_TAG_PATTERN.matcher(s).replaceAll("");
        s = BRACKETS_PATTERN.matcher(s).replaceAll(" ");
        s = YEAR_PATTERN.matcher(s).replaceAll("");
        s = SUFFIX_PATTERN.matcher(s).replaceAll("");
        s = WHITESPACE_PATTERN.matcher(s).replaceAll(" ").replace("#", "＃").replace("$", "＄").trim();
        int start = 0;
        int end = s.length();
        while (start < end && " ._-—".indexOf(s.charAt(start)) >= 0) start++;
        while (start < end && " ._-—".indexOf(s.charAt(end - 1)) >= 0) end--;
        return s.substring(start, end);
    }

    private static String normalizeHost(String value, String fallback) {
        if (value == null) return fallback;
        String v = value.trim();
        if (v.isEmpty()) return fallback;
        if (!v.startsWith("http")) v = "https://" + v;
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v;
    }
}
