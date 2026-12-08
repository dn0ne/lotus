package com.dn0ne.player.app.domain.playback

import androidx.media3.common.Player

enum class PlaybackMode {
    Repeat,
    RepeatOne,
    Shuffle
}

fun Player.applyPlaybackMode(playbackMode: PlaybackMode) {
    when (playbackMode) {
        PlaybackMode.Repeat -> {
            repeatMode = Player.REPEAT_MODE_ALL
            shuffleModeEnabled = false
        }

        PlaybackMode.RepeatOne -> {
            repeatMode = Player.REPEAT_MODE_ONE
            shuffleModeEnabled = false
        }

        PlaybackMode.Shuffle -> {
            repeatMode = Player.REPEAT_MODE_ALL
            shuffleModeEnabled = true
        }
    }
}
