/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.InstructionLocation.MatchAfterImmediately
import app.morphe.patcher.InstructionLocation.MatchAfterWithin
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.p0Register
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import app.morphe.patches.youtube.shared.StartVideoInformerFingerprint
import app.morphe.patches.youtube.video.information.PlayerInitFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ExceptionHandler
import com.android.tools.smali.dexlib2.iface.TryBlock
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.util.MethodUtil
import com.android.tools.smali.dexlib2.immutable.ImmutableExceptionHandler
import com.android.tools.smali.dexlib2.immutable.ImmutableTryBlock
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10t
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction12x
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction22x
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KnownCaptionLanguagesPatchTest {
    /** Prove the receiver is p0 or its entry copy, allowing register reuse in a disjoint method tail. */
    private fun receivesSink(code: List<Instruction>, p0: Int, receiver: Int, hook: Int,
                             handlers: List<TryBlock<out ExceptionHandler>> = emptyList()): Boolean {
        val usesCopy = receiver != p0
        if (usesCopy) {
            val entry = code.firstOrNull() as? TwoRegisterInstruction ?: return false
            if (entry.opcode !in setOf(Opcode.MOVE_OBJECT, Opcode.MOVE_OBJECT_FROM16, Opcode.MOVE_OBJECT_16)
                || entry.registerB != p0 || entry.registerA != receiver) return false
        }
        val tail = code.indices.firstOrNull { index ->
            val op = code[index]
            if ((usesCopy && index == 0) || !op.opcode.setsRegister()) return@firstOrNull false
            val dest = (op as OneRegisterInstruction).registerA
            dest == receiver || dest == p0 || (op.opcode.setsWideRegister() && (dest + 1 == receiver || dest + 1 == p0))
        } ?: return true
        if (tail <= hook) return false
        // Every path is inside the clean prefix until the first possible overwrite. Once in the
        // tail, no branch or exception edge can reenter that prefix and execute the hook again.
        val pc = code.runningFold(0) { address, instruction -> address + instruction.codeUnits }
        if (handlers.any { it.startCodeAddress + it.codeUnitCount > pc[tail]
                    && it.exceptionHandlers.any { handler -> handler.handlerCodeAddress < pc[tail] } }) return false
        return (tail until code.size).none { i ->
            val branch = code[i] as? OffsetInstruction ?: return@none false
            val target = pc[i] + branch.codeOffset
            when (branch.opcode) {
                Opcode.FILL_ARRAY_DATA -> false
                Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH -> {
                    val table = code.getOrNull(pc.indexOf(target)) as? SwitchPayload ?: return false
                    table.switchElements.any { pc[i] + it.offset < pc[tail] }
                }
                else -> target < pc[tail]
            }
        }
    }

    @Test
    fun `sink receiver must originate at p0 and survive paths to the hook`() {
        val copy = ImmutableInstruction22x(Opcode.MOVE_OBJECT_FROM16, 2, 31)
        val hook = ImmutableInstruction10x(Opcode.NOP)
        val write = ImmutableInstruction12x(Opcode.MOVE_OBJECT, 2, 0)
        val wide = ImmutableInstruction12x(Opcode.MOVE_WIDE, 1, 4)
        assertTrue(receivesSink(listOf(copy, hook), 31, 2, 1))
        assertTrue(receivesSink(listOf(copy, hook), 31, 31, 1))
        assertFalse(receivesSink(listOf(copy, hook), 31, 1, 1))
        assertFalse(receivesSink(listOf(copy, hook), 30, 2, 1))
        assertFalse(receivesSink(listOf(copy, write, hook), 31, 2, 2))
        assertFalse(receivesSink(listOf(copy, wide, hook), 31, 2, 2))
        assertTrue(receivesSink(listOf(copy, hook, write, ImmutableInstruction10x(Opcode.RETURN_VOID)), 31, 2, 1))
        assertFalse(receivesSink(listOf(copy, hook, write, ImmutableInstruction10t(Opcode.GOTO, -2)), 31, 2, 1))
        val catchInPrefix = ImmutableTryBlock(3, 1, listOf(ImmutableExceptionHandler(null, 2)))
        assertFalse(receivesSink(listOf(copy, hook, write), 31, 2, 1, listOf(catchInPrefix)))
    }

    @Test
    fun `hooks the accepted audio format and preserves the native selection path`(@TempDir workspace: File) {
        val apk = System.getProperty("captionsApk")
        assumeTrue(!apk.isNullOrBlank()) { "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk (21.30.216)" }

        val fixture = patch {
            dependsOn(captionsPatch)
            execute {
                val version = app.morphe.patcher.patch.packageMetadata.versionName
                val setter = SetSubtitleTrackFingerprint.method
                val ingress = setter.implementation!!.instructions.single { op ->
                    ((op as? ReferenceInstruction)?.reference as? MethodReference)?.name == "onSetSubtitleTrack"
                } as RegisterRangeInstruction
                assertEquals(setter.p0Register, ingress.startRegister)
                assertEquals(setter.parameterTypes.size + 1, ingress.registerCount)

                for ((command, count) in mapOf("onCaptionButton" to 2, "onPreferredTrack" to 1)) {
                    val sites = Fingerprint(filters = listOf(methodCall(name = command))).matchAllOrNull().orEmpty()
                    val matches = sites.flatMap { site ->
                        site.method.implementation!!.instructions.toList().zipWithNext().filter { (op, _) ->
                            ((op as? ReferenceInstruction)?.reference as? MethodReference)?.name == command
                        }
                    }
                    assertEquals(count, matches.size, "Missing or duplicate viewer command on $version: $command")
                    for ((origin, forward) in matches) {
                        val input = origin as FiveRegisterInstruction
                        val native = forward as FiveRegisterInstruction
                        assertEquals(Opcode.INVOKE_VIRTUAL, forward.opcode)
                        assertEquals(input.registerC, native.registerC, "command receiver")
                        assertEquals(input.registerD, native.registerD, "chosen track")
                    }
                    println("Viewer command on $version: $command = ${matches.size}")
                }

                val supported = is_21_30_or_greater
                println("Known languages version eligibility on ${app.morphe.patcher.patch.packageMetadata.versionName}: $supported")
                if (app.morphe.patcher.patch.packageMetadata.versionName in setOf("21.30.216", "21.47.483")) {
                    assertTrue(supported, "Target version must be eligible for Known languages")
                }
                if (!supported) {
                    for (helper in listOf("patch_captionAudioWritten", "patch_tagSabrCaptionAudioFormat",
                        "patch_dispatchCaptionEvent", "patch_disableKnownLanguageCaptions")) {
                        assertTrue(Fingerprint(name = helper).matchAllOrNull().orEmpty()
                            .none { !it.classDef.type.startsWith("Lapp/morphe/extension/") },
                            "Unavailable capability must not leave a partial hook: $helper")
                    }
                    return@execute
                }
                val controller = PlayerInitFingerprint.classDef
                val deadline = controller.fields.single { it.name == "patch_captionStartupDeadline" }
                assertEquals("J", deadline.type)
                assertTrue(AccessFlags.VOLATILE.isSet(deadline.accessFlags))
                for ((name, opcode) in listOf("patch_getCaptionStartupDeadline" to Opcode.IGET_WIDE,
                        "patch_setCaptionStartupDeadline" to Opcode.IPUT_WIDE)) {
                    val instructions = controller.methods.single { it.name == name }.implementation!!.instructions
                    val access = instructions.single { it.opcode == opcode } as ReferenceInstruction
                    assertEquals(deadline, access.reference)
                }

                val ready = StartVideoInformerFingerprint.method
                val readyCall = ready.implementation!!.instructions.single { instruction ->
                    val target = (instruction as? ReferenceInstruction)?.reference as? MethodReference
                    target?.definingClass?.endsWith("/AutoCaptionsPatch;") == true && target.name == "videoInformationLoaded"
                }
                val formal = ready.parameters.withIndex().single { it.value.type in controller.interfaces }
                val ownerRegister = ready.p0Register + MethodUtil.getParameterRegisterCount(ready.parameterTypes.take(formal.index), false)
                assertEquals(Opcode.INVOKE_STATIC_RANGE, readyCall.opcode)
                assertEquals(ownerRegister, (readyCall as RegisterRangeInstruction).startRegister)
                assertEquals(1, readyCall.registerCount)

                val audioWrite = Fingerprint(
                    returnType = "V",
                    filters = listOf(methodCall(name = "patch_captionAudioWritten")),
                )
                val hook = audioWrite.instructionMatches.single()
                assertTrue(Fingerprint(name = "patch_dispatchCaptionEvent").matchAll().isNotEmpty())
                assertTrue(Fingerprint(name = "patch_tagSabrCaptionAudioFormat").matchAll().isNotEmpty())
                println("Known languages native hooks resolved on ${app.morphe.patcher.patch.packageMetadata.versionName}")
                val instructions = audioWrite.method.implementation!!.instructions.toList()
                val call = hook.getInstruction<FiveRegisterInstruction>()
                assertTrue(receivesSink(instructions, audioWrite.method.p0Register, call.registerC, hook.index,
                    audioWrite.method.implementation!!.tryBlocks))
                val write = (instructions[hook.index - 2] as ReferenceInstruction).reference as MethodReference
                assertEquals("Landroid/media/AudioTrack;", write.definingClass)
                assertEquals("write", write.name)
                val result = instructions[hook.index - 1] as OneRegisterInstruction
                assertEquals(Opcode.MOVE_RESULT, result.opcode)
                assertEquals(result.registerA, call.registerD)

                val videoIdGetter = Fingerprint(
                    definingClass = DefaultCaptionTrackFingerprint.originalMethod.returnType,
                    name = "patch_getCaptionTrackVideoId",
                    returnType = "Ljava/lang/String;",
                )
                val getterCode = videoIdGetter.method.implementation!!.instructions.toList()
                assertEquals(Opcode.IGET_OBJECT, getterCode.first().opcode)
                val videoId = (getterCode.first() as ReferenceInstruction).reference as FieldReference
                assertEquals(videoIdGetter.classDef.type, videoId.definingClass)
                assertEquals(Opcode.RETURN_OBJECT, getterCode.last().opcode)

                val dispatch = Fingerprint(
                    returnType = "V",
                    filters = listOf(methodCall(name = "patch_disableKnownLanguageCaptions")),
                )
                val filter = dispatch.instructionMatches.single()
                val dispatcherInstructions = dispatch.method.implementation!!.instructions.toList()
                assertEquals(Opcode.MOVE_RESULT, dispatcherInstructions[filter.index + 1].opcode)
                assertEquals(Opcode.IF_EQZ, dispatcherInstructions[filter.index + 2].opcode)
                assertTrue(dispatcherInstructions.drop(filter.index + 2).any {
                    it.opcode == Opcode.IPUT_OBJECT
                })

                val stats = Fingerprint(
                    name = "patch_observeCaptionAudioFormat",
                    filters = listOf(methodCall(name = "onPlaybackAudioFormat")),
                )
                val sink = Fingerprint(
                    name = "patch_captionAudioWritten",
                    filters = listOf(methodCall(name = "onAudioBuffer")),
                )
                val sabrWrite = Fingerprint(
                    name = "patch_captionAudioWritten",
                    filters = listOf(methodCall(name = "onSabrAudioBuffer")),
                ).instructionMatches.single()
                val sabrCode = sink.method.implementation!!.instructions.toList()
                val format = sabrCode.take(sabrWrite.index).mapNotNull {
                    (it as? ReferenceInstruction)?.reference as? FieldReference
                }.single { it.name == "patch_sabrCaptionFormat" }
                assertTrue(Fingerprint(
                    returnType = "V",
                    filters = listOf(fieldAccess(reference = format, opcode = Opcode.IPUT_OBJECT)),
                ).matchAll().size >= 2)
                val nativeLanguage = sabrCode.take(sabrWrite.index).mapNotNull {
                    (it as? ReferenceInstruction)?.reference as? FieldReference
                }.single { it.definingClass == format.definingClass && it.type == "Ljava/lang/String;" }
                val formatConstructor = Fingerprint(
                    definingClass = format.definingClass,
                    name = "<init>",
                    filters = listOf(fieldAccess(reference = nativeLanguage, opcode = Opcode.IPUT_OBJECT)),
                )
                val languageStore = formatConstructor.instructionMatches.single()
                val formatInit = formatConstructor.method.implementation!!.instructions[languageStore.index + 1]
                // The native constructor still uses the String register after storing the field.
                assertEquals(Opcode.INVOKE_VIRTUAL, formatInit.opcode,
                    "The SABR format copy must not overwrite the live native language register")
                val formatInitCall = formatInit as FiveRegisterInstruction
                val formatInitRef = (formatInit as ReferenceInstruction).reference as MethodReference
                assertEquals(format.definingClass, formatInitRef.definingClass)
                assertEquals(formatConstructor.method.parameterTypes.map(CharSequence::toString),
                    formatInitRef.parameterTypes.map(CharSequence::toString))
                assertEquals(2, formatInitCall.registerCount)
                assertEquals(formatConstructor.method.p0Register, formatInitCall.registerC)
                assertEquals(formatConstructor.method.p0Register + 1, formatInitCall.registerD)
                assertTrue(Fingerprint(
                    definingClass = formatInitRef.definingClass,
                    name = formatInitRef.name,
                    filters = listOf(fieldAccess(reference = format, opcode = Opcode.IPUT_OBJECT)),
                ).instructionMatches.isNotEmpty())
                val sabrTag = Fingerprint(
                    name = "patch_tagSabrCaptionAudioFormat",
                    filters = listOf(fieldAccess(reference = format, opcode = Opcode.IPUT_OBJECT)),
                )
                val tag = sabrTag.instructionMatches.single()
                val tagCode = sabrTag.method.implementation!!.instructions
                val trackKind = (tagCode[tag.index - 3] as ReferenceInstruction).reference as FieldReference
                assertEquals(trackKind.type, trackKind.definingClass)
                assertEquals(Opcode.SGET_OBJECT, tagCode[tag.index - 3].opcode)
                assertEquals(Opcode.IF_NE, tagCode[tag.index - 2].opcode)
                val branch = tagCode[tag.index - 2]
                assertEquals(tagCode.subList(tag.index - 2, tag.index + 1).sumOf { it.codeUnits },
                    (branch as OffsetInstruction).codeOffset)
                assertEquals(Opcode.RETURN_VOID, tagCode[tag.index + 1].opcode)
                assertTrue(Fingerprint(
                    definingClass = trackKind.definingClass,
                    name = "<clinit>",
                    filters = listOf(
                        string("TRACK_TYPE_AUDIO"),
                        methodCall(definingClass = trackKind.definingClass, name = "<init>",
                            location = MatchAfterWithin(4)),
                        fieldAccess(reference = trackKind, opcode = Opcode.SPUT_OBJECT,
                            location = MatchAfterImmediately()),
                    ),
                ).instructionMatches.isNotEmpty())
                assertTrue(Fingerprint(
                    definingClass = sabrTag.classDef.type,
                    parameters = listOf(format.definingClass),
                    filters = listOf(methodCall(name = sabrTag.method.name)),
                ).instructionMatches.isNotEmpty())
                assertTrue(Fingerprint(
                    name = "patch_matchesSabrAudioFormat",
                    returnType = "Z",
                    filters = listOf(methodCall(opcode = Opcode.INVOKE_STATIC, returnType = "Z")),
                ).instructionMatches.isNotEmpty())
                assertEquals(listOf("Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;"),
                    stats.instructionMatches.single().methodReference.parameterTypes.map(CharSequence::toString))
                assertEquals(listOf("Ljava/lang/Object;", "Ljava/lang/String;", "Ljava/lang/String;"),
                    sink.instructionMatches.single().methodReference.parameterTypes.map(CharSequence::toString))
                val sinkCode = sink.method.implementation!!.instructions.toList()
                val ownerCall = sinkCode[sink.instructionMatches.single().index - 2] as ReferenceInstruction
                val ownerGetter = ownerCall.reference as? MethodReference
                    ?: error("Successful audio write does not resolve the native media period owner")
                assertEquals("patch_getCaptionAudioNonce", ownerGetter.name)
                val readInputFormat = sinkCode.take(sink.instructionMatches.single().index).first {
                    it.opcode == Opcode.IGET_OBJECT &&
                            ((it as ReferenceInstruction).reference as FieldReference).definingClass == ownerGetter.definingClass
                } as TwoRegisterInstruction
                assertEquals(ownerGetter.definingClass, ((readInputFormat as ReferenceInstruction).reference
                        as FieldReference).definingClass)
                val configRegister = readInputFormat.registerB
                assertEquals(configRegister, (ownerCall as FiveRegisterInstruction).registerC)

                val owner = Fingerprint(
                    definingClass = ownerGetter.definingClass, name = ownerGetter.name,
                    returnType = "Ljava/lang/String;",
                )
                val ownerCode = owner.method.implementation!!.instructions.toList()
                val period = ownerCode.first {
                    it.opcode == Opcode.INVOKE_VIRTUAL &&
                            ((it as ReferenceInstruction).reference as MethodReference).parameterTypes.let { parameters ->
                                parameters.size == 2 && parameters[0].toString() == "Ljava/lang/Object;"
                            }
                }
                val periodRef = (period as ReferenceInstruction).reference as MethodReference
                val nativeTimelineUse = Fingerprint(
                    definingClass = audioWrite.classDef.type,
                    filters = listOf(
                        fieldAccess(definingClass = ownerGetter.definingClass, type = periodRef.definingClass),
                        fieldAccess(definingClass = ownerGetter.definingClass, type = "Ljava/lang/Object;"),
                        methodCall(reference = periodRef),
                    ),
                )
                for (field in nativeTimelineUse.instructionMatches.take(2).map { it.fieldReference }) {
                    assertTrue(ownerCode.any {
                        it.opcode == Opcode.IGET_OBJECT && (it as ReferenceInstruction).reference == field
                    })
                }
                val nativeOwnerResolver = ownerCode.first { it.opcode == Opcode.INVOKE_STATIC }
                val ownerReference = (nativeOwnerResolver as ReferenceInstruction).reference as MethodReference
                assertTrue(Fingerprint(
                    returnType = ownerReference.returnType,
                    filters = listOf(methodCall(reference = periodRef), methodCall(reference = ownerReference)),
                ).instructionMatches.isNotEmpty())

                val remap = Fingerprint(
                    returnType = "V", parameters = listOf("Ljava/lang/Object;"),
                    filters = listOf(methodCall(name = "restoreSuppressedTrackForAudioChange")),
                )
                val restore = remap.instructionMatches.single()
                val remapCode = remap.method.implementation!!.instructions.toList()
                val inputRead = restore.index - 3
                val selectedTrack = remapCode[inputRead] as TwoRegisterInstruction
                val candidate = (remapCode[restore.index - 2] as OneRegisterInstruction).registerA
                assertEquals(Opcode.CONST_4, remapCode[restore.index - 2].opcode)
                assertEquals(0, (remapCode[restore.index - 2] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals(Opcode.CHECK_CAST, remapCode[restore.index + 2].opcode)
                assertEquals(videoIdGetter.classDef.type,
                    ((remapCode[restore.index + 2] as ReferenceInstruction).reference).toString())
                assertEquals(Opcode.IF_NEZ, remapCode[restore.index - 1].opcode)
                assertEquals(Opcode.MOVE_OBJECT, remapCode[restore.index + 3].opcode)
                assertEquals(candidate, (remapCode[restore.index + 3] as TwoRegisterInstruction).registerA)
                assertEquals(selectedTrack.registerA, (remapCode[restore.index + 3] as TwoRegisterInstruction).registerB)
                val post = remapCode.indexOfFirst {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "restoreTranslationAfterAudioChange"
                }
                val postCall = remapCode[post] as FiveRegisterInstruction
                assertEquals(selectedTrack.registerB, postCall.registerC)
                assertEquals(candidate, postCall.registerD)
                assertEquals(Opcode.IF_EQZ, remapCode[post - 1].opcode)
                assertEquals(candidate, (remapCode[post - 1] as OneRegisterInstruction).registerA)
                val lookupResult = remapCode[post - 2] as OneRegisterInstruction
                assertEquals(Opcode.MOVE_RESULT_OBJECT, lookupResult.opcode)
                assertEquals(lookupResult.registerA, postCall.registerE)
                assertTrue(candidate !in setOf(selectedTrack.registerA, selectedTrack.registerB, lookupResult.registerA))
                // No native instruction can overwrite the provenance local during its live interval.
                assertTrue(remapCode.subList(restore.index + 4, post).none {
                    it.opcode.setsRegister() && (it as OneRegisterInstruction).registerA == candidate
                })
                val addresses = remapCode.runningFold(0) { address, instruction -> address + instruction.codeUnits }
                for ((i, instruction) in remapCode.withIndex()) {
                    if (instruction is OffsetInstruction && instruction.opcode != Opcode.PACKED_SWITCH &&
                        instruction.opcode != Opcode.SPARSE_SWITCH && instruction.opcode != Opcode.FILL_ARRAY_DATA) {
                        val target = addresses.indexOf(addresses[i] + instruction.codeOffset)
                        assertTrue(target >= 0)
                        if (target in (inputRead + 1)..post) assertTrue(i in inputRead..post,
                            "External branch must not bypass provenance initialization")
                    }
                }
                for ((i, instruction) in remapCode.withIndex()) {
                    if (instruction.opcode in setOf(Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH)) {
                        val payload = remapCode[addresses.indexOf(addresses[i] + (instruction as OffsetInstruction).codeOffset)] as SwitchPayload
                        for (element in payload.switchElements) {
                            val target = addresses.indexOf(addresses[i] + element.offset)
                            if (target in (inputRead + 1)..post) assertTrue(i in inputRead..post,
                                "Switch must not bypass provenance initialization")
                        }
                    }
                }
                for (block in remap.method.implementation!!.tryBlocks) for (handler in block.exceptionHandlers) {
                    assertTrue(addresses.indexOf(handler.handlerCodeAddress) !in (inputRead + 1)..post,
                        "Exception handler must not enter with an undefined provenance local")
                }
                val nullResult = remapCode[post + 4] as OneRegisterInstruction
                val nativeWrite = remapCode[post + 5] as TwoRegisterInstruction
                assertEquals(Opcode.IF_EQZ, nullResult.opcode)
                assertEquals(Opcode.IPUT_OBJECT, nativeWrite.opcode)
                assertEquals(lookupResult.registerA, nativeWrite.registerA)
                assertEquals(selectedTrack.registerB, nativeWrite.registerB)
                assertEquals(nullResult.codeUnits + nativeWrite.codeUnits, (nullResult as OffsetInstruction).codeOffset)

                val request = Fingerprint(
                    returnType = "V",
                    filters = listOf(methodCall(name = "onNativeRequest")),
                )
                val requestHook = request.instructionMatches.single()
                val requestCode = request.method.implementation!!.instructions.toList()
                val dispatchRequest = requestCode[requestHook.index + 1] as FiveRegisterInstruction
                assertEquals(Opcode.INVOKE_INTERFACE, dispatchRequest.opcode)
                assertEquals(dispatchRequest.registerD, requestHook.getInstruction<FiveRegisterInstruction>().registerD)

                val merge = Fingerprint(
                    returnType = "V",
                    filters = listOf(methodCall(name = "mergeUploadedTracks")),
                )
                val mergeCall = merge.instructionMatches.single()
                assertEquals(listOf("Ljava/lang/Object;", "Ljava/lang/Object;", "Ljava/lang/Object;"),
                    mergeCall.methodReference.parameterTypes.map(CharSequence::toString))
            }
        }

        Patcher(PatcherConfig(File(apk), workspace, validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking {
                patcher().collect { result ->
                    assertNull(result.exception, result.exception?.stackTraceToString())
                }
            }
        }
    }
}
