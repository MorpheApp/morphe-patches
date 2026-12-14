/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5192
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.modern

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_41_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_43_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_49_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.findInstructionIndicesReversedOrThrow
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HomeFeedTabsPatch;"

private const val EXTENSION_POPULAR_TAB_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/HomeFeedTabsPatch$PopularTab;"

@Suppress("unused")
val homeFeedTabsPatch = patch(
    name = "Home feed tabs",
    description = "Adds options to show the For You, Following and Popular tabs on the home feed, " +
        "and to switch them by swiping or only by tapping. This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Home feed tabs' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        // Users who are not in the experiment have no variant, and see no tabs.
        if (is_2026_43_0_or_greater) {
            // Use the For You name variant, which shows the tabs and names the first tab For You.
            // "Disable modern home" can hook the same method, so match it again.
            ForYouFollowingVariantFingerprint.clearMatch()
            ForYouFollowingVariantFingerprint.overrideCastVariant("FOR_YOU_NAME")
        } else {
            // The variant is read at each use. Use the narrow variant, which shows the tabs
            // with the same layout as the For You name variant of newer app versions.
            LegacyForYouFollowingEnabledFingerprint.overrideCastVariant("NARROW")
            LegacyForYouFollowingPagerSwipeFingerprint.overrideCastVariant("NARROW")
            // These app versions hide the tab bar while scrolling, unless the variant is wide.
            LegacyForYouFollowingTabBarAutoHideFingerprint.overrideCastVariant("WIDE")
        }

        // Show the Popular tab without its experiment flag, and also to signed out users.
        if (is_2026_49_0_or_greater) {
            // The non sticky variant shows the tab, but does not open the app on it.
            PopularHomeTabVariantFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->showHomeFeedTabs()Z
                    move-result v0
                    if-eqz v0, :tabs_off
                    sget-object v0, $POPULAR_HOME_TAB_VARIANT_CLASS->NON_STICKY:$POPULAR_HOME_TAB_VARIANT_CLASS
                    return-object v0
                    :tabs_off
                    nop
                """
            )
        } else if (is_2026_43_0_or_greater) {
            PopularHomeTabFingerprint.method.addInstructions(
                0,
                """
                    invoke-static { }, $EXTENSION_CLASS->showHomeFeedTabs()Z
                    move-result v0
                    if-eqz v0, :tabs_off
                    return v0
                    :tabs_off
                    nop
                """
            )
        } else {
            addLegacyPopularTab()
        }

        PagerSwipeEnabledFingerprint.method.apply {
            findInstructionIndicesReversedOrThrow(Opcode.RETURN).forEach { index ->
                val register = getInstruction<OneRegisterInstruction>(index).registerA

                addInstructionsAtControlFlowLabel(
                    index,
                    """
                        invoke-static { v$register }, $EXTENSION_CLASS->enableTabSwipe(Z)Z
                        move-result v$register
                    """
                )
            }
        }

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Replaces the variant cast by the first filter of the fingerprint, if the tabs are shown.
 */
private fun Fingerprint.overrideCastVariant(variantName: String) {
    val index = instructionMatches.first().index
    val register = method.getInstruction<OneRegisterInstruction>(index).registerA

    method.addInstructions(
        index + 1,
        """
            invoke-static { }, $EXTENSION_CLASS->showHomeFeedTabs()Z
            move-result t0
            if-eqz t0, :tabs_off
            sget-object v$register, $FOR_YOU_FOLLOWING_VARIANT_CLASS->$variantName:$FOR_YOU_FOLLOWING_VARIANT_CLASS
            :tabs_off
            nop
        """
    )
}

/**
 * App versions without a Popular tab still have the Popular feed screen, which can be shown in the home pager.
 * Add a tab for it, with a title and a screen.
 */
private fun addLegacyPopularTab() {
    LegacyHomePagerTabsFingerprint.let {
        val index = it.instructionMatches.last().index
        val register = it.method.getInstruction<OneRegisterInstruction>(index).registerA

        it.method.addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static { v$register }, $EXTENSION_CLASS->addPopularTab(Ljava/util/List;)Ljava/util/List;
                move-result-object v$register
            """
        )
    }

    val tabTitleFingerprint = if (is_2026_41_0_or_greater) {
        LegacyHomePagerTabTitleAndContentFingerprint
    } else {
        LegacyHomePagerTabTitleFingerprint
    }
    tabTitleFingerprint.let {
        val matches = it.instructionMatches
        val followingTabIndex = matches[1].index
        val createTabInstruction = it.method.getInstruction(matches[matches.lastIndex - 1].index)
        // Constructor registers are: instance, id, title, isBadged, tab, and trailing content if used.
        val registers = matches.last().instruction.registersUsed
        val titleRegister = registers[2]
        val tabRegister = registers[4]
        val setNoTrailingContent = if (is_2026_41_0_or_greater) {
            val emptyList = matches[2].getInstruction<ReferenceInstruction>().reference
            "sget-object v${registers[5]}, $emptyList"
        } else {
            ""
        }

        it.method.addInstructionsAtControlFlowLabel(
            followingTabIndex,
            """
                instance-of t0, v$tabRegister, $EXTENSION_POPULAR_TAB_CLASS
                if-eqz t0, :not_popular
                invoke-static { }, $EXTENSION_CLASS->getPopularTabTitle()Ljava/lang/String;
                move-result-object v$titleRegister
                $setNoTrailingContent
                goto :create_tab
                :not_popular
                nop
            """,
            ExternalLabel("create_tab", createTabInstruction)
        )
    }

    LegacyHomePagerTabScreenFingerprint.let {
        val idRegister = it.instructionMatches.first().getInstruction<TwoRegisterInstruction>().registerA
        val screenRegister = it.instructionMatches[1].getInstruction<OneRegisterInstruction>().registerA

        it.method.addInstructionsAtControlFlowLabel(
            it.instructionMatches.last().index,
            """
                invoke-static { v$idRegister }, $EXTENSION_CLASS->isPopularTab(Ljava/lang/String;)Z
                move-result t0
                if-eqz t0, :not_popular
                invoke-static { }, $EXTENSION_CLASS->getPopularFeedArguments()Landroid/os/Bundle;
                move-result-object t0
                new-instance v$screenRegister, $POPULAR_FEED_SCREEN_CLASS
                invoke-direct { v$screenRegister, t0 }, $POPULAR_FEED_SCREEN_CLASS-><init>(Landroid/os/Bundle;)V
                :not_popular
                nop
            """
        )
    }
}
