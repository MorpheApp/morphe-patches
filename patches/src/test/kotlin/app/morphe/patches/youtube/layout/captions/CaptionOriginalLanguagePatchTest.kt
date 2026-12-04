/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.shared.FormatStreamModelToStringFingerprint
import app.morphe.patches.shared.misc.videoformat.HookAdaptiveFormatsFingerprint
import app.morphe.patches.youtube.misc.playservice.is_21_30_or_greater
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction21t
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptionOriginalLanguagePatchTest {
    @Test
    fun `original language and audio observation handle missing native formats`(@TempDir workspace: File) {
        val apkPath = System.getProperty("captionsApk")
        assumeTrue(!apkPath.isNullOrBlank()) {
            "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk (YouTube 21.23.492 or newer)"
        }
        val extensionClass = "Lapp/morphe/extension/youtube/patches/captions/CaptionOriginalLanguage;"
        val fixture = patch {
            dependsOn(captionsPatch)
            execute {
                val call = HookAdaptiveFormatsFingerprint.method.implementation!!.instructions
                    .filter { it.opcode == Opcode.INVOKE_STATIC }
                    .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
                    .single { it.definingClass == extensionClass && it.name == "onFormats" }
                assertEquals(listOf("Ljava/lang/String;", "Ljava/util/List;"), call.parameterTypes.map(CharSequence::toString))
                assertEquals("Ljava/util/List;", call.returnType)

                val formatType = FormatStreamModelToStringFingerprint.instructionMatches[5].fieldReference.type
                val format = mutableClassDefBy(formatType)
                assertTrue("Lapp/morphe/extension/youtube/patches/captions/CaptionOriginalLanguage\$Format;" in format.interfaces)
                val audioTrackId = format.methods.single { it.name == "patch_getCaptionAudioTrackId" }
                val autoDubbed = format.methods.single { it.name == "patch_isCaptionAudioAutoDubbed" }
                assertEquals("Ljava/lang/String;", audioTrackId.returnType)
                assertEquals("Z", autoDubbed.returnType)
                val getter = audioTrackId.implementation!!.instructions.toList()
                val nullCheck = getter[1] as Instruction21t
                assertEquals(Opcode.IF_EQZ, nullCheck.opcode)
                val addresses = getter.runningFold(0) { address, instruction -> address + instruction.codeUnits }
                val missing = addresses.indexOf(addresses[1] + nullCheck.codeOffset)
                assertTrue(missing in getter.indices)
                val nullValue = getter[missing]
                // ART does not narrow an object register to null on the taken IF_EQZ branch.
                assertEquals(Opcode.CONST_4, nullValue.opcode)
                assertEquals(0, (nullValue as NarrowLiteralInstruction).narrowLiteral)
                val nullReturn = getter[missing + 1]
                assertEquals(Opcode.RETURN_OBJECT, nullReturn.opcode)
                assertEquals(
                    (nullValue as OneRegisterInstruction).registerA,
                    (nullReturn as OneRegisterInstruction).registerA
                )

                // The confirmed playback observer belongs to the narrower Known Languages hook.
                if (!is_21_30_or_greater) return@execute // Eligibility only; native hook assertions follow.

                val stats = object : Fingerprint(strings = listOf("Null multiAudioTrackId")) {}
                val trace = stats.classDef.methods.single { it.name == "patch_observeCaptionAudioFormat" }
                    .implementation!!.instructions.toList()
                val loggerIndex = trace.indexOfFirst {
                    ((it as? ReferenceInstruction)?.reference as? MethodReference)?.name == "onPlaybackAudioFormat"
                }
                assertTrue(loggerIndex >= 0)
                val logger = trace[loggerIndex] as FiveRegisterInstruction
                val readFormat = trace.indexOfFirst {
                    it.opcode == Opcode.IGET_OBJECT
                            && (((it as? ReferenceInstruction)?.reference as? FieldReference)?.type
                                == FormatStreamModelToStringFingerprint.originalClassDef.type)
                }
                assertTrue(readFormat > 0)
                val nativeFormatRegister = (trace[readFormat] as TwoRegisterInstruction).registerA
                val missingFormatBranch = trace[readFormat + 1] as Instruction21t
                assertEquals(Opcode.IF_EQZ, missingFormatBranch.opcode)
                assertEquals(nativeFormatRegister, missingFormatBranch.registerA)
                val trackIdRegister = logger.registerE
                assertNotEquals(nativeFormatRegister, trackIdRegister)
                val initialTrackId = trace[readFormat - 1]
                assertEquals(Opcode.CONST_4, initialTrackId.opcode)
                assertEquals(0, (initialTrackId as NarrowLiteralInstruction).narrowLiteral)
                assertEquals(trackIdRegister, (initialTrackId as OneRegisterInstruction).registerA)
                val idRead = trace[readFormat + 2] as ReferenceInstruction
                assertEquals("Ljava/lang/String;", (idRead.reference as MethodReference).returnType)
                val idResult = trace[readFormat + 3]
                assertEquals(Opcode.MOVE_RESULT_OBJECT, idResult.opcode)
                assertEquals(trackIdRegister, (idResult as OneRegisterInstruction).registerA)
                val traceAddresses = trace.runningFold(0) { address, instruction -> address + instruction.codeUnits }
                // The missing-format path skips the getter and reaches the logger with the explicit null.
                assertEquals(traceAddresses[loggerIndex - 2],
                    traceAddresses[readFormat + 1] + missingFormatBranch.codeOffset)
            }
        }

        Patcher(PatcherConfig(File(apkPath), workspace, validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking {
                patcher().collect { result ->
                    assertNull(result.exception, result.exception?.stackTraceToString())
                }
            }
        }
    }
}
