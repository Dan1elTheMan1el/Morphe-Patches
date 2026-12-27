// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.ttml.javanative.model;

public class LyricsSection {
    public static class LyricsSectionPtr {
        public native LyricsSectionNative get();
    }
    public static class LyricsSectionNative extends LyricsTiming {
        public native LyricsLineVector getLines();
    }
}
