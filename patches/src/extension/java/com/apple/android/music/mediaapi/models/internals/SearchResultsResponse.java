// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.mediaapi.models.internals;

import com.apple.android.music.mediaapi.models.MediaEntity;
import java.util.List;

public final class SearchResultsResponse {
    public static final class SearchSectionResultResponse {
        public List<MediaEntity> getData() { return null; }
    }
    public SearchSectionResultResponse getSong() { return null; }
    public SearchSectionResultResponse getAlbum() { return null; }
    public SearchSectionResultResponse getPlaylist() { return null; }
}
