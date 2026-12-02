/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3178
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.lottie

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import com.android.tools.smali.dexlib2.AccessFlags

internal const val SET_ANIMATION_METHOD_NAME = "patch_setAnimation"

/**
 * Adds non obfuscated aliases of `setAnimation(int)` and `setAnimation(InputStream, String)`
 * to the Lottie animation view, so extension code can play an animation of its own.
 */
val lottieAnimationPatch = patch {

    execute {
        LottieAnimationViewSetAnimationIntFingerprint.classDef.apply {
            val setAnimationIntName = LottieAnimationViewSetAnimationIntFingerprint
                .originalMethod.name

            addMethod(
                name = SET_ANIMATION_METHOD_NAME,
                parameters = listOf("I"),
                smali = """
                    invoke-virtual { p0, p1 }, $LOTTIE_ANIMATION_VIEW_CLASS_TYPE->$setAnimationIntName(I)V
                    return-void
                """
            )

            val factoryStreamClass: String
            val factoryStreamName: String
            val factoryStreamReturnType: String
            LottieCompositionFactoryFromJsonInputStreamFingerprint.originalMethod.apply {
                factoryStreamClass = definingClass
                factoryStreamName = name
                factoryStreamReturnType = returnType
            }

            val setAnimationStreamMethod = Fingerprint(
                classFingerprint = LottieAnimationViewSetAnimationIntFingerprint,
                returnType = "V",
                parameters = listOf(factoryStreamReturnType)
            ).originalMethod

            // A private method cannot be called with invoke-virtual, and its access flags
            // cannot be changed because that breaks unrelated code that calls it directly.
            val methodOpcode = if (AccessFlags.PRIVATE.isSet(setAnimationStreamMethod.accessFlags)) {
                "invoke-direct"
            } else {
                "invoke-virtual"
            }

            addMethod(
                name = SET_ANIMATION_METHOD_NAME,
                parameters = listOf("Ljava/io/InputStream;", "Ljava/lang/String;"),
                smali = """
                    invoke-static { p1, p2 }, $factoryStreamClass->$factoryStreamName(Ljava/io/InputStream;Ljava/lang/String;)$factoryStreamReturnType
                    move-result-object v0
                    $methodOpcode { p0, v0 }, $LOTTIE_ANIMATION_VIEW_CLASS_TYPE->${setAnimationStreamMethod.name}($factoryStreamReturnType)V
                    return-void
                """
            )
        }
    }
}
