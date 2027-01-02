package app.morphe.extension.shared.settings;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static app.morphe.extension.shared.patches.AppCheckPatch.IS_YOUTUBE_MUSIC;
import static app.morphe.extension.shared.settings.Setting.ImportExport;
import static app.morphe.extension.shared.settings.Setting.migrateOldSettingToNew;
import static app.morphe.extension.shared.settings.Setting.parent;
import static app.morphe.extension.shared.settings.Setting.parentNot;
import static app.morphe.extension.shared.settings.Setting.parentsAll;

import androidx.annotation.Nullable;

import java.util.EnumSet;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.discordrpc.DiscordRpcPatch.ActivityName;
import app.morphe.extension.shared.discordrpc.DiscordRpcPatch.AnimatedArtworkAvailability;
import app.morphe.extension.shared.discordrpc.DiscordRpcPatch.CustomActivityNameAvailability;
import app.morphe.extension.shared.discordrpc.DiscordRpcPatch.StatusText;
import app.morphe.extension.shared.patches.BaseAppRefreshRatePatch.AppRefreshType;
import app.morphe.extension.shared.patches.BaseAppRefreshRatePatch.RefreshRateType;
import app.morphe.extension.shared.patches.CommentTranslatePatch.TranslationStyle;
import app.morphe.extension.shared.patches.CustomBrandingPatch;
import app.morphe.extension.shared.patches.CustomBrandingPatch.BrandingTheme;
import app.morphe.extension.shared.patches.CustomBrandingPatch.NotificationIconTheme;
import app.morphe.extension.shared.patches.CustomFontPatch.FontType;
import app.morphe.extension.shared.patches.DownloadMode;
import app.morphe.extension.shared.patches.ExportVideoDownloader.Codec;
import app.morphe.extension.shared.patches.MediaNotificationControlsPatch.PrevNextMode;
import app.morphe.extension.shared.patches.SkipSilencePatch.MinimumPause;
import app.morphe.extension.shared.patches.SplashAnimationPatch;
import app.morphe.extension.shared.patches.SplashAnimationPatch.SplashScreenAnimationStyle;
import app.morphe.extension.shared.patches.VideoEffectPresets;
import app.morphe.extension.shared.patches.components.LithoFilterPatch.LithoLogging;
import app.morphe.extension.shared.patches.glassmenus.GlassMenusPatch.GlassMenusAvailability;
import app.morphe.extension.shared.settings.preference.ExternalDownloaderPreference.ExternalDownloaderAvailability;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch.MicroGStreamSpoofing;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch.MicroGStreamSpoofingAvailability;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch.SpoofVideoStreamsAvailability;
import app.morphe.extension.shared.spoof.MicroGStreamSpoofingPatch.StatsForNerdsAvailability;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch.JavaScriptClientAvailability;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch.JavaScriptVariantAvailability;
import app.morphe.extension.shared.spoof.SpoofVideoStreamsPatch.WebsiteClientAvailability;
import app.morphe.extension.shared.spoof.js.JavaScriptVariant;
import app.morphe.extension.shared.theme.ThemeColorPatch.ThemeColorDark;
import app.morphe.extension.shared.theme.ThemeColorPatch.ThemeColorLight;
import app.morphe.extension.shared.translation.ChatTranslator.TranslationProvider;
import app.morphe.extension.shared.ui.glass.GlassStyle;

/**
 * Settings shared by YouTube and YouTube Music.
 * <p>
 * To ensure this class is loaded when the UI is created, app specific setting bundles should extend
 * or reference this class.
 */
public class SharedYouTubeSettings extends BaseSettings {

    public static final BooleanSetting SETTINGS_INITIALIZED = new BooleanSetting("morphe_settings_initialized", FALSE, false, ImportExport.EXCLUDE);

    // Network proxy
    // There are multiple endpoint calls due to the spoof video streams patch. Place the proxy settings first.
    public static final BooleanSetting PROXY_ENABLED = new BooleanSetting("morphe_proxy_enabled", FALSE, true);
    public static final StringSetting PROXY_HOST = new StringSetting("morphe_proxy_host", "", true, parent(PROXY_ENABLED));
    public static final IntegerSetting PROXY_PORT = new IntegerSetting("morphe_proxy_port", 8080, true, parent(PROXY_ENABLED));
    public static final BooleanSetting PROXY_HTTPS = new BooleanSetting("morphe_proxy_https", FALSE, true, parent(PROXY_ENABLED));
    public static final BooleanSetting PROXY_AUTH_ENABLED = new BooleanSetting("morphe_proxy_auth_enabled", FALSE, true, parent(PROXY_ENABLED));
    public static final StringSetting PROXY_AUTH_USERNAME = new StringSetting("morphe_proxy_auth_username", "", true, parent(PROXY_AUTH_ENABLED));
    public static final StringSetting PROXY_AUTH_PASSWORD = new StringSetting("morphe_proxy_auth_password", "", true, ImportExport.EXCLUDE, null, parent(PROXY_AUTH_ENABLED));
    public static final BooleanSetting PROXY_ALLOW_DIRECT_FALLBACK = new BooleanSetting("morphe_proxy_allow_direct_fallback", FALSE, true, parent(PROXY_ENABLED));

    public static final BooleanSetting DISABLE_DRC_AUDIO = new BooleanSetting("morphe_disable_drc_audio_stream", FALSE, true);
    public static final BooleanSetting DISABLE_LOUDNESS_NORMALIZATION = new BooleanSetting("morphe_disable_loudness_normalization", FALSE, true);
    public static final BooleanSetting FORCE_ORIGINAL_AUDIO = new BooleanSetting("morphe_force_original_audio", TRUE, true);
    public static final BooleanSetting IGNORE_AUDIO_FOCUS = new BooleanSetting("morphe_ignore_audio_focus", FALSE, true);
    public static final BooleanSetting PRIORITIZE_VIDEO_QUALITY = new BooleanSetting("morphe_prioritize_video_quality", TRUE, true, "morphe_prioritize_video_quality_dialog");
    public static final BooleanSetting SKIP_SILENCE = new BooleanSetting("morphe_skip_silence", FALSE, true);
    public static final EnumSetting<MinimumPause> SKIP_SILENCE_MINIMUM_PAUSE = new EnumSetting<>("morphe_skip_silence_minimum_pause", MinimumPause.MS_700, true, parent(SKIP_SILENCE));
    /**
     * Name of the selected effect of {@link #VIDEO_EFFECTS_CUSTOM}, or empty for no effect.
     */
    public static final StringSetting VIDEO_EFFECT = new StringSetting("morphe_video_effect", "");
    public static final StringSetting VIDEO_EFFECTS_CUSTOM = new StringSetting("morphe_video_effects_custom", VideoEffectPresets.DEFAULT_CUSTOM_EFFECTS);

    // Ads
    public static final BooleanSetting HIDE_FULLSCREEN_ADS = new BooleanSetting("morphe_hide_fullscreen_ads", TRUE);

    public static final BooleanSetting REMOVE_VIEWER_DISCRETION_DIALOG = new BooleanSetting("morphe_remove_viewer_discretion_dialog", FALSE, true);

    // Media notification controls
    public static final BooleanSetting DISABLE_NOTIFICATION_MEDIA_SEEKBAR = new BooleanSetting("morphe_disable_notification_media_seekbar", FALSE, true);
    public static final BooleanSetting HIDE_NOTIFICATION_MEDIA_PREV_NEXT = new BooleanSetting("morphe_hide_notification_media_prev_next", FALSE, true);
    public static final EnumSetting<PrevNextMode> NOTIFICATION_MEDIA_PREV_NEXT = new EnumSetting<>("morphe_notification_media_prev_next", PrevNextMode.CHANGE_VIDEO, true);
    public static final IntegerSetting SEEK_NOTIFICATION_MEDIA_REWIND_LENGTH = new IntegerSetting("morphe_seek_notification_media_rewind_length", 10, true, NOTIFICATION_MEDIA_PREV_NEXT.availability(PrevNextMode.SEEK));
    public static final IntegerSetting SEEK_NOTIFICATION_MEDIA_FAST_FORWARD_LENGTH = new IntegerSetting("morphe_seek_notification_media_fast_forward_length", 10, true, NOTIFICATION_MEDIA_PREV_NEXT.availability(PrevNextMode.SEEK));

    public static final BooleanSetting CHECK_WATCH_HISTORY_DOMAIN_NAME = new BooleanSetting("morphe_check_watch_history_domain_name", TRUE, false, ImportExport.EXCLUDE);

    // Theme
    public static final EnumSetting<ThemeColorDark> THEME_COLOR_DARK = new EnumSetting<>("morphe_theme_color_dark", ThemeColorDark.PURE_BLACK, true);
    public static final EnumSetting<ThemeColorLight> THEME_COLOR_LIGHT = new EnumSetting<>("morphe_theme_color_light", ThemeColorLight.WHITE, true);
    public static final StringSetting THEME_COLOR_DARK_CUSTOM = new StringSetting("morphe_theme_color_dark_custom", "#0F0F0F", true);
    public static final StringSetting THEME_COLOR_LIGHT_CUSTOM = new StringSetting("morphe_theme_color_light_custom", "#FFFFFF", true);
    public static final StringSetting THEME_COLOR_DARK_FOREGROUND = new StringSetting("morphe_theme_color_dark_foreground", "#FFFFFF", true);
    public static final StringSetting THEME_COLOR_LIGHT_FOREGROUND = new StringSetting("morphe_theme_color_light_foreground", "#000000", true);
    public static final StringSetting THEME_COLOR_DARK_ACCENT = new StringSetting("morphe_theme_color_dark_accent", "#FF0000", true);
    public static final StringSetting THEME_COLOR_LIGHT_ACCENT = new StringSetting("morphe_theme_color_light_accent", "#FF0000", true);
    public static final BooleanSetting MUSIC_LIGHT_THEME = new BooleanSetting("morphe_music_light_theme", FALSE, true);
    public static final BooleanSetting THEME_COLOR_CHANGE_FOREGROUND = new BooleanSetting("morphe_theme_color_change_foreground", FALSE, true);
    public static final BooleanSetting THEME_LAST_USED_DARK_MODE = new BooleanSetting("morphe_theme_last_used_dark_mode", Utils.isDarkModeEnabled(), false, ImportExport.EXCLUDE);
    public static final IntegerSetting THEME_LAST_SPLASH_SCREEN_INDEX = new IntegerSetting("morphe_theme_last_splash_screen_index", -1, false, ImportExport.EXCLUDE);

    // Custom branding
    public static final EnumSetting<SplashScreenAnimationStyle> SPLASH_SCREEN_STYLE = new EnumSetting<>("morphe_splash_screen_style", SplashAnimationPatch.getDefaultStyle(), true);
    public static final EnumSetting<BrandingTheme> CUSTOM_BRANDING_ICON = new EnumSetting<>("morphe_custom_branding_icon", CustomBrandingPatch.getDefaultIconStyle(), true, "morphe_custom_branding_icon_user_dialog_message");
    public static final EnumSetting<NotificationIconTheme> CUSTOM_BRANDING_NOTIFICATION_ICON = new EnumSetting<>("morphe_custom_branding_notification_icon", NotificationIconTheme.FOLLOW, true, "morphe_custom_branding_icon_user_dialog_message");
    public static final IntegerSetting CUSTOM_BRANDING_NAME = new IntegerSetting("morphe_custom_branding_name", CustomBrandingPatch.getDefaultAppNameIndex(), true);
    public static final StringSetting CUSTOM_BRANDING_ICON_PATCHED = new StringSetting("morphe_custom_branding_icon_patched", "", false, ImportExport.EXCLUDE);

    // Miscellaneous
    public static final EnumSetting<LithoLogging> DEBUG_LITHO = new EnumSetting<>("morphe_debug_litho", LithoLogging.DISABLED, false, "morphe_debug_litho_user_dialog_message", parentNot(DEBUG_LEVEL, DebugLevel.DISABLED));
    public static final BooleanSetting DISABLE_LITHO_THREAD_LIMIT = new BooleanSetting("morphe_disable_litho_thread_limit", FALSE, true, "morphe_disable_litho_thread_limit_user_dialog_message");
    public static final BooleanSetting DEBUG_SPANNABLE = new BooleanSetting("morphe_debug_spannable", FALSE, parentNot(DEBUG_LEVEL, DebugLevel.DISABLED));
    public static final BooleanSetting DISABLE_QUIC_PROTOCOL = new BooleanSetting("morphe_disable_quic_protocol", FALSE, true);
    public static final BooleanSetting SANITIZE_SHARING_LINKS = new BooleanSetting("morphe_sanitize_sharing_links", TRUE);
    public static final BooleanSetting REPLACE_MUSIC_LINKS_WITH_YOUTUBE = new BooleanSetting("morphe_replace_music_with_youtube", FALSE);
    public static final BooleanSetting REPLACE_LINKS_WITH_SHORTENER = new BooleanSetting("morphe_replace_links_with_shortener", FALSE);

    // Video quality
    public static final IntegerSetting VIDEO_QUALITY_DEFAULT_WIFI = new IntegerSetting("morphe_video_quality_default_wifi", -2);
    public static final IntegerSetting VIDEO_QUALITY_DEFAULT_MOBILE = new IntegerSetting("morphe_video_quality_default_mobile", -2);
    public static final BooleanSetting REMEMBER_VIDEO_QUALITY_LAST_SELECTED = new BooleanSetting("morphe_remember_video_quality_last_selected", FALSE);

    // MicroG
    public static final BooleanSetting MICROG_REMOTE_AUTH = new BooleanSetting("morphe_microg_remote_auth", TRUE, true);

    /**
     * Replaces {@link #SPOOF_VIDEO_STREAMS}, which is always off while this is not disabled.
     */
    public static final EnumSetting<MicroGStreamSpoofing> MICROG_STREAM_SPOOFING = new EnumSetting<>("morphe_microg_stream_spoofing", MicroGStreamSpoofing.getDefault(), true, new MicroGStreamSpoofingAvailability());
    public static final LongSetting MICROG_STREAM_SPOOFING_DIALOG_LAST_SHOWN = new LongSetting("morphe_microg_stream_spoofing_dialog_last_shown", 0L, false, ImportExport.EXCLUDE);

    // Spoof video streams
    public static final BooleanSetting SPOOF_VIDEO_STREAMS = new BooleanSetting("morphe_spoof_video_streams", TRUE, true, "morphe_spoof_video_streams_user_dialog_message", new SpoofVideoStreamsAvailability());
    public static final BooleanSetting SPOOF_VIDEO_STREAMS_STATS_FOR_NERDS = new BooleanSetting("morphe_spoof_video_streams_stats_for_nerds", TRUE, new StatsForNerdsAvailability());
    public static final BooleanSetting SPOOF_VIDEO_STREAMS_PLAYER_JS_QUACK = new BooleanSetting("morphe_spoof_video_streams_player_js_quack", TRUE, true, new JavaScriptClientAvailability());
    public static final EnumSetting<JavaScriptVariant> SPOOF_VIDEO_STREAMS_PLAYER_JS_VARIANT = new EnumSetting<>("morphe_spoof_video_streams_player_js_variant", JavaScriptVariant.HOUSE_BRAND, true, new JavaScriptVariantAvailability());
    public static final StringSetting SPOOF_VIDEO_STREAMS_PLAYER_JS_SCRIPTLETS = new StringSetting("morphe_spoof_video_streams_player_js_scriptlets", "", true, new JavaScriptVariantAvailability());
    public static final StringSetting SPOOF_VIDEO_STREAMS_WEBSITE_SCRIPTLETS = new StringSetting("morphe_spoof_video_streams_website_scriptlets", "", true, new WebsiteClientAvailability());
    public static final StringSetting SPOOF_VIDEO_STREAMS_PLAYER_JS_HASH_VALUE = new StringSetting("morphe_spoof_video_streams_player_js_hash_value", "", true, ImportExport.EXCLUDE);
    public static final LongSetting SPOOF_VIDEO_STREAMS_PLAYER_JS_SAVED_MILLISECONDS = new LongSetting("morphe_spoof_video_streams_player_js_saved_milliseconds", -1L, false, ImportExport.EXCLUDE);
    public static final StringSetting SPOOF_VIDEO_STREAMS_EDGE_VERSION = new StringSetting("morphe_spoof_video_streams_edge_version", "", false, ImportExport.EXCLUDE);
    public static final StringSetting SPOOF_VIDEO_STREAMS_WEBVIEW_VERSION = new StringSetting("morphe_spoof_video_streams_webview_version", "", false, ImportExport.EXCLUDE);
    public static final StringSetting SPOOF_VIDEO_STREAMS_WEBSITE_VERSION = new StringSetting("morphe_spoof_video_streams_website_version", "", false, ImportExport.EXCLUDE);
    public static final LongSetting SPOOF_VIDEO_STREAMS_WEBSITE_VERSION_SAVED_MILLISECONDS = new LongSetting("morphe_spoof_video_streams_website_version_saved_milliseconds", -1L, false, ImportExport.EXCLUDE);
    public static final StringSetting OAUTH2_REFRESH_TOKEN = new StringSetting("morphe_oauth2_refresh_token", "", false, ImportExport.EXCLUDE);
    public static final StringSetting SPOOF_VIDEO_STREAMS_CLIENT_IDS = new StringSetting("morphe_spoof_video_streams_clent_id", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting SPOOF_VIDEO_STREAMS_CLIENT_FAILING_DIALOG = new BooleanSetting("morphe_spoof_video_streams_client_failing_dialog", FALSE, false, ImportExport.EXCLUDE);
    public static final LongSetting SPOOF_VIDEO_STREAMS_CLIENT_FAILING_DIALOG_LAST_SHOWN = new LongSetting("morphe_spoof_video_streams_client_failing_dialog_last_shown", 0L, false, ImportExport.EXCLUDE);
    public static final BooleanSetting SPOOF_VIDEO_STREAMS_WEBVIEW_DIALOG = new BooleanSetting("morphe_spoof_video_streams_webview_dialog", TRUE, false, ImportExport.EXCLUDE);

    // Downloads
    public static final EnumSetting<DownloadMode> DOWNLOAD_MODE = new EnumSetting<>("morphe_download_mode", DownloadMode.IN_APP);
    // YouTube only.
    public static final BooleanSetting EXTERNAL_DOWNLOADER_OVERLAY_BUTTON = new BooleanSetting("morphe_external_downloader_overlay_button", FALSE, true);
    // YouTube Music only.
    public static final BooleanSetting EXTERNAL_DOWNLOADER_MENU = new BooleanSetting("morphe_external_downloader_menu", FALSE, DOWNLOAD_MODE.availability(DownloadMode.DEFAULT, DownloadMode.IN_APP, DownloadMode.EXPORT));
    public static final StringSetting EXTERNAL_DOWNLOADER_PACKAGE_NAME = new StringSetting("morphe_external_downloader_name", "com.deniscerri.ytdl" /* YTDLnis */, new ExternalDownloaderAvailability());
    public static final BooleanSetting DOWNLOAD_FORCE_4K = new BooleanSetting("morphe_download_force_4k", FALSE, DOWNLOAD_MODE.availability(DownloadMode.IN_APP));
    // Only YouTube Music has a preference for this.
    public static final BooleanSetting DOWNLOAD_FORCE_1080P = new BooleanSetting("morphe_download_force_1080p", FALSE, DOWNLOAD_MODE.availability(DownloadMode.IN_APP));
    // Language of the audio track in-app downloads save, such as "ru", or "original" for the original track.
    // Empty saves the default track.
    public static final StringSetting DOWNLOAD_AUDIO_LANGUAGE = new StringSetting("morphe_download_audio_language", "", DOWNLOAD_MODE.availability(DownloadMode.IN_APP));
    // YouTube only saves videos in the app with these download modes.
    // YouTube Music also saves songs with smart downloads, with any download mode.
    public static final StringSetting EXPORT_DOWNLOAD_FOLDER = new StringSetting("morphe_export_download_folder", "",
            IS_YOUTUBE_MUSIC ? null : DOWNLOAD_MODE.availability(DownloadMode.DEFAULT, DownloadMode.IN_APP, DownloadMode.EXPORT));
    // Choices last picked in the dialog of the Export to documents download mode.
    // A quality of 0 is audio only, which YouTube Music picks at first.
    public static final IntegerSetting DOWNLOAD_EXPORT_QUALITY = new IntegerSetting("morphe_download_export_quality", IS_YOUTUBE_MUSIC ? 0 : 1080);
    public static final IntegerSetting DOWNLOAD_EXPORT_FPS = new IntegerSetting("morphe_download_export_fps", 60);
    public static final BooleanSetting DOWNLOAD_EXPORT_HDR = new BooleanSetting("morphe_download_export_hdr", FALSE);
    public static final EnumSetting<Codec> DOWNLOAD_EXPORT_VIDEO_CODEC = new EnumSetting<>("morphe_download_export_video_codec", Codec.H264);
    public static final EnumSetting<Codec> DOWNLOAD_EXPORT_AUDIO_CODEC = new EnumSetting<>("morphe_download_export_audio_codec", Codec.AAC);
    // Language of the dubbed audio track picked last, such as "es". Empty picks the original track.
    public static final StringSetting DOWNLOAD_EXPORT_AUDIO_LANGUAGE = new StringSetting("morphe_download_export_audio_language", "");

    // Spoof app version
    public static final BooleanSetting SPOOF_APP_VERSION = new BooleanSetting("morphe_spoof_app_version", FALSE, true, "morphe_spoof_app_version_user_dialog_message");
    public static final StringSetting SPOOF_APP_VERSION_TARGET = new StringSetting("morphe_spoof_app_version_target", getDefaultSpoofAppVersionTarget(), true, parent(SPOOF_APP_VERSION));

    public static final StringSetting APP_REFRESH_RATE = new StringSetting("morphe_app_refresh_rate", "DEFAULT", true);
    public static final EnumSetting<AppRefreshType> APP_REFRESH_RATE_TYPE = new EnumSetting<>("morphe_app_refresh_rate_type", AppRefreshType.ALWAYS, true, new RefreshRateType());

    // Glass menus
    public static final BooleanSetting GLASS_MENUS = new BooleanSetting("morphe_glass_menus", FALSE, false, new GlassMenusAvailability());
    public static final IntegerSetting GLASS_MENUS_OPACITY = new IntegerSetting("morphe_glass_menus_opacity", 30, false, parentsAll(parent(GLASS_MENUS), new GlassMenusAvailability()));
    public static final IntegerSetting GLASS_MENUS_BLUR = new IntegerSetting("morphe_glass_menus_blur", 24, false, parentsAll(parent(GLASS_MENUS), new GlassMenusAvailability()));
    public static final IntegerSetting GLASS_MENUS_DIM = new IntegerSetting("morphe_glass_menus_dim", 20, false, parentsAll(parent(GLASS_MENUS), new GlassMenusAvailability()));

    // Glass style
    public static final EnumSetting<GlassStyle> GLASS_STYLE = new EnumSetting<>("morphe_glass_style", GlassStyle.FROSTED, true);
    public static final IntegerSetting LIQUID_GLASS_TINT_OPACITY = new IntegerSetting("morphe_liquid_glass_tint_opacity", 20, GLASS_STYLE.availability(GlassStyle.LIQUID));

    // Custom font
    public static final EnumSetting<FontType> CUSTOM_FONT_TYPE = new EnumSetting<>("morphe_custom_font_type", FontType.DEFAULT, true);
    public static final StringSetting CUSTOM_FONT_FILE = new StringSetting("morphe_custom_font_file", "", CUSTOM_FONT_TYPE.availability(FontType.CUSTOM));

    // Comment translation
    public static final BooleanSetting COMMENT_TRANSLATE = new BooleanSetting("morphe_comment_translate", FALSE);
    public static final EnumSetting<TranslationStyle> COMMENT_TRANSLATE_STYLE = new EnumSetting<>("morphe_comment_translate_style", TranslationStyle.ORIGINAL_AND_TRANSLATED, parent(COMMENT_TRANSLATE));

    // Translation
    public static final StringSetting TRANSLATE_LANGUAGE = new StringSetting("morphe_translate_language", "default");
    public static final StringSetting TRANSLATE_EXCLUDE = new StringSetting("morphe_translate_exclude", "");
    public static final EnumSetting<TranslationProvider> TRANSLATE_PROVIDER = new EnumSetting<>("morphe_translate_provider", TranslationProvider.GOOGLE);
    public static final StringSetting TRANSLATE_DEEPL_API_KEY = new StringSetting("morphe_translate_deepl_api_key", "", ImportExport.INCLUDE_SENSITIVE, parentNot(TRANSLATE_PROVIDER, TranslationProvider.GOOGLE));

    // Return YouTube Dislike
    public static final BooleanSetting RYD_ENABLED = new BooleanSetting("morphe_ryd_enabled", TRUE, true);
    public static final StringSetting RYD_USER_ID = new StringSetting("morphe_ryd_user_id", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting RYD_DISLIKE_PERCENTAGE = new BooleanSetting("morphe_ryd_dislike_percentage", FALSE, true, parent(RYD_ENABLED));
    public static final BooleanSetting RYD_ESTIMATED_LIKE = new BooleanSetting("morphe_ryd_estimated_like", TRUE, true, parent(RYD_ENABLED));
    public static final BooleanSetting RYD_TOAST_ON_CONNECTION_ERROR = new BooleanSetting("morphe_ryd_toast_on_connection_error", TRUE, parent(RYD_ENABLED));
    public static final LongSetting GMS_CORE_UPDATE_DIALOG_LAST_SHOWN = new LongSetting("morphe_gms_core_update_dialog_last_shown", 0L, false, ImportExport.EXCLUDE);
    public static final StringSetting GMS_CORE_IGNORED_CONFLICTS = new StringSetting("morphe_gms_core_conflict_dialog_ignored", "", false, ImportExport.EXCLUDE);

    // Discord Rich Presence
    public static final BooleanSetting DISCORD_RPC_ENABLED = new BooleanSetting("morphe_discord_rpc_enabled", FALSE, true);
    public static final EnumSetting<ActivityName> DISCORD_RPC_ACTIVITY_NAME = new EnumSetting<>("morphe_discord_rpc_activity_name",
            IS_YOUTUBE_MUSIC ? ActivityName.YT_MUSIC_MORPHE : ActivityName.YOUTUBE_MORPHE, false, parent(DISCORD_RPC_ENABLED));
    public static final StringSetting DISCORD_RPC_CUSTOM_ACTIVITY_NAME = new StringSetting("morphe_discord_rpc_custom_activity_name",
            IS_YOUTUBE_MUSIC ? "YouTube Music" : "YouTube", false, new CustomActivityNameAvailability());
    public static final StringSetting DISCORD_RPC_DETAILS_TEMPLATE = new StringSetting("morphe_discord_rpc_details_template",
            IS_YOUTUBE_MUSIC ? "{song.name}" : "{video.name}", false, parent(DISCORD_RPC_ENABLED));
    public static final StringSetting DISCORD_RPC_STATE_TEMPLATE = new StringSetting("morphe_discord_rpc_state_template",
            IS_YOUTUBE_MUSIC ? "{artist.name}" : "{channel.name}", false, parent(DISCORD_RPC_ENABLED));
    public static final EnumSetting<StatusText> DISCORD_RPC_STATUS_TEXT = new EnumSetting<>("morphe_discord_rpc_status_text", StatusText.ACTIVITY_NAME, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_LINK_TITLE = new BooleanSetting("morphe_discord_rpc_link_title", TRUE, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_LINK_AUTHOR = new BooleanSetting("morphe_discord_rpc_link_author", FALSE, false, parent(DISCORD_RPC_ENABLED));
    public static final StringSetting DISCORD_RPC_EXCLUDED_AUTHORS = new StringSetting("morphe_discord_rpc_excluded_authors", "", false, parent(DISCORD_RPC_ENABLED));
    public enum DiscordDisplayText { PLAYER_NAME, ARTIST_LINE, TITLE_LINE }

    public static final EnumSetting<DiscordDisplayText> DISCORD_RPC_DISPLAY_TEXT = new EnumSetting<>("morphe_discord_rpc_display_text", DiscordDisplayText.PLAYER_NAME, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_FREEZE_WHEN_PAUSED = new BooleanSetting("morphe_discord_rpc_freeze_when_paused", TRUE, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_LINK_TITLE = new BooleanSetting("morphe_discord_rpc_link_title", TRUE, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_LINK_ARTIST = new BooleanSetting("morphe_discord_rpc_link_artist", FALSE, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_HIDE_WHEN_PAUSED = new BooleanSetting("morphe_discord_rpc_hide_when_paused", TRUE, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_ANIMATED_ARTWORK = new BooleanSetting("morphe_discord_rpc_animated_artwork", FALSE, false, new AnimatedArtworkAvailability());
    // YouTube Music only.
    public static final BooleanSetting DISCORD_RPC_SHOW_ALBUM = new BooleanSetting("morphe_discord_rpc_show_album", FALSE, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_SHOW_BUTTONS = new BooleanSetting("morphe_discord_rpc_show_buttons", TRUE, false, parent(DISCORD_RPC_ENABLED));
    public static final StringSetting DISCORD_RPC_BUTTON_LABEL = new StringSetting("morphe_discord_rpc_button_label",
            IS_YOUTUBE_MUSIC ? "Listen on YouTube Music" : "Watch on YouTube", false, parentsAll(DISCORD_RPC_ENABLED, DISCORD_RPC_SHOW_BUTTONS));
    public static final BooleanSetting DISCORD_RPC_SHOW_TIMESTAMPS = new BooleanSetting("morphe_discord_rpc_show_timestamps", TRUE, false, parent(DISCORD_RPC_ENABLED));
    public static final BooleanSetting DISCORD_RPC_TIMESTAMPS_WHEN_PAUSED = new BooleanSetting("morphe_discord_rpc_timestamps_when_paused", FALSE, false,
            parentsAll(parent(DISCORD_RPC_ENABLED), parent(DISCORD_RPC_SHOW_TIMESTAMPS), parentNot(DISCORD_RPC_HIDE_WHEN_PAUSED)));
    public static final StringSetting DISCORD_RPC_ACCESS_TOKEN = new StringSetting("morphe_discord_rpc_access_token", "", false, ImportExport.EXCLUDE);
    public static final StringSetting DISCORD_RPC_REFRESH_TOKEN = new StringSetting("morphe_discord_rpc_refresh_token", "", false, ImportExport.EXCLUDE);
    public static final LongSetting DISCORD_RPC_TOKEN_EXPIRY = new LongSetting("morphe_discord_rpc_token_expiry", 0L, false, ImportExport.EXCLUDE);
    public static final StringSetting DISCORD_RPC_USER_NAME = new StringSetting("morphe_discord_rpc_user_name", "", false, ImportExport.EXCLUDE);
    public static final StringSetting DISCORD_RPC_LOGIN_STATE = new StringSetting("morphe_discord_rpc_login_state", "", false, ImportExport.EXCLUDE);
    public static final StringSetting DISCORD_RPC_LOGIN_VERIFIER = new StringSetting("morphe_discord_rpc_login_verifier", "", false, ImportExport.EXCLUDE);

    // Migration
    private static final BooleanSetting DEPRECATED_VIDEO_QUALITY_PRIORITIZE = new BooleanSetting("morphe_video_quality_prioritize", TRUE);
    private static final BooleanSetting DEPRECATED_DISABLE_DRC_AUDIO = new BooleanSetting("morphe_disable_drc_audio", FALSE);
    private static final BooleanSetting DEPRECATED_SEEK_NOTIFICATION_MEDIA_PREV_NEXT = new BooleanSetting("morphe_seek_notification_media_prev_next", FALSE, true);
    private static final BooleanSetting DEPRECATED_DEBUG_PROTOBUFFER = new BooleanSetting("morphe_debug_protobuffer", FALSE, false, ImportExport.EXCLUDE);
    private static final EnumSetting<SplashScreenAnimationStyle> DEPRECATED_SPLASH_SCREEN_ANIMATION_STYLE = new EnumSetting<>("morphe_splash_screen_animation_style", SplashScreenAnimationStyle.FPS_60_ONE_SECOND);
    private static final BooleanSetting DEPRECATED_GMS_CORE_REMOTE_AUTH = new BooleanSetting("morphe_gms_core_remote_auth", TRUE, true);
    // Discord Rich Presence settings of YouTube Music, before the patch was shared.
    private static final BooleanSetting DEPRECATED_MUSIC_DISCORD_RPC_ENABLED = new BooleanSetting("morphe_music_discord_rpc_enabled", FALSE);
    private static final StringSetting DEPRECATED_MUSIC_DISCORD_RPC_ACTIVITY_NAME = new StringSetting("morphe_music_discord_rpc_activity_name", "");
    private static final StringSetting DEPRECATED_MUSIC_DISCORD_RPC_DETAILS_TEMPLATE = new StringSetting("morphe_music_discord_rpc_details_template", "{song.name}");
    private static final StringSetting DEPRECATED_MUSIC_DISCORD_RPC_STATE_TEMPLATE = new StringSetting("morphe_music_discord_rpc_state_template", "{artist.name}");
    private static final BooleanSetting DEPRECATED_MUSIC_DISCORD_RPC_HIDE_WHEN_PAUSED = new BooleanSetting("morphe_music_discord_rpc_hide_when_paused", TRUE);
    private static final BooleanSetting DEPRECATED_MUSIC_DISCORD_RPC_SHOW_ALBUM = new BooleanSetting("morphe_music_discord_rpc_show_album", FALSE);
    private static final BooleanSetting DEPRECATED_MUSIC_DISCORD_RPC_SHOW_BUTTONS = new BooleanSetting("morphe_music_discord_rpc_show_buttons", TRUE);
    private static final StringSetting DEPRECATED_MUSIC_DISCORD_RPC_BUTTON_LABEL = new StringSetting("morphe_music_discord_rpc_button_label", "Listen on YouTube Music");
    private static final BooleanSetting DEPRECATED_MUSIC_DISCORD_RPC_SHOW_TIMESTAMPS = new BooleanSetting("morphe_music_discord_rpc_show_timestamps", TRUE);
    private static final StringSetting DEPRECATED_MUSIC_DISCORD_RPC_ACCESS_TOKEN = new StringSetting("morphe_music_discord_rpc_access_token", "", false, ImportExport.EXCLUDE);
    private static final StringSetting DEPRECATED_MUSIC_DISCORD_RPC_REFRESH_TOKEN = new StringSetting("morphe_music_discord_rpc_refresh_token", "", false, ImportExport.EXCLUDE);
    private static final LongSetting DEPRECATED_MUSIC_DISCORD_RPC_TOKEN_EXPIRY = new LongSetting("morphe_music_discord_rpc_token_expiry", 0L, false, ImportExport.EXCLUDE);
    private static final StringSetting DEPRECATED_MUSIC_DISCORD_RPC_USER_NAME = new StringSetting("morphe_music_discord_rpc_user_name", "", false, ImportExport.EXCLUDE);

    static {
        SeekBarPreference.register(new SeekBarConfig(GLASS_MENUS_OPACITY,
                0, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_MENUS_BLUR,
                4, 60, 2, "dp"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_MENUS_DIM,
                0, 80, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(LIQUID_GLASS_TINT_OPACITY,
                0, 60, 1, "%"));

        // The settings can be different after an import, such as the ones of YouTube in YouTube Music.
        if (!MICROG_STREAM_SPOOFING.isAvailable()) {
            if (MICROG_STREAM_SPOOFING.get() != MicroGStreamSpoofing.DISABLED) {
                MICROG_STREAM_SPOOFING.resetToDefault();
                SPOOF_VIDEO_STREAMS.save(true);
            }
        } else if (IS_YOUTUBE_MUSIC && MICROG_STREAM_SPOOFING.get() == MicroGStreamSpoofing.LOCAL) {
            MICROG_STREAM_SPOOFING.resetToDefault();
        }
        if (MICROG_STREAM_SPOOFING.get() != MicroGStreamSpoofing.DISABLED) {
            SPOOF_VIDEO_STREAMS.save(false);
        }

        // TODO: Eventually remove these migrations
        migrateOldSettingToNew(DEPRECATED_VIDEO_QUALITY_PRIORITIZE, PRIORITIZE_VIDEO_QUALITY);
        if (DEPRECATED_DISABLE_DRC_AUDIO.get()) {
            DISABLE_DRC_AUDIO.save(true);
            DISABLE_LOUDNESS_NORMALIZATION.save(true);
            DEPRECATED_DISABLE_DRC_AUDIO.resetToDefault();
        }
        // YouTube Music still uses the switch that hides the buttons.
        if (!IS_YOUTUBE_MUSIC) {
            migrateSwitchesToList(HIDE_NOTIFICATION_MEDIA_PREV_NEXT, DEPRECATED_SEEK_NOTIFICATION_MEDIA_PREV_NEXT,
                    NOTIFICATION_MEDIA_PREV_NEXT, PrevNextMode.HIDE, PrevNextMode.SEEK, PrevNextMode.HIDE);
        }
        if (DEPRECATED_DEBUG_PROTOBUFFER.get()) {
            DEBUG_LITHO.save(LithoLogging.PATH_AND_BUFFER);
            DEPRECATED_DEBUG_PROTOBUFFER.resetToDefault();
        }

        // The styles of the original animation used to play the Morphe animation of an icon that has
        // one, and now always play the original animation. The Morphe styles play the Morphe animation.
        SplashScreenAnimationStyle splashStyle = DEPRECATED_SPLASH_SCREEN_ANIMATION_STYLE.get();
        if (!DEPRECATED_SPLASH_SCREEN_ANIMATION_STYLE.isSetToDefault()
                && EnumSet.range(SplashScreenAnimationStyle.FPS_60_ONE_SECOND,
                        SplashScreenAnimationStyle.FPS_30_BLACK_AND_WHITE).contains(splashStyle)
                && CustomBrandingPatch.iconHasStartupAnimation()) {
            DEPRECATED_SPLASH_SCREEN_ANIMATION_STYLE.save(splashStyle.isMonochrome
                    ? SplashScreenAnimationStyle.MORPHE_MONOCHROME
                    : SplashScreenAnimationStyle.MORPHE_COLOR);
        }
        migrateOldSettingToNew(DEPRECATED_SPLASH_SCREEN_ANIMATION_STYLE, SPLASH_SCREEN_STYLE);
        migrateOldSettingToNew(DEPRECATED_GMS_CORE_REMOTE_AUTH, MICROG_REMOTE_AUTH);

        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_ENABLED, DISCORD_RPC_ENABLED);
        migrateMusicDiscordActivityName();
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_DETAILS_TEMPLATE, DISCORD_RPC_DETAILS_TEMPLATE);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_STATE_TEMPLATE, DISCORD_RPC_STATE_TEMPLATE);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_HIDE_WHEN_PAUSED, DISCORD_RPC_HIDE_WHEN_PAUSED);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_SHOW_ALBUM, DISCORD_RPC_SHOW_ALBUM);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_SHOW_BUTTONS, DISCORD_RPC_SHOW_BUTTONS);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_BUTTON_LABEL, DISCORD_RPC_BUTTON_LABEL);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_SHOW_TIMESTAMPS, DISCORD_RPC_SHOW_TIMESTAMPS);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_ACCESS_TOKEN, DISCORD_RPC_ACCESS_TOKEN);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_REFRESH_TOKEN, DISCORD_RPC_REFRESH_TOKEN);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_TOKEN_EXPIRY, DISCORD_RPC_TOKEN_EXPIRY);
        migrateOldSettingToNew(DEPRECATED_MUSIC_DISCORD_RPC_USER_NAME, DISCORD_RPC_USER_NAME);
    }

    /**
     * Migrates two switches that were merged into one list. The list must be off by default, like the first switch.
     *
     * @param onlySecond Null if the second switch did nothing without the first one.
     */
    protected static <T> void migrateSwitchesToList(BooleanSetting first, BooleanSetting second, Setting<T> list,
                                                    T onlyFirst, @Nullable T onlySecond, T both) {
        T value = first.get()
                ? (second.get() ? both : onlyFirst)
                : (second.get() ? onlySecond : null);
        if (value != null) {
            list.save(value);
        }
        first.resetToDefault();
        second.resetToDefault();
    }

    /**
     * The activity names from the track were named ARTIST and SONG_TITLE.
     */
    private static void migrateMusicDiscordActivityName() {
        if (DEPRECATED_MUSIC_DISCORD_RPC_ACTIVITY_NAME.isSetToDefault()) return;

        String name = DEPRECATED_MUSIC_DISCORD_RPC_ACTIVITY_NAME.get();
        ActivityName activityName = switch (name) {
            case "ARTIST" -> ActivityName.AUTHOR;
            case "SONG_TITLE" -> ActivityName.TITLE;
            default -> ActivityName.valueOf(name);
        };
        DISCORD_RPC_ACTIVITY_NAME.save(activityName);
        DEPRECATED_MUSIC_DISCORD_RPC_ACTIVITY_NAME.resetToDefault();
    }

    @SuppressWarnings("SameReturnValue")
    private static String getDefaultSpoofAppVersionTarget() {
        return ""; // Modified during patching.
    }
}
