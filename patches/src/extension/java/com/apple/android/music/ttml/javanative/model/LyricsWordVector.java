// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.ttml.javanative.model;

public class LyricsWordVector {
    public native LyricsWord.LyricsWordPtr get(long index);
    public native long size();
}
