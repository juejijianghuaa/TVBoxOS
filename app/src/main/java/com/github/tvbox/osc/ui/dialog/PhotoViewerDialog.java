package com.github.tvbox.osc.ui.dialog;

import android.content.Context;
import android.graphics.Color;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.github.tvbox.osc.R;
import com.github.tvbox.osc.util.DoubanDetailHelper;
import com.github.tvbox.osc.util.ImgUtil;

import java.util.List;

import me.jessyan.autosize.utils.AutoSizeUtils;

/**
 * 全屏剧照相册浏览器：支持遥控器左右键与触屏滑动切换，点击或按返回关闭。
 */
public class PhotoViewerDialog extends BaseDialog {

    private final List<String> photoUrls;
    private int currentIndex;
    private ImageView imageView;
    private TextView indexView;

    public PhotoViewerDialog(@NonNull Context context, List<String> photoUrls, int initialIndex) {
        super(context, R.style.CustomDialogStyleDim);
        this.photoUrls = photoUrls;
        this.currentIndex = Math.max(0, Math.min(initialIndex, photoUrls.size() - 1));
        initUi(context);
        showCurrentPhoto();
    }

    private void initUi(Context context) {
        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(0xEE000000);
        root.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        imageView = new ImageView(context);
        imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(imageView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        indexView = new TextView(context);
        indexView.setTextColor(Color.WHITE);
        indexView.setTextSize(14f);
        indexView.setBackgroundColor(0x88000000);
        int hPad = AutoSizeUtils.mm2px(context, 16);
        int vPad = AutoSizeUtils.mm2px(context, 6);
        indexView.setPadding(hPad, vPad, hPad, vPad);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = AutoSizeUtils.mm2px(context, 28);
        root.addView(indexView, lp);

        final GestureDetector detector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                dismiss();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                if (Math.abs(dx) > 80f) {
                    if (dx < 0) showNext();
                    else showPrev();
                    return true;
                }
                return false;
            }
        });
        root.setOnTouchListener((v, event) -> {
            detector.onTouchEvent(event);
            return true;
        });

        setContentView(root);
        Window window = getWindow();
        if (window != null) {
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
    }

    private void showPrev() {
        if (photoUrls == null || photoUrls.size() <= 1) return;
        currentIndex = (currentIndex - 1 + photoUrls.size()) % photoUrls.size();
        showCurrentPhoto();
    }

    private void showNext() {
        if (photoUrls == null || photoUrls.size() <= 1) return;
        currentIndex = (currentIndex + 1) % photoUrls.size();
        showCurrentPhoto();
    }

    private void showCurrentPhoto() {
        if (photoUrls == null || photoUrls.isEmpty()) return;
        String url = DoubanDetailHelper.decorateImageUrl(photoUrls.get(currentIndex));
        indexView.setText((currentIndex + 1) + " / " + photoUrls.size() + "   (左右切换 · 返回关闭)");
        Glide.with(getContext().getApplicationContext())
                .load(ImgUtil.getImageModel(url))
                .apply(new RequestOptions()
                        .format(DecodeFormat.PREFER_RGB_565)
                        .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC))
                .into(imageView);
    }

    @Override
    public boolean onKeyDown(int keyCode, @NonNull KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            showPrev();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            showNext();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
