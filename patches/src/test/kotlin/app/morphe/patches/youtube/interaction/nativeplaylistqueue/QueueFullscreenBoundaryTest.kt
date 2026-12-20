/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.patches.youtube.interaction.nativeplaylistqueue

import java.io.File
import java.net.URLClassLoader
import javax.tools.ToolProvider
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class QueueFullscreenBoundaryTest {
    @Test
    fun `minimized start expires safely and preserves ordinary fullscreen settings`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "extensions/youtube/src/main/proto").isDirectory }
        val output = createTempDirectory("playlist-queue-start").toFile()
        val stubs = mapOf(
            "Nullable" to "package androidx.annotation; public @interface Nullable {}",
            "Logger" to """
                package app.morphe.extension.shared;
                public class Logger {
                    public static void printDebug(java.util.function.Supplier<String> message) {}
                    public static void printException(java.util.function.Supplier<String> message, Exception error) {}
                    public static void printException(java.util.function.Supplier<String> message) {}
                }
            """,
            "Utils" to """
                package app.morphe.extension.shared;
                public class Utils {
                    public static boolean isEmpty(CharSequence str) { return str == null || str.length() == 0; }
                    public static boolean isNotEmpty(CharSequence str) { return !isEmpty(str); }
                    public static Runnable expiration;
                    public static void verifyOnMainThread() {}
                    public static void runOnMainThreadDelayed(Runnable action, long delay) { expiration = action; }
                }
            """,
            "VideoInformation" to """
                package app.morphe.extension.youtube.patches;
                public class VideoInformation {
                    public interface PlaybackController {}
                    public static String videoId = "";
                    public static String getVideoId() { return videoId; }
                    public static boolean lastVideoIdIsShort() { return false; }
                }
            """,
            "PlayerType" to """
                package app.morphe.extension.youtube.shared;
                public enum PlayerType {
                    NONE, HIDDEN, WATCH_WHILE_MINIMIZED, WATCH_WHILE_FULLSCREEN,
                    WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED, INLINE_MINIMAL;
                    public static PlayerType getCurrent() { return WATCH_WHILE_MINIMIZED; }
                    public boolean isNoneHiddenOrSlidingMinimized() {
                        return this == NONE || this == HIDDEN || this == WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED;
                    }
                }
            """,
            "ShortsPlayerState" to """
                package app.morphe.extension.youtube.shared;
                public class ShortsPlayerState {
                    public static boolean isOpen() { return false; }
                }
            """,
            "Settings" to """
                package app.morphe.extension.youtube.settings;
                import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch.OpenFullscreenMode;
                public class Settings {
                    public static java.util.function.Supplier<OpenFullscreenMode> OPEN_VIDEOS_FULLSCREEN =
                        () -> OpenFullscreenMode.LANDSCAPE;
                }
            """
        ).map { (name, source) -> File(output, "$name.java").apply { writeText(source.trimIndent()) } }
        val fixture = File(output, "StartFixture.java").apply {
            writeText("""
                package app.morphe.extension.youtube.patches.queue;
                import java.util.*;
                import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch;
                import app.morphe.extension.youtube.patches.VideoInformation;
                public class StartFixture {
                    static void require(boolean value) { if (!value) throw new AssertionError(); }
                    enum Status { VIDEO_PLAYING }
                    // The patch only holds a weak reference, so the fixture must keep the interface alive.
                    static OpenVideosFullscreenHookPatch.FullscreenInterface fullscreenInterface;
                    public static void verifyFullscreenCoexistence() {
                        int[] fullscreenCalls = {0};
                        fullscreenInterface = new OpenVideosFullscreenHookPatch.FullscreenInterface() {
                            public void patch_exitFullscreen() {}
                            public void patch_enterFullscreen() { fullscreenCalls[0]++; }
                        };
                        OpenVideosFullscreenHookPatch.setFullscreenInterface(fullscreenInterface);
                        VideoInformation.videoId = "abcdefghijk";
                        OpenVideosFullscreenHookPatch.keepVideoMinimized("abcdefghijk");
                        require(OpenVideosFullscreenHookPatch.doNotOpenVideoFullscreenPortrait(false));
                        OpenVideosFullscreenHookPatch.initialize(null);
                        OpenVideosFullscreenHookPatch.playerStatusChanged(Status.VIDEO_PLAYING);
                        require(fullscreenCalls[0] == 0);
                        // The next ordinary video retains the user's automatic fullscreen mode.
                        VideoInformation.videoId = "ZYXWVUTSRQP";
                        OpenVideosFullscreenHookPatch.initialize(null);
                        OpenVideosFullscreenHookPatch.playerStatusChanged(Status.VIDEO_PLAYING);
                        require(fullscreenCalls[0] == 1);
                        OpenVideosFullscreenHookPatch.keepVideoMinimized("ZYXWVUTSRQP");
                        OpenVideosFullscreenHookPatch.keepVideoMinimized(null); // Cancelled queue start.
                        OpenVideosFullscreenHookPatch.initialize(null);
                        OpenVideosFullscreenHookPatch.playerStatusChanged(Status.VIDEO_PLAYING);
                        require(fullscreenCalls[0] == 2);
                        OpenVideosFullscreenHookPatch.keepVideoMinimized("abcdefghijk");
                        var oldExpiration = app.morphe.extension.shared.Utils.expiration;
                        OpenVideosFullscreenHookPatch.keepVideoMinimized("ZYXWVUTSRQP");
                        oldExpiration.run();
                        require(OpenVideosFullscreenHookPatch.doNotOpenVideoFullscreenPortrait(false));
                        app.morphe.extension.shared.Utils.expiration.run();
                        require(!OpenVideosFullscreenHookPatch.doNotOpenVideoFullscreenPortrait(false));
                    }

                }
            """.trimIndent())
        }
        try {
            val sources = File(root,
                "extensions/youtube/src/main/java/app/morphe/extension/youtube/patches/queue")
            assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--release", "17", "-d", output.path,
                File(sources.parentFile, "OpenVideosFullscreenHookPatch.java").path,
                fixture.path, *stubs.map { it.path }.toTypedArray()))
            URLClassLoader(arrayOf(output.toURI().toURL()), null).use { loader ->
                loader.loadClass("app.morphe.extension.youtube.patches.queue.StartFixture")
                    .getMethod("verifyFullscreenCoexistence").invoke(null)
            }
        } finally {
            output.deleteRecursively()
        }
    }
}
