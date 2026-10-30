package com.github.tvbox.osc.player;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.text.TextUtils;
import android.view.Surface;
import android.view.SurfaceHolder;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IMedia;
import org.videolan.libvlc.interfaces.IVLCVout;

import java.util.ArrayList;
import java.util.Map;

import com.github.tvbox.osc.util.LOG;

import xyz.doikki.videoplayer.player.AbstractPlayer;

/**
 * 内嵌 libvlc 播放内核，视频直接出到 SurfaceView/Surface，不经过系统 MediaPlayer。
 * 与外部拉起 VLC App 无关，这里是进程内播放。
 */
public class VlcMediaPlayer extends AbstractPlayer implements MediaPlayer.EventListener {

    private final Context mAppContext;
    private LibVLC mLibVLC;
    private MediaPlayer mMediaPlayer;
    private Media mMedia;
    private int mBufferedPercent;
    private boolean mPrepared;
    private boolean mLooping;
    private SurfaceHolder mSurfaceHolder;
    private Surface mSurface;
    private int mReportedWidth;
    private int mReportedHeight;
    /** 视频尺寸只能从这个回调拿，Vout 事件里 getCurrentVideoTrack 常常还是 null */
    private final IVLCVout.OnNewVideoLayoutListener mVideoLayoutListener = new IVLCVout.OnNewVideoLayoutListener() {
        @Override
        public void onNewVideoLayout(IVLCVout vlcVout, int width, int height, int visibleWidth, int visibleHeight, int sarNum, int sarDen) {
            reportVideoSize(visibleWidth > 0 ? visibleWidth : width, visibleHeight > 0 ? visibleHeight : height);
        }
    };

    /**
     * onNewVideoLayout 在部分固件上不回调，这里再按当前视频轨兜底轮询一次。
     */
    private void reportVideoSizeByTrack() {
        if (mMediaPlayer == null) return;
        IMedia.VideoTrack track = (IMedia.VideoTrack) mMediaPlayer.getCurrentVideoTrack();
        if (track == null) return;
        reportVideoSize(track.width, track.height);
    }

    private void reportVideoSize(int width, int height) {
        if (mPlayerEventListener == null || width <= 0 || height <= 0) return;
        if (width == mReportedWidth && height == mReportedHeight) return;
        mReportedWidth = width;
        mReportedHeight = height;
        LOG.i("vlc-video-size: " + width + "x" + height);
        mPlayerEventListener.onVideoSizeChanged(width, height);
    }

    public VlcMediaPlayer(Context context) {
        mAppContext = context.getApplicationContext();
    }

    @Override
    public void initPlayer() {
        ArrayList<String> options = new ArrayList<>();
        // 高帧率片源不主动丢帧，交给 vout 自己控速
        options.add("--no-drop-late-frames");
        options.add("--no-skip-frames");
        // 变速时做音频时间伸缩，避免变调
        options.add("--audio-time-stretch");
        options.add("--network-caching=1500");
        mLibVLC = new LibVLC(mAppContext, options);
        mMediaPlayer = new MediaPlayer(mLibVLC);
        mMediaPlayer.setEventListener(this);
    }

    @Override
    public void setOptions() {
    }

    @Override
    public void setDataSource(String path, Map<String, String> headers) {
        try {
            Media media = new Media(mLibVLC, Uri.parse(path));
            // 开启 MediaCodec 硬解；(true, false) = 允许回退到软解
            media.setHWDecoderEnabled(true, false);
            media.addOption(":network-caching=1500");
            if (headers != null) {
                String userAgent = headers.get("User-Agent");
                if (!TextUtils.isEmpty(userAgent)) media.addOption(":http-user-agent=" + userAgent);
                String referer = headers.get("Referer");
                if (!TextUtils.isEmpty(referer)) media.addOption(":http-referrer=" + referer);
            }
            setMedia(media);
        } catch (Exception e) {
            mPlayerEventListener.onError();
        }
    }

    @Override
    public void setDataSource(AssetFileDescriptor fd) {
        try {
            setMedia(new Media(mLibVLC, fd));
        } catch (Exception e) {
            mPlayerEventListener.onError();
        }
    }

    private void setMedia(Media media) {
        if (mMedia != null) mMedia.release();
        mMedia = media;
        mPrepared = false;
        mBufferedPercent = 0;
        mReportedWidth = 0;
        mReportedHeight = 0;
        mMediaPlayer.setMedia(media);
    }

    @Override
    public void start() {
        if (mMediaPlayer == null) return;
        mMediaPlayer.play();
    }

    @Override
    public void pause() {
        if (mMediaPlayer == null) return;
        mMediaPlayer.pause();
    }

    @Override
    public void stop() {
        if (mMediaPlayer == null) return;
        mMediaPlayer.stop();
    }

    @Override
    public void prepareAsync() {
        // libvlc 没有单独的 prepare，play 之后由 Playing 事件当作 prepared
        if (mMediaPlayer == null) return;
        mMediaPlayer.play();
    }

    @Override
    public void reset() {
        if (mMediaPlayer != null) {
            mMediaPlayer.stop();
            mMediaPlayer.setMedia(null);
        }
        if (mMedia != null) {
            mMedia.release();
            mMedia = null;
        }
        mPrepared = false;
        mBufferedPercent = 0;
    }

    @Override
    public void release() {
        mSurfaceHolder = null;
        mSurface = null;
        if (mMediaPlayer != null) {
            IVLCVout vout = mMediaPlayer.getVLCVout();
            if (vout.areViewsAttached()) vout.detachViews();
            mMediaPlayer.setEventListener(null);
            mMediaPlayer.release();
            mMediaPlayer = null;
        }
        if (mMedia != null) {
            mMedia.release();
            mMedia = null;
        }
        if (mLibVLC != null) {
            mLibVLC.release();
            mLibVLC = null;
        }
        mPrepared = false;
    }

    @Override
    public boolean isPlaying() {
        return mMediaPlayer != null && mMediaPlayer.isPlaying();
    }

    @Override
    public void seekTo(long time) {
        if (mMediaPlayer == null) return;
        mMediaPlayer.setTime(time);
    }

    @Override
    public long getCurrentPosition() {
        return mMediaPlayer == null ? 0 : mMediaPlayer.getTime();
    }

    @Override
    public long getDuration() {
        return mMediaPlayer == null ? 0 : mMediaPlayer.getLength();
    }

    @Override
    public int getBufferedPercentage() {
        return mBufferedPercent;
    }

    @Override
    public void setSurface(Surface surface) {
        if (mMediaPlayer == null || surface == null || !surface.isValid()) return;
        IVLCVout vout = mMediaPlayer.getVLCVout();
        // 已附加时再 setVideoSurface 会抛 IllegalStateException(Can't set view when already attached)
        if (vout.areViewsAttached()) {
            if (mSurface == surface) return;
            vout.detachViews();
        }
        vout.setVideoSurface(surface, null);
        vout.attachViews(mVideoLayoutListener);
        mSurface = surface;
        mSurfaceHolder = null;
    }

    @Override
    public void setDisplay(SurfaceHolder holder) {
        if (mMediaPlayer == null || holder == null) return;
        Surface surface = holder.getSurface();
        if (surface == null || !surface.isValid()) return;
        IVLCVout vout = mMediaPlayer.getVLCVout();
        if (vout.areViewsAttached()) {
            // 同一个 SurfaceView 只是尺寸变了，更新窗口大小就行，重复设置表面会抛异常
            if (mSurfaceHolder == holder) {
                android.graphics.Rect frame = holder.getSurfaceFrame();
                if (frame != null && frame.width() > 0 && frame.height() > 0) {
                    vout.setWindowSize(frame.width(), frame.height());
                }
                return;
            }
            vout.detachViews();
        }
        vout.setVideoSurface(surface, holder);
        vout.attachViews(mVideoLayoutListener);
        mSurfaceHolder = holder;
        mSurface = surface;
    }

    @Override
    public void setVolume(float v1, float v2) {
        if (mMediaPlayer == null) return;
        mMediaPlayer.setVolume((int) ((v1 + v2) / 2f * 100f));
    }

    @Override
    public void setLooping(boolean isLooping) {
        mLooping = isLooping;
    }

    @Override
    public void setSpeed(float speed) {
        if (mMediaPlayer == null) return;
        mMediaPlayer.setRate(speed);
    }

    @Override
    public float getSpeed() {
        return mMediaPlayer == null ? 1f : mMediaPlayer.getRate();
    }

    @Override
    public long getTcpSpeed() {
        return 0;
    }

    public MediaPlayer.TrackDescription[] getAudioTracks() {
        return mMediaPlayer == null ? null : mMediaPlayer.getAudioTracks();
    }

    public int getAudioTrack() {
        return mMediaPlayer == null ? -1 : mMediaPlayer.getAudioTrack();
    }

    public void setAudioTrack(int id) {
        if (mMediaPlayer != null) mMediaPlayer.setAudioTrack(id);
    }

    public MediaPlayer.TrackDescription[] getVideoTracks() {
        return mMediaPlayer == null ? null : mMediaPlayer.getVideoTracks();
    }

    public int getVideoTrack() {
        return mMediaPlayer == null ? -1 : mMediaPlayer.getVideoTrack();
    }

    public void setVideoTrack(int id) {
        if (mMediaPlayer != null) mMediaPlayer.setVideoTrack(id);
    }

    @Override
    public void onEvent(MediaPlayer.Event event) {
        if (mMediaPlayer == null || mPlayerEventListener == null) return;
        switch (event.type) {
            case MediaPlayer.Event.Playing:
                if (!mPrepared) {
                    mPrepared = true;
                    long startPosition = getStartPosition();
                    if (startPosition > 0) {
                        mMediaPlayer.setTime(startPosition);
                        markStartPositionApplied();
                    }
                    mPlayerEventListener.onPrepared();
                }
                reportVideoSizeByTrack();
                mPlayerEventListener.onInfo(AbstractPlayer.MEDIA_INFO_BUFFERING_END, 0);
                break;
            case MediaPlayer.Event.TimeChanged:
                reportVideoSizeByTrack();
                break;
            case MediaPlayer.Event.Buffering:
                mBufferedPercent = (int) event.getBuffering();
                if (mPrepared) {
                    mPlayerEventListener.onInfo(mBufferedPercent < 100
                            ? AbstractPlayer.MEDIA_INFO_BUFFERING_START
                            : AbstractPlayer.MEDIA_INFO_BUFFERING_END, 0);
                }
                break;
            case MediaPlayer.Event.Vout:
                reportVideoSizeByTrack();
                mPlayerEventListener.onInfo(AbstractPlayer.MEDIA_INFO_RENDERING_START, 0);
                break;
            case MediaPlayer.Event.EndReached:
                if (mLooping) {
                    mMediaPlayer.setTime(0);
                    mMediaPlayer.play();
                } else {
                    mPlayerEventListener.onCompletion();
                }
                break;
            case MediaPlayer.Event.EncounteredError:
                mPlayerEventListener.onError();
                break;
        }
    }
}
