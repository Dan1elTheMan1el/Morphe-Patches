// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.model;

public interface CollectionItemView {
    String getTitle();
    int getContentType();
    long getPersistentId();
    String getImageUrl();
    int getPinAction();
}
