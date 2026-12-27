// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.playback.controller;

import com.apple.android.music.playback.model.PlayerQueueItem;
import com.apple.android.music.playback.queue.PlaybackQueueItemProvider;
import java.util.List;

public interface MediaPlayerController {
    PlayerQueueItem getCurrentItem();
    List<PlayerQueueItem> getQueueItems();
    long getCurrentPosition();
    long getDuration();
    int getPlaybackState();
    boolean isBuffering();
    void prepare(PlaybackQueueItemProvider provider, int insertionType, boolean play);
    void play();
    void pause();
    void skipToNextItem();
    void skipToPreviousItem();
    void skipToQueueItemWithId(long queueId);
    void seekToPosition(long positionMs);
    boolean canSetShuffleMode();
    int getShuffleMode();
    void setShuffleMode(int mode);
    boolean canSetRepeatMode();
    int getRepeatMode();
    void setRepeatMode(int mode);
    boolean canSetContinuousPlaybackMode();
    int getContinuousPlaybackState();
    int getVocalAttenuationMode();
    int getVocalAttenuationState();
    void setVocalAttenuationMode(int mode);
    void setVocalAttenuationLevel(float level);
}
