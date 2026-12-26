// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.ttml.javanative.model;

public class SongInfo {
    public static class SongInfoPtr {
        public native SongInfoNative get();
    }
    public static class SongInfoNative {
        public native long getAdamId();
        public native long getTiming();
        public native LyricsSectionVector getSections();
        public native LyricsAgentVector getAgents();
    }
}
