/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6900
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.post

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.flair.ClassicPostElementToStringFingerprint
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

private fun appendFilter(type: String) = methodCall(
    definingClass = "Ljava/lang/StringBuilder;",
    name = "append",
    parameters = listOf(type),
    location = MatchAfterImmediately()
)

private fun booleanFieldFilter(maxDistance: Int) = fieldAccess(
    opcode = Opcode.IGET_BOOLEAN,
    definingClass = "this",
    location = MatchAfterWithin(maxDistance)
)

/**
 * toString of the data of a post header in the feeds with the card view, which shows if
 * the menu button is hidden.
 */
internal object MetadataHeaderElementHideMenuButtonFingerprint : Fingerprint(
    classFingerprint = MetadataHeaderElementToStringFingerprint,
    name = "toString",
    filters = listOf(
        string(", shouldHideOverflowButton="),
        appendFilter("Ljava/lang/String;"),
        // If the menu button is hidden.
        booleanFieldFilter(1),
        appendFilter("Z")
    )
)

/**
 * toString of the data of a post in the feeds with the compact view, which shows if
 * the menu button is hidden.
 *
 * The app appends the values of two fields and the names after them with one call, so the name
 * before a field does not tell which field it is. The filters match everything that is appended
 * from the name of the field before it, so another field can not match if the app changes this.
 */
internal object ClassicPostElementHideMenuButtonFingerprint : Fingerprint(
    classFingerprint = ClassicPostElementToStringFingerprint,
    name = "toString",
    filters = listOf(
        string(", showTranslation="),
        appendFilter("Ljava/lang/String;"),
        string(", hideOverflow=", location = MatchAfterImmediately()),
        string(", showShimmer=", location = MatchAfterImmediately()),
        // If the translation is shown.
        booleanFieldFilter(1),
        // If the menu button is hidden.
        booleanFieldFilter(1),
        // Appends the first field, the first name, the second field and the second name.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/StringBuilder;", "Z", "Z"),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Same as [ClassicPostElementHideMenuButtonFingerprint], before 2026.47.0.
 */
internal object ClassicPostElementHideMenuButtonLegacyFingerprint : Fingerprint(
    classFingerprint = ClassicPostElementToStringFingerprint,
    name = "toString",
    filters = listOf(
        string(", showTranslation="),
        string(", hideOverflow=", location = MatchAfterImmediately()),
        // If the translation is shown.
        booleanFieldFilter(2),
        // Appends the translated title, the first name, the field and the second name.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(
                "Ljava/lang/StringBuilder;", "Ljava/lang/String;", "Ljava/lang/String;", "Z", "Ljava/lang/String;"
            ),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        string(", showShimmer=", location = MatchAfterImmediately()),
        string(", showIcon=", location = MatchAfterImmediately()),
        // If the menu button is hidden.
        booleanFieldFilter(1)
    )
)

/**
 * Constructor of the data of a post in the feeds, which sets if the menu button is hidden.
 */
internal class HideMenuButtonConstructorFingerprint(hideMenuButtonField: FieldReference) : Fingerprint(
    definingClass = hideMenuButtonField.definingClass,
    name = "<init>",
    filters = listOf(
        fieldAccess(hideMenuButtonField, Opcode.IPUT_BOOLEAN)
    )
)

/**
 * toString of the row above a recommended post in the feeds, which shows the reason
 * for the recommendation.
 */
internal object RecommendationContextToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("RichTextRecommendationContextSection(data=")
    )
)

/**
 * Row above a recommended post in the feeds, which shows the reason for the recommendation
 * and the menu button.
 */
internal object RecommendationContextMenuButtonFingerprint : Fingerprint(
    classFingerprint = RecommendationContextToStringFingerprint,
    returnType = "V",
    filters = listOf(
        string("post_rich_text_overflow"),
        // Menu button.
        methodCall(
            returnType = "V",
            opcode = Opcode.INVOKE_STATIC_RANGE,
            location = MatchAfterWithin(25)
        )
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
 */
internal object CreditBarHeaderPaddingFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/feeds/impl/ui/composables/",
    returnType = "V",
    filters = listOf(
        methodCall(
            definingClass = $$"Lcom/reddit/feeds/ui/composables/FeedPostStyle$HorizontalPadding;",
            returnType = "F"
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
