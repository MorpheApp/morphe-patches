package app.morphe.extension.music.settings;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static app.morphe.extension.shared.settings.Setting.ImportExport;
import static app.morphe.extension.shared.settings.Setting.migrateOldSettingToNew;
import static app.morphe.extension.shared.settings.Setting.parent;
import static app.morphe.extension.shared.settings.Setting.parentNot;
import static app.morphe.extension.shared.settings.Setting.parentsAll;
import static app.morphe.extension.shared.settings.Setting.parentsAny;
import static app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour.IGNORE;
import static app.morphe.extension.shared.sponsorblock.objects.CategoryBehaviour.SKIP_AUTOMATICALLY;
import static app.morphe.extension.shared.ui.glass.GlassStyle.parentGlass;
import static app.morphe.extension.shared.ui.glass.GlassStyle.parentGlassNot;

import android.os.Build;

import java.util.List;

import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.patches.ChangeHeaderPatch.HeaderLogo;
import app.morphe.extension.music.patches.ChangeMiniplayerColorPatch;
import app.morphe.extension.music.patches.ChangeStartPagePatch.StartPage;
import app.morphe.extension.music.patches.CrossfadePatch.CrossFadeDuration;
import app.morphe.extension.music.patches.CrossfadePatch.PauseFadeDuration;
import app.morphe.extension.music.patches.CrossfadePatch.SeekCrossfadeDuration;
import app.morphe.extension.music.patches.EnableAudioVideoSwitchPatch.BackgroundSearchMode;
import app.morphe.extension.music.patches.MiniplayerTopProgressBarPatch.TopProgressBarAvailability;
import app.morphe.extension.music.patches.NavigationBarPatch.BackAction;
import app.morphe.extension.music.patches.PlaylistTrackTapPatch.TapAction;
import app.morphe.extension.music.patches.SpectrogramColors;
import app.morphe.extension.music.patches.SpectrogramPatch.SpectrogramButton;
import app.morphe.extension.music.patches.SpectrogramQuality;
import app.morphe.extension.music.patches.animatedartwork.AnimatedArtworkPatch.ArtworkSource;
import app.morphe.extension.music.patches.casting.TrackChange;
import app.morphe.extension.music.patches.lyrics.ExportLyricsProvider;
import app.morphe.extension.music.patches.lyrics.derive.AiProtocol;
import app.morphe.extension.music.patches.lyrics.derive.CoverStyleConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsTuningConfig;
import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.patches.lyrics.derive.ProcessingProviders;
import app.morphe.extension.music.patches.lyrics.derive.WordCloudStopwords;
import app.morphe.extension.music.patches.lyrics.model.LyricsFilterDefaults;
import app.morphe.extension.music.patches.lyrics.model.LyricsHiddenLines;
import app.morphe.extension.music.patches.lyrics.model.LyricsScrollAnimation;
import app.morphe.extension.music.patches.lyrics.model.MiniLyricsFormatter;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.StyleAvailability;
import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine.CleanupMode;
import app.morphe.extension.music.patches.smartdownloads.SmartCleanupEngine.StorageMode;
import app.morphe.extension.music.patches.smartdownloads.SmartDownloadsManager;
import app.morphe.extension.music.patches.smartdownloads.sync.SmartSyncManager;
import app.morphe.extension.music.patches.soundproof.domain.AiDetectionPolicy;
import app.morphe.extension.music.patches.uploaddate.ShowUploadDatePatch.UploadDateFormat;
import app.morphe.extension.music.sponsorblock.MusicSponsorBlockConfig;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.DownloadMode;
import app.morphe.extension.shared.patches.SettingsButtonMode;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.FloatSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.LongSetting;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.ColorListPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.sponsorblock.SegmentPlaybackController.SponsorBlockDuration;
import app.morphe.extension.shared.spoof.ClientType;
import app.morphe.extension.shared.ui.glass.GlassStyle.GlassStyleAvailability;

@SuppressWarnings("unused")
public class Settings extends SharedYouTubeSettings {

    // Ads
    public static final BooleanSetting HIDE_GET_PREMIUM_LABEL = new BooleanSetting("morphe_music_hide_get_premium_label", TRUE, true);
    public static final BooleanSetting HIDE_MUSIC_PREMIUM_PROMOTIONS = new BooleanSetting("morphe_music_hide_music_premium_promotions", TRUE, true);
    public static final BooleanSetting HIDE_VIDEO_ADS = new BooleanSetting("morphe_music_hide_video_ads", TRUE, true);

    // Feed
    public static final BooleanSetting HIDE_ASK_FOR_MUSIC_SHELF= new BooleanSetting("morphe_music_hide_ask_for_music_shelf", FALSE, true);
    public static final BooleanSetting HIDE_DOWNLOAD_BUTTON_IN_PODCAST = new BooleanSetting("morphe_music_hide_podcast_episode_download_button", FALSE, true);
    public static final BooleanSetting HIDE_EXPLORE_SHELF = new BooleanSetting("morphe_music_hide_explore_shelf", FALSE, true);
    public static final BooleanSetting HIDE_FILTER_BAR = new BooleanSetting("morphe_music_hide_filter_bar", FALSE, true);
    public static final BooleanSetting HIDE_FLOATING_PLAY_BUTTON = new BooleanSetting("morphe_music_hide_floating_play_button", FALSE, true);
    public static final BooleanSetting HIDE_GRID_SHELVES = new BooleanSetting("morphe_music_hide_grid_shelves", FALSE, true);
    public static final BooleanSetting HIDE_HORIZONTAL_SHELVES = new BooleanSetting("morphe_music_hide_horizontal_shelves", FALSE, true);
    public static final BooleanSetting HIDE_LIBRARY_EPISODES_FOR_LATER = new BooleanSetting("morphe_music_hide_library_episodes_for_later", FALSE, true);
    public static final BooleanSetting HIDE_LIBRARY_LIKED_MUSIC = new BooleanSetting("morphe_music_hide_library_liked_music", FALSE, true);
    public static final BooleanSetting HIDE_LIBRARY_ARTISTS = new BooleanSetting("morphe_music_hide_library_artists", FALSE, true);
    public static final BooleanSetting HIDE_LIST_SHELVES = new BooleanSetting("morphe_music_hide_list_shelves", FALSE, true);
    public static final BooleanSetting HIDE_NEW_BUTTON = new BooleanSetting("morphe_music_hide_new_button", FALSE, true);
    public static final BooleanSetting HIDE_NEW_FROM_SHELF = new BooleanSetting("morphe_music_hide_new_from_shelf", FALSE, true);
    public static final BooleanSetting HIDE_NO_CONNECTION_BAR = new BooleanSetting("morphe_music_hide_no_connection_bar", FALSE, true);
    public static final BooleanSetting HIDE_PLAYLIST_SHELVES = new BooleanSetting("morphe_music_hide_playlist_shelves", FALSE, true);
    public static final BooleanSetting HIDE_SPEED_DIAL_SHELF = new BooleanSetting("morphe_music_hide_speed_dial_shelf", FALSE, true);
    public static final BooleanSetting HIDE_YOU_MAY_ALSO_LIKE_SECTION = new BooleanSetting("morphe_music_hide_you_may_also_like_section", FALSE, true);
    public static final BooleanSetting HIDE_YOUR_DOWNLOADS_SHELF = new BooleanSetting("morphe_music_hide_your_downloads_shelf", FALSE, true);

    // General
    public static final BooleanSetting PAUSE_WHEN_MUTED = new BooleanSetting("morphe_music_pause_when_muted", FALSE, true);
    public static final BooleanSetting CASTING = new BooleanSetting("morphe_music_casting", FALSE, true);
    public static final EnumSetting<TrackChange> CASTING_UPNP_TRACK_CHANGE = new EnumSetting<>("morphe_music_casting_upnp_track_change", TrackChange.QUEUE, parent(CASTING));
    public static final EnumSetting<TrackChange> CASTING_CAST_TRACK_CHANGE = new EnumSetting<>("morphe_music_casting_cast_track_change", TrackChange.QUEUE, parent(CASTING));
    public static final IntegerSetting CASTING_TRACK_START_CORRECTION = new IntegerSetting("morphe_music_casting_track_start_correction", 0, parent(CASTING));

    // General (Layout)
    public static final EnumSetting<StartPage> CHANGE_START_PAGE = new EnumSetting<>("morphe_change_start_page", StartPage.DEFAULT, true);
    public static final BooleanSetting FORCE_PORTRAIT_ORIENTATION = new BooleanSetting("morphe_music_force_portrait_orientation", FALSE, true);
    public static final EnumSetting<HeaderLogo> HEADER_LOGO = new EnumSetting<>("morphe_header_logo", HeaderLogo.DEFAULT, true);

    // Custom filter
    public static final BooleanSetting CUSTOM_FILTER = new BooleanSetting("morphe_music_custom_filter", FALSE);
    public static final StringSetting CUSTOM_FILTER_STRINGS = new StringSetting("morphe_music_custom_filter_strings", "", true, parent(CUSTOM_FILTER));

    // Navigation bar
    public static final EnumSetting<BackAction> BACK_ACTION = new EnumSetting<>("morphe_music_back_action", BackAction.CLOSE_APP, true);
    public static final BooleanSetting HIDE_NAVIGATION_BAR = new BooleanSetting("morphe_music_hide_navigation_bar", FALSE, true);
    public static final StringSetting NAVIGATION_BUTTONS_ORDER = new StringSetting("morphe_music_navigation_buttons_order", "", true, parentNot(HIDE_NAVIGATION_BAR));
    public static final StringSetting NAVIGATION_BUTTONS_DISCOVERED = new StringSetting("morphe_music_navigation_buttons_discovered", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting HIDE_NAVIGATION_BAR_HOME_BUTTON = new BooleanSetting("morphe_music_hide_navigation_bar_home_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_NAVIGATION_BAR_SAMPLES_BUTTON = new BooleanSetting("morphe_music_hide_navigation_bar_samples_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_NAVIGATION_BAR_EXPLORE_BUTTON = new BooleanSetting("morphe_music_hide_navigation_bar_explore_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_NAVIGATION_BAR_LIBRARY_BUTTON = new BooleanSetting("morphe_music_hide_navigation_bar_library_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_NAVIGATION_BAR_UPGRADE_BUTTON = new BooleanSetting("morphe_music_hide_navigation_bar_upgrade_button", TRUE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting RESTORE_NAVIGATION_BAR_SAMPLES_TAB = new BooleanSetting("morphe_music_restore_navigation_bar_samples_tab", FALSE, true, parentsAll(parentNot(HIDE_NAVIGATION_BAR_SAMPLES_BUTTON), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting SHOW_NAVIGATION_BAR_SUBSCRIPTIONS_BUTTON = new BooleanSetting("morphe_music_show_navigation_bar_subscriptions_button", TRUE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final StringSetting SUBSCRIPTIONS_SEEN_ENTRIES = new StringSetting("morphe_music_subscriptions_seen_entries", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON = new BooleanSetting("morphe_music_show_navigation_bar_downloads_button", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final EnumSetting<SettingsButtonMode> NAVIGATION_BAR_SETTINGS_BUTTON = new EnumSetting<>("morphe_music_navigation_bar_settings_button", SettingsButtonMode.OFF, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting HIDE_NAVIGATION_BAR_LABEL = new BooleanSetting("morphe_music_hide_navigation_bar_labels", FALSE, true, parentNot(HIDE_NAVIGATION_BAR));
    public static final BooleanSetting NAVIGATION_BAR_GLASS = new BooleanSetting("morphe_music_navigation_bar_glass", FALSE, true, parentsAll(new GlassStyleAvailability(), parentNot(HIDE_NAVIGATION_BAR)));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_OPACITY = new IntegerSetting("morphe_music_navigation_bar_glass_opacity", 20, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_BLUR = new IntegerSetting("morphe_music_navigation_bar_glass_blur", 20, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_RIM = new IntegerSetting("morphe_music_navigation_bar_glass_rim", 30, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting NAVIGATION_BAR_GLASS_LIGHT = new BooleanSetting("morphe_music_navigation_bar_glass_light", FALSE, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting NAVIGATION_BAR_GLASS_ALBUM_TINT = new BooleanSetting("morphe_music_navigation_bar_glass_album_tint", FALSE, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting NAVIGATION_BAR_GLASS_HIDE_INDICATOR = new BooleanSetting("morphe_music_navigation_bar_glass_hide_indicator", FALSE, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_HEIGHT = new IntegerSetting("morphe_music_navigation_bar_glass_height", 100, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_WIDTH = new IntegerSetting("morphe_music_navigation_bar_glass_width", 100, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting NAVIGATION_BAR_GLASS_FULL_WIDTH = new BooleanSetting("morphe_music_navigation_bar_glass_full_width", TRUE, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting NAVIGATION_BAR_GLASS_ROUND = new BooleanSetting("morphe_music_navigation_bar_glass_round", FALSE, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final IntegerSetting NAVIGATION_BAR_GLASS_BUTTON_SPACING = new IntegerSetting("morphe_music_navigation_bar_glass_button_spacing", 48, false, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentNot(HIDE_NAVIGATION_BAR)));

    // Toolbar
    public static final BooleanSetting HIDE_ACTIVITY_BUTTON = new BooleanSetting("morphe_music_hide_activity_button", FALSE, true);
    public static final BooleanSetting HIDE_ASK_MUSIC_BUTTON = new BooleanSetting("morphe_music_hide_ask_music_button", FALSE, true);
    public static final BooleanSetting HIDE_CAST_BUTTON = new BooleanSetting("morphe_music_hide_cast_button", FALSE, true);
    public static final BooleanSetting HIDE_HISTORY_BUTTON = new BooleanSetting("morphe_music_hide_history_button", FALSE, true);
    public static final BooleanSetting HIDE_SAMPLES_BUTTON = new BooleanSetting("morphe_music_hide_samples_button", FALSE, true);
    public static final BooleanSetting HIDE_SEARCH_BUTTON = new BooleanSetting("morphe_music_hide_search_button", FALSE, true);
    public static final BooleanSetting HIDE_SOUND_SEARCH_BUTTON = new BooleanSetting("morphe_music_hide_sound_search_button", FALSE, true);
    public static final BooleanSetting HIDE_VOICE_SEARCH_BUTTON = new BooleanSetting("morphe_music_hide_voice_search_button", FALSE, true);
    public static final EnumSetting<SettingsButtonMode> TOOLBAR_SETTINGS_BUTTON = new EnumSetting<>("morphe_music_toolbar_settings_button", SettingsButtonMode.OFF, true);

    // Playlist tags
    public static final BooleanSetting PLAYLIST_TAGS = new BooleanSetting("morphe_music_playlist_tags", FALSE, true);
    public static final StringSetting PLAYLIST_TAGS_DATA = new StringSetting("morphe_music_playlist_tags_data", "");
    public static final StringSetting PLAYLIST_TAGS_KNOWN_PLAYLISTS = new StringSetting("morphe_music_playlist_tags_known_playlists", "", false, ImportExport.EXCLUDE);

    // Settings menu filter
    public static final StringSetting SETTINGS_MENU_FILTER_STRINGS = new StringSetting("morphe_music_settings_menu_filter_strings", "", true);
    public static final StringSetting SETTINGS_MENU_FILTER_DISCOVERED = new StringSetting("morphe_music_settings_menu_filter_discovered", "", true, ImportExport.EXCLUDE);

    // Lyrics
    public static final BooleanSetting LYRICS_ENABLED = new BooleanSetting("morphe_music_lyrics_enabled", TRUE, false);
    public static final BooleanSetting LYRICS_AUTO_FETCH_DOWNLOADS = new BooleanSetting("morphe_music_lyrics_auto_fetch_downloads", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_KEEP_SCREEN_ON = new BooleanSetting("morphe_music_lyrics_keep_screen_on", FALSE, false, parent(LYRICS_ENABLED));
    public static final String DEFAULT_LYRICS_ORDER =
            "YTMusic,-Captions,Apple,LRCLIB,QQ,NetEase,KuGou,-Luna,-Kuwo,-SpicyLyrics,-PetitLyrics,-bLyrics,-LyricsPlus,-LrcRed,-Unison,-SimpMusic,-AMLL,-LunaBeat,-Lyricify,-Musixmatch,-Spotify,-Deezer,-Genius,";
    public static final StringSetting LYRICS_SOURCE = new StringSetting("morphe_music_lyrics_source", DEFAULT_LYRICS_ORDER, false, parent(LYRICS_ENABLED));
    public static final StringSetting APPLE_MUSIC_TOKEN = new StringSetting("morphe_music_apple_music_token", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final StringSetting SPICY_LYRICS_KEY = new StringSetting("morphe_music_spicylyrics_key", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final StringSetting SPOTIFY_TOKEN = new StringSetting("morphe_music_spotify_token", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final StringSetting DEEZER_ARL = new StringSetting("morphe_music_deezer_arl", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final StringSetting MUSIXMATCH_TOKEN = new StringSetting("morphe_music_musixmatch_token", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    // Hidden; blank keeps the official endpoint.
    public static final StringSetting LRCLIB_ENDPOINT = new StringSetting("morphe_music_lyrics_lrclib_endpoint", "", false, parent(LYRICS_ENABLED));
    public static final StringSetting BLYRICS_ENDPOINT = new StringSetting("morphe_music_lyrics_blyrics_endpoint", "", false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_PLUS_ENDPOINT = new StringSetting("morphe_music_lyrics_plus_endpoint", "", false, parent(LYRICS_ENABLED));
    public static final StringSetting UNISON_ENDPOINT = new StringSetting("morphe_music_lyrics_unison_endpoint", "", false, parent(LYRICS_ENABLED));
    public static final StringSetting AMLL_ENDPOINT = new StringSetting("morphe_music_lyrics_amll_endpoint", "", false, parent(LYRICS_ENABLED));
    public static final StringSetting LUNABEAT_ENDPOINT = new StringSetting("morphe_music_lyrics_lunabeat_endpoint", "", false, parent(LYRICS_ENABLED));
    public static final StringSetting SIMPMUSIC_ENDPOINT = new StringSetting("morphe_music_lyrics_simpmusic_endpoint", "", false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_TRANSLATE = new BooleanSetting("morphe_music_lyrics_translate", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_TRANSLATE_ONLY = new BooleanSetting("morphe_music_lyrics_translate_only", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_TAP_TO_SEEK = new BooleanSetting("morphe_music_lyrics_tap_to_seek", TRUE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SHOW_COPY_BUTTON = new BooleanSetting("morphe_music_lyrics_show_copy_button", TRUE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SAVE_TTML = new BooleanSetting("morphe_music_lyrics_save_ttml", TRUE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_COPY_BUTTON)));
    public static final BooleanSetting LYRICS_SAVE_LRC = new BooleanSetting("morphe_music_lyrics_save_lrc", FALSE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_COPY_BUTTON)));
    public static final BooleanSetting LYRICS_SAVE_ALL_FORMATS = new BooleanSetting(
            "morphe_music_lyrics_save_all_formats", FALSE, false, ImportExport.EXCLUDE, null,
            parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_LONG_PRESS_SHARE_MODE = new BooleanSetting("morphe_music_lyrics_long_press_share_mode", TRUE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_TAP_TO_SEEK)));
    public static final BooleanSetting LYRICS_SHOW_CURRENT_BUTTON = new BooleanSetting("morphe_music_lyrics_show_current_button", TRUE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SHOW_FULLSCREEN_BUTTON = new BooleanSetting("morphe_music_lyrics_show_fullscreen_button", TRUE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_OPEN_FULLSCREEN_LANDSCAPE = new BooleanSetting("morphe_music_lyrics_open_fullscreen_landscape", FALSE, false, parent(LYRICS_ENABLED));
    /** Show the 45% cover pane in fullscreen landscape; off gives the lyrics the full width. */
    public static final BooleanSetting LYRICS_FULLSCREEN_LANDSCAPE_COVER = new BooleanSetting("morphe_music_lyrics_fullscreen_landscape_cover", TRUE, false, parent(LYRICS_ENABLED));
    /** Fullscreen landscape cover preset; its parameters are kept per style in LYRICS_COVER_STYLE_PARAMS. */
    public static final StringSetting LYRICS_COVER_STYLE = new StringSetting("morphe_music_lyrics_cover_style", CoverStyleConfig.DEFAULT_STYLE, false, parent(LYRICS_ENABLED));
    /** Per-style cover parameters as a JSON map; editable from the cards/fullscreen settings entry. */
    public static final StringSetting LYRICS_COVER_STYLE_PARAMS = new StringSetting("morphe_music_lyrics_cover_style_params", CoverStyleConfig.DEFAULT_PARAMS_JSON, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_FULLSCREEN_LANDSCAPE_COVER)));
    /** Tuning variables for lyric visuals (spring, glow, gradient stops, scale) as one JSON map. */
    public static final StringSetting LYRICS_TUNING_PARAMS = new StringSetting("morphe_music_lyrics_tuning_params", LyricsTuningConfig.DEFAULT_PARAMS_JSON, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SHOW_SECTION = new BooleanSetting("morphe_music_lyrics_show_section", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SHOW_TRANSLATE_BUTTON = new BooleanSetting("morphe_music_lyrics_show_translate_button", TRUE, false, parent(LYRICS_ENABLED));
    /** A comma separated priority list; a leading '-' disables a provider. */
    public static final StringSetting LYRICS_TRANSLATION_PROVIDERS = new StringSetting("morphe_music_lyrics_translation_provider", ProcessingProviders.DEFAULT_TRANSLATION_ORDER, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_TRANSLATE_BUTTON)));
    public static final StringSetting LYRICS_TRANSLATION_LANGUAGE = new StringSetting("morphe_music_lyrics_translation_language", "DEFAULT", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_TRANSLATE_BUTTON)));

    public static final BooleanSetting LYRICS_SHOW_ROMANIZE_BUTTON = new BooleanSetting("morphe_music_lyrics_show_romanize_button", TRUE, false, parent(LYRICS_ENABLED));
    /** A comma separated priority list; a leading '-' disables a provider. */
    public static final StringSetting LYRICS_ROMANIZATION_PROVIDERS = new StringSetting("morphe_music_lyrics_romanization_provider", ProcessingProviders.DEFAULT_ROMANIZATION_ORDER, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));
    public static final StringSetting LYRICS_ROMANIZE_LANGUAGE = new StringSetting("morphe_music_lyrics_romanize_language", "DEFAULT", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));

    /**
     * Comma separated provider names ({@code sudachi}, {@code unidict}, {@code pinyin},
     * {@code cldr}), or {@code none} for a saved choice of none. Blank means the user never chose.
     */
    public static final StringSetting LYRICS_LOCAL_DICTIONARIES = new StringSetting("morphe_music_lyrics_local_dictionaries", "", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));

    /**
     * The Rime word tables the user added, one per line, as
     * {@code subtag|label|url|charSource}. They are stored rather than shipped because a word
     * list's license and freshness are the user's to judge; the built-in Cantonese table is not
     * listed here.
     */
    public static final StringSetting LYRICS_RIME_CUSTOM_DICTS = new StringSetting("morphe_music_lyrics_rime_custom_dicts", "", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));

    /**
     * The built-in word tables whose switch is on, as comma separated subtags. Empty means none,
     * so a fresh installation downloads nothing until a table is ticked.
     */
    public static final StringSetting LYRICS_RIME_BUILTIN_SELECTED = new StringSetting("morphe_music_lyrics_rime_builtin_selected", "", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));

    /**
     * Keep non-Latin readings supplied by the source, such as a Chinese transliteration of a
     * Japanese song. Off accepts only Latin letters, accented letters and tone digits.
     */
    public static final BooleanSetting LYRICS_ALLOW_TRANSLITERATION = new BooleanSetting("morphe_music_lyrics_allow_transliteration", FALSE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));
    public static final StringSetting LYRICS_RUBY_LANGUAGE = new StringSetting("morphe_music_lyrics_ruby_language", "DEFAULT", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));
    public static final StringSetting LYRICS_AI_RUBY_PROMPT = new StringSetting("morphe_music_lyrics_ai_ruby_prompt", OpenAIClient.RUBY_PROMPT, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));

    public static final StringSetting LYRICS_DEEPL_API_KEY = new StringSetting("morphe_music_lyrics_deepl_api_key", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SHOW_REFRESH_BUTTON = new BooleanSetting("morphe_music_lyrics_show_refresh_button", TRUE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_USE_AI_SECTION = new BooleanSetting("morphe_music_lyrics_use_ai_section", FALSE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_SECTION)));
    public static final StringSetting LYRICS_AI_BASE_URL = new StringSetting("morphe_music_lyrics_ai_base_url", "https://openrouter.ai/api/v1", false, parent(LYRICS_ENABLED));
    /** Wire protocol inside the stable {@code openai_compatible} provider slot. */
    public static final StringSetting LYRICS_AI_PROTOCOL = new StringSetting("morphe_music_lyrics_ai_protocol", AiProtocol.OPENAI_COMPATIBLE.persistedId, false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_AI_API_TOKEN = new StringSetting("morphe_music_lyrics_ai_api_token", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_AI_MODEL = new StringSetting("morphe_music_lyrics_ai_model", "openai/gpt-4o-mini", false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_AI_REASONING_EFFORT = new StringSetting("morphe_music_lyrics_ai_reasoning_effort", "", false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_AI_EXTRA_BODY = new StringSetting("morphe_music_lyrics_ai_extra_body", "", false, parent(LYRICS_ENABLED));
    /** A JSON object laid over the headers of every AI request; an empty value removes one. */
    public static final StringSetting LYRICS_AI_EXTRA_HEADERS = new StringSetting("morphe_music_lyrics_ai_extra_headers", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    /** Per-feature endpoint slots; a saved slot overrides the shared endpoint settings. */
    public static final StringSetting LYRICS_AI_ENDPOINT_SLOTS = new StringSetting("morphe_music_lyrics_ai_endpoint_slots", LyricsAiEndpointConfig.DEFAULT_SLOTS_JSON, ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_AI_TRANSLATION_PROMPT = new StringSetting("morphe_music_lyrics_ai_prompt", OpenAIClient.DEFAULT_PROMPT, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_TRANSLATE_BUTTON)));
    public static final StringSetting LYRICS_AI_ROMANIZATION_PROMPT = new StringSetting("morphe_music_lyrics_ai_romanization_prompt", OpenAIClient.DEFAULT_PROMPT, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));
    public static final StringSetting LYRICS_AI_SECTION_PROMPT = new StringSetting("morphe_music_lyrics_ai_section_prompt", OpenAIClient.SECTION_PROMPT, false, parent(LYRICS_ENABLED));
    /** Master switch for AI-powered share-card features (story summary + keyword extraction). */
    public static final BooleanSetting LYRICS_SHARE_USE_AI = new BooleanSetting("morphe_music_lyrics_share_use_ai", FALSE, false, parent(LYRICS_ENABLED));
    /** Prompt used by the share-card story mode to summarize the selected lyrics. */
    public static final StringSetting LYRICS_AI_STORY_PROMPT = new StringSetting("morphe_music_lyrics_ai_story_prompt", OpenAIClient.STORY_PROMPT, false, parent(LYRICS_ENABLED));
    /** Prompt used by the share-card word-cloud mode to extract keyword elements. */
    public static final StringSetting LYRICS_AI_KEYWORD_PROMPT = new StringSetting("morphe_music_lyrics_ai_keyword_prompt", OpenAIClient.KEYWORD_PROMPT, false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_TRANSCRIBE_KEY = new StringSetting("morphe_music_lyrics_transcribe_key", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_QUICKLRC_ENABLED = new BooleanSetting("morphe_music_lyrics_quicklrc_enabled", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_HIDE_INFO = new BooleanSetting("morphe_music_lyrics_hide_info", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SWAP_TRANS_ROMA = new BooleanSetting("morphe_music_lyrics_swap_trans_roma", FALSE, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_SHOW_TRANSLATE_BUTTON, LYRICS_SHOW_ROMANIZE_BUTTON)));
    public static final String ALIGNMENT_DEFAULT = "default";
    public static final String ALIGNMENT_SAME_SIDE = "same_side";
    public static final String ALIGNMENT_CENTER = "center";
    public static final StringSetting LYRICS_ALIGNMENT_MODE = new StringSetting("morphe_music_lyrics_alignment_mode", ALIGNMENT_DEFAULT, false, parent(LYRICS_ENABLED));

    public static boolean isAlignmentCenter() {
        return ALIGNMENT_CENTER.equals(LYRICS_ALIGNMENT_MODE.get());
    }

    public static boolean isAlignmentSameSide() {
        return ALIGNMENT_SAME_SIDE.equals(LYRICS_ALIGNMENT_MODE.get());
    }
    public static final BooleanSetting LYRICS_ROMANIZE = new BooleanSetting("morphe_music_lyrics_romanize", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_ROMANIZE_ONLY = new BooleanSetting("morphe_music_lyrics_romanize_only", FALSE, false, parent(LYRICS_ENABLED));
    /**
     * Hidden compatibility switch. When on, a translate-only or romanize-only request that has
     * nothing to convert clears its saved flag again, as it did before the skipped-side fix.
     */
    public static final BooleanSetting LYRICS_LEGACY_ONLY_FALLBACK = new BooleanSetting(
            "morphe_music_lyrics_legacy_only_fallback", FALSE, false, ImportExport.EXCLUDE, null,
            parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_WORD_SYNC = new BooleanSetting("morphe_music_lyrics_word_sync", TRUE, false, parent(LYRICS_ENABLED));
    /** Word-by-word transition style. */
    public static final String WORD_ANIM_SMOOTH = "smooth";
    public static final String WORD_ANIM_SHARP = "sharp";
    public static final String WORD_ANIM_CHARACTER = "character";
    public static final String WORD_ANIM_KARAOKE = "karaoke";
    public static final StringSetting LYRICS_WORD_ANIMATION_MODE = new StringSetting("morphe_music_lyrics_word_animation_mode", WORD_ANIM_SMOOTH, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_WORD_SYNC)));

    private static String wordAnimationMode() {
        return LYRICS_WORD_ANIMATION_MODE.get();
    }

    public static boolean isWordAnimSmooth() {
        return WORD_ANIM_SMOOTH.equals(wordAnimationMode());
    }

    public static boolean isWordAnimCharacter() {
        return WORD_ANIM_CHARACTER.equals(wordAnimationMode());
    }

    public static boolean isWordAnimKaraoke() {
        return WORD_ANIM_KARAOKE.equals(wordAnimationMode());
    }

    public enum WordHighlightMode {
        SMOOTH(WORD_ANIM_SMOOTH),
        SHARP(WORD_ANIM_SHARP),
        CHARACTER(WORD_ANIM_CHARACTER),
        KARAOKE(WORD_ANIM_KARAOKE);

        public final String value;

        WordHighlightMode(String value) {
            this.value = value;
        }
    }

    public static WordHighlightMode wordHighlightMode() {
        return wordHighlightMode(wordAnimationMode());
    }

    public static WordHighlightMode wordHighlightMode(String mode) {
        return switch (mode) {
            case WORD_ANIM_SMOOTH -> WordHighlightMode.SMOOTH;
            case WORD_ANIM_CHARACTER -> WordHighlightMode.CHARACTER;
            case WORD_ANIM_KARAOKE -> WordHighlightMode.KARAOKE;
            default -> WordHighlightMode.SHARP;
        };
    }
    public static final EnumSetting<LyricsScrollAnimation> LYRICS_SCROLL_ANIMATION = new EnumSetting<>("morphe_music_lyrics_scroll_animation", LyricsScrollAnimation.SPRING, false, parent(LYRICS_ENABLED));
    /** Shows animated three-dot instrumental gap indicators between lyric lines. */
    public static final BooleanSetting LYRICS_GAP_DOTS = new BooleanSetting("morphe_music_lyrics_gap_dots", TRUE, false, parent(LYRICS_ENABLED));
    /** Progressively dims inactive lines for a focused spotlight effect. */
    public static final BooleanSetting LYRICS_FOCUS_SPOTLIGHT = new BooleanSetting("morphe_music_lyrics_focus_spotlight", TRUE, false, parent(LYRICS_ENABLED));
    /** Blurs inactive lyric lines progressively by distance on Android 12 and later. */
    public static final BooleanSetting LYRICS_BLUR_INACTIVE = new BooleanSetting("morphe_music_lyrics_blur_inactive", FALSE, false, parentsAll(parent(LYRICS_ENABLED), () -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S));
    /** Shrinks every line that is not the one being sung. Disabled when Relaxed scrolling is active. */
    public static final BooleanSetting LYRICS_LINE_SCALE = new BooleanSetting("morphe_music_lyrics_line_scale", TRUE, false, parentsAll(parent(LYRICS_ENABLED), parentNot(LYRICS_SCROLL_ANIMATION, LyricsScrollAnimation.RELAXED)));
    public static final EnumSetting<LyricsHiddenLines> LYRICS_HIDDEN_LINES = new EnumSetting<>("morphe_music_lyrics_hidden_lines", LyricsHiddenLines.NONE, false, parent(LYRICS_ENABLED));
    /** Master switch for separating background vocals and harmony from the lead line. */
    public static final BooleanSetting LYRICS_SPLIT_BACKGROUND = new BooleanSetting("morphe_music_lyrics_split_background", TRUE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_PRESERVE_BACKGROUND_BRACKETS = new BooleanSetting("morphe_music_lyrics_preserve_background_brackets", FALSE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SPLIT_BACKGROUND)));

    /** Whether background vocals keep their brackets, which needs them split out first. */
    public static boolean preserveBackgroundBrackets() {
        return LYRICS_SPLIT_BACKGROUND.get() && LYRICS_PRESERVE_BACKGROUND_BRACKETS.get();
    }

    public static final IntegerSetting LYRICS_TEXT_SIZE = new IntegerSetting("morphe_music_lyrics_text_size", 28, false, parent(LYRICS_ENABLED));
    public static final IntegerSetting LYRICS_OFFSET_MS = new IntegerSetting("morphe_music_lyrics_offset_ms", 0, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_SB_MATCHING = new BooleanSetting("morphe_music_lyrics_sb_matching", TRUE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_MEDIASESSION = new BooleanSetting("morphe_music_lyrics_mediasession", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_LYRICINFO_LOCKSCREEN = new BooleanSetting("morphe_music_lyrics_lyricinfo_lockscreen", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_MINIPLAYER = new BooleanSetting("morphe_music_lyrics_miniplayer", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_PLAYER_LIVE = new BooleanSetting("morphe_music_lyrics_player_live", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_PLAYER_LIVE_HIDE_ARTIST = new BooleanSetting("morphe_music_lyrics_player_live_hide_artist", FALSE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_PLAYER_LIVE)));
    public static final BooleanSetting LYRICS_FORCE_CAPITALIZE = new BooleanSetting("morphe_music_lyrics_force_capitalize", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_STRIP_TRAILING_PUNCTUATION = new BooleanSetting("morphe_music_lyrics_strip_trailing_punctuation", FALSE, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_HAN_FORM = new BooleanSetting("morphe_music_lyrics_han_form", FALSE, false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_MINI_TRACK_FORMAT = new StringSetting("morphe_music_lyrics_mini_track_format", MiniLyricsFormatter.DEFAULT_TRACK_FORMAT, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final StringSetting LYRICS_MINI_ENCAPSULATION = new StringSetting("morphe_music_lyrics_mini_encapsulation", MiniLyricsFormatter.DEFAULT_ENCAPSULATION, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final IntegerSetting LYRICS_MINI_CHAR_LIMIT = new IntegerSetting("morphe_music_lyrics_mini_char_limit", 0, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final IntegerSetting LYRICS_MINI_ARTIST_CHAR_LIMIT = new IntegerSetting("morphe_music_lyrics_mini_artist_char_limit", 0, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final IntegerSetting LYRICS_MINI_ARTIST_MIN_MS = new IntegerSetting("morphe_music_lyrics_mini_artist_min_ms", 1500, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final IntegerSetting LYRICS_MINI_ARTIST_MAX_MS = new IntegerSetting("morphe_music_lyrics_mini_artist_max_ms", 3000, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final FloatSetting LYRICS_MINI_FULL_WIDTH_MULTIPLIER = new FloatSetting("morphe_music_lyrics_mini_full_width_multiplier", 1.75f, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final StringSetting LYRICS_MINI_INSTRUMENTAL = new StringSetting("morphe_music_lyrics_mini_instrumental", MiniLyricsFormatter.DEFAULT_INSTRUMENTAL, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final IntegerSetting LYRICS_MINI_NEXT_OFFSET_MS = new IntegerSetting("morphe_music_lyrics_mini_next_offset_ms", -500, false, parentsAll(parent(LYRICS_ENABLED), parentsAny(LYRICS_MINIPLAYER, LYRICS_MEDIASESSION)));
    public static final BooleanSetting LYRICS_USE_EMBEDDED = new BooleanSetting("morphe_music_lyrics_use_embedded", TRUE, true, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_CAPTION_COOKIES = new StringSetting("morphe_music_lyrics_caption_cookies", "", ImportExport.INCLUDE_SENSITIVE, parent(LYRICS_ENABLED));
    /** Preferred offline Japanese analyzer ("kuromoji" or "sudachi") when both are downloaded. */
    public static final StringSetting LYRICS_JAPANESE_DICT_ENGINE = new StringSetting("morphe_music_lyrics_japanese_dict_engine", "kuromoji", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));
    /** CLDR reading style: "bgn" for a plain non-native reading, "standard" for the academic table. */
    public static final StringSetting LYRICS_CLDR_READING_STYLE = new StringSetting("morphe_music_lyrics_cldr_reading_style", "bgn", false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_SHOW_ROMANIZE_BUTTON)));
    /** Display name of the user-imported custom lyrics font file, or empty when using system font. */
    public static final StringSetting LYRICS_CUSTOM_FONT = new StringSetting("morphe_music_lyrics_custom_font", "", false, parent(LYRICS_ENABLED));
    /** Remembered state for showing or hiding footer branding inside the Share Lyrics editor. */
    public static final BooleanSetting LYRICS_SHARE_SHOW_BRANDING = new BooleanSetting("morphe_music_lyrics_share_show_branding", TRUE, false, parent(LYRICS_ENABLED));
    /** Remembered state for appending the current English weekday to the Share Lyrics card footer. */
    public static final BooleanSetting LYRICS_SHARE_SHOW_WEEKDAY = new BooleanSetting("morphe_music_lyrics_share_show_weekday", FALSE, false, parent(LYRICS_ENABLED));
    /** Remembered state for appending the current English date to the Share Lyrics card footer. */
    public static final BooleanSetting LYRICS_SHARE_SHOW_DATE = new BooleanSetting("morphe_music_lyrics_share_show_date", FALSE, false, parent(LYRICS_ENABLED));
    /** Remembered state for guess mode on share cards. */
    public static final BooleanSetting LYRICS_SHARE_GUESS_MODE = new BooleanSetting("morphe_music_lyrics_share_guess_mode", FALSE, false, parent(LYRICS_ENABLED));
    /** User-editable stopword list for the local word-cloud share card (comma/space separated). */
    public static final StringSetting LYRICS_WORD_CLOUD_STOPWORDS = new StringSetting("morphe_music_lyrics_word_cloud_stopwords", WordCloudStopwords.DEFAULT, false, parent(LYRICS_ENABLED));
    /** User-defined proper nouns ImportExport.EXCLUDEd from the word cloud; comma/space separated. */
    public static final StringSetting LYRICS_WORD_CLOUD_PROPER_NOUNS = new StringSetting("morphe_music_lyrics_word_cloud_proper_nouns", "", false, parent(LYRICS_ENABLED));
    /** Remembered state for showing the English time-of-day element on share cards. */
    public static final BooleanSetting LYRICS_SHARE_SHOW_TIME_OF_DAY = new BooleanSetting("morphe_music_lyrics_share_show_time_of_day", FALSE, false, parent(LYRICS_ENABLED));
    /** Share-card time style: exact clock, day period only, or named literary period. */
    public static final String TIME_MODE_CLOCK = "clock";
    public static final String TIME_MODE_PERIOD = "period";
    public static final String TIME_MODE_LITERARY = "literary";
    public static final StringSetting LYRICS_SHARE_TIME_MODE = new StringSetting(
            "morphe_music_lyrics_share_time_mode", TIME_MODE_LITERARY, false, parent(LYRICS_ENABLED));
    /** Remembered share-card background style (isolated from lyrics panel and fullscreen backgrounds). */
    public static final String SHARE_BG_BLUR = "blur";
    public static final String SHARE_BG_COVER = "cover";
    public static final String SHARE_BG_COLOR = "color";
    public static final String SHARE_BG_PHOTO = "photo";
    public static final String SHARE_BG_ANIMATED_ARTWORK = "animated_artwork";
    public static final StringSetting LYRICS_SHARE_BG_MODE = new StringSetting("morphe_music_lyrics_share_bg_mode", SHARE_BG_BLUR, false, parent(LYRICS_ENABLED));
    /** Remembered ARGB of the chosen share-card solid background (custom colors included). */
    public static final StringSetting LYRICS_SHARE_BG_COLOR = new StringSetting("morphe_music_lyrics_share_bg_color", "", false, parent(LYRICS_ENABLED));
    /** Solid background swatch slot for share cards: -1 custom, 0 live album color, 1..6 fixed presets. */
    public static final IntegerSetting LYRICS_SHARE_BG_COLOR_SLOT = new IntegerSetting("morphe_music_lyrics_share_bg_color_slot", 0, false, parent(LYRICS_ENABLED));
    /** Share card text color slot: 0 default white, 1 auto (album sampled), 2..9 presets, -1 custom. */
    public static final IntegerSetting LYRICS_SHARE_TEXT_COLOR_SLOT = new IntegerSetting("morphe_music_lyrics_share_text_color_slot", 0, false, parent(LYRICS_ENABLED));
    /** Custom share card text color used when LYRICS_SHARE_TEXT_COLOR_SLOT is -1. */
    public static final StringSetting LYRICS_SHARE_TEXT_COLOR = new StringSetting("morphe_music_lyrics_share_text_color", "#FFFFFF", false, parent(LYRICS_ENABLED));
    /** Background of the app. Only the lyrics panel and fullscreen have it, not the share card. */
    public static final String LYRICS_BG_DEFAULT = "default";
    private static final String LYRICS_BG_CUSTOM_COLOR = "#1A1A22";
    /** Dedicated background style for lyrics panel (and shared default when separate is off). */
    public static final StringSetting LYRICS_PANEL_BG_MODE = new StringSetting("morphe_music_lyrics_panel_bg_mode", SHARE_BG_BLUR, false, parent(LYRICS_ENABLED));
    public static final BooleanSetting LYRICS_DYNAMIC_BACKGROUND_ANIMATED = new BooleanSetting("morphe_music_lyrics_dynamic_background_animated", TRUE, false, parentsAll(parent(LYRICS_ENABLED), new StyleAvailability(LYRICS_PANEL_BG_MODE, SHARE_BG_BLUR, SHARE_BG_ANIMATED_ARTWORK)));
    /** Dedicated solid color for lyrics panel (and shared default when separate is off). */
    public static final StringSetting LYRICS_PANEL_BG_COLOR = new StringSetting("morphe_music_lyrics_panel_bg_color", LYRICS_BG_CUSTOM_COLOR, false, parent(LYRICS_ENABLED));
    /** Dedicated solid swatch slot for lyrics panel: -1 custom, 0 album, 1..6 presets. */
    public static final IntegerSetting LYRICS_PANEL_BG_COLOR_SLOT = new IntegerSetting("morphe_music_lyrics_panel_bg_color_slot", 0, false, parentsAll(parent(LYRICS_ENABLED), new StyleAvailability(LYRICS_PANEL_BG_MODE, SHARE_BG_COLOR)));
    /** Whether fullscreen lyrics use separate background settings from the lyrics panel. */
    public static final BooleanSetting LYRICS_PANEL_BG_SEPARATE = new BooleanSetting("morphe_music_lyrics_panel_bg_separate", FALSE, false, parent(LYRICS_ENABLED));
    /** Dedicated fullscreen background style when LYRICS_PANEL_BG_SEPARATE is enabled. */
    public static final StringSetting LYRICS_FULLSCREEN_BG_MODE = new StringSetting("morphe_music_lyrics_fullscreen_bg_mode", SHARE_BG_BLUR, false, parentsAll(LYRICS_ENABLED, LYRICS_PANEL_BG_SEPARATE));
    /** Dedicated fullscreen dynamic blur animation setting when LYRICS_PANEL_BG_SEPARATE is enabled. */
    public static final BooleanSetting LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED = new BooleanSetting("morphe_music_lyrics_fullscreen_dynamic_background_animated", TRUE, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_PANEL_BG_SEPARATE), new StyleAvailability(LYRICS_FULLSCREEN_BG_MODE, SHARE_BG_BLUR, SHARE_BG_ANIMATED_ARTWORK)));
    /** Dedicated fullscreen solid color when LYRICS_PANEL_BG_SEPARATE is enabled. */
    public static final StringSetting LYRICS_FULLSCREEN_BG_COLOR = new StringSetting("morphe_music_lyrics_fullscreen_bg_color", LYRICS_BG_CUSTOM_COLOR, false, parent(LYRICS_ENABLED));
    /** Dedicated fullscreen solid swatch slot when LYRICS_PANEL_BG_SEPARATE is enabled. */
    public static final IntegerSetting LYRICS_FULLSCREEN_BG_COLOR_SLOT = new IntegerSetting("morphe_music_lyrics_fullscreen_bg_color_slot", 0, false, parentsAll(parent(LYRICS_ENABLED), parent(LYRICS_PANEL_BG_SEPARATE), new StyleAvailability(LYRICS_FULLSCREEN_BG_MODE, SHARE_BG_COLOR)));
    public static final BooleanSetting LYRICS_DUET_COLORS_ENABLED = new BooleanSetting("morphe_music_lyrics_duet_colors_enabled", FALSE, false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_DUET_COLOR_V2 = new StringSetting("morphe_music_lyrics_duet_color_v2", "#FFD54F", false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_DUET_COLOR_V3 = new StringSetting("morphe_music_lyrics_duet_color_v3", "#FF8A80", false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_DUET_COLOR_V4 = new StringSetting("morphe_music_lyrics_duet_color_v4", "#69F0AE", false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_DUET_COLOR_V1000 = new StringSetting("morphe_music_lyrics_duet_color_v1000", "#4FC3F7", false, parent(LYRICS_ENABLED));
    public static final StringSetting LYRICS_DUET_COLOR_V2000 = new StringSetting("morphe_music_lyrics_duet_color_v2000", "#B388FF", false, parent(LYRICS_ENABLED));
    /** Whether fullscreen lyrics use a separate text color from the lyrics panel. */
    public static final BooleanSetting LYRICS_TEXT_COLOR_SEPARATE = new BooleanSetting("morphe_music_lyrics_text_color_separate", FALSE, false, parent(LYRICS_ENABLED));
    /** Dedicated fullscreen text size when LYRICS_TEXT_COLOR_SEPARATE is enabled. */
    public static final IntegerSetting LYRICS_FULLSCREEN_TEXT_SIZE = new IntegerSetting("morphe_music_lyrics_fullscreen_text_size", 28, false, parentsAll(LYRICS_ENABLED, LYRICS_TEXT_COLOR_SEPARATE));
    /** Panel (or shared) text color slot: 0 default white, 1 auto (album sampled), 2..9 presets, -1 custom. */
    public static final IntegerSetting LYRICS_TEXT_COLOR_SLOT = new IntegerSetting("morphe_music_lyrics_text_color_slot", 0, false, parent(LYRICS_ENABLED));
    /**
     * Panel (or shared) custom text color used when LYRICS_TEXT_COLOR_SLOT is -1.
     * Retains the legacy key name for backward preference compatibility.
     */
    public static final StringSetting LYRICS_FULLSCREEN_TEXT_COLOR = new StringSetting("morphe_music_lyrics_fullscreen_text_color", "#FFFFFF", false, parent(LYRICS_ENABLED));
    /** Dedicated fullscreen text color slot when LYRICS_TEXT_COLOR_SEPARATE is enabled. */
    public static final IntegerSetting LYRICS_FULLSCREEN_TEXT_COLOR_SLOT = new IntegerSetting("morphe_music_lyrics_fullscreen_text_color_slot", 0, false, parentsAll(LYRICS_ENABLED, LYRICS_TEXT_COLOR_SEPARATE));
    /** Dedicated fullscreen custom text color when LYRICS_FULLSCREEN_TEXT_COLOR_SLOT is -1. */
    public static final StringSetting LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR = new StringSetting("morphe_music_lyrics_fullscreen_custom_text_color", "#FFFFFF", false, parent(LYRICS_ENABLED));
    /** Dedicated fullscreen custom lyrics font when LYRICS_TEXT_COLOR_SEPARATE is enabled. */
    public static final StringSetting LYRICS_FULLSCREEN_CUSTOM_FONT = new StringSetting("morphe_music_lyrics_fullscreen_custom_font", "", false, parentsAll(LYRICS_ENABLED, LYRICS_TEXT_COLOR_SEPARATE));

    // Lyrics metadata and line filtering live with the filter itself. Touching that class
    // is what puts the three settings into the framework's registry.
    static {
        LyricsFilterDefaults.register();
        ExportLyricsProvider.register();
    }

    // Miscellaneous
    public static final EnumSetting<ClientType> SPOOF_VIDEO_STREAMS_CLIENT_TYPE = new EnumSetting<>("morphe_spoof_video_streams_client_type", ClientType.TV_SABR, true, parent(SPOOF_VIDEO_STREAMS));
    public static final BooleanSetting PLAY_ALBUMS_SONGS = new BooleanSetting("morphe_music_play_album_songs", FALSE, true);

    // Gradient effects
    public static final BooleanSetting DISABLE_PLAYER_BACKGROUND_GRADIENT = new BooleanSetting("morphe_music_disable_player_background_gradient", FALSE, true);
    public static final BooleanSetting DISABLE_HOME_TAB_GRADIENT = new BooleanSetting("morphe_music_disable_home_tab_gradient", FALSE, true);
    public static final BooleanSetting DISABLE_HEADER_GRADIENT = new BooleanSetting("morphe_music_disable_header_gradient", FALSE);

    // Player
    public static final BooleanSetting AB_LOOP = new BooleanSetting("morphe_music_ab_loop", FALSE);
    public static final BooleanSetting SAVE_START_TIME = new BooleanSetting("morphe_music_save_start_time", TRUE);
    public static final BooleanSetting APPLE_MUSIC_PLAYER = new BooleanSetting("morphe_music_apple_music_player", FALSE, true);
    public static final BooleanSetting SHARP_ALBUM_ART_CORNERS = new BooleanSetting("morphe_music_sharp_album_art_corners", FALSE, true);
    public static final BooleanSetting APPLE_MUSIC_ARTWORK = new BooleanSetting("morphe_music_apple_music_artwork", FALSE, true);
    public static final BooleanSetting SPOTIFY_CANVAS = new BooleanSetting("morphe_music_spotify_canvas", FALSE, true);
    public static final BooleanSetting YANDEX_MUSIC_VIDEO_SHOT = new BooleanSetting("morphe_music_yandex_music_video_shot", FALSE, true);
    public static final BooleanSetting FULLSCREEN_ANIMATED_PLAYER = new BooleanSetting("morphe_music_fullscreen_animated_player", FALSE, true, parentsAny(SPOTIFY_CANVAS, APPLE_MUSIC_ARTWORK, YANDEX_MUSIC_VIDEO_SHOT));
    public static final BooleanSetting FULLSCREEN_EXCLUDE_APPLE_ARTWORK = new BooleanSetting("morphe_music_fullscreen_exclude_apple_artwork", FALSE, true, parentsAll(parent(FULLSCREEN_ANIMATED_PLAYER), parent(APPLE_MUSIC_ARTWORK)));
    public static final BooleanSetting FULLSCREEN_HIDE_STATUS_BAR = new BooleanSetting("morphe_music_fullscreen_hide_status_bar", FALSE, false, parent(FULLSCREEN_ANIMATED_PLAYER));
    public static final IntegerSetting ARTWORK_BACKGROUND_BRIGHTNESS = new IntegerSetting("morphe_music_artwork_background_brightness", 65, false, parentsAny(SPOTIFY_CANVAS, YANDEX_MUSIC_VIDEO_SHOT, FULLSCREEN_ANIMATED_PLAYER));
    public static final BooleanSetting ARTWORK_BACKGROUND_HIDE_BOTTOM_GRADIENT = new BooleanSetting("morphe_music_artwork_background_hide_bottom_gradient", FALSE, false, parentsAny(SPOTIFY_CANVAS, YANDEX_MUSIC_VIDEO_SHOT, FULLSCREEN_ANIMATED_PLAYER));
    public static final EnumSetting<ArtworkSource> ANIMATED_ARTWORK_PRIORITY = new EnumSetting<>("morphe_music_animated_artwork_priority", ArtworkSource.SPOTIFY_CANVAS, parentsAny(SPOTIFY_CANVAS, APPLE_MUSIC_ARTWORK, YANDEX_MUSIC_VIDEO_SHOT));
    public static final BooleanSetting GLASS_ACTION_BUTTONS = new BooleanSetting("morphe_music_glass_action_buttons", FALSE, true, new GlassStyleAvailability());
    public static final BooleanSetting MANUAL_MUSIC_REPLACEMENT = new BooleanSetting("morphe_music_manual_replacement", FALSE);
    public static final BooleanSetting AUTO_SONG_VERSION = new BooleanSetting("morphe_music_auto_song_version", FALSE);
    public static final BooleanSetting DISABLE_AUDIO_DUCKING = new BooleanSetting("morphe_music_disable_audio_ducking", FALSE, true);
    public static final BooleanSetting DISABLE_AUTO_CAPTIONS = new BooleanSetting("morphe_music_disable_auto_captions", FALSE);
    public static final BooleanSetting DISABLE_DISLIKE_REDIRECTION = new BooleanSetting("morphe_music_disable_dislike_redirection", FALSE, true);
    public static final BooleanSetting DISABLE_PLAYER_SWIPE_TO_CHANGE_TRACK = new BooleanSetting("morphe_music_disable_player_swipe_to_change_track", FALSE, true);
    public static final BooleanSetting HIDE_AUDIO_VIDEO_TOGGLE = new BooleanSetting("morphe_music_hide_audio_video_toggle", FALSE, true);
    public static final BooleanSetting ENABLE_AUDIO_VIDEO_SWITCH = new BooleanSetting("morphe_music_enable_audio_video_switch", FALSE, true, parentNot(Settings.HIDE_AUDIO_VIDEO_TOGGLE));
    public static final EnumSetting<BackgroundSearchMode> AUDIO_VIDEO_BACKGROUND_SEARCH = new EnumSetting<>("morphe_music_audio_video_search", BackgroundSearchMode.OFF, true, parent(ENABLE_AUDIO_VIDEO_SWITCH));
    public static final BooleanSetting HIDE_LYRICS_SHARE_BUTTON = new BooleanSetting("morphe_music_hide_lyrics_share_button", FALSE, true);
    public static final BooleanSetting HIDE_LYRICS_TRANSLATE_BUTTON = new BooleanSetting("morphe_music_hide_lyrics_translate_button", FALSE, true);
    public static final BooleanSetting HIDE_PLAYER_ARROWS = new BooleanSetting("morphe_music_hide_player_arrows", FALSE, true);
    public static final BooleanSetting HIDE_REPEAT_BUTTON = new BooleanSetting("morphe_music_hide_repeat_button", FALSE, true);
    public static final BooleanSetting HIDE_SHUFFLE_BUTTON = new BooleanSetting("morphe_music_hide_shuffle_button", FALSE, true);
    public static final BooleanSetting NO_AUTOMATIC_MIX = new BooleanSetting("morphe_music_no_automatic_mix", FALSE);
    public static final BooleanSetting PLAYBACK_SPEED_ENABLED = new BooleanSetting("morphe_music_playback_speed_enabled", TRUE, true);
    public static final FloatSetting PLAYBACK_SPEED = new FloatSetting("morphe_music_playback_speed_factor", 1.0f, parent(PLAYBACK_SPEED_ENABLED));
    public static final BooleanSetting PLAYBACK_SPEED_CHANGE_PITCH = new BooleanSetting("morphe_music_playback_speed_change_pitch", FALSE, parent(PLAYBACK_SPEED_ENABLED));
    public static final FloatSetting PLAYBACK_PITCH = new FloatSetting("morphe_music_playback_pitch_factor", 1.0f, parentsAll(parent(PLAYBACK_SPEED_ENABLED), parentNot(PLAYBACK_SPEED_CHANGE_PITCH)));
    public static final EnumSetting<TapAction> PLAYLIST_TRACK_TAP_ACTION = new EnumSetting<>("morphe_music_playlist_track_tap_action", TapAction.DEFAULT);
    public static final BooleanSetting QUEUE_LIKE_FILTER = new BooleanSetting("morphe_music_queue_like_filter", FALSE);
    public static final IntegerSetting QUEUE_LIKE_FILTER_MINIMUM_LIKES = new IntegerSetting("morphe_music_queue_like_filter_minimum_likes", 1000, parent(QUEUE_LIKE_FILTER));
    public static final BooleanSetting REMEMBER_REPEAT_STATE = new BooleanSetting("morphe_music_remember_repeat_state", FALSE, true, parentNot(HIDE_REPEAT_BUTTON));
    public static final BooleanSetting REMEMBER_SHUFFLE_STATE = new BooleanSetting("morphe_music_remember_shuffle_state", FALSE, true, parentNot(HIDE_SHUFFLE_BUTTON));
    public static final BooleanSetting SAVED_SHUFFLE_STATE = new BooleanSetting("morphe_music_saved_shuffle_state", FALSE, parent(REMEMBER_SHUFFLE_STATE));
    public static final BooleanSetting SHUFFLE_UNPLAYED_ALBUMS = new BooleanSetting("morphe_music_shuffle_unplayed_albums", FALSE, parentNot(HIDE_SHUFFLE_BUTTON));
    public static final BooleanSetting REPLACE_SHUFFLE_WITH_LOOP_BUTTON = new BooleanSetting("morphe_music_replace_shuffle_with_loop_button", FALSE, true, parentNot(HIDE_NOTIFICATION_MEDIA_PREV_NEXT));
    public static final EnumSetting<UploadDateFormat> UPLOAD_DATE = new EnumSetting<>("morphe_music_upload_date", UploadDateFormat.OFF, true);

    // Action buttons
    public static final BooleanSetting HIDE_ACTION_BAR = new BooleanSetting("morphe_music_hide_action_bar", FALSE, true);
    public static final BooleanSetting HIDE_LIKE_DISLIKE_BUTTON = new BooleanSetting("morphe_music_hide_like_dislike_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_COMMENTS_BUTTON = new BooleanSetting("morphe_music_hide_comments_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_LIVE_CHAT_REPLAY_BUTTON = new BooleanSetting("morphe_music_hide_live_chat_replay_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_LYRICS_BUTTON = new BooleanSetting("morphe_music_hide_lyrics_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_SHARE_BUTTON = new BooleanSetting("morphe_music_hide_share_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_SAVE_BUTTON = new BooleanSetting("morphe_music_hide_save_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_DOWNLOAD_BUTTON = new BooleanSetting("morphe_music_hide_download_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting HIDE_RADIO_BUTTON = new BooleanSetting("morphe_music_hide_radio_button", FALSE, true, parentNot(HIDE_ACTION_BAR));
    public static final BooleanSetting PLAYER_VIEW_COUNT = new BooleanSetting("morphe_music_player_view_count", FALSE, true);

    // Comments
    public static final BooleanSetting HIDE_COMMENTS_COMMUNITY_GUIDELINES = new BooleanSetting("morphe_music_hide_comments_community_guidelines", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_CONTEXT = new BooleanSetting("morphe_music_hide_comments_context", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_EMOJI_BUTTON = new BooleanSetting("morphe_music_hide_comments_emoji_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_GIF_BUTTON = new BooleanSetting("morphe_music_hide_comments_gif_button", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_GIFS_AND_IMAGES = new BooleanSetting("morphe_music_hide_comments_gifs_and_images", FALSE);
    public static final BooleanSetting HIDE_COMMENTS_INFO_BUTTON = new BooleanSetting("morphe_music_hide_comments_info_button", FALSE, true);
    public static final BooleanSetting HIDE_COMMENTS_TIMESTAMP_BUTTON = new BooleanSetting("morphe_music_hide_comments_timestamp_button", FALSE);

    // Smart loudness control
    public static final BooleanSetting SMART_LOUDNESS = new BooleanSetting("morphe_music_smart_loudness", FALSE, true);
    public static final IntegerSetting SMART_LOUDNESS_TARGET = new IntegerSetting("morphe_music_smart_loudness_target", -14);
    public static final IntegerSetting SMART_LOUDNESS_MAX_GAIN = new IntegerSetting("morphe_music_smart_loudness_max_gain", 3);
    public static final IntegerSetting SMART_LOUDNESS_CONFIRMED_GAIN = new IntegerSetting("morphe_music_smart_loudness_confirmed_gain", 3);
    public static final BooleanSetting SMART_LOUDNESS_AUTO_LIMIT = new BooleanSetting("morphe_music_smart_loudness_auto_limit", FALSE);
    public static final IntegerSetting SMART_LOUDNESS_SONG_BOOST = new IntegerSetting("morphe_music_smart_loudness_song_boost", 0);
    public static final StringSetting SOUND_FX_CONFIG = new StringSetting("morphe_music_sound_fx_config", "", false, parent(SMART_LOUDNESS));
    public static final BooleanSetting SHOW_SOUND_STUDIO_PLAYER_BUTTON = new BooleanSetting("morphe_music_show_sound_studio_player_button", TRUE, true, parent(SMART_LOUDNESS));

    // Crossfade
    public static final BooleanSetting CROSSFADE_ENABLED = new BooleanSetting("morphe_music_crossfade_enabled", FALSE, true);
    // adaptive engine plans each transition from both songs, off the two players of CrossfadePatch fade
    public static final BooleanSetting CROSSFADE_ADAPT = new BooleanSetting("morphe_music_crossfade_adapt", FALSE, true, parent(CROSSFADE_ENABLED));
    public static final BooleanSetting CROSSFADE_SKIP_INTROS = new BooleanSetting("morphe_music_crossfade_skip_intros", TRUE, true, parentsAll(parent(CROSSFADE_ENABLED), parent(CROSSFADE_ADAPT)));
    public static final BooleanSetting CROSSFADE_BEAT_MATCH = new BooleanSetting("morphe_music_crossfade_beat_match", TRUE, true, parentsAll(parent(CROSSFADE_ENABLED), parent(CROSSFADE_ADAPT)));
    public static final EnumSetting<TransitionSettings.FadeCurve> CROSSFADE_CURVE = new EnumSetting<>("morphe_music_crossfade_curve", TransitionSettings.FadeCurve.EQUAL_POWER, parent(CROSSFADE_ENABLED));
    public static final StringSetting CROSSFADE_CUSTOM_CURVE = new StringSetting("morphe_music_crossfade_custom_curve", new TransitionSettings().customCurve().toString(), parent(CROSSFADE_ENABLED));
    public static final EnumSetting<CrossFadeDuration> CROSSFADE_DURATION = new EnumSetting<>("morphe_music_crossfade_duration", CrossFadeDuration.MILLISECONDS_3000, parent(CROSSFADE_ENABLED));
    public static final BooleanSetting CROSSFADE_ON_SKIP = new BooleanSetting("morphe_music_crossfade_on_skip", TRUE, parent(CROSSFADE_ENABLED));
    public static final BooleanSetting CROSSFADE_ON_AUTO_ADVANCE = new BooleanSetting("morphe_music_crossfade_on_auto_advance", TRUE, parent(CROSSFADE_ENABLED));
    public static final BooleanSetting CROSSFADE_SESSION_CONTROL = new BooleanSetting("morphe_music_crossfade_session_control", TRUE, parent(CROSSFADE_ENABLED));
    public static final BooleanSetting CROSSFADE_ON_SEEK = new BooleanSetting("morphe_music_crossfade_on_seek", TRUE, parent(CROSSFADE_ENABLED));
    public static final EnumSetting<SeekCrossfadeDuration> CROSSFADE_SEEK_DURATION = new EnumSetting<>("morphe_music_crossfade_seek_duration", SeekCrossfadeDuration.MILLISECONDS_500, parentsAll(parent(CROSSFADE_ENABLED), parent(CROSSFADE_ON_SEEK)));
    public static final BooleanSetting CROSSFADE_PAUSE_FADE = new BooleanSetting("morphe_music_crossfade_pause_fade", FALSE);
    public static final BooleanSetting CROSSFADE_RESUME_FADE = new BooleanSetting("morphe_music_crossfade_resume_fade", FALSE);
    public static final EnumSetting<PauseFadeDuration> CROSSFADE_PAUSE_FADE_DURATION = new EnumSetting<>("morphe_music_crossfade_pause_fade_duration", PauseFadeDuration.MILLISECONDS_400, parentsAny(CROSSFADE_PAUSE_FADE, CROSSFADE_RESUME_FADE));
    public static final BooleanSetting CROSSFADE_CAST_DISCLAIMER = new BooleanSetting("morphe_music_crossfade_cast_disclaimer", TRUE);
    public static final BooleanSetting CROSSFADE_DEBUG_LOG = new BooleanSetting("morphe_music_crossfade_debug_log", FALSE, parentsAll(parent(CROSSFADE_ENABLED), parent(CROSSFADE_ADAPT)));


    // Downloads
    public static final BooleanSetting SYNC_IN_APP_DOWNLOADS = new BooleanSetting("morphe_music_sync_in_app_downloads", TRUE, DOWNLOAD_MODE.availability(DownloadMode.IN_APP));

    // Flyout menu
    public static final BooleanSetting HIDE_FLYOUT_MENU_3_COLUMN_COMPONENT = new BooleanSetting("morphe_music_hide_flyout_menu_3_column_component", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_LIKE_DISLIKE = new BooleanSetting("morphe_music_hide_flyout_menu_like_dislike", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_TASTE_MATCH = new BooleanSetting("morphe_music_hide_flyout_menu_taste_match", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_ADD_TO_LISTEN_LATER = new BooleanSetting("morphe_music_hide_flyout_menu_add_to_listen_later", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_ADD_TO_QUEUE = new BooleanSetting("morphe_music_hide_flyout_menu_add_to_queue", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_CAPTIONS = new BooleanSetting("morphe_music_hide_flyout_menu_captions", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_DELETE_PLAYLIST = new BooleanSetting("morphe_music_hide_flyout_menu_delete_playlist", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_DISMISS_QUEUE = new BooleanSetting("morphe_music_hide_flyout_menu_dismiss_queue", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_DONT_RECOMMEND_ARTIST = new BooleanSetting("morphe_music_hide_flyout_menu_dont_recommend_artist", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_DOWNLOAD = new BooleanSetting("morphe_music_hide_flyout_menu_download", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_EDIT_PLAYLIST = new BooleanSetting("morphe_music_hide_flyout_menu_edit_playlist", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_GO_TO_ALBUM = new BooleanSetting("morphe_music_hide_flyout_menu_go_to_album", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_GO_TO_ARTIST = new BooleanSetting("morphe_music_hide_flyout_menu_go_to_artist", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_GO_TO_EPISODE = new BooleanSetting("morphe_music_hide_flyout_menu_go_to_episode", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_GO_TO_PODCAST = new BooleanSetting("morphe_music_hide_flyout_menu_go_to_podcast", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_HELP = new BooleanSetting("morphe_music_hide_flyout_menu_help", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_MARK_EPISODE_AS_PLAYED = new BooleanSetting("morphe_music_hide_flyout_menu_mark_episode_as_played", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_NOT_INTERESTED = new BooleanSetting("morphe_music_hide_flyout_menu_not_interested", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_PIN_TO_SPEED_DIAL = new BooleanSetting("morphe_music_hide_flyout_menu_pin_to_speed_dial", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_PLAY_NEXT = new BooleanSetting("morphe_music_hide_flyout_menu_play_next", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_QUALITY = new BooleanSetting("morphe_music_hide_flyout_menu_quality", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_REMOVE_FROM_LIBRARY = new BooleanSetting("morphe_music_hide_flyout_menu_remove_from_library", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_REMOVE_FROM_PLAYLIST = new BooleanSetting("morphe_music_hide_flyout_menu_remove_from_playlist", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_REPORT = new BooleanSetting("morphe_music_hide_flyout_menu_report", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_SAVE_EPISODE_FOR_LATER_SAVE_TO_LIBRARY = new BooleanSetting("morphe_music_hide_flyout_menu_save_episode_for_later_save_to_library", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_SAVE_TO_PLAYLIST = new BooleanSetting("morphe_music_hide_flyout_menu_save_to_playlist", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_SHARE = new BooleanSetting("morphe_music_hide_flyout_menu_share", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_SHUFFLE_PLAY = new BooleanSetting("morphe_music_hide_flyout_menu_shuffle_play", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_SLEEP_TIMER = new BooleanSetting("morphe_music_hide_flyout_menu_sleep_timer", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_START_RADIO = new BooleanSetting("morphe_music_hide_flyout_menu_start_radio", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_STATS_FOR_NERDS = new BooleanSetting("morphe_music_hide_flyout_menu_stats_for_nerds", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_SUBSCRIBE = new BooleanSetting("morphe_music_hide_flyout_menu_subscribe", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_UNPIN_FROM_SPEED_DIAL = new BooleanSetting("morphe_music_hide_flyout_menu_unpin_from_speed_dial", FALSE);
    public static final BooleanSetting HIDE_FLYOUT_MENU_VIEW_SONG_CREDIT = new BooleanSetting("morphe_music_hide_flyout_menu_view_song_credit", FALSE);

    // Jam queue sharing
    public static final BooleanSetting JAM_ENABLED = new BooleanSetting("morphe_music_jam_enabled", FALSE, true);

    // Miniplayer
    public static final BooleanSetting DISABLE_MINIPLAYER_SWIPE_TO_CHANGE_TRACK = new BooleanSetting("morphe_music_disable_miniplayer_swipe_to_change_track", FALSE, true);
    public static final BooleanSetting ENABLE_FORCED_MINIPLAYER = new BooleanSetting("morphe_music_enable_forced_miniplayer", FALSE, true);
    public static final BooleanSetting ENABLE_SWIPE_TO_DISMISS_MINIPLAYER = new BooleanSetting("morphe_music_enable_swipe_to_dismiss_miniplayer", FALSE, true);
    public static final BooleanSetting MINIPLAYER_DISMISSED = new BooleanSetting("morphe_music_miniplayer_dismissed", FALSE, false, ImportExport.EXCLUDE, null, parent(ENABLE_SWIPE_TO_DISMISS_MINIPLAYER));
    public static final BooleanSetting MINIPLAYER_NEXT_BUTTON = new BooleanSetting("morphe_music_miniplayer_next_button", TRUE, true);
    public static final BooleanSetting MINIPLAYER_PREVIOUS_BUTTON = new BooleanSetting("morphe_music_miniplayer_previous_button", TRUE, true);
    public static final BooleanSetting MINIPLAYER_GLASS = new BooleanSetting("morphe_music_miniplayer_glass", FALSE, true, new GlassStyleAvailability());
    public static final BooleanSetting MINIPLAYER_GLASS_MERGE_NAVIGATION_BAR = new BooleanSetting("morphe_music_miniplayer_glass_merge_navigation_bar", FALSE, true, parentsAll(parentGlass(NAVIGATION_BAR_GLASS), parentGlass(MINIPLAYER_GLASS), parentNot(HIDE_NAVIGATION_BAR)));
    public static final BooleanSetting MINIPLAYER_GLASS_NORMAL_IN_PANELS = new BooleanSetting("morphe_music_miniplayer_glass_normal_in_panels", FALSE, true, parentGlass(MINIPLAYER_GLASS));
    public static final IntegerSetting MINIPLAYER_GLASS_OPACITY = new IntegerSetting("morphe_music_miniplayer_glass_opacity", 20, false, parentGlass(MINIPLAYER_GLASS));
    public static final IntegerSetting MINIPLAYER_GLASS_BLUR = new IntegerSetting("morphe_music_miniplayer_glass_blur", 20, false, parentGlass(MINIPLAYER_GLASS));
    public static final IntegerSetting MINIPLAYER_GLASS_RIM = new IntegerSetting("morphe_music_miniplayer_glass_rim", 30, false, parentGlass(MINIPLAYER_GLASS));
    public static final BooleanSetting MINIPLAYER_GLASS_LIGHT = new BooleanSetting("morphe_music_miniplayer_glass_light", FALSE, false, parentGlass(MINIPLAYER_GLASS));
    public static final BooleanSetting MINIPLAYER_GLASS_ALBUM_TINT = new BooleanSetting("morphe_music_miniplayer_glass_album_tint", TRUE, false, parentGlass(MINIPLAYER_GLASS));
    public static final BooleanSetting MINIPLAYER_GLASS_SPINNING_ARTWORK = new BooleanSetting("morphe_music_miniplayer_glass_spinning_artwork", FALSE, false, parentGlass(MINIPLAYER_GLASS));
    public static final BooleanSetting MINIPLAYER_GLASS_HIDE_PROGRESS_BAR = new BooleanSetting("morphe_music_miniplayer_glass_hide_progress_bar", FALSE, false, parentGlass(MINIPLAYER_GLASS));
    public static final BooleanSetting MINIPLAYER_TOP_PROGRESS_BAR = new BooleanSetting("morphe_music_miniplayer_top_progress_bar", FALSE, false, new TopProgressBarAvailability());
    public static final IntegerSetting MINIPLAYER_GLASS_CORNER_RADIUS = new IntegerSetting("morphe_music_miniplayer_glass_corner_radius", 18, false, parentGlass(MINIPLAYER_GLASS));
    public static final IntegerSetting MINIPLAYER_GLASS_ARTWORK_PADDING = new IntegerSetting("morphe_music_miniplayer_glass_artwork_padding", 7, false, parentGlass(MINIPLAYER_GLASS));
    public static final StringSetting MINIPLAYER_COLOR = new StringSetting("morphe_music_miniplayer_color", ChangeMiniplayerColorPatch.COLOR_DEFAULT, true, parentGlassNot(MINIPLAYER_GLASS));
    public static final StringSetting CUSTOM_MINIPLAYER_COLOR_VALUE = new StringSetting("morphe_music_custom_miniplayer_color_value", "#3F51B5", true, parentGlassNot(MINIPLAYER_GLASS));
    public static final BooleanSetting CHANGE_NAVIGATION_BAR_COLOR = new BooleanSetting("morphe_music_change_navigation_bar_color", FALSE, true, parentsAll(parentNot(MINIPLAYER_COLOR, ChangeMiniplayerColorPatch.COLOR_DEFAULT), parentGlassNot(NAVIGATION_BAR_GLASS)));

    // SoundProof
    public static final BooleanSetting SOUNDPROOF_SHOW_BUTTON = new BooleanSetting("morphe_music_soundproof_show_button", FALSE, true);
    public static final BooleanSetting SOUNDPROOF_SKIP_AI_ARTISTS = new BooleanSetting("morphe_music_soundproof_skip_ai_artists", FALSE, false);
    public static final BooleanSetting SOUNDPROOF_TOAST_ON_SKIP = new BooleanSetting("morphe_music_soundproof_toast_on_skip", TRUE, false, parent(SOUNDPROOF_SKIP_AI_ARTISTS));
    public static final StringSetting SOUNDPROOF_ARTIST_WHITELIST = new StringSetting("morphe_music_soundproof_artist_whitelist", "", false, parentsAny(SOUNDPROOF_SHOW_BUTTON, SOUNDPROOF_SKIP_AI_ARTISTS));
    public static final IntegerSetting SOUNDPROOF_MINIMUM_AI_PERCENT = new IntegerSetting("morphe_music_soundproof_minimum_ai_percent", AiDetectionPolicy.DEFAULT_MINIMUM_AI_PERCENT, false, parentsAny(SOUNDPROOF_SHOW_BUTTON, SOUNDPROOF_SKIP_AI_ARTISTS));
    public static final IntegerSetting SOUNDPROOF_MINIMUM_VOTES = new IntegerSetting("morphe_music_soundproof_minimum_votes", AiDetectionPolicy.DEFAULT_MINIMUM_VOTES, false, parentsAny(SOUNDPROOF_SHOW_BUTTON, SOUNDPROOF_SKIP_AI_ARTISTS));

    // Spectrogram
    public static final EnumSetting<SpectrogramButton> SPECTROGRAM = new EnumSetting<>("morphe_music_spectrogram_button", SpectrogramButton.OFF, true);
    public static final FloatSetting SPECTROGRAM_MIN_HZ = new FloatSetting("morphe_music_spectrogram_min_hz", 20f);
    public static final FloatSetting SPECTROGRAM_MAX_HZ = new FloatSetting("morphe_music_spectrogram_max_hz", 24000f);
    public static final FloatSetting SPECTROGRAM_SECONDS = new FloatSetting("morphe_music_spectrogram_seconds", 8f);
    public static final EnumSetting<SpectrogramColors> SPECTROGRAM_COLORS = new EnumSetting<>("morphe_music_spectrogram_colors", SpectrogramColors.FIRE);
    public static final IntegerSetting SPECTROGRAM_FLOOR = new IntegerSetting("morphe_music_spectrogram_floor", -80);
    public static final IntegerSetting SPECTROGRAM_SYNC = new IntegerSetting("morphe_music_spectrogram_sync_offset", 0);
    public static final EnumSetting<SpectrogramQuality> SPECTROGRAM_QUALITY = new EnumSetting<>("morphe_music_spectrogram_quality", SpectrogramQuality.HIGH);
    public static final BooleanSetting SPECTROGRAM_LOGARITHMIC = new BooleanSetting("morphe_music_spectrogram_logarithmic", TRUE);

    // Scrobbling
    public static final BooleanSetting LISTENBRAINZ_SCROBBLING = new BooleanSetting("morphe_music_listenbrainz_enabled", FALSE, true);
    public static final StringSetting LISTENBRAINZ_USER_TOKEN = new StringSetting("morphe_music_listenbrainz_token", "", ImportExport.INCLUDE_SENSITIVE, parent(LISTENBRAINZ_SCROBBLING));
    public static final StringSetting LISTENBRAINZ_API_URL = new StringSetting("morphe_music_listenbrainz_api_url", "https://api.listenbrainz.org/", parent(LISTENBRAINZ_SCROBBLING));
    public static final BooleanSetting LASTFM_SCROBBLING = new BooleanSetting("morphe_music_lastfm_enabled", FALSE, true);
    public static final StringSetting LASTFM_SESSION_KEY = new StringSetting("morphe_music_lastfm_session_key", "", ImportExport.INCLUDE_SENSITIVE, parent(LASTFM_SCROBBLING));
    public static final StringSetting LASTFM_USERNAME = new StringSetting("morphe_music_lastfm_username", "", false, parent(LASTFM_SCROBBLING));
    public static final BooleanSetting LASTFM_LOVE_ON_LIKE = new BooleanSetting("morphe_music_lastfm_love_on_like", FALSE, true, parent(LASTFM_SCROBBLING));
    public static final BooleanSetting SCROBBLING_NOW_PLAYING = new BooleanSetting("morphe_music_scrobbling_now_playing", FALSE, true, parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING));
    public static final IntegerSetting SCROBBLING_MIN_SONG_DURATION = new IntegerSetting("morphe_music_scrobbling_min_song_duration", 30, true, parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING));
    public static final IntegerSetting SCROBBLING_DELAY_PERCENT = new IntegerSetting("morphe_music_scrobbling_delay_percent", 50, true, parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING));
    public static final IntegerSetting SCROBBLING_DELAY_SECONDS = new IntegerSetting("morphe_music_scrobbling_delay_seconds", 180, true, parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING));
    public static final BooleanSetting SCROBBLING_METADATA_CLEANUP = new BooleanSetting("morphe_music_scrobbling_metadata_cleanup", TRUE, true, parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING));
    public static final StringSetting SCROBBLING_CUSTOM_REGEX = new StringSetting("morphe_music_scrobbling_custom_regex", "", true, parentsAll(parent(SCROBBLING_METADATA_CLEANUP), parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING)));
    public static final BooleanSetting SCROBBLING_PARSE_TITLE = new BooleanSetting("morphe_music_scrobbling_parse_title", FALSE, true, parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING));
    public static final BooleanSetting SCROBBLING_GUESS_ALBUM = new BooleanSetting("morphe_music_scrobbling_guess_album", FALSE, true, parentsAny(LISTENBRAINZ_SCROBBLING, LASTFM_SCROBBLING));

    // SponsorBlock
    public static final BooleanSetting SB_ENABLED = new BooleanSetting("morphe_sb_enabled", TRUE);
    public static final BooleanSetting SB_TOAST_ON_SKIP = new BooleanSetting("morphe_sb_toast_on_skip", TRUE, parent(SB_ENABLED));
    public static final EnumSetting<SponsorBlockDuration> SB_TOAST_ON_SKIP_DURATION = new EnumSetting<>("morphe_sb_toast_on_skip_duration", SponsorBlockDuration.FOUR_SECONDS, parentsAll(SB_ENABLED, SB_TOAST_ON_SKIP));
    public static final BooleanSetting SB_TOAST_ON_CONNECTION_ERROR = new BooleanSetting("morphe_sb_toast_on_connection_error", TRUE, parent(SB_ENABLED));
    public static final BooleanSetting SB_OFFLINE_SEGMENTS = new BooleanSetting("morphe_sb_offline_segments", TRUE, parent(SB_ENABLED));
    public static final StringSetting SB_API_URL = new StringSetting("morphe_sb_api_url", "https://sponsor.ajay.app", parent(SB_ENABLED));
    /** Generated on the first segment submission. Not shown in the settings. Has a separate import/export warning specific to SB. */
    public static final StringSetting SB_PRIVATE_USER_ID = new StringSetting("morphe_sb_private_user_id_Do_Not_Share", "", false, ImportExport.INCLUDE);
    public static final StringSetting SB_CATEGORY_SPONSOR = new StringSetting("morphe_sb_sponsor", SKIP_AUTOMATICALLY.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_SPONSOR_COLOR = new StringSetting("morphe_sb_sponsor_color", "#FF00D400", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_SELF_PROMO = new StringSetting("morphe_sb_selfpromo", SKIP_AUTOMATICALLY.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_SELF_PROMO_COLOR = new StringSetting("morphe_sb_selfpromo_color", "#FFFFFF00", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_INTERACTION = new StringSetting("morphe_sb_interaction", SKIP_AUTOMATICALLY.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_INTERACTION_COLOR = new StringSetting("morphe_sb_interaction_color", "#FFCC00FF", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_INTRO = new StringSetting("morphe_sb_intro", SKIP_AUTOMATICALLY.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_INTRO_COLOR = new StringSetting("morphe_sb_intro_color", "#FF00FFFF", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_OUTRO = new StringSetting("morphe_sb_outro", SKIP_AUTOMATICALLY.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_OUTRO_COLOR = new StringSetting("morphe_sb_outro_color", "#FF0202ED", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_PREVIEW = new StringSetting("morphe_sb_preview", IGNORE.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_PREVIEW_COLOR = new StringSetting("morphe_sb_preview_color", "#FF008FD6", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_HOOK = new StringSetting("morphe_sb_hook", IGNORE.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_HOOK_COLOR = new StringSetting("morphe_sb_hook_color", "#FF395699", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_FILLER = new StringSetting("morphe_sb_filler", IGNORE.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_FILLER_COLOR = new StringSetting("morphe_sb_filler_color", "#FF7300FF", parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_MUSIC_OFFTOPIC = new StringSetting("morphe_sb_music_offtopic", SKIP_AUTOMATICALLY.morpheKeyValue, parent(SB_ENABLED));
    public static final StringSetting SB_CATEGORY_MUSIC_OFFTOPIC_COLOR = new StringSetting("morphe_sb_music_offtopic_color", "#FFFF9900", parent(SB_ENABLED));

    // Smart downloads
    public static final BooleanSetting SMART_DOWNLOADS = new BooleanSetting("morphe_music_smart_downloads", FALSE);
    public static final IntegerSetting SMART_DOWNLOADS_PLAY_THRESHOLD = new IntegerSetting("morphe_music_smart_downloads_play_threshold", 3, parent(SMART_DOWNLOADS));
    public static final IntegerSetting SMART_DOWNLOADS_MAX_SONGS = new IntegerSetting("morphe_music_smart_downloads_max_songs", 60, parent(SMART_DOWNLOADS));
    public static final IntegerSetting SMART_DOWNLOADS_MAX_STORAGE = new IntegerSetting("morphe_music_smart_downloads_max_storage", 1000, parent(SMART_DOWNLOADS));
    public static final EnumSetting<StorageMode> SMART_DOWNLOADS_STORAGE_MODE = new EnumSetting<>("morphe_music_smart_downloads_storage_mode", StorageMode.BALANCED, parent(SMART_DOWNLOADS));
    public static final EnumSetting<CleanupMode> SMART_DOWNLOADS_CLEANUP_MODE = new EnumSetting<>("morphe_music_smart_downloads_cleanup_mode", CleanupMode.AUTOMATIC, parent(SMART_DOWNLOADS));
    public static final IntegerSetting SMART_DOWNLOADS_INACTIVITY_DAYS = new IntegerSetting("morphe_music_smart_downloads_inactivity_days", 14, parent(SMART_DOWNLOADS));
    public static final IntegerSetting SMART_DOWNLOADS_RESET_DAYS = new IntegerSetting("morphe_music_smart_downloads_reset_days", 0, parent(SMART_DOWNLOADS));
    public static final BooleanSetting SMART_DOWNLOADS_WIFI_ONLY = new BooleanSetting("morphe_music_smart_downloads_wifi_only", TRUE, parent(SMART_DOWNLOADS));
    public static final BooleanSetting SMART_DOWNLOADS_LIKE_BOOST = new BooleanSetting("morphe_music_smart_downloads_like_boost", TRUE, parent(SMART_DOWNLOADS));
    public static final BooleanSetting SMART_DOWNLOADS_BATTERY_GUARD = new BooleanSetting("morphe_music_smart_downloads_battery_guard", TRUE, parent(SMART_DOWNLOADS));
    public static final BooleanSetting SMART_DOWNLOADS_TOOLBAR_BUTTON = new BooleanSetting("morphe_music_smart_downloads_toolbar_button", TRUE, parent(SMART_DOWNLOADS));
    public static final BooleanSetting SMART_DOWNLOADS_RECOMMENDATIONS = new BooleanSetting("morphe_music_smart_downloads_recommendations", TRUE, parent(SMART_DOWNLOADS));
    public static final BooleanSetting SMART_DOWNLOADS_CLOUD_SYNC = new BooleanSetting("morphe_music_smart_downloads_cloud_sync", FALSE, parent(SMART_DOWNLOADS));
    public static final EnumSetting<SmartSyncManager.Schedule> SMART_DOWNLOADS_SYNC_SCHEDULE = new EnumSetting<>("morphe_music_smart_downloads_sync_schedule", SmartSyncManager.Schedule.DAILY, parentsAll(SMART_DOWNLOADS, SMART_DOWNLOADS_CLOUD_SYNC));
    /** Id of the playlist that has the backup of this device, or empty if there is none yet. */
    public static final StringSetting SMART_DOWNLOADS_SYNC_PLAYLIST_ID = new StringSetting("morphe_music_smart_downloads_sync_playlist_id", "", false, ImportExport.EXCLUDE);
    public static final LongSetting SMART_DOWNLOADS_SYNC_LAST_BACKUP_MS = new LongSetting("morphe_music_smart_downloads_sync_last_backup_ms", 0L, false, ImportExport.EXCLUDE);
    /** When the backup was made that has no songs this device does not know. */
    public static final LongSetting SMART_DOWNLOADS_SYNC_KNOWN_BACKUP_SEC = new LongSetting("morphe_music_smart_downloads_sync_known_backup_sec", 0L, false, ImportExport.EXCLUDE);
    /** Hash of the songs on this device when they were backed up. */
    public static final StringSetting SMART_DOWNLOADS_SYNC_CONTENT_HASH = new StringSetting("morphe_music_smart_downloads_sync_content_hash", "", false, ImportExport.EXCLUDE);
    /** If the backup was restored on this device, or there was none. */
    public static final BooleanSetting SMART_DOWNLOADS_SYNC_RESTORE_CHECKED = new BooleanSetting("morphe_music_smart_downloads_sync_restore_checked", FALSE, false, ImportExport.EXCLUDE);
    /** If the dashboard has to tell that songs were restored. */
    public static final BooleanSetting SMART_DOWNLOADS_SYNC_WELCOME_PENDING = new BooleanSetting("morphe_music_smart_downloads_sync_welcome_pending", FALSE, false, ImportExport.EXCLUDE);

    // Ask Music
    public static final BooleanSetting ASK_MUSIC_ENABLED = new BooleanSetting("morphe_music_ask_music_enabled", FALSE, true);
    public static final IntegerSetting ASK_MUSIC_TRACK_COUNT = new IntegerSetting("morphe_music_ask_music_track_count", 15, parent(ASK_MUSIC_ENABLED));
    public static final StringSetting ASK_MUSIC_YOUTUBE_TOKEN = new StringSetting("morphe_music_ask_music_youtube_token", "", ImportExport.INCLUDE_SENSITIVE, parent(ASK_MUSIC_ENABLED));
    public static final StringSetting ASK_MUSIC_YOUTUBE_PRIVACY = new StringSetting("morphe_music_ask_music_youtube_privacy", "private", parent(ASK_MUSIC_ENABLED));

    // Video
    public static final BooleanSetting VIDEO_EFFECT_MENU = new BooleanSetting("morphe_music_video_effect_menu", TRUE);
    public static final BooleanSetting MODERN_VIDEO_QUALITY_MENU = new BooleanSetting("morphe_music_modern_video_quality_menu", TRUE);
    public static final BooleanSetting REMEMBER_VIDEO_QUALITY_LAST_SELECTED_TOAST = new BooleanSetting("morphe_remember_video_quality_last_selected_toast", TRUE, false, parent(REMEMBER_VIDEO_QUALITY_LAST_SELECTED));

    // Migration
    private static final BooleanSetting DOWNLOAD_BUTTON_OVERRIDE_MIGRATED = new BooleanSetting("morphe_download_button_override_migrated", FALSE, false, ImportExport.EXCLUDE);
    private static final BooleanSetting DEPRECATED_SHOW_NAVIGATION_BAR_SETTINGS_BUTTON = new BooleanSetting("morphe_music_show_navigation_bar_settings_button", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_NAVIGATION_BAR_SETTINGS_BUTTON_TYPE = new BooleanSetting("morphe_music_show_navigation_bar_settings_button_type", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON = new BooleanSetting("morphe_music_show_toolbar_settings_button", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_TYPE = new BooleanSetting("morphe_music_show_toolbar_settings_button_type", FALSE);
    private static final BooleanSetting DEPRECATED_CHANGE_MINIPLAYER_COLOR = new BooleanSetting("morphe_music_change_miniplayer_color", FALSE);
    private static final BooleanSetting DEPRECATED_CUSTOM_MINIPLAYER_COLOR = new BooleanSetting("morphe_music_custom_miniplayer_color", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_UPLOAD_DATE = new BooleanSetting("morphe_music_show_upload_date", FALSE);
    private static final BooleanSetting DEPRECATED_SHOW_UPLOAD_DATE_EXACT = new BooleanSetting("morphe_music_show_upload_date_exact", FALSE);
    private static final BooleanSetting DEPRECATED_LYRICS_SPRING_SCROLL = new BooleanSetting("morphe_music_lyrics_spring_scroll", TRUE);
    private static final BooleanSetting DEPRECATED_LYRICS_RELAX_SCROLL = new BooleanSetting("morphe_music_lyrics_relax_scroll", FALSE);
    private static final BooleanSetting DEPRECATED_LYRICS_HIDE_PLAYED = new BooleanSetting("morphe_music_lyrics_hide_played", FALSE);
    private static final BooleanSetting DEPRECATED_LYRICS_HIDE_UNPLAYED = new BooleanSetting("morphe_music_lyrics_hide_unplayed", FALSE);
    private static final BooleanSetting DEPRECATED_AUDIO_VIDEO_BACKGROUND_SEARCH = new BooleanSetting("morphe_music_background_audio_video_search", FALSE);
    private static final BooleanSetting DEPRECATED_AUDIO_VIDEO_BACKGROUND_SEARCH_WIFI_ONLY = new BooleanSetting("morphe_music_background_audio_video_wifi_only", FALSE);
    private static final BooleanSetting DEPRECATED_SPECTROGRAM = new BooleanSetting("morphe_music_spectrogram", FALSE);
    private static final BooleanSetting DEPRECATED_SPECTROGRAM_TOP_BAR_BUTTON = new BooleanSetting("morphe_music_spectrogram_top_bar_button", FALSE);
    private static final BooleanSetting DEPRECATED_BACK_OPENS_HOME = new BooleanSetting("morphe_music_back_opens_home", FALSE);
    private static final BooleanSetting DEPRECATED_EXTERNAL_DOWNLOADER_ACTION_BUTTON = new BooleanSetting("morphe_external_downloader_action_button", FALSE);
    private static final BooleanSetting DEPRECATED_EXTERNAL_DOWNLOADER_FLYOUT_MENU = new BooleanSetting("morphe_external_downloader_flyout_menu", FALSE);
    private static final BooleanSetting DEPRECATED_HIDE_LIBRARY_NEW_BUTTON = new BooleanSetting("morphe_music_hide_library_new_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_NOTIFICATION_BUTTON = new BooleanSetting("morphe_music_hide_notification_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_MUSIC_IN_APP_DOWNLOADS = new BooleanSetting("morphe_music_in_app_downloads", FALSE);
    private static final BooleanSetting DEPRECATED_SONOS_CAST = new BooleanSetting("morphe_music_sonos_cast", FALSE, true);
    private static final BooleanSetting DEPRECATED_LYRICS_DYNAMIC_BACKGROUND = new BooleanSetting("morphe_music_lyrics_dynamic_background", TRUE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND = new BooleanSetting("morphe_music_lyrics_fullscreen_dynamic_background", TRUE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_DISPLAY_ARTIST_FIRST = new BooleanSetting("morphe_music_lyrics_display_artist_first", FALSE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_USE_AI_TRANSLATION = new BooleanSetting("morphe_music_lyrics_use_ai_translation", FALSE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_USE_AI_ROMANIZATION = new BooleanSetting("morphe_music_lyrics_use_ai_romanization", FALSE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_LOCAL_ROMANIZATION = new BooleanSetting("morphe_music_lyrics_local_romanization", FALSE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_FORCE_CENTER = new BooleanSetting("morphe_music_lyrics_force_center", FALSE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_DUET_OPPOSITE_SIDE = new BooleanSetting("morphe_music_lyrics_duet_opposite_side", TRUE, false);
    private static final IntegerSetting DEPRECATED_PLAYBACK_SPEED = new IntegerSetting("morphe_music_playback_speed", 100);
    private static final StringSetting DEPRECATED_LYRICS_COPY_BUTTON_MODE = new StringSetting("morphe_music_lyrics_copy_button_mode", "copy", false);
    private static final BooleanSetting DEPRECATED_LYRICS_WORD_SMOOTH_SWEEP = new BooleanSetting("morphe_music_lyrics_word_smooth_sweep", TRUE, false);
    private static final BooleanSetting DEPRECATED_LYRICS_COLOROS_LOCKSCREEN = new BooleanSetting("morphe_music_lyrics_coloros_lockscreen", TRUE, false);
    private static final BooleanSetting DEPRECATED_LISTENBRAINZ_NOW_PLAYING = new BooleanSetting("morphe_music_listenbrainz_now_playing", FALSE);
    private static final IntegerSetting DEPRECATED_LISTENBRAINZ_MIN_SONG_DURATION = new IntegerSetting("morphe_music_listenbrainz_min_song_duration", 30);
    private static final IntegerSetting DEPRECATED_LISTENBRAINZ_DELAY_PERCENT = new IntegerSetting("morphe_music_listenbrainz_delay_percent", 50);
    private static final IntegerSetting DEPRECATED_LISTENBRAINZ_DELAY_SECONDS = new IntegerSetting("morphe_music_listenbrainz_delay_seconds", 180);
    private static final BooleanSetting DEPRECATED_LASTFM_NOW_PLAYING = new BooleanSetting("morphe_music_lastfm_now_playing", FALSE);
    private static final IntegerSetting DEPRECATED_LASTFM_MIN_SONG_DURATION = new IntegerSetting("morphe_music_lastfm_min_song_duration", 30);
    private static final IntegerSetting DEPRECATED_LASTFM_DELAY_PERCENT = new IntegerSetting("morphe_music_lastfm_delay_percent", 50);
    private static final IntegerSetting DEPRECATED_LASTFM_DELAY_SECONDS = new IntegerSetting("morphe_music_lastfm_delay_seconds", 180);

    public static final BooleanSetting DISCORD_RPC_METADATA_CLEANUP = new BooleanSetting("morphe_music_discord_rpc_metadata_cleanup", TRUE, false, parent(DISCORD_RPC_ENABLED));

    static {
        migrateOldSettingToNew(DEPRECATED_HIDE_LIBRARY_NEW_BUTTON, HIDE_NEW_BUTTON);
        migrateOldSettingToNew(DEPRECATED_HIDE_NOTIFICATION_BUTTON, HIDE_ACTIVITY_BUTTON);
        migrateOldSettingToNew(DEPRECATED_SONOS_CAST, CASTING);
        migrateInAppDownloadsToDownloadMode();
        migrateDownloadButtonOverride();
        migrateLyricsArtistFirstToTrackFormat();
        migrateQuickLrcEnabled();
        migrateLyricsProviderSwitches();
        migrateLyricsProviderRename();
        migrateLyricsAlignment();
        migrateLyricsDynamicBackground(DEPRECATED_LYRICS_DYNAMIC_BACKGROUND, LYRICS_PANEL_BG_MODE);
        migrateLyricsDynamicBackground(DEPRECATED_LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND, LYRICS_FULLSCREEN_BG_MODE);
        migrateLyricsWhiteText(LYRICS_TEXT_COLOR_SLOT);
        migrateLyricsWhiteText(LYRICS_FULLSCREEN_TEXT_COLOR_SLOT);
        migrateLyricsCopyButtonMode();
        migrateWordAnimation();
        migrateOldSettingToNew(DEPRECATED_LYRICS_COLOROS_LOCKSCREEN, LYRICS_LYRICINFO_LOCKSCREEN);
        migratePlaybackSpeed();
        migrateSwitchesToLists();
        // Each service had its own copy. ListenBrainz is migrated last, so its values win.
        migrateOldSettingToNew(DEPRECATED_LASTFM_NOW_PLAYING, SCROBBLING_NOW_PLAYING);
        migrateOldSettingToNew(DEPRECATED_LASTFM_MIN_SONG_DURATION, SCROBBLING_MIN_SONG_DURATION);
        migrateOldSettingToNew(DEPRECATED_LASTFM_DELAY_PERCENT, SCROBBLING_DELAY_PERCENT);
        migrateOldSettingToNew(DEPRECATED_LASTFM_DELAY_SECONDS, SCROBBLING_DELAY_SECONDS);
        migrateOldSettingToNew(DEPRECATED_LISTENBRAINZ_NOW_PLAYING, SCROBBLING_NOW_PLAYING);
        migrateOldSettingToNew(DEPRECATED_LISTENBRAINZ_MIN_SONG_DURATION, SCROBBLING_MIN_SONG_DURATION);
        migrateOldSettingToNew(DEPRECATED_LISTENBRAINZ_DELAY_PERCENT, SCROBBLING_DELAY_PERCENT);
        migrateOldSettingToNew(DEPRECATED_LISTENBRAINZ_DELAY_SECONDS, SCROBBLING_DELAY_SECONDS);
    }

    static {
        if (!SPOOF_APP_VERSION_TARGET.isSetToDefault() &&
                SPOOF_APP_VERSION_TARGET.get().compareTo(SPOOF_APP_VERSION_TARGET.defaultValue) < 0) {
            Logger.printInfo(() -> "Resetting spoof app version");
            SPOOF_APP_VERSION_TARGET.resetToDefault();
        }

        SeekBarPreference.register(new SeekBarConfig(SCROBBLING_MIN_SONG_DURATION,
                10, 60, 5, "s"));
        SeekBarPreference.register(new SeekBarConfig(SCROBBLING_DELAY_PERCENT,
                30, 95, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(SCROBBLING_DELAY_SECONDS,
                30, 360, 10, "s"));
        SeekBarPreference.register(new SeekBarConfig(SMART_DOWNLOADS_MAX_SONGS,
                SmartDownloadsManager.MIN_MAX_SONGS, 1000, 10, ""));
        SeekBarPreference.register(new SeekBarConfig(SMART_DOWNLOADS_MAX_STORAGE,
                SmartDownloadsManager.MIN_MAX_STORAGE_MB, 20000, 250, " MB"));
        SeekBarPreference.register(new SeekBarConfig(SOUNDPROOF_MINIMUM_AI_PERCENT,
                5, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(SOUNDPROOF_MINIMUM_VOTES,
                1, 50, 1, ""));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_BLUR,
                0, 40, 1, "dp"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_RIM,
                0, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_HEIGHT,
                60, 160, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_WIDTH,
                50, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_BAR_GLASS_BUTTON_SPACING,
                8, 96, 4, "dp"));
        SeekBarPreference.register(new SeekBarConfig(MINIPLAYER_GLASS_OPACITY,
                0, 100, 1, "%"));
        SeekBarPreference.register(new SeekBarConfig(MINIPLAYER_GLASS_BLUR,
                0, 40, 1, "dp"));
        SeekBarPreference.register(new SeekBarConfig(MINIPLAYER_GLASS_RIM,
                0, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(MINIPLAYER_GLASS_CORNER_RADIUS,
                8, 32, 1, "dp"));
        SeekBarPreference.register(new SeekBarConfig(MINIPLAYER_GLASS_ARTWORK_PADDING,
                4, 14, 1, "dp"));
        SeekBarPreference.register(new SeekBarConfig(LYRICS_TEXT_SIZE,
                18, 36, 2, "sp"));
        SeekBarPreference.register(new SeekBarConfig(LYRICS_FULLSCREEN_TEXT_SIZE,
                18, 36, 2, "sp"));
        SeekBarPreference.register(new SeekBarConfig(LYRICS_OFFSET_MS,
                -2000, 2000, 100, "ms"));
        SeekBarPreference.register(new SeekBarConfig(LYRICS_MINI_NEXT_OFFSET_MS,
                -2000, 2000, 100, "ms"));
        SeekBarPreference.register(new SeekBarConfig(ARTWORK_BACKGROUND_BRIGHTNESS,
                5, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(ASK_MUSIC_TRACK_COUNT,
                5, 30, 1, ""));

        // Must run before any code reads a SegmentCategory setting.
        MusicSponsorBlockConfig.install();
    }

    /**
     * Switches that excluded each other, or only worked together, were merged into lists.
     */
    private static void migrateSwitchesToLists() {
        migrateSwitchesToList(DEPRECATED_CHANGE_MINIPLAYER_COLOR, DEPRECATED_CUSTOM_MINIPLAYER_COLOR,
                MINIPLAYER_COLOR, ChangeMiniplayerColorPatch.COLOR_MATCH_PLAYER, null, ColorListPreference.CUSTOM_COLOR);
        migrateSwitchesToList(DEPRECATED_SHOW_UPLOAD_DATE, DEPRECATED_SHOW_UPLOAD_DATE_EXACT,
                UPLOAD_DATE, UploadDateFormat.RELATIVE, null, UploadDateFormat.EXACT);
        migrateSwitchesToList(DEPRECATED_LYRICS_HIDE_PLAYED, DEPRECATED_LYRICS_HIDE_UNPLAYED,
                LYRICS_HIDDEN_LINES, LyricsHiddenLines.PLAYED, LyricsHiddenLines.UNPLAYED, LyricsHiddenLines.PLAYED_AND_UNPLAYED);
        migrateSwitchesToList(DEPRECATED_SHOW_NAVIGATION_BAR_SETTINGS_BUTTON, DEPRECATED_SHOW_NAVIGATION_BAR_SETTINGS_BUTTON_TYPE,
                NAVIGATION_BAR_SETTINGS_BUTTON, SettingsButtonMode.APP_SETTINGS, null, SettingsButtonMode.MORPHE_SETTINGS);
        migrateSwitchesToList(DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON, DEPRECATED_SHOW_TOOLBAR_SETTINGS_BUTTON_TYPE,
                TOOLBAR_SETTINGS_BUTTON, SettingsButtonMode.APP_SETTINGS, null, SettingsButtonMode.MORPHE_SETTINGS);
        migrateSwitchesToList(DEPRECATED_AUDIO_VIDEO_BACKGROUND_SEARCH, DEPRECATED_AUDIO_VIDEO_BACKGROUND_SEARCH_WIFI_ONLY,
                AUDIO_VIDEO_BACKGROUND_SEARCH, BackgroundSearchMode.ALWAYS, null, BackgroundSearchMode.WIFI);
        migrateSwitchesToList(DEPRECATED_SPECTROGRAM, DEPRECATED_SPECTROGRAM_TOP_BAR_BUTTON,
                SPECTROGRAM, SpectrogramButton.PLAYER_MENU, null, SpectrogramButton.TOP_BAR);

        // Back always had to be used twice on the Home tab.
        if (DEPRECATED_BACK_OPENS_HOME.get()) {
            BACK_ACTION.save(BackAction.OPEN_HOME_CLOSE_TWICE);
            DEPRECATED_BACK_OPENS_HOME.resetToDefault();
        }

        // Spring scrolling was on by default.
        if (!DEPRECATED_LYRICS_SPRING_SCROLL.get()) {
            LYRICS_SCROLL_ANIMATION.save(LyricsScrollAnimation.SIMPLE);
        } else if (DEPRECATED_LYRICS_RELAX_SCROLL.get()) {
            LYRICS_SCROLL_ANIMATION.save(LyricsScrollAnimation.RELAXED);
        }
        DEPRECATED_LYRICS_SPRING_SCROLL.resetToDefault();
        DEPRECATED_LYRICS_RELAX_SCROLL.resetToDefault();
    }

    /**
     * The playback speed percent was replaced with a speed factor.
     */
    private static void migratePlaybackSpeed() {
        if (DEPRECATED_PLAYBACK_SPEED.isSetToDefault()) {
            return;
        }
        if (PLAYBACK_SPEED.isSetToDefault()) {
            PLAYBACK_SPEED.save(DEPRECATED_PLAYBACK_SPEED.get() / 100f);
        }
        DEPRECATED_PLAYBACK_SPEED.resetToDefault();
    }

    /**
     * The in-app downloads switch was replaced with the download mode.
     */
    private static void migrateInAppDownloadsToDownloadMode() {
        if (DEPRECATED_MUSIC_IN_APP_DOWNLOADS.isSetToDefault()) {
            return;
        }
        // The switch was only used together with the Download button override.
        if (DOWNLOAD_MODE.isSetToDefault() && DEPRECATED_EXTERNAL_DOWNLOADER_ACTION_BUTTON.get()) {
            DOWNLOAD_MODE.save(DownloadMode.IN_APP);
        }
        DEPRECATED_MUSIC_IN_APP_DOWNLOADS.resetToDefault();
    }

    /** The dynamic background switch, which only the blur style used, became a style of its own. */
    private static void migrateLyricsDynamicBackground(BooleanSetting dynamicBackground, StringSetting style) {
        if (!dynamicBackground.get() && style.isSetToDefault()) {
            style.save(LYRICS_BG_DEFAULT);
        }
        dynamicBackground.resetToDefault();
    }

    /** The white preset looks like the default text color, and is not in the list of colors. */
    private static void migrateLyricsWhiteText(IntegerSetting slot) {
        if (slot.get() == LyricsBackgroundStyle.WHITE_TEXT_PRESET_SLOT) {
            slot.resetToDefault();
        }
    }

    /** The artist first switch was replaced with the track label format. */
    private static void migrateLyricsArtistFirstToTrackFormat() {
        if (DEPRECATED_LYRICS_DISPLAY_ARTIST_FIRST.get() && LYRICS_MINI_TRACK_FORMAT.isSetToDefault()) {
            LYRICS_MINI_TRACK_FORMAT.save(MiniLyricsFormatter.ARTIST_FIRST_TRACK_FORMAT);
        }
        DEPRECATED_LYRICS_DISPLAY_ARTIST_FIRST.resetToDefault();
    }

    /**
     * Before the switch existed a stored key alone turned QuickLRC on, so leaving the new switch
     * off would take the feature away from everyone who had configured it.
     */
    @SuppressWarnings("ConstantValue")
    private static void migrateQuickLrcEnabled() {
        if (LYRICS_QUICKLRC_ENABLED.isSetToDefault()) {
            return;
        }
        String key = LYRICS_TRANSCRIBE_KEY.get();
        if (key != null && !key.trim().isEmpty()) {
            LYRICS_QUICKLRC_ENABLED.save(true);
        }
    }

    /** The three switches of v2.0.0 became entries of the provider lists. */
    private static void migrateLyricsProviderSwitches() {
        // Writing the defaults back would pin them, so a future default change would never apply.
        if (DEPRECATED_LYRICS_USE_AI_TRANSLATION.isSetToDefault()
                && DEPRECATED_LYRICS_USE_AI_ROMANIZATION.isSetToDefault()
                && DEPRECATED_LYRICS_LOCAL_ROMANIZATION.isSetToDefault()) {
            return;
        }

        if (DEPRECATED_LYRICS_USE_AI_TRANSLATION.get()) {
            LYRICS_TRANSLATION_PROVIDERS.save(ProcessingProviders.withProviderEnabled(
                    LYRICS_TRANSLATION_PROVIDERS.get(), ProcessingProviders.TRANSLATION_ORDER,
                    ProcessingProviders.OPENAI_COMPATIBLE, true));
        }
        if (DEPRECATED_LYRICS_USE_AI_ROMANIZATION.get()) {
            LYRICS_ROMANIZATION_PROVIDERS.save(ProcessingProviders.withProviderEnabled(
                    LYRICS_ROMANIZATION_PROVIDERS.get(), ProcessingProviders.ROMANIZATION_ORDER,
                    ProcessingProviders.OPENAI_COMPATIBLE, true));
        }
        if (DEPRECATED_LYRICS_LOCAL_ROMANIZATION.get()) {
            LYRICS_ROMANIZATION_PROVIDERS.save(ProcessingProviders.withProviderEnabled(
                    LYRICS_ROMANIZATION_PROVIDERS.get(), ProcessingProviders.ROMANIZATION_ORDER,
                    ProcessingProviders.LOCAL, true));
        }

        DEPRECATED_LYRICS_USE_AI_TRANSLATION.resetToDefault();
        DEPRECATED_LYRICS_USE_AI_ROMANIZATION.resetToDefault();
        DEPRECATED_LYRICS_LOCAL_ROMANIZATION.resetToDefault();
    }

    /**
     * Keeps stored provider positions and enabled state across renames: {@code BiniLyrics} became
     * {@code LyricsPlus}, and {@code RMM} became {@code SpicyLyrics}.
     */
    private static void migrateLyricsProviderRename() {
        if (LYRICS_SOURCE.isSetToDefault()) {
            return;
        }
        String order = LYRICS_SOURCE.get();
        if (!order.contains("BiniLyrics") && !order.contains("RMM")) {
            return;
        }
        String migrated = order.replace("BiniLyrics", "LyricsPlus")
                .replace("RMM", "SpicyLyrics");
        if (migrated.equals(DEFAULT_LYRICS_ORDER)) {
            LYRICS_SOURCE.resetToDefault();
        } else {
            LYRICS_SOURCE.save(migrated);
        }
    }

    /** Always center lyrics and Opposite-side duet alignment became one alignment list. */
    private static void migrateLyricsAlignment() {
        if (DEPRECATED_LYRICS_FORCE_CENTER.get()) {
            LYRICS_ALIGNMENT_MODE.save(ALIGNMENT_CENTER);
        } else if (!DEPRECATED_LYRICS_DUET_OPPOSITE_SIDE.get()) {
            LYRICS_ALIGNMENT_MODE.save(ALIGNMENT_SAME_SIDE);
        }
        DEPRECATED_LYRICS_FORCE_CENTER.resetToDefault();
        DEPRECATED_LYRICS_DUET_OPPOSITE_SIDE.resetToDefault();
    }

    /** The smooth-sweep switch became the word animation mode list. */
    private static void migrateWordAnimation() {
        if (!LYRICS_WORD_ANIMATION_MODE.isSetToDefault()) {
            DEPRECATED_LYRICS_WORD_SMOOTH_SWEEP.resetToDefault();
            return;
        }
        if (!DEPRECATED_LYRICS_WORD_SMOOTH_SWEEP.isSetToDefault()) {
            LYRICS_WORD_ANIMATION_MODE.save(DEPRECATED_LYRICS_WORD_SMOOTH_SWEEP.get()
                    ? WORD_ANIM_SMOOTH : WORD_ANIM_SHARP);
        }
        DEPRECATED_LYRICS_WORD_SMOOTH_SWEEP.resetToDefault();
    }

    /**
     * The share mode of the copy button moved to a long press on a line, so whoever picked it
     * keeps a way to open the line selection.
     */
    private static void migrateLyricsCopyButtonMode() {
        if ("share".equals(DEPRECATED_LYRICS_COPY_BUTTON_MODE.get())) {
            LYRICS_LONG_PRESS_SHARE_MODE.save(true);
        }
        DEPRECATED_LYRICS_COPY_BUTTON_MODE.resetToDefault();
    }

    /**
     * The External downloader mode now always replaces the Download button and menu, and the overrides
     * were removed. Before, the Download button and menu were only replaced if their override was on.
     * The menu overrides are not migrated to the new menu switch, which also applies to in-app downloads.
     * The External downloader mode is still in use, so a marker is the only way to tell this already ran.
     */
    private static void migrateDownloadButtonOverride() {
        if (DOWNLOAD_BUTTON_OVERRIDE_MIGRATED.get()) {
            return;
        }
        final boolean override = DEPRECATED_EXTERNAL_DOWNLOADER_ACTION_BUTTON.get();
        DownloadMode mode = DOWNLOAD_MODE.get();
        if (mode == DownloadMode.DEFAULT && override) {
            DOWNLOAD_MODE.save(DownloadMode.EXTERNAL);
        } else if (mode == DownloadMode.EXTERNAL && !override) {
            // Nothing was replaced.
            DOWNLOAD_MODE.save(DownloadMode.DEFAULT);
        }
        DEPRECATED_EXTERNAL_DOWNLOADER_ACTION_BUTTON.resetToDefault();
        DEPRECATED_EXTERNAL_DOWNLOADER_FLYOUT_MENU.resetToDefault();
        DOWNLOAD_BUTTON_OVERRIDE_MIGRATED.save(true);
    }
}
