package app.morphe.patches.music.video.speed

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.downloads.MusicMenuBottomSheetItemsFingerprint
import app.morphe.patches.music.interaction.downloads.downloadsPatch
import app.morphe.patches.music.interaction.downloads.smartDownloadsPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlaybackSpeedMenuHookTest {
    @Test
    fun `integrated bundle retains the tested Music target`() {
        assertTrue(app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC.targets.any {
            it.version == "9.49.51"
        })
    }

    @Test
    fun `menu hooks preserve the list producer after parameter cloning`() {
        val apk = System.getProperty("jamApk")
        assumeTrue(!apk.isNullOrBlank()) { "Pass -PjamApk for the native menu register regression" }
        val check = patch {
            dependsOn(downloadsPatch, smartDownloadsPatch, playbackSpeedPatch)
            execute {
                MusicMenuBottomSheetItemsFingerprint.clearMatch()
                RenderedPlayerMenuFingerprint.clearMatch()
                val menus = listOfNotNull(MusicMenuBottomSheetItemsFingerprint.match(),
                    RenderedPlayerMenuFingerprint.matchOrNull())
                assertEquals(2, menus.size, "Both menu renderers must be covered on 9.49.51")
                for (match in menus) {
                    val instructions = match.method.implementation!!.instructions.toList()
                    val iterator = match.instructionMatches.first {
                        it.instruction.getReference<MethodReference>()?.name == "iterator"
                    }
                    val speed = instructions.indexOfFirst {
                        it.getReference<MethodReference>()?.name == "positionPlaybackSpeedItem"
                    }
                    assertTrue(speed > 0 && speed < iterator.index)
                    val call = instructions[speed] as RegisterRangeInstruction
                    val result = instructions[speed + 1] as OneRegisterInstruction
                    assertEquals(call.startRegister, result.registerA)
                    assertTrue(instructions.none { it.getReference<MethodReference>()?.name == "patch_manualReplacementItems" })
                    assertEquals(Opcode.IGET_OBJECT, instructions[speed - 1].opcode)
                    assertEquals(call.startRegister, (instructions[speed - 1] as TwoRegisterInstruction).registerA)
                    assertTrue(instructions.drop(speed + 2).take(iterator.index - speed - 2)
                        .none { it.opcode == Opcode.IGET_OBJECT })
                }
            }
        }
        Patcher(PatcherConfig(File(apk!!), createTempDirectory("music-menu-registers").toFile())).use { patcher ->
            patcher += setOf(check)
            runBlocking {
                patcher().collect { result ->
                    assertEquals(null, result.exception, result.exception?.stackTraceToString())
                }
            }
        }
    }
}
