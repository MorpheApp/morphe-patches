/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3260
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.layout.flair

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.instanceOf
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

internal object FeedElementProcessorFingerprint : Fingerprint(
    returnType = "Lkotlin/Pair;",
    parameters = listOf(
        "Lcom/reddit/feeds/data/FeedType;",
        "Ljava/util/List;",
        "Ljava/util/List;"
    ),
    filters = listOf(
        methodCall(
            smali = "Lkotlin/Pair;-><init>(Ljava/lang/Object;Ljava/lang/Object;)V"
        )
    )
)

internal object LinkConstructorFingerprint : Fingerprint(
    definingClass = "Lcom/reddit/domain/model/Link;",
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            name = "isBlankAd"
        )
    )
)

internal object PostFlairFeedPresentationModelToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "PostFlairFeedPresentationModel(text=",
        ", richText="
    )
)

internal object PostFlairsElementToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "PostFlairsElement(linkId=",
        ", uniqueId="
    )
)

/**
 * The public link id method of the base class of all feed elements,
 * which is the superclass of [PostFlairsElementToStringFingerprint].
 */
internal object FeedElementGetLinkIdFingerprint : Fingerprint(
    definingClass = { PostFlairsElementToStringFingerprint.originalClassDef.superclass!! },
    name = "getLinkId",
    returnType = { "Ljava/lang/String;" },
    parameters = { emptyList() }
)

internal object PostFlairsSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "PostFlairsSection(feedElement="
    )
)

internal object FeedPostTitleSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "FeedPostTitleSection(data="
    )
)

/**
 * Reddit's mapper that creates a flair element with a single flair from a GraphQL fragment.
 * The feed post mapper creates it the same way, but has no community placeholder strings.
 */
internal object PostFlairsElementMapperFingerprint : Fingerprint(
    returnType = { PostFlairsElementToStringFingerprint.originalClassDef.type },
    strings = listOf(
        "subredditName",
        "subredditId"
    ),
    filters = listOf(
        methodCall(
            definingClass = { PostFlairFeedPresentationModelToStringFingerprint.originalClassDef.type },
            name = "<init>"
        ),
        // Creates a persistent list from an array.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("[Ljava/lang/Object;")
        ),
        newInstance(type = { PostFlairsElementToStringFingerprint.originalClassDef.type }),
        methodCall(
            definingClass = { PostFlairsElementToStringFingerprint.originalClassDef.type },
            name = "<init>"
        )
    )
)

internal object PostPreviewFeedElementToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "PostPreviewFeedElement(linkId=",
        ", uniqueId="
    )
)

internal object PostPreviewFeedElementConstructorFingerprint : Fingerprint(
    classFingerprint = PostPreviewFeedElementToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        // Unique id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        // Promoted.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        // Identifier.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        // Child elements, converted to an immutable list.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/Iterable;")
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)

internal object PostPreviewFeedElementClassicPostFingerprint : Fingerprint(
    classFingerprint = PostPreviewFeedElementToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Classic post element.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { ClassicPostElementToStringFingerprint.originalClassDef.type }
        )
    )
)

/**
 * Kotlin data class copy method with a default value bit mask.
 */
internal object PostPreviewFeedElementCopyFingerprint : Fingerprint(
    definingClass = { PostPreviewFeedElementToStringFingerprint.originalClassDef.type },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = { PostPreviewFeedElementToStringFingerprint.originalClassDef.type },
    filters = listOf(
        // Flairs element default value bit.
        opcode(Opcode.AND_INT_LIT16),
        opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { PostPreviewFeedElementToStringFingerprint.originalClassDef.type },
            type = { PostFlairsElementToStringFingerprint.originalClassDef.type },
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Card layout implementation holding header, optional flairs, and body elements (2026.51.0+).
 */
internal object PostPreviewCardLayoutToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Card(metadataHeaderElement="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        ),
        string(", postFlairsElement="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        ),
        string(", body="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Classic layout implementation wrapping the classic post element (2026.51.0+).
 */
internal object PostPreviewClassicLayoutToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("Classic(classicPostElement="),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterWithin(5)
        )
    )
)

/**
 * Kotlin data class copy method with a default value bit mask (2026.51.0+),
 * matching the layout field read guarded by its default value bit.
 */
internal object PostPreviewFeedElementCopyLayoutFingerprint : Fingerprint(
    definingClass = { PostPreviewFeedElementToStringFingerprint.originalClassDef.type },
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = { PostPreviewFeedElementToStringFingerprint.originalClassDef.type },
    filters = listOf(
        // Layout default value bit.
        opcode(Opcode.AND_INT_LIT16),
        opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { PostPreviewFeedElementToStringFingerprint.originalClassDef.type },
            type = { PostPreviewCardLayoutToStringFingerprint.originalClassDef.interfaces.first() },
            location = MatchAfterImmediately()
        )
    )
)

internal object FeedPostSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "FeedPostSection(linkId=",
        ", sections="
    )
)

internal object FeedPostSectionConstructorFingerprint : Fingerprint(
    classFingerprint = FeedPostSectionToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        // Sections.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        // Unique id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        // Identifier.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)

internal object ClassicPostElementToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "ClassicPostElement(linkId=",
        ", uniqueId="
    )
)

internal object ClassicPostElementConstructorFingerprint : Fingerprint(
    classFingerprint = ClassicPostElementToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Flairs element.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PostFlairsElementToStringFingerprint.originalClassDef.type }
        )
    )
)

internal object ClassicPostSectionToStringFingerprint : Fingerprint(
    name = "toString",
    parameters = listOf(),
    returnType = "Ljava/lang/String;",
    strings = listOf(
        "ClassicPostSection(linkId=",
        ", data="
    )
)

internal object ClassicPostSectionConstructorFingerprint : Fingerprint(
    classFingerprint = ClassicPostSectionToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Classic post element.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { ClassicPostElementToStringFingerprint.originalClassDef.type }
        )
    )
)

internal object FeedPostSectionMapperFingerprint : Fingerprint(
    filters = listOf(
        newInstance(type = { FeedPostSectionToStringFingerprint.classDef }),
        methodCall(
            definingClass = { FeedPostSectionToStringFingerprint.classDef },
            name = "<init>"
        ),
        opcode(Opcode.RETURN_OBJECT, MatchAfterImmediately())
    )
)

/**
 * Selects the feed posts that Reddit loads in full after a feed page is shown.
 * Post previews are never selected. The last check is for the post preview class,
 * or since 2026.46.0 for an obfuscated interface of all post preview classes.
 */
internal object PostsToLoadFingerprint : Fingerprint(
    returnType = "Ljava/util/ArrayList;",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.SGET_OBJECT,
            smali = "Lcom/reddit/common/ThingType;->POST:Lcom/reddit/common/ThingType;"
        ),
        // Branch of the check before the post preview check.
        opcode(Opcode.IF_NEZ),
        opcode(Opcode.INSTANCE_OF, MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, MatchAfterImmediately())
    )
)

/**
 * Selects the feed posts to load before 2026.45.0, where post previews are not selected
 * if a feature flag removes this secondary fetch.
 */
internal object PostsToLoadLegacyFingerprint : Fingerprint(
    returnType = "Ljava/util/ArrayList;",
    parameters = listOf(
        "Ljava/util/List;",
        "Lcom/reddit/feeds/data/FeedType;"
    ),
    filters = listOf(
        instanceOf(type = { PostPreviewFeedElementToStringFingerprint.classDef }),
        opcode(Opcode.IF_EQZ, MatchAfterImmediately()),
        // Secondary fetch removed flag of one group of feed types.
        methodCall(smali = "Ljava/lang/Boolean;->booleanValue()Z"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        opcode(Opcode.GOTO, MatchAfterImmediately()),
        // Secondary fetch removed flag of the other group of feed types.
        methodCall(smali = "Ljava/lang/Boolean;->booleanValue()Z"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, MatchAfterImmediately())
    )
)

internal object PostFlairFeedPresentationModelConstructorFingerprint : Fingerprint(
    classFingerprint = PostFlairFeedPresentationModelToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Text.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        // Rich text.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        // Id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        // Community name.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
)

internal object PostFlairsElementConstructorFingerprint : Fingerprint(
    classFingerprint = PostFlairsElementToStringFingerprint,
    name = "<init>",
    filters = listOf(
        // Link id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        // Unique id.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        // Promoted.
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        // Identifier.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        // Flairs.
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        )
    )
)
