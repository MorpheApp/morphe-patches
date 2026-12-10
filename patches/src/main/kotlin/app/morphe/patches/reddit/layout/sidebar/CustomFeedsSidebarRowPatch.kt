/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.sidebar

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.returnEarly
import app.morphe.patches.reddit.layout.navigation.HomeTopBarAccountSlotFingerprint
import app.morphe.patches.reddit.layout.navigation.customFeedsListPatch
import app.morphe.patches.reddit.misc.compose.ModifierCompanionFingerprint
import app.morphe.patches.reddit.misc.settings.IconComposableFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch;"

private const val EXTENSION_PRESENTER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/CustomFeedsSidebarRowPatch$SidebarPresenterInterface;"

private const val ICON_ENUM_CLASS = "Lcom/reddit/ui/compose/icons/IconEnum;"

private const val PROFILE_VERIFICATION_STATUS_CLASS = "Lcom/reddit/useridentity/ProfileVerificationStatus;"

/**
 * Compose group key of the Create button in the section header.
 */
private const val CREATE_BUTTON_GROUP_KEY = 0x62310000

@Suppress("unused")
val customFeedsSidebarRowPatch = patch(
    name = "Custom Feeds sidebar row",
    description = "Adds an option to show Custom Feeds as its own row above Favorites in the sidebar. " +
            "With Reddit 2026.40.0 and newer, it is a collapsible section with a row for each of your custom feeds."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, sidebarPresenterPatch, customFeedsListPatch)

    execute {
        // Replace both List.add() calls of the row.
        CustomFeedsCommunitiesFingerprint.let {
            it.method.apply {
                listOf(it.instructionMatches[1], it.instructionMatches[3]).forEach { match ->
                    val (listRegister, rowRegister) = match.getInstruction<Instruction>().registersUsed

                    replaceInstruction(
                        match.index,
                        "invoke-static { v$listRegister, v$rowRegister }, " +
                                "$EXTENSION_CLASS->addCommunitiesRow(Ljava/util/List;Ljava/lang/Object;)V"
                    )
                }
            }
        }

        CustomFeedsFavoritesFingerprint.let {
            val rowFieldMatch = it.instructionMatches.first()

            // Add an interface to allow extension code to get the obfuscated row field.
            it.classDef.addPatchInterface(
                EXTENSION_PRESENTER_INTERFACE,
                "patch_getCustomFeedsRow",
                rowFieldMatch.fieldReference
            )

            it.method.apply {
                val presenterRegister = rowFieldMatch.getInstruction<TwoRegisterInstruction>().registerB
                val sectionMatch = it.instructionMatches.last()
                val listParameter = CommunityDrawerBuilderFingerprint.originalMethod
                    .parameterTypes.indexOf("Ljava/util/List;")
                val listRegister = sectionMatch.getInstruction<Instruction>().registersUsed[listParameter]

                // Older app versions have no free 4-bit register here,
                // so the extension gets the row from the presenter.
                addInstruction(
                    sectionMatch.index,
                    "invoke-static { v$listRegister, v$presenterRegister }, " +
                            "$EXTENSION_CLASS->addStandaloneRow(Ljava/util/List;$EXTENSION_PRESENTER_INTERFACE)V"
                )
            }
        }

        // region Section

        if (is_2026_40_0_or_greater) {
            addSectionRows()
            hookItemClick()
            addCreateButton()

            SectionIncludedFingerprint.method.returnEarly(true)
        } else {
            // The section is not added and the sidebar is never rebuilt,
            // but the class must implement every method of the interface.
            CustomFeedsFavoritesFingerprint.classDef.addPatchInterface(
                EXTENSION_PRESENTER_INTERFACE,
                "patch_rebuildSidebar",
                "return-void"
            )
        }

        // endregion

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

/**
 * Implements the extension placeholders that create the header, divider and feed rows of the section.
 */
private fun addSectionRows() {
    // The section type is a new instance of the enum, so its constructor must be accessible.
    HeaderItemConstructorFingerprint.method.apply {
        accessFlags = accessFlags and AccessFlags.PRIVATE.value.inv() or AccessFlags.PUBLIC.value
    }

    val headerConstructor = HeaderItemUiModelConstructorFingerprint.originalMethod
    val dividerType = DividerItemUiModelToStringFingerprint.originalClassDef.type
    val dividerConstructor = DividerItemUiModelConstructorFingerprint.instructionMatches.last().methodReference
    val rowConstructor = SubredditItemUiModelConstructorFingerprint.originalMethod
    // Older versions have a default arguments flags parameter. No argument uses its default.
    val hasDefaultsParameter = rowConstructor.parameterTypes.size > subredditItemUiModelParameters.size
    val lastRowRegister = if (hasDefaultsParameter) 14 else 13

    mutableClassDefBy(EXTENSION_CLASS).apply {
        // Parameters: title resource id.
        // The ordinal is the one of the first section, so code that switches on
        // the section type stays in bounds.
        implementPlaceholder(
            "newHeaderItem",
            """
                new-instance v0, $HEADER_ITEM_CLASS
                const-string v1, "MORPHE_CUSTOM_FEEDS"
                const/4 v2, 0x0
                const-string v3, "morphe_custom_feeds"
                invoke-direct { v0, v1, v2, v3, p0 }, ${HeaderItemConstructorFingerprint.originalMethod}
                return-object v0
            """
        )

        // Parameters: unique id, section type, is collapsed.
        implementPlaceholder(
            "newHeader",
            """
                new-instance v0, ${headerConstructor.definingClass}
                move-wide v1, p0
                move-object v3, p2
                check-cast v3, $HEADER_ITEM_CLASS
                move v4, p3
                const/4 v5, 0x0
                const/4 v6, 0x0
                invoke-direct/range { v0 .. v6 }, $headerConstructor
                return-object v0
            """
        )

        implementPlaceholder(
            "newDivider",
            """
                new-instance v0, $dividerType
                invoke-direct { v0 }, $dividerConstructor
                return-object v0
            """
        )

        // Parameters: unique id, name, feed path, icon url or null.
        // The row uses the name as display name and the path as id.
        implementPlaceholder(
            "newFeedRow",
            """
                move-object/from16 v4, p4
                if-eqz v4, :default_icon
                new-instance v3, $SUBREDDIT_ICON_URL_CLASS
                const/4 v0, 0x0
                invoke-direct { v3, v0, v4 }, ${SubredditIconUrlConstructorFingerprint.originalMethod}
                goto :create_row
                :default_icon
                new-instance v3, $SUBREDDIT_ICON_DEFAULT_CLASS
                const/4 v0, 0x0
                const/4 v1, 0x0
                invoke-direct { v3, v0, v1 }, ${SubredditIconDefaultConstructorFingerprint.originalMethod}
                :create_row
                new-instance v0, ${rowConstructor.definingClass}
                move-wide/from16 v1, p0
                move-object/from16 v4, p2
                move-object/from16 v5, p2
                move-object/from16 v6, p3
                move-object/from16 v7, p3
                const/4 v8, 0x0
                const/4 v9, 0x0
                const/4 v10, 0x0
                sget-object v11, $PROFILE_VERIFICATION_STATUS_CLASS->NOT_VERIFIED:$PROFILE_VERIFICATION_STATUS_CLASS
                move-object/from16 v12, p2
                const/4 v13, 0x0
                ${if (hasDefaultsParameter) "const/4 v14, 0x0" else ""}
                invoke-direct/range { v0 .. v$lastRowRegister }, $rowConstructor
                return-object v0
            """
        )
    }
}

/**
 * Handles clicks of the section rows before the app handles them.
 */
private fun hookItemClick() {
    // Rebuilds the sidebar list after the section is collapsed or expanded.
    CommunityDrawerBuildListFingerprint.classDef.addPatchInterface(
        EXTENSION_PRESENTER_INTERFACE,
        "patch_rebuildSidebar",
        CommunityDrawerBuildListFingerprint.originalMethod
    )

    CommunityDrawerItemClickedFingerprint.let {
        it.clearMatch() // Other patches change this method.
        val itemMatch = it.instructionMatches[1]
        val itemRegister = itemMatch.instruction.registersUsed[0]

        it.method.addInstructions(
            itemMatch.index + 1,
            """
                move-object/from16 t0, p0
                invoke-static { t0, v$itemRegister }, $EXTENSION_CLASS->onItemClick(${EXTENSION_PRESENTER_INTERFACE}Ljava/lang/Object;)Z
                move-result t0
                if-eqz t0, :ignore
                return-void
                :ignore
                nop
            """
        )
    }
}

/**
 * Draws a Create custom feed button in the header of the section.
 */
private fun addCreateButton() {
    val iconComposable = IconComposableFingerprint.originalMethod
    val iconParameters = iconComposable.parameterTypes
    val emptyModifierField = ModifierCompanionFingerprint.instructionMatches[0].fieldReference
    val plainStyleField = HomeTopBarAccountSlotFingerprint.instructionMatches[2].fieldReference
    val buttonMethod = HomeTopBarAccountSlotFingerprint.instructionMatches.last().methodReference
    val navigatorMethod = CreateCustomFeedNavigatorFingerprint.instructionMatches.last().methodReference

    mutableClassDefBy(EXTENSION_CLASS).apply {
        // Parameters: composer, content description.
        // Draws the Add icon of the current icon style. 0x18 uses the default tint,
        // so the icon has the content color of the button.
        implementPlaceholder(
            "drawAddIcon",
            """
                sget-object v0, $ICON_ENUM_CLASS->Add:$ICON_ENUM_CLASS
                invoke-virtual { v0 }, $ICON_ENUM_CLASS->getIcon()Lkotlin/jvm/functions/Function2;
                move-result-object v0
                const/4 v1, 0x0
                invoke-static { v1 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
                move-result-object v1
                invoke-interface { v0, p0, v1 }, Lkotlin/jvm/functions/Function2;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
                move-result-object v0
                check-cast v0, ${iconParameters[0]}
                move-object v1, p1
                sget-object v2, $emptyModifierField
                check-cast v2, ${iconParameters[2]}
                const-wide/16 v3, 0x0
                const/4 v5, 0x0
                move-object v6, p0
                check-cast v6, ${iconParameters[5]}
                const/4 v7, 0x0
                const/16 v8, 0x18
                invoke-static/range { v0 .. v8 }, $iconComposable
                return-void
            """
        )

        // Parameters: click handler, composer.
        // Icon-only Plain style XSmall button. 0x19f0 are the Compose default flags
        // for the arguments not passed here.
        implementPlaceholder(
            "drawAddButton",
            """
                move-object/from16 v0, p0
                sget-object v1, $emptyModifierField
                const/4 v2, 0x0
                invoke-static { }, $EXTENSION_CLASS->getAddIcon()Lkotlin/jvm/functions/Function2;
                move-result-object v3
                const/4 v4, 0x0
                const/4 v5, 0x0
                const/4 v6, 0x0
                const/4 v7, 0x0
                const/4 v8, 0x0
                sget-object v9, $plainStyleField
                sget-object v10, Lcom/reddit/ui/compose/ds/ButtonSize;->XSmall:Lcom/reddit/ui/compose/ds/ButtonSize;
                const/4 v11, 0x0
                const/4 v12, 0x0
                move-object/from16 v13, p1
                check-cast v13, ${buttonMethod.parameterTypes[13]}
                const/4 v14, 0x0
                const/4 v15, 0x0
                const/16 v16, 0x19f0
                invoke-static/range { v0 .. v16 }, $buttonMethod
                return-void
            """
        )

        // Parameters: context.
        implementPlaceholder(
            "openCreateScreen",
            """
                new-instance v0, $CREATE_CUSTOM_FEED_SCREEN_CLASS
                invoke-direct { v0 }, $CREATE_CUSTOM_FEED_SCREEN_CLASS-><init>()V
                const/4 v1, 0x0
                invoke-static { p0, v0, v1 }, $navigatorMethod
                return-void
            """
        )
    }

    SidebarSectionHeaderFingerprint.let {
        val startGroup = it.instructionMatches[3].methodReference
        val endGroup = it.instructionMatches[4].methodReference
        val iconMatch = it.instructionMatches.last()
        // Icon, content description, modifier, tint (2 registers), ?, composer.
        val composerRegister = iconMatch.instruction.registersUsed[6]

        // Before the expand or collapse icon, so the button is drawn left of it.
        it.method.addInstructions(
            iconMatch.index,
            """
                const t0, $CREATE_BUTTON_GROUP_KEY
                invoke-virtual { v$composerRegister, t0 }, $startGroup
                move-object/from16 t1, p0
                invoke-static { t1, v$composerRegister }, $EXTENSION_CLASS->drawCreateButton(Ljava/lang/String;Ljava/lang/Object;)V
                const/4 t0, 0x0
                invoke-virtual { v$composerRegister, t0 }, $endGroup
            """
        )
    }
}

/**
 * Replaces an extension placeholder method with smali code. The parameters start at `p0`.
 */
private fun MutableClass.implementPlaceholder(name: String, smali: String) {
    val placeholder = methods.single { it.name == name }
    methods.remove(placeholder)

    addMethod(
        name = placeholder.name,
        accessFlags = AccessFlags.getAccessFlagsForMethod(placeholder.accessFlags).toList(),
        returnType = placeholder.returnType,
        parameters = placeholder.parameterTypes.map { it.toString() },
        smali = smali
    )
}
