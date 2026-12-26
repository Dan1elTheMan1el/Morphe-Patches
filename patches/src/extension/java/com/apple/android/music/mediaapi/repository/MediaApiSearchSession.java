// Compile-only stub: the real class is Apple Music's own. Never dexed (see patches/build.gradle.kts).
package com.apple.android.music.mediaapi.repository;

import java.util.Map;

public interface MediaApiSearchSession {
    void searchStoreWithSocial(String term, Map<String, String> storeParameters, Map<String, String> socialParameters);
}
