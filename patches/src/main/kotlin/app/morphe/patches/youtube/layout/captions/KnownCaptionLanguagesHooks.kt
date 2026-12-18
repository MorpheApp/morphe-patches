/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.opcode
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.validate
import app.morphe.patcher.string
import app.morphe.patcher.util.addMethod
import app.morphe.patcher.util.addPatchInterface
import app.morphe.patcher.util.getFreeRegisterProvider
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.util.proxy.mutableTypes.MutableField.Companion.toMutable
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.ImmutableField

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

/**
 * Installs the hooks of the audio that is accepted for playback, which is the evidence
 * of the audio language. Requires YouTube 21.30+.
 */
internal fun installKnownCaptionAudioHooks() {
    hookPlaybackAudioFormat()
    hookAcceptedAudioBuffer()
}

/**
 * Hooks the native caption events of the subtitle manager. Requires YouTube 21.30+.
 *
 * @return The call that decides if the captions of an event are disabled,
 *         for the subtitle manager method at [index] with the result in [resultRegister].
 */
internal fun installKnownCaptionDispatch(index: Int, resultRegister: Int): String {
    val dispatcher = SubtitleManagerFingerprint
    val dispatcherMethod = dispatcher.method
    val eventType = dispatcherMethod.parameterTypes.single().toString()
    val selectionStore = SubtitleManagerSelectedTrackFingerprint
    val trackRegister = selectionStore.instructionMatches.last()
        .getInstruction<TwoRegisterInstruction>().registerA

    val eventNonce = CaptionSelectionEventConstructorFingerprint.instructionMatches.single().fieldReference
    val eventReason = dispatcher.instructionMatches.first().fieldReference
    // The subtitle manager supplies the last constructor argument when producing native CC events.
    val eventCreator = CaptionSelectionEventCreatorFingerprint
    val nonceGetter = eventCreator.instructionMatches.first().methodReference
    // Watch and Reel use the same manager for automatic mute/unmute (reason 4).
    // Reject before the native manager persists a choice or replaces the selected track.
    eventCreator.method.apply {
        if (validate) {
            check(p0Register in 1..12 && returnType == "V") { "Unsupported caption selection entry" }
        }
        addInstructions(0, """
            sget-boolean v0, $CAPTIONS_ACTIVE
            if-eqz v0, :native
            invoke-static { p0, p3 }, $AUTO_CAPTIONS->ignoreMuteSelection(${DISPATCHER}I)Z
            move-result v0
            if-eqz v0, :native
            return-void
            :native
            nop
        """)
    }
    mutableClassDefBy(eventType).apply {
        addPatchInterface(EVENT, "patch_captionPlaybackNonce", eventNonce)
        addPatchInterface(EVENT, "patch_captionSelectionReason", eventReason)
    }
    dispatcher.classDef.addPatchInterface(DISPATCHER, "patch_captionPlaybackNonce", """
        invoke-virtual { p0 }, $nonceGetter
        move-result-object v0
        return-object v0
    """)
    installCaptionPlayerScope(nonceGetter)

    val trackVideoId = CaptionTrackVideoIdFingerprint.instructionMatches.first().fieldReference
    mutableClassDefBy(captionTrackType).addPatchInterface(CAPTION_TRACK, "patch_getCaptionTrackVideoId", trackVideoId)

    val forcedTrack = ForcedCaptionTrackFingerprint.originalMethod

    val selectedTrack = selectionStore.instructionMatches.last().fieldReference
    val audioChange = CaptionAudioChangeFingerprint
    val lookupResultIndex = audioChange.instructionMatches.last().index
    val lookupResult = audioChange.method.getInstruction<OneRegisterInstruction>(lookupResultIndex).registerA
    val read = audioChange.instructionMatches[3]
    val registers = read.getInstruction<TwoRegisterInstruction>()
    val managerRegister = registers.registerB
    val remapRegister = registers.registerA
    if (validate) {
        check(audioChange.method.getInstruction(lookupResultIndex).opcode == Opcode.MOVE_RESULT_OBJECT &&
                managerRegister == audioChange.method.p0Register && lookupResult != managerRegister) {
            "Audio-change lookup must preserve its native manager receiver"
        }
    }
    val interval = audioChange.method.implementation!!.instructions.subList(read.index + 1, lookupResultIndex + 1)
    val written = interval.filter { it.opcode.setsRegister() }.map { (it as OneRegisterInstruction).registerA }
    val candidate = audioChange.method.getFreeRegisterProvider(read.index + 1, 1,
        written + listOf(managerRegister, remapRegister, lookupResult)).getFreeRegister4Bit()
    if (validate) {
        // The local must survive the entire native lookup, not just be free at the first hook.
        check(interval.none { it.opcode.setsRegister() && (it as OneRegisterInstruction).registerA == candidate })
    }
    audioChange.method.addInstructions(
        lookupResultIndex + 1,
        """
            if-eqz v$candidate, :unchanged
            invoke-static { v$managerRegister, v$candidate, v$lookupResult }, $KNOWN_LANGUAGES->restoreTranslationAfterAudioChange($DISPATCHER$CAPTION_TRACK$CAPTION_TRACK)$CAPTION_TRACK
            move-result-object v$lookupResult
            check-cast v$lookupResult, $captionTrackType
            :unchanged
            nop
        """
    )
    audioChange.method.addInstructions(
        read.index + 1,
        """
            const/4 v$candidate, 0x0
            if-nez v$remapRegister, :native
            invoke-static { v$managerRegister, v$remapRegister }, $KNOWN_LANGUAGES->restoreSuppressedTrackForAudioChange($DISPATCHER$CAPTION_TRACK)$CAPTION_TRACK
            move-result-object v$remapRegister
            check-cast v$remapRegister, $captionTrackType
            move-object v$candidate, v$remapRegister
            :native
            nop
        """
    )

    val helper = "patch_disableKnownLanguageCaptions"
    dispatcher.classDef.addPatchInterface(
        DISPATCHER, "patch_dispatchCaptionEvent",
        """
            check-cast p1, $eventType
            invoke-virtual { p0, p1 }, $dispatcherMethod
            return-void
        """
    )
    dispatcher.classDef.addMethod(
        name = helper,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "Z",
        parameters = listOf(eventType, captionTrackType, "Z"),
        smali = """
            sget-boolean v0, $CAPTIONS_ACTIVE
            if-nez v0, :enabled
            return p3
            :enabled
            invoke-static { p2 }, $forcedTrack
            move-result v0
            invoke-static { p0, p1, p2, p3, v0 }, $AUTO_CAPTIONS->disableAutoCaptionsForTrack($DISPATCHER$EVENT${CAPTION_TRACK}ZZ)Z
            move-result v0
            return v0
        """
    )
    return "invoke-virtual { p0, p1, v$trackRegister, v$resultRegister }, " +
            "${dispatcher.classDef.type}->$helper($eventType${captionTrackType}Z)Z"
}

private const val FORMAT_ID = SABR_FORMAT_ID_CLASS
private fun installSabrAudioFormat(
    formatTrack: FieldReference,
    builderTrack: FieldReference,
): FieldReference {
    val formatType = formatTrack.definingClass
    val builderType = builderTrack.definingClass
    val format = mutableClassDefBy(formatType)
    val builder = mutableClassDefBy(builderType)
    val fieldName = "patch_sabrCaptionFormat"
    val formatId = ImmutableField(formatType, fieldName, FORMAT_ID, AccessFlags.PUBLIC.value, null, null, null)
    val builderId = ImmutableField(builderType, fieldName, FORMAT_ID, AccessFlags.PUBLIC.value, null, null, null)

    val publish = SabrFormatPublishFingerprint
    // The parser is shared by video and audio. Only audio participates in caption identity.
    val parser = publish.classDef
    val parserId = publish.instructionMatches.first().fieldReference
    val holder = publish.instructionMatches.last().fieldReference
    val audioType = SabrTrackTypeEnumFingerprint.instructionMatches.last().fieldReference
    val trackType = SabrStreamTrackTypeFingerprint.instructionMatches.first().fieldReference

    format.fields.add(formatId.toMutable())
    builder.fields.add(builderId.toMutable())
    val tag = "patch_tagSabrCaptionAudioFormat"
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
        """
    )
    val constructor = publish.instructionMatches[1]
    val formatRegister = constructor.getInstruction<FiveRegisterInstruction>().registerC
    publish.method.addInstruction(constructor.index + 1,
        "invoke-virtual { p0, v$formatRegister }, ${parser.type}->$tag($formatType)V")

    val init = AudioFormatConstructorFingerprint
    val initialized = init.instructionMatches.last()
    // The native constructor still uses the normalized language in the store's source register.
    val initName = "patch_initSabrCaptionFormat"
    format.addMethod(
        name = initName,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf(builderType),
        smali = """
            iget-object v0, p1, $builderId
            iput-object v0, p0, $formatId
            return-void
        """
    )
    init.method.addInstruction(initialized.index + 1,
        "invoke-virtual { p0, p1 }, $formatType->$initName($builderType)V")

    // Format.buildUpon and both decoder PCM builders carry the same native language field.
    val copy = SabrFormatCopyFingerprint.matchAll()
    val copyName = "patch_copySabrCaptionFormat"
    builder.addMethod(
        name = copyName,
        accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
        returnType = "V",
        parameters = listOf(formatType),
        smali = """
            iget-object v0, p1, $formatId
            iput-object v0, p0, $builderId
            return-void
        """
    )
    copy.forEach { match ->
        val input = match.instructionMatches[0].getInstruction<TwoRegisterInstruction>()
        val output = match.instructionMatches[1].getInstruction<TwoRegisterInstruction>()
        if (validate) {
            check(input.registerA == output.registerA && input.registerA != input.registerB &&
                    output.registerA != output.registerB) { "SABR format copy aliases its format or builder" }
        }

        match.method.addInstruction(
            match.instructionMatches[1].index + 1,
            "invoke-virtual { v${output.registerB}, v${input.registerB} }, $builderType->$copyName($formatType)V"
        )
    }

    // The sample queue deduplicates Formats before publishing them. Two SABR representations
    // can have an equal short ID with different lastModified values.
    val equals = AudioFormatEqualsFingerprint
    val sameFormat = equals.instructionMatches
    val other = sameFormat.first().getInstruction<OneRegisterInstruction>().registerA
    val first = sameFormat[1].getInstruction<TwoRegisterInstruction>().registerA
    val second = sameFormat.last().getInstruction<TwoRegisterInstruction>().registerA
    if (validate) {
        check(setOf(first, second, other).size == 3) { "SABR equality scratch aliases the compared object" }
    }
    equals.method.addInstructions(
        sameFormat.first().index + 1,
        """
            iget-object v$first, p0, $formatId
            iget-object v$second, v$other, $formatId
            if-eq v$first, v$second, :same
            invoke-static { v$first, v$second }, Ljava/util/Objects;->equals(Ljava/lang/Object;Ljava/lang/Object;)Z
            move-result v$first
            if-nez v$first, :same
            return v$first
            :same
            nop
        """
    )
    return formatId
}

private fun hookAcceptedAudioBuffer() {
    val output = AudioSinkWriteFingerprint
    val matches = output.instructionMatches
    // The write-error path identifies the active configuration and its input format.
    // The sink drains the current buffer before replacing this configuration with a pending one.
    val error = AudioSinkInputFormatFingerprint
    val errorMatches = error.instructionMatches
    val activeConfig = errorMatches[1].fieldReference
    val inputFormat = errorMatches[2].fieldReference
    val configRead = errorMatches[1].getInstruction<TwoRegisterInstruction>()
    val sinkMethod = output.method
    val thisRegister = configRead.registerB
    if (validate) {
        val formatRead = errorMatches[2].getInstruction<TwoRegisterInstruction>()
        // Large sink methods (YouTube 21.49+) copy p0 to a low register first, because
        // field instructions can only address v0-v15.
        val p0Copy = sinkMethod.implementation!!.instructions.first().takeIf {
            it.opcode == Opcode.MOVE_OBJECT_FROM16 || it.opcode == Opcode.MOVE_OBJECT
        } as? TwoRegisterInstruction
        check(error.originalMethod == output.originalMethod &&
                (thisRegister == sinkMethod.p0Register ||
                        (p0Copy?.registerA == thisRegister && p0Copy.registerB == sinkMethod.p0Register)) &&
                configRead.registerA == formatRead.registerB &&
                activeConfig.type == inputFormat.definingClass) { "Audio configuration is not owned by the active sink" }
    }
    val formatType = inputFormat.type
    val trackId = audioTrackIdMethod

    val builderField = AudioFormatBuilderFingerprint.instructionMatches[2].fieldReference
    val formatField = AudioFormatConstructorFingerprint.instructionMatches.last().fieldReference
    val sabrFormat = installSabrAudioFormat(formatField, builderField)

    val sinkTimeline = AudioSinkTimelineFingerprint.instructionMatches
    val timeline = sinkTimeline[1].fieldReference
    val periodUid = sinkTimeline[2].fieldReference
    val getPeriod = sinkTimeline[3].methodReference
    val periodType = getPeriod.returnType
    val indexOfPeriod = TimelinePeriodIndexFingerprint.originalMethod

    val windowOwner = TimelineWindowOwnerFingerprint.originalMethod
    val ownerType = windowOwner.returnType
    val windowType = windowOwner.parameterTypes.single().toString()
    val getOwner = TimelinePeriodOwnerFingerprint.instructionMatches
    val windowIndex = getOwner[1].fieldReference
    val getWindow = getOwner[2].methodReference
    val ownerNonce = MediaOwnerConstructorFingerprint.instructionMatches[1].fieldReference

    val nativeLookup = SabrFormatLookupFingerprint.instructionMatches
    val ownerCatalog = nativeLookup[0].fieldReference
    val catalogList = nativeLookup[1].fieldReference
    val catalogMatcher = SabrFormatCatalogFingerprint.instructionMatches.single().methodReference

    mutableClassDefBy(FORMAT_ID).addPatchInterface(
        SABR_AUDIO_FORMAT,
        "patch_matchesSabrAudioFormat",
        """
            check-cast p1, ${trackId.definingClass}
            invoke-static { p0, p1 }, $catalogMatcher
            move-result v0
            return v0
        """,
        listOf(AUDIO_MODEL)
    )
    mutableClassDefBy(trackId.definingClass).addPatchInterface(
        AUDIO_MODEL,
        "patch_captionAudioTrackId",
        """
            invoke-virtual { p0 }, $trackId
            move-result-object v0
            return-object v0
        """
    )

    val config = mutableClassDefBy(inputFormat.definingClass)
    val cachedNonce = ImmutableField(config.type, "patch_captionAudioNonce", "Ljava/lang/String;",
        AccessFlags.PRIVATE.value, null, null, null)
    config.fields.add(cachedNonce.toMutable())
    val cachedOwner = ImmutableField(config.type, "patch_captionAudioOwner", ownerType,
        AccessFlags.PUBLIC.value, null, null, null)
    config.fields.add(cachedOwner.toMutable())
    val ownerGetter = "patch_getCaptionAudioNonce"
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
        """
    )

    val helper = "patch_captionAudioWritten"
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
        """
    )
    val result = matches[1]
    val written = result.getInstruction<OneRegisterInstruction>().registerA
    sinkMethod.addInstructions(result.index + 1,
        "invoke-virtual { v$thisRegister, v$written }, ${output.classDef.type}->$helper(I)V")
}

private fun hookPlaybackAudioFormat() {
    val idField = PlaybackStatsVideoIdFingerprint.instructionMatches[1].fieldReference
    val nonceField = PlaybackStatsNonceFingerprint.instructionMatches[0].fieldReference
    val event = PlaybackStatsAudioFormatFingerprint
    val format = event.instructionMatches[1].fieldReference
    val trackId = audioTrackIdMethod
    val helper = "patch_observeCaptionAudioFormat"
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
        """
    )
    event.method.addInstruction(
        0, "invoke-virtual { p0, p1 }, ${event.classDef.type}->$helper(${format.definingClass})V"
    )
}
