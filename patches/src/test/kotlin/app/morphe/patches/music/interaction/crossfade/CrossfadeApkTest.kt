/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

/**
 * Applies Crossfade to real YouTube Music APKs and checks the patched bytecode.
 *
 * Run with every supported target, comma separated, and an Android SDK with build tools:
 * `ANDROID_HOME=/path/to/sdk ./gradlew :patches:test --tests '*CrossfadeApkTest*'
 * -PcrossfadeApks=/abs/9.15.51.apk,/abs/9.47.52.apk`
 *
 * Without crossfadeApks the tests are skipped. Patching an APK that the patch does not match
 * fails, and so does a hook the ART verifier would reject at runtime: a successful patch alone
 * does not prove that, as an invoke with a register above v15 once showed.
 */
package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.music.shared.MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE
import app.morphe.patches.music.shared.MedialibPlayerSeekToFingerprint
import app.morphe.patches.shared.MdxMediaRouteButtonPerformClickFingerprint
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val EXTENSION = "Lapp/morphe/extension/music/patches/CrossfadePatch;"

class CrossfadeApkTest {

    private fun apks(): List<File> {
        val paths = System.getProperty("crossfadeApks").orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        assumeTrue(paths.isNotEmpty()) { "Pass -PcrossfadeApks to patch real YouTube Music APKs" }
        return paths.map { File(it).canonicalFile.also { file -> assertTrue(file.isFile, "No APK at $file") } }
    }

    private fun sdk(): File? = (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))
        ?.let(::File)?.takeIf { it.resolve("build-tools").isDirectory }

    /**
     * Each extension call the patch injects, by the method it hooks.
     */
    private val hookChecks: List<Pair<String, () -> Unit>> = listOf(
        "pauseVideo holds back the pause" to {
            val method = PauseVideoFingerprint.method
            assertEquals(listOf("I"), method.parameterTypes.map { it.toString() },
                "pauseVideo takes the stoppage reason")
            assertReturnEarlyHook(method, "onBeforePauseVideo", "(Ljava/lang/Object;I)Z")
        },
        "cast button shows the disclaimer" to {
            val method = MdxMediaRouteButtonPerformClickFingerprint.method
            assertReturnEarlyHook(method, "onCastButtonClick", "(Landroid/view/View;)Z")
            // performClick has more than 16 registers, so p0 needs the range form.
            assertEquals(Opcode.INVOKE_STATIC_RANGE, method.instructions.first().opcode)
        },
        "playVideo starts the resume fade" to {
            assertFirstCall(PlayVideoFingerprint.method, "onPlayVideo")
        },
        "loadVideo records the load" to {
            assertFirstCall(LoadVideoFingerprint.method, "onBeforeLoadVideo")
        },
        "stopVideo ends a running fade" to {
            assertReturnEarlyHook(StopVideoFingerprint.method, "onBeforeStopVideo", "(Ljava/lang/Object;I)Z")
        },
        "MedialibPlayer.seekTo starts the seek crossfade" to {
            val method = MedialibPlayerSeekToFingerprint.method
            assertEquals("J", method.parameterTypes.first().toString(), "seekTo takes the position first")
            assertEquals(StopVideoFingerprint.originalClassDef.type, method.definingClass,
                "seekTo belongs to the medialib player")
            assertFirstCall(method, "onBeforeSeekTo")
            assertEquals(Opcode.INVOKE_STATIC_RANGE, method.instructions.first().opcode)
        },
        "time bar touches arm the shadow" to {
            val method = TimeBarTouchFingerprint.method
            assertEquals(classDefBy(MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE).superclass, method.definingClass,
                "The time bar's own touch handler, in its superclass")
            assertFirstCall(method, "onTimeBarTouch")
            assertEquals(Opcode.INVOKE_STATIC_RANGE, method.instructions.first().opcode)
        },
        "seekTo bridge restarts repeat-one" to {
            val seek = PlayerSeekToFingerprint.originalMethod
            assertEquals(listOf("J"), seek.parameterTypes.map { it.toString() })
            val internalSeek = seek.instructions.mapNotNull { it.getReference<MethodReference>() }
                .single { it.parameterTypes.map(CharSequence::toString) == listOf("I", "J", "Z") }
            assertEquals(seek.definingClass, internalSeek.definingClass,
                "seekTo(positionMs) seeks the player itself")

            val impl = classDefBy(ExoPlayerImplFingerprint.originalClassDef.type)
            val bridge = impl.methods.singleOrNull { it.name == "patch_seekTo" }
                ?: fail("ExoPlayerImpl has no patch_seekTo bridge")
            val call = bridge.instructions.firstNotNullOf { it.getReference<MethodReference>() }
            assertEquals(seek.name, call.name, "The bridge calls BasePlayer.seekTo(positionMs)")
        },
        "audio session bridge reads the session" to {
            val getter = AnnounceAudioSessionFingerprint.instructionMatches.first().methodReference
            val implementation = classHierarchy(ExoPlayerImplFingerprint.originalClassDef.type)
                .flatMap { it.methods }
                .first { it.name == getter.name && it.returnType == "I" && it.parameterTypes.isEmpty() }
            // ExoPlayer keeps the session as an Integer, unlike the values of its other int getters.
            assertTrue(implementation.instructions.any {
                it.getReference<MethodReference>()?.toString() == "Ljava/lang/Integer;->intValue()I"
            }, "${getter.name} is not getAudioSessionId")
        },
        "pauseVideo bridge calls the hooked method" to {
            val medialib = classDefBy(StopVideoFingerprint.originalClassDef.type)
            val bridge = medialib.methods.singleOrNull { it.name == "patch_pauseVideo" }
                ?: fail("The medialib player has no patch_pauseVideo bridge")
            val call = bridge.instructions.firstNotNullOf { it.getReference<MethodReference>() }
            assertEquals(PauseVideoFingerprint.originalMethod.name, call.name)
        },
    )

    private fun assertFirstCall(method: MutableMethod, extensionMethod: String) {
        val call = method.instructions.first().getReference<MethodReference>()
            ?: fail("${method.name} does not start with a call")
        assertEquals(EXTENSION, call.definingClass)
        assertEquals(extensionMethod, call.name)
        assertMoveResultsFollowInvokes(method)
    }

    /**
     * The hook calls the extension, moves its result and returns early when it is true.
     */
    private fun assertReturnEarlyHook(method: MutableMethod, extensionMethod: String, descriptor: String) {
        val instructions = method.instructions.toList()
        val call = instructions[0].getReference<MethodReference>()
            ?: fail("${method.definingClass}->${method.name} does not start with the hook call")
        assertEquals(EXTENSION, call.definingClass)
        assertEquals(extensionMethod, call.name)
        assertEquals(descriptor, "(" + call.parameterTypes.joinToString("") + ")" + call.returnType)
        assertEquals(Opcode.MOVE_RESULT, instructions[1].opcode, "The hook result is moved")
        assertEquals(Opcode.IF_EQZ, instructions[2].opcode, "The hook result is checked")
        assertMoveResultsFollowInvokes(method)
    }

    /**
     * ART rejects a class whose move-result has no invoke right before it, which is what an
     * unencodable invoke leaves behind.
     */
    private fun assertMoveResultsFollowInvokes(method: MutableMethod) {
        val instructions: List<Instruction> = method.instructions.toList()
        instructions.forEachIndexed { index, instruction ->
            if (instruction.opcode in MOVE_RESULTS) {
                val previous = instructions.getOrNull(index - 1)?.opcode
                // Opcode.name is the smali spelling, so the result-producing flag is checked instead.
                assertTrue(previous != null && previous.setsResult(),
                    "${method.definingClass}->${method.name}: ${instruction.opcode} at $index follows $previous")
            }
        }
    }

    @Test
    fun `crossfade hooks are well formed on every supplied target`() {
        val failures = mutableListOf<String>()
        for (apk in apks()) {
            val fixture = patch {
                dependsOn(crossfadePatch)
                execute {
                    for ((name, check) in hookChecks) {
                        try {
                            check()
                        } catch (e: Throwable) {
                            failures += "${apk.name}: $name: ${e.message}"
                        }
                    }
                }
            }
            val workspace = Files.createTempDirectory("crossfade-apk-test").toFile()
            try {
                Patcher(PatcherConfig(apk, workspace)).use { patcher ->
                    patcher += setOf(fixture)
                    runBlocking {
                        patcher().collect { result ->
                            result.exception?.let {
                                failures += "${apk.name}: ${result.patch}: ${it.stackTraceToString().take(3000)}"
                            }
                        }
                    }
                    // Fingerprints keep their match across patchers in one JVM. Writing the DEX
                    // clears them, so the next APK is matched afresh.
                    patcher.get()
                }
            } finally {
                workspace.deleteRecursively()
            }
            println("Checked ${apk.name}")
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `patched dex passes the Android SDK verifier on every supplied target`() {
        val apks = apks()
        val sdk = sdk()
        assumeTrue(sdk != null) { "Set ANDROID_HOME to an Android SDK with build tools" }
        for (apk in apks) {
            val workspace = Files.createTempDirectory("crossfade-dex-verify").toFile()
            try {
                Patcher(PatcherConfig(apk, workspace, verifier = SdkDexVerifier(sdk!!))).use { patcher ->
                    patcher += setOf(crossfadePatch)
                    runBlocking {
                        patcher().collect { result ->
                            result.exception?.let { throw AssertionError("${apk.name}: ${result.patch}", it) }
                        }
                    }
                    // Writing the patched DEX runs dexdump and d8 over it.
                    patcher.get()
                }
            } finally {
                workspace.deleteRecursively()
            }
            println("Verified ${apk.name}")
        }
    }

    private companion object {
        val MOVE_RESULTS = setOf(Opcode.MOVE_RESULT, Opcode.MOVE_RESULT_WIDE, Opcode.MOVE_RESULT_OBJECT)
    }
}
