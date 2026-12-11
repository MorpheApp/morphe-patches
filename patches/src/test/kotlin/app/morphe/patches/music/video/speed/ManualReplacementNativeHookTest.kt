package app.morphe.patches.music.video.speed

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patches.music.interaction.downloads.MusicMenuBottomSheetItemsFingerprint
import app.morphe.patches.music.interaction.downloads.downloadsPatch
import app.morphe.patches.music.interaction.downloads.smartDownloadsPatch
import app.morphe.patches.music.misc.audiovideoswitch.manualSongReplacementPatch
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

class ManualReplacementNativeHookTest {
    @Test
    fun `integrated bundle retains the tested Music target`() {
        assertTrue(app.morphe.patches.music.shared.Constants.COMPATIBILITY_YOUTUBE_MUSIC.targets.any {
            it.version == "9.49.51"
        })
    }

    @Test
    fun `native replacement bridges preserve queue and menu identity on 94951`() {
        val apk = System.getProperty("jamApk")
        assumeTrue(!apk.isNullOrBlank()) { "Pass -PjamApk for the native menu register regression" }
        val check = patch {
            dependsOn(downloadsPatch, smartDownloadsPatch, manualSongReplacementPatch)
            execute {
                // Native 9.49.51 origin bridges must identify page + original list item,
                // not the current player or last menu.
                assertTrue(classDefBy("Lgko;").interfaces.contains(
                    "Lapp/morphe/extension/music/patches/PlaylistMenuContext\$Page;"))
                // 9.49.51 has plain and counterpart queue items. Both must expose
                // their ORIGINAL native payload to occurrence-aware replacement.
                for ((type, payload) in listOf("Lhyk;" to "Lapju;", "Lhym;" to "Lapkb;")) {
                    val item = classDefBy(type)
                    assertTrue(item.interfaces.contains(
                        "Lapp/morphe/extension/music/patches/PlaylistReplacement\$Row;"))
                    val getter = item.methods.single { it.name == "patch_playlistPayload" }
                    val read = getter.implementation!!.instructions.first()
                        .getReference<com.android.tools.smali.dexlib2.iface.reference.FieldReference>()!!
                    assertEquals(type, read.definingClass)
                    assertEquals("a", read.name)
                    assertEquals(payload, read.type)
                    val ctor = item.methods.single { it.name == "<init>" }
                    assertEquals("patch_prepareQueuePayload", ctor.implementation!!.instructions.first()
                        .getReference<MethodReference>()?.name)
                    val prepareCall = ctor.implementation!!.instructions.first() as RegisterRangeInstruction
                    assertEquals(1, prepareCall.registerCount)
                    assertEquals(ctor.implementation!!.registerCount - 2, prepareCall.startRegister,
                        "Only the payload parameter may change; preserve native UID and constructor flags")
                    assertTrue(item.methods.any { it.name == "patch_setPlaylistPayload" })
                    assertTrue(classDefBy(payload).interfaces.contains(
                        "Lapp/morphe/extension/music/patches/QueueOrigin\$Payload;"))
                }
                for ((type, methods) in listOf("Lhyk;" to listOf("<init>", "u"), "Lhym;" to listOf("z", "w"))) {
                    val item = classDefBy(type)
                    assertTrue(item.interfaces.contains(
                        "Lapp/morphe/extension/music/patches/ReplacementQueueDisplay\$Item;"))
                    for (name in methods) assertTrue(item.methods.single { it.name == name }
                        .implementation!!.instructions.any { instruction ->
                            instruction.getReference<MethodReference>()?.let {
                                it.definingClass.endsWith("/ReplacementQueueDisplay;") && it.name == "prepare"
                            } == true
                        }, "$type->$name must prepare metadata before any holder is bound")
                }
                assertTrue(classDefBy("Ljhf;").methods.flatMap {
                    it.implementation?.instructions?.toList().orEmpty()
                }.any { it.getReference<MethodReference>()?.let { ref ->
                    ref.definingClass.endsWith("/ReplacementQueueDisplay;") && ref.name == "display"
                } == true })
                val queueSnapshot = classDefBy("Labri;").methods.single { it.name == "patch_queueSnapshot" }
                val snapshotCode = queueSnapshot.implementation!!.instructions.toList()
                assertTrue(snapshotCode.any { it.opcode == Opcode.MONITOR_ENTER })
                assertTrue(snapshotCode.none { it.getReference<MethodReference>()?.let { ref ->
                    ref.name == "subList" || ref.definingClass == "Labrm;"
                } == true }, "Patch snapshots must not acquire the observable lane monitor")
                assertTrue(snapshotCode.any { it.getReference<MethodReference>()?.let { ref ->
                    ref.definingClass == "Labre;" && ref.name == "O"
                } == true })
                assertTrue(classDefBy("Liby;").methods.single { it.name == "patch_atvItems" }
                    .implementation!!.instructions.any {
                        it.getReference<MethodReference>()?.name == "patch_queueSnapshot"
                    })
                val rowClass = classDefBy("Ladgz;")
                assertTrue(AccessFlags.FINAL.isSet(rowClass.fields.single { it.name == "a" }.accessFlags))
                assertTrue(!AccessFlags.FINAL.isSet(rowClass.fields.single { it.type == "[B" }.accessFlags))
                val rowBridge = rowClass.methods.single { it.name == "patch_playlistOriginalBytes" }
                assertTrue(rowBridge.implementation!!.instructions.any {
                    it.getReference<MethodReference>()?.name == "patch_parseNewElement"
                }, "The original native bytes must bypass replacement hooks")
                assertTrue(classDefBy("Landroid/support/v7/widget/RecyclerView;").methods.any {
                    it.name == "patch_refreshPlaylistRows"
                })
                assertTrue(classDefBy("Lizz;").methods.single { it.name == "k" }
                    .implementation!!.instructions.any {
                        it.getReference<MethodReference>()?.name == "patch_nativePlaylistMenu"
                    }, "Direct native overflow must report its actual sender and row")
                val opener = classDefBy("Lizz;")
                val bridge = opener.methods.single { it.name == "patch_nativePlaylistMenu" }.implementation!!
                val bridgeCode = bridge.instructions.toList()
                val parse = bridgeCode.indexOfFirst { it.getReference<MethodReference>()?.name == "parseFrom" }
                val scope = bridgeCode.indexOfFirst { it.getReference<MethodReference>()?.name == "nativeShelfMenu" }
                assertTrue(scope >= 0 && parse > scope)
                assertEquals((bridgeCode[scope + 1] as OneRegisterInstruction).registerA,
                    (bridgeCode[parse] as FiveRegisterInstruction).registerD)
                assertEquals(Opcode.RETURN_OBJECT, bridgeCode[parse + 3].opcode)
                assertEquals(Opcode.RETURN_OBJECT, bridgeCode.last().opcode)
                assertEquals(bridge.registerCount - 3, (bridgeCode.last() as OneRegisterInstruction).registerA)
                val open = opener.methods.single { it.name == "k" }.implementation!!.instructions.toList()
                val scoped = (open[1] as OneRegisterInstruction).registerA
                val legacyDispatch = open.single { it.getReference<MethodReference>()?.let { target ->
                    target.definingClass == "Lizz;" && target.name == "j"
                } == true } as FiveRegisterInstruction
                assertEquals(scoped, legacyDispatch.registerD)
                val show = opener.methods.single { it.name == "j" }.implementation!!.instructions.toList()
                assertTrue(show.none { it.getReference<MethodReference>()?.name == "patch_manualReplacementItems" })
                for (type in listOf("Ljgi;", "Ljgj;")) {
                    assertTrue(classDefBy(type).methods.none { it.name == "patch_preparePlaylistRow" },
                        "Shelf rendering must run on native batches, not on each holder bind")
                }
                val shelfOwner = classDefBy("Like;")
                for (name in listOf("G", "hT")) {
                    val body = shelfOwner.methods.single { it.name == name }.implementation!!.instructions.toList()
                    val convert = body.indexOfFirst { it.getReference<MethodReference>()?.name == "w" }
                    val batch = body.indexOfFirst { it.getReference<MethodReference>()?.name == "patch_prepareShelfBatch" }
                    assertEquals(convert + 2, batch)
                    assertEquals((body[convert + 1] as OneRegisterInstruction).registerA,
                        (body[batch] as FiveRegisterInstruction).registerD)
                }
                assertTrue(shelfOwner.methods.single { it.name == "<init>" }.implementation!!.instructions.any {
                    it.getReference<MethodReference>()?.name == "register"
                }, "Native cached models must be refreshed without holder listeners")
                val click = classDefBy("Ljgh;").methods.flatMap { it.implementation?.instructions?.toList().orEmpty() }
                assertTrue(click.count { it.getReference<MethodReference>()?.let { target ->
                    target.definingClass == "Lijh;" && target.name == "d"
                } == true } >= 2)
                assertTrue(classDefBy("Lwij;").methods.none { it.name == "patch_prepareManualReplacementResponse" },
                    "Manual replacement must let native WatchNext load the original playlist")
                val detail = classDefBy("Liiz;")
                assertTrue(detail.interfaces.contains("Lapp/morphe/extension/music/patches/PlaylistMenuContext\$Page;"))
                assertTrue(detail.methods.single { it.name == "onResume" }.implementation!!.instructions.first()
                    .getReference<MethodReference>()?.name == "attachPage")
                val header = detail.methods.single { it.name == "q" && it.parameterTypes.size == 2 }
                assertEquals(0, header.implementation!!.instructions.count {
                    it.getReference<MethodReference>()?.name == "pageReady"
                })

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
