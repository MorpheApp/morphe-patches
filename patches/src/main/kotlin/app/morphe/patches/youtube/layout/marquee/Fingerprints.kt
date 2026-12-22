/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6855
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.marquee

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.literal

/**
 * YouTubeMarqueeFontProvider.isEnabled() feature flag.
 *
 * 21.50+
 */
internal object YouTubeMarqueeProviderEnabledFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45819518L)
    )
)

/**
 * Preload YouTube Marquee font task feature flag.
 *
 * 21.50+
 */
internal object YouTubeMarqueePreloadFlagFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        literal(45820017L)
    )
)

/**
 * PivotBar (bottom navigation bar) YouTube Marquee feature flag.
 *
 * 21.50+
 */
internal object YouTubeMarqueePivotBarFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45830793L)
    )
)

/**
 * Headline typestack YouTube Marquee feature flag.
 *
 * 21.50+
 */
internal object YouTubeMarqueeHeadlineFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45837796L)
    )
)

/**
 * Display typestack YouTube Marquee feature flag.
 *
 * 21.50+
 */
internal object YouTubeMarqueeDisplayFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45837797L)
    )
)

/**
 * Typography registry gate for headline/display typestacks.
 *
 * 21.50+
 */
internal object YouTubeMarqueeTypographyFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45857745L)
    )
)

/**
 * Typography token resolver gate for headline/display typestacks.
 *
 * 21.50+
 */
internal object YouTubeMarqueeTypographyResolverFlagFingerprint : Fingerprint(
    returnType = "Landroid/graphics/Typeface;",
    parameters = listOf("Landroid/content/Context;", "I"),
    filters = listOf(
        literal(45857745L)
    )
)

/**
 * Client typography configuration that reports whether YouTube Marquee is enabled.
 *
 * 21.50+
 */
internal object YouTubeMarqueeClientConfigFingerprint : Fingerprint(
    parameters = listOf("L"),
    filters = listOf(
        literal(45819518L),
        literal(45837796L),
        literal(45837797L)
    )
)
