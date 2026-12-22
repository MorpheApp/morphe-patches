/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.songreplacement

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.misc.proto.NewElementProtoParserFingerprint
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

// region Playlist shelf

/**
 * Registers the playlist shelf row renderer (MusicPlaylistShelfItem) as a proto extension.
 */
internal object PlaylistShelfExtensionFingerprint : Fingerprint(
    name = "<clinit>",
    filters = listOf(
        opcode(Opcode.CONST_CLASS),
        literal(161_429_595)
    )
)

internal fun playlistShelfRowType() = PlaylistShelfExtensionFingerprint.instructionMatches.first()
    .instruction.getReference<TypeReference>()!!.type

/**
 * Binds a playlist shelf row.
 */
internal object PlaylistShelfBindFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        checkCast({ playlistShelfRowType() }),
        string("isDraggable"),
        string("sectionControllerPosition"),
        string("backgroundColor")
    )
)

/**
 * Binds the adapter item that wraps a playlist shelf row.
 */
internal object WrappedPlaylistShelfBindFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = { playlistShelfRowType() }),
        string("isDraggable"),
        string("sectionControllerPosition"),
        string("backgroundColor")
    )
)

/**
 * Converts a batch of loaded shelf rows to adapter items, for the first page and for continuations.
 */
internal object PlaylistShelfBatchFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    parameters = listOf("L", "Z"),
    filters = listOf(
        checkCast({ playlistShelfRowType() })
    )
)

internal object PlaylistShelfBatchCallFingerprint : Fingerprint(
    classFingerprint = PlaylistShelfBatchFingerprint,
    filters = listOf(
        methodCall(reference = { PlaylistShelfBatchFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterWithin(0))
    )
)

/**
 * Adds a continuation batch to the adapter.
 */
internal object PlaylistShelfContinuationFingerprint : Fingerprint(
    classFingerprint = PlaylistShelfBatchFingerprint,
    parameters = listOf("Ljava/lang/Object;", "L"),
    filters = listOf(
        methodCall(reference = { PlaylistShelfBatchFingerprint.originalMethod }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(name = "addAll", opcode = Opcode.INVOKE_VIRTUAL, location = MatchAfterWithin(1))
    )
)

// endregion

// region Playlist pages

private object BrowseModelFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    strings = listOf("BrowseModel", "navigationCommand", "response")
)

/**
 * Browse ID of the browse model.
 */
internal object BrowseModelBrowseIdFingerprint : Fingerprint(
    classFingerprint = BrowseModelFingerprint,
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    custom = { method, _ -> method.name != "toString" }
)

private object BrowseFragmentFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("com/google/android/apps/youtube/music/browse/BrowseFragment")
)

internal object BrowseFragmentOnCreateFingerprint : Fingerprint(
    classFingerprint = BrowseFragmentFingerprint,
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
    strings = listOf("model"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = { BrowseModelFingerprint.originalClassDef.type })
    )
)

internal object BrowseFragmentOnViewCreatedFingerprint : Fingerprint(
    classFingerprint = BrowseFragmentFingerprint,
    name = "onViewCreated"
)

internal object BrowseFragmentOnDestroyViewFingerprint : Fingerprint(
    classFingerprint = BrowseFragmentFingerprint,
    name = "onDestroyView"
)

private object PlaylistDetailFragmentFingerprint : Fingerprint(
    name = "<clinit>",
    strings = listOf("com/google/android/apps/youtube/music/playlist/PlaylistDetailPageFragment")
)

/**
 * Reads the playlist ID of the playlist page.
 */
internal object PlaylistDetailPlaylistIdFingerprint : Fingerprint(
    classFingerprint = PlaylistDetailFragmentFingerprint,
    name = "handleVideoRemovedFromPlaylistEvent",
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal object PlaylistDetailOnResumeFingerprint : Fingerprint(
    classFingerprint = PlaylistDetailFragmentFingerprint,
    name = "onResume"
)

internal object PlaylistDetailOnDestroyViewFingerprint : Fingerprint(
    classFingerprint = PlaylistDetailFragmentFingerprint,
    name = "onDestroyView"
)

// endregion

// region Element rows

/**
 * An element row, which keeps its proto and the bytes it shows.
 */
internal object PlaylistElementRowFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        opcode(Opcode.SGET_OBJECT),
        methodCall(definingClass = { NewElementProtoParserFingerprint.originalMethod.definingClass }, returnType = "[B"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "[B")
    ),
    custom = { method, classDef ->
        classDef.fields.any { it.type == method.parameterTypes.first() } &&
                classDef.methods.any { it.name == "equals" }
    }
)

internal object PlaylistElementRowDisposeFingerprint : Fingerprint(
    classFingerprint = PlaylistElementRowFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        methodCall(name = "dispose")
    )
)

private object PlaylistRecyclerAdapterFingerprint : Fingerprint(
    strings = listOf("Cannot change whether this adapter has stable IDs while the adapter has registered observers.")
)

/**
 * RecyclerView.Adapter.notifyDataSetChanged().
 */
internal object RecyclerAdapterNotifyFingerprint : Fingerprint(
    classFingerprint = PlaylistRecyclerAdapterFingerprint,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(returnType = "V", parameters = listOf(), location = MatchAfterWithin(0))
    ),
    custom = { method, _ -> method.name != "<init>" }
)

// endregion

/**
 * Opens the menu of a native playlist row (9.44+). Earlier versions open it with a command.
 */
internal object NativePlaylistMenuOpenFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Landroid/view/View;", "Ljava/lang/Object;", "L"),
    strings = listOf("com.google.android.libraries.youtube.innertube.endpoint.tag")
)
