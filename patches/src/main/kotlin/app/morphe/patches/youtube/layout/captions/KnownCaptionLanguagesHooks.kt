/*
 * Caption system enhancements contributed by itolkien.
 * https://github.com/itolkien
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.checkCast
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.string
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import app.morphe.patches.shared.CurrentAudioVideoFormatToStringFingerprint
import app.morphe.patches.shared.FormatStreamModelToStringFingerprint
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.util.findMethodFromToString
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.immutable.ImmutableField
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val KNOWN_LANGUAGES =
    "Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages;"
private const val PLAYBACK_TRACE =
    "Lapp/morphe/extension/youtube/patches/captions/CaptionPlaybackTrace;"
private const val EVENT =
    $$"Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages$Event;"
private const val DISPATCHER =
    $$"Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages$Dispatcher;"
private const val CAPTION_TRACK =
    $$"Lapp/morphe/extension/youtube/patches/captions/PreferredCaptionLanguagePatch$CaptionTrackInterface;"
private const val AUTO_CAPTIONS =
    "Lapp/morphe/extension/youtube/patches/captions/AutoCaptionsPatch;"
private const val SABR_AUDIO_FORMAT =
    $$"Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages$SabrAudioFormat;"
private const val AUDIO_MODEL =
    $$"Lapp/morphe/extension/youtube/patches/captions/KnownCaptionLanguages$AudioModel;"

private data class KnownCaptionCapability(
    val dispatchIndex: Int,
    val dispatchRegister: Int,
    val audio: List<() -> Unit>,
    val dispatch: List<() -> Unit>,
    val dispatchCall: String,
)

// Fingerprint original methods are tied to the current patch input. Never reuse a plan for another APK.
private var knownCaptionCapability: KnownCaptionCapability? = null
private var knownCaptionCapabilityOwner: MethodReference? = null

private fun resolveKnownCaptionCapability(): KnownCaptionCapability? {
    if (!is_21_30_or_greater) return null
    val dispatcher = SubtitleManagerFingerprint.originalMethod
    if (knownCaptionCapabilityOwner === dispatcher) return knownCaptionCapability
    knownCaptionCapabilityOwner = dispatcher
    knownCaptionCapability = null
    try {
        val audio = mutableListOf<() -> Unit>()
        val dispatch = mutableListOf<() -> Unit>()
        val last = SubtitleManagerFingerprint.instructionMatches.last()
        val register = last.getInstruction<OneRegisterInstruction>().registerA
        prepareKnownCaptionAudioHooks(audio)
        val call = prepareKnownCaptionDispatch(DefaultCaptionTrackFingerprint.originalMethod.returnType,
            last.index, register, dispatch)
        knownCaptionCapability = KnownCaptionCapability(last.index, register, audio, dispatch, call)
    } catch (e: Exception) {
        println("Known caption languages capability unavailable: ${e.message}")
    }
    return knownCaptionCapability
}

internal fun supportedKnownCaptionLanguages(): Boolean {
    if (!is_21_30_or_greater) return false
    checkNotNull(resolveKnownCaptionCapability()) {
        "Required Known languages audio/dispatcher capability is missing on YouTube 21.30+"
    }
    return true
}

internal fun installKnownCaptionAudioHooks() {
    checkNotNull(resolveKnownCaptionCapability()).audio.forEach { it() }
}

internal fun installKnownCaptionDispatch(trackType: String, index: Int, resultRegister: Int): String {
    val capability = checkNotNull(resolveKnownCaptionCapability())
    check(trackType == DefaultCaptionTrackFingerprint.originalMethod.returnType &&
            index == capability.dispatchIndex && resultRegister == capability.dispatchRegister)
    capability.dispatch.forEach { it() }
    return capability.dispatchCall
}

private fun prepareKnownCaptionDispatch(trackType: String, index: Int, resultRegister: Int, edits: MutableList<() -> Unit>): String {
    val dispatcher = SubtitleManagerFingerprint
    val dispatcherMethod = dispatcher.method
    val eventType = dispatcherMethod.parameterTypes.single().toString()
    val selectionStore = SubtitleManagerSelectedTrackFingerprint(trackType)
    val trackRegister = selectionStore.instructionMatches.last()
        .getInstruction<TwoRegisterInstruction>().registerA

    val eventNonce = Fingerprint(
        definingClass = eventType,
        name = "<init>",
        parameters = listOf(trackType, "L", "I", "Ljava/lang/String;"),
        filters = listOf(fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = eventType, type = "Ljava/lang/String;")),
    ).instructionMatches.single().fieldReference
    val eventReason = dispatcher.instructionMatches.first().fieldReference
    check(eventReason.definingClass == eventType)
    // The subtitle manager supplies the last constructor argument when producing native CC events.
    val eventCreator = Fingerprint(
        definingClass = dispatcher.classDef.type,
        parameters = listOf(trackType, "L", "I"),
        filters = listOf(
            methodCall(definingClass = dispatcher.classDef.type, parameters = emptyList(),
                returnType = "Ljava/lang/String;"),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            methodCall(definingClass = eventType, name = "<init>",
                parameters = listOf(trackType, "L", "I", "Ljava/lang/String;"),
                location = MatchAfterImmediately()),
        ),
    ).instructionMatches
    val nonceGetter = eventCreator.first().methodReference
    check(eventCreator[1].getInstruction<OneRegisterInstruction>().registerA ==
            eventCreator[2].getInstruction<FiveRegisterInstruction>().registerG)
    edits.add {
        mutableClassDefBy(eventType).apply {
            addPatchInterface(EVENT, "patch_captionPlaybackNonce", eventNonce)
            addPatchInterface(EVENT, "patch_captionSelectionReason", eventReason)
        }
    }
    edits.add {
        dispatcher.classDef.addPatchInterface(DISPATCHER, "patch_captionPlaybackNonce", """
            invoke-virtual { p0 }, $nonceGetter
            move-result-object v0
            return-object v0
        """)
    }

    val builder = CaptionTrackBuilderSetterFingerprint("Null videoId")
    val builderVideoId = Fingerprint(
        definingClass = builder.classDef.type,
        name = builder.originalMethod.name,
        filters = listOf(fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = "Ljava/lang/String;")),
    ).instructionMatches.single().fieldReference
    val trackVideoId = Fingerprint(
        definingClass = builder.classDef.type,
        name = "<init>",
        parameters = listOf(trackType),
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = trackType, type = "Ljava/lang/String;"),
            fieldAccess(reference = builderVideoId, opcode = Opcode.IPUT_OBJECT, location = MatchAfterImmediately()),
        ),
    ).instructionMatches.first().fieldReference
    edits.add {
        mutableClassDefBy(trackType).addPatchInterface(CAPTION_TRACK, "patch_getCaptionTrackVideoId", trackVideoId)
    }

    val forcedTrack = Fingerprint(
        definingClass = dispatcher.classDef.type,
        isStatic = true,
        returnType = "Z",
        parameters = listOf(trackType),
        filters = listOf(fieldAccess(opcode = Opcode.IGET_BOOLEAN, definingClass = trackType, type = "Z")),
    ).originalMethod

    val selectedTrack = selectionStore.instructionMatches.last().fieldReference
    val audioChange = Fingerprint(
        returnType = "V",
        parameters = listOf("Ljava/lang/Object;"),
        filters = listOf(
            checkCast(CurrentAudioVideoFormatToStringFingerprint.originalClassDef.type),
            fieldAccess(reference = selectedTrack, opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(40)),
            methodCall(reference = forcedTrack, location = MatchAfterImmediately()),
            fieldAccess(reference = selectedTrack, opcode = Opcode.IGET_OBJECT, location = MatchAfterWithin(4)),
            opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = trackType, type = "Ljava/lang/String;",
                location = MatchAfterImmediately()),
            methodCall(parameters = listOf("Ljava/lang/String;"), returnType = trackType,
                location = MatchAfterImmediately()),
        ),
    )
    val read = audioChange.instructionMatches[3]
    val registers = read.getInstruction<TwoRegisterInstruction>()
    val managerRegister = registers.registerB
    val remapRegister = registers.registerA
    check(managerRegister != remapRegister && managerRegister < 16 && remapRegister < 16) {
        "Unexpected audio-change caption remap register layout"
    }
    // Preserve native lookup and its null result if the new audio has no matching caption track.
    edits.add {
        audioChange.method.addInstructions(read.index + 1, """
            invoke-static { v$managerRegister, v$remapRegister }, $KNOWN_LANGUAGES->restoreSuppressedTrackForAudioChange($DISPATCHER$CAPTION_TRACK)$CAPTION_TRACK
            move-result-object v$remapRegister
            check-cast v$remapRegister, $trackType
        """)
    }

    val helper = "patch_disableKnownLanguageCaptions"
    edits.add {
        dispatcher.classDef.addPatchInterface(
            DISPATCHER, "patch_dispatchCaptionEvent",
            """
                check-cast p1, $eventType
                invoke-virtual { p0, p1 }, $dispatcherMethod
                return-void
            """
        )
    }
    edits.add {
        dispatcher.classDef.addMethod(
            name = helper,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "Z",
            parameters = listOf(eventType, trackType, "Z"),
            smali = """
            invoke-static { p2 }, $forcedTrack
            move-result v0
            invoke-static { p0, p1, p2, p3, v0 }, $AUTO_CAPTIONS->disableAutoCaptionsForTrack($DISPATCHER$EVENT${CAPTION_TRACK}ZZ)Z
            move-result v0
            return v0
        """)
    }
    check(dispatcherMethod.p0Register < 15 && trackRegister < 16 && resultRegister < 16 &&
            selectionStore.instructionMatches.last().index < index) { "Unexpected caption dispatcher register layout" }
    return "invoke-virtual { p0, p1, v$trackRegister, v$resultRegister }, " +
            "${dispatcher.classDef.type}->$helper($eventType${trackType}Z)Z"
}

private object AudioSinkWriteFingerprint : Fingerprint(
    returnType = "V",
    parameters = emptyList(),
    filters = listOf(
        methodCall("Landroid/media/AudioTrack;->write(Ljava/nio/ByteBuffer;II)I"),
        opcode(Opcode.MOVE_RESULT, location = MatchAfterImmediately()),
        opcode(Opcode.IF_GEZ, location = MatchAfterImmediately()),
    )
)

// Scope the catch path to the same sink instead of bounding its distance from AudioTrack.write.
private object AudioSinkInputFormatFingerprint : Fingerprint(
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

private const val FORMAT_ID =
    $$"Lcom/google/android/apps/youtube/proto/streaming/FormatIdOuterClass$FormatId;"
private fun installSabrAudioFormat(
    formatTrack: FieldReference,
    builderTrack: FieldReference,
    trackId: MethodReference,
    edits: MutableList<() -> Unit>,
): FieldReference {
    val formatType = formatTrack.definingClass
    val builderType = builderTrack.definingClass
    val format = mutableClassDefBy(formatType)
    val builder = mutableClassDefBy(builderType)
    val fieldName = "patch_sabrCaptionFormat"
    val formatId = ImmutableField(formatType, fieldName, FORMAT_ID, AccessFlags.PUBLIC.value, null, null, null)
    val builderId = ImmutableField(builderType, fieldName, FORMAT_ID, AccessFlags.PUBLIC.value, null, null, null)

    val publish = Fingerprint(
        parameters = listOf(formatType),
        returnType = "V",
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = FORMAT_ID),
            methodCall(definingClass = formatType, name = "<init>", parameters = listOf(builderType)),
        ),
    )
    // The parser is shared by video and audio. Only audio participates in caption identity.
    val parser = publish.classDef
    val parserId = publish.instructionMatches.first().fieldReference
    val (holder, trackType, audioType) = parser.fields.flatMap { holder ->
        val holderClass = classDefByOrNull(holder.type) ?: return@flatMap emptyList()
        holderClass.fields.mapNotNull { trackType ->
            val enum = classDefByOrNull(trackType.type) ?: return@mapNotNull null
            if (!AccessFlags.ENUM.isSet(enum.accessFlags)) return@mapNotNull null
            val audioType = Fingerprint(
                definingClass = trackType.type,
                name = "<clinit>",
                filters = listOf(
                    string("TRACK_TYPE_AUDIO"),
                    methodCall(definingClass = trackType.type, name = "<init>", location = MatchAfterWithin(4)),
                    fieldAccess(opcode = Opcode.SPUT_OBJECT, definingClass = trackType.type,
                        type = trackType.type, location = MatchAfterImmediately()),
                ),
            ).matchAllOrNull()?.singleOrNull()?.instructionMatches?.last()?.fieldReference
                ?: return@mapNotNull null
            Triple(holder, trackType, audioType)
        }
    }.single()
    edits.add {
        format.fields.add(formatId.toMutable())
    }
    edits.add {
        builder.fields.add(builderId.toMutable())
    }
    val tag = "patch_tagSabrCaptionAudioFormat"
    edits.add {
        parser.addMethod(
            name = tag,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "V",
            parameters = listOf(formatType),
            smali = """
            iget-object v0, p0, $holder
            iget-object v0, v0, $trackType
            sget-object v1, $audioType
            if-ne v0, v1, :done
            iget-object v0, p0, $parserId
            iput-object v0, p1, $formatId
            :done
            return-void
        """)
    }
    val constructor = publish.instructionMatches.last()
    val formatRegister = constructor.getInstruction<FiveRegisterInstruction>().registerC
    check(publish.method.p0Register < 16 && formatRegister < 16)
    edits.add {
        publish.method.addInstruction(constructor.index + 1,
            "invoke-virtual { p0, v$formatRegister }, ${parser.type}->$tag($formatType)V")
    }

    val init = Fingerprint(
        definingClass = formatType,
        name = "<init>",
        parameters = listOf(builderType),
        filters = listOf(fieldAccess(reference = formatTrack, opcode = Opcode.IPUT_OBJECT)),
    )
    val initialized = init.instructionMatches.single()
    // The native constructor still uses the normalized language in the store's source register.
    val initName = "patch_initSabrCaptionFormat"
    edits.add {
        format.addMethod(
            name = initName,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "V",
            parameters = listOf(builderType),
            smali = """
            iget-object v0, p1, $builderId
            iput-object v0, p0, $formatId
            return-void
        """)
    }
    check(init.method.p0Register < 15 &&
            initialized.getInstruction<TwoRegisterInstruction>().registerB == init.method.p0Register)
    edits.add {
        init.method.addInstruction(initialized.index + 1,
            "invoke-virtual { p0, p1 }, $formatType->$initName($builderType)V")
    }

    // Format.buildUpon and both decoder PCM builders carry the same native language field.
    val copy = Fingerprint(
        returnType = "V",
        filters = listOf(
            fieldAccess(reference = formatTrack, opcode = Opcode.IGET_OBJECT),
            fieldAccess(reference = builderTrack, opcode = Opcode.IPUT_OBJECT, location = MatchAfterImmediately()),
        ),
    ).matchAll()
    check(copy.any { it.method.name == "<init>" && it.method.definingClass == builderType } &&
            copy.count { it.method.name != "<init>" } >= 2) { "Missing native audio format copies" }
    val copyName = "patch_copySabrCaptionFormat"
    edits.add {
        builder.addMethod(
            name = copyName,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "V",
            parameters = listOf(formatType),
            smali = """
            iget-object v0, p1, $formatId
            iput-object v0, p0, $builderId
            return-void
        """)
    }
    for (match in copy) {
        val code = match.method.implementation!!.instructions.toList()
        for (index in code.indices.reversed()) {
            val put = code[index]
            val get = code.getOrNull(index - 1)
            if (put.opcode != Opcode.IPUT_OBJECT || (put as ReferenceInstruction).reference != builderTrack ||
                get?.opcode != Opcode.IGET_OBJECT || (get as ReferenceInstruction).reference != formatTrack) continue
            val input = get as TwoRegisterInstruction
            val output = put as TwoRegisterInstruction
            check(input.registerA == output.registerA && input.registerA != input.registerB &&
                    output.registerA != output.registerB)
            edits.add {
                match.method.addInstruction(index + 1,
                    "invoke-virtual { v${output.registerB}, v${input.registerB} }, $builderType->$copyName($formatType)V")
            }
        }
    }

    // The sample queue deduplicates Formats before publishing them. Two SABR representations
    // can have an equal short ID with different lastModified values.
    val equals = Fingerprint(
        definingClass = formatType, name = "equals", parameters = listOf("Ljava/lang/Object;"),
        filters = listOf(
            checkCast(formatType),
            fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I", location = MatchAfterImmediately()),
            opcode(Opcode.IF_EQZ, location = MatchAfterImmediately()),
            fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "I", location = MatchAfterImmediately()),
        ),
    )
    val sameFormat = equals.instructionMatches
    val other = sameFormat.first().getInstruction<OneRegisterInstruction>().registerA
    val first = sameFormat[1].getInstruction<TwoRegisterInstruction>().registerA
    val second = sameFormat.last().getInstruction<TwoRegisterInstruction>().registerA
    check(first != second && first != other && second != other)
    edits.add {
        equals.method.addInstructions(sameFormat.first().index + 1, """
            iget-object v$first, p0, $formatId
            iget-object v$second, v$other, $formatId
            if-eq v$first, v$second, :same
            invoke-static { v$first, v$second }, Ljava/util/Objects;->equals(Ljava/lang/Object;Ljava/lang/Object;)Z
            move-result v$first
            if-nez v$first, :same
            return v$first
            :same
            nop
        """)
    }
    return formatId
}

private fun installAcceptedAudioBufferHook(edits: MutableList<() -> Unit>) {
    val output = AudioSinkWriteFingerprint
    val matches = output.instructionMatches
    // The write-error path identifies the active configuration and its input format.
    // The sink drains the current buffer before replacing this configuration with a pending one.
    val error = AudioSinkInputFormatFingerprint
    check(error.originalMethod == output.originalMethod)
    val errorMatches = error.instructionMatches
    val activeConfig = errorMatches[1].fieldReference
    val inputFormat = errorMatches[2].fieldReference
    val configRead = errorMatches[1].getInstruction<TwoRegisterInstruction>()
    val formatRead = errorMatches[2].getInstruction<TwoRegisterInstruction>()
    val exception = errorMatches[3].getInstruction<FiveRegisterInstruction>()
    check(configRead.registerB == output.method.p0Register &&
            configRead.registerA == formatRead.registerB && formatRead.registerA == exception.registerE)
    val formatType = inputFormat.type
    check(activeConfig.type == inputFormat.definingClass &&
            errorMatches[3].methodReference.parameterTypes[1].toString() == formatType) {
        "Audio write error does not refer to the active input format"
    }
    val streamModel = FormatStreamModelToStringFingerprint
    val trackId = streamModel.originalMethod.findMethodFromToString("audioTrackId=")

    // The format builder copies the same track ID getter used for playback stats.
    val builder = Fingerprint(
        definingClass = trackId.definingClass,
        returnType = formatType,
        parameters = emptyList(),
        filters = listOf(
            methodCall(reference = trackId),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/String;", location = MatchAfterImmediately()),
            methodCall(definingClass = formatType, name = "<init>", location = MatchAfterWithin(5)),
        )
    )
    val builderField = builder.instructionMatches[2].fieldReference
    val formatField = Fingerprint(
        definingClass = formatType,
        name = "<init>",
        parameters = listOf(builderField.definingClass),
        filters = listOf(
            fieldAccess(reference = builderField, opcode = Opcode.IGET_OBJECT),
            methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf("Ljava/lang/String;"),
                returnType = "Ljava/lang/String;", location = MatchAfterImmediately()),
            opcode(Opcode.MOVE_RESULT_OBJECT, location = MatchAfterImmediately()),
            fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = formatType, type = "Ljava/lang/String;",
                location = MatchAfterImmediately()),
        )
    ).instructionMatches.last().fieldReference
    val sabrFormat = installSabrAudioFormat(formatField, builderField, trackId, edits)

    // The native sink already resolves the MediaPeriod UID of its active configuration.
    val sinkTimeline = Fingerprint(
        classFingerprint = output,
        returnType = "V",
        parameters = listOf("J"),
        filters = listOf(
            fieldAccess(reference = activeConfig, opcode = Opcode.IGET_OBJECT),
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = inputFormat.definingClass, type = "L",
                location = MatchAfterImmediately()),
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = inputFormat.definingClass,
                type = "Ljava/lang/Object;", location = MatchAfterImmediately()),
            methodCall(opcode = Opcode.INVOKE_VIRTUAL, parameters = listOf("Ljava/lang/Object;", "L"),
                returnType = "L", location = MatchAfterImmediately()),
        ),
    ).instructionMatches
    val timeline = sinkTimeline[1].fieldReference
    val periodUid = sinkTimeline[2].fieldReference
    val getPeriod = sinkTimeline[3].methodReference
    val periodType = getPeriod.returnType
    check(getPeriod.definingClass == timeline.type &&
            getPeriod.parameterTypes[1].toString() == periodType)
    val indexOfPeriod = Fingerprint(
        definingClass = timeline.type,
        returnType = "I",
        parameters = listOf("Ljava/lang/Object;"),
    ).originalMethod

    // The VOD media item carries the same native session object as YouTube's media event listener.
    val ownerTag = Fingerprint(
        name = "<init>",
        filters = listOf(
            string("VodMediaSource"),
            fieldAccess("Landroid/net/Uri;->EMPTY:Landroid/net/Uri;", opcode = Opcode.SGET_OBJECT,
                location = MatchAfterWithin(4)),
            methodCall(name = "<init>", parameters = listOf("L", "L"), location = MatchAfterWithin(5)),
            fieldAccess(opcode = Opcode.IPUT_OBJECT, type = "Ljava/lang/Object;", location = MatchAfterImmediately()),
        ),
    ).instructionMatches[2].methodReference
    val ownerType = ownerTag.parameterTypes[1].toString()
    val windowOwner = Fingerprint(
        definingClass = ownerTag.definingClass,
        returnType = ownerType,
        parameters = listOf("L"),
        isStatic = true,
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = "L"),
            methodCall(definingClass = ownerTag.definingClass, parameters = listOf("L"), returnType = ownerType,
                location = MatchAfterImmediately()),
        ),
    ).originalMethod
    val windowType = windowOwner.parameterTypes.single().toString()
    val getOwner = Fingerprint(
        returnType = ownerType,
        parameters = listOf(timeline.type, "L"),
        filters = listOf(
            methodCall(reference = getPeriod),
            fieldAccess(opcode = Opcode.IGET, definingClass = periodType, type = "I", location = MatchAfterImmediately()),
            methodCall(definingClass = timeline.type, parameters = listOf("I", windowType, "J"), returnType = windowType),
            methodCall(reference = windowOwner, location = MatchAfterImmediately()),
        ),
    ).instructionMatches
    val windowIndex = getOwner[1].fieldReference
    val getWindow = getOwner[2].methodReference
    val ownerNonce = Fingerprint(
        definingClass = ownerType,
        name = "<init>",
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/lang/String;"),
            fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = ownerType, type = "Ljava/lang/String;",
                location = MatchAfterImmediately()),
        ),
    ).instructionMatches[1].fieldReference

    val nativeLookup = Fingerprint(
        parameters = listOf(FORMAT_ID),
        returnType = trackId.definingClass,
        filters = listOf(
            fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = ownerType),
            fieldAccess(opcode = Opcode.IGET_OBJECT, type = "Ljava/util/List;", location = MatchAfterImmediately()),
            methodCall(opcode = Opcode.INVOKE_STATIC, parameters = listOf(FORMAT_ID, "Ljava/util/List;"),
                returnType = trackId.definingClass, location = MatchAfterImmediately()),
        ),
    ).instructionMatches
    val ownerCatalog = nativeLookup[0].fieldReference
    val catalogList = nativeLookup[1].fieldReference
    check(ownerCatalog.type == catalogList.definingClass)
    val catalogMatcher = Fingerprint(
        definingClass = nativeLookup[2].methodReference.definingClass,
        name = nativeLookup[2].methodReference.name,
        parameters = listOf(FORMAT_ID, "Ljava/util/List;"),
        filters = listOf(methodCall(opcode = Opcode.INVOKE_STATIC,
            parameters = listOf(FORMAT_ID, trackId.definingClass), returnType = "Z")),
    ).instructionMatches.single().methodReference
    edits.add {
        mutableClassDefBy(FORMAT_ID).addPatchInterface(SABR_AUDIO_FORMAT, "patch_matchesSabrAudioFormat", """
            check-cast p1, ${trackId.definingClass}
            invoke-static { p0, p1 }, $catalogMatcher
            move-result v0
            return v0
        """, listOf(AUDIO_MODEL))
    }
    edits.add {
        mutableClassDefBy(trackId.definingClass).addPatchInterface(AUDIO_MODEL, "patch_captionAudioTrackId", """
            invoke-virtual { p0 }, $trackId
            move-result-object v0
            return-object v0
        """)
    }

    val config = mutableClassDefBy(inputFormat.definingClass)
    val cachedNonce = ImmutableField(config.type, "patch_captionAudioNonce", "Ljava/lang/String;",
        AccessFlags.PRIVATE.value, null, null, null)
    edits.add {
        config.fields.add(cachedNonce.toMutable())
    }
    val cachedOwner = ImmutableField(config.type, "patch_captionAudioOwner", ownerType,
        AccessFlags.PUBLIC.value, null, null, null)
    edits.add {
        config.fields.add(cachedOwner.toMutable())
    }
    val ownerGetter = "patch_getCaptionAudioNonce"
    edits.add {
        config.addMethod(
            name = ownerGetter,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "Ljava/lang/String;",
            smali = """
            iget-object v1, p0, $cachedNonce
            if-nez v1, :done
            iget-object v0, p0, $timeline
            iget-object v1, p0, $periodUid
            const/4 v5, 0x0
            if-eqz v0, :unavailable
            const/4 v5, 0x1
            if-eqz v1, :unavailable
            :resolve
            const/4 v5, 0x2
            invoke-virtual { v0, v1 }, $indexOfPeriod
            move-result v2
            if-ltz v2, :unavailable
            new-instance v2, $periodType
            invoke-direct { v2 }, $periodType-><init>()V
            invoke-virtual { v0, v1, v2 }, $getPeriod
            move-result-object v2
            iget v2, v2, $windowIndex
            new-instance v1, $windowType
            invoke-direct { v1 }, $windowType-><init>()V
            const-wide/16 v3, 0x0
            invoke-virtual { v0, v2, v1, v3, v4 }, $getWindow
            move-result-object v1
            invoke-static { v1 }, $windowOwner
            move-result-object v1
            const/4 v5, 0x3
            if-eqz v1, :unavailable
            move-object v0, v1
            iget-object v1, v1, $ownerNonce
            const/4 v5, 0x4
            if-eqz v1, :unavailable
            iput-object v0, p0, $cachedOwner
            :resolved
            goto :cache
            .catch Ljava/lang/RuntimeException; {:resolve .. :resolved} :failed
            :failed
            move-exception v0
            const/4 v5, 0x5
            :unavailable
            invoke-static { v5 }, $PLAYBACK_TRACE->audioOwnerUnavailable(I)V
            const-string v1, ""
            :cache
            iput-object v1, p0, $cachedNonce
            :done
            return-object v1
        """)
    }

    val helper = "patch_captionAudioWritten"
    edits.add {
        output.classDef.addMethod(
            name = helper,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "V",
            parameters = listOf("I"),
            smali = """
            if-lez p1, :done
            invoke-static {}, $KNOWN_LANGUAGES->observeAudio()Z
            move-result v0
            if-eqz v0, :done
            iget-object v0, p0, $activeConfig
            if-eqz v0, :done
            iget-object v2, v0, $inputFormat
            if-eqz v2, :done
            iget-object v3, v2, $sabrFormat
            if-nez v3, :sabr
            iget-object v1, v2, $formatField
            invoke-virtual { v0 }, ${config.type}->$ownerGetter()Ljava/lang/String;
            move-result-object v0
            invoke-static { p0, v0, v1 }, $KNOWN_LANGUAGES->onAudioBuffer(Ljava/lang/Object;Ljava/lang/String;Ljava/lang/String;)V
            goto :done
            :sabr
            invoke-virtual { v0 }, ${config.type}->$ownerGetter()Ljava/lang/String;
            move-result-object v1
            iget-object v2, v0, $cachedOwner
            const/4 v0, 0x0
            if-eqz v2, :publish
            iget-object v2, v2, $ownerCatalog
            if-eqz v2, :publish
            iget-object v0, v2, $catalogList
            :publish
            invoke-static { p0, v1, v3, v0 }, $KNOWN_LANGUAGES->onSabrAudioBuffer(Ljava/lang/Object;Ljava/lang/String;${SABR_AUDIO_FORMAT}Ljava/util/List;)V
            :done
            return-void
        """)
    }
    val method = output.method
    val result = matches[1]
    val written = result.getInstruction<OneRegisterInstruction>().registerA
    check(method.p0Register < 16 && written < 16) { "Unexpected audio sink register layout" }
    edits.add {
        method.addInstruction(result.index + 1,
            "invoke-virtual { p0, v$written }, ${output.classDef.type}->$helper(I)V")
    }
}

private object PlaybackStatsFingerprint : Fingerprint(
    strings = listOf("Null multiAudioTrackId"),
)

private object PlaybackStatsVideoIdFingerprint : Fingerprint(
    classFingerprint = PlaybackStatsFingerprint,
    returnType = "V",
    filters = listOf(
        string("ns"),
        fieldAccess(opcode = Opcode.IGET_OBJECT, definingClass = "this", type = "Ljava/lang/String;"),
        string("docid", location = MatchAfterImmediately()),
        string("ver"),
    ),
)

private object PlaybackStatsNonceFingerprint : Fingerprint(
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

private object PlaybackStatsAudioFormatFingerprint : Fingerprint(
    classFingerprint = PlaybackStatsFingerprint,
    returnType = "V",
    parameters = { listOf(CurrentAudioVideoFormatToStringFingerprint.originalClassDef) },
    filters = listOf(
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = { FormatStreamModelToStringFingerprint.originalClassDef }),
        fieldAccess(opcode = Opcode.IGET_OBJECT, type = { FormatStreamModelToStringFingerprint.originalClassDef }),
        methodCall(definingClass = { FormatStreamModelToStringFingerprint.originalClassDef }, returnType = "Ljava/lang/String;"),
    ),
)

private fun prepareKnownCaptionAudioHooks(edits: MutableList<() -> Unit>) {
    val idField = PlaybackStatsVideoIdFingerprint.instructionMatches[1].fieldReference
    val nonceField = PlaybackStatsNonceFingerprint.instructionMatches[0].fieldReference
    val event = PlaybackStatsAudioFormatFingerprint
    val format = event.instructionMatches[1].fieldReference
    val trackId = FormatStreamModelToStringFingerprint.originalMethod.findMethodFromToString("audioTrackId=")
    val helper = "patch_observeCaptionAudioFormat"
    edits.add {
        event.classDef.addMethod(
            name = helper,
            accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
            returnType = "V",
            parameters = listOf(format.definingClass),
            smali = """
            invoke-static {}, $KNOWN_LANGUAGES->observeAudio()Z
            move-result v0
            if-eqz v0, :done
            const/4 v1, 0x0
            iget-object v0, p1, $format
            if-eqz v0, :publish
            invoke-virtual { v0 }, $trackId
            move-result-object v1
            if-nez v1, :publish
            const-string v1, ""
            :publish
            iget-object v0, p0, $idField
            iget-object v2, p0, $nonceField
            invoke-static { v0, v2, v1 }, $KNOWN_LANGUAGES->onPlaybackAudioFormat(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V
            :done
            return-void
        """)
    }
    edits.add {
        event.method.addInstruction(
            0, "invoke-virtual/range { p0 .. p1 }, ${event.classDef.type}->$helper(${format.definingClass})V"
        )
    }
    installAcceptedAudioBufferHook(edits)
}
