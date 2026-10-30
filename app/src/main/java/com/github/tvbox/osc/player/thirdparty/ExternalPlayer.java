package com.github.tvbox.osc.player.thirdparty;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.util.Log;

import com.github.tvbox.osc.base.App;

import java.util.ArrayList;
import java.util.List;

/**
 * 通用外部播放器：把地址交给系统，由用户选择已安装的播放器打开。
 * 通用 Intent 无法传递请求头和内置字幕，这两项只能在应用内的 IJK/EXO 播放器里使用。
 */
public class ExternalPlayer {
    public static final String TAG = "ThirdParty.External";

    public static boolean isAvailable() {
        return !queryPlayers().isEmpty();
    }

    public static boolean run(Activity activity, String url, String title) {
        List<ResolveInfo> players = queryPlayers();
        if (players.isEmpty()) return false;

        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndTypeAndNormalize(Uri.parse(url), "video/*");
        if (title != null && !title.isEmpty()) intent.putExtra("title", title);

        Intent target = players.size() == 1
                ? intent.setPackage(players.get(0).activityInfo.packageName)
                : Intent.createChooser(intent, "选择播放器");
        try {
            activity.startActivity(target);
            return true;
        } catch (ActivityNotFoundException ex) {
            Log.e(TAG, "Can't run external player", ex);
            return false;
        }
    }

    private static List<ResolveInfo> queryPlayers() {
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndTypeAndNormalize(Uri.parse("file:///sdcard/video.mp4"), "video/*");
        List<ResolveInfo> all = App.getInstance().getPackageManager().queryIntentActivities(intent, 0);
        List<ResolveInfo> result = new ArrayList<>();
        String self = App.getInstance().getPackageName();
        for (ResolveInfo info : all) {
            if (info.activityInfo != null && !self.equals(info.activityInfo.packageName)) result.add(info);
        }
        return result;
    }
}
