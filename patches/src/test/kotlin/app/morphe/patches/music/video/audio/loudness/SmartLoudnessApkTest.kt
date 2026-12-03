/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.video.audio.loudness

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.dex.NoOpDexVerifier
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patches.music.interaction.crossfade.crossfadePatch
import app.morphe.patches.music.interaction.sonos.sonosCastPatch
import app.morphe.patches.music.misc.audiovideoswitch.enableAudioVideoSwitchPatch
import app.morphe.patches.music.video.audio.disableDRCAudioPatch
import app.morphe.patches.music.video.effects.videoEffectsPatch
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertTrue

class SmartLoudnessApkTest {
    @Test
    fun `patches stock YTM with Crossfade and shared player hooks`() {
        val apks = System.getenv("SMART_LOUDNESS_APKS").orEmpty()
            .split(File.pathSeparator).filter(String::isNotBlank).map(::File)
        assumeTrue(apks.isNotEmpty()) { "Set SMART_LOUDNESS_APKS to the stock YTM APK paths." }
        val sdk = System.getenv("ANDROID_HOME")?.let(::File)
        val verify = System.getenv("SMART_LOUDNESS_VERIFY").orEmpty().split(',')
        val failures = mutableListOf<String>()
        for (apk in apks) {
            val directory = createTempDirectory("smart-loudness-verify").toFile()
            try {
                val verifier = if (sdk != null && verify.any { it.isNotEmpty() && it in apk.name }) {
                    SdkDexVerifier(sdk)
                } else {
                    NoOpDexVerifier
                }
                val config = PatcherConfig(apk, directory, verifier = verifier, validate = true)
                Patcher(config).use { patcher ->
                    patcher += linkedSetOf(smartLoudnessPatch, videoEffectsPatch, disableDRCAudioPatch,
                        crossfadePatch, enableAudioVideoSwitchPatch, sonosCastPatch)
                    runBlocking {
                        patcher().collect { result ->
                            result.exception?.let { throw AssertionError(result.patch.toString(), it) }
                        }
                    }
                    val dexFiles = patcher.get().dexFiles
                    assertTrue(dexFiles.isNotEmpty())
                    for (dex in dexFiles) dex.stream.use { stream ->
                        val classes = DexBackedDexFile(null, java.nio.ByteBuffer.wrap(stream.readBytes())).classes
                        val opus = classes.firstOrNull { it.type == "Landroidx/media3/decoder/opus/LibopusAudioRenderer;" }
                        assertTrue(opus == null || opus.methods.none { method ->
                            method.implementation?.instructions?.any { instruction ->
                                (instruction as? ReferenceInstruction)?.reference.toString().contains("->diagnosticOpusFormat(")
                            } == true
                        })
                    }
                }
                println("Smart Loudness and Crossfade verified on ${apk.name}")
            } catch (e: Exception) {
                failures += "${apk.name}\n${e.stackTraceToString()}"
            } catch (e: AssertionError) {
                failures += "${apk.name}\n${e.stackTraceToString()}"
            } finally {
                directory.deleteRecursively()
            }
        }
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }
}
