/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3075
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.layout.returnyoutubedislike

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.classDefBy
import app.morphe.patches.shared.misc.settings.preference.BasePreference
import app.morphe.patches.shared.misc.settings.preference.NonInteractivePreference
import app.morphe.patches.shared.misc.settings.preference.PreferenceCategory
import app.morphe.patches.shared.misc.settings.preference.PreferenceScreenPreference
import app.morphe.patches.shared.misc.settings.preference.SwitchPreference
import app.morphe.patches.shared.misc.settings.preference.screenInfoPreferenceCategory
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

/**
 * Draws the like and dislike counts over the action bar buttons, which YouTube and YouTube Music
 * lay out with the same Litho components.
 *
 * @param extensionClass The class with onComponentHostContentDescription and onYogaSetWidth.
 */
internal fun hookLikeDislikeButtons(extensionClass: String) {
    // Verify stubbed classes are not obfuscated.
    classDefBy(YOGA_NATIVE_CLASS)

    // The compact action bar has icon only like and dislike buttons with no text to hook,
    // so the counts are drawn over the button host views, which are found by their view tag.
    ComponentHostSetContentDescriptionFingerprint.method.addInstructions(
        0,
        """
            invoke-static { p0, p1 }, $extensionClass->onComponentHostContentDescription(Landroid/view/ViewGroup;Ljava/lang/CharSequence;)Ljava/lang/CharSequence;
            move-result-object p1
        """
    )

    // The dislike icon is given a margin so the button wrapping it grows and leaves room for
    // the count. A width is no use, since the layout stretches the icon over whatever it gets.
    //
    // The only long of the node is the pointer to its native counterpart.

    // The method reads the same pointer itself, so it always has the two locals this needs.
    YogaSetWidthFingerprint.let {
        val register = it.instructionMatches.last().getInstruction<FiveRegisterInstruction>().registerC
        it.method.addInstruction(
            it.instructionMatches.last().index,
            "invoke-static { v$register, v${register + 1}, p1 }, $extensionClass->onYogaSetWidth(JF)V"
        )
    }
}

/**
 * Sends the votes of the like, dislike and remove like button clicks to the API.
 *
 * @param extensionClass The class with sendVote.
 */
internal fun hookVoteRequests(extensionClass: String) {
    val endPointServiceNameField = EndpointServiceNameFingerprint
        .instructionMatches.last().fieldReference
    val videoIdField = RequestParameterCheckFingerprint
        .instructionMatches.last().fieldReference

    LikeEndpointParserFingerprint.let {
        it.method.apply {
            val insertIndex = it.instructionMatches[1].index + 1
            val likeEndpointTargetClassRegister =
                getInstruction<TwoRegisterInstruction>(insertIndex - 1).registerA
            addInstructions(
                insertIndex,
                """
                    iget-object t0, p0, $endPointServiceNameField
                    iget-object t1, v$likeEndpointTargetClassRegister, $videoIdField
                    invoke-static { t0, t1 }, $extensionClass->sendVote(Ljava/lang/String;Ljava/lang/String;)V
                """
            )
        }
    }
}

/**
 * The Return YouTube Dislike settings of YouTube and YouTube Music.
 *
 * @param feedPreferences The settings of the counts on feed videos, after the dislike percentage.
 */
internal fun returnYouTubeDislikePreferences(vararg feedPreferences: BasePreference) = arrayOf<BasePreference>(
    SwitchPreference("morphe_ryd_enabled"),
    SwitchPreference("morphe_ryd_dislike_percentage", summary = true),
    *feedPreferences,
    SwitchPreference("morphe_ryd_estimated_like", summary = true),
    SwitchPreference("morphe_ryd_toast_on_connection_error", titleKey = "morphe_toast_on_connection_error_title", summary = true),
    screenInfoPreferenceCategory(
        key = "morphe_ryd_about",
        preferences = setOf(
            NonInteractivePreference(
                key = "morphe_ryd_attribution",
                titleKey = null,
                tag = "app.morphe.extension.shared.returnyoutubedislike.ui.ReturnYouTubeDislikeAboutPreference",
                selectable = true
            )
        )
    ),
    PreferenceCategory(
        key = "morphe_ryd_statistics_category",
        sorting = PreferenceScreenPreference.Sorting.UNSORTED,
        preferences = emptySet(), // Preferences are added by custom class at runtime.
        tag = "app.morphe.extension.shared.returnyoutubedislike.ui.ReturnYouTubeDislikeDebugStatsPreferenceCategory"
    )
)
