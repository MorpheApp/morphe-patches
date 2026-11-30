/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.misc.contexthook

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import app.morphe.patches.youtube.shared.BuildClientContextBodyConstructorFingerprint
import app.morphe.patches.youtube.shared.CLIENT_INFO_CLASS
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

// 21.33+
internal object AuthenticationChangeListenerFingerprint : Fingerprint(
    classFingerprint = Fingerprint(
        returnType = "Ljava/util/List;",
        parameters = listOf(
            "Ljava/util/concurrent/Executor;",
            "Lcom/google/protobuf/MessageLite;",
            "L"
        ),
        filters = listOf(
            string("processFutAsync")
        )
    ),
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    parameters = listOf("L"),
    returnType = "V",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            returnType = "L",
            parameters = emptyList()
        )
    )
)

// 21.32 and older
internal object AuthenticationChangeListenerLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "V",
    strings = listOf("Authentication changed while request was being made"),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = emptyList(), returnType = "L")
    )
)

internal object BuildClientContextBodyFingerprint : Fingerprint(
    classFingerprint = BuildClientContextBodyConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.SGET, name = "SDK_INT"),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = CLIENT_INFO_CLASS, type = "Ljava/lang/String;"),
        opcode(Opcode.OR_INT_LIT16),
    )
)

internal object BuildDummyClientContextBodyFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, name = "instance"),
        string("10.29", location = MatchAfterWithin(10)),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = CLIENT_INFO_CLASS,
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            type = CLIENT_INFO_CLASS,
        ),
    )
)

/**
 * Builds the user info of the context with the incognito flag of the identity.
 * The first match is the incognito getter of the identity, the second puts the flag
 * in the user info and the last puts the user info in the context.
 *
 * @param contextClass Context class, which is obfuscated in 21.30 and older.
 */
internal class BuildIncognitoUserInfoFingerprint(contextClass: String) : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = contextClass,
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            returnType = "Z",
            parameters = emptyList()
        ),
        fieldAccess(
            opcode = Opcode.IPUT_BOOLEAN,
            location = MatchAfterWithin(12)
        ),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = contextClass,
            location = MatchAfterWithin(14)
        ),
    )
)

private object ClientFormFactorEnumConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC, AccessFlags.CONSTRUCTOR),
    strings = listOf(
        "UNKNOWN_FORM_FACTOR",
        "SMALL_FORM_FACTOR",
        "LARGE_FORM_FACTOR",
        "AUTOMOTIVE_FORM_FACTOR",
        "WEARABLE_FORM_FACTOR",
    )
)

internal object ClientFormFactorEnumOrdinalFingerprint : Fingerprint(
    classFingerprint = ClientFormFactorEnumConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.STATIC),
    returnType = "L",
    parameters = listOf("I")
)

internal object BrowseEndpointParentFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    strings = listOf("browseId"),
)

/**
 * Puts the browse ID field in the request.
 */
internal object BrowseEndpointBrowseIdFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("browseId"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * 20.50 and older read the browse ID field before the string.
 */
internal object BrowseEndpointBrowseIdLegacyFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;"
        ),
        string("browseId", location = MatchAfterImmediately())
    )
)

internal object GetWatchEndpointConstructorPrimaryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("get_watch"),
    custom = { _, classDef ->
        classDef.fields.find { it.type == "Ljava/util/function/Consumer;" } != null
    }
)

internal object GetWatchEndpointConstructorSecondaryFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("get_watch"),
    custom = { _, classDef ->
        classDef.fields.find { it.type == "Ljava/util/function/Consumer;" } == null
    }
)

internal object GuideEndpointConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("guide"),
)

internal object NextEndpointParentFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    strings = listOf("watchNextType"),
)

internal object PlayerEndpointParentFingerprint : Fingerprint(
    returnType = "Ljava/lang/String;",
    strings = listOf("dataExpiredForSeconds"),
)

internal object ReelCreateItemsEndpointConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("reel/create_reel_items"),
)

internal object ReelItemWatchEndpointConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("reel/reel_item_watch"),
)

internal object ReelWatchSequenceEndpointConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("reel/reel_watch_sequence"),
)

internal object SearchRequestBuildParametersFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("searchFormData"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            name = "toByteArray",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    )
)

internal object TranscriptEndpointConstructorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    returnType = "V",
    strings = listOf("get_transcript"),
)

/**
 * Sets the form factor of the client info from the ordinal of [ClientFormFactorEnumOrdinalFingerprint].
 */
internal object SetClientFormFactorFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = CLIENT_INFO_CLASS,
            type = "I"
        ),
        methodCall(
            reference = { ClientFormFactorEnumOrdinalFingerprint.originalMethod }
        )
    )
)
