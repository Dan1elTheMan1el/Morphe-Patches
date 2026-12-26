// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.playback.queue;

import com.apple.android.music.model.CollectionItemView;

public final class LibraryItemPlaybackQueueItemProvider {
    public static final class Builder {
        public Builder(CollectionItemView item) {}
        public Builder shuffleMode(int mode) { return this; }
        public Builder globalShuffleMode(int mode) { return this; }
        public Builder playActivityFeatureName(String name) { return this; }
        public PlaybackQueueItemProvider build() { return null; }
    }
}
