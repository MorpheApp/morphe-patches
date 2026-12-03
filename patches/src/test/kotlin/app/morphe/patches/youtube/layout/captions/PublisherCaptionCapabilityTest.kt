package app.morphe.patches.youtube.layout.captions

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.fieldAccess
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.WideLiteralInstruction
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PublisherCaptionCapabilityTest {
    @Test
    fun `missing presenter leaves the publisher bridge entirely uninstalled`(@TempDir workspace: File) {
        val apk = System.getProperty("captionsApk")
        assumeTrue(!apk.isNullOrBlank()) { "Pass -PcaptionsApk=/absolute/path/to/stock-youtube.apk" }
        val fixture = patch {
            dependsOn(stableCaptionBlocksPatch)
            execute {
                // A successful preflight only prepares edits; even late failure must not apply them.
                assertNotNull(publisherCaptionEditsOrNull())
                val setter = CaptionWindowSetterFingerprint
                val cue = CaptionCueToStringFingerprint.instructionMatches[4].fieldReference
                val alternate = Fingerprint(
                    superclass = setter.classDef.type,
                    name = setter.method.name,
                    returnType = "V",
                    parameters = listOf(cue.definingClass),
                    filters = listOf(
                        fieldAccess(opcode = Opcode.IPUT_OBJECT, definingClass = "this", type = cue.definingClass),
                        methodCall(smali = "Ljava/util/List;->clear()V"),
                    ),
                ).classDef
                val owner = mutableClassDefBy(alternate.type)
                owner.methods.remove(owner.methods.single { it.name == "onLayout" })
                assertNull(publisherCaptionEditsOrNull())
                for (helper in listOf("patch_hasPublisherPlacement", "patch_getCaptionSize",
                    "patch_getPublisherWindowStyle", "patch_getPublisherAnchor")) {
                    assertTrue(Fingerprint(name = helper).matchAllOrNull().orEmpty()
                        .none { !it.classDef.type.startsWith("Lapp/morphe/extension/") }, helper)
                }
                assertTrue(Fingerprint(filters = listOf(methodCall(name = "prepareRowText",
                    definingClass = "Lapp/morphe/extension/youtube/patches/captions/NativeCaptionFormatting;")))
                    .matchAllOrNull().isNullOrEmpty())
                val included = Fingerprint(
                    definingClass = "Lapp/morphe/extension/youtube/patches/captions/CaptionAppearanceStyle;",
                    name = "isPatchIncluded",
                ).method.implementation!!.instructions.first() as WideLiteralInstruction
                assertTrue(included.wideLiteral == 0L)
            }
        }
        Patcher(PatcherConfig(File(apk), workspace, validate = true)).use { patcher ->
            patcher += setOf(fixture)
            runBlocking {
                patcher().collect { result -> assertNull(result.exception, result.exception?.stackTraceToString()) }
            }
        }
    }
}
