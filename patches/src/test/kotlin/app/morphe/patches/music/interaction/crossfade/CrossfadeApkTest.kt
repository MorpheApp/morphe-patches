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
 *
 * every fingerprint must match one method like the desktop tool's `--validate`
 */
package app.morphe.patches.music.interaction.crossfade

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.dex.SdkDexVerifier
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.util.p0Register
import app.morphe.patcher.patch.classDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.getReference
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.music.interaction.casting.castingPatch
import app.morphe.patches.music.interaction.jam.jamQueueSharingPatch
import app.morphe.patches.music.layout.miniplayer.changeMiniplayerColorPatch
import app.morphe.patches.music.misc.assistant.settingsAssistantPatch
import app.morphe.patches.music.shared.MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE
import app.morphe.patches.music.shared.MedialibPlayerSeekToFingerprint
import app.morphe.patches.music.video.audio.loudness.AudioSinkHandleBufferFingerprint
import app.morphe.patches.music.video.audio.loudness.smartLoudnessPatch
import app.morphe.patches.shared.MdxMediaRouteButtonPerformClickFingerprint
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue

private const val TWO_PLAYER_CLASS = "Lapp/morphe/extension/music/patches/CrossfadePatch;"

class CrossfadeApkTest {

    private fun apks(): List<File> {
        val paths = System.getProperty("crossfadeApks").orEmpty()
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        assumeTrue(paths.isNotEmpty()) { "Pass -PcrossfadeApks to patch real YouTube Music APKs" }
        return paths.map { File(it).canonicalFile.also { file -> assertTrue(file.isFile, "No APK at $file") } }
    }

    private fun sdk(): File? = (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT"))
        ?.let(::File)?.takeIf { it.resolve("build-tools").isDirectory }

    // what the two player engine injects, the adaptive engine's hooks on the same methods must leave it as is
    private val twoPlayerChecks: List<Pair<String, () -> Unit>> = listOf(
        "pauseVideo holds back the pause" to {
            val method = PauseVideoFingerprint.method
            assertEquals(listOf("I"), method.parameterTypes.map { it.toString() },
                "pauseVideo takes the stoppage reason")
            assertHook(method, "onBeforePauseVideo", "(Ljava/lang/Object;I)Z")
        },
        "cast button shows the disclaimer" to {
            val method = MdxMediaRouteButtonPerformClickFingerprint.method
            assertHook(method, "onCastButtonClick", "(Landroid/view/View;)Z")
        },
        "playVideo starts the resume fade" to {
            assertHook(PlayVideoFingerprint.method, "onPlayVideo")
        },
        "loadVideo records the load" to {
            assertHook(LoadVideoFingerprint.method, "onBeforeLoadVideo")
        },
        "stopVideo ends a running fade" to {
            assertHook(StopVideoFingerprint.method, "onBeforeStopVideo", "(Ljava/lang/Object;I)Z")
        },
        "MedialibPlayer.seekTo starts the seek crossfade" to {
            val method = MedialibPlayerSeekToFingerprint.method
            assertEquals("J", method.parameterTypes.first().toString(), "seekTo takes the position first")
            assertEquals(StopVideoFingerprint.originalClassDef.type, method.definingClass,
                "seekTo belongs to the medialib player")
            assertHook(method, "onBeforeSeekTo")
        },
        "time bar touches arm the shadow" to {
            val method = TimeBarTouchFingerprint.method
            assertEquals(classDefBy(MUSIC_PLAYBACK_CONTROLS_TIME_BAR_CLASS_TYPE).superclass, method.definingClass,
                "The time bar's own touch handler, in its superclass")
            assertHook(method, "onTimeBarTouch")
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

    // each extension call the adaptive engine injects, by the method it hooks
    private val adaptiveChecks: List<Pair<String, () -> Unit>> = listOf(
        "stopVideo tells of a skip" to { assertFirstCall(StopVideoFingerprint.method, "onBeforeStopVideo") },
        "playNextInQueue tells of a skip" to { assertFirstCall(PlayNextInQueueFingerprint.method, "onBeforePlayNext") },
        "pauseVideo tells of the pause and its reason" to {
            val method = PauseVideoFingerprint.method
            assertEquals(listOf("I"), method.parameterTypes.map { it.toString() },
                "pauseVideo takes the stoppage reason")
            assertFirstCall(method, "onBeforePauseVideo")
        },
        "the player's pause can wait for the fade on its way to the playback thread" to {
            val method = SendPlayWhenReadyFingerprint.method
            val instructions = method.instructions.toList()
            val index = instructions.indexOfFirst {
                it.getReference<MethodReference>()?.name == "sendPlayWhenReady"
            }
            assertTrue(index >= 3, "No sendPlayWhenReady")
            val hook = instructions[index].getReference<MethodReference>()!!
            assertEquals("Lapp/morphe/extension/music/patches/PlayerPause;", hook.definingClass)
            assertEquals(Opcode.INVOKE_STATIC, instructions[index].opcode)
            // obtainMessage's result and the message in it, in place of its sendToTarget
            val obtain = instructions[index - 3].getReference<MethodReference>()!!
            assertEquals(listOf("I", "I", "I"), obtain.parameterTypes.map { it.toString() })
            assertEquals(Opcode.MOVE_RESULT_OBJECT, instructions[index - 2].opcode)
            assertEquals(Opcode.IGET_OBJECT, instructions[index - 1].opcode)
            assertTrue(instructions.none {
                it.getReference<MethodReference>()?.definingClass == obtain.returnType
            }, "The message is sent once, by the extension")
            val field = systemMessageField
            assertEquals(obtain.returnType, field.definingClass)
            assertTrue(classDefBy(field.definingClass).methods.any {
                it.calls("Landroid/os/Message;", "sendToTarget")
            }, "The field holds the message that is sent")
        },
        "playVideo tells of the resume" to { assertFirstCall(PlayVideoFingerprint.method, "onPlayVideo") },
        "loadVideo ends an account change" to { assertFirstCall(LoadVideoFingerprint.method, "onBeforeLoadVideo") },
        "a dismissal is no skip" to {
            assertFirstCall(HandleDismissWatchEventFingerprint.method, "onQueueDismissed")
        },
        "repeat-one is detected" to { assertFirstCall(LoopStateAdapterFingerprint.method, "onLoopStateChanged") },
        "the sleep timer is detected" to {
            assertFirstCall(SleepTimerStateSetterFingerprint.method, "onSleepTimerStateChanged")
        },
        "the service's pause and play are hooked on the player check" to {
            assertCallAfterPlayerCheck(PlaybackServicePauseFingerprint, "onServicePause")
            assertCallAfterPlayerCheck(PlaybackServicePlayFingerprint, "onServicePlay")
        },
        "cast button shows the disclaimer" to {
            val method = MdxMediaRouteButtonPerformClickFingerprint.method
            assertReturnEarlyHook(method, ADAPTIVE_CLASS, "onCastButtonClick", "(Landroid/view/View;)Z")
            // where performClick has more than 16 registers p0 needs the range form
            assertEquals(
                if (method.p0Register > 15) Opcode.INVOKE_STATIC_RANGE else Opcode.INVOKE_STATIC,
                method.instructions.first().opcode
            )
        },
        "the player's own getters are read" to {
            val impl = classDefBy(ExoPlayerImplFingerprint.originalClassDef.type)
            mapOf(
                "patch_getCurrentPosition" to ExoPlayerGetCurrentPositionFingerprint.originalMethod.name,
                "patch_getDuration" to ExoPlayerGetDurationFingerprint.originalMethod.name,
            ).forEach { (bridgeName, name) ->
                val bridge = impl.methods.singleOrNull { it.name == bridgeName } ?: fail("No $bridgeName")
                assertEquals(name, bridge.instructions.firstNotNullOf { it.getReference<MethodReference>() }.name)
            }
            listOf("patch_getPlaybackSpeed", "patch_getPlaybackState", "patch_setVolume").forEach { name ->
                assertTrue(impl.methods.any { it.name == name }, "No $name")
            }
        },
        "the player shares one audio session" to {
            assertCalls(GenerateAudioSessionFingerprint.method, ADAPTIVE_CLASS, "audioSessionId")
            assertReturnEarlyHook(CloseAudioEffectSessionFingerprint.method, ADAPTIVE_CLASS, "keepAudioSession", "(I)Z")
        },
        "the player's track becomes the single output's" to {
            assertCalls(AudioTrackBuildFingerprint.method, "$EXTENSION_PACKAGE/SingleOutput;", "build")
        },
        "the sink's buffers, format, offset and volume pass the tap" to {
            val tap = "$EXTENSION_PACKAGE/AudioTap;"
            assertCalls(AudioSinkHandleBufferFingerprint.method, tap, "writable")
            assertCalls(AudioSinkHandleBufferFingerprint.method, tap, "onHandleBuffer")
            assertCalls(AudioSinkStreamOffsetFingerprint.method, tap, "onSinkStreamOffset")
            val sink = classDefBy(AudioSinkHandleBufferFingerprint.originalClassDef.type)
            assertCalls(sink.methods.single { it.name == "patch_tapConfigure" }, tap, "onSinkConfigure")
            assertTrue(sink.methods.none { method -> method.calls(AUDIO_TRACK_TYPE, "setVolume") },
                "A volume change that does not pass the shared hook")
        },
        "the media cache passes the tap" to {
            val tap = "$EXTENSION_PACKAGE/MediaTap;"
            assertCalls(CacheSinkWriteFingerprint.method, tap, "onData")
            assertCalls(CacheSourceReadFingerprint.method, tap, "onData")
            assertCalls(CacheSourceOpenFingerprint.method, CacheSourceOpenFingerprint.originalClassDef.type, "patch_tapOpen")
        },
        "songs end where the crossfade wants" to {
            val source = classDefBy(GaplessMediaSourceFingerprint.originalClassDef.type)
            listOf("patch_clipCurrent", "patch_handler").forEach { name ->
                assertTrue(source.methods.any { it.name == name }, "No $name")
            }
            assertCalls(PlaybackConstructorFingerprint.method, "$EXTENSION_PACKAGE/PlaybackStreams;", "onPlayback")
        },
        "the cache lists its keys" to {
            assertBridge(CacheSourceReadFingerprint, "patch_keys")
        },
        "the queue moves to the next and the previous song" to {
            val next = assertBridge(QueueNavigatorFingerprint, "patch_moveToNext")
            val previous = assertBridge(QueueNavigatorFingerprint, "patch_moveToPrevious")
            val (toNext, toPrevious) = listOf(next, previous).map { method ->
                method.implementation!!.instructions.firstNotNullOf { it.getReference<FieldReference>() }
            }
            assertEquals(toNext.type, toPrevious.type)
            assertTrue(toNext.name != toPrevious.name, "Next and previous are the same move")
        },
        "Next asks whether a transition is left" to {
            assertEquals(
                1,
                classDefBy(QueueNavigatorFingerprint.originalClassDef.type).methods
                    .count { it.calls("$EXTENSION_PACKAGE/GaplessTransition;", "onNext") }
            )
            assertBridge(DirectorSeekFingerprint, "patch_seekSources")
        },
        "the sink tells its track" to {
            val getAudioTrack = assertBridge(AudioSinkHandleBufferFingerprint, "patch_getAudioTrack")
            assertTrue(AccessFlags.PUBLIC.isSet(classDefBy(getAudioTrack.definingClass).accessFlags), "The sink is not public")
            assertCalls(
                Fingerprint(definingClass = "$EXTENSION_PACKAGE/AudioTap;", name = "trackOf").method,
                getAudioTrack.definingClass, getAudioTrack.name
            )
        },
    )

    private fun assertBridge(fingerprint: Fingerprint, name: String): Method =
        classDefBy(fingerprint.originalClassDef.type).methods.singleOrNull { it.name == name }
            ?: fail("No $name")

    private fun Method.calls(definingClass: String, name: String) = implementation?.instructions?.any {
        val call = it.getReference<MethodReference>()
        call?.definingClass == definingClass && call.name == name
    } == true

    private fun assertCalls(method: Method, definingClass: String, name: String) =
        assertTrue(method.calls(definingClass, name), "${method.definingClass}->${method.name} does not call $name")

    private fun assertCallAfterPlayerCheck(fingerprint: Fingerprint, extensionMethod: String) {
        val check = fingerprint.instructionMatches[1]
        val call = fingerprint.method.instructions.toList()[check.index + 1].getReference<MethodReference>()
        assertEquals(extensionMethod, call?.name)
        assertMoveResultsFollowInvokes(fingerprint.method)
    }

    // method starts with the hook, after at most the adaptive engine's own
    // @param descriptor for a hook that returns early when the extension returns true
    private fun assertHook(method: MutableMethod, extensionMethod: String, descriptor: String? = null) {
        val instructions = method.instructions.toList()
        val index = instructions.indexOfFirst {
            it.getReference<MethodReference>()?.definingClass == TWO_PLAYER_CLASS
        }
        assertTrue(index in 0..6, "${method.name} does not start with the hook, which is at $index")
        assertTrue(instructions.take(index).mapNotNull { it.getReference<MethodReference>() }
            .all { it.definingClass == ADAPTIVE_CLASS }, "${method.name} calls something before the hook")
        val call = instructions[index].getReference<MethodReference>()!!
        assertEquals(extensionMethod, call.name)
        if (descriptor != null) {
            assertEquals(descriptor, "(" + call.parameterTypes.joinToString("") + ")" + call.returnType)
            assertEquals(Opcode.MOVE_RESULT, instructions[index + 1].opcode, "The hook result is moved")
            assertEquals(Opcode.IF_EQZ, instructions[index + 2].opcode, "The hook result is checked")
        }
        assertMoveResultsFollowInvokes(method)
    }

    private fun assertFirstCall(method: MutableMethod, extensionMethod: String) {
        val call = method.instructions.first().getReference<MethodReference>()
            ?: fail("${method.name} does not start with a call")
        assertEquals(ADAPTIVE_CLASS, call.definingClass)
        assertEquals(extensionMethod, call.name)
        assertMoveResultsFollowInvokes(method)
    }

    /**
     * The hook calls the extension, moves its result and returns early when it is true.
     */
    private fun assertReturnEarlyHook(
        method: MutableMethod,
        extensionClass: String,
        extensionMethod: String,
        descriptor: String
    ) {
        val instructions = method.instructions.toList()
        val call = instructions[0].getReference<MethodReference>()
            ?: fail("${method.definingClass}->${method.name} does not start with the hook call")
        assertEquals(extensionClass, call.definingClass)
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
                    for ((name, check) in twoPlayerChecks + adaptiveChecks) {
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
                Patcher(PatcherConfig(apk, workspace, validate = true)).use { patcher ->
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
    fun `patched dex passes the Android SDK verifier on every supplied target`() =
        verify(setOf(crossfadePatch))

    // casting and smart loudness hook the same audio sink calls, jam the same queue and the miniplayer color the same color change, before crossfade does
    @Test
    fun `crossfade applies together with the patches that share its hooks`() =
        verify(setOf(castingPatch, changeMiniplayerColorPatch, crossfadePatch, jamQueueSharingPatch, smartLoudnessPatch))

    private fun verify(patches: Set<Patch>) {
        val apks = apks()
        val sdk = sdk()
        assumeTrue(sdk != null) { "Set ANDROID_HOME to an Android SDK with build tools" }
        for (apk in apks) {
            val workspace = Files.createTempDirectory("crossfade-dex-verify").toFile()
            try {
                Patcher(PatcherConfig(apk, workspace, verifier = SdkDexVerifier(sdk!!), validate = true)).use { patcher ->
                    // music extension refers to the assistant's, which only this patch adds
                    patcher += patches + settingsAssistantPatch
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
