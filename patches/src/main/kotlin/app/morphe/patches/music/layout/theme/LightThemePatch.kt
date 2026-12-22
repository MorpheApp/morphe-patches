/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.layout.theme

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.shared.MusicActivityOnCreateFingerprint
import app.morphe.util.indexOfFirstInstruction
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private const val EXTENSION_CLASS = "Lapp/morphe/extension/music/patches/theme/LightThemePatch;"

/**
 * Photos are the images Glide loads from the network, which are lightened under text. The image
 * is tagged where Glide hands it over with its model, and again where the app wraps the bitmap
 * into its own drawable.
 */
private fun hookImageSources() {
    GlideOnResourceReadyFingerprint.let {
        it.method.apply {
            val resultIndex = it.instructionMatches[3].index
            val resultRegister = getInstruction<OneRegisterInstruction>(resultIndex).registerA
            val modelField = getInstruction(it.instructionMatches[4].index).getReference<FieldReference>()!!

            addInstructions(
                resultIndex + 1,
                """
                    iget-object t0, p0, $modelField
                    invoke-static { t0, v$resultRegister }, $EXTENSION_CLASS->onImageLoaded(Ljava/lang/Object;Ljava/lang/Object;)V
                """
            )
        }
    }

    // Newer app versions have two copies of this drawable.
    BitmapImageDrawableConstructorFingerprint.matchAll().forEach { hookBitmapDrawableConstructors(it.classDef) }
    hookBitmapDrawableConstructors(RoundedDrawableConstructorFingerprint.classDef)
}

/**
 * The drawables the app wraps a loaded bitmap into pass the bitmap on, right after the
 * superclass constructor, before the constructor reuses the parameter registers.
 */
private fun hookBitmapDrawableConstructors(classDef: ClassDef) {
    mutableClassDefBy(classDef).methods.filter { method ->
        method.name == "<init>" && method.parameterTypes.firstOrNull() == "Landroid/graphics/Bitmap;"
    }.forEach { method ->
        val superIndex = method.indexOfFirstInstruction(
            methodCall(definingClass = classDef.superclass, name = "<init>", opcode = Opcode.INVOKE_DIRECT)
        )
        // A constructor that delegates to another one.
        if (superIndex < 0) return@forEach

        method.addInstruction(
            superIndex + 1,
            "invoke-static { p0, p1 }, $EXTENSION_CLASS->onImageDrawable(" +
                    "Landroid/graphics/drawable/Drawable;Landroid/graphics/Bitmap;)V"
        )
    }
}

/**
 * What the inverted colors of the theme need in this app besides the filter of its windows.
 */
internal val lightThemePatch = patch(
    description = "Keeps the header logo, switches and photos under text readable with inverted colors."
) {
    execute {
        MusicActivityOnCreateFingerprint.method.addInstruction(
            0,
            "invoke-static { p0 }, $EXTENSION_CLASS->onActivityCreated(Landroid/app/Activity;)V"
        )

        hookImageSources()
    }
}
