/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3566
 * Additional adaptations from https://github.com/itolkien/morphe-universal-captions
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionFilter
import app.morphe.patcher.InstructionLocation
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.InstructionLocation.MatchBeforeAnywhere
import app.morphe.patcher.InstructionLocation.MatchFirst
import app.morphe.patcher.anyInstruction
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.opcode
import app.morphe.patcher.resource.ResourceType
import app.morphe.patcher.resourceLiteral
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import app.morphe.patches.shared.CurrentAudioVideoFormatToStringFingerprint
import app.morphe.patches.shared.FormatStreamModelToStringFingerprint
import app.morphe.patches.youtube.misc.playservice.is_20_51_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_47_or_greater
import app.morphe.patches.youtube.misc.playservice.is_21_50_or_greater
import app.morphe.patches.youtube.shared.PlayerTypeEnumFingerprint
import app.morphe.patches.youtube.shared.SeekbarFingerprint
import app.morphe.patches.youtube.shared.YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE
import app.morphe.patches.youtube.video.information.PlayerInitFingerprint
import app.morphe.util.findMethodFromToString
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private object SubtitleManagerFingerprintClassFingerprint : Fingerprint(
    isStatic = true,
    returnType = "Z",
    parameters = listOf("L", "Landroid/view/accessibility/CaptioningManager;"),
    filters = listOf(
        fieldAccess("Ljava/util/concurrent/TimeUnit;->SECONDS:Ljava/util/concurrent/TimeUnit;"),
        methodCall("Landroid/view/accessibility/CaptioningManager;->isEnabled()Z"),
    )
)

internal object SubtitleManagerFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        // Reason of the track selection: 2 when the caption tracks of a video are loaded
        // and YouTube selects the track itself, other values for the selections of the user.
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchFirst()),
        string(""),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf(),
            returnType = "Z"
        ),
        opcode(opcode = Opcode.IF_EQZ, location = MatchAfterWithin(3))
    )
)

/**
 * Same method as [SubtitleManagerFingerprint]. If no track is selected, the track that the audio track
 * of the video marks as forced is shown anyway: `if (audioTrack.hasForcedTrack && audioTrack.forcedTrackIndex >= 0)`.
 */
internal object SubtitleManagerForcedTrackFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, type = "Z"),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET, type = "I", location = MatchAfterImmediately()),
        opcode(Opcode.IF_LTZ, location = MatchAfterImmediately())
    )
)

/**
 * YouTube 20.26+
 */
internal object NoVolumeCaptionsFeatureFlagFingerprint : Fingerprint(
    filters = listOf(
        literal(45692436L)
    )
)

internal object TimedTextUrlFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(
            smali = $$"Lorg/chromium/net/CronetEngine;->newUrlRequestBuilder(Ljava/lang/String;Lorg/chromium/net/UrlRequest$Callback;Ljava/util/concurrent/Executor;)Lorg/chromium/net/UrlRequest$Builder;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            smali = "Lorg/chromium/net/UploadDataProviders;->create(Ljava/nio/ByteBuffer;)Lorg/chromium/net/UploadDataProvider;"
        )
    )
)

/**
 * Timed text (srv3) `<s>` segment element handler. Resolves to the pen lookup method.
 */
internal object TimedTextSegmentElementFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/Deque;", "Lorg/xml/sax/Attributes;", "Ljava/lang/String;"),
    filters = listOf(
        string("p"),
        methodCall(
            smali = "Lorg/xml/sax/Attributes;->getValue(Ljava/lang/String;)Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        // Pen lookup by id.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("I"),
            returnType = "L",
            location = MatchAfterWithin(5)
        ),
        string("t"),
        string("ac"),
        string("<br/>")
    )
)

/**
 * Builds the text spans of a pen.
 * 21.49+ moved it to a static method of another class.
 */
internal object TimedTextPenSpansFingerprint : Fingerprint(
    filters = listOf(
        methodCall(smali = "Landroid/text/style/RelativeSizeSpan;-><init>(F)V"),
        methodCall(
            parameters = listOf("Landroid/text/SpannableStringBuilder;", "Ljava/lang/Object;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        methodCall(
            parameters = { listOf(TimedTextSegmentElementFingerprint.instructionMatches[2].methodReference.returnType) },
            returnType = "I",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
    )
)

/** Native <pen> handler, locating the script-offset field and the authored foreground assignment. */
internal object TimedTextPenDefinitionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/Deque;", "Lorg/xml/sax/Attributes;", "Ljava/lang/String;"),
    filters = listOf(
        string("of"),
        fieldAccess(opcode = Opcode.IPUT, type = "I", location = MatchAfterWithin(7)),
        string("fc"),
        string("#FFFFFF", location = MatchAfterWithin(5)),
        methodCall(parameters = listOf("Lorg/xml/sax/Attributes;", "Ljava/lang/String;", "[Ljava/lang/String;"),
            returnType = "Ljava/lang/String;", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/String;", location = MatchAfterImmediately()),
        string("fo"),
    ),
)

/**
 * Parses a cached caption track file.
 */
internal object CaptionFileParserFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;", "L"),
    filters = listOf(
        // Caption request.
        opcode(Opcode.CHECK_CAST, location = MatchFirst()),
        // Caption track of the request.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(2)),
        methodCall(smali = "Ljava/io/File;->exists()Z"),
        methodCall(smali = "Ljava/io/FileInputStream;-><init>(Ljava/io/File;)V"),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/io/InputStream;", "L"),
            returnType = "Ljava/lang/Object;"
        )
    )
)

/**
 * Parses the response of a request. Used for caption tracks and other requests.
 */
internal object RequestResponseParserFingerprint : Fingerprint(
    name = "run",
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        // Response parser.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/Object;"),
            returnType = "Ljava/lang/Object;"
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // Request.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/Object;",
            location = MatchAfterWithin(1)
        ),
        // Response callback.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        // Parse failure handler.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "L", "Ljava/lang/Exception;"),
            returnType = "V"
        )
    )
)

/**
 * Resolves to the caption track class. 21.02+
 */
internal object CaptionTrackIsDisableOptionFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        string("DISABLE_CAPTIONS_OPTION"),
        // Language code.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        methodCall(
            smali = "Ljava/lang/String;->equals(Ljava/lang/Object;)Z",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Resolves to the caption track class. Before 21.02 the class is abstract and uses getters.
 */
internal object CaptionTrackIsDisableOptionLegacyFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        string("DISABLE_CAPTIONS_OPTION"),
        // Language code.
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        methodCall(
            smali = "Ljava/lang/String;->equals(Ljava/lang/Object;)Z",
            location = MatchAfterWithin(1)
        )
    )
)

/**
 * 21.02+
 */
internal object CaptionTrackIsAutoTranslatedFingerprint : Fingerprint(
    classFingerprint = CaptionTrackIsDisableOptionFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        // Vss id.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = InstructionLocation.MatchAfterAnywhere()
        ),
        string("t", location = MatchAfterImmediately()),
        methodCall(
            smali = "Ljava/lang/String;->startsWith(Ljava/lang/String;)Z",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Before 21.02.
 */
internal object CaptionTrackIsAutoTranslatedLegacyFingerprint : Fingerprint(
    classFingerprint = CaptionTrackIsDisableOptionLegacyFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        // Vss id.
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "Ljava/lang/String;",
            location = InstructionLocation.MatchAfterAnywhere()
        ),
        string("t", location = MatchAfterWithin(1)),
        methodCall(
            smali = "Ljava/lang/String;->startsWith(Ljava/lang/String;)Z",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Resolves to the caption tracks manager class.
 */
internal object CaptionTracksManagerDirectTracksFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        string("AUTO_TRANSLATE_CAPTIONS_OPTION")
    )
)

internal object CaptionTracksManagerAutoTranslateTracksFingerprint : Fingerprint(
    classFingerprint = CaptionTracksManagerDirectTracksFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        // Url of the source caption track.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = "Ljava/lang/String;"
        ),
        methodCall(
            smali = "Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;",
            location = MatchAfterImmediately()
        ),
        string("&tlang=", location = MatchAfterImmediately())
    )
)

/**
 * The track manager's default source, without subtitle preference or CC state overrides.
 * It returns the caption track that [CaptionTrackBuilderBuildFingerprint] builds.
 */
internal object CaptionTracksManagerDefaultSourceFingerprint : Fingerprint(
    classFingerprint = CaptionTracksManagerDirectTracksFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = { CaptionTrackBuilderBuildFingerprint.originalMethod.returnType },
    parameters = listOf(),
)

/**
 * Auto-translate tracks method, matched at the general translation source fallback that is used
 * if a translation language has no source of its own.
 */
internal object CaptionTracksManagerTranslationSourceFingerprint : Fingerprint(
    classFingerprint = CaptionTracksManagerDirectTracksFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        // Caption metadata.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        // Current audio track.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        // Source of the translation language.
        methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = "this", parameters = listOf("L")),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        // Indices of the general translation sources.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(4)),
        methodCall(smali = "Ljava/util/List;->iterator()Ljava/util/Iterator;", location = MatchAfterImmediately()),
        methodCall(smali = "Ljava/lang/Integer;->intValue()I", location = MatchAfterWithin(7)),
        // Caption track indices of the current audio track.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(1)),
        methodCall(smali = "Ljava/util/List;->contains(Ljava/lang/Object;)Z", location = MatchAfterImmediately()),
        // Caption tracks.
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(2)),
        methodCall(name = "get", parameters = listOf("I"), returnType = "Ljava/lang/Object;",
            location = MatchAfterImmediately()),
        // Converts the caption track metadata to a caption track.
        methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = "this", parameters = listOf("L"),
            location = MatchAfterWithin(2))
    )
)

/** Identifies the audio list checked by the direct-caption getter. */
internal class CaptionAudioCatalogFingerprint(
    metadata: FieldReference, captions: FieldReference, selectedAudio: FieldReference,
) : Fingerprint(
    name = CaptionTracksManagerDirectTracksFingerprint.originalMethod.name,
    parameters = listOf(),
    returnType = "Ljava/util/List;",
    filters = listOf(
        fieldAccess(reference = metadata),
        fieldAccess(reference = captions, location = MatchAfterImmediately()),
        methodCall(name = "size", parameters = listOf(), returnType = "I", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = metadata.type, location = MatchAfterImmediately()),
        methodCall(name = "size", parameters = listOf(), returnType = "I", location = MatchAfterImmediately()),
        fieldAccess(reference = selectedAudio, location = MatchAfterWithin(4)),
    )
)

/** Sets the default audio track id. */
internal object CaptionAudioTrackConstructorFingerprint : Fingerprint(
    definingClass = { CaptionTracksManagerTranslationSourceFingerprint.instructionMatches[1].fieldReference.type },
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
    )
)

/**
 * Calls of the caption tracks manager auto-translate getter inside the subtitle manager.
 */
internal object AutoTranslateTracksCallFingerprint : Fingerprint(
    classFingerprint = DefaultCaptionTrackFingerprint,
    filters = listOf(
        methodCall(reference = { CaptionTracksManagerAutoTranslateTracksFingerprint.method })
    )
)

/**
 * Resolves to the caption track builder class.
 */
internal object CaptionTrackBuilderBuildFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        // Display name.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/CharSequence;"
        ),
        string(" languageCode"),
        string(" vssId"),
        string(" url")
    )
)

internal object CaptionTrackBuilderCopyConstructorFingerprint : Fingerprint(
    classFingerprint = CaptionTrackBuilderBuildFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/CharSequence;"
        )
    )
)

/**
 * @param nullValueMessage Exception message of the setter, such as "Null url".
 */
internal class CaptionTrackBuilderSetterFingerprint(nullValueMessage: String) : Fingerprint(
    classFingerprint = CaptionTrackBuilderBuildFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        string(nullValueMessage)
    )
)

/**
 * Subtitle manager method that returns the direct caption tracks,
 * by calling [CaptionTracksManagerDirectTracksFingerprint] of its caption tracks manager.
 */
internal object SubtitleManagerDirectTracksFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        // Caption tracks manager.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { CaptionTracksManagerDirectTracksFingerprint.method.definingClass }
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(reference = { CaptionTracksManagerDirectTracksFingerprint.method }, location = MatchAfterImmediately())
    )
)

internal object DefaultCaptionTrackFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        methodCall("Landroid/view/accessibility/CaptioningManager;->isEnabled()Z"),
    )
)

internal object PreferredCaptionsTrackFingerprint : Fingerprint(
    classFingerprint = DefaultCaptionTrackFingerprint,
    // 21.23+ also has a method without parameters that returns the default track.
    // 21.49+ adds a parameter.
    returnType = "V",
    filters = listOf(
        methodCall(reference = { DefaultCaptionTrackFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately())
    )
)

/**
 * Selects a caption track for a selection reason, and calls [SetSubtitleTrackFingerprint].
 */
internal object CaptionSelectionFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = { SetSubtitleTrackFingerprint.originalMethod.parameterTypes.take(2) },
    filters = listOf(methodCall(reference = { SetSubtitleTrackFingerprint.originalMethod })),
)

/**
 * Enum of the caption selection reasons. Matches at the field of the default reason.
 * The enum is the second parameter of [SetSubtitleTrackFingerprint].
 */
internal object CaptionDefaultSelectionFingerprint : Fingerprint(
    definingClass = { SetSubtitleTrackFingerprint.originalMethod.parameterTypes[1] },
    name = "<clinit>",
    filters = listOf(
        string("DEFAULT"),
        methodCall(name = "<init>", location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            type = { SetSubtitleTrackFingerprint.originalMethod.parameterTypes[1] },
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Field of the reason for a track that the viewer selected in the captions menu.
 */
private object CaptionPreferredSelectionFingerprint : Fingerprint(
    definingClass = { SetSubtitleTrackFingerprint.originalMethod.parameterTypes[1] },
    name = "<clinit>",
    filters = listOf(
        string("PREFERRED_TRACK"),
        methodCall(name = "<init>", location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.SPUT_OBJECT,
            definingClass = "this",
            type = { SetSubtitleTrackFingerprint.originalMethod.parameterTypes[1] },
            location = MatchAfterImmediately()
        )
    )
)

/**
 * The caption track class.
 */
internal val captionTrackType
    get() = DefaultCaptionTrackFingerprint.originalMethod.returnType

private val captionSelector
    get() = (if (is_20_51_or_greater) CaptionSelectionFingerprint else SetSubtitleTrackFingerprint).originalMethod

/**
 * Forwards a track and selection reason to the subtitle manager, for the captions menu and button.
 */
internal object CaptionSelectionFacadeFingerprint : Fingerprint(
    returnType = "V",
    parameters = { SetSubtitleTrackFingerprint.originalMethod.parameterTypes.take(2) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = { captionSelector.definingClass }),
        methodCall(reference = { captionSelector }, location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
    )
)

/**
 * Selects the track of the captions menu.
 */
internal object CaptionMenuSelectionFingerprint : Fingerprint(
    classFingerprint = CaptionSelectionFacadeFingerprint,
    returnType = "V",
    parameters = { SetSubtitleTrackFingerprint.originalMethod.parameterTypes.take(1) },
    filters = listOf(
        fieldAccess(reference = { CaptionPreferredSelectionFingerprint.instructionMatches.last().fieldReference }),
        methodCall(
            reference = { CaptionSelectionFacadeFingerprint.originalMethod },
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
    )
)

/**
 * Toggle callback of the captions button. Accepts the native catalog,
 * and selects either its OFF row or a displayable row.
 */
internal object CaptionButtonSelectionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        methodCall(definingClass = "Ljava/util/List;", name = "size"),
        methodCall(definingClass = "Ljava/util/List;", name = "get"),
        fieldAccess(reference = { CaptionDefaultSelectionFingerprint.instructionMatches.last().fieldReference }),
        methodCall(
            reference = { CaptionSelectionFacadeFingerprint.originalMethod },
            location = MatchAfterImmediately()
        ),
        fieldAccess(reference = { CaptionDefaultSelectionFingerprint.instructionMatches.last().fieldReference }),
        methodCall(
            reference = { CaptionSelectionFacadeFingerprint.originalMethod },
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Native caption track handler, matched at the failure callback of its requests.
 * The source file name of the handler is only in 21.20+.
 */
internal object CaptionTrackHandlerErrorFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Exception;"),
    filters = listOf(
        string("error retrieving subtitle"),
    )
)

/**
 * Track selection of the native caption track handler, which creates the track request.
 */
internal object CaptionTrackHandlerSelectFingerprint : Fingerprint(
    classFingerprint = CaptionTrackHandlerErrorFingerprint,
    returnType = { "V" },
    parameters = { listOf(captionTrackType) },
    filters = listOf(
        // Loader of the track requests.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(
            definingClass = { CaptionFileParserFingerprint.instructionMatches[1].fieldReference.definingClass },
            name = "<init>",
            parameters = listOf("L"),
            location = MatchAfterWithin(4)
        ),
        // Request of the loader, with the request and its callback.
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = { listOf(CaptionFileParserFingerprint.instructionMatches[1].fieldReference.definingClass, "L") },
            returnType = "V",
            location = MatchAfterWithin(4)
        ),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = { SubtitleManagerFingerprint.originalClassDef })
    )
)

/**
 * Track selection event of the subtitle manager, the same method as [SubtitleManagerFingerprint].
 * Matches at the field of the selected track.
 */
internal object SubtitleManagerSelectedTrackFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        string(""),
        // Track of the selection event.
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = { captionTrackType }, location = MatchAfterWithin(5)),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { captionTrackType },
            location = MatchAfterWithin(3)
        )
    )
)

/**
 * Same method as [SubtitleManagerSelectedTrackFingerprint].
 * The new selection event is created with the video ID of the manager.
 */
internal object SubtitleManagerSelectionVideoIdFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        string(""),
        methodCall(definingClass = "this", parameters = listOf(), returnType = "Ljava/lang/String;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        methodCall(name = "<init>", location = MatchAfterImmediately())
    )
)

/**
 * When a video loads and captions are enabled, the default track is selected.
 */
internal object SubtitleManagerDefaultTrackGateFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    returnType = "V",
    filters = listOf(
        methodCall(reference = { SubtitleManagerFingerprintClassFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        // Within, as the gate is matched again after Miniplayer hooks the result.
        opcode(Opcode.IF_EQZ, MatchAfterWithin(5)),
        opcode(Opcode.NEW_INSTANCE, MatchAfterImmediately()),
        methodCall(
            reference = { DefaultCaptionTrackFingerprint.originalMethod },
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Same as [SubtitleManagerDefaultTrackGateFingerprint], for segmented captions
 * that load their tracks from the playback manifest.
 */
internal object SubtitleManagerManifestTrackGateFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    returnType = "V",
    filters = listOf(
        methodCall(reference = { SubtitleManagerFingerprintClassFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        // Within, as the gate is matched again after Miniplayer hooks the result.
        opcode(Opcode.IF_EQZ, MatchAfterWithin(5)),
        opcode(Opcode.NEW_INSTANCE, MatchAfterImmediately()),
        methodCall(
            definingClass = "this",
            parameters = listOf(),
            returnType = "Ljava/util/List;",
            location = MatchAfterImmediately()
        )
    )
)

/** Caption tracks of the current playback. */
internal object SubtitleManagerPlaybackFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    returnType = "Ljava/util/List;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = { SubtitleManagerDefaultTrackGateFingerprint.originalMethod.parameterTypes.first() }
        ),
    )
)

/**
 * Result callback of the requests of the native caption track handler.
 * It casts to the request that [CaptionFileParserFingerprint] reads the track of.
 */
internal object CaptionTrackHandlerResultFingerprint : Fingerprint(
    classFingerprint = CaptionTrackHandlerErrorFingerprint,
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;", "Ljava/lang/Object;"),
    filters = listOf(
        checkCast({ CaptionFileParserFingerprint.instructionMatches[1].fieldReference.definingClass })
    )
)

/**
 * Updates the installed caption renderer with the playback time and speed.
 */
internal object CaptionTrackHandlerTimeFingerprint : Fingerprint(
    classFingerprint = CaptionTrackHandlerErrorFingerprint,
    returnType = "V",
    parameters = listOf("J", "F"),
    filters = listOf(
        methodCall(parameters = listOf("J", "F"), returnType = "V")
    )
)

/**
 * Old captions bottom sheet, matched at its list view. Does not use the list footer method,
 * since the "Hide player flyout menu components" patch replaces calls of it.
 */
internal object CaptionsBottomSheetListFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;"),
    filters = listOf(
        checkCast("Landroid/widget/ListView;"),
        resourceLiteral(ResourceType.STRING, "subtitle_menu_settings_footer_info"),
    )
)

internal object SetSubtitleTrackFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    filters = listOf(
        // 21.40+ removed the "setSubtitleTrack name:%s languageCode:%s ..." log string,
        // but the Throwable used for the log statement remains.
        newInstance("Ljava/lang/Throwable;")
    )
)

/** The final translation-count check before YouTube builds its own Auto-translate row. */
internal object CaptionTracksManagerTranslationCountFingerprint : Fingerprint(
    classFingerprint = CaptionTracksManagerDirectTracksFingerprint,
    parameters = listOf(),
    returnType = "Ljava/util/List;",
    filters = listOf(
        methodCall(name = "size", parameters = listOf(), returnType = "I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_LEZ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z",
            location = MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        string("AUTO_TRANSLATE_CAPTIONS_OPTION", location = InstructionLocation.MatchAfterAnywhere()),
        // Register holding the returned tracks list.
        opcode(Opcode.RETURN_OBJECT, location = InstructionLocation.MatchAfterAnywhere())
    )
)

/**
 * Player state given to each player overlay to decide if it is shown.
 * Its fields are listed in toString(), such as "watchDynamicLayoutState;isVrActive;isInlineActive;isPipActive".
 */
internal object PlayerOverlayStateToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    filters = listOf(
        string("watchDynamicLayoutState;isVrActive;isInlineActive;isPipActive")
    )
)

/**
 * Creates the player state and asks an overlay if it is shown. More than one overlay layout does this.
 */
internal object PlayerOverlayVisibilityFingerprint : Fingerprint(
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_DIRECT, definingClass = { PlayerOverlayStateToStringFingerprint.originalClassDef }, name = "<init>"),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = { listOf(PlayerOverlayStateToStringFingerprint.originalClassDef) },
            returnType = "Z",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Asks an overlay if it is shown for the player type, which can be picture-in-picture.
 * Used instead of the player state by older versions.
 */
internal object PlayerTypeOverlayVisibilityFingerprint : Fingerprint(
    definingClass = "Lcom/google/android/apps/youtube/app/common/player/overlay/YouTubePlayerOverlaysLayout;",
    returnType = "Z",
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = { listOf(PlayerTypeEnumFingerprint.originalClassDef) },
            returnType = "Z"
        ),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately())
    )
)

/**
 * Name of the captions overlay.
 */
internal object CaptionsOverlayNameFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        string("player_overlay_caption")
    )
)

/**
 * Sets the caption track of a caption track event.
 */
internal object CaptionTrackEventFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            type = { captionTrackType }
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = "this",
            parameters = { listOf(captionTrackType) },
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

/** Keeps the caption track that is set. */
internal fun getCaptionTrackSetterFingerprint(setter: Method) = methodFiltersFingerprint(
    setter,
    fieldAccess(
        opcode = Opcode.IPUT_OBJECT,
        definingClass = "this",
        type = setter.parameterTypes.single().toString()
    ),
)

/**
 * Cue range manager seek. Its class also adds and removes cue ranges.
 */
internal object CueRangeManagerSeekFingerprint : Fingerprint(
    returnType = "J",
    parameters = listOf("J", "J", "Z"),
    filters = listOf(
        anyInstruction(
            string("CueRangeManager state error: newPosition="),
            string("CueRangeManager state error: newPosition=%d") // 21.20+
        )
    )
)

/**
 * Server flag to start cue ranges that are added while the video time is inside them.
 */
internal object EnterCueRangeOnAddFeatureFlagFingerprint : Fingerprint(
    returnType = "Z",
    parameters = listOf(),
    filters = listOf(
        literal(45415907L)
    )
)

/**
 * Adds a list of cue ranges. Matches at the cast of each cue range and the flag check.
 */
internal object AddCueRangesFingerprint : Fingerprint(
    classFingerprint = CueRangeManagerSeekFingerprint,
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        methodCall(smali = "Ljava/util/Iterator;->next()Ljava/lang/Object;"),
        opcode(Opcode.CHECK_CAST, MatchAfterWithin(2)),
        methodCall(reference = { EnterCueRangeOnAddFeatureFlagFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately())
    )
)

/**
 * The cue range type that [AddCueRangesFingerprint] casts to.
 */
private val cueRangeType
    get() = AddCueRangesFingerprint.instructionMatches[1].instruction.getReference<TypeReference>()!!.type

/**
 * Caption cue, a cue range with the caption windows it shows when it starts.
 * The cue range is the type [AddCueRangesFingerprint] casts to.
 */
internal object CaptionCueRangeConstructorFingerprint : Fingerprint(
    superclass = { cueRangeType },
    name = "<init>",
    returnType = "V",
    parameters = listOf("J", "J", "Ljava/util/List;", "L"),
    filters = listOf(
        methodCall(
            definingClass = { cueRangeType },
            name = "<init>"
        )
    )
)

/**
 * Captions of a fully loaded caption track.
 * Matches at the field of the sorted times the captions change at.
 */
internal object CaptionWindowsConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        newInstance("Ljava/util/TreeSet;"),
        methodCall(smali = "Ljava/util/TreeSet;->addAll(Ljava/util/Collection;)Z"),
        newInstance("Ljava/util/ArrayList;"),
        methodCall(smali = "Lj$/util/DesugarCollections;->unmodifiableList(Ljava/util/List;)Ljava/util/List;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Caption chunk loader. Matches at the field of the captions it loads from,
 * which are the class of [CaptionWindowsConstructorFingerprint].
 */
internal object CaptionChunkLoaderConstructorFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    filters = listOf(
        newInstance("Ljava/util/TreeMap;"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { CaptionWindowsConstructorFingerprint.instructionMatches.last().fieldReference.definingClass }
        )
    )
)

/**
 * Loads the caption cues that start in the chunk of a video time.
 */
internal object CaptionChunkLoaderFingerprint : Fingerprint(
    classFingerprint = CaptionChunkLoaderConstructorFingerprint,
    returnType = "V",
    parameters = listOf("J"),
    filters = listOf(
        methodCall(smali = "Ljava/util/concurrent/Executor;->execute(Ljava/lang/Runnable;)V")
    )
)

internal const val SUBTITLE_WINDOW_VIEW_CLASS =
    "Lcom/google/android/libraries/youtube/player/subtitles/ui/SubtitleWindowView;"

internal object CaptionWindowLayoutFingerprint : Fingerprint(
    definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
)

/**
 * Caption cue of a subtitle window. Matches the id, time, text, full text and settings fields.
 */
internal object CaptionCueToStringFingerprint : Fingerprint(
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        fieldAccess(opcode = Opcode.IGET_WIDE, definingClass = "this", type = "J"),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/CharSequence;"
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/CharSequence;",
            location = MatchAfterImmediately()
        ),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            location = MatchAfterImmediately()
        ),
        string("id: %d time: %d text: %s fullText: %s settings: %s")
    )
)

internal object CaptionCueConstructorFingerprint : Fingerprint(
    classFingerprint = CaptionCueToStringFingerprint,
    name = "<init>",
    returnType = "V",
    parameters = listOf("I", "J", "Ljava/lang/CharSequence;", "Ljava/lang/CharSequence;", "L")
)

/**
 * The settings of a caption cue, the last field [CaptionCueToStringFingerprint] reads.
 */
private val captionSettingsType
    get() = CaptionCueToStringFingerprint.instructionMatches[4].fieldReference.type

/**
 * The caption cue of [CaptionCueToStringFingerprint].
 */
private val captionCueType
    get() = CaptionCueToStringFingerprint.originalClassDef.type

/**
 * Caption window visibility is independent of its nonempty styled text.
 * The class is the settings of a caption cue.
 */
internal object CaptionSettingsPlacementFingerprint : Fingerprint(
    definingClass = { captionSettingsType },
    name = "toString",
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I"),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z"),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z"),
        string("ap=%d, ah=%d, av=%d, vs=%b, sd=%b")
    )
)

/**
 * Matches at the default caption window settings. The class is the settings of a caption cue.
 */
internal object CaptionDefaultSettingsFingerprint : Fingerprint(
    definingClass = { captionSettingsType },
    name = "<clinit>",
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this", type = { captionSettingsType })
    )
)

/** The fields the native row uses before falling back to Android's background. */
internal object CaptionAuthoredBackgroundFingerprint : Fingerprint(
    classFingerprint = CaptionWindowBackgroundColorFingerprint,
    returnType = "I",
    parameters = emptyList(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = { captionCueType }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = { captionCueType }, type = { captionSettingsType }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = { captionSettingsType }, type = "L",
            location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/Integer;"),
        methodCall(smali = "Ljava/lang/Integer;->intValue()I"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/Integer;"),
        // User line background color, blended with the authored opacity.
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I", location = MatchAfterWithin(5)),
        methodCall(smali = "Ljava/lang/Integer;->intValue()I"),
    )
)

/**
 * Returns the caption cues shown at a video time. The cues are of [CaptionCueToStringFingerprint].
 */
internal object CaptionSamplerFingerprint : Fingerprint(
    classFingerprint = CaptionWindowsConstructorFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Ljava/util/List;",
    parameters = listOf("J"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/util/List;"),
        newInstance({ captionCueType }),
        methodCall(definingClass = { captionCueType }, name = "<init>")
    )
)

/**
 * Sets the cue of a subtitle window and splits its text into lines.
 * The cue is of [CaptionCueToStringFingerprint].
 */
internal object CaptionWindowSetterFingerprint : Fingerprint(
    definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
    returnType = "V",
    parameters = { listOf(captionCueType) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { captionCueType }),
        // Visible text lines.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
            location = MatchAfterImmediately()
        ),
        methodCall(smali = "Ljava/util/List;->clear()V", location = MatchAfterImmediately()),
        // Full text lines.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = "this",
            type = "Ljava/util/List;",
            location = MatchAfterImmediately()
        ),
        methodCall(smali = "Ljava/util/List;->clear()V", location = MatchAfterImmediately()),
        // Split the visible text, then the full text.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/util/List;", "Ljava/lang/CharSequence;"),
            returnType = "V"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/util/List;", "Ljava/lang/CharSequence;"),
            returnType = "V",
            location = MatchAfterWithin(2)
        )
    )
)

/**
 * Subtitle window constructor. Matches at the row used to measure caption text.
 */
internal object CaptionWindowConstructorFingerprint : Fingerprint(
    definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { CaptionRowLayoutFingerprint.classDef })
    )
)

/**
 * The height measure spec branch incorrectly checks the width measure mode.
 */
internal object CaptionWindowMeasureFingerprint : Fingerprint(
    definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
    name = "onMeasure",
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        methodCall(smali = $$"Landroid/view/View$MeasureSpec;->getMode(I)I"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        literal(0x40000000, location = MatchAfterImmediately()),
        methodCall(smali = $$"Landroid/view/View$MeasureSpec;->getMode(I)I"),
        opcode(Opcode.MOVE_RESULT, MatchAfterImmediately()),
        // Height mode is AT_MOST.
        opcode(Opcode.IF_NE, MatchAfterImmediately()),
        // Width mode is EXACTLY.
        anyInstruction(
            opcode(Opcode.IF_EQ),
            opcode(Opcode.IF_NE),
            location = MatchAfterWithin(4)
        )
    )
)

/** Final font size setter shared by the native caption renderers. */
internal object CaptionWindowFontSizeFingerprint : Fingerprint(
    definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->abs(F)F"),
        literal(0.01f),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "F")
    )
)

/** Resolves the window's effective row background, including native cue overrides. */
internal object CaptionWindowBackgroundColorFingerprint : Fingerprint(
    definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Integer;->intValue()I")
    )
)

/**
 * Text layout of a caption row.
 */
internal object CaptionRowLayoutFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "Landroid/text/StaticLayout;",
    parameters = listOf(),
    superclass = "Landroid/view/View;",
    filters = listOf(
        string("Edge type %d is not supported.")
    )
)

internal object CaptionRowSetTextFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Ljava/lang/CharSequence;")
)

/** The native text-width calculation subtracts row padding only on its padded layout path. */
internal object CaptionRowTextWidthFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    returnType = "I",
    parameters = listOf("Ljava/lang/CharSequence;", "I"),
    filters = listOf(
        string("Edge type %d is not supported."),
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = "this", type = "Z"),
        methodCall(smali = "Ljava/lang/Math;->ceil(D)D"),
        methodCall(smali = "Ljava/lang/Math;->min(II)I")
    )
)

/** Width of the longest drawn line, used to size a native caption row. */
internal object CaptionRowMeasuredWidthFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    returnType = "I",
    parameters = listOf(),
    filters = listOf(
        methodCall(smali = "Landroid/text/StaticLayout;->getLineMax(I)F")
    )
)

internal const val CAPTION_STATIC_LAYOUT_PARAMETERS =
    $$"Ljava/lang/CharSequence;Landroid/text/TextPaint;ILandroid/text/Layout$Alignment;FFZ"

/**
 * Creates the fill and the outline text layouts of a caption row.
 */
internal object CaptionRowLayoutFactoryFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    accessFlags = listOf(AccessFlags.PRIVATE, AccessFlags.FINAL),
    returnType = "Landroid/text/StaticLayout;",
    parameters = listOf("I"),
    filters = listOf(
        newInstance("Landroid/text/StaticLayout;"),
        methodCall(
            smali = "Landroid/text/StaticLayout;-><init>(${CAPTION_STATIC_LAYOUT_PARAMETERS})V"
        )
    )
)

/**
 * Shows the caption cues of the subtitle overlay.
 */
internal object CaptionOverlayPresenterFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC),
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        methodCall(
            definingClass = SUBTITLE_WINDOW_VIEW_CLASS,
            parameters = { listOf(captionCueType) },
            returnType = "V"
        )
    )
)

/**
 * Layout of the subtitle overlay, which contains the caption windows.
 */
internal object CaptionOverlayLayoutFingerprint : Fingerprint(
    classFingerprint = CaptionOverlayPresenterFingerprint,
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
    filters = List(4) { methodCall(definingClass = "this", parameters = listOf("I"), returnType = "I") } +
            methodCall(
                definingClass = "this",
                parameters = { listOf(SUBTITLE_WINDOW_VIEW_CLASS, captionCueType, "I", "I", "I", "I") },
                returnType = "V"
            )
)

/**
 * Caption font size, calculated from the size of the subtitle overlay.
 */
internal object CaptionFontSizeFingerprint : Fingerprint(
    returnType = "F",
    parameters = listOf("F", "I", "I"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->min(II)I"),
        fieldAccess(smali = "Landroid/util/DisplayMetrics;->scaledDensity:F"),
        literal(0.0625f),
        literal(13.0f)
    )
)

/**
 * Sets up the header of an engagement panel, such as the transcript panel.
 * The first parameter is the layout of the panel.
 */
internal object EngagementPanelHeaderFingerprint : Fingerprint(
    isStatic = true,
    returnType = "V",
    parameters = listOf("Landroid/view/ViewGroup;", "L"),
    filters = listOf(
        resourceLiteral(ResourceType.ID, "panel_header"),
        resourceLiteral(ResourceType.ID, "close_button"),
        resourceLiteral(ResourceType.ID, "panel_subheader"),
    )
)

/**
 * Matches [filters] in a method found by another fingerprint.
 */
private fun methodFiltersFingerprint(method: Method, vararg filters: InstructionFilter) = Fingerprint(
    definingClass = method.definingClass,
    name = method.name,
    returnType = method.returnType,
    parameters = method.parameterTypes,
    filters = filters.toList(),
)

/**
 * Field that a timed text element handler stores the value of an XML attribute in.
 */
internal fun getTimedTextAttributeFieldFingerprint(handler: Method, attribute: String, type: String) =
    methodFiltersFingerprint(
        handler,
        string(attribute),
        fieldAccess(
            opcode = when (type) {
                "I" -> Opcode.IPUT
                "Z" -> Opcode.IPUT_BOOLEAN
                else -> Opcode.IPUT_OBJECT
            },
            type = type,
        )
    )

/**
 * Copy constructor of a timed text definition, such as a pen or window style.
 */
internal fun getTimedTextCopyConstructorFingerprint(type: String) = object : Fingerprint(
    definingClass = type,
    name = "<init>",
    parameters = listOf(type),
    filters = listOf(
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>", location = MatchFirst()),
    )
) {}

/** Native <ws> handler, the window style of the timed text format. */
internal object TimedTextWindowStyleDefinitionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/Deque;", "Lorg/xml/sax/Attributes;", "Ljava/lang/String;"),
    filters = listOf(string("ju"), string("pd"), string("wfo"), string("wbt")),
)

/** Native <wp> handler, the window position of the timed text format. */
internal object TimedTextWindowPositionDefinitionFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/Deque;", "Lorg/xml/sax/Attributes;", "Ljava/lang/String;"),
    filters = listOf(string("wp"), string("ap"), string("av"), string("ah"), string("rc"), string("cc")),
)

/**
 * Creates the settings of a timed text window from its position and window style.
 * A server flag can skip the window style, which then is null.
 */
internal fun getTimedTextWindowSettingsFingerprint(
    parserType: String,
    positionType: String,
    windowStyleType: String,
    cueStyleType: String,
) = object : Fingerprint(
    definingClass = parserType,
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = positionType),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = windowStyleType),
        // Null window style when the flag is off.
        literal(0, opcodes = listOf(Opcode.CONST_4)),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_OBJECT, location = MatchAfterImmediately()),
        methodCall(definingClass = cueStyleType, name = "<init>",
            parameters = listOf("I", "Ljava/lang/Integer;", "Ljava/lang/Integer;")),
        methodCall(name = "<init>", parameters = listOf("I", "I", "I", "Z", "Z", cueStyleType)),
    )
) {}

/** Pen methods that open and close the legacy HTML of a pen. */
internal fun getLegacyPenHtmlFingerprint(penType: String, field: FieldReference, tag: String) = object : Fingerprint(
    definingClass = penType,
    returnType = "Ljava/lang/String;",
    parameters = listOf(),
    filters = listOf(
        newInstance("Ljava/lang/StringBuilder;", location = MatchFirst()),
        fieldAccess(reference = field),
        string(tag, location = MatchAfterWithin(5)),
    )
) {}

/**
 * Opening or closing HTML of the legacy caption pen, YouTube 21.49+. The parameter skips
 * the builder when the pen has no color or italic. The closing method no longer reads the
 * color field, so with [closing] it matches the italic tag and the color check after it.
 */
internal fun getLegacyPenHtml2149Fingerprint(penType: String, italicField: FieldReference, closing: Boolean) =
    object : Fingerprint(
        definingClass = penType,
        returnType = "Ljava/lang/String;",
        parameters = listOf("Z"),
        filters = listOf(
            newInstance("Ljava/lang/StringBuilder;"),
            fieldAccess(reference = italicField),
        ) + if (closing) listOf(
            string("</I>", location = MatchAfterWithin(5)),
            opcode(Opcode.IF_EQZ, location = MatchAfterWithin(5)),
            string("</font>", location = MatchAfterWithin(3)),
        ) else listOf(
            string("<I>", location = MatchAfterWithin(5)),
        )
    ) {}

/**
 * Flag of the caption text builder: append the text of a window to a shared buffer
 * and decode it when it is shown, instead of when the track is parsed.
 */
internal const val LAZY_CAPTION_TEXT_FLAG = 45881104L

/** Caption text builder constructor, which reads [LAZY_CAPTION_TEXT_FLAG]. 21.46+ */
internal object LazyCaptionTextFlagFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(literal(LAZY_CAPTION_TEXT_FLAG)),
)

/**
 * Older flag of the caption text builder: link the text of a window to its earlier text
 * instead of copying it, and decode it when it is shown.
 */
internal const val LINKED_CAPTION_TEXT_FLAG = 45788117L

/** Caption text builder constructor, which reads [LINKED_CAPTION_TEXT_FLAG]. 21.23 - 21.45 */
internal object LinkedCaptionTextFlagFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(literal(LINKED_CAPTION_TEXT_FLAG)),
)

/** Normalizes the legacy caption HTML before it is decoded. */
internal object LegacyCaptionHtmlNormalizerFingerprint : Fingerprint(
    returnType = "Ljava/lang/CharSequence;",
    // 21.49+ adds a boolean parameter.
    filters = listOf(
        string("br/"),
        string("font"),
        string("color="),
        opcode(Opcode.RETURN_OBJECT, location = MatchBeforeAnywhere()),
    ),
)

/**
 * Decoders of the legacy caption HTML. YouTube 21.46+ no longer uses `android.text.Html`.
 */
internal object LegacyCaptionHtmlDecoderFingerprint : Fingerprint(
    filters = listOf(
        methodCall(reference = { LegacyCaptionHtmlNormalizerFingerprint.originalMethod }),
        methodCall(smali = "Landroid/text/Html;->fromHtml(Ljava/lang/String;)Landroid/text/Spanned;",
            location = MatchAfterWithin(10)),
    )
)

/** Outline span of rich captions. */
internal object CaptionOutlineSpanConstructorFingerprint : Fingerprint(
    superclass = "Landroid/text/style/ReplacementSpan;",
    name = "<init>",
    parameters = listOf("Ljava/lang/Integer;", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/lang/Integer;"),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I", location = MatchAfterWithin(3)),
    )
)

/** Draws the line background and the text of a caption row. */
internal object CaptionRowDrawFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    name = "onDraw",
    returnType = "V",
    parameters = listOf("Landroid/graphics/Canvas;"),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/Color;->alpha(I)I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/graphics/Path;",
            location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/text/TextPaint;",
            location = MatchAfterWithin(3)),
        methodCall(smali = "Landroid/graphics/Canvas;->drawPath(Landroid/graphics/Path;Landroid/graphics/Paint;)V",
            location = MatchAfterWithin(3)),
        // Outline layout, then the fill layout.
        methodCall(smali = "Landroid/text/StaticLayout;->draw(Landroid/graphics/Canvas;)V"),
        methodCall(smali = "Landroid/text/StaticLayout;->draw(Landroid/graphics/Canvas;)V",
            location = MatchAfterWithin(3)),
    )
)

/** Caption row edge type, read when choosing the layout to draw. */
internal object CaptionRowEdgeTypeFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    returnType = "Landroid/text/StaticLayout;",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I", location = MatchFirst()),
        string("Edge type %d is not supported."),
    )
)

/** Caption window of the alternate presenter, which lays out its rows itself. */
internal object AlternateCaptionWindowSetterFingerprint : Fingerprint(
    superclass = SUBTITLE_WINDOW_VIEW_CLASS,
    returnType = "V",
    parameters = { listOf(captionCueType) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { captionCueType }),
        methodCall(smali = "Ljava/util/List;->clear()V"),
        // Split the visible text, then the full text.
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/util/List;", "Ljava/lang/CharSequence;"),
            returnType = "V"
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/util/List;", "Ljava/lang/CharSequence;"),
            returnType = "V",
            location = MatchAfterWithin(2)
        )
    )
)

/** The alternate caption window has one caption row that is only used to measure. */
internal object AlternateCaptionWindowConstructorFingerprint : Fingerprint(
    classFingerprint = AlternateCaptionWindowSetterFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { CaptionRowLayoutFingerprint.originalClassDef }),
    )
)

/** Applies the user line background color to the rows of the alternate caption window. */
internal object AlternateCaptionWindowBackgroundFingerprint : Fingerprint(
    classFingerprint = AlternateCaptionWindowSetterFingerprint,
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I"),
        methodCall(
            definingClass = { CaptionRowLayoutFingerprint.originalClassDef },
            name = "setBackgroundColor",
            parameters = listOf("I"),
            returnType = "V"
        ),
    ),
)

internal object AlternateCaptionWindowMeasureFingerprint : Fingerprint(
    classFingerprint = AlternateCaptionWindowSetterFingerprint,
    name = "onMeasure",
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        fieldAccess(
            reference = { AlternateCaptionWindowBackgroundFingerprint.instructionMatches[0].fieldReference },
            opcode = Opcode.IGET
        ),
    )
)

/** Row alignment of the alternate caption window, 34 (bottom center) without a cue. */
internal object AlternateCaptionWindowLayoutFingerprint : Fingerprint(
    classFingerprint = AlternateCaptionWindowSetterFingerprint,
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
    filters = listOf(
        fieldAccess(
            reference = { AlternateCaptionWindowSetterFingerprint.instructionMatches[0].fieldReference },
            opcode = Opcode.IGET_OBJECT
        ),
        fieldAccess(
            reference = { CaptionCueToStringFingerprint.instructionMatches[4].fieldReference },
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(3)
        ),
        fieldAccess(
            reference = { CaptionSettingsPlacementFingerprint.instructionMatches[0].fieldReference },
            opcode = Opcode.IGET,
            location = MatchAfterImmediately()
        ),
        literal(34, location = MatchAfterWithin(3)),
    )
)

/**
 * Presenters that reuse a caption window if its cue is equal to the new cue.
 */
internal object CaptionWindowReuseFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;->equals(Ljava/lang/Object;)Z"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_NEZ, location = MatchAfterImmediately()),
        methodCall(definingClass = SUBTITLE_WINDOW_VIEW_CLASS, name = "setTag", location = MatchAfterWithin(3)),
        methodCall(definingClass = SUBTITLE_WINDOW_VIEW_CLASS, parameters = { listOf(captionCueType) }, returnType = "V",
            location = MatchAfterWithin(3)),
    )
)

/**
 * Layout of the alternate presenter, which lays out the windows itself instead of a per window method.
 */
internal object AlternateCaptionPresenterLayoutFingerprint : Fingerprint(
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
    filters = listOf(
        // Cues by window id.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/util/SparseArray;"),
        methodCall(smali = "Landroid/util/SparseArray;->size()I", location = MatchAfterImmediately()),
        // Windows by window id.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Landroid/util/SparseArray;",
            location = MatchAfterWithin(5)),
        methodCall(smali = "Landroid/util/SparseArray;->keyAt(I)I", location = MatchAfterWithin(3)),
        methodCall(smali = "Landroid/util/SparseArray;->get(I)Ljava/lang/Object;", location = MatchAfterWithin(5)),
        methodCall(smali = "Landroid/util/SparseArray;->valueAt(I)Ljava/lang/Object;", location = MatchAfterWithin(10)),
        methodCall(definingClass = SUBTITLE_WINDOW_VIEW_CLASS, name = "layout", parameters = listOf("I", "I", "I", "I")),
    )
)

internal object AlternateCaptionPresenterFingerprint : Fingerprint(
    classFingerprint = AlternateCaptionPresenterLayoutFingerprint,
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        methodCall(definingClass = SUBTITLE_WINDOW_VIEW_CLASS, parameters = { listOf(captionCueType) }, returnType = "V"),
    )
)

/**
 * Non-scrolling branch of the caption sampler, which searches the text history of a window
 * and then reads the text of the found cue and of the last cue with the same time.
 */
internal object CaptionSamplerTextReadsFingerprint : Fingerprint(
    classFingerprint = CaptionWindowsConstructorFingerprint,
    returnType = "Ljava/util/List;",
    parameters = listOf("J"),
    filters = listOf(
        // Text history of the window.
        fieldAccess(opcode = Opcode.IGET_OBJECT),
        literal(0, opcodes = listOf(Opcode.CONST_4), location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("J", "Z"),
            returnType = "I",
            location = MatchAfterImmediately()
        ),
        // Text list of the history.
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/List;", location = MatchAfterWithin(8)),
        methodCall(smali = "Ljava/util/List;->get(I)Ljava/lang/Object;", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        checkCast("Ljava/lang/CharSequence;", location = MatchAfterImmediately()),
        methodCall(
            parameters = listOf("Ljava/lang/CharSequence;"),
            returnType = "Ljava/lang/CharSequence;",
            location = MatchAfterImmediately()
        ),
        methodCall(smali = "Ljava/util/List;->get(I)Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        checkCast("Ljava/lang/CharSequence;", location = MatchAfterImmediately()),
        methodCall(
            parameters = listOf("Ljava/lang/CharSequence;"),
            returnType = "Ljava/lang/CharSequence;",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Text history of a caption window, with the start times, end times and texts in that order.
 */
internal object CaptionTextHistoryConstructorFingerprint : Fingerprint(
    definingClass = { CaptionSamplerTextReadsFingerprint.instructionMatches[2].methodReference.definingClass },
    name = "<init>",
    returnType = "V",
    filters = listOf(
        methodCall(smali = "Lj$/util/DesugarCollections;->unmodifiableList(Ljava/util/List;)Ljava/util/List;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/util/List;",
            location = MatchAfterImmediately()),
        methodCall(smali = "Lj$/util/DesugarCollections;->unmodifiableList(Ljava/util/List;)Ljava/util/List;",
            location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/util/List;",
            location = MatchAfterImmediately()),
        methodCall(smali = "Lj$/util/DesugarCollections;->unmodifiableList(Ljava/util/List;)Ljava/util/List;",
            location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/util/List;",
            location = MatchAfterImmediately()),
    )
)

/**
 * Caption window of a timeline, created with its window id and text history.
 */
internal object CaptionTimelineWindowConstructorFingerprint : Fingerprint(
    definingClass = { CaptionSamplerTextReadsFingerprint.instructionMatches[0].fieldReference.definingClass },
    name = "<init>",
    returnType = { "V" },
    parameters = { listOf("I", CaptionTextHistoryConstructorFingerprint.originalClassDef, "L") },
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = { CaptionTextHistoryConstructorFingerprint.originalClassDef }),
        opcode(Opcode.RETURN_VOID),
    )
)

internal const val SABR_FORMAT_ID_CLASS =
    $$"Lcom/google/android/apps/youtube/proto/streaming/FormatIdOuterClass$FormatId;"

/**
 * Track type enum of SABR streams.
 */
internal object SabrTrackTypeEnumFingerprint : Fingerprint(
    name = "<clinit>",
    returnType = "V",
    filters = listOf(
        string("TRACK_TYPE_AUDIO"),
        methodCall(name = "<init>", location = MatchAfterWithin(4)),
        fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
    )
)

/** Creates a caption selection event with the nonce of its playback. */
internal object CaptionSelectionEventConstructorFingerprint : Fingerprint(
    definingClass = { captionSelectionEventType },
    name = "<init>",
    parameters = { listOf(captionTrackType, "L", "I", "Ljava/lang/String;") },
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
    )
)

private val captionSelectionEventType
    get() = SubtitleManagerFingerprint.originalMethod.parameterTypes.single()

/**
 * Entry of the caption track selections, which creates the event with the playback nonce
 * of the subtitle manager.
 */
internal object CaptionSelectionEventCreatorFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    parameters = { listOf(captionTrackType, "L", "I") },
    filters = listOf(
        methodCall(definingClass = "this", parameters = listOf(), returnType = "Ljava/lang/String;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            definingClass = { captionSelectionEventType },
            name = "<init>",
            location = MatchAfterImmediately()
        ),
    )
)

/** Sets the video ID of a caption track. */
private object CaptionTrackBuilderVideoIdFingerprint : Fingerprint(
    classFingerprint = CaptionTrackBuilderBuildFingerprint,
    returnType = "V",
    parameters = listOf("Ljava/lang/String;"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string("Null videoId"),
    )
)

/** Copies the video ID of a caption track to the track builder. */
internal object CaptionTrackVideoIdFingerprint : Fingerprint(
    classFingerprint = CaptionTrackBuilderBuildFingerprint,
    name = "<init>",
    parameters = { listOf(captionTrackType) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = { captionTrackType }, type = "Ljava/lang/String;"),
        fieldAccess(
            reference = { CaptionTrackBuilderVideoIdFingerprint.instructionMatches[0].fieldReference },
            opcode = Opcode.IPUT_OBJECT,
            location = MatchAfterImmediately()
        ),
    )
)

/** If a caption track is forced. */
internal object ForcedCaptionTrackFingerprint : Fingerprint(
    classFingerprint = SubtitleManagerFingerprintClassFingerprint,
    isStatic = true,
    returnType = { "Z" },
    parameters = { listOf(captionTrackType) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = { captionTrackType }, type = "Z"),
    )
)

/** Selects the caption track again after the audio track changed. */
internal object CaptionAudioChangeFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        checkCast({ CurrentAudioVideoFormatToStringFingerprint.originalClassDef }),
        // Some versions, such as 21.40, move this code to the end of the method.
        fieldAccess(
            reference = { SubtitleManagerSelectedTrackFingerprint.instructionMatches.last().fieldReference },
            opcode = Opcode.IGET_OBJECT
        ),
        methodCall(reference = { ForcedCaptionTrackFingerprint.originalMethod }, location = MatchAfterImmediately()),
        fieldAccess(
            reference = { SubtitleManagerSelectedTrackFingerprint.instructionMatches.last().fieldReference },
            opcode = Opcode.IGET_OBJECT,
            location = MatchAfterWithin(4)
        ),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { captionTrackType },
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        methodCall(
            parameters = listOf("Ljava/lang/String;"),
            returnType = { captionTrackType },
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
    )
)

/** Writes audio to the native audio track. */
internal object AudioSinkWriteFingerprint : Fingerprint(
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall("Landroid/media/AudioTrack;->write(Ljava/nio/ByteBuffer;II)I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_GEZ, location = MatchAfterImmediately()),
    )
)

/**
 * Write error path of the audio sink, which reads the active configuration and its input format.
 * The class fingerprint scopes the catch path to the same sink instead of bounding its distance from AudioTrack.write.
 */
internal object AudioSinkInputFormatFingerprint : Fingerprint(
    classFingerprint = AudioSinkWriteFingerprint,
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        opcode(Opcode.MOVE_EXCEPTION),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "L", location = MatchAfterWithin(22)),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "L", location = MatchAfterImmediately()),
        methodCall(name = "<init>", parameters = listOf("I", "L", "Z"), location = MatchAfterImmediately()),
    )
)

private object PlaybackStatsFingerprint : Fingerprint(
    strings = listOf("Null multiAudioTrackId"),
)

internal object PlaybackStatsVideoIdFingerprint : Fingerprint(
    classFingerprint = PlaybackStatsFingerprint,
    returnType = "V",
    filters = listOf(
        string("ns"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string("docid", location = MatchAfterImmediately()),
        string("ver"),
    ),
)

internal object PlaybackStatsNonceFingerprint : Fingerprint(
    classFingerprint = PlaybackStatsFingerprint,
    returnType = "V",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string("cpn", location = MatchAfterImmediately()),
        methodCall(parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;"),
            location = MatchAfterImmediately()),
        string("docid", location = MatchAfterWithin(14)),
    ),
)

internal object PlaybackStatsAudioFormatFingerprint : Fingerprint(
    classFingerprint = PlaybackStatsFingerprint,
    returnType = "V",
    parameters = { listOf(CurrentAudioVideoFormatToStringFingerprint.originalClassDef) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = { FormatStreamModelToStringFingerprint.originalClassDef }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = { FormatStreamModelToStringFingerprint.originalClassDef }),
        methodCall(definingClass = { FormatStreamModelToStringFingerprint.originalClassDef }, returnType = "Ljava/lang/String;"),
    ),
)

/**
 * Getter of a format stream model that reads a value of its audio track.
 */
internal class AudioFormatFieldFingerprint(
    formatField: FieldReference,
    getter: MethodReference,
    readOpcode: Opcode,
    returnOpcode: Opcode
) : Fingerprint(
    classFingerprint = FormatStreamModelToStringFingerprint,
    name = getter.name,
    returnType = getter.returnType,
    filters = listOf(
        fieldAccess(reference = formatField, location = MatchFirst()),
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = formatField.type,
            location = MatchAfterImmediately()
        ),
        fieldAccess(opcode = readOpcode, type = getter.returnType),
        opcode(returnOpcode, location = MatchAfterImmediately())
    )
)

/** Audio track ID of a format stream model. */
internal val audioTrackIdMethod
    get() = FormatStreamModelToStringFingerprint.originalMethod.findMethodFromToString("audioTrackId=")

/** Media format class of the audio sink. */
private val audioFormatType
    get() = AudioSinkInputFormatFingerprint.instructionMatches[2].fieldReference.type

/**
 * Creates the media format of a format stream model. Its builder copies the same
 * track ID getter that is used for playback stats.
 */
internal object AudioFormatBuilderFingerprint : Fingerprint(
    classFingerprint = FormatStreamModelToStringFingerprint,
    returnType = { audioFormatType },
    parameters = { listOf() },
    filters = listOf(
        methodCall(reference = { audioTrackIdMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/String;", location = MatchAfterImmediately()),
        methodCall(definingClass = { audioFormatType }, name = "<init>", location = MatchAfterWithin(5)),
    )
)

/** Creates a media format from its builder, and matches at the normalized track ID. */
internal object AudioFormatConstructorFingerprint : Fingerprint(
    definingClass = { audioFormatType },
    name = "<init>",
    parameters = { listOf(AudioFormatBuilderFingerprint.instructionMatches[2].fieldReference.definingClass) },
    filters = listOf(
        fieldAccess(
            reference = { AudioFormatBuilderFingerprint.instructionMatches[2].fieldReference },
            opcode = Opcode.IGET_OBJECT
        ),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
    )
)

internal object AudioFormatEqualsFingerprint : Fingerprint(
    definingClass = { audioFormatType },
    name = "equals",
    parameters = listOf("Ljava/lang/Object;"),
    filters = listOf(
        checkCast({ audioFormatType }),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I", location = MatchAfterImmediately()),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I", location = MatchAfterImmediately()),
    )
)

/**
 * Publishes the media format of a SABR stream, which then is passed to the stream of the format.
 */
internal object SabrFormatPublishFingerprint : Fingerprint(
    returnType = "V",
    parameters = { listOf(audioFormatType) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = SABR_FORMAT_ID_CLASS),
        methodCall(definingClass = { audioFormatType }, name = "<init>", parameters = listOf("L")),
        // Stream of the format.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterWithin(3)),
    )
)

/**
 * Stream of a SABR format, which stores its track type.
 */
internal object SabrStreamTrackTypeFingerprint : Fingerprint(
    definingClass = { SabrFormatPublishFingerprint.instructionMatches.last().fieldReference.type },
    name = "<init>",
    returnType = "V",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { SabrTrackTypeEnumFingerprint.originalClassDef }
        ),
    )
)

/**
 * Copies the language of a media format to a format builder.
 */
internal object SabrFormatCopyFingerprint : Fingerprint(
    returnType = "V",
    filters = listOf(
        fieldAccess(
            reference = { AudioFormatConstructorFingerprint.instructionMatches.last().fieldReference },
            opcode = Opcode.IGET_OBJECT
        ),
        fieldAccess(
            reference = { AudioFormatBuilderFingerprint.instructionMatches[2].fieldReference },
            opcode = Opcode.IPUT_OBJECT,
            location = MatchAfterImmediately()
        ),
    )
)

/** Resolves the MediaPeriod UID of the active configuration of the audio sink. */
internal object AudioSinkTimelineFingerprint : Fingerprint(
    classFingerprint = AudioSinkWriteFingerprint,
    returnType = "V",
    parameters = listOf("J"),
    filters = listOf(
        fieldAccess(
            reference = { AudioSinkInputFormatFingerprint.instructionMatches[1].fieldReference },
            opcode = Opcode.IGET_OBJECT
        ),
        // Timeline.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { AudioSinkInputFormatFingerprint.instructionMatches[2].fieldReference.definingClass },
            type = "L",
            location = MatchAfterImmediately()
        ),
        // UID of the period.
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            definingClass = { AudioSinkInputFormatFingerprint.instructionMatches[2].fieldReference.definingClass },
            type = "Ljava/lang/Object;",
            location = MatchAfterImmediately()
        ),
        // Period of the timeline.
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/Object;", "L"),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
    )
)

private val timelineType
    get() = AudioSinkTimelineFingerprint.instructionMatches[1].fieldReference.type

internal object TimelinePeriodIndexFingerprint : Fingerprint(
    definingClass = { timelineType },
    returnType = "I",
    parameters = listOf("Ljava/lang/Object;"),
)

/**
 * The VOD media item carries the same native session object as YouTube's media event listener.
 */
private object VodMediaSourceFingerprint : Fingerprint(
    name = "<init>",
    filters = listOf(
        string("VodMediaSource"),
        fieldAccess("Landroid/net/Uri;->EMPTY:Landroid/net/Uri;", opcode = Opcode.SGET_OBJECT,
            location = MatchAfterWithin(4)),
        methodCall(name = "<init>", parameters = listOf("L", "L"), location = MatchAfterWithin(5)),
        fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/Object;", location = MatchAfterImmediately()),
    )
)

/** Constructor of the media item tag, with the session object that owns it. */
private val mediaOwnerTag
    get() = VodMediaSourceFingerprint.instructionMatches[2].methodReference

private val mediaOwnerType
    get() = mediaOwnerTag.parameterTypes[1]

/** Session object of a timeline window. */
internal object TimelineWindowOwnerFingerprint : Fingerprint(
    definingClass = { mediaOwnerTag.definingClass },
    isStatic = true,
    returnType = { mediaOwnerType },
    parameters = { listOf("L") },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "L"),
        // The owner of the media item, or in 21.50+ the media item tag that holds it.
        methodCall(
            definingClass = { mediaOwnerTag.definingClass },
            parameters = listOf("L"),
            location = MatchAfterImmediately()
        ),
    )
)

/** Session object of a timeline period. */
internal object TimelinePeriodOwnerFingerprint : Fingerprint(
    returnType = { mediaOwnerType },
    parameters = { listOf(timelineType, "L") },
    filters = listOf(
        methodCall(reference = { AudioSinkTimelineFingerprint.instructionMatches[3].methodReference }),
        // Index of the window.
        fieldAccess(
            opcode = Opcode.IGET,
            definingClass = { AudioSinkTimelineFingerprint.instructionMatches[3].methodReference.returnType },
            type = "I",
            location = MatchAfterImmediately()
        ),
        // Followed by the window owner call, which 21.50+ inlines.
        methodCall(definingClass = { timelineType }, parameters = listOf("I", "L", "J"), returnType = "L"),
    )
)

/** Stores the playback nonce of a session object. */
internal object MediaOwnerConstructorFingerprint : Fingerprint(
    definingClass = { mediaOwnerType },
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;"),
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = "Ljava/lang/String;",
            location = MatchAfterImmediately()
        ),
    )
)

/** Finds the format stream model of a SABR format in the formats of the session object. */
internal object SabrFormatLookupFingerprint : Fingerprint(
    returnType = { FormatStreamModelToStringFingerprint.originalClassDef },
    parameters = { listOf(SABR_FORMAT_ID_CLASS) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = { mediaOwnerType }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/List;", location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(SABR_FORMAT_ID_CLASS, "Ljava/util/List;"),
            returnType = { FormatStreamModelToStringFingerprint.originalClassDef },
            location = MatchAfterImmediately()
        ),
    )
)

/** Finds the format stream model of a SABR format in a list. */
internal object SabrFormatCatalogFingerprint : Fingerprint(
    definingClass = { SabrFormatLookupFingerprint.instructionMatches[2].methodReference.definingClass },
    returnType = { FormatStreamModelToStringFingerprint.originalClassDef },
    parameters = { listOf(SABR_FORMAT_ID_CLASS, "Ljava/util/List;") },
    filters = listOf(
        methodCall(
            opcode = Opcode.INVOKE_STATIC,
            parameters = { listOf(SABR_FORMAT_ID_CLASS, FormatStreamModelToStringFingerprint.originalClassDef) },
            returnType = "Z"
        ),
    )
)

/**
 * Updates if the captions item of the player menu is available.
 */
internal object CaptionMenuItemAvailabilityFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("L"),
    filters = listOf(
        opcode(Opcode.CHECK_CAST),
        fieldAccess(opcode = Opcode.IPUT_BOOLEAN, type = "Z", location = MatchAfterImmediately()),
        opcode(Opcode.XOR_INT_LIT8, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_INTERFACE,
            parameters = listOf(),
            returnType = "L",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        string("menu_item_captions", location = MatchAfterImmediately()),
        methodCall(smali = "Ljava/lang/Boolean;->valueOf(Z)Ljava/lang/Boolean;", location = MatchAfterImmediately()),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;", "Ljava/lang/Boolean;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
    )
)

/**
 * The provider of the captions item of the player menu.
 * [CaptionMenuItemAvailabilityFingerprint] is in a different class and writes a field of the provider.
 */
internal val captionMenuProviderType
    get() = CaptionMenuItemAvailabilityFingerprint.instructionMatches[1].fieldReference.definingClass

internal object CaptionMenuItemConstructorFingerprint : Fingerprint(
    definingClass = { captionMenuProviderType },
    name = "<init>",
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Landroid/content/Context;"),
    )
)

/**
 * Updates the summary of the captions item of the player menu.
 */
internal object CaptionMenuItemSummaryFingerprint : Fingerprint(
    definingClass = { captionMenuProviderType },
    returnType = "V",
    filters = listOf(
        methodCall(reference = { CaptionMenuItemAvailabilityFingerprint.instructionMatches[4].methodReference }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;",
            location = MatchAfterImmediately()),
        string("menu_item_captions", location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            definingClass = { CaptionMenuItemAvailabilityFingerprint.instructionMatches[4].methodReference.returnType },
            parameters = listOf("Ljava/lang/String;", "Ljava/lang/String;"),
            returnType = "V",
            location = MatchAfterImmediately()
        )
    )
)

/**
 * Creates the captions row of the player menu once, and then returns it.
 */
internal object CaptionMenuRowFingerprint : Fingerprint(
    definingClass = { captionMenuProviderType },
    returnType = "L",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IGET_OBJECT,
            reference = { CaptionMenuItemSummaryFingerprint.instructionMatches[2].fieldReference }
        ),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("Ljava/lang/String;"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        // Shared return of the row.
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        methodCall(smali = "Ljava/lang/Object;->getClass()Ljava/lang/Class;", location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_OBJECT, location = MatchAfterImmediately()),
    )
)

/**
 * Opens the captions panel from the captions row of the player menu.
 */
internal object CaptionMenuOpenFingerprint : Fingerprint(
    definingClass = { captionMenuProviderType },
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        opcode(Opcode.NEW_INSTANCE),
        methodCall(opcode = Opcode.INVOKE_DIRECT, name = "<init>", parameters = listOf("Ljava/lang/Object;", "I")),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", location = MatchAfterImmediately()),
        methodCall(
            opcode = Opcode.INVOKE_VIRTUAL,
            parameters = listOf("L"),
            returnType = "V",
            location = MatchAfterImmediately()
        ),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
    )
)

internal object MainActivityStartActivityForResultFingerprint : Fingerprint(
    definingClass = YOUTUBE_MAIN_ACTIVITY_CLASS_TYPE,
    name = "startActivityForResult",
    returnType = "V",
    parameters = listOf("Landroid/content/Intent;", "I", "Landroid/os/Bundle;"),
)

private const val BOTTOM_SHEET_BEHAVIOR_CLASS = "Lcom/google/android/material/bottomsheet/BottomSheetBehavior;"

internal object BottomSheetBehaviorFromViewFingerprint : Fingerprint(
    definingClass = BOTTOM_SHEET_BEHAVIOR_CLASS,
    returnType = BOTTOM_SHEET_BEHAVIOR_CLASS,
    parameters = listOf("Landroid/view/View;"),
    filters = listOf(
        string("The view is not associated with BottomSheetBehavior"),
    )
)

internal object BottomSheetBehaviorSetStateFingerprint : Fingerprint(
    definingClass = BOTTOM_SHEET_BEHAVIOR_CLASS,
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        string("Cannot set state: 5"),
    )
)

/**
 * Playback modality of a player. The matched field is the surface of the player view,
 * which is null if no view shows the video.
 */
internal object PlaybackModalitySurfaceFingerprint : Fingerprint(
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("Z"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this"),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        string("Error: no UI elements available to display video"),
    )
)

internal object PlaybackModalitySurfaceViewFingerprint : Fingerprint(
    definingClass = { PlaybackModalitySurfaceFingerprint.instructionMatches.first().fieldReference.type },
    returnType = "Landroid/view/ViewGroup;",
    parameters = listOf(),
)

internal object PlayerControllerModalityFingerprint : Fingerprint(
    classFingerprint = PlayerInitFingerprint,
    name = "<init>",
    filters = listOf(
        fieldAccess(
            opcode = Opcode.IPUT_OBJECT,
            definingClass = "this",
            type = { PlaybackModalitySurfaceFingerprint.originalClassDef }
        )
    )
)

/**
 * 21.42+ Unwraps a playback session wrapper to the session it wraps.
 */
internal fun playbackSessionUnwrapFingerprint(sessionType: String) = Fingerprint(
    isStatic = true,
    returnType = sessionType,
    parameters = listOf(sessionType),
    filters = listOf(
        opcode(Opcode.INSTANCE_OF),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterImmediately()),
        methodCall(parameters = listOf(), returnType = sessionType, location = MatchAfterImmediately()),
    )
)

private object ElementSheetFragmentFingerprint : Fingerprint(
    returnType = "Landroid/view/View;",
    parameters = listOf("Landroid/view/LayoutInflater;", "Landroid/view/ViewGroup;", "Landroid/os/Bundle;"),
    filters = listOf(
        string("ELEMENT_BOTTOM_SHEET_FRAGMENT_KEY"),
        string("Error decoding Element"),
    )
)

private val captionSheetBinderParameters
    get() = listOf("Ljava/util/List;", "Landroid/support/v7/widget/RecyclerView;", "L", "L", "L", "L", "L", "L", "L") +
            (if (is_21_47_or_greater) listOf("Ljava/lang/Object;", "Ljava/util/Map;") else listOf()) +
            (if (is_21_50_or_greater) listOf("L") else listOf())

/**
 * Creates the native caption sheet. Both branches call the same binder,
 * and the second branch first converts the list of elements.
 */
internal object CaptionSheetFactoryFingerprint : Fingerprint(
    classFingerprint = ElementSheetFragmentFingerprint,
    returnType = "Lj$/util/Optional;",
    parameters = listOf(),
    filters = listOf(
        methodCall(parameters = { captionSheetBinderParameters }, returnType = "L"),
        methodCall(parameters = { captionSheetBinderParameters }, returnType = "L"),
        string("bottom_sheet_scroll_position_key"),
    )
)

/** Converts the list of elements to sheet rows before calling the binder. */
internal fun getCaptionSheetRowConversionFingerprint(method: Method, binder: MethodReference) =
    methodFiltersFingerprint(
        method,
        methodCall(parameters = listOf("Ljava/util/List;"), returnType = "L"),
        methodCall(reference = binder),
    )

/** Field of the sheet rows. */
internal fun getCaptionSheetRowsFingerprint(factory: Method, rowsType: String) =
    methodFiltersFingerprint(
        factory,
        fieldAccess(type = rowsType, opcode = Opcode.IGET_OBJECT),
    )

/** Clears the retained rows, and casts each entry to the concrete row type. */
internal fun getCaptionSheetRowClearFingerprint(rows: FieldReference) = object : Fingerprint(
    definingClass = rows.definingClass,
    returnType = "V",
    parameters = listOf(),
    filters = listOf(
        fieldAccess(reference = rows, opcode = Opcode.IGET_OBJECT),
        methodCall(smali = "Ljava/util/List;->get(I)Ljava/lang/Object;"),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.CHECK_CAST, location = MatchAfterWithin(3)),
        fieldAccess(reference = rows, opcode = Opcode.IPUT_OBJECT),
    )
) {}

internal fun getCaptionSheetRowConstructorFingerprint(rowType: String) = object : Fingerprint(
    definingClass = rowType,
    name = "<init>",
    parameters = listOf("L"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Object;->getClass()Ljava/lang/Class;"),
        fieldAccess(definingClass = "this", opcode = Opcode.IPUT_OBJECT, location = MatchAfterWithin(3)),
    )
) {}

/** Font size setter that overrides [CaptionWindowFontSizeFingerprint] without calling it. */
internal object AlternateCaptionWindowFontSizeFingerprint : Fingerprint(
    classFingerprint = AlternateCaptionWindowSetterFingerprint,
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        methodCall(smali = "Ljava/lang/Math;->abs(F)F"),
        fieldAccess(definingClass = "this", opcode = Opcode.IPUT, type = "F"),
    )
)

private const val CAPTIONING_MANAGER_CLASS = "Landroid/view/accessibility/CaptioningManager;"
internal const val PLATFORM_CAPTION_STYLE = $$"Landroid/view/accessibility/CaptioningManager$CaptionStyle;"
internal const val PLATFORM_CAPTION_TYPEFACE_METHOD =
    "$PLATFORM_CAPTION_STYLE->getTypeface()Landroid/graphics/Typeface;"
internal const val PLATFORM_CAPTION_FONT_SCALE_METHOD = "$CAPTIONING_MANAGER_CLASS->getFontScale()F"

/** Resolves the font of the caption style created by [CaptionStyleAdapterFingerprint]. */
internal object CaptionTypefaceResolverFingerprint : Fingerprint(
    returnType = "Landroid/graphics/Typeface;",
    parameters = listOf("Landroid/content/Context;", "L"),
    filters = listOf(
        methodCall(smali = PLATFORM_CAPTION_TYPEFACE_METHOD),
    )
)

/** Copies the Android caption style to the caption style of the app. */
internal object CaptionStyleAdapterFingerprint : Fingerprint(
    definingClass = { CaptionTypefaceResolverFingerprint.originalMethod.parameterTypes[1] },
    name = "<init>",
    filters = listOf(
        fieldAccess(smali = "$PLATFORM_CAPTION_STYLE->foregroundColor:I"),
    )
)

/** Provides the Android caption preferences to the player. */
internal object CaptionStyleProviderFingerprint : Fingerprint(
    returnType = { CaptionTypefaceResolverFingerprint.originalMethod.parameterTypes[1] },
    parameters = { listOf() },
    filters = listOf(
        methodCall(smali = "$CAPTIONING_MANAGER_CLASS->getUserStyle()$PLATFORM_CAPTION_STYLE"),
    )
)

internal object CaptionFontScaleFingerprint : Fingerprint(
    classFingerprint = CaptionStyleProviderFingerprint,
    returnType = "F",
    filters = listOf(
        methodCall(smali = PLATFORM_CAPTION_FONT_SCALE_METHOD),
    )
)

internal object CaptionFontScaleChangedFingerprint : Fingerprint(
    name = "onFontScaleChanged",
    parameters = listOf("F"),
    superclass = $$"Landroid/view/accessibility/CaptioningManager$CaptioningChangeListener;",
    filters = listOf(
        methodCall(definingClass = { CaptionStyleProviderFingerprint.originalClassDef }, parameters = listOf("F"), returnType = "V"),
    )
)

internal const val SPANNABLE_BUILDER_APPEND_METHOD =
    "Landroid/text/SpannableStringBuilder;->append(Ljava/lang/CharSequence;)Landroid/text/SpannableStringBuilder;"

/**
 * Styled text history, which copies the previous text and appends the new text in both timestamp paths.
 */
internal object StyledCaptionAppendFingerprint : Fingerprint(
    classFingerprint = LazyCaptionTextFlagFingerprint,
    returnType = "V",
    parameters = listOf("Ljava/lang/CharSequence;", "I", "I"),
    filters = List(2) {
        listOf(
            newInstance("Landroid/text/SpannableStringBuilder;"),
            methodCall(
                smali = "Landroid/text/SpannableStringBuilder;-><init>(Ljava/lang/CharSequence;)V",
                location = MatchAfterImmediately()
            ),
            methodCall(smali = SPANNABLE_BUILDER_APPEND_METHOD, location = MatchAfterImmediately()),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        )
    }.flatten()
)

/** Chooses between a rounded and a rectangular background path for the lines of a caption row. */
internal object CaptionRowContourFingerprint : Fingerprint(
    classFingerprint = CaptionRowLayoutFingerprint,
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
    filters = listOf(
        methodCall(smali = "Landroid/graphics/RectF;->set(FFFF)V"),
        fieldAccess(definingClass = "this", type = "Z", opcode = Opcode.IGET_BOOLEAN),
        opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
        methodCall(definingClass = "Landroid/graphics/Path;", name = "addRoundRect"),
        methodCall(definingClass = "Landroid/graphics/Path;", name = "addRect"),
    )
)

/** Samples the cues of a seek position, and posts them to an executor. */
internal object CaptionScrubPreviewFingerprint : Fingerprint(
    name = "run",
    returnType = "V",
    filters = listOf(
        methodCall(reference = { CaptionSamplerFingerprint.originalMethod }),
        opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
        opcode(Opcode.NEW_INSTANCE, location = MatchAfterWithin(3)),
        methodCall(name = "<init>", opcode = Opcode.INVOKE_DIRECT, location = MatchAfterWithin(3)),
        methodCall(
            smali = "Ljava/util/concurrent/Executor;->execute(Ljava/lang/Runnable;)V",
            location = MatchAfterWithin(5)
        ),
    )
)

/** Stores the width reserved on the left and right of the captions. */
internal object CaptionReservationsFingerprint : Fingerprint(
    classFingerprint = CaptionOverlayPresenterFingerprint,
    returnType = "V",
    parameters = listOf("I", "I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I", location = MatchFirst()),
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I", location = MatchAfterImmediately()),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
    )
)

/** Before 21.28 only the width on the left is reserved. */
internal object CaptionReservationsLegacyFingerprint : Fingerprint(
    classFingerprint = CaptionOverlayPresenterFingerprint,
    returnType = "V",
    parameters = listOf("I"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "I", location = MatchFirst()),
        opcode(Opcode.RETURN_VOID, location = MatchAfterImmediately()),
    )
)

/** Stores the font scale the user chose, and updates the font size of the caption windows. */
internal object CaptionUserScaleFingerprint : Fingerprint(
    classFingerprint = CaptionOverlayPresenterFingerprint,
    returnType = "V",
    parameters = listOf("F"),
    filters = listOf(
        fieldAccess(opcode = Opcode.IPUT, definingClass = "this", type = "F"),
        methodCall(definingClass = "this", name = "getWidth"),
        methodCall(definingClass = "this", name = "getHeight"),
    )
)

/** Applies the font size and the colors to a caption window. */
internal object CaptionWindowStyleFingerprint : Fingerprint(
    classFingerprint = CaptionOverlayPresenterFingerprint,
    returnType = "V",
    parameters = listOf(SUBTITLE_WINDOW_VIEW_CLASS),
    filters = listOf(
        methodCall(reference = { CaptionWindowFontSizeFingerprint.originalMethod }),
        opcode(Opcode.IGET_OBJECT, location = MatchAfterImmediately()),
    )
)

/** Watch player override that caches the vertical position of each caption window. */
internal object WatchCaptionPlacementFingerprint : Fingerprint(
    returnType = "V",
    parameters = { listOf(SUBTITLE_WINDOW_VIEW_CLASS, captionCueType, "I", "I", "I", "I") },
    filters = listOf(
        methodCall(smali = "Landroid/util/SparseArray;->get(I)Ljava/lang/Object;"),
        methodCall(smali = "$SUBTITLE_WINDOW_VIEW_CLASS->layout(IIII)V"),
    )
)

/** Watch player override that rewrites a single visible cue. */
internal object WatchCaptionRewriteFingerprint : Fingerprint(
    returnType = "V",
    parameters = listOf("Ljava/util/List;"),
    filters = listOf(
        methodCall(smali = "Landroid/text/TextUtils;->isEmpty(Ljava/lang/CharSequence;)Z"),
        opcode(Opcode.ADD_INT_LIT8),
        opcode(Opcode.IF_GT),
        newInstance({ captionCueType }),
        methodCall(parameters = listOf("Ljava/util/List;"), opcode = Opcode.INVOKE_SUPER),
    )
)

internal object SeekbarOnLayoutFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    name = "onLayout",
    returnType = "V",
    parameters = listOf("Z", "I", "I", "I", "I"),
)

internal object SeekbarOnTouchEventFingerprint : Fingerprint(
    classFingerprint = SeekbarFingerprint,
    name = "onTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;"),
)
