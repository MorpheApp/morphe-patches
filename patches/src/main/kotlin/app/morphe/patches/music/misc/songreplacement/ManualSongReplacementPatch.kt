/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6279
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.songreplacement

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patches.music.interaction.downloads.MenuItemClickFingerprint
import app.morphe.patches.music.interaction.jam.QueueItemConstructorFingerprint
import app.morphe.patches.music.interaction.jam.QueueItemImplementationFingerprint
import app.morphe.patches.music.interaction.jam.QueueRowBindingFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.CommandBuilderGetExtensionFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.CommandResolverFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.WatchEndpointCommandBuilderFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.playlistTrackTapPatch
import app.morphe.patches.music.misc.audiovideoswitch.enableAudioVideoSwitchPatch
import app.morphe.patches.music.misc.playservice.is_9_44_or_greater
import app.morphe.patches.music.misc.playservice.versionCheckPatch
import app.morphe.patches.music.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import app.morphe.patches.shared.misc.proto.NewElementProtoParserFingerprint
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference

private const val EXTENSION = "Lapp/morphe/extension/music/patches"
private const val PATCH_CLASS = "$EXTENSION/ManualSongReplacementPatch;"
private const val QUEUE_ROW = "$EXTENSION/ManualSongReplacementPatch\$Row;"
private const val MENU_CONTEXT = "$EXTENSION/PlaylistMenuContext;"
private const val MENU_PAGE = "$EXTENSION/PlaylistMenuContext\$Page;"
private const val MENU_ROW = "$EXTENSION/PlaylistMenuContext\$Row;"
private const val MENU_LIST = "$EXTENSION/PlaylistMenuContext\$ListHost;"
private const val SHELF = "$EXTENSION/PlaylistShelfBinding;"
private const val SHELF_ITEM = "$EXTENSION/PlaylistShelfBinding\$Item;"
private const val SHELF_WRAPPER = "$EXTENSION/PlaylistShelfBinding\$Wrapper;"
private const val SHELF_OWNER = "$EXTENSION/PlaylistShelfBinding\$Owner;"
private const val QUEUE_ORIGIN = "$EXTENSION/QueueOrigin;"
private const val QUEUE_PAYLOAD = "$EXTENSION/QueueOrigin\$Payload;"
private const val QUEUE_DISPLAY = "$EXTENSION/ReplacementQueueDisplay;"
private const val QUEUE_DISPLAY_ITEM = "$EXTENSION/ReplacementQueueDisplay\$Item;"

/**
 * Smali that parses the proto bytes of register [bytes] as [type] into v0. Uses v0 and v1.
 */
private fun parseProto(type: String, bytes: String = "p1") = """
    sget-object v0, ${protoDefaultInstance(type)}
    invoke-static {}, $GET_GENERATED_REGISTRY
    move-result-object v1
    invoke-static { v0, $bytes, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
    move-result-object v0
"""

/**
 * Adds a field to the class, with a getter and setter of the interface.
 */
private fun MutableClass.addStateField(iface: String, name: String) {
    val field = ImmutableField(type, name, "Ljava/lang/Object;", AccessFlags.PRIVATE.value, null, null, null)
        .toMutable()
    instanceFields.add(field)
    addPatchInterface(iface, name, "iget-object v0, p0, $field\nreturn-object v0", emptyList())
    addPatchInterface(iface, name, "iput-object p1, p0, $field\nreturn-void", listOf("Ljava/lang/Object;"))
}

/**
 * Adds a private static helper that returns a parsed replacement of its first parameter,
 * or the first parameter if the extension returns no bytes.
 */
private fun MutableClass.addReplaceProtoMethod(
    name: String,
    type: String,
    parameters: List<String>,
    extensionCall: String,
) = addMethod(
    name = name,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
    parameters = parameters,
    returnType = type,
    smali = """
        $extensionCall
        move-result-object v2
        if-eqz v2, :original
        ${parseProto(type, "v2")}
        check-cast v0, $type
        return-object v0
        :original
        return-object p0
    """
)

@Suppress("unused")
val manualSongReplacementPatch = patch(
    name = "Manual song replacement",
    description = "Adds an option to replace songs of playlists with another song or video, " +
            "using a YouTube or YouTube Music link.",
    default = false,
) {
    dependsOn(
        fixProtoLibraryPatch,
        elementProtoParserHookPatch,
        enableAudioVideoSwitchPatch,
        playlistTrackTapPatch,
        versionCheckPatch,
    )

    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)

    execute {
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_manual_replacement", summary = true),
            NonInteractivePreference(
                "morphe_music_clear_replacements",
                titleKey = null,
                summaryKey = null,
                tag = "app.morphe.extension.music.patches.ClearSongReplacementsPreference",
                selectable = true
            ),
        )

        hookElement("$EXTENSION/PlaylistDisplay;->element")
        hookPlaylistPages()
        hookPlaylistMenus()
        hookPlaylistShelf()
        hookQueue()

        // The replace item has no command, so the app only closes the menu when it is clicked.
        MenuItemClickFingerprint.let {
            val menuItemField = it.instructionMatches.first().fieldReference
            it.method.addInstructions(
                0,
                """
                    iget-object t0, p0, $menuItemField
                    invoke-static { t0 }, $PATCH_CLASS->menuClick(Ljava/lang/Object;)V
                """
            )
        }
    }
}

/**
 * Lets the extension find the playlist page of a row, on both the playlist page and the browse page.
 */
private fun hookPlaylistPages() {
    fun MutableClass.addPage(browseIdSmali: String) {
        addPatchInterface(
            MENU_PAGE, "patch_playlistPageRoot", """
                invoke-virtual { p0 }, $superclass->getView()Landroid/view/View;
                move-result-object v0
                return-object v0
            """
        )
        addPatchInterface(MENU_PAGE, "patch_playlistBrowseId", browseIdSmali)
    }

    val attach = "invoke-static/range { p0 .. p0 }, $MENU_CONTEXT->attachPage($MENU_PAGE)V"
    val detach = "invoke-static/range { p0 .. p0 }, $MENU_CONTEXT->detachPage($MENU_PAGE)V"

    PlaylistDetailPlaylistIdFingerprint.let {
        val playlistId = it.instructionMatches.first().fieldReference
        it.classDef.addPage(
            """
                iget-object v0, p0, $playlistId
                invoke-static { v0 }, $MENU_CONTEXT->detailBrowseId(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v0
                return-object v0
            """
        )
    }
    PlaylistDetailOnResumeFingerprint.method.addInstructions(0, attach)
    PlaylistDetailOnDestroyViewFingerprint.method.addInstructions(0, detach)

    BrowseFragmentOnCreateFingerprint.let {
        val model = it.instructionMatches.single().fieldReference
        it.classDef.addPage(
            """
                iget-object v0, p0, $model
                if-eqz v0, :none
                invoke-virtual { v0 }, ${BrowseModelBrowseIdFingerprint.method}
                move-result-object v0
                return-object v0
                :none
                const/4 v0, 0x0
                return-object v0
            """
        )
    }
    BrowseFragmentOnViewCreatedFingerprint.method.addInstructions(0, attach)
    BrowseFragmentOnDestroyViewFingerprint.method.addInstructions(0, detach)

    // Element rows: the proto from the server, and the bytes the row shows.
    PlaylistElementRowFingerprint.let {
        val rowClass = it.classDef
        val rowProto = rowClass.fields.single { field -> field.type == it.method.parameterTypes.first() }
        val bytes = it.instructionMatches.last().fieldReference
        val extension = it.instructionMatches.first().fieldReference
        val getExtension = CommandBuilderGetExtensionFingerprint.originalMethod
        val rawParser = NewElementProtoParserFingerprint.classDef.methods.single { method ->
            method.name == "patch_parseNewElement"
        }
        val messageClass = parseByteArrayWithRegistryMethodRef.get()!!.definingClass
        val builderType = WatchEndpointCommandBuilderFingerprint.instructionMatches[1].methodReference.returnType

        // The shown bytes change when a replacement is saved.
        rowClass.fields.single { field -> field.name == bytes.name }.let { field ->
            field.accessFlags = field.accessFlags and AccessFlags.FINAL.value.inv()
        }

        rowClass.addPatchInterface(
            MENU_ROW, "patch_playlistOriginalBytes", """
                iget-object v0, p0, $rowProto
                invoke-virtual { v0 }, $messageClass->toBuilder()$builderType
                move-result-object v0
                check-cast v0, ${getExtension.definingClass}
                sget-object v1, $extension
                invoke-virtual { v0, v1 }, $getExtension
                move-result-object v0
                check-cast v0, ${rawParser.parameterTypes.single()}
                invoke-static { v0 }, $rawParser
                move-result-object v0
                return-object v0
            """
        )
        rowClass.addPatchInterface(MENU_ROW, "patch_playlistRenderedBytes", "iget-object v0, p0, $bytes\nreturn-object v0")

        val dispose = PlaylistElementRowDisposeFingerprint.method
        val disposeOpcode = if (AccessFlags.PRIVATE.isSet(dispose.accessFlags)) "invoke-direct" else "invoke-virtual"
        rowClass.addPatchInterface(
            MENU_ROW, "patch_setPlaylistBytes", """
                $disposeOpcode { p0 }, $dispose
                iput-object p1, p0, $bytes
                return-void
            """
        )
    }

    RecyclerAdapterNotifyFingerprint.let {
        val recyclerView = mutableClassDefBy("Landroid/support/v7/widget/RecyclerView;")
        val adapter = recyclerView.fields.single { field -> field.type == it.classDef.type }
        recyclerView.addPatchInterface(
            MENU_LIST, "patch_refreshPlaylistRows", """
                iget-object v0, p0, $adapter
                if-eqz v0, :done
                invoke-virtual { v0 }, ${it.method}
                :done
                return-void
            """
        )
    }
}

/**
 * Adds the replace item to the menus of playlist rows.
 */
private fun hookPlaylistMenus() {
    // Element rows, and native rows before 9.44, open their menu with a command.
    CommandResolverFingerprint.let {
        val commandType = it.method.parameterTypes.first().toString()
        val helper = it.classDef.addReplaceProtoMethod(
            "patch_playlistRowCommand",
            commandType,
            listOf(commandType, "Ljava/util/Map;"),
            "invoke-static { p0, p1 }, $MENU_CONTEXT->prepare(Lcom/google/protobuf/MessageLite;Ljava/util/Map;)[B"
        )
        it.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p2 }, $helper
                move-result-object p1
            """
        )
    }

    if (!is_9_44_or_greater) return

    NativePlaylistMenuOpenFingerprint.let {
        val menuType = it.method.parameterTypes.first().toString()
        val helper = it.classDef.addReplaceProtoMethod(
            "patch_nativePlaylistMenu",
            menuType,
            listOf(menuType, "Landroid/view/View;", "Ljava/lang/Object;"),
            """
                instance-of v2, p2, ${playlistShelfRowType()}
                if-eqz v2, :original
                invoke-static { p0, p1, p2 }, $MENU_CONTEXT->nativeShelfMenu(Ljava/lang/Object;Landroid/view/View;Ljava/lang/Object;)[B
            """
        )
        it.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p3 }, $helper
                move-result-object p1
            """
        )
    }
}

/**
 * Shows replaced tracks in the playlist shelf.
 */
private fun hookPlaylistShelf() {
    val rowType = playlistShelfRowType()
    // Resolve the bind fingerprints, so the row type is a shelf row.
    PlaylistShelfBindFingerprint.method

    PlaylistShelfBatchFingerprint.let {
        val owner = it.classDef
        val shelfType = it.originalMethod.parameterTypes.first().toString()
        val shelf = owner.fields.single { field -> field.type == shelfType }
        val playlistId = mutableClassDefBy(shelfType).fields.single { field -> field.type == "Ljava/lang/String;" }
        val sources = owner.fields.single { field -> field.type == "Ljava/util/List;" }
        val adapterField = PlaylistShelfContinuationFingerprint.instructionMatches[1].fieldReference
        val adapterUpdate = Fingerprint(
            definingClass = adapterField.type,
            returnType = "V",
            parameters = listOf("I", "Ljava/lang/Object;"),
            filters = listOf(methodCall(definingClass = "Ljava/util/List;", name = "set"))
        ).method

        owner.addPatchInterface(
            SHELF_OWNER, "patch_shelfPlaylist", """
                iget-object v0, p0, $shelf
                iget-object v0, v0, $playlistId
                return-object v0
            """
        )
        owner.addPatchInterface(SHELF_OWNER, "patch_shelfSources", "iget-object v0, p0, $sources\nreturn-object v0")
        owner.addPatchInterface(SHELF_OWNER, "patch_shelfItems", "iget-object v0, p0, $adapterField\nreturn-object v0")
        owner.addPatchInterface(
            SHELF_OWNER, "patch_updateShelf", """
                iget-object v0, p0, $adapterField
                invoke-virtual { v0, p1, p2 }, $adapterUpdate
                return-void
            """
        )

        val batch = owner.addMethod(
            name = "patch_prepareShelfBatch",
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            parameters = listOf(owner.type, "Ljava/util/List;"),
            returnType = "Ljava/util/List;",
            smali = """
                iget-object v0, p0, $shelf
                iget-object v0, v0, $playlistId
                invoke-static { p1, v0 }, $SHELF->batch(Ljava/util/List;Ljava/lang/String;)Ljava/util/List;
                move-result-object v0
                return-object v0
            """
        )

        val callers = PlaylistShelfBatchCallFingerprint.matchAll()
        check(callers.size == 2) { "Expected the first page and the continuation batch calls" }
        callers.forEach { match ->
            val moveResult = match.instructionMatches.last()
            val register = (moveResult.instruction as OneRegisterInstruction).registerA
            match.method.addInstructions(
                moveResult.index + 1,
                """
                    invoke-static { p0, v$register }, $batch
                    move-result-object v$register
                """
            )
        }

        // The constructor reuses p0 as a local on some exits (in 9.50.51 the "LM"
        // branch stores its disposable in p0 before returning), and branches can
        // jump straight to a return. Preserve the receiver with cloned parameters
        // and hook the return label, so every exit registers the shelf itself.
        owner.methods.filter { method -> method.name == "<init>" }.forEach { constructor ->
            constructor.cloneParameters().apply {
                findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
                    addInstructionsAtControlFlowLabel(
                        index,
                        "invoke-static { p0 }, $SHELF->register($SHELF_OWNER)V"
                    )
                }
            }
        }
    }

    mutableClassDefBy(rowType).apply {
        addStateField(SHELF_ITEM, "patch_shelfState")
        addPatchInterface(SHELF_ITEM, "patch_parseShelf", parseProto(rowType) + "return-object v0")
    }

    val wrappedRow = WrappedPlaylistShelfBindFingerprint.instructionMatches.first().fieldReference
    mutableClassDefBy(wrappedRow.definingClass).apply {
        val constructor = methods.single { method ->
            method.name == "<init>" && method.parameterTypes.size == 2 && method.parameterTypes.first() == rowType
        }
        addPatchInterface(SHELF_WRAPPER, "patch_shelfRow", "iget-object v0, p0, $wrappedRow\nreturn-object v0")
        addPatchInterface(
            SHELF_WRAPPER, "patch_wrapShelf", """
                check-cast p1, $rowType
                new-instance v0, $type
                const/4 v1, 0x0
                invoke-direct { v0, p1, v1 }, $constructor
                return-object v0
            """
        )
    }
}

/**
 * Plays and shows replacements in the queue.
 */
private fun hookQueue() {
    val bind = QueueRowBindingFingerprint.originalMethod
    val renderer = bind.parameterTypes[1].toString()
    val constructorClass = QueueItemConstructorFingerprint.originalMethod.definingClass

    // Plain items (id, renderer, flag) and items with an audio/video counterpart
    // (id, wrapper, factory) both keep their payload from the constructor.
    val items = QueueItemImplementationFingerprint.matchAll().map { it.originalClassDef }.distinctBy { it.type }
    val payloads = items.mapNotNull { item ->
        val payloadTypes = item.methods.filter { method ->
            method.name == "<init>" && method.parameterTypes.size == 3 &&
                    method.parameterTypes[0] == "J" && method.parameterTypes[1].startsWith("L")
        }.map { method -> method.parameterTypes[1].toString() }.toSet()
        item.fields.singleOrNull { field ->
            field.type in payloadTypes && !AccessFlags.STATIC.isSet(field.accessFlags)
        }?.let { field -> item.type to field }
    }
    check(payloads.any { (type, _) -> type == constructorClass }) { "Missing queue item payload of $constructorClass" }

    payloads.forEach { (type, field) ->
        hookQueuePayload(type, field)
        hookQueueDisplay(type, bind, renderer)
    }

    QueueRowBindingFingerprint.method.addInstructions(
        0,
        """
            invoke-static { p3, p2 }, $QUEUE_DISPLAY->display(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object p2
            check-cast p2, $renderer
        """
    )
}

/**
 * Replaces the payload of a queue item before the item uses it, without changing the item itself.
 */
private fun hookQueuePayload(type: String, field: FieldReference) {
    val item = mutableClassDefBy(type)
    val payload = mutableClassDefBy(field.type)
    if (QUEUE_PAYLOAD !in payload.interfaces) {
        payload.addStateField(QUEUE_PAYLOAD, "patch_queueOriginState")
        payload.addPatchInterface(QUEUE_PAYLOAD, "patch_parseQueuePayload", parseProto(payload.type) + "return-object v0")
    }

    val update = Fingerprint(
        definingClass = type,
        returnType = "V",
        parameters = listOf(payload.type),
        filters = listOf(fieldAccess(opcode = Opcode.IPUT_OBJECT, reference = field))
    ).method

    val prepare = item.addMethod(
        name = "patch_prepareQueuePayload",
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        parameters = listOf(payload.type),
        returnType = payload.type,
        smali = """
            invoke-static { p0 }, $QUEUE_ORIGIN->prepare(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v0
            check-cast v0, ${payload.type}
            return-object v0
        """
    )
    item.methods.filter { method ->
        method.name == "<init>" && method.parameterTypes.size == 3 &&
                method.parameterTypes[0] == "J" && method.parameterTypes[1] == payload.type
    }.forEach { constructor ->
        constructor.addInstructions(
            0,
            """
                invoke-static/range { p3 .. p3 }, $prepare
                move-result-object p3
            """
        )
    }
    update.addInstructions(
        0,
        """
            invoke-static { p1 }, $prepare
            move-result-object p1
        """
    )

    item.addPatchInterface(QUEUE_ROW, "patch_playlistPayload", "iget-object v0, p0, $field\nreturn-object v0")
    item.addPatchInterface(
        QUEUE_ROW, "patch_setPlaylistPayload", parseProto(payload.type) + """
            check-cast v0, ${payload.type}
            invoke-virtual { p0, v0 }, $update
            const/4 v0, 0x1
            return v0
        """
    )
}

/**
 * Shows queue items of replaced tracks as their replacement.
 */
private fun hookQueueDisplay(type: String, bind: Method, renderer: String) {
    val item = mutableClassDefBy(type)
    // Items with an audio/video counterpart have more renderers. Use the one the queue row shows.
    val shown = item.fields.singleOrNull { field -> field.type == renderer }?.let { field ->
        ImmutableFieldReference(type, field.name, field.type)
    } ?: Fingerprint(
        returnType = "V",
        parameters = listOf("L", type),
        filters = listOf(
            fieldAccess(definingClass = type, type = renderer, opcode = Opcode.IGET_OBJECT),
            // By signature, as Jam can move the binding to a method with another name.
            methodCall(
                definingClass = bind.definingClass,
                parameters = bind.parameterTypes.map { it.toString() },
                returnType = "V",
                location = MatchAfterWithin(3)
            )
        )
    ).instructionMatches.first().fieldReference

    item.addStateField(QUEUE_DISPLAY_ITEM, "patch_queueDisplayState")
    item.addPatchInterface(QUEUE_DISPLAY_ITEM, "patch_queueRenderer", "iget-object v0, p0, $shown\nreturn-object v0")
    item.addPatchInterface(QUEUE_DISPLAY_ITEM, "patch_parseQueueRenderer", parseProto(renderer) + "return-object v0")

    // Prepare the shown renderer as soon as the item has it, so binding a row does no proto work.
    val writers = Fingerprint(
        definingClass = type,
        filters = listOf(fieldAccess(opcode = Opcode.IPUT_OBJECT, reference = shown))
    ).matchAll()
    check(writers.isNotEmpty()) { "Missing queue item renderer of $type" }
    writers.forEach { match ->
        match.method.findInstructionIndicesReversedOrThrow(Opcode.RETURN_VOID).forEach { index ->
            match.method.addInstructions(
                index,
                "invoke-static/range { p0 .. p0 }, $QUEUE_DISPLAY->prepare($QUEUE_DISPLAY_ITEM)V"
            )
        }
    }
}
