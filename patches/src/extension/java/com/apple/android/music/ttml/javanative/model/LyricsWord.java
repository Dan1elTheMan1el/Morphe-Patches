// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.ttml.javanative.model;

public class LyricsWord {
    public static class LyricsWordPtr {
        public native LyricsWordNative get();
    }
    public static class LyricsWordNative extends LyricsTiming {
        public native String getHtmlLineText();
        public native boolean isWhitespace();
    }
}
