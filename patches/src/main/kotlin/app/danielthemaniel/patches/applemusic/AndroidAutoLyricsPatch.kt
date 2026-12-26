package app.danielthemaniel.patches.applemusic

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.booleanOption
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import org.w3c.dom.Element

private const val ANDROID = "http://schemas.android.com/apk/res/android"
private const val CAR_SERVICE = "app.danielthemaniel.patches.applemusic.extension.LyricsCarService"
private const val NOW_PLAYING = "Lapp/danielthemaniel/patches/applemusic/extension/NowPlaying;"
private const val LIBRARY = "Lapp/danielthemaniel/patches/applemusic/extension/Library;"

private const val AM = "Lcom/apple/android/music"
private const val MODEL = "$AM/ttml/javanative/model"
private const val CONTROLLER = "$AM/playback/controller/MediaPlayerController;"
private const val CONTROLLER_FACTORY = "$AM/playback/controller/MediaPlayerControllerFactory;"
private const val MEDIA_ITEM = "$AM/playback/model/PlayerMediaItem;"
private const val QUEUE_ITEM = "$AM/playback/model/PlayerQueueItem;"
private const val LYRICS_LOADER = "$AM/player/viewmodel/PlayerLyricsViewModel;"
private const val QUEUE_PROVIDER = "$AM/playback/queue/PlaybackQueueItemProvider;"
private const val STORE_PROVIDER = "$AM/playback/queue/StorePlaybackQueueItemProvider\$Builder;"
private const val SEARCH_SESSION = "$AM/mediaapi/repository/MediaApiSearchSession;"
private const val SEARCH_SESSION_IMPL = "$AM/mediaapi/repository/MediaApiSearchSessionImpl;"
private const val SEARCH_RESPONSE = "$AM/mediaapi/repository/MediaApiSearchResultsResponse;"
private const val SEARCH_RESULTS = "$AM/mediaapi/models/internals/SearchResultsResponse"
private const val MEDIA_ENTITY = "$AM/mediaapi/models/MediaEntity;"
private const val ATTRIBUTES = "$AM/mediaapi/models/internals/Attributes;"
private const val SEARCH_SCREEN = "$AM/search/Search2ViewModel;"
private const val SONG = "$AM/model/Song;"
private const val STRING = "Ljava/lang/String;"

/** Everything the extension calls in the app, as "class->name(parameters)return". Checked while patching. */
private val USED_MEMBERS = listOf(
    "$CONTROLLER->getCurrentItem()$QUEUE_ITEM",
    "$CONTROLLER->getCurrentPosition()J",
    "$CONTROLLER->getDuration()J",
    "$CONTROLLER->getPlaybackState()I",
    "$CONTROLLER->isBuffering()Z",
    "$CONTROLLER->play()V",
    "$CONTROLLER->pause()V",
    "$CONTROLLER->skipToNextItem()V",
    "$CONTROLLER->skipToPreviousItem()V",
    "$CONTROLLER->seekToPosition(J)V",
    "$CONTROLLER->getQueueItems()Ljava/util/List;",
    "$CONTROLLER->skipToQueueItemWithId(J)V",
    "$CONTROLLER->prepare(${QUEUE_PROVIDER}IZ)V",
    "$CONTROLLER->canSetShuffleMode()Z",
    "$CONTROLLER->getShuffleMode()I",
    "$CONTROLLER->setShuffleMode(I)V",
    "$CONTROLLER->canSetRepeatMode()Z",
    "$CONTROLLER->getRepeatMode()I",
    "$CONTROLLER->setRepeatMode(I)V",
    "$CONTROLLER->canSetContinuousPlaybackMode()Z",
    "$CONTROLLER->getContinuousPlaybackState()I",
    "$CONTROLLER->getVocalAttenuationMode()I",
    "$CONTROLLER->getVocalAttenuationState()I",
    "$CONTROLLER->setVocalAttenuationMode(I)V",
    "$CONTROLLER->setVocalAttenuationLevel(F)V",
    "$STORE_PROVIDER-><init>([$STRING)V",
    "$STORE_PROVIDER->build()$QUEUE_PROVIDER",
    "$QUEUE_ITEM->getItem()$MEDIA_ITEM",
    "$QUEUE_ITEM->getPlaybackQueueId()J",
    "$MEDIA_ITEM->getTitle()$STRING",
    "$MEDIA_ITEM->getArtistName()$STRING",
    "$MEDIA_ITEM->getSubscriptionStoreId()$STRING",
    "$MEDIA_ITEM->getPersistentId()J",
    "$MEDIA_ITEM->getDuration()J",
    "$MEDIA_ITEM->getArtworkUrl(II)$STRING",
    "$MEDIA_ITEM->getArtworkBackgroundColor()I",
    "$MEDIA_ITEM->hasLyricsAvailable()Z",
    "$MEDIA_ITEM->getCustomLyrics()$STRING",
    "$MEDIA_ITEM->offlineLyricsFilePath()$STRING",
    "$MEDIA_ITEM->getLikeState()I",
    "$MEDIA_ITEM->inLibrary()Z",
    "$SEARCH_SESSION->searchStoreWithSocial(${STRING}Ljava/util/Map;Ljava/util/Map;)V",
    "$SEARCH_RESPONSE->getResults()$SEARCH_RESULTS;",
    "$SEARCH_RESULTS;->getSong()$SEARCH_RESULTS\$SearchSectionResultResponse;",
    "$SEARCH_RESULTS;->getAlbum()$SEARCH_RESULTS\$SearchSectionResultResponse;",
    "$SEARCH_RESULTS;->getPlaylist()$SEARCH_RESULTS\$SearchSectionResultResponse;",
    "$SEARCH_RESULTS\$SearchSectionResultResponse;->getData()Ljava/util/List;",
    "$MEDIA_ENTITY->getId()$STRING",
    "$MEDIA_ENTITY->getTitle()$STRING",
    "$MEDIA_ENTITY->getImageUrl()$STRING",
    "$MEDIA_ENTITY->getAttributes()$ATTRIBUTES",
    "$ATTRIBUTES->getArtistName()$STRING",
    "$ATTRIBUTES->getCuratorName()$STRING",
    "$SONG-><init>()V",
    "$SONG->setId($STRING)V",
    "$SONG->setQueueId(J)V",
    "$SONG->setPersistentId(J)V",
    "$SONG->setTitle($STRING)V",
    "$SONG->setArtistName($STRING)V",
    "$SONG->setHasLyrics(Z)V",
    "$SONG->setOfflineLyricsFilePath($STRING)V",
    "$LYRICS_LOADER-><init>(Landroid/app/Application;)V",
    "$LYRICS_LOADER->loadLyrics($AM/model/PlaybackItem;)V",
    "$AM/player/LyricsBackgroundLayerView;-><init>(Landroid/content/Context;)V",
    "$AM/player/LyricsBackgroundLayerView;->setArtwork(Landroid/graphics/Bitmap;)V",
    "$MODEL/SongInfo\$SongInfoPtr;->get()$MODEL/SongInfo\$SongInfoNative;",
    "$MODEL/SongInfo\$SongInfoNative;->getAdamId()J",
    "$MODEL/SongInfo\$SongInfoNative;->getTiming()J",
    "$MODEL/SongInfo\$SongInfoNative;->getSections()$MODEL/LyricsSectionVector;",
    "$MODEL/SongInfo\$SongInfoNative;->getAgents()$MODEL/LyricsAgentVector;",
    "$MODEL/LyricsSectionVector;->get(J)$MODEL/LyricsSection\$LyricsSectionPtr;",
    "$MODEL/LyricsSectionVector;->size()J",
    "$MODEL/LyricsSection\$LyricsSectionPtr;->get()$MODEL/LyricsSection\$LyricsSectionNative;",
    "$MODEL/LyricsSection\$LyricsSectionNative;->getLines()$MODEL/LyricsLineVector;",
    "$MODEL/LyricsLineVector;->get(J)$MODEL/LyricsLine\$LyricsLinePtr;",
    "$MODEL/LyricsLineVector;->size()J",
    "$MODEL/LyricsLine\$LyricsLinePtr;->get()$MODEL/LyricsLine\$LyricsLineNative;",
    "$MODEL/LyricsLine\$LyricsLineNative;->getHtmlLineText()$STRING",
    "$MODEL/LyricsLine\$LyricsLineNative;->getHtmlBackgroundVocalsLineText()$STRING",
    "$MODEL/LyricsLine\$LyricsLineNative;->getWords()$MODEL/LyricsWordVector;",
    "$MODEL/LyricsLine\$LyricsLineNative;->getAgent()$STRING",
    "$MODEL/LyricsLine\$LyricsLineNative;->getBegin()I",
    "$MODEL/LyricsLine\$LyricsLineNative;->getEnd()I",
    "$MODEL/LyricsWordVector;->get(J)$MODEL/LyricsWord\$LyricsWordPtr;",
    "$MODEL/LyricsWordVector;->size()J",
    "$MODEL/LyricsWord\$LyricsWordPtr;->get()$MODEL/LyricsWord\$LyricsWordNative;",
    "$MODEL/LyricsWord\$LyricsWordNative;->getHtmlLineText()$STRING",
    "$MODEL/LyricsWord\$LyricsWordNative;->isWhitespace()Z",
    "$MODEL/LyricsWord\$LyricsWordNative;->getBegin()I",
    "$MODEL/LyricsWord\$LyricsWordNative;->getEnd()I",
    "$MODEL/LyricsAgentVector;->get(J)$MODEL/LyricsAgent\$LyricsAgentPtr;",
    "$MODEL/LyricsAgentVector;->size()J",
    "$MODEL/LyricsAgent\$LyricsAgentPtr;->get()$MODEL/LyricsAgent\$LyricsAgentNative;",
    "$MODEL/LyricsAgent\$LyricsAgentNative;->getId()$STRING",
)

/** Builds the lists of commands Apple Music's media session accepts, one per kind of caller. */
private object SessionCommandsFingerprint : Fingerprint(
    name = "<init>",
    strings = listOf(
        "com.apple.android.music.playback.action.PLAY_PROVIDER",
        "com.apple.android.music.playback.command.COMMAND_LYRICS_DISPLAYED",
    ),
)

@Suppress("unused")
val androidAutoLyricsPatch = patch(
    name = "Android Auto lyrics",
    description = "Adds an \"Apple Music Lyrics\" app to Android Auto that fills the car screen: scrolling lyrics on Apple " +
        "Music's animated background, playback controls beside them, and your library and search. It is registered as a " +
        "navigation app to get the full screen, but leaves Maps' directions running. Android Auto only shows it when the " +
        "app is installed as if from Google Play (UnknownAuto).",
    default = true,
) {
    compatibleWith(COMPATIBILITY_APPLE_MUSIC)
    extendWith("extensions/applemusic.dex")

    val keepMediaApp by booleanOption(
        key = "keepMediaApp",
        default = true,
        title = "Keep the normal Apple Music app",
        description = "Keeps Apple Music's own media app (browsing, now playing) in Android Auto next to the lyrics. " +
            "Turn off only if the lyrics app doesn't appear beside it.",
        required = true,
    )

    execute {
        // ---- check what the extension relies on ------------------------------------------------------
        fun exists(member: String): Boolean {
            val signature = member.substringAfter("->")
            var type: String? = member.substringBefore("->")
            while (type != null) {
                val classDef = classDefByOrNull(type) ?: return false
                if (classDef.methods.any { "${it.name}(${it.parameterTypes.joinToString("")})${it.returnType}" == signature }) return true
                if (signature.startsWith("<init>")) return false
                type = classDef.superclass
            }
            return false
        }
        val missing = USED_MEMBERS.filterNot(::exists)
        if (missing.isNotEmpty()) throw PatchException("Apple Music changed: ${missing.size} members missing, e.g. ${missing.take(3)}")

        // ---- hooks -----------------------------------------------------------------------------------
        // The player: every controller the playback service creates is handed to the extension.
        val createController = mutableClassDefBy(CONTROLLER_FACTORY).methods.singleOrNull {
            it.name == "createLocalController" && it.parameterTypes.map(CharSequence::toString) == listOf("Landroid/os/Handler;")
        } ?: throw PatchException("createLocalController(Handler) not found")
        val returns = createController.implementation!!.instructions.withIndex()
            .filter { it.value.opcode == Opcode.RETURN_OBJECT }.map { it.index }.reversed()
        if (returns.isEmpty()) throw PatchException("createLocalController(Handler) returns nothing")
        returns.forEach { index ->
            val register = createController.getInstruction<OneRegisterInstruction>(index).registerA
            createController.addInstruction(
                index,
                "invoke-static/range {v$register .. v$register}, $NOW_PLAYING->controllerCreated($CONTROLLER)V",
            )
        }

        // The lyrics: this method ends every load, with null when it failed.
        val lyricsLoaded = mutableClassDefBy(LYRICS_LOADER).methods.singleOrNull {
            it.name == "buildTimeRangeToLyricsMap" &&
                it.parameterTypes.map(CharSequence::toString) == listOf("$MODEL/SongInfo\$SongInfoPtr;")
        } ?: throw PatchException("buildTimeRangeToLyricsMap not found")
        lyricsLoaded.addInstruction(
            0,
            "invoke-static/range {p0 .. p1}, $NOW_PLAYING->lyricsLoaded($LYRICS_LOADER$MODEL/SongInfo\$SongInfoPtr;)V",
        )

        // Search: made the way the app's search screen does it. Its parts have obfuscated names, so they
        // are read from that screen, and the scope comes from the lyrics loader (also a ViewModel).
        val newSession = classDefByOrNull(SEARCH_SCREEN)?.methods?.singleOrNull { it.name == "createSearchSession" }
            ?.implementation?.instructions?.toList() ?: throw PatchException("createSearchSession not found")
        val calls = newSession.mapNotNull { (it as? ReferenceInstruction)?.reference as? MethodReference }
        val holder = newSession.filter { it.opcode == Opcode.SGET_OBJECT }
            .map { (it as ReferenceInstruction).reference as FieldReference }.singleOrNull()
            ?: throw PatchException("Search repository not found")
        val getRepository = calls.singleOrNull { it.definingClass == holder.type && it.parameterTypes.isEmpty() }
            ?: throw PatchException("Search repository getter not found")
        val create = calls.singleOrNull { it.name == "createMediaApiSearchSession\$default" }
            ?: throw PatchException("Search session factory not found")
        val getScope = calls.singleOrNull { it.definingClass != holder.type && it.parameterTypes.size == 1 }
            ?: throw PatchException("Search scope not found")
        generateSequence(LYRICS_LOADER) { classDefByOrNull(it)?.superclass }
            .firstOrNull { it == getScope.parameterTypes.single().toString() }
            ?: throw PatchException("The lyrics loader has no scope for search")
        if (create.parameterTypes.size != 5 || create.returnType != SEARCH_SESSION) throw PatchException("Search session factory changed")
        mutableClassDefBy(LIBRARY).methods.apply {
            val placeholder = single { it.name == "newSearchSession" }
            remove(placeholder)
            add(
                ImmutableMethod(
                    LIBRARY, placeholder.name, placeholder.parameters, placeholder.returnType,
                    AccessFlags.PRIVATE.value or AccessFlags.STATIC.value, null, null, MutableMethodImplementation(5),
                ).toMutable().apply {
                    addInstructions(
                        0,
                        """
                            sget-object v0, $holder
                            invoke-virtual { v0 }, $getRepository
                            move-result-object v0
                            invoke-static { p0 }, $getScope
                            move-result-object v1
                            const/4 v2, 0x2
                            const/4 v3, 0x0
                            invoke-static { v0, v1, v3, v2, v3 }, $create
                            move-result-object v0
                            return-object v0
                        """,
                    )
                },
            )
        }
        val searchLoaded = mutableClassDefBy(SEARCH_SESSION_IMPL).methods.singleOrNull {
            it.name == "postSearchCatalogueResults" && it.parameterTypes.map(CharSequence::toString) == listOf(SEARCH_RESPONSE)
        } ?: throw PatchException("postSearchCatalogueResults not found")
        searchLoaded.addInstruction(
            0,
            "invoke-static/range {p0 .. p1}, $LIBRARY->searchLoaded(Ljava/lang/Object;$SEARCH_RESPONSE)V",
        )

        // Favourite and Add to Library: the session keeps a full list of commands for the car and a
        // shorter one for the app's own process, which lacks these two. Add the first to the second.
        SessionCommandsFingerprint.method.apply {
            data class CommandList(val at: Int, val list: Int, val owner: Int, val set: Int, val field: FieldReference)
            val code = implementation!!.instructions
            val lists = (0 until code.size - 2).mapNotNull { at ->
                val made = code[at]
                val filled = code[at + 1]
                val stored = code[at + 2]
                if (made.opcode != Opcode.NEW_INSTANCE || filled.opcode != Opcode.INVOKE_DIRECT || stored.opcode != Opcode.IPUT_OBJECT) return@mapNotNull null
                val constructor = (filled as ReferenceInstruction).reference as MethodReference
                if (constructor.parameterTypes.map(CharSequence::toString) != listOf("Ljava/util/HashSet;")) return@mapNotNull null
                val field = (stored as ReferenceInstruction).reference as FieldReference
                if (field.type != constructor.definingClass) return@mapNotNull null
                stored as TwoRegisterInstruction
                CommandList(at, stored.registerA, stored.registerB, (filled as FiveRegisterInstruction).registerD, field)
            }
            if (lists.size != 2) throw PatchException("Expected two session command lists, found ${lists.size}")
            val (full, own) = lists
            val commands = classDefByOrNull(full.field.type)!!.fields.singleOrNull { !AccessFlags.STATIC.isSet(it.accessFlags) }
                ?: throw PatchException("Session command set not found")
            addInstructions(
                own.at,
                """
                    iget-object v${own.list}, v${own.owner}, ${full.field}
                    iget-object v${own.list}, v${own.list}, $commands
                    invoke-virtual { v${own.set}, v${own.list} }, Ljava/util/HashSet;->addAll(Ljava/util/Collection;)Z
                """,
            )
        }

        // ---- manifest --------------------------------------------------------------------------------
        var descriptor: String? = null
        document("AndroidManifest.xml").use { document ->
            val manifest = document.documentElement
            val application = document.getElementsByTagName("application").item(0) as Element
            fun elements(tag: String): List<Element> = document.getElementsByTagName(tag).let { nodes ->
                (0 until nodes.length).map { nodes.item(it) as Element }
            }
            fun element(tag: String, vararg attributes: Pair<String, String>) = document.createElement(tag).apply {
                attributes.forEach { (name, value) -> setAttributeNS(ANDROID, "android:$name", value) }
            }

            // Apple's apps share one user ID, which Android only allows between apps with the same
            // signature: a re-signed Apple Music couldn't be installed next to Apple Music Classical.
            manifest.removeAttributeNS(ANDROID, "sharedUserId")
            manifest.removeAttribute("android:sharedUserId")

            application.appendChild(
                element("service", "name" to CAR_SERVICE, "exported" to "true", "label" to "Apple Music Lyrics").apply {
                    appendChild(
                        element("intent-filter").apply {
                            appendChild(element("action", "name" to "androidx.car.app.CarAppService"))
                            appendChild(element("category", "name" to "androidx.car.app.category.NAVIGATION"))
                        },
                    )
                },
            )
            if (elements("meta-data").none { it.getAttributeNS(ANDROID, "name") == "androidx.car.app.minCarApiLevel" }) {
                application.appendChild(element("meta-data", "name" to "androidx.car.app.minCarApiLevel", "value" to "5"))
            }
            for (permission in listOf("androidx.car.app.NAVIGATION_TEMPLATES", "androidx.car.app.ACCESS_SURFACE")) {
                if (elements("uses-permission").none { it.getAttributeNS(ANDROID, "name") == permission }) {
                    manifest.insertBefore(element("uses-permission", "name" to permission), application)
                }
            }

            // The car service checks who is connecting, for which it must be able to see the host.
            val queries = elements("queries").firstOrNull()
                ?: element("queries").also { manifest.insertBefore(it, application) }
            for (host in listOf(
                "com.google.android.projection.gearhead", "app.seb3thehacker.gearslip", "app.seb3thehacker.gearslip.dev",
                "app.johninnl.drivedeck", "app.johninnl.drivedeck.dev",
            )) {
                if (elements("package").none { it.getAttributeNS(ANDROID, "name") == host }) {
                    queries.appendChild(element("package", "name" to host))
                }
            }

            descriptor = elements("meta-data")
                .firstOrNull { it.getAttributeNS(ANDROID, "name") == "com.google.android.gms.car.application" }
                ?.getAttributeNS(ANDROID, "resource")?.takeIf { it.startsWith("@xml/") }?.removePrefix("@xml/")
                ?: throw PatchException("Apple Music's Android Auto description not found")
        }

        document("res/xml/$descriptor.xml").use { document ->
            val root = document.documentElement
            val uses = root.getElementsByTagName("uses").let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
            if (uses.none { it.getAttribute("name") == "template" }) {
                root.appendChild(document.createElement("uses").apply { setAttribute("name", "template") })
            }
            if (keepMediaApp == false) uses.filter { it.getAttribute("name") == "media" }.forEach(root::removeChild)
        }
    }
}
