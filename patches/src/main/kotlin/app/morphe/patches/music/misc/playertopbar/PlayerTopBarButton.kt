/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.playertopbar

import app.morphe.patcher.patch.resourceXml
import app.morphe.patches.music.misc.playservice.is_9_39_or_greater

/**
 * Adds a button to the top bar of the player, next to the collapse button.
 *
 * The top bar has the collapse button, a spacer, the audio and video switch, the Cast button
 * and the overflow menu. The switch gets the width left over by the other views, and the spacer is
 * as wide as a button only to keep the switch centered. The view of the button must call
 * `PlayerTopBar.setButtonShown` when it is attached, so it takes the place of the spacer when shown.
 *
 * The patch must depend on `versionCheckPatch`.
 *
 * @param viewTag Class name of the view in the extension.
 * @param id Name of the view id.
 */
internal fun addPlayerTopBarButton(viewTag: String, id: String) {
    val playerLayouts = mutableListOf("res/layout/watch_while_layout.xml")
    if (is_9_39_or_greater) {
        // Inflated instead of the layout above when a server flag defers the player.
        playerLayouts += "res/layout/watch_while_layout_player.xml"
    }

    playerLayouts.forEach { playerLayout ->
        resourceXml(playerLayout).use { layout ->
            val topBar = layout.elementByAttribute("android:id", "@id/cast_button_container").parent!!
            val spacer = topBar.children("Space").first()

            topBar.insertChild(spacer.index, viewTag) {
                setAttribute("android:id", "@+id/$id")
                setAttribute("android:layout_width", "@dimen/remix_generic_button_size")
                setAttribute("android:layout_height", "@dimen/remix_generic_button_size")
                setAttribute("android:scaleType", "center")
                setAttribute("style", "@style/MusicPlayerButton")
            }
        }
    }
}
