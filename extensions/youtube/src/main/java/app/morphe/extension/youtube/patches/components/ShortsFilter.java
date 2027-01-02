/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4
 * https://github.com/MorpheApp/morphe-patches/pull/654
 * https://github.com/MorpheApp/morphe-patches/pull/4696
 * https://github.com/MorpheApp/morphe-patches/pull/4422
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import com.google.android.libraries.youtube.rendering.ui.pivotbar.PivotBar;
import com.google.protobuf.MessageLite;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroupList;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.patches.components.StringFilterGroupList;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.NavigationEndpoint;
import app.morphe.extension.shared.innertube.PushNotification.NotificationThreadPayload;
import app.morphe.extension.shared.innertube.PushNotification.PushNotificationSupportedRenderers;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.youtube.patches.CommandRouterPatch;
import app.morphe.extension.youtube.patches.LayoutReloadObserverPatch;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public final class ShortsFilter extends Filter {
    private static final int CONTENT_TYPE_FIELD = 1;
    /**
     * Content type of a live stream, which the Shorts player shows as a preview page.
     */
    private static final long CONTENT_TYPE_LIVE = 3;
    /**
     * Content type of a post, such as an image post of a channel.
     */
    private static final long CONTENT_TYPE_POST = 5;
    /**
     * Field number of the content in the ReelWatchEndpoint, and of the content type in the content.
     */
    private static final int ENDPOINT_CONTENT_FIELD = 39;
    /**
     * Field number of a ReelWatchEndpoint field that only live streams have.
     * Older app versions such as 20.26 receive no content type, but still receive this field.
     */
    private static final int ENDPOINT_LIVE_STREAM_FIELD = 45;
    /**
     * ReelWatchEndpoint params for loading the other Shorts in a horizontal carousel.
     */
    private static final int ENDPOINT_SEQUENCE_PARAMS_FIELD = 66;
    /**
     * Element of the survey page about the previous page of the Shorts sequence,
     * such as "What did you think of the last post?". The page has no video.
     */
    private static final ByteTrieSearch FOLLOW_UP_SURVEY_ELEMENT = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes("reel_watch_follow_up_survey"));
    /**
     * Vertical padding between the bottom of the screen and the seekbar, when the Shorts navigation bar is hidden.
     */
    public static final int HIDDEN_NAVIGATION_BAR_VERTICAL_HEIGHT = 100;
    private static final boolean HIDE_SHORTS_ACTION_BUTTON_LABELS =
            isPatchIncluded() && Settings.HIDE_SHORTS_ACTION_BUTTON_LABELS.get();
    private static final boolean HIDE_SHORTS_NAVIGATION_BAR = Settings.HIDE_SHORTS_NAVIGATION_BAR.get();
    /**
     * Videos of the modern home feed layout. The Shorts tab of a channel uses the same element.
     */
    private static final String MODERN_FEED_LOCKUP_PATH = "lockup.e";
    /**
     * Shorts of a channel, on its Home and Shorts tabs, whose Shorts lockup is also a match of
     * {@link #MODERN_FEED_LOCKUP_PATH}. The Shorts of the search results and of playlists,
     * such as Saved Shorts, can use it too.
     */
    private static final String CHANNEL_SHORTS_IDENTIFIER = "shorts_pivot_item";
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";
    /**
     * Path from the ReelWatchEndpoint to the command that only promotions of YouTube itself have,
     * such as the 'Get Premium' page of the YouTube channel. The Shorts player runs the command
     * when it shows the page, and the command marks the promotion as seen.
     */
    private static final int[] PROMOTION_COMMAND_PATH = {22, 174116574, 1, 204158123};
    private static final String REEL_CHANNEL_BAR_PATH = "reel_channel_bar.e";
    /**
     * For paid promotion label and subscribe button that appears in the channel bar.
     */
    private static final String REEL_METAPANEL_PATH = "reel_metapanel.e";
    /**
     * For paid promotion label and subscribe button that appears in the channel bar.
     */
    private static final String REEL_PLAYER_OVERLAY_PATH = "reel_player_overlay.e";
    /**
     * The same overlay with another template, which the server sends to some accounts.
     */
    private static final String REEL_PLAYER_OVERLAY_CSS_PATH = "reel_player_overlay_css.e";
    /**
     * Templates of the Shorts player overlay, and of its parts if the server sends them as elements of their own.
     */
    private static final String[] PLAYER_OVERLAY_TEMPLATES = {
            REEL_PLAYER_OVERLAY_PATH, REEL_PLAYER_OVERLAY_CSS_PATH,
            REEL_METAPANEL_PATH, REEL_CHANNEL_BAR_PATH, "reel_action_bar.e"
    };
    /**
     * Path from an element to its view model, which has the model of the Shorts player overlay or of a part of it.
     */
    private static final int[] VIEW_MODEL_PATH = {1, 168777401, 5, 413471385, 1};
    private static final int PLAYER_OVERLAY_MODEL = 2041;
    /**
     * Lists with the channel, title and labels, and with the action buttons, and their fields in the overlay.
     */
    private static final int METAPANEL_MODEL = 1198;
    private static final int ACTION_BAR_MODEL = 1092;
    private static final int OVERLAY_METAPANEL_FIELD = 1;
    private static final int OVERLAY_ACTION_BAR_FIELD = 3;
    private static final int OVERLAY_INFO_PANEL_FIELD = 2;
    private static final int OVERLAY_ITEM_FIELD = 1;
    private static final int INFO_PANEL_MODEL = 457100856;
    // The models of the items of the lists.
    private static final int VIDEO_TITLE_MODEL = 1080;
    private static final int AUTO_DUBBED_LABEL_MODEL = 1147;
    private static final int SUGGESTED_ACTION_MODEL = 1209;
    /**
     * Icon of the prompts to remix the Short, such as "Remix this scene". It can be an icon of the app,
     * or an image such as the icons of the effects.
     */
    private static final Pattern REMIX_ICON = Pattern.compile(
            "(?:yt_[a-z_]*|ic_)remix_|gstatic\\.com/youtube/[\\w./-]*(?:remix|reimagine)");
    private static final int CHANNEL_BAR_MODEL = 1213;
    private static final int CHANNEL_BAR_SUBSCRIBE_FIELD = 3;
    private static final int CHANNEL_BAR_JOIN_FIELD = 4;
    private static final int PRODUCT_STICKER_MODEL = 1478;
    private static final int DISCLOSURES_MODEL = 2225;
    private static final int CAROUSEL_MODEL = 2252;
    private static final int PLAYER_DISCLOSURE_MODEL = 15346;
    private static final int PARTICIPATION_BAR_MODEL = 37040;
    private static final int BUTTON_MODEL = 461054335;
    private static final int BUTTON_LABEL_FIELD = 3;
    private static final int BUTTON_ID_FIELD = 17;
    private static final int SOUND_BUTTON_MODEL = 462463609;
    private static final int SAVE_BUTTON_MODEL = 479644279;
    private static final int LIKE_BUTTON_MODEL = 484585818;
    /**
     * Text of the label of the carousel, which is only known in English.
     */
    private static final String COMMISSION_LABEL = "Earns commission";
    /**
     * Visual element type 340745 in the logging data of the 'New' label of the carousel, as a Protobuf field.
     * The label has no icon and no command, and its text is localized.
     */
    private static final byte[] NEW_LABEL_TYPE = {0x10, (byte) 0x89, (byte) 0xE6, 0x14};
    private static final ByteTrieSearch PAID_PROMOTION_LABEL = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes(AdsFilter.PAID_PROMOTION_HELP_PAGE));
    /**
     * Path from an entry of the Shorts sequence to the ReelWatchEndpoint:
     * entry command, ReelWatchEndpoint extension of the command.
     */
    private static final int[] REEL_WATCH_ENDPOINT_PATH = {1, 139608561};
    /**
     * Tags that appears when opening the Shorts player.
     */
    private static final List<String> REEL_WATCH_FRAGMENT_INIT_PLAYBACK = Arrays.asList("r_fs", "r_ts");
    /**
     * Field numbers of the ReelWatchSequenceResponse with the entries of the Shorts.
     */
    private static final int SEQUENCE_ENTRIES_FIELD = 2;
    private static final int SEQUENCE_PREFETCHED_ENTRIES_FIELD = 4;
    /**
     * Page of the sound of a Short, which the sound label and the sound button open.
     */
    private static final String SOUND_PAGE_BROWSE_ID = "FEsfv_audio_pivot";
    /**
     * Path from an element to the model of the top bar of the Shorts player.
     */
    private static final int[] TOP_BAR_PATH = {1, 168777401, 5, 413471385, 1, 2188};
    /**
     * Repeated field of the top bar with its buttons.
     */
    private static final int TOP_BAR_BUTTON_FIELD = 6;
    /**
     * Page that the Chat button of the top bar opens.
     */
    public static final ByteTrieSearch TOP_BAR_CHAT_BUTTON = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes("FEconnections_inbox"));
    /**
     * Panel that the Gemini button of the top bar opens, to ask about the Short,
     * and the name in the label of the button.
     */
    private static final ByteTrieSearch TOP_BAR_GEMINI_BUTTON = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes("youchat", "Gemini"));
    /**
     * Videos of the feed and the search that can be Shorts.
     */
    private static final String[] SHORTS_COMPACT_FEED_VIDEO_PATHS = {
            // Shorts that appear in the feed/search when the device is using tablet layout.
            "compact_video.e",
            // 'video_lockup_with_attachment.e' is shown instead of 'compact_video.e' for some users
            "video_lockup_with_attachment.e",
            // Search results that appear in a horizontal shelf.
            "video_card.e",
            // Videos of the modern home feed layout.
            MODERN_FEED_LOCKUP_PATH
    };

    /**
     * BottomBarContainer is the parent view of {@link PivotBar},
     * And can be hidden using {@link View#setVisibility} only when it is initialized.
     * <p>
     * If it was not hidden with {@link View#setVisibility} when it was initialized,
     * it should be hidden with {@link FrameLayout.LayoutParams}.
     * <p>
     * When Shorts is opened, {@link FrameLayout.LayoutParams} should be changed to 0dp,
     * When Shorts is closed, {@link FrameLayout.LayoutParams} should be changed to the original.
     */
    private static WeakReference<View> bottomBarContainerRef = new WeakReference<>(null);
    /**
     * Last message of {@link #logDecision(CharSequence, boolean, String)}.
     */
    private static volatile String lastDecisionLog = "";
    /**
     * First and last touch of the last tap on the Shorts player or on a view over it.
     * The last touch is null while the player is touched.
     */
    @Nullable
    private static MotionEvent lastPlayerTapDown;
    @Nullable
    private static MotionEvent lastPlayerTapUp;
    /**
     * Opens the page of the sound that was tapped, while a second tap can still follow.
     */
    @Nullable
    private static Runnable openSoundPage;
    /**
     * If the page of a sound is opened now, after no second tap followed.
     */
    private static boolean runningSoundCommand;
    /**
     * If the touches now are the second tap of a double tap on a sound.
     */
    private static boolean secondTapOfSound;
    private static final Handler soundPageHandler = new Handler(Looper.getMainLooper());
    private static FrameLayout.LayoutParams originalLayoutParams;
    private static WeakReference<PivotBar> pivotBarRef = new WeakReference<>(null);
    /**
     * Setting of the feed where each Shorts shelf was loaded, by the hash of the text of its buffer.
     * <p>
     * The feed behind the player is also reloaded while the player is open, such as when entering or exiting
     * fullscreen. Some app versions also load the shelf header as a separate part of the shelf, and its buffer
     * does not include the search page. The text of the buffer is the same every time the part is loaded,
     * so the feed can still be identified.
     */
    private static final Map<Integer, BooleanSetting> shelfFeedSettings = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(1000));
    /**
     * If the Short whose page is created shows the bar below it, such as the comment bar.
     */
    private static volatile boolean shortShowsBottomActionBar;
    /**
     * If the last browse page shown is a playlist, such as Saved Shorts.
     */
    private static volatile boolean playlistPageShown;
    private static final FrameLayout.LayoutParams zeroLayoutParams = new FrameLayout.LayoutParams(0, 0);

    /**
     * The filter added to the Litho filters, whose groups are also used for the overlay drawn with RenderNext.
     */
    @Nullable
    private static volatile ShortsFilter instance;

    private final StringFilterGroup autoDubbedLabel;
    private final StringFilterGroup channelProfile;
    private final ByteArrayFilterGroup channelProfileShelfHeader;
    private final StringFilterGroup horizontalShelfIdentifier;
    private final ByteArrayFilterGroup regularVideoThumbnailBuffer;
    private final StringFilterGroup joinButton;
    private final StringFilterGroup reelCarousel;
    private final ByteArrayFilterGroupList reelCarouselBuffer = new ByteArrayFilterGroupList();
    private final ByteArrayFilterGroup searchResultsBuffer;
    private final StringFilterGroup shelfHeaderIdentifier;
    private final StringFilterGroup shelfHeaderPath;
    private final StringFilterGroup shortsActionBar;
    private final StringFilterGroup shortsActionButton;
    private final StringFilterGroupList shortsActionButtonGroupList = new StringFilterGroupList();
    private final StringFilterGroup shortsCompactFeedVideo;
    private final ByteTrieSearch shortsCompactFeedVideoBuffer;
    private final StringFilterGroup subscribeButton;
    private final StringFilterGroup suggestedAction;
    private final ByteArrayFilterGroupList suggestedActionsBuffer = new ByteArrayFilterGroupList();
    private final StringFilterGroup useButtons;
    private final ByteArrayFilterGroupList useButtonsBuffer = new ByteArrayFilterGroupList();

    public ShortsFilter() {
        //
        // Identifier components.
        //

        channelProfile = new StringFilterGroup(
                Settings.HIDE_SHORTS_CHANNEL,
                CHANNEL_SHORTS_IDENTIFIER
        );

        channelProfileShelfHeader = new ByteArrayFilterGroup(
                Settings.HIDE_SHORTS_CHANNEL,
                "Shorts"
        );

        // Shelves of the modern home feed layout, such as Breaking news, whose videos can be Shorts.
        horizontalShelfIdentifier = new StringFilterGroup(
                null,
                "horizontal_shelf.e"
        );

        // Thumbnail of the regular videos, which the Shorts do not have.
        regularVideoThumbnailBuffer = new ByteArrayFilterGroup(
                null,
                "/mqdefault.jpg"
        );

        searchResultsBuffer = new ByteArrayFilterGroup(
                null,
                // Search page of the endpoints of the Shorts, as a length-prefixed proto string.
                new byte[]{0x32, 0x06, 's', 'e', 'a', 'r', 'c', 'h'}
        );

        // Feed Shorts shelf header.
        // Use a different filter group for this pattern, as it requires an additional check after matching.
        shelfHeaderIdentifier = new StringFilterGroup(
                null,
                "shelf_header.e"
        );

        var shortsIdentifiers = new StringFilterGroup(
                null, // Setting is based on navigation state.
                "shorts_shelf",
                "inline_shorts",
                "shorts_grid",
                "shorts_video_cell"
        );

        addIdentifierCallbacks(
                channelProfile,
                horizontalShelfIdentifier,
                shelfHeaderIdentifier,
                shortsIdentifiers
        );

        //
        // Path components.
        //

        autoDubbedLabel = new StringFilterGroup(
                Settings.HIDE_SHORTS_AUTO_DUBBED_LABEL,
                "badge.e"
        );

        StringFilterGroup channelBar = new StringFilterGroup(
                Settings.HIDE_SHORTS_CHANNEL_BAR,
                REEL_CHANNEL_BAR_PATH
        );

        StringFilterGroup fullVideoLinkLabel = new StringFilterGroup(
                Settings.HIDE_SHORTS_FULL_VIDEO_LINK_LABEL,
                "reel_multi_format_link"
        );

        StringFilterGroup infoPanel = new StringFilterGroup(
                Settings.HIDE_SHORTS_INFO_PANEL,
                "shorts_info_panel_overview"
        );

        joinButton = new StringFilterGroup(
                Settings.HIDE_SHORTS_JOIN_BUTTON,
                "sponsor_button"
        );

        StringFilterGroup likeButton = new StringFilterGroup(
                Settings.HIDE_SHORTS_LIKE_BUTTON,
                "shorts_like_button.e",
                "reel_like_button.e",
                "reel_like_toggled_button.e"
        );

        StringFilterGroup likeFountain = new StringFilterGroup(
                Settings.HIDE_SHORTS_LIKE_FOUNTAIN,
                "like_fountain.e"
        );

        // Shorts player components.
        StringFilterGroup pausedOverlayButtons = new StringFilterGroup(
                Settings.HIDE_SHORTS_PAUSED_OVERLAY_BUTTONS,
                "lens_paused_state",
                "shorts_paused_state"
        );

        StringFilterGroup previewComment = new StringFilterGroup(
                Settings.HIDE_SHORTS_PREVIEW_COMMENT,
                // Preview comment that can popup while a Short is playing.
                // Uses no bundled icons, and instead the users profile photo is shown.
                "participation_bar.e"
        );

        reelCarousel = new StringFilterGroup(
                null,
                "reel_carousel.e"
        );

        reelCarouselBuffer.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_AI_BUTTON,
                        "yt_outline_info_circle_",
                        "yt_outline_experimental_info_circle_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_COMMISSION_LABEL,
                        // Length-prefixed Protobuf string, to not match the title of a linked video with this text.
                        (char) COMMISSION_LABEL.length() + COMMISSION_LABEL
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_FULL_VIDEO_LINK_LABEL,
                        "yt_fill_play_",
                        "yt_fill_experimental_play_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_NEW_LABEL,
                        NEW_LABEL_TYPE
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_SOUND_METADATA_LABEL,
                        "yt_outline_audio_", // Doesn't seem to be needed as v20.14.43 uses 'yt_outline_experimental_audio' as well. But still just in case.
                        "yt_outline_experimental_audio_",
                        // The label of a trending sound has no bundled icon, only the page of the sound.
                        SOUND_PAGE_BROWSE_ID
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_TRENDING_LABEL,
                        "yt_outline_trending_",
                        "yt_outline_experimental_trending_"
                )
        );

        StringFilterGroup reelSoundMetadata = new StringFilterGroup(
                Settings.HIDE_SHORTS_SOUND_METADATA_LABEL,
                "reel_sound_metadata"
        );

        StringFilterGroup saveButton = new StringFilterGroup(
                Settings.HIDE_SHORTS_SAVE_BUTTON,
                "reel_save_button.e"
        );

        shelfHeaderPath = new StringFilterGroup(
                null,
                "shelf_header.e"
        );

        shortsActionBar = new StringFilterGroup(
                null,
                "shorts_action_bar.e",
                "reel_action_bar.e"
        );

        shortsActionButton = new StringFilterGroup(
                null,
                // Can be any of: button.e, shorts_video_action_button.e, reel_action_button.e, reel_pivot_button.e
                "button.e"
        );

        //
        // All other action buttons.
        //
        shortsActionButtonGroupList.addAll(
                new StringFilterGroup(
                        Settings.HIDE_SHORTS_COMMENTS_BUTTON,
                        "id.reel_comment_button"
                ),
                new StringFilterGroup(
                        Settings.HIDE_SHORTS_REMIX_BUTTON,
                        "id.reel_remix_button"
                ),
                new StringFilterGroup(
                        Settings.HIDE_SHORTS_SHARE_BUTTON,
                        "id.reel_share_button"
                )
        );

        shortsCompactFeedVideo = new StringFilterGroup(
                null,
                SHORTS_COMPACT_FEED_VIDEO_PATHS
        );

        // Filter out items that use the 'frame0' thumbnail and other Shorts specific images.
        // 'frame0' is a valid thumbnail for both regular videos and Shorts,
        // but it appears these thumbnails are only used for Shorts.
        shortsCompactFeedVideoBuffer = new ByteTrieSearch(
                ByteTrieSearch.convertStringsToBytes(
                        "/frame0.jpg",
                        "/oardefault.jpg", // Vertical orientation video.
                        "/oar1.jpg",
                        "/oar2.jpg",
                        "/oar3.jpg"
                )
        );

        StringFilterGroup soundButton = new StringFilterGroup(
                Settings.HIDE_SHORTS_SOUND_BUTTON,
                "reel_pivot_button"
        );

        subscribeButton = new StringFilterGroup(
                Settings.HIDE_SHORTS_SUBSCRIBE_BUTTON,
                "subscribe_button"
        );

        suggestedAction = new StringFilterGroup(
                null,
                "suggested_action.e"
        );

        //
        // Suggested actions.
        //
        suggestedActionsBuffer.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_EFFECT_BUTTON,
                        // https://www.gstatic.com/youtube/effects/xeno/arcade/effects/icons/
                        "/arcade/effects/icons/"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_GREEN_SCREEN_BUTTON,
                        "greenscreen_temp"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_HASHTAG_BUTTON,
                        "yt_outline_hashtag_",
                        "yt_outline_experimental_hashtag_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_LOCATION_LABEL,
                        "yt_outline_location_point_",
                        "yt_outline_experimental_location_point_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_NEW_POSTS_BUTTON,
                        "yt_outline_box_pencil",
                        "yt_outline_experimental_box_pencil"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_PREVIEW_COMMENT,
                        // Preview comment that can popup while a Short is playing.
                        // Uses no bundled icons, and instead the users profile photo is shown.
                        "shorts-comments-panel"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_SAVE_SOUND_BUTTON,
                        "yt_outline_bookmark_",
                        "yt_outline_experimental_bookmark_",
                        // 'Save sound' button. It seems this has been removed and only 'Save music' is used.
                        // Still hide this in case it's still present.
                        "yt_outline_list_add_",
                        "yt_outline_experimental_list_add_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_SEARCH_SUGGESTIONS,
                        "yt_outline_search_",
                        "yt_outline_experimental_search_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_SHOP_BUTTON,
                        "yt_outline_bag_",
                        "yt_outline_experimental_bag_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_SUPER_THANKS_BUTTON,
                        "yt_outline_dollar_sign_heart_",
                        "yt_outline_experimental_dollar_sign_heart_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_TAGGED_PRODUCTS,
                        // Product buttons show pictures of the products, and does not have any unique icons to identify.
                        // Instead, use a unique identifier found in the buffer.
                        "PAproduct_listZ"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_UPCOMING_BUTTON,
                        "yt_outline_bell_",
                        "yt_outline_experimental_bell_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_USE_SOUND_BUTTON,
                        "yt_outline_camera_",
                        "yt_outline_experimental_camera_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_USE_TEMPLATE_BUTTON,
                        //  "Use this template" can appear in two different places.
                        "yt_outline_template_add_",
                        "yt_outline_experimental_template_add_"
                )
        );

        useButtons = new StringFilterGroup(
                null,
                REEL_PLAYER_OVERLAY_PATH,
                REEL_PLAYER_OVERLAY_CSS_PATH,
                REEL_METAPANEL_PATH,
                "floating_action_button.e"
        );

        useButtonsBuffer.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_USE_SOUND_BUTTON,
                        "yt_outline_camera_",
                        "yt_outline_experimental_camera_"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHORTS_USE_TEMPLATE_BUTTON,
                        "yt_outline_template_add_",
                        "yt_outline_experimental_template_add_"
                )
        );

        StringFilterGroup videoTitle = new StringFilterGroup(
                Settings.HIDE_SHORTS_VIDEO_TITLE,
                "shorts_video_title_item"
        );

        addPathCallbacks(
                autoDubbedLabel,
                channelBar,
                fullVideoLinkLabel,
                infoPanel,
                joinButton,
                likeButton,
                likeFountain,
                pausedOverlayButtons,
                previewComment,
                reelCarousel,
                reelSoundMetadata,
                saveButton,
                shelfHeaderPath,
                shortsActionBar,
                shortsCompactFeedVideo,
                soundButton,
                subscribeButton,
                suggestedAction,
                useButtons,
                videoTitle
        );

        instance = this;
    }

    private boolean isEverySuggestedActionFilterEnabled() {
        for (ByteArrayFilterGroup group : suggestedActionsBuffer) {
            if (!group.isEnabled()) {
                return false;
            }
        }

        return true;
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              FilterContentType contentType,
                              int contentIndex) {
        if (contentType == FilterContentType.IDENTIFIER) {
            if (matchedGroup == channelProfile) {
                return !playlistPageShown && !NavigationBar.isSearchBarActive();
            } else if (matchedGroup == horizontalShelfIdentifier) {
                // The Shorts of the shelf are hidden one by one as videos of the modern home feed layout,
                // and the header of the shelf stays. A shelf with only Shorts is hidden as a whole,
                // which is checked once with the buffer of the whole shelf.
                if (contentIndex != 0
                        || Utils.indexOf(path, ".e", identifier.length()) >= 0
                        // Same check as the videos of the modern home feed layout.
                        || !contextInterface.isHomeFeedOrRelatedVideo()
                        || !shortsCompactFeedVideoBuffer.matches(buffer)
                        || regularVideoThumbnailBuffer.check(buffer).isFiltered()) {
                    return false;
                }
            } else if (matchedGroup == shelfHeaderIdentifier) {
                // Shelf header reused in history/channel/etc.
                // Shorts header is always index 0
                if (contentIndex != 0) {
                    return false;
                }
                // Check ConversationContext to not hide shelf header in channel profile
                // This value does not exist in the shelf header in the channel profile
                if (!contextInterface.isHomeFeedOrRelatedVideo()) {
                    return false;
                }
            }

            // Nested components of the element have their own buffer.
            final boolean nestedComponent = Utils.indexOf(path, ".e", identifier.length()) >= 0;
            return shouldHideShortsFeedItems(identifier, contextInterface, buffer, nestedComponent, !nestedComponent);
        }

        if (contentType == FilterContentType.PATH) {
            if (matchedGroup == autoDubbedLabel || matchedGroup == joinButton || matchedGroup == subscribeButton) {
                // Selectively filter to avoid false positive filtering of other subscribe/join buttons.
                return Utils.startsWith(path, REEL_CHANNEL_BAR_PATH) || Utils.startsWith(path, REEL_METAPANEL_PATH)
                        || Utils.startsWith(path, REEL_PLAYER_OVERLAY_PATH)
                        || Utils.startsWith(path, REEL_PLAYER_OVERLAY_CSS_PATH);
            }

            if (matchedGroup == reelCarousel) {
                return reelCarouselBuffer.check(buffer).isFiltered();
            }

            if (matchedGroup == shelfHeaderPath) {
                // Shelf header reused in history/channel/etc.
                // Shorts header is always index 0
                if (contentIndex != 0) {
                    return false;
                }
                // Check ConversationContext to not hide shelf header in channel profile
                // This value does not exist in the shelf header in the channel profile
                if (!contextInterface.isHomeFeedOrRelatedVideo()) {
                    return !NavigationBar.isSearchBarActive() && channelProfileShelfHeader.check(buffer).isFiltered();
                }

                return shouldHideShortsFeedItems(path, contextInterface, buffer, false, false);
            }

            // Video action buttons (comment, share, remix) have the same path.
            // Like and dislike are separate path filters and don't require buffer searching.
            if (matchedGroup == shortsActionBar) {
                if (shortsActionButton.check(path).isFiltered()) {
                    return shortsActionButtonGroupList.check(accessibility).isFiltered();
                }
                return false;
            }

            if (matchedGroup == shortsCompactFeedVideo) {
                // Every nested component of the video matches the path too. Their buffers are parts of the
                // buffer of the video, which was checked before them, so only the video itself is checked.
                // Searching the buffer of each nested component made the layout of the feed slow.
                final int nameEnd = Utils.indexOf(path, ".e", Utils.indexOfFirstFound(path, SHORTS_COMPACT_FEED_VIDEO_PATHS));
                if (Utils.indexOf(path, ".e", nameEnd + 2) >= 0) {
                    return false;
                }
                // Same check as the Shorts shelf header, to not hide the Shorts tab of a channel.
                if (Utils.contains(path, MODERN_FEED_LOCKUP_PATH) && !contextInterface.isHomeFeedOrRelatedVideo()) {
                    return false;
                }
                // The Shorts of a channel have their own setting, as checked by the identifier. The Shorts of
                // the Home tab of a channel are not in a horizontal collection, so the check above takes them
                // for the Home feed.
                if (Utils.startsWith(path, CHANNEL_SHORTS_IDENTIFIER) && !NavigationBar.isSearchBarActive()) {
                    return false;
                }
                // When a video is autoplaying in the feed, no new components are drawn on the screen.
                // Therefore, filtering is skipped when the current PlayerType is [INLINE_MINIMAL].
                return PlayerType.getCurrent() != PlayerType.INLINE_MINIMAL
                        // The litho path of the feed video is 'video_lockup_with_attachment.e'.
                        // It appears [shortsCompactFeedVideoBuffer] is used after 20 seconds during autoplay in the feed in YouTube 20.44.38.
                        // If the Shorts shelf is hidden on the Home feed, the video in the feed will be hidden after 20 seconds have passed since autoplay began in the feed.
                        // See: https://github.com/MorpheApp/morphe-patches/issues/773.
                        && shortsCompactFeedVideoBuffer.matches(buffer)
                        // Checked last, as only the Shorts are logged.
                        && shouldHideShortsFeedItems(path, contextInterface, buffer, false, false);
            }

            if (matchedGroup == suggestedAction) {
                // Skip searching the buffer if all suggested actions are set to hidden.
                // This has a secondary effect of hiding all new un-identified actions
                // under the assumption that the user wants all suggestions hidden.
                if (isEverySuggestedActionFilterEnabled()) {
                    return true;
                }

                return suggestedActionsBuffer.check(buffer).isFiltered();
            }

            if (matchedGroup == useButtons) {
                return Utils.contains(path, "|button.e") && useButtonsBuffer.check(buffer).isFiltered();
            }

            return true;
        }

        return false;
    }

    /**
     * @param component       Identifier or path of the component, for the debug log.
     * @param nestedComponent If the component is nested in the element, such as the thumbnail of a Shorts shelf.
     * @param rootComponent   If the component is the element itself, or a part of it, such as the Shorts shelf header.
     */
    private boolean shouldHideShortsFeedItems(CharSequence component, ContextInterface contextInterface, byte[] buffer,
                                              boolean nestedComponent, boolean rootComponent) {
        // Known issue if hide home is on but at least one other hide is off:
        //
        // Shorts suggestions will load in the background if a video is opened and
        // immediately minimized before any suggestions are loaded.
        // In this state the player type will show minimized, which cannot
        // distinguish between Shorts suggestions loading in the player and between
        // scrolling through search/home/subscription tabs while a player is minimized.
        final boolean hideHome = Settings.HIDE_SHORTS_HOME.get();
        final boolean hideSubscriptions = Settings.HIDE_SHORTS_SUBSCRIPTIONS.get();
        final boolean hideSearch = Settings.HIDE_SHORTS_SEARCH.get();
        final boolean hideVideoDescription = Settings.HIDE_SHORTS_VIDEO_DESCRIPTION.get();
        final boolean hideHistory = Settings.HIDE_SHORTS_HISTORY.get();

        if (!hideHome && !hideSubscriptions && !hideSearch && !hideVideoDescription && !hideHistory) {
            return false;
        }
        if (hideHome && hideSubscriptions && hideSearch && hideVideoDescription && hideHistory) {
            return true;
        }

        // Must check player type first, as search bar can be active behind the player.
        if (PlayerType.getCurrent().isMaximizedOrFullscreen() || LayoutReloadObserverPatch.isActionBarVisible.get()) {
            if (nestedComponent) {
                // Nested components are loaded only if the element is shown, and their buffers do not always
                // include the search page, so the element is hidden or shown as a whole.
                return logDecision(component, false, "player: nested component");
            }
            if (EngagementPanel.isDescription()) {
                // Player video description panel opened.
                return logDecision(component, hideVideoDescription, "player: description");
            }
            // The search results behind the player are also reloaded while the player is open,
            // such as when entering or exiting fullscreen.
            if (searchResultsBuffer.check(buffer).isFiltered()) {
                return logDecision(component, hideSearch, "player: search results");
            }
            if (rootComponent) {
                BooleanSetting feedSetting = shelfFeedSettings.get(getTextHash(buffer));
                if (feedSetting != null) {
                    return logDecision(component, feedSetting.get(), "player: remembered " + feedSetting.key);
                }
            }
            // For now, consider Shorts under video player the same as the home feed.
            return logDecision(component, hideHome, "player: home");
        }

        // The feed behind the Shorts player is laid out again while the Shorts player is open,
        // such as the search results a Short was opened from, whose search bar is not shown meanwhile.
        if (NavigationBar.isSearchBarBehindShortsPlayer()) {
            return hideShortsInFeed(component, "search behind the Shorts player",
                    Settings.HIDE_SHORTS_SEARCH, buffer, rootComponent);
        }

        // Must check second, as search can be from any tab.
        if (NavigationBar.isSearchBarActive()) {
            return hideShortsInFeed(component, "search", Settings.HIDE_SHORTS_SEARCH, buffer, rootComponent);
        }

        // Avoid checking navigation button status if all other Shorts should show.
        if (!hideHome && !hideSubscriptions && !hideHistory) {
            return hideShortsInFeed(component, "others shown", Settings.HIDE_SHORTS_HOME, buffer, rootComponent);
        }

        // Check navigation absolutely last since the check may block this thread.
        NavigationBar.NavigationButton selectedNavButton =
                NavigationBar.NavigationButton.getSelectedNavigationButton(contextInterface);
        if (selectedNavButton == null) {
            // Unknown tab, treat the same as home.
            return hideShortsInFeed(component, "unknown tab", Settings.HIDE_SHORTS_HOME, buffer, rootComponent);
        }

        return switch (selectedNavButton) {
            case HOME -> hideShortsInFeed(component, "home tab", Settings.HIDE_SHORTS_HOME, buffer, rootComponent);
            case SEARCH -> hideShortsInFeed(component, "search tab", Settings.HIDE_SHORTS_SEARCH, buffer, rootComponent);
            case SUBSCRIPTIONS -> hideShortsInFeed(component, "subscriptions tab",
                    Settings.HIDE_SHORTS_SUBSCRIPTIONS, buffer, rootComponent);
            case LIBRARY -> hideShortsInFeed(component, "library tab", Settings.HIDE_SHORTS_HISTORY, buffer, rootComponent);
            default -> {
                logDecision(component, false, "other tab: " + selectedNavButton);
                yield false;
            }
        };
    }

    /**
     * @return Hash of the ASCII strings of the buffer, as found by {@link BufferAsciiStrings}.
     *         The other values of the buffer can change, such as after the screen is rotated.
     */
    private static int getTextHash(byte[] buffer) {
        final int minimumAsciiStringLength = 4;
        final int length = buffer.length;
        int hash = 1;
        int start = 0;

        for (int end = 0; end <= length; end++) {
            if (end == length || buffer[end] < 32 || buffer[end] > 126) {
                if (end - start >= minimumAsciiStringLength) {
                    for (int i = start; i < end; i++) {
                        hash = 31 * hash + buffer[i];
                    }
                    hash = 31 * hash; // Delimiter between strings.
                }
                start = end + 1;
            }
        }

        return hash;
    }

    /**
     * Saves the feed of the Shorts shelf, to use the same setting if the feed is reloaded behind the player.
     *
     * @return If the Shorts of the feed are hidden.
     */
    private static boolean hideShortsInFeed(CharSequence component, String feed, BooleanSetting feedSetting,
                                            byte[] buffer, boolean rootComponent) {
        if (rootComponent) {
            // A shelf loaded in different feeds is treated the same as Shorts under the player.
            shelfFeedSettings.merge(getTextHash(buffer), feedSetting,
                    (previous, current) -> previous == current ? previous : Settings.HIDE_SHORTS_HOME);
        }
        return logDecision(component, feedSetting.get(), feed);
    }

    /**
     * Logs why the Shorts of a feed are hidden or shown, to find the feeds where they are not hidden as expected.
     *
     * @return The decision.
     */
    private static boolean logDecision(CharSequence component, boolean hide, String reason) {
        Logger.printDebug(() -> {
            String message = "Shorts " + (hide ? "hidden" : "shown") + " (" + reason + ") player: "
                    + PlayerType.getCurrent() + " search bar: " + NavigationBar.isSearchBarActive()
                    + " component: " + component;
            // The same element is filtered again on every layout, which would fill the log.
            if (message.equals(lastDecisionLog)) return null;
            lastDecisionLog = message;
            return message;
        });
        return hide;
    }

    /**
     * Injection point.
     */
    public static void setBrowseId(@Nullable String browseId) {
        playlistPageShown = browseId != null && browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX);
    }

    /**
     * Injection point.
     */
    public static boolean allowDoubleTapToLike(boolean originalValue) {
        return originalValue && !Settings.DISABLE_SHORTS_DOUBLE_TAP_TO_LIKE.get();
    }

    /**
     * Injection point.
     * <p>
     * The sound label and the sound button are drawn over the Shorts player and take the taps on them, which
     * open the page of the sound at the first tap of a double tap. On some Shorts they take the taps of the
     * lower half of the player. If a second tap follows, the page is not opened and both taps are given to
     * the player, which likes the Short.
     *
     * @return If the touch is handled, and is not given to the views over the player.
     */
    public static boolean onPlayerTouch(View player, MotionEvent event) {
        try {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                MotionEvent firstDown = lastPlayerTapDown;
                MotionEvent firstUp = lastPlayerTapUp;
                secondTapOfSound = openSoundPage != null && firstDown != null && firstUp != null
                        && Math.hypot(event.getRawX() - firstDown.getRawX(), event.getRawY() - firstDown.getRawY())
                        <= ViewConfiguration.get(player.getContext()).getScaledDoubleTapSlop();
                if (secondTapOfSound) {
                    Logger.printDebug(() -> "Double tap on the sound of the Short");
                    soundPageHandler.removeCallbacks(openSoundPage);
                    openSoundPage = null;
                    if (!Settings.DISABLE_SHORTS_DOUBLE_TAP_TO_LIKE.get()) {
                        player.onTouchEvent(firstDown);
                        player.onTouchEvent(firstUp);
                    }
                }
                lastPlayerTapDown = MotionEvent.obtain(event);
                lastPlayerTapUp = null;
            } else if (action == MotionEvent.ACTION_UP) {
                lastPlayerTapUp = MotionEvent.obtain(event);
            }

            if (secondTapOfSound) {
                if (!Settings.DISABLE_SHORTS_DOUBLE_TAP_TO_LIKE.get()) {
                    player.onTouchEvent(event);
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    secondTapOfSound = false;
                }
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onPlayerTouch failure", ex);
        }
        return false;
    }

    /**
     * Injection point.
     *
     * @return If the command opens the page of the sound of a Short that was just tapped. It is run later,
     *         unless the tap is the first tap of a double tap.
     */
    public static boolean delaySoundPage(MessageLite command, @Nullable Map<String, Object> context) {
        try {
            MotionEvent tap = lastPlayerTapUp;
            if (runningSoundCommand || tap == null || !Utils.isCurrentlyOnMainThread()) return false;

            final long remainingTime = tap.getEventTime() + ViewConfiguration.getDoubleTapTimeout()
                    - SystemClock.uptimeMillis();
            if (remainingTime <= 0) return false;

            byte[] bytes = command.toByteArray();
            if (!SOUND_PAGE_BROWSE_ID.equals(
                    NavigationEndpoint.parseFrom(bytes).getBrowseEndpoint().getBrowseId())) {
                return false;
            }

            Map<String, Object> contextCopy = context == null ? new HashMap<>() : new HashMap<>(context);
            openSoundPage = () -> {
                openSoundPage = null;
                runningSoundCommand = true;
                try {
                    CommandRouterPatch.executeCommand(bytes, contextCopy);
                } finally {
                    runningSoundCommand = false;
                }
            };
            soundPageHandler.postDelayed(openSoundPage, remainingTime);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "delaySoundPage failure", ex);
        }
        return false;
    }

    /**
     * Injection point.
     *
     * @param originalValue If the layout manager of the Shorts pager can scroll vertically.
     * @return If a touch or a mouse wheel can scroll the Shorts pager vertically.
     */
    public static boolean allowVerticalSwiping(boolean originalValue) {
        return originalValue && !Settings.DISABLE_SHORTS_VERTICAL_SWIPING.get();
    }

    public static boolean disablePullToRefresh() {
        return Settings.DISABLE_SHORTS_VERTICAL_SWIPING.get();
    }

    /**
     * Injection point.
     * Removes the live streams, posts, promotions and surveys from the Shorts sequence, because hiding
     * their components would leave empty pages. Removes the params of the horizontal carousels,
     * so these Shorts are regular Shorts.
     *
     * @param response ReelWatchSequenceResponse the Shorts player is about to add the Shorts of.
     * @return The changed response, or null to keep the original response.
     */
    @Nullable
    public static byte[] filterSequenceResponse(@Nullable MessageLite response) {
        try {
            final boolean disableHorizontalSwiping = Settings.DISABLE_SHORTS_HORIZONTAL_SWIPING.get();
            final boolean hideLive = Settings.HIDE_SHORTS_LIVE_STREAMS.get();
            final boolean hidePosts = Settings.HIDE_SHORTS_POSTS.get();
            // The setting is from Hide ads.
            final boolean hidePromotions = AdsFilter.isPatchIncluded() && Settings.HIDE_YOUTUBE_PREMIUM_PROMOTIONS.get();
            // The setting is from Hide layout components.
            final boolean hideSurveys = LayoutComponentsFilter.isPatchIncluded() && Settings.HIDE_SURVEYS.get();
            if (response == null || !(disableHorizontalSwiping || hideLive || hidePosts || hidePromotions || hideSurveys)) {
                return null;
            }

            // Recursively parsing Shorts layouts can exhaust the heap.
            List<ProtoNode> message = ProtoNode.parseShallow(response.toByteArray());
            if (message == null) {
                return null;
            }

            boolean modified = false;
            Iterator<ProtoNode> iterator = message.iterator();
            while (iterator.hasNext()) {
                ProtoNode field = iterator.next();
                final int fieldNumber = field.getFieldNumber();
                if (fieldNumber != SEQUENCE_ENTRIES_FIELD && fieldNumber != SEQUENCE_PREFETCHED_ENTRIES_FIELD) {
                    continue;
                }

                List<ProtoNode> endpoint = parseMessagePath(field.parseChildren(), REEL_WATCH_ENDPOINT_PATH);
                String removedPageType = getRemovedPageType(field, endpoint,
                        hideLive, hidePosts, hidePromotions, hideSurveys);
                if (removedPageType != null) {
                    Logger.printDebug(() -> "Removing " + removedPageType + " from Shorts sequence response");
                    iterator.remove();
                    modified = true;
                    continue;
                }

                if (disableHorizontalSwiping) {
                    ProtoNode params = ProtoNode.field(endpoint, ENDPOINT_SEQUENCE_PARAMS_FIELD);
                    if (params != null) {
                        Logger.printDebug(() -> "Removing horizontal carousel from Shorts sequence response");
                        params.remove();
                        modified = true;
                    }
                }
            }

            return modified ? ProtoNode.write(message) : null;
        } catch (Exception ex) {
            Logger.printException(() -> "filterSequenceResponse failure", ex);
            return null;
        }
    }

    /**
     * @param endpoint Fields of the ReelWatchEndpoint of the entry, or null if the entry has none.
     * @return The type of page to remove, or null to keep the entry.
     */
    @Nullable
    private static String getRemovedPageType(ProtoNode entry, @Nullable List<ProtoNode> endpoint, boolean hideLive,
                                             boolean hidePosts, boolean hidePromotions, boolean hideSurveys) {
        // Promotions have the content type of a regular Short.
        if (hidePromotions && parseMessagePath(endpoint, PROMOTION_COMMAND_PATH) != null) {
            return "promotion";
        }

        ProtoNode contentTypeField = ProtoNode.field(parseMessageField(endpoint, ENDPOINT_CONTENT_FIELD), CONTENT_TYPE_FIELD);
        Long contentType = contentTypeField == null ? null : contentTypeField.getVarint();
        if (contentType == null) {
            if (hideLive && ProtoNode.field(endpoint, ENDPOINT_LIVE_STREAM_FIELD) != null) {
                return "live stream";
            }
            return hideSurveys && entry.payloadContains(FOLLOW_UP_SURVEY_ELEMENT)
                    ? "survey"
                    : null;
        }

        if (hideLive && contentType == CONTENT_TYPE_LIVE) {
            return "live stream";
        }
        if (hidePosts && contentType == CONTENT_TYPE_POST) {
            return "post";
        }
        return null;
    }

    /**
     * @return The nested message, or null if the field is missing or invalid.
     */
    @Nullable
    private static List<ProtoNode> parseMessageField(@Nullable List<ProtoNode> message, int fieldNumber) {
        ProtoNode field = ProtoNode.field(message, fieldNumber);
        return field == null ? null : field.parseChildren();
    }

    /**
     * @return The fields of the message at the path, or null if there is no such message.
     */
    @Nullable
    private static List<ProtoNode> parseMessagePath(@Nullable List<ProtoNode> message, int[] path) {
        for (int fieldNumber : path) {
            message = parseMessageField(message, fieldNumber);
        }
        return message;
    }

    /**
     * Injection point.
     */
    public static int getNavigationBarHeight(int original) {
        return HIDE_SHORTS_NAVIGATION_BAR
                ? HIDDEN_NAVIGATION_BAR_VERTICAL_HEIGHT
                : original;
    }

    /**
     * Injection point.
     * <p>
     * The Shorts opened from a channel show the comment bar below them instead of the navigation bar.
     * When the comment bar is hidden, the navigation bar is kept.
     *
     * @param original The navigation bar mode: 1 shows it, 2 hides it,
     *                 3 hides it if the Short fits the screen without it.
     */
    public static int getNavigationBarMode(int original) {
        if (shortShowsBottomActionBar && (original == 2 || original == 3)) {
            return 1;
        }
        return original;
    }

    /**
     * Injection point.
     */
    public static int getSoundButtonSize(int original) {
        if (Settings.HIDE_SHORTS_SOUND_BUTTON.get()) {
            return 0;
        }

        return original;
    }

    /**
     * Injection point.
     * <p>
     * The container of the bar below a Short keeps its height when the bar is hidden,
     * such as the comment bar hidden by "Hide preview comment", so the Short is shown above an empty bar.
     * The container is hidden while it shows nothing.
     */
    public static void hideEmptyBottomActionBar(View container) {
        try {
            if (!Settings.HIDE_SHORTS_PREVIEW_COMMENT.get() || container == null) {
                return;
            }
            ViewTreeObserver.OnPreDrawListener listener = () -> {
                try {
                    if (container.getVisibility() != View.VISIBLE) {
                        return true;
                    }
                    // A text or a view other than an empty Litho host, such as the bar of another feature.
                    // A Litho host without children or texts is what is left of a hidden bar.
                    // RenderNext draws the texts and images of its views, and a RenderNext view
                    // that draws neither, such as a background, is empty too.
                    ArrayDeque<View> views = new ArrayDeque<>();
                    views.add(container);
                    while (!views.isEmpty()) {
                        View view = views.remove();
                        if (view.getVisibility() != View.VISIBLE) {
                            continue;
                        }
                        if (RenderNextElementsPatch.isRenderNextView(view)) {
                            if (!ElementHostsPatch.getTexts(view).isEmpty()
                                    || !RenderNextElementsPatch.getDrawnImages(view).isEmpty()) {
                                return true;
                            }
                        } else if (!(view instanceof ViewGroup) || !ElementHostsPatch.getTexts(view).isEmpty()) {
                            return true;
                        }
                        if (!(view instanceof ViewGroup group)) {
                            continue;
                        }
                        for (int i = 0, count = group.getChildCount(); i < count; i++) {
                            views.add(group.getChildAt(i));
                        }
                    }
                    container.setVisibility(View.GONE);
                    // Not drawn with the empty bar.
                    return false;
                } catch (Exception ex) {
                    Logger.printException(() -> "Bottom action bar check failure", ex);
                }
                return true;
            };
            WindowListeners.addWhileAttached(container,
                    observer -> observer.addOnPreDrawListener(listener),
                    observer -> observer.removeOnPreDrawListener(listener));
        } catch (Exception ex) {
            Logger.printException(() -> "hideEmptyBottomActionBar failure", ex);
        }
    }

    private static boolean toolbarObserverAdded;

    /**
     * If the toolbar of the app is hidden because the Shorts player is open.
     */
    private static boolean toolbarHidden;

    /**
     * The Shorts player opened over the pages of the app has no header of its own.
     * It shows the toolbar of the pages instead, which is hidden until the Shorts player is closed.
     */
    private static void hideToolbarInShortsPlayer(boolean shortsPlayerOpen) {
        try {
            final boolean hide = shortsPlayerOpen && Settings.HIDE_SHORTS_HEADER.get();
            ViewGroup toolbarLayout = NavigationBar.getToolbarLayout();
            if (hide == toolbarHidden || toolbarLayout == null) {
                return;
            }

            // Hidden inside its layout, because the app changes the visibility of the layout itself.
            View toolbar = Utils.getChildView(toolbarLayout, false,
                    view -> view instanceof NavigationBar.AppCompatToolbarPatchInterface);
            if (toolbar != null) {
                toolbarHidden = hide;
                toolbar.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideToolbarInShortsPlayer failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * The top bar of the Shorts player is an element and not a toolbar. The buttons are removed from
     * the model of the element, which both Litho and RenderNext use.
     */
    public static byte[] hideTopBarButtons(byte[] bytes) {
        try {
            if (Settings.HIDE_SHORTS_GEMINI_BUTTON.get()) {
                bytes = removeTopBarButton(bytes, TOP_BAR_GEMINI_BUTTON);
            }
            if (Settings.HIDE_SHORTS_CHAT_BUTTON.get()) {
                bytes = removeTopBarButton(bytes, TOP_BAR_CHAT_BUTTON);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideTopBarButtons failure", ex);
        }
        return bytes;
    }

    /**
     * @param button What the button to remove contains, such as {@link #TOP_BAR_CHAT_BUTTON}.
     * @return The element without the button, or the same bytes if the element is not
     *         the top bar of the Shorts player or does not have the button.
     */
    public static byte[] removeTopBarButton(byte[] bytes, ByteTrieSearch button) throws IOException {
        if (!button.matches(bytes)) {
            return bytes;
        }
        List<ProtoNode> element = ProtoNode.parseShallow(bytes);
        List<ProtoNode> topBar = getFields(element, TOP_BAR_PATH);
        if (topBar == null) {
            return bytes;
        }
        for (ProtoNode field : new ArrayList<>(topBar)) {
            if (field.getFieldNumber() == TOP_BAR_BUTTON_FIELD && field.payloadContains(button)) {
                field.remove();
            }
        }
        return ProtoNode.isModified(element) ? ProtoNode.write(element) : bytes;
    }

    /**
     * Injection point.
     * <p>
     * The header with the back button, title, search and menu buttons is hidden in the layout
     * until the app shows it. Without the header view the app does not set it up or show it.
     *
     * @return The header, or null if it's hidden.
     */
    @Nullable
    public static View hideShortsHeader(@Nullable View header) {
        if (header != null && Settings.HIDE_SHORTS_HEADER.get()) {
            header.setVisibility(View.GONE);
            return null;
        }
        return header;
    }

    /**
     * Injection point.
     * <p>
     * The app shows this container again each time it adds the header element to it,
     * so the container is hidden by its size and not by its visibility.
     * Called each time the Shorts player is created, also if it does not use this container.
     */
    public static void hideShortsHeaderElement(View container) {
        if (!toolbarObserverAdded) {
            toolbarObserverAdded = true;
            ShortsPlayerState.getOnChange().addObserver(ShortsFilter::hideToolbarInShortsPlayer);
            hideToolbarInShortsPlayer(ShortsPlayerState.isOpen());
        }

        if (Settings.HIDE_SHORTS_HEADER.get()) {
            Utils.hideViewByLayoutParams(container);
        }
    }

    /**
     * Injection point.
     */
    public static void hideGestureHints(View view) {
        try {
            if (Settings.HIDE_SHORTS_GESTURE_HINTS.get() && view instanceof ViewStub stub) {
                stub.setOnInflateListener((stubView, inflatedView) -> {

                    inflatedView.setVisibility(View.GONE);

                    ViewGroup.LayoutParams params = inflatedView.getLayoutParams();
                    if (params != null) {
                        params.width = 0;
                        params.height = 0;

                        if (params instanceof ViewGroup.MarginLayoutParams marginParams) {
                            marginParams.setMargins(0, 0, 0, 0);
                        }

                        inflatedView.setLayoutParams(params);
                    }
                });
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideGestureHints failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void hidePivotBar(String tag) {
        try {
            if (HIDE_SHORTS_NAVIGATION_BAR) {
                if (REEL_WATCH_FRAGMENT_INIT_PLAYBACK.contains(tag)) {
                    PivotBar pivotBar = pivotBarRef.get();
                    if (pivotBar == null) return;

                    Logger.printDebug(() -> "Hiding pivot bar by setting to GONE");
                    pivotBar.setVisibility(View.GONE);
                } else {
                    Logger.printDebug(() -> "Ignoring tag: " + tag);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hidePivotBar failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param renderers PushNotificationSupportedRenderers of a received push notification.
     * @return If the notification opens a Short and is not shown.
     */
    public static boolean hideShortsNotification(@Nullable MessageLite renderers) {
        if (!Settings.HIDE_SHORTS_NOTIFICATIONS.get() || renderers == null) {
            return false;
        }

        try {
            NavigationEndpoint endpoint = PushNotificationSupportedRenderers.parseFrom(renderers.toByteArray())
                    .getAndroidPushNotificationRenderer()
                    .getNavigationEndpoint();
            return opensShort(endpoint);
        } catch (Exception ex) {
            Logger.printException(() -> "hideShortsNotification failure", ex);
        }

        return false;
    }

    /**
     * Injection point.
     * <p>
     * The notification library of Google can show the push notifications instead of the app,
     * which then does not call {@link #hideShortsNotification(MessageLite)}.
     *
     * @param channelId ID of the notification channel. The library does not show a notification without one.
     * @param payload   Payload of the notification (google.protobuf.Any).
     * @return The channel ID, or an empty string if the notification opens a Short and is not shown.
     */
    @Nullable
    public static String hideShortsNotificationThread(@Nullable String channelId, @Nullable MessageLite payload) {
        if (!Settings.HIDE_SHORTS_NOTIFICATIONS.get() || payload == null) {
            return channelId;
        }

        try {
            if (opensShort(NotificationThreadPayload.parseFrom(payload.toByteArray())
                    .getContent()
                    .getNavigationEndpoint())) {
                return "";
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideShortsNotificationThread failure", ex);
        }

        return channelId;
    }

    /**
     * @param endpoint Opened when a push notification is tapped.
     */
    private static boolean opensShort(NavigationEndpoint endpoint) {
        final boolean opensShort = endpoint.hasReelWatchEndpoint()
                // The link of a Short that is opened with another endpoint.
                || new String(endpoint.toByteArray(), StandardCharsets.ISO_8859_1).contains("/shorts/");
        Logger.printDebug(() -> opensShort
                ? "Hiding Shorts push notification"
                : "Push notification does not open a Short");
        return opensShort;
    }

    public static boolean isHideShortsActionButtonLabelsEnabled() {
        return HIDE_SHORTS_ACTION_BUTTON_LABELS;
    }

    /**
     * @return If all action buttons of the Shorts player that have a setting to hide them are hidden.
     */
    public static boolean areAllShortsActionButtonsHidden() {
        return isPatchIncluded()
                && Settings.HIDE_SHORTS_LIKE_BUTTON.get()
                && Settings.HIDE_SHORTS_COMMENTS_BUTTON.get()
                && Settings.HIDE_SHORTS_SAVE_BUTTON.get()
                && Settings.HIDE_SHORTS_SHARE_BUTTON.get()
                && Settings.HIDE_SHORTS_REMIX_BUTTON.get()
                && Settings.HIDE_SHORTS_SOUND_BUTTON.get();
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Label of the last action button while the labels are hidden. It is as high as the label it replaces.
     */
    private static final String BLANK_LABEL = " ";

    /**
     * Injection point.
     * <p>
     * Removes the hidden components from the element of the Shorts player overlay.
     * RenderNext keeps the components of an element in its native code, so the filter does not see them.
     * With Litho the filter also hides them. The element does not always tell what draws it:
     * the server can turn on RenderNext in the renderer that has the element, which is not hooked.
     */
    public static byte[] hidePlayerOverlayComponents(byte[] bytes) {
        try {
            ShortsFilter filter = instance;
            if (filter == null || FeedVideoCardsPatch.lacksAll(
                    FeedVideoCardsPatch.getElementText(bytes), PLAYER_OVERLAY_TEMPLATES)) {
                return bytes;
            }
            List<ProtoNode> element = ProtoNode.parseShallow(bytes);
            List<ProtoNode> viewModel = getFields(element, VIEW_MODEL_PATH);
            ProtoNode channelBar = ProtoNode.field(viewModel, CHANNEL_BAR_MODEL);
            if (channelBar != null) {
                hideChannelBarButtons(channelBar.parseChildren());
            }
            // The parts of the overlay have the same models when each of them is an element.
            ProtoNode playerOverlay = ProtoNode.field(viewModel, PLAYER_OVERLAY_MODEL);
            List<ProtoNode> overlay = playerOverlay == null ? null : playerOverlay.parseChildren();
            List<ProtoNode> metapanel = playerOverlay == null
                    ? getFields(viewModel, METAPANEL_MODEL)
                    : getFields(overlay, OVERLAY_METAPANEL_FIELD, METAPANEL_MODEL);
            List<ProtoNode> actionBar = playerOverlay == null
                    ? getFields(viewModel, ACTION_BAR_MODEL)
                    : getFields(overlay, OVERLAY_ACTION_BAR_FIELD, ACTION_BAR_MODEL);
            ProtoNode infoPanel = ProtoNode.field(overlay, OVERLAY_INFO_PANEL_FIELD);
            if (infoPanel != null && Settings.HIDE_SHORTS_INFO_PANEL.get()
                    && ProtoNode.field(infoPanel.parseChildren(), INFO_PANEL_MODEL) != null) {
                infoPanel.remove();
            }
            for (ProtoNode item : getItems(metapanel)) {
                filter.hideMetapanelComponents(item);
            }
            ProtoNode lastLabel = null;
            for (ProtoNode item : getItems(actionBar)) {
                if (hideActionBarComponents(item)) {
                    continue;
                }
                lastLabel = HIDE_SHORTS_ACTION_BUTTON_LABELS ? hideActionButtonLabel(item) : null;
            }
            // The buttons are placed from the bottom of the player up. Without the line of its label,
            // the last button would be lower than with it, and all buttons above it too.
            if (lastLabel != null) {
                lastLabel.setText(BLANK_LABEL);
            }
            return element != null && ProtoNode.isModified(element) ? ProtoNode.write(element) : bytes;
        } catch (Exception ex) {
            Logger.printException(() -> "hidePlayerOverlayComponents failure", ex);
        }
        return bytes;
    }

    /**
     * @return The fields of the nested message at the path, or null if there is no such message.
     */
    @Nullable
    private static List<ProtoNode> getFields(@Nullable List<ProtoNode> message, int... path) {
        for (int fieldNumber : path) {
            ProtoNode field = ProtoNode.field(message, fieldNumber);
            message = field == null ? null : field.parseChildren();
        }
        return message;
    }

    /**
     * @return A copy of the items of a list of components, so the items can be removed.
     */
    private static List<ProtoNode> getItems(@Nullable List<ProtoNode> list) {
        List<ProtoNode> items = new ArrayList<>();
        if (list != null) {
            for (ProtoNode node : list) {
                if (node.getFieldNumber() == OVERLAY_ITEM_FIELD) {
                    items.add(node);
                }
            }
        }
        return items;
    }

    private void hideMetapanelComponents(ProtoNode item) {
        List<ProtoNode> model = item.parseChildren();
        // The setting is from Hide ads.
        final boolean hidePaidPromotion = AdsFilter.isPatchIncluded() && Settings.HIDE_PAID_PROMOTION_LABELS.get();
        final boolean hide;
        if (ProtoNode.field(model, CHANNEL_BAR_MODEL) != null) {
            hide = Settings.HIDE_SHORTS_CHANNEL_BAR.get();
            if (!hide) {
                hideChannelBarButtons(getFields(model, CHANNEL_BAR_MODEL));
            }
        } else if (ProtoNode.field(model, PRODUCT_STICKER_MODEL) != null) {
            hide = AdsFilter.isPatchIncluded() && Settings.HIDE_PLAYER_POPUP_ADS.get();
        } else if (ProtoNode.field(model, DISCLOSURES_MODEL) != null
                || ProtoNode.field(model, PLAYER_DISCLOSURE_MODEL) != null) {
            hide = hidePaidPromotion;
        } else if (ProtoNode.field(model, PARTICIPATION_BAR_MODEL) != null) {
            hide = Settings.HIDE_SHORTS_PREVIEW_COMMENT.get();
        } else if (ProtoNode.field(model, BUTTON_MODEL) != null) {
            hide = useButtonsBuffer.check(item.getPayload()).isFiltered();
        } else if (ProtoNode.field(model, VIDEO_TITLE_MODEL) != null) {
            hide = Settings.HIDE_SHORTS_VIDEO_TITLE.get();
        } else if (ProtoNode.field(model, AUTO_DUBBED_LABEL_MODEL) != null) {
            hide = Settings.HIDE_SHORTS_AUTO_DUBBED_LABEL.get();
        } else if (ProtoNode.field(model, SUGGESTED_ACTION_MODEL) != null) {
            // The element of the overlay also has the icon of the Remix action button,
            // so the prompts to remix the Short are only searched in the suggested action.
            String strings = new BufferAsciiStrings(item.getPayload()).getStrings();
            final boolean remixPrompt = REMIX_ICON.matcher(strings).find();
            hide = isEverySuggestedActionFilterEnabled()
                    || (remixPrompt && Settings.HIDE_SHORTS_REMIX_BUTTON.get())
                    || suggestedActionsBuffer.check(item.getPayload()).isFiltered();
            Logger.printDebug(() -> "Suggested action of the Short hidden: " + hide
                    + " remix prompt: " + remixPrompt + " strings: " + strings);
        } else if (ProtoNode.field(model, CAROUSEL_MODEL) != null) {
            List<ProtoNode> labels = getItems(getFields(model, CAROUSEL_MODEL));
            int hidden = 0;
            for (ProtoNode label : labels) {
                if (reelCarouselBuffer.check(label.getPayload()).isFiltered()
                        || (hidePaidPromotion && label.payloadContains(PAID_PROMOTION_LABEL))) {
                    label.remove();
                    hidden++;
                }
            }
            hide = hidden > 0 && hidden == labels.size();
        } else {
            hide = false;
        }
        if (hide) {
            item.remove();
        }
    }

    private static void hideChannelBarButtons(@Nullable List<ProtoNode> channelBar) {
        ProtoNode subscribe = ProtoNode.field(channelBar, CHANNEL_BAR_SUBSCRIBE_FIELD);
        if (subscribe != null && Settings.HIDE_SHORTS_SUBSCRIBE_BUTTON.get()) {
            subscribe.remove();
        }
        ProtoNode join = ProtoNode.field(channelBar, CHANNEL_BAR_JOIN_FIELD);
        if (join != null && Settings.HIDE_SHORTS_JOIN_BUTTON.get()) {
            join.remove();
        }
    }

    /**
     * @return If the action button is hidden.
     */
    private static boolean hideActionBarComponents(ProtoNode item) {
        List<ProtoNode> model = item.parseChildren();
        final boolean hide;
        if (ProtoNode.field(model, LIKE_BUTTON_MODEL) != null) {
            hide = Settings.HIDE_SHORTS_LIKE_BUTTON.get();
        } else if (ProtoNode.field(model, SAVE_BUTTON_MODEL) != null) {
            hide = Settings.HIDE_SHORTS_SAVE_BUTTON.get();
        } else if (ProtoNode.field(model, SOUND_BUTTON_MODEL) != null) {
            hide = Settings.HIDE_SHORTS_SOUND_BUTTON.get();
        } else {
            List<ProtoNode> button = getFields(model, BUTTON_MODEL);
            ProtoNode id = ProtoNode.field(button, BUTTON_ID_FIELD);
            String buttonId = id == null ? null : id.decodeText();
            if (buttonId == null) {
                return false;
            }
            hide = switch (buttonId) {
                case "id.reel_comment_button" -> Settings.HIDE_SHORTS_COMMENTS_BUTTON.get();
                case "id.reel_remix_button" -> Settings.HIDE_SHORTS_REMIX_BUTTON.get();
                case "id.reel_share_button" -> Settings.HIDE_SHORTS_SHARE_BUTTON.get();
                default -> false;
            };
        }
        if (hide) {
            item.remove();
        }
        return hide;
    }

    /**
     * Removes the text of the label of an action button.
     *
     * @return The label, or null if the button has none or it is a count, which is kept.
     */
    @Nullable
    private static ProtoNode hideActionButtonLabel(ProtoNode item) {
        ProtoNode label = ProtoNode.field(getFields(item.parseChildren(), BUTTON_MODEL), BUTTON_LABEL_FIELD);
        if (label == null || !isLabel(label.decodeUtf8())) {
            return null;
        }
        label.setText("");
        return label;
    }

    /**
     * @return If the text of an action button is a label, and not a count, which is kept.
     */
    private static boolean isLabel(CharSequence text) {
        for (int i = 0, length = text.length(); i < length; i++) {
            if (Character.isDigit(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Injection point.
     * <p>
     * Called when a Litho text is created. Hides the labels of the Shorts action buttons.
     * The like and comment counts are kept.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        try {
            // The blank label keeps the place of the last button.
            if (!HIDE_SHORTS_ACTION_BUTTON_LABELS || Utils.isEmpty(text) || BLANK_LABEL.contentEquals(text)) {
                return text;
            }
            StringBuilder path = contextInterface.patch_getPathBuilder();
            if (!Utils.contains(path, "shorts_action_bar.e") && !Utils.contains(path, "reel_action_bar.e")) {
                return text;
            }
            return isLabel(text) ? "" : text;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }
        return text;
    }

    /**
     * Injection point.
     */
    public static void setBottomBarContainer(View view) {
        try {
            if (HIDE_SHORTS_NAVIGATION_BAR && view.getLayoutParams() instanceof FrameLayout.LayoutParams lp) {
                bottomBarContainerRef = new WeakReference<>(view);
                if (originalLayoutParams == null) {
                    originalLayoutParams = lp;

                    ShortsPlayerState.getOnChange().addObserver((Boolean isOpen) -> {
                        View navigationBar = bottomBarContainerRef.get();
                        if (navigationBar != null && navigationBar.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                            FrameLayout.LayoutParams params;
                            if (isOpen) {
                                params = zeroLayoutParams;
                                Logger.printDebug(() -> "Hiding bottom bar container by setting layout params");
                            } else {
                                params = originalLayoutParams;
                            }
                            navigationBar.setLayoutParams(params);
                        }
                    });
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setBottomBarContainer failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void setPivotBar(PivotBar view) {
        if (HIDE_SHORTS_NAVIGATION_BAR) {
            pivotBarRef = new WeakReference<>(view);
        }
    }

    /**
     * Injection point.
     * Called with the configuration of a Shorts page right before its navigation bar mode is read.
     */
    public static void setReelWatchConfig(@Nullable MessageLite config) {
        boolean showsBottomActionBar = false;
        if (Settings.HIDE_SHORTS_PREVIEW_COMMENT.get() && config != null) {
            try {
                List<ProtoNode> fields = ProtoNode.parse(config.toByteArray());
                if (fields != null) {
                    // Field 8 holds the bar below the Short, its field 1 turns the bar on.
                    ProtoNode enabled = ProtoNode.field(ProtoNode.message(fields, 8), 1);
                    showsBottomActionBar = enabled != null && Long.valueOf(1).equals(enabled.getVarint());
                }
            } catch (Exception ex) {
                Logger.printException(() -> "setReelWatchConfig failure", ex);
            }
        }
        shortShowsBottomActionBar = showsBottomActionBar;
    }
}
