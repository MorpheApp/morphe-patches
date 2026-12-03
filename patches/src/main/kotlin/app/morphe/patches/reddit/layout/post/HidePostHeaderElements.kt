/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5693
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.post

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import app.morphe.patcher.util.findFreeRegister
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patcher.util.registersUsed
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.reddit.layout.flair.ClassicPostElementToStringFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_47_0_or_greater
import app.morphe.util.setExtensionIsPatchIncluded
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableField

private const val EXTENSION_CLASS =
    "Lapp/morphe/extension/reddit/patches/HidePostHeaderElementsPatch;"

private const val EXTENSION_USERNAME_LABEL_INTERFACE =
    $$"Lapp/morphe/extension/reddit/patches/HidePostHeaderElementsPatch$UsernameLabel;"

/**
 * Hides the username, the user avatar, the subreddit icon and the mod badge in the header of
 * posts in the feeds, and the whole header of posts that show the author, such as in subreddit
 * feeds. Requires Reddit 2026.24.0+.
 */
internal fun hidePostHeaderElements() {
    // Icons: the card view header shows the icon in one of two branches. Its label tells if
    // the icon is the avatar of the author or the subreddit icon. The label parameter is
    // never changed in the method. The compact view header only shows subreddit icons.
    // From the last change to the first, so the indexes stay valid.
    PostHeaderFingerprint.let {
        val hideCardIcon =
            "invoke-static/range { p0 .. p0 }, $EXTENSION_CLASS->hideCardIcon(Ljava/lang/Object;)Z"
        it.hideIconCall(it.instructionMatches[3].index, hideCardIcon)
        it.hideIconCall(it.instructionMatches[1].index, hideCardIcon)
    }
    CompactPostHeaderIconFingerprint.let {
        it.hideIconCall(
            it.instructionMatches.last().index,
            "invoke-static { }, $EXTENSION_CLASS->hideCompactIcon()Z"
        )
    }

    // 2026.47.0+ shows the header of some feeds, such as subreddit feeds, with another
    // layout (credit bar). Use the layout that the hooks above change while any element
    // is hidden.
    if (is_2026_47_0_or_greater) {
        CreditBarHeaderEnabledFingerprint.method.addInstructions(
            0,
            """
                invoke-static/range { p1 .. p1 }, $EXTENSION_CLASS->disableCreditBarHeader(Z)Z
                move-result p1
            """
        )
    }

    // Usernames and their post age, in feeds that show the author instead of the subreddit.
    // The post age is hidden too, as it looks out of place without the username.
    // The whole header of these posts can be hidden too.
    hideCardUsername()
    hideCompactUsername()
    hideCompactHeaderRow()
    hideCompactWebsiteSeparator()

    // Mod and admin badges of the author. The data of every post header in the feeds is created
    // with these constructors, whichever data the app loaded the post from.
    listOf(
        MetadataHeaderElementToStringFingerprint,
        ClassicPostElementToStringFingerprint
    ).forEach(::hideModRoleIndicators)

    setExtensionIsPatchIncluded(EXTENSION_CLASS)
}

/**
 * Removes the mod and admin badges of the author, if the extension hides them, in the constructor
 * of the class of [toStringFingerprint].
 */
private fun hideModRoleIndicators(toStringFingerprint: Fingerprint) {
    // The field that toString shows after the name of the badges.
    val badgesFingerprint = ModRoleIndicatorsToStringFingerprint(toStringFingerprint)

    ModRoleIndicatorsConstructorFingerprint(toStringFingerprint) {
        badgesFingerprint.instructionMatches.last().fieldReference
    }.let {
        val badgesMatch = it.instructionMatches.first()
        val register = badgesMatch.getInstruction<TwoRegisterInstruction>().registerA

        it.method.addInstructionsAtControlFlowLabel(
            badgesMatch.index,
            """
                invoke-static/range { v$register .. v$register }, $EXTENSION_CLASS->getModRoleIndicators(Ljava/util/List;)Ljava/util/List;
                move-result-object v$register
            """
        )
    }
}

/**
 * Hides the separator before the website of link posts in the compact view if the header shows
 * no label before it, as the username is hidden.
 */
private fun hideCompactWebsiteSeparator() {
    // The website is the second parameter of the header row and of the website. The scope
    // before it is not wide, so the website is in p1.
    val websiteType = CompactPostHeaderRowFingerprint.originalMethod.parameterTypes[1].toString()
    CompactPostHeaderWebsiteFingerprint.requireParameter(0, "L")
    CompactPostHeaderWebsiteFingerprint.requireParameter(1, websiteType)

    // Tells the website if it is shown without the separator.
    val hideSeparatorField = "$websiteType->patch_hideSeparator:Z"
    mutableClassDefBy(websiteType).fields.add(
        ImmutableField(
            websiteType,
            "patch_hideSeparator",
            "Z",
            AccessFlags.PUBLIC.value,
            null,
            null,
            null
        ).toMutable()
    )

    // The header content sets it before it shows the website, from the label before it.
    CompactPostHeaderContentFingerprint.let {
        val labelType = MetadataHeaderElementLabelFingerprint.originalMethod.returnType
        val labelField = it.originalClassDef.fields.single { field -> field.type == labelType }
        val labelTextField = CompactPostHeaderRowFingerprint.instructionMatches.first().fieldReference

        it.method.apply {
            val websiteIndex = it.instructionMatches.first().index
            // Parameters: scope, website, and more.
            val websiteRegister = getInstruction(websiteIndex).registersUsed[1]

            addInstructionsAtControlFlowLabel(
                websiteIndex,
                """
                    move-object/from16 t0, p0
                    iget-object t0, t0, ${it.originalClassDef.type}->${labelField.name}:$labelType
                    iget-object t0, t0, $labelTextField
                    invoke-static { t0 }, $EXTENSION_CLASS->hideCompactWebsiteSeparator(Ljava/lang/String;)Z
                    move-result t0
                    move-object/from16 t1, v$websiteRegister
                    iput-boolean t0, t1, $hideSeparatorField
                """
            )
        }
    }

    // The website skips the separator before its tag.
    CompactPostHeaderWebsiteFingerprint.let {
        it.method.apply {
            val separatorIndex = it.instructionMatches.last().index

            addInstructionsAtControlFlowLabel(
                separatorIndex,
                """
                    move-object/from16 t0, p1
                    iget-boolean t0, t0, $hideSeparatorField
                    if-nez t0, :hide_separator
                """,
                ExternalLabel("hide_separator", getInstruction(separatorIndex + 1))
            )
        }
    }
}

/**
 * Skips the call of a header icon at [index] if the extension method that [hideIcon] calls
 * returns true.
 */
private fun Fingerprint.hideIconCall(index: Int, hideIcon: String) {
    method.apply {
        val freeRegister = findFreeRegister(index)

        addInstructionsAtControlFlowLabel(
            index,
            """
                $hideIcon
                move-result v$freeRegister
                if-nez v$freeRegister, :hide_icon
            """,
            ExternalLabel("hide_icon", getInstruction(index + 1))
        )
    }
}

private fun hideCardUsername() {
    // Username label, which is created after removing the username prefix.
    val usernameLabelType = MetadataHeaderElementLabelFingerprint.let {
        it.method.apply {
            val index = it.instructionMatches.last().index
            // Parameters: label, text.
            val textRegister = getInstruction(index).registersUsed[1]

            addInstructionsAtControlFlowLabel(
                index,
                """
                    invoke-static/range { v$textRegister .. v$textRegister }, $EXTENSION_CLASS->getUsernameLabel(Ljava/lang/String;)Ljava/lang/String;
                    move-result-object v$textRegister
                """
            )
        }

        it.instructionMatches.last().methodReference.definingClass
    }

    // Mark the username label, so the extension can tell which header shows the author
    // and which header icon is an avatar.
    mutableClassDefBy(usernameLabelType).interfaces.add(EXTENSION_USERNAME_LABEL_INTERFACE)

    // Header of posts that show the username, and the post age: the header does not show
    // an empty post age. Parameters: label, author label, domain label, details, post age,
    // and more.
    // Changed at the start of the method, after the icon calls, so their indexes stay valid.
    PostHeaderFingerprint.let {
        it.requireParameter(0, MetadataHeaderElementLabelFingerprint.originalMethod.returnType)
        // The changes use the register p4, which is the post age if the parameters before it
        // are not wide.
        (1..3).forEach { index -> it.requireParameter(index, "L") }
        it.requireParameter(4, "Ljava/lang/String;")

        it.method.addInstructions(
            0,
            """
                move-object/from16 t0, p0
                invoke-static { t0 }, $EXTENSION_CLASS->hideCardPostHeader(Ljava/lang/Object;)Z
                move-result t1
                if-eqz t1, :show_header
                return-void
                :show_header
                move-object/from16 t1, p4
                invoke-static { t0, t1 }, $EXTENSION_CLASS->getPostAge(Ljava/lang/Object;Ljava/lang/String;)Ljava/lang/String;
                move-result-object t1
                move-object/16 p4, t1
            """
        )
    }
}

private fun hideCompactHeaderRow() {
    CompactPostHeaderRowFingerprint.let {
        // The first parameter is the label.
        it.requireParameter(0, MetadataHeaderElementLabelFingerprint.originalMethod.returnType)

        it.method.apply {
            val labelTextField = it.instructionMatches.first().fieldReference

            addInstructions(
                0,
                """
                    move-object/from16 t0, p0
                    iget-object t0, t0, $labelTextField
                    invoke-static { t0 }, $EXTENSION_CLASS->hideCompactPostHeader(Ljava/lang/String;)Z
                    move-result t0
                    if-eqz t0, :show_header
                    return-void
                    :show_header
                    nop
                """
            )
        }
    }
}

private fun hideCompactUsername() {
    CompactPostHeaderFingerprint.let {
        it.method.apply {
            val labelIndex = it.instructionMatches[1].index
            // Parameters: label, text.
            val registers = getInstruction(labelIndex).registersUsed
            val textRegister = registers[1]
            // The check after the label of whether the post age is shown. Without it, the post
            // age and the separator before it are not shown.
            val showPostAgeRegister =
                it.instructionMatches[2].getInstruction<OneRegisterInstruction>().registerA

            addInstructionsAtControlFlowLabel(
                labelIndex,
                """
                    invoke-static/range { v$textRegister .. v$textRegister }, $EXTENSION_CLASS->hideCompactLabel(Ljava/lang/String;)Z
                    move-result t0
                    if-eqz t0, :show_label
                    const-string v$textRegister, ""
                    const/16 v$showPostAgeRegister, 0x0
                    :show_label
                    nop
                """
            )
        }
    }
}

/**
 * Fails patching if the parameter at [index] of the matched method does not start with [type],
 * as the changes use the register of that parameter.
 */
private fun Fingerprint.requireParameter(index: Int, type: String) {
    val actualType = originalMethod.parameterTypes.getOrNull(index)?.toString()
    if (actualType?.startsWith(type) != true) {
        throw PatchException("Parameter $index of ${originalMethod.name} is $actualType instead of $type")
    }
}
