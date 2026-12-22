/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3579
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.font

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

/**
 * Typeface registry lookup: context, font type, weight, style, font settings.
 */
internal object TypefaceRegistryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/graphics/Typeface;",
    parameters = listOf("Landroid/content/Context;", "I", "I", "I", "Ljava/lang/String;"),
    filters = listOf(
        // Font provider lookup: context, weight, style, font settings.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Landroid/content/Context;", "I", "I", "Ljava/lang/String;"),
            returnType = "Landroid/graphics/Typeface;"
        ),
        // Font name of the font type, used if the provider has no typeface.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("I"),
            returnType = "Ljava/lang/String;"
        )
    )
)

/**
 * All reads of the feature flags of the YouTube Marquee font. The same flag can be read
 * in more than one method, and a method can read more than one flag.
 */
internal object YouTubeMarqueeFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        anyInstruction(
            literal(45819518L), // Font provider.
            literal(45820017L), // Preload the font on app startup.
            literal(45830793L), // 21.34+ Navigation bar labels.
            literal(45837796L), // 21.42+ Headline text styles.
            literal(45837797L), // 21.42+ Display text styles.
            literal(45857745L)  // 21.42+ Main flag of the headline and display text styles.
        )
    )
)
