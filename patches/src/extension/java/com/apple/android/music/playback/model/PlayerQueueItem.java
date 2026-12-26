// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.playback.model;

public interface PlayerQueueItem {
    PlayerMediaItem getItem();
    long getPlaybackQueueId();
}
