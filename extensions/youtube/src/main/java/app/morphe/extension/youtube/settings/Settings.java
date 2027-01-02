package app.morphe.extension.youtube.settings;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static app.morphe.extension.shared.settings.Setting.ImportExport;
import static app.morphe.extension.shared.settings.Setting.migrateOldSettingToNew;
import static app.morphe.extension.shared.settings.Setting.parent;
import static app.morphe.extension.shared.settings.Setting.parentNot;
import static app.morphe.extension.shared.settings.Setting.parentsAll;
import static app.morphe.extension.shared.settings.Setting.parentsAny;
import static app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour.IGNORE;
import static app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour.MANUAL_SKIP;
import static app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour.SKIP_AUTOMATICALLY;
import static app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour.SKIP_AUTOMATICALLY_ONCE;
import static app.morphe.extension.shared.ui.glass.GlassStyle.parentGlass;
import static app.morphe.extension.shared.ui.glass.GlassStyle.parentGlassNot;

import android.app.Activity;
import android.os.Build;
import android.util.Pair;

import androidx.annotation.Nullable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.patches.CustomFontPatch.FontType;
import app.morphe.extension.shared.patches.DownloadMode;
import app.morphe.extension.shared.patches.SettingsButtonMode;
import app.morphe.extension.shared.patches.SplashAnimationPatch.SplashScreenAnimationStyle;
import app.morphe.extension.shared.patches.glassmenus.GlassMenusPatch.GlassMenusAvailability;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.DebugLevel;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.FloatSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.SharedSettings;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ExternalDownloaderPreference.ExternalDownloaderAvailability;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController.SponsorBlockDuration;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.translation.ChatTranslator;
import app.morphe.extension.shared.translation.ChatTranslator.TranslationProvider;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.GlassStyle.GlassStyleAvailability;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlass;
import app.morphe.extension.youtube.ambientlight.AmbientLightController.AmbientPlacement;
import app.morphe.extension.youtube.ambientlight.AmbientLightController.BatterySaving;
import app.morphe.extension.youtube.ambientlight.AmbientSettingsMigration;
import app.morphe.extension.youtube.cast.CastCodecs;
import app.morphe.extension.youtube.cast.CastMinimumQuality;
import app.morphe.extension.youtube.cast.CastQuality;
import app.morphe.extension.youtube.holdgesture.HoldGestureController.Sensitivity;
import app.morphe.extension.youtube.holdgesture.HoldGestureController.SpeedStep;
import app.morphe.extension.youtube.holdgesture.LauncherAction;
import app.morphe.extension.youtube.niconicocomments.NiconicoCommentsController.CommentFilter;
import app.morphe.extension.youtube.niconicocomments.NiconicoCommentsController.TimedCommentsMode;
import app.morphe.extension.youtube.patches.AddToQueuePatch.NativeQueueAvailability;
import app.morphe.extension.youtube.patches.AddToQueuePatch.NotLocalQueueAvailability;
import app.morphe.extension.youtube.patches.AddToQueuePatch.QueueType;
import app.morphe.extension.youtube.patches.AmbientModePatch.DisableAmbientMode;
import app.morphe.extension.youtube.patches.AutoplayRule;
import app.morphe.extension.youtube.patches.BackgroundPlaybackPatch.AutoPauseOnLockMode;
import app.morphe.extension.youtube.patches.ButtonShape;
import app.morphe.extension.youtube.patches.ChangeFormFactorPatch.FormFactor;
import app.morphe.extension.youtube.patches.ChangeHeaderPatch.HeaderLogo;
import app.morphe.extension.youtube.patches.ChangePipActionsPatch.PipAction;
import app.morphe.extension.youtube.patches.ChangeStartPagePatch.StartPage;
import app.morphe.extension.youtube.patches.ClassicSubscriptionsLayoutPatch;
import app.morphe.extension.youtube.patches.CommunityShelfPostsPatch.PostTextMode;
import app.morphe.extension.youtube.patches.ControlShape;
import app.morphe.extension.youtube.patches.CustomSeekbarThumbPatch.ThumbScaleType;
import app.morphe.extension.youtube.patches.DisableContinueWatchingPromptPatch.ContinueWatchingPromptMode;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch.HdrVideo;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch;
import app.morphe.extension.youtube.patches.DisableVideoCodecsPatch.VideoCodec;
import app.morphe.extension.youtube.patches.ExitFullscreenPatch.FullscreenMode;
import app.morphe.extension.youtube.patches.FeedCardLayoutPatch.FeedCardLayout;
import app.morphe.extension.youtube.patches.FeedEngagementCountsPatch.FeedCountsPosition;
import app.morphe.extension.youtube.patches.FeedEngagementCountsPatch.FeedLikes;
import app.morphe.extension.youtube.patches.FeedThumbnailScrubPatch.ScrubMode;
import app.morphe.extension.youtube.patches.FeedVideoActionsPatch.QueueButtonMode;
import app.morphe.extension.youtube.patches.ForceAnimationsPatch.AnimateSearchCursorAvailability;
import app.morphe.extension.youtube.patches.ForceAnimationsPatch.AnimationsMode;
import app.morphe.extension.youtube.patches.ForceFullscreenLandscapePatch.LargeScreenAvailability;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch.AutomaticAlignmentAvailability;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch.VideoAlignmentAvailability;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch.VideoScaleMode;
import app.morphe.extension.youtube.patches.FullscreenVideoScalePatch.VideoVerticalAlignment;
import app.morphe.extension.youtube.patches.HideStatusBarPatch.HideStatusBarMode;
import app.morphe.extension.youtube.patches.InAppDownloadsPatch.MarkDownloadsWatchedAvailability;
import app.morphe.extension.youtube.patches.LegacyPlayerControlsPatch.RestoreOldPlayerButtonsAvailability;
import app.morphe.extension.youtube.patches.LiveChatTranslatePatch.TranslationStyle;
import app.morphe.extension.youtube.patches.ClassicMiniplayerButtonPosition;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniPlayerDisableResumingAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerAnyModernAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerClassicAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerDragAndDropEnabledAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerFooterAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerGlassAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerHideOverlayButtonsAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerHorizontalDragOptionsAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerHorizontalDragPlaybackAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerMinimalBar2Availability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerMinimalBarAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerMovableAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerOverlayOpacityAvailability;
import app.morphe.extension.youtube.patches.MiniplayerPatch.MiniplayerType;
import app.morphe.extension.youtube.patches.NavigationBarPatch;
import app.morphe.extension.youtube.patches.NavigationBarPatch.HideCreateButtonAvailability;
import app.morphe.extension.youtube.patches.NavigationBarPatch.HideNotificationsButtonAvailability;
import app.morphe.extension.youtube.patches.NavigationBarPatch.NavigationBarStyle;
import app.morphe.extension.youtube.patches.NavigationBarPatch.YouButtonAccountSwitcherAvailability;
import app.morphe.extension.youtube.patches.NavigationBarPatch.YouTabIcon;
import app.morphe.extension.youtube.patches.OpenShortsInRegularPlayerPatch.ShortsPlayerType;
import app.morphe.extension.youtube.patches.OpenVideosFullscreenHookPatch.OpenFullscreenMode;
import app.morphe.extension.youtube.patches.PictureinPictureButtonPatch.PipButtonPatchAvailability;
import app.morphe.extension.youtube.patches.PlaybackBufferPatch.PlaybackBufferSize;
import app.morphe.extension.youtube.patches.PlaybackInFeedsPatch;
import app.morphe.extension.youtube.patches.RestoreOldVideoActionBarPatch.VideoActionBarLayout;
import app.morphe.extension.youtube.patches.ShortsActionButtonsPatch.DownloadActionButtonAvailability;
import app.morphe.extension.youtube.patches.SubscriberCountPosition;
import app.morphe.extension.youtube.patches.VersionCheckPatch;
import app.morphe.extension.youtube.patches.WideSearchBarPatch.SearchbarType;
import app.morphe.extension.youtube.patches.YouTubeGlassNavigationBar.GlassAvailability;
import app.morphe.extension.youtube.patches.captions.CaptionLanguageChoices;
import app.morphe.extension.youtube.patches.captions.CaptionSettingsMigration;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy;
import app.morphe.extension.youtube.patches.captions.CaptionVisibility.AutoCaptionsStyle;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter.ExpandableCardStyle;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter.PostButtonsLayout;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter.PostLikeDislikeButtons;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter.SubscribedChannelsBar;
import app.morphe.extension.youtube.patches.components.PlayerFlyoutMenuComponentsFilter.HideAudioTrackFlyoutMenuAvailability;
import app.morphe.extension.youtube.patches.components.PlayerFlyoutMenuComponentsFilter.HideAudioTrackFlyoutMenuFooterAvailability;
import app.morphe.extension.youtube.patches.components.PlayerFlyoutMenuComponentsFilter.HideCaptionsFlyoutMenuHeaderFooterAvailability;
import app.morphe.extension.youtube.patches.components.PlayerFlyoutMenuComponentsFilter.HideQualityFlyoutMenuHeaderFooterAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.DeArrowAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.DeArrowIconOption;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.DeArrowThumbnailsAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.DeArrowTitleCleanupAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.DeArrowTitleIconAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.DeArrowTitlesAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.StillImagesAvailability;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.ThumbnailOption;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch.ThumbnailStillTime;
import app.morphe.extension.youtube.patches.ghostplay.GhostExternalLinks;
import app.morphe.extension.youtube.patches.ghostplay.GhostPlayPatch;
import app.morphe.extension.youtube.patches.keyboard.KeyboardShortcutsPatch.SeekLength;
import app.morphe.extension.youtube.patches.returnyoutubeusername.ReturnYouTubeUsernamePatch;
import app.morphe.extension.youtube.patches.spoof.SpoofVideoStreamsPatch.SoftwareAv1Availability;
import app.morphe.extension.youtube.patches.spoof.SpoofVideoStreamsPatch.SpoofClientAv1Availability;
import app.morphe.extension.youtube.patches.theme.SeekbarColorPatch.SeekbarColorPreset;
import app.morphe.extension.youtube.patches.theme.ThemePatch.RiveSplashScreenDurationAvailability;
import app.morphe.extension.youtube.patches.voiceovertranslation.VoiceOverTranslationPatch.MyMemoryServiceAvailability;
import app.morphe.extension.youtube.patches.voiceovertranslation.VoiceOverTranslationPatch.OpenRouterServiceAvailability;
import app.morphe.extension.youtube.sponsorblock.SponsorBlockChapters.ChaptersMode;
import app.morphe.extension.youtube.sponsorblock.SponsorBlockSettings;
import app.morphe.extension.youtube.sponsorblock.YouTubeSponsorBlockConfig;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.AnySwipeZoneAvailability;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.SideSwipeZonesAvailability;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.SwipeActionAvailability;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.SwipeOverlayStyle;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.SwipeSpeedStep;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.SwipeVolumeSteps;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.SwipeZoneAction;
import app.morphe.extension.youtube.swipecontrols.SwipeControlsConfigurationProvider.TopSwipeZoneAvailability;
import app.morphe.extension.youtube.videoplayer.FullscreenVideoScaleButton.ScaleButtonMode;
import app.morphe.extension.youtube.videoplayer.PlayAllButton.PlaylistIDPrefix;
import app.morphe.extension.youtube.videoplayer.PlaybackSpeedDialogButton.CycleSpeedsAvailability;
import app.morphe.extension.youtube.videoplayer.PlaybackSpeedDialogButton.SpeedButtonMode;
import app.morphe.extension.youtube.videoplayer.PlayerIcons;
import app.morphe.extension.youtube.videoplayer.VideoQualityDialogButton.QualityButtonMode;
import app.morphe.extension.youtube.yandex.YandexServer;
import app.morphe.extension.youtube.yandex.YandexSettingsImport;
import app.morphe.extension.youtube.yandex.YandexTranslationJob;
import app.morphe.extension.youtube.yandex.YandexVoice;

@SuppressWarnings("unused")
public class Settings extends SharedYouTubeSettings {
    // Ads
    public static final BooleanSetting HIDE_CREATOR_STORE_SHELF = new BooleanSetting("morphe_hide_creator_store_shelf", TRUE);
    public static final BooleanSetting HIDE_END_SCREEN_STORE_BANNER = new BooleanSetting("morphe_hide_end_screen_store_banner", TRUE, true);
    public static final BooleanSetting HIDE_GENERAL_ADS = new BooleanSetting("morphe_hide_general_ads", TRUE);
    public static final BooleanSetting HIDE_MERCHANDISE_BANNERS = new BooleanSetting("morphe_hide_merchandise_banners", TRUE);
    public static final BooleanSetting HIDE_PAID_PROMOTION_LABELS = new BooleanSetting("morphe_hide_paid_promotion_labels", TRUE, true);
    public static final BooleanSetting HIDE_PLAYER_POPUP_ADS = new BooleanSetting("morphe_hide_player_popup_ads", TRUE);
    public static final BooleanSetting HIDE_SELF_SPONSOR = new BooleanSetting("morphe_hide_self_sponsor_ads", TRUE);
    public static final BooleanSetting HIDE_SHOPPING_LINKS = new BooleanSetting("morphe_hide_shopping_links", TRUE);
    public static final BooleanSetting HIDE_VIDEO_ADS = new BooleanSetting("morphe_hide_video_ads", TRUE, true);
    public static final StringSetting ADS_CHANNEL_WHITELIST = new StringSetting("morphe_ads_channel_whitelist", "", false, parent(HIDE_VIDEO_ADS));
    public static final BooleanSetting HIDE_YOUTUBE_PREMIUM_PROMOTIONS = new BooleanSetting("morphe_hide_youtube_premium_promotions", TRUE);

    // DeArrow
    public static final BooleanSetting DEARROW_TITLES_HOME = new BooleanSetting("morphe_dearrow_titles_home", FALSE, true);
    public static final BooleanSetting DEARROW_TITLES_SUBSCRIPTIONS = new BooleanSetting("morphe_dearrow_titles_subscription", FALSE, true);
    public static final BooleanSetting DEARROW_TITLES_LIBRARY = new BooleanSetting("morphe_dearrow_titles_library", FALSE, true);
    public static final BooleanSetting DEARROW_TITLES_PLAYER = new BooleanSetting("morphe_dearrow_titles_player", FALSE, true);
    public static final BooleanSetting DEARROW_TITLES_SEARCH = new BooleanSetting("morphe_dearrow_titles_search", FALSE, true);
    public static final EnumSetting<DeArrowIconOption> DEARROW_ICON = new EnumSetting<>("morphe_dearrow_icon", DeArrowIconOption.TITLES_AND_THUMBNAILS, true, new DeArrowTitleIconAvailability());
    public static final BooleanSetting DEARROW_CLEAN_UP_TITLES = new BooleanSetting("morphe_dearrow_clean_up_titles", FALSE, true, new DeArrowTitleCleanupAvailability());
    public static final BooleanSetting DEARROW_CASUAL_MODE = new BooleanSetting("morphe_dearrow_casual_mode", FALSE, true, new DeArrowTitlesAvailability());
    public static final BooleanSetting DEARROW_VOTE_BUTTON = new BooleanSetting("morphe_dearrow_vote_button", FALSE, true);
    public static final IntegerSetting DEARROW_VOTE_TIME_STEP = new IntegerSetting("morphe_dearrow_vote_time_step", 100, parent(DEARROW_VOTE_BUTTON));
    public static final BooleanSetting DEARROW_SEEN_GUIDELINES = new BooleanSetting("morphe_dearrow_seen_guidelines", FALSE, false, ImportExport.EXCLUDE);
    public static final IntegerSetting DEARROW_CASUAL_MODE_MIN_VOTES =new IntegerSetting("morphe_dearrow_casual_mode_min_votes", 2, true, parentsAll(new DeArrowTitlesAvailability(), parent(DEARROW_CASUAL_MODE)));
    public static final EnumSetting<ThumbnailOption> DEARROW_THUMBNAIL_HOME = new EnumSetting<>("morphe_dearrow_thumbnail_home", ThumbnailOption.ORIGINAL);
    public static final EnumSetting<ThumbnailOption> DEARROW_THUMBNAIL_SUBSCRIPTIONS = new EnumSetting<>("morphe_dearrow_thumbnail_subscription", ThumbnailOption.ORIGINAL);
    public static final EnumSetting<ThumbnailOption> DEARROW_THUMBNAIL_LIBRARY = new EnumSetting<>("morphe_dearrow_thumbnail_library", ThumbnailOption.ORIGINAL);
    public static final EnumSetting<ThumbnailOption> DEARROW_THUMBNAIL_PLAYER = new EnumSetting<>("morphe_dearrow_thumbnail_player", ThumbnailOption.ORIGINAL);
    public static final EnumSetting<ThumbnailOption> DEARROW_THUMBNAIL_SEARCH = new EnumSetting<>("morphe_dearrow_thumbnail_search", ThumbnailOption.ORIGINAL);
    public static final StringSetting DEARROW_API_URL = new StringSetting("morphe_dearrow_api_url", "https://dearrow-thumb.ajay.app/api/v1/getThumbnail", true, new DeArrowThumbnailsAvailability());
    public static final BooleanSetting DEARROW_ANONYMIZE = new BooleanSetting("morphe_dearrow_anonymize", FALSE, false, "morphe_dearrow_anonymize_user_dialog_message", new DeArrowAvailability());
    public static final BooleanSetting DEARROW_CONNECTION_TOAST = new BooleanSetting("morphe_dearrow_connection_toast", TRUE, new DeArrowAvailability());
    public static final EnumSetting<ThumbnailStillTime> DEARROW_THUMBNAIL_STILLS_TIME = new EnumSetting<>("morphe_dearrow_thumbnail_stills_time", ThumbnailStillTime.MIDDLE, new StillImagesAvailability());

    // Feed
    public static final BooleanSetting SHOW_FULL_FEED_TITLES = new BooleanSetting("morphe_show_full_feed_titles", FALSE, true);
    public static final BooleanSetting UNCENSOR_THUMBNAILS = new BooleanSetting("morphe_uncensor_thumbnails", FALSE, true);
    public static final BooleanSetting HIDE_ACCOUNT_MENU = new BooleanSetting("morphe_hide_account_menu", FALSE);
    public static final StringSetting HIDE_ACCOUNT_MENU_FILTER_STRINGS = new StringSetting("morphe_hide_account_menu_filter_strings", "", true, parent(HIDE_ACCOUNT_MENU));
    public static final StringSetting HIDE_ACCOUNT_MENU_FILTER_STRINGS_DISCOVERED = new StringSetting("morphe_hide_account_menu_filter_strings_discovered", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting HIDE_ACCOUNT_MENU_BADGES = new BooleanSetting("morphe_hide_account_menu_badges", FALSE);
    public static final BooleanSetting HIDE_ACCOUNT_MENU_DOWNLOADS = new BooleanSetting("morphe_hide_account_menu_downloads", FALSE);
    public static final BooleanSetting HIDE_ACCOUNT_MENU_LIKED_VIDEOS = new BooleanSetting("morphe_hide_account_menu_liked_videos", FALSE);
    public static final BooleanSetting HIDE_ACCOUNT_MENU_WATCH_LATER = new BooleanSetting("morphe_hide_account_menu_watch_later", FALSE);
    public static final BooleanSetting HIDE_ACCOUNT_MENU_YOUR_VIDEOS = new BooleanSetting("morphe_hide_account_menu_your_videos", FALSE);
    public static final BooleanSetting HIDE_ACCOUNT_MENU_PRIVACY_TOS_FOOTER = new BooleanSetting("morphe_hide_account_menu_privacy_tos_footer", FALSE);
    public static final BooleanSetting HIDE_ALBUM_CARDS = new BooleanSetting("morphe_hide_album_cards", FALSE, true);
    public static final BooleanSetting HIDE_ARTIST_CARDS = new BooleanSetting("morphe_hide_artist_cards", FALSE);
    public static final BooleanSetting HIDE_CHANNEL_BUTTONS = new BooleanSetting("morphe_hide_channel_buttons", FALSE);
    public static final BooleanSetting HIDE_COMMUNITY_POSTS_CHANNEL = new BooleanSetting("morphe_hide_community_posts_channel", FALSE);
    public static final BooleanSetting HIDE_COMMUNITY_POSTS_HOME = new BooleanSetting("morphe_hide_community_posts_home", FALSE);
    public static final BooleanSetting HIDE_COMMUNITY_POSTS_SUBSCRIPTIONS = new BooleanSetting("morphe_hide_community_posts_subscriptions", FALSE);
    public static final BooleanSetting HIDE_COMPACT_BANNER = new BooleanSetting("morphe_hide_compact_banner", TRUE, true);
    public static final EnumSetting<ExpandableCardStyle> HIDE_EXPANDABLE_CARD = new EnumSetting<>("morphe_hide_expandable_card", ExpandableCardStyle.HIDE_ALL);
    public static final BooleanSetting HIDE_FEED_FLYOUT_MENU = new BooleanSetting("morphe_hide_feed_flyout_menu", FALSE);
    public static final StringSetting  HIDE_FEED_FLYOUT_MENU_FILTER_STRINGS = new StringSetting("morphe_hide_feed_flyout_menu_filter_strings", "", true, parent(HIDE_FEED_FLYOUT_MENU));
    public static final StringSetting HIDE_FEED_FLYOUT_MENU_FILTER_STRINGS_DISCOVERED = new StringSetting("morphe_hide_feed_flyout_menu_filter_strings_discovered", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting HIDE_FLOATING_MICROPHONE_BUTTON = new BooleanSetting("morphe_hide_floating_microphone_button", TRUE, true);
    public static final BooleanSetting HIDE_GET_PREMIUM_BUTTON = new BooleanSetting("morphe_hide_get_premium_button", FALSE);
    public static final BooleanSetting HIDE_HANDLE = new BooleanSetting("morphe_hide_handle", FALSE);
    public static final BooleanSetting HIDE_HELP_FEEDBACK_MENU = new BooleanSetting("morphe_hide_help_feedback_menu", FALSE, true);
    public static final BooleanSetting HIDE_HISTORY_SHELF = new BooleanSetting("morphe_hide_history_shelf", FALSE);
    public static final BooleanSetting HIDE_HORIZONTAL_SHELVES = new BooleanSetting("morphe_hide_horizontal_shelves", FALSE);
    public static final BooleanSetting HIDE_IMAGE_SHELF = new BooleanSetting("morphe_hide_image_shelf", TRUE);
    public static final BooleanSetting HIDE_INVITE_TO_MESSAGE_CARD = new BooleanSetting("morphe_hide_invite_to_message_card", FALSE);
    public static final BooleanSetting HIDE_LATEST_VIDEOS_BUTTON = new BooleanSetting("morphe_hide_latest_videos_button", FALSE);
    public static final BooleanSetting HIDE_LIVE_STREAMS = new BooleanSetting("morphe_hide_live_streams", FALSE);
    public static final BooleanSetting HIDE_MEMBERS_ONLY_VIDEOS = new BooleanSetting("morphe_hide_members_only_videos", FALSE);
    public static final BooleanSetting HIDE_COURSE_CARDS = new BooleanSetting("morphe_hide_course_cards", FALSE);
    public static final BooleanSetting HIDE_MIX_PLAYLISTS = new BooleanSetting("morphe_hide_mix_playlists", FALSE);
    public static final BooleanSetting HIDE_PLAYLIST_CARDS = new BooleanSetting("morphe_hide_playlist_cards", FALSE);
    public static final BooleanSetting HIDE_PODCAST_CARDS = new BooleanSetting("morphe_hide_podcast_cards", FALSE);
    public static final BooleanSetting HIDE_MOVIES_SECTION = new BooleanSetting("morphe_hide_movies_section", TRUE);
    public static final BooleanSetting HIDE_NOTIFICATIONS_MENU_HEADER = new BooleanSetting("morphe_hide_notifications_menu_header", FALSE);
    public static final BooleanSetting HIDE_NOTIFY_ME_BUTTON = new BooleanSetting("morphe_hide_notify_me_button", TRUE);
    public static final BooleanSetting HIDE_PLAYABLES = new BooleanSetting("morphe_hide_playables", TRUE);
    public static final BooleanSetting HIDE_SEARCH_TERM_THUMBNAILS = new BooleanSetting("morphe_hide_search_term_thumbnails", FALSE, true);
    public static final BooleanSetting HIDE_SHOW_MORE_BUTTON = new BooleanSetting("morphe_hide_show_more_button", TRUE, true);
    public static final EnumSetting<SubscribedChannelsBar> SUBSCRIBED_CHANNELS_BAR = new EnumSetting<>("morphe_subscribed_channels_bar", SubscribedChannelsBar.SHOW, true);
    public static final BooleanSetting HIDE_SURVEYS = new BooleanSetting("morphe_hide_surveys", TRUE);
    public static final BooleanSetting HIDE_TICKET_SHELF = new BooleanSetting("morphe_hide_ticket_shelf", FALSE);
    public static final BooleanSetting HIDE_UNAVAILABLE_VIDEOS_HIDDEN_BANNER = new BooleanSetting("morphe_hide_unavailable_videos_hidden_banner", FALSE);
    public static final BooleanSetting HIDE_UPLOAD_TIME = new BooleanSetting("morphe_hide_upload_time", FALSE);
    public static final BooleanSetting HIDE_VIDEO_LABELS = new BooleanSetting("morphe_hide_video_labels", TRUE);
    public static final BooleanSetting HIDE_VIDEO_THUMBNAIL = new BooleanSetting("morphe_hide_video_thumbnail", FALSE);
    public static final BooleanSetting HIDE_VIEW_COUNT = new BooleanSetting("morphe_hide_view_count", FALSE);
    public static final BooleanSetting HIDE_VIEW_CHANNEL_BUTTON = new BooleanSetting("morphe_hide_view_channel_button", FALSE);
    public static final BooleanSetting HIDE_VISIT_CHANNEL_BUTTON = new BooleanSetting("morphe_hide_visit_channel_button", FALSE);
    public static final BooleanSetting HIDE_VISIT_COMMUNITY_BUTTON = new BooleanSetting("morphe_hide_visit_community_button", FALSE);
    public static final BooleanSetting HIDE_WEB_SEARCH_RESULTS = new BooleanSetting("morphe_hide_web_search_results", TRUE);
    public static final BooleanSetting HIDE_YOU_MAY_LIKE_SECTION = new BooleanSetting("morphe_hide_you_may_like_section", TRUE, true);
    public static final BooleanSetting HIDE_YOUTUBE_DOODLES = new BooleanSetting("morphe_hide_youtube_doodles", TRUE, true, "morphe_hide_youtube_doodles_user_dialog_message");
    public static final IntegerSetting PLAYBACK_IN_FEEDS = new IntegerSetting("morphe_playback_in_feeds", PlaybackInFeedsPatch.MODE_ALWAYS_ON, true);
    public static final BooleanSetting PLAYBACK_IN_FEEDS_IMPORTED = new BooleanSetting("morphe_playback_in_feeds_imported", FALSE, false, ImportExport.EXCLUDE);
    public static final BooleanSetting PLAYBACK_IN_FEEDS_SEEK_BUTTONS = new BooleanSetting("morphe_playback_in_feeds_seek_buttons", TRUE);
    public static final BooleanSetting RESTORE_ORIGINAL_TITLES = new BooleanSetting("morphe_restore_original_titles", FALSE, true);
    public static final BooleanSetting DISABLE_AUTO_FEED_REFRESH = new BooleanSetting("morphe_disable_auto_feed_refresh", FALSE);
    public static final BooleanSetting DISABLE_HOME_BUTTON_FEED_REFRESH = new BooleanSetting("morphe_disable_home_button_feed_refresh", FALSE);
    public static final BooleanSetting RESTORE_HOME_FEED = new BooleanSetting("morphe_restore_home_feed", FALSE, true);
    public static final BooleanSetting RESTORE_HOME_FEED_REDO = new BooleanSetting("morphe_restore_home_feed_redo", TRUE, parent(RESTORE_HOME_FEED));
    public static final EnumSetting<FeedCardLayout> FEED_CARD_LAYOUT = new EnumSetting<>("morphe_feed_card_layout", FeedCardLayout.CLASSIC, true);
    public static final BooleanSetting ASK_SUMMARIZE_FLYOUT_MENU = new BooleanSetting("morphe_ask_summarize_flyout_menu", FALSE);
    public static final StringSetting ASK_PANEL_TEMPLATE = new StringSetting("morphe_ask_panel_template", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting ADS_CHANNEL_WHITELIST_FLYOUT_MENU = new BooleanSetting("morphe_ads_channel_whitelist_flyout_menu", FALSE, false, "morphe_ads_channel_whitelist_flyout_user_dialog_message", parent(HIDE_VIDEO_ADS));
    public static final BooleanSetting PLAYBACK_SPEED_CHANNEL_WHITELIST_FLYOUT_MENU = new BooleanSetting("morphe_playback_speed_channel_whitelist_flyout_menu", FALSE);
    public static final EnumSetting<QueueType> QUEUE_TYPE = new EnumSetting<>("morphe_queue_type", QueueType.NATIVE);
    public static final StringSetting LOCAL_QUEUE_ITEMS = new StringSetting("morphe_local_queue_items", "", false, ImportExport.EXCLUDE);
    public static final StringSetting LOCAL_QUEUE_PLAYED_ITEMS = new StringSetting("morphe_local_queue_played_items", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting NATIVE_QUEUE_FETCH_ON_SCROLL = new BooleanSetting("morphe_native_queue_fetch_on_scroll", FALSE, new NativeQueueAvailability());
    public static final EnumSetting<QueueButtonMode> NATIVE_QUEUE_THUMBNAIL = new EnumSetting<>("morphe_native_queue_thumbnail", QueueButtonMode.OFF, true, new NativeQueueAvailability());
    public static final StringSetting QUEUE_PLAYLIST_ID = new StringSetting("morphe_queue_playlist_id", "");
    public static final BooleanSetting OPEN_CHANNEL_OF_LIVE_AVATAR = new BooleanSetting("morphe_open_channel_of_live_avatar", FALSE);
    public static final StringSetting FEED_FLYOUT_ORDER = new StringSetting("morphe_feed_flyout_order", "", true);
    public static final StringSetting FEED_FLYOUT_ORDER_DISCOVERED = new StringSetting("morphe_feed_flyout_order_discovered", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting FEED_MENU_OPEN_CHANNEL = new BooleanSetting("morphe_feed_menu_open_channel", FALSE);
    public static final BooleanSetting FEED_LONG_PRESS_MENU = new BooleanSetting("morphe_feed_long_press_menu", FALSE, true);
    public static final BooleanSetting FEED_WATCH_LATER_BUTTON = new BooleanSetting("morphe_feed_watch_later_button", FALSE, true);
    public static final EnumSetting<ScrubMode> FEED_THUMBNAIL_SCRUB = new EnumSetting<>("morphe_feed_thumbnail_scrub_mode", ScrubMode.OFF, true);
    public static final StringSetting FEED_MENU_BUTTON_DESCRIPTION = new StringSetting("morphe_feed_menu_button_description", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting PLAYLIST_WIDE_DRAG_HANDLES = new BooleanSetting("morphe_playlist_wide_drag_handles", TRUE);
    public static final BooleanSetting PLAYLIST_HIDE_REMOVAL_SNACKBAR = new BooleanSetting("morphe_playlist_hide_removal_snackbar", FALSE);
    public static final BooleanSetting PLAYLIST_LONG_PRESS_DRAG = new BooleanSetting("morphe_playlist_long_press_drag", FALSE);
    public static final BooleanSetting POST_IMAGE_DOWNLOAD = new BooleanSetting("morphe_post_image_download", TRUE, true);
    public static final BooleanSetting OPEN_POST_IMAGES_FULLSCREEN = new BooleanSetting("morphe_open_post_images_fullscreen", FALSE, true);
    public static final EnumSetting<PostTextMode> FEED_POST_TEXT = new EnumSetting<>("morphe_feed_post_text", PostTextMode.EXPAND, true);
    public static final BooleanSetting DISABLE_POST_CARD_COMMUNITY_NAVIGATION = new BooleanSetting("morphe_disable_post_card_community_navigation", FALSE, true);
    public static final BooleanSetting POST_TRANSLATE = new BooleanSetting("morphe_post_translate", TRUE, true);
    public static final BooleanSetting FEED_VIEW_COUNT = new BooleanSetting("morphe_feed_view_count", FALSE, true);
    public static final StringSetting FEED_VIEW_COUNT_PATHS = new StringSetting("morphe_feed_view_count_paths", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting FEED_SHORTS_DURATION = new BooleanSetting("morphe_feed_shorts_duration", TRUE, true);
    public static final BooleanSetting FEED_GLASS_BADGES = new BooleanSetting("morphe_feed_glass_badges", FALSE, true, new GlassMenusAvailability());

    // AiSList (Feed)
    public static final BooleanSetting HIDE_AISLIST_BLOCKLIST_HOME = new BooleanSetting("morphe_hide_aislist_blocklist_home", FALSE);
    public static final BooleanSetting HIDE_AISLIST_BLOCKLIST_SEARCH = new BooleanSetting("morphe_hide_aislist_blocklist_search", FALSE);
    public static final BooleanSetting HIDE_AISLIST_WARNLIST_HOME = new BooleanSetting("morphe_hide_aislist_warnlist_home", FALSE);
    public static final BooleanSetting HIDE_AISLIST_WARNLIST_SEARCH = new BooleanSetting("morphe_hide_aislist_warnlist_search", FALSE);
    public static final LongSetting AISLIST_LAST_FETCH_MS = new LongSetting("morphe_aislist_last_fetch_ms", 0L, false, ImportExport.EXCLUDE);
    public static final LongSetting AISLIST_HIDE_COUNT_HOME = new LongSetting("morphe_aislist_hide_count_home", 0L);
    public static final LongSetting AISLIST_HIDE_COUNT_SEARCH = new LongSetting("morphe_aislist_hide_count_search", 0L);
    public static final StringSetting AISLIST_HIDES_24H = new StringSetting("morphe_aislist_hides_24h", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting AISLIST_SUBMIT_FLYOUT_MENU = new BooleanSetting("morphe_aislist_submit_flyout_menu", FALSE);
    public static final StringSetting AISLIST_SUBMIT_USERNAME = new StringSetting("morphe_aislist_submit_username", "", parent(AISLIST_SUBMIT_FLYOUT_MENU));

    // Channel page (Feed)
    public static final BooleanSetting HIDE_CHANNEL_TAB = new BooleanSetting("morphe_hide_channel_tab", FALSE);
    public static final StringSetting HIDE_CHANNEL_TAB_FILTER_STRINGS = new StringSetting("morphe_hide_channel_tab_filter_strings", "", true, parent(HIDE_CHANNEL_TAB));
    public static final StringSetting HIDE_CHANNEL_TAB_FILTER_STRINGS_DISCOVERED = new StringSetting("morphe_hide_channel_tab_filter_strings_discovered", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting HIDE_COMMUNITY_BUTTON = new BooleanSetting("morphe_hide_community_button", TRUE);
    public static final BooleanSetting HIDE_JOIN_BUTTON = new BooleanSetting("morphe_hide_join_button", FALSE);
    public static final BooleanSetting HIDE_LINKS_PREVIEW = new BooleanSetting("morphe_hide_links_preview", TRUE);
    public static final BooleanSetting HIDE_MEMBERS_SHELF = new BooleanSetting("morphe_hide_members_shelf", TRUE);
    public static final BooleanSetting HIDE_POSTS_SHELF = new BooleanSetting("morphe_hide_posts_shelf", TRUE);
    public static final BooleanSetting HIDE_STORE_BUTTON = new BooleanSetting("morphe_hide_store_button", TRUE);
    public static final BooleanSetting HIDE_SUBSCRIBE_BUTTON_IN_CHANNEL_PAGE = new BooleanSetting("morphe_hide_subscribe_button_in_channel_page", FALSE);

    // Daily video limit (Feed)
    public static final BooleanSetting DAILY_VIDEO_LIMIT_ENABLED = new BooleanSetting("morphe_daily_video_limit_enabled", FALSE, true);
    public static final IntegerSetting DAILY_VIDEO_LIMIT_MAX = new IntegerSetting("morphe_daily_video_limit_max", 5, parent(DAILY_VIDEO_LIMIT_ENABLED));

    // Watched video filter
    public static final BooleanSetting HIDE_WATCHED_VIDEOS = new BooleanSetting("morphe_hide_watched_videos", FALSE);
    public static final BooleanSetting UNWATCHED_VIDEOS_BUTTON = new BooleanSetting("morphe_unwatched_videos_button", FALSE, true);
    public static final BooleanSetting UNWATCHED_VIDEOS_HOME = new BooleanSetting("morphe_unwatched_videos_home", TRUE,
            parentsAny(HIDE_WATCHED_VIDEOS, UNWATCHED_VIDEOS_BUTTON));
    public static final BooleanSetting UNWATCHED_VIDEOS_SUBSCRIPTIONS = new BooleanSetting("morphe_unwatched_videos_subscriptions", TRUE,
            parentsAny(HIDE_WATCHED_VIDEOS, UNWATCHED_VIDEOS_BUTTON));
    public static final BooleanSetting UNWATCHED_VIDEOS_SEARCH = new BooleanSetting("morphe_unwatched_videos_search", TRUE,
            parentsAny(HIDE_WATCHED_VIDEOS, UNWATCHED_VIDEOS_BUTTON));
    public static final BooleanSetting UNWATCHED_VIDEOS_CHANNELS = new BooleanSetting("morphe_unwatched_videos_channels", TRUE,
            parentsAny(HIDE_WATCHED_VIDEOS, UNWATCHED_VIDEOS_BUTTON));
    public static final BooleanSetting UNWATCHED_VIDEOS_RELATED = new BooleanSetting("morphe_unwatched_videos_related", TRUE,
            parentsAny(HIDE_WATCHED_VIDEOS, UNWATCHED_VIDEOS_BUTTON));
    public static final IntegerSetting WATCHED_VIDEO_PERCENTAGE = new IntegerSetting("morphe_watched_video_percentage", 90,
            parentsAny(HIDE_WATCHED_VIDEOS, UNWATCHED_VIDEOS_BUTTON));

    // Duration filter (Feed)
    public static final BooleanSetting HIDE_VIDEOS_BY_DURATION_HOME = new BooleanSetting("morphe_hide_videos_by_duration_home", FALSE);
    public static final BooleanSetting HIDE_VIDEOS_BY_DURATION_SEARCH = new BooleanSetting("morphe_hide_videos_by_duration_search", FALSE);
    public static final BooleanSetting HIDE_VIDEOS_BY_DURATION_SUBSCRIPTIONS = new BooleanSetting("morphe_hide_videos_by_duration_subscriptions", FALSE);
    public static final LongSetting HIDE_VIDEOS_BY_DURATION_MINIMUM = new LongSetting("morphe_hide_videos_by_duration_minimum", 0L,
            parentsAny(HIDE_VIDEOS_BY_DURATION_HOME, HIDE_VIDEOS_BY_DURATION_SEARCH, HIDE_VIDEOS_BY_DURATION_SUBSCRIPTIONS));
    public static final LongSetting HIDE_VIDEOS_BY_DURATION_MAXIMUM = new LongSetting("morphe_hide_videos_by_duration_maximum", 0L,
            parentsAny(HIDE_VIDEOS_BY_DURATION_HOME, HIDE_VIDEOS_BY_DURATION_SEARCH, HIDE_VIDEOS_BY_DURATION_SUBSCRIPTIONS));

    // Explore menu (Feed)
    public static final BooleanSetting HIDE_EXPLORE_BUTTON = new BooleanSetting("morphe_hide_explore_button", FALSE);
    public static final BooleanSetting HIDE_COURSES_MENU = new BooleanSetting("morphe_hide_courses_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_FASHION_MENU = new BooleanSetting("morphe_hide_fashion_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_GAMING_MENU = new BooleanSetting("morphe_hide_gaming_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_HYPE_MENU = new BooleanSetting("morphe_hide_hype_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_LEARNING_MENU = new BooleanSetting("morphe_hide_learning_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_LIVE_MENU = new BooleanSetting("morphe_hide_live_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_MEMBERSHIPS_MENU = new BooleanSetting("morphe_hide_memberships_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_MOVIES_MENU = new BooleanSetting("morphe_hide_movies_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_MUSIC_MENU = new BooleanSetting("morphe_hide_music_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_NEWS_MENU = new BooleanSetting("morphe_hide_news_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_PLAYABLES_MENU = new BooleanSetting("morphe_hide_playables_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_PODCASTS_MENU = new BooleanSetting("morphe_hide_podcasts_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_POSTS_MENU = new BooleanSetting("morphe_hide_posts_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_SHOPPING_MENU = new BooleanSetting("morphe_hide_shopping_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_SPORTS_MENU = new BooleanSetting("morphe_hide_sports_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_YOUTUBE_PREMIUM_MENU = new BooleanSetting("morphe_hide_youtube_premium_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_YOUTUBE_STUDIO_MENU = new BooleanSetting("morphe_hide_youtube_studio_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_YOUTUBE_MUSIC_MENU = new BooleanSetting("morphe_hide_youtube_music_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_YOUTUBE_KIDS_MENU = new BooleanSetting("morphe_hide_youtube_kids_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_YOUTUBE_CREATE_MENU = new BooleanSetting("morphe_hide_youtube_create_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_YOUTUBE_WORKS_MENU = new BooleanSetting("morphe_hide_youtube_works_menu", FALSE, parentNot(HIDE_EXPLORE_BUTTON));
    public static final BooleanSetting HIDE_PRIVACY_TOS_FOOTER = new BooleanSetting("morphe_hide_privacy_tos_footer", FALSE, parentNot(HIDE_EXPLORE_BUTTON));

    // Filter bar (Feed)
    public static final BooleanSetting HIDE_FILTER_BAR_IN_CHANNEL_PAGE = new BooleanSetting("morphe_hide_filter_bar_in_channel_page", FALSE, true);
    public static final BooleanSetting HIDE_FILTER_BAR_IN_COMMENTS = new BooleanSetting("morphe_hide_filter_bar_in_comments", FALSE, true);
    public static final BooleanSetting HIDE_FILTER_BAR_IN_FEED = new BooleanSetting("morphe_hide_filter_bar_in_feed", FALSE, true);
    public static final BooleanSetting HIDE_FILTER_BAR_IN_HISTORY = new BooleanSetting("morphe_hide_filter_bar_in_history", FALSE, true);
    public static final BooleanSetting HIDE_FILTER_BAR_IN_RELATED_VIDEOS = new BooleanSetting("morphe_hide_filter_bar_in_related_videos", FALSE, true);
    public static final BooleanSetting HIDE_FILTER_BAR_IN_SEARCH = new BooleanSetting("morphe_hide_filter_bar_in_search", FALSE, true);

    // Keyword filter (Feed)
    public static final BooleanSetting HIDE_KEYWORD_CONTENT_COMMENTS = new BooleanSetting("morphe_hide_keyword_content_comments", FALSE);
    public static final BooleanSetting HIDE_KEYWORD_CONTENT_HOME = new BooleanSetting("morphe_hide_keyword_content_home", FALSE);
    public static final BooleanSetting HIDE_KEYWORD_CONTENT_POSTS = new BooleanSetting("morphe_hide_keyword_content_posts", FALSE);
    public static final BooleanSetting HIDE_KEYWORD_CONTENT_SEARCH = new BooleanSetting("morphe_hide_keyword_content_search", FALSE);
    public static final BooleanSetting HIDE_KEYWORD_CONTENT_SUBSCRIPTIONS = new BooleanSetting("morphe_hide_keyword_content_subscriptions", FALSE);
    public static final StringSetting HIDE_KEYWORD_CONTENT_PHRASES = new StringSetting("morphe_hide_keyword_content_phrases", "",
            parentsAny(HIDE_KEYWORD_CONTENT_COMMENTS, HIDE_KEYWORD_CONTENT_HOME, HIDE_KEYWORD_CONTENT_POSTS,
                    HIDE_KEYWORD_CONTENT_SEARCH, HIDE_KEYWORD_CONTENT_SUBSCRIPTIONS));
    public static final LongSetting KEYWORD_HIDE_COUNT_HOME = new LongSetting("morphe_keyword_hide_count_home", 0L);
    public static final LongSetting KEYWORD_HIDE_COUNT_SUBSCRIPTIONS = new LongSetting("morphe_keyword_hide_count_subscriptions", 0L);
    public static final LongSetting KEYWORD_HIDE_COUNT_SEARCH = new LongSetting("morphe_keyword_hide_count_search", 0L);
    public static final LongSetting KEYWORD_HIDE_COUNT_COMMENTS = new LongSetting("morphe_keyword_hide_count_comments", 0L);
    public static final StringSetting KEYWORD_HIDES_24H = new StringSetting("morphe_keyword_hides_24h", "", false, ImportExport.EXCLUDE);

    // Mark as watched (Feed)
    public static final BooleanSetting MARK_AS_WATCHED_FLYOUT_BUTTON = new BooleanSetting("morphe_mark_as_watched_flyout_button", FALSE);

    // Post buttons (Feed)
    public static final EnumSetting<PostButtonsLayout> POST_BUTTONS_LAYOUT = new EnumSetting<>("morphe_post_buttons_layout", PostButtonsLayout.SERVER);
    public static final EnumSetting<PostLikeDislikeButtons> POST_LIKE_DISLIKE_BUTTONS = new EnumSetting<>("morphe_post_like_dislike_buttons", PostLikeDislikeButtons.SHOW);
    public static final BooleanSetting HIDE_POST_COMMENT_BUTTON = new BooleanSetting("morphe_hide_post_comment_button", FALSE);
    public static final BooleanSetting HIDE_POST_COMMENTS_PREVIEW = new BooleanSetting("morphe_hide_post_comments_preview", FALSE);
    public static final BooleanSetting HIDE_POST_SHARE_BUTTON = new BooleanSetting("morphe_hide_post_share_button", FALSE);

    // View count filter (Feed)
    public static final BooleanSetting HIDE_VIDEOS_BY_VIEWS_HOME = new BooleanSetting("morphe_hide_videos_by_views_home", FALSE);
    public static final BooleanSetting HIDE_VIDEOS_BY_VIEWS_SEARCH = new BooleanSetting("morphe_hide_videos_by_views_search", FALSE);
    public static final BooleanSetting HIDE_VIDEOS_BY_VIEWS_SUBSCRIPTIONS = new BooleanSetting("morphe_hide_videos_by_views_subscriptions", FALSE);
    public static final LongSetting HIDE_VIDEOS_BY_VIEWS_MINIMUM = new LongSetting("morphe_hide_videos_by_views_minimum", 1000L,
            parentsAny(HIDE_VIDEOS_BY_VIEWS_HOME, HIDE_VIDEOS_BY_VIEWS_SEARCH, HIDE_VIDEOS_BY_VIEWS_SUBSCRIPTIONS));
    public static final LongSetting HIDE_VIDEOS_BY_VIEWS_MAXIMUM = new LongSetting("morphe_hide_videos_by_views_maximum", 0L,
            parentsAny(HIDE_VIDEOS_BY_VIEWS_HOME, HIDE_VIDEOS_BY_VIEWS_SEARCH, HIDE_VIDEOS_BY_VIEWS_SUBSCRIPTIONS));

    // General (Layout)
    public static final BooleanSetting DISABLE_LAYOUT_UPDATES = new BooleanSetting("morphe_disable_layout_updates", FALSE, true,"morphe_disable_layout_updates_user_dialog_message");
    public static final BooleanSetting RESTORE_OLD_SETTINGS_MENUS = new BooleanSetting("morphe_restore_old_settings_menus", FALSE, true);
    public static final BooleanSetting RESTORE_OLD_YOUTUBE_FONT = new BooleanSetting("morphe_restore_old_youtube_font", FALSE, true);
    public static final BooleanSetting NATIVE_SNACKBAR = new BooleanSetting("morphe_native_snackbar", FALSE);
    public static final EnumSetting<FormFactor> CHANGE_FORM_FACTOR = new EnumSetting<>("morphe_change_form_factor", FormFactor.DEFAULT, true, "morphe_change_form_factor_user_dialog_message");
    public static final BooleanSetting CHANGE_FORM_FACTOR_CAR_DISPLAY = new BooleanSetting("morphe_change_form_factor_car_display", FALSE, true);
    public static final BooleanSetting CHANGE_FORM_FACTOR_CAR_DISPLAY_HIDE_NAVIGATION_BAR = new BooleanSetting("morphe_change_form_factor_car_display_hide_navigation_bar", FALSE, true);
    public static final IntegerSetting CHANGE_FORM_FACTOR_CAR_DISPLAY_HIDE_NAVIGATION_BAR_DELAY = new IntegerSetting("morphe_change_form_factor_car_display_hide_navigation_bar_delay", 5, true, parent(CHANGE_FORM_FACTOR_CAR_DISPLAY_HIDE_NAVIGATION_BAR));
    public static final BooleanSetting CHANGE_FORM_FACTOR_CAR_DISPLAY_ANY = new BooleanSetting("morphe_change_form_factor_car_display_any", FALSE, true, parentsAny(CHANGE_FORM_FACTOR_CAR_DISPLAY, CHANGE_FORM_FACTOR_CAR_DISPLAY_HIDE_NAVIGATION_BAR));
    public static final BooleanSetting GRADIENT_LOADING_SCREEN = new BooleanSetting("morphe_gradient_loading_screen", FALSE, true);
    public static final IntegerSetting RIVE_SPLASH_SCREEN_STATE = new IntegerSetting("morphe_rive_splash_screen_state", 0, false, ImportExport.EXCLUDE);
    public static final IntegerSetting RIVE_SPLASH_SCREEN_DURATION = new IntegerSetting("morphe_splash_screen_duration", 1200, true, new RiveSplashScreenDurationAvailability());
    public static final EnumSetting<HeaderLogo> HEADER_LOGO = new EnumSetting<>("morphe_header_logo", HeaderLogo.DEFAULT, true);
    public static final BooleanSetting OVERRIDE_YOUTUBE_MUSIC_BUTTONS = new BooleanSetting("morphe_override_youtube_music_buttons", FALSE, true);
    public static final StringSetting CUSTOM_MUSIC_PACKAGE_NAME = new StringSetting("morphe_custom_music_package_name", "", true, parent(OVERRIDE_YOUTUBE_MUSIC_BUTTONS));
    public static final EnumSetting<StartPage> CHANGE_START_PAGE = new EnumSetting<>("morphe_change_start_page", StartPage.DEFAULT, true);
    public static final EnumSetting<HideStatusBarMode> HIDE_STATUS_BAR_MODE = new EnumSetting<>("morphe_hide_status_bar_mode", HideStatusBarMode.NEVER, true);
    public static final BooleanSetting HIDE_STATUS_BAR_AVOID_CUTOUT = new BooleanSetting("morphe_hide_status_bar_avoid_cutout", FALSE, true, parentNot(HIDE_STATUS_BAR_MODE, HideStatusBarMode.NEVER));
    public static final BooleanSetting REFRESH_INDICATOR_GLASS = new BooleanSetting("morphe_refresh_indicator_glass", FALSE, true, new GlassMenusAvailability());
    public static final BooleanSetting TOP_BAR_GLASS = new BooleanSetting("morphe_top_bar_glass", TRUE, true, new GlassMenusAvailability());
    public static final IntegerSetting TOP_BAR_GLASS_OPACITY = new IntegerSetting("morphe_top_bar_glass_opacity", 30, true, parentsAll(parent(TOP_BAR_GLASS), new GlassMenusAvailability()));
    // Liquid glass ends with an edge.
    public static final BooleanSetting TOP_BAR_GLASS_FADE = new BooleanSetting("morphe_top_bar_glass_fade", TRUE, true, parentsAll(parent(TOP_BAR_GLASS), new GlassMenusAvailability(), () -> !LiquidGlass.isBending()));
    public static final BooleanSetting WINDOW_BELOW_STATUS_BAR = new BooleanSetting("morphe_window_below_status_bar", FALSE, false, ImportExport.EXCLUDE);
    public static final BooleanSetting WINDOW_ABOVE_NAVIGATION_BAR = new BooleanSetting("morphe_window_above_navigation_bar", FALSE, false, ImportExport.EXCLUDE);
    public static final EnumSetting<AnimationsMode> FORCE_ANIMATIONS = new EnumSetting<>("morphe_force_animations", AnimationsMode.DEFAULT);
    public static final BooleanSetting ANIMATE_SEARCH_CURSOR = new BooleanSetting("morphe_animate_search_cursor", TRUE, new AnimateSearchCursorAvailability());
    public static final BooleanSetting UNGROUP_NOTIFICATIONS = new BooleanSetting("morphe_ungroup_notifications", FALSE);
    public static final BooleanSetting LIVE_STREAM_CALENDAR = new BooleanSetting("morphe_live_stream_calendar", FALSE);
    /**
     * Id of the calendar the user picked last, which only exists on this device.
     */
    public static final LongSetting LIVE_STREAM_CALENDAR_ID = new LongSetting("morphe_live_stream_calendar_id", -1L, false, ImportExport.EXCLUDE);
    public static final BooleanSetting LIVE_STREAM_CALENDAR_ACCESS_DENIED = new BooleanSetting("morphe_live_stream_calendar_access_denied", FALSE, false, ImportExport.EXCLUDE);
    public static final BooleanSetting CHANNEL_SEARCH = new BooleanSetting("morphe_channel_search", TRUE);
    public static final BooleanSetting PLAYLIST_SEARCH = new BooleanSetting("morphe_playlist_search", TRUE);
    public static final BooleanSetting SAVE_TO_PLAYLIST_SEARCH = new BooleanSetting("morphe_save_to_playlist_search", TRUE);
    public static final BooleanSetting HIDE_MUSIC_PLAYLISTS = new BooleanSetting("morphe_hide_music_playlists", FALSE);
    public static final StringSetting MUSIC_PLAYLIST_WORDS = new StringSetting("morphe_music_playlist_words", "", parent(HIDE_MUSIC_PLAYLISTS));
    /**
     * Ids of the playlists marked as music playlists, separated by new lines.
     */
    public static final StringSetting MUSIC_PLAYLIST_IDS = new StringSetting("morphe_music_playlist_ids", "", false);
    public static final BooleanSetting PLAYLIST_CLEANUP = new BooleanSetting("morphe_playlist_cleanup", FALSE);
    public static final BooleanSetting COPY_VIDEO_TITLE = new BooleanSetting("morphe_copy_video_title", TRUE, true);
    public static final BooleanSetting COPY_COMMENTS = new BooleanSetting("morphe_copy_comments", TRUE, true);
    public static final BooleanSetting COPY_POST_TEXT = new BooleanSetting("morphe_copy_post_text", FALSE, true);
    public static final BooleanSetting COPY_SELECT_TEXT = new BooleanSetting("morphe_copy_select_text", TRUE, true);
    public static final BooleanSetting COMMENT_SEARCH = new BooleanSetting("morphe_comment_search", TRUE);
    public static final EnumSetting<SearchbarType> SEARCHBAR_TYPE = new EnumSetting<>("morphe_searchbar_type", SearchbarType.DISABLED, true);
    public static final BooleanSetting CLEAR_SEARCH_ON_OPEN = new BooleanSetting("morphe_clear_search_on_open", FALSE);

    // Custom filter (General)
    public static final BooleanSetting CUSTOM_FILTER = new BooleanSetting("morphe_custom_filter", FALSE);
    public static final StringSetting CUSTOM_FILTER_STRINGS = new StringSetting("morphe_custom_filter_strings", "", true, parent(CUSTOM_FILTER));

    // Post history
    public static final BooleanSetting DISABLE_POST_HISTORY = new BooleanSetting("morphe_disable_post_history", FALSE);

    // Ghost mode (General)
    public static final BooleanSetting GHOST_PLAY_ENABLED = new BooleanSetting("morphe_ghost_play_enabled", FALSE, true);
    public static final BooleanSetting GHOST_PLAY_MODE_ACTIVE = new BooleanSetting("morphe_ghost_play_mode_active", FALSE, parent(GHOST_PLAY_ENABLED));
    public static final BooleanSetting GHOST_PLAY_PERSIST_MODE = new BooleanSetting("morphe_ghost_play_persist_mode", FALSE, parent(GHOST_PLAY_ENABLED));
    public static final BooleanSetting GHOST_PLAY_TOOLBAR_BUTTON = new BooleanSetting("morphe_ghost_play_toolbar_button", TRUE, parent(GHOST_PLAY_ENABLED));
    public static final BooleanSetting GHOST_PLAY_FLYOUT_BUTTON = new BooleanSetting("morphe_ghost_play_flyout_button", TRUE, parent(GHOST_PLAY_ENABLED));
    public static final BooleanSetting GHOST_PLAY_ANONYMIZE_REQUESTS = new BooleanSetting("morphe_ghost_play_anonymize_requests", TRUE, parent(GHOST_PLAY_ENABLED));
    public static final BooleanSetting GHOST_PLAY_AUTO_SHORTS = new BooleanSetting("morphe_ghost_play_auto_shorts", FALSE, parent(GHOST_PLAY_ENABLED));
    public static final BooleanSetting GHOST_PLAY_AUTO_SEARCH = new BooleanSetting("morphe_ghost_play_auto_search", FALSE, parent(GHOST_PLAY_ENABLED));
    public static final EnumSetting<GhostExternalLinks.Mode> GHOST_PLAY_EXTERNAL_LINKS = new EnumSetting<>("morphe_ghost_play_external_links", GhostExternalLinks.Mode.NORMAL, parent(GHOST_PLAY_ENABLED));
    public static final BooleanSetting GHOST_PLAY_LOCAL_HISTORY = new BooleanSetting("morphe_ghost_play_local_history", TRUE, parent(GHOST_PLAY_ENABLED));
    public static final IntegerSetting GHOST_PLAY_HISTORY_LIMIT = new IntegerSetting("morphe_ghost_play_history_limit", 500, parent(GHOST_PLAY_LOCAL_HISTORY));

    // Navigation buttons (General)
    public static final BooleanSetting HIDE_NAVIGATION_BAR = new BooleanSetting("morphe_hide_navigation_bar", FALSE, true, "morphe_hide_navigation_bar_user_dialog_message");
    public static final BooleanSetting HIDE_HOME_BUTTON = new BooleanSetting("morphe_hide_home_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_SHORTS_BUTTON = new BooleanSetting("morphe_hide_shorts_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_CREATE_BUTTON = new BooleanSetting("morphe_hide_create_button", FALSE, true, new HideCreateButtonAvailability());
    public static final BooleanSetting HIDE_SUBSCRIPTIONS_BUTTON = new BooleanSetting("morphe_hide_subscriptions_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_NOTIFICATIONS_BUTTON = new BooleanSetting("morphe_hide_notifications_button", FALSE, true, new HideNotificationsButtonAvailability());
    public static final BooleanSetting HIDE_MESSAGES_BUTTON = new BooleanSetting("morphe_hide_messages_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_YOU_BUTTON = new BooleanSetting("morphe_hide_you_button", FALSE, true, "morphe_hide_you_button_user_dialog_message", parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting MOVE_YOU_BUTTON_TO_TOOLBAR = new BooleanSetting("morphe_move_you_button_to_toolbar", FALSE, true, parentNot(HIDE_YOU_BUTTON));
    public static final BooleanSetting SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON = new BooleanSetting("morphe_swap_create_with_notifications_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting SHOW_SEARCH_BUTTON = new BooleanSetting("morphe_show_search_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting SHOW_WATCH_LATER_BUTTON = new BooleanSetting("morphe_show_watch_later_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting SHOW_DOWNLOADS_BUTTON = new BooleanSetting("morphe_show_downloads_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting SHOW_HISTORY_BUTTON = new BooleanSetting("morphe_show_history_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final EnumSetting<SettingsButtonMode> SETTINGS_BUTTON = new EnumSetting<>("morphe_settings_button", SettingsButtonMode.OFF, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting YOU_BUTTON_ACCOUNT_SWITCHER = new BooleanSetting("morphe_you_button_account_switcher", FALSE, true, new YouButtonAccountSwitcherAvailability());
    public static final StringSetting NAVIGATION_BUTTONS_ORDER = new StringSetting("morphe_navigation_buttons_order", "", true, parentNot(HIDE_NAVIGATION_BAR));
    public static final StringSetting NAVIGATION_BUTTONS_DISCOVERED = new StringSetting("morphe_navigation_buttons_discovered", "", false, ImportExport.EXCLUDE);
    public static final EnumSetting<YouTabIcon> YOU_TAB_ICON = new EnumSetting<>("morphe_you_tab_icon", YouTabIcon.ACCOUNT_PICTURE, true, new YouButtonAccountSwitcherAvailability());
    public static final BooleanSetting HIDE_NAVIGATION_BUTTON_LABELS = new BooleanSetting("morphe_hide_navigation_button_labels", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting DISABLE_TOOLBAR_NAVIGATION_TABS = new BooleanSetting("morphe_disable_toolbar_navigation_tabs", TRUE, true);
    public static final BooleanSetting HIDE_NAVIGATION_NEW_CONTENT_DOT = new BooleanSetting("morphe_hide_navigation_new_content_dot", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting DISABLE_AUTO_HIDE_NAVIGATION_BAR = new BooleanSetting("morphe_disable_auto_hide_navigation_bar", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting NAVIGATION_BAR_ANIMATIONS = new BooleanSetting("morphe_navigation_bar_animations", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final EnumSetting<NavigationBarStyle> NAVIGATION_BAR_STYLE = new EnumSetting<>("morphe_navigation_bar_style", NavigationBarStyle.DEFAULT, true, "morphe_navigation_bar_style_user_dialog_message", parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting NAVIGATION_BAR_GLASS = new BooleanSetting("morphe_navigation_bar_glass", FALSE, true, parentsAll(new GlassStyleAvailability(), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_OPACITY = new IntegerSetting("morphe_navigation_bar_glass_opacity", 20, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    public static final BooleanSetting NAVIGATION_BAR_GLASS_ROUND = new BooleanSetting("morphe_navigation_bar_glass_round", FALSE, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    public static final BooleanSetting NAVIGATION_BAR_GLASS_EDGE = new BooleanSetting("morphe_navigation_bar_glass_edge", TRUE, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    // Liquid glass draws an edge of its own.
    public static final BooleanSetting NAVIGATION_BAR_GLASS_EDGE_MATCH_PLAYER = new BooleanSetting("morphe_navigation_bar_glass_edge_match_player", FALSE, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parent(NAVIGATION_BAR_GLASS_EDGE), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability(), () -> !LiquidGlass.isActive()));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_BOTTOM_MARGIN = new IntegerSetting("morphe_navigation_bar_glass_bottom_margin", 0, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_HEIGHT = new IntegerSetting("morphe_navigation_bar_glass_height", 100, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_WIDTH = new IntegerSetting("morphe_navigation_bar_glass_width", 100, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_BUTTON_SPACING = new IntegerSetting("morphe_navigation_bar_glass_button_spacing", 48, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR), new GlassAvailability()));
    // The glass navigation bar sets the spacing of its buttons.
    public static final BooleanSetting NARROW_NAVIGATION_BUTTONS = new BooleanSetting("morphe_narrow_navigation_buttons", FALSE, true, parentsAll(parentNot(HIDE_NAVIGATION_BAR), parentGlassNot(NAVIGATION_BAR_GLASS)));

    // Return YouTube Username (General)
    public static final BooleanSetting RETURN_YOUTUBE_USERNAME = new BooleanSetting("morphe_return_youtube_username", FALSE, true);
    public static final EnumSetting<ReturnYouTubeUsernamePatch.DisplayFormat> RETURN_YOUTUBE_USERNAME_DISPLAY_FORMAT = new EnumSetting<>("morphe_return_youtube_username_display_format", ReturnYouTubeUsernamePatch.DisplayFormat.CHANNEL_NAME, true, parent(RETURN_YOUTUBE_USERNAME));

    // Series tracking (General). Consent is account-bound and ImportExport.EXCLUDEd from settings import/export.
    public static final BooleanSetting SERIES_TRACKER = new BooleanSetting("morphe_series_tracker", FALSE, true);
    public static final BooleanSetting SERIES_TRACKER_NAVIGATION_BUTTON = new BooleanSetting("morphe_series_tracker_show_navigation_button", FALSE, true, parentsAll(parent(SERIES_TRACKER), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting SERIES_TRACKER_BUTTON = new BooleanSetting("morphe_series_tracker_show_button", FALSE, true, parent(SERIES_TRACKER));
    public static final BooleanSetting SERIES_TRACKER_RECORD_PROGRESS = new BooleanSetting("morphe_series_tracker_record_followed_progress", FALSE, false, ImportExport.EXCLUDE, null, parent(SERIES_TRACKER));
    public static final BooleanSetting SERIES_TRACKER_YOUTUBE_PROGRESS = new BooleanSetting("morphe_series_tracker_youtube_progress", FALSE, false, ImportExport.EXCLUDE, null, parent(SERIES_TRACKER));
    public static final IntegerSetting SERIES_TRACKER_COMPLETION_PERCENT = new IntegerSetting("morphe_series_tracker_completion_percent", 92, parent(SERIES_TRACKER));
    public static final IntegerSetting SERIES_TRACKER_COMPLETION_SECONDS = new IntegerSetting("morphe_series_tracker_completion_seconds", 30, parent(SERIES_TRACKER));

    // Settings menu filter (General)
    public static final StringSetting SETTINGS_MENU_FILTER_STRINGS = new StringSetting("morphe_settings_menu_filter_strings", "", true);
    public static final StringSetting SETTINGS_MENU_FILTER_DISCOVERED = new StringSetting("morphe_settings_menu_filter_discovered", "", true, ImportExport.EXCLUDE);

    // Snackbar (General)
    public static final BooleanSetting HIDE_SNACKBAR = new BooleanSetting("morphe_hide_snackbar", FALSE, true);
    public static final BooleanSetting SNACKBAR_GLASS = new BooleanSetting("morphe_snackbar_glass", FALSE, true, parentsAll(new GlassStyleAvailability(), parentNot(HIDE_SNACKBAR)));
    public static final BooleanSetting CUSTOM_SNACKBAR_THEME = new BooleanSetting("morphe_custom_snackbar_theme", FALSE, true, parentsAll(parentNot(HIDE_SNACKBAR), parentGlassNot(SNACKBAR_GLASS)));
    public static final StringSetting CUSTOM_SNACKBAR_COLOR_DARK = new StringSetting("morphe_custom_snackbar_color_dark", "#212121", true, parentsAll(parentNot(HIDE_SNACKBAR), parentGlassNot(SNACKBAR_GLASS), parent(CUSTOM_SNACKBAR_THEME)));
    public static final StringSetting CUSTOM_SNACKBAR_COLOR_LIGHT = new StringSetting("morphe_custom_snackbar_color_light", "#F1F1F1", true, parentsAll(parentNot(HIDE_SNACKBAR), parentGlassNot(SNACKBAR_GLASS), parent(CUSTOM_SNACKBAR_THEME)));
    public static final StringSetting CUSTOM_SNACKBAR_STROKE_COLOR = new StringSetting("morphe_custom_snackbar_stroke_color", "#00000000", true, parentsAll(parentNot(HIDE_SNACKBAR), parentGlassNot(SNACKBAR_GLASS), parent(CUSTOM_SNACKBAR_THEME)));
    public static final IntegerSetting CUSTOM_SNACKBAR_CORNER_RADIUS = new IntegerSetting("morphe_custom_snackbar_corner_radius", 8, true, parentsAll(parentNot(HIDE_SNACKBAR), parentsAny(parent(CUSTOM_SNACKBAR_THEME), parentGlass(SNACKBAR_GLASS))));

    // Toolbar (General)
    public static final BooleanSetting HIDE_TOOLBAR_CAST_BUTTON = new BooleanSetting("morphe_hide_toolbar_cast_button", FALSE, true);
    public static final BooleanSetting HIDE_TOOLBAR_CHAT_BUTTON = new BooleanSetting("morphe_hide_toolbar_chat_button", FALSE, true);
    public static final BooleanSetting HIDE_TOOLBAR_COMPANION_BUTTON = new BooleanSetting("morphe_hide_toolbar_companion_button", FALSE, true);
    public static final BooleanSetting HIDE_TOOLBAR_CREATE_BUTTON = new BooleanSetting("morphe_hide_toolbar_create_button", FALSE, true, parent(SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON));
    public static final BooleanSetting HIDE_TOOLBAR_MICROPHONE_BUTTON = new BooleanSetting("morphe_hide_toolbar_microphone_button", FALSE, true);
    public static final BooleanSetting HIDE_TOOLBAR_NOTIFICATION_BUTTON = new BooleanSetting("morphe_hide_toolbar_notification_button", FALSE, true, parentNot(SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON));
    public static final BooleanSetting HIDE_TOOLBAR_SEARCH_BUTTON = new BooleanSetting("morphe_hide_toolbar_search_button", FALSE, true);
    public static final EnumSetting<SettingsButtonMode> TOOLBAR_SETTINGS_BUTTON = new EnumSetting<>("morphe_toolbar_settings_button", SettingsButtonMode.OFF, true);
    public static final BooleanSetting HIDE_TOOLBAR_SETTINGS_BUTTON = new BooleanSetting("morphe_hide_toolbar_settings_button", FALSE, true, "morphe_hide_toolbar_settings_button_user_dialog_message", parentsAny(parentNot(TOOLBAR_SETTINGS_BUTTON, SettingsButtonMode.OFF), parentNot(SETTINGS_BUTTON, SettingsButtonMode.OFF)));
    public static final StringSetting TOOLBAR_BUTTONS_ORDER = new StringSetting("morphe_toolbar_buttons_order", "", true);
    public static final StringSetting TOOLBAR_BUTTONS_DISCOVERED = new StringSetting("morphe_toolbar_buttons_discovered", "", false, ImportExport.EXCLUDE);

    // Miscellaneous
    public static final BooleanSetting BACK_BUTTON_ALWAYS_EXITS_FEED = new BooleanSetting("morphe_back_button_always_exits_feed", TRUE, true);
    public static final BooleanSetting DISABLE_SCROLLING_SPEED = new BooleanSetting("morphe_disable_scrolling_speed_limit", TRUE, true);
    public static final BooleanSetting REMOVE_BACKGROUND_PLAYBACK_RESTRICTIONS = new BooleanSetting("morphe_remove_background_playback_restrictions", TRUE, true);
    public static final BooleanSetting MEDIA_NOTIFICATION_ONLY_IN_BACKGROUND = new BooleanSetting("morphe_media_notification_only_in_background", FALSE);
    public static final EnumSetting<AutoPauseOnLockMode> AUTO_PAUSE_ON_LOCK = new EnumSetting<>("morphe_auto_pause_on_screen_lock", AutoPauseOnLockMode.OFF);
    public static final BooleanSetting DEBUG_SAVE_PUSH_NOTIFICATIONS = new BooleanSetting("morphe_debug_save_push_notifications", FALSE);
    public static final BooleanSetting DEBUG_RENDER_NEXT = new BooleanSetting("morphe_debug_render_next", FALSE, false, "morphe_debug_render_next_user_dialog_message", parentNot(DEBUG_LEVEL, DebugLevel.DISABLED));
    public static final BooleanSetting FORCE_RENDERNEXT = new BooleanSetting("morphe_force_rendernext", FALSE, true, "morphe_force_rendernext_user_dialog_message");
    public static final BooleanSetting BYPASS_LINK_REDIRECTS = new BooleanSetting("morphe_bypass_link_redirects", TRUE);
    public static final BooleanSetting EXTERNAL_BROWSER = new BooleanSetting("morphe_external_browser", TRUE, true);
    public static final BooleanSetting BYPASS_IMAGE_REGION_RESTRICTIONS = new BooleanSetting("morphe_bypass_image_region_restrictions", FALSE, true);
    public static final BooleanSetting DISABLE_SIGN_IN_TO_TV_POPUP = new BooleanSetting("morphe_disable_sign_in_to_tv_popup", FALSE);
    public static final BooleanSetting DISABLE_CONNECT_YOUR_DEVICES_POPUP = new BooleanSetting("morphe_disable_connect_your_devices_popup", FALSE);
    public static final BooleanSetting SPOOF_DEVICE_DIMENSIONS = new BooleanSetting("morphe_spoof_device_dimensions", FALSE, true,
            "morphe_spoof_device_dimensions_user_dialog_message");

    // Spoof video streams (Miscellaneous)
    public static final EnumSetting<ClientType> SPOOF_VIDEO_STREAMS_CLIENT_TYPE = new EnumSetting<>("morphe_spoof_video_streams_client_type", ClientType.TV_SABR, true, parent(SPOOF_VIDEO_STREAMS));
    public static final BooleanSetting SPOOF_VIDEO_STREAMS_AV1 = new BooleanSetting("morphe_spoof_video_streams_av1", FALSE, true,
            "morphe_spoof_video_streams_av1_user_dialog_message", new SpoofClientAv1Availability());
    public static final BooleanSetting ALLOW_SOFTWARE_AV1_DECODING = new BooleanSetting("morphe_allow_software_av1_decoding", FALSE, true,
            "morphe_allow_software_av1_decoding_user_dialog_message", new SoftwareAv1Availability());

    // Player
    public static final BooleanSetting DISABLE_CHAPTER_SKIP_DOUBLE_TAP = new BooleanSetting("morphe_disable_chapter_skip_double_tap", FALSE);
    public static final BooleanSetting DISABLE_DOUBLE_TAP_SEEK_PILL = new BooleanSetting("morphe_disable_double_tap_seek_pill", FALSE, true);
    public static final BooleanSetting DISABLE_PLAYER_POPUP_PANELS = new BooleanSetting("morphe_disable_player_popup_panels", FALSE);
    public static final BooleanSetting FULLSCREEN_PLAYLIST_PANEL = new BooleanSetting("morphe_fullscreen_playlist_panel", FALSE);
    public static final BooleanSetting KEEP_PLAYLIST_PANEL_POSITION = new BooleanSetting("morphe_keep_playlist_panel_position", FALSE);
    public static final BooleanSetting RESTORE_OLD_PLAYLIST_BUTTON = new BooleanSetting("morphe_restore_old_playlist_button", FALSE, true);
    public static final BooleanSetting AUTOPLAY_CONTROL = new BooleanSetting("morphe_autoplay_control", FALSE, true);
    public static final BooleanSetting DISABLE_PLAYLIST_AUTOPLAY = new BooleanSetting("morphe_disable_playlist_autoplay", FALSE, parentNot(AUTOPLAY_CONTROL));
    public static final BooleanSetting REVERSE_PLAYLIST_AUTOPLAY = new BooleanSetting("morphe_reverse_playlist_autoplay", FALSE);
    public static final EnumSetting<AutoplayRule.Mode> AUTOPLAY_MODE = new EnumSetting<>("morphe_autoplay_mode", AutoplayRule.Mode.AUTO, parent(AUTOPLAY_CONTROL));
    public static final IntegerSetting AUTOPLAY_MIX_STOP_AFTER = new IntegerSetting("morphe_autoplay_mix_stop_after", 10, parent(AUTOPLAY_CONTROL));
    public static final EnumSetting<ContinueWatchingPromptMode> CONTINUE_WATCHING_PROMPT = new EnumSetting<>("morphe_continue_watching_prompt", ContinueWatchingPromptMode.DEFAULT);
    public static final BooleanSetting DISABLE_ROLLING_NUMBER_ANIMATIONS = new BooleanSetting("morphe_disable_rolling_number_animations", FALSE);
    public static final EnumSetting<FullscreenMode> EXIT_FULLSCREEN = new EnumSetting<>("morphe_exit_fullscreen", FullscreenMode.DISABLED);
    public static final BooleanSetting FORCE_FULLSCREEN_LANDSCAPE = new BooleanSetting("morphe_force_fullscreen_landscape", FALSE, new LargeScreenAvailability());
    public static final BooleanSetting HIDE_ASK_GEMINI_BUTTON = new BooleanSetting("morphe_hide_ask_gemini_button", FALSE);
    public static final BooleanSetting HIDE_AUTO_GENERATED_CHAPTERS = new BooleanSetting("morphe_hide_auto_generated_chapters", FALSE);
    public static final BooleanSetting HIDE_AUTOPLAY_PREVIEW = new BooleanSetting("morphe_hide_autoplay_preview", FALSE, true);
    public static final BooleanSetting HIDE_CHANNEL_BAR = new BooleanSetting("morphe_hide_channel_bar", FALSE);
    public static final BooleanSetting HIDE_CHANNEL_WATERMARK = new BooleanSetting("morphe_hide_channel_watermark", TRUE);
    public static final BooleanSetting HIDE_CHAPTERS_BUTTON = new BooleanSetting("morphe_hide_chapters_button", FALSE, true);
    public static final BooleanSetting HIDE_CROWDFUNDING_BOX = new BooleanSetting("morphe_hide_crowdfunding_box", FALSE, true);
    public static final BooleanSetting HIDE_EMERGENCY_BOX = new BooleanSetting("morphe_hide_emergency_box", TRUE);
    public static final BooleanSetting HIDE_END_SCREEN_CARDS = new BooleanSetting("morphe_hide_end_screen_cards", FALSE);
    public static final BooleanSetting HIDE_END_SCREEN_SUGGESTED_VIDEO = new BooleanSetting("morphe_hide_end_screen_suggested_video", FALSE, true);
    public static final BooleanSetting HIDE_IN_THIS_VIDEO_BUTTON = new BooleanSetting("morphe_hide_in_this_video_button", FALSE, true);
    public static final BooleanSetting HIDE_INFO_CARDS = new BooleanSetting("morphe_hide_info_cards", FALSE);
    public static final BooleanSetting HIDE_INFO_PANELS = new BooleanSetting("morphe_hide_info_panels", TRUE);
    public static final BooleanSetting HIDE_JOIN_MEMBERSHIP_BUTTON = new BooleanSetting("morphe_hide_join_membership_button", TRUE, parentNot(HIDE_CHANNEL_BAR));
    public static final BooleanSetting HIDE_LIVE_CHAT_REPLAY_BUTTON = new BooleanSetting("morphe_hide_live_chat_replay_button", FALSE);
    public static final BooleanSetting HIDE_MEDICAL_PANELS = new BooleanSetting("morphe_hide_medical_panels", TRUE);
    public static final BooleanSetting HIDE_PLAYER_GESTURE_HINTS = new BooleanSetting("morphe_hide_player_gesture_hints", FALSE);
    public static final BooleanSetting HIDE_PLAYER_RELATED_VIDEOS = new BooleanSetting("morphe_hide_player_related_videos", FALSE, true);
    public static final BooleanSetting HIDE_PLAYER_RELATED_VIDEOS_OVERLAY = new BooleanSetting("morphe_hide_player_related_videos_overlay", FALSE, true);
    public static final BooleanSetting HIDE_SUBSCRIBERS_COMMUNITY_GUIDELINES = new BooleanSetting("morphe_hide_subscribers_community_guidelines", TRUE);
    public static final BooleanSetting HIDE_SYNC_BUTTON = new BooleanSetting("morphe_hide_sync_button", FALSE, true);
    public static final BooleanSetting HIDE_TAP_AND_HOLD_GRADIENT = new BooleanSetting("morphe_hide_tap_and_hold_gradient", TRUE);
    public static final BooleanSetting HIDE_VIDEO_TITLE = new BooleanSetting("morphe_hide_video_title", FALSE);
    public static final BooleanSetting SANITIZE_VIDEO_SUBTITLE = new BooleanSetting("morphe_sanitize_video_subtitle", FALSE);
    public static final EnumSetting<OpenFullscreenMode> OPEN_VIDEOS_FULLSCREEN = new EnumSetting<>("morphe_open_videos_fullscreen", OpenFullscreenMode.DISABLED);
    public static final EnumSetting<PlayerIcons.Style> PLAYER_ICON_STYLE = new EnumSetting<>("morphe_player_icon_style", PlayerIcons.Style.AUTO, true);
    public static final BooleanSetting TINT_PLAYER_ICONS = new BooleanSetting("morphe_tint_player_icons", FALSE, true);
    public static final StringSetting PLAYER_BUTTONS_LAYOUT = new StringSetting("morphe_player_buttons_layout", "", true);
    public static final BooleanSetting RESTORE_OLD_PLAYER_BUTTONS = new BooleanSetting("morphe_restore_old_player_buttons", FALSE, true, new RestoreOldPlayerButtonsAvailability());
    public static final EnumSetting<VideoActionBarLayout> VIDEO_ACTION_BAR_LAYOUT = new EnumSetting<>("morphe_video_action_bar_layout", VersionCheckPatch.IS_21_36_OR_GREATER ? VideoActionBarLayout.DEFAULT : VideoActionBarLayout.CLASSIC, true, "morphe_video_action_bar_layout_user_dialog_message");
    public static final BooleanSetting SHOW_FULL_VIDEO_TITLE = new BooleanSetting("morphe_show_full_video_title", FALSE);
    public static final StringSetting INNERTUBE_COLD_CONFIG_DATA = new StringSetting("morphe_innertube_cold_config_data", "", false, ImportExport.EXCLUDE);
    public static final StringSetting INNERTUBE_COLD_HASH_DATA = new StringSetting("morphe_innertube_cold_hash_data", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting ON_THE_GO = new BooleanSetting("morphe_on_the_go", TRUE);
    public static final BooleanSetting LOOP_VIDEO = new BooleanSetting("morphe_loop_video", FALSE);
    public static final BooleanSetting SAVE_TO_WATCH_LATER_FLYOUT_BUTTON = new BooleanSetting("morphe_save_to_watch_later_flyout_button", FALSE);
    /**
     * Playlist ID selected in the picker. Empty to keep the stock Watch later playlist.
     */
    public static final StringSetting SAVE_TO_WATCH_LATER_REDIRECT_PLAYLIST_ID = new StringSetting("morphe_save_to_watch_later_redirect_playlist_id", "", false);
    public static final StringSetting SAVE_TO_WATCH_LATER_REDIRECT_PLAYLIST_TITLE = new StringSetting("morphe_save_to_watch_later_redirect_playlist_title", "", false);

    // Action buttons (Player)
    public static final BooleanSetting DISABLE_LIKE_SUBSCRIBE_GLOW = new BooleanSetting("morphe_disable_like_subscribe_glow", FALSE, true);
    public static final BooleanSetting HIDE_ACTION_BAR = new BooleanSetting("morphe_hide_action_bar", FALSE, true);
    public static final BooleanSetting HIDE_ASK_BUTTON = new BooleanSetting("morphe_hide_ask_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_CHANNEL_PROFILE_BUTTON = new BooleanSetting("morphe_hide_channel_profile_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_CHANNEL_PROFILE_SUBSCRIBE_BUTTON = new BooleanSetting("morphe_hide_channel_profile_subscribe_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting CUSTOMIZE_PORTRAIT_BUTTONS = new BooleanSetting("morphe_customize_portrait_buttons", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting SHOW_ACTION_BAR_SUBSCRIBERS = new BooleanSetting("morphe_show_action_bar_subscribers", FALSE, true,
            parentsAll(parent(CUSTOMIZE_PORTRAIT_BUTTONS), parentNot(HIDE_CHANNEL_PROFILE_BUTTON), parentNot(HIDE_CHANNEL_PROFILE_SUBSCRIBE_BUTTON), parentNot(HIDE_CHANNEL_BAR)));
    public static final BooleanSetting PORTRAIT_SUBSCRIBERS_SUFFIX = new BooleanSetting("morphe_portrait_subscribers_suffix", FALSE, true,
            parentsAll(parent(CUSTOMIZE_PORTRAIT_BUTTONS), parent(SHOW_ACTION_BAR_SUBSCRIBERS)));
    public static final BooleanSetting PORTRAIT_SINGLE_ROW = new BooleanSetting("morphe_portrait_single_row", FALSE, true, parent(CUSTOMIZE_PORTRAIT_BUTTONS));
    public static final BooleanSetting COMPACT_PORTRAIT_SINGLE_ROW = new BooleanSetting("morphe_compact_portrait_single_row", FALSE, true,
            parentsAll(parent(CUSTOMIZE_PORTRAIT_BUTTONS), parent(PORTRAIT_SINGLE_ROW)));
    public static final EnumSetting<SubscriberCountPosition> PORTRAIT_SUBSCRIBER_COUNT_POSITION = new EnumSetting<>("morphe_portrait_subscriber_count_position",
            SubscriberCountPosition.UNDER_SUBSCRIBE, true, parentsAll(parent(CUSTOMIZE_PORTRAIT_BUTTONS), parent(SHOW_ACTION_BAR_SUBSCRIBERS), parentNot(PORTRAIT_SINGLE_ROW)));
    public static final EnumSetting<ControlShape> PORTRAIT_RATING_SHAPE = new EnumSetting<>("morphe_portrait_rating_shape",
            ControlShape.ORIGINAL, true, parent(CUSTOMIZE_PORTRAIT_BUTTONS));
    public static final BooleanSetting COMPACT_PORTRAIT_BELL = new BooleanSetting("morphe_compact_portrait_bell", FALSE, true,
            parentsAll(parent(CUSTOMIZE_PORTRAIT_BUTTONS), parentNot(HIDE_CHANNEL_PROFILE_BUTTON), parentNot(HIDE_CHANNEL_PROFILE_SUBSCRIBE_BUTTON), parentNot(HIDE_CHANNEL_BAR)));
    public static final EnumSetting<ControlShape> PORTRAIT_SUBSCRIBE_SHAPE = new EnumSetting<>("morphe_portrait_subscribe_shape",
            ControlShape.ORIGINAL, true, parentsAll(parent(CUSTOMIZE_PORTRAIT_BUTTONS), parentNot(HIDE_CHANNEL_PROFILE_BUTTON), parentNot(HIDE_CHANNEL_PROFILE_SUBSCRIBE_BUTTON), parentNot(HIDE_CHANNEL_BAR)));
    public static final BooleanSetting COMPACT_ACTION_BUTTON_SPACING = new BooleanSetting("morphe_compact_action_button_spacing", FALSE, true, parent(CUSTOMIZE_PORTRAIT_BUTTONS));
    public static final BooleanSetting HIDE_ACTION_BUTTON_LABELS = new BooleanSetting("morphe_hide_action_button_labels", FALSE, true, parent(CUSTOMIZE_PORTRAIT_BUTTONS));
    public static final EnumSetting<ButtonShape> PORTRAIT_BUTTON_SHAPE = new EnumSetting<>("morphe_portrait_button_shape", ButtonShape.ORIGINAL, true,
            parentsAll(parent(CUSTOMIZE_PORTRAIT_BUTTONS), parent(HIDE_ACTION_BUTTON_LABELS)));
    public static final BooleanSetting HIDE_CLIP_BUTTON = new BooleanSetting("morphe_hide_clip_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_COMMENTS_BUTTON = new BooleanSetting("morphe_hide_comments_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_CONNECT_BUTTON = new BooleanSetting("morphe_hide_connect_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_DISABLED_COMMENTS_BUTTON = new BooleanSetting("morphe_hide_disabled_comments_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_DOWNLOAD_BUTTON = new BooleanSetting("morphe_hide_download_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_HYPE_BUTTON = new BooleanSetting("morphe_hide_hype_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_LIKE_COUNT = new BooleanSetting("morphe_hide_like_count", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_LIKE_DISLIKE_BUTTON = new BooleanSetting("morphe_hide_like_dislike_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_MORE_BUTTON = new BooleanSetting("morphe_hide_more_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_PROMOTE_BUTTON = new BooleanSetting("morphe_hide_promote_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_REMIX_BUTTON = new BooleanSetting("morphe_hide_remix_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_REPORT_BUTTON = new BooleanSetting("morphe_hide_report_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_SAVE_BUTTON = new BooleanSetting("morphe_hide_save_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_SHARE_BUTTON = new BooleanSetting("morphe_hide_share_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_SHOP_BUTTON = new BooleanSetting("morphe_hide_shop_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_STOP_ADS_BUTTON = new BooleanSetting("morphe_hide_stop_ads_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_THANKS_BUTTON = new BooleanSetting("morphe_hide_thanks_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_QUICK_ACTIONS = new BooleanSetting("morphe_hide_quick_actions", FALSE);
    public static final BooleanSetting HIDE_QUICK_ACTIONS_ASK_BUTTON = new BooleanSetting("morphe_hide_quick_actions_ask_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_COMMENTS_BUTTON = new BooleanSetting("morphe_hide_quick_actions_comments_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_DISLIKE_BUTTON = new BooleanSetting("morphe_hide_quick_actions_dislike_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_LIKE_BUTTON = new BooleanSetting("morphe_hide_quick_actions_like_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_LIVE_CHAT_BUTTON = new BooleanSetting("morphe_hide_quick_actions_live_chat_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_MIX_BUTTON = new BooleanSetting("morphe_hide_quick_actions_mix_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_MORE_BUTTON = new BooleanSetting("morphe_hide_quick_actions_more_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_MORE_VIDEOS_BUTTON = new BooleanSetting("morphe_hide_quick_actions_more_videos_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_PLAYLIST_BUTTON = new BooleanSetting("morphe_hide_quick_actions_playlist_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_SAVE_BUTTON = new BooleanSetting("morphe_hide_quick_actions_save_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final BooleanSetting HIDE_QUICK_ACTIONS_SHARE_BUTTON = new BooleanSetting("morphe_hide_quick_actions_share_button", FALSE, parentNot(HIDE_QUICK_ACTIONS));
    public static final IntegerSetting QUICK_ACTIONS_TOP_MARGIN = new IntegerSetting("morphe_quick_actions_top_margin", 0, true);

    // Ambient mode (Player)
    /** Build of the system that crashed the app while it copied a video, or empty. */
    public static final StringSetting VIDEO_COPY_CRASH_SYSTEM = new StringSetting("morphe_video_copy_crash_system", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting ENHANCED_AMBIENT_MODE = new BooleanSetting("morphe_enhanced_ambient_mode", FALSE, true,
            () -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q);
    public static final EnumSetting<AmbientPlacement> ENHANCED_AMBIENT_MODE_PLACEMENT = new EnumSetting<>("morphe_enhanced_ambient_mode_placement", AmbientPlacement.EVERYWHERE, parent(ENHANCED_AMBIENT_MODE));
    public static final IntegerSetting ENHANCED_AMBIENT_MODE_STRENGTH = new IntegerSetting("morphe_enhanced_ambient_mode_strength", 60, parent(ENHANCED_AMBIENT_MODE));
    public static final IntegerSetting ENHANCED_AMBIENT_MODE_SMOOTHING = new IntegerSetting("morphe_enhanced_ambient_mode_smoothing", 2, parent(ENHANCED_AMBIENT_MODE));
    public static final IntegerSetting ENHANCED_AMBIENT_MODE_BLUR = new IntegerSetting("morphe_enhanced_ambient_mode_blur", 25, parent(ENHANCED_AMBIENT_MODE));
    public static final BooleanSetting ENHANCED_AMBIENT_MODE_READABLE_TEXT =new BooleanSetting("morphe_enhanced_ambient_mode_readable_text", FALSE, parent(ENHANCED_AMBIENT_MODE));
    public static final BooleanSetting ENHANCED_AMBIENT_MODE_DIM_WHILE_SCROLLING = new BooleanSetting("morphe_enhanced_ambient_mode_dim_while_scrolling", TRUE, parent(ENHANCED_AMBIENT_MODE));
    public static final IntegerSetting ENHANCED_AMBIENT_MODE_DIM_DURATION = new IntegerSetting("morphe_enhanced_ambient_mode_dim_duration", 3, parentsAll(ENHANCED_AMBIENT_MODE, ENHANCED_AMBIENT_MODE_DIM_WHILE_SCROLLING));
    public static final EnumSetting<BatterySaving> ENHANCED_AMBIENT_MODE_BATTERY_SAVING = new EnumSetting<>("morphe_enhanced_ambient_mode_battery_saving", BatterySaving.OFF, true, parent(ENHANCED_AMBIENT_MODE));
    public static final BooleanSetting SHORTS_AMBIENT_MODE = new BooleanSetting("morphe_shorts_ambient_mode", FALSE);
    public static final BooleanSetting INTERFACE_AMBIENT_COLORS = new BooleanSetting("morphe_interface_ambient_colors", FALSE, true);
    public static final BooleanSetting WATCH_PAGE_AMBIENT_COLORS = new BooleanSetting("morphe_watch_page_ambient_colors", FALSE, true);
    public static final EnumSetting<DisableAmbientMode> DISABLE_AMBIENT_MODE_WHERE = new EnumSetting<>("morphe_disable_ambient_mode_where", DisableAmbientMode.NEVER, true, parentNot(ENHANCED_AMBIENT_MODE));
    public static final BooleanSetting BYPASS_AMBIENT_MODE_RESTRICTIONS = new BooleanSetting("morphe_bypass_ambient_mode_restrictions", FALSE, false, parentNot(DISABLE_AMBIENT_MODE_WHERE, DisableAmbientMode.ALWAYS));

    // Captions (Player)
    public static final BooleanSetting CAPTIONS_ENABLED = new BooleanSetting("morphe_captions_enabled", TRUE, true);
    // Keep every player and its pending callbacks on the same policy until the settings restart.
    public static final boolean CAPTIONS_ACTIVE = CAPTIONS_ENABLED.get();
    public static final BooleanSetting USE_ANDROID_CAPTION_STYLE = new BooleanSetting("morphe_use_android_caption_style", FALSE, true);
    public static final boolean MORPHE_CAPTION_STYLE_ACTIVE = CAPTIONS_ACTIVE && !USE_ANDROID_CAPTION_STYLE.get();
    public static final EnumSetting<AutoCaptionsStyle> AUTO_CAPTIONS_STYLE = new EnumSetting<>("morphe_auto_captions_style", AutoCaptionsStyle.DEFAULT, false);
    public static final EnumSetting<AutoCaptionsStyle> SHORTS_AUTO_CAPTIONS_STYLE =
            new EnumSetting<>("morphe_shorts_auto_captions_style", AutoCaptionsStyle.INHERIT, false);
    public static final StringSetting CAPTION_KNOWN_AUDIO_LANGUAGES =
            new StringSetting("morphe_caption_known_audio_languages", "", false);
    public static final BooleanSetting CAPTION_CHANNEL_MEMORY =
            new BooleanSetting("morphe_caption_channel_memory", FALSE);
    public static final BooleanSetting BILINGUAL_CAPTION_CHANNEL_MEMORY =
            new BooleanSetting("morphe_bilingual_caption_channel_memory", FALSE,
                    () -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q);
    public static final StringSetting CAPTION_CHANNEL_MEMORY_DATA =
            new StringSetting("morphe_caption_channel_memory_data", "");
    public static final StringSetting PREFERRED_CAPTION_LANGUAGE = new StringSetting("morphe_preferred_caption_language", "off", true);
    public static final StringSetting CAPTION_FALLBACK_LANGUAGE_1 = new StringSetting("morphe_caption_fallback_language_1", "off", true);
    public static final StringSetting CAPTION_FALLBACK_LANGUAGE_2 = new StringSetting("morphe_caption_fallback_language_2", "off", true);
    public static final StringSetting CAPTION_LANGUAGE_ORDER =
            new StringSetting("morphe_caption_language_order", "legacy", true);
    public static final StringSetting CAPTION_FAVORITES =
            new StringSetting("morphe_caption_favorites", "legacy");
    public static final StringSetting CAPTION_FAVORITE_LANGUAGE_1 = new StringSetting("morphe_caption_favorite_language_1", "off", false);
    public static final StringSetting CAPTION_FAVORITE_LANGUAGE_2 = new StringSetting("morphe_caption_favorite_language_2", "off", false);
    public static final StringSetting CAPTION_FAVORITE_LANGUAGE_3 = new StringSetting("morphe_caption_favorite_language_3", "off", false);
    public static final BooleanSetting CAPTION_SHOW_RECENT_LANGUAGES = new BooleanSetting("morphe_caption_show_recent_languages", FALSE);
    public static final StringSetting CAPTION_RECENT_LANGUAGES = new StringSetting("morphe_caption_recent_languages", "", false, ImportExport.EXCLUDE) {
        @Override
        protected String readFromJSON(JSONObject json, String key) {
            return get(); // Device-local state.
        }
    };
    public static final BooleanSetting AUTO_TRANSLATE_ADDITIONAL_LANGUAGES = new BooleanSetting("morphe_auto_translate_additional_languages", FALSE);
    public static final BooleanSetting SET_CAPTION_COOKIES = new BooleanSetting("morphe_set_caption_cookies", FALSE, true);
    public static final StringSetting CAPTION_COOKIES = new StringSetting("morphe_caption_cookies", "", true, ImportExport.INCLUDE_SENSITIVE, null, parent(SET_CAPTION_COOKIES));
    public static final BooleanSetting FIX_TRANSCRIPT = new BooleanSetting("morphe_fix_transcript", TRUE, true);
    public static final BooleanSetting COPY_TRANSCRIPT = new BooleanSetting("morphe_copy_transcript", TRUE);
    public static final BooleanSetting COPY_TRANSCRIPT_TIMESTAMPS =
            new BooleanSetting("morphe_copy_transcript_timestamps", FALSE, false, parent(COPY_TRANSCRIPT));
    public static final BooleanSetting COPY_TRANSCRIPT_CHAPTERS =
            new BooleanSetting("morphe_copy_transcript_chapters", FALSE, false, parent(COPY_TRANSCRIPT));
    public static final BooleanSetting COPY_TRANSCRIPT_SHORTS_FLYOUT =
            new BooleanSetting("morphe_copy_transcript_shorts_flyout", FALSE, false, parent(COPY_TRANSCRIPT));
    public static final BooleanSetting TRANSCRIPT_SEARCH = new BooleanSetting("morphe_transcript_search", FALSE, true);
    public static final BooleanSetting TRANSCRIPT_SEARCH_FLYOUT =
            new BooleanSetting("morphe_transcript_search_flyout", TRUE, false, parent(TRANSCRIPT_SEARCH));
    public static final BooleanSetting COMMUNITY_CAPTIONS = new BooleanSetting(
            "morphe_community_captions", FALSE, () -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q);
    public static final BooleanSetting CAPTIONS_IN_PIP = new BooleanSetting("morphe_captions_in_pip", FALSE);
    public static final BooleanSetting CAPTIONS_IN_MINIPLAYER = new BooleanSetting("morphe_captions_in_miniplayer", TRUE);
    public static final BooleanSetting HIDE_CAPTIONS_ON_FULLSCREEN_DRAG = new BooleanSetting("morphe_hide_captions_on_fullscreen_drag", FALSE);
    public static final BooleanSetting STABLE_CAPTION_BLOCKS = new BooleanSetting("morphe_stable_caption_blocks", FALSE, true,
            () -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q);
    public static final BooleanSetting DUAL_CAPTIONS_ENABLED = new BooleanSetting("morphe_dual_captions_enabled", TRUE);
    public static final StringSetting SECONDARY_CAPTION_LANGUAGE = new StringSetting("morphe_secondary_caption_language", "off", true,
            () -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q);
    public static final IntegerSetting CAPTION_SCALE = new IntegerSetting("morphe_caption_scale", 100, true);
    // Retain the old key for settings backups. Its dp value cannot be mapped to a viewport percentage.
    private static final IntegerSetting LEGACY_CAPTION_VERTICAL_OFFSET =
            new IntegerSetting("morphe_caption_vertical_offset", 0, true);
    public static final IntegerSetting CAPTION_POSITION = new IntegerSetting("morphe_caption_position", -1);

    private static final IntegerSetting DEPRECATED_CAPTION_WIDTH = new IntegerSetting("morphe_caption_width", 100, true);
    private static final IntegerSetting DEPRECATED_SAFE_CAPTION_WIDTH =
            new IntegerSetting("morphe_caption_width_percent", 55, true);
    public static final IntegerSetting CAPTION_WIDTH = new IntegerSetting("morphe_caption_width_native_percent", 100);
    public static final IntegerSetting BILINGUAL_CAPTION_SCALE = new IntegerSetting("morphe_bilingual_caption_scale", 100, true);
    public static final IntegerSetting BILINGUAL_CAPTION_WIDTH = new IntegerSetting("morphe_bilingual_caption_width", 100);
    // -1 resolves against the presence of the old key, including settings restored from backups.
    public static final IntegerSetting CAPTION_WIDTH_MODE = new IntegerSetting("morphe_caption_width_mode", -1);
    public static final IntegerSetting BILINGUAL_CAPTION_WIDTH_MODE =
            new IntegerSetting("morphe_bilingual_caption_width_mode", -1);

    public static boolean automaticCaptionWidth(boolean bilingual, int mode) {
        IntegerSetting manual = bilingual ? BILINGUAL_CAPTION_WIDTH : CAPTION_WIDTH;
        return CaptionViewportPolicy.automaticWidthEnabled(mode,
                Setting.preferences.preferences.contains(manual.key), !manual.get().equals(manual.defaultValue));
    }

    public static final IntegerSetting BILINGUAL_CAPTION_POSITION = new IntegerSetting("morphe_bilingual_caption_position", -1);
    public static final StringSetting CAPTION_STYLE = new StringSetting("morphe_caption_style_profile", "", true);
    public static final StringSetting BILINGUAL_CAPTION_STYLE = new StringSetting("morphe_bilingual_caption_style_profile", "", true);
    public static final BooleanSetting OVERRIDE_PUBLISHER_CAPTION_STYLES =
            new BooleanSetting("morphe_override_publisher_caption_styles", FALSE);
    public static final BooleanSetting BILINGUAL_CAPTION_INDEPENDENT =
            new BooleanSetting("morphe_bilingual_caption_independent", FALSE);
    public static final StringSetting BILINGUAL_SECONDARY_CAPTION_STYLE =
            new StringSetting("morphe_bilingual_secondary_caption_style", "");
    public static final IntegerSetting BILINGUAL_SECONDARY_CAPTION_SCALE =
            new IntegerSetting("morphe_bilingual_secondary_caption_scale", -1);
    public static final IntegerSetting BILINGUAL_CAPTION_GAP =
            new IntegerSetting("morphe_bilingual_caption_gap", -1);
    public static final BooleanSetting BILINGUAL_PRIMARY_BELOW =
            new BooleanSetting("morphe_bilingual_primary_below", FALSE);
    private static final BooleanSetting CAPTION_APPEARANCE_PROFILES_MIGRATED =
            new BooleanSetting("morphe_caption_appearance_profiles_migrated", FALSE, false, ImportExport.EXCLUDE) {
        @Override
        protected Boolean readFromJSON(JSONObject json, String key) {
            return get(); // Device-local state.
        }
    };

    // Casting (Player)
    public static final BooleanSetting RESTORE_OLD_CAST_BEHAVIOR = new BooleanSetting("morphe_restore_old_cast_behavior", FALSE, true);
    public static final BooleanSetting DISABLE_TV_AUTOCONNECT = new BooleanSetting("morphe_disable_tv_autoconnect", FALSE);
    public static final BooleanSetting CAST_AD_FREE_CAST_MENU = new BooleanSetting("morphe_cast_ad_free_cast_menu", TRUE, true);
    public static final EnumSetting<CastCodecs> CAST_AD_FREE_CODECS = new EnumSetting<>("morphe_cast_ad_free_codecs", CastCodecs.VP9, parent(CAST_AD_FREE_CAST_MENU));
    public static final EnumSetting<CastMinimumQuality> CAST_AD_FREE_MIN_QUALITY = new EnumSetting<>("morphe_cast_ad_free_min_quality", CastMinimumQuality.P480, parent(CAST_AD_FREE_CAST_MENU));
    public static final EnumSetting<CastQuality> CAST_AD_FREE_QUALITY = new EnumSetting<>("morphe_cast_ad_free_quality", CastQuality.P1080, parent(CAST_AD_FREE_CAST_MENU));
    public static final BooleanSetting CAST_AD_FREE_READ_AHEAD = new BooleanSetting("morphe_cast_ad_free_read_ahead", TRUE, parent(CAST_AD_FREE_CAST_MENU));
    public static final BooleanSetting CAST_AD_FREE_SPEAKERS = new BooleanSetting("morphe_cast_ad_free_speakers", FALSE, parent(CAST_AD_FREE_CAST_MENU));

    // Comments (Player)
    public static final BooleanSetting DISABLE_COMMENT_REPLIES_COLLAPSE = new BooleanSetting("morphe_disable_comment_replies_collapse", FALSE, true);
    public static final BooleanSetting HIDE_COMMENTS_CAROUSEL = new BooleanSetting("morphe_hide_comments_carousel", FALSE);
    public static final StringSetting HIDE_COMMENTS_CAROUSEL_FILTER_STRINGS = new StringSetting("morphe_hide_comments_carousel_filter_strings", "", true, parent(HIDE_COMMENTS_CAROUSEL));
    public static final StringSetting HIDE_COMMENTS_CAROUSEL_FILTER_STRINGS_DISCOVERED = new StringSetting("morphe_hide_comments_carousel_filter_strings_discovered", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting HIDE_COMMENTS_BY_MEMBERS_HEADER = new BooleanSetting("morphe_hide_comments_by_members_header", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_CHANNEL_GUIDELINES = new BooleanSetting("morphe_hide_comments_channel_guidelines", TRUE);
    public static final BooleanSetting HIDE_COMMENTS_COMMUNITY_GUIDELINES = new BooleanSetting("morphe_hide_comments_community_guidelines", TRUE);
    public static final BooleanSetting HIDE_COMMENTS_CONTEXTS = new BooleanSetting("morphe_hide_comments_contexts", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_CREATE_A_SHORT_BUTTON = new BooleanSetting("morphe_hide_comments_create_a_short_button", TRUE);
    public static final BooleanSetting HIDE_COMMENTS_DISLIKE_BUTTON = new BooleanSetting("morphe_hide_comments_dislike_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_EMOJI_BUTTON = new BooleanSetting("morphe_hide_comments_emoji_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_FILTER_BAR_OPTIONS = new BooleanSetting("morphe_hide_comments_filter_bar_options", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_GIF_BUTTON = new BooleanSetting("morphe_hide_comments_gif_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_GIFS_AND_IMAGES = new BooleanSetting("morphe_hide_comments_gifs_and_images", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_INFO_BUTTON = new BooleanSetting("morphe_hide_comments_info_button", FALSE, true);
    public static final BooleanSetting HIDE_COMMENTS_MENU_BUTTON = new BooleanSetting("morphe_hide_comments_menu_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_NONE_YET = new BooleanSetting("morphe_hide_comments_none_yet", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_PREVIEW_COMMENT = new BooleanSetting("morphe_hide_comments_preview_comment", FALSE, true);
    public static final BooleanSetting HIDE_COMMENTS_PREVIEW_COMMENT_CARDS = new BooleanSetting("morphe_hide_comments_preview_comment_cards", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_SECTION = new BooleanSetting("morphe_hide_comments_section", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_SECTION_IN_HOME_FEED = new BooleanSetting("morphe_hide_comments_section_in_home_feed", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_THANKS_BUTTON = new BooleanSetting("morphe_hide_comments_thanks_button", TRUE);
    public static final BooleanSetting HIDE_COMMENTS_TIMESTAMP_BUTTON = new BooleanSetting("morphe_hide_comments_timestamp_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_TOPICS = new BooleanSetting("morphe_hide_comments_topics", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_TRANSLATE_BUTTON = new BooleanSetting("morphe_hide_comments_translate_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_VISIT_THE_COMMUNITY_SECTION = new BooleanSetting("morphe_hide_comments_visit_the_community_section", FALSE);
    public static final BooleanSetting SANITIZE_COMMENTS_HIGHLIGHTED_SEARCH_LINKS = new BooleanSetting("morphe_sanitize_comments_highlighted_search_links", FALSE, true);
    public static final BooleanSetting SHOW_COMMENTS_MENU_REPLY = new BooleanSetting("morphe_show_comments_menu_reply", TRUE);

    // Disable fullscreen gestures (Player)
    public static final BooleanSetting DISABLE_FULLSCREEN_PULLED_UP_GESTURE = new BooleanSetting("morphe_disable_fullscreen_pulled_up_gesture", FALSE);
    public static final BooleanSetting DISABLE_FULLSCREEN_SLIDING_GESTURE = new BooleanSetting("morphe_disable_fullscreen_sliding_down_gesture", FALSE);
    public static final BooleanSetting DISABLE_FULLSCREEN_DRAGGED_DOWN_GESTURE = new BooleanSetting("morphe_disable_fullscreen_dragged_down_gesture", FALSE);
    public static final BooleanSetting DISABLE_FULLSCREEN_ZOOM_GESTURE = new BooleanSetting("morphe_disable_fullscreen_zoom_gesture", FALSE);
    public static final BooleanSetting RESTORE_PINCH_TO_ZOOM = new BooleanSetting("morphe_restore_pinch_to_zoom", FALSE);

    // Disable haptic feedback (Player)
    public static final BooleanSetting DISABLE_HAPTIC_FEEDBACK_CHAPTERS = new BooleanSetting("morphe_disable_haptic_feedback_chapters", FALSE);
    public static final BooleanSetting DISABLE_HAPTIC_FEEDBACK_PRECISE_SEEKING = new BooleanSetting("morphe_disable_haptic_feedback_precise_seeking", FALSE);
    public static final BooleanSetting DISABLE_HAPTIC_FEEDBACK_SEEK_UNDO = new BooleanSetting("morphe_disable_haptic_feedback_seek_undo", FALSE);
    public static final BooleanSetting DISABLE_HAPTIC_FEEDBACK_TAP_AND_HOLD = new BooleanSetting("morphe_disable_haptic_feedback_tap_and_hold", FALSE);
    public static final BooleanSetting DISABLE_HAPTIC_FEEDBACK_ZOOM = new BooleanSetting("morphe_disable_haptic_feedback_zoom", FALSE);

    // Downloads (Player)
    public static final BooleanSetting EXTERNAL_DOWNLOADER_QUICK_MENU = new BooleanSetting("morphe_external_downloader_quick_menu", FALSE, new ExternalDownloaderAvailability());
    public static final BooleanSetting EXTERNAL_DOWNLOADER_MARK_WATCHED = new BooleanSetting("morphe_external_downloader_mark_watched", FALSE, new MarkDownloadsWatchedAvailability());
    public static final BooleanSetting SHORTS_DOWNLOAD_FLYOUT_BUTTON = new BooleanSetting("morphe_shorts_download_flyout_button", TRUE, DOWNLOAD_MODE.availability(DownloadMode.EXTERNAL, DownloadMode.IN_APP, DownloadMode.EXPORT));
    public static final BooleanSetting FEED_DOWNLOAD_FLYOUT_BUTTON = new BooleanSetting("morphe_feed_download_flyout_button", TRUE, DOWNLOAD_MODE.availability(DownloadMode.EXTERNAL, DownloadMode.IN_APP, DownloadMode.EXPORT));

    // Hold gesture (Player)
    public static final BooleanSetting HOLD_GESTURE = new BooleanSetting("morphe_hold_gesture", FALSE, true);
    public static final BooleanSetting HOLD_GESTURE_HAPTIC_FEEDBACK = new BooleanSetting("morphe_hold_gesture_haptic_feedback", TRUE, parent(HOLD_GESTURE));
    public static final BooleanSetting HOLD_GESTURE_SPEED_SWIPE = new BooleanSetting("morphe_hold_gesture_speed_swipe", TRUE, parent(HOLD_GESTURE));
    public static final EnumSetting<SpeedStep> HOLD_GESTURE_SPEED_STEP = new EnumSetting<>("morphe_hold_gesture_speed_step", SpeedStep.STEP_025, parent(HOLD_GESTURE_SPEED_SWIPE));
    public static final EnumSetting<Sensitivity> HOLD_GESTURE_SPEED_SENSITIVITY = new EnumSetting<>("morphe_hold_gesture_speed_sensitivity", Sensitivity.NORMAL, parent(HOLD_GESTURE_SPEED_SWIPE));
    public static final FloatSetting HOLD_GESTURE_SPEED_MIN = new FloatSetting("morphe_hold_gesture_speed_min", 0.25f, parent(HOLD_GESTURE_SPEED_SWIPE));
    public static final FloatSetting HOLD_GESTURE_SPEED_MAX = new FloatSetting("morphe_hold_gesture_speed_max", 4.0f, parent(HOLD_GESTURE_SPEED_SWIPE));
    public static final BooleanSetting HOLD_GESTURE_LOCK = new BooleanSetting("morphe_hold_gesture_lock", TRUE, parent(HOLD_GESTURE));
    public static final BooleanSetting HOLD_GESTURE_LOCK_BADGE_ALWAYS = new BooleanSetting("morphe_hold_gesture_lock_badge_always", FALSE, parent(HOLD_GESTURE_LOCK));
    public static final BooleanSetting HOLD_GESTURE_UNLOCK_ON_VIDEO_CHANGE = new BooleanSetting("morphe_hold_gesture_unlock_on_video_change", TRUE, parent(HOLD_GESTURE_LOCK));
    public static final BooleanSetting HOLD_GESTURE_LAUNCHER = new BooleanSetting("morphe_hold_gesture_launcher", TRUE, parent(HOLD_GESTURE));
    public static final StringSetting HOLD_GESTURE_LAUNCHER_ACTIONS = new StringSetting("morphe_hold_gesture_launcher_actions", "SCREEN_LOCK,LOOP,SCREENSHOT,WATCH_LATER", parentsAll(HOLD_GESTURE, HOLD_GESTURE_LAUNCHER));

    // Live chat (Player)
    public static final BooleanSetting HIDE_LIVE_CHAT_AI_CHAT_SUMMARY = new BooleanSetting("morphe_hide_live_chat_ai_chat_summary", FALSE);
    public static final BooleanSetting HIDE_LIVE_CHAT_DONATORS_BAR = new BooleanSetting("morphe_hide_live_chat_donators_bar", FALSE, true);
    public static final BooleanSetting HIDE_LIVE_CHAT_EMOJI_BUTTON = new BooleanSetting("morphe_hide_live_chat_emoji_button", FALSE, true);
    public static final BooleanSetting HIDE_LIVE_CHAT_GIFT_ANIMATION_AND_CARDS = new BooleanSetting("morphe_hide_live_chat_gift_animation_and_cards", FALSE);
    public static final BooleanSetting HIDE_LIVE_CHAT_GIFT_BUTTON = new BooleanSetting("morphe_hide_live_chat_gift_button", TRUE, true);
    public static final BooleanSetting HIDE_LIVE_CHAT_SCROLL_TO_BOTTOM_BUTTON = new BooleanSetting("morphe_hide_live_chat_scroll_to_bottom_button", FALSE, true);
    public static final BooleanSetting HIDE_LIVE_CHAT_SHOP_BUTTON = new BooleanSetting("morphe_hide_live_chat_shop_button", TRUE);
    public static final BooleanSetting HIDE_LIVE_CHAT_THANKS_BUTTON = new BooleanSetting("morphe_hide_live_chat_thanks_button", TRUE, true);
    public static final BooleanSetting HIDE_LIVE_CHAT_TIMED_REACTIONS = new BooleanSetting("morphe_hide_live_chat_timed_reactions", TRUE);
    public static final BooleanSetting HIDE_LIVE_CHAT_TOOLTIPS = new BooleanSetting("morphe_hide_live_chat_tooltips", FALSE, true);
    public static final BooleanSetting HIDE_LIVE_CHAT_TOP_FANS_BUTTON = new BooleanSetting("morphe_hide_live_chat_top_fans_button", FALSE);
    public static final BooleanSetting SHOW_LIVE_CHAT_ALL_MESSAGES = new BooleanSetting("morphe_show_live_chat_all_messages", FALSE);

    // Live chat translation (Player)
    public static final int LIVE_CHAT_TRANSLATE_MAX_LENGTH_NO_LIMIT = 500;
    public static final BooleanSetting LIVE_CHAT_TRANSLATE = new BooleanSetting("morphe_live_chat_translate", FALSE);
    public static final BooleanSetting LIVE_CHAT_TRANSLATE_COPY_BUTTON = new BooleanSetting("morphe_live_chat_translate_copy_button", FALSE, parent(LIVE_CHAT_TRANSLATE));
    public static final EnumSetting<TranslationStyle> LIVE_CHAT_TRANSLATE_STYLE = new EnumSetting<>("morphe_live_chat_translate_style", TranslationStyle.ORIGINAL_AND_TRANSLATED, parent(LIVE_CHAT_TRANSLATE));
    public static final BooleanSetting LIVE_CHAT_TRANSLATE_BOLD = new BooleanSetting("morphe_live_chat_translate_bold", FALSE, parent(LIVE_CHAT_TRANSLATE));
    public static final StringSetting LIVE_CHAT_TRANSLATE_TEXT_COLOR = new StringSetting("morphe_live_chat_translate_text_color", ChatTranslator.TEXT_COLOR_CUSTOM, parent(LIVE_CHAT_TRANSLATE));
    public static final StringSetting LIVE_CHAT_TRANSLATE_COLOR = new StringSetting("morphe_live_chat_translate_color", "#38BDF8", parent(LIVE_CHAT_TRANSLATE));
    public static final IntegerSetting LIVE_CHAT_TRANSLATE_MAX_LENGTH = new IntegerSetting("morphe_live_chat_translate_max_length", LIVE_CHAT_TRANSLATE_MAX_LENGTH_NO_LIMIT, parent(LIVE_CHAT_TRANSLATE));

    // Loop count (Player)
    public static final BooleanSetting LOOP_COUNT = new BooleanSetting("morphe_loop_count", FALSE);
    public static final BooleanSetting LOOP_COUNT_PLAYLISTS = new BooleanSetting("morphe_loop_count_playlists", TRUE, parent(LOOP_COUNT));
    public static final StringSetting LOOP_COUNT_PLAYLIST_COUNTS = new StringSetting("morphe_loop_count_playlist_counts", "");

    // Miniplayer (Player)
    public static final BooleanSetting MINIPLAYER_RESTORE_SESSION = new BooleanSetting("morphe_miniplayer_restore_session", FALSE, true);
    public static final BooleanSetting MINIPLAYER_DISABLE_RESUMING = new BooleanSetting("morphe_miniplayer_disable_resuming", FALSE, true, new MiniPlayerDisableResumingAvailability());
    public static final EnumSetting<MiniplayerType> MINIPLAYER_TYPE = new EnumSetting<>("morphe_miniplayer_type", VersionCheckPatch.IS_21_29_OR_GREATER ? MiniplayerType.MODERN_4 : MiniplayerType.DEFAULT, true);
    public static final BooleanSetting MINIPLAYER_DISABLE_DRAG_AND_DROP = new BooleanSetting("morphe_miniplayer_disable_drag_and_drop", FALSE, true, new MiniplayerMovableAvailability());
    public static final BooleanSetting MINIPLAYER_SNAP_TO_SIDES = new BooleanSetting("morphe_miniplayer_snap_to_sides", FALSE, true, new MiniplayerDragAndDropEnabledAvailability());
    public static final BooleanSetting MINIPLAYER_DISABLE_HORIZONTAL_DRAG = new BooleanSetting("morphe_miniplayer_disable_horizontal_drag", FALSE, true, new MiniplayerDragAndDropEnabledAvailability());
    public static final BooleanSetting MINIPLAYER_DISABLE_HORIZONTAL_DRAG_PLAYBACK = new BooleanSetting("morphe_miniplayer_disable_horizontal_drag_playback", FALSE, true, new MiniplayerHorizontalDragPlaybackAvailability());
    public static final BooleanSetting MINIPLAYER_DISABLE_HORIZONTAL_REPOSITION = new BooleanSetting("morphe_miniplayer_disable_horizontal_reposition", FALSE, true, new MiniplayerHorizontalDragOptionsAvailability());
    public static final BooleanSetting MINIPLAYER_DISABLE_AUTO_MOVE_ON_SCROLL = new BooleanSetting("morphe_miniplayer_disable_auto_move_on_scroll", FALSE, true, new MiniplayerMovableAvailability());
    public static final BooleanSetting MINIPLAYER_DISABLE_ROUNDED_CORNERS = new BooleanSetting("morphe_miniplayer_disable_rounded_corners", FALSE, true, new MiniplayerAnyModernAvailability());
    public static final BooleanSetting MINIPLAYER_FOOTER = new BooleanSetting("morphe_miniplayer_footer", FALSE, true, new MiniplayerMinimalBar2Availability());
    public static final IntegerSetting MINIPLAYER_FOOTER_WIDTH = new IntegerSetting("morphe_miniplayer_footer_width", 280, true, new MiniplayerFooterAvailability());
    public static final BooleanSetting MINIPLAYER_DRAG_CORNERS = new BooleanSetting("morphe_miniplayer_drag_corners", FALSE, true, new MiniplayerFooterAvailability());
    public static final BooleanSetting MINIPLAYER_CLASSIC_NEXT = new BooleanSetting("morphe_miniplayer_classic_next", TRUE, true, new MiniplayerClassicAvailability());
    public static final BooleanSetting MINIPLAYER_CLASSIC_CLOSE = new BooleanSetting("morphe_miniplayer_classic_close", TRUE, true, new MiniplayerClassicAvailability());
    public static final BooleanSetting MINIPLAYER_CLASSIC_PREVIOUS = new BooleanSetting("morphe_miniplayer_classic_previous", FALSE, true, new MiniplayerClassicAvailability());
    public static final EnumSetting<ClassicMiniplayerButtonPosition> MINIPLAYER_CLASSIC_PLAY_POSITION = new EnumSetting<>("morphe_miniplayer_classic_play_position", ClassicMiniplayerButtonPosition.FOOTER, true, new MiniplayerClassicAvailability());
    public static final EnumSetting<ClassicMiniplayerButtonPosition> MINIPLAYER_CLASSIC_CLOSE_POSITION = new EnumSetting<>("morphe_miniplayer_classic_close_position", ClassicMiniplayerButtonPosition.FOOTER, true, parentsAll(new MiniplayerClassicAvailability(), parent(MINIPLAYER_CLASSIC_CLOSE)));
    public static final EnumSetting<ClassicMiniplayerButtonPosition> MINIPLAYER_CLASSIC_NEXT_POSITION = new EnumSetting<>("morphe_miniplayer_classic_next_position", ClassicMiniplayerButtonPosition.FOOTER, true, parentsAll(new MiniplayerClassicAvailability(), parent(MINIPLAYER_CLASSIC_NEXT)));
    public static final EnumSetting<ClassicMiniplayerButtonPosition> MINIPLAYER_CLASSIC_PREVIOUS_POSITION = new EnumSetting<>("morphe_miniplayer_classic_previous_position", ClassicMiniplayerButtonPosition.BOTTOM_LEFT, true, parentsAll(new MiniplayerClassicAvailability(), parent(MINIPLAYER_CLASSIC_PREVIOUS)));
    public static final BooleanSetting MINIPLAYER_CLASSIC_PROGRESS = new BooleanSetting("morphe_miniplayer_classic_progress", TRUE, true, new MiniplayerClassicAvailability());
    public static final IntegerSetting MINIPLAYER_CLASSIC_OPACITY = new IntegerSetting("morphe_miniplayer_classic_opacity", 75, true, new MiniplayerClassicAvailability());
    public static final BooleanSetting MINIPLAYER_HIDE_TITLE = new BooleanSetting("morphe_miniplayer_hide_title", FALSE, true, new MiniplayerMinimalBar2Availability());
    public static final BooleanSetting MINIPLAYER_SWIPE_UP_EXPAND = new BooleanSetting("morphe_miniplayer_swipe_up_expand", FALSE, true, new MiniplayerMinimalBarAvailability());
    public static final BooleanSetting MINIPLAYER_DOCKED = new BooleanSetting("morphe_miniplayer_docked", FALSE, true, new MiniplayerMinimalBarAvailability());
    public static final BooleanSetting MINIPLAYER_GLASS = new BooleanSetting("morphe_miniplayer_glass", TRUE, true, new MiniplayerGlassAvailability());
    public static final BooleanSetting MINIPLAYER_TAB_GLASS = new BooleanSetting("morphe_miniplayer_tab_glass", FALSE, true, new GlassMenusAvailability());
    public static final BooleanSetting MINIPLAYER_HIDE_OVERLAY_BUTTONS = new BooleanSetting("morphe_miniplayer_hide_overlay_buttons", FALSE, true, new MiniplayerHideOverlayButtonsAvailability());
    public static final IntegerSetting MINIPLAYER_WIDTH_DIP = new IntegerSetting("morphe_miniplayer_width_dip", 192, true, new MiniplayerAnyModernAvailability());
    public static final IntegerSetting MINIPLAYER_OPACITY = new IntegerSetting("morphe_miniplayer_opacity", 100, true, new MiniplayerOverlayOpacityAvailability());

    // Niconico comments (Player)
    public static final BooleanSetting NICONICO_COMMENTS = new BooleanSetting("morphe_niconico_comments", FALSE, true);
    public static final BooleanSetting NICONICO_COMMENTS_SHOWN = new BooleanSetting("morphe_niconico_comments_shown", TRUE);
    public static final BooleanSetting NICONICO_COMMENTS_PIP = new BooleanSetting("morphe_niconico_comments_pip", TRUE, parent(NICONICO_COMMENTS));
    public static final IntegerSetting NICONICO_COMMENTS_FONT_SIZE = new IntegerSetting("morphe_niconico_comments_font_size", 20, parent(NICONICO_COMMENTS));
    public static final StringSetting NICONICO_COMMENTS_FONT_COLOR = new StringSetting("morphe_niconico_comments_font_color", "#FFFFFF", parent(NICONICO_COMMENTS));
    public static final IntegerSetting NICONICO_COMMENTS_OPACITY = new IntegerSetting("morphe_niconico_comments_opacity", 100, parent(NICONICO_COMMENTS));
    public static final IntegerSetting NICONICO_COMMENTS_TRAVEL_DURATION = new IntegerSetting("morphe_niconico_comments_travel_duration", 7, parent(NICONICO_COMMENTS));
    public static final IntegerSetting NICONICO_COMMENTS_DISPLAY_AREA = new IntegerSetting("morphe_niconico_comments_display_area", 100, parent(NICONICO_COMMENTS));
    public static final BooleanSetting NICONICO_COMMENTS_PORTRAIT = new BooleanSetting("morphe_niconico_comments_portrait", TRUE, parent(NICONICO_COMMENTS));
    public static final BooleanSetting NICONICO_COMMENTS_SEPARATE_PORTRAIT = new BooleanSetting("morphe_niconico_comments_separate_portrait", FALSE, parentsAll(NICONICO_COMMENTS, NICONICO_COMMENTS_PORTRAIT));
    public static final IntegerSetting NICONICO_COMMENTS_PORTRAIT_FONT_SIZE = new IntegerSetting("morphe_niconico_comments_portrait_font_size", 20, parentsAll(NICONICO_COMMENTS, NICONICO_COMMENTS_PORTRAIT, NICONICO_COMMENTS_SEPARATE_PORTRAIT));
    public static final IntegerSetting NICONICO_COMMENTS_PORTRAIT_TRAVEL_DURATION = new IntegerSetting("morphe_niconico_comments_portrait_travel_duration", 7, parentsAll(NICONICO_COMMENTS, NICONICO_COMMENTS_PORTRAIT, NICONICO_COMMENTS_SEPARATE_PORTRAIT));
    public static final IntegerSetting NICONICO_COMMENTS_PORTRAIT_DISPLAY_AREA = new IntegerSetting("morphe_niconico_comments_portrait_display_area", 100, parentsAll(NICONICO_COMMENTS, NICONICO_COMMENTS_PORTRAIT, NICONICO_COMMENTS_SEPARATE_PORTRAIT));
    public static final BooleanSetting NICONICO_COMMENTS_HIDE_CROWDED = new BooleanSetting("morphe_niconico_comments_hide_crowded", FALSE, parent(NICONICO_COMMENTS));
    public static final EnumSetting<CommentFilter> NICONICO_COMMENTS_FILTER = new EnumSetting<>("morphe_niconico_comments_filter", CommentFilter.ALL, parent(NICONICO_COMMENTS));
    /** Max comment length slider value that shows all comments. */
    public static final int NICONICO_COMMENTS_MAX_LENGTH_NO_LIMIT = 100;
    public static final IntegerSetting NICONICO_COMMENTS_MAX_LENGTH = new IntegerSetting("morphe_niconico_comments_max_length", NICONICO_COMMENTS_MAX_LENGTH_NO_LIMIT, parent(NICONICO_COMMENTS));
    public static final int NICONICO_COMMENTS_MAX_REFRESH_RATE_NO_LIMIT = 150;
    public static final IntegerSetting NICONICO_COMMENTS_MAX_REFRESH_RATE = new IntegerSetting("morphe_niconico_comments_max_refresh_rate", NICONICO_COMMENTS_MAX_REFRESH_RATE_NO_LIMIT, parent(NICONICO_COMMENTS));
    public static final BooleanSetting NICONICO_COMMENTS_TRANSLATE = new BooleanSetting("morphe_niconico_comments_translate", FALSE, parent(NICONICO_COMMENTS));
    public static final EnumSetting<TranslationStyle> NICONICO_COMMENTS_TRANSLATE_STYLE = new EnumSetting<>("morphe_niconico_comments_translate_style", TranslationStyle.TRANSLATED_ONLY, parentsAll(NICONICO_COMMENTS, NICONICO_COMMENTS_TRANSLATE));
    public static final StringSetting NICONICO_COMMENTS_TRANSLATE_TEXT_COLOR = new StringSetting("morphe_niconico_comments_translate_text_color", ChatTranslator.TEXT_COLOR_MESSAGE, parentsAll(NICONICO_COMMENTS, NICONICO_COMMENTS_TRANSLATE));
    public static final StringSetting NICONICO_COMMENTS_TRANSLATE_COLOR = new StringSetting("morphe_niconico_comments_translate_color", "#38BDF8", parentsAll(NICONICO_COMMENTS, NICONICO_COMMENTS_TRANSLATE));
    public static final BooleanSetting NICONICO_COMMENTS_LIVE_STREAMS = new BooleanSetting("morphe_niconico_comments_live_streams", TRUE, parent(NICONICO_COMMENTS));
    public static final BooleanSetting NICONICO_COMMENTS_LIVE_PREMIERES = new BooleanSetting("morphe_niconico_comments_live_premieres", TRUE, parent(NICONICO_COMMENTS));
    public static final BooleanSetting NICONICO_COMMENTS_ENDED_PREMIERES = new BooleanSetting("morphe_niconico_comments_ended_premieres", TRUE, parent(NICONICO_COMMENTS));
    public static final EnumSetting<TimedCommentsMode> NICONICO_COMMENTS_TIMED = new EnumSetting<>("morphe_niconico_comments_timed", TimedCommentsMode.WITHOUT_CHAT, parent(NICONICO_COMMENTS));

    // Overlay buttons (Player)
    public static final EnumSetting<ScaleButtonMode> FULLSCREEN_VIDEO_SCALE_BUTTON = new EnumSetting<>("morphe_fullscreen_video_scale_button_mode", ScaleButtonMode.OFF, true);
    public static final BooleanSetting FULLSCREEN_VIDEO_ALIGNMENT_BUTTON = new BooleanSetting("morphe_fullscreen_video_alignment_button", FALSE, true);
    public static final BooleanSetting COPY_VIDEO_LINK_BUTTON = new BooleanSetting("morphe_copy_video_link_button", FALSE, true);
    public static final BooleanSetting SHORTS_COPY_LINK_FLYOUT_BUTTON = new BooleanSetting("morphe_shorts_copy_link_flyout_button", TRUE);
    public static final BooleanSetting COPY_VIDEO_LINK_WITH_TIMESTAMP_BUTTON = new BooleanSetting("morphe_copy_video_link_with_timestamp_button", TRUE, true, parentsAny(COPY_VIDEO_LINK_BUTTON, SHORTS_COPY_LINK_FLYOUT_BUTTON));
    public static final BooleanSetting HIDE_AUTOPLAY_BUTTON = new BooleanSetting("morphe_hide_autoplay_button", FALSE, true);
    public static final BooleanSetting HIDE_CAPTIONS_BUTTON = new BooleanSetting("morphe_hide_captions_button", FALSE);
    public static final BooleanSetting HIDE_CAST_BUTTON = new BooleanSetting("morphe_hide_cast_button", FALSE, true);
    public static final BooleanSetting HIDE_COLLAPSE_BUTTON = new BooleanSetting("morphe_hide_collapse_button", FALSE, true);
    public static final BooleanSetting HIDE_FULLSCREEN_BUTTON = new BooleanSetting("morphe_hide_fullscreen_button", FALSE, true);
    public static final BooleanSetting HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND = new BooleanSetting("morphe_hide_player_control_buttons_background", FALSE, true);
    public static final IntegerSetting PLAYER_CONTROL_BUTTONS_BACKGROUND_OPACITY = new IntegerSetting("morphe_player_control_buttons_background_opacity", 30, true, parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND));
    public static final BooleanSetting GLASS_PLAYER_CONTROL_BUTTONS = new BooleanSetting("morphe_glass_player_control_buttons", FALSE, true, parentsAll(parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final BooleanSetting GLASS_PLAYER_CONTROLS_PLAYER_BUTTONS = new BooleanSetting("morphe_glass_player_controls_player_buttons", TRUE, true, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final BooleanSetting GLASS_PLAYER_CONTROLS_MINIPLAYER_BUTTONS = new BooleanSetting("morphe_glass_player_controls_miniplayer_buttons", TRUE, true, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final BooleanSetting GLASS_PLAYER_CONTROLS_QUICK_ACTIONS = new BooleanSetting("morphe_glass_player_controls_quick_actions", TRUE, true, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final BooleanSetting GLASS_PLAYER_CONTROLS_SKIP_BUTTONS = new BooleanSetting("morphe_glass_player_controls_skip_buttons", TRUE, true, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final BooleanSetting GLASS_PLAYER_CONTROLS_SWIPE_OVERLAY = new BooleanSetting("morphe_glass_player_controls_swipe_overlay", TRUE, true, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final BooleanSetting GLASS_PLAYER_CONTROLS_HEATMAP = new BooleanSetting("morphe_glass_player_controls_heatmap", TRUE, true, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final BooleanSetting GLASS_PLAYER_CONTROL_BUTTONS_EDGE = new BooleanSetting("morphe_glass_player_control_buttons_edge", TRUE, true, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    /** {@code none}, a color such as #3EA6FF, {@code custom} or {@code ambient}. */
    public static final StringSetting GLASS_PLAYER_CONTROL_BUTTONS_TINT = new StringSetting("morphe_glass_player_control_buttons_tint", "none", parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability()));
    public static final StringSetting GLASS_PLAYER_CONTROL_BUTTONS_TINT_CUSTOM_COLOR = new StringSetting("morphe_glass_player_control_buttons_tint_custom_color", "#3EA6FF", parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability(), () -> "custom".equals(Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT.get())));
    public static final IntegerSetting GLASS_PLAYER_CONTROL_BUTTONS_TINT_INTENSITY = new IntegerSetting("morphe_glass_player_control_buttons_tint_intensity", 30, parentsAll(parent(GLASS_PLAYER_CONTROL_BUTTONS), parentNot(HIDE_PLAYER_CONTROL_BUTTONS_BACKGROUND), new GlassMenusAvailability(), () -> !"none".equals(Settings.GLASS_PLAYER_CONTROL_BUTTONS_TINT.get())));
    // Liquid glass, drawn over the glass of the other settings.
    public static final BooleanSetting LIQUID_GLASS_DETACHED_SEARCH = new BooleanSetting("morphe_liquid_glass_detached_search", TRUE, parentsAll(GLASS_STYLE.availability(GlassStyle.LIQUID), parent(NAVIGATION_BAR_GLASS)));
    public static final BooleanSetting LIQUID_GLASS_HOLD_DRAG_TABS = new BooleanSetting("morphe_liquid_glass_hold_drag_tabs", TRUE, parentsAll(GLASS_STYLE.availability(GlassStyle.LIQUID), parent(NAVIGATION_BAR_GLASS)));
    public static final BooleanSetting PLAYER_TOP_BUTTONS_BACKGROUND = new BooleanSetting("morphe_player_top_buttons_background", FALSE);
    public static final BooleanSetting HIDE_PLAYER_PREVIOUS_NEXT_BUTTONS = new BooleanSetting("morphe_hide_player_previous_next_buttons", FALSE, true);
    public static final BooleanSetting HIDE_SETTINGS_BUTTON = new BooleanSetting("morphe_hide_settings_button", FALSE, true);
    public static final BooleanSetting LOOP_VIDEO_BUTTON = new BooleanSetting("morphe_loop_video_button", FALSE, true);
    public static final BooleanSetting DO_NOT_REMEMBER_LOOP_VIDEO = new BooleanSetting("morphe_do_not_remember_loop_video", FALSE, parent(LOOP_VIDEO_BUTTON));
    public static final BooleanSetting MUTE_VIDEO_BUTTON = new BooleanSetting("morphe_mute_video_button", FALSE, true);
    public static final BooleanSetting REPLAY_VIDEO_BUTTON = new BooleanSetting("morphe_replay_video_button", FALSE, true);
    public static final BooleanSetting REPLAY_VIDEO_SWIPE = new BooleanSetting("morphe_replay_video_swipe", FALSE);
    public static final IntegerSetting REPLAY_VIDEO_SECONDS = new IntegerSetting("morphe_replay_video_seconds", 4, parent(REPLAY_VIDEO_BUTTON));
    public static final IntegerSetting REPLAY_VIDEO_SLOW_SECONDS = new IntegerSetting("morphe_replay_video_slow_seconds", 3, parentsAny(REPLAY_VIDEO_BUTTON, REPLAY_VIDEO_SWIPE));
    public static final FloatSetting REPLAY_VIDEO_SPEED = new FloatSetting("morphe_replay_video_speed", 0.5f, parentsAny(REPLAY_VIDEO_BUTTON, REPLAY_VIDEO_SWIPE));
    public static final BooleanSetting PIP_OVERLAY_BUTTON = new BooleanSetting("morphe_pip_button_overlay", FALSE, true, new PipButtonPatchAvailability());
    public static final BooleanSetting PLAY_ALL_BUTTON = new BooleanSetting("morphe_play_all_button", FALSE, true);
    public static final EnumSetting<PlaylistIDPrefix> PLAY_ALL_BUTTON_TYPE = new EnumSetting<>("morphe_play_all_button_type", PlaylistIDPrefix.ALL_CONTENTS_WITH_TIME_DESCENDING,  parent(PLAY_ALL_BUTTON));
    public static final BooleanSetting PLAY_ALL_BUTTON_REVERSE = new BooleanSetting("morphe_play_all_button_reverse", FALSE, parentsAll(parent(PLAY_ALL_BUTTON), parentNot(REVERSE_PLAYLIST_AUTOPLAY)));
    public static final EnumSetting<SpeedButtonMode> PLAYBACK_SPEED_BUTTON = new EnumSetting<>("morphe_playback_speed_button", SpeedButtonMode.OFF, true);
    public static final StringSetting PLAYBACK_SPEED_BUTTON_CYCLE_SPEEDS = new StringSetting("morphe_playback_speed_button_cycle_speeds", "1.0\n1.5\n2.0", new CycleSpeedsAvailability());
    public static final IntegerSetting PLAYER_OVERLAY_OPACITY = new IntegerSetting("morphe_player_overlay_opacity", 100, true);
    public static final BooleanSetting PLAYLIST_PANEL_BUTTON = new BooleanSetting("morphe_playlist_panel_button", FALSE, true);
    public static final BooleanSetting RELOAD_VIDEO_BUTTON = new BooleanSetting("morphe_reload_video_button", FALSE, true);
    public static final BooleanSetting SLEEP_TIMER_BUTTON = new BooleanSetting("morphe_sleep_timer_button", FALSE, true);
    public static final BooleanSetting VIDEO_BOOKMARKS_BUTTON = new BooleanSetting("morphe_video_bookmarks_button", FALSE, true);
    public static final BooleanSetting VIDEO_BOOKMARKS_LIBRARY_BUTTON = new BooleanSetting("morphe_video_bookmarks_library_button", FALSE, true);
    public static final BooleanSetting VIDEO_DELAY_OVERLAY_BUTTON = new BooleanSetting("morphe_video_delay_button_overlay", FALSE, true);
    public static final EnumSetting<QualityButtonMode> VIDEO_QUALITY_BUTTON = new EnumSetting<>("morphe_video_quality_button", QualityButtonMode.OFF, true);
    public static final BooleanSetting SAVE_TO_WATCH_LATER_OVERLAY_BUTTON = new BooleanSetting("morphe_save_to_watch_later_button", FALSE, true);
    public static final BooleanSetting QUEUE_RESTORE = new BooleanSetting("morphe_queue_restore", FALSE, parentsAll(parent(SAVE_TO_WATCH_LATER_OVERLAY_BUTTON), new NotLocalQueueAvailability()));
    public static final BooleanSetting SWAP_SAVE_AND_QUEUE_ACTIONS = new BooleanSetting("morphe_swap_save_and_queue_actions", TRUE, true, parent(SAVE_TO_WATCH_LATER_OVERLAY_BUTTON));
    public static final BooleanSetting GHOST_PLAY_PLAYER_BUTTON = new BooleanSetting("morphe_ghost_play_player_button", TRUE, true, parent(GHOST_PLAY_ENABLED));
    public static final EnumSetting<GhostPlayPatch.PlayerButtonAction> GHOST_PLAY_PLAYER_BUTTON_ACTION = new EnumSetting<>("morphe_ghost_play_player_button_action", GhostPlayPatch.PlayerButtonAction.TOGGLE, parent(GHOST_PLAY_PLAYER_BUTTON));

    // Picture-in-picture actions (Player)
    public static final EnumSetting<PipAction> PIP_ACTION_LEFT = new EnumSetting<>("morphe_pip_action_left", PipAction.DEFAULT);
    public static final EnumSetting<PipAction> PIP_ACTION_CENTER = new EnumSetting<>("morphe_pip_action_center", PipAction.DEFAULT);
    public static final EnumSetting<PipAction> PIP_ACTION_RIGHT = new EnumSetting<>("morphe_pip_action_right", PipAction.DEFAULT);

    // Player flyout menu (Player)
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_ADDITIONAL_SETTINGS = new BooleanSetting("morphe_hide_player_flyout_additional_settings", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_AMBIENT_MODE = new BooleanSetting("morphe_hide_player_flyout_ambient_mode", FALSE, parentsAll(parentNot(DISABLE_AMBIENT_MODE_WHERE, DisableAmbientMode.ALWAYS), parentNot(HIDE_SETTINGS_BUTTON)));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_AUDIO_TRACK = new BooleanSetting("morphe_hide_player_flyout_audio_track", FALSE, new HideAudioTrackFlyoutMenuAvailability());
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_AUDIO_TRACK_FOOTER = new BooleanSetting("morphe_hide_player_flyout_audio_track_footer", FALSE, new HideAudioTrackFlyoutMenuFooterAvailability());
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_CAPTIONS = new BooleanSetting("morphe_hide_player_flyout_captions", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_CAPTIONS_FOOTER = new BooleanSetting("morphe_hide_player_flyout_captions_footer", FALSE, true, new HideCaptionsFlyoutMenuHeaderFooterAvailability());
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_CAPTIONS_HEADER = new BooleanSetting("morphe_hide_player_flyout_captions_header", FALSE, true, new HideCaptionsFlyoutMenuHeaderFooterAvailability());
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_HELP = new BooleanSetting("morphe_hide_player_flyout_help", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_LISTEN_WITH_YOUTUBE_MUSIC = new BooleanSetting("morphe_hide_player_flyout_listen_with_youtube_music", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_LOCK_SCREEN = new BooleanSetting("morphe_hide_player_flyout_lock_screen", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_LOOP_VIDEO = new BooleanSetting("morphe_hide_player_flyout_loop_video", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_ON_THE_GO = new BooleanSetting("morphe_hide_player_flyout_on_the_go", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_SLEEP_TIMER = new BooleanSetting("morphe_hide_player_flyout_sleep_timer", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_SPEED = new BooleanSetting("morphe_hide_player_flyout_speed", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_STABLE_VOLUME = new BooleanSetting("morphe_hide_player_flyout_stable_volume", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_QUALITY = new BooleanSetting("morphe_hide_player_flyout_quality", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_QUALITY_FOOTER = new BooleanSetting("morphe_hide_player_flyout_quality_footer", FALSE, true, new HideQualityFlyoutMenuHeaderFooterAvailability());
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_QUALITY_HEADER = new BooleanSetting("morphe_hide_player_flyout_quality_header", FALSE, true, new HideQualityFlyoutMenuHeaderFooterAvailability());
    public static final BooleanSetting HIDE_PLAYER_FLYOUT_WATCH_IN_VR = new BooleanSetting("morphe_hide_player_flyout_watch_in_vr", FALSE, parentNot(HIDE_SETTINGS_BUTTON));
    public static final BooleanSetting PIP_FLYOUT_BUTTON = new BooleanSetting("morphe_pip_button_flyout", FALSE, new PipButtonPatchAvailability());
    public static final BooleanSetting VIDEO_DELAY_FLYOUT_BUTTON = new BooleanSetting("morphe_video_delay_button_flyout", FALSE);
    public static final BooleanSetting VIDEO_EFFECT_FLYOUT_BUTTON = new BooleanSetting("morphe_video_effect_button_flyout", TRUE);

    // Video description (Player)
    public static final BooleanSetting HIDE_AI_GENERATED_VIDEO_SUMMARY_SECTION = new BooleanSetting("morphe_hide_ai_generated_video_summary_section", FALSE);
    public static final BooleanSetting HIDE_ASK_SECTION = new BooleanSetting("morphe_hide_ask_section", FALSE);
    public static final BooleanSetting HIDE_ATTRIBUTES_SECTION = new BooleanSetting("morphe_hide_attributes_section", FALSE);
    public static final BooleanSetting HIDE_CHAPTERS_SECTION = new BooleanSetting("morphe_hide_chapters_section", FALSE);
    public static final BooleanSetting HIDE_CORRECTIONS_SECTION = new BooleanSetting("morphe_hide_corrections_section", FALSE);
    public static final BooleanSetting HIDE_COURSE_PROGRESS_SECTION = new BooleanSetting("morphe_hide_course_progress_section", FALSE);
    public static final BooleanSetting HIDE_EXPLORE_SECTION = new BooleanSetting("morphe_hide_explore_section", FALSE);
    public static final BooleanSetting HIDE_EXPLORE_COURSE_SECTION = new BooleanSetting("morphe_hide_explore_course_section", FALSE, parentNot(HIDE_EXPLORE_SECTION));
    public static final BooleanSetting HIDE_EXPLORE_PODCAST_SECTION = new BooleanSetting("morphe_hide_explore_podcast_section", FALSE, parentNot(HIDE_EXPLORE_SECTION));
    public static final BooleanSetting HIDE_HASHTAG_SECTION = new BooleanSetting("morphe_hide_hashtag_section", FALSE);
    public static final BooleanSetting HIDE_HOW_THIS_WAS_MADE_SECTION = new BooleanSetting("morphe_hide_how_this_was_made_section", FALSE);
    public static final BooleanSetting HIDE_HYPE_POINTS = new BooleanSetting("morphe_hide_hype_points", FALSE);
    public static final BooleanSetting HIDE_INFO_CARDS_SECTION = new BooleanSetting("morphe_hide_info_cards_section", FALSE);
    public static final BooleanSetting HIDE_CHANNEL_LINKS_SECTION = new BooleanSetting("morphe_hide_channel_links_section", FALSE, parentNot(HIDE_INFO_CARDS_SECTION));
    public static final BooleanSetting HIDE_FEATURED_CHANNELS_SECTION = new BooleanSetting("morphe_hide_featured_channels_section", FALSE, parentNot(HIDE_INFO_CARDS_SECTION));
    public static final BooleanSetting HIDE_FEATURED_LINKS_SECTION = new BooleanSetting("morphe_hide_featured_links_section", FALSE, parentNot(HIDE_INFO_CARDS_SECTION));
    public static final BooleanSetting HIDE_FEATURED_PLAYLISTS_SECTION = new BooleanSetting("morphe_hide_featured_playlists_section", FALSE, parentNot(HIDE_INFO_CARDS_SECTION));
    public static final BooleanSetting HIDE_FEATURED_VIDEOS_SECTION = new BooleanSetting("morphe_hide_featured_videos_section", FALSE, parentNot(HIDE_INFO_CARDS_SECTION));
    public static final BooleanSetting HIDE_SUBSCRIBE_BUTTON = new BooleanSetting("morphe_hide_subscribe_button", FALSE, parentNot(HIDE_INFO_CARDS_SECTION));
    public static final BooleanSetting HIDE_KEY_CONCEPTS_SECTION = new BooleanSetting("morphe_hide_key_concepts_section", FALSE);
    public static final BooleanSetting HIDE_QUIZZES_SECTION = new BooleanSetting("morphe_hide_quizzes_section", FALSE);
    public static final BooleanSetting HIDE_SEARCH_INSIDE_THIS_VIDEO_SECTION = new BooleanSetting("morphe_hide_search_inside_this_video_section", FALSE);
    public static final BooleanSetting HIDE_TRANSCRIPT_SECTION = new BooleanSetting("morphe_hide_transcript_section", FALSE);
    public static final BooleanSetting HIDE_VIDEO_DETAILS_SECTION = new BooleanSetting("morphe_hide_video_details_section", FALSE);

    // Return YouTube Dislike
    // ReturnYoutubeDislike settings are declared in SharedYouTubeSettings, since they are shared with YouTube Music.
    public static final BooleanSetting RYD_HIDE_ACTION_BAR_COUNTS = new BooleanSetting("morphe_ryd_hide_action_bar_counts", FALSE, true, parent(RYD_ENABLED));
    public static final EnumSetting<FeedLikes> RYD_FEED_LIKES = new EnumSetting<>("morphe_ryd_feed_likes", FeedLikes.OFF, true, parent(RYD_ENABLED));
    public static final EnumSetting<FeedCountsPosition> RYD_FEED_COUNTS_POSITION = new EnumSetting<>("morphe_ryd_feed_counts_position", FeedCountsPosition.NEXT_TO_VIEW_COUNT, true, parentsAll(parent(RYD_ENABLED), parentNot(RYD_FEED_LIKES, FeedLikes.OFF)));

    // Seekbar
    public static final BooleanSetting DISABLE_PRECISE_SEEKING_GESTURE = new BooleanSetting("morphe_disable_precise_seeking_gesture", FALSE);
    public static final BooleanSetting EXPAND_LIVE_STREAM_DVR_DURATION = new BooleanSetting("morphe_expand_live_stream_dvr_duration", FALSE);
    public static final BooleanSetting FULLSCREEN_LARGE_SEEKBAR = new BooleanSetting("morphe_fullscreen_large_seekbar", FALSE);
    public static final BooleanSetting HIDE_SEEKBAR = new BooleanSetting("morphe_hide_seekbar", FALSE, true);
    public static final BooleanSetting HIDE_SEEKBAR_THUMBNAIL = new BooleanSetting("morphe_hide_seekbar_thumbnail", FALSE, true);
    public static final BooleanSetting HIDE_TIMESTAMP = new BooleanSetting("morphe_hide_timestamp", FALSE);
    public static final BooleanSetting LIVE_STREAM_DVR = new BooleanSetting("morphe_live_stream_dvr", FALSE);
    public static final BooleanSetting SEEKBAR_CUSTOM_COLOR = new BooleanSetting("morphe_seekbar_custom_color", FALSE, true);
    public static final EnumSetting<SeekbarColorPreset> SEEKBAR_COLOR_PRESET = new EnumSetting<>("morphe_seekbar_color_preset", SeekbarColorPreset.CUSTOM, true, parent(SEEKBAR_CUSTOM_COLOR));
    public static final StringSetting SEEKBAR_CUSTOM_COLOR_PRIMARY = new StringSetting("morphe_seekbar_custom_color_primary", "#FF0033", true, parentsAll(parent(SEEKBAR_CUSTOM_COLOR), SEEKBAR_COLOR_PRESET.availability(SeekbarColorPreset.CUSTOM)));
    public static final StringSetting SEEKBAR_CUSTOM_COLOR_ACCENT = new StringSetting("morphe_seekbar_custom_color_accent", "#FF2791", true, parentsAll(parent(SEEKBAR_CUSTOM_COLOR), SEEKBAR_COLOR_PRESET.availability(SeekbarColorPreset.CUSTOM)));
    public static final BooleanSetting SLIDE_TO_SEEK = new BooleanSetting("morphe_slide_to_seek", FALSE, true);
    public static final BooleanSetting TAP_TO_SEEK = new BooleanSetting("morphe_tap_to_seek", FALSE);
    public static final BooleanSetting THUMBNAIL_PREVIEW = new BooleanSetting("morphe_seekbar_thumbnail_preview", TRUE);
    public static final BooleanSetting CUSTOM_SEEKBAR_THUMB = new BooleanSetting("morphe_custom_seekbar_thumb", FALSE);
    public static final StringSetting CUSTOM_SEEKBAR_THUMB_FILE = new StringSetting("morphe_custom_seekbar_thumb_file", "", parent(CUSTOM_SEEKBAR_THUMB));
    public static final EnumSetting<ThumbScaleType> CUSTOM_SEEKBAR_THUMB_SCALE_TYPE = new EnumSetting<>("morphe_custom_seekbar_thumb_scale_type", ThumbScaleType.FIT_SEEKBAR, parent(CUSTOM_SEEKBAR_THUMB));
    public static final BooleanSetting CUSTOM_SEEKBAR_THUMB_SEPARATE_FULLSCREEN = new BooleanSetting("morphe_custom_seekbar_thumb_separate_fullscreen", FALSE, parent(CUSTOM_SEEKBAR_THUMB));
    public static final EnumSetting<ThumbScaleType> CUSTOM_SEEKBAR_THUMB_FULLSCREEN_SCALE_TYPE = new EnumSetting<>("morphe_custom_seekbar_thumb_fullscreen_scale_type", ThumbScaleType.ORIGINAL, parentsAll(CUSTOM_SEEKBAR_THUMB, CUSTOM_SEEKBAR_THUMB_SEPARATE_FULLSCREEN));

    // Shorts
    public static final BooleanSetting DISABLE_SHORTS_HORIZONTAL_SWIPING = new BooleanSetting("morphe_disable_shorts_horizontal_swiping", FALSE, true);
    public static final BooleanSetting DISABLE_SHORTS_VERTICAL_SWIPING = new BooleanSetting("morphe_disable_shorts_vertical_swiping", FALSE);
    public static final BooleanSetting DISABLE_SHORTS_RESUMING_ON_STARTUP = new BooleanSetting("morphe_disable_shorts_resuming_on_startup", FALSE);
    public static final BooleanSetting ENABLE_SHORTS_INCOGNITO_SCROLLING = new BooleanSetting("morphe_enable_shorts_incognito_scrolling", TRUE, true);
    public static final BooleanSetting DISABLE_SHORTS_BACKGROUND_PLAYBACK = new BooleanSetting("morphe_shorts_disable_background_playback", FALSE, true);
    public static final EnumSetting<ShortsPlayerType> SHORTS_PLAYER_TYPE = new EnumSetting<>("morphe_shorts_player_type", ShortsPlayerType.SHORTS_PLAYER);
    public static final EnumSetting<PlayerIcons.Style> SHORTS_ICON_STYLE = new EnumSetting<>("morphe_shorts_icon_style", PlayerIcons.Style.AUTO, true);
    // -2.0f is YouTube's "auto" entry and disables the Shorts override.
    public static final FloatSetting SHORTS_PLAYBACK_SPEED_DEFAULT = new FloatSetting("morphe_shorts_playback_speed_default", -2.0f);
    public static final BooleanSetting SHORTS_REMEMBER_PLAYBACK_SPEED = new BooleanSetting("morphe_shorts_remember_playback_speed", FALSE);
    public static final BooleanSetting SHORTS_PLAYBACK_SPEED_FLYOUT_BUTTON = new BooleanSetting("morphe_shorts_playback_speed_flyout_button", TRUE);
    public static final BooleanSetting SHORTS_SPEED_LOCK = new BooleanSetting("morphe_shorts_speed_lock", FALSE, true);
    public static final BooleanSetting HIDE_SHORTS_FLYOUT_AUDIO_TRACK = new BooleanSetting("morphe_hide_shorts_flyout_audio_track", FALSE, new HideAudioTrackFlyoutMenuAvailability());
    public static final BooleanSetting HIDE_SHORTS_FLYOUT_CAPTIONS = new BooleanSetting("morphe_hide_shorts_flyout_captions", FALSE);
    public static final BooleanSetting HIDE_SHORTS_CHANNEL = new BooleanSetting("morphe_hide_shorts_channel", FALSE);
    public static final BooleanSetting HIDE_SHORTS_HISTORY = new BooleanSetting("morphe_hide_shorts_history", FALSE);
    public static final BooleanSetting HIDE_SHORTS_HOME = new BooleanSetting("morphe_hide_shorts_home", FALSE);
    public static final BooleanSetting HIDE_SHORTS_LIVE_STREAMS = new BooleanSetting("morphe_hide_shorts_live_streams", FALSE);
    public static final BooleanSetting HIDE_SHORTS_NOTIFICATIONS = new BooleanSetting("morphe_hide_shorts_notifications", FALSE);
    public static final BooleanSetting HIDE_SHORTS_POSTS = new BooleanSetting("morphe_hide_shorts_posts", FALSE);
    public static final BooleanSetting HIDE_SHORTS_SEARCH = new BooleanSetting("morphe_hide_shorts_search", FALSE);
    public static final BooleanSetting HIDE_SHORTS_SUBSCRIPTIONS = new BooleanSetting("morphe_hide_shorts_subscriptions", FALSE);
    public static final BooleanSetting HIDE_SHORTS_VIDEO_DESCRIPTION = new BooleanSetting("morphe_hide_shorts_video_description", FALSE);
    public static final BooleanSetting SHORTS_AUTOPLAY = new BooleanSetting("morphe_shorts_autoplay", FALSE);
    public static final BooleanSetting SHORTS_AUTOPLAY_BACKGROUND = new BooleanSetting("morphe_shorts_autoplay_background", TRUE);
    public static final BooleanSetting SHORTS_AUTOPLAY_FLYOUT_BUTTON = new BooleanSetting("morphe_shorts_autoplay_flyout_button", TRUE);

    // Shorts player (Shorts)
    public static final BooleanSetting DISABLE_SHORTS_DOUBLE_TAP_TO_LIKE = new BooleanSetting("morphe_disable_shorts_double_tap_to_like", FALSE);
    public static final BooleanSetting HIDE_SHORTS_ACTION_BUTTON_LABELS = new BooleanSetting("morphe_hide_shorts_action_button_labels", FALSE, true);
    public static final BooleanSetting HIDE_SHORTS_AI_BUTTON = new BooleanSetting("morphe_hide_shorts_ai_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_AUTO_DUBBED_LABEL = new BooleanSetting("morphe_hide_shorts_auto_dubbed_label", FALSE);
    public static final BooleanSetting HIDE_SHORTS_CHANNEL_BAR = new BooleanSetting("morphe_hide_shorts_channel_bar", FALSE);
    public static final BooleanSetting HIDE_SHORTS_CHAT_BUTTON = new BooleanSetting("morphe_hide_shorts_chat_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_COMMENTS_BUTTON = new BooleanSetting("morphe_hide_shorts_comments_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_COMMISSION_LABEL = new BooleanSetting("morphe_hide_shorts_commission_label", FALSE);
    public static final BooleanSetting HIDE_SHORTS_EFFECT_BUTTON = new BooleanSetting("morphe_hide_shorts_effect_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_FULL_VIDEO_LINK_LABEL = new BooleanSetting("morphe_hide_shorts_full_video_link_label", FALSE);
    public static final BooleanSetting HIDE_SHORTS_GEMINI_BUTTON = new BooleanSetting("morphe_hide_shorts_gemini_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_GESTURE_HINTS = new BooleanSetting("morphe_hide_shorts_gesture_hints", FALSE, true);
    public static final BooleanSetting HIDE_SHORTS_GREEN_SCREEN_BUTTON = new BooleanSetting("morphe_hide_shorts_green_screen_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_HASHTAG_BUTTON = new BooleanSetting("morphe_hide_shorts_hashtag_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_HEADER = new BooleanSetting("morphe_hide_shorts_header", FALSE);
    public static final BooleanSetting HIDE_SHORTS_INFO_PANEL = new BooleanSetting("morphe_hide_shorts_info_panel", TRUE);
    public static final BooleanSetting HIDE_SHORTS_JOIN_BUTTON = new BooleanSetting("morphe_hide_shorts_join_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_LIKE_BUTTON = new BooleanSetting("morphe_hide_shorts_like_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_LIKE_FOUNTAIN = new BooleanSetting("morphe_hide_shorts_like_fountain", TRUE);
    public static final BooleanSetting HIDE_SHORTS_LOCATION_LABEL = new BooleanSetting("morphe_hide_shorts_location_label", FALSE);
    public static final BooleanSetting HIDE_SHORTS_NAVIGATION_BAR = new BooleanSetting("morphe_hide_shorts_navigation_bar", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final IntegerSetting SHORTS_SEEKBAR_POSITION = new IntegerSetting("morphe_shorts_seekbar_position_percent", 0);
    public static final IntegerSetting SHORTS_SEEKBAR_SIDE_MARGIN = new IntegerSetting("morphe_shorts_seekbar_side_margin", 0);
    public static final BooleanSetting SHORTS_LIKE_PHOTO_ENABLED = new BooleanSetting("morphe_shorts_like_photo_enabled", TRUE);
    public static final BooleanSetting SHORTS_LIKE_PHOTO_BIG_HEART = new BooleanSetting("morphe_shorts_like_photo_big_heart", TRUE, parent(SHORTS_LIKE_PHOTO_ENABLED));
    public static final BooleanSetting SHORTS_LIKE_PHOTO_HEART_SHAPE = new BooleanSetting("morphe_shorts_like_photo_heart_shape", TRUE, parent(SHORTS_LIKE_PHOTO_ENABLED));
    public static final IntegerSetting SHORTS_LIKE_PHOTO_SIZE = new IntegerSetting("morphe_shorts_like_photo_size", 112, parent(SHORTS_LIKE_PHOTO_ENABLED));
    public static final BooleanSetting SHORTS_LIKE_PHOTO_RIM = new BooleanSetting("morphe_shorts_like_photo_rim", FALSE, parentsAll(SHORTS_LIKE_PHOTO_ENABLED, SHORTS_LIKE_PHOTO_HEART_SHAPE));
    public static final BooleanSetting HIDE_SHORTS_NEW_LABEL = new BooleanSetting("morphe_hide_shorts_new_label", FALSE);
    public static final BooleanSetting HIDE_SHORTS_NEW_POSTS_BUTTON = new BooleanSetting("morphe_hide_shorts_new_posts_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_PAUSED_OVERLAY_BUTTONS = new BooleanSetting("morphe_hide_shorts_paused_overlay_buttons", FALSE);
    public static final BooleanSetting HIDE_SHORTS_PREVIEW_COMMENT = new BooleanSetting("morphe_hide_shorts_preview_comment", TRUE);
    public static final BooleanSetting HIDE_SHORTS_REMIX_BUTTON = new BooleanSetting("morphe_hide_shorts_remix_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_SAVE_BUTTON = new BooleanSetting("morphe_hide_shorts_save_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_SAVE_SOUND_BUTTON = new BooleanSetting("morphe_hide_shorts_save_sound_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_SEARCH_SUGGESTIONS = new BooleanSetting("morphe_hide_shorts_search_suggestions", TRUE);
    public static final BooleanSetting HIDE_SHORTS_SHARE_BUTTON = new BooleanSetting("morphe_hide_shorts_share_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_SHOP_BUTTON = new BooleanSetting("morphe_hide_shorts_shop_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_SOUND_BUTTON = new BooleanSetting("morphe_hide_shorts_sound_button", FALSE);
    public static final BooleanSetting HIDE_SHORTS_SOUND_METADATA_LABEL = new BooleanSetting("morphe_hide_shorts_sound_metadata_label", FALSE);
    public static final BooleanSetting HIDE_SHORTS_SUBSCRIBE_BUTTON = new BooleanSetting("morphe_hide_shorts_subscribe_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_SUPER_THANKS_BUTTON = new BooleanSetting("morphe_hide_shorts_super_thanks_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_TAGGED_PRODUCTS = new BooleanSetting("morphe_hide_shorts_tagged_products", TRUE);
    public static final BooleanSetting HIDE_SHORTS_TRENDING_LABEL = new BooleanSetting("morphe_hide_shorts_trending_label", FALSE);
    public static final BooleanSetting HIDE_SHORTS_UPCOMING_BUTTON = new BooleanSetting("morphe_hide_shorts_upcoming_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_USE_SOUND_BUTTON = new BooleanSetting("morphe_hide_shorts_use_sound_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_USE_TEMPLATE_BUTTON = new BooleanSetting("morphe_hide_shorts_use_template_button", TRUE);
    public static final BooleanSetting HIDE_SHORTS_VIDEO_TITLE = new BooleanSetting("morphe_hide_shorts_video_title", FALSE);
    public static final BooleanSetting SHORTS_CLEAR_SCREEN_BUTTON = new BooleanSetting("morphe_shorts_clear_screen_button", TRUE);
    public static final BooleanSetting SHORTS_DOWNLOAD_ACTION_BUTTON = new BooleanSetting("morphe_shorts_download_action_button", TRUE, new DownloadActionButtonAvailability());
    public static final BooleanSetting SHORTS_VIEW_COUNT = new BooleanSetting("morphe_shorts_view_count", FALSE);

    // SponsorBlock
    public static final BooleanSetting SB_ENABLED = new BooleanSetting("morphe_sb_enabled", TRUE);
    /** Do not use id setting directly. Instead, use {@link SponsorBlockSettings}. */
    public static final StringSetting SB_PRIVATE_USER_ID = new StringSetting("morphe_sb_private_user_id_Do_Not_Share", "", true, parentsAny(SB_ENABLED, DEARROW_VOTE_BUTTON));
    public static final IntegerSetting SB_CREATE_NEW_SEGMENT_STEP = new IntegerSetting("morphe_sb_create_new_segment_step", 150, parent(SB_ENABLED));
    public static final LongSetting SB_NEW_SEGMENT_PANEL_POSITION = new LongSetting("morphe_sb_new_segment_panel_position", 0L);
    public static final BooleanSetting SB_PLAYER_BUTTON = new BooleanSetting("morphe_sb_player_button", FALSE, true, parent(SB_ENABLED));
    public static final BooleanSetting SB_SQUARE_LAYOUT = new BooleanSetting("morphe_sb_square_layout", FALSE, parent(SB_ENABLED));
    public static final StringSetting SB_FULLSCREEN_PADDING = new StringSetting("sb_fullscreen_padding", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting SB_COMPACT_SKIP_BUTTON = new BooleanSetting("morphe_sb_compact_skip_button", FALSE, parent(SB_ENABLED));
    public static final BooleanSetting SB_AUTO_HIDE_SKIP_BUTTON = new BooleanSetting("morphe_sb_auto_hide_skip_button", TRUE, parent(SB_ENABLED));
    public static final EnumSetting<SponsorBlockDuration> SB_AUTO_HIDE_SKIP_BUTTON_DURATION = new EnumSetting<>("morphe_sb_auto_hide_skip_button_duration", SponsorBlockDuration.FOUR_SECONDS, parent(SB_ENABLED));
    public static final BooleanSetting SB_TOAST_ON_SKIP = new BooleanSetting("morphe_sb_toast_on_skip", TRUE, parent(SB_ENABLED));
    public static final EnumSetting<SponsorBlockDuration> SB_TOAST_ON_SKIP_DURATION = new EnumSetting<>("morphe_sb_toast_on_skip_duration", SponsorBlockDuration.FOUR_SECONDS, parentsAll(SB_ENABLED, SB_TOAST_ON_SKIP));
    public static final BooleanSetting SB_OFFLINE_SEGMENTS = new BooleanSetting("morphe_sb_offline_segments", TRUE, parent(SB_ENABLED));
    public static final BooleanSetting SB_TOAST_ON_CONNECTION_ERROR = new BooleanSetting("morphe_sb_toast_on_connection_error", TRUE, parent(SB_ENABLED));
    public static final BooleanSetting SB_TRACK_SKIP_COUNT = new BooleanSetting("morphe_sb_track_skip_count", TRUE, parent(SB_ENABLED));
    public static final FloatSetting SB_SEGMENT_MIN_DURATION = new FloatSetting("morphe_sb_min_segment_duration", 0F, parent(SB_ENABLED));
    public static final BooleanSetting SB_VIDEO_LENGTH_WITHOUT_SEGMENTS = new BooleanSetting("morphe_sb_video_length_without_segments", FALSE, parent(SB_ENABLED));
    public static final EnumSetting<ChaptersMode> SB_CHAPTERS = new EnumSetting<>("morphe_sb_chapters", ChaptersMode.PREFER_ORIGINAL, parent(SB_ENABLED));
    public static final StringSetting SB_API_URL = new StringSetting("morphe_sb_api_url", "https://sponsor.ajay.app", parent(SB_ENABLED));
    public static final BooleanSetting SB_USER_IS_VIP = new BooleanSetting("morphe_sb_user_is_vip", FALSE);
    public static final IntegerSetting SB_LOCAL_TIME_SAVED_NUMBER_SEGMENTS = new IntegerSetting("morphe_sb_local_time_saved_number_segments", 0, parent(SB_ENABLED));
    public static final LongSetting SB_LOCAL_TIME_SAVED_MILLISECONDS = new LongSetting("morphe_sb_local_time_saved_milliseconds", 0L, parent(SB_ENABLED));
    public static final StringSetting SB_UPVOTED_SEGMENTS = new StringSetting("morphe_sb_upvoted_segments", "", false, ImportExport.EXCLUDE);
    public static final StringSetting SB_DOWNVOTED_SEGMENTS = new StringSetting("morphe_sb_downvoted_segments", "", false, ImportExport.EXCLUDE);
    public static final LongSetting SB_LAST_VIP_CHECK = new LongSetting("morphe_sb_last_vip_check", 0L, false, ImportExport.EXCLUDE);
    public static final BooleanSetting SB_HIDE_EXPORT_WARNING = new BooleanSetting("morphe_sb_hide_export_warning", FALSE, false, ImportExport.EXCLUDE);
    public static final BooleanSetting SB_SEEN_GUIDELINES = new BooleanSetting("morphe_sb_seen_guidelines", FALSE, false, ImportExport.EXCLUDE);
    public static final StringSetting SB_CHANNEL_WHITELIST = new StringSetting("morphe_sb_channel_whitelist", "", false, parent(SB_ENABLED));
    public static final BooleanSetting SB_TOAST_ON_WHITELISTED_CHANNEL = new BooleanSetting("morphe_sb_toast_on_whitelisted_channel", FALSE, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_SPONSOR = new StringSetting("morphe_sb_sponsor", SKIP_AUTOMATICALLY_ONCE.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_SPONSOR_COLOR = new StringSetting("morphe_sb_sponsor_color", "#CC00D400");
    public static final StringSetting SB_CATEGORY_SELF_PROMO = new StringSetting("morphe_sb_selfpromo", MANUAL_SKIP.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_SELF_PROMO_COLOR = new StringSetting("morphe_sb_selfpromo_color", "#CCFFFF00");
    public static final StringSetting SB_CATEGORY_INTERACTION = new StringSetting("morphe_sb_interaction", MANUAL_SKIP.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_INTERACTION_COLOR = new StringSetting("morphe_sb_interaction_color", "#CCCC00FF");
    public static final StringSetting SB_CATEGORY_HIGHLIGHT = new StringSetting("morphe_sb_highlight", MANUAL_SKIP.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_HIGHLIGHT_COLOR = new StringSetting("morphe_sb_highlight_color", "#CCFF1684");
    public static final StringSetting SB_CATEGORY_HOOK = new StringSetting("morphe_sb_hook", IGNORE.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_HOOK_COLOR = new StringSetting("morphe_sb_hook_color", "#CC395699");
    public static final StringSetting SB_CATEGORY_INTRO = new StringSetting("morphe_sb_intro", MANUAL_SKIP.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_INTRO_COLOR = new StringSetting("morphe_sb_intro_color", "#CC00FFFF");
    public static final StringSetting SB_CATEGORY_OUTRO = new StringSetting("morphe_sb_outro", MANUAL_SKIP.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_OUTRO_COLOR = new StringSetting("morphe_sb_outro_color", "#CC0202ED");
    public static final StringSetting SB_CATEGORY_PREVIEW = new StringSetting("morphe_sb_preview", IGNORE.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_PREVIEW_COLOR = new StringSetting("morphe_sb_preview_color", "#CC008FD6");
    public static final StringSetting SB_CATEGORY_FILLER = new StringSetting("morphe_sb_filler", IGNORE.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_FILLER_COLOR = new StringSetting("morphe_sb_filler_color", "#CC7300FF");
    public static final StringSetting SB_CATEGORY_MUSIC_OFFTOPIC = new StringSetting("morphe_sb_music_offtopic", MANUAL_SKIP.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_MUSIC_OFFTOPIC_COLOR = new StringSetting("morphe_sb_music_offtopic_color", "#CCFF9900");
    // Dummy setting. Category is not exposed in the UI nor does it ever change.
    public static final StringSetting SB_CATEGORY_UNSUBMITTED = new StringSetting("morphe_sb_unsubmitted", SKIP_AUTOMATICALLY.morpheKeyValue, false, ImportExport.EXCLUDE);
    public static final StringSetting SB_CATEGORY_UNSUBMITTED_COLOR = new StringSetting("morphe_sb_unsubmitted_color", "#FFFFFFFF", false, ImportExport.EXCLUDE);

    // Swipe controls
    public static final BooleanSetting SWIPE_CHANGE_VIDEO = new BooleanSetting("morphe_swipe_change_video", FALSE, true);
    public static final EnumSetting<SwipeZoneAction> SWIPE_LEFT_ZONE = new EnumSetting<>("morphe_swipe_left_zone", SwipeZoneAction.OFF, true);
    public static final EnumSetting<SwipeZoneAction> SWIPE_RIGHT_ZONE = new EnumSetting<>("morphe_swipe_right_zone", SwipeZoneAction.OFF, true);
    public static final EnumSetting<SwipeZoneAction> SWIPE_TOP_ZONE = new EnumSetting<>("morphe_swipe_top_zone", SwipeZoneAction.OFF, true);
    public static final BooleanSetting SWIPE_SEEK = new BooleanSetting("morphe_swipe_seek", FALSE, true);
    public static final IntegerSetting SWIPE_SEEK_SENSITIVITY = new IntegerSetting("morphe_swipe_seek_sensitivity", 100, true, parent(SWIPE_SEEK));
    public static final BooleanSetting SWIPE_IGNORE_WHEN_LOCKED = new BooleanSetting("morphe_swipe_ignore_when_locked", FALSE, true, new AnySwipeZoneAvailability());
    public static final BooleanSetting SWIPE_PRESS_TO_ENGAGE = new BooleanSetting("morphe_swipe_press_to_engage", FALSE, true, new AnySwipeZoneAvailability());
    public static final BooleanSetting SWIPE_HAPTIC_FEEDBACK = new BooleanSetting("morphe_swipe_haptic_feedback", TRUE, true, parentsAll(new AnySwipeZoneAvailability(), parent(SWIPE_PRESS_TO_ENGAGE)));
    public static final IntegerSetting SWIPE_MAGNITUDE_THRESHOLD = new IntegerSetting("morphe_swipe_threshold", 30, true, new AnySwipeZoneAvailability());
    public static final IntegerSetting SWIPE_VOLUME_DISTANCE = new IntegerSetting("morphe_swipe_volume_distance", 10, true, new SwipeActionAvailability(SwipeZoneAction.VOLUME));
    public static final EnumSetting<SwipeVolumeSteps> SWIPE_VOLUME_STEPS = new EnumSetting<>("morphe_swipe_volume_steps", SwipeVolumeSteps.DEVICE_DEFAULT, true, new SwipeActionAvailability(SwipeZoneAction.VOLUME));
    public static final BooleanSetting VOLUME_BOOST = new BooleanSetting("morphe_volume_boost", FALSE, new SwipeActionAvailability(SwipeZoneAction.VOLUME));
    public static final IntegerSetting SWIPE_BRIGHTNESS_SENSITIVITY = new IntegerSetting("morphe_swipe_brightness_sensitivity", 1, true, new SwipeActionAvailability(SwipeZoneAction.BRIGHTNESS));
    public static final IntegerSetting SWIPE_SPEED_SENSITIVITY = new IntegerSetting("morphe_swipe_speed_sensitivity", 10, true, new SwipeActionAvailability(SwipeZoneAction.SPEED));
    public static final EnumSetting<SwipeSpeedStep> SWIPE_SPEED_STEP = new EnumSetting<>("morphe_swipe_speed_step", SwipeSpeedStep.STEP_005, true, new SwipeActionAvailability(SwipeZoneAction.SPEED));
    public static final IntegerSetting SWIPE_SPEED_ZONE_HEIGHT = new IntegerSetting("morphe_swipe_speed_zone_height", 30, true, new TopSwipeZoneAvailability());
    public static final EnumSetting<SwipeOverlayStyle> SWIPE_OVERLAY_STYLE = new EnumSetting<>("morphe_swipe_overlay_style", SwipeOverlayStyle.HORIZONTAL, true, new AnySwipeZoneAvailability());
    public static final IntegerSetting SWIPE_OVERLAY_TEXT_SIZE = new IntegerSetting("morphe_swipe_text_overlay_size", 14, true, new AnySwipeZoneAvailability());
    public static final IntegerSetting SWIPE_OVERLAY_OPACITY = new IntegerSetting("morphe_swipe_overlay_background_opacity", 60, true, new AnySwipeZoneAvailability());
    public static final StringSetting SWIPE_OVERLAY_BRIGHTNESS_COLOR = new StringSetting("morphe_swipe_overlay_progress_brightness_color", "#BFFFD54F", true, new SwipeActionAvailability(SwipeZoneAction.BRIGHTNESS));
    public static final StringSetting SWIPE_OVERLAY_VOLUME_COLOR = new StringSetting("morphe_swipe_overlay_progress_volume_color", "#BF4FC3F7", true, new SwipeActionAvailability(SwipeZoneAction.VOLUME));
    public static final StringSetting SWIPE_OVERLAY_SPEED_COLOR = new StringSetting("morphe_swipe_overlay_progress_speed_color", "#BFB388FF", true, new SwipeActionAvailability(SwipeZoneAction.SPEED));
    public static final LongSetting SWIPE_OVERLAY_TIMEOUT = new LongSetting("morphe_swipe_overlay_timeout", 500L, true, new AnySwipeZoneAvailability());
    public static final BooleanSetting SWIPE_SAVE_AND_RESTORE_BRIGHTNESS = new BooleanSetting("morphe_swipe_save_and_restore_brightness", TRUE, true, new SwipeActionAvailability(SwipeZoneAction.BRIGHTNESS));
    public static final FloatSetting SWIPE_BRIGHTNESS_VALUE = new FloatSetting("morphe_swipe_brightness_value", -1f);
    public static final BooleanSetting SWIPE_LOWEST_VALUE_ENABLE_AUTO_BRIGHTNESS = new BooleanSetting("morphe_swipe_lowest_value_enable_auto_brightness", FALSE, true, new SwipeActionAvailability(SwipeZoneAction.BRIGHTNESS));
    public static final IntegerSetting SWIPE_ZONE_WIDTH = new IntegerSetting("morphe_swipe_zone_width", 37, true, new SideSwipeZonesAvailability());

    // Video
    public static final EnumSetting<PlaybackBufferSize> PLAYBACK_BUFFER_SIZE = new EnumSetting<>("morphe_playback_buffer_size", PlaybackBufferSize.DEFAULT, true);
    public static final IntegerSetting VIDEO_DELAY = new IntegerSetting("morphe_video_delay", 0);
    public static final BooleanSetting VIDEO_DELAY_BLUETOOTH_ONLY = new BooleanSetting("morphe_video_delay_bluetooth_only", TRUE);
    public static final EnumSetting<HdrVideo> HDR_VIDEO = new EnumSetting<>("morphe_hdr_video", HdrVideo.DEFAULT, true, "morphe_hdr_video_user_dialog_message");
    public static final EnumSetting<VideoCodec> VIDEO_CODEC = new EnumSetting<>("morphe_video_codec", DisableVideoCodecsPatch.getDefaultVideoCodec(), true, "morphe_video_codec_user_dialog_message");
    public static final BooleanSetting REMEMBER_LIVE_STREAM_POSITION = new BooleanSetting("morphe_remember_live_stream_position", FALSE, "morphe_remember_live_stream_position_user_dialog_message");
    public static final StringSetting REMEMBER_LIVE_STREAM_POSITION_TIMES = new StringSetting("morphe_remember_live_stream_position_times", "", false, ImportExport.EXCLUDE);
    public static final EnumSetting<VideoScaleMode> FULLSCREEN_VIDEO_SCALE = new EnumSetting<>("morphe_fullscreen_video_scale", VideoScaleMode.DEFAULT);
    public static final EnumSetting<VideoVerticalAlignment> FULLSCREEN_VIDEO_ALIGNMENT = new EnumSetting<>("morphe_fullscreen_video_alignment", VideoVerticalAlignment.CENTER, new VideoAlignmentAvailability());
    public static final IntegerSetting FULLSCREEN_VIDEO_ALIGNMENT_OFFSET = new IntegerSetting("morphe_fullscreen_video_alignment_offset", 0, new AutomaticAlignmentAvailability());
    public static final BooleanSetting FULLSCREEN_VIDEO_ALIGNMENT_OFFSET_HINT_SHOWN = new BooleanSetting("morphe_fullscreen_video_alignment_offset_hint_shown", FALSE, false, ImportExport.EXCLUDE);

    // Playback speed (Video)
    public static final FloatSetting SPEED_TAP_AND_HOLD = new FloatSetting("morphe_speed_tap_and_hold", 2.0f, true);
    public static final BooleanSetting REMEMBER_PLAYBACK_SPEED_LAST_SELECTED = new BooleanSetting("morphe_remember_playback_speed_last_selected", FALSE);
    public static final BooleanSetting REMEMBER_PLAYBACK_SPEED_LAST_SELECTED_TOAST = new BooleanSetting("morphe_remember_playback_speed_last_selected_toast", TRUE, false, parent(REMEMBER_PLAYBACK_SPEED_LAST_SELECTED));
    public static final FloatSetting PLAYBACK_SPEED_DEFAULT = new FloatSetting("morphe_playback_speed_default", -2.0f);
    public static final FloatSetting PLAYBACK_AUDIO_PITCH_DEFAULT = new FloatSetting("morphe_playback_audio_pitch_default", -2.0f);
    public static final BooleanSetting CUSTOM_SPEED_MENU = new BooleanSetting("morphe_custom_speed_menu", TRUE);
    public static final BooleanSetting DISABLE_PLAYBACK_SPEED_MUSIC = new BooleanSetting("morphe_disable_playback_speed_music", FALSE, true);
    public static final StringSetting PLAYBACK_SPEED_CHANNEL_WHITELIST = new StringSetting("morphe_playback_speed_channel_whitelist", "");
    public static final BooleanSetting ENABLE_PLAYBACK_AUDIO_PITCH = new BooleanSetting("morphe_enable_playback_audio_pitch_controls", FALSE, parent(CUSTOM_SPEED_MENU));
    public static final BooleanSetting PLAYBACK_AUDIO_TIME_STRETCHING = new BooleanSetting("morphe_playback_audio_time_stretching", FALSE, parentsAll(CUSTOM_SPEED_MENU, ENABLE_PLAYBACK_AUDIO_PITCH));
    public static final BooleanSetting RESTORE_OLD_SPEED_MENU = new BooleanSetting("morphe_restore_old_speed_menu", FALSE, parent(CUSTOM_SPEED_MENU));
    public static final StringSetting CUSTOM_PLAYBACK_SPEEDS = new StringSetting("morphe_custom_playback_speeds", "0.25\n0.5\n0.75\n1.0\n1.25\n1.5\n1.75\n2.0\n2.5\n3.0\n4.0\n5.0\n6.0\n7.0\n8.0", true);
    public static final BooleanSetting SHOW_REMAINING_TIME = new BooleanSetting("morphe_show_remaining_time", FALSE);

    // Video quality (Video)
    public static final BooleanSetting ADVANCED_VIDEO_QUALITY_MENU = new BooleanSetting("morphe_advanced_video_quality_menu", TRUE);
    public static final BooleanSetting HIDE_PREMIUM_VIDEO_QUALITY = new BooleanSetting("morphe_hide_premium_video_quality", TRUE, true);
    public static final IntegerSetting SHORTS_QUALITY_DEFAULT_WIFI = new IntegerSetting("morphe_shorts_quality_default_wifi", -2, true);
    public static final IntegerSetting SHORTS_QUALITY_DEFAULT_MOBILE = new IntegerSetting("morphe_shorts_quality_default_mobile", -2, true);
    public static final BooleanSetting REMEMBER_SHORTS_QUALITY_LAST_SELECTED = new BooleanSetting("morphe_remember_shorts_quality_last_selected", FALSE);
    public static final BooleanSetting REMEMBER_VIDEO_QUALITY_LAST_SELECTED_TOAST = new BooleanSetting("morphe_remember_video_quality_last_selected_toast", TRUE, false, parentsAny(REMEMBER_VIDEO_QUALITY_LAST_SELECTED, REMEMBER_SHORTS_QUALITY_LAST_SELECTED));

    // Keyboard shortcuts.
    public static final BooleanSetting KEYBOARD_SHORTCUTS = new BooleanSetting("morphe_keyboard_shortcuts", FALSE);
    public static final BooleanSetting KEYBOARD_SHORTCUT_PLAY_PAUSE = new BooleanSetting("morphe_keyboard_shortcut_play_pause", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_HOLD_SPEED = new BooleanSetting("morphe_keyboard_shortcut_hold_speed", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_SEEK = new BooleanSetting("morphe_keyboard_shortcut_seek", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final EnumSetting<SeekLength> KEYBOARD_SHORTCUT_SEEK_LENGTH = new EnumSetting<>("morphe_keyboard_shortcut_seek_length", SeekLength.SECONDS_10, parent(KEYBOARD_SHORTCUT_SEEK));
    public static final BooleanSetting KEYBOARD_SHORTCUT_SPEED = new BooleanSetting("morphe_keyboard_shortcut_speed", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_STEP = new BooleanSetting("morphe_keyboard_shortcut_step", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_START_END = new BooleanSetting("morphe_keyboard_shortcut_start_end", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_PERCENTAGE = new BooleanSetting("morphe_keyboard_shortcut_percentage", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_VOLUME = new BooleanSetting("morphe_keyboard_shortcut_volume", FALSE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_MUTE = new BooleanSetting("morphe_keyboard_shortcut_mute", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_FULLSCREEN = new BooleanSetting("morphe_keyboard_shortcut_fullscreen", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_MINIPLAYER = new BooleanSetting("morphe_keyboard_shortcut_miniplayer", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_NEXT_PREVIOUS = new BooleanSetting("morphe_keyboard_shortcut_next_previous", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_SEARCH = new BooleanSetting("morphe_keyboard_shortcut_search", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUT_REFRESH = new BooleanSetting("morphe_keyboard_shortcut_refresh", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUTS_SHOW_LIST = new BooleanSetting("morphe_keyboard_shortcuts_show_list", TRUE, parent(KEYBOARD_SHORTCUTS));
    public static final BooleanSetting KEYBOARD_SHORTCUTS_HIDE_CONTROLS = new BooleanSetting("morphe_keyboard_shortcuts_hide_controls", FALSE, parent(KEYBOARD_SHORTCUTS));

    // Voice over translation (Video)
    public static final BooleanSetting VOT_ENABLED = new BooleanSetting("morphe_vot_enabled", FALSE, true);
    public static final BooleanSetting VOT_SESSION_ENABLED = new BooleanSetting("morphe_vot_session_enabled", FALSE);
    public static final StringSetting VOT_CAPTION_LANGUAGE = new StringSetting("morphe_vot_caption_language", "app", parent(VOT_ENABLED));
    public static final StringSetting VOT_TTS_VOICE_TYPE = new StringSetting("morphe_vot_tts_voice_type", "auto", parent(VOT_ENABLED));
    public static final IntegerSetting VOT_ORIGINAL_AUDIO_VOLUME = new IntegerSetting("morphe_vot_original_audio_volume", 50, parent(VOT_ENABLED));
    public static final IntegerSetting VOT_TRANSLATION_VOLUME = new IntegerSetting("morphe_vot_translation_volume", 100, parent(VOT_ENABLED));
    public static final IntegerSetting VOT_MAX_SPEECH_RATE = new IntegerSetting("morphe_vot_max_speech_rate", 15, parent(VOT_ENABLED));
    public static final StringSetting VOT_TRANSLATION_SERVICE = new StringSetting("morphe_vot_translation_service", "google", parent(VOT_ENABLED));
    public static final StringSetting VOT_OPENROUTER_API_KEY = new StringSetting("morphe_vot_openrouter_api_key", "", ImportExport.INCLUDE_SENSITIVE, new OpenRouterServiceAvailability());
    public static final StringSetting VOT_OPENROUTER_MODEL = new StringSetting("morphe_vot_openrouter_model", "mistralai/mistral-nemo", new OpenRouterServiceAvailability());
    public static final StringSetting VOT_MYMEMORY_EMAIL = new StringSetting("morphe_vot_mymemory_email", "", new MyMemoryServiceAvailability());
    public static final BooleanSetting VOT_USE_NATIVE_TTS = new BooleanSetting("morphe_vot_use_native_tts", FALSE, parent(VOT_ENABLED));
    public static final EnumSetting<YandexVoice> VOT_YANDEX_VOICE = new EnumSetting<>("morphe_vot_yandex_voice", YandexVoice.OFF, parent(VOT_ENABLED));
    public static final BooleanSetting VOT_YANDEX_FALLBACK = new BooleanSetting("morphe_vot_yandex_fallback", TRUE, parentsAll(parent(VOT_ENABLED), parentNot(VOT_YANDEX_VOICE, YandexVoice.OFF)));
    public static final StringSetting VOT_YANDEX_SOURCE_LANGUAGE = new StringSetting("morphe_vot_yandex_source_language", YandexTranslationJob.LANGUAGE_AUTO, parentsAll(parent(VOT_ENABLED), parentNot(VOT_YANDEX_VOICE, YandexVoice.OFF)));
    public static final EnumSetting<YandexServer> VOT_YANDEX_SERVER = new EnumSetting<>("morphe_vot_yandex_server", YandexServer.DIRECT, false, "morphe_vot_yandex_server_user_dialog_message", parent(VOT_ENABLED));
    public static final StringSetting VOT_YANDEX_CUSTOM_SERVER = new StringSetting("morphe_vot_yandex_custom_server", "", parentsAll(parent(VOT_ENABLED), VOT_YANDEX_SERVER.availability(YandexServer.CUSTOM)));
    public static final StringSetting VOT_YANDEX_TOKEN = new StringSetting("morphe_vot_yandex_token", "", false, ImportExport.INCLUDE_SENSITIVE);
    public static final LongSetting VOT_YANDEX_TOKEN_EXPIRY = new LongSetting("morphe_vot_yandex_token_expiry", 0L);
    public static final StringSetting VOT_YANDEX_ACCOUNT_NAME = new StringSetting("morphe_vot_yandex_account_name", "");
    public static final BooleanSetting VOT_SHOW_HTTP_ERROR_DIALOG = new BooleanSetting("morphe_vot_show_http_error_dialog", TRUE);

    // Migration
    private static final BooleanSetting SHORTS_FLYOUT_SETTINGS_MIGRATED = new BooleanSetting("morphe_shorts_flyout_settings_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting DOWNLOAD_BUTTON_OVERRIDE_MIGRATED = new BooleanSetting("morphe_download_button_override_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting TOOLBAR_CAST_BUTTON_MIGRATED = new BooleanSetting("morphe_toolbar_cast_button_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting COMMENTS_VISIT_THE_COMMUNITY_MIGRATED = new BooleanSetting("morphe_comments_visit_the_community_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting AUTO_CAPTIONS_ALWAYS_SHOW_RESET = new BooleanSetting("morphe_auto_captions_always_show_reset", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting LIVE_CHAT_BUTTONS_MIGRATED = new BooleanSetting("morphe_live_chat_buttons_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting ENHANCED_AMBIENT_MODE_DEFAULTS_MIGRATED = new BooleanSetting("morphe_enhanced_ambient_mode_defaults_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting ENHANCED_AMBIENT_MODE_PLACEMENT_MIGRATED = new BooleanSetting("morphe_enhanced_ambient_mode_placement_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting REPLAY_VIDEO_SWIPE_WITHOUT_BUTTON_MIGRATED = new BooleanSetting("morphe_replay_video_swipe_without_button_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting DEPRECATED_LIQUID_GLASS = new BooleanSetting("morphe_liquid_glass", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_STATUS_BAR = new BooleanSetting("morphe_hide_status_bar", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_STATUS_BAR_TABLETOP = new BooleanSetting("morphe_hide_status_bar_tabletop", FALSE);
    private static final BooleanSetting DEPRECATED_DISABLE_HDR_VIDEO = new BooleanSetting("morphe_disable_hdr_video", FALSE);
    private static final BooleanSetting DEPRECATED_FORCE_HDR_VIDEO = new BooleanSetting("morphe_force_hdr_video", FALSE);
    private static final BooleanSetting DEPRECATED_DISABLE_AMBIENT_MODE = new BooleanSetting("morphe_disable_ambient_mode", FALSE);
    private static final BooleanSetting DEPRECATED_DISABLE_FULLSCREEN_AMBIENT_MODE = new BooleanSetting("morphe_disable_fullscreen_ambient_mode", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_ACCOUNT_PICTURE = new BooleanSetting("morphe_hide_account_picture", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_ACCOUNT_PICTURE_AS_LIBRARY = new BooleanSetting("morphe_hide_account_picture_as_library", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_SUBSCRIBED_CHANNELS_BAR = new BooleanSetting("morphe_hide_subscribed_channels_bar", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_SUBSCRIBED_CHANNELS_BAR_NAMES = new BooleanSetting("morphe_hide_subscribed_channels_bar_names", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_POST_LIKE_DISLIKE_BUTTONS = new BooleanSetting("morphe_hide_post_like_dislike_buttons", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_POST_DISLIKE_BUTTON = new BooleanSetting("morphe_hide_post_dislike_button", FALSE);
    private static final BooleanSetting DEPRECATED_RYD_FEED_LIKE_COUNT = new BooleanSetting("morphe_ryd_feed_like_count", FALSE);
    private static final BooleanSetting DEPRECATED_RYD_FEED_LIKE_RATIO = new BooleanSetting("morphe_ryd_feed_like_ratio", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_SETTINGS_BUTTON = new BooleanSetting("morphe_show_settings_button", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_SETTINGS_BUTTON_TYPE = new BooleanSetting("morphe_show_settings_button_type", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON = new BooleanSetting("morphe_show_toolbar_settings_button", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_TYPE = new BooleanSetting("morphe_show_toolbar_settings_button_type", FALSE);
    private static final BooleanSetting DEPRECATED_PLAYBACK_SPEED_DIALOG_BUTTON = new BooleanSetting("morphe_playback_speed_dialog_button", FALSE);
    private static final BooleanSetting DEPRECATED_PLAYBACK_SPEED_BUTTON_CYCLE = new BooleanSetting("morphe_playback_speed_button_cycle", FALSE);
    private static final BooleanSetting DEPRECATED_VIDEO_QUALITY_DIALOG_BUTTON = new BooleanSetting("morphe_video_quality_dialog_button", FALSE);
    private static final BooleanSetting DEPRECATED_VIDEO_QUALITY_DIALOG_BUTTON_RESOLUTION = new BooleanSetting("morphe_video_quality_dialog_button_resolution", FALSE);
    private static final BooleanSetting DEPRECATED_NATIVE_QUEUE_THUMBNAIL_BUTTON = new BooleanSetting("morphe_native_queue_thumbnail_button", FALSE);
    private static final BooleanSetting DEPRECATED_NATIVE_QUEUE_THUMBNAIL_SWAP_ACTIONS = new BooleanSetting("morphe_native_queue_thumbnail_swap_actions", FALSE);
    private static final BooleanSetting DEPRECATED_FEED_THUMBNAIL_SCRUB = new BooleanSetting("morphe_feed_thumbnail_scrub", FALSE);
    private static final BooleanSetting DEPRECATED_FEED_THUMBNAIL_SCRUB_OPEN_ON_RELEASE = new BooleanSetting("morphe_feed_thumbnail_scrub_open_on_release", TRUE);
    private static final BooleanSetting DEPRECATED_FULLSCREEN_VIDEO_SCALE_BUTTON = new BooleanSetting("morphe_fullscreen_video_scale_button", FALSE);
    private static final BooleanSetting DEPRECATED_FULLSCREEN_VIDEO_SCALE_BUTTON_FULLSCREEN_ONLY = new BooleanSetting("morphe_fullscreen_video_scale_button_fullscreen_only", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_FULL_FEED_POST_TEXT = new BooleanSetting("morphe_show_full_feed_post_text", FALSE);
    private static final BooleanSetting DEPRECATED_EXPAND_FEED_POST_TEXT = new BooleanSetting("morphe_expand_feed_post_text", TRUE);
    private static final BooleanSetting DEPRECATED_NICONICO_COMMENTS_TIMED_COMMENTS = new BooleanSetting("morphe_niconico_comments_timed_comments", TRUE);
    private static final BooleanSetting DEPRECATED_NICONICO_COMMENTS_TIMED_COMMENTS_WITH_REPLAY = new BooleanSetting("morphe_niconico_comments_timed_comments_with_replay", FALSE);
    private static final EnumSetting<ThumbnailOption> DEPRECATED_ALT_THUMBNAIL_HOME = new EnumSetting<>("morphe_alt_thumbnail_home", ThumbnailOption.ORIGINAL);
    private static final EnumSetting<ThumbnailOption> DEPRECATED_ALT_THUMBNAIL_SUBSCRIPTIONS = new EnumSetting<>("morphe_alt_thumbnail_subscription", ThumbnailOption.ORIGINAL);
    private static final EnumSetting<ThumbnailOption> DEPRECATED_ALT_THUMBNAIL_LIBRARY = new EnumSetting<>("morphe_alt_thumbnail_library", ThumbnailOption.ORIGINAL);
    private static final EnumSetting<ThumbnailOption> DEPRECATED_ALT_THUMBNAIL_PLAYER = new EnumSetting<>("morphe_alt_thumbnail_player", ThumbnailOption.ORIGINAL);
    private static final EnumSetting<ThumbnailOption> DEPRECATED_ALT_THUMBNAIL_SEARCH = new EnumSetting<>("morphe_alt_thumbnail_search", ThumbnailOption.ORIGINAL);
    private static final StringSetting DEPRECATED_ALT_THUMBNAIL_DEARROW_API_URL = new StringSetting("morphe_alt_thumbnail_dearrow_api_url", "https://dearrow-thumb.ajay.app/api/v1/getThumbnail", true);
    private static final BooleanSetting DEPRECATED_ALT_THUMBNAIL_DEARROW_CONNECTION_TOAST = new BooleanSetting("morphe_alt_thumbnail_dearrow_connection_toast", TRUE);
    private static final EnumSetting<ThumbnailStillTime> DEPRECATED_ALT_THUMBNAIL_STILLS_TIME = new EnumSetting<>("morphe_alt_thumbnail_stills_time", ThumbnailStillTime.MIDDLE);
    private static final BooleanSetting DEPRECATED_DEARROW_TITLES = new BooleanSetting("morphe_dearrow_titles", FALSE);
    private static final BooleanSetting DEPRECATED_DEARROW_TITLES_ICON = new BooleanSetting("morphe_dearrow_titles_icon", TRUE);
    private static final BooleanSetting DEPRECATED_WATCH_LATER_WIDE_DRAG_HANDLES = new BooleanSetting("morphe_watch_later_wide_drag_handles", TRUE);
    private static final BooleanSetting DEPRECATED_WATCH_LATER_HIDE_REMOVAL_SNACKBAR = new BooleanSetting("morphe_watch_later_hide_removal_snackbar", FALSE);
    private static final BooleanSetting DEPRECATED_DISABLE_CONTINUE_WATCHING_PROMPT = new BooleanSetting("morphe_disable_continue_watching_prompt", FALSE);
    private static final BooleanSetting DEPRECATED_RESTORE_OLD_VIDEO_ACTION_BAR = new BooleanSetting("morphe_restore_old_video_action_bar", VersionCheckPatch.IS_21_36_OR_GREATER ? FALSE : TRUE);
    private static final BooleanSetting DEPRECATED_EXTERNAL_DOWNLOADER_ACTION_BUTTON = new BooleanSetting("morphe_external_downloader_action_button", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_AI_CHAT_SUMMARY = new BooleanSetting("morphe_hide_comments_ai_chat_summary", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_GIFT_ANIMATION_AND_CARDS = new BooleanSetting("morphe_hide_comments_gift_animation_and_cards", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_GIFT_BUTTON = new BooleanSetting("morphe_hide_comments_gift_button", TRUE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_LIVE_CHAT_DONATORS_BAR = new BooleanSetting("morphe_hide_comments_live_chat_donators_bar", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_LIVE_CHAT_SCROLL_TO_BOTTOM_BUTTON = new BooleanSetting("morphe_hide_comments_live_chat_scroll_to_bottom_button", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_LIVE_CHAT_TOOLTIPS = new BooleanSetting("morphe_hide_comments_live_chat_tooltips", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_TIMED_REACTIONS = new BooleanSetting("morphe_hide_comments_timed_reactions", TRUE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_TOP_FANS_BUTTON = new BooleanSetting("morphe_hide_comments_top_fans_button", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_CHAPTERS_TIMELINE_BUTTON = new BooleanSetting("morphe_hide_chapters_timeline_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_COMMENTS_ZERO_STATE = new BooleanSetting("morphe_hide_comments_zero_state", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_COMMUNITY_POSTS = new BooleanSetting("morphe_hide_community_posts", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_MEMBERS_ONLY_CHIP = new BooleanSetting("morphe_hide_members_only_chip", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_SHORTS_LIVE_PREVIEW = new BooleanSetting("morphe_hide_shorts_live_preview", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_TIMED_REACTIONS = new BooleanSetting("morphe_hide_timed_reactions", TRUE);
    private static final BooleanSetting DEPRECATED_MINIMAL_COMMENTS_BUTTON = new BooleanSetting("morphe_minimal_comments_button", FALSE);
    private static final BooleanSetting DEPRECATED_SEARCH_COMMENTS = new BooleanSetting("morphe_search_comments", TRUE);
    private static final BooleanSetting DEPRECATED_SHORTS_HIDE_ACTION_BUTTON_LABELS = new BooleanSetting("morphe_shorts_hide_action_button_labels", TRUE);
    private static final BooleanSetting DEPRECATED_SKIP_LIVE_SHORTS = new BooleanSetting("morphe_skip_live_shorts", FALSE);
    private static final BooleanSetting DEPRECATED_MINIPLAYER_CLASSIC_PLAY_CORNER = new BooleanSetting("morphe_miniplayer_classic_play_corner", FALSE);
    private static final BooleanSetting DEPRECATED_MINIPLAYER_CLASSIC_CLOSE_CORNER = new BooleanSetting("morphe_miniplayer_classic_close_corner", FALSE);
    private static final BooleanSetting DEPRECATED_MINIPLAYER_CLASSIC_NEXT_CORNER = new BooleanSetting("morphe_miniplayer_classic_next_corner", FALSE);
    private static final BooleanSetting DEPRECATED_FORCE_SYSTEM_FONT = new BooleanSetting("morphe_force_system_font", FALSE, true);
    private static final BooleanSetting DEPRECATED_FORCE_AVC_CODEC = new BooleanSetting("morphe_force_avc_codec", FALSE, true);
    private static final BooleanSetting DEPRECATED_FORCE_VP9_CODEC = new BooleanSetting("morphe_force_vp9_codec", FALSE, true);

    private static final BooleanSetting DEPRECATED_MORPHE_SB_VOTING_BUTTON = new BooleanSetting("morphe_sb_voting_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_MORPHE_SB_CREATE_NEW_SEGMENT = new BooleanSetting("morphe_sb_create_new_segment", FALSE, true);

    // Unified SponsorBlock keys under the morphe_sb_* namespace (previously raw sb_*).
    private static final StringSetting  DEPRECATED_SB_PRIVATE_USER_ID = new StringSetting("sb_private_user_id_Do_Not_Share", "", false, ImportExport.EXCLUDE);
    private static final BooleanSetting DEPRECATED_LOCAL_QUEUE = new BooleanSetting("morphe_local_queue", FALSE);
    private static final BooleanSetting DEPRECATED_QUEUE_OVERRIDE_FLYOUT_MENU = new BooleanSetting("morphe_queue_override_flyout_menu", TRUE);
    private static final IntegerSetting DEPRECATED_SHOW_SEARCH_BUTTON_INDEX = new IntegerSetting("morphe_show_search_button_index", 4);
    private static final IntegerSetting DEPRECATED_SHOW_WATCH_LATER_BUTTON_INDEX = new IntegerSetting("morphe_show_watch_later_button_index", 4);
    private static final IntegerSetting DEPRECATED_SHOW_SETTINGS_BUTTON_INDEX = new IntegerSetting("morphe_show_settings_button_index", 5);
    private static final IntegerSetting DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_INDEX = new IntegerSetting("morphe_show_toolbar_settings_button_index", 3);
    private static final BooleanSetting DEPRECATED_VOT_HIDE_EXPORT_WARNING = new BooleanSetting("morphe_vot_hide_export_warning", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting DEPRECATED_LIVE_CHAT_TRANSLATE_USE_COLOR = new BooleanSetting("morphe_live_chat_translate_use_color", TRUE);
    private static final IntegerSetting DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOT_COUNT = new IntegerSetting("morphe_hold_gesture_launcher_slot_count", 4);
    private static final List<EnumSetting<LauncherAction>> DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOTS = List.of(
            new EnumSetting<>("morphe_hold_gesture_launcher_slot_1", LauncherAction.SCREEN_LOCK),
            new EnumSetting<>("morphe_hold_gesture_launcher_slot_2", LauncherAction.LOOP),
            new EnumSetting<>("morphe_hold_gesture_launcher_slot_3", LauncherAction.SCREENSHOT),
            new EnumSetting<>("morphe_hold_gesture_launcher_slot_4", LauncherAction.WATCH_LATER),
            new EnumSetting<>("morphe_hold_gesture_launcher_slot_5", LauncherAction.TIMESTAMP_URL));
    private static final StringSetting DEPRECATED_POST_TRANSLATE_LANGUAGE = new StringSetting("morphe_post_translate_language", "default");
    private static final StringSetting DEPRECATED_LIVE_CHAT_TRANSLATE_LANGUAGE = new StringSetting("morphe_live_chat_translate_language", "default");
    private static final StringSetting DEPRECATED_LIVE_CHAT_TRANSLATE_EXCLUDE = new StringSetting("morphe_live_chat_translate_exclude", "");
    private static final EnumSetting<TranslationProvider> DEPRECATED_LIVE_CHAT_TRANSLATE_PROVIDER = new EnumSetting<>("morphe_live_chat_translate_provider", TranslationProvider.GOOGLE);
    private static final StringSetting DEPRECATED_LIVE_CHAT_TRANSLATE_DEEPL_API_KEY = new StringSetting("morphe_live_chat_translate_deepl_api_key", "");
    private static final StringSetting DEPRECATED_NICONICO_COMMENTS_TRANSLATE_LANGUAGE = new StringSetting("morphe_niconico_comments_translate_language", "default");
    private static final StringSetting DEPRECATED_NICONICO_COMMENTS_TRANSLATE_EXCLUDE = new StringSetting("morphe_niconico_comments_translate_exclude", "");
    private static final EnumSetting<TranslationProvider> DEPRECATED_NICONICO_COMMENTS_TRANSLATE_PROVIDER = new EnumSetting<>("morphe_niconico_comments_translate_provider", TranslationProvider.GOOGLE);
    private static final StringSetting DEPRECATED_NICONICO_COMMENTS_TRANSLATE_DEEPL_API_KEY = new StringSetting("morphe_niconico_comments_translate_deepl_api_key", "");
    private static final StringSetting DEPRECATED_AISLIST_BLOCKLIST_CACHE = new StringSetting("morphe_aislist_blocklist_cache", "", false, ImportExport.EXCLUDE);
    private static final StringSetting DEPRECATED_AISLIST_WARNLIST_CACHE = new StringSetting("morphe_aislist_warnlist_cache", "", false, ImportExport.EXCLUDE);

    static {
        if (!DEPRECATED_RESTORE_OLD_VIDEO_ACTION_BAR.isSetToDefault()) {
            VIDEO_ACTION_BAR_LAYOUT.save(DEPRECATED_RESTORE_OLD_VIDEO_ACTION_BAR.get()
                    ? VideoActionBarLayout.CLASSIC
                    : VideoActionBarLayout.DEFAULT);
            DEPRECATED_RESTORE_OLD_VIDEO_ACTION_BAR.resetToDefault();
        }

        if (DEPRECATED_DISABLE_CONTINUE_WATCHING_PROMPT.get()) {
            CONTINUE_WATCHING_PROMPT.save(ContinueWatchingPromptMode.DISABLED);
            DEPRECATED_DISABLE_CONTINUE_WATCHING_PROMPT.resetToDefault();
        }

        // Each old key has its own native-width sentinel. Only migrate explicit limits.
        if (!DEPRECATED_SAFE_CAPTION_WIDTH.isSetToDefault() || !DEPRECATED_CAPTION_WIDTH.isSetToDefault()) {
            if (!Setting.preferences.preferences.contains(CAPTION_WIDTH.key) && CAPTION_WIDTH.isSetToDefault()) {
                int safeWidth = DEPRECATED_SAFE_CAPTION_WIDTH.isSetToDefault()
                        ? DEPRECATED_CAPTION_WIDTH.get() : DEPRECATED_SAFE_CAPTION_WIDTH.get();
                CAPTION_WIDTH.save(CaptionViewportPolicy.migrateSafeWidth(safeWidth));
            }
            DEPRECATED_SAFE_CAPTION_WIDTH.resetToDefault();
            DEPRECATED_CAPTION_WIDTH.resetToDefault();
        }
        CaptionSettingsMigration.migrateStoredList(true, CAPTION_LANGUAGE_ORDER, PREFERRED_CAPTION_LANGUAGE,
                CAPTION_FALLBACK_LANGUAGE_1, CAPTION_FALLBACK_LANGUAGE_2);
        CaptionSettingsMigration.migrateStoredList(false, CAPTION_FAVORITES, CAPTION_FAVORITE_LANGUAGE_1,
                CAPTION_FAVORITE_LANGUAGE_2, CAPTION_FAVORITE_LANGUAGE_3);
        // Older versions could leave history behind while disabled. An import can enable it directly.
        CaptionLanguageChoices.clearDisabledHistory();
        preserveLegacyManualWidth(CAPTION_WIDTH, CAPTION_WIDTH_MODE);
        preserveLegacyManualWidth(BILINGUAL_CAPTION_WIDTH, BILINGUAL_CAPTION_WIDTH_MODE);
        resetInheritedAlwaysShowCaptions();
        if (!CAPTION_APPEARANCE_PROFILES_MIGRATED.get()) {
            if (!Setting.preferences.preferences.contains(BILINGUAL_CAPTION_SCALE.key)) {
                BILINGUAL_CAPTION_SCALE.save(CAPTION_SCALE.get());
            }
            if (!Setting.preferences.preferences.contains(BILINGUAL_CAPTION_WIDTH.key)
                    && BILINGUAL_CAPTION_WIDTH.isSetToDefault() && BILINGUAL_CAPTION_WIDTH_MODE.get() == -1
                    && !automaticCaptionWidth(false, CAPTION_WIDTH_MODE.get())) {
                BILINGUAL_CAPTION_WIDTH_MODE.save(0);
                BILINGUAL_CAPTION_WIDTH.save(CAPTION_WIDTH.get());
            }
            if (!Setting.preferences.preferences.contains(BILINGUAL_CAPTION_POSITION.key)) {
                BILINGUAL_CAPTION_POSITION.save(CAPTION_POSITION.get());
            }
            CAPTION_APPEARANCE_PROFILES_MIGRATED.save(TRUE);
        }
        migrateOldSettingToNew(DEPRECATED_WATCH_LATER_WIDE_DRAG_HANDLES, PLAYLIST_WIDE_DRAG_HANDLES);
        migrateOldSettingToNew(DEPRECATED_WATCH_LATER_HIDE_REMOVAL_SNACKBAR, PLAYLIST_HIDE_REMOVAL_SNACKBAR);
        migrateOldSettingToNew(DEPRECATED_VOT_HIDE_EXPORT_WARNING, SharedSettings.HIDE_EXPORT_WARNING);
        migrateHoldGestureLauncherSlots();
        // The lists are now kept in files, and their megabyte made every save of a setting slow.
        DEPRECATED_AISLIST_BLOCKLIST_CACHE.resetToDefault();
        DEPRECATED_AISLIST_WARNLIST_CACHE.resetToDefault();
        if (!DEPRECATED_LIVE_CHAT_TRANSLATE_USE_COLOR.get()) {
            LIVE_CHAT_TRANSLATE_TEXT_COLOR.save(ChatTranslator.TEXT_COLOR_MESSAGE);
            DEPRECATED_LIVE_CHAT_TRANSLATE_USE_COLOR.resetToDefault();
        }
        // Each translating patch kept its own copy. Live chat is migrated last, so its values win.
        migrateOldSettingToNew(DEPRECATED_POST_TRANSLATE_LANGUAGE, TRANSLATE_LANGUAGE);
        migrateOldSettingToNew(DEPRECATED_NICONICO_COMMENTS_TRANSLATE_LANGUAGE, TRANSLATE_LANGUAGE);
        migrateOldSettingToNew(DEPRECATED_NICONICO_COMMENTS_TRANSLATE_EXCLUDE, TRANSLATE_EXCLUDE);
        migrateOldSettingToNew(DEPRECATED_NICONICO_COMMENTS_TRANSLATE_PROVIDER, TRANSLATE_PROVIDER);
        migrateOldSettingToNew(DEPRECATED_NICONICO_COMMENTS_TRANSLATE_DEEPL_API_KEY, TRANSLATE_DEEPL_API_KEY);
        migrateOldSettingToNew(DEPRECATED_LIVE_CHAT_TRANSLATE_LANGUAGE, TRANSLATE_LANGUAGE);
        migrateOldSettingToNew(DEPRECATED_LIVE_CHAT_TRANSLATE_EXCLUDE, TRANSLATE_EXCLUDE);
        migrateOldSettingToNew(DEPRECATED_LIVE_CHAT_TRANSLATE_PROVIDER, TRANSLATE_PROVIDER);
        migrateOldSettingToNew(DEPRECATED_LIVE_CHAT_TRANSLATE_DEEPL_API_KEY, TRANSLATE_DEEPL_API_KEY);
        // The setting hid both buttons before it was split.
        if (!DEPRECATED_HIDE_CHAPTERS_TIMELINE_BUTTON.isSetToDefault()) {
            HIDE_CHAPTERS_BUTTON.save(DEPRECATED_HIDE_CHAPTERS_TIMELINE_BUTTON.get());
            HIDE_IN_THIS_VIDEO_BUTTON.save(DEPRECATED_HIDE_CHAPTERS_TIMELINE_BUTTON.get());
            DEPRECATED_HIDE_CHAPTERS_TIMELINE_BUTTON.resetToDefault();
        }
        // The setting hid the posts of the Home and Subscriptions feeds before it was split, and never of channels.
        if (!DEPRECATED_HIDE_COMMUNITY_POSTS.isSetToDefault()) {
            HIDE_COMMUNITY_POSTS_HOME.save(DEPRECATED_HIDE_COMMUNITY_POSTS.get());
            HIDE_COMMUNITY_POSTS_SUBSCRIPTIONS.save(DEPRECATED_HIDE_COMMUNITY_POSTS.get());
            DEPRECATED_HIDE_COMMUNITY_POSTS.resetToDefault();
        }
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_ZERO_STATE, HIDE_COMMENTS_NONE_YET);
        migrateOldSettingToNew(DEPRECATED_HIDE_MEMBERS_ONLY_CHIP, HIDE_MEMBERS_ONLY_VIDEOS);
        migrateOldSettingToNew(DEPRECATED_HIDE_SHORTS_LIVE_PREVIEW, HIDE_SHORTS_LIVE_STREAMS);
        migrateOldSettingToNew(DEPRECATED_HIDE_TIMED_REACTIONS, HIDE_LIVE_CHAT_TIMED_REACTIONS);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_AI_CHAT_SUMMARY, HIDE_LIVE_CHAT_AI_CHAT_SUMMARY);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_GIFT_ANIMATION_AND_CARDS, HIDE_LIVE_CHAT_GIFT_ANIMATION_AND_CARDS);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_GIFT_BUTTON, HIDE_LIVE_CHAT_GIFT_BUTTON);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_LIVE_CHAT_DONATORS_BAR, HIDE_LIVE_CHAT_DONATORS_BAR);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_LIVE_CHAT_SCROLL_TO_BOTTOM_BUTTON, HIDE_LIVE_CHAT_SCROLL_TO_BOTTOM_BUTTON);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_LIVE_CHAT_TOOLTIPS, HIDE_LIVE_CHAT_TOOLTIPS);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_TIMED_REACTIONS, HIDE_LIVE_CHAT_TIMED_REACTIONS);
        migrateOldSettingToNew(DEPRECATED_HIDE_COMMENTS_TOP_FANS_BUTTON, HIDE_LIVE_CHAT_TOP_FANS_BUTTON);
        migrateOldSettingToNew(DEPRECATED_MINIMAL_COMMENTS_BUTTON, HIDE_COMMENTS_PREVIEW_COMMENT_CARDS);
        migrateOldSettingToNew(DEPRECATED_SEARCH_COMMENTS, COMMENT_SEARCH);
        migrateOldSettingToNew(DEPRECATED_SHORTS_HIDE_ACTION_BUTTON_LABELS, HIDE_SHORTS_ACTION_BUTTON_LABELS);
        migrateOldSettingToNew(DEPRECATED_SKIP_LIVE_SHORTS, HIDE_SHORTS_LIVE_STREAMS);

        // Alternative thumbnails was renamed to DeArrow.
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_HOME, DEARROW_THUMBNAIL_HOME);
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_SUBSCRIPTIONS, DEARROW_THUMBNAIL_SUBSCRIPTIONS);
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_LIBRARY, DEARROW_THUMBNAIL_LIBRARY);
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_PLAYER, DEARROW_THUMBNAIL_PLAYER);
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_SEARCH, DEARROW_THUMBNAIL_SEARCH);
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_DEARROW_API_URL, DEARROW_API_URL);
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_DEARROW_CONNECTION_TOAST, DEARROW_CONNECTION_TOAST);
        migrateOldSettingToNew(DEPRECATED_ALT_THUMBNAIL_STILLS_TIME, DEARROW_THUMBNAIL_STILLS_TIME);
        migrateDeArrowTitlesToNavigation();

        migrateForceSystemFontToType();
        migrateForceCodecToVideoCodec();
        migrateShortsFlyoutSettings();
        migrateDownloadButtonOverride();
        migrateToolbarCastButton();
        migrateCommentsVisitTheCommunity();
        migrateLiveChatButtons();
        migrateEnhancedAmbientModeDefaults();
        migrateEnhancedAmbientModePlacement();
        migrateSwitchesToLists();
        migrateClassicMiniplayerButtonPositions();
        migrateReplayVideoSwipeWithoutButton();
        migrateLiquidGlassToStyle();

        // SponsorBlock key namespace unification (sb_* -> morphe_sb_*).
        migrateOldSettingToNew(DEPRECATED_SB_PRIVATE_USER_ID, SB_PRIVATE_USER_ID);
        // Voting and creating segments had a button each before they were merged into one.
        for (BooleanSetting oldButton : new BooleanSetting[]{
                DEPRECATED_MORPHE_SB_VOTING_BUTTON, DEPRECATED_MORPHE_SB_CREATE_NEW_SEGMENT}) {
            if (oldButton.get()) {
                SB_PLAYER_BUTTON.save(TRUE);
                oldButton.resetToDefault();
            }
        }

        // The icon was a switch before it was split into titles and thumbnails.
        if (!DEPRECATED_DEARROW_TITLES_ICON.get()) {
            DEARROW_ICON.save(DeArrowIconOption.NONE);
            DEPRECATED_DEARROW_TITLES_ICON.resetToDefault();
        }

        // Premium-style queue was a switch under the Morphe queue.
        if (DEPRECATED_LOCAL_QUEUE.get()) {
            QUEUE_TYPE.save(QueueType.LOCAL);
            DEPRECATED_LOCAL_QUEUE.resetToDefault();
        }

        // "Override feed flyout queue button" was a switch of the Morphe queue. Turned off,
        // the stock queue buttons kept YouTube's queue, which is now the Default queue type.
        if (!DEPRECATED_QUEUE_OVERRIDE_FLYOUT_MENU.get()) {
            if (QUEUE_TYPE.get() == QueueType.MORPHE) {
                QUEUE_TYPE.save(QueueType.DEFAULT);
            }
            DEPRECATED_QUEUE_OVERRIDE_FLYOUT_MENU.resetToDefault();
        }

        // The positions of the Search, Watch later and Settings buttons were indexes in the list of
        // the classic navigation bar, and the buttons were added from the lowest position.
        if (!DEPRECATED_SHOW_SEARCH_BUTTON_INDEX.isSetToDefault()
                || !DEPRECATED_SHOW_WATCH_LATER_BUTTON_INDEX.isSetToDefault()
                || !DEPRECATED_SHOW_SETTINGS_BUTTON_INDEX.isSetToDefault()) {
            List<String> order = new ArrayList<>(Arrays.asList(
                    ClassicSubscriptionsLayoutPatch.HOME_BROWSE_ID,
                    ClassicSubscriptionsLayoutPatch.SHORTS_BROWSE_ID,
                    ClassicSubscriptionsLayoutPatch.CREATE_BROWSE_ID,
                    ClassicSubscriptionsLayoutPatch.SUBSCRIPTIONS_BROWSE_ID,
                    ClassicSubscriptionsLayoutPatch.LIBRARY_BROWSE_ID));
            List<Pair<Integer, String>> buttons = new ArrayList<>(Arrays.asList(
                    new Pair<>(DEPRECATED_SHOW_SEARCH_BUTTON_INDEX.get(), NavigationBarPatch.SEARCH_PIVOT_IDENTIFIER),
                    new Pair<>(DEPRECATED_SHOW_SETTINGS_BUTTON_INDEX.get(), NavigationBarPatch.SETTINGS_PIVOT_IDENTIFIER),
                    new Pair<>(DEPRECATED_SHOW_WATCH_LATER_BUTTON_INDEX.get(), NavigationBarPatch.WATCH_LATER_PIVOT_IDENTIFIER)));
            buttons.sort(Comparator.comparingInt(button -> button.first));
            for (Pair<Integer, String> button : buttons) {
                order.add(Math.max(0, Math.min(button.first, order.size())), button.second);
            }
            // Notifications takes the place of Create.
            order.add(order.indexOf(ClassicSubscriptionsLayoutPatch.CREATE_BROWSE_ID) + 1,
                    ClassicSubscriptionsLayoutPatch.NOTIFICATIONS_BROWSE_ID);

            NAVIGATION_BUTTONS_ORDER.save(String.join(",", order));
            DEPRECATED_SHOW_SEARCH_BUTTON_INDEX.resetToDefault();
            DEPRECATED_SHOW_WATCH_LATER_BUTTON_INDEX.resetToDefault();
            DEPRECATED_SHOW_SETTINGS_BUTTON_INDEX.resetToDefault();
        }

        // The position of the toolbar Settings button was its index in the toolbar buttons that are shown.
        // The ids are the ones of the toolbar of the phone layout.
        if (!DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_INDEX.isSetToDefault()) {
            List<String> order = new ArrayList<>();
            if (!HIDE_TOOLBAR_CHAT_BUTTON.get()) {
                order.add("FEconnections_inbox");
            }
            // Create takes the place of Notifications, if the buttons are swapped.
            if (SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON.get()) {
                if (!HIDE_TOOLBAR_CREATE_BUTTON.get()) order.add("CREATION_ENTRY");
            } else if (!HIDE_TOOLBAR_NOTIFICATION_BUTTON.get()) {
                order.add("FEnotifications_inbox");
            }
            if (!HIDE_TOOLBAR_SEARCH_BUTTON.get()) {
                order.add("SEARCH_CAIRO");
            }
            order.add(Math.max(0, Math.min(DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_INDEX.get() - 1, order.size())),
                    NavigationBarPatch.SETTING_BUTTON_ENUM_NAME);

            TOOLBAR_BUTTONS_ORDER.save(String.join(",", order));
            DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_INDEX.resetToDefault();
        }

        // The native queue requires 21.16+.
        if (!VersionCheckPatch.IS_21_15_OR_GREATER && QUEUE_TYPE.get() == QueueType.NATIVE) {
            Logger.printInfo(() -> "Resetting native queue type");
            QUEUE_TYPE.resetToDefault();
        }

        // 20.37+ YT removed parts of the code for the legacy tablet miniplayer.
        // This check must remain until the Tablet type is eventually removed.
        if (VersionCheckPatch.IS_20_37_OR_GREATER && MINIPLAYER_TYPE.get() == MiniplayerType.TABLET) {
            Logger.printInfo(() -> "Resetting miniplayer tablet type");
            MINIPLAYER_TYPE.resetToDefault();
        }

        // 21.29+ YT removed all miniplayer types, except modern_4 and what is rebuilt on top of it.
        if (VersionCheckPatch.IS_21_29_OR_GREATER && !MINIPLAYER_TYPE.isSetToDefault()
                && MINIPLAYER_TYPE.get() != MiniplayerType.MINIMAL_BAR
                && MINIPLAYER_TYPE.get() != MiniplayerType.MINIMAL_BAR_2
                && MINIPLAYER_TYPE.get() != MiniplayerType.MODERN_3
                && MINIPLAYER_TYPE.get() != MiniplayerType.CLASSIC
                && MINIPLAYER_TYPE.get() != MiniplayerType.DISABLED) {
            MINIPLAYER_TYPE.resetToDefault();
        }

        // The miniplayers with a footer are only offered for 21.29+.
        if (!VersionCheckPatch.IS_21_29_OR_GREATER) {
            if (MINIPLAYER_TYPE.get() == MiniplayerType.CLASSIC) {
                MINIPLAYER_TYPE.resetToDefault();
            }
            if (!MINIPLAYER_FOOTER.isSetToDefault()) {
                MINIPLAYER_FOOTER.resetToDefault();
            }
        }

        // 21.30+ causes many problems including app crashes
        if (VersionCheckPatch.IS_21_30_OR_GREATER && !RESTORE_OLD_SETTINGS_MENUS.isSetToDefault()) {
            RESTORE_OLD_SETTINGS_MENUS.resetToDefault();
        }

        // 21.36+ has many visual glitches and problems with old thin player icons
        if (VersionCheckPatch.IS_21_36_OR_GREATER && !RESTORE_OLD_PLAYER_BUTTONS.isSetToDefault()) {
            RESTORE_OLD_PLAYER_BUTTONS.resetToDefault();
        }

        // The glow startup animation requires 21.39+, and Morphe Glow requires 21.30+.
        SplashScreenAnimationStyle splashScreenStyle = SharedYouTubeSettings.SPLASH_SCREEN_STYLE.get();
        if (splashScreenStyle == SplashScreenAnimationStyle.RIVE_GLOW && !VersionCheckPatch.IS_21_39_OR_GREATER
                || splashScreenStyle.isRiveGlowMorphe() && !VersionCheckPatch.IS_21_30_OR_GREATER) {
            Logger.printInfo(() -> "Resetting Rive splash screen animation style");
            SharedYouTubeSettings.SPLASH_SCREEN_STYLE.resetToDefault();
        }

        // The Android XR AV1 clients are not selectable in the settings and are selected by spoof stream patch if needed.
        ClientType client = SPOOF_VIDEO_STREAMS_CLIENT_TYPE.get();
        if (client == ClientType.ANDROID_XR_SABR || client == ClientType.ANDROID_XR_DASH
                || client == ClientType.ANDROID_XR_EXPERIMENTAL) {
            SPOOF_VIDEO_STREAMS_CLIENT_TYPE.resetToDefault();
        }

        Setting.addImportExportCallback(SponsorBlockSettings.SB_IMPORT_EXPORT_CALLBACK);
        Setting.addImportExportCallback(PlaybackInFeedsPatch.IMPORT_EXPORT_CALLBACK);
        Setting.addImportExportCallback(new YandexSettingsImport());
        Setting.addImportExportCallback(new Setting.ImportExportCallback() {
            @Override
            public void settingsImported(@Nullable Activity context) {
                CaptionLanguageChoices.clearDisabledHistory();
            }

            @Override
            public void settingsExported(@Nullable Activity context) {}
        });

        // Must run before any code reads a SegmentCategory setting.
        YouTubeSponsorBlockConfig.install();
    }

    /**
     * DeArrow titles were split into a setting for each navigation, like the DeArrow thumbnails.
     */
    private static void migrateDeArrowTitlesToNavigation() {
        if (DEPRECATED_DEARROW_TITLES.isSetToDefault()) {
            return;
        }
        for (BooleanSetting setting : List.of(DEARROW_TITLES_HOME, DEARROW_TITLES_SUBSCRIPTIONS,
                DEARROW_TITLES_LIBRARY, DEARROW_TITLES_PLAYER, DEARROW_TITLES_SEARCH)) {
            setting.save(DEPRECATED_DEARROW_TITLES.get());
        }
        DEPRECATED_DEARROW_TITLES.resetToDefault();
    }

    private static void migrateClassicMiniplayerButtonPositions() {
        migrateClassicMiniplayerCorner(DEPRECATED_MINIPLAYER_CLASSIC_PLAY_CORNER,
                MINIPLAYER_CLASSIC_PLAY_POSITION, ClassicMiniplayerButtonPosition.TOP_LEFT);
        migrateClassicMiniplayerCorner(DEPRECATED_MINIPLAYER_CLASSIC_CLOSE_CORNER,
                MINIPLAYER_CLASSIC_CLOSE_POSITION, ClassicMiniplayerButtonPosition.TOP_RIGHT);
        migrateClassicMiniplayerCorner(DEPRECATED_MINIPLAYER_CLASSIC_NEXT_CORNER,
                MINIPLAYER_CLASSIC_NEXT_POSITION, ClassicMiniplayerButtonPosition.BOTTOM_RIGHT);
    }

    private static void migrateClassicMiniplayerCorner(BooleanSetting old,
            EnumSetting<ClassicMiniplayerButtonPosition> position, ClassicMiniplayerButtonPosition corner) {
        // An explicitly saved new position takes precedence over an imported legacy switch.
        if (old.get() && !Setting.preferences.preferences.contains(position.key)) {
            position.save(corner);
        }
        old.resetToDefault();
    }

    private static void migrateForceSystemFontToType() {
        if (DEPRECATED_FORCE_SYSTEM_FONT.isSetToDefault()) {
            return;
        }
        if (CUSTOM_FONT_TYPE.isSetToDefault()) {
            CUSTOM_FONT_TYPE.save(FontType.SYSTEM);
        }
        DEPRECATED_FORCE_SYSTEM_FONT.resetToDefault();
    }

    /**
     * Switches that excluded each other, or only worked together, were merged into lists.
     * If both switches were on, the list has what the app did then.
     */
    private static void migrateSwitchesToLists() {
        migrateSwitchesToList(DEPRECATED_HIDE_STATUS_BAR, DEPRECATED_HIDE_STATUS_BAR_TABLETOP,
                HIDE_STATUS_BAR_MODE, HideStatusBarMode.ALWAYS, HideStatusBarMode.TABLETOP, HideStatusBarMode.ALWAYS);
        migrateSwitchesToList(DEPRECATED_DISABLE_HDR_VIDEO, DEPRECATED_FORCE_HDR_VIDEO,
                HDR_VIDEO, HdrVideo.DISABLE, HdrVideo.FORCE, HdrVideo.DISABLE);
        migrateSwitchesToList(DEPRECATED_DISABLE_AMBIENT_MODE, DEPRECATED_DISABLE_FULLSCREEN_AMBIENT_MODE,
                DISABLE_AMBIENT_MODE_WHERE, DisableAmbientMode.ALWAYS, DisableAmbientMode.FULLSCREEN, DisableAmbientMode.ALWAYS);
        migrateSwitchesToList(DEPRECATED_HIDE_ACCOUNT_PICTURE, DEPRECATED_HIDE_ACCOUNT_PICTURE_AS_LIBRARY,
                YOU_TAB_ICON, YouTabIcon.GENERIC, YouTabIcon.LIBRARY, YouTabIcon.LIBRARY);
        migrateSwitchesToList(DEPRECATED_HIDE_SUBSCRIBED_CHANNELS_BAR, DEPRECATED_HIDE_SUBSCRIBED_CHANNELS_BAR_NAMES,
                SUBSCRIBED_CHANNELS_BAR, SubscribedChannelsBar.HIDE, SubscribedChannelsBar.HIDE_NAMES, SubscribedChannelsBar.HIDE);
        migrateSwitchesToList(DEPRECATED_HIDE_POST_LIKE_DISLIKE_BUTTONS, DEPRECATED_HIDE_POST_DISLIKE_BUTTON,
                POST_LIKE_DISLIKE_BUTTONS, PostLikeDislikeButtons.HIDE, PostLikeDislikeButtons.HIDE_DISLIKE, PostLikeDislikeButtons.HIDE);
        migrateSwitchesToList(DEPRECATED_RYD_FEED_LIKE_COUNT, DEPRECATED_RYD_FEED_LIKE_RATIO,
                RYD_FEED_LIKES, FeedLikes.COUNT, FeedLikes.PERCENTAGE, FeedLikes.BOTH);
        migrateSwitchesToList(DEPRECATED_SHOW_SETTINGS_BUTTON, DEPRECATED_SHOW_SETTINGS_BUTTON_TYPE,
                SETTINGS_BUTTON, SettingsButtonMode.APP_SETTINGS, null, SettingsButtonMode.MORPHE_SETTINGS);
        migrateSwitchesToList(DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON, DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_TYPE,
                TOOLBAR_SETTINGS_BUTTON, SettingsButtonMode.APP_SETTINGS, null, SettingsButtonMode.MORPHE_SETTINGS);
        migrateSwitchesToList(DEPRECATED_PLAYBACK_SPEED_DIALOG_BUTTON, DEPRECATED_PLAYBACK_SPEED_BUTTON_CYCLE,
                PLAYBACK_SPEED_BUTTON, SpeedButtonMode.MENU, null, SpeedButtonMode.CYCLE);
        migrateSwitchesToList(DEPRECATED_VIDEO_QUALITY_DIALOG_BUTTON, DEPRECATED_VIDEO_QUALITY_DIALOG_BUTTON_RESOLUTION,
                VIDEO_QUALITY_BUTTON, QualityButtonMode.LABEL, null, QualityButtonMode.RESOLUTION);
        migrateSwitchesToList(DEPRECATED_NATIVE_QUEUE_THUMBNAIL_BUTTON, DEPRECATED_NATIVE_QUEUE_THUMBNAIL_SWAP_ACTIONS,
                NATIVE_QUEUE_THUMBNAIL, QueueButtonMode.PLAY_LAST, null, QueueButtonMode.PLAY_NEXT);
        migrateSwitchesToList(DEPRECATED_FEED_THUMBNAIL_SCRUB, DEPRECATED_FEED_THUMBNAIL_SCRUB_OPEN_ON_RELEASE,
                FEED_THUMBNAIL_SCRUB, ScrubMode.PREVIEW, null, ScrubMode.PREVIEW_AND_OPEN);
        migrateSwitchesToList(DEPRECATED_FULLSCREEN_VIDEO_SCALE_BUTTON, DEPRECATED_FULLSCREEN_VIDEO_SCALE_BUTTON_FULLSCREEN_ONLY,
                FULLSCREEN_VIDEO_SCALE_BUTTON, ScaleButtonMode.ALWAYS, null, ScaleButtonMode.FULLSCREEN);

        // Expanding the text was on by default.
        if (DEPRECATED_SHOW_FULL_FEED_POST_TEXT.get()) {
            FEED_POST_TEXT.save(PostTextMode.FULL);
        } else if (!DEPRECATED_EXPAND_FEED_POST_TEXT.get()) {
            FEED_POST_TEXT.save(PostTextMode.DEFAULT);
        }
        DEPRECATED_SHOW_FULL_FEED_POST_TEXT.resetToDefault();
        DEPRECATED_EXPAND_FEED_POST_TEXT.resetToDefault();

        // Timed comments were on by default.
        if (!DEPRECATED_NICONICO_COMMENTS_TIMED_COMMENTS.get()) {
            NICONICO_COMMENTS_TIMED.save(TimedCommentsMode.OFF);
        } else if (DEPRECATED_NICONICO_COMMENTS_TIMED_COMMENTS_WITH_REPLAY.get()) {
            NICONICO_COMMENTS_TIMED.save(TimedCommentsMode.WITHOUT_CHAT_AND_REPLAY);
        }
        DEPRECATED_NICONICO_COMMENTS_TIMED_COMMENTS.resetToDefault();
        DEPRECATED_NICONICO_COMMENTS_TIMED_COMMENTS_WITH_REPLAY.resetToDefault();
    }

    private static void migrateForceCodecToVideoCodec() {
        if (DEPRECATED_FORCE_AVC_CODEC.isSetToDefault() && DEPRECATED_FORCE_VP9_CODEC.isSetToDefault()) {
            return;
        }
        if (VIDEO_CODEC.isSetToDefault()) {
            // Force AVC took priority if both were on.
            VIDEO_CODEC.save(DEPRECATED_FORCE_AVC_CODEC.get()
                    ? VideoCodec.AVC
                    : VideoCodec.VP9);
        }
        DEPRECATED_FORCE_AVC_CODEC.resetToDefault();
        DEPRECATED_FORCE_VP9_CODEC.resetToDefault();
    }

    /**
     * The toolbar Cast button was hidden with the Cast button of the player before it got its own setting,
     * so the toolbar button stays hidden if the player button is. The player setting stays in use,
     * so a marker is the only way to tell this already ran.
     */
    private static void migrateToolbarCastButton() {
        if (TOOLBAR_CAST_BUTTON_MIGRATED.get()) {
            return;
        }
        if (HIDE_CAST_BUTTON.get()) {
            HIDE_TOOLBAR_CAST_BUTTON.save(true);
        }
        TOOLBAR_CAST_BUTTON_MIGRATED.save(true);
    }

    /**
     * The 'Visit the Community' section of the comments was hidden with the community posts before it got
     * its own setting, so the section stays hidden if the posts are. The community posts setting stays in use,
     * so a marker is the only way to tell this already ran.
     */
    private static void migrateCommentsVisitTheCommunity() {
        if (COMMENTS_VISIT_THE_COMMUNITY_MIGRATED.get()) {
            return;
        }
        if (HIDE_COMMUNITY_POSTS_HOME.get() || HIDE_COMMUNITY_POSTS_SUBSCRIPTIONS.get()) {
            HIDE_COMMENTS_VISIT_THE_COMMUNITY_SECTION.save(true);
        }
        COMMENTS_VISIT_THE_COMMUNITY_MIGRATED.save(true);
    }

    /**
     * The Emoji and Thanks buttons of the live chat were hidden with the buttons of the comments before they got
     * their own settings. The comments settings stay in use, so a marker is the only way to tell this already ran.
     */
    private static void migrateLiveChatButtons() {
        if (LIVE_CHAT_BUTTONS_MIGRATED.get()) {
            return;
        }
        HIDE_LIVE_CHAT_EMOJI_BUTTON.save(HIDE_COMMENTS_EMOJI_BUTTON.get());
        HIDE_LIVE_CHAT_THANKS_BUTTON.save(HIDE_COMMENTS_THANKS_BUTTON.get());
        LIVE_CHAT_BUTTONS_MIGRATED.save(true);
    }

    private static void preserveLegacyManualWidth(IntegerSetting width, IntegerSetting mode) {
        // Old versions represented manual 100% by key presence. Normal backups omit default values.
        if (mode.get() == -1 && Setting.preferences.preferences.contains(width.key)) mode.save(0);
    }

    private static final long AUTO_CAPTIONS_DEFAULT_STYLE_CHANGED = 1795737600000L;

    /**
     * 'Always show' was the default auto captions style before 'Default' was added, and older versions
     * saved it for existing installs. It turns captions on for every video, which most never asked for.
     * A deliberate choice looks the same, so it is reset too, but only once.
     */
    private static void resetInheritedAlwaysShowCaptions() {
        if (AUTO_CAPTIONS_ALWAYS_SHOW_RESET.get()) {
            return;
        }
        if (AUTO_CAPTIONS_STYLE.get() == AutoCaptionsStyle.BOTH_ENABLED
                && FIRST_TIME_APP_LAUNCHED.get() < AUTO_CAPTIONS_DEFAULT_STYLE_CHANGED) {
            AUTO_CAPTIONS_STYLE.resetToDefault();
        }
        AUTO_CAPTIONS_ALWAYS_SHOW_RESET.save(true);
    }

    /**
     * Enhanced Ambient mode originally defaulted to 100% strength, 0s smoothing, and 0% blur.
     * Preserve those values once for users who already had Enhanced Ambient mode enabled, checking
     * raw preference key presence so existing users who already customized a slider to a value
     * matching the new default keep their explicit choice.
     */
    private static void migrateEnhancedAmbientModeDefaults() {
        if (AmbientSettingsMigration.migrateDefaults(
                ENHANCED_AMBIENT_MODE_DEFAULTS_MIGRATED.get(),
                ENHANCED_AMBIENT_MODE.get(),
                intSettingAccess(ENHANCED_AMBIENT_MODE_STRENGTH),
                intSettingAccess(ENHANCED_AMBIENT_MODE_SMOOTHING),
                intSettingAccess(ENHANCED_AMBIENT_MODE_BLUR))) {
            ENHANCED_AMBIENT_MODE_DEFAULTS_MIGRATED.save(true);
        }
    }

    private static AmbientSettingsMigration.IntSettingAccess intSettingAccess(IntegerSetting setting) {
        return new AmbientSettingsMigration.IntSettingAccess() {
            @Override
            public boolean isStored() {
                return Setting.preferences.preferences.contains(setting.key);
            }

            @Override
            public void save(int value) {
                setting.save(value);
            }
        };
    }

    /**
     * Enhanced Ambient mode previously followed "Disable Ambient mode in fullscreen". Preserve
     * watch-page-only behavior once for users who had both enabled.
     */
    private static void migrateEnhancedAmbientModePlacement() {
        if (AmbientSettingsMigration.migratePlacement(
                ENHANCED_AMBIENT_MODE_PLACEMENT_MIGRATED.get(),
                ENHANCED_AMBIENT_MODE.get(),
                DEPRECATED_DISABLE_FULLSCREEN_AMBIENT_MODE.get(),
                new AmbientSettingsMigration.PlacementSettingAccess() {
                    @Override
                    public boolean isStored() {
                        return Setting.preferences.preferences.contains(ENHANCED_AMBIENT_MODE_PLACEMENT.key);
                    }

                    @Override
                    public void save(AmbientPlacement value) {
                        ENHANCED_AMBIENT_MODE_PLACEMENT.save(value);
                    }
                })) {
            ENHANCED_AMBIENT_MODE_PLACEMENT_MIGRATED.save(true);
        }
    }

    /**
     * Shorts used the player flyout settings before they got their own, so copy them once.
     * The player settings stay in use, so a marker is the only way to tell this already ran.
     */
    private static void migrateShortsFlyoutSettings() {
        if (SHORTS_FLYOUT_SETTINGS_MIGRATED.get()) {
            return;
        }
        HIDE_SHORTS_FLYOUT_AUDIO_TRACK.save(HIDE_PLAYER_FLYOUT_AUDIO_TRACK.get());
        HIDE_SHORTS_FLYOUT_CAPTIONS.save(HIDE_PLAYER_FLYOUT_CAPTIONS.get());
        SHORTS_FLYOUT_SETTINGS_MIGRATED.save(true);
    }

    /**
     * The download mode alone decides what the Download button and menu do, and the overlay button
     * has its own switch. Before, the External downloader mode showed the overlay button, and the
     * Download button only used the external downloader if the override was on.
     * The External downloader mode is still in use, so a marker is the only way to tell this already ran.
     */
    private static void migrateDownloadButtonOverride() {
        if (DOWNLOAD_BUTTON_OVERRIDE_MIGRATED.get()) {
            return;
        }
        final boolean override = DEPRECATED_EXTERNAL_DOWNLOADER_ACTION_BUTTON.get();
        DownloadMode mode = DOWNLOAD_MODE.get();
        if (mode == DownloadMode.EXTERNAL) {
            EXTERNAL_DOWNLOADER_OVERLAY_BUTTON.save(true);
            if (!override) {
                DOWNLOAD_MODE.save(DownloadMode.DEFAULT);
            }
        } else if (mode == DownloadMode.DEFAULT && override) {
            DOWNLOAD_MODE.save(DownloadMode.EXTERNAL);
        }
        DEPRECATED_EXTERNAL_DOWNLOADER_ACTION_BUTTON.resetToDefault();
        DOWNLOAD_BUTTON_OVERRIDE_MIGRATED.save(true);
    }

    /**
     * The replay swipe was a child of the button setting and on by default. It is now independent
     * of the button and off by default. Keep the swipe on for users who had the button on and
     * never turned the swipe off (the old default value was not stored).
     */
    private static void migrateReplayVideoSwipeWithoutButton() {
        if (REPLAY_VIDEO_SWIPE_WITHOUT_BUTTON_MIGRATED.get()) {
            return;
        }
        if (REPLAY_VIDEO_BUTTON.get() && !Setting.preferences.preferences.contains(REPLAY_VIDEO_SWIPE.key)) {
            REPLAY_VIDEO_SWIPE.save(true);
        }
        REPLAY_VIDEO_SWIPE_WITHOUT_BUTTON_MIGRATED.save(true);
    }

    /**
     * The liquid glass was a switch before the style of the glass was a list.
     */
    private static void migrateLiquidGlassToStyle() {
        if (DEPRECATED_LIQUID_GLASS.isSetToDefault()) return;
        GLASS_STYLE.save(GlassStyle.LIQUID);
        DEPRECATED_LIQUID_GLASS.resetToDefault();
    }

    /**
     * The launcher had a list of actions for each slot, and a number of slots that were used.
     */
    private static void migrateHoldGestureLauncherSlots() {
        boolean changed = !DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOT_COUNT.isSetToDefault();
        for (EnumSetting<LauncherAction> slot : DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOTS) {
            changed |= !slot.isSetToDefault();
        }
        if (!changed) return;

        final int count = Math.max(3, Math.min(DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOT_COUNT.get(),
                DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOTS.size()));
        List<String> actions = new ArrayList<>(count);
        for (EnumSetting<LauncherAction> slot : DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOTS.subList(0, count)) {
            if (!actions.contains(slot.get().name())) {
                actions.add(slot.get().name());
            }
        }
        HOLD_GESTURE_LAUNCHER_ACTIONS.save(String.join(",", actions));
        DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOT_COUNT.resetToDefault();
        for (EnumSetting<LauncherAction> slot : DEPRECATED_HOLD_GESTURE_LAUNCHER_SLOTS) {
            slot.resetToDefault();
        }
    }

    // Register SeekBar UI configs so the single shared SeekBarPreference class knows the
    // range, step, unit, integer setting that uses it.
    static {
        SeekBarPreference.register(new SeekBarConfig(WATCHED_VIDEO_PERCENTAGE,
                1, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(CAPTION_SCALE,
                30, 150, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(CAPTION_WIDTH,
                50, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(CAPTION_POSITION,
                -1, 100, 1, "%", 1, StringRef.sf("morphe_caption_position_automatic"), null));
        SeekBarPreference.register(new SeekBarConfig(BILINGUAL_CAPTION_SCALE,
                30, 150, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(BILINGUAL_CAPTION_WIDTH,
                50, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(BILINGUAL_CAPTION_POSITION,
                -1, 100, 1, "%", 1, StringRef.sf("morphe_caption_position_automatic"), null));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_ZONE_WIDTH,
                5, 50, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_OVERLAY_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_OVERLAY_TEXT_SIZE,
                1, 30, 1, "sp"));
        SeekBarPreference.register(new SeekBarConfig(MINIPLAYER_CLASSIC_OPACITY,
                25, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(MINIPLAYER_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_PLAYER_CONTROL_BUTTONS_TINT_INTENSITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(SHORTS_SEEKBAR_POSITION,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(SHORTS_SEEKBAR_SIDE_MARGIN,
                0, 48, 1, "dp"));
        SeekBarPreference.register(new SeekBarConfig(SHORTS_LIKE_PHOTO_SIZE,
                80, 145, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(TOP_BAR_GLASS_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_BOTTOM_MARGIN,
                0, 48, 2, "dp"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_HEIGHT,
                60, 160, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_WIDTH,
                50, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_BUTTON_SPACING,
                8, 96, 4, "dp"));
        SeekBarPreference.register(new SeekBarConfig(PLAYER_OVERLAY_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(PLAYER_CONTROL_BUTTONS_BACKGROUND_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_VOLUME_DISTANCE,
                1, 50, 1, ""));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_BRIGHTNESS_SENSITIVITY,
                1, 10, 1, ""));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_SPEED_SENSITIVITY,
                1, 50, 1, ""));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_SEEK_SENSITIVITY,
                50, 300, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(SWIPE_SPEED_ZONE_HEIGHT,
                5, 75, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(QUICK_ACTIONS_TOP_MARGIN,
                0, 32, 1, "dp"));
        SeekBarPreference.register(new SeekBarConfig(ENHANCED_AMBIENT_MODE_STRENGTH,
                10, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(ENHANCED_AMBIENT_MODE_SMOOTHING,
                0, 30, 1, "s", 10));
        SeekBarPreference.register(new SeekBarConfig(ENHANCED_AMBIENT_MODE_BLUR,
                0, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(ENHANCED_AMBIENT_MODE_DIM_DURATION,
                0, 10, 1, "s"));
        SeekBarPreference.register(new SeekBarConfig(CHANGE_FORM_FACTOR_CAR_DISPLAY_HIDE_NAVIGATION_BAR_DELAY,
                1, 60, 1, "s"));
        SeekBarPreference.register(new SeekBarConfig(VOT_ORIGINAL_AUDIO_VOLUME,
                0, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(VOT_TRANSLATION_VOLUME,
                0, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(VOT_MAX_SPEECH_RATE,
                10, 25, 1, "x", 10));
        SeekBarPreference.register(new SeekBarConfig(VIDEO_DELAY,
                -5000, 5000, 25, "ms"));
        SeekBarPreference.register(new SeekBarConfig(RIVE_SPLASH_SCREEN_DURATION,
                1000, 3000, 200, "s", 1000));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_FONT_SIZE,
                12, 40, 1, "sp"));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_OPACITY,
                10, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_TRAVEL_DURATION,
                3, 15, 1, "s"));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_DISPLAY_AREA,
                10, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_PORTRAIT_FONT_SIZE,
                12, 40, 1, "sp"));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_PORTRAIT_TRAVEL_DURATION,
                3, 15, 1, "s"));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_PORTRAIT_DISPLAY_AREA,
                10, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_MAX_LENGTH,
                10, NICONICO_COMMENTS_MAX_LENGTH_NO_LIMIT, 10, "", 1,
                StringRef.sf("morphe_no_limit")));
        SeekBarPreference.register(new SeekBarConfig(NICONICO_COMMENTS_MAX_REFRESH_RATE,
                30, NICONICO_COMMENTS_MAX_REFRESH_RATE_NO_LIMIT, 30, "Hz", 1,
                StringRef.sf("morphe_no_limit")));
        SeekBarPreference.register(new SeekBarConfig(REPLAY_VIDEO_SECONDS,
                1, 60, 1, "s"));
        SeekBarPreference.register(new SeekBarConfig(REPLAY_VIDEO_SLOW_SECONDS,
                1, 60, 1, "s"));
        SeekBarPreference.register(new SeekBarConfig(LIVE_CHAT_TRANSLATE_MAX_LENGTH,
                20, LIVE_CHAT_TRANSLATE_MAX_LENGTH_NO_LIMIT, 20, "", 1,
                StringRef.sf("morphe_no_limit")));
    }
}
