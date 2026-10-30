package com.github.tvbox.osc.player;

import android.content.Context;

import xyz.doikki.videoplayer.player.PlayerFactory;

public class VlcMediaPlayerFactory extends PlayerFactory<VlcMediaPlayer> {

    public static VlcMediaPlayerFactory create() {
        return new VlcMediaPlayerFactory();
    }

    @Override
    public VlcMediaPlayer createPlayer(Context context) {
        return new VlcMediaPlayer(context);
    }
}
