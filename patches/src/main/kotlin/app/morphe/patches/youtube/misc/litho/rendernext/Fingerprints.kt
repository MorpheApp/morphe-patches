/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3347
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.misc.litho.rendernext

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.opcode
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode

private const val RenderNextFlagLiteral = 45661418L

/**
 * Getter of the RenderNext flag.
 * Until 21.29 it's also used to provide ElementsServices to the present context of the section list,
 * 21.30+ it's used only to convert Litho components to RenderNext.
 */
internal object RenderNextFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(RenderNextFlagLiteral)
    )
)

/**
 * Provides ElementsServices to the section list, if the RenderNext flag is enabled.
 * 21.30 - 21.48 the flag is inlined here instead of using [RenderNextFeatureFlagFingerprint].
 */
internal object RenderNextPresentContextFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(RenderNextFlagLiteral),
        checkCast("Lcom/google/android/libraries/multiplatform/elements/ElementsServices;")
    )
)

/**
 * Reads the enable_rendernext field of an Element proto, set by the server.
 * If true, the element is presented with an ElementsView instead of Litho.
 */
internal object RenderNextEnablementCheckFingerprint : Fingerprint(
    returnType = "Z",
    filters = listOf(
        string("Failed to read Element proto passed in to RenderNextEnablementCheck: ")
    )
)

/**
 * Callers of the enablement check, if it reads a proto reader. They create the reader
 * from the bytes of the element and pass it to the check.
 */
internal object RenderNextEnablementCheckCallerFingerprint : Fingerprint(
    filters = listOf(
        opcode(Opcode.ARRAY_LENGTH),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("[B", "I", "I", "Z"),
            location = MatchAfterWithin(1)
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            reference = { RenderNextEnablementCheckFingerprint.method },
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Callers of the enablement check, if it reads the bytes of the element, such as in 20.51 and 21.45.
 * They pass the bytes to the check.
 */
internal object RenderNextEnablementCheckBytesCallerFingerprint : Fingerprint(
    filters = listOf(
        methodCall(reference = { RenderNextEnablementCheckFingerprint.method })
    )
)

/**
 * Callers of the enablement check, that decide if an element is RenderNext.
 * The first boolean they read is the RenderNext field of the element config, set by the server.
 */
internal object RenderNextConfigFieldFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            type = "Z"
        ),
        methodCall(reference = { RenderNextEnablementCheckFingerprint.method }),
        methodCall(name = "toBuilder")
    )
)

/**
 * Reads the RenderNext field of the element config.
 */
internal object RenderNextConfigFieldReadFingerprint : Fingerprint(
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_BOOLEAN,
            reference = { RenderNextConfigFieldFingerprint.instructionMatches.first().fieldReference }
        )
    )
)

/**
 * Checks if a component identifier is in the comma separated list of the flag 45661551
 * ("template" or "parentTemplate:template"). If true, the Litho component is converted to RenderNext.
 * 20.29 - 21.48.
 */
internal object RenderNextTemplateCheckFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.STATIC),
    returnType = "Z",
    parameters = listOf("L", "Ljava/lang/String;", "Ljava/lang/String;"),
    filters = listOf(
        literal(58),
        methodCall(smali = "Ljava/lang/String;->indexOf(I)I"),
        methodCall(smali = "Ljava/lang/String;->substring(II)Ljava/lang/String;"),
    )
)

/**
 * Opens the Home browse with the page fragment if the client flag 1073830434 is enabled, on phones.
 * The page fragment renders the whole page with RenderNext (ElementsPageHost) when the server sends
 * the page as an element instead of a section list.
 */
internal object PageFragmentRouteFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L", "Z", "Z", "Z"),
    filters = listOf(
        string("top_level_browse_pane"),
        literal(1073830434L),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("I"),
            returnType = "Z",
            location = MatchAfterWithin(5)
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Gets the Elements runtime metadata that is sent with every InnerTube request,
 * if the client flag 45864244 (enableRuntimeMetadataTracking) is enabled.
 * 21.46+.
 */
internal object ElementsRuntimeMetadataFingerprint : Fingerprint(
    returnType = $$"Lcom/google/protos/youtube/api/innertube/ElementsRuntimeMetadataOuterClass$ElementsRuntimeMetadata;",
    parameters = listOf(),
    filters = listOf(
        literal(45864244L),
        string("Failed to read Elements runtime metadata")
    )
)
