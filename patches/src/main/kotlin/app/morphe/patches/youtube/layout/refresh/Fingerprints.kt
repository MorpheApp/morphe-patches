/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.refresh

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.methodCall

/**
 * Creates the circle and adds it as the first child.
 */
internal object SwipeRefreshLayoutConstructorFingerprint : Fingerprint(
    definingClass = "Landroidx/swiperefreshlayout/widget/SwipeRefreshLayout;",
    name = "<init>",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;"),
    filters = listOf(
        methodCall(name = "addView", parameters = listOf("Landroid/view/View;"))
    )
)
