package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.util.p0Register
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFails
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PublisherCaptionCapabilityTest {
    @Test
    fun `missing alternate layout fails the patch without enabling appearance`(@TempDir workspace: File) {
        val apk = System.getProperty("captionsApk")
        assumeTrue(!apk.isNullOrBlank())
        var attempted = false
        var failed = false
        var appearanceDisabled = false
        val fixture = patch {
            dependsOn(stableCaptionBlocksPatch, translatedCaptionPensPatch)
            execute {
                val cue = CaptionCueToStringFingerprint.instructionMatches[4].fieldReference.definingClass
                val alternate = getAlternateCaptionWindowSetterFingerprint(cue, CaptionWindowSetterFingerprint.method.name)
                val owner = mutableClassDefBy(alternate.classDef.type)
                assertTrue(owner.methods.removeAll { it.name == "onLayout" })
                attempted = true
                try {
                    installNativeCaptionFormatting()
                } catch (failure: Exception) {
                    val included = Fingerprint(
                        definingClass = "Lapp/morphe/extension/youtube/patches/captions/CaptionAppearanceStyle;",
                        name = "isPatchIncluded",
                    ).method.implementation!!.instructions.first() as WideLiteralInstruction
                    appearanceDisabled = included.wideLiteral == 0L
                    throw failure
                }
            }
        }
        Patcher(PatcherConfig(File(apk), workspace, validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking { patcher().collect { result ->
                if (result.exception != null) failed = true
            } }
        }
        assertTrue(attempted, "Failure must occur after removing the presenter, not in prerequisites")
        assertTrue(failed, "An incomplete strict bridge must fail patch execution")
        assertTrue(appearanceDisabled, "A failed bridge must not advertise Appearance capability")
    }

    @Test
    fun `history rejects swapped timing list arguments`(@TempDir workspace: File) {
        val apk = System.getProperty("captionsApk")
        assumeTrue(!apk.isNullOrBlank())
        var checked = false
        val fixture = patch {
            dependsOn(stableCaptionBlocksPatch)
            execute {
                val carriers = Fingerprint(name = "patch_getDarkPairStarts").matchAllOrNull().orEmpty()
                    .filterNot { it.classDef.type.startsWith("Lapp/morphe/extension/") }
                if (!is_21_15_or_greater) {
                    assertTrue(carriers.isEmpty())
                    val flag = Fingerprint(
                        definingClass = "Lapp/morphe/extension/youtube/patches/captions/StableCaptionBlocks;",
                        name = "isPatchIncluded",
                    ).method.implementation!!.instructions.first() as WideLiteralInstruction
                    assertTrue(flag.wideLiteral == 0L)
                    checked = true
                    return@execute
                }
                val history = carriers.single().classDef.type
                validateCaptionHistoryOperands(history)
                val match = getCaptionTextHistoryConstructorFingerprint(history)
                val call = match.instructionMatches[0]
                val reference = call.methodReference
                match.method.replaceInstruction(call.index,
                    "invoke-static { v${match.method.p0Register + 2} }, $reference")
                assertFails { validateCaptionHistoryOperands(history) }
                checked = true
            }
        }
        Patcher(PatcherConfig(File(apk), workspace, validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking { patcher().collect { result -> assertNotNull(result).also {
                if (result.exception != null) throw result.exception!!
            } } }
        }
        assertTrue(checked)
    }
}
