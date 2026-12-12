/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5693
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.post

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.reddit.layout.flair.ClassicPostElementToStringFingerprint
import app.morphe.patches.reddit.misc.version.is_2026_50_0_or_greater
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

/**
 * Icon of a post header in the feeds, which shows the subreddit icon or the avatar of the user.
 * Parameters: image shape, background color, image url, on click, size, and more.
 * The parameters after these differ between app versions.
 */
internal object PostHeaderIconFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/mediametrics/analytics/MediaPlacement;",
            name = "SNOOVATAR"
        ),
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            definingClass = "Lcom/reddit/imagecomponent/avatar/api/AvatarPlacement;",
            name = "USER_IMAGE"
        )
    )
)

private val headerIconCallFilter
    get() = methodCall(reference = { PostHeaderIconFingerprint.originalMethod })

/**
 * Header of a post in the feeds with the card view. It shows the icon in one of two branches.
 */
internal object PostHeaderFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        string("post_subreddit_icon"),
        headerIconCallFilter,
        string("post_subreddit_icon"),
        headerIconCallFilter
    )
)

/**
 * Header of a post in the feeds with the compact view.
 */
internal object CompactPostHeaderIconFingerprint : Fingerprint(
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        string("post_classic_subreddit_icon"),
        headerIconCallFilter
    )
)

/**
 * toString of the data of a post header in the feeds with the card view.
 */
internal object MetadataHeaderElementToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("MetadataHeaderElement(linkId=")
    )
)

/**
 * Label of a post header in the feeds with the card view: the subreddit name,
 * or the username in feeds that show the author, such as a subreddit feed.
 * The username is created after removing its prefix.
 */
internal object MetadataHeaderElementLabelFingerprint : Fingerprint(
    classFingerprint = MetadataHeaderElementToStringFingerprint,
    parameters = listOf(),
    filters = listOf(
        // Checks if the label is the author.
        methodCall(
            parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;"),
            returnType = "Z",
            opcode = Opcode.INVOKE_STATIC
        ),
        // Removes the username prefix.
        methodCall(
            parameters = listOf("Ljava/lang/String;"),
            returnType = "Ljava/lang/String;",
            opcode = Opcode.INVOKE_STATIC,
            location = MatchAfterWithin(8)
        ),
        // Username label.
        methodCall(
            name = "<init>",
            parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;"),
            returnType = "V",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Header of a post in the feeds with the compact view, which shows the subreddit name,
 * or the username in feeds that show the author, such as a subreddit feed.
 * Parameters: post data, feed context, whether the post age is shown, feed type, and more.
 * The parameters after these differ between app versions.
 */
internal object CompactPostHeaderFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        // A value of the post data.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { ClassicPostElementToStringFingerprint.originalClassDef.type }
        ),
        // Label, created with the text of the subreddit name or username.
        methodCall(
            definingClass = { MetadataHeaderElementLabelFingerprint.originalMethod.returnType },
            name = "<init>",
            parameters = listOf("Ljava/lang/String;"),
            returnType = "V"
        ),
        // If the post age is shown.
        opcode(Opcode.IF_EQZ, location = MatchAfterWithin(5))
    )
)

/**
 * If the posts of a feed show their header with another layout (credit bar), which 2026.47.0+
 * uses for some feeds, such as subreddit feeds.
 * Parameters: feed type, credit bar disabled, and more. It returns false if the second
 * parameter is true.
 */
internal object CreditBarHeaderEnabledFingerprint : Fingerprint(
    isStatic = true,
    returnType = "Z",
    parameters = {
        if (is_2026_50_0_or_greater) {
            listOf("Lcom/reddit/feeds/data/FeedType;", "Z", "L", "L", "L", "L")
        } else {
            listOf("Lcom/reddit/feeds/data/FeedType;", "Z", "L", "L")
        }
    },
    filters = listOf(
        methodCall(
            parameters = listOf("Lcom/reddit/feeds/data/FeedType;"),
            returnType = "Lcom/reddit/feeds/impl/ui/converters/FeedCreditBarSurface;"
        )
    )
)

/**
 * Header of a post in the feeds with the compact view: the label, the post age and more,
 * and the menu button. The first parameter is the label.
 */
internal object CompactPostHeaderRowFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        // Text of the label.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { MetadataHeaderElementLabelFingerprint.originalMethod.returnType },
            type = "Ljava/lang/String;"
        ),
        string("post_classic_header")
    )
)

/**
 * Website of a link post in the header of a post in the feeds with the compact view,
 * after a separator. Parameters: scope, website, and more.
 */
internal object CompactPostHeaderWebsiteFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    filters = listOf(
        string("post_classic_domain"),
        // The separator before the website.
        methodCall(
            returnType = "V",
            opcodes = listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE),
            location = MatchBeforeWithin(20)
        )
    )
)

/**
 * Content of the header of a post in the feeds with the compact view: the label, the post age,
 * the website of link posts and more.
 */
internal object CompactPostHeaderContentFingerprint : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        // Label of the header.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { MetadataHeaderElementLabelFingerprint.originalMethod.returnType }
        ),
        methodCall(reference = { CompactPostHeaderWebsiteFingerprint.originalMethod })
    )
)

/**
 * toString of the data of a post header in the feeds, which shows the mod and admin badges
 * of the author.
 */
internal class ModRoleIndicatorsToStringFingerprint(toStringFingerprint: Fingerprint) : Fingerprint(
    classFingerprint = toStringFingerprint,
    name = "toString",
    filters = listOf(
        string(", modRoleIndicators="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
            location = MatchAfterWithin(10)
        )
    )
)

/**
 * Constructor of the data of a post header in the feeds, which sets the mod and admin badges
 * of the author.
 */
internal class ModRoleIndicatorsConstructorFingerprint(badgesField: FieldReference) : Fingerprint(
    definingClass = badgesField.definingClass,
    name = "<init>",
    filters = listOf(
        fieldAccess(badgesField, Opcode.IPUT_OBJECT)
    )
)
