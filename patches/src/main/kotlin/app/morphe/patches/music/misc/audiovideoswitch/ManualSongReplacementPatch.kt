package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.downloads.MenuItemClickFingerprint
import app.morphe.patches.shared.misc.fix.proto.fixProtoLibraryPatch
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import app.morphe.patcher.patch.patch
import app.morphe.patches.music.misc.settings.PreferenceScreen
import app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.music.misc.proto.elementProtoParserHookPatch
import app.morphe.patches.shared.misc.proto.hookElement
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.music.interaction.playlisttracktap.playlistTrackTapPatch
import app.morphe.patches.music.interaction.jam.QueueItemImplementationFingerprint
import app.morphe.patches.music.interaction.jam.QueueItemConstructorFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.util.findFreeRegister

// Resolve the native renderer class from its registered protobuf extension.
private object PlaylistShelfExtension : Fingerprint(
    name = "<clinit>",
    filters = listOf(opcode(Opcode.CONST_CLASS), literal(161_429_595)),
)

private object PlaylistShelfBind : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(checkCast({ PlaylistShelfExtension.instructionMatches.first().instruction
        .getReference<TypeReference>()!!.type }), string("isDraggable"),
        string("sectionControllerPosition"), string("backgroundColor")),
)

private object WrappedPlaylistShelfBind : Fingerprint(
    returnType = "V", parameters = listOf("L", "Ljava/lang/Object;"),
    filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT, type = {
        PlaylistShelfExtension.instructionMatches.first().instruction.getReference<TypeReference>()!!.type
    }), string("isDraggable"), string("sectionControllerPosition"), string("backgroundColor")),
)

val manualSongReplacementPatch = patch(
    name = "Manual song replacement",
    description = "Replaces playlist tracks locally using YouTube or YouTube Music links.",
    default = false,
) {
    dependsOn(
        fixProtoLibraryPatch, enableAudioVideoSwitchPatch, playlistTrackTapPatch, elementProtoParserHookPatch,
    )
    compatibleWith(COMPATIBILITY_YOUTUBE_MUSIC)
    execute {
        hookPlaylistMenuContext(PlaylistShelfBind.instructionMatches.first().instruction.getReference<TypeReference>()!!.type)
        hookElement("Lapp/morphe/extension/music/patches/PlaylistDisplay;->element")
        PreferenceScreen.PLAYER.addPreferences(
            SwitchPreference("morphe_music_manual_replacement"),
            NonInteractivePreference("morphe_music_clear_replacements", titleKey = null, summaryKey = null,
                tag = "app.morphe.extension.music.patches.ClearPlaylistMappingsPreference", selectable = true),
        )
        // Keep native row identity available to the existing local-queue fallback.
        val implementations = QueueItemImplementationFingerprint.matchAll()
            .map { it.originalClassDef }.distinctBy { it.type }
        val constructor = QueueItemConstructorFingerprint.originalMethod
        // Both plain renderer items (J, renderer, Z) and counterpart wrappers
        // (J, wrapper, factory) retain their constructor payload. Reading only
        // the wrapper type silently excludes plain items from manual switching.
        val payloads = implementations.mapNotNull { impl ->
            val payloadTypes = impl.methods.filter {
                it.name == "<init>" && it.parameterTypes.size == 3 &&
                    it.parameterTypes[0].toString() == "J" &&
                    it.parameterTypes[1].toString().startsWith("L")
            }.map { it.parameterTypes[1].toString() }.distinct()
            val field = impl.fields.singleOrNull {
                it.type in payloadTypes && !AccessFlags.STATIC.isSet(it.accessFlags)
            }
            field?.let { impl.type to it }
        }
        require(payloads.any { (type, _) -> type == constructor.definingClass }) {
            "Missing or ambiguous native playlist payload on ${constructor.definingClass}"
        }
        payloads.forEach { (type, field) ->
            installQueueOrigin(type, field)
            mutableClassDefBy(type).addPatchInterface(
                "Lapp/morphe/extension/music/patches/PlaylistReplacement\$Row;",
                "patch_playlistPayload",
                "iget-object v0, p0, $field\nreturn-object v0",
            )
        }
        hookReplacementQueueDisplay(payloads.map { it.first })
        hookPlaylistShelfBatches(
            PlaylistShelfExtension.instructionMatches.first().instruction.getReference<TypeReference>()!!.type,
            WrappedPlaylistShelfBind.instructionMatches.first().fieldReference,
        )
        val replacement = "Lapp/morphe/extension/music/patches/PlaylistReplacement;"
        MenuItemClickFingerprint.let { fp ->
            val field = fp.instructionMatches.first().fieldReference
            val register = fp.method.findFreeRegister(0)
            fp.method.addInstructions(0, """
                iget-object v$register, p0, $field
                invoke-static { v$register }, $replacement->menuClick(Ljava/lang/Object;)V
            """)
        }
    }
}
