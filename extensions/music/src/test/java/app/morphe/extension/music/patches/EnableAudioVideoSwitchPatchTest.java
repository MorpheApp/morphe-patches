/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3471
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.ContextWrapper;
import android.view.View;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.ref.WeakReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.settings.BooleanSetting;

public class EnableAudioVideoSwitchPatchTest {
    private static final String AUDIO_ID = "A1234567890";
    private static final String VIDEO_ID = "V1234567890";

    @BeforeClass
    public static void initializeSettings() {
        LyricsTestEnv.bootstrap();
    }

    @Before
    public void enable() {
        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, true);
    }

    @After
    public void reset() {
        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        EnableAudioVideoSwitchPatch.resetCurrentTrack();
        VideoInformation.setVideoId("");
    }

    @Test
    public void eligibleTrackKeepsNativeLinkedClickAndDisabledSettingKeepsStock() {
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 0);
        assertTrue(EnableAudioVideoSwitchPatch.canHandlePillClick());
        assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, true));
        assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, true));

        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
        assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, false, false, true));
    }

    @Test
    public void eligiblePillRemovesStockDimmingAndRestoresNativeAlphaWhenDisabled() {
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 0);
        TestPill pill = new TestPill();
        EnableAudioVideoSwitchPatch.applyPillAlpha(pill, 0.4f);
        assertEquals(1.0f, pill.alpha, 0.0f);

        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        EnableAudioVideoSwitchPatch.applyPillAlpha(pill, 0.4f);
        assertEquals(0.4f, pill.alpha, 0.0f);
    }

    @Test
    public void modelChangeAndPlayerRecreationDiscardOldMusicEligibility() {
        VideoInformation.setVideoId(VIDEO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE, 0);
        assertTrue(EnableAudioVideoSwitchPatch.canHandlePillClick());

        VideoInformation.setVideoId(AUDIO_ID);
        assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 0);
        assertTrue(EnableAudioVideoSwitchPatch.canHandlePillClick());

        EnableAudioVideoSwitchPatch.resetCurrentTrack();
        assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
    }

    @Test
    public void podcastLiveAndUnknownMetadataKeepStock() {
        VideoInformation.setVideoId(AUDIO_ID);
        for (String type : new String[] {
                "MUSIC_VIDEO_TYPE_PODCAST_EPISODE", "MUSIC_VIDEO_TYPE_LIVE_STREAM", null
        }) {
            EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, type, 0);
            assertFalse(EnableAudioVideoSwitchPatch.canHandlePillClick());
            assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, false, false, true));
        }
    }

    @Test
    public void tintUsesNativeSelectedAndUnselectedPaletteForMusicOnly() {
        TestPill pill = new TestPill();
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.OFFICIAL_MUSIC_TYPE, 0);
        assertTrue(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));

        VideoInformation.setVideoId(VIDEO_ID);
        assertFalse(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));
        assertTrue(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, true));

        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.USER_MUSIC_TYPE, 0);
        assertTrue(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));
        BooleanSetting.privateSetValue(Settings.ENABLE_AUDIO_VIDEO_SWITCH, false);
        assertFalse(EnableAudioVideoSwitchPatch.renderPillAvailable(pill, false));
    }

    @Test
    public void crossfadeSuspendsOnlyForSwitchAndActualVideo() {
        boolean preference = Settings.CROSSFADE_ENABLED.get();
        VideoInformation.setVideoId(AUDIO_ID);
        assertFalse(CrossfadePatch.smartSwitchSuspended());
        CrossfadePatch.startSmartSwitch(AUDIO_ID, VIDEO_ID);
        assertTrue(CrossfadePatch.smartSwitchSuspended());
        CrossfadePatch.finishSmartSwitch(AUDIO_ID, VIDEO_ID, false);
        assertFalse(CrossfadePatch.smartSwitchSuspended());

        CrossfadePatch.startSmartSwitch(AUDIO_ID, VIDEO_ID);
        VideoInformation.setVideoId(VIDEO_ID);
        CrossfadePatch.finishSmartSwitch(AUDIO_ID, VIDEO_ID, true);
        assertTrue(CrossfadePatch.smartSwitchSuspended());
        VideoInformation.setVideoId(AUDIO_ID);
        CrossfadePatch.onSmartTrack(AUDIO_ID, true);
        assertFalse(CrossfadePatch.smartSwitchSuspended());
        assertEquals(preference, Settings.CROSSFADE_ENABLED.get());
    }

    @Test
    public void autoSongVersionProtectsNativeManualVideoUntilTrackChanges() {
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 0);
        assertFalse(EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, true));
        VideoInformation.setVideoId(VIDEO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE, 0);
        assertTrue(AutoSongVersionPatch.protectsManualChoice(VIDEO_ID));
        VideoInformation.setVideoId(AUDIO_ID);
        assertFalse(AutoSongVersionPatch.protectsManualChoice(VIDEO_ID));
    }

    @Test
    public void publishesBothDirectionsThroughTheNativeModeProvider() {
        java.util.List<Boolean> modes = new java.util.ArrayList<>();
        EnableAudioVideoSwitchPatch.NativeModeAccess provider = modes::add;
        EnableAudioVideoSwitchPatch.publishNativeMode(provider, true);
        EnableAudioVideoSwitchPatch.publishNativeMode(provider, false);
        assertEquals(java.util.List.of(true, false), modes);
    }

    @Test
    public void playbackSyncHandlesBothOffsetsAndNeverSeeksPastTheEnd() {
        assertEquals(42_000, AudioVideoSwitchPlayback.targetPosition(30_000, 12_000L, 80_000));
        assertEquals(30_000, AudioVideoSwitchPlayback.targetPosition(42_000, -12_000L, 60_000));
        assertEquals(42_000, AudioVideoSwitchPlayback.targetPosition(42_000, null, 60_000));
        assertEquals(39_500, AudioVideoSwitchPlayback.targetPosition(49_000, null, 40_000));
        assertEquals(0, AudioVideoSwitchPlayback.targetPosition(5_000, -12_000L, 60_000));
        assertEquals(-1, AudioVideoSwitchPlayback.targetPosition(30_000, null, 0));
    }

    @Test
    public void playbackSyncOnlyCorrectsAnObservedStateMismatch() {
        int paused = android.media.session.PlaybackState.STATE_PAUSED;
        int playing = android.media.session.PlaybackState.STATE_PLAYING;
        int none = android.media.session.PlaybackState.STATE_NONE;
        assertEquals(none, AudioVideoSwitchPlayback.playbackCorrection(paused, paused));
        assertEquals(none, AudioVideoSwitchPlayback.playbackCorrection(playing, playing));
        assertEquals(paused, AudioVideoSwitchPlayback.playbackCorrection(paused, playing));
        assertEquals(playing, AudioVideoSwitchPlayback.playbackCorrection(playing, paused));
    }

    @Test
    public void rejectsUnplayableMismatchedAndLiveTargetResponses() throws Exception {
        JSONObject status = new JSONObject().put("status", "OK");
        JSONObject details = new JSONObject().put("videoId", VIDEO_ID);
        JSONObject response = new JSONObject().put("playabilityStatus", status).put("videoDetails", details);
        assertTrue(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, response));
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(AUDIO_ID, response));

        details.put("isLiveContent", true);
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, response));

        details.remove("isLiveContent");
        status.put("status", "LOGIN_REQUIRED");
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, response));
        assertFalse(EnableAudioVideoSwitchPatch.isPlayableResponse(VIDEO_ID, new JSONObject()));
    }

    @Test
    public void repeatedPillClicksShareOneRequestAndTrackChangeDiscardsIt() throws Exception {
        CountDownLatch workerEntered = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        AtomicInteger queueChecks = new AtomicInteger();
        TestQueue queue = new TestQueue(Runnable::run) {
            @Override
            public boolean patch_atvLocal() {
                queueChecks.incrementAndGet();
                workerEntered.countDown();
                try {
                    assertTrue(releaseWorker.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
                return false;
            }
        };

        EnableAudioVideoSwitchPatch.capture(queue);
        VideoInformation.setVideoId(AUDIO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 0);
        try {
            assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(null, true, false, true));
            assertTrue(workerEntered.await(5, TimeUnit.SECONDS));
            for (int i = 0; i < 10; i++) {
                assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(null, true, false, true));
            }
            assertEquals(1, queueChecks.get());
        } finally {
            VideoInformation.setVideoId(VIDEO_ID);
            EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE, 0);
            releaseWorker.countDown();
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (EnableAudioVideoSwitchPatch.handlePillClick(null, true, true, false)) {
            assertTrue("Pending switch did not finish", System.nanoTime() < deadline);
            Thread.sleep(10);
        }
        assertEquals(0, queue.enqueued);
    }

    @Test
    public void onlyOneInsertionMayChangeTheQueueBeforeDispatch() {
        Object before = new Object();
        Object source = new Object();
        Object after = new Object();
        Object target = new Object();
        Object[] original = {before, source, after};
        assertTrue(EnableAudioVideoSwitchPatch.onlyInserted(original,
                new Object[]{before, source, target, after}, 2, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(original,
                new Object[]{after, source, target, before}, 2, target));
        assertFalse(EnableAudioVideoSwitchPatch.onlyInserted(original,
                new Object[]{before, source, target, after, target}, 2, target));
    }

    @Test
    public void crossfadePreparesVideoLoadSilentlyWhileTheSourceIsPlaying() {
        AtomicBoolean audioMode = new AtomicBoolean(true);
        AtomicInteger broadcasts = new AtomicInteger();
        CrossfadePatch.VideoToggleAccess toggle = new CrossfadePatch.VideoToggleAccess() {
            @Override public boolean patch_isAudioMode() { return audioMode.get(); }
            @Override public void patch_forceAudioModeSilent() { audioMode.set(true); }
            @Override public void patch_restoreVideoModeSilent() { audioMode.set(false); }
            @Override public void patch_restoreVideoMode() { broadcasts.incrementAndGet(); }
        };
        assertTrue(CrossfadePatch.prepareSmartVideoLoad(toggle));
        assertFalse(audioMode.get());
        assertFalse(CrossfadePatch.prepareSmartVideoLoad(toggle));
        assertEquals(0, broadcasts.get());
    }

    @Test
    public void fadeResumesOnlyAfterTransferAndPlaybackAreBothReady() {
        assertTrue(EnableAudioVideoSwitchPatch.shouldDeferFade(true, true));
        assertTrue(EnableAudioVideoSwitchPatch.shouldDeferFade(false, false));
        assertFalse(EnableAudioVideoSwitchPatch.shouldDeferFade(false, true));
    }

    @Test
    public void waitingSnapshotRejectsReorderingEvenWhenTheSourceSurvives() {
        Object source = new Object(), next = new Object(), later = new Object();
        assertTrue(EnableAudioVideoSwitchPatch.sameQueueOrder(
                new Object[]{source, next, later}, new Object[]{source, next, later}));
        assertFalse(EnableAudioVideoSwitchPatch.sameQueueOrder(
                new Object[]{source, next, later}, new Object[]{source, later, next}));
        assertFalse(EnableAudioVideoSwitchPatch.sameQueueOrder(
                new Object[]{source, next}, new Object[]{source, next, later}));
    }

    @Test
    public void headphonesOnAnExistingVideoRevealThePictureDirectly() {
        VideoInformation.setVideoId(VIDEO_ID);
        EnableAudioVideoSwitchPatch.setCurrentTrack(VIDEO_ID, EnableAudioVideoSwitchPatch.VIDEO_TYPE, 0);
        AtomicBoolean nativePlayback = new AtomicBoolean();
        var dispatcher = new EnableAudioVideoSwitchPatch.NativeClickAccess() {
            @Override public boolean patch_atvCanSwitchNatively() { return true; }
            @Override public void patch_atvRunNativeSwitch() { nativePlayback.set(true); }
        };
        assertTrue(EnableAudioVideoSwitchPatch.handlePillClick(dispatcher, true, true, true));
        assertTrue(nativePlayback.get());
        assertEquals(VIDEO_ID, VideoInformation.getVideoId());
    }

    @Test
    public void reversibleVideoPairKeepsOriginalIdAndOppositeOffsetsAcrossHandoffs() {
        TestQueue first = new TestQueue(Runnable::run);
        var occurrence = EnableAudioVideoSwitchPatch.QueueOccurrence.capture(first);
        var pair = new EnableAudioVideoSwitchPatch.VersionPair(AUDIO_ID, VIDEO_ID, 10_000L, occurrence);
        for (int i = 0; i < 3; i++) {
            assertEquals(VIDEO_ID, pair.target(true));
            assertEquals(AUDIO_ID, pair.target(false));
            assertEquals(95_000, 85_000 + pair.offset(true));
            assertEquals(120_000, 130_000 + pair.offset(false));
        }
        assertTrue(pair.at().matches(first));
        assertFalse(pair.at().matches(new TestQueue(Runnable::run)));
        assertFalse(pair.has("unrelated01"));
        var unknown = new EnableAudioVideoSwitchPatch.VersionPair(AUDIO_ID, VIDEO_ID, null, occurrence);
        org.junit.Assert.assertNull(unknown.offset(false));
    }

    @Test
    public void versionCommitRequiresTheSameSlotAndUnchangedNeighbours() {
        Object previous = new Object(), original = new Object(), target = new Object(), next = new Object();
        Object[] before = {previous, original, next};
        assertTrue(EnableAudioVideoSwitchPatch.sameWithReplacement(before, new Object[]{previous, target, next}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.sameWithReplacement(before, new Object[]{next, target, previous}, 1, target));
        assertFalse(EnableAudioVideoSwitchPatch.sameWithReplacement(before, new Object[]{previous, original, next}, 1, target));
    }

    @Test
    public void queueMutationRechecksRequestOnExecutor() {
        AtomicBoolean current = new AtomicBoolean(true);
        TestQueue queue = new TestQueue(task -> {
            current.set(false);
            task.run();
        });
        assertFalse(EnableAudioVideoSwitchPatch.switchInQueue(
                new ContextWrapper(null), queue, AUDIO_ID, VIDEO_ID, queue.item, current::get, null));
        assertEquals(0, queue.enqueued);
    }

    @Test
    public void repeatedVideoIdCannotReplaceAnotherQueueOccurrence() {
        TestQueue queue = new TestQueue(Runnable::run);
        Object previousOccurrence = new Object();
        assertFalse(EnableAudioVideoSwitchPatch.switchInQueue(
                new ContextWrapper(null), queue, AUDIO_ID, VIDEO_ID, previousOccurrence, () -> true, null));
        assertEquals(0, queue.enqueued);
    }

    @Test
    public void queueFinishRequiresPlaybackAndRemovalOfTheExactSource() throws Exception {
        for (boolean removes : new boolean[] {false, true}) {
            Object target = new Object();
            AtomicBoolean removed = new AtomicBoolean();
            TestQueue queue = new TestQueue(Runnable::run) {
                @Override public int patch_atvCurrentIndex() { return removed.get() ? 0 : 1; }
                @Override public Object[] patch_atvItems() {
                    return removed.get() ? new Object[] {target} : new Object[] {item, target};
                }
                @Override public String patch_atvVideoId(Object entry) { return entry == item ? AUDIO_ID : VIDEO_ID; }
                @Override public void patch_atvRemove(Object entry) {
                    assertSame(item, entry);
                    removed.set(removes);
                }
            };
            EnableAudioVideoSwitchPatch.capture(queue);
            VideoInformation.setVideoId(AUDIO_ID);
            assertFalse(EnableAudioVideoSwitchPatch.finishSwitch(queue, queue.executor, 0, queue.item, VIDEO_ID, true));
            VideoInformation.setVideoId(VIDEO_ID);
            assertEquals(removes, EnableAudioVideoSwitchPatch.finishSwitch(queue, queue.executor, 0, queue.item, VIDEO_ID, true));
        }
    }

    @Test
    public void diagnosesEverySourceGuardWithCrossfadeOnAndOff() {
        for (boolean crossfade : new boolean[]{false, true}) {
            BooleanSetting.privateSetValue(Settings.CROSSFADE_ENABLED, crossfade);
            try {
                TestQueue queue = new TestQueue(Runnable::run);
                TestQueue empty = new TestQueue(Runnable::run) {
                    @Override public int patch_atvCurrentIndex() { return -1; }
                    @Override public Object[] patch_atvItems() { return new Object[0]; }
                };
                var missing = EnableAudioVideoSwitchPatch.resolveSource(empty, AUDIO_ID, null,
                        () -> true, () -> true, () -> { throw new AssertionError(); }, 0, 0);
                assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_ITEM_NULL, missing.failure());
                assertEquals(-1, missing.index());
                assertEquals(0, missing.size());

                var changed = EnableAudioVideoSwitchPatch.resolveSource(queue, AUDIO_ID, new Object(),
                        () -> true, () -> true, () -> { throw new AssertionError(); }, 0, 0);
                assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_OCCURRENCE_MISMATCH, changed.failure());
                assertTrue(changed.videoIdMatches());

                AtomicInteger reads = new AtomicInteger();
                TestQueue changedIndex = new TestQueue(Runnable::run) {
                    @Override public int patch_atvCurrentIndex() { return reads.getAndIncrement(); }
                };
                var torn = EnableAudioVideoSwitchPatch.resolveSource(changedIndex, AUDIO_ID, changedIndex.item,
                        () -> true, () -> true, () -> { throw new AssertionError(); }, 0, 0);
                assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_OCCURRENCE_MISMATCH, torn.failure());
                assertTrue(torn.videoIdMatches());
                assertFalse(torn.stable());

                var wrongId = EnableAudioVideoSwitchPatch.resolveSource(queue, VIDEO_ID, null,
                        () -> true, () -> true, () -> { throw new AssertionError(); }, 0, 0);
                assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_VIDEO_ID_MISMATCH, wrongId.failure());
                assertEquals(1, wrongId.size());

                var saved = EnableAudioVideoSwitchPatch.resolveSource(queue, AUDIO_ID, queue.item,
                        () -> true, () -> true, () -> true, 0, 0);
                assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_OFFLINE_BLOCKED, saved.failure());
                assertEquals(Boolean.TRUE, saved.savedCopy());
            } finally {
                BooleanSetting.privateSetValue(Settings.CROSSFADE_ENABLED, false);
            }
        }
    }

    @Test
    public void onlyBlocksSavedCopyWhenNativeSourceIsUnknownOrOffline() {
        VideoInformation.setVideoId(AUDIO_ID);
        for (boolean crossfade : new boolean[]{false, true}) {
            BooleanSetting.privateSetValue(Settings.CROSSFADE_ENABLED, crossfade);
            try {
                TestQueue original = new TestQueue(Runnable::run);
                EnableAudioVideoSwitchPatch.capture(original);
                EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 1);
                var stream = EnableAudioVideoSwitchPatch.resolveSource(original, AUDIO_ID, original.item,
                        () -> true, () -> true, () -> { throw new AssertionError("never query downloads for online"); }, 0, 0);
                assertEquals(null, stream.failure());
                assertEquals(EnableAudioVideoSwitchPatch.PlaybackSource.ONLINE, stream.playbackSource());

                TestQueue sameIdNewOccurrence = new TestQueue(Runnable::run);
                EnableAudioVideoSwitchPatch.capture(sameIdNewOccurrence);
                var unknown = EnableAudioVideoSwitchPatch.resolveSource(sameIdNewOccurrence, AUDIO_ID, sameIdNewOccurrence.item,
                        () -> true, () -> true, () -> true, 0, 0);
                assertEquals(EnableAudioVideoSwitchPatch.PlaybackSource.UNKNOWN, unknown.playbackSource());
                assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_OFFLINE_BLOCKED, unknown.failure());

                EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 2);
                var offline = EnableAudioVideoSwitchPatch.resolveSource(sameIdNewOccurrence, AUDIO_ID, sameIdNewOccurrence.item,
                        () -> true, () -> true, () -> false, 0, 0);
                assertEquals(EnableAudioVideoSwitchPatch.PlaybackSource.OFFLINE, offline.playbackSource());
                assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_OFFLINE_BLOCKED, offline.failure());
            } finally {
                BooleanSetting.privateSetValue(Settings.CROSSFADE_ENABLED, false);
            }
        }
    }

    @Test
    public void activeSourceSurvivesAQueueEditOnlyForTheSameUnambiguousObject() {
        VideoInformation.setVideoId(AUDIO_ID);
        AtomicInteger index = new AtomicInteger(1);
        AtomicBoolean alias = new AtomicBoolean(false);
        Object previous = new Object();
        TestQueue queue = new TestQueue(Runnable::run) {
            @Override public int patch_atvCurrentIndex() { return index.get(); }
            @Override public Object[] patch_atvItems() {
                if (index.get() == 1) return new Object[]{previous, item};
                return alias.get() ? new Object[]{item, item} : new Object[]{item};
            }
        };
        EnableAudioVideoSwitchPatch.capture(queue);
        EnableAudioVideoSwitchPatch.setCurrentTrack(AUDIO_ID, EnableAudioVideoSwitchPatch.AUDIO_TYPE, 1);
        index.set(0);
        EnableAudioVideoSwitchPatch.notifyQueueChanged();
        var at = EnableAudioVideoSwitchPatch.QueueOccurrence.capture(queue);
        assertEquals(EnableAudioVideoSwitchPatch.PlaybackSource.ONLINE,
                EnableAudioVideoSwitchPatch.playbackSource(at, AUDIO_ID));
        alias.set(true);
        assertEquals(EnableAudioVideoSwitchPatch.PlaybackSource.UNKNOWN,
                EnableAudioVideoSwitchPatch.playbackSource(at, AUDIO_ID));
    }

    @Test
    public void waitsForSelectedCounterpartToBecomeReadyAndCancelsOutsideItsContext() {
        var wait = AudioVideoSwitchPlayback.LoadDecision.WAIT;
        var ready = AudioVideoSwitchPlayback.LoadDecision.READY;
        var cancel = AudioVideoSwitchPlayback.LoadDecision.CANCEL;
        assertEquals(wait, AudioVideoSwitchPlayback.loadDecision(true, false, false, false));
        assertEquals(wait, AudioVideoSwitchPlayback.loadDecision(true, false, true, false)); // buffering
        assertEquals(wait, AudioVideoSwitchPlayback.loadDecision(true, false, false, true)); // stale publication
        assertEquals(ready, AudioVideoSwitchPlayback.loadDecision(true, false, true, true));
        assertEquals(cancel, AudioVideoSwitchPlayback.loadDecision(false, false, true, true));
        assertEquals(cancel, AudioVideoSwitchPlayback.loadDecision(true, true, true, false));
        assertEquals(cancel, AudioVideoSwitchPlayback.loadDecision(true, true, true, true));
    }

    @Test
    public void manualScrubSupersedesRestoreAndAutomaticSeekDoesNot() {
        assertTrue(AudioVideoSwitchPlayback.isUserSeek("SEEK_SOURCE_SLIDE_ON_SCRUBBER_BAR"));
        assertTrue(AudioVideoSwitchPlayback.isUserSeek("SEEK_SOURCE_DOUBLE_TAP_TO_SKIP_CHAPTER"));
        assertFalse(AudioVideoSwitchPlayback.isUserSeek("SEEK_SOURCE_UNKNOWN"));
        assertFalse(AudioVideoSwitchPlayback.isUserSeek("SEEK_SOURCE_SABR_INGESTION_WALL_TIME_SEEK"));
    }

    @Test
    public void rechecksNativeCurrentIndexOnPublicationWithoutPickingAnotherOccurrence() throws Exception {
        for (boolean duplicate : new boolean[]{false, true}) {
            for (boolean cancelled : new boolean[]{false, true}) {
                Object matching = new Object(), second = new Object(), previous = new Object();
                AtomicInteger index = new AtomicInteger(0);
                AtomicBoolean current = new AtomicBoolean(true);
                CountDownLatch sampled = new CountDownLatch(1);
                TestQueue queue = new TestQueue(Runnable::run) {
                    @Override public int patch_atvCurrentIndex() { return index.get(); }
                    @Override public Object[] patch_atvItems() {
                        return duplicate ? new Object[]{previous, matching, second} : new Object[]{previous, matching};
                    }
                    @Override public String patch_atvVideoId(Object item) {
                        if (item == previous) {
                            sampled.countDown();
                            return VIDEO_ID;
                        }
                        return AUDIO_ID;
                    }
                };
                var task = new java.util.concurrent.FutureTask<>(() -> EnableAudioVideoSwitchPatch.resolveSource(
                        queue, AUDIO_ID, null, current::get, () -> true, () -> false, 0, 1_000));
                Thread worker = new Thread(task);
                worker.setDaemon(true);
                worker.start();
                try {
                    assertTrue(sampled.await(2, TimeUnit.SECONDS));
                    if (cancelled) current.set(false);
                    index.set(1);
                    EnableAudioVideoSwitchPatch.signalPlaybackChange();
                    var result = task.get(2, TimeUnit.SECONDS);
                    if (cancelled) {
                        assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_VIDEO_ID_MISMATCH, result.failure());
                    } else if (duplicate) {
                        assertEquals(EnableAudioVideoSwitchPatch.SourceFailure.SOURCE_OCCURRENCE_MISMATCH, result.failure());
                        assertTrue(result.duplicate());
                    } else {
                        org.junit.Assert.assertNull(result.failure());
                        assertSame(matching, result.item());
                        assertEquals(1, result.index());
                    }
                    assertEquals(0, queue.enqueued);
                } finally {
                    worker.interrupt();
                }
            }
        }
    }

    @Test
    public void processDeathRestoresEitherPairOnlyFromTheNativeRestoredQueue() {
        String originalVideo = "X1234567890";
        for (boolean videoPair : new boolean[]{false, true}) {
            String original = videoPair ? originalVideo : AUDIO_ID;
            var before = new RestorableTestQueue(AUDIO_ID, VIDEO_ID, originalVideo);
            var oldOccurrence = EnableAudioVideoSwitchPatch.QueueOccurrence.capture(before);
            var pair = new EnableAudioVideoSwitchPatch.VersionPair(original, VIDEO_ID, 2_500L, oldOccurrence, videoPair);
            var saved = EnableAudioVideoSwitchPatch.snapshotPair(pair);
            assertTrue(saved != null);

            // A fresh queue and occurrence model a new process. Only the persisted row and
            // the new native restoration callback remain available.
            var after = new RestorableTestQueue(AUDIO_ID, VIDEO_ID, originalVideo);
            var restored = EnableAudioVideoSwitchPatch.QueueOccurrence.capture(after);
            var marker = new EnableAudioVideoSwitchPatch.RestoredQueue(new WeakReference<>(after),
                    new WeakReference<>(restored.item()), restored.index());
            var result = EnableAudioVideoSwitchPatch.bindRestoredPair(saved, marker, restored, VIDEO_ID,
                    EnableAudioVideoSwitchPatch.VIDEO_TYPE);
            assertTrue(result != null);
            assertSame(restored, result.at());
            assertEquals(original, result.target(false));
            assertEquals(Long.valueOf(-2_500), result.offset(false));
            assertEquals(0, after.enqueued);

            var independent = new RestorableTestQueue(AUDIO_ID, VIDEO_ID, originalVideo);
            assertEquals(null, EnableAudioVideoSwitchPatch.bindRestoredPair(saved, marker,
                    EnableAudioVideoSwitchPatch.QueueOccurrence.capture(independent), VIDEO_ID,
                    EnableAudioVideoSwitchPatch.VIDEO_TYPE));

            var differentOrder = new RestorableTestQueue(originalVideo, VIDEO_ID, AUDIO_ID);
            var different = EnableAudioVideoSwitchPatch.QueueOccurrence.capture(differentOrder);
            var differentMarker = new EnableAudioVideoSwitchPatch.RestoredQueue(new WeakReference<>(differentOrder),
                    new WeakReference<>(different.item()), different.index());
            assertEquals(null, EnableAudioVideoSwitchPatch.bindRestoredPair(saved, differentMarker, different, VIDEO_ID,
                    EnableAudioVideoSwitchPatch.VIDEO_TYPE));
        }
    }

    private static final class RestorableTestQueue extends TestQueue {
        private record Item(String id) {}
        private final Item[] items;

        RestorableTestQueue(String first, String selected, String last) {
            super(Runnable::run);
            items = new Item[]{new Item(first), new Item(selected), new Item(last)};
        }

        @Override public int patch_atvCurrentIndex() { return 1; }
        @Override public Object[] patch_atvItems() { return items.clone(); }
        @Override public String patch_atvVideoId(Object item) { return ((Item) item).id(); }
    }

    private static final class TestPill extends View {
        float alpha;

        TestPill() {
            super(new ContextWrapper(null));
        }

        @Override public void setAlpha(float alpha) { this.alpha = alpha; }
    }

    private static class TestQueue implements EnableAudioVideoSwitchPatch.QueueAccess {
        final Object item = new Object();
        final Executor executor;
        int enqueued;

        TestQueue(Executor executor) {
            this.executor = executor;
        }

        @Override public void patch_atvEnqueue(byte[] command) { enqueued++; }
        @Override public Executor patch_atvExecutor() { return executor; }
        @Override public int patch_atvCurrentIndex() { return 0; }
        @Override public Object[] patch_atvItems() { return new Object[] {item}; }
        @Override public String patch_atvVideoId(Object item) { return AUDIO_ID; }
        @Override public void patch_atvRemove(Object item) { throw new AssertionError(); }
        @Override public void patch_atvMove(int from, int to) { throw new AssertionError(); }
        @Override public Object patch_atvPrimaryLane() { return this; }
        @Override public void patch_atvAddListener(Object lane, Object listener) { throw new AssertionError(); }
        @Override public boolean patch_atvLocal() { return true; }
    }
}
