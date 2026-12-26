// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.playback.queue;

public final class LibraryCollectionPlaybackQueueItemProvider {
    public static final class Builder {
        public Builder(int contentType, long persistentId) {}
        public Builder filterSubType(int contentType) { return this; }
        public Builder shuffleMode(int mode) { return this; }
        public Builder playActivityFeatureName(String name) { return this; }
        public PlaybackQueueItemProvider build() { return null; }
    }
}
