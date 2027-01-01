/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.quickbuttons

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.postbuttons.ActionBarActionToStringFingerprint
import app.morphe.patches.reddit.layout.postbuttons.ActionBarButtonFingerprint
import app.morphe.patches.reddit.layout.postbuttons.PostFooterFingerprint
import app.morphe.patches.reddit.misc.compose.composePatch
import app.morphe.patches.reddit.misc.downloads.ShareActionDownloadMediaFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_40_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_42_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_44_0_or_greater
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.util.logging.Logger

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/QuickButtonsPatch;"
private const val EXTENSION_ACTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ActionBarAction;"
private const val EXTENSION_LINK_LOADER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareSheetLinkLoader;"
internal const val EXTENSION_SHARE_ACTION_HANDLER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareActionHandler;"
private const val EXTENSION_VIEW_MODEL_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareSheetViewModel;"
private const val FUNCTION0_TYPE = "Lkotlin/jvm/functions/Function0;"

/** Compose changed bits for the action and icon parameters. */
private const val ACTION_AND_ICON_CHANGED_FLAGS = 0x7e

/**
 * Drawables of the icons of the buttons. The extension has the same names.
 */
private val QUICK_BUTTON_ICONS = listOf(
    "icon_crosspost",
    "icon_share",
    "icon_download",
    "icon_link",
    "icon_duplicate",
    "icon_award",
    "icon_save",
    "icon_notifications",
    "icon_hide"
)

@Suppress("unused")
val quickButtonsPatch = patch(
    name = "Post quick buttons",
    description = "Adds options to choose the two buttons on the right of the bar below posts " +
        "(Repost, Share, Download, Copy link, Copy text, Award, Save, Follow post or Hide), or to hide them. " +
        "This patch works with Reddit 2026.40.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch, composePatch, feedPostMenuPatch)

    execute {
        if (!is_2026_40_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).info(
                "'Post quick buttons' does not work with Reddit 2026.39.0 and earlier"
            )
        }

        addActionBarActionInterface()
        hookActionBar()
        hookActionBarIcons()
        if (!is_2026_44_0_or_greater) hookShareSheetSelection()
        hookShareSheetLinkLoader()
        if (is_2026_42_0_or_greater) hookShareSheetDownload() else hookShareSheetDownloadLegacy()
        hookShareSheetScope()
        hookShareSheetViewModel()
        hideShareSheet()
        hookFeedPostClick()
        hookPostDetail()
        if (is_2026_47_0_or_greater) hookPostActionState()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun addActionBarActionInterface() = ActionBarActionFieldsFingerprint.let {
    val constructor = it.method
    val (contentDescription, label, modifier, enabled, onClick) =
        it.instructionMatches.map { match -> match.fieldReference }
    val longValue = it.instructionMatches.last().fieldReference

    it.classDef.apply {
        addPatchInterface(EXTENSION_ACTION_INTERFACE, "patch_getOnClick", onClick)
        addPatchInterface(EXTENSION_ACTION_INTERFACE, "patch_getContentDescription", contentDescription)

        // No label, enabled, and no defaults.
        addPatchInterface(
            EXTENSION_ACTION_INTERFACE,
            "patch_newAction",
            """
                new-instance v0, ${constructor.definingClass}
                move-object v1, p1
                const/4 v2, 0x0
                iget-object v3, p0, $modifier
                const/4 v4, 0x1
                move-object v5, p2
                check-cast v5, $FUNCTION0_TYPE
                const-wide/16 v6, 0x0
                const/4 v8, 0x0
                invoke-direct/range { v0 .. v8 }, $constructor
                return-object v0
            """
        )

        addPatchInterface(
            EXTENSION_ACTION_INTERFACE,
            "patch_copyWithOnClick",
            """
                new-instance v0, ${constructor.definingClass}
                iget-object v1, p0, $contentDescription
                iget-object v2, p0, $label
                iget-object v3, p0, $modifier
                iget-boolean v4, p0, $enabled
                move-object v5, p1
                check-cast v5, $FUNCTION0_TYPE
                iget-wide v6, p0, $longValue
                const/4 v8, 0x0
                invoke-direct/range { v0 .. v8 }, $constructor
                return-object v0
            """
        )
    }
}

/**
 * Replaces the repost and share buttons of post action bars.
 * Parameters: vote state, comment, modifier, appearance, repost, share, mod, composer, flags.
 */
private fun hookActionBar() {
    val actionType = ActionBarActionToStringFingerprint.originalClassDef.type

    PostFooterFingerprint.instructionMatches.last().getMethodCalled().addInstructions(
        0,
        """
            invoke-static { p4, p5 }, $EXTENSION_CLASS->getFirstButton(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object t0
            invoke-static { p4, p5 }, $EXTENSION_CLASS->getSecondButton(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object p5
            check-cast p5, $actionType
            check-cast t0, $actionType
            move-object/from16 p4, t0
        """
    )
}

/**
 * Replaces the icons of the replaced buttons with the drawable variant selected by the extension.
 * The style is read without a composable call, as this runs before the button starts its restart group.
 */
private fun hookActionBarIcons() = ActionBarButtonFingerprint.let {
    // Parameters: action, icon, appearance, modifier, ..., composer, flags.
    val actionType = it.method.parameterTypes[0].toString()
    val iconType = it.method.parameterTypes[1].toString()
    val composerType = it.method.parameterTypes[7].toString()

    val iconStyleMatches = IconStyleFingerprint.instructionMatches
    val consumeMethod = iconStyleMatches[1].methodReference

    val iconBranches = QUICK_BUTTON_ICONS.withIndex().joinToString("\n") { (index, name) ->
        val outlined = iconFingerprint(name, iconType).instructionMatches.last().fieldReference
        val filled = iconFingerprint("${name}_fill", iconType).instructionMatches.last().fieldReference

        """
            const-string v1, "$name"
            invoke-virtual { v1, p2 }, Ljava/lang/String;->equals(Ljava/lang/Object;)Z
            move-result v1
            if-eqz v1, :next_$index
            if-nez v0, :filled_$index
            sget-object p1, $outlined
            return-object p1
            :filled_$index
            sget-object p1, $filled
            return-object p1
            :next_$index
        """
    }

    // Returns the icon of the given name, or the given icon if there is none.
    val getIconMethod = it.classDef.addMethod(
        name = "patch_getQuickButtonIcon",
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        returnType = iconType,
        parameters = listOf(actionType, iconType, "Ljava/lang/String;", composerType),
        smali = """
            check-cast p3, ${consumeMethod.definingClass}
            sget-object v0, ${iconStyleMatches[0].fieldReference}
            invoke-virtual { p3, v0 }, $consumeMethod
            move-result-object v0
            sget-object v1, $ICON_STYLE_CLASS->Filled:$ICON_STYLE_CLASS
            invoke-static { p0, v0, v1 }, $EXTENSION_CLASS->useFilledIcon(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z
            move-result v0
            $iconBranches
            return-object p1
        """
    )

    it.method.addInstructions(
        0,
        """
            invoke-static { p0 }, $EXTENSION_CLASS->getIconName(Ljava/lang/Object;)Ljava/lang/String;
            move-result-object t2
            if-eqz t2, :keep_icon
            invoke-static { p0 }, $EXTENSION_CLASS->updateActionDescription(Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object t0
            check-cast t0, $actionType
            move-object/from16 p0, t0
            move-object/from16 t1, p1
            move-object/from16 t3, p7
            invoke-static/range { t0 .. t3 }, $getIconMethod
            move-result-object t0
            move-object/from16 p1, t0
            # Recheck the action description and icon after substituting them.
            move/from16 t0, p8
            and-int/lit8 t0, t0, ${ACTION_AND_ICON_CHANGED_FLAGS.inv()}
            move/from16 p8, t0
            :keep_icon
            nop
        """
    )
}

/**
 * Opens the share sheet that can run the chosen action, if the server flag selects the older one.
 */
private fun hookShareSheetSelection() = ShareSheetSelectionFingerprint.let {
    val flagCheck = it.instructionMatches[1]
    val register = flagCheck.getInstruction<OneRegisterInstruction>().registerA

    it.method.addInstructionsAtControlFlowLabel(
        flagCheck.index,
        """
            invoke-static { v$register }, $EXTENSION_CLASS->useNewShareSheet(Z)Z
            move-result v$register
        """
    )
}

/**
 * Runs the chosen action once the share sheet has loaded its post.
 */
private fun hookShareSheetLinkLoader() = ShareSheetLoadLinkEndFingerprint.let {
    val eventHandlerField = it.instructionMatches.first().fieldReference
    val shareActionHandlerField =
        ShareSheetEventHandlerConstructorFingerprint.instructionMatches.first().fieldReference

    it.classDef.apply {
        addPatchInterface(
            EXTENSION_LINK_LOADER_INTERFACE,
            "patch_getShareActionHandler",
            """
                iget-object v0, p0, $eventHandlerField
                iget-object v0, v0, $shareActionHandlerField
                return-object v0
            """
        )

        addPatchInterface(
            EXTENSION_LINK_LOADER_INTERFACE,
            "patch_getEventHandler",
            eventHandlerField
        )
    }

    it.method.addInstruction(
        it.instructionMatches.last().index,
        "invoke-static { p0 }, $EXTENSION_CLASS->" +
            "onShareSheetLinkLoaded($EXTENSION_LINK_LOADER_INTERFACE)V"
    )
}

private fun hookShareSheetDownload() = ShareActionDownloadMediaFingerprint.let {
    it.classDef.apply {
        addPatchInterface(
            EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
            "patch_launchMediaDownload",
            it.instructionMatches[1].methodReference
        )

        // The share action handler is in the package of the package-private coroutine class.
        val constructor = DownloadMediaConstructorFingerprint.method
        val nullArguments = List(constructor.parameterTypes.size - 1) { "v1" }.joinToString()
        addPatchInterface(
            EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
            "patch_newDownloadMedia",
            """
                new-instance v0, ${constructor.definingClass}
                const/4 v1, 0x0
                invoke-direct { v0, p0, $nullArguments }, $constructor
                return-object v0
            """
        )
    }
}

/**
 * Before 2026.42.0 the download is launched by the method that handles the share sheet actions,
 * so the Download action is run. Its path does not use the share trigger or the continuation.
 */
private fun hookShareSheetDownloadLegacy() = ShareActionDownloadMediaLegacyFingerprint.let {
    hookDownloadPermissionLegacy()
    val handleAction = it.method
    val downloadAction = ShareDownloadActionFingerprint.instructionMatches.first().fieldReference

    it.classDef.apply {
        addPatchInterface(
            EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
            "patch_newDownloadMedia",
            downloadAction
        )

        addPatchInterface(
            EXTENSION_SHARE_ACTION_HANDLER_INTERFACE,
            "patch_launchMediaDownload",
            """
                check-cast p1, ${handleAction.parameterTypes[0]}
                const/4 v0, 0x0
                invoke-virtual { p0, p1, v0, v0 }, $handleAction
                return-void
            """
        )
    }
}

private fun hookShareSheetViewModel() {
    val copyLinkIdField = CopyLinkItemIdFingerprint.instructionMatches[2].fieldReference
    val copyTextIdField = CopyTextItemIdFingerprint.instructionMatches[2].fieldReference
    val awardIdField = AwardItemIdFingerprint.instructionMatches[2].fieldReference
    val clickEventType = ActionItemClickedToStringFingerprint.classDef.type

    val shareActionHandlerField =
        ShareSheetEventHandlerConstructorFingerprint.instructionMatches.first().fieldReference
    val argsField = ShareActionHandlerScopeConstructorFingerprint.instructionMatches.first().fieldReference
    val dataField = ShareSheetArgsToStringFingerprint.instructionMatches.last().fieldReference
    val postIdField = ShareablePostDataToStringFingerprint.instructionMatches.last().fieldReference

    ShareSheetViewModelConstructorFingerprint.let {
        val eventHandlerField = it.instructionMatches.first().fieldReference

        it.classDef.apply {
            addPatchInterface(
                EXTENSION_VIEW_MODEL_INTERFACE,
                "patch_start",
                CompositionViewModelStateFingerprint.originalMethod
            )

            addPatchInterface(
                EXTENSION_VIEW_MODEL_INTERFACE,
                "patch_getEventHandler",
                eventHandlerField
            )

            addPatchInterface(
                EXTENSION_VIEW_MODEL_INTERFACE,
                "patch_getPostId",
                """
                    iget-object v0, p0, $eventHandlerField
                    iget-object v0, v0, $shareActionHandlerField
                    iget-object v0, v0, $argsField
                    iget-object v0, v0, $dataField
                    instance-of v1, v0, ${postIdField.definingClass}
                    if-eqz v1, :not_post
                    check-cast v0, ${postIdField.definingClass}
                    iget-object v0, v0, $postIdField
                    return-object v0
                    :not_post
                    const/4 v0, 0x0
                    return-object v0
                """
            )

            fun addIdGetter(name: String, field: FieldReference) = addPatchInterface(
                EXTENSION_VIEW_MODEL_INTERFACE,
                name,
                """
                    sget-object v0, $field
                    invoke-virtual { v0 }, Ljava/lang/Object;->hashCode()I
                    move-result v0
                    return v0
                """
            )

            addIdGetter("patch_getCopyLinkId", copyLinkIdField)
            addIdGetter("patch_getCopyTextId", copyTextIdField)
            addIdGetter("patch_getAwardId", awardIdField)

            addPatchInterface(
                EXTENSION_VIEW_MODEL_INTERFACE,
                "patch_clickItem",
                buildClickItemSmali(clickEventType)
            )
        }
    }
}

/**
 * Sends the event of a click of a share sheet item. The item only needs its id (the first int)
 * and its title (the first string), and the parameters of its constructor differ between versions.
 */
private fun buildClickItemSmali(clickEventType: String): String {
    val actionItemCtor = ActionItemConstructorFingerprint.method
    var reg = 1
    var setFirstInt = false
    var setFirstString = false
    val setupLines = buildList {
        for (rawType in actionItemCtor.parameterTypes) {
            val type = rawType.toString()
            when (type) {
                "I" if !setFirstInt -> {
                    add("move/from16 v$reg, p1")
                    setFirstInt = true
                }
                "Ljava/lang/String;" if !setFirstString -> {
                    add("move-object/from16 v$reg, p2")
                    setFirstString = true
                }
                "J", "D" -> add("const-wide/16 v$reg, 0x0")
                else -> add("const/16 v$reg, 0x0")
            }
            reg += if (type == "J" || type == "D") 2 else 1
        }
    }.joinToString("\n")
    val lastReg = reg - 1

    return """
        new-instance v0, Lcom/reddit/sharing/actions/ActionItem;
        $setupLines
        invoke-direct/range { v0 .. v$lastReg }, $actionItemCtor
        new-instance v1, $clickEventType
        invoke-direct { v1, v0 }, $clickEventType-><init>(Lcom/reddit/sharing/actions/ActionItem;)V
        move-object/from16 v0, p0
        invoke-virtual { v0, v1 }, Lcom/reddit/screen/presentation/CompositionViewModel;->onEvent(Ljava/lang/Object;)V
        return-void
    """
}
