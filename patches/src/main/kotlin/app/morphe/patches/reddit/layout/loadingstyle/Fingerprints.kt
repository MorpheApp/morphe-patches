/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.loadingstyle

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall
import com.android.tools.smali.dexlib2.AccessFlags

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/LoadingStylePatch;"

/**
 * Lottie's raw resource loader.
 */
internal object LottieRawResourceFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("Landroid/content/Context;", "I", "Ljava/lang/String;"),
    filters = listOf(
        methodCall(
            smali = "Landroid/content/res/Resources;->openRawResource(I)Ljava/io/InputStream;"
        )
    )
)
