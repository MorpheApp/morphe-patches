/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7442
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.reddit.misc.translation

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode

internal const val FUNCTION0_TYPE = "Lkotlin/jvm/functions/Function0;"
private const val POST_STATE_TYPE = "Lcom/reddit/feeds/model/PostTranslationIndicatorState;"
private const val COMMENT_STATE_TYPE = "Lcom/reddit/localization/translations/TranslationIndicatorState;"

internal object MetadataHeaderElementToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("MetadataHeaderElement(linkId="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal object ClassicPostElementToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("ClassicPostElement(linkId="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal object CommentHeaderViewStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("CommentHeaderViewState(commentIdWithKind="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal object PostUnitMetadataToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("PostUnitMetadata(author="),
        string(", linkIdWithKind="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

/**
 * 2026.24.0 appends the url and the id in the same call.
 */
internal object PostUnitMetadataToStringLegacyFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("PostUnitMetadata(author="),
        string(", linkIdWithKind="),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;")
    )
)

internal class PostCardHeaderFingerprint(headerType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "L", "I", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = headerType),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = headerType, type = POST_STATE_TYPE)
    )
)

/**
 * 2026.24.0.
 */
internal class PostCardHeaderLegacyFingerprint(headerType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "Z", "L", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = headerType),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = headerType, type = POST_STATE_TYPE)
    )
)

/**
 * Matches every click handler that holds the model.
 */
internal class ModelClickFingerprint(modelType: String) : Fingerprint(
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    parameters = emptyList(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = modelType)
    )
)

internal object PostIndicatorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(
        POST_STATE_TYPE,
        "L",
        "Z", // If the indicator is static.
        "L",
        "Z",
        "L",
        FUNCTION0_TYPE,
        "L",
        "I",
        "I"
    ),
    filters = listOf(
        methodCall(definingClass = "Ljava/lang/Enum;", name = "ordinal")
    )
)

/**
 * 2026.40.0 and older.
 */
internal object PostIndicatorLegacyFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(POST_STATE_TYPE, "L", "L", "Z", "L", FUNCTION0_TYPE, "L", "I", "I"),
    filters = listOf(
        methodCall(definingClass = "Ljava/lang/Enum;", name = "ordinal")
    )
)

internal object CommentIndicatorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(COMMENT_STATE_TYPE, "L", FUNCTION0_TYPE, "L", "I"),
    filters = listOf(
        fieldAccess(definingClass = COMMENT_STATE_TYPE, name = "ClickableTranslate")
    )
)

// The indicator of an opened post is in the same class as the indicator of a comment.

internal class PostDetailFingerprint(metadataType: String, indicatorClass: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "L", metadataType, "Lkotlin/jvm/functions/Function1;", "L", "Ljava/lang/String;", "L", "L", "Z", "L", "I"
    ),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = metadataType, type = COMMENT_STATE_TYPE),
        methodCall(definingClass = indicatorClass, returnType = "V")
    )
)

/**
 * 2026.24.0.
 */
internal class PostDetailLegacyFingerprint(metadataType: String, indicatorClass: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(
        "L", metadataType, "Lkotlin/jvm/functions/Function1;", "L", "Ljava/lang/String;", "Z", "L", "L", "L", "I"
    ),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = metadataType, type = COMMENT_STATE_TYPE),
        methodCall(definingClass = indicatorClass, returnType = "V")
    )
)

internal object CreditBarTranslateActionToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = listOf(
        string("CreditBarTranslateAction(showOriginal="),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z")
    )
)

internal class CreditBarButtonFingerprint(actionType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(actionType, "Lcom/reddit/ui/compose/ds/ButtonSize;", "L", FUNCTION0_TYPE, "L", "L", "I"),
    filters = listOf(
        string("creditBar_translate")
    )
)

// The cast to Function0 in these credit bar fingerprints is after Compose created or reused the click handler
// of the Translate button, and before the other actions of the credit bar.

internal class CreditBarCardFingerprint(headerType: String, actionType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "L", "L", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = headerType),
        methodCall(returnType = actionType, parameters = emptyList()),
        checkCast(FUNCTION0_TYPE)
    )
)

internal class CreditBarClassicFingerprint(postType: String, actionType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(
        postType, "L", "Z", "Lcom/reddit/feeds/data/FeedType;", "L", "Ljava/lang/String;", "L", "Z", "Z", "L", "L",
        "I", "I"
    ),
    filters = listOf(
        methodCall(returnType = actionType, parameters = emptyList()),
        checkCast(FUNCTION0_TYPE)
    )
)

internal class CreditBarDetailFingerprint(metadataType: String, actionType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(
        metadataType, "L", "Ljava/lang/String;", "Lkotlin/jvm/functions/Function1;", "L", "L", "L", "L", "L", "I"
    ),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = actionType),
        checkCast(FUNCTION0_TYPE)
    )
)

/**
 * 2026.40.0.
 */
internal class CreditBarCardLegacyFingerprint(headerType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf("L", "L", "L", "L", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = headerType),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = headerType, type = POST_STATE_TYPE),
        fieldAccess(definingClass = POST_STATE_TYPE, name = "None"),
        checkCast(FUNCTION0_TYPE)
    )
)

/**
 * 2026.40.0.
 */
internal class CreditBarClassicLegacyFingerprint(postType: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(
        postType, "L", "L", "Ljava/lang/String;", "L", "Z", "Z", "Z", "L", "Z", "L", "I", "I"
    ),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = postType, type = POST_STATE_TYPE),
        fieldAccess(definingClass = POST_STATE_TYPE, name = "None"),
        checkCast(FUNCTION0_TYPE)
    )
)

internal object TranslationHeaderFingerprint : Fingerprint(
    returnType = "Lokhttp3/Request;",
    filters = listOf(
        string("enabled, initiated"),
        string("enabled"),
        string("X-Reddit-Translations"),
        methodCall(definingClass = "Lokhttp3/Request\$Builder;", name = "header")
    )
)
