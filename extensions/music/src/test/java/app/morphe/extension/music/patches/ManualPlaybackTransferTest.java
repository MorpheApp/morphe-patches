package app.morphe.extension.music.patches;

import android.media.session.*;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import java.lang.ref.WeakReference;
import java.lang.reflect.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.*;
import static org.junit.Assert.*;
import static app.morphe.extension.music.patches.ReplacementPlaybackRegressionTest.field;

/** Runs the existing production restore method with JVM transport/player boundaries. */
public final class ManualPlaybackTransferTest {
    Object oldPlayer, oldSession;
    long oldTime, oldLength, oldRevision;

    long sought = -1;
    Class<?> condition, transfer;
    AtomicLong revision;
    @Before public void setup() throws Exception {
        LyricsTestEnv.bootstrap();
        oldPlayer = field(VideoInformation.class, "playerRef").get(null);
        oldSession = field(EnableAudioVideoSwitchPatch.class, "playbackSession").get(null);
        oldTime = VideoInformation.getVideoTime(); oldLength = VideoInformation.getVideoLength();
        revision = (AtomicLong)field(EnableAudioVideoSwitchPatch.class, "transportRevision").get(null);
        oldRevision = revision.get();
        field(VideoInformation.class, "playerRef").set(null, new WeakReference<VideoInformation.PlaybackController>(position -> { sought = position; return true; }));
        field(VideoInformation.class, "videoTime").setLong(null, 0);
        field(VideoInformation.class, "videoLength").setLong(null, 240_000);
        field(EnableAudioVideoSwitchPatch.class, "playbackSession").set(null, new WeakReference<MediaSession>(null));
        condition = Class.forName(EnableAudioVideoSwitchPatch.class.getName() + "$Condition");
        transfer = Class.forName(EnableAudioVideoSwitchPatch.class.getName() + "$PlaybackTransfer");
    }
    @After public void cleanup() throws Exception {
        field(VideoInformation.class, "playerRef").set(null, oldPlayer);
        field(VideoInformation.class, "videoTime").setLong(null, oldTime);
        field(VideoInformation.class, "videoLength").setLong(null, oldLength);
        field(EnableAudioVideoSwitchPatch.class, "playbackSession").set(null, oldSession);
        revision.set(oldRevision);
    }
    void restore(int from, int ready, boolean current, boolean userCommand) throws Exception {
        var ctor = transfer.getDeclaredConstructors()[0]; ctor.setAccessible(true);
        Object saved = ctor.newInstance(90_000L, revision.get(), 0L, null, new WeakReference<MediaSession>(null));
        if (userCommand) revision.incrementAndGet();
        Object selected = Proxy.newProxyInstance(condition.getClassLoader(), new Class<?>[]{condition}, (p,m,a) -> current);
        var method = EnableAudioVideoSwitchPatch.class.getDeclaredMethod("restorePlayback", transfer, condition, long.class);
        method.setAccessible(true); method.invoke(null, saved, selected, 0L);
    }
    @Test public void retainsSourcePositionForLongerTarget() throws Exception {
        assertEquals(90_000, EnableAudioVideoSwitchPatch.playbackSeekTarget(90_000, 240_000));
    }
    @Test public void seekIsClampedToTargetDuration() throws Exception {
        long target = EnableAudioVideoSwitchPatch.playbackSeekTarget(90_000, 60_000);
        assertEquals(59_499, target);
        assertTrue("Must not activate VideoInformation's <=500 ms skip-to-end path", 60_000 - target > 500);
    }
    @Test public void pausedAndPlayingTransportAreRestoredInBothDirections() {
        assertEquals(PlaybackState.STATE_PAUSED, EnableAudioVideoSwitchPatch.playbackStateToRestore(
                PlaybackState.STATE_PAUSED, PlaybackState.STATE_PLAYING, 1, 1));
        assertEquals(PlaybackState.STATE_PLAYING, EnableAudioVideoSwitchPatch.playbackStateToRestore(
                PlaybackState.STATE_PLAYING, PlaybackState.STATE_PAUSED, 1, 1));
        assertEquals(PlaybackState.STATE_NONE, EnableAudioVideoSwitchPatch.playbackStateToRestore(
                PlaybackState.STATE_PLAYING, PlaybackState.STATE_PAUSED, 1, 2));
    }
    @Test public void explicitTransportDuringSwitchWins() throws Exception {
        restore(0, 0, true, true); assertEquals(-1, sought);
    }
    @Test public void nextDuringSwitchCannotSeekAnotherOccurrence() throws Exception {
        restore(0, 0, false, false); assertEquals(-1, sought);
    }
}
