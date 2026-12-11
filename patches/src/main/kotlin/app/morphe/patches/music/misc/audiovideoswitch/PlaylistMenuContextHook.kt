package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patches.music.misc.playservice.is_9_44_or_greater
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.playlisttracktap.CommandBuilderGetExtensionFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.CommandResolverFingerprint
import app.morphe.patches.music.interaction.playlisttracktap.WatchEndpointCommandBuilderFingerprint
import app.morphe.patches.shared.misc.proto.NewElementProtoParserFingerprint
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val CONTEXT = "Lapp/morphe/extension/music/patches/PlaylistMenuContext;"
private const val PAGE = "Lapp/morphe/extension/music/patches/PlaylistMenuContext\$Page;"
private const val ROW = "Lapp/morphe/extension/music/patches/PlaylistMenuContext\$Row;"

private object BrowseModelIdentity : Fingerprint(
    name = "toString", returnType = "Ljava/lang/String;", parameters = listOf(),
    strings = listOf("BrowseModel", "navigationCommand", "response")
)
private object BrowseFragment : Fingerprint(
    name = "<clinit>", strings = listOf("com/google/android/apps/youtube/music/browse/BrowseFragment")
)
private object PlaylistBrowsePage : Fingerprint(
    classFingerprint = BrowseFragment,
    name = "onCreate", parameters = listOf("Landroid/os/Bundle;"), returnType = "V",
    strings = listOf("model"),
    filters = listOf(fieldAccess(opcode = Opcode.IPUT_OBJECT, type = { BrowseModelIdentity.originalClassDef.type }))
)
private object PlaylistElementRow : Fingerprint(
    name = "<init>", parameters = listOf("L"), returnType = "V",
    filters = listOf(
        methodCall(definingClass = { NewElementProtoParserFingerprint.originalMethod.definingClass }, returnType = "[B"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "[B")
    ),
    custom = { method, clazz -> clazz.fields.any { it.type == method.parameterTypes.single().toString() }
            && clazz.methods.any { it.name == "equals" } }
)

private object PlaylistRecyclerAdapter : Fingerprint(
    strings = listOf("Cannot change whether this adapter has stable IDs while the adapter has registered observers.")
)

// Native row overflow calls this directly, without an Innertube menu command.
private object NativePlaylistMenuOpen : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Landroid/view/View;", "Ljava/lang/Object;", "L"),
    strings = listOf("com.google.android.libraries.youtube.innertube.endpoint.tag"),
)

private object PlaylistDetailFragment : Fingerprint(
    name = "<clinit>", strings = listOf("com/google/android/apps/youtube/music/playlist/PlaylistDetailPageFragment")
)
private object PlaylistDetailId : Fingerprint(
    name = "handleVideoRemovedFromPlaylistEvent", returnType = "V",
    classFingerprint = PlaylistDetailFragment,
    filters = listOf(fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;"))
)

internal fun hookPlaylistMenuContext(shelfType: String) {
    PlaylistDetailId.let { fp ->
        val clazz = fp.classDef
        val id = fp.instructionMatches.first().fieldReference
        check(id.definingClass == clazz.type)
        clazz.addPatchInterface(PAGE, "patch_playlistPageRoot", """
            invoke-virtual { p0 }, ${clazz.superclass}->getView()Landroid/view/View;
            move-result-object v0
            return-object v0
        """)
        clazz.addPatchInterface(PAGE, "patch_playlistBrowseId", """
            iget-object v0, p0, $id
            invoke-static { v0 }, $CONTEXT->detailBrowseId(Ljava/lang/String;)Ljava/lang/String;
            move-result-object v0
            return-object v0
        """)
        clazz.methods.single { it.name == "onResume" }.addInstructions(0,
            "invoke-static/range { p0 .. p0 }, $CONTEXT->attachPage($PAGE)V")
        clazz.methods.single { it.name == "onDestroyView" }.addInstructions(0,
            "invoke-static/range { p0 .. p0 }, $CONTEXT->detachPage($PAGE)V")
    }
    // Earlier targets open row menus through CommandResolver only.
    if (is_9_44_or_greater) NativePlaylistMenuOpen.let { fp ->
        val menu = fp.method.parameterTypes.first().toString()
        val helper = fp.classDef.addMethod(name = "patch_nativePlaylistMenu",
            parameters = listOf(menu, "Landroid/view/View;", "Ljava/lang/Object;"), returnType = menu,
            accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC), smali = """
                instance-of v0, p2, $shelfType
                if-eqz v0, :original
                invoke-static { p0, p1, p2 }, $CONTEXT->nativeShelfMenu(Ljava/lang/Object;Landroid/view/View;Ljava/lang/Object;)[B
                move-result-object v0
                if-eqz v0, :original
                sget-object v1, ${protoDefaultInstance(menu)}
                invoke-static {}, $GET_GENERATED_REGISTRY
                move-result-object v2
                :parse
                invoke-static { v1, v0, v2 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                move-result-object v0
                check-cast v0, $menu
                :end
                return-object v0
                :invalid
                move-exception v0
                invoke-static {}, $CONTEXT->nativeMenuParseFailed()V
                :original
                return-object p0
                .catch Ljava/lang/Exception; {:parse .. :end} :invalid
            """)
        fp.method.addInstructions(0, """
            invoke-static/range { p1 .. p3 }, $helper
            move-result-object p1
        """)
    }
    PlaylistBrowsePage.let { fp ->
        val field = fp.instructionMatches.single().fieldReference
        val id = BrowseModelIdentity.originalClassDef.methods.single {
            it.returnType == "Ljava/lang/String;" && it.parameterTypes.isEmpty() && it.name != "toString"
        }
        fp.classDef.addPatchInterface(PAGE, "patch_playlistPageRoot", """
            invoke-virtual { p0 }, ${fp.classDef.superclass}->getView()Landroid/view/View;
            move-result-object v0
            return-object v0
        """)
        fp.classDef.addPatchInterface(PAGE, "patch_playlistBrowseId", """
            iget-object v0, p0, $field
            if-eqz v0, :none
            invoke-virtual { v0 }, $id
            move-result-object v0
            return-object v0
            :none
            const/4 v0, 0x0
            return-object v0
        """)
        fp.classDef.methods.single { it.name == "onViewCreated" }.addInstructions(0,
            "invoke-static/range { p0 .. p0 }, $CONTEXT->attachPage($PAGE)V")
        fp.classDef.methods.single { it.name == "onDestroyView" }.addInstructions(0,
            "invoke-static/range { p0 .. p0 }, $CONTEXT->detachPage($PAGE)V")
    }
    PlaylistElementRow.let { fp ->
        val rowProto = fp.classDef.fields.single { it.type == fp.method.parameterTypes.single().toString() }
        val bytes = fp.instructionMatches.last().fieldReference
        // Only the paint buffer changes; the source proto remains final and is read afresh.
        fp.classDef.fields.single { it.name == bytes.name }.let {
            it.accessFlags = it.accessFlags and AccessFlags.FINAL.value.inv()
        }
        val extension = fp.originalMethod.implementation!!.instructions.first {
            it.opcode == Opcode.SGET_OBJECT
        }.getReference<FieldReference>()!!
        val getter = CommandBuilderGetExtensionFingerprint.originalMethod
        val builder = getter.definingClass
        val rawParser = NewElementProtoParserFingerprint.classDef.methods.single { it.name == "patch_parseNewElement" }
        val message = parseByteArrayWithRegistryMethodRef.get()!!.definingClass
        val builderType = WatchEndpointCommandBuilderFingerprint.instructionMatches[1].methodReference.returnType
        fp.classDef.addPatchInterface(ROW, "patch_playlistOriginalBytes", """
            iget-object v0, p0, $rowProto
            invoke-virtual { v0 }, $message->toBuilder()$builderType
            move-result-object v0
            check-cast v0, $builder
            sget-object v1, $extension
            invoke-virtual { v0, v1 }, $getter
            move-result-object v0
            check-cast v0, ${rawParser.parameterTypes.single()}
            invoke-static { v0 }, $rawParser
            move-result-object v0
            return-object v0
        """)
        fp.classDef.addPatchInterface(ROW, "patch_playlistRenderedBytes", """
            iget-object v0, p0, $bytes
            return-object v0
        """)
        val dispose = fp.classDef.methods.single { method ->
            method.parameterTypes.isEmpty() && method.returnType == "V" && method.implementation?.instructions?.any {
                it.getReference<com.android.tools.smali.dexlib2.iface.reference.MethodReference>()?.name == "dispose"
            } == true
        }
        val disposeCall = if (AccessFlags.PRIVATE.isSet(dispose.accessFlags)) "invoke-direct" else "invoke-virtual"
        fp.classDef.addPatchInterface(ROW, "patch_setPlaylistBytes", """
            $disposeCall { p0 }, $dispose
            iput-object p1, p0, $bytes
            return-void
        """)
    }
    PlaylistRecyclerAdapter.let { fp ->
        val notify = fp.classDef.methods.single { method ->
            method.parameterTypes.isEmpty() && method.returnType == "V" && method.name != "<init>"
                    && method.implementation?.instructions?.any {
                        val ref = it.getReference<com.android.tools.smali.dexlib2.iface.reference.MethodReference>()
                        ref != null && ref.returnType == "V" && ref.parameterTypes.isEmpty()
                    } == true
        }
        val recycler = mutableClassDefBy("Landroid/support/v7/widget/RecyclerView;")
        val adapter = recycler.fields.single { it.type == fp.classDef.type }
        recycler.addPatchInterface("Lapp/morphe/extension/music/patches/PlaylistMenuContext\$ListHost;",
            "patch_refreshPlaylistRows", """
                iget-object v0, p0, $adapter
                if-eqz v0, :done
                invoke-virtual { v0 }, $notify
                :done
                return-void
            """)
    }
    CommandResolverFingerprint.method.let { resolver ->
        val type = resolver.parameterTypes.first().toString()
        val helper = CommandResolverFingerprint.classDef.addMethod(
            name = "patch_playlistRowCommand", accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
            parameters = listOf(type, "Ljava/util/Map;"), returnType = type,
            smali = """
                invoke-static { p0, p1 }, $CONTEXT->prepare(Lcom/google/protobuf/MessageLite;Ljava/util/Map;)[B
                move-result-object v0
                if-eqz v0, :original
                sget-object v1, ${protoDefaultInstance(type)}
                invoke-static {}, $GET_GENERATED_REGISTRY
                move-result-object v2
                :parse
                invoke-static { v1, v0, v2 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                move-result-object v0
                check-cast v0, $type
                :parsed
                return-object v0
                :invalid
                move-exception v0
                :original
                return-object p0
                .catch Ljava/lang/Exception; {:parse .. :parsed} :invalid
            """
        )
        resolver.addInstructions(0, """
            invoke-static/range { p1 .. p2 }, $helper
            move-result-object p1
        """)
    }
}
