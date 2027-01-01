/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.MetricAffectingSpan;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.StringTrieSearch;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroupList;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.FilterGroup.FilterGroupResult;
import app.morphe.extension.shared.patches.components.LithoFilterPatch;
import app.morphe.extension.shared.patches.components.RenderNextFilterPatch;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.utils.StringLists;
import app.morphe.extension.youtube.innertube.ElementTexts;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.patches.ChangeHeaderPatch;
import app.morphe.extension.youtube.patches.FeedViewCountPatch;
import app.morphe.extension.youtube.patches.UnwatchedVideosButton;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.DiscoveredNames;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.ChannelIds;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.NavigationBar.NavigationButton;
import app.morphe.extension.youtube.shared.PlayerType;

@SuppressWarnings("unused")
public final class LayoutComponentsFilter extends Filter {

    public enum SubscribedChannelsBar {
        SHOW,
        HIDE_NAMES,
        HIDE
    }

    public enum PostLikeDislikeButtons {
        SHOW,
        HIDE_DISLIKE,
        HIDE
    }

    public enum ExpandableCardStyle {
        SHOW_ALL,
        HIDE_SUMMARY_ONLY,
        HIDE_ALL
    }

    /**
     * Item of a menu, such as the items of the popup menus.
     */
    public interface FlyoutMenuItem {
        @Nullable
        CharSequence patch_getFlyoutMenuItemTitle();
    }

    /**
     * Item of a toolbar, which is a button of the toolbar or an item of its overflow menu.
     */
    public interface ToolbarMenuItem {
        /**
         * @return The last value of {@link MenuItem#setShowAsAction(int)}.
         */
        int patch_getShowAsAction();
    }

    /**
     * Layout of the buttons below the posts.
     */
    public enum PostButtonsLayout {
        /**
         * The layout that the server sends.
         */
        SERVER,
        /**
         * The grouped layout of the post template, with the comment and share buttons next to the like and dislike
         * buttons, so every account gets the same buttons and the hidden buttons can be found.
         * The posts of the wide layout (post_base_wrapper_slim) have no grouped layout and keep their layout.
         */
        ENFORCED
    }

    /**
     * Key of the auto-generated chapters in the markers map of the player response.
     * Chapters written by the creator use the key "DESCRIPTION_CHAPTERS".
     */
    private static final String AUTO_CHAPTERS_KEY = "AUTO_CHAPTERS";

    /**
     * Start of the Base64 entity key of the auto-generated chapters, which encodes
     * {@link #AUTO_CHAPTERS_KEY}. The full key is "Eg1BVVRPX0NIQVBURVJTIJICKAE%3D".
     */
    private static final String AUTO_CHAPTERS_ENTITY_KEY_PREFIX = "Eg1BVVRPX0NIQVBURVJT";

    /**
     * Field path of the badge of the metadata of a video: badge model, view model holder, badge view model.
     */
    private static final int BADGE_VIEW_MODEL_FIELD = 1147;
    private static final int[] BADGE_VIEW_MODEL_PATH = {194476615, 7, BADGE_VIEW_MODEL_FIELD};
    /**
     * Badge view model anywhere in an element of a single video.
     */
    private static final int[] ANY_BADGE_PATH = {BADGE_VIEW_MODEL_FIELD};
    private static final int BADGE_ICON_FIELD = 7;
    /**
     * Logging data of a badge, and its visual element type.
     */
    private static final int BADGE_LOGGING_FIELD = 4;
    private static final int BADGE_LOGGING_TYPE_FIELD = 2;
    /**
     * Visual element type of the 'Earns commission' badge of the metadata, which has no icon.
     */
    private static final long COMMISSION_BADGE_TYPE = 340493;

    /**
     * Field numbers of the view models of the buttons, in the protobuf of the elements.
     */
    private static final int BUTTON_VIEW_MODEL_FIELD = 461054335;
    /**
     * The field of the Join button in the view model of the channel bar below the player.
     */
    private static final int[] CHANNEL_BAR_JOIN_BUTTON_PATH = {1107, 23};
    private static final int SUBSCRIBE_BUTTON_VIEW_MODEL_FIELD = 518912898;

    /**
     * Field numbers of the chips in the channel filter bar element,
     * and of the fields of a chip: its id and its text.
     */
    private static final int[] CHANNEL_CHIP_PATH = {37117, 1, 2222};
    private static final int CHANNEL_CHIP_ID_FIELD = 1;
    private static final int CHANNEL_CHIP_TEXT_FIELD = 7;
    private static final int CHANNEL_CHIP_TEXT_MODEL_FIELD = 515398970;
    private static final int CHANNEL_CHIP_TEXT_LABEL_FIELD = 1;

    /**
     * Browse id of the community page of a channel, which shows only community posts.
     */
    private static final String COMMUNITY_PAGE_BROWSE_ID = "FEcommunity_page";

    private static final String COMMUNITY_POSTS_SHELF_IDENTIFIER = "post_shelf_slim.e";

    public static final int CONTAINER_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "time_bar_chapter_title_container");

    /**
     * Field of the metadata of the cards (lockup.e), whose rows have the parts shown below the title,
     * such as the channel in the first row, and the view count and the upload time in the second row.
     */
    private static final int CONTENT_METADATA_FIELD = 514549827;
    private static final int METADATA_ROW_FIELD = 1;
    private static final int METADATA_PART_FIELD = 1;
    private static final int METADATA_PART_TEXT_FIELD = 2;
    private static final int METADATA_PART_TEXT_CONTENT_FIELD = 1;
    /**
     * Icon shown before the text of a part, such as the play icon of the view count.
     */
    private static final int METADATA_PART_ICON_FIELD = 6;
    private static final int METADATA_PART_ICON_NAME_FIELD = 1;

    /**
     * Icon of the view count of the cards, such as 'yt_outline_experimental_play_black_24'.
     * The parts after it in its row are the upload time.
     */
    private static final String VIEW_COUNT_ICON = "_play_";

    /**
     * Field path of the label badges of the cards (lockup.e), of the videos of the classic layout
     * (video_lockup_with_attachment.e) and of the Shorts of the Shorts shelf, for the elements that RenderNext
     * draws, where the badge is not a part of its own that a filter can hide.
     * Metadata of a card, its row, badge of the row, badge view model, such as 'Auto-dubbed'.
     */
    private static final int METADATA_ROW_BADGE_FIELD = 2;
    private static final int[] CARD_METADATA_BADGE_PATH = {CONTENT_METADATA_FIELD, METADATA_ROW_FIELD,
            METADATA_ROW_BADGE_FIELD, BADGE_VIEW_MODEL_FIELD};
    /**
     * Bottom overlay of the thumbnail of a card, its badge, thumbnail badge view model,
     * such as 'Earns commission' and the duration of the video.
     */
    private static final int[] CARD_THUMBNAIL_BADGE_PATH = {1214, 4, 1128};
    /**
     * Short of the Shorts shelf (shorts_video_cell.e), its data, badge, badge view model, such as 'New'.
     */
    private static final int[] SHORTS_CELL_BADGE_PATH = {519005951, 17, 12, BADGE_VIEW_MODEL_FIELD};
    private static final String SHORTS_CELL_TEMPLATE = "shorts_video_cell.e";
    /**
     * Icon of the 'Earns commission' badge of the thumbnail.
     */
    private static final String COMMISSION_BADGE_ICON = "_bag_black";

    private static final byte[] EMPTY_BYTE_ARRAY = new byte[0];

    private static final FrameLayout.LayoutParams EMPTY_LAYOUT_PARAMS = new FrameLayout.LayoutParams(0, 0);
    private static final boolean HIDE_SHOW_MORE_BUTTON_ENABLED = Settings.HIDE_SHOW_MORE_BUTTON.get();

    private static final boolean HIDE_YOUTUBE_DOODLES_ENABLED = Settings.HIDE_YOUTUBE_DOODLES.get();

    /**
     * Spaces between the view count and the upload time of a feed subtitle with an icon.
     * The view count and the upload time have no two spaces in a row.
     */
    private static final String ICON_SUBTITLE_SEPARATOR = "  ";

    private static final int LOCKUP_CONTENT_TYPE_PLAYLIST = 2;
    /**
     * Playlist whose videos are the episodes of a podcast.
     */
    private static final int LOCKUP_CONTENT_TYPE_PODCAST = 9;
    /**
     * Playlist whose videos are the lessons of a course.
     */
    private static final int LOCKUP_CONTENT_TYPE_COURSE = 21;
    private static final int LOCKUP_CONTENT_TYPE_POST = 26;

    /**
     * Part of the name of the mix icon on the thumbnail of a card, such as "yt_outline_experimental_mix_black_24".
     */
    private static final String LOCKUP_MIX_ICON = "_mix_";

    /**
     * Parts of the names of the icons on the thumbnails of course, playlist and podcast cards,
     * such as "yt_fill_experimental_graduation_cap_black_24",
     * "yt_outline_experimental_playlist_black_24" and "yt_outline_experimental_podcast_black_24".
     */
    private static final String LOCKUP_COURSE_ICON = "_graduation_cap_";
    private static final String LOCKUP_PLAYLIST_ICON = "_playlist_";
    private static final String LOCKUP_PODCAST_ICON = "_podcast_";

    /**
     * Template of the cards of a newer layout, which have no url of the mix.
     */
    private static final String LOCKUP_TEMPLATE = "lockup.e";

    /**
     * Template of the videos of playlists, channels and the watch history.
     */
    private static final String GRID_VIDEO_TEMPLATE = "grid_video_wrapper.e";

    /**
     * Icon of the 'Members only' badge of the videos of channel memberships.
     */
    private static final String MEMBERS_ONLY_BADGE_ICON = "yt_fill_experimental_star_circle";

    /**
     * Icon of the 'Members only' badge in older app versions, such as 20.26.
     */
    private static final String MEMBERS_ONLY_BADGE_LEGACY_ICON = "yt_fill_memberships_black";

    private static final String HORIZONTAL_SHELF_TEMPLATE = "horizontal_shelf.e";

    /**
     * Field path of the header of a horizontal shelf: shelf model, its data, header.
     * The videos of the shelf are in another field of the data.
     */
    private static final int[] HORIZONTAL_SHELF_HEADER_PATH = {312131490, 20, 1};

    /**
     * ID of the 'Members only' chip of the channel filter bar.
     */
    private static final String MEMBERS_ONLY_CHIP_ID = "EhAKDgoD6gEACgcaBQoDggEA";

    /**
     * Browse ID prefix of the playlist of the members only videos of a channel ('VL' + 'UUMO').
     * The header of the 'Members-only videos' shelf of the channel home tab links to it.
     */
    private static final String MEMBERS_ONLY_PLAYLIST_BROWSE_ID_PREFIX = "VLUUMO";

    private static final String NOTIFICATIONS_MENU_PATH = "subscribe_menu_notifications.e";

    private static final String MIX_PLAYLIST_ID_PREFIX = "RD";

    private static final String FIRST_CONTAINER_PATH = "|CellType|ContainerType|";

    private static final String CHANNEL_CARD_TEMPLATE = "compact_channel.e";

    private static final int[] CHANNEL_CARD_BUTTON_PATH = {
            ElementTexts.Element.TYPE_FIELD_NUMBER,
            ElementTexts.ElementType.COMPONENTTYPE_FIELD_NUMBER,
            ElementTexts.ComponentType.MODEL_FIELD_NUMBER,
            ElementTexts.ElementModel.COMPACTCHANNELMODEL_FIELD_NUMBER,
            ElementTexts.CompactChannelModel.DATA_FIELD_NUMBER,
            ElementTexts.CompactChannelData.BUTTONS_FIELD_NUMBER
    };

    /**
     * Data of the buttons below a post, in the model of the post: the like and dislike buttons,
     * the share button, the comment button, and the field that turns on the grouped layout.
     * The model is an extension field, which differs between the types of post, such as the images, text,
     * polls and videos.
     */
    private static final int[] POST_BUTTONS_PATH = {1, 1, 5};
    /**
     * Lowest field number of the extension fields, such as the models of the posts.
     */
    private static final int POST_MODEL_MIN_FIELD = 1 << 20;
    private static final int POST_LIKE_DISLIKE_BUTTONS_FIELD = 1;
    private static final int POST_SHARE_BUTTON_FIELD = 2;
    private static final int POST_COMMENT_BUTTON_FIELD = 3;
    private static final int POST_GROUPED_LAYOUT_FIELD = 7;
    /**
     * The grouped layout field set to 1 (field 7, varint).
     */
    private static final byte[] POST_GROUPED_LAYOUT_BYTES = {0x38, 0x01};

    /**
     * Command of the comment button, which opens the comments panel of the post,
     * at the same path below the data of the buttons in every layout of the posts.
     */
    private static final String POST_COMMENTS_COMMAND_PREFIX = "post-comments-";
    private static final int[] POST_COMMENTS_COMMAND_PATH = {3, 1, 169495254, 138681778, 10, 3};

    private static final String POST_DETAIL_BROWSE_ID = "FEpost_detail";

    /**
     * Delimiters between the sections of a feed subtitle.
     */
    private static final String[] SUBTITLE_DELIMITERS = {" · ", " • "};

    /**
     * Text of the buffer of the AI summary card, which is one of the expandable cards.
     */
    private static final String SUMMARY_CARD_FEEDBACK = "PAfeedback_genai";

    /**
     * Template of the videos of the classic layout, such as the videos of the search results.
     */
    private static final String VIDEO_LOCKUP_TEMPLATE = "video_lockup_with_attachment.e";

    /**
     * Templates of the feed, channel page and related videos. The feed cards of the newer layout are lockups,
     * the videos of the channel tabs are compact videos, and the videos of the shelves of
     * the channel home tab are grid videos.
     */
    private static final String[] MEMBERS_ONLY_VIDEO_TEMPLATES = {
            "compact_video.e",
            GRID_VIDEO_TEMPLATE,
            LOCKUP_TEMPLATE,
            "lockup_css.e", // Feed cards of a newer A/B test.
            VIDEO_LOCKUP_TEMPLATE
    };

    /**
     * Path of the metadata of a video of a channel page, such as "1M · 2d ago".
     */
    private static final String VIDEO_METADATA_CONTENT_PATH = "|metadata_content.e";

    /**
     * Template of the title of the watch page, with the line below it,
     * such as "@channel  1.2M views  30K likes  3d ago  ...more".
     */
    static final String VIDEO_METADATA_TEMPLATE = "video_metadata.e";
    static final int VIDEO_METADATA_SUBTITLE_FIELD = 1017;
    /**
     * View count of the line: the key of the count that the app updates, such as the viewers of a live stream,
     * the text, the length of the text, and the content description.
     */
    private static final int[] SUBTITLE_VIEW_COUNT_FIELDS = {2, 3, 5, 23};
    /**
     * Like count of the line for each like state. It is only shown with the text of every state.
     */
    static final int[] SUBTITLE_LIKE_COUNT_FIELDS = {32, 33, 34};
    /**
     * Date of the line, the length of its text, and the key of the date that the app updates.
     */
    private static final int SUBTITLE_DATE_FIELD = 4;
    private static final int SUBTITLE_DATE_TEXT_FIELD = 1;
    private static final int SUBTITLE_DATE_LENGTH_FIELD = 6;
    private static final int SUBTITLE_DATE_KEY_FIELD = 21;
    /**
     * Space between the parts of the line.
     */
    private static final String SUBTITLE_SEPARATOR = "  ";

    /**
     * Template of the title and the like count, view count and date at the top of the description.
     */
    private static final String DESCRIPTION_HEADER_TEMPLATE = "video_description_header.e";
    /**
     * View count in the list of counts at the top of the description. Old app versions get it as another message.
     */
    private static final int[] VIEW_COUNT_FACTOID_FIELDS = {2425, 357814204};

    /**
     * Field of the model of the videos of the classic layout (video_lockup_with_attachment.e), and its fields
     * of the expandable card of the video, such as its chapters: the card, and the identifier of the card.
     * A video with the identifier and no card shows an empty card.
     */
    private static final int VIDEO_MODEL_FIELD = 232954548;
    private static final int VIDEO_EXPANDABLE_CARD_FIELD = 33;
    private static final int VIDEO_EXPANDABLE_CARD_ID_FIELD = 34;

    /**
     * Data of the buttons below a post of the wide layout (post_base_wrapper_slim), such as on tablets:
     * the like and dislike buttons, and the fields that show the comment and the share buttons.
     */
    private static final int[] WIDE_POST_BUTTONS_PATH = {263835042, 4, 1, 3};
    private static final int WIDE_POST_LIKE_BUTTON_FIELD = 7;
    private static final int WIDE_POST_DISLIKE_BUTTON_FIELD = 8;
    private static final int WIDE_POST_SHOW_COMMENT_BUTTON_FIELD = 9;
    private static final int WIDE_POST_SHOW_SHARE_BUTTON_FIELD = 10;

    private static final List<String> accountMenuFilterStrings = Utils.getFilterStrings(Settings.HIDE_ACCOUNT_MENU_FILTER_STRINGS);
    private static final DiscoveredNames accountMenuNames = new DiscoveredNames(Settings.HIDE_ACCOUNT_MENU_FILTER_STRINGS_DISCOVERED);
    private static final int[] accountTopItemDepths = new int[]{3, 2}; // Start from the highest depth to avoid hiding the wrong parent first
    private static final int[] accountBottomItemModernDepths = new int[]{4, 3}; // Start from the highest depth to avoid hiding the wrong parent first
    private static final int[] accountBottomItemLegacyDepths = new int[]{3, 2}; // Start from the highest depth to avoid hiding the wrong parent first

    /**
     * Browse id of the page that is shown, or empty for the search feed.
     * Also used by {@link HorizontalShelvesFilter}.
     */
    static volatile String browseId = "";

    /**
     * The ShowMoreButton should not always be hidden.
     * According to the preference summary, only the ShowMoreButton in search results is hidden.
     * Since the ShowMoreButton should be visible on other pages, such as channels,
     * the original values of the Views are saved in fields.
     */
    private static FrameLayout.LayoutParams cachedLayoutParams;
    private static int cachedButtonContainerMinimumHeight = -1;
    private static int cachedPlaceHolderMinimumHeight = -1;
    private static int cachedRootViewMinimumHeight = -1;

    private static final ByteArrayFilterGroup channelChipBarBuffer = new ByteArrayFilterGroup(
            null,
            "channels_chip_bar.e"
    );

    private static final List<String> channelTabFilterStrings = Utils.getFilterStrings(Settings.HIDE_CHANNEL_TAB_FILTER_STRINGS);
    private static final DiscoveredNames channelTabNames = new DiscoveredNames(Settings.HIDE_CHANNEL_TAB_FILTER_STRINGS_DISCOVERED);

    @Nullable
    private static List<?> channelTabs;

    private static final List<String> flyoutMenuFilterStrings = Utils.getFilterStrings(Settings.HIDE_FEED_FLYOUT_MENU_FILTER_STRINGS);

    /**
     * Ids of the items added to the toolbar menu being built. Only used on the main thread.
     */
    private static final List<Integer> toolbarMenuItemIds = new ArrayList<>();

    private static final DiscoveredNames flyoutMenuNames = new DiscoveredNames(Settings.HIDE_FEED_FLYOUT_MENU_FILTER_STRINGS_DISCOVERED);

    /**
     * If the spacers between the channel page header buttons are hidden with the subscribe button.
     */
    private static volatile boolean hideChannelProfileHeaderSpacers;

    private static final ByteArrayFilterGroup membersOnlyChipIdBuffer = new ByteArrayFilterGroup(
            null,
            MEMBERS_ONLY_CHIP_ID
    );

    private static final ByteArrayFilterGroup membersOnlyVideoBuffer = new ByteArrayFilterGroup(
            null,
            MEMBERS_ONLY_BADGE_ICON,
            MEMBERS_ONLY_BADGE_LEGACY_ICON
    );

    private static final ByteArrayFilterGroup mixPlaylistsBuffersExceptions = new ByteArrayFilterGroup(
            null,
            "cell_description_body",
            "channel_profile"
    );

    private static final ByteArrayFilterGroup mixPlaylistUrlBuffer = new ByteArrayFilterGroup(
            null,
            "?list=RD",
            "&list=RD"
    );

    @Nullable
    private static List<?> originalChannelTabs;

    private static final ByteArrayFilterGroup pageHeaderBuffer = new ByteArrayFilterGroup(
            null,
            "page_header.e"
    );

    /**
     * Protobuf key of the AttributionViewModel extension (522729680), the links preview of a page header.
     * Only the headers with links have it. The urls of the links are not used to find the links,
     * as the links to YouTube itself have no redirect url.
     */
    private static final ByteArrayFilterGroup pageHeaderLinksPreviewBuffer = new ByteArrayFilterGroup(
            null,
            new byte[]{(byte) 0x82, (byte) 0x8D, (byte) 0x87, (byte) 0xCA, 0x0F}
    );

    /**
     * Id of the Join button of a channel, also below the player.
     */
    private static final String JOIN_BUTTON_ID = "sponsor_button";

    private static final ByteArrayFilterGroup watchPageJoinButtonBuffer = new ByteArrayFilterGroup(
            Settings.HIDE_JOIN_MEMBERSHIP_BUTTON,
            JOIN_BUTTON_ID
    );

    private static final ByteTrieSearch joinButtonSearch = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes(JOIN_BUTTON_ID)
    );

    private static final ByteArrayFilterGroup subscriptionsSectionHeaderBuffer = new ByteArrayFilterGroup(
            null,
            "subscriptions_section_header.e"
    );

    /**
     * Ids of the page header buttons: the accessibility ids (such as 'id.sponsor_button'),
     * or the browse id of the Premium page.
     */
    private static final StringFilterGroup[] pageHeaderButtonIds = {
            new StringFilterGroup(
                    Settings.HIDE_GET_PREMIUM_BUTTON,
                    "SPunlimited"
            ),
            new StringFilterGroup(
                    Settings.HIDE_COMMUNITY_BUTTON,
                    "header_community_button"
            ),
            new StringFilterGroup(
                    Settings.HIDE_JOIN_BUTTON,
                    JOIN_BUTTON_ID
            ),
            new StringFilterGroup(
                    Settings.HIDE_STORE_BUTTON,
                    "header_store_button"
            )
    };
    private static final ByteArrayFilterGroupList pageHeaderButtonIdsBufferGroupList = new ByteArrayFilterGroupList();

    /**
     * Ids of the buttons of the Subscriptions section header, shown when a channel of the
     * subscribed channels bar is selected. 'Visit channel' is found by its channel id.
     */
    private static final StringFilterGroup[] subscriptionsHeaderButtonIds = {
            new StringFilterGroup(
                    Settings.HIDE_VISIT_COMMUNITY_BUTTON,
                    COMMUNITY_PAGE_BROWSE_ID
            )
    };

    static {
        for (StringFilterGroup buttonId : pageHeaderButtonIds) {
            pageHeaderButtonIdsBufferGroupList.addAll(
                    new ByteArrayFilterGroup(buttonId.setting, buttonId.filters[0].toString())
            );
        }
    }

    /**
     * The root templates of the posts, which differ between accounts and screen sizes,
     * and the command of the comment button, which every layout of the posts has.
     */
    private static final ByteArrayFilterGroup postBuffer = new ByteArrayFilterGroup(
            null,
            "_post_root",
            "_post_responsive_root",
            "post_base_wrapper",
            "post_shelf_slim.e",
            POST_COMMENTS_COMMAND_PREFIX
    );

    private static final AtomicInteger singleItemInformationPanelIndex = new AtomicInteger(-1);

    /**
     * The app ends its tap and hold as soon as the finger moves, before the drag shows the player
     * controls and their gradient. The grace keeps the gradient hidden while the drag goes on.
     * It is measured from the hold end, so a drag cannot hide the gradient longer than this, even
     * if it keeps sending move events.
     */
    private static final long TAP_AND_HOLD_GRADIENT_MAX_NANOS = 10_000_000_000L;
    /**
     * Longest gap between two panel drag events that is still the same drag. A real finger can
     * pause between move events, so this is far above the measured cadence (touch events every
     * 16 ms, drag events measured up to 42 ms apart). This gap check is also what ends the grace:
     * once the drag events stop, the next one no longer hides the gradient.
     */
    private static final long TAP_AND_HOLD_DRAG_GAP_NANOS = 300_000_000L;

    /**
     * Touch and playback speed callbacks all run on the main thread.
     */
    private static boolean tapAndHoldActive;
    /**
     * If the gradient stays hidden while the drag that follows a tap and hold is still running.
     */
    private static boolean tapAndHoldGradientGrace;
    private static long tapAndHoldEndNanos;
    private static long lastPanelDragNanos;

    private final StringTrieSearch exceptions = new StringTrieSearch();

    private final StringFilterGroup channelFilterBar;
    private final StringFilterGroup channelHandle;
    private final StringFilterGroup channelPageHeader;
    private final StringFilterGroup channelProfileSubscribeButton;
    private final ByteArrayFilterGroup channelProfileSubscribeButtonBuffer;
    private final ByteArrayFilterGroup buttonComponentBuffer;
    private final StringFilterGroup chipBar;
    private final StringFilterGroup communityPosts;
    private final StringFilterGroup communityPostsNew;
    private final ByteArrayFilterGroup communityPostsNewBuffer;
    private final StringFilterGroup communityPostsShelf;
    private final ByteArrayFilterGroup communityPostsShelfBuffer;
    private final StringFilterGroup compactChannel;
    private final StringFilterGroup compactChannelBarInner;
    private final StringFilterGroup compactChannelBarInnerButton;
    private final ByteArrayFilterGroup joinMembershipButton;
    private final StringFilterGroup compactChannelMusicBanner;
    private final ByteArrayFilterGroup youtubeMusicChannelLink;
    private final StringFilterGroup expandableMetadata;
    private final ByteArrayFilterGroup summaryCardBuffer;
    private final StringFilterGroup exploreTopicsShelf;
    private final StringFilterGroup libraryItem;
    private final ByteArrayFilterGroupList libraryItemGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup linearLayout;
    private final ByteArrayFilterGroupList linearLayoutGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup liveStream;
    private final ByteArrayFilterGroup liveStreamBuffer;
    private final StringFilterGroup membersOnlyShelfHeader;
    private final ByteArrayFilterGroup membersOnlyShelfHeaderBuffer;
    private final StringFilterGroup membersOnlyVideo;
    private final StringFilterGroup notificationsMenuHeader;
    private final ByteArrayFilterGroup notificationsMenuHeaderBuffer;
    private final ByteArrayFilterGroup notificationsMenuRowBuffer;
    private final StringFilterGroup notifyMe;
    private final StringFilterGroup playables;
    private final StringFilterGroup searchFriction;
    private final StringFilterGroup shortsLabels;
    private final StringFilterGroup singleItemInformationPanel;
    private final StringFilterGroup postDislikeButton;
    private final StringFilterGroup postsShelf;
    private final StringFilterGroup subscribedChannelsBar;
    private final StringFilterGroup subscribedChannelsBarName;
    private final StringFilterGroup surveys;
    private final StringFilterGroup thumbnailOverlayBadge;
    private final ByteArrayFilterGroup thumbnailCommissionBadgeBuffer;
    private final StringFilterGroup videoLabels;
    private final ByteArrayFilterGroup videoLabelsBuffer;
    private final ByteArrayFilterGroup badgeThemeBuffer;
    private final ByteArrayFilterGroup videoLabelFillIconBuffer;
    private final ByteArrayFilterGroup videoLabelOutlineIconBuffer;
    private final ByteArrayFilterGroup membersOnlyBadgeIconBuffer;
    private final StringFilterGroup videoMetadataLabels;
    private final StringFilterGroup videoRecommendationLabels;
    private final StringFilterGroup videoSubtitleBadge;
    private final ByteArrayFilterGroup videoSubtitleAiLabelBuffer;

    public LayoutComponentsFilter() {
        exceptions.addPatterns(
                "comment_thread", // Whitelist comments
                "|comment.", // Whitelist comment replies
                "library_recent_shelf"
        );

        // Identifiers.

        var cellDivider = new StringFilterGroup(
                Settings.HIDE_COMPACT_BANNER,
                // Empty padding and a relic from very old YT versions.
                // Not related to compact banner but included here to avoid adding another setting.
                "cell_divider"
        );

        exploreTopicsShelf = new StringFilterGroup(
                Settings.HIDE_HORIZONTAL_SHELVES,
                "chips_shelf"
        );

        // Built-in items of the 'You' tab, such as 'Downloads'. They are lockups, so the bottom menu
        // filter can't match their names. The settings are checked by the buffer groups.
        libraryItem = new StringFilterGroup(
                null,
                "video_lockup_with_attachment.e"
        );

        // The titles are localized, so the items are found by their thumbnail, icon, playlist or page.
        // Newer layouts of the 'You' tab show a thumbnail instead of the icon.
        libraryItemGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_ACCOUNT_MENU_BADGES,
                        "/youtube/app_shell/badges_thumbnail",
                        "FEtrophies"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_ACCOUNT_MENU_DOWNLOADS,
                        "yt_outline_download_black",
                        "yt_outline_experimental_download_black",
                        "/youtube/app_shell/download_background"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_ACCOUNT_MENU_LIKED_VIDEOS,
                        "/youtube/app_shell/thumb_up_background",
                        "/playlist?list=LL"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_ACCOUNT_MENU_WATCH_LATER,
                        "/youtube/app_shell/clock_background",
                        "/playlist?list=WL"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_ACCOUNT_MENU_YOUR_VIDEOS,
                        "FEOAD",
                        "yt_outline_experimental_video_black_248"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYABLES,
                        "FEmini_apps_saved",
                        "yt_outline_experimental_playables_black_248"
                )
        );

        // The 'Invite others to message' card of the Messages section shown at the top of
        // the Notifications tab, wrapped in a linear layout and identified by a unique,
        // language independent buffer string.
        //
        // The 'Messages' shelf header above the card is deliberately not hidden: every
        // section header of the Notifications tab ('Messages', 'Notifications', 'Today',
        // 'This week', 'Older') uses the exact same identifier and an otherwise byte
        // identical buffer, and the title is localized by the server without an app string
        // resource, so there is no language independent way to match it.
        linearLayout = new StringFilterGroup(
                null,
                "linear_layout.e"
        );

        linearLayoutGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_INVITE_TO_MESSAGE_CARD,
                        "connections_inbox_zero_state"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_UNAVAILABLE_VIDEOS_HIDDEN_BANNER,
                        "basic_content"
                )
        );

        var liveChatReplay = new StringFilterGroup(
                Settings.HIDE_LIVE_CHAT_REPLAY_BUTTON,
                "live_chat_ep_entrypoint.e"
        );

        // Feed and search result items.
        liveStream = new StringFilterGroup(
                Settings.HIDE_LIVE_STREAMS,
                "video_lockup_with_attachment.e"
        );

        // Icon of the 'LIVE' thumbnail badge. Only videos that are live now have it,
        // past streams ('Streamed 2 months ago') do not.
        liveStreamBuffer = new ByteArrayFilterGroup(
                null,
                "yt_outline_live_black",
                "yt_outline_experimental_live_black"
        );

        membersOnlyVideo = new StringFilterGroup(
                Settings.HIDE_MEMBERS_ONLY_VIDEOS,
                MEMBERS_ONLY_VIDEO_TEMPLATES
        );

        // Header of the 'Members-only videos' shelf of the channel home tab.
        membersOnlyShelfHeader = new StringFilterGroup(
                Settings.HIDE_MEMBERS_ONLY_VIDEOS,
                "shelf_header.e"
        );

        membersOnlyShelfHeaderBuffer = new ByteArrayFilterGroup(
                null,
                MEMBERS_ONLY_PLAYLIST_BROWSE_ID_PREFIX
        );

        var privacyPolicyToS = new StringFilterGroup(
                Settings.HIDE_ACCOUNT_MENU_PRIVACY_TOS_FOOTER,
                "privacy_tos_cell.e"
        );

        // The hint shown in the player during seek gestures. The identifier is versioned.
        var seekEduOverlay = new StringFilterGroup(
                Settings.HIDE_PLAYER_GESTURE_HINTS,
                "seek_edu_overlay"
        );

        addIdentifierCallbacks(
                cellDivider,
                exploreTopicsShelf,
                libraryItem,
                linearLayout,
                liveChatReplay,
                liveStream,
                membersOnlyShelfHeader,
                membersOnlyVideo,
                privacyPolicyToS,
                seekEduOverlay
        );

        // Paths.

        var artistCard = new StringFilterGroup(
                Settings.HIDE_ARTIST_CARDS,
                "official_card"
        );

        // The player audio track button does the exact same function as the audio track flyout menu option.
        // Previously this was a setting to show/hide the player button.
        // But it was decided it's simpler to always hide this button because:
        // - the button is rare
        // - always hiding makes the Morphe settings simpler and easier to understand
        // - nobody is going to notice the redundant button is always hidden
        var audioTrackButton = new StringFilterGroup(
                null,
                "multi_feed_icon_button"
        );

        channelFilterBar = new StringFilterGroup(
                null,
                "channels_chip_bar.e"
        );

        channelHandle = new StringFilterGroup(
                Settings.HIDE_HANDLE,
                "content_metadata.e"
        );

        var channelLinksPreview = new StringFilterGroup(
                Settings.HIDE_LINKS_PREVIEW,
                "attribution.e"
        );

        channelPageHeader = new StringFilterGroup(
                Settings.HIDE_LINKS_PREVIEW,
                "page_header.e"
        );

        var channelMembersShelf = new StringFilterGroup(
                Settings.HIDE_MEMBERS_SHELF,
                "member_recognition_shelf"
        );

        channelProfileSubscribeButton = new StringFilterGroup(
                Settings.HIDE_SUBSCRIBE_BUTTON_IN_CHANNEL_PAGE,
                "channel_action_buttons_phone.e"
        );
        channelProfileSubscribeButtonBuffer = new ByteArrayFilterGroup(
                null,
                "subscribe_button.e"
        );
        buttonComponentBuffer = new ByteArrayFilterGroup(
                null,
                "button.e"
        );

        var channelWatermark = new StringFilterGroup(
                Settings.HIDE_CHANNEL_WATERMARK,
                "featured_channel_watermark_overlay"
        );

        chipBar = new StringFilterGroup(
                Settings.HIDE_FILTER_BAR_IN_HISTORY,
                "chip_bar"
        );

        communityPosts = new StringFilterGroup(
                null,
                "images_post_responsive_root.e",
                "images_post_root.e",
                "images_post_root_slim.e",
                "images_post_slim.e", // may be obsolete and no longer needed.
                "options_post_responsive_root.e",
                "options_post_root.e",
                "poll_post_responsive_root.e",
                "poll_post_root.e",
                "post_base_wrapper", // may be obsolete and no longer needed.
                "post_base_wrapper_slim.e",
                COMMUNITY_POSTS_SHELF_IDENTIFIER,
                "shared_post_responsive_root.e",
                "shared_post_root.e",
                "text_post_responsive_root.e",
                "text_post_root.e",
                "text_post_root_slim.e",
                "videos_post_responsive_root.e",
                "videos_post_root.e"
        );

        communityPostsNew = new StringFilterGroup(
                null,
                "lockup.e"
        );

        communityPostsNewBuffer = new ByteArrayFilterGroup(
                null,
                "FEpost_home",
                "post_poll_attachment"
        );

        // Shelf of the latest posts of a channel in the search results, such as "Latest posts from ...",
        // and shelf of posts in the Subscriptions tab.
        communityPostsShelf = new StringFilterGroup(
                null,
                "horizontal_shelf.e"
        );

        communityPostsShelfBuffer = new ByteArrayFilterGroup(
                null,
                "post_base_wrapper_slim.e"
        );

        var compactBanner = new StringFilterGroup(
                Settings.HIDE_COMPACT_BANNER,
                "compact_banner"
        );

        compactChannel = new StringFilterGroup(
                Settings.HIDE_CHANNEL_BUTTONS,
                "compact_channel.e"
        );

        var compactChannelBar = new StringFilterGroup(
                Settings.HIDE_CHANNEL_BAR,
                "compact_channel_bar"
        );

        compactChannelBarInner = new StringFilterGroup(
                Settings.HIDE_JOIN_MEMBERSHIP_BUTTON,
                "compact_channel_bar_inner",
                "video_description_header"
        );

        compactChannelBarInnerButton = new StringFilterGroup(
                null,
                "|button.e"
        );

        joinMembershipButton = new ByteArrayFilterGroup(
                null,
                "sponsorships"
        );

        // With some device layouts, such as Automotive, the YouTube Music button of a channel
        // in the search results is a banner below the channel instead of a button of the channel.
        compactChannelMusicBanner = new StringFilterGroup(
                Settings.HIDE_CHANNEL_BUTTONS,
                "button_banner.e"
        );

        youtubeMusicChannelLink = new ByteArrayFilterGroup(
                null,
                "vnd.youtube.music://music.youtube.com/channel/"
        );

        var crowdfundingBox = new StringFilterGroup(
                Settings.HIDE_CROWDFUNDING_BOX,
                "donation_shelf"
        );

        var emergencyBox = new StringFilterGroup(
                Settings.HIDE_EMERGENCY_BOX,
                "emergency_onebox"
        );

        expandableMetadata = new StringFilterGroup(
                null,
                "expandable_metadata",
                "inline_expander"
        );

        summaryCardBuffer = new ByteArrayFilterGroup(
                null,
                SUMMARY_CARD_FEEDBACK
        );

        var imageShelf = new StringFilterGroup(
                Settings.HIDE_IMAGE_SHELF,
                "image_shelf"
        );

        var infoPanel = new StringFilterGroup(
                Settings.HIDE_INFO_PANELS,
                "publisher_transparency_panel"
        );

        var medicalPanel = new StringFilterGroup(
                Settings.HIDE_MEDICAL_PANELS,
                "medical_panel"
        );

        notificationsMenuHeader = new StringFilterGroup(
                Settings.HIDE_NOTIFICATIONS_MENU_HEADER,
                "|ContainerType|ContainerType|"
        );

        notificationsMenuHeaderBuffer = new ByteArrayFilterGroup(
                null,
                "/youtube/answer/" // https://support.google.com/youtube/answer/
        );

        // Name of the element of a row or a divider, which the containers of the rows have in their buffer.
        notificationsMenuRowBuffer = new ByteArrayFilterGroup(
                null,
                ".e"
        );

        notifyMe = new StringFilterGroup(
                Settings.HIDE_NOTIFY_ME_BUTTON,
                "set_reminder_button"
        );

        playables = new StringFilterGroup(
                Settings.HIDE_PLAYABLES,
                "horizontal_gaming_shelf.e",
                "mini_game_card.e"
        );

        // The preview of the comments is loaded separately and added to the post, so it's hidden by its component.
        var postCommentsPreview = new StringFilterGroup(
                Settings.HIDE_POST_COMMENTS_PREVIEW,
                "post_comments_carousel.e"
        );

        // The like and dislike buttons share their data, so the dislike button alone is hidden by its component.
        postDislikeButton = new StringFilterGroup(
                null,
                "post_dislike_button.e"
        );

        postsShelf = new StringFilterGroup(
                Settings.HIDE_POSTS_SHELF,
                "post_shelf"
        );

        searchFriction = new StringFilterGroup(
                Settings.HIDE_INFO_PANELS,
                "search_friction"
        );

        // Labels such as 'New' and 'Earns commission' on the Shorts cards of the shelves and grids.
        shortsLabels = new StringFilterGroup(
                Settings.HIDE_VIDEO_LABELS,
                "shorts_lockup.e"
        );

        singleItemInformationPanel = new StringFilterGroup(
                Settings.HIDE_INFO_PANELS,
                "single_item_information_panel"
        );

        subscribedChannelsBar = new StringFilterGroup(
                null,
                "subscriptions_channel_bar"
        );

        // The name under each channel avatar of the bar is the only text of the channel.
        subscribedChannelsBarName = new StringFilterGroup(
                null,
                "subscriptions_channel_bar_channel.e"
        );

        var subscribersCommunityGuidelines = new StringFilterGroup(
                Settings.HIDE_SUBSCRIBERS_COMMUNITY_GUIDELINES,
                "sponsorships_comments_upsell"
        );

        var subscriptionsChipBar = new StringFilterGroup(
                Settings.HIDE_FILTER_BAR_IN_FEED,
                "subscriptions_chip_bar"
        );

        surveys = new StringFilterGroup(
                Settings.HIDE_SURVEYS,
                "in_feed_survey",
                "slimline_survey",
                "feed_nudge",
                "in_short_survey"
        );

        thumbnailOverlayBadge = new StringFilterGroup(
                Settings.HIDE_VIDEO_LABELS,
                "thumbnail_badge.e"
        );

        thumbnailCommissionBadgeBuffer = new ByteArrayFilterGroup(
                null,
                "yt_outline_experimental_bag_black",
                "yt_outline_bag_black"
        );

        videoLabels = new StringFilterGroup(
                Settings.HIDE_VIDEO_LABELS,
                "|ContainerType|ContainerType|ContainerType|ContainerType|"
        );

        videoLabelsBuffer = new ByteArrayFilterGroup(
                null,
                "badge.e"
        );

        // The text and the icon of a badge are before its theme. In the search results, a list of
        // icons used by the whole video card follows, which is not the icon of the badge.
        badgeThemeBuffer = new ByteArrayFilterGroup(
                null,
                "theme|"
        );

        // Labels such as 'Auto-dubbed' and 'Hyped' have an icon. The texts are localized, so the badges
        // are told apart by their icons. Badges without an icon, such as 'Featured', are not labels,
        // except 'Earns commission'.
        // Each prefix is a separate group, as a group only returns the index of its first matched prefix.
        videoLabelFillIconBuffer = new ByteArrayFilterGroup(
                null,
                "yt_fill_"
        );

        videoLabelOutlineIconBuffer = new ByteArrayFilterGroup(
                null,
                "yt_outline_"
        );

        // 'Members only' badge of the videos of channel memberships.
        membersOnlyBadgeIconBuffer = new ByteArrayFilterGroup(
                null,
                MEMBERS_ONLY_BADGE_ICON
        );

        // Labels such as 'Auto-dubbed' or 'Hyped' in the metadata of the feed cards of a newer A/B test,
        // and in the metadata of the videos of playlists, channels, the watch history and the 'You' tab.
        videoMetadataLabels = new StringFilterGroup(
                Settings.HIDE_VIDEO_LABELS,
                "content_metadata.e",
                "metadata_content.e"
        );

        videoRecommendationLabels = new StringFilterGroup(
                Settings.HIDE_VIDEO_LABELS,
                "endorsement_header_footer.e"
        );

        videoSubtitleBadge = new StringFilterGroup(
                Settings.SANITIZE_VIDEO_SUBTITLE,
                "video_subtitle.e"
        );

        videoSubtitleAiLabelBuffer = new ByteArrayFilterGroup(
                null,
                "yt_outline_experimental_info_circle",
                "yt_outline_info_circle"
        );

        var videoThumbnail = new StringFilterGroup(
                Settings.HIDE_VIDEO_THUMBNAIL,
                "video_lockup_thumbnail.e"
        );

        var videoTitle = new StringFilterGroup(
                Settings.HIDE_VIDEO_TITLE,
                "player_overlay_video_heading.e"
        );

        var webLinkPanel = new StringFilterGroup(
                Settings.HIDE_WEB_SEARCH_RESULTS,
                "web_link_panel",
                "web_result_panel"
        );

        addPathCallbacks(
                artistCard,
                audioTrackButton,
                channelFilterBar,
                channelHandle,
                channelLinksPreview,
                channelMembersShelf,
                channelPageHeader,
                channelProfileSubscribeButton,
                channelWatermark,
                chipBar,
                communityPosts,
                communityPostsNew,
                communityPostsShelf,
                compactBanner,
                compactChannel,
                compactChannelBar,
                compactChannelBarInner,
                compactChannelMusicBanner,
                crowdfundingBox,
                emergencyBox,
                expandableMetadata,
                imageShelf,
                infoPanel,
                medicalPanel,
                notificationsMenuHeader,
                notifyMe,
                playables,
                postCommentsPreview,
                postDislikeButton,
                postsShelf,
                searchFriction,
                shortsLabels,
                singleItemInformationPanel,
                subscribedChannelsBar,
                subscribedChannelsBarName,
                subscribersCommunityGuidelines,
                subscriptionsChipBar,
                surveys,
                thumbnailOverlayBadge,
                videoLabels,
                videoMetadataLabels,
                videoRecommendationLabels,
                videoSubtitleBadge,
                videoThumbnail,
                videoTitle,
                webLinkPanel
        );
    }

    /**
     * The subscribe button can't be removed from the data of the page header like the other buttons,
     * as the header keeps its space. Hide the button and the container that wraps it instead.
     *
     * @param path         Path of an element of the channel page header action buttons.
     * @param buffer       Buffer of the element.
     * @param asciiStrings Texts of the buffer.
     */
    private boolean isChannelProfileSubscribeButtonHidden(CharSequence path, byte[] buffer,
                                                          BufferAsciiStrings asciiStrings) {
        if (!buttonComponentBuffer.check(buffer).isFiltered()) {
            // The spacers between the buttons are the elements without texts outside the buttons.
            return hideChannelProfileHeaderSpacers
                    && !Utils.contains(path, "button.e")
                    && asciiStrings.getStrings().isEmpty();
        }

        return isSingleButton(buffer) && channelProfileSubscribeButtonBuffer.check(buffer).isFiltered();
    }

    private static boolean isCommunityPostHidden(ContextInterface contextInterface) {
        if (isCommunityPostPage()) {
            return false;
        }
        final boolean homeFeedOrRelatedVideo = contextInterface.isHomeFeedOrRelatedVideo();
        if (homeFeedOrRelatedVideo || contextInterface.isSubscriptionOrLibrary()) {
            // The context is of the Home feed also in the Subscriptions tab at the top of Home,
            // and in the Home tab of a channel, so check the page that is shown or is behind the player.
            final WatchedVideoFilter.Screen screen = WatchedVideoFilter.getCurrentPage(contextInterface);
            if (screen == WatchedVideoFilter.Screen.CHANNEL) {
                return Settings.HIDE_COMMUNITY_POSTS_CHANNEL.get();
            }
            return homeFeedOrRelatedVideo && screen != WatchedVideoFilter.Screen.SUBSCRIPTIONS
                    ? Settings.HIDE_COMMUNITY_POSTS_HOME.get()
                    : Settings.HIDE_COMMUNITY_POSTS_SUBSCRIPTIONS.get();
        }

        // The Home tab of a channel has a shelf of posts. The posts of the Posts tab are not in a shelf,
        // and stay visible as the tab has nothing else to show.
        return Settings.HIDE_COMMUNITY_POSTS_CHANNEL.get() && isChannelPage()
                && Utils.startsWith(contextInterface.patch_getIdentifier(), COMMUNITY_POSTS_SHELF_IDENTIFIER);
    }

    /**
     * Only some posts of the card layout have the endpoint of the posts feed or the attachment of a poll,
     * and the others, such as the posts with images, are found by the content type of the card.
     *
     * @param buffer Buffer of the root of a card (lockup.e).
     */
    private boolean isCommunityPostCard(byte[] buffer) {
        if (communityPostsNewBuffer.check(buffer).isFiltered()) {
            return true;
        }

        try {
            // The root of a card that Litho draws has the model in the elements inside it.
            ElementTexts.ElementModel model = KeywordContentFilter.findModel(ElementTexts.Element.parseFrom(buffer));
            return model != null && model.getYoutubeModel().getViewModel().getLockupViewModel()
                    .getContentType() == LOCKUP_CONTENT_TYPE_POST;
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "isCommunityPostCard failure", ex);
            return false;
        }
    }

    /**
     * The browse id stays the one of the channel while the watch page covers it,
     * and the related videos below the player are not part of the channel.
     */
    private static boolean isChannelPage() {
        return ChannelIds.isChannelId(browseId)
                && !PlayerType.getCurrent().isMaximizedOrFullscreen();
    }

    /**
     * YouTube now also shows community posts on a dedicated community page for channels,
     * and hiding its posts prevents any posts from loading (the page shows a loading
     * spinner forever) (<a href="https://github.com/MorpheApp/morphe-patches/issues/4101">...</a>).
     * The page is found by its browse id, as the back button it is navigated with is also
     * visible on other pages, such as the search results, and on the page below the watch page.
     * The watch page, with its related videos, comments and other panels, covers the page
     * below it, also when the video is opened from the community page
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/4170">...</a>).
     *
     * @return If the community page of a channel or the page of a post is shown,
     *         where posts must not be hidden.
     */
    static boolean isCommunityPostPage() {
        return (COMMUNITY_PAGE_BROWSE_ID.equals(browseId) || POST_DETAIL_BROWSE_ID.equals(browseId))
                && !PlayerType.getCurrent().isMaximizedOrFullscreen();
    }

    /**
     * @return If the group matches between the start of a badge and its theme.
     */
    private static boolean isInBadge(ByteArrayFilterGroup group, byte[] buffer, int badgeStart, int badgeEnd) {
        final int index = group.check(buffer, badgeStart).getMatchedIndex();
        return index >= 0 && index < badgeEnd;
    }

    /**
     * Only the root lockup holds the whole item buffer. Its nested components share
     * a common icon list that also contains the LIVE badge, so checking them would
     * cause false positives.
     *
     * @return If the path is the root of a feed item: {@code identifier|hash|CellType|}.
     */
    private static boolean isLockupRoot(CharSequence path) {
        return Utils.endsWith(path, "|CellType|");
    }

    /**
     * @return If the path is the first container below the root of the element:
     *         {@code identifier|CellType|ContainerType|}.
     */
    private static boolean isFirstContainer(String identifier, CharSequence path) {
        return path.length() == identifier.length() + FIRST_CONTAINER_PATH.length()
                && Utils.endsWith(path, FIRST_CONTAINER_PATH);
    }

    /**
     * Hiding only the content of a button leaves the button and the container that wraps it,
     * and their flex style keeps the space of the button and shrinks the other buttons.
     * The buffer of a container holds the buffers of all its children,
     * so the elements to hide are the ones that hold a single button.
     */
    private boolean isSingleButton(byte[] buffer) {
        FilterGroupResult button = buttonComponentBuffer.check(buffer);
        return button.isFiltered() && !buttonComponentBuffer.check(buffer,
                button.getMatchedIndex() + button.getMatchedLength()).isFiltered();
    }

    /**
     * A container of badges holds the buffers of all its badges. A row that has the 'Members only'
     * badge is kept as a whole, and a row that has a label is hidden as a whole, such as the
     * 'products' label with the 'Earns commission' badge in the search results.
     *
     * @param buffer Buffer of a badge, or of a container of badges.
     * @return If the badge is a label to hide, and not a badge such as 'Members only' or 'Featured'.
     */
    private boolean isVideoLabelBadge(byte[] buffer) {
        boolean isLabel = false;

        // The theme of the badge is before its text and icon in the elements of a newer A/B test,
        // so the icon is read from its field, and is searched before the theme only without the field.
        boolean hasBadgeModel = false;
        List<ProtoNode> element = ProtoNode.parse(buffer);
        if (element != null) {
            for (ProtoNode model : ProtoNode.findMessages(element, BADGE_VIEW_MODEL_PATH)) {
                hasBadgeModel = true;
                if (isCommissionBadge(model)) {
                    isLabel = true;
                    continue;
                }
                ProtoNode icon = ProtoNode.field(model.children, BADGE_ICON_FIELD);
                if (icon == null || !icon.isText()) {
                    continue;
                }
                String iconName = icon.getText();
                if (iconName.startsWith(MEMBERS_ONLY_BADGE_ICON)) {
                    return false;
                }
                isLabel |= Utils.startsWithAny(iconName, "yt_fill_", "yt_outline_");
            }
        }
        if (hasBadgeModel) {
            return isLabel;
        }

        FilterGroupResult badge = videoLabelsBuffer.check(buffer);
        while (badge.isFiltered()) {
            final int badgeStart = badge.getMatchedIndex();
            final int themeIndex = badgeThemeBuffer.check(buffer, badgeStart).getMatchedIndex();
            final int badgeEnd = themeIndex < 0 ? buffer.length : themeIndex;

            if (isInBadge(membersOnlyBadgeIconBuffer, buffer, badgeStart, badgeEnd)) {
                return false;
            }
            if (isInBadge(videoLabelFillIconBuffer, buffer, badgeStart, badgeEnd)
                    || isInBadge(videoLabelOutlineIconBuffer, buffer, badgeStart, badgeEnd)) {
                isLabel = true;
            }

            badge = videoLabelsBuffer.check(buffer, badgeEnd);
        }

        return isLabel;
    }

    /**
     * The elements of the Downloads list, when offline, also have the list of all icons of their
     * template, which includes the icon of the 'Members only' badge in a field of its own.
     * So only the icon field of a badge is used.
     *
     * @param buffer Buffer of a whole video.
     * @return If the video has the 'Members only' badge.
     */
    public static boolean hasMembersOnlyBadge(byte[] buffer) {
        if (!membersOnlyVideoBuffer.check(buffer).isFiltered()) {
            return false;
        }

        List<ProtoNode> element = ProtoNode.parse(buffer);
        return element != null && hasMembersOnlyBadge(element);
    }

    private static boolean hasMembersOnlyBadge(List<ProtoNode> message) {
        for (ProtoNode node : ProtoNode.textNodes(message)) {
            if (node.getFieldNumber() == BADGE_ICON_FIELD && isMembersOnlyBadge(node.getText())) {
                return true;
            }
        }
        return false;
    }

    /**
     * A shelf of the feed, such as 'Get more from your memberships', has the badge in its header.
     * A shelf with the badge only in some of its videos also has other videos, and is not hidden.
     *
     * @param buffer Buffer of a whole horizontal shelf.
     * @return If the header of the shelf has the 'Members only' badge.
     */
    private static boolean isMembersOnlyShelf(byte[] buffer) {
        List<ProtoNode> element = ProtoNode.parse(buffer);
        if (element == null) {
            return false;
        }
        for (ProtoNode header : ProtoNode.findMessages(element, HORIZONTAL_SHELF_HEADER_PATH)) {
            if (hasMembersOnlyBadge(header.children)) {
                return true;
            }
        }
        return false;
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
        if (matchedGroup == exploreTopicsShelf) {
            return NavigationButton.getSelectedNavigationButton(contextInterface) != NavigationButton.LIBRARY;
        }

        // The groups are excluded from the filter due to the exceptions list below.
        // Filter them separately here.
        if (matchedGroup == notifyMe || matchedGroup == surveys) {
            return true;
        }

        // Exceptions are not filtered.
        if (exceptions.matches(path)) {
            return false;
        }

        if (matchedGroup == channelFilterBar) {
            return Settings.HIDE_FILTER_BAR_IN_CHANNEL_PAGE.get();
        }

        if (matchedGroup == channelHandle) {
            return Utils.startsWith(path, "page_header.e")
                    && NavigationButton.getSelectedNavigationButton(contextInterface) == NavigationButton.LIBRARY;
        }

        if (matchedGroup == channelPageHeader) {
            // RenderNext only has the root, whose buffer is the whole header. The header is then
            // drawn with Litho, and only its links are hidden there by the links preview group.
            // A header styled with CSS would be removed instead, so it is kept with its links.
            return RenderNextElementsPatch.isRenderNextContext(contextInterface)
                    && pageHeaderLinksPreviewBuffer.check(buffer).isFiltered()
                    && !RenderNextFilterPatch.isStyledWithCss(buffer);
        }

        if (matchedGroup == channelProfileSubscribeButton) {
            return isChannelProfileSubscribeButtonHidden(path, buffer, asciiStrings);
        }

        if (matchedGroup == chipBar) {
            return contentIndex == 0 &&
                    NavigationButton.getSelectedNavigationButton(contextInterface) == NavigationBar.NavigationButton.LIBRARY;
        }

        if (matchedGroup == communityPosts) {
            final boolean hidden = isCommunityPostHidden(contextInterface);
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)
                    || HorizontalShelvesFilter.isShelfRoot(path)) {
                Logger.printDebug(() -> "Community post: " + identifier + " hidden: " + hidden
                        + " screen: " + WatchedVideoFilter.getCurrentPage(contextInterface)
                        + " page: " + browseId
                        + " home context: " + contextInterface.isHomeFeedOrRelatedVideo());
            }
            if (hidden) {
                return true;
            }
            return RenderNextElementsPatch.isRenderNextContext(contextInterface)
                    && (Settings.HIDE_POST_COMMENTS_PREVIEW.get()
                            || Settings.POST_LIKE_DISLIKE_BUTTONS.get() == PostLikeDislikeButtons.HIDE_DISLIKE)
                    && !isCommunityPostPage();
        }

        if (matchedGroup == communityPostsNew) {
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                // RenderNext only has the root, whose buffer is the whole element. The element is then
                // drawn with Litho, and hidden there if a community post setting applies to where it is shown.
                return !isCommunityPostPage()
                        && (Settings.HIDE_COMMUNITY_POSTS_HOME.get()
                            || Settings.HIDE_COMMUNITY_POSTS_SUBSCRIPTIONS.get()
                            || Settings.HIDE_COMMUNITY_POSTS_CHANNEL.get())
                        && isCommunityPostCard(buffer);
            }
            // Only the root lockup holds the post endpoint, and the identifier is shared with
            // other feed items, such as videos.
            return isLockupRoot(path)
                    && isCommunityPostHidden(contextInterface)
                    && isCommunityPostCard(buffer);
        }

        if (matchedGroup == communityPostsShelf) {
            // Search results are a vertical list like the Home feed, so the shelf follows the same setting as their single posts.
            // The player is checked for the Subscriptions tab, as the quizzes of the video description are also a shelf of posts.
            final boolean hideShelf = NavigationBar.isSearchBarActive()
                    ? Settings.HIDE_COMMUNITY_POSTS_HOME.get()
                    : Settings.HIDE_COMMUNITY_POSTS_SUBSCRIPTIONS.get()
                            && WatchedVideoFilter.getCurrentScreen(contextInterface) == WatchedVideoFilter.Screen.SUBSCRIPTIONS;
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                // RenderNext only has the root, whose buffer is the whole shelf. The element is then
                // drawn with Litho, and hidden there.
                return hideShelf
                        && communityPostsShelfBuffer.check(buffer).isFiltered();
            }
            // The posts of the shelf are in a horizontal list, which is not a context where posts
            // are hidden, and hiding them would leave the header of the shelf.
            // Only the root of the shelf holds the buffer of the whole shelf.
            return hideShelf
                    && isLockupRoot(path)
                    && communityPostsShelfBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == compactChannel) {
            return Utils.contains(path, "button.e");
        }

        if (matchedGroup == compactChannelBarInner) {
            return compactChannelBarInnerButton.check(path).isFiltered()
                    // The filter may be broad, but in the context of a compactChannelBarInnerButton,
                    // it's safe to assume that the button is the only thing that should be hidden.
                    && joinMembershipButton.check(buffer).isFiltered();
        }

        if (matchedGroup == compactChannelMusicBanner) {
            return youtubeMusicChannelLink.check(buffer).isFiltered();
        }

        if (matchedGroup == expandableMetadata) {
            ExpandableCardStyle style = Settings.HIDE_EXPANDABLE_CARD.get();
            switch (style) {
                case HIDE_ALL -> {
                    return true;
                }
                case HIDE_SUMMARY_ONLY -> {
                    return summaryCardBuffer.check(buffer).isFiltered();
                }
                default -> {
                    return false;
                }
            }
        }

        if (matchedGroup == libraryItem) {
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                // RenderNext only has the root, whose buffer is the whole element. The element is then
                // drawn with Litho, and hidden there only in the Library tab.
                return libraryItemGroupList.check(buffer).isFiltered();
            }
            // Only check the whole lockup, for the same reason as the live streams.
            return isLockupRoot(path)
                    && NavigationButton.getSelectedNavigationButton(contextInterface) == NavigationButton.LIBRARY
                    && libraryItemGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == linearLayout) {
            // The identifier is generic and used all over the app.
            if (contentIndex != 0) {
                return false;
            }

            FilterGroupResult result = linearLayoutGroupList.check(buffer);
            if (!result.isFiltered()) {
                return false;
            }

            // Check the navigation button last and only after all buffer checks pass.
            if (result.getSetting() == Settings.HIDE_INVITE_TO_MESSAGE_CARD) {
                return NavigationButton.getSelectedNavigationButton() == NavigationButton.NOTIFICATIONS;
            }

            return true;
        }

        if (matchedGroup == liveStream) {
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                // RenderNext only has the root, whose buffer is the whole element. The element is then
                // drawn with Litho, and hidden there.
                return liveStreamBuffer.check(buffer).isFiltered();
            }
            // Only check the whole lockup. The buffers of its nested components include
            // a shared list of icon names that also has the 'LIVE' badge icon.
            return isLockupRoot(path) && liveStreamBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == membersOnlyShelfHeader) {
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                // RenderNext only has the root, whose buffer is the whole element. The element is then
                // drawn with Litho, and hidden there.
                return membersOnlyShelfHeaderBuffer.check(buffer).isFiltered();
            }
            // The title of the shelf is localized, so the shelf is found by the playlist it links to.
            return isLockupRoot(path) && membersOnlyShelfHeaderBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == membersOnlyVideo) {
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                // RenderNext only has the root, whose buffer is the whole element. The element is then
                // drawn with Litho, and its first container is hidden below.
                return hasMembersOnlyBadge(buffer);
            }
            // The text of the badge is localized, so the video is found by the icon of the badge.
            // Only newer app versions have the icon in the root of the video, but all have it
            // in the first container below the root, which holds the whole video.
            if (isFirstContainer(identifier, path) && hasMembersOnlyBadge(buffer)) {
                // Not the root, so the list item would stay in the list as an empty item.
                LithoFilterPatch.removeFilteredElementListItem(contextInterface);
                return true;
            }
            return false;
        }

        if (matchedGroup == notificationsMenuHeader) {
            if (!Utils.startsWith(path, NOTIFICATIONS_MENU_PATH)) return false;

            // If the notifications of the app are off in the device settings, the menu has another header without
            // the link to the support page. Only the header has no element inside, unlike the rows.
            return notificationsMenuHeaderBuffer.check(buffer).isFiltered()
                    || (Utils.indexOf(path, ".e", NOTIFICATIONS_MENU_PATH.length()) < 0
                    && !notificationsMenuRowBuffer.check(buffer).isFiltered());
        }

        if (matchedGroup == playables) {
            return !("FEmini_app_destination".equals(browseId));
        }

        if (matchedGroup == postsShelf) {
            // The setting is of the channel page and is on by default, while the posts of the home feed
            // and of the Subscriptions tab, which can also be in a shelf, have their own settings.
            // The posts of the search results follow the setting of the home feed.
            // RenderNext only has the root. The element is then drawn with Litho, and hidden there.
            final WatchedVideoFilter.Screen page = WatchedVideoFilter.getCurrentPage(contextInterface);
            return RenderNextElementsPatch.isRenderNextContext(contextInterface)
                    || (page == WatchedVideoFilter.Screen.HOME || page == WatchedVideoFilter.Screen.SEARCH
                            ? Settings.HIDE_COMMUNITY_POSTS_HOME.get()
                            : page != WatchedVideoFilter.Screen.SUBSCRIPTIONS
                                    || Settings.HIDE_COMMUNITY_POSTS_SUBSCRIPTIONS.get());
        }

        // This identifier is used not only in players but also in search results: Until 2024, medical
        // information panels such as Covid-19 also used this identifier and were shown in the search
        // results. From 2025, the medical information panel is no longer shown in the search results.
        // Therefore, this identifier does not filter when the search bar is activated.
        if (matchedGroup == searchFriction) {
            singleItemInformationPanelIndex.set(0);
            return false;
        }

        if (matchedGroup == shortsLabels) {
            // Only the container of the badges. Unlike the labels of the other videos, labels of
            // Shorts such as 'New' have no icon, so all badges are hidden except 'Members only'.
            return Utils.startsWith(asciiStrings.getStrings(), "badge.e")
                    && !membersOnlyBadgeIconBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == singleItemInformationPanel) {
            int currentIndex = singleItemInformationPanelIndex.get();

            if (currentIndex < 0) {
                return true;
            }

            if (currentIndex < 9) {
                singleItemInformationPanelIndex.incrementAndGet();
            } else {
                singleItemInformationPanelIndex.set(-1);
            }
            return false;
        }

        if (matchedGroup == postDislikeButton) {
            return Settings.POST_LIKE_DISLIKE_BUTTONS.get() == PostLikeDislikeButtons.HIDE_DISLIKE;
        }

        if (matchedGroup == subscribedChannelsBar) {
            return Settings.SUBSCRIBED_CHANNELS_BAR.get() == SubscribedChannelsBar.HIDE;
        }

        if (matchedGroup == subscribedChannelsBarName) {
            return Settings.SUBSCRIBED_CHANNELS_BAR.get() == SubscribedChannelsBar.HIDE_NAMES
                    && Utils.endsWith(path, "|TextType|");
        }

        if (matchedGroup == thumbnailOverlayBadge) {
            return Utils.contains(path, "thumbnail_overlay_badge.e")
                    && thumbnailCommissionBadgeBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == videoLabels) {
            // Only the container of the label itself, in the metadata of a video. Badges are also used
            // outside the videos, such as in the rows of the menus, where a container that has a badge
            // can be the whole row.
            return Utils.contains(path, "lockup_metadata.e")
                    && videoLabelsBuffer.check(buffer).isFiltered()
                    && Utils.startsWith(asciiStrings.getStrings(), "badge.e")
                    && isVideoLabelBadge(buffer);
        }

        if (matchedGroup == videoMetadataLabels) {
            // Only the label itself, and not a larger part of the metadata that contains a label.
            return Utils.startsWith(asciiStrings.getStrings(), "badge.e")
                    && isVideoLabelBadge(buffer);
        }

        if (matchedGroup == videoRecommendationLabels) {
            return NavigationBar.isSearchBarActive();
        }

        if (matchedGroup == videoSubtitleBadge) {
            // Only the elements inside the badge. The containers of the subtitle that hold the badge
            // also hold the channel name, and their buffers list the icons of the whole page.
            return Utils.contains(path, "|badge.e")
                    && videoSubtitleAiLabelBuffer.check(buffer).isFiltered();
        }

        return true;
    }

    /**
     * Injection point.
     * <p>
     * The search feed is not a browse page.
     */
    public static void clearBrowseId() {
        Logger.printDebug(() -> "Page shown: search results");
        browseId = "";
        UnwatchedVideosButton.refresh();
    }

    /**
     * Injection point.
     * Called from a different place then the other filters.
     */
    public static boolean filterMixPlaylists(@Nullable byte[] buffer) {
        try {
            if (!Settings.HIDE_MIX_PLAYLISTS.get()) {
                return false;
            }

            if (buffer == null) {
                Logger.printDebug(() -> "buffer is null");
                return false;
            }

            if (mixPlaylistsBuffersExceptions.check(buffer).isFiltered()) {
                return false;
            }

            // The mix cards are hidden by hidePlaylistCards() when they are loaded. The cards loaded
            // before the setting is turned on are hidden here, until the feed is loaded again.
            if (mixPlaylistUrlBuffer.check(buffer).isFiltered() || isMixCard(buffer)) {
                Logger.printDebug(() -> "Filtered mix playlist");
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "filterMixPlaylists failure", ex);
        }

        return false;
    }

    /**
     * Injection point.
     * <p>
     * Removing channel tabs shifts the remaining tabs, so the index of the tab to select
     * (such as the Videos tab opened from a video description) must be remapped.
     * If the tab to select is hidden, the next visible tab is selected instead.
     *
     * @param selectedIndex Index of the tab to select, relative to all channel tabs.
     * @return Index of the tab to select, relative to the visible channel tabs.
     */
    public static int getChannelTabSelectedIndex(int selectedIndex) {
        List<?> tabs = channelTabs;
        List<?> originalTabs = originalChannelTabs;
        channelTabs = null;
        originalChannelTabs = null;

        try {
            if (tabs == null || originalTabs == null || tabs.isEmpty()
                    || tabs.size() == originalTabs.size()
                    || selectedIndex < 0 || selectedIndex >= originalTabs.size()) {
                return selectedIndex;
            }

            int visibleIndex = 0;
            for (int i = 0; i < selectedIndex; i++) {
                if (tabs.contains(originalTabs.get(i))) {
                    visibleIndex++;
                }
            }

            return Math.min(visibleIndex, tabs.size() - 1);
        } catch (Exception ex) {
            Logger.printException(() -> "getChannelTabSelectedIndex failure", ex);
            return selectedIndex;
        }
    }

    /**
     * Injection point.
     */
    public static void hideAccountBottomItemLegacy(View view, CharSequence menuTitleCharSequence) {
        hideAccountItem(view, menuTitleCharSequence, accountBottomItemLegacyDepths);
    }

    /**
     * Injection point.
     */
    public static void hideAccountBottomItemModern(View view, CharSequence menuTitleCharSequence) {
        hideAccountItem(view, menuTitleCharSequence, accountBottomItemModernDepths);
    }

    /**
     * Injection point.
     */
    public static void hideAccountTopItem(View view, CharSequence menuTitleCharSequence) {
        hideAccountItem(view, menuTitleCharSequence, accountTopItemDepths);
    }

    private static void hideAccountItem(View textView, CharSequence menuTitleCharSequence, int[] depths) {
        try {
            if (!Settings.HIDE_ACCOUNT_MENU.get() || menuTitleCharSequence == null) return;
            accountMenuNames.add(menuTitleCharSequence);
            if (!StringLists.containsAnyIgnoreCase(menuTitleCharSequence.toString(), accountMenuFilterStrings)) return;

            // Not all versions have the same depth. So perform a scan
            // along all available depths, to find the right one.
            for (int depth : depths) {
                ViewParent parent = Utils.getParentView(textView, depth);
                if (parent instanceof View current) {
                    Utils.hideViewByLayoutParams(current);
                    current.setVisibility(View.GONE);
                    if (current.getLayoutParams() instanceof ViewGroup.MarginLayoutParams marginParams) {
                        marginParams.setMargins(0, 0, 0, 0);
                        current.setLayoutParams(marginParams);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideAccountItem failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void hideAlbumCard(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_ALBUM_CARDS, view);
    }

    /**
     * Injection point.
     * <p>
     * Called before YouTube adds a list of timeline markers, such as chapters.
     *
     * @param markersKey Key of the markers list.
     * @return If the markers are not added.
     */
    public static boolean hideAutoGeneratedChapters(@Nullable String markersKey) {
        return Settings.HIDE_AUTO_GENERATED_CHAPTERS.get()
                && markersKey != null
                && (markersKey.equals(AUTO_CHAPTERS_KEY)
                || markersKey.startsWith(AUTO_CHAPTERS_ENTITY_KEY_PREFIX));
    }

    /**
     * Injection point.
     * Removes the expandable card, such as the chapters, from the data of the videos of the classic layout
     * (video_lockup_with_attachment.e), such as the search results. RenderNext draws these videos, and
     * the Litho filter of the card only sees the root of a RenderNext element.
     */
    public static byte[] hideVideoExpandableCard(byte[] bytes) {
        try {
            ExpandableCardStyle style = Settings.HIDE_EXPANDABLE_CARD.get();
            if (style == ExpandableCardStyle.SHOW_ALL) {
                return bytes;
            }

            final boolean summaryOnly = style == ExpandableCardStyle.HIDE_SUMMARY_ONLY;
            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            if (!elementText.contains(VIDEO_LOCKUP_TEMPLATE)
                    || (summaryOnly && !elementText.contains(SUMMARY_CARD_FEEDBACK))) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            boolean modified = false;
            for (ProtoNode video : ProtoNode.findMessages(element, VIDEO_MODEL_FIELD)) {
                ProtoNode card = ProtoNode.field(video.children, VIDEO_EXPANDABLE_CARD_FIELD);
                if (card == null || (summaryOnly && !card.decodeUtf8().contains(SUMMARY_CARD_FEEDBACK))) {
                    continue;
                }

                card.remove();
                ProtoNode cardId = ProtoNode.field(video.children, VIDEO_EXPANDABLE_CARD_ID_FIELD);
                if (cardId != null) {
                    cardId.remove();
                }
                modified = true;
            }

            if (modified) {
                Logger.printDebug(() -> "Removed video expandable card");
                return ProtoNode.write(element);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideVideoExpandableCard failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * Removes the view count and the upload time from the metadata of the cards (lockup.e), such as
     * "[icon] 1.2M   3d ago", which shows each in a part of its own that is not created by
     * {@link #modifyFeedSubtitleSpan(SpannableString, float)}. The card lays out the other parts without them.
     * The view count is also removed if the Feed view count patch shows it on the thumbnail.
     */
    public static byte[] hideCardMetadataParts(byte[] bytes) {
        try {
            final boolean hideViewCount = Settings.HIDE_VIEW_COUNT.get() || FeedViewCountPatch.ENABLED;
            final boolean hideUploadTime = Settings.HIDE_UPLOAD_TIME.get();
            if (!hideViewCount && !hideUploadTime) {
                return bytes;
            }

            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            if (!elementText.contains(LOCKUP_TEMPLATE) || !elementText.contains(VIEW_COUNT_ICON)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            boolean modified = false;
            for (ProtoNode row : ProtoNode.findMessages(element, CONTENT_METADATA_FIELD, METADATA_ROW_FIELD)) {
                List<ProtoNode> fields = row.children;
                if (fields == null) {
                    continue;
                }

                int viewCountIndex = -1;
                for (int i = 0; i < fields.size(); i++) {
                    if (isCardViewCountPart(fields.get(i))) {
                        viewCountIndex = i;
                        break;
                    }
                }
                if (viewCountIndex < 0) {
                    continue;
                }

                List<ProtoNode> removed = new ArrayList<>();
                if (hideUploadTime) {
                    for (ProtoNode field : fields.subList(viewCountIndex + 1, fields.size())) {
                        if (field.getFieldNumber() == METADATA_PART_FIELD) {
                            removed.add(field);
                        }
                    }
                }
                if (hideViewCount) {
                    removed.add(fields.get(viewCountIndex));
                }
                for (ProtoNode part : removed) {
                    part.remove();
                    modified = true;
                }

                // A row without parts is still laid out as an empty line.
                if (fields.isEmpty()) {
                    row.remove();
                }
            }

            if (modified) {
                Logger.printDebug(() -> "Removed card metadata parts");
                return ProtoNode.write(element);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideCardMetadataParts failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * Removes the view count from the line below the title of the watch page, such as "1.2M views   3d ago   ...more",
     * and from the counts at the top of the description.
     */
    public static byte[] hideWatchPageViewCount(byte[] bytes) {
        try {
            if (!Settings.HIDE_VIEW_COUNT.get()) {
                return bytes;
            }

            final String elementText = FeedVideoCardsPatch.getElementText(bytes);
            final boolean isTitle = elementText.contains(VIDEO_METADATA_TEMPLATE);
            if (!isTitle && !elementText.contains(DESCRIPTION_HEADER_TEMPLATE)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            boolean modified = false;
            if (isTitle) {
                for (ProtoNode subtitle : ProtoNode.findMessages(element, VIDEO_METADATA_SUBTITLE_FIELD)) {
                    modified |= removeSubtitleViewCount(subtitle.children);
                }
            } else {
                for (int field : VIEW_COUNT_FACTOID_FIELDS) {
                    for (ProtoNode factoid : ProtoNode.findMessages(element, field)) {
                        // The item of the list of counts, as an item without its count is laid out as an empty column.
                        factoid.getParent().remove();
                        modified = true;
                    }
                }
            }
            if (!modified) {
                return bytes;
            }

            Logger.printDebug(() -> "Removed the view count of the watch page");
            return ProtoNode.write(element);
        } catch (Exception ex) {
            Logger.printException(() -> "hideWatchPageViewCount failure", ex);
        }

        return bytes;
    }

    /**
     * @return If the line below the title of the watch page had a view count, which was removed.
     */
    private static boolean removeSubtitleViewCount(List<ProtoNode> subtitle) {
        if (!ProtoNode.removeFields(subtitle, SUBTITLE_VIEW_COUNT_FIELDS)) {
            return false;
        }

        // Without a view count, the app shows the like count and the date without space between them.
        for (int field : SUBTITLE_LIKE_COUNT_FIELDS) {
            if (ProtoNode.field(subtitle, field) == null) {
                return true;
            }
        }
        ProtoNode date = ProtoNode.field(subtitle, SUBTITLE_DATE_FIELD);
        ProtoNode dateText = date == null ? null : ProtoNode.field(date.children, SUBTITLE_DATE_TEXT_FIELD);
        if (dateText != null) {
            dateText.setText(SUBTITLE_SEPARATOR + dateText.decodeUtf8());
            ProtoNode dateLength = ProtoNode.field(subtitle, SUBTITLE_DATE_LENGTH_FIELD);
            if (dateLength != null && dateLength.getVarint() != null) {
                dateLength.setVarint(dateLength.getVarint() + SUBTITLE_SEPARATOR.length());
            }
            // The app would replace the text.
            ProtoNode dateKey = ProtoNode.field(subtitle, SUBTITLE_DATE_KEY_FIELD);
            if (dateKey != null) {
                dateKey.remove();
            }
        }
        return true;
    }

    /**
     *
     * Injection point.
     * <p>
     * Rather than simply hiding the channel tab view, completely removes channel tab from list.
     * If a channel tab is removed from the list, users will not be able to open it by swiping.
     *
     * @param channelTabText Text assigned to the channel tab, such as "Shorts", "Playlists",
     *                       "Community", "Store". This text follows the user's language.
     * @return Whether to remove the channel tab from the list.
     */
    public static boolean hideChannelTab(@Nullable String channelTabText) {
        if (!Utils.isNotEmpty(channelTabText) || !Settings.HIDE_CHANNEL_TAB.get()) {
            return false;
        }
        channelTabNames.add(channelTabText);
        if (channelTabFilterStrings.isEmpty()) {
            return false;
        }

        // A page without tabs is blank. The last tab is kept, as 21.44+ also shows
        // the Home feed as a page with a single "Home" tab.
        List<?> tabs = channelTabs;
        if (tabs != null && tabs.size() <= 1) {
            return false;
        }

        for (String filter : channelTabFilterStrings) {
            if (channelTabText.equalsIgnoreCase(filter)) {
                return true;
            }
        }

        return false;
    }

    /**
     * Injection point.
     */
    public static void hideChaptersTimelineButton(View view) {
        // The button shows either the chapter or 'In this video', so it is removed only if both are hidden.
        // Otherwise, it is hidden by showTimeBarEntryPoint(boolean, boolean).
        if (view != null && Settings.HIDE_CHAPTERS_BUTTON.get() && Settings.HIDE_IN_THIS_VIDEO_BUTTON.get()) {
            Utils.hideViewByLayoutParams(view);
            view.setVisibility(View.GONE);
        }
    }

    /**
     * Injection point.
     * <p>
     * Some app targets show the chapter title next to the timestamp as its own view, instead
     * of inside the entry point button hidden by {@link #hideChaptersTimelineButton(View)}.
     */
    public static void hideChapterTitle(View view) {
        if (view == null || !Settings.HIDE_CHAPTERS_BUTTON.get()) {
            return;
        }

        try {
            Utils.hideViewByLayoutParams(view);
            view.setVisibility(View.GONE);

            // The chip around the title is a separate parent view.
            if (CONTAINER_ID != 0 && view.getParent() instanceof View parent && parent.getId() == CONTAINER_ID) {
                Utils.hideViewByLayoutParams(parent);
                parent.setVisibility(View.GONE);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideChapterTitle failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void hideCrowdfundingBox(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_CROWDFUNDING_BOX, view);
    }

    /**
     * Injection point.
     */
    public static boolean hideFloatingMicrophoneButton(final boolean original) {
        return original || Settings.HIDE_FLOATING_MICROPHONE_BUTTON.get();
    }

    /**
     *
     * Injection point.
     * <p>
     * Hide feed flyout menu for phone
     *
     * @param menuTitleCharSequence menu title
     */
    @Nullable
    public static CharSequence hideFlyoutMenu(@Nullable CharSequence menuTitleCharSequence) {
        if (menuTitleCharSequence == null || !Settings.HIDE_FEED_FLYOUT_MENU.get()) {
            return menuTitleCharSequence;
        }
        flyoutMenuNames.add(menuTitleCharSequence);
        if (flyoutMenuFilterStrings.isEmpty()) {
            return menuTitleCharSequence;
        }

        String menuTitleString = menuTitleCharSequence.toString();

        if (isFlyoutMenuFiltered(menuTitleString)) {
            Logger.printDebug(() -> "Hiding: " + menuTitleString);
            return null;
        }

        return menuTitleCharSequence;
    }

    /**
     * Injection point.
     * <p>
     * hide feed flyout panel for tablet
     *
     * @param menuTextView          flyout text view
     * @param menuTitleCharSequence raw text
     */
    public static void hideFlyoutMenu(TextView menuTextView, CharSequence menuTitleCharSequence) {
        if (menuTitleCharSequence == null || !Settings.HIDE_FEED_FLYOUT_MENU.get()) {
            return;
        }
        flyoutMenuNames.add(menuTitleCharSequence);
        if (flyoutMenuFilterStrings.isEmpty() || !(menuTextView.getParent() instanceof View parentView)) {
            return;
        }

        String menuTitleString = menuTitleCharSequence.toString();

        if (isFlyoutMenuFiltered(menuTitleString)) {
            Logger.printDebug(() -> "Hiding: " + menuTitleString);
            Utils.hideViewByLayoutParams(parentView);
        }
    }

    /**
     * Injection point.
     *
     * @param menuItemId id of the item just added to the toolbar menu
     */
    public static void onToolbarMenuItemAdded(int menuItemId) {
        if (Settings.HIDE_FEED_FLYOUT_MENU.get()) {
            toolbarMenuItemIds.add(menuItemId);
        }
    }

    /**
     * Injection point.
     * <p>
     * Hide the items of the overflow menu of a toolbar, such as the menu of a playlist page.
     * The buttons of the toolbar are items of the same menu, but are not items of a flyout menu
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/6965">...</a>).
     * <p>
     * An item is only known to be a button once all the items are added. Some items, such as the shuffle
     * and the report items of a playlist page, also have no title before.
     *
     * @param menu toolbar menu with all its items
     */
    public static void hideToolbarMenuItems(Menu menu) {
        if (toolbarMenuItemIds.isEmpty()) {
            return;
        }

        try {
            for (int menuItemId : toolbarMenuItemIds) {
                MenuItem menuItem = menu.findItem(menuItemId);
                // Items that still have no title only have an icon.
                if (menuItem == null || TextUtils.isEmpty(menuItem.getTitle())) {
                    continue;
                }
                if (menuItem instanceof ToolbarMenuItem toolbarMenuItem && (toolbarMenuItem.patch_getShowAsAction()
                        & (MenuItem.SHOW_AS_ACTION_ALWAYS | MenuItem.SHOW_AS_ACTION_IF_ROOM)) != 0) {
                    continue;
                }

                String menuTitleString = menuItem.getTitle().toString();
                flyoutMenuNames.add(menuTitleString);
                if (!flyoutMenuFilterStrings.isEmpty() && isFlyoutMenuFiltered(menuTitleString)) {
                    Logger.printDebug(() -> "Hiding toolbar menu item: " + menuTitleString);
                    menu.removeItem(menuItemId);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideToolbarMenuItems failure", ex);
        } finally {
            toolbarMenuItemIds.clear();
        }
    }

    /**
     * Injection point.
     * <p>
     * Leaves the filtered items out of the items of a popup menu, as the list popup menu
     * ignores the zero height of a hidden item and only keeps its text hidden.
     * Also called with the items that replace the placeholder of a conditional item of a menu,
     * such as the download item, once they are loaded in the background.
     *
     * @param menuItems resolved items of one item of the menu
     */
    public static Iterable<?> hideFlyoutMenuItems(Iterable<?> menuItems) {
        if (!Settings.HIDE_FEED_FLYOUT_MENU.get()) {
            return menuItems;
        }
        if (flyoutMenuFilterStrings.isEmpty()) {
            for (Object menuItem : menuItems) {
                if (menuItem instanceof FlyoutMenuItem flyoutMenuItem) {
                    flyoutMenuNames.add(flyoutMenuItem.patch_getFlyoutMenuItemTitle());
                }
            }
            return menuItems;
        }

        List<Object> shownMenuItems = new ArrayList<>();
        for (Object menuItem : menuItems) {
            if (menuItem instanceof FlyoutMenuItem flyoutMenuItem) {
                CharSequence menuTitleCharSequence = flyoutMenuItem.patch_getFlyoutMenuItemTitle();
                flyoutMenuNames.add(menuTitleCharSequence);
                if (menuTitleCharSequence != null) {
                    String menuTitleString = menuTitleCharSequence.toString();
                    if (isFlyoutMenuFiltered(menuTitleString)) {
                        Logger.printDebug(() -> "Hiding popup menu item: " + menuTitleString);
                        continue;
                    }
                }
            }
            shownMenuItems.add(menuItem);
        }

        return shownMenuItems;
    }

    /**
     * Injection point.
     *
     * @return If the HaTS survey of the bottom UI container should not be shown.
     */
    public static boolean hideHatsSurvey() {
        return Settings.HIDE_SURVEYS.get();
    }

    /**
     * Injection point.
     * <p>
     * Called with the measure spec of a row of an app bar menu. The 'Help &amp; feedback' row is
     * measured at no height, so it takes no space in the menu.
     */
    public static int hideHelpFeedbackMenuRow(View row, int heightMeasureSpec) {
        if (!Settings.HIDE_HELP_FEEDBACK_MENU.get()) {
            return heightMeasureSpec;
        }

        try {
            View title = row.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, "title"));
            int helpStringId = ResourceUtils.getIdentifier(ResourceType.STRING, "menu_help");
            if (title instanceof TextView textView && helpStringId != 0
                    && row.getContext().getString(helpStringId).contentEquals(textView.getText())) {
                return View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.EXACTLY);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideHelpFeedbackMenuRow failure", ex);
        }

        return heightMeasureSpec;
    }

    /**
     * Injection point.
     */
    public static int hideInFeed(final int height) {
        return Settings.HIDE_FILTER_BAR_IN_FEED.get()
                ? 0
                : height;
    }

    /**
     * Injection point.
     */
    public static boolean hideInRelatedVideos(boolean original) {
        return !Settings.HIDE_FILTER_BAR_IN_RELATED_VIDEOS.get() && original;
    }

    /**
     * Injection point.
     */
    public static void hideInRelatedVideos(@Nullable View view) {
        if (view == null) return;
        Utils.hideViewUnderCondition(Settings.HIDE_FILTER_BAR_IN_RELATED_VIDEOS.get(), view);
    }

    /**
     * Injection point.
     */
    public static int hideInSearch(int height) {
        return Settings.HIDE_FILTER_BAR_IN_SEARCH.get()
                ? 0
                : height;
    }

    /**
     * Injection point.
     * <p>
     * The chip cloud of a list item, such as the filter bar shown as the first item of the search results.
     * The item clears its container every time it is bound, so a chip cloud that is not added leaves it empty.
     */
    public static void hideInSearch(FrameLayout container, View chipCloud) {
        if (Settings.HIDE_FILTER_BAR_IN_SEARCH.get()
                && NavigationBar.isSearchBarActive()
                && !PlayerType.getCurrent().isMaximizedOrFullscreen()) {
            return;
        }

        container.addView(chipCloud);
    }

    /**
     * Injection point.
     */
    public static void hideLatestVideosButton(View view) {
        Utils.hideViewUnderCondition(Settings.HIDE_LATEST_VIDEOS_BUTTON.get(), view);
    }

    /**
     * Injection point.
     * Removes the 'Members only' chip from the data of the channel filter bar, so the filter bar lays out
     * the other chips without the empty space of the hidden chip. The chip would only show
     * an empty list when the members only videos are hidden.
     */
    public static byte[] hideMembersOnlyChip(byte[] bytes) {
        try {
            if (!Settings.HIDE_MEMBERS_ONLY_VIDEOS.get()
                    || !channelChipBarBuffer.check(bytes).isFiltered()
                    || !membersOnlyChipIdBuffer.check(bytes).isFiltered()) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            List<ProtoNode> chips = ProtoNode.findMessages(element, CHANNEL_CHIP_PATH);
            ProtoNode membersOnlyChip = null;
            for (ProtoNode chip : chips) {
                if (MEMBERS_ONLY_CHIP_ID.equals(chipId(chip))) {
                    membersOnlyChip = chip;
                    break;
                }
            }
            if (membersOnlyChip == null) {
                return bytes;
            }

            // The chip is the only field of its list item.
            ProtoNode membersOnlyItem = membersOnlyChip.getParent();
            if (membersOnlyItem == null) {
                return bytes;
            }
            membersOnlyItem.remove();
            Logger.printDebug(() -> "Removed 'Members only' chip");

            return ProtoNode.write(element);
        } catch (Exception ex) {
            Logger.printException(() -> "hideMembersOnlyChip failure", ex);
        }

        return bytes;
    }

    /**
     * @return The id of the chip, or null if it has none.
     */
    @Nullable
    private static String chipId(ProtoNode chip) {
        ProtoNode field = ProtoNode.field(chip.children, CHANNEL_CHIP_ID_FIELD);
        return field == null ? null : field.decodeText();
    }

    /**
     * @return The labels of the chips of a channel filter bar element, such as "Latest" and "Popular".
     *         The chip views have their label as the content description.
     */
    public static List<String> getChannelChipLabels(byte[] bytes) {
        List<String> labels = new ArrayList<>();
        List<ProtoNode> element = ProtoNode.parse(bytes);
        if (element == null) {
            return labels;
        }

        for (ProtoNode chip : ProtoNode.findMessages(element, CHANNEL_CHIP_PATH)) {
            ProtoNode labelField = ProtoNode.field(ProtoNode.message(chip.children,
                    CHANNEL_CHIP_TEXT_FIELD, CHANNEL_CHIP_TEXT_MODEL_FIELD), CHANNEL_CHIP_TEXT_LABEL_FIELD);
            String label = labelField == null ? null : labelField.decodeText();
            if (label != null && !label.isEmpty()) {
                labels.add(label);
            }
        }
        return labels;
    }

    /**
     * Injection point.
     */
    public static byte[] hideChannelCardButtons(byte[] bytes) {
        try {
            if (!Settings.HIDE_CHANNEL_BUTTONS.get()
                    || !FeedVideoCardsPatch.getElementText(bytes).contains(CHANNEL_CARD_TEMPLATE)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            List<ProtoNode> buttons = ProtoNode.findMessages(element, CHANNEL_CARD_BUTTON_PATH);
            if (buttons.isEmpty()) {
                return bytes;
            }

            for (ProtoNode button : buttons) {
                button.remove();
            }
            Logger.printDebug(() -> "Removed channel card buttons");
            return ProtoNode.write(element);
        } catch (Exception ex) {
            Logger.printException(() -> "hideChannelCardButtons failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * Removes the labels from the cards (lockup.e), from the videos of the classic layout
     * (video_lockup_with_attachment.e), such as the search results, from the videos of playlists, channels
     * and the watch history (grid_video_wrapper.e), and from the Shorts of the Shorts shelf.
     * When RenderNext draws these elements, the labels are not parts of their own that the filters can hide.
     * The same labels are hidden as when the elements are drawn with Litho.
     */
    public static byte[] hideVideoLabels(byte[] bytes) {
        try {
            if (!Settings.HIDE_VIDEO_LABELS.get()) {
                return bytes;
            }

            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            final boolean isLockup = elementText.contains(LOCKUP_TEMPLATE)
                    || elementText.contains(VIDEO_LOCKUP_TEMPLATE);
            final boolean isGridVideo = !isLockup && elementText.contains(GRID_VIDEO_TEMPLATE);
            if (!isLockup && !isGridVideo && !elementText.contains(SHORTS_CELL_TEMPLATE)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            boolean modified = false;
            if (isLockup || isGridVideo) {
                // Only labels with an icon, and 'Earns commission'.
                // Other badges without an icon, such as 'Featured', are not labels.
                for (ProtoNode badge : ProtoNode.findMessages(element,
                        isGridVideo ? ANY_BADGE_PATH : CARD_METADATA_BADGE_PATH)) {
                    String icon = badgeIcon(badge);
                    if (!isCommissionBadge(badge) && (icon == null || isMembersOnlyBadge(icon)
                            || !Utils.startsWithAny(icon, "yt_fill_", "yt_outline_"))) {
                        continue;
                    }
                    ProtoNode row = removeBadge(badge);
                    // A row without parts is still laid out as an empty line.
                    if (row != null && row.children != null && row.children.isEmpty()) {
                        row.remove();
                    }
                    modified = true;
                }

                for (ProtoNode badge : ProtoNode.findMessages(element, CARD_THUMBNAIL_BADGE_PATH)) {
                    for (String text : ProtoNode.texts(badge.children)) {
                        if (text.contains(COMMISSION_BADGE_ICON)) {
                            removeBadge(badge);
                            modified = true;
                            break;
                        }
                    }
                }
            } else {
                // Labels of Shorts such as 'New' have no icon, so all badges are hidden except 'Members only'.
                for (ProtoNode badge : ProtoNode.findMessages(element, SHORTS_CELL_BADGE_PATH)) {
                    if (!isMembersOnlyBadge(badgeIcon(badge))) {
                        removeBadge(badge);
                        modified = true;
                    }
                }
            }

            if (modified) {
                Logger.printDebug(() -> "Removed video labels");
                return ProtoNode.write(element);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideVideoLabels failure", ex);
        }

        return bytes;
    }

    /**
     * @return The icon of a badge view model, or null if it has none.
     */
    @Nullable
    private static String badgeIcon(ProtoNode badge) {
        ProtoNode icon = ProtoNode.field(badge.children, BADGE_ICON_FIELD);
        return icon != null && icon.isText() ? icon.getText() : null;
    }

    private static boolean isCommissionBadge(ProtoNode badge) {
        ProtoNode logging = ProtoNode.field(badge.children, BADGE_LOGGING_FIELD);
        ProtoNode type = logging == null ? null : ProtoNode.field(logging.children, BADGE_LOGGING_TYPE_FIELD);
        Long value = type == null ? null : type.getVarint();
        return value != null && value == COMMISSION_BADGE_TYPE;
    }

    private static boolean isMembersOnlyBadge(@Nullable String icon) {
        return icon != null && Utils.startsWithAny(icon, MEMBERS_ONLY_BADGE_ICON, MEMBERS_ONLY_BADGE_LEGACY_ICON);
    }

    /**
     * Removes the field that holds the badge view model.
     *
     * @return The message the badge was removed from.
     */
    @Nullable
    private static ProtoNode removeBadge(ProtoNode badge) {
        ProtoNode holder = badge.getParent();
        if (holder == null) {
            return null;
        }
        ProtoNode parent = holder.getParent();
        holder.remove();
        return parent;
    }

    /**
     * Injection point.
     * Hides the mixes of the card layout (lockup.e), which have no url of the mix for
     * {@link #filterMixPlaylists(byte[])}, and the mixes of the classic layout (video_lockup_with_attachment.e),
     * such as in the search results, which RenderNext draws without calling that filter. Also hides the
     * playlists, courses and podcasts of the card layout. The bytes of the element are removed, so its list
     * item is removed when it's created, without the spacing of the list that an empty list item keeps.
     */
    public static byte[] hidePlaylistCards(byte[] bytes) {
        try {
            if ((Settings.HIDE_MIX_PLAYLISTS.get() && (isMixCard(bytes) || isVideoLockupMix(bytes)))
                    || (Settings.HIDE_PLAYLIST_CARDS.get()
                        && isLockupCard(bytes, LOCKUP_PLAYLIST_ICON, LOCKUP_CONTENT_TYPE_PLAYLIST))
                    || (Settings.HIDE_COURSE_CARDS.get()
                        && isLockupCard(bytes, LOCKUP_COURSE_ICON, LOCKUP_CONTENT_TYPE_COURSE))
                    || (Settings.HIDE_PODCAST_CARDS.get()
                        && isLockupCard(bytes, LOCKUP_PODCAST_ICON, LOCKUP_CONTENT_TYPE_PODCAST))) {
                Logger.printDebug(() -> "Hiding playlist card");
                return EMPTY_BYTE_ARRAY;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hidePlaylistCards failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * Hides the videos with the 'Members only' badge by their element, for the elements that RenderNext draws
     * without calling the filter, and the shelves with the badge in their header.
     * The bytes of the element are removed, as with {@link #hidePlaylistCards(byte[])}.
     */
    public static byte[] hideMembersOnlyVideo(byte[] bytes) {
        try {
            // The icon is checked first, so that only the few elements with the icon are searched for their template.
            if (Settings.HIDE_MEMBERS_ONLY_VIDEOS.get() && membersOnlyVideoBuffer.check(bytes).isFiltered()) {
                // Only the template of the element itself, as a shelf can have other videos too.
                String identifier = RenderNextElementsPatch.findElementIdentifier(bytes);
                if (identifier != null && (identifier.contains(HORIZONTAL_SHELF_TEMPLATE)
                        ? isMembersOnlyShelf(bytes)
                        : Utils.containsAny(identifier, MEMBERS_ONLY_VIDEO_TEMPLATES) && hasMembersOnlyBadge(bytes))) {
                    Logger.printDebug(() -> "Hiding members-only element: " + identifier);
                    return EMPTY_BYTE_ARRAY;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideMembersOnlyVideo failure", ex);
        }

        return bytes;
    }

    /**
     * @return The view model of the card if the element is a card of the card layout (lockup.e)
     *         that includes the icon, or null otherwise.
     */
    @Nullable
    private static LockupViewModel getLockupCard(byte[] buffer, String icon) throws InvalidProtocolBufferException {
        // The icon is checked first, so that only the few cards with the icon are parsed.
        String elementText = FeedVideoCardsPatch.getElementText(buffer);
        if (!elementText.contains(LOCKUP_TEMPLATE) || !elementText.contains(icon)) {
            return null;
        }

        ElementModel model = Element.parseFrom(buffer).getType().getComponentType().getModel();
        return model.hasLockupModel()
                ? model.getLockupModel().getViewModel().getLockupViewModel()
                : null;
    }

    /**
     * @return If the element is a card of the card layout (lockup.e) with the content type,
     *         which is not a mix.
     */
    private static boolean isLockupCard(byte[] buffer, String icon, int contentType)
            throws InvalidProtocolBufferException {
        LockupViewModel lockup = getLockupCard(buffer, icon);
        // Mixes are playlists too, and have their own setting.
        return lockup != null && lockup.getContentType() == contentType
                && !lockup.getContentId().startsWith(MIX_PLAYLIST_ID_PREFIX);
    }

    /**
     * @return If the element is a mix of the card layout (lockup.e), which has the id of the mix
     *         but no url of the mix.
     */
    private static boolean isMixCard(byte[] buffer) throws InvalidProtocolBufferException {
        LockupViewModel lockup = getLockupCard(buffer, LOCKUP_MIX_ICON);
        // A video can have the id of a mix in its tap command, so the content type is checked too.
        return lockup != null && lockup.getContentType() == LOCKUP_CONTENT_TYPE_PLAYLIST
                && lockup.getContentId().startsWith(MIX_PLAYLIST_ID_PREFIX);
    }

    /**
     * @return If the element is a mix of the classic layout (video_lockup_with_attachment.e), which
     *         {@link #filterMixPlaylists(byte[])} hides when Litho draws it.
     */
    private static boolean isVideoLockupMix(byte[] bytes) {
        return FeedVideoCardsPatch.getElementText(bytes).contains(VIDEO_LOCKUP_TEMPLATE)
                && filterMixPlaylists(bytes);
    }

    /**
     * Injection point.
     * Removes the hidden buttons from the data of the page header (You tab and channel page),
     * so the header lays out the other buttons without the empty space of the hidden buttons.
     */
    public static byte[] hidePageHeaderButtons(byte[] bytes) {
        try {
            if (!pageHeaderBuffer.check(bytes).isFiltered()) {
                return bytes;
            }

            hideChannelProfileHeaderSpacers = false;
            final boolean hideViewChannelButton = Settings.HIDE_VIEW_CHANNEL_BUTTON.get()
                    && NavigationButton.getSelectedNavigationButton() == NavigationButton.LIBRARY;
            if (!Settings.HIDE_SUBSCRIBE_BUTTON_IN_CHANNEL_PAGE.get()
                    && !hideViewChannelButton
                    && !pageHeaderButtonIdsBufferGroupList.check(bytes).isFiltered()) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            boolean modified = false;
            for (List<ProtoNode> buttons : findButtonLists(element)) {
                int visibleButtons = 0;
                boolean hasHiddenSubscribeButton = false;

                for (ProtoNode button : new ArrayList<>(buttons)) {
                    List<ProtoNode> fields = button.children;
                    if (fields == null) {
                        continue;
                    }

                    if (ProtoNode.field(fields, SUBSCRIBE_BUTTON_VIEW_MODEL_FIELD) != null) {
                        // The header keeps the space of the subscribe button if it's removed,
                        // so it's hidden by the Litho filter.
                        hasHiddenSubscribeButton = Settings.HIDE_SUBSCRIBE_BUTTON_IN_CHANNEL_PAGE.get();
                    } else {
                        if (ProtoNode.field(fields, BUTTON_VIEW_MODEL_FIELD) != null) {
                            if (isHeaderButtonHidden(fields, pageHeaderButtonIds, hideViewChannelButton)) {
                                button.remove();
                                modified = true;
                            } else {
                                visibleButtons++;
                            }
                        }
                    }
                }

                if (hasHiddenSubscribeButton) {
                    // The spacers are only needed with 2 or more visible buttons.
                    hideChannelProfileHeaderSpacers = visibleButtons < 2;
                }
            }

            return modified ? ProtoNode.write(element) : bytes;
        } catch (Exception ex) {
            Logger.printException(() -> "hidePageHeaderButtons failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * Removes the Join button from the channel bar below the player, which can be in the element of the action bar.
     * RenderNext keeps the components of an element in its native code, so the filter does not see the button.
     */
    public static byte[] hideWatchPageJoinButton(byte[] bytes) {
        try {
            if (!watchPageJoinButtonBuffer.check(bytes).isFiltered()) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            boolean modified = false;
            for (ProtoNode joinButton : ProtoNode.findMessages(element, CHANNEL_BAR_JOIN_BUTTON_PATH)) {
                if (joinButton.payloadContains(joinButtonSearch)) {
                    joinButton.remove();
                    modified = true;
                }
            }
            if (!modified) {
                return bytes;
            }

            Logger.printDebug(() -> "Removed the Join button below the player");
            return ProtoNode.write(element);
        } catch (Exception ex) {
            Logger.printException(() -> "hideWatchPageJoinButton failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * Removes the hidden buttons from the data of the Subscriptions section header, so the other
     * button takes the whole row. The header holds only the buttons, so it's removed if all are hidden.
     */
    public static byte[] hideSubscriptionsHeaderButtons(byte[] bytes) {
        try {
            final boolean hideVisitChannelButton = Settings.HIDE_VISIT_CHANNEL_BUTTON.get();
            if ((!hideVisitChannelButton && !Settings.HIDE_VISIT_COMMUNITY_BUTTON.get())
                    || !subscriptionsSectionHeaderBuffer.check(bytes).isFiltered()) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            int buttonCount = 0;
            List<ProtoNode> hiddenButtons = new ArrayList<>();
            for (List<ProtoNode> buttons : findButtonLists(element)) {
                for (ProtoNode button : buttons) {
                    List<ProtoNode> fields = button.children;
                    if (fields == null || ProtoNode.field(fields, BUTTON_VIEW_MODEL_FIELD) == null) {
                        continue;
                    }

                    buttonCount++;
                    if (isHeaderButtonHidden(fields, subscriptionsHeaderButtonIds, hideVisitChannelButton)) {
                        hiddenButtons.add(button);
                    }
                }
            }

            if (hiddenButtons.isEmpty()) {
                return bytes;
            }

            if (hiddenButtons.size() == buttonCount) {
                Logger.printDebug(() -> "Hiding Subscriptions section header");
                return EMPTY_BYTE_ARRAY;
            }

            for (ProtoNode button : hiddenButtons) {
                button.remove();
            }

            return ProtoNode.write(element);
        } catch (Exception ex) {
            Logger.printException(() -> "hideSubscriptionsHeaderButtons failure", ex);
        }

        return bytes;
    }

    /**
     * @return The fields of the messages that hold the buttons,
     *         except the ones inside the buttons (such as menus).
     */
    private static List<List<ProtoNode>> findButtonLists(List<ProtoNode> element) {
        List<ProtoNode> buttonLists = new ArrayList<>();
        for (ProtoNode buttonViewModel : ProtoNode.findMessages(element, BUTTON_VIEW_MODEL_FIELD)) {
            ProtoNode button = buttonViewModel.getParent();
            ProtoNode buttons = button == null ? null : button.getParent();
            if (buttons != null && !buttonLists.contains(buttons)) {
                buttonLists.add(buttons);
            }
        }

        List<List<ProtoNode>> outerButtonLists = new ArrayList<>(buttonLists.size());
        for (ProtoNode buttons : buttonLists) {
            ProtoNode ancestor = buttons.getParent();
            while (ancestor != null && !buttonLists.contains(ancestor)) {
                ancestor = ancestor.getParent();
            }
            List<ProtoNode> fields = buttons.children;
            if (ancestor == null && fields != null) {
                outerButtonLists.add(fields);
            }
        }

        return outerButtonLists;
    }

    /**
     * @param buttonIds         Ids of the buttons of the header.
     * @param hideChannelButton If the button that opens a channel is hidden, such as 'View channel' of
     *                          the 'You' tab. Its label is localized, so it's found by the channel id.
     * @return If the button has the id of a hidden button, as the full text or after the id prefix.
     */
    private static boolean isHeaderButtonHidden(List<ProtoNode> button, StringFilterGroup[] buttonIds,
                                                boolean hideChannelButton) {
        for (ProtoNode text : ProtoNode.textNodes(button)) {
            String value = text.getText();
            if (hideChannelButton && ChannelIds.isChannelId(value)) {
                return true;
            }
            for (StringFilterGroup buttonId : buttonIds) {
                String id = buttonId.filters[0].toString();
                if (buttonId.isEnabled() && value.endsWith(id)
                        && (value.length() == id.length() || value.charAt(value.length() - id.length() - 1) == '.')) {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Injection point.
     */
    public static Uri hideSearchTermThumbnails(View view, Uri uri) {
        if (Settings.HIDE_SEARCH_TERM_THUMBNAILS.get()) {
            if (view != null) {
                Utils.hideViewByLayoutParams(view);
            }
            return null;
        }
        return uri;
    }

    /**
     * Injection point.
     */
    public static void hideShowMoreButton(View view, View buttonContainer, TextView textView) {
        if (HIDE_SHOW_MORE_BUTTON_ENABLED
                && view instanceof ViewGroup rootView
                && buttonContainer != null
                && textView != null
                && buttonContainer.getLayoutParams() instanceof FrameLayout.LayoutParams lp
        ) {
            View placeHolder = rootView.getChildAt(0);

            // For some users, ShowMoreButton has a PlaceHolder ViewGroup (A/B tests).
            // When a PlaceHolder is present, a different method is used to hide or show the ViewGroup.
            boolean hasPlaceHolder = placeHolder instanceof FrameLayout;

            // Only in search results, the content description of RootView and the text of TextView match.
            // Hide ShowMoreButton in search results, but show ShowMoreButton in other pages (e.g. channels).
            boolean isSearchResults = TextUtils.equals(rootView.getContentDescription(), textView.getText());

            if (hasPlaceHolder) {
                hideShowMoreButtonWithPlaceHolder(placeHolder, isSearchResults);
            } else {
                hideShowMoreButtonWithOutPlaceHolder(buttonContainer, lp, isSearchResults);
            }

            if (cachedRootViewMinimumHeight == -1) {
                cachedRootViewMinimumHeight = rootView.getMinimumHeight();
            }

            if (isSearchResults) {
                rootView.setMinimumHeight(0);
                rootView.setVisibility(View.GONE);
            } else {
                rootView.setMinimumHeight(cachedRootViewMinimumHeight);
                rootView.setVisibility(View.VISIBLE);
            }
        }
    }

    private static void hideShowMoreButtonWithPlaceHolder(View placeHolder, boolean isSearchResults) {
        if (cachedPlaceHolderMinimumHeight == -1) {
            cachedPlaceHolderMinimumHeight = placeHolder.getMinimumHeight();
        }

        if (isSearchResults) {
            placeHolder.setMinimumHeight(0);
            placeHolder.setVisibility(View.GONE);
        } else {
            placeHolder.setMinimumHeight(cachedPlaceHolderMinimumHeight);
            placeHolder.setVisibility(View.VISIBLE);
        }
    }

    private static void hideShowMoreButtonWithOutPlaceHolder(View buttonContainer, FrameLayout.LayoutParams lp,
                                                             boolean isSearchResults) {
        if (cachedButtonContainerMinimumHeight == -1) {
            cachedButtonContainerMinimumHeight = buttonContainer.getMinimumHeight();
        }

        if (cachedLayoutParams == null) {
            cachedLayoutParams = lp;
        }

        if (isSearchResults) {
            buttonContainer.setMinimumHeight(0);
            buttonContainer.setLayoutParams(EMPTY_LAYOUT_PARAMS);
            buttonContainer.setVisibility(View.GONE);
        } else {
            buttonContainer.setMinimumHeight(cachedButtonContainerMinimumHeight);
            buttonContainer.setLayoutParams(cachedLayoutParams);
            buttonContainer.setVisibility(View.VISIBLE);
        }
    }

    /**
     * Injection point.
     */
    public static void hideSubscribedChannelsBar(View view) {
        Utils.hideViewByRemovingFromParentUnderCondition(
                Settings.SUBSCRIBED_CHANNELS_BAR.get() == SubscribedChannelsBar.HIDE, view);
    }

    /**
     * Injection point.
     */
    public static int hideSubscribedChannelsBar(int original) {
        return Settings.SUBSCRIBED_CHANNELS_BAR.get() == SubscribedChannelsBar.HIDE
                ? 0
                : original;
    }

    /**
     * Injection point.
     */
    public static void hideSyncButton(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_SYNC_BUTTON, view);
    }

    /**
     * Injection point.
     *
     * @return If the player controls should not be shown by a vertical drag.
     */
    public static boolean hideTapAndHoldGradient() {
        if (!Settings.HIDE_TAP_AND_HOLD_GRADIENT.get()) {
            return false;
        }
        if (tapAndHoldActive) {
            return true;
        }
        if (!tapAndHoldGradientGrace) {
            return false;
        }

        final long now = System.nanoTime();
        if (now - tapAndHoldEndNanos > TAP_AND_HOLD_GRADIENT_MAX_NANOS
                || now - lastPanelDragNanos > TAP_AND_HOLD_DRAG_GAP_NANOS) {
            tapAndHoldGradientGrace = false;
            return false;
        }

        lastPanelDragNanos = now;
        return true;
    }

    /**
     * Injection point.
     *
     * @param typedString   Keywords typed in the search bar.
     * @return              Whether the setting is enabled and the typed string is empty.
     */
    public static boolean hideYouMayLikeSection(String typedString) {
        return Settings.HIDE_YOU_MAY_LIKE_SECTION.get()
                // The 'You may like' section is only visible when no search terms are entered.
                // To avoid unnecessary collection traversals, filtering is performed only when the typedString is empty.
                && Utils.isEmpty(typedString);
    }

    /**
     * @return If the text is the text of a part of the metadata of a card (lockup.e).
     */
    public static boolean isCardMetadataText(ProtoNode text) {
        return text.pathEndsWith(CONTENT_METADATA_FIELD, METADATA_ROW_FIELD, METADATA_PART_FIELD,
                METADATA_PART_TEXT_FIELD, METADATA_PART_TEXT_CONTENT_FIELD);
    }

    /**
     * @return If the text is the view count of the metadata of a card, which has the play icon.
     */
    public static boolean isCardViewCountText(ProtoNode text) {
        if (!isCardMetadataText(text)) {
            return false;
        }
        ProtoNode attributedText = text.getParent();
        return attributedText != null && isCardViewCountPart(attributedText.getParent());
    }

    private static boolean isCardViewCountPart(@Nullable ProtoNode part) {
        if (part == null || part.getFieldNumber() != METADATA_PART_FIELD) {
            return false;
        }
        ProtoNode icon = ProtoNode.field(part.children, METADATA_PART_ICON_FIELD);
        ProtoNode iconName = icon == null ? null : ProtoNode.field(icon.children, METADATA_PART_ICON_NAME_FIELD);
        return iconName != null && iconName.isText() && iconName.getText().contains(VIEW_COUNT_ICON);
    }

    /**
     * Injection point.
     *
     * @return If every element in a box of the fullscreen engagement panel was filtered,
     *         so the empty box with its rounded border is collapsed, such as with "Hide channel bar".
     */
    public static boolean isEngagementPanelBoxEmpty(ViewGroup box) {
        final int count = box.getChildCount();
        if (count == 0) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            View child = box.getChildAt(i);
            if (child.getVisibility() != View.GONE && child.getMeasuredHeight() > 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * The filter also has the items Morphe adds to the menus of feed videos.
     *
     * @param menuTitle Name of the item, without a changing part such as the size of the queue.
     */
    public static boolean shouldHideInjectedFeedFlyoutItem(String menuTitle) {
        if (!isPatchIncluded() || !Settings.HIDE_FEED_FLYOUT_MENU.get()) {
            return false;
        }
        flyoutMenuNames.add(menuTitle);
        return isFlyoutMenuFiltered(menuTitle);
    }

    /**
     * The download item shows a placeholder while the state of the download is loaded in the background,
     * and the app then replaces the placeholder with the items of that state, such as the download item
     * or the items of a downloaded video. The placeholder is therefore never filtered, otherwise the menu
     * leaves it out and never shows the items it is replaced with. Those items are filtered instead.
     */
    public static boolean isFlyoutMenuFiltered(String menuTitle) {
        for (String filter : flyoutMenuFilterStrings) {
            if (menuTitle.equalsIgnoreCase(filter)) {
                return true;
            }
        }

        return false;
    }

    /**
     * @return If the Hide layout components patch is included, so its settings can be changed.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @param searchTerm    This class contains information related to search terms.
     *                      The {@code toString()} method of this class overrides the search term.
     * @param endpoint      Endpoint related with the search term.
     *                      For search history, this value is:
     *                      '/complete/deleteitems?client=youtube-android-pb&delq=${searchTerm}&deltok=${token}'.
     *                      For search suggestions, this value is null or empty.
     * @return              Whether search term is a search history or not.
     */
    public static boolean isSearchHistory(Object searchTerm, String endpoint) {
        boolean isSearchHistory = endpoint != null && endpoint.contains("/delete");
        if (!isSearchHistory) {
            Logger.printDebug(() -> "Remove search suggestion: " + searchTerm);
        }
        return isSearchHistory;
    }

    /**
     * Injection point.
     */
    public static SpannableString modifyFeedSubtitleSpan(SpannableString subtitle, float truncationDimension) {
        // Before the view count is hidden, so the Feed view count patch can still find it.
        SpannableString original = FeedViewCountPatch.onFeedSubtitleCreated(subtitle);
        try {
            final boolean hideViewCount = Settings.HIDE_VIEW_COUNT.get();
            final boolean hideUploadTime = Settings.HIDE_UPLOAD_TIME.get();
            if (!hideViewCount && !hideUploadTime) {
                return original;
            }

            // Applies only for these specific dimensions.
            if (truncationDimension == 16f || truncationDimension == 42f) {
                int[] sections = getDelimitedSubtitleSections(original);
                if (sections == null) {
                    sections = getIconSubtitleSections(original);
                }
                if (sections == null) {
                    return original;
                }

                SpannableString replacement = new SpannableString(
                        removeSubtitleSections(original, sections, hideViewCount, hideUploadTime));
                Logger.printDebug(() -> "Replacing feed subtitle span: " + original + " with: " + replacement);

                return replacement;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "modifyFeedSubtitleSpan failure", ex);
        }

        return original;
    }

    /**
     * Injection point.
     * <p>
     * Called when a RenderNext text is created. Removes the view count and the upload time from the texts
     * below the titles of the RenderNext cards, such as "Channel   1.2M   3d ago",
     * which are not created by {@link #modifyFeedSubtitleSpan(SpannableString, float)}.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        try {
            final boolean sanitizeVideoSubtitle = Settings.SANITIZE_VIDEO_SUBTITLE.get();
            final boolean hideViewCount = Settings.HIDE_VIEW_COUNT.get();
            final boolean hideUploadTime = Settings.HIDE_UPLOAD_TIME.get();
            if ((!sanitizeVideoSubtitle && !hideViewCount && !hideUploadTime) || text == null
                    || !RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                return text;
            }

            if (sanitizeVideoSubtitle
                    && Utils.startsWithAny(contextInterface.patch_getIdentifier(), VIDEO_METADATA_TEMPLATE)) {
                text = sanitizeVideoSubtitle(text);
            }
            if (!hideViewCount && !hideUploadTime) {
                return text;
            }

            int[] sections = FeedViewCountPatch.findSubtitleSections(text);
            if (sections == null) {
                return text;
            }

            // Before the view count is hidden, so the Feed view count patch can still find it.
            SpannableString original = FeedViewCountPatch.onFeedSubtitleCreated(new SpannableString(text));
            SpannableString replacement = new SpannableString(
                    removeSubtitleSections(original, sections, hideViewCount, hideUploadTime));
            Logger.printDebug(() -> "Replacing RenderNext subtitle: " + original + " with: " + replacement);
            return replacement;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }

        return text;
    }

    private static CharSequence sanitizeVideoSubtitle(CharSequence text) {
        if (!(text instanceof Spanned)) {
            return text;
        }

        SpannableStringBuilder builder = new SpannableStringBuilder(text);
        for (CharacterStyle span : builder.getSpans(0, builder.length(), CharacterStyle.class)) {
            final int start = builder.getSpanStart(span);
            final int end = builder.getSpanEnd(span);
            if (start < 0 || (start == 0 && end == builder.length())) {
                continue;
            }
            if (span instanceof ImageSpan || (span instanceof CharacterStyle && !(span instanceof ClickableSpan)
                    && !(span instanceof ForegroundColorSpan) && !(span instanceof MetricAffectingSpan))) {
                builder.delete(start, end);
            }
        }

        if (builder.length() == text.length()) {
            return text;
        }
        Logger.printDebug(() -> "Sanitized RenderNext video subtitle: " + text + " to: " + builder);
        return new SpannableString(builder);
    }

    /**
     * @param sections The start and end index of the view count, and the start index of the upload time.
     *                 The view count section includes a separator, so no separator is left alone.
     * @return A copy of the subtitle, which keeps its spans, without the sections that are hidden.
     */
    private static SpannableStringBuilder removeSubtitleSections(CharSequence subtitle, int[] sections,
                                                                 boolean hideViewCount, boolean hideUploadTime) {
        SpannableStringBuilder builder = new SpannableStringBuilder(subtitle);
        if (hideUploadTime) {
            builder.delete(sections[2], subtitle.length());
        }
        if (hideViewCount) {
            builder.delete(sections[0], Math.min(sections[1], builder.length()));
        }
        return builder;
    }

    /**
     * Subtitle with delimiters, such as "Channel · 1M views · 2 days ago",
     * or without the channel name, such as "1M views • 2 years ago" of the videos of a show.
     *
     * @return The start and end index of the view count, and the start index of the upload time,
     *         or null if not found.
     */
    @Nullable
    private static int[] getDelimitedSubtitleSections(CharSequence subtitle) {
        for (String delimiter : SUBTITLE_DELIMITERS) {
            final int delimiterLength = delimiter.length();

            final int firstDelimiterIndex = TextUtils.indexOf(subtitle, delimiter);
            if (firstDelimiterIndex < 0) {
                continue;
            }

            final int secondDelimiterIndex = TextUtils.indexOf(subtitle, delimiter,
                    firstDelimiterIndex + delimiterLength);
            if (secondDelimiterIndex < 0) {
                // The view count starts with a digit, unlike a channel name.
                if (firstDelimiterIndex == 0 || !Character.isDigit(subtitle.charAt(0))) {
                    return null;
                }
                return new int[]{0, firstDelimiterIndex + delimiterLength, firstDelimiterIndex};
            }

            // Ensure there is exactly 2 delimiters.
            if (TextUtils.indexOf(subtitle, delimiter, secondDelimiterIndex + delimiterLength) >= 0) {
                return null;
            }

            return new int[]{firstDelimiterIndex, secondDelimiterIndex, secondDelimiterIndex};
        }

        return null;
    }

    /**
     * Subtitle with an icon before the view count, such as "Channel   [icon]1M   2d ago".
     * The sections are separated by spaces, and the icon is drawn over some of them.
     * The channel name can also have an icon, such as the badge of an official artist channel.
     * The videos of a playlist can show no channel name, or no view count, such as "Channel   2d ago".
     *
     * @return The start and end index of the view count, and the start index of the upload time,
     *         or null if not found.
     */
    @Nullable
    private static int[] getIconSubtitleSections(Spanned subtitle) {
        // The icon of the view count is the last icon.
        ImageSpan viewCountIcon = null;
        for (ImageSpan icon : subtitle.getSpans(0, subtitle.length(), ImageSpan.class)) {
            if (viewCountIcon == null || subtitle.getSpanStart(icon) > subtitle.getSpanStart(viewCountIcon)) {
                viewCountIcon = icon;
            }
        }

        // The upload time starts with the spaces after the view count, or after the channel name.
        final int uploadTimeStartIndex = TextUtils.indexOf(subtitle, ICON_SUBTITLE_SEPARATOR,
                viewCountIcon == null ? 0 : subtitle.getSpanEnd(viewCountIcon));
        if (uploadTimeStartIndex <= 0) {
            return null;
        }
        int uploadTimeTextIndex = uploadTimeStartIndex;
        while (uploadTimeTextIndex < subtitle.length() && subtitle.charAt(uploadTimeTextIndex) == ' ') {
            uploadTimeTextIndex++;
        }
        if (TextUtils.indexOf(subtitle, ICON_SUBTITLE_SEPARATOR, uploadTimeTextIndex) >= 0) {
            return null;
        }

        if (viewCountIcon == null) {
            // No view count.
            return new int[]{uploadTimeStartIndex, uploadTimeStartIndex, uploadTimeStartIndex};
        }

        // The view count starts with the spaces before its icon.
        int viewCountStartIndex = subtitle.getSpanStart(viewCountIcon);
        while (viewCountStartIndex > 0 && subtitle.charAt(viewCountStartIndex - 1) == ' ') {
            viewCountStartIndex--;
        }

        // Without a channel name, the spaces after the view count are removed with it.
        final int viewCountEndIndex = viewCountStartIndex == 0 ? uploadTimeTextIndex : uploadTimeStartIndex;

        return new int[]{viewCountStartIndex, viewCountEndIndex, uploadTimeStartIndex};
    }

    /**
     * Injection point.
     * <p>
     * The view count of a video of a list of native views, such as the watch history.
     * Without it, the app shows only the upload time, or no text if the video has none.
     */
    @Nullable
    public static CharSequence hideCompactVideoViewCount(@Nullable CharSequence viewCount) {
        return Settings.HIDE_VIEW_COUNT.get() ? null : viewCount;
    }

    /**
     * Injection point.
     *
     * @param texts Upload time, delimiter, and view count of a video of the watch history.
     *              The view count is null if {@link #hideCompactVideoViewCount(CharSequence)} hides it.
     */
    public static CharSequence concatHistoryVideoText(CharSequence[] texts) {
        return texts[2] == null ? texts[0] : TextUtils.concat(texts);
    }

    /**
     * Injection point.
     * <p>
     * The metadata of the videos of a playlist, such as "1M views • 2 years ago",
     * which 20.51 and lower show in a text view of its own.
     */
    public static void modifyPlaylistVideoMetadata(@Nullable TextView view) {
        if (view == null) {
            return;
        }

        CharSequence text = view.getText();
        CharSequence replacement = modifyPlaylistVideoMetadata(text);
        if (replacement != text) {
            view.setText(replacement);
        }
    }

    /**
     * Injection point.
     * <p>
     * The metadata of the videos of the playlist panel of the player, such as "1M" and "2y ago".
     */
    @Nullable
    public static CharSequence modifyPlaylistVideoMetadata(@Nullable CharSequence text) {
        try {
            final boolean hideViewCount = Settings.HIDE_VIEW_COUNT.get();
            final boolean hideUploadTime = Settings.HIDE_UPLOAD_TIME.get();
            if ((!hideViewCount && !hideUploadTime) || text == null) {
                return text;
            }

            int[] sections = getDelimitedSubtitleSections(text);
            if (sections == null || sections[0] != 0) {
                return text;
            }

            SpannableStringBuilder builder = removeSubtitleSections(text, sections, hideViewCount, hideUploadTime);
            Logger.printDebug(() -> "Replacing playlist video metadata: " + text + " with: " + builder);
            return builder;
        } catch (Exception ex) {
            Logger.printException(() -> "modifyPlaylistVideoMetadata failure", ex);
            return text;
        }
    }

    /**
     * Injection point.
     * <p>
     * The metadata of the videos of channel pages, such as "1M · 2d ago", which is not created
     * by {@link #modifyFeedSubtitleSpan(SpannableString, float)}.
     */
    public static CharSequence modifyVideoMetadataText(ContextInterface context, CharSequence text) {
        try {
            final boolean hideViewCount = Settings.HIDE_VIEW_COUNT.get();
            final boolean hideUploadTime = Settings.HIDE_UPLOAD_TIME.get();
            if ((!hideViewCount && !hideUploadTime) || text == null
                    || !Utils.contains(context.patch_getPathBuilder(), VIDEO_METADATA_CONTENT_PATH)) {
                return text;
            }

            // Only the view count and the upload time, without the channel name.
            int[] sections = getDelimitedSubtitleSections(text);
            if (sections == null || sections[0] != 0) {
                return text;
            }

            SpannableStringBuilder builder = removeSubtitleSections(text, sections, hideViewCount, hideUploadTime);
            if (hideUploadTime && !hideViewCount) {
                // The app does not show a text of two characters or fewer here, such as "1M",
                // so a space that is not trimmed is kept.
                builder.append('\u00A0');
            }

            Logger.printDebug(() -> "Replacing video metadata: " + text + " with: " + builder);
            return builder;
        } catch (Exception ex) {
            Logger.printException(() -> "modifyVideoMetadataText failure", ex);
            return text;
        }
    }

    /**
     * Injection point.
     */
    public static void onTapAndHoldEnd() {
        if (tapAndHoldActive) {
            // The drag that follows the hold shows the player controls and their gradient. The app
            // reports the hold end before that, so keep hiding the gradient while the drag runs.
            final long now = System.nanoTime();
            tapAndHoldEndNanos = now;
            lastPanelDragNanos = now;
            tapAndHoldGradientGrace = true;
        }
        tapAndHoldActive = false;
    }

    /**
     * Injection point.
     */
    public static void onTapAndHoldStart() {
        tapAndHoldActive = true;
    }

    /**
     * Injection point.
     */
    public static void setBrowseId(@Nullable String id) {
        browseId = id == null ? "" : id;
        // The elements logged after this are of this page.
        Logger.printDebug(() -> "Page shown: " + browseId);
        UnwatchedVideosButton.refresh();
    }

    /**
     * Injection point.
     * <p>
     * Called before the channel tabs are copied into the tab list.
     *
     * @param tabs         Tab list that hidden channel tabs are removed from.
     * @param originalTabs All channel tabs, including tabs that are later hidden.
     */
    public static void setChannelTabs(List<?> tabs, List<?> originalTabs) {
        channelTabs = tabs;
        originalChannelTabs = new ArrayList<>(originalTabs);
    }

    /**
     * Injection point.
     */
    public static void setDoodleDrawable(ImageView imageView, Drawable original) {
        Drawable replacement = HIDE_YOUTUBE_DOODLES_ENABLED
                ? ChangeHeaderPatch.getDrawable(original)
                : original;
        imageView.setImageDrawable(replacement);
    }

    /**
     * Injection point.
     * Removes the data of the hidden buttons below the posts, so the post lays out the other buttons
     * without the space of the hidden ones, and turns on the grouped layout of the buttons.
     * The template of the post leaves out a button without its data in every layout, also in the layouts of other
     * accounts, which the paths of the Litho filters may not match
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/4367">...</a>).
     */
    public static byte[] setPostButtons(byte[] bytes) {
        try {
            final boolean enforced = Settings.POST_BUTTONS_LAYOUT.get() == PostButtonsLayout.ENFORCED;
            final boolean hideLikeDislike =
                    Settings.POST_LIKE_DISLIKE_BUTTONS.get() == PostLikeDislikeButtons.HIDE;
            final boolean hideShare = Settings.HIDE_POST_SHARE_BUTTON.get();
            final boolean hideComment = Settings.HIDE_POST_COMMENT_BUTTON.get();
            if ((!enforced && !hideLikeDislike && !hideShare && !hideComment)
                    || !postBuffer.check(bytes).isFiltered()) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            // The data of the buttons is found by the command of the comment button, at any depth, such as in the
            // layouts that wrap another layout of the post. The posts without comments are found by the paths of
            // the known layouts.
            List<ProtoNode> postButtons = new ArrayList<>();
            for (ProtoNode text : ProtoNode.textNodes(element)) {
                if (text.getText().startsWith(POST_COMMENTS_COMMAND_PREFIX)
                        && text.pathEndsWith(POST_COMMENTS_COMMAND_PATH)) {
                    ProtoNode buttons = text;
                    for (int i = 0; i < POST_COMMENTS_COMMAND_PATH.length && buttons != null; i++) {
                        buttons = buttons.getParent();
                    }
                    if (buttons != null && !postButtons.contains(buttons)) {
                        postButtons.add(buttons);
                    }
                }
            }
            for (ProtoNode buttons : ProtoNode.findMessages(element, POST_BUTTONS_PATH)) {
                assert (buttons.getParent() != null ? buttons.getParent().getParent() : null) != null;
                ProtoNode model = buttons.getParent().getParent().getParent();
                // Only the buttons data of a post model, which has the share or the comment button.
                if (model != null && model.getFieldNumber() >= POST_MODEL_MIN_FIELD && buttons.children != null
                        && (ProtoNode.field(buttons.children, POST_SHARE_BUTTON_FIELD) != null
                        || ProtoNode.field(buttons.children, POST_COMMENT_BUTTON_FIELD) != null)
                        && !postButtons.contains(buttons)) {
                    postButtons.add(buttons);
                }
            }
            for (ProtoNode buttons : ProtoNode.findMessages(element, WIDE_POST_BUTTONS_PATH)) {
                if (!postButtons.contains(buttons)) {
                    postButtons.add(buttons);
                }
            }

            boolean modified = false;
            for (ProtoNode buttons : postButtons) {
                List<ProtoNode> fields = buttons.children;
                if (fields == null) {
                    continue;
                }

                // The wide layout shows the comment and the share buttons with flags.
                ProtoNode showComment = ProtoNode.field(fields, WIDE_POST_SHOW_COMMENT_BUTTON_FIELD);
                ProtoNode showShare = ProtoNode.field(fields, WIDE_POST_SHOW_SHARE_BUTTON_FIELD);
                if (buttons.pathEndsWith(WIDE_POST_BUTTONS_PATH)
                        || (showComment != null && showComment.getVarint() != null)
                        || (showShare != null && showShare.getVarint() != null)) {
                    for (ProtoNode field : new ArrayList<>(fields)) {
                        final int fieldNumber = field.getFieldNumber();
                        if (hideLikeDislike && (fieldNumber == WIDE_POST_LIKE_BUTTON_FIELD
                                || fieldNumber == WIDE_POST_DISLIKE_BUTTON_FIELD)) {
                            field.remove();
                            modified = true;
                        } else if (((hideComment && fieldNumber == WIDE_POST_SHOW_COMMENT_BUTTON_FIELD)
                                || (hideShare && fieldNumber == WIDE_POST_SHOW_SHARE_BUTTON_FIELD))
                                && field.getVarint() != null) {
                            field.setVarint(0);
                            modified = true;
                        }
                    }
                    continue;
                }

                for (ProtoNode field : new ArrayList<>(fields)) {
                    final int fieldNumber = field.getFieldNumber();
                    if ((hideLikeDislike && fieldNumber == POST_LIKE_DISLIKE_BUTTONS_FIELD)
                            || (hideShare && fieldNumber == POST_SHARE_BUTTON_FIELD)
                            || (hideComment && fieldNumber == POST_COMMENT_BUTTON_FIELD)) {
                        field.remove();
                        modified = true;
                    }
                }

                if (enforced && ProtoNode.field(fields, POST_GROUPED_LAYOUT_FIELD) == null) {
                    byte[] data = ProtoNode.write(fields);
                    byte[] grouped = Arrays.copyOf(data, data.length + POST_GROUPED_LAYOUT_BYTES.length);
                    System.arraycopy(POST_GROUPED_LAYOUT_BYTES, 0, grouped, data.length, POST_GROUPED_LAYOUT_BYTES.length);
                    buttons.setPayload(grouped);
                    modified = true;
                }
            }

            return modified ? ProtoNode.write(element) : bytes;
        } catch (Exception ex) {
            Logger.printException(() -> "setPostButtons failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * <p>
     * Older app targets always show the button next to the timestamp,
     * and show the chapter title in it separately.
     *
     * @return If the chapter title is shown.
     */
    public static boolean showTimeBarChapterTitle(boolean show) {
        return show && !Settings.HIDE_CHAPTERS_BUTTON.get();
    }

    /**
     * Injection point.
     * <p>
     * The button next to the timestamp shows the chapter title, or 'In this video'
     * (which opens the transcript) for videos without chapters.
     *
     * @param show      If YouTube shows the button.
     * @param isChapter If the button shows the chapter title.
     * @return If the button is shown.
     */
    public static boolean showTimeBarEntryPoint(boolean show, boolean isChapter) {
        if (!show) {
            return false;
        }
        return isChapter
                ? !Settings.HIDE_CHAPTERS_BUTTON.get()
                : !Settings.HIDE_IN_THIS_VIDEO_BUTTON.get();
    }

    /**
     * Injection point.
     * <p>
     * Older app targets always show the button next to the timestamp,
     * and show 'In this video' in it separately.
     *
     * @return If 'In this video' is shown.
     */
    public static boolean showTimeBarInThisVideo(boolean show) {
        return show && !Settings.HIDE_IN_THIS_VIDEO_BUTTON.get();
    }

    /**
     * Injection point.
     */
    public static boolean showWatermark() {
        return !Settings.HIDE_CHANNEL_WATERMARK.get();
    }
}
