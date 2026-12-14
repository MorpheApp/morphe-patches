/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6297
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.modern

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.navigation.ProfileScreenNavigatorFingerprint
import app.morphe.patches.reddit.layout.navigation.createProfileScreenInstructions
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import java.util.logging.Logger

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch;"

private const val EXTENSION_TAB_FACTORY_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch$TabFactory;"

private const val EXTENSION_TAB_CLICK_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch$TabClick;"

private const val EXTENSION_TAB_BAR_CLASS =
    $$"Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch$TabBar;"

private const val SESSION_CLASS = "Lcom/reddit/session/Session;"
private const val SESSION_MODE_CLASS = "Lcom/reddit/session/mode/common/SessionMode;"
private const val PROFILE_DESTINATION_CLASS = "Lcom/reddit/profile/navigation/UserProfileDestination;"

@Suppress("unused")
val savedHomeTabPatch = patch(
    name = "Saved tab in Home",
    description = "Adds an option to show a tab in the home feed tab bar that opens your saved posts. " +
            "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Saved tab in Home' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        // region Click handler of the tab bar

        val homeScreenField = HomeTabClickFingerprint.instructionMatches[1].fieldReference
        val sessionField = mutableClassDefBy(homeScreenField.type).fields.single { it.type == SESSION_CLASS }
        val pushScreenMethod = ProfileScreenNavigatorFingerprint.instructionMatches[2].methodReference
        val createSavedScreen = createProfileScreenInstructions(
            screenRegister = "v0",
            usernameRegister = "p2",
            destinationRegister = "v1",
            nullRegister = "v2"
        )

        HomeTabClickFingerprint.classDef.apply {
            addPatchInterface(
                EXTENSION_TAB_CLICK_INTERFACE,
                "patch_getSignedInUsername",
                """
                    iget-object v0, p0, $homeScreenField
                    iget-object v0, v0, $sessionField
                    if-eqz v0, :signed_out
                    invoke-interface { v0 }, $SESSION_CLASS->getMode()$SESSION_MODE_CLASS
                    move-result-object v1
                    sget-object v2, $SESSION_MODE_CLASS->LOGGED_IN:$SESSION_MODE_CLASS
                    if-ne v1, v2, :signed_out
                    invoke-interface { v0 }, $SESSION_CLASS->getUsername()Ljava/lang/String;
                    move-result-object v0
                    return-object v0
                    :signed_out
                    const/4 v0, 0x0
                    return-object v0
                """
            )

            addPatchInterface(
                EXTENSION_TAB_CLICK_INTERFACE,
                "patch_openSavedPosts",
                """
                    sget-object v1, $PROFILE_DESTINATION_CLASS->SAVED:$PROFILE_DESTINATION_CLASS
                    $createSavedScreen
                    invoke-static { p1, v0, v2 }, $pushScreenMethod
                    return-void
                """
            )
        }

        // endregion

        // region Saved tab model

        val convertTabListMethod = HomeTabListConversionFingerprint.instructionMatches[1].methodReference
        val tabModelConstructor = HomeTabModelConstructorFingerprint.originalMethod
        val tabField = HomeTabModelConstructorFingerprint.instructionMatches.first().fieldReference
        // 2026.41.0+ has a list of trailing content as the last constructor parameter.
        val setNoTrailingContent = if (tabModelConstructor.parameterTypes.size == 5) {
            """
                invoke-static { }, Ljava/util/Collections;->emptyList()Ljava/util/List;
                move-result-object v5
                invoke-static { v5 }, $convertTabListMethod
                move-result-object v5
            """
        } else {
            ""
        }

        // Constructor registers are: instance, id, title, isBadged, tab, and trailing content if used.
        // The tab of the first model is used, as the Saved tab never shows a page of the pager.
        HomeTabModelConstructorFingerprint.classDef.addPatchInterface(
            EXTENSION_TAB_FACTORY_INTERFACE,
            "patch_createSavedTab",
            """
                new-instance v0, ${tabModelConstructor.definingClass}
                const-string v1, "morphe_saved"
                move-object v2, p1
                const/4 v3, 0x0
                iget-object v4, p0, $tabField
                $setNoTrailingContent
                invoke-direct/range { v0 .. v${tabModelConstructor.parameterTypes.size} }, $tabModelConstructor
                return-object v0
            """
        )

        // endregion

        // region Tab bar

        // Only the tab bar shows the Saved tab. The pager keeps the original list of feed pages.
        HomeTabBarContentFingerprint.method.addInstructions(
            0,
            """
                move-object/from16 t0, p0
                move-object/from16 t1, p2
                invoke-static/range { t0 .. t1 }, $EXTENSION_CLASS->updateTabBar(Ljava/util/List;Lkotlin/jvm/functions/Function1;)$EXTENSION_TAB_BAR_CLASS
                move-result-object t0
                if-eqz t0, :original_tabs
                invoke-virtual/range { t0 .. t0 }, $EXTENSION_TAB_BAR_CLASS->onClick()Lkotlin/jvm/functions/Function1;
                move-result-object p2
                invoke-virtual/range { t0 .. t0 }, $EXTENSION_TAB_BAR_CLASS->tabs()Ljava/util/List;
                move-result-object t0
                invoke-static/range { t0 .. t0 }, $convertTabListMethod
                move-result-object p0
                :original_tabs
                nop
            """
        )

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}
