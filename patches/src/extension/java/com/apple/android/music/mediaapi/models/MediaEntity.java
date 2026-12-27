// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.mediaapi.models;

import com.apple.android.music.mediaapi.models.internals.Attributes;

public abstract class MediaEntity {
    public final String getId() { return null; }
    public String getTitle() { return null; }
    public final String getImageUrl() { return null; }
    public final Attributes getAttributes() { return null; }
}
