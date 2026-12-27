package app.danielthemaniel.patches.applemusic

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.removeInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.bytecodePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

/** Media3's isTrustedForMediaControl(RemoteUserInfo). */
private object TrustedForMediaControlFingerprint : Fingerprint(
    returnType = "Z",
    strings = listOf(
        "android.permission.STATUS_BAR_SERVICE",
        "android.permission.MEDIA_CONTENT_CONTROL",
        "enabled_notification_listeners",
    ),
)

/**
 * Apple Music gives apps it doesn't trust a session without any playback command, so their play, pause
 * and skip are dropped without an error. An app is trusted when it has notification access (or a system
 * permission), but the check first looks the app up with getApplicationInfo(). Android hides installed
 * apps that aren't listed in the manifest's <queries>, so that lookup fails and the app is refused
 * before its notification access is looked at.
 *
 * This skips only the lookup. Apps without notification access are still refused.
 */
@Suppress("unused")
val mediaControlFromOtherAppsPatch = bytecodePatch(
    name = "Media control from other apps",
    description = "Lets apps with notification access, such as Key Mapper, control playback again (play, pause, skip, seek).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_APPLE_MUSIC)

    execute {
        TrustedForMediaControlFingerprint.method.apply {
            val lookup = implementation!!.instructions.indexOfFirst {
                val called = (it as? ReferenceInstruction)?.reference as? MethodReference
                called?.definingClass == "Landroid/content/pm/PackageManager;" && called.name == "getApplicationInfo"
            }
            if (lookup < 0) throw PatchException("Package lookup not found in the media control check")
            val result = getInstruction(lookup + 1)
            if (result.opcode != Opcode.MOVE_RESULT_OBJECT) throw PatchException("The media control check changed")

            // The result is only compared with null: any object will do.
            replaceInstruction(lookup + 1, "const-string v${(result as OneRegisterInstruction).registerA}, \"\"")
            removeInstruction(lookup)
        }
    }
}
