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

internal const val CLICK = "Lkotlin/jvm/functions/Function0;"
private const val POST = "Lcom/reddit/feeds/model/PostTranslationIndicatorState;"
private const val COMMENT = "Lcom/reddit/localization/translations/TranslationIndicatorState;"

// The first string after each label is the Reddit id, including its kind for comments.
internal class ItemIdFingerprint(label: String, skipUrl: Boolean = false) : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = emptyList(),
    filters = buildList {
        if (label == ", linkIdWithKind=") add(string("PostUnitMetadata(author="))
        add(string(label))
        // In 2026.24.0 the URL and id are appended in the same call.
        if (skipUrl) add(fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"))
        add(fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"))
    }
)

internal class HeaderComponentFingerprint(model: String, legacy: Boolean) : Fingerprint(
    returnType = "V",
    parameters = if (legacy) listOf("L", "Z", "L", "I") else listOf("L", "L", "L", "I", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = model),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = model, type = POST)
    )
)

// Several click handlers capture the same model. Only the one passed to the translation
// indicator is ever invoked. This also handles R8 merging unrelated actions into one class.
internal class ItemClickFingerprint(model: String) : Fingerprint(
    name = "invoke",
    parameters = emptyList(),
    returnType = "Ljava/lang/Object;",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = model)
    )
)

internal class PostIndicatorFingerprint(extraFlag: Boolean) : Fingerprint(
    returnType = "V",
    parameters = buildList {
        add(POST)
        add("L")
        if (extraFlag) add("Z")
        addAll(listOf("L", "Z", "L", CLICK, "L", "I", "I"))
    },
    filters = listOf(methodCall(definingClass = "Ljava/lang/Enum;", name = "ordinal"))
)

// Compose reads the translation state, then creates or reuses the click handler.
// Match the cast after both paths, before the other credit bar actions.
internal class CreditBarFeedFingerprint(model: String, card: Boolean, action: String?) : Fingerprint(
    returnType = "V",
    parameters = when {
        card -> listOf("L", "L", "L", "L", "I")
        action == null -> listOf(model, "L", "L", "Ljava/lang/String;", "L", "Z", "Z", "Z", "L", "Z", "L", "I", "I")
        else -> listOf(model, "L", "Z", "Lcom/reddit/feeds/data/FeedType;", "L", "Ljava/lang/String;", "L", "Z", "Z", "L", "L", "I", "I")
    },
    filters = buildList {
        if (card) add(fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = model))
        if (action == null) {
            add(fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = model, type = POST))
            add(fieldAccess(definingClass = POST, name = "None"))
        } else {
            add(methodCall(returnType = action, parameters = emptyList()))
        }
        add(checkCast(CLICK))
    }
)

internal class CreditBarDetailFingerprint(metadata: String, action: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(metadata, "L", "Ljava/lang/String;", "Lkotlin/jvm/functions/Function1;", "L", "L", "L", "L", "L", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = action),
        checkCast(CLICK)
    )
)

internal object CreditBarActionFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("CreditBarTranslateAction(showOriginal="),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z")
    )
)

internal class CreditBarButtonFingerprint(action: String) : Fingerprint(
    returnType = "V",
    parameters = listOf(action, "Lcom/reddit/ui/compose/ds/ButtonSize;", "L", CLICK, "L", "L", "I"),
    filters = listOf(string("creditBar_translate"))
)

internal object CommentIndicatorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf(COMMENT, "L", CLICK, "L", "I"),
    filters = listOf(fieldAccess(definingClass = COMMENT, name = "ClickableTranslate"))
)

// The detail click captures the event sink and state, but no id. The second parameter
// of the caller is the post metadata.
internal class PostDetailFingerprint(metadata: String, extraFlag: Boolean, legacy: Boolean) : Fingerprint(
    returnType = "V",
    parameters = listOf("L", metadata, "Lkotlin/jvm/functions/Function1;", "L", "Ljava/lang/String;") +
        if (legacy) listOf("Z", "L", "L", "L", "I") else listOf("L", "L", "Z", "L", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = metadata, type = COMMENT),
        methodCall(
            opcode = Opcode.INVOKE_STATIC_RANGE,
            returnType = "V",
            parameters = buildList {
                add(COMMENT)
                add("L")
                if (extraFlag) add("Z")
                addAll(listOf(CLICK, "L", "I", "I"))
            }
        )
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
