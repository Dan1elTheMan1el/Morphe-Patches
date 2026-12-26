// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.ttml.javanative.model;

public class LyricsAgent {
    public static class LyricsAgentPtr {
        public native LyricsAgentNative get();
    }
    public static class LyricsAgentNative {
        public native String getId();
    }
}
