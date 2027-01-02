/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1842
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.sponsorblock;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.view.View;

import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.crossfade.SkippedParts;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.FloatSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.CategorySettingsProvider;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.ChannelWhitelistAdapter;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.Configuration;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.PlayerStateAdapter;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.SettingsAdapter;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.UiBridge;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.VideoInformationAdapter;
import app.morphe.extension.shared.sponsorblock.SponsorBlockOfflineStorage;
import app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour;
import app.morphe.extension.shared.sponsorblock.objects.SegmentCategory;

/**
 * Music-side stub class for the SponsorBlock injection points and {@link Configuration}.
 * Surfaces only the seekbar overlay and auto-skip behavior - UI, voting, whitelist, and
 * highlight features are disabled. Injection methods forward to {@link SegmentPlaybackController}.
 */
public final class MusicSponsorBlockConfig implements Configuration {

    private static final MusicSponsorBlockConfig INSTANCE = new MusicSponsorBlockConfig();

    private static volatile boolean installed;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /** Idempotent. Configures {@link SponsorBlockApi} on first call. */
    public static void install() {
        if (installed) return;
        synchronized (MusicSponsorBlockConfig.class) {
            if (installed) return;
            SponsorBlockApi.configure(INSTANCE);
            installed = true;
        }
    }

    /** Injection point. Installs the configuration before delegating to the shared controller. */
    @SuppressWarnings("unused")
    public static void initialize() {
        install();
        SegmentPlaybackController.initialize();
    }

    /** Injection point. */
    @SuppressWarnings("unused")
    public static void setVideoTime(long millis) {
        SegmentPlaybackController.setVideoTime(millis);
    }

    /** Injection point. */
    @SuppressWarnings("unused")
    public static void setCurrentVideoId(@Nullable String videoId) {
        SegmentPlaybackController.setCurrentVideoId(videoId);
    }

    /** Injection point. */
    @SuppressWarnings("unused")
    public static void setSeekbarRectangle(@Nullable Rect rect) {
        SegmentPlaybackController.setSeekbarRectangle(rect);
    }

    /** Injection point. Draws in the stored rect (no posY argument). */
    @SuppressWarnings("unused")
    public static void drawSegmentTimeBars(Canvas canvas) {
        // through a transition the bar still shows the song before
        if (!SkippedParts.drawHeld(canvas)) SegmentPlaybackController.drawSegmentTimeBars(canvas);
    }

    /**
     * Injection point.
     * <p>
     * Called when a song or video is saved with the offline video endpoint.
     */
    @SuppressWarnings("unused")
    public static void offlineVideoAdded(String videoId) {
        try {
            if (videoId.isEmpty()) return;

            SponsorBlockOfflineStorage.fetchAndSaveSegments(videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "offlineVideoAdded failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when the app removes a saved song or video, after any prompt is confirmed.
     */
    @SuppressWarnings("unused")
    public static void offlineVideoRemoved(String videoId) {
        try {
            SponsorBlockOfflineStorage.deleteSegments(videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "offlineVideoRemoved failure", ex);
        }
    }

    private MusicSponsorBlockConfig() {}

    @Override public boolean includesHighlight()           { return false; }
    @Override public boolean supportsSegmentCreation()     { return false; }
    @Override public boolean compactSkipButtonEnabled()    { return false; }
    @Override public boolean viewTrackingEnabled()         { return false; }

    /**
     * The undo toast is a view of the activity, so it can only be tapped while the app is visible.
     * Otherwise, such as with background playback, a regular toast is shown.
     */
    @Override
    public boolean undoToastEnabled() {
        Activity activity = Utils.getActivity();
        return activity != null
                && !activity.isInPictureInPictureMode()
                && activity.getWindow().getDecorView().getWindowVisibility() == View.VISIBLE;
    }

    /**
     * Music exposes no skip-button overlay, so manual / seekbar-only behaviors would be no-ops.
     */
    private static final CategoryBehaviour[] MUSIC_BEHAVIORS = {
            CategoryBehaviour.SKIP_AUTOMATICALLY,
            CategoryBehaviour.SKIP_AUTOMATICALLY_ONCE,
            CategoryBehaviour.IGNORE
    };

    @Override
    public CategoryBehaviour[] availableBehaviors(SegmentCategory category) {
        return MUSIC_BEHAVIORS;
    }

    @Override public VideoInformationAdapter video()        { return MUSIC_VIDEO; }
    @Override public SettingsAdapter settings()             { return MUSIC_SETTINGS; }
    @Override public CategorySettingsProvider categorySettings() { return MUSIC_CATEGORY_SETTINGS; }
    @Override public PlayerStateAdapter playerState()       { return PlayerStateAdapter.DEFAULT; }
    @Override public UiBridge ui()                          { return UiBridge.NO_OP; }
    @Override public @Nullable ChannelWhitelistAdapter channelWhitelist() { return null; }

    private static final VideoInformationAdapter MUSIC_VIDEO = new VideoInformationAdapter() {
        @Override public long  getVideoTime()     { return VideoInformation.getVideoTime(); }
        @Override public long  getVideoLength()   { return VideoInformation.getVideoLength(); }
        @Override public float getPlaybackSpeed() { return 1.0f; } // Music has no playback-speed hook.
        @Override public boolean seekTo(long pos) { return VideoInformation.seekAutomatically(pos); }
    };

    private static final SettingsAdapter MUSIC_SETTINGS = new SettingsAdapter() {
        @Override public BooleanSetting sbEnabled()                    { return Settings.SB_ENABLED; }
        @Override public BooleanSetting toastOnSkip()                  { return Settings.SB_TOAST_ON_SKIP; }
        @Override public BooleanSetting toastOnConnectionError()       { return Settings.SB_TOAST_ON_CONNECTION_ERROR; }
        @Override public StringSetting  apiUrl()                       { return Settings.SB_API_URL; }
        @Override public @Nullable BooleanSetting videoLengthWithoutSegments()  { return null; }
        @Override public BooleanSetting offlineSegments()              { return Settings.SB_OFFLINE_SEGMENTS; }
        @Override public @Nullable BooleanSetting toastOnWhitelistedChannel()   { return null; }
        @Override public @Nullable BooleanSetting autoHideSkipButton()          { return null; }
        @Override public @Nullable BooleanSetting userIsVip()                   { return null; }
        @Override public StringSetting privateUserId()               { return Settings.SB_PRIVATE_USER_ID; }
        @Override public @Nullable StringSetting  upvotedSegments()             { return null; }
        @Override public @Nullable StringSetting  downvotedSegments()           { return null; }
        @Override public @Nullable FloatSetting   segmentMinDurationSeconds()   { return null; }
        @Override public @Nullable LongSetting    lastVipCheck()                { return null; }
        @Override public @Nullable BooleanSetting trackSkipCount()              { return null; }
        @Override public @Nullable LongSetting    localTimeSavedMilliseconds()  { return null; }
        @Override public @Nullable IntegerSetting localTimeSavedNumberSegments(){ return null; }
        @Override public long autoHideSkipButtonDurationMs() { return 4000; }
        @Override public long toastOnSkipDurationMs()        { return Settings.SB_TOAST_ON_SKIP_DURATION.get().adjustedDuration; }
        @Override public boolean fetchChapters()             { return false; }
    };

    private static final CategorySettingsProvider MUSIC_CATEGORY_SETTINGS = new CategorySettingsProvider() {
        @Override
        public StringSetting behaviorFor(SegmentCategory category) {
            return switch (category) {
                case SPONSOR        -> Settings.SB_CATEGORY_SPONSOR;
                case SELF_PROMO     -> Settings.SB_CATEGORY_SELF_PROMO;
                case INTERACTION    -> Settings.SB_CATEGORY_INTERACTION;
                case INTRO          -> Settings.SB_CATEGORY_INTRO;
                case OUTRO          -> Settings.SB_CATEGORY_OUTRO;
                case PREVIEW        -> Settings.SB_CATEGORY_PREVIEW;
                case HOOK           -> Settings.SB_CATEGORY_HOOK;
                case FILLER         -> Settings.SB_CATEGORY_FILLER;
                case MUSIC_OFFTOPIC -> Settings.SB_CATEGORY_MUSIC_OFFTOPIC;
                // Active category set excludes these - safety net for direct access.
                case HIGHLIGHT, UNSUBMITTED -> throw new UnsupportedOperationException(
                        "Unsupported category: " + category);
            };
        }

        @Override
        public StringSetting colorFor(SegmentCategory category) {
            return switch (category) {
                case SPONSOR        -> Settings.SB_CATEGORY_SPONSOR_COLOR;
                case SELF_PROMO     -> Settings.SB_CATEGORY_SELF_PROMO_COLOR;
                case INTERACTION    -> Settings.SB_CATEGORY_INTERACTION_COLOR;
                case INTRO          -> Settings.SB_CATEGORY_INTRO_COLOR;
                case OUTRO          -> Settings.SB_CATEGORY_OUTRO_COLOR;
                case PREVIEW        -> Settings.SB_CATEGORY_PREVIEW_COLOR;
                case HOOK           -> Settings.SB_CATEGORY_HOOK_COLOR;
                case FILLER         -> Settings.SB_CATEGORY_FILLER_COLOR;
                case MUSIC_OFFTOPIC -> Settings.SB_CATEGORY_MUSIC_OFFTOPIC_COLOR;
                case HIGHLIGHT, UNSUBMITTED -> throw new UnsupportedOperationException(
                        "Unsupported category: " + category);
            };
        }
    };
}
