/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.music.interaction.downloads

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.cloneParameters
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.numberOfParameterRegistersLogical
import app.morphe.patcher.util.registersUsed
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemFingerprint
import app.morphe.patches.music.layout.hide.flyoutmenu.MenuItemIconFingerprint
import app.morphe.patches.shared.TextComponentLookupFingerprint
import app.morphe.patches.shared.misc.fix.proto.GET_GENERATED_REGISTRY
import app.morphe.patches.shared.misc.fix.proto.parseByteArrayWithRegistryMethodRef
import app.morphe.patches.shared.misc.fix.proto.protoDefaultInstance
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.indexOfFirstInstructionOrThrow
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/music/patches/downloads/InAppDownloadState;"
private const val ENDPOINT_RESOLVER =
    "Lapp/morphe/extension/music/patches/downloads/InAppDownloadState\$EndpointResolver;"
private const val TRACK_STORE =
    "Lapp/morphe/extension/music/patches/downloads/InAppDownloadState\$TrackStore;"
private const val ALREADY_SAVED_CALLBACK =
    "Lapp/morphe/extension/music/patches/downloads/InAppDownloadState\$AlreadySavedCallback;"

private const val STRING = "Ljava/lang/String;"
private const val OBJECT = "Ljava/lang/Object;"
private const val DRAWABLE = "Landroid/graphics/drawable/Drawable;"
private const val ANDROID_CONTEXT = "Landroid/content/Context;"

private object GlideImageFingerprint : Fingerprint(
    name = "<init>",
    strings = listOf("GlideImage"),
)

private object ElementsDrawableNameFingerprint : Fingerprint(
    returnType = "I",
    parameters = listOf(ANDROID_CONTEXT, "L"),
    strings = listOf("drawable"),
    filters = listOf(methodCall(
        parameters = listOf(ANDROID_CONTEXT, STRING, STRING),
        returnType = "I",
    )),
)

private object ElementsImageTargetFingerprint : Fingerprint(
    returnType = DRAWABLE,
    parameters = listOf(DRAWABLE, "L", "L"),
    strings = listOf("Failed to parse PB Image Processor Extension in ImageProcessorExtensionResolver."),
    filters = listOf(methodCall(smali = "$DRAWABLE->setAutoMirrored(Z)V")),
)

private fun Method.calls() = implementation!!.instructions.mapNotNull { it.getReference<MethodReference>() }

/**
 * Shows the downloaded songs in their menus, and asks to remove the download
 * when the download button of a downloaded song is tapped.
 */
internal fun hookInAppDownloadState() {
    // The resolver of the offline video endpoint is created when a download is first tapped.
    MusicOfflineVideoEndpointFingerprint.let {
        val resolveMethod = it.method
        val commandType = resolveMethod.parameterTypes.first().toString()

        it.classDef.addPatchInterface(
            ENDPOINT_RESOLVER,
            "patch_resolveCommand",
            """
                sget-object v0, ${protoDefaultInstance(commandType)}
                invoke-static { }, $GET_GENERATED_REGISTRY
                move-result-object v1
                invoke-static { v0, p1, v1 }, ${parseByteArrayWithRegistryMethodRef.get()!!}
                move-result-object v0
                check-cast v0, $commandType
                new-instance v1, Ljava/util/HashMap;
                invoke-direct { v1 }, Ljava/util/HashMap;-><init>()V
                invoke-virtual { p0, v0, v1 }, $resolveMethod
                return-void
            """
        )
    }

    MusicOfflineVideoEndpointConstructorFingerprint.let {
        it.method.addInstruction(
            it.instructionMatches.first().index,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setEndpointResolver($ENDPOINT_RESOLVER)V"
        )
    }

    MusicSaveTrackFingerprint.let {
        val trackStoreClass = mutableClassDefBy(it.instructionMatches.first().fieldReference!!.type)

        MusicTrackStoreConstructorFingerprint.match(trackStoreClass).let { constructor ->
            constructor.method.addInstruction(
                constructor.instructionMatches.first().index,
                "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->setTrackStore($TRACK_STORE)V"
            )
        }

        trackStoreClass.addPatchInterface(
            TRACK_STORE,
            "patch_readTrackState",
            it.instructionMatches[1].methodReference!!
        )
        trackStoreClass.addPatchInterface(
            TRACK_STORE,
            "patch_isDownloadComplete",
            MusicDownloadCompletedNotificationFingerprint.instructionMatches[1].methodReference!!
        )
    }

    // Ask to remove the download instead of showing "Video already saved".
    MusicVideoAlreadySavedFingerprint.let {
        it.classDef.addPatchInterface(
            ALREADY_SAVED_CALLBACK,
            "patch_getVideoId",
            it.instructionMatches.last().fieldReference!!
        )

        val toastIndex = it.instructionMatches.first().index
        val freeRegister = it.method.getInstruction<OneRegisterInstruction>(toastIndex).registerA
        it.method.cloneParameters().addInstructionsAtControlFlowLabel(
            toastIndex + it.method.numberOfParameterRegistersLogical,
            """
                invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->onAlreadySaved($ALREADY_SAVED_CALLBACK)Z
                move-result v$freeRegister
                if-eqz v$freeRegister, :show_toast
                return-void
                :show_toast
                nop
            """
        )
    }

    // Native menus, such as the menus of the downloads list, bind their labels to text views.
    MenuItemIconFingerprint.let {
        // Another patch can have changed the method.
        it.clearMatch()
        val setText = it.instructionMatches.first()
        val textViewRegister = setText.instruction.registersUsed.first()

        it.method.addInstruction(
            setText.index + 1,
            "invoke-static/range { v$textViewRegister .. v$textViewRegister }, " +
                    "$EXTENSION_CLASS->onNativeMenuLabelBound(Landroid/widget/TextView;)V"
        )

        // Before 9.44 this is the same method as the menu item, so its match is outdated too.
        it.clearMatch()
        MenuItemFingerprint.clearMatch()
    }

    // Litho menus reuse the labels they cached, so the label is updated when it's bound.
    TextComponentLookupFingerprint.method.apply {
        val setTextIndex = indexOfFirstInstructionOrThrow(
            0,
            fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/CharSequence;")
        )
        val textRegister = getInstruction<TwoRegisterInstruction>(setTextIndex).registerA

        addInstructionsAtControlFlowLabel(
            setTextIndex,
            """
                invoke-static/range { v$textRegister .. v$textRegister }, $EXTENSION_CLASS->onLithoMenuLabelBound(Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
                move-result-object v$textRegister
            """
        )
    }

    hookLithoDownloadIcon()
}

private fun hookLithoDownloadIcon() {
    // The converter and Glide target both hold the original Elements image source.
    val target = ElementsImageTargetFingerprint.method
    val sourceType = target.parameterTypes[1].toString()
    val namedResourceMethods = ElementsDrawableNameFingerprint.matchAll().map { it.method }
    val drawableLookupClasses = namedResourceMethods.map { it.definingClass }.distinct()
    val sourceResourceId = drawableLookupClasses.flatMap { classDefBy(it).methods }.single { method ->
        method.returnType == "I" && method.parameterTypes == listOf(ANDROID_CONTEXT, sourceType)
                && method.calls().any { call -> namedResourceMethods.any { it.toString() == call.toString() } }
    }
    val component = GlideImageFingerprint
    Fingerprint(
        returnType = "L",
        filters = listOf(
            methodCall(reference = component.method),
            fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = component.classDef.type, type = sourceType),
        ),
    ).let { converter ->
        val sourceStore = converter.instructionMatches.last()
        val source = (sourceStore.instruction as TwoRegisterInstruction).registerA
        val androidContextField = classDefBy(converter.method.parameterTypes.first().toString())
            .fields.single { it.type == ANDROID_CONTEXT }

        converter.method.cloneParameters().apply {
            // The converter reuses its original parameter registers before storing the image source.
            val insertIndex = sourceStore.index + numberOfParameterRegistersLogical + 1
            val scratch = getFreeRegisterProvider(insertIndex, 2, source)
            val conversionContext = scratch.getFreeRegister()
            val resourceId = scratch.getFreeRegister()
            addInstructions(
                insertIndex,
                """
                    move-object/from16 v$conversionContext, p1
                    iget-object v$conversionContext, v$conversionContext, $androidContextField
                    invoke-static { v$conversionContext, v$source }, $sourceResourceId
                    move-result v$resourceId
                    move-object/from16 v$conversionContext, p2
                    invoke-static { v$conversionContext, v$source, v$resourceId }, $EXTENSION_CLASS->markLithoMenuIcon($OBJECT${OBJECT}I)V
                """,
            )
        }
    }

    // Wrap the final drawable after the app has applied the native theme and image styling.
    target.cloneParameters().apply {
        findInstructionIndicesReversedOrThrow(opcode(Opcode.RETURN_OBJECT)).forEach { index ->
            val result = getInstruction<OneRegisterInstruction>(index).registerA
            addInstructionsAtControlFlowLabel(
                index,
                """
                    move-object/from16 v0, v$result
                    move-object/from16 v1, p2
                    invoke-static { v0, v1 }, $EXTENSION_CLASS->wrapLithoMenuIcon($DRAWABLE$OBJECT)$DRAWABLE
                    move-result-object v$result
                """,
            )
        }
    }
}
