/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3014
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.jam

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeImmediately
import app.morphe.patcher.InstructionLocation.MatchBeforeWithin
import app.morphe.patcher.Match
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference

private const val OBJECT = "Ljava/lang/Object;"
private const val STRING = "Ljava/lang/String;"
private const val LIST = "Ljava/util/List;"
private const val MAP = "Ljava/util/Map;"
private const val OPTIONAL = "Lj$/util/Optional;"
private const val VIEW = "Landroid/view/View;"
private const val EXECUTOR = "Ljava/util/concurrent/Executor;"
private const val LISTENABLE_FUTURE = "Lcom/google/common/util/concurrent/ListenableFuture;"
private val INVOKE_INTERFACE = listOf(Opcode.INVOKE_INTERFACE, Opcode.INVOKE_INTERFACE_RANGE)

// Native types that later fingerprints are declared relative to. Each is read from an earlier
// fingerprint when a dependent fingerprint is first matched.

private fun commandType() = QueueEnqueueFingerprint.originalMethod.parameterTypes.single().toString()

private fun laneType() = QueueLaneFingerprint.originalMethod.returnType

private fun displayType() = QueueDisplayFingerprint.originalClassDef.type

private fun queueStateField() = QueueCurrentIndexFingerprint.instructionMatches[0].fieldReference

private fun queueModeType() = QueueModeFingerprint.originalMethod.returnType

private fun callbackType() =
    QueueEnqueueFingerprint.instructionMatches[2].methodReference.definingClass

internal fun queueItemType() =
    QueueRemovalFingerprint.originalMethod.parameterTypes.single().toString()

internal fun queueMetadataType() =
    NowPlayingMetadataBindingFingerprint.instructionMatches[0].castType()

private fun currentItemAccessor() =
    CurrentPlaybackItemSourceFingerprint.instructionMatches[0].methodReference

private fun menuDispatch() = NowPlayingMenuEntryFingerprint.instructionMatches[4].methodReference

private fun clockModelType() =
    ClockModelSetterFingerprint.originalMethod.parameterTypes.single().toString()

private fun playbackIconStateType() =
    PlaybackIconModelConstructorFingerprint.originalMethod.parameterTypes[0].toString()

internal fun Match.InstructionMatch.castType() =
    (getInstruction<ReferenceInstruction>().reference as TypeReference).type

/**
 * The queue operation emits stable diagnostic strings from YouTube Music's queue manager.
 * It sends the command through the menu dispatcher field, then registers the queue callback.
 */
internal object QueueEnqueueFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    strings = listOf(
        "com/google/android/apps/youtube/music/player/queue/MusicPlaybackQueueOperationsManager",
        "enqueue",
        "enqueue item, QueueTarget: %s, position: %s"
    ),
    filters = listOf(
        methodCall(parameters = listOf("L", EXECUTOR), returnType = LISTENABLE_FUTURE),
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IGET_OBJECT,
            location = MatchBeforeWithin(4)
        ),
        methodCall(name = "<init>", location = MatchAfterWithin(8)),
    )
)

/** The queue callback logs its success with the received items. */
internal object QueueCallbackSuccessFingerprint : Fingerprint(
    definingClass = { callbackType() },
    returnType = "V",
    parameters = listOf(OBJECT),
    strings = listOf("MusicQueueCallback onSuccess, numItems: %d, insertIndex: %d"),
    filters = listOf(
        checkCast("L"),
        fieldAccess(type = LIST, opcode = Opcode.IGET_OBJECT),
    )
)

internal object QueueCallbackFailureFingerprint : Fingerprint(
    definingClass = { callbackType() },
    returnType = "V",
    parameters = listOf("Ljava/lang/Throwable;"),
    strings = listOf("MusicQueueCallback onFailure")
)

/** The operations manager constructors. */
internal object QueueManagerConstructorFingerprint : Fingerprint(
    classFingerprint = QueueEnqueueFingerprint,
    name = "<init>"
)

/** The playback queue store reports invalid queue replacements. */
internal object QueueStorageFingerprint : Fingerprint(
    strings = listOf("Trying to call replaceQueueContents with an empty queue.")
)

internal object QueueSnapshotFingerprint : Fingerprint(
    classFingerprint = QueueStorageFingerprint,
    parameters = listOf("I"),
    returnType = LIST
)

/** The observable lane is the only non-List object the store returns by lane index. */
internal object QueueLaneFingerprint : Fingerprint(
    classFingerprint = QueueStorageFingerprint,
    parameters = listOf("I"),
    returnType = "L",
    custom = { method, _ -> method.returnType != LIST }
)

/** The current index is read from the queue state held by the store. */
internal object QueueCurrentIndexFingerprint : Fingerprint(
    classFingerprint = QueueStorageFingerprint,
    parameters = emptyList(),
    returnType = "I",
    filters = listOf(
        fieldAccess(definingClass = "this", opcode = Opcode.IGET_OBJECT),
        methodCall(
            parameters = emptyList(),
            returnType = "I",
            opcodes = INVOKE_INTERFACE,
            location = MatchAfterImmediately()
        )
    )
)

/** The queue mode is read from the same queue state as the current index. */
internal object QueueModeFingerprint : Fingerprint(
    classFingerprint = QueueStorageFingerprint,
    parameters = emptyList(),
    returnType = "L",
    filters = listOf(
        fieldAccess(reference = { queueStateField() }, opcode = Opcode.IGET_OBJECT),
        methodCall(
            definingClass = { queueStateField().type },
            parameters = emptyList(),
            returnType = "L",
            location = MatchAfterImmediately()
        )
    )
)

internal object QueueLaneMoveFingerprint : Fingerprint(
    definingClass = { laneType() },
    returnType = "V",
    parameters = listOf("I", "I")
)

/** Enum initialization binds the stable LOCAL name to its native singleton. */
internal object LocalQueueModeFingerprint : Fingerprint(
    definingClass = { queueModeType() },
    name = "<clinit>",
    filters = listOf(
        string("LOCAL"),
        methodCall("Ljava/lang/Enum;-><init>(Ljava/lang/String;I)V"),
        fieldAccess(
            definingClass = { queueModeType() },
            type = { queueModeType() },
            opcode = Opcode.SPUT_OBJECT
        )
    )
)

/** The displayed queue list reports removals of unknown items. */
internal object QueueDisplayFingerprint : Fingerprint(
    strings = listOf("Index to be removed is missing. Position: %d")
)

/** The manager creates one displayed list per lane, 0 for the queue and 1 for autoplay. */
private fun queueDisplayLaneFilters(lane: Int) = listOf(
    literal(lane),
    methodCall(
        parameters = listOf("I"),
        returnType = { displayType() },
        location = MatchAfterWithin(2)
    ),
    opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    fieldAccess(
        definingClass = "this",
        type = { displayType() },
        opcode = Opcode.IPUT_OBJECT,
        location = MatchAfterImmediately()
    ),
)

internal object QueueDisplayLaneFingerprint : Fingerprint(
    classFingerprint = QueueEnqueueFingerprint,
    name = "<init>",
    filters = queueDisplayLaneFilters(0)
)

internal object AutoplayDisplayLaneFingerprint : Fingerprint(
    classFingerprint = QueueEnqueueFingerprint,
    name = "<init>",
    filters = queueDisplayLaneFilters(1)
)

/** Refresh reconciles a sub-list through indexed List insertion and removal. */
internal object DisplayedQueueRefreshFingerprint : Fingerprint(
    classFingerprint = QueueDisplayFingerprint,
    parameters = emptyList(),
    returnType = "V",
    filters = listOf(
        methodCall(name = "subList", parameters = listOf("I", "I"), returnType = LIST),
        methodCall("Ljava/util/List;->add(ILjava/lang/Object;)V"),
        methodCall("Ljava/util/List;->remove(I)Ljava/lang/Object;"),
    )
)

internal object DisplayedQueueCurrentFingerprint : Fingerprint(
    classFingerprint = QueueDisplayFingerprint,
    parameters = emptyList(),
    returnType = "I",
    filters = listOf(
        methodCall(reference = { QueueCurrentIndexFingerprint.originalMethod })
    )
)

/**
 * Committing a drag moves the lane, notifies the native queue of the new neighbor,
 * then clears the pending move.
 */
internal object DisplayedQueueMoveFingerprint : Fingerprint(
    classFingerprint = QueueDisplayFingerprint,
    parameters = listOf("I", "I"),
    returnType = "V",
    filters = listOf(
        methodCall(reference = { QueueLaneMoveFingerprint.originalMethod }),
        methodCall(parameters = listOf("L", "L"), returnType = "V"),
        fieldAccess(definingClass = "this", opcode = Opcode.IPUT_OBJECT),
    )
)

/** The displayed list implements listener registration with a listener set. */
private fun listenerSetCall(operation: String) = methodCall(
    definingClass = "Ljava/util/Set;",
    name = operation,
    parameters = listOf(OBJECT),
    returnType = "Z",
)

internal object DisplayedQueueAttachListenerFingerprint : Fingerprint(
    classFingerprint = QueueDisplayFingerprint,
    parameters = listOf("L"),
    returnType = "V",
    filters = listOf(listenerSetCall("add"))
)

internal object DisplayedQueueDetachListenerFingerprint : Fingerprint(
    classFingerprint = QueueDisplayFingerprint,
    parameters = listOf("L"),
    returnType = "V",
    filters = listOf(listenerSetCall("remove"))
)

/** The lane contract declares the listener operations the displayed list implements. */
internal object QueueLaneAttachListenerFingerprint : Fingerprint(
    definingClass = { laneType() },
    returnType = { "V" },
    parameters = {
        DisplayedQueueAttachListenerFingerprint.originalMethod.parameterTypes
    },
    custom = { method, _ ->
        method.name == DisplayedQueueAttachListenerFingerprint.originalMethod.name
    }
)

internal object QueueLaneDetachListenerFingerprint : Fingerprint(
    definingClass = { laneType() },
    returnType = { "V" },
    parameters = {
        DisplayedQueueDetachListenerFingerprint.originalMethod.parameterTypes
    },
    custom = { method, _ ->
        method.name == DisplayedQueueDetachListenerFingerprint.originalMethod.name
    }
)

/**
 * Removal checks the main displayed list, notifies the native queue through its mutation
 * provider, and then updates the autoplay displayed list.
 */
internal object QueueRemovalFingerprint : Fingerprint(
    classFingerprint = QueueEnqueueFingerprint,
    parameters = listOf("L"),
    returnType = "V",
    filters = listOf(
        fieldAccess(
            reference = { QueueDisplayLaneFingerprint.instructionMatches[3].fieldReference },
            opcode = Opcode.IGET_OBJECT
        ),
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(5)
        ),
        methodCall(
            parameters = emptyList(),
            returnType = OBJECT,
            location = MatchAfterImmediately()
        ),
        checkCast("L", location = MatchAfterWithin(2)),
        methodCall(
            parameters = listOf("L", "Z"),
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        fieldAccess(
            reference = { AutoplayDisplayLaneFingerprint.instructionMatches[3].fieldReference },
            opcode = Opcode.IGET_OBJECT
        ),
    )
)

/** The persistent ID is declared by the item contract that also exposes the queue command. */
internal object QueuePersistentIdFingerprint : Fingerprint(
    parameters = emptyList(),
    returnType = "J",
    custom = { _, owner ->
        AccessFlags.INTERFACE.isSet(owner.accessFlags) &&
                owner.methods.any { method ->
                    method.parameterTypes.isEmpty() && method.returnType == commandType()
                } &&
                owner.type in interfaceClosure(queueItemType())
    },
)

/** The video ID is declared by the item contract that has no other string accessor. */
internal object QueueVideoIdFingerprint : Fingerprint(
    parameters = emptyList(),
    returnType = STRING,
    custom = { _, owner ->
        AccessFlags.INTERFACE.isSet(owner.accessFlags) &&
                owner.methods.count { method ->
                    method.parameterTypes.isEmpty() && method.returnType == STRING
                } == 1 &&
                owner.type in interfaceClosure(queueItemType())
    },
)

/** Finds the current-item comparator from the resolved queue item identity contract. */
internal object QueueItemSelectionFingerprint : Fingerprint(
    returnType = "Z",
    parameters = { listOf(queueItemType(), "Z") },
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { queueItemType() },
            opcode = Opcode.IGET_OBJECT
        ),
        methodCall(
            reference = {
                QueuePersistentIdFingerprint.originalMethod.let {
                    ImmutableMethodReference(
                        queueItemType(),
                        it.name,
                        it.parameterTypes,
                        it.returnType,
                    )
                }
            }
        )
    )
)

/** Constructors of the queue items, which directly implement the item and metadata contracts. */
internal object QueueItemImplementationFingerprint : Fingerprint(
    name = "<init>",
    interfaces = { listOf(queueItemType(), queueMetadataType()) },
)

/** A native item combines its persistent ID, message, and manager-owned factory. */
internal object QueueItemConstructorFingerprint : Fingerprint(
    name = "<init>",
    interfaces = { listOf(queueItemType(), queueMetadataType()) },
    parameters = listOf("J", "L", "L"),
)

/** The watch page binds the title twice and then the artist of the current queue item. */
internal object NowPlayingMetadataBindingFingerprint : Fingerprint(
    classFingerprint = WatchPageStateFingerprint,
    parameters = listOf(OPTIONAL),
    returnType = "V",
    filters = listOf(
        checkCast("L"),
        methodCall(
            parameters = emptyList(),
            returnType = STRING,
            opcodes = INVOKE_INTERFACE,
            location = MatchAfterImmediately()
        ),
        checkCast("L"),
        methodCall(
            parameters = emptyList(),
            returnType = STRING,
            opcodes = INVOKE_INTERFACE,
            location = MatchAfterImmediately()
        ),
        checkCast("L"),
        methodCall(
            parameters = emptyList(),
            returnType = STRING,
            opcodes = INVOKE_INTERFACE,
            location = MatchAfterImmediately()
        ),
    )
)

/**
 * The player compares two queue items by their artwork: it checks the size of each thumbnail
 * list, then compares the URLs of the first thumbnails.
 */
internal object QueueArtworkFingerprint : Fingerprint(
    parameters = { listOf(queueMetadataType()) },
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = { queueMetadataType() },
            parameters = emptyList(),
            returnType = "L"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(12)),
        methodCall(
            name = "size",
            parameters = emptyList(),
            returnType = "I",
            location = MatchAfterImmediately()
        ),
        checkCast("L", location = MatchAfterWithin(16)),
        fieldAccess(
            type = STRING,
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterImmediately()
        ),
    )
)

/** Generic protobuf parser inherited by the already resolved native message type. */
internal fun protoParserFingerprint(messageHierarchy: Set<String>) = Fingerprint(
    name = "parseFrom",
    isStatic = true,
    parameters = listOf("L", "[B", "Lcom/google/protobuf/ExtensionRegistryLite;"),
    returnType = "L",
    custom = { method, owner ->
        owner.type in messageHierarchy &&
                method.returnType == owner.type &&
                method.parameterTypes[0].toString() == owner.type
    }
)

/** The platform MediaSession call is stable even when YouTube Music's state adapter is renamed. */
internal object MediaSessionStateFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/support/v4/media/session/PlaybackStateCompat;"),
    filters = listOf(
        methodCall(
            opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE),
            definingClass = "Landroid/media/session/MediaSession;",
            name = "setPlaybackState",
            parameters = listOf("Landroid/media/session/PlaybackState;"),
            returnType = "V"
        )
    )
)

/**
 * The now-playing presenter writes a bitmap into YouTube Music's stable artwork view. The field
 * access ties the call to the presenter itself rather than a reusable image helper.
 */
internal object NowPlayingArtworkFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Landroid/graphics/Bitmap;"),
    filters = listOf(
        fieldAccess(definingClass = "this", type = { ArtworkCropFingerprint.originalClassDef.type }, opcode = Opcode.IGET_OBJECT),
        methodCall(
            opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE),
            definingClass = { ArtworkCropFingerprint.originalClassDef.type },
            name = "setImageBitmap",
            parameters = listOf("Landroid/graphics/Bitmap;"),
            returnType = "V"
        )
    )
)

/** Identify the native full-player presenter by its stable view resources. */
internal object PlayerMetadataViewsFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "player_page"),
        resourceLiteral(ResourceType.ID, "mini_player_title"),
        resourceLiteral(ResourceType.ID, "mini_player_subtitle"),
    )
)

/** Rebind the presenter from the current-item source when a Jam snapshot changes. */
internal object NowPlayingRefreshFingerprint : Fingerprint(
    classFingerprint = PlayerMetadataViewsFingerprint,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(methodCall(reference = { currentItemAccessor() })),
)

/** Only the resolved player presenter is intercepted, never unrelated app labels. */
internal object NowPlayingTextWritesFingerprint : Fingerprint(
    classFingerprint = PlayerMetadataViewsFingerprint,
    filters = listOf(
        methodCall(
            name = "setText",
            parameters = listOf("Ljava/lang/CharSequence;"),
            returnType = "V",
            opcodes = listOf(Opcode.INVOKE_VIRTUAL, Opcode.INVOKE_VIRTUAL_RANGE),
        )
    )
)

/**
 * Account-scoped endpoint routing uses these stable diagnostics while resolving the fragment
 * delegate. The matched method's return type is the peer router implementation.
 */
internal object AccountScopedCommandRouterFingerprint : Fingerprint(
    returnType = "L",
    parameters = listOf("L"),
    strings = listOf(
        "com.google.android.apps.youtube.app.endpoint.routers.AccountScopeCommandRouterFragment",
        "Expected delegate to be AccountScopedCommandRouterImpl, but was ",
    )
)

/** The router checks whether the delegate handles the command, then forwards it. */
internal object AccountRouterDispatchFingerprint : Fingerprint(
    classFingerprint = AccountScopedCommandRouterFingerprint,
    parameters = { listOf(commandType(), MAP) },
    returnType = "V",
    filters = listOf(
        methodCall(parameters = { listOf("L", commandType()) }, returnType = "Z"),
        methodCall(
            parameters = { listOf(commandType(), MAP) },
            returnType = "V",
            opcodes = INVOKE_INTERFACE,
        )
    )
)

internal object AccountPeerDispatchFingerprint : Fingerprint(
    definingClass = { AccountScopedCommandRouterFingerprint.originalMethod.returnType },
    returnType = { "V" },
    parameters = { listOf(commandType(), MAP) },
    filters = listOf(
        methodCall(reference = { AccountRouterDispatchFingerprint.instructionMatches[1].methodReference })
    ),
)

/** The watch page restores the current item when its Android lifecycle starts. */
internal object CurrentPlaybackItemSourceFingerprint : Fingerprint(
    classFingerprint = WatchPageStateFingerprint,
    name = "onStart",
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(parameters = emptyList(), returnType = OPTIONAL),
        methodCall(
            definingClass = OPTIONAL,
            name = "isPresent",
            parameters = emptyList(),
            returnType = "Z",
        )
    )
)

/** Finds components that own the stable time-bar view. */
internal object TimeBarOwnerFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { PlaybackTimeBarFingerprint.originalClassDef.type },
            opcode = Opcode.IGET_OBJECT
        )
    )
)

/** The seek callback forwards a position and native seek context to a playback control. */
internal fun seekForwarderFingerprint(controlTypes: Set<String>) = Fingerprint(
    returnType = "V",
    parameters = listOf("J", "L"),
    filters = listOf(methodCall(parameters = listOf("J", "L"), returnType = "V")),
    custom = { _, owner ->
        // Merged classes keep the control relationship only in the constructor signature.
        owner.fields.any { it.type in controlTypes } ||
                owner.methods.any { method ->
                    method.name == "<init>" &&
                            method.parameterTypes.any { it.toString() in controlTypes }
                }
    }
)

/** Finds the player palette source's local apply method, which stores the palette entity. */
internal object PaletteEntityFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        string("YTM_PLAYER_COLOR_SAMPLE_PALETTE_ENTITY_KEY")
    )
)

/** Finds the palette source's publish-then-apply entry point. */
internal object PalettePublicationFingerprint : Fingerprint(
    classFingerprint = PaletteEntityFingerprint,
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall(parameters = listOf(OBJECT), returnType = "V"),
        methodCall(definingClass = "this", parameters = listOf("L"), returnType = "V"),
    )
)

/** The extractor produces the same type the palette source's local apply method consumes. */
internal object PaletteExtractorFingerprint : Fingerprint(
    parameters = listOf("Landroid/graphics/Bitmap;"),
    returnType = {
        PalettePublicationFingerprint.instructionMatches[1].methodReference.parameterTypes[0]
    },
)

/** Finds the end of the palette extractor constructor. */
internal object PaletteExtractorConstructorFingerprint : Fingerprint(
    classFingerprint = PaletteExtractorFingerprint,
    name = "<init>",
    filters = listOf(
        opcode(Opcode.RETURN_VOID)
    )
)

/** Finds the stable playback-control click callback. */
internal object PlaybackControlsClickFingerprint : Fingerprint(
    definingClass = { PlaybackControlViewsFingerprint.originalClassDef.type },
    name = "onClick",
    returnType = "V",
    parameters = listOf(VIEW)
)

/** Before 9.35, click listeners hold the playback controls in a field. */
internal object PlaybackControlsFieldClickFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf(VIEW),
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { PlaybackControlViewsFingerprint.originalClassDef.type },
            opcode = Opcode.IGET_OBJECT
        )
    )
)

/** Before 9.35, click listeners hold the player presenter in a field. */
internal object PlayerMetadataFieldClickFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf(VIEW),
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { PlayerMetadataViewsFingerprint.originalClassDef.type },
            opcode = Opcode.IGET_OBJECT
        )
    )
)

/** Merged click listeners store their target as Object and cast it in the click branch. */
internal object PlaybackControlsCastClickFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf(VIEW),
    filters = listOf(checkCast(type = { PlaybackControlViewsFingerprint.originalClassDef.type }))
)

internal object PlayerMetadataCastClickFingerprint : Fingerprint(
    name = "onClick",
    returnType = "V",
    parameters = listOf(VIEW),
    filters = listOf(checkCast(type = { PlayerMetadataViewsFingerprint.originalClassDef.type }))
)

/** Finds the watch-page current-item menu entry point and the menu presenter it opens. */
internal object NowPlayingMenuEntryFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        methodCall(name = "requireActivity", parameters = emptyList()),
        fieldAccess(
            definingClass = { WatchPageStateFingerprint.originalClassDef.type },
            type = { currentItemAccessor().definingClass },
            opcode = Opcode.IGET_OBJECT,
        ),
        methodCall(reference = { currentItemAccessor() }),
        methodCall("Lj$/util/Optional;->isPresent()Z"),
        methodCall(parameters = listOf("L", VIEW, "L", "L"), returnType = "V")
    )
)

/** Finds now-playing queue binders that retrieve a concrete native queue item. */
internal object QueueBindingFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "I"),
    filters = listOf(
        methodCall(
            parameters = listOf("I"),
            returnType = { QueueVideoIdFingerprint.originalClassDef.type }
        )
    )
)

/** A queue binder refreshes itself through its adapter base class when its limit changes. */
internal fun queueBindingRefreshFingerprint(binderTypes: Set<String>, adapterType: String) = Fingerprint(
    parameters = listOf("I"),
    returnType = "V",
    filters = listOf(
        methodCall(definingClass = adapterType, parameters = emptyList(), returnType = "V")
    ),
    custom = { _, owner -> owner.type in binderTypes }
)

/** The queue binder looks up an item by position. Each lookup is hooked. */
internal fun queueBindingLookupFingerprint(entry: MethodReference, lookup: MethodReference) = Fingerprint(
    definingClass = entry.definingClass,
    name = entry.name,
    parameters = entry.parameterTypes,
    returnType = entry.returnType,
    filters = listOf(methodCall(reference = lookup))
)

/** Finds the queue-row binder for the resolved queue item type. */
internal object QueueRowBindingFingerprint : Fingerprint(
    returnType = "V",
    parameters = { listOf("L", "L", queueItemType()) },
    filters = listOf(
        fieldAccess(
            definingClass = "this",
            type = { queueItemType() },
            opcode = Opcode.IPUT_OBJECT
        )
    )
)

internal object QueueRowRootFingerprint : Fingerprint(
    classFingerprint = QueueRowBindingFingerprint,
    parameters = emptyList(),
    returnType = VIEW,
)

internal object QueueRowLongClickFingerprint : Fingerprint(
    classFingerprint = QueueRowBindingFingerprint,
    parameters = listOf(VIEW),
    returnType = "Z",
)

/** The metadata contract exposes the menu the now-playing entry point opens. */
internal object QueueMenuAccessorFingerprint : Fingerprint(
    definingClass = { queueMetadataType() },
    returnType = { menuDispatch().parameterTypes[0] },
    parameters = { emptyList() },
)

/** The artwork view crops from bitmap pixels before displaying the bitmap. */
internal object ArtworkCropFingerprint : Fingerprint(
    name = "setImageBitmap",
    parameters = listOf("Landroid/graphics/Bitmap;"),
    returnType = "V",
    filters = listOf(
        methodCall("Landroid/graphics/Bitmap;->getHeight()I"),
        methodCall("Landroid/graphics/Bitmap;->getWidth()I"),
        methodCall("Landroid/graphics/Bitmap;->getPixels([IIIIIII)V"),
    )
)

/** Android state saving for the watch page's background playback attempt. */
internal object WatchPageStateFingerprint : Fingerprint(
    name = "onSaveInstanceState",
    parameters = listOf("Landroid/os/Bundle;"),
    returnType = "V",
    strings = listOf("background_failed", "background_start_time"),
)

/** The player time bar exposes a time-formatted accessibility description. */
internal object PlaybackTimeBarFingerprint : Fingerprint(
    name = "onInitializeAccessibilityNodeInfo",
    parameters = listOf("Landroid/view/accessibility/AccessibilityNodeInfo;"),
    returnType = "V",
    strings = listOf("([0-9]+:)?([0-5]?[0-9]):[0-5][0-9]"),
)

/** Native playback controls bind the transport buttons when their layout is inflated. */
internal object PlaybackControlViewsFingerprint : Fingerprint(
    name = "onFinishInflate",
    parameters = emptyList(),
    returnType = "V",
    filters = listOf(
        resourceLiteral(ResourceType.ID, "player_control_play_pause_replay_button"),
        resourceLiteral(ResourceType.ID, "player_control_previous_button"),
        resourceLiteral(ResourceType.ID, "player_control_next_button")
    )
)

/**
 * Reads the bottomSheetPeekHeight attribute, styleable index 3, right after styleable index 1.
 * Each measure pass adds it to the drag handle and tab strip heights to get the collapsed player
 * bottom sheet peek height. 9.49+ reads index 3 from a register set at the start of the method.
 */
internal object BottomSheetPeekHeightFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/music/watchpage/ui/WatchWhileLayout;",
    name = "<init>",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;"),
    filters = listOf(
        literal(1),
        methodCall(
            definingClass = "Landroid/content/res/TypedArray;",
            name = "getDimensionPixelSize",
            location = MatchAfterImmediately(),
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        methodCall(
            definingClass = "Landroid/content/res/TypedArray;",
            name = "getDimensionPixelSize",
            location = MatchAfterWithin(5),
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    )
)

/**
 * 9.50+ version of [BottomSheetPeekHeightFingerprint]. The attribute before bottomSheetPeekHeight
 * was removed, so it is now styleable index 2 and is no longer read right after another dimension.
 */
internal object BottomSheetPeekHeight950Fingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/music/watchpage/ui/WatchWhileLayout;",
    name = "<init>",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;"),
    filters = listOf(
        literal(2),
        methodCall(
            definingClass = "Landroid/content/res/TypedArray;",
            name = "getDimensionPixelSize",
            location = MatchAfterImmediately(),
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    )
)

/** The time bar's base view holds the model the setter replaces. */
internal object ClockModelSetterFingerprint : Fingerprint(
    definingClass = { PlaybackTimeBarFingerprint.originalClassDef.superclass!! },
    parameters = listOf("L"),
    returnType = "V",
    filters = listOf(
        fieldAccess(definingClass = "this", opcode = Opcode.IPUT_OBJECT)
    )
)

internal object ClockDraggingFingerprint : Fingerprint(
    classFingerprint = ClockModelSetterFingerprint,
    parameters = emptyList(),
    returnType = "Z"
)

/** The mutable model stores its four timestamps. */
internal object ClockMutableModelFingerprint : Fingerprint(
    interfaces = { listOf(clockModelType()) },
    parameters = listOf("J", "J", "J", "J"),
    returnType = "V",
    filters = listOf(
        fieldAccess(definingClass = "this", type = "J", opcode = Opcode.IPUT_WIDE),
        fieldAccess(
            definingClass = "this",
            type = "J",
            opcode = Opcode.IPUT_WIDE,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            definingClass = "this",
            type = "J",
            opcode = Opcode.IPUT_WIDE,
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            definingClass = "this",
            type = "J",
            opcode = Opcode.IPUT_WIDE,
            location = MatchAfterImmediately()
        ),
    )
)

/** Runtime progress/remaining colors applied when the time bar removes its shader. */
internal object ClockOverrideColorsFingerprint : Fingerprint(
    classFingerprint = PlaybackTimeBarFingerprint,
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        literal(0),
        methodCall(
            "Landroid/graphics/Paint;->setShader(Landroid/graphics/Shader;)Landroid/graphics/Shader;",
            location = MatchAfterImmediately(),
        ),
        methodCall(definingClass = { clockModelType() }, parameters = emptyList(), returnType = "I"),
        methodCall("Landroid/graphics/Paint;->setColor(I)V"),
        methodCall(definingClass = { clockModelType() }, parameters = emptyList(), returnType = "I"),
        methodCall("Landroid/graphics/Paint;->setColor(I)V")
    )
)

/** The drawn time label is gated by the model before the native dragging decision. */
internal object ClockLabelEnabledFingerprint : Fingerprint(
    classFingerprint = PlaybackTimeBarFingerprint,
    name = "draw",
    parameters = listOf("Landroid/graphics/Canvas;"),
    returnType = "V",
    filters = listOf(
        methodCall(definingClass = { clockModelType() }, parameters = emptyList(), returnType = "Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(
            reference = { ClockDraggingFingerprint.originalMethod },
            location = MatchAfterImmediately()
        ),
    )
)

/** Implement the previously resolved model capability with its native field. */
internal fun clockModelFieldFingerprint(modelType: String, accessor: MethodReference) = Fingerprint(
    definingClass = modelType,
    name = accessor.name,
    parameters = emptyList(),
    returnType = accessor.returnType,
    filters = listOf(
        fieldAccess(definingClass = modelType, type = accessor.returnType)
    )
)

/** Native queue section owns both lane adapters and the user's local autoplay setting. */
internal object AutoplaySectionOwnerFingerprint : Fingerprint(
    name = "<init>",
    strings = listOf("autoplay_enabled"),
    filters = listOf(
        methodCall(
            definingClass = { QueueEnqueueFingerprint.originalClassDef.type },
            parameters = listOf("I"),
            returnType = "L",
        )
    )
)

/** Projects the autoplay lane through a count-limited adapter and maintains its header. */
internal object AutoplaySectionRefreshFingerprint : Fingerprint(
    classFingerprint = AutoplaySectionOwnerFingerprint,
    parameters = emptyList(),
    returnType = "V",
    filters = listOf(
        methodCall(name = "isEmpty", parameters = emptyList(), returnType = "Z"),
        // First visibility check, after the constants the rest of the method reads.
        opcode(Opcode.IF_NEZ, location = MatchAfterWithin(5)),
        methodCall(parameters = listOf("I"), returnType = "V"),
        // The count limiter the call above is made on.
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IGET_OBJECT,
            location = MatchBeforeWithin(8)
        ),
        methodCall(name = "clear", parameters = emptyList(), returnType = "V"),
        // The header the call above clears.
        fieldAccess(
            definingClass = "this",
            opcode = Opcode.IGET_OBJECT,
            location = MatchBeforeImmediately()
        ),
    )
)

/** The native icon renderer owns play/pause accessibility text and drawable transitions. */
internal object PlaybackIconFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        resourceLiteral(ResourceType.STRING, "accessibility_play"),
        resourceLiteral(ResourceType.STRING, "accessibility_pause"),
        resourceLiteral(ResourceType.STRING, "accessibility_replay"),
    ),
)

internal object PlaybackIconModelConstructorFingerprint : Fingerprint(
    definingClass = { PlaybackIconFingerprint.originalMethod.parameterTypes.single().toString() },
    name = "<init>",
    parameters = listOf("L", "Z"),
    strings = listOf(
        "controls can be in the buffering state only if in PLAYING or PAUSED video state"
    )
)

/** Enum names survive obfuscation; the following store identifies the native state singleton. */
private fun playbackIconStateFilters(stateName: String) = listOf(
    string(stateName),
    fieldAccess(
        definingClass = { playbackIconStateType() },
        type = { playbackIconStateType() },
        opcode = Opcode.SPUT_OBJECT,
    )
)

internal object PlaybackIconPlayingStateFingerprint : Fingerprint(
    definingClass = { playbackIconStateType() },
    name = "<clinit>",
    filters = playbackIconStateFilters("PLAYING")
)

internal object PlaybackIconPausedStateFingerprint : Fingerprint(
    definingClass = { playbackIconStateType() },
    name = "<clinit>",
    filters = playbackIconStateFilters("PAUSED")
)
