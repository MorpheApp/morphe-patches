/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.validate
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.misc.playservice.is_9_35_or_greater
import app.morphe.patches.music.misc.playservice.is_9_43_or_greater
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal data class JamUiAbi(
    val clock: ClockAbi,
    val palette: PaletteAbi,
    val playback: PlaybackAbi,
    val currentItem: CurrentItemAbi,
    val nowPlaying: NowPlayingAbi,
    val artwork: ArtworkAbi,
    val queueRow: QueueRowAbi,
    val buttons: List<ButtonAbi>,
    val playbackIcon: PlaybackIconAbi,
    val autoplay: AutoplayUiAbi,
)

internal data class AutoplayUiAbi(
    val refresh: MethodReference,
    val limiter: FieldReference,
    val setLimit: MethodReference,
    val header: FieldReference,
    val clearHeader: MethodReference,
    val visibilityCheck: Int,
    val setLimitIndex: Int,
)

internal data class ClockAbi(
    val mediaState: MethodReference,
    val timeBarType: String,
    val timeBaseType: String,
    val setModel: MethodReference,
    val dragging: MethodReference,
    val modelType: String,
    val concreteModelType: String,
    val position: FieldReference,
    val duration: FieldReference,
    val trailingPosition: FieldReference,
    val overrideColors: List<FieldReference>,
    val active: FieldReference,
    val seek: MethodReference,
)

internal data class PaletteAbi(
    val type: String,
    val entry: MethodReference,
    /** Null with 9.43+, where the palette source no longer keeps an extractor. */
    val extractor: FieldReference?,
    val extract: MethodReference,
    val publisher: FieldReference,
    val publish: MethodReference,
    val localPublish: MethodReference,
)

internal data class PlaybackAbi(val command: ProtoAbi, val routers: List<PlaybackRouterAbi>)

internal data class PlaybackRouterAbi(val type: String, val dispatch: MethodReference)

internal data class CurrentItemAbi(val type: String, val accessor: MethodReference)

internal data class NowPlayingAbi(
    val presenter: NowPlayingPresenterAbi,
    val menuEntry: MethodReference,
    val queueBindings: List<QueueBindingAbi>,
)

internal data class NowPlayingPresenterAbi(val type: String, val entry: MethodReference)

internal data class QueueBindingAbi(
    val type: String,
    val entry: MethodReference,
    val itemLookup: MethodReference,
    val refresh: MethodReference,
)

internal data class ArtworkAbi(
    val type: String,
    val update: MethodReference,
    val image: FieldReference,
)

internal data class QueueRowAbi(
    val type: String,
    val item: FieldReference,
    val rootView: MethodReference,
    val bind: MethodReference,
    val click: MethodReference,
    val menuAccessor: MethodReference,
    val menuPresenter: FieldReference,
    val menuContext: FieldReference,
    val menuPayload: QueueItemMenuPayloadAbi,
    val menuDispatch: MethodReference,
)

internal data class ButtonAbi(val type: String, val click: MethodReference)

internal data class PlaybackIconAbi(
    val render: MethodReference,
    val view: FieldReference,
    val constructor: MethodReference,
    val playing: FieldReference,
    val paused: FieldReference,
)

/**
 * Resolves presentation hooks from queue and platform relationships, never host obfuscation names.
 */
internal fun resolveJamUiAbi(queue: JamQueueAbi): JamUiAbi {
    val clock = resolveClock()
    val palette = resolvePalette()
    val playback = resolvePlayback(queue.command)
    val currentItem = resolveCurrentItem()
    val artwork = resolveArtwork()
    val nowPlaying = resolveNowPlaying()
    val queueRow = resolveQueueRow()
    val buttons = resolveButtons()
    return JamUiAbi(
        clock,
        palette,
        playback,
        currentItem,
        nowPlaying,
        artwork,
        queueRow,
        buttons,
        resolvePlaybackIcon(),
        resolveAutoplayUi(queue),
    )
}

private fun resolveClock(): ClockAbi {
    val mediaState = MediaSessionStateFingerprint.originalMethod
    val timeBar = PlaybackTimeBarFingerprint.originalClassDef
    val timeBase = classDefBy(timeBar.superclass ?: error("Jam clock time bar has no base view"))
    val setModel = ClockModelSetterFingerprint.originalMethod
    val dragging = ClockDraggingFingerprint.originalMethod
    val model = classDefBy(setModel.parameterTypes.single().toString())
    val modelMatch = ClockMutableModelFingerprint.match()
    val concreteType = modelMatch.originalClassDef.type
    val setter = modelMatch.originalMethod

    // Each timestamp write stores one wide parameter of the (JJJJ)V setter.
    fun timestamp(parameterRegister: Int): FieldReference =
        modelMatch.instructionMatches.singleOrNull {
            it.instruction.registersUsed[0] == setter.p0Register + parameterRegister
        }?.fieldReference ?: error(
            "Missing or ambiguous Jam clock timestamp parameter p$parameterRegister"
        )

    val colorBinding = ClockOverrideColorsFingerprint.match()
    val overrideColors =
        listOf(2, 4).map { index ->
            val accessor =
                colorBinding.instructionMatches[index].methodReference
            clockModelFieldFingerprint(concreteType, accessor)
                .instructionMatches[0]
                .fieldReference
        }
    if (validate) {
        require(overrideColors.distinct().size == 2) {
            "Jam clock override colors must be distinct fields"
        }
    }
    val activeGetter = ClockLabelEnabledFingerprint.instructionMatches[0].methodReference
    val active =
        clockModelFieldFingerprint(concreteType, activeGetter)
            .instructionMatches[0]
            .fieldReference
    val seek = resolveSeek(timeBar)
    return ClockAbi(
        mediaState,
        timeBar.type,
        timeBase.type,
        setModel,
        dragging,
        model.type,
        concreteType,
        timestamp(1),
        timestamp(5),
        timestamp(7),
        overrideColors,
        active,
        seek,
    )
}

@Suppress("unused")
private fun resolveSeek(timeBar: ClassDef): MethodReference {
    val controls =
        TimeBarOwnerFingerprint
            .matchAll()
            .map { it.originalClassDef }
            .distinctBy { it.type }
    val controlInterfaces = controls.flatMap { implementedInterfaces(it.type) }.toSet()
    if (validate) {
        require(controlInterfaces.isNotEmpty()) {
            "Unable to resolve Jam playback-control listener interfaces"
        }
    }
    return seekForwarderFingerprint(controlInterfaces).originalMethod
}

private fun resolvePalette(): PaletteAbi {
    val match = PalettePublicationFingerprint.match()
    val source = match.originalClassDef
    val publish = match.instructionMatches[0].methodReference
    val local = match.instructionMatches[1].methodReference
    val extract = PaletteExtractorFingerprint.originalMethod
    val extractor =
        if (is_9_43_or_greater) {
            null
        } else {
            source.fields.singleOrNull { it.type == extract.definingClass }
                ?: error("Missing or ambiguous Jam palette extractor field")
        }
    val publisher =
        source.fields.singleOrNull { it.type == publish.definingClass }
            ?: error("Missing or ambiguous Jam palette publisher field")
    return PaletteAbi(
        source.type,
        match.originalMethod,
        extractor,
        extract,
        publisher,
        publish,
        local,
    )
}

private fun resolvePlayback(command: ProtoAbi): PlaybackAbi {
    // The fragment router and the peer router it resolves both dispatch the command.
    val routers =
        listOf(AccountRouterDispatchFingerprint, AccountPeerDispatchFingerprint).map {
            PlaybackRouterAbi(it.originalClassDef.type, it.originalMethod)
        }
    return PlaybackAbi(command, routers)
}

private fun resolveCurrentItem(): CurrentItemAbi {
    val source = CurrentPlaybackItemSourceFingerprint.match()
    val accessor = source.instructionMatches[0].methodReference
    if (validate) {
        require(source.originalClassDef.fields.any { it.type == accessor.definingClass }) {
            "Jam current-item source must be owned by the watch page"
        }
    }
    return CurrentItemAbi(accessor.definingClass, accessor)
}

private fun resolveNowPlaying(): NowPlayingAbi {
    val menuEntry = NowPlayingMenuEntryFingerprint.originalMethod
    val presenterMatch = NowPlayingRefreshFingerprint.match()
    val presenter =
        NowPlayingPresenterAbi(presenterMatch.originalClassDef.type, presenterMatch.originalMethod)
    val candidates = QueueBindingFingerprint.matchAll()
    val adapterType =
        candidates.map { it.originalClassDef.superclass }.distinct().singleOrNull()
            ?: error("Jam queue item binders do not share one adapter base class")
    // Only the now-playing queue binder refreshes its adapter when its item limit changes.
    val refreshes =
        queueBindingRefreshFingerprint(
                candidates.map { it.originalClassDef.type }.toSet(),
                adapterType,
            )
            .matchAll()
            .groupBy { it.originalClassDef.type }
    val bindings = candidates.mapNotNull { candidate ->
        val type = candidate.originalClassDef.type
        val refresh = refreshes[type] ?: return@mapNotNull null
        QueueBindingAbi(
            type,
            candidate.originalMethod,
            candidate.instructionMatches[0].methodReference,
            refresh.singleOrNull()?.instructionMatches?.get(0)?.methodReference
                ?: error("Ambiguous Jam queue binding refresh in $type"),
        )
    }
    if (validate) {
        require(bindings.isNotEmpty()) { "Unable to resolve Jam queue item binding presenters" }
    }
    return NowPlayingAbi(presenter, menuEntry, bindings)
}

private fun resolveArtwork(): ArtworkAbi {
    val match = NowPlayingArtworkFingerprint.match()
    val image = match.instructionMatches[0].fieldReference
    return ArtworkAbi(match.originalClassDef.type, match.originalMethod, image)
}

private fun resolveQueueRow(): QueueRowAbi {
    val menuDispatch = NowPlayingMenuEntryFingerprint.instructionMatches[4].methodReference
    val rowMatch = QueueRowBindingFingerprint.match()
    val row = rowMatch.originalClassDef
    val menuAccessor = QueueMenuAccessorFingerprint.originalMethod
    val presenter =
        row.fields.singleOrNull { it.type == menuDispatch.definingClass }
            ?: error("Missing or ambiguous Jam row menu presenter in ${row.type}")
    val context =
        row.fields.singleOrNull { it.type == menuDispatch.parameters()[3] }
            ?: error("Missing or ambiguous Jam row menu context in ${row.type}")
    return QueueRowAbi(
        row.type,
        rowMatch.instructionMatches[0].fieldReference,
        QueueRowRootFingerprint.originalMethod,
        rowMatch.originalMethod,
        QueueRowLongClickFingerprint.originalMethod,
        menuAccessor,
        presenter,
        context,
        // The metadata contract declares the menu accessor, so it is the menu payload.
        QueueItemMenuPayloadAbi(menuAccessor.definingClass),
        menuDispatch,
    )
}

private fun resolveButtons(): List<ButtonAbi> {
    // 9.35+ merges the click listeners, which then store their target as Object and cast it.
    val wrappers =
        if (is_9_35_or_greater) {
            listOf(PlaybackControlsCastClickFingerprint, PlayerMetadataCastClickFingerprint)
        } else {
            listOf(PlaybackControlsFieldClickFingerprint, PlayerMetadataFieldClickFingerprint)
        }
    return (PlaybackControlsClickFingerprint.matchAll() + wrappers.flatMap { it.matchAll() })
        .map { match -> ButtonAbi(match.originalClassDef.type, match.originalMethod) }
        .distinctBy { it.type }
}

private fun resolvePlaybackIcon(): PlaybackIconAbi {
    val render = PlaybackIconFingerprint.match()
    val constructor = PlaybackIconModelConstructorFingerprint.originalMethod
    if (validate) {
        val stateType = constructor.parameterTypes[0].toString()
        require(AccessFlags.ENUM.isSet(classDefBy(stateType).accessFlags)) {
            "Jam playback icon state must be an enum"
        }
    }
    val view =
        render.originalClassDef.fields.singleOrNull { it.type == "Landroid/widget/ImageView;" }
            ?: error("Missing or ambiguous Jam playback icon view")
    return PlaybackIconAbi(
        render.originalMethod,
        view,
        constructor,
        PlaybackIconPlayingStateFingerprint.instructionMatches[1].fieldReference,
        PlaybackIconPausedStateFingerprint.instructionMatches[1].fieldReference,
    )
}

private fun implementedInterfaces(type: String): Set<String> {
    val interfaces = mutableSetOf<String>()
    fun visit(candidate: String) {
        classDefByOrNull(candidate)?.interfaces?.forEach { parent ->
            if (interfaces.add(parent)) visit(parent)
        }
    }
    visit(type)
    return interfaces
}

private fun MethodReference.parameters(): List<String> = parameterTypes.map { it.toString() }

private fun resolveAutoplayUi(queue: JamQueueAbi): AutoplayUiAbi {
    if (validate) {
        val lanes = AutoplaySectionOwnerFingerprint.instructionMatches[0].methodReference
        require(lanes.returnType == queue.displays.autoplay.type) {
            "Unable to confirm Jam autoplay section lane adapter"
        }
    }
    val refresh = AutoplaySectionRefreshFingerprint.match()
    val visibilityCheck = refresh.instructionMatches[1].index
    val setLimitMatch = refresh.instructionMatches[2]
    val setLimit = setLimitMatch.methodReference
    val limiter = refresh.instructionMatches[3].fieldReference
    val clear = refresh.instructionMatches[4].methodReference
    val header = refresh.instructionMatches[5].fieldReference
    if (validate) {
        require(limiter.type == setLimit.definingClass) {
            "Unable to confirm Jam autoplay display limiter"
        }
    }
    return AutoplayUiAbi(
        refresh.originalMethod,
        limiter,
        setLimit,
        header,
        clear,
        visibilityCheck,
        setLimitMatch.index,
    )
}
