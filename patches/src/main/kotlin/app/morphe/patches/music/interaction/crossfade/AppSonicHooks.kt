/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.literal
import app.morphe.patcher.methodCall
import app.morphe.patcher.newInstance
import app.morphe.patcher.util.addPatchInterface
import com.android.tools.smali.dexlib2.Opcode

private const val APP_SONIC_CLASS = "$EXTENSION_PACKAGE/AppSonic;"

// time stretches go through the app's own speed processor (media3 SonicAudioProcessor) like the player's
// methods are found by what they do, not by name
internal fun hookAppSonic() {
    val sonicType = SonicConstructorFingerprint.classDef.type
    // flush() makes the processor's sonic
    val flushFingerprint = Fingerprint(
        returnType = "V",
        parameters = listOf(),
        filters = listOf(newInstance(sonicType))
    )
    val flush = flushFingerprint.method
    val processor = flushFingerprint.classDef
    val constructor = Fingerprint(
        classFingerprint = flushFingerprint, name = "<init>", parameters = listOf()
    ).method

    // configure(AudioFormat) returns the output AudioFormat from (sampleRate, channelCount, encoding)
    val configureFingerprint = Fingerprint(
        classFingerprint = flushFingerprint,
        returnType = "L",
        parameters = listOf("L"),
        filters = listOf(methodCall(name = "<init>", parameters = listOf("I", "I", "I")))
    )
    val configure = configureFingerprint.method
    val makeFormat = configureFingerprint.instructionMatches.single().methodReference
    val formatType = makeFormat.definingClass
    val queueInput = Fingerprint(
        classFingerprint = flushFingerprint, returnType = "V", parameters = listOf("Ljava/nio/ByteBuffer;")
    ).method
    val getOutput = Fingerprint(
        classFingerprint = flushFingerprint, returnType = "Ljava/nio/ByteBuffer;", parameters = listOf()
    ).method
    // queueEndOfStream() works sonic's input through and rounds the frames
    val queueEndOfStream = Fingerprint(
        classFingerprint = flushFingerprint, returnType = "V", parameters = listOf(), filters = listOf(literal(0.5))
    ).method
    // getMediaDuration(long) subtracts getPendingInputBytes() and multiplies by the speed
    val (pendingInputBytes, speedField) = Fingerprint(
        classFingerprint = flushFingerprint,
        returnType = "J",
        parameters = listOf("J"),
        filters = listOf(
            methodCall(definingClass = sonicType, returnType = "I", parameters = listOf()),
            fieldAccess(opcode = Opcode.IGET, definingClass = "this", type = "F")
        )
    ).instructionMatches.let { (pending, speed) -> pending.methodReference to speed.fieldReference }
    val sonicField = processor.fields.single { it.type == sonicType }

    // float pcm, C.ENCODING_PCM_FLOAT = 4, configure() asks for a new sonic and flush() makes it
    processor.addPatchInterface(
        APP_SONIC_CLASS,
        "patch_sonicStart",
        """
            iput p3, p0, $speedField
            new-instance v0, $formatType
            const/4 v1, 0x4
            invoke-direct { v0, p1, p2, v1 }, $makeFormat
            invoke-virtual { p0, v0 }, $configure
            invoke-virtual { p0 }, $flush
            return-void
        """
    )
    processor.addPatchInterface(APP_SONIC_CLASS, "patch_sonicQueueInput", queueInput)
    processor.addPatchInterface(APP_SONIC_CLASS, "patch_sonicQueueEndOfStream", queueEndOfStream)
    processor.addPatchInterface(APP_SONIC_CLASS, "patch_sonicGetOutput", getOutput)
    processor.addPatchInterface(
        APP_SONIC_CLASS,
        "patch_sonicPendingInputBytes",
        """
            iget-object v0, p0, $sonicField
            if-eqz v0, :none
            invoke-virtual { v0 }, $pendingInputBytes
            move-result v0
            return v0
            :none
            const/4 v0, 0x0
            return v0
        """
    )
    Fingerprint(definingClass = APP_SONIC_CLASS, name = "create").method.addInstructions(
        0,
        """
            new-instance v0, ${processor.type}
            invoke-direct { v0 }, $constructor
            return-object v0
        """
    )
}
