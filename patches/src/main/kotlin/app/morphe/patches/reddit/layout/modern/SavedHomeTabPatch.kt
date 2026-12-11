/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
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

internal const val SAVED_HOME_TAB_EXTENSION_CLASS = "Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch;"
private const val TAB_FACTORY = $$"Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch$TabFactory;"
private const val TAB_BAR = $$"Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch$TabBar;"
private const val SESSION_PROVIDER = $$"Lapp/morphe/extension/reddit/patches/SavedHomeTabPatch$SessionProvider;"
private const val SESSION = "Lcom/reddit/session/Session;"
private const val SESSION_MODE = "Lcom/reddit/session/mode/common/SessionMode;"
private const val PROFILE_DESTINATION = "Lcom/reddit/profile/navigation/UserProfileDestination;"
private const val FUNCTION_1 = "Lkotlin/jvm/functions/Function1;"
private const val LIST = "Ljava/util/List;"

@Suppress("unused")
val savedHomeTabPatch = patch(
    name = "Saved tab in Home",
    description = "Adds an option to open your saved posts from the Home feed tab bar. " +
            "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)
    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Saved tab in Home' requires Reddit 2026.40.0 or newer"
            )
        }

        val homeScreen = HomeTabClickFingerprint.instructionMatches[1].fieldReference
        val session = mutableClassDefBy(homeScreen.type).fields.single { it.type == SESSION }
        HomeTabClickFingerprint.classDef.addPatchInterface(
            SESSION_PROVIDER,
            "patch_getSignedInUsername",
            """
                iget-object v0, p0, $homeScreen
                iget-object v0, v0, $session
                if-eqz v0, :signed_out
                invoke-interface { v0 }, $SESSION->getMode()$SESSION_MODE
                move-result-object v1
                sget-object v2, $SESSION_MODE->LOGGED_IN:$SESSION_MODE
                if-ne v1, v2, :signed_out
                invoke-interface { v0 }, $SESSION->getUsername()Ljava/lang/String;
                move-result-object v0
                return-object v0
                :signed_out
                const/4 v0, 0x0
                return-object v0
            """
        )

        val convertList = HomeTabListConversionFingerprint.instructionMatches[1].methodReference
        val constructor = HomeTabModelConstructorFingerprint.originalMethod
        val tab = HomeTabModelConstructorFingerprint.instructionMatches.first().fieldReference
        val hasSupportedSorts = constructor.parameterTypes.size == 5

        HomeTabModelConstructorFingerprint.classDef.addPatchInterface(
            TAB_FACTORY,
            "patch_createSavedTab",
            """
                new-instance v0, ${constructor.definingClass}
                const-string v1, "morphe_saved"
                move-object v2, p1
                const/4 v3, 0x0
                iget-object v4, p0, $tab
                ${if (hasSupportedSorts) """
                    invoke-static { }, Ljava/util/Collections;->emptyList()Ljava/util/List;
                    move-result-object v5
                    invoke-static { v5 }, $convertList
                    move-result-object v5
                """ else ""}
                invoke-direct/range { v0 .. v${constructor.parameterTypes.size} }, $constructor
                return-object v0
            """
        )

        // The bar displays the shortcut. The pager keeps its original list of feed pages.
        HomeTabBarContentFingerprint.method.addInstructions(
            0,
            """
                move-object/from16 t0, p0
                move-object/from16 t1, p2
                invoke-static/range { t0 .. t1 }, $SAVED_HOME_TAB_EXTENSION_CLASS->updateTabBar($LIST$FUNCTION_1)$TAB_BAR
                move-result-object t0
                if-eqz t0, :original_tabs
                invoke-virtual/range { t0 .. t0 }, $TAB_BAR->onClick()$FUNCTION_1
                move-result-object p2
                invoke-virtual/range { t0 .. t0 }, $TAB_BAR->tabs()$LIST
                move-result-object t0
                invoke-static/range { t0 .. t0 }, $convertList
                move-result-object p0
                :original_tabs
                nop
            """
        )

        val createSavedScreen = createProfileScreenInstructions(
            screenRegister = "t1",
            usernameRegister = "t2",
            destinationRegister = "t3",
            nullRegister = "t4"
        )
        val pushProfileScreen = ProfileScreenNavigatorFingerprint.instructionMatches[2].methodReference
        OpenSavedProfileFingerprint.method.addInstructions(
            0,
            """
                move-object/from16 t0, p0
                move-object/from16 t2, p1
                sget-object t3, $PROFILE_DESTINATION->SAVED:$PROFILE_DESTINATION
                $createSavedScreen
                const/4 t2, 0x0
                invoke-static/range { t0 .. t2 }, $pushProfileScreen
            """
        )

        setExtensionIsPatchIncluded(SAVED_HOME_TAB_EXTENSION_CLASS)
    }
}
