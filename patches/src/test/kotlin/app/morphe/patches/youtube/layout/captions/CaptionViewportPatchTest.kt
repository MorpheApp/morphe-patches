package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.dex.DexVerificationException
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.packageMetadata
import app.morphe.patcher.patch.patch
import app.morphe.patches.youtube.misc.playservice.is_21_15_or_greater
import app.morphe.patches.youtube.layout.player.fullscreen.YouTubePlayerViewOnLayoutFingerprint
import app.morphe.patches.youtube.layout.player.fullscreen.fullscreenVideoScalePatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CaptionViewportPatchTest {
    @Test
    fun `captions preserve parser and extension DEX contracts`(@TempDir workspace: File) {
        val apkPath = System.getProperty("captionsApk")
        assumeTrue(!apkPath.isNullOrBlank()) { "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk" }
        val sdk = File(requireNotNull(System.getenv("ANDROID_HOME")) { "Set ANDROID_HOME for DEX validation" })
        var stockVersion: String? = null
        val fixture = patch {
            dependsOn(captionsPatch)
            execute {
                stockVersion = packageMetadata.versionName
                val extension = "Lapp/morphe/extension/youtube/patches/captions/"
                if (is_21_15_or_greater) {
                    val retry = Fingerprint(filters = listOf(methodCall(
                        name = "restoreAfterLayoutMismatch", definingClass = "${extension}StableCaptionBlocks;",
                    ))).method
                    assertEquals("onMeasure", retry.name)
                    val nativeMeasurements = retry.implementation!!.instructions.mapNotNull {
                        (it as? ReferenceInstruction)?.reference as? MethodReference
                    }.filter { it.name == "patch_measureNativeCaption" }
                    assertEquals(2, nativeMeasurements.size)
                    assertEquals(nativeMeasurements.first(), nativeMeasurements.last())
                    assertEquals(listOf("I", "I"), nativeMeasurements.first().parameterTypes.map(CharSequence::toString))
                    val replacement = Fingerprint(
                        definingClass = "${extension}StableCaptionBlocks;",
                        name = "replace",
                    ).method
                    assertTrue(replacement.implementation!!.instructions.none {
                        val call = (it as? ReferenceInstruction)?.reference as? MethodReference
                        call?.name == "isEmpty" && call.definingClass in setOf(
                            "Landroid/text/SpannableStringBuilder;", "Ljava/lang/CharSequence;",
                        )
                    }, "Translated text replacement must work on Android 13")
                }
            }
        }
        Patcher(PatcherConfig(File(apkPath), workspace, verifier = SdkDexVerifier(sdk), validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking {
                patcher().collect { result ->
                    assertNull(result.exception, result.exception?.stackTraceToString())
                }
            }
            try {
                patcher.get()
            } catch (exception: DexVerificationException) {
                // On this stock APK the per-file SDK checks pass, but the shared
                // extension references newer Cronet proxy classes.
                val message = exception.message.orEmpty()
                val issues = message.lineSequence().filter { it.trimStart().matches(Regex("\\d+\\. \\[.*")) }.toList()
                if (stockVersion != "20.26.46" ||
                    !message.startsWith("Cross-DEX class hierarchy verification") ||
                    issues.isEmpty() || issues.any {
                        "Lapp/morphe/extension/shared/patches/NetworkProxyPatch" !in it ||
                            "Lorg/chromium/net/Proxy" !in it
                    }
                ) throw exception
                println("20.26.46 shared Cronet proxy hierarchy findings: ${issues.size}")
            }
        }
    }

    @Test
    fun `watch layouts publish video geometry and preserve the native font floor`(@TempDir workspace: File) {
        val apkPath = System.getProperty("captionsApk")
        assumeTrue(!apkPath.isNullOrBlank()) {
            "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk (YouTube 21.23.492 or newer)"
        }
        val fixture = patch {
            dependsOn(captionViewportPatch, fullscreenVideoScalePatch)
            execute {
                val fontMethod = CaptionFontSizeFingerprint.method.implementation!!.instructions.toList()
                val minimumIndex = fontMethod.indexOfFirst {
                    (it as? WideLiteralInstruction)?.wideLiteral == 13.0f.toRawBits().toLong()
                }
                assertTrue(minimumIndex >= 0)
                assertEquals(Opcode.CMPG_FLOAT, fontMethod[minimumIndex + 1].opcode)

                val fingerprint = YouTubePlayerViewOnLayoutFingerprint
                fingerprint.clearMatch()
                val instructions = fingerprint.method.implementation!!.instructions.toList()
                val exits = instructions.indices.filter { instructions[it].opcode == Opcode.RETURN_VOID }
                assertTrue(exits.isNotEmpty())
                exits.forEach { exit ->
                    val callbacks = instructions.subList(0, exit).asReversed()
                        .takeWhile { it.opcode == Opcode.INVOKE_STATIC || it.opcode == Opcode.INVOKE_STATIC_RANGE }
                        .mapNotNull { (it as ReferenceInstruction).reference as? MethodReference }
                        .filter { it.name == "onPlayerViewLayout" }
                        .map { it.definingClass.substringAfterLast('/') }
                    assertEquals(setOf("CaptionViewportPatch;", "FullscreenVideoScalePatch;"), callbacks.toSet())
                    assertEquals(2, callbacks.size)
                }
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
