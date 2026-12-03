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
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patches.reddit.layout.collapseall.ActionBarActionConstructorFingerprint
import app.morphe.patches.reddit.layout.postbuttons.ActionBarActionToStringFingerprint
import app.morphe.patches.reddit.layout.postbuttons.ActionBarButtonFingerprint
import app.morphe.patches.reddit.layout.postbuttons.PostFooterFingerprint
import app.morphe.patches.reddit.misc.downloadall.ShareActionDownloadMediaFingerprint
import app.morphe.patches.reddit.misc.settings.settingsPatch
import app.morphe.patches.reddit.misc.version.is_2026_45_0_or_greater
import app.morphe.patches.reddit.misc.version.versionCheckPatch
import app.morphe.patches.reddit.shared.Constants.COMPATIBILITY_REDDIT
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import java.util.logging.Logger

internal const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/QuickButtonsPatch;"
private const val EXTENSION_ACTION_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ActionBarAction;"
private const val EXTENSION_LINK_LOADER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareSheetLinkLoader;"
private const val EXTENSION_SHARE_ACTION_HANDLER_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareActionHandler;"
private const val EXTENSION_VIEW_MODEL_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/QuickButtonsPatch$ShareSheetViewModel;"

@Suppress("unused")
val quickButtonsPatch = patch(
    name = "Post quick buttons",
    description = "Adds options to choose the two buttons on the right of the bar below posts " +
        "(Repost, Share, Download, Copy link, Copy text, Award, Save, Follow post or Hide), or to hide them. " +
        "This patch works with Reddit 2026.45.0 and newer."
) {
    compatibleWith(COMPATIBILITY_REDDIT)

    dependsOn(settingsPatch, versionCheckPatch)

    execute {
        if (!is_2026_45_0_or_greater) {
            return@execute Logger.getLogger(this::class.java.name).warning(
                "'Post quick buttons' does not work with Reddit 2026.44.0 and earlier"
            )
        }

        addActionBarActionInterface()
        hookActionBarSlots()
        hookActionBarIcons()
        hookShareSheetLinkLoader()
        hookShareSheetDownload()
        hookShareSheetViewModel()
        hookFeedPostClick()
        hookFeedOverflowSheet()
        hookFeedOverflowItems()
        hookPostDetail()

        setExtensionIsPatchIncluded(EXTENSION_CLASS)
    }
}

private fun addActionBarActionInterface() = ActionBarActionFieldsFingerprint.let {
    val ctor = it.method
    val matches = it.instructionMatches
    val contentDescField = matches[0].fieldReference
    val labelField = matches[1].fieldReference
    val modifierField = matches[2].fieldReference
    val enabledField = matches[3].fieldReference
    val longField = matches[5].fieldReference

    it.classDef.apply {
        addPatchInterface(
            EXTENSION_ACTION_INTERFACE,
            "patch_getOnClick",
            ActionBarActionConstructorFingerprint.instructionMatches.first().fieldReference
        )
        addPatchInterface(EXTENSION_ACTION_INTERFACE, "patch_getContentDescription", contentDescField)
        addPatchInterface(
            EXTENSION_ACTION_INTERFACE,
            "patch_newAction",
            """
                new-instance v0, ${ctor.definingClass}
                move-object v1, p1
                const/4 v2, 0x0
                iget-object v3, p0, $modifierField
                const/4 v4, 0x1
                move-object v5, p2
                check-cast v5, Lkotlin/jvm/functions/Function0;
                const-wide/16 v6, 0x0
                const/4 v8, 0x0
                invoke-direct/range { v0 .. v8 }, $ctor
                return-object v0
            """
        )
        addPatchInterface(
            EXTENSION_ACTION_INTERFACE,
            "patch_copyWithOnClick",
            """
                new-instance v0, ${ctor.definingClass}
                iget-object v1, p0, $contentDescField
                iget-object v2, p0, $labelField
                iget-object v3, p0, $modifierField
                iget-boolean v4, p0, $enabledField
                move-object v5, p1
                check-cast v5, Lkotlin/jvm/functions/Function0;
                iget-wide v6, p0, $longField
                const/4 v8, 0x0
                invoke-direct/range { v0 .. v8 }, $ctor
                return-object v0
            """
        )
    }
}

private fun hookActionBarSlots() {
    // Second slot runs first so it sees the original repost action before slot 1 overwrites p4.
    val actionType = ActionBarActionToStringFingerprint.originalClassDef.type
    PostFooterFingerprint.instructionMatches.last().getMethodCalled().addInstructions(
        0,
        """
            invoke-static/range { p4 .. p5 }, $EXTENSION_CLASS->secondSlot(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object p5
            check-cast p5, $actionType
            invoke-static/range { p4 .. p5 }, $EXTENSION_CLASS->firstSlot(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object p4
            check-cast p4, $actionType
        """
    )
}

private fun hookActionBarIcons() = ActionBarButtonFingerprint.let {
    val iconType = it.method.parameterTypes[1].toString()
    val composerType = it.method.parameterTypes[7].toString()
    val getQuickButtonIconMethod = it.classDef.addMethod(
        name = "patch_getQuickButtonIcon",
        accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.STATIC),
        returnType = iconType,
        parameters = listOf("Ljava/lang/String;", composerType),
        smali = """
            invoke-static { p0 }, Lcom/reddit/ui/compose/icons/IconEnum;->valueOf(Ljava/lang/String;)Lcom/reddit/ui/compose/icons/IconEnum;
            move-result-object v0
            invoke-virtual { v0 }, Lcom/reddit/ui/compose/icons/IconEnum;->getIcon()Lkotlin/jvm/functions/Function2;
            move-result-object v0
            const/4 v1, 0x0
            invoke-static { v1 }, Ljava/lang/Integer;->valueOf(I)Ljava/lang/Integer;
            move-result-object v1
            invoke-interface { v0, p1, v1 }, Lkotlin/jvm/functions/Function2;->invoke(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;
            move-result-object v0
            check-cast v0, $iconType
            return-object v0
        """
    )

    it.method.addInstructions(
        0,
        """
            invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->getIconName(Ljava/lang/Object;)Ljava/lang/String;
            move-result-object t0
            if-eqz t0, :keep_icon
            move-object/from16 t1, p7
            invoke-static { t0, t1 }, $getQuickButtonIconMethod
            move-result-object t0
            move-object/from16 p1, t0
            :keep_icon
            nop
        """
    )
}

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
        "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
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

private fun hookShareSheetViewModel() {
    val copyLinkIdField = CopyLinkItemIdFingerprint.instructionMatches[2].fieldReference
    val copyTextIdField = CopyTextItemIdFingerprint.instructionMatches[2].fieldReference
    val awardIdField = AwardItemIdFingerprint.instructionMatches[2].fieldReference
    val clickEventType = ActionItemClickedToStringFingerprint.classDef.type

    ShareSheetViewModelConstructorFingerprint.let {
        val eventHandlerField = it.instructionMatches.first().fieldReference

        it.classDef.apply {
            addPatchInterface(
                EXTENSION_VIEW_MODEL_INTERFACE,
                "patch_getEventHandler",
                eventHandlerField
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

        it.method.addInstruction(
            it.instructionMatches.last().index,
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->" +
                "onShareSheetViewModel($EXTENSION_VIEW_MODEL_INTERFACE)V"
        )
    }
}

private fun buildClickItemSmali(clickEventType: String): String {
    val actionItemCtor = ActionItemConstructorFingerprint.method
    var reg = 1
    var setFirstInt = false
    var setFirstString = false
    val setupLines = buildList {
        for (rawType in actionItemCtor.parameterTypes) {
            val type = rawType.toString()
            when {
                type == "I" && !setFirstInt -> {
                    add("move/from16 v$reg, p1")
                    setFirstInt = true
                }

                type == "Ljava/lang/String;" && !setFirstString -> {
                    add("move-object/from16 v$reg, p2")
                    setFirstString = true
                }

                type == "J" || type == "D" -> add("const-wide/16 v$reg, 0x0")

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
