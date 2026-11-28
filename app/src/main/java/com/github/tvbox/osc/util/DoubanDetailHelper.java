package com.github.tvbox.osc.util;

import android.text.TextUtils;

import com.github.catvod.net.OkHttp;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.Request;
import okhttp3.Response;

/**
 * 豆瓣 Frodo API 客户端，用于丰富详情弹窗内容（演职员头像、剧照、相似推荐、观众热评）及剧照兜底。
 */
public class DoubanDetailHelper {

    private static final String HOST = "https://frodo.douban.com/api/v2";
    private static final String API_KEY = "0ac44ae016490db2204ce0a042db2916";
    private static final String UA = "Mozilla/5.0 (Windows NT 6.1; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/53.0.2785.143 Safari/537.36 MicroMessenger/7.0.9.501 NetType/WIFI MiniProgramEnv/Windows WindowsWechat";
    private static final String REFERER = "https://servicewechat.com/wx2f9b06c1de1ccfca/84/page-frame.html";
    private static final long REQUEST_TIMEOUT_MS = 6000L;
    private static final int MAX_CACHE_ENTRIES = 80;

    private static final Pattern DOUBAN_ID_PATTERN = Pattern.compile("(?:subject/)?(\\d{7,10})");
    private static final Pattern EXT_PATTERN = Pattern.compile("(?i)\\.(mp4|mkv|avi|flv|ts|mov|rmvb)$");
    private static final Pattern TAGS_PATTERN = Pattern.compile("(?i)\\b(4k|2160p|1080p|720p|hd|bd|web-dl|bluray|x264|x265|hevc|aac|hdr|sdr|60帧|120帧|高码率|无删减|完整版|加长版)\\b");
    private static final Pattern EP_PATTERN = Pattern.compile("(?i)(第\\s*\\d+\\s*[集话期卷]|EP\\s*\\d+|E\\d+)");
    private static final Pattern BRACKETS_PATTERN = Pattern.compile("\\[.*?\\]|\\(.*?\\)|【.*?】|（.*?）");
    private static final Pattern PHOTO_SIZE_PATTERN = Pattern.compile("/view/photo/(s|m|sqxs|s_ratio|s_ratio_poster|small|medium)/");

    private final Map<String, JSONObject> cache = new ConcurrentHashMap<>();
    private final Map<String, Long> cacheTime = new ConcurrentHashMap<>();

    private static final class Holder {
        static final DoubanDetailHelper INSTANCE = new DoubanDetailHelper();
    }

    public static DoubanDetailHelper get() {
        return Holder.INSTANCE;
    }

    private DoubanDetailHelper() {
    }

    public void clearCache() {
        cache.clear();
        cacheTime.clear();
    }

    /**
     * 为豆瓣图片 URL 附加防盗链 Referer / UA 参数，供 {@link ImgUtil#getImageModel(String)} 与 Glide 直接加载。
     */
    public static String decorateImageUrl(String url) {
        if (TextUtils.isEmpty(url)) return "";
        if (url.contains("doubanio.com") && !url.contains("@Referer=")) {
            return url + "@Referer=" + REFERER + "@User-Agent=" + UA;
        }
        return url;
    }

    public JSONObject getDetail(String keywordOrUrl) {
        if (TextUtils.isEmpty(keywordOrUrl)) return null;
        String cleaned = cleanTitle(keywordOrUrl);
        if (TextUtils.isEmpty(cleaned)) cleaned = keywordOrUrl.trim();

        JSONObject cached = cache.get(cleaned);
        if (cached != null) {
            JSONArray p = cached.optJSONArray("photos");
            boolean hasPhotos = p != null && p.length() > 0;
            Long ts = cacheTime.get(cleaned);
            long age = ts == null ? Long.MAX_VALUE : System.currentTimeMillis() - ts;
            if (hasPhotos && age < 6 * 60 * 60 * 1000L) return cached;
            if (!hasPhotos && age < 5 * 60 * 1000L) return cached;
        }

        try {
            String subjectId = "";
            String targetType = "tv";

            if (cleaned.matches("^\\d+$")) {
                subjectId = cleaned;
            } else {
                String encoded = URLEncoder.encode(cleaned, "UTF-8");
                JSONObject searchRes = requestFrodo("/search/movie?q=" + encoded);
                if (searchRes != null) {
                    JSONArray items = searchRes.optJSONArray("items");
                    if (items != null) {
                        for (int i = 0; i < items.length(); i++) {
                            JSONObject item = items.optJSONObject(i);
                            if (item == null) continue;
                            JSONObject target = item.optJSONObject("target");
                            if (target != null && target.has("id")) {
                                subjectId = target.optString("id");
                                targetType = item.optString("target_type", "tv");
                                break;
                            }
                        }
                    }
                }
            }

            if (TextUtils.isEmpty(subjectId)) return null;

            JSONObject sub = requestFrodo("/subject/" + subjectId);
            if (sub == null) return null;

            String title = sub.optString("title", cleaned);
            String year = sub.optString("year", "");
            String intro = sub.optString("intro", "");
            String episodesInfo = sub.optString("episodes_info", "");
            int episodesCount = sub.optInt("episodes_count", 0);
            if (episodesCount > 0 && TextUtils.isEmpty(episodesInfo)) {
                episodesInfo = "全" + episodesCount + "集";
            }

            String score = "";
            String ratingCount = "";
            JSONObject ratingObj = sub.optJSONObject("rating");
            if (ratingObj != null) {
                double v = ratingObj.optDouble("value", 0);
                if (v > 0) score = String.format(Locale.US, "%.1f", v);
                int cnt = ratingObj.optInt("count", 0);
                if (cnt >= 10000) ratingCount = String.format(Locale.US, "%.1f万评价", cnt / 10000.0);
                else if (cnt > 0) ratingCount = cnt + "评价";
            }

            String area = joinArray(sub.optJSONArray("countries"));
            String genres = joinArray(sub.optJSONArray("genres"));

            String poster = "";
            JSONObject picObj = sub.optJSONObject("pic");
            if (picObj != null) poster = picObj.optString("normal", picObj.optString("large"));
            if (TextUtils.isEmpty(poster)) poster = sub.optString("cover_url", "");

            JSONArray actorsArr = new JSONArray();
            JSONArray directorsArr = new JSONArray();
            fetchCelebrities(targetType, subjectId, sub, actorsArr, directorsArr);

            JSONArray commentsArr = fetchComments(subjectId);

            JSONArray photosArr = new JSONArray();
            JSONArray photosLargeArr = new JSONArray();
            fetchPhotos(subjectId, photosArr, photosLargeArr);

            JSONArray recsArr = fetchRecommendations(subjectId);

            JSONObject result = new JSONObject();
            result.put("source", "douban");
            result.put("id", subjectId);
            result.put("title", title);
            result.put("score", score);
            result.put("rating_count", ratingCount);
            result.put("year", year);
            result.put("area", area);
            result.put("genres", genres);
            result.put("episodes_info", episodesInfo);
            result.put("intro", intro);
            result.put("poster", poster);
            result.put("directors", directorsArr);
            result.put("actors", actorsArr);
            result.put("comments", commentsArr);
            result.put("photos", photosArr);
            result.put("photos_large", photosLargeArr);
            result.put("recommendations", recsArr);

            if (cache.size() >= MAX_CACHE_ENTRIES) {
                cache.clear();
                cacheTime.clear();
            }
            cache.put(cleaned, result);
            cache.put(subjectId, result);
            long now = System.currentTimeMillis();
            cacheTime.put(cleaned, now);
            cacheTime.put(subjectId, now);
            return result;
        } catch (Exception e) {
            LOG.e("DoubanDetailHelper getDetail error: " + e.getMessage());
            return null;
        }
    }

    private void fetchCelebrities(String targetType, String subjectId, JSONObject sub,
                                    JSONArray actorsArr, JSONArray directorsArr) {
        JSONObject celeb = requestFrodo("/" + targetType + "/" + subjectId + "/celebrities");
        if (celeb == null) celeb = requestFrodo("/tv/" + subjectId + "/celebrities");
        if (celeb == null) celeb = requestFrodo("/movie/" + subjectId + "/celebrities");

        if (celeb != null) {
            appendPeople(celeb.optJSONArray("actors"), actorsArr, "");
            appendPeople(celeb.optJSONArray("directors"), directorsArr, "导演");
        }
        if (directorsArr.length() == 0) appendPeople(sub.optJSONArray("directors"), directorsArr, "导演");
        if (actorsArr.length() == 0) appendPeople(sub.optJSONArray("actors"), actorsArr, "");
    }

    private void appendPeople(JSONArray src, JSONArray dst, String defaultRole) {
        if (src == null) return;
        for (int i = 0; i < src.length(); i++) {
            JSONObject p = src.optJSONObject(i);
            if (p == null) continue;
            String name = p.optString("name", "").trim();
            if (name.isEmpty()) continue;
            JSONObject item = new JSONObject();
            try {
                item.put("name", name);
                item.put("character", defaultRole.isEmpty() ? p.optString("character", "") : defaultRole);
                JSONObject av = p.optJSONObject("avatar");
                item.put("avatar", av != null ? av.optString("normal", "") : "");
                dst.put(item);
            } catch (Exception ignored) {
            }
        }
    }

    private JSONArray fetchComments(String subjectId) {
        JSONArray commentsArr = new JSONArray();
        JSONObject interestsObj = requestFrodo("/subject/" + subjectId + "/interests?count=12&order_by=hot");
        if (interestsObj == null) return commentsArr;
        JSONArray ints = interestsObj.optJSONArray("interests");
        if (ints == null) return commentsArr;
        for (int i = 0; i < ints.length(); i++) {
            JSONObject c = ints.optJSONObject(i);
            if (c == null) continue;
            String commentText = c.optString("comment", "").trim();
            if (commentText.isEmpty()) continue;
            JSONObject cItem = new JSONObject();
            try {
                JSONObject user = c.optJSONObject("user");
                cItem.put("name", user != null ? user.optString("name", "豆瓣豆友") : "豆瓣豆友");
                JSONObject r = c.optJSONObject("rating");
                cItem.put("score", r != null ? r.optInt("value", 0) : 0);
                cItem.put("votes", c.optInt("vote_count", 0));
                cItem.put("time", c.optString("create_time", ""));
                cItem.put("content", commentText);
                commentsArr.put(cItem);
            } catch (Exception ignored) {
            }
        }
        return commentsArr;
    }

    private void fetchPhotos(String subjectId, JSONArray photosArr, JSONArray photosLargeArr) {
        JSONObject photosObj = requestFrodo("/subject/" + subjectId + "/photos?count=15");
        if (photosObj == null) return;
        JSONArray pList = photosObj.optJSONArray("photos");
        if (pList == null) return;
        List<String> landscape = new ArrayList<>();
        List<String> landscapeLarge = new ArrayList<>();
        List<String> portrait = new ArrayList<>();
        List<String> portraitLarge = new ArrayList<>();
        for (int i = 0; i < pList.length(); i++) {
            JSONObject p = pList.optJSONObject(i);
            if (p == null) continue;
            String pUrl = extractPhotoUrl(p);
            if (TextUtils.isEmpty(pUrl)) continue;
            String pLarge = extractPhotoLargeUrl(p);
            if (TextUtils.isEmpty(pLarge)) pLarge = pUrl;
            if (isLandscapePhoto(p)) {
                landscape.add(pUrl);
                landscapeLarge.add(pLarge);
            } else {
                portrait.add(pUrl);
                portraitLarge.add(pLarge);
            }
        }
        for (String u : landscape) photosArr.put(u);
        for (String u : portrait) photosArr.put(u);
        for (String u : landscapeLarge) photosLargeArr.put(u);
        for (String u : portraitLarge) photosLargeArr.put(u);
    }

    private JSONArray fetchRecommendations(String subjectId) {
        JSONArray recsArr = new JSONArray();
        JSONArray recsList = requestFrodoArray("/subject/" + subjectId + "/recommendations");
        if (recsList == null) return recsArr;
        for (int i = 0; i < recsList.length(); i++) {
            JSONObject r = recsList.optJSONObject(i);
            if (r == null) continue;
            String rTitle = r.optString("title", "").trim();
            if (rTitle.isEmpty()) continue;
            JSONObject rItem = new JSONObject();
            try {
                rItem.put("id", r.optString("id", ""));
                rItem.put("title", rTitle);
                JSONObject rPic = r.optJSONObject("pic");
                rItem.put("poster", rPic != null ? rPic.optString("normal", rPic.optString("large")) : r.optString("cover_url", ""));
                JSONObject rRate = r.optJSONObject("rating");
                double rVal = rRate != null ? rRate.optDouble("value", 0) : 0;
                rItem.put("score", rVal > 0 ? String.format(Locale.US, "%.1f", rVal) : "");
                recsArr.put(rItem);
            } catch (Exception ignored) {
            }
        }
        return recsArr;
    }

    private JSONObject requestFrodo(String path) {
        String raw = requestFrodoRaw(path);
        if (TextUtils.isEmpty(raw)) return null;
        try {
            return new JSONObject(raw);
        } catch (Exception e) {
            return null;
        }
    }

    private JSONArray requestFrodoArray(String path) {
        String raw = requestFrodoRaw(path);
        if (TextUtils.isEmpty(raw)) return null;
        try {
            return new JSONArray(raw);
        } catch (Exception e) {
            return null;
        }
    }

    private String requestFrodoRaw(String path) {
        String sep = path.contains("?") ? "&" : "?";
        String url = HOST + path + sep + "apikey=" + API_KEY;
        Request req = new Request.Builder()
                .url(url)
                .header("Host", "frodo.douban.com")
                .header("Connection", "Keep-Alive")
                .header("Referer", REFERER)
                .header("User-Agent", UA)
                .build();
        try (Response res = OkHttp.client(REQUEST_TIMEOUT_MS).newCall(req).execute()) {
            if (res.isSuccessful() && res.body() != null) {
                return res.body().string();
            }
        } catch (Exception e) {
            LOG.e("DoubanDetailHelper request failed: " + e.getMessage());
        }
        return "";
    }

    public static String cleanTitle(String input) {
        if (TextUtils.isEmpty(input)) return "";
        String t = input.trim();
        Matcher m = DOUBAN_ID_PATTERN.matcher(t);
        if (m.find()) return m.group(1);
        t = EXT_PATTERN.matcher(t).replaceAll("");
        t = TAGS_PATTERN.matcher(t).replaceAll("");
        t = EP_PATTERN.matcher(t).replaceAll("");
        t = BRACKETS_PATTERN.matcher(t).replaceAll("");
        t = t.replace(".", " ").replace("_", " ").replace("-", " ");
        return t.replaceAll("\\s+", " ").trim();
    }

    private static String joinArray(JSONArray arr) {
        if (arr == null || arr.length() == 0) return "";
        List<String> list = new ArrayList<>();
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "").trim();
            if (!s.isEmpty() && !list.contains(s)) list.add(s);
        }
        return TextUtils.join(" / ", list);
    }

    private static String extractPhotoLargeUrl(JSONObject p) {
        try {
            JSONObject img = p.optJSONObject("image");
            if (img != null) {
                JSONObject largeObj = img.optJSONObject("large");
                if (largeObj != null) {
                    String u = largeObj.optString("url", "");
                    if (!TextUtils.isEmpty(u)) return u;
                }
                JSONObject rawObj = img.optJSONObject("raw");
                if (rawObj != null) {
                    String u = rawObj.optString("url", "");
                    if (!TextUtils.isEmpty(u)) return u;
                }
                String u = img.optString("large", "");
                if (!TextUtils.isEmpty(u) && u.startsWith("http")) return u;
            }
            String normal = extractPhotoUrl(p);
            if (!TextUtils.isEmpty(normal)) {
                return PHOTO_SIZE_PATTERN.matcher(normal).replaceAll("/view/photo/l/");
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String extractPhotoUrl(JSONObject p) {
        try {
            JSONObject img = p.optJSONObject("image");
            if (img != null) {
                for (String k : new String[]{"normal", "large", "small"}) {
                    JSONObject o = img.optJSONObject(k);
                    if (o != null) {
                        String u = o.optString("url", "");
                        if (!TextUtils.isEmpty(u)) return u;
                    }
                }
                for (String k : new String[]{"normal", "large"}) {
                    String u = img.optString(k, "");
                    if (!TextUtils.isEmpty(u) && u.startsWith("http")) return u;
                }
            }
            String cover = p.optString("cover_url", "");
            if (!TextUtils.isEmpty(cover) && cover.startsWith("http")) return cover;
            String rawUrl = p.optString("url", "");
            if (!TextUtils.isEmpty(rawUrl) && rawUrl.startsWith("http")) return rawUrl;
        } catch (Exception ignored) {
        }
        return "";
    }

    private static boolean isLandscapePhoto(JSONObject p) {
        try {
            JSONObject img = p.optJSONObject("image");
            if (img != null) {
                for (String k : new String[]{"large", "normal", "small"}) {
                    JSONObject o = img.optJSONObject(k);
                    if (o == null) continue;
                    int w = o.optInt("width", 0);
                    int h = o.optInt("height", 0);
                    if (w > 0 && h > 0) return w > h;
                }
            }
            int w = p.optInt("width", 0);
            int h = p.optInt("height", 0);
            if (w > 0 && h > 0) return w > h;
        } catch (Exception ignored) {
        }
        return false;
    }
}
