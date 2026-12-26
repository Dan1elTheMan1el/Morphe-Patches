// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.playback.model;

public interface PlayerMediaItem {
    String getTitle();
    String getArtistName();
    String getSubscriptionStoreId();
    long getPersistentId();
    long getDuration();
    String getArtworkUrl(int width, int height);
    int getArtworkBackgroundColor();
    boolean hasLyricsAvailable();
    String getCustomLyrics();
    String offlineLyricsFilePath();
    int getLikeState();
    boolean inLibrary();
}
