package com.github.tvbox.osc.ui.dialog;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.bean.Movie;
import com.github.tvbox.osc.util.DoubanDetailHelper;
import com.github.tvbox.osc.util.ImgUtil;
import com.github.tvbox.osc.util.TmdbHelper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * 富媒体影视详情弹窗：聚合站点、TMDB 与豆瓣数据，展示评分、演职员（点击跳聚搜）、
 * 相似推荐（点击跳聚搜）、剧照相册（点击全屏预览）及观众短评。
 */
public class RichDetailDialog extends BaseDialog {

    public interface OnSearchKeywordListener {
        void onSearchKeyword(String keyword);
    }

    private final Movie.Video video;
    private final JSONObject initialTmdbMeta;
    private JSONObject cachedDoubanMeta;
    private final OnSearchKeywordListener searchKeywordListener;
    private ExecutorService fetchExecutor;

    private ImageView ivPoster;
    private ImageView ivLogo;
    private TextView tvTitle;
    private TextView tvScore;
    private TextView tvMeta;
    private TextView tvEpisodes;
    private TextView tvTagline;
    private TextView tvLoading;
    private View headerSpacer;
    private View llIntroSection;
    private TextView tvIntro;
    private View llCastSection;
    private LinearLayout llCastContainer;
    private View llRecSection;
    private LinearLayout llRecContainer;
    private View llPhotoSection;
    private LinearLayout llPhotoContainer;
    private View llCommentSection;
    private LinearLayout llCommentContainer;

    public RichDetailDialog(@NonNull Context context,
                            Movie.Video video,
                            JSONObject tmdbMeta,
                            JSONObject doubanMeta,
                            OnSearchKeywordListener searchKeywordListener) {
        super(context, R.style.CustomDialogStyleDim);
        this.video = video;
        this.initialTmdbMeta = tmdbMeta;
        this.cachedDoubanMeta = doubanMeta;
        this.searchKeywordListener = searchKeywordListener;
        setContentView(R.layout.dialog_rich_detail);
        initViews();
        bindInitialData();
        fetchRichMetaIfNeeded();
    }

    private void initViews() {
        ivPoster = findViewById(R.id.ivRichPoster);
        ivLogo = findViewById(R.id.ivRichLogo);
        tvTitle = findViewById(R.id.tvRichTitle);
        tvScore = findViewById(R.id.tvRichScore);
        tvMeta = findViewById(R.id.tvRichMeta);
        tvEpisodes = findViewById(R.id.tvRichEpisodes);
        tvTagline = findViewById(R.id.tvRichTagline);
        tvLoading = findViewById(R.id.tvRichLoading);
        headerSpacer = findViewById(R.id.richHeaderSpacer);
        llIntroSection = findViewById(R.id.llRichIntroSection);
        tvIntro = findViewById(R.id.tvRichIntro);
        llCastSection = findViewById(R.id.llRichCastSection);
        llCastContainer = findViewById(R.id.llRichCastContainer);
        llRecSection = findViewById(R.id.llRichRecSection);
        llRecContainer = findViewById(R.id.llRichRecContainer);
        llPhotoSection = findViewById(R.id.llRichPhotoSection);
        llPhotoContainer = findViewById(R.id.llRichPhotoContainer);
        llCommentSection = findViewById(R.id.llRichCommentSection);
        llCommentContainer = findViewById(R.id.llRichCommentContainer);

        View btnClose = findViewById(R.id.btnRichClose);
        btnClose.setOnClickListener(v -> dismiss());
        btnClose.requestFocus();

        setOnDismissListener(dialog -> {
            if (fetchExecutor != null) {
                fetchExecutor.shutdownNow();
                fetchExecutor = null;
            }
        });
    }

    private void bindInitialData() {
        renderMergedMeta(initialTmdbMeta, cachedDoubanMeta);
    }

    private void fetchRichMetaIfNeeded() {
        if (cachedDoubanMeta != null) return;
        final String title = video != null ? video.name : "";
        if (TextUtils.isEmpty(title)) return;
        final String year = video != null && video.year > 0 ? String.valueOf(video.year) : "";

        setLoadingVisible(true);
        fetchExecutor = Executors.newSingleThreadExecutor();
        fetchExecutor.execute(() -> {
            final JSONObject douban = DoubanDetailHelper.get().getDetail(title);
            final JSONObject tmdb = initialTmdbMeta != null ? initialTmdbMeta : TmdbHelper.get().getDetail(title, year);
            postToUi(() -> {
                setLoadingVisible(false);
                if (isDialogUnavailable()) return;
                if (douban != null) cachedDoubanMeta = douban;
                renderMergedMeta(tmdb, douban);
            });
        });
    }

    private void setLoadingVisible(boolean visible) {
        tvLoading.setVisibility(visible ? View.VISIBLE : View.GONE);
        headerSpacer.setVisibility(visible ? View.GONE : View.VISIBLE);
    }

    private void renderMergedMeta(JSONObject tmdb, JSONObject douban) {
        String title = firstNonEmpty(
                video != null ? video.name : "",
                douban != null ? douban.optString("title") : "",
                tmdb != null ? tmdb.optString("title") : ""
        );
        tvTitle.setText(title);

        String logoUrl = tmdb != null ? tmdb.optString("logo") : "";
        if (!TextUtils.isEmpty(logoUrl)) {
            int maxW = AutoSizeUtils.mm2px(getContext(), 360);
            int maxH = AutoSizeUtils.mm2px(getContext(), 80);
            Glide.with(getContext().getApplicationContext())
                    .load(ImgUtil.getImageModel(logoUrl))
                    .apply(new RequestOptions()
                            .format(DecodeFormat.PREFER_ARGB_8888)
                            .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC))
                    .into(new CustomTarget<Drawable>(Math.max(360, maxW), Math.max(80, maxH)) {
                        @Override
                        public void onResourceReady(@NonNull Drawable resource, @Nullable Transition<? super Drawable> transition) {
                            if (isDialogUnavailable() || ivLogo == null) return;
                            ivLogo.setImageDrawable(resource);
                            ivLogo.setVisibility(View.VISIBLE);
                            tvTitle.setVisibility(View.GONE);
                        }

                        @Override
                        public void onLoadFailed(@Nullable Drawable errorDrawable) {
                            if (isDialogUnavailable()) return;
                            if (ivLogo != null) ivLogo.setVisibility(View.GONE);
                            if (tvTitle != null) tvTitle.setVisibility(View.VISIBLE);
                        }

                        @Override
                        public void onLoadCleared(@Nullable Drawable placeholder) {
                        }
                    });
        } else {
            ivLogo.setVisibility(View.GONE);
            tvTitle.setVisibility(View.VISIBLE);
        }

        String posterUrl = firstNonEmpty(
                tmdb != null ? tmdb.optString("poster") : "",
                douban != null ? douban.optString("poster") : "",
                video != null ? video.pic : ""
        );
        int pw = AutoSizeUtils.mm2px(getContext(), 130);
        int ph = AutoSizeUtils.mm2px(getContext(), 180);
        int radius = AutoSizeUtils.mm2px(getContext(), 10);
        ImgUtil.load(DoubanDetailHelper.decorateImageUrl(posterUrl), ivPoster, radius, pw, ph, title);

        String score = firstNonEmpty(
                douban != null ? douban.optString("score") : "",
                tmdb != null ? tmdb.optString("score") : ""
        );
        String ratingCount = douban != null ? douban.optString("rating_count") : "";
        if (!TextUtils.isEmpty(score)) {
            tvScore.setText("★ " + score + (TextUtils.isEmpty(ratingCount) ? "" : " (" + ratingCount + ")"));
            tvScore.setVisibility(View.VISIBLE);
        } else {
            tvScore.setVisibility(View.GONE);
        }

        String year = firstNonEmpty(
                video != null && video.year > 0 ? String.valueOf(video.year) : "",
                douban != null ? douban.optString("year") : "",
                tmdb != null ? tmdb.optString("year") : ""
        );
        String area = firstNonEmpty(
                video != null ? video.area : "",
                douban != null ? douban.optString("area") : "",
                tmdb != null ? tmdb.optString("area") : ""
        );
        String genres = firstNonEmpty(
                video != null ? video.type : "",
                douban != null ? douban.optString("genres") : "",
                tmdb != null ? tmdb.optString("genres") : ""
        );
        List<String> metaParts = new ArrayList<>();
        if (!TextUtils.isEmpty(year)) metaParts.add(year);
        if (!TextUtils.isEmpty(area)) metaParts.add(area);
        if (!TextUtils.isEmpty(genres)) metaParts.add(genres);
        tvMeta.setText(TextUtils.join(" · ", metaParts));

        String epInfo = firstNonEmpty(
                douban != null ? douban.optString("episodes_info") : "",
                video != null ? video.note : ""
        );
        if (!TextUtils.isEmpty(epInfo)) {
            tvEpisodes.setText(epInfo);
            tvEpisodes.setVisibility(View.VISIBLE);
        } else {
            tvEpisodes.setVisibility(View.GONE);
        }

        String tagline = tmdb != null ? tmdb.optString("tagline") : "";
        if (!TextUtils.isEmpty(tagline)) {
            tvTagline.setText("“" + tagline + "”");
            tvTagline.setVisibility(View.VISIBLE);
        } else {
            tvTagline.setVisibility(View.GONE);
        }

        String intro = firstNonEmpty(
                douban != null ? douban.optString("intro") : "",
                tmdb != null ? tmdb.optString("intro") : "",
                video != null ? cleanSiteText(video.des) : ""
        );
        if (!TextUtils.isEmpty(intro)) {
            tvIntro.setText(intro);
            llIntroSection.setVisibility(View.VISIBLE);
        } else {
            llIntroSection.setVisibility(View.GONE);
        }

        renderCastSection(douban, tmdb);
        renderRecommendationsSection(douban, tmdb);
        renderPhotosSection(douban, tmdb);
        renderCommentsSection(douban, tmdb);
    }

    private void renderCastSection(JSONObject douban, JSONObject tmdb) {
        llCastContainer.removeAllViews();
        JSONArray dirs = douban != null && douban.optJSONArray("directors") != null && douban.optJSONArray("directors").length() > 0
                ? douban.optJSONArray("directors")
                : (tmdb != null ? tmdb.optJSONArray("directors") : null);
        JSONArray actors = douban != null && douban.optJSONArray("actors") != null && douban.optJSONArray("actors").length() > 0
                ? douban.optJSONArray("actors")
                : (tmdb != null ? tmdb.optJSONArray("actors") : null);

        int count = 0;
        if (dirs != null) {
            for (int i = 0; i < dirs.length() && count < 15; i++) {
                JSONObject p = dirs.optJSONObject(i);
                if (p == null) continue;
                String name = p.optString("name", "").trim();
                if (name.isEmpty()) continue;
                llCastContainer.addView(createPersonCard(name, p.optString("character", "导演"), p.optString("avatar", "")));
                count++;
            }
        }
        if (actors != null) {
            for (int i = 0; i < actors.length() && count < 18; i++) {
                JSONObject p = actors.optJSONObject(i);
                if (p == null) continue;
                String name = p.optString("name", "").trim();
                if (name.isEmpty()) continue;
                llCastContainer.addView(createPersonCard(name, p.optString("character", ""), p.optString("avatar", "")));
                count++;
            }
        }

        if (count == 0 && video != null) {
            addFallbackNameChips(cleanSiteText(video.director), "导演");
            addFallbackNameChips(cleanSiteText(video.actor), "演员");
        }
        llCastSection.setVisibility(llCastContainer.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void addFallbackNameChips(String rawNames, String role) {
        if (TextUtils.isEmpty(rawNames)) return;
        String[] parts = rawNames.split("[,/，、\\s]+");
        for (String part : parts) {
            String name = part.trim();
            if (name.length() < 2) continue;
            llCastContainer.addView(createPersonCard(name, role, ""));
            if (llCastContainer.getChildCount() >= 15) break;
        }
    }

    private View createPersonCard(final String name, String role, String avatarUrl) {
        Context ctx = getContext();
        int cardWidth = AutoSizeUtils.mm2px(ctx, 110);
        int gap = AutoSizeUtils.mm2px(ctx, 10);
        int pad = AutoSizeUtils.mm2px(ctx, 8);
        int avatarW = AutoSizeUtils.mm2px(ctx, 94);
        int avatarH = AutoSizeUtils.mm2px(ctx, 116);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackgroundResource(R.drawable.bg_rich_card_selector);
        card.setPadding(pad, pad, pad, pad);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = gap;
        card.setLayoutParams(lp);

        ImageView iv = new ImageView(ctx);
        LinearLayout.LayoutParams ivLp = new LinearLayout.LayoutParams(avatarW, avatarH);
        iv.setLayoutParams(ivLp);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ImgUtil.load(DoubanDetailHelper.decorateImageUrl(avatarUrl), iv, AutoSizeUtils.mm2px(ctx, 8), avatarW, avatarH, name);
        card.addView(iv);

        TextView tvName = new TextView(ctx);
        tvName.setText(name);
        tvName.setTextColor(Color.WHITE);
        tvName.setTextSize(13f);
        tvName.setSingleLine(true);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        tvName.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nameLp.topMargin = AutoSizeUtils.mm2px(ctx, 6);
        card.addView(tvName, nameLp);

        if (!TextUtils.isEmpty(role)) {
            TextView tvRole = new TextView(ctx);
            tvRole.setText(role);
            tvRole.setTextColor(0xAAFFFFFF);
            tvRole.setTextSize(11f);
            tvRole.setSingleLine(true);
            tvRole.setEllipsize(TextUtils.TruncateAt.END);
            tvRole.setGravity(Gravity.CENTER);
            card.addView(tvRole);
        }

        card.setOnClickListener(v -> triggerKeywordSearch(name));
        return card;
    }

    private void renderRecommendationsSection(JSONObject douban, JSONObject tmdb) {
        llRecContainer.removeAllViews();
        JSONArray recs = douban != null && douban.optJSONArray("recommendations") != null && douban.optJSONArray("recommendations").length() > 0
                ? douban.optJSONArray("recommendations")
                : (tmdb != null ? tmdb.optJSONArray("recommendations") : null);
        if (recs != null) {
            for (int i = 0; i < recs.length() && i < 12; i++) {
                JSONObject r = recs.optJSONObject(i);
                if (r == null) continue;
                String title = r.optString("title", "").trim();
                if (title.isEmpty()) continue;
                llRecContainer.addView(createRecommendationCard(title, r.optString("score", ""), r.optString("poster", "")));
            }
        }
        llRecSection.setVisibility(llRecContainer.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private View createRecommendationCard(final String title, String score, String posterUrl) {
        Context ctx = getContext();
        int cardWidth = AutoSizeUtils.mm2px(ctx, 128);
        int gap = AutoSizeUtils.mm2px(ctx, 10);
        int pad = AutoSizeUtils.mm2px(ctx, 6);
        int posterW = AutoSizeUtils.mm2px(ctx, 116);
        int posterH = AutoSizeUtils.mm2px(ctx, 156);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_rich_card_selector);
        card.setPadding(pad, pad, pad, pad);
        card.setFocusable(true);
        card.setClickable(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = gap;
        card.setLayoutParams(lp);

        ImageView iv = new ImageView(ctx);
        iv.setLayoutParams(new LinearLayout.LayoutParams(posterW, posterH));
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ImgUtil.load(DoubanDetailHelper.decorateImageUrl(posterUrl), iv, AutoSizeUtils.mm2px(ctx, 8), posterW, posterH, title);
        card.addView(iv);

        TextView tvTitle = new TextView(ctx);
        tvTitle.setText(title);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(13f);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = AutoSizeUtils.mm2px(ctx, 6);
        card.addView(tvTitle, tLp);

        if (!TextUtils.isEmpty(score)) {
            TextView tvSc = new TextView(ctx);
            tvSc.setText("★ " + score);
            tvSc.setTextColor(0xFFFFB74D);
            tvSc.setTextSize(11f);
            card.addView(tvSc);
        }

        card.setOnClickListener(v -> triggerKeywordSearch(title));
        return card;
    }

    private void renderPhotosSection(JSONObject douban, JSONObject tmdb) {
        llPhotoContainer.removeAllViews();
        JSONArray photos = douban != null && douban.optJSONArray("photos") != null && douban.optJSONArray("photos").length() > 0
                ? douban.optJSONArray("photos")
                : (tmdb != null ? tmdb.optJSONArray("photos") : null);
        JSONArray photosLarge = douban != null && douban.optJSONArray("photos_large") != null && douban.optJSONArray("photos_large").length() > 0
                ? douban.optJSONArray("photos_large")
                : (tmdb != null ? tmdb.optJSONArray("photos_large") : null);

        if (photos == null || photos.length() == 0) {
            llPhotoSection.setVisibility(View.GONE);
            return;
        }

        final List<String> largeList = new ArrayList<>();
        Context ctx = getContext();
        int thumbW = AutoSizeUtils.mm2px(ctx, 210);
        int thumbH = AutoSizeUtils.mm2px(ctx, 120);
        int gap = AutoSizeUtils.mm2px(ctx, 10);
        int pad = AutoSizeUtils.mm2px(ctx, 4);

        for (int i = 0; i < photos.length() && i < 15; i++) {
            String thumbUrl = photos.optString(i, "");
            if (TextUtils.isEmpty(thumbUrl)) continue;
            final int photoIndex = largeList.size();
            String largeUrl = photosLarge != null ? photosLarge.optString(i, "") : "";
            largeList.add(TextUtils.isEmpty(largeUrl) ? thumbUrl : largeUrl);

            LinearLayout card = new LinearLayout(ctx);
            card.setBackgroundResource(R.drawable.bg_rich_card_selector);
            card.setPadding(pad, pad, pad, pad);
            card.setFocusable(true);
            card.setClickable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(thumbW + pad * 2, thumbH + pad * 2);
            lp.rightMargin = gap;
            card.setLayoutParams(lp);

            ImageView iv = new ImageView(ctx);
            iv.setLayoutParams(new LinearLayout.LayoutParams(thumbW, thumbH));
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            ImgUtil.load(DoubanDetailHelper.decorateImageUrl(thumbUrl), iv, AutoSizeUtils.mm2px(ctx, 8), thumbW, thumbH, "");
            card.addView(iv);

            card.setOnClickListener(v -> {
                PhotoViewerDialog viewer = new PhotoViewerDialog(getContext(), largeList, photoIndex);
                viewer.show();
            });
            llPhotoContainer.addView(card);
        }
        llPhotoSection.setVisibility(llPhotoContainer.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void renderCommentsSection(JSONObject douban, JSONObject tmdb) {
        llCommentContainer.removeAllViews();
        JSONArray comments = douban != null && douban.optJSONArray("comments") != null && douban.optJSONArray("comments").length() > 0
                ? douban.optJSONArray("comments")
                : (tmdb != null ? tmdb.optJSONArray("comments") : null);
        if (comments == null || comments.length() == 0) {
            llCommentSection.setVisibility(View.GONE);
            return;
        }
        Context ctx = getContext();
        int pad = AutoSizeUtils.mm2px(ctx, 14);
        int gap = AutoSizeUtils.mm2px(ctx, 10);

        for (int i = 0; i < comments.length() && i < 8; i++) {
            JSONObject c = comments.optJSONObject(i);
            if (c == null) continue;
            String content = c.optString("content", "").trim();
            if (content.isEmpty()) continue;

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackgroundResource(R.drawable.bg_rich_comment_card);
            card.setPadding(pad, pad, pad, pad);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = gap;
            card.setLayoutParams(lp);

            String author = c.optString("name", "豆友");
            int star = c.optInt("score", 0);
            int votes = c.optInt("votes", 0);
            String time = c.optString("time", "");
            StringBuilder header = new StringBuilder(author);
            if (star > 0) header.append("  ·  ").append("★ ").append(star);
            if (votes > 0) header.append("  ·  👍 ").append(votes);
            if (!TextUtils.isEmpty(time)) header.append("  ·  ").append(time);

            TextView tvHead = new TextView(ctx);
            tvHead.setText(header.toString());
            tvHead.setTextColor(0xFFFFB74D);
            tvHead.setTextSize(12.5f);
            card.addView(tvHead);

            TextView tvBody = new TextView(ctx);
            tvBody.setText(content);
            tvBody.setTextColor(0xEEFFFFFF);
            tvBody.setTextSize(14f);
            tvBody.setLineSpacing(0f, 1.25f);
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bLp.topMargin = AutoSizeUtils.mm2px(ctx, 6);
            card.addView(tvBody, bLp);

            llCommentContainer.addView(card);
        }
        llCommentSection.setVisibility(llCommentContainer.getChildCount() > 0 ? View.VISIBLE : View.GONE);
    }

    private void triggerKeywordSearch(String keyword) {
        if (TextUtils.isEmpty(keyword)) return;
        dismiss();
        if (searchKeywordListener != null) {
            searchKeywordListener.onSearchKeyword(keyword);
        }
    }

    private void postToUi(Runnable task) {
        if (tvTitle != null) {
            tvTitle.post(task);
        }
    }

    private boolean isDialogUnavailable() {
        if (!isShowing()) return true;
        Context ctx = getContext();
        if (ctx instanceof Activity) {
            Activity act = (Activity) ctx;
            return act.isFinishing() || act.isDestroyed();
        }
        return false;
    }

    private static String firstNonEmpty(String... values) {
        if (values == null) return "";
        for (String v : values) {
            if (!TextUtils.isEmpty(v) && !"null".equalsIgnoreCase(v.trim())) {
                return v.trim();
            }
        }
        return "";
    }

    private static String cleanSiteText(String raw) {
        if (TextUtils.isEmpty(raw)) return "";
        return raw.replaceAll("\\[a=cr:(?:\\{.*?\\}|\\[.*?\\])\\/](.*?)\\[/a]", "$1")
                .replaceAll("<[^>]+>", "")
                .trim();
    }
}
