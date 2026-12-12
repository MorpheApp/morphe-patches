/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.toolbar

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.methodCall
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral

/**
 * Matches the method that creates the menu of the toolbar.
 * The last filter is the id of the search button, used right after the app sets the icons of the menu items.
 */
internal object MusicActivityOnCreateOptionsMenuFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/music/activities/MusicActivity;",
    name = "onCreateOptionsMenu",
    returnType = "Z",
    parameters = listOf("Landroid/view/Menu;"),
    filters = listOf(
        resourceLiteral(ResourceType.MENU, "main_menu"),
        methodCall(
            smali = "Landroid/view/MenuInflater;->inflate(ILandroid/view/Menu;)V",
            location = MatchAfterWithin(5)
        ),
        resourceLiteral(ResourceType.ID, "action_search")
    )
)

/**
 * Matches the method that replaces the buttons of the toolbar menu with the buttons a page
 * gets from the server. Depending on a server flag, it removes all the buttons of the menu first.
 */
internal object ToolbarServerButtonsFingerprint : Fingerprint(
    returnType = "V",
    // 9.47+ has a second parameter with the list of the buttons.
    filters = listOf(
        methodCall(smali = "Ljava/util/List;->isEmpty()Z"),
        methodCall(smali = "Landroid/view/Menu;->clear()V"),
        methodCall(
            name = "forEach",
            location = MatchAfterWithin(10)
        )
    )
)
