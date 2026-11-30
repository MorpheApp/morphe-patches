/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.music.misc.audiovideoswitch

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.PatcherResult
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patches.music.interaction.jam.jamQueueSharingPatch
import app.morphe.patches.music.layout.hide.general.hideLayoutComponentsPatch
import com.android.tools.smali.dexlib2.analysis.ClassPath
import com.android.tools.smali.dexlib2.analysis.DexClassProvider
import com.android.tools.smali.dexlib2.analysis.MethodAnalyzer
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AudioVideoPillApkTest {
    @Test
    fun `patches and verifies the stock native pill`() {
        val apk = System.getenv("MORPHE_AUDIO_VIDEO_APK")
        assumeTrue(!apk.isNullOrBlank()) { "Set MORPHE_AUDIO_VIDEO_APK to a stock YouTube Music APK" }
        val sdk = System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
            ?: error("Set ANDROID_HOME to verify the patched APK with Android SDK tools")
        val workspace = createTempDirectory("audio-video-pill-apk").toFile()
        val selected = buildSet {
            add(enableAudioVideoSwitchPatch)
            add(hideLayoutComponentsPatch)
            if (System.getenv("MORPHE_AUDIO_VIDEO_TEST_JAM") == "1") add(jamQueueSharingPatch)
        }
        try {
            Patcher(PatcherConfig(File(apk!!), workspace, verifier = SdkDexVerifier(File(sdk)))).use { patcher ->
                patcher += selected
                runBlocking {
                    patcher().collect { result -> result.exception?.let { throw it } }
                }
                assertTrackInfoRegisterTypes(patcher.get())
            }
        } finally {
            workspace.deleteRecursively()
        }
    }

    private fun assertTrackInfoRegisterTypes(result: PatcherResult) {
        val dexFiles = result.dexFiles.map { dex ->
            dex.stream.buffered().use { DexBackedDexFile.fromInputStream(null, it) }
        }
        val classes = dexFiles.flatMap { it.classes }
        val restorationBridge = classes.asSequence().flatMap { it.methods.asSequence() }
            .single { it.name == "patch_atvRestoreQueue" }
        assertEquals(listOf("Ljava/util/List;", "Ljava/util/List;", "I"), restorationBridge.parameterTypes.take(3))
        val restorationSignal = restorationBridge.implementation!!.instructions.mapNotNull {
            (it as? ReferenceInstruction)?.reference as? MethodReference
        }.single { it.name == "onQueueRestored" }
        assertEquals(listOf("Ljava/util/List;", "I"), restorationSignal.parameterTypes)
        val silentMode = classes.single {
            it.interfaces.any { type -> type.endsWith("EnableAudioVideoSwitchPatch\$NativeSilentModeAccess;") }
        }
        val silentBridge = silentMode.methods.single { it.name == "patch_atvSetModeSilently" }
        assertEquals(listOf("Z"), silentBridge.parameterTypes)
        assertEquals("V", silentBridge.returnType)
        val toggle = classes.single {
            it.type.endsWith("/AudioVideoSwitcherToggleView;")
        }
        assertTrue("Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch\$PillAppearance;" in toggle.interfaces)
        val refresh = toggle.methods.single { it.name == "patch_atvRefreshIcons" }
        assertEquals("V", refresh.returnType)
        assertTrue(refresh.parameterTypes.isEmpty())
        val bridge = dexFiles.asSequence().flatMap { it.classes.asSequence() }
            .flatMap { it.methods.asSequence() }
            .single { it.name == "patch_atvSetTrackInfo" }
        val analyzer = MethodAnalyzer(ClassPath(dexFiles.map(::DexClassProvider)), bridge, null, false)
        assertNull(analyzer.analysisException)
        val report = analyzer.analyzedInstructions.single { node ->
            val reference = (node.instruction as? ReferenceInstruction)?.reference as? MethodReference
                ?: return@single false
            reference.definingClass == "Lapp/morphe/extension/music/patches/EnableAudioVideoSwitchPatch;" &&
                reference.name == "setCurrentTrack"
        }
        val invoke = report.instruction as FiveRegisterInstruction
        val expected = "Ljava/lang/String;"
        assertEquals(listOf(expected, expected, "I"), ((report.instruction as ReferenceInstruction).reference as MethodReference).parameterTypes)
        assertEquals(expected, report.getPreInstructionRegisterType(invoke.registerC).type?.type, "video ID")
        assertEquals(expected, report.getPreInstructionRegisterType(invoke.registerD).type?.type, "type name after all branches merge")
        val nativeOfflineFlag = bridge.implementation!!.instructions.mapNotNull {
            (it as? ReferenceInstruction)?.reference as? MethodReference
        }.single { it.definingClass == bridge.parameterTypes.first() && it.returnType == "Z" }
        assertTrue(nativeOfflineFlag.parameterTypes.isEmpty(), "native active-playback flag, independent of saved copies")
    }
}
