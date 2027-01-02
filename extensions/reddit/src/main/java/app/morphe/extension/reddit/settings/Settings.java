/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings;

import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static app.morphe.extension.shared.settings.Setting.ImportExport;
import static app.morphe.extension.shared.settings.Setting.migrateOldSettingToNew;
import static app.morphe.extension.shared.settings.Setting.parent;
import static app.morphe.extension.shared.settings.Setting.parentNot;
import static app.morphe.extension.shared.settings.Setting.parentsAll;
import static app.morphe.extension.shared.settings.Setting.parentsAny;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.patches.AppLook;
import app.morphe.extension.reddit.patches.AutoCaptionsPatch;
import app.morphe.extension.reddit.patches.AutoCaptionsPatch.CaptionEngineType;
import app.morphe.extension.reddit.patches.AutoModeratorCommentsPatch.AutoModeratorComments;
import app.morphe.extension.reddit.patches.AvatarShapePatch.AvatarShape;
import app.morphe.extension.reddit.patches.CollapseAllCommentsPatch.CollapseAllScope;
import app.morphe.extension.reddit.patches.ColorizeCommentIndentLinesPatch.CommentLinePalette;
import app.morphe.extension.reddit.patches.ContentTypeFilterPatch.ContentType;
import app.morphe.extension.reddit.patches.CornerStylePatch.CornerStyle;
import app.morphe.extension.reddit.patches.CustomizeSearchBarPatch.SearchBarHeight;
import app.morphe.extension.reddit.patches.CustomizeSearchBarPatch.SearchBarOutline;
import app.morphe.extension.reddit.patches.FeedAutoScrollPatch.ScrollSpeed;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.FrostedGlassAvailability;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassColor;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassSearchButtonSide;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStrength;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.patches.HideNavigationButtonsPatch;
import app.morphe.extension.reddit.patches.HideViewedPostsPatch.ViewedPosts;
import app.morphe.extension.reddit.patches.LoadingStylePatch.LoadingStyle;
import app.morphe.extension.reddit.patches.PermanentNsfwPatch;
import app.morphe.extension.reddit.patches.PostButtonStylePatch.PostButtonStyle;
import app.morphe.extension.reddit.patches.PostCardStylePatch.ButtonsAvailability;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardButtons;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.patches.PostSidePanelPatch.FeedDim;
import app.morphe.extension.reddit.patches.PostSidePanelPatch.PanelWidth;
import app.morphe.extension.reddit.patches.PrivateBrowsingModePatch.PrivateBrowsingMode;
import app.morphe.extension.reddit.patches.QuickButtonsPatch.QuickButton;
import app.morphe.extension.reddit.patches.RecentlyVisitedLimitPatch;
import app.morphe.extension.reddit.patches.RoundedPostCardsPatch.FeedCardColor;
import app.morphe.extension.reddit.patches.SanitizeSharingLinksPatch.CustomShareLinkDomainAvailability;
import app.morphe.extension.reddit.patches.SanitizeSharingLinksPatch.ShareLinkDomain;
import app.morphe.extension.reddit.patches.ShowViewCountPatch.ViewCount;
import app.morphe.extension.reddit.patches.SwipePostsPatch.SwipeAction;
import app.morphe.extension.reddit.patches.SwipePostsPatch.SwipePostsAvailability;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.patches.TabletGridFeedPatch.GridColumns;
import app.morphe.extension.reddit.patches.ThemePatch.CustomColorAvailability;
import app.morphe.extension.reddit.patches.ThemePatch.MaterialYouStrengthAvailability;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeAccent;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeBackground;
import app.morphe.extension.reddit.patches.ThemePatch.ThemeStrength;
import app.morphe.extension.reddit.patches.ThemePatch.UpvoteAvailability;
import app.morphe.extension.reddit.patches.TitleStylePatch.TitleStyle;
import app.morphe.extension.reddit.patches.VideoPlaybackSpeedPatch.PlaybackSpeedControls;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.EnumSetting;
import app.morphe.extension.shared.settings.FloatSetting;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;

public class Settings extends BaseSettings {
    private static final Setting.Availability NSFW_NOT_PERMANENTLY_DISABLED = () -> !PermanentNsfwPatch.isEnabled();

    // Ads
    public static final BooleanSetting HIDE_COMMENT_ADS = new BooleanSetting("morphe_hide_comment_ads", TRUE, true);
    public static final BooleanSetting HIDE_POST_ADS = new BooleanSetting("morphe_hide_post_ads", TRUE, true);

    // Filters
    public static final EnumSetting<ContentType> CONTENT_TYPE_FILTER = new EnumSetting<>("morphe_content_type_filter", ContentType.ALL);
    /**
     * Flair filters such as gaming::Discussion, one per line.
     */
    public static final StringSetting FLAIR_FILTERS = new StringSetting("morphe_flair_filters", "");
    public static final BooleanSetting FLAIR_FILTERS_REMEMBER_SEEN = new BooleanSetting("morphe_flair_filters_remember_seen", FALSE);
    public static final EnumSetting<ViewedPosts> HIDE_VIEWED_POSTS = new EnumSetting<>("morphe_hide_viewed_posts", ViewedPosts.OFF);
    public static final BooleanSetting SWIPE_POSTS = new BooleanSetting("morphe_swipe_posts", FALSE, new SwipePostsAvailability());
    public static final EnumSetting<SwipeAction> SWIPE_POSTS_RIGHT = new EnumSetting<>("morphe_swipe_posts_right", SwipeAction.SAVE, parent(SWIPE_POSTS));
    public static final EnumSetting<SwipeAction> SWIPE_POSTS_LEFT = new EnumSetting<>("morphe_swipe_posts_left", SwipeAction.HIDE, parent(SWIPE_POSTS));
    /**
     * Regular expressions, one per line.
     */
    public static final StringSetting KEYWORD_FILTERS = new StringSetting("morphe_keyword_filters", "");
    /**
     * Regular expressions, one per line.
     */
    public static final StringSetting SUBREDDIT_FILTERS = new StringSetting("morphe_subreddit_filters", "");

    // Layout
    public static final BooleanSetting ALWAYS_SHOW_HIDE = new BooleanSetting("morphe_always_show_hide", FALSE);
    public static final EnumSetting<AutoModeratorComments> AUTOMODERATOR_COMMENTS = new EnumSetting<>("morphe_automoderator_comments", AutoModeratorComments.SHOW);
    public static final BooleanSetting COLLAPSE_ALL_COMMENTS = new BooleanSetting("morphe_collapse_all_comments", TRUE);
    public static final EnumSetting<CollapseAllScope> COLLAPSE_ALL_COMMENTS_SCOPE = new EnumSetting<>("morphe_collapse_all_comments_scope", CollapseAllScope.TOP_COMMENTS, parent(COLLAPSE_ALL_COMMENTS));
    public static final BooleanSetting COLLAPSED_PAGE_HEADERS = new BooleanSetting("morphe_collapsed_page_headers", FALSE);
    public static final BooleanSetting COLORIZE_COMMENT_INDENT_LINES = new BooleanSetting("morphe_colorize_comment_indent_lines", FALSE);
    public static final EnumSetting<CommentLinePalette> COLORIZE_COMMENT_INDENT_LINES_PALETTE = new EnumSetting<>("morphe_colorize_comment_indent_lines_palette", CommentLinePalette.RAINBOW, parent(COLORIZE_COMMENT_INDENT_LINES));
    public static final BooleanSetting COMMENT_EMOJI_REPLY = new BooleanSetting("morphe_comment_emoji_reply", FALSE, true);
    public static final BooleanSetting COPY_TEXT = new BooleanSetting("morphe_copy_text", FALSE, true);
    public static final BooleanSetting CUSTOM_FONT = new BooleanSetting("morphe_custom_font", FALSE, true);
    public static final StringSetting CUSTOM_FONT_FILE_PATH = new StringSetting("morphe_custom_font_file_path", "", true);
    public static final BooleanSetting DISABLE_HOME_FEED_AUTO_REFRESH = new BooleanSetting("morphe_disable_home_feed_auto_refresh", FALSE);
    public static final BooleanSetting DISABLE_HOME_FEED_SWIPE = new BooleanSetting("morphe_disable_home_feed_swipe", FALSE, true);
    public static final BooleanSetting DISABLE_MODERN_HOME = new BooleanSetting("morphe_disable_modern_home", FALSE, true);
    public static final BooleanSetting DISABLE_POST_DETAIL_SWIPE = new BooleanSetting("morphe_disable_post_detail_swipe", FALSE, true);
    public static final BooleanSetting DISABLE_REFRESH_ON_BACK = new BooleanSetting("morphe_disable_refresh_on_back", FALSE);
    public static final BooleanSetting DISABLE_SCREENSHOT_POPUP = new BooleanSetting("morphe_disable_screenshot_popup", TRUE, true);
    public static final BooleanSetting DOUBLE_TAP_UPVOTE = new BooleanSetting("morphe_double_tap_upvote", FALSE, true);
    public static final BooleanSetting FEED_AUTO_SCROLL = new BooleanSetting("morphe_feed_auto_scroll", FALSE, true);
    public static final EnumSetting<ScrollSpeed> FEED_AUTO_SCROLL_SPEED = new EnumSetting<>("morphe_feed_auto_scroll_speed", ScrollSpeed.MEDIUM, parent(FEED_AUTO_SCROLL));
    public static final BooleanSetting SNAP_FEED_SCROLL = new BooleanSetting("morphe_snap_feed_scroll", FALSE);
    public static final BooleanSetting FEED_CARDS = new BooleanSetting("morphe_feed_cards", FALSE, true);
    public static final EnumSetting<FeedCardColor> FEED_CARDS_COLOR = new EnumSetting<>("morphe_feed_cards_color", FeedCardColor.SHADED, true, parent(FEED_CARDS));
    public static final IntegerSetting FEED_CARDS_CORNER = new IntegerSetting("morphe_feed_cards_corner", 16, true, parent(FEED_CARDS));
    public static final IntegerSetting FEED_CARDS_SPACING = new IntegerSetting("morphe_feed_cards_spacing", 8, true, parent(FEED_CARDS));
    public static final BooleanSetting FEED_CARDS_STACKED = new BooleanSetting("morphe_feed_cards_stacked", FALSE, true, parent(FEED_CARDS));
    public static final IntegerSetting FEED_CARDS_STACK_COUNT = new IntegerSetting("morphe_feed_cards_stack_count", 3, true, parentsAll(parent(FEED_CARDS), parent(FEED_CARDS_STACKED)));
    public static final IntegerSetting FEED_CARDS_STACK_DIM_AMOUNT = new IntegerSetting("morphe_feed_cards_stack_dim_amount", 40, true, parentsAll(parent(FEED_CARDS), parent(FEED_CARDS_STACKED)));
    public static final IntegerSetting FEED_CARDS_STACK_BLUR_AMOUNT = new IntegerSetting("morphe_feed_cards_stack_blur_amount", 0, true, parentsAll(parent(FEED_CARDS), parent(FEED_CARDS_STACKED)));
    public static final EnumSetting<PostCardStyle> POST_CARD_STYLE = new EnumSetting<>("morphe_post_card_style", PostCardStyle.REDDIT, true);
    public static final EnumSetting<PostCardButtons> POST_CARD_BUTTONS = new EnumSetting<>("morphe_post_card_buttons", PostCardButtons.FROSTED, true, new ButtonsAvailability());
    public static final EnumSetting<PostButtonStyle> POST_BUTTON_STYLE = new EnumSetting<>("morphe_post_button_style", PostButtonStyle.REDDIT, true);
    public static final EnumSetting<CornerStyle> CORNER_STYLE = new EnumSetting<>("morphe_corner_style", CornerStyle.REDDIT, true);
    public static final EnumSetting<AvatarShape> AVATAR_SHAPE = new EnumSetting<>("morphe_avatar_shape", AvatarShape.REDDIT, true);
    public static final EnumSetting<TitleStyle> TITLE_STYLE = new EnumSetting<>("morphe_title_style", TitleStyle.REDDIT, true);
    public static final EnumSetting<LoadingStyle> LOADING_STYLE = new EnumSetting<>("morphe_loading_style", LoadingStyle.REDDIT, true);
    public static final EnumSetting<TabStyle> TAB_STYLE = new EnumSetting<>("morphe_tab_style", TabStyle.REDDIT, true);
    public static final EnumSetting<AppLook.Id> APP_LOOK_SELECTED = new EnumSetting<>("morphe_app_look_selected", AppLook.Id.REDDIT);
    public static final StringSetting APP_LOOK_MINE = new StringSetting("morphe_app_look_mine", "");
    public static final BooleanSetting FEED_FOLLOWS_SWIPE = new BooleanSetting("morphe_feed_follows_swipe", TRUE);
    public static final FloatSetting FEED_MEDIA_MAX_HEIGHT = new FloatSetting("morphe_feed_media_max_height", 1.33f);
    public static final BooleanSetting FINER_TEXT_SIZE = new BooleanSetting("morphe_finer_text_size", FALSE, true);
    public static final BooleanSetting FLIP_POST_ACTION_BAR = new BooleanSetting("morphe_flip_post_action_bar", FALSE, true);
    public static final BooleanSetting FORCE_SYSTEM_FONT = new BooleanSetting("morphe_force_system_font", FALSE, true);
    public static final BooleanSetting FULL_SCREEN_REPLY = new BooleanSetting("morphe_full_screen_reply", FALSE, true);
    public static final BooleanSetting FULL_WIDTH_FEED_MEDIA = new BooleanSetting("morphe_full_width_feed_media", FALSE, true);
    public static final BooleanSetting HIDE_ANSWERS_PREVIEW = new BooleanSetting("morphe_hide_answers_preview", FALSE, true);
    public static final BooleanSetting HIDE_ASK_BUTTON = new BooleanSetting("morphe_hide_ask_button", FALSE, true);
    public static final BooleanSetting HIDE_COMMENT_AVATARS = new BooleanSetting("morphe_hide_comment_avatars", FALSE, true);
    public static final BooleanSetting HIDE_COMMENT_COMMUNITY_BADGES = new BooleanSetting("morphe_hide_comment_community_badges", FALSE, true);
    public static final BooleanSetting HIDE_COMMENT_USER_FLAIRS = new BooleanSetting("morphe_hide_comment_user_flairs", FALSE, true);
    public static final BooleanSetting HIDE_COMMUNITIES_SHELF = new BooleanSetting("morphe_hide_communities_shelf", FALSE, true);
    public static final BooleanSetting HIDE_COMMUNITY_HIGHLIGHTS = new BooleanSetting("morphe_hide_community_highlights", FALSE, true);
    public static final BooleanSetting HIDE_COMMUNITY_MENU_BADGE = new BooleanSetting("morphe_hide_community_menu_badge", FALSE, true);
    public static final BooleanSetting HIDE_END_OF_FEED_PROMPT = new BooleanSetting("morphe_hide_end_of_feed_prompt", FALSE, true);
    public static final BooleanSetting HIDE_EXIT_HINT = new BooleanSetting("morphe_hide_exit_hint", FALSE);
    public static final BooleanSetting HIDE_FEED_POST_HEADER = new BooleanSetting("morphe_hide_feed_post_header", FALSE, true);
    public static final BooleanSetting HIDE_FEED_POST_MENU_BUTTON = new BooleanSetting("morphe_hide_feed_post_menu_button", FALSE, true);
    public static final BooleanSetting HIDE_FEED_POST_MOD_BADGE = new BooleanSetting("morphe_hide_feed_post_mod_badge", FALSE, true);
    public static final BooleanSetting HIDE_FEED_POST_SUBREDDIT_ICON = new BooleanSetting("morphe_hide_feed_post_subreddit_icon", FALSE, true);
    public static final BooleanSetting HIDE_FEED_POST_USER_AVATAR = new BooleanSetting("morphe_hide_feed_post_user_avatar", FALSE, true);
    public static final BooleanSetting HIDE_FEED_POST_USERNAME = new BooleanSetting("morphe_hide_feed_post_username", FALSE, true);
    public static final BooleanSetting HIDE_FOLLOWING_TAB = new BooleanSetting("morphe_hide_following_tab", FALSE, true, parentNot(DISABLE_MODERN_HOME));
    public static final BooleanSetting HIDE_FOR_YOU_SEARCH_SUGGESTIONS = new BooleanSetting("morphe_hide_for_you_search_suggestions", FALSE, true);
    public static final BooleanSetting HIDE_FOR_YOU_TAB = new BooleanSetting("morphe_hide_for_you_tab", FALSE, true, parentNot(DISABLE_MODERN_HOME));
    public static final BooleanSetting HIDE_IN_APP_TOASTS = new BooleanSetting("morphe_hide_in_app_toasts", FALSE);
    public static final BooleanSetting HIDE_INTERACTIVE_POSTS = new BooleanSetting("morphe_hide_interactive_posts", FALSE, true);
    public static final BooleanSetting HIDE_JOIN_CONVERSATION_BUTTON = new BooleanSetting("morphe_hide_join_conversation_button", FALSE);
    public static final BooleanSetting HIDE_MEDIA_VIEWER_OVERLAY = new BooleanSetting("morphe_hide_media_viewer_overlay", FALSE);
    public static final BooleanSetting HIDE_PEOPLE_ALSO_SEARCH_FOR_SECTION = new BooleanSetting("morphe_hide_people_also_search_for_section", FALSE, true);
    public static final BooleanSetting HIDE_PINNED_POSTS = new BooleanSetting("morphe_hide_pinned_posts", FALSE, true);
    public static final BooleanSetting HIDE_POPULAR_TAB = new BooleanSetting("morphe_hide_popular_tab", FALSE, true, parentNot(DISABLE_MODERN_HOME));
    public static final BooleanSetting HIDE_RELATED_POSTS_SECTION = new BooleanSetting("morphe_hide_related_posts_section", FALSE, true);
    public static final BooleanSetting HIDE_SEARCH_BAR_LOGO = new BooleanSetting("morphe_hide_search_bar_logo", FALSE, true);
    public static final BooleanSetting HIDE_SUSPENSION_BANNER = new BooleanSetting("morphe_hide_suspension_banner", FALSE, true);
    public static final BooleanSetting HIDE_TRENDING_SHELVES = new BooleanSetting("morphe_hide_trending_shelves", FALSE, true);
    public static final BooleanSetting HIDE_VIDEOS_FOR_YOU_SHELF = new BooleanSetting("morphe_hide_videos_for_you_shelf", FALSE, true);
    public static final BooleanSetting HIGH_QUALITY_AVATARS = new BooleanSetting("morphe_high_quality_avatars", TRUE);
    public static final BooleanSetting HOME_FEED_TABS = new BooleanSetting("morphe_home_feed_tabs", FALSE, true, parentNot(DISABLE_MODERN_HOME));
    public static final BooleanSetting HOME_SAVED_TAB = new BooleanSetting("morphe_home_saved_tab", FALSE, true, parentNot(DISABLE_MODERN_HOME));
    public static final BooleanSetting IMMERSIVE_MODE = new BooleanSetting("morphe_immersive_mode", FALSE, true);
    public static final BooleanSetting HIDE_MEDIA_VIEWER_STATUS_BAR = new BooleanSetting("morphe_hide_media_viewer_status_bar", FALSE, parentNot(IMMERSIVE_MODE));
    public static final BooleanSetting KEEP_FEED_POSITION = new BooleanSetting("morphe_keep_feed_position", TRUE);
    public static final BooleanSetting KEEP_MEDIA_VIEWER_IN_SUBREDDIT = new BooleanSetting("morphe_keep_media_viewer_in_subreddit", FALSE);
    public static final BooleanSetting MEDIA_VIEWER_BLACK_BACKGROUND = new BooleanSetting("morphe_media_viewer_black_background", FALSE);
    public static final FloatSetting MEDIA_VIEWER_FADE = new FloatSetting("morphe_media_viewer_fade", 1f);
    /**
     * Cannot be turned off again, so it is not included with import/export.
     */
    public static final BooleanSetting PERMANENTLY_DISABLE_NSFW = new BooleanSetting("morphe_permanently_disable_nsfw", FALSE, true, ImportExport.EXCLUDE,
            "morphe_permanently_disable_nsfw_user_dialog_message", NSFW_NOT_PERMANENTLY_DISABLED) {
        @Override
        protected Boolean readFromJSON(JSONObject json, String importExportKey) {
            // Import reads any key that is present, including settings excluded from import/export.
            return get();
        }
    };
    public static final BooleanSetting POST_BOTTOM_SHEET = new BooleanSetting("morphe_post_bottom_sheet", FALSE);
    public static final BooleanSetting POST_SIDE_PANEL = new BooleanSetting("morphe_post_side_panel", TRUE);
    public static final EnumSetting<FeedDim> POST_SIDE_PANEL_DIM =
            new EnumSetting<>("morphe_post_side_panel_dim", FeedDim.MEDIUM, parent(POST_SIDE_PANEL));
    public static final BooleanSetting POST_SIDE_PANEL_REMEMBER_WIDTH =
            new BooleanSetting("morphe_post_side_panel_remember_width", TRUE, parent(POST_SIDE_PANEL));
    public static final EnumSetting<PanelWidth> POST_SIDE_PANEL_WIDTH =
            new EnumSetting<>("morphe_post_side_panel_width", PanelWidth.ONE_THIRD, parent(POST_SIDE_PANEL));
    public static final BooleanSetting REMEMBER_COLLAPSED_COMMENTS = new BooleanSetting("morphe_remember_collapsed_comments", TRUE);
    public static final BooleanSetting REMOVE_MATURE_POST_DIALOG = new BooleanSetting("morphe_remove_mature_post_dialog", FALSE, true);
    public static final BooleanSetting REMOVE_NOTIFICATION_DIALOG = new BooleanSetting("morphe_remove_notification_dialog", FALSE, true);
    public static final BooleanSetting REMOVE_NSFW_DIALOG = new BooleanSetting("morphe_remove_nsfw_dialog", FALSE, true, NSFW_NOT_PERMANENTLY_DISABLED);
    public static final EnumSetting<SearchBarHeight> SEARCH_BAR_HEIGHT = new EnumSetting<>("morphe_search_bar_height", SearchBarHeight.DEFAULT, true);
    public static final EnumSetting<SearchBarOutline> SEARCH_BAR_OUTLINE = new EnumSetting<>("morphe_search_bar_outline", SearchBarOutline.ORIGINAL, true);
    public static final StringSetting SEARCH_BAR_TEXT = new StringSetting("morphe_search_bar_text", "", true);
    public static final BooleanSetting SEARCH_HIDDEN_PROFILES = new BooleanSetting("morphe_search_hidden_profiles", FALSE);
    public static final BooleanSetting SHOW_HIDDEN_PROFILE_ACTIVITY = new BooleanSetting("morphe_show_hidden_profile_activity", FALSE);
    public static final BooleanSetting SHOW_HIDDEN_PROFILE_NOTICE = new BooleanSetting("morphe_show_hidden_profile_notice", TRUE, parent(SHOW_HIDDEN_PROFILE_ACTIVITY));
    public static final BooleanSetting SEE_THROUGH_STATUS_BAR = new BooleanSetting("morphe_see_through_status_bar", FALSE, true, parentNot(IMMERSIVE_MODE));
    public static final BooleanSetting SEE_THROUGH_STATUS_BAR_FADE = new BooleanSetting("morphe_see_through_status_bar_fade", TRUE, parent(SEE_THROUGH_STATUS_BAR));
    public static final BooleanSetting SHOW_BLOCKED_COMMENTS = new BooleanSetting("morphe_show_blocked_comments", FALSE);
    public static final BooleanSetting SHOW_BLOCKED_COMMENTS_ON_TAP = new BooleanSetting("morphe_show_blocked_comments_on_tap", TRUE, parent(SHOW_BLOCKED_COMMENTS));
    public static final BooleanSetting SHOW_FLAIRS_IN_HOME_FEED = new BooleanSetting("morphe_show_flairs_in_home_feed", FALSE, true, "morphe_show_flairs_in_home_feed_user_dialog_message");
    public static final BooleanSetting SHOW_POST_TEXT_IN_FEED = new BooleanSetting("morphe_show_post_text_in_feed", FALSE, true);
    public static final IntegerSetting POST_TEXT_IN_FEED_MAX_LINES = new IntegerSetting("morphe_post_text_in_feed_max_lines", 3, true, parent(SHOW_POST_TEXT_IN_FEED));
    public static final BooleanSetting SWAP_POST_VOTE_COMMENT_BUTTONS = new BooleanSetting("morphe_swap_post_vote_comment_buttons", FALSE, true);
    public static final BooleanSetting SWIPE_UP_FOR_COMMENTS = new BooleanSetting("morphe_swipe_up_for_comments", FALSE, true);
    public static final BooleanSetting TABLET_GRID_FEED = new BooleanSetting("morphe_tablet_grid_feed", TRUE);
    public static final EnumSetting<GridColumns> TABLET_GRID_COLUMNS = new EnumSetting<>("morphe_tablet_grid_columns", GridColumns.AUTO, parent(TABLET_GRID_FEED));
    public static final EnumSetting<ThemeAccent> THEME_ACCENT = new EnumSetting<>("morphe_theme_accent", ThemeAccent.APP_DEFAULT, true);
    public static final StringSetting THEME_ACCENT_COLOR = new StringSetting("morphe_theme_accent_color", "#6750A4", true, new CustomColorAvailability(THEME_ACCENT, ThemeAccent.CUSTOM));
    public static final EnumSetting<ThemeBackground> THEME_DARK = new EnumSetting<>("morphe_theme_dark", ThemeBackground.APP_DEFAULT, true);
    public static final StringSetting THEME_DARK_COLOR = new StringSetting("morphe_theme_dark_color", "#263756", true, new CustomColorAvailability(THEME_DARK));
    public static final EnumSetting<ThemeBackground> THEME_DARK_CANVAS = new EnumSetting<>("morphe_theme_dark_canvas", ThemeBackground.APP_DEFAULT, true);
    public static final StringSetting THEME_DARK_CANVAS_COLOR = new StringSetting("morphe_theme_dark_canvas_color", "#1E2C45", true, new CustomColorAvailability(THEME_DARK_CANVAS));
    public static final EnumSetting<ThemeBackground> THEME_DARK_SECONDARY = new EnumSetting<>("morphe_theme_dark_secondary", ThemeBackground.APP_DEFAULT, true);
    public static final StringSetting THEME_DARK_SECONDARY_COLOR = new StringSetting("morphe_theme_dark_secondary_color", "#2F3A4F", true, new CustomColorAvailability(THEME_DARK_SECONDARY));
    public static final EnumSetting<ThemeBackground> THEME_LIGHT = new EnumSetting<>("morphe_theme_light", ThemeBackground.APP_DEFAULT, true);
    public static final StringSetting THEME_LIGHT_COLOR = new StringSetting("morphe_theme_light_color", "#F3EBDD", true, new CustomColorAvailability(THEME_LIGHT));
    public static final EnumSetting<ThemeBackground> THEME_LIGHT_CANVAS = new EnumSetting<>("morphe_theme_light_canvas", ThemeBackground.APP_DEFAULT, true);
    public static final StringSetting THEME_LIGHT_CANVAS_COLOR = new StringSetting("morphe_theme_light_canvas_color", "#E8DFCF", true, new CustomColorAvailability(THEME_LIGHT_CANVAS));
    public static final EnumSetting<ThemeBackground> THEME_LIGHT_SECONDARY = new EnumSetting<>("morphe_theme_light_secondary", ThemeBackground.APP_DEFAULT, true);
    public static final StringSetting THEME_LIGHT_SECONDARY_COLOR = new StringSetting("morphe_theme_light_secondary_color", "#E4DCCB", true, new CustomColorAvailability(THEME_LIGHT_SECONDARY));
    public static final EnumSetting<ThemeStrength> THEME_MATERIAL_YOU_STRENGTH = new EnumSetting<>("morphe_theme_material_you_strength", ThemeStrength.MEDIUM, true, new MaterialYouStrengthAvailability(THEME_DARK, THEME_DARK_CANVAS, THEME_DARK_SECONDARY, THEME_LIGHT, THEME_LIGHT_CANVAS, THEME_LIGHT_SECONDARY));
    public static final BooleanSetting THEME_LOGO = new BooleanSetting("morphe_theme_logo", FALSE, true);
    public static final BooleanSetting THEME_UPVOTE = new BooleanSetting("morphe_theme_upvote", FALSE, true, new UpvoteAvailability(THEME_ACCENT));
    public static final BooleanSetting VIDEO_BACKGROUND_PLAYBACK = new BooleanSetting("morphe_video_background_playback", FALSE);
    public static final BooleanSetting VIDEO_PIP = new BooleanSetting("morphe_video_pip", FALSE);
    public static final BooleanSetting VIDEO_PIP_SKIP_NSFW = new BooleanSetting("morphe_video_pip_skip_nsfw", FALSE, parentsAny(VIDEO_PIP, VIDEO_BACKGROUND_PLAYBACK));
    public static final EnumSetting<PlaybackSpeedControls> VIDEO_PLAYBACK_SPEED_CONTROLS = new EnumSetting<>("morphe_video_playback_speed_controls", PlaybackSpeedControls.DEFAULT, true);
    public static final IntegerSetting VIDEO_QUALITY_DEFAULT_MOBILE = new IntegerSetting("morphe_video_quality_default_mobile", -2, true);
    public static final IntegerSetting VIDEO_QUALITY_DEFAULT_WIFI = new IntegerSetting("morphe_video_quality_default_wifi", -2, true);
    public static final EnumSetting<ViewCount> VIEW_COUNT = new EnumSetting<>("morphe_view_count", ViewCount.DEFAULT, true);
    public static final BooleanSetting VOLUME_KEY_NAVIGATION = new BooleanSetting("morphe_volume_key_navigation", FALSE);

    // Miscellaneous
    public static final BooleanSetting ALLOW_VIDEO_DOWNLOADS = new BooleanSetting("morphe_allow_video_downloads", TRUE);
    public static final BooleanSetting AUTO_CAPTIONS = new BooleanSetting("morphe_auto_captions", FALSE, AutoCaptionsPatch::isSupported);
    public static final BooleanSetting AUTO_CAPTIONS_BUTTON = new BooleanSetting("morphe_auto_captions_button", TRUE, parent(AUTO_CAPTIONS));
    public static final EnumSetting<CaptionEngineType> AUTO_CAPTIONS_ENGINE = new EnumSetting<>("morphe_auto_captions_engine", CaptionEngineType.ANDROID, parent(AUTO_CAPTIONS));
    /**
     * If captions are shown. Changed with the CC button on videos.
     */
    public static final BooleanSetting AUTO_CAPTIONS_SHOWN = new BooleanSetting("morphe_auto_captions_shown", TRUE, false, ImportExport.EXCLUDE);
    public static final BooleanSetting CHAT_BUBBLES = new BooleanSetting("morphe_chat_bubbles", TRUE);
    public static final BooleanSetting DISABLE_NOTIFICATION_SWIPE_DELETE = new BooleanSetting("morphe_disable_notification_swipe_delete", FALSE, true);
    /**
     * JSON object of account names to their download options, which override the options below.
     */
    public static final StringSetting DOWNLOAD_ACCOUNTS = new StringSetting("morphe_download_accounts", "");
    public static final BooleanSetting DOWNLOAD_ALL_FROM_GALLERY = new BooleanSetting("morphe_download_all_from_gallery", TRUE);
    public static final StringSetting DOWNLOAD_FOLDER = new StringSetting("morphe_download_folder", "");
    public static final StringSetting DOWNLOAD_PATH_PATTERN = new StringSetting("morphe_download_path_pattern", "");
    /**
     * Highest app version that was ever launched. Used to detect an app downgrade.
     */
    public static final StringSetting HIGHEST_APP_VERSION = new StringSetting("morphe_highest_app_version", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting OPEN_LINKS_DIRECTLY = new BooleanSetting("morphe_open_links_directly", TRUE);
    public static final BooleanSetting OPEN_LINKS_EXTERNALLY = new BooleanSetting("morphe_open_links_externally", TRUE);
    /**
     * Post side panel width dragged to, as a fraction of the feed width. 0 if not dragged
     * since the panel width was last chosen.
     */
    public static final FloatSetting POST_SIDE_PANEL_DRAGGED_WIDTH = new FloatSetting("morphe_post_side_panel_dragged_width", 0f, false, ImportExport.EXCLUDE);
    public static final EnumSetting<PrivateBrowsingMode> PRIVATE_BROWSING_MODE = new EnumSetting<>("morphe_private_browsing_mode", PrivateBrowsingMode.DEFAULT, true);
    public static final BooleanSetting REDGIFS_AUDIO = new BooleanSetting("morphe_redgifs_audio", TRUE, true, NSFW_NOT_PERMANENTLY_DISABLED);
    public static final BooleanSetting REDGIFS_HD = new BooleanSetting("morphe_redgifs_hd", FALSE, NSFW_NOT_PERMANENTLY_DISABLED);
    public static final BooleanSetting SANITIZE_SHARING_LINKS = new BooleanSetting("morphe_sanitize_sharing_links", TRUE);
    public static final StringSetting SHARE_LINK_CUSTOM_DOMAIN = new StringSetting("morphe_share_link_custom_domain", "", new CustomShareLinkDomainAvailability());
    public static final EnumSetting<ShareLinkDomain> SHARE_LINK_DOMAIN = new EnumSetting<>("morphe_share_link_domain", ShareLinkDomain.REDDIT);
    public static final BooleanSetting SHARE_POST_CONTENT = new BooleanSetting("morphe_share_post_content", FALSE);

    // Navigation bar
    public static final StringSetting CHANGE_START_PAGE = new StringSetting("morphe_change_start_page", "Home");
    public static final StringSetting CHANGE_START_PAGE_LISTED_FEED = new StringSetting("morphe_change_start_page_listed_feed", "", false, ImportExport.EXCLUDE);
    public static final StringSetting CHANGE_START_PAGE_UNAVAILABLE_FEED = new StringSetting("morphe_change_start_page_unavailable_feed", "", false, ImportExport.EXCLUDE);
    public static final BooleanSetting DISABLE_BOTTOM_BAR_AUTO_HIDE = new BooleanSetting("morphe_disable_bottom_bar_auto_hide", FALSE);
    public static final BooleanSetting SWIPE_BOTTOM_BAR = new BooleanSetting("morphe_swipe_bottom_bar", TRUE, true);
    public static final BooleanSetting GLASS_NAVIGATION_BAR = new BooleanSetting("morphe_glass_navigation_bar", FALSE, true);
    public static final EnumSetting<GlassColor> GLASS_NAVIGATION_BAR_COLOR = new EnumSetting<>("morphe_glass_navigation_bar_color", GlassColor.AUTO, true, parent(GLASS_NAVIGATION_BAR));
    public static final EnumSetting<GlassStyle> GLASS_NAVIGATION_BAR_STYLE = new EnumSetting<>("morphe_glass_navigation_bar_style", GlassStyle.TINTED, true, parent(GLASS_NAVIGATION_BAR));
    public static final EnumSetting<GlassStrength> GLASS_NAVIGATION_BAR_STRENGTH = new EnumSetting<>("morphe_glass_navigation_bar_strength", GlassStrength.CLEAR, true, parent(GLASS_NAVIGATION_BAR));
    public static final IntegerSetting GLASS_NAVIGATION_BAR_BLUR = new IntegerSetting("morphe_glass_navigation_bar_blur", 60, true, new FrostedGlassAvailability());
    public static final IntegerSetting GLASS_NAVIGATION_BAR_READABILITY = new IntegerSetting("morphe_glass_navigation_bar_readability", 0, true, new FrostedGlassAvailability());
    public static final IntegerSetting GLASS_NAVIGATION_BAR_REFRACTION = new IntegerSetting("morphe_glass_navigation_bar_refraction", 0, true, new FrostedGlassAvailability());
    public static final IntegerSetting GLASS_NAVIGATION_BAR_SHINE = new IntegerSetting("morphe_glass_navigation_bar_shine", 0, true, parent(GLASS_NAVIGATION_BAR));
    public static final IntegerSetting GLASS_NAVIGATION_BAR_GRAIN = new IntegerSetting("morphe_glass_navigation_bar_grain", 0, true, parent(GLASS_NAVIGATION_BAR));
    public static final IntegerSetting GLASS_NAVIGATION_BAR_OPACITY = new IntegerSetting("morphe_glass_navigation_bar_opacity", 70, true, parent(GLASS_NAVIGATION_BAR));
    public static final BooleanSetting GLASS_NAVIGATION_BAR_ROUND_ENDS = new BooleanSetting("morphe_glass_navigation_bar_round_ends", TRUE, true, parent(GLASS_NAVIGATION_BAR));
    public static final IntegerSetting GLASS_NAVIGATION_BAR_HEIGHT = new IntegerSetting("morphe_glass_navigation_bar_height", 100, true, parent(GLASS_NAVIGATION_BAR));
    public static final IntegerSetting GLASS_NAVIGATION_BAR_WIDTH = new IntegerSetting("morphe_glass_navigation_bar_width", 100, true, parent(GLASS_NAVIGATION_BAR));
    public static final IntegerSetting GLASS_NAVIGATION_BAR_POSITION = new IntegerSetting("morphe_glass_navigation_bar_position", 0, true, parent(GLASS_NAVIGATION_BAR));
    public static final BooleanSetting GLASS_NAVIGATION_BAR_SHOW_LABELS = new BooleanSetting("morphe_glass_navigation_bar_show_labels", TRUE, true, parent(GLASS_NAVIGATION_BAR));
    public static final BooleanSetting GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY = new BooleanSetting("morphe_glass_navigation_bar_labels_selected_only", FALSE, true, parentsAll(parent(GLASS_NAVIGATION_BAR), parent(GLASS_NAVIGATION_BAR_SHOW_LABELS)));
    public static final BooleanSetting GLASS_NAVIGATION_BAR_LABEL_BESIDE_ICON = new BooleanSetting("morphe_glass_navigation_bar_label_beside_icon", FALSE, true, parentsAll(parent(GLASS_NAVIGATION_BAR), parent(GLASS_NAVIGATION_BAR_SHOW_LABELS), parent(GLASS_NAVIGATION_BAR_LABELS_SELECTED_ONLY)));
    public static final BooleanSetting GLASS_NAVIGATION_BAR_SLIDING_SELECTION = new BooleanSetting("morphe_glass_navigation_bar_sliding_selection", FALSE, true, parent(GLASS_NAVIGATION_BAR));
    public static final BooleanSetting GLASS_NAVIGATION_BAR_SEARCH_BUTTON = new BooleanSetting("morphe_glass_navigation_bar_search_button", FALSE, true, parent(GLASS_NAVIGATION_BAR));
    public static final EnumSetting<GlassSearchButtonSide> GLASS_NAVIGATION_BAR_SEARCH_SIDE = new EnumSetting<>("morphe_glass_navigation_bar_search_side", GlassSearchButtonSide.END, true,
            parentsAll(parent(GLASS_NAVIGATION_BAR), parent(GLASS_NAVIGATION_BAR_SEARCH_BUTTON)));
    public static final BooleanSetting GLASS_NAVIGATION_BAR_TOP_TABS = new BooleanSetting("morphe_glass_navigation_bar_top_tabs", TRUE, true, parentsAll(parent(GLASS_NAVIGATION_BAR), parent(GLASS_NAVIGATION_BAR_SEARCH_BUTTON)));
    public static final IntegerSetting GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT = new IntegerSetting("morphe_glass_navigation_bar_top_tabs_height", 100, true);
    public static final IntegerSetting GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH = new IntegerSetting("morphe_glass_navigation_bar_top_tabs_width", 100, true,
            parentsAll(parent(GLASS_NAVIGATION_BAR), parent(GLASS_NAVIGATION_BAR_SEARCH_BUTTON), parent(GLASS_NAVIGATION_BAR_TOP_TABS)));
    public static final StringSetting GLASS_NAVIGATION_BAR_MY_PRESET = new StringSetting("morphe_glass_navigation_bar_my_preset", "");
    public static final BooleanSetting HIGH_CONTRAST_NAVIGATION_BUTTONS = new BooleanSetting("morphe_high_contrast_navigation_buttons", FALSE, true);
    public static final IntegerSetting NAVIGATION_ICON_SIZE = new IntegerSetting("morphe_navigation_icon_size", 100, true);
    public static final IntegerSetting NAVIGATION_LABEL_SIZE = new IntegerSetting("morphe_navigation_label_size", 100, true);
    public static final StringSetting NAVIGATION_BAR_CUSTOM_FEED = new StringSetting("morphe_navigation_bar_custom_feed", "", true);
    public static final StringSetting NAVIGATION_BAR_CUSTOM_FEED_NAME = new StringSetting("morphe_navigation_bar_custom_feed_name", "", true);
    public static final StringSetting NAVIGATION_BAR_CUSTOM_FEEDS_KNOWN = new StringSetting("morphe_navigation_bar_custom_feeds_known", "");
    public static final StringSetting NAVIGATION_BAR_FAVORITE_SUBREDDIT = new StringSetting("morphe_navigation_bar_favorite_subreddit", "", true);
    public static final StringSetting NAVIGATION_BAR_TABS = new StringSetting("morphe_navigation_bar_tabs", "", true);
    public static final BooleanSetting SUBREDDIT_CREATE_BUTTON = new BooleanSetting("morphe_subreddit_create_button", FALSE, true,
            new Setting.Availability() {
                @Override
                public boolean isAvailable() {
                    return HideNavigationButtonsPatch.isTabRemoved(HideNavigationButtonsPatch.TAB_POST);
                }

                @Override
                public List<Setting<?>> getParentSettings() {
                    return List.of(NAVIGATION_BAR_TABS);
                }
            });

    // Post buttons
    public static final BooleanSetting HIDE_POST_AWARD_BUTTON = new BooleanSetting("morphe_hide_post_award_button", FALSE, true);
    public static final BooleanSetting HIDE_POST_COMMENT_BUTTON = new BooleanSetting("morphe_hide_post_comment_button", FALSE, true);
    public static final BooleanSetting HIDE_POST_JOIN_BUTTON = new BooleanSetting("morphe_hide_post_join_button", FALSE, true);
    public static final BooleanSetting HIDE_POST_MOD_BUTTON = new BooleanSetting("morphe_hide_post_mod_button", FALSE, true);
    public static final BooleanSetting HIDE_POST_REPOST_BUTTON = new BooleanSetting("morphe_hide_post_repost_button", FALSE, true);
    public static final BooleanSetting HIDE_POST_SHARE_BUTTON = new BooleanSetting("morphe_hide_post_share_button", FALSE, true);
    public static final BooleanSetting HIDE_POST_SHARE_COUNT = new BooleanSetting("morphe_hide_post_share_count", FALSE, true);
    public static final BooleanSetting HIDE_POST_VOTE_BUTTONS = new BooleanSetting("morphe_hide_post_vote_buttons", FALSE, true);
    public static final BooleanSetting HIDE_POST_VOTE_COUNT = new BooleanSetting("morphe_hide_post_vote_count", FALSE, true);
    public static final EnumSetting<QuickButton> QUICK_BUTTON_1 = new EnumSetting<>("morphe_quick_button_1", QuickButton.REPOST, true);
    public static final EnumSetting<QuickButton> QUICK_BUTTON_2 = new EnumSetting<>("morphe_quick_button_2", QuickButton.SHARE, true);

    // Sidebar
    public static final BooleanSetting CUSTOM_FEEDS_SIDEBAR_COLLAPSED = new BooleanSetting("morphe_custom_feeds_sidebar_collapsed", FALSE);
    public static final StringSetting CUSTOM_FEEDS_SIDEBAR_FEEDS = new StringSetting("morphe_custom_feeds_sidebar_feeds", "");
    public static final BooleanSetting CUSTOM_FEEDS_SIDEBAR_ROW = new BooleanSetting("morphe_custom_feeds_sidebar_row", FALSE, true);
    public static final BooleanSetting HIDE_ABOUT_SHELF = new BooleanSetting("morphe_hide_about_shelf", FALSE, true);
    public static final BooleanSetting HIDE_DISCOVER_COMMUNITIES_SHELF = new BooleanSetting("morphe_hide_discover_communities_shelf", FALSE, true);
    public static final BooleanSetting HIDE_GAMES_ON_REDDIT_SHELF = new BooleanSetting("morphe_hide_games_on_reddit_shelf", FALSE, true);
    public static final BooleanSetting HIDE_LATEST_SHELF = new BooleanSetting("morphe_hide_latest_shelf", FALSE, true);
    public static final BooleanSetting HIDE_POPULAR_SHELF = new BooleanSetting("morphe_hide_popular_shelf", FALSE, true);
    public static final BooleanSetting HIDE_RECENTLY_VISITED_SHELF = new BooleanSetting("morphe_hide_recently_visited_shelf", FALSE, true);
    public static final BooleanSetting HIDE_REDDIT_PRO_SHELF = new BooleanSetting("morphe_hide_reddit_pro_shelf", FALSE, true);
    public static final BooleanSetting HIDE_RESOURCES_SHELF = new BooleanSetting("morphe_hide_resources_shelf", FALSE, true);
    public static final BooleanSetting HIDE_START_A_COMMUNITY_SHELF = new BooleanSetting("morphe_hide_start_a_community_shelf", FALSE, true);
    public static final IntegerSetting RECENTLY_VISITED_LIMIT = new IntegerSetting("morphe_recently_visited_limit", RecentlyVisitedLimitPatch.DEFAULT_LIMIT, true);
    public static final BooleanSetting SETTINGS_IN_SIDEBAR = new BooleanSetting("morphe_settings_in_sidebar", TRUE, true);

    private static final BooleanSetting DEPRECATED_GLASS_NAVIGATION_BAR_TOP_TABS_GLASS = new BooleanSetting("morphe_glass_navigation_bar_top_tabs_glass", TRUE, true);
    private static final BooleanSetting DEPRECATED_HIDE_ANSWERS_BUTTON = new BooleanSetting("morphe_hide_answers_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_CHAT_BUTTON = new BooleanSetting("morphe_hide_chat_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_CREATE_BUTTON = new BooleanSetting("morphe_hide_create_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_DISCOVER_BUTTON = new BooleanSetting("morphe_hide_discover_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_GAMES_BUTTON = new BooleanSetting("morphe_hide_games_button", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_RECOMMENDED_COMMUNITIES_SHELF = new BooleanSetting("morphe_hide_recommended_communities_shelf", FALSE, true);
    private static final BooleanSetting DEPRECATED_HIDE_TRENDING_TODAY_SHELF = new BooleanSetting("morphe_hide_trending_today_shelf", FALSE, true);
    private static final BooleanSetting DEPRECATED_REPOST_BUTTON_DOWNLOAD = new BooleanSetting("morphe_repost_button_download", FALSE, true);
    private static final BooleanSetting DEPRECATED_SHOW_VIEW_COUNT = new BooleanSetting("morphe_show_view_count", FALSE, true);

    static {
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_BLUR,
                0, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_READABILITY,
                0, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_REFRACTION,
                0, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_SHINE,
                0, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_GRAIN,
                0, 100, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_OPACITY,
                0, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_HEIGHT,
                70, 150, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_WIDTH,
                50, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_POSITION,
                0, 32, 4, "dp"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_TOP_TABS_HEIGHT,
                80, 140, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(GLASS_NAVIGATION_BAR_TOP_TABS_WIDTH,
                60, 100, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(POST_TEXT_IN_FEED_MAX_LINES,
                1, 20, 1, ""));
        SeekBarPreference.register(new SeekBarConfig(FEED_CARDS_CORNER,
                0, 28, 2, "dp"));
        SeekBarPreference.register(new SeekBarConfig(FEED_CARDS_SPACING,
                0, 16, 2, "dp"));
        SeekBarPreference.register(new SeekBarConfig(FEED_CARDS_STACK_COUNT,
                1, 5, 1, ""));
        SeekBarPreference.register(new SeekBarConfig(FEED_CARDS_STACK_DIM_AMOUNT,
                0, 80, 5, "%"));
        SeekBarPreference.register(new SeekBarConfig(FEED_CARDS_STACK_BLUR_AMOUNT,
                0, 8, 1, "dp"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_ICON_SIZE,
                70, 130, 10, "%"));
        SeekBarPreference.register(new SeekBarConfig(NAVIGATION_LABEL_SIZE,
                80, 150, 10, "%"));

        // region Migration

        migrateOldSettingToNew(DEPRECATED_HIDE_RECOMMENDED_COMMUNITIES_SHELF, HIDE_COMMUNITIES_SHELF);
        migrateOldSettingToNew(DEPRECATED_HIDE_TRENDING_TODAY_SHELF, HIDE_TRENDING_SHELVES);
        if (DEPRECATED_SHOW_VIEW_COUNT.get()) {
            VIEW_COUNT.save(ViewCount.SHOW);
            DEPRECATED_SHOW_VIEW_COUNT.resetToDefault();
        }
        if (DEPRECATED_REPOST_BUTTON_DOWNLOAD.get()) {
            QUICK_BUTTON_1.save(QuickButton.DOWNLOAD);
            DEPRECATED_REPOST_BUTTON_DOWNLOAD.resetToDefault();
        }

        // Hide button switches were replaced by the navigation bar editor.
        // Removed tabs are prefixed with '-', and tabs the setting doesn't mention keep their app position.
        List<String> removedTabs = new ArrayList<>();
        if (DEPRECATED_HIDE_ANSWERS_BUTTON.get()) removedTabs.add("-Answers");
        if (DEPRECATED_HIDE_CHAT_BUTTON.get()) removedTabs.add("-Chat");
        if (DEPRECATED_HIDE_CREATE_BUTTON.get()) removedTabs.add("-Post");
        if (DEPRECATED_HIDE_DISCOVER_BUTTON.get()) {
            removedTabs.add("-Communities");
            removedTabs.add("-MyCommunities");
        }
        if (DEPRECATED_HIDE_GAMES_BUTTON.get()) removedTabs.add("-Games");
        if (!removedTabs.isEmpty()) {
            if (NAVIGATION_BAR_TABS.isSetToDefault()) {
                NAVIGATION_BAR_TABS.save(String.join(",", removedTabs));
            }
            DEPRECATED_HIDE_ANSWERS_BUTTON.resetToDefault();
            DEPRECATED_HIDE_CHAT_BUTTON.resetToDefault();
            DEPRECATED_HIDE_CREATE_BUTTON.resetToDefault();
            DEPRECATED_HIDE_DISCOVER_BUTTON.resetToDefault();
            DEPRECATED_HIDE_GAMES_BUTTON.resetToDefault();
        }

        // Released with the default on, so only setups that show the glass tabs now keep them.
        if (DEPRECATED_GLASS_NAVIGATION_BAR_TOP_TABS_GLASS.get()) {
            if (GLASS_NAVIGATION_BAR.get() && GLASS_NAVIGATION_BAR_SEARCH_BUTTON.get()
                    && GLASS_NAVIGATION_BAR_TOP_TABS.get() && TAB_STYLE.get() == TabStyle.REDDIT) {
                TAB_STYLE.save(TabStyle.GLASS);
            }
            DEPRECATED_GLASS_NAVIGATION_BAR_TOP_TABS_GLASS.save(FALSE);
        }

        // endregion
    }
}
