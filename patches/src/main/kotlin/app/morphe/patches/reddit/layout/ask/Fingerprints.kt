/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.ask

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags

internal object AskButtonComposableFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("trailing_ask_button"),
        string("search_ask_icon"),
        string("search_ask_label")
    )
)

internal const val SEARCH_TAB_ICON_CLASS =
    $$"Lcom/reddit/search/domain/model/usermodifiers/PresentationType$SearchNavigationListItem$IconIndicator;"

private object SearchNavigationItemFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(string("SearchNavigationItemViewStateImpl(iconIndicator="))
)

internal object SearchTabsFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    filters = listOf(
        methodCall(
            definingClass = { SearchNavigationItemFingerprint.originalClassDef.type },
            name = "<init>",
            parameters = listOf(SEARCH_TAB_ICON_CLASS, "Ljava/lang/String;", "Ljava/lang/String;", "Z")
        ),
        methodCall(
            smali = "Ljava/util/ArrayList;->add(Ljava/lang/Object;)Z",
            location = MatchAfterWithin(5)
        )
    )
)
