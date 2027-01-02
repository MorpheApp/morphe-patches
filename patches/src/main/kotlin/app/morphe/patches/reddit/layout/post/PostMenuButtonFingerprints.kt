/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6900
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.post

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.flair.ClassicPostElementToStringFingerprint
import com.android.tools.smali.dexlib2.Opcode

/**
 * toString of the data of a post header in the feeds with the card view, which shows if
 * the menu button is hidden.
 */
internal object MetadataHeaderElementHideMenuButtonToStringFingerprint : Fingerprint(
    classFingerprint = MetadataHeaderElementToStringFingerprint,
    name = "toString",
    filters = listOf(
        string(", shouldHideOverflowButton="),
        // If the menu button is hidden.
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Constructor of the data of a post header in the feeds with the card view, which sets if
 * the menu button is hidden.
 */
internal object MetadataHeaderElementHideMenuButtonFingerprint : Fingerprint(
    classFingerprint = MetadataHeaderElementToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // If the menu button is hidden.
        fieldAccess(
            reference = {
                MetadataHeaderElementHideMenuButtonToStringFingerprint
                    .instructionMatches.last().fieldReference
            },
            opcode = Opcode.IPUT_BOOLEAN
        )
    )
)

/**
 * Constructor of the data of a post in the feeds with the compact view, which sets if
 * the menu button is hidden.
 *
 * toString appends several fields with one call, and which ones differs between app versions,
 * so the field is found by the order in which the constructor sets the fields. The distances
 * are too small to skip a field, so this does not match if the app adds one in between.
 */
internal object ClassicPostElementHideMenuButtonFingerprint : Fingerprint(
    classFingerprint = ClassicPostElementToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Mod note label.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/mod/notes/domain/model/NoteLabel;"
        ),
        // Translated title.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterWithin(2)
        ),
        // If the translation is shown.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(2)
        ),
        // If the menu button is hidden.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(2)
        ),
        // If the shimmer is shown.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(2)
        ),
        // If the icon is shown.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterWithin(2)
        ),
        // Translation indicator.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Lcom/reddit/feeds/model/PostTranslationIndicatorState;",
            location = MatchAfterWithin(2)
        )
    )
)

/**
 * Row above a recommended post in the feeds, which shows the reason for the recommendation
 * and the menu button.
 */
internal object RecommendationContextMenuButtonFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        string("post_rich_text_header"),
        // The row of saved comments uses this string too.
        string("post_rich_text_overflow"),
        // Menu button.
        methodCall(returnType = "V", opcode = Opcode.INVOKE_STATIC_RANGE)
    )
)

/**
 * Menu button of a post in the feeds with the card view. It shows an empty space instead
 * if the menu button is hidden.
 */
internal object CardPostMenuButtonFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        string("post_overflow"),
        // Menu button.
        methodCall(returnType = "V", opcode = Opcode.INVOKE_STATIC_RANGE),
        // Modifier.width
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "F"),
            returnType = "L"
        ),
        // Spacer
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("L", "L"),
            returnType = "V",
            location = MatchAfterWithin(4)
        )
    )
)

/**
 * Menu button of a post in the feeds with the compact view. It shows nothing if the menu
 * button is hidden.
 */
internal object CompactPostMenuButtonFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        // If the post has no menu.
        opcode(Opcode.INSTANCE_OF),
        // Modifier
        fieldAccess(opcode = Opcode.SGET_OBJECT, location = MatchAfterWithin(3)),
        opcode(Opcode.IF_NEZ, location = MatchAfterWithin(3)),
        // If the menu button is shown.
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(3)),
        // Composer.consume
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "Ljava/lang/Object;",
            location = MatchAfterWithin(8)
        ),
        string("post_classic_overflow")
    )
)

/**
 * Header of a post in the feeds with the card view and the credit bar layout of 2026.47.0+.
 * The end padding is smaller than the start padding, as the menu button has its own padding.
 * 2026.52.0+ sets the padding in a static helper method.
 */
internal object CreditBarHeaderPaddingFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            smali = "Lcom/reddit/feeds/ui/composables/HeaderStyle;->SingleLine:Lcom/reddit/feeds/ui/composables/HeaderStyle;"
        ),
        methodCall(
            definingClass = $$"Lcom/reddit/feeds/ui/composables/FeedPostStyle$HorizontalPadding;",
            returnType = "F",
            location = MatchAfterWithin(15)
        ),
        literal(4f, location = MatchAfterWithin(15)),
        literal(8f, location = MatchAfterWithin(8)),
        // Modifier.padding, with the modifier and the start, top, end and bottom padding.
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            parameters = listOf("L", "F", "F", "F", "F", "I"),
            returnType = "L",
            location = MatchAfterWithin(20)
        )
    )
)
