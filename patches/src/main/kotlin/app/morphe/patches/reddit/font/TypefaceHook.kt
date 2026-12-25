/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.font

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import com.android.tools.smali.dexlib2.AccessFlags

/**
 * Uses the typeface of an extension method in place of a font file of the app.
 * If the method returns null, the app creates its own typeface.
 *
 * @param methodName Static method that returns a typeface. The parameters are the resources,
 *                   if [passResources] is set, the path of the font file and the style.
 */
internal fun hookCreateTypeface(extensionClass: String, methodName: String, passResources: Boolean) {
    CreateTypefaceFromFontFileFingerprint.method.apply {
        val firstRegister = if (AccessFlags.STATIC.isSet(accessFlags)) 0 else 1
        fun register(parameterIndex: Int) = "p${firstRegister + parameterIndex}"

        val pathAndStyle = "${register(parameterTypes.indexOf("Ljava/lang/String;"))}, " +
            register(parameterTypes.lastIndex)
        val resources = register(parameterTypes.indexOf("Landroid/content/res/Resources;"))

        val (registers, resourcesType) = if (passResources) {
            "$resources, $pathAndStyle" to "Landroid/content/res/Resources;"
        } else {
            pathAndStyle to ""
        }

        addInstructions(
            0,
            """
                invoke-static { $registers }, $extensionClass->$methodName(${resourcesType}Ljava/lang/String;I)Landroid/graphics/Typeface;
                move-result-object v0
                if-eqz v0, :original
                return-object v0
                :original
                nop
            """
        )
    }
}
