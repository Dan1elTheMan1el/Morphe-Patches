// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.ttml.javanative.model;

public class LyricsLine {
    public static class LyricsLinePtr {
        public native LyricsLineNative get();
    }
    public static class LyricsLineNative extends LyricsTiming {
        public native String getHtmlLineText();
        public native String getHtmlBackgroundVocalsLineText();
        public native LyricsWordVector getWords();
    }
}
