package app.danielthemaniel.patches.applemusic

import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

/**
 * Apple Music. Package: com.apple.android.music
 * Analyzed on 7.1.0 (versionCode 1635), APKS = base + arm64_v8a + xxxhdpi splits, min SDK 32.
 *
 * R8 renames most classes, but everything the patches use keeps its name: the player interfaces, the
 * lyrics view model, the lyrics background view and the native (JavaCPP) lyrics classes.
 *
 * Re-signing notes (7.1.0): no PairIP and no check of the app's own signature. Play Integrity tokens are
 * optional on the client (a missing one is skipped); what Apple's servers do with that is up to them.
 */
internal val COMPATIBILITY_APPLE_MUSIC = Compatibility(
    name = "Apple Music",
    packageName = "com.apple.android.music",
    apkFileType = ApkFileType.APKS,
    appIconColor = 0xFA2D48,
    targets = listOf(
        AppTarget(version = "7.1.0", versionCode = 1635, minSdk = 32),
    ),
)
