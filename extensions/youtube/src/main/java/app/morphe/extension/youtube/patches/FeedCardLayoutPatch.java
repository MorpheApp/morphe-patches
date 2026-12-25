/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3768
 * https://github.com/MorpheApp/morphe-patches/pull/3769
 * https://github.com/MorpheApp/morphe-patches/pull/3801
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 * https://github.com/MorpheApp/morphe-patches/pull/6849
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.youtube.shared.LikeCommands.LIKE_STATUS_INDIFFERENT;
import static app.morphe.extension.youtube.shared.LikeCommands.LIKE_STATUS_LIKE;

import android.net.Uri;
import android.util.Base64;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.IconOuterClass.Icon;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AccessibilityContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ActionButton;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AddToPlaylistButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AddToPlaylistEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AttachmentRun;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AttributedText;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AvatarImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AvatarImageSource;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AvatarStackViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AvatarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AvatarViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CardLayoutExperiments;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ChannelAvatar;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ClientResource;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CollectionStackColors;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CommandContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentMetadata;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentMetadataViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.DecoratedAvatarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementsExperiments;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeStatusEntity;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupExperiments;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupInlinePlayback;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupMetadata;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupMetadataViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupPadding;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.MetadataPart;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.MetadataRow;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.OpenPopupAction;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.RendererContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.TextStyle;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadge;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadgeIcon;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadgeIconSource;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadgeViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBottomOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailElementOverlay;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlay;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlayProgressBar;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlayProgressBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoThumbnail;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextStyle;
import app.morphe.extension.youtube.innertube.PlaylistEdit;
import app.morphe.extension.youtube.patches.components.LayoutComponentsFilter;
import app.morphe.extension.youtube.patches.theme.SeekbarColorPatch;
import app.morphe.extension.youtube.patches.utils.ElementTemplate;
import app.morphe.extension.youtube.patches.utils.Elements;
import app.morphe.extension.youtube.patches.utils.EntityKeys;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.LikeCommands;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * YouTube shows the feed videos as cards (lockup.e) to the accounts of an A/B test,
 * and with the classic layout (video_lockup_with_attachment.e) to everyone else.
 * Converts the feed videos to the layout chosen in the settings. The converted cards are drawn
 * only by the template of YouTube.
 */
@SuppressWarnings("unused")
public class FeedCardLayoutPatch {

    public enum FeedCardLayout {
        /**
         * The layout that the server sends to the account.
         */
        DEFAULT(false, false, false),
        CLASSIC(false, false, false),
        CARDS(true, false, false),
        CARDS_WITH_ACTION_BUTTONS(true, true, false),
        /**
         * Cards with a background that fades from the colors of the avatar of the channel.
         */
        CARDS_WITH_AVATAR_GLOW(true, false, true),
        CARDS_WITH_ACTION_BUTTONS_AND_AVATAR_GLOW(true, true, true);

        final boolean cards;
        final boolean actionButtons;
        final boolean avatarGlow;

        FeedCardLayout(boolean cards, boolean actionButtons, boolean avatarGlow) {
            this.cards = cards;
            this.actionButtons = actionButtons;
            this.avatarGlow = avatarGlow;
        }
    }

    private static final FeedCardLayout LAYOUT = Settings.FEED_CARD_LAYOUT.get();
    private static final boolean CLASSIC_LAYOUT = LAYOUT == FeedCardLayout.CLASSIC;

    /**
     * Template names without the end of the extension, as YouTube sends the same templates with the extension ".eml",
     * or ".e" in a newer A/B test, followed by "|hash" or by a suffix and "|hash", such as ".eml-fe|hash" or ".e-w|hash".
     */
    private static final String CLASSIC_TEMPLATE_NAME = "video_lockup_with_attachment.e";
    private static final String CARD_TEMPLATE_NAME = "lockup.e";
    private static final String THUMBNAIL_BOTTOM_OVERLAY_TEMPLATE_NAME = "thumbnail_bottom_overlay.e";

    /**
     * Templates of the feed videos, with the field of their model and the known fields of the model
     * where the theme and the capabilities are written when the element is bound.
     */
    private static final ElementTemplate CLASSIC_TEMPLATE = new ElementTemplate(
            CLASSIC_TEMPLATE_NAME, null, 232954548, 6, 29);
    private static final ElementTemplate CARD_TEMPLATE = new ElementTemplate(
            CARD_TEMPLATE_NAME, null, 413471385, 4, 6);
    /**
     * Bottom overlay of the thumbnails, with the same model of the cards.
     */
    private static final ElementTemplate THUMBNAIL_BOTTOM_OVERLAY_TEMPLATE = new ElementTemplate(
            THUMBNAIL_BOTTOM_OVERLAY_TEMPLATE_NAME, null, 413471385, 4, 6);

    private static final int LOCKUP_CONTENT_TYPE_VIDEO = 1;
    private static final int LOCKUP_CONTENT_TYPE_PLAYLIST = 2;
    private static final int LOCKUP_CONTENT_TYPE_SHORT = 3;
    /**
     * Playlist whose videos are the lessons of a course.
     */
    private static final int LOCKUP_CONTENT_TYPE_COURSE = 21;
    /**
     * Browse id of the playlist pages, followed by the playlist id.
     */
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";
    private static final String MIX_PLAYLIST_ID_PREFIX = "RD";
    /**
     * Parameter of the playlist id in the url of the mixes and the playlists.
     */
    private static final String PLAYLIST_URL_PARAMETER = "list";
    /**
     * Path of the url of the playlists.
     */
    private static final String PLAYLIST_URL_PATH = "/playlist";
    /**
     * Values of the playlists and the mixes of the classic layout.
     */
    private static final int PLAYLIST_BADGE_ICON_TYPE = 4;
    private static final int MIX_BADGE_ICON_TYPE = 8;
    /**
     * Size of the channel avatar of the feed videos. The avatars of a collaboration have no size.
     */
    private static final int CLASSIC_AVATAR_IMAGE_SIZE = 3;
    private static final int COLLECTION_BADGE_COLOR = 0xCC595959;
    private static final int COLLECTION_BADGE_DARK_COLOR = 0xCC232323;
    private static final int COLLECTION_STACK_FRONT_COLOR = 0xCC999999;
    private static final int COLLECTION_STACK_BACK_COLOR = 0xCC8C8C8C;
    private static final int ACTION_ADD_VIDEO = PlaylistEdit.PlaylistEditActionType.ACTION_ADD_VIDEO_VALUE;

    /**
     * Title text style of the cards (medium weight), the one of the cards sent by YouTube.
     */
    private static final int CARD_TITLE_STYLE = 4;
    /**
     * The converted cards fill the width of the list, the same as the cards sent by YouTube.
     * The lists of the classic layout add no space between the cards, so the cards have the space below them.
     */
    private static final int CARD_BOTTOM_PADDING_DP = 12;
    private static final LockupPadding CARD_PADDING = LockupPadding.newBuilder()
            .setBottom(CARD_BOTTOM_PADDING_DP)
            .build();
    private static final int BUTTON_STYLE_MONO = 9;
    private static final int BUTTON_TYPE_TEXT = 3;
    private static final int BUTTON_SIZE_COMPACT = 2;
    /**
     * Size and icon style of the action buttons of the cards sent by YouTube, which draw the bold icons larger.
     */
    private static final int ACTION_BUTTON_SIZE = 1;
    private static final int ACTION_BUTTON_ICON_STYLE = 1;
    private static final int THUMBNAIL_BADGE_STYLE_DEFAULT = 1;
    private static final int THUMBNAIL_BADGE_STYLE_LIVE = 2;
    private static final int THUMBNAIL_PROGRESS_BAR_STYLE_EDGE = 3;
    private static final int LIKE_STATUS_ENTITY_TYPE = 62;

    /**
     * Fields of the innertube commands.
     */
    private static final int SHOW_ENGAGEMENT_PANEL_ENDPOINT_FIELD = 138681778;
    private static final int SHOW_ENGAGEMENT_PANEL_ENDPOINT_PANEL_ID_FIELD = 1;
    private static final int SHOW_ENGAGEMENT_PANEL_ENDPOINT_PANEL_FIELD = 2;
    private static final int SHOW_ENGAGEMENT_PANEL_ENDPOINT_IDENTIFIER_FIELD = 10;
    /**
     * Fields of the engagement panels, such as the comments panel.
     */
    private static final int ENGAGEMENT_PANEL_SECTION_LIST_RENDERER_FIELD = 138681066;
    private static final int ENGAGEMENT_PANEL_PANEL_ID_FIELD = 1;
    private static final int ENGAGEMENT_PANEL_HEADER_FIELD = 2;
    private static final int ENGAGEMENT_PANEL_TITLE_HEADER_RENDERER_FIELD = 138681548;
    private static final int ENGAGEMENT_PANEL_CONTENT_FIELD = 3;
    private static final int ENGAGEMENT_PANEL_VE_TYPE_FIELD = 5;
    private static final int ENGAGEMENT_PANEL_COMMENTS_VE_TYPE = 76278;
    private static final int SECTION_LIST_RENDERER_FIELD = 49399797;
    private static final int SECTION_LIST_TARGET_ID_FIELD = 17;
    private static final int CONTINUATION_DATA_FIELD = 60487319;
    private static final int COMMENTS_TOKEN_VIDEO_ID_FIELD = 4;
    private static final int ENGAGEMENT_PANEL_VISIBILITY_FIELD = 9;
    private static final int ENGAGEMENT_PANEL_VISIBILITY_EXPANDED = 1;
    private static final int ENGAGEMENT_PANEL_IDENTIFIER_FIELD = 18;
    private static final int ENGAGEMENT_PANEL_REPLACE_FIELD = 20;
    private static final int ENGAGEMENT_PANEL_IDENTIFIER_SURFACE_FIELD = 1;
    private static final int ENGAGEMENT_PANEL_IDENTIFIER_TAG_FIELD = 3;
    /**
     * The panels of this surface can be shown over the feed, and load their content with 'next' requests,
     * as the comments of Shorts.
     */
    private static final int ENGAGEMENT_PANEL_SURFACE_SHORTS = 4;

    /**
     * Comments panel of the watch page. Newer clients use the first id.
     */
    private static final String[] COMMENTS_PANEL_IDS = {"comment-item-section", "engagement-panel-comments-section"};
    /**
     * Start of the ids of the replies panels that the comments open, such as 'FEcomment_watch_replies_panel'.
     */
    private static final String COMMENT_REPLIES_PANEL_ID_PREFIX = "FEcomment";
    private static final String ENGAGEMENT_PANEL_SURFACE_UNKNOWN = "ENGAGEMENT_PANEL_SURFACE_UNKNOWN";

    private static final StringRef COMMENTS_TITLE = StringRef.sfc("morphe_comments_screen_title");
    private static final StringRef SAVE_TO_WATCH_LATER = StringRef.sfc("morphe_save_to_watch_later_title");
    private static final StringRef SAVE_TO_PLAYLIST = StringRef.sfc("accessibility_save_to_playlists");

    /** The size at the start of the parameters of the url of an avatar, such as "=s68-c-k-c0x00ffffff-no-rj". */
    private static final Pattern AVATAR_URL_SIZE_PATTERN = Pattern.compile("=s\\d+-(?!fSoften)");
    /** Pixels of the sources added to the avatar of the cards with a glow, see {@link #withGlowImage(LockupImage)}. */
    private static final int SHARP_AVATAR_SIZE = 240;
    /** The server blurs by a number of pixels, so the shapes of a larger image can still be seen. */
    private static final int GLOW_IMAGE_SIZE = 128;
    /**
     * Thumbnail url, such as /vi/, /vi_webp/ or /vi_lc/ (localized thumbnails).
     */
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("/vi(?:_\\w+)?/([\\w-]{11})/");
    /**
     * Spaces of newer app versions, or the dot of older versions.
     */
    private static final Pattern METADATA_SEPARATOR_PATTERN = Pattern.compile(" {2,}| · ");

    /**
     * Link to the movies page, in the bytes of the movies.
     */
    private static final ByteTrieSearch moviesPageSearch = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes("FEstorefront")
    );
    /**
     * Thumbnails of the Shorts, the same that the Shorts filter looks for.
     */
    private static final ByteTrieSearch shortsThumbnailSearch = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes(
                    "/frame0.jpg",
                    "/oardefault.jpg",
                    "/oar1.jpg",
                    "/oar2.jpg",
                    "/oar3.jpg")
    );

    @Nullable
    private static Icons actionButtonIcons;
    /**
     * The engagement panel controller of the feed, which shows the comments panel of the cards.
     */
    private static WeakReference<Object> feedPanelController = new WeakReference<>(null);

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * @return If the feeds can show the cards that YouTube sends.
     */
    public static boolean feedShowsCards() {
        return !CLASSIC_LAYOUT;
    }

    /**
     * @return If a layout with cards is selected, whose cards can have the color of the page.
     */
    public static boolean usesCardLayout() {
        return isPatchIncluded() && LAYOUT.cards;
    }

    /**
     * @return If a layout with cards of one color is selected, and not with cards that fade from the colors of the avatar.
     */
    public static boolean usesPlainCardLayout() {
        return usesCardLayout() && !LAYOUT.avatarGlow;
    }

    /**
     * Injection point.
     * Called off the main thread for every resource that the app receives, such as a template,
     * before the elements of the same response are shown.
     *
     * @param identifier The name and the version of the resource, such as "lockup.eml-fe|a8d3a40ddfa892c1".
     */
    public static void onResourceReceived(@Nullable String identifier) {
        try {
            if (identifier == null) {
                return;
            }
            if (CLASSIC_LAYOUT) {
                CLASSIC_TEMPLATE.onReceived(identifier);
            } else if (LAYOUT.cards) {
                CARD_TEMPLATE.onReceived(identifier);
                THUMBNAIL_BOTTOM_OVERLAY_TEMPLATE.onReceived(identifier);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onResourceReceived failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static byte[] setFeedCardLayout(byte[] bytes) {
        if (LAYOUT == FeedCardLayout.DEFAULT) {
            return bytes;
        }

        try {
            if (LAYOUT.cards) {
                return setCardLayout(bytes);
            }

            // Every element is searched on the main thread, so the element is searched as a string in native code.
            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            if (!elementText.contains(CARD_TEMPLATE_NAME)) {
                // The classic elements that the server still sends give the current version of the template.
                if (CLASSIC_TEMPLATE.readsElements() && elementText.contains(CLASSIC_TEMPLATE_NAME)) {
                    ComponentType componentType = Element.parseFrom(bytes).getType().getComponentType();
                    CLASSIC_TEMPLATE.onElement(componentType.getTemplateConfig().getUriTemplateConfig().getUri(),
                            componentType.getSubscriptionConfig());
                }
                return bytes;
            }

            Element element = Element.parseFrom(bytes);
            ComponentType componentType = element.getType().getComponentType();
            String uri = componentType.getTemplateConfig().getUriTemplateConfig().getUri();
            ElementModel model = componentType.getModel();
            if (!ElementTemplate.isTemplate(uri, CARD_TEMPLATE_NAME) || !model.hasLockupModel()) {
                return bytes;
            }

            LockupModel card = model.getLockupModel();
            ComponentType converted = toClassic(componentType, card);
            if (converted == null) {
                // The other cards, such as the posts, have no classic layout, and the videos keep the card layout
                // while the version of the classic template is not known. The experiments of the card layout are
                // sent only to the accounts of the A/B test, so without them the card style is not drawn.
                // The videos also lose the buttons, which the classic layout does not have.
                ElementsExperiments experiments = card.getContext().getElementsExperiments();
                LockupModel withoutButtons = removeActionButtons(card);
                if (withoutButtons == null && !experiments.hasCardLayoutExperiments()) {
                    return bytes;
                }
                LockupModel classicCard = withoutButtons == null ? card : withoutButtons;
                converted = componentType.toBuilder()
                        .setModel(model.toBuilder().setLockupModel(classicCard.toBuilder()
                                .setContext(classicCard.getContext().toBuilder()
                                        .setElementsExperiments(experiments.toBuilder().clearCardLayoutExperiments()))))
                        .build();
            }

            return Elements.withComponent(element, converted).toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "setFeedCardLayout failure", ex);
        }

        return bytes;
    }

    /**
     * @return The bytes of the element, with the card layout if it is a feed video.
     */
    private static byte[] setCardLayout(byte[] bytes) throws IOException {
        // Every element is searched on the main thread, so the element is searched as a string in native code.
        String elementText = FeedVideoCardsPatch.getElementText(bytes);
        final boolean hasClassic = elementText.contains(CLASSIC_TEMPLATE_NAME);
        if (!hasClassic && !elementText.contains(CARD_TEMPLATE_NAME)) {
            return bytes;
        }

        Element element = Element.parseFrom(bytes);
        ComponentType componentType = element.getType().getComponentType();
        String uri = componentType.getTemplateConfig().getUriTemplateConfig().getUri();
        ElementModel model = componentType.getModel();
        ComponentType converted = null;
        if (hasClassic && ElementTemplate.isTemplate(uri, CLASSIC_TEMPLATE_NAME) && model.hasVideoWithContextModel()) {
            converted = toCard(bytes, componentType, model.getVideoWithContextModel());
        } else if (ElementTemplate.isTemplate(uri, CARD_TEMPLATE_NAME) && model.hasLockupModel()) {
            // The cards that the server sends give the current version of the template.
            if (CARD_TEMPLATE.readsElements()) {
                CARD_TEMPLATE.onElement(uri, componentType.getSubscriptionConfig());
            }
            converted = convertServerCard(componentType, model.getLockupModel());
        }
        if (converted == null) {
            return bytes;
        }

        return Elements.withComponent(element, converted).toByteArray();
    }

    /**
     * @return The video or the playlist of the classic layout as a card, or null if it keeps the classic layout,
     *         or if the version of the card template is not known.
     */
    @Nullable
    private static ComponentType toCard(byte[] bytes, ComponentType componentType, VideoWithContextModel classic)
            throws IOException {
        VideoWithContextData data = classic.getData();
        VideoData videoData = data.getVideoData();
        VideoThumbnail thumbnail = videoData.getThumbnail();

        // The compact items are rows of lists, such as the videos of a playlist or the 'Downloads' row
        // of the library. The cards have no attachment, such as the description and the 'Buy or rent'
        // button of the movies. The horizontal items, such as the search results on tablets, keep their layout.
        if (data.getCompact() || data.getHorizontal() || !data.getAttachment().isEmpty()
                || !videoData.getLockupMetadata().hasLockupMetadataViewModel()
                || isHiddenByFilter(bytes, thumbnail)) {
            return null;
        }

        String templateUri = CARD_TEMPLATE.getUri();
        if (templateUri == null) {
            return null;
        }

        // Playlists open their page, and show the number of videos instead of the duration.
        // The playlists below the player play their videos instead, and are known by their url.
        // Mixes open their first video, and show the mix badge instead of the duration.
        InnertubeCommandHolder onTap = InnertubeCommandHolder.parseFrom(data.getOnTap());
        Uri url = Uri.parse(videoData.getUrl());
        final boolean isMix = thumbnail.getIsMix();
        final boolean hasPlaylistPage = onTap.getInnertubeCommand().hasBrowseEndpoint();
        final boolean isPlaylist = isMix || hasPlaylistPage || PLAYLIST_URL_PATH.equals(url.getPath());
        String contentId = getContentId(onTap, url, thumbnail, isMix, hasPlaylistPage, isPlaylist);
        String badgeText = isPlaylist ? thumbnail.getVideoCountText() : thumbnail.getTimestampText();
        if (contentId == null || (isPlaylist && badgeText.isEmpty())) {
            return null;
        }

        InnertubeCommandHolder menuOnTap = InnertubeCommandHolder.parseFrom(data.getMenuOnTap());
        LockupMetadataViewModel.Builder metadata = videoData.getLockupMetadata().getLockupMetadataViewModel().toBuilder()
                .setTitleStyle(TextStyle.newBuilder().setStyle(CARD_TITLE_STYLE))
                .setMenuButton(ButtonViewModelHolder.newBuilder()
                        .setButtonViewModel(ButtonViewModel.newBuilder()
                                .setIconName("MORE_VERT")
                                .setAccessibilityText(data.getMenuAccessibilityText())
                                .setOnTap(menuOnTap)
                                .setStyle(BUTTON_STYLE_MONO)
                                .setType(BUTTON_TYPE_TEXT)
                                .setButtonSize(BUTTON_SIZE_COMPACT)));
        metadata.setMetadata(splitMetadataRow(metadata.getMetadata()));
        LockupImage image = getCardImage(videoData);
        if (image != null) {
            metadata.setImage(LAYOUT.avatarGlow && !isPlaylist ? withGlowImage(image) : image);
        }
        if (LAYOUT.actionButtons && !isPlaylist) {
            addActionButtons(metadata, contentId, menuOnTap);
        }

        LockupViewModel.Builder lockupViewModel = LockupViewModel.newBuilder()
                .setContentImage(ContentImage.newBuilder().setThumbnailViewModel(
                        cardThumbnail(componentType, classic, badgeText, isPlaylist)))
                .setMetadata(LockupMetadata.newBuilder().setLockupMetadataViewModel(metadata))
                .setContentId(contentId)
                .setContentType(isPlaylist ? LOCKUP_CONTENT_TYPE_PLAYLIST : LOCKUP_CONTENT_TYPE_VIDEO)
                .setRendererContext(RendererContext.newBuilder()
                        .setAccessibilityContext(AccessibilityContext.newBuilder()
                                .setLabel(data.getAccessibilityText()))
                        .setCommandContext(CommandContext.newBuilder().setOnTap(data.getOnTap())));
        // The cards play the video inline (feed autoplay) with the same commands of the classic layout.
        if (!data.getInlinePlayback().isEmpty()) {
            lockupViewModel.setInlinePlayback(LockupInlinePlayback.newBuilder()
                    .setInlinePlayback(data.getInlinePlayback()));
        }

        LockupModel card = LockupModel.newBuilder()
                .setViewModel(LockupViewModelHolder.newBuilder().setLockupViewModel(lockupViewModel))
                .setContext(withCardExperiments(classic.getContext(), !isPlaylist))
                .setEnvironment(classic.getEnvironment())
                .setPadding(CARD_PADDING)
                .build();

        return componentType.toBuilder()
                .setTemplateConfig(ElementTemplate.templateConfig(templateUri))
                .setModel(ElementModel.newBuilder().setLockupModel(card))
                .setSubscriptionConfig(CARD_TEMPLATE.subscriptionConfig(componentType.getSubscriptionConfig()))
                .build();
    }

    /**
     * The filters find the hidden Shorts, live streams, mix playlists, members-only videos and movies
     * by the classic layout, so these keep it.
     */
    private static boolean isHiddenByFilter(byte[] bytes, VideoThumbnail thumbnail) {
        return (Settings.HIDE_LIVE_STREAMS.get() && thumbnail.getBadgeStyle() == THUMBNAIL_BADGE_STYLE_LIVE)
                || LayoutComponentsFilter.filterMixPlaylists(bytes)
                || (Settings.HIDE_MEMBERS_ONLY_VIDEOS.get() && LayoutComponentsFilter.hasMembersOnlyBadge(bytes))
                || (Settings.HIDE_MOVIES_SECTION.get() && moviesPageSearch.matches(bytes))
                || (hidesShortsOfCurrentFeed() && shortsThumbnailSearch.matches(thumbnail.getImage().toByteArray()));
    }

    /**
     * The elements are parsed when the feed that shows them is loaded, so the Shorts keep the classic layout only
     * in the feed whose setting hides them, the same feeds of the Shorts filter, and are cards in the others.
     */
    private static boolean hidesShortsOfCurrentFeed() {
        if (PlayerType.getCurrent().isMaximizedOrFullscreen()) {
            // The Shorts below the player are treated as the Shorts of the Home feed.
            return Settings.HIDE_SHORTS_HOME.get();
        }
        // Must check second, as search can be from any tab.
        if (NavigationBar.isSearchBarActive()) {
            return Settings.HIDE_SHORTS_SEARCH.get();
        }
        NavigationBar.NavigationButton selectedNavButton =
                NavigationBar.NavigationButton.getSelectedNavigationButton();
        if (selectedNavButton == null) {
            // Unknown tab, treat the same as home.
            return Settings.HIDE_SHORTS_HOME.get();
        }
        return switch (selectedNavButton) {
            case HOME -> Settings.HIDE_SHORTS_HOME.get();
            case SEARCH -> Settings.HIDE_SHORTS_SEARCH.get();
            case SUBSCRIPTIONS -> Settings.HIDE_SHORTS_SUBSCRIPTIONS.get();
            case LIBRARY -> Settings.HIDE_SHORTS_HISTORY.get();
            default -> false;
        };
    }

    /**
     * @return The id of the video, the playlist or the mix, or null if it is not known.
     */
    @Nullable
    private static String getContentId(InnertubeCommandHolder onTap, Uri url, VideoThumbnail thumbnail,
                                       boolean isMix, boolean hasPlaylistPage, boolean isPlaylist) {
        if (!isPlaylist) {
            Matcher videoId = VIDEO_ID_PATTERN.matcher(thumbnail.getImage().toString(StandardCharsets.ISO_8859_1));
            return videoId.find() ? videoId.group(1) : null;
        }
        if (hasPlaylistPage && !isMix) {
            String browseId = onTap.getInnertubeCommand().getBrowseEndpoint().getBrowseId();
            return browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)
                    ? browseId.substring(PLAYLIST_BROWSE_ID_PREFIX.length())
                    : null;
        }
        // The url of the mixes is the url of the first video in the mix playlist.
        String playlistId = url.isHierarchical() ? url.getQueryParameter(PLAYLIST_URL_PARAMETER) : null;
        return Utils.isEmpty(playlistId) || (isMix && !playlistId.startsWith(MIX_PLAYLIST_ID_PREFIX))
                ? null
                : playlistId;
    }

    private static ThumbnailViewModel cardThumbnail(ComponentType componentType, VideoWithContextModel classic,
                                                    String badgeText, boolean isPlaylist) {
        VideoThumbnail thumbnail = classic.getData().getVideoData().getThumbnail();
        ThumbnailViewModel.Builder cardThumbnail = ThumbnailViewModel.newBuilder()
                .setImage(thumbnail.getImage());
        if (!badgeText.isEmpty()) {
            ThumbnailBadgeViewModel.Builder badge = ThumbnailBadgeViewModel.newBuilder()
                    .setText(badgeText)
                    .setBadgeStyle(THUMBNAIL_BADGE_STYLE_DEFAULT)
                    .setRendererContext(RendererContext.newBuilder()
                            .setAccessibilityContext(AccessibilityContext.newBuilder()
                                    .setLabel(isPlaylist ? badgeText : thumbnail.getTimestampAccessibilityText())));
            // The badge of the videos that are live now is red, with the live icon of the classic layout.
            if (!isPlaylist && thumbnail.getBadgeStyle() == THUMBNAIL_BADGE_STYLE_LIVE) {
                badge.setBadgeStyle(THUMBNAIL_BADGE_STYLE_LIVE);
                if (!thumbnail.getBadgeIcon().isEmpty()) {
                    badge.setIcon(ThumbnailBadgeIcon.newBuilder()
                            .addSources(ThumbnailBadgeIconSource.newBuilder()
                                    .setClientResource(ClientResource.newBuilder()
                                            .setImageName(thumbnail.getBadgeIcon()))));
                }
            }
            cardThumbnail.addOverlays(ThumbnailOverlay.newBuilder()
                    .setThumbnailBottomOverlayViewModel(ThumbnailBottomOverlayViewModel.newBuilder()
                            .addBadges(ThumbnailBadge.newBuilder().setThumbnailBadgeViewModel(badge))));
        }

        // The card thumbnail shows only the badges of the bottom overlays, so the watch progress
        // is drawn by the bottom overlay template in an element over the thumbnail.
        final float progress = thumbnail.getProgress();
        String bottomOverlayUri = SeekbarColorPatch.showWatchHistoryProgressDrawable(progress > 0)
                ? THUMBNAIL_BOTTOM_OVERLAY_TEMPLATE.getUri()
                : null;
        if (bottomOverlayUri != null) {
            ThumbnailBottomOverlayViewModel progressBar = ThumbnailBottomOverlayViewModel.newBuilder()
                    .setProgressBar(ThumbnailOverlayProgressBar.newBuilder()
                            .setThumbnailOverlayProgressBarViewModel(ThumbnailOverlayProgressBarViewModel.newBuilder()
                                    .setProgress(progress)
                                    .setStyle(THUMBNAIL_PROGRESS_BAR_STYLE_EDGE)))
                    .build();
            ComponentType progressComponent = ComponentType.newBuilder()
                    .setTemplateConfig(ElementTemplate.templateConfig(bottomOverlayUri))
                    .setModel(ElementModel.newBuilder().setLockupModel(LockupModel.newBuilder()
                            .setViewModel(LockupViewModelHolder.newBuilder()
                                    .setThumbnailBottomOverlayViewModel(progressBar))
                            .setContext(classic.getContext())))
                    .setSubscriptionConfig(THUMBNAIL_BOTTOM_OVERLAY_TEMPLATE.subscriptionConfig(
                            componentType.getSubscriptionConfig()))
                    .build();
            cardThumbnail.addOverlays(ThumbnailOverlay.newBuilder()
                    .setThumbnailElementOverlay(ThumbnailElementOverlay.newBuilder()
                            .setElement(Element.newBuilder()
                                    .setType(ElementType.newBuilder().setComponentType(progressComponent)))));
        }
        return cardThumbnail.build();
    }

    /**
     * The images of the classic layout have the same format of the images of the cards, except the plain avatar.
     */
    @Nullable
    private static LockupImage getCardImage(VideoData videoData) {
        if (videoData.hasDecoratedAvatar()) {
            return videoData.getDecoratedAvatar();
        }
        if (videoData.hasAvatarStack()) {
            return videoData.getAvatarStack();
        }
        if (!videoData.hasAvatar()) {
            return null;
        }
        ChannelAvatar avatar = videoData.getAvatar();
        return LockupImage.newBuilder()
                .setDecoratedAvatarViewModel(DecoratedAvatarViewModel.newBuilder()
                        .setAvatar(AvatarViewModelHolder.newBuilder()
                                .setAvatarViewModel(AvatarViewModel.newBuilder()
                                        .setImage(avatar.getImage())
                                        .setAvatarImageSize(avatar.getAvatarImageSize())))
                        .setA11YLabel(avatar.getAccessibilityText())
                        .setRendererContext(RendererContext.newBuilder()
                                .setCommandContext(CommandContext.newBuilder().setOnTap(avatar.getEndpoint()))))
                .build();
    }

    /**
     * The glow of a card is the avatar of the channel stretched to the width of the card, which looks like
     * the avatar and not like a glow if it is sharp. The glow always shows the first source of the image, and
     * the avatar the source that fits its size, so a source blurred by the server is added first, smaller than
     * any avatar. The sharp source added last is larger than any avatar of a card, so one always fits.
     */
    private static LockupImage withGlowImage(LockupImage image) throws InvalidProtocolBufferException {
        AvatarViewModel avatar = image.getDecoratedAvatarViewModel().getAvatar().getAvatarViewModel();
        AvatarImage avatarImage = AvatarImage.parseFrom(avatar.getImage());
        if (avatarImage.getSourcesCount() == 0) {
            return image;
        }
        String url = avatarImage.getSources(0).getUrl();
        Matcher size = AVATAR_URL_SIZE_PATTERN.matcher(url);
        if (!size.find()) {
            return image;
        }
        AvatarImage glowImage = avatarImage.toBuilder()
                .addSources(0, AvatarImageSource.newBuilder()
                        .setUrl(size.replaceFirst("=s" + GLOW_IMAGE_SIZE + "-fSoften=1,100,0-"))
                        .setWidth(1)
                        .setHeight(1))
                .addSources(AvatarImageSource.newBuilder()
                        .setUrl(size.replaceFirst("=s" + SHARP_AVATAR_SIZE + "-"))
                        .setWidth(SHARP_AVATAR_SIZE)
                        .setHeight(SHARP_AVATAR_SIZE))
                .build();
        DecoratedAvatarViewModel decoratedAvatar = image.getDecoratedAvatarViewModel();
        return image.toBuilder()
                .setDecoratedAvatarViewModel(decoratedAvatar.toBuilder()
                        .setAvatar(decoratedAvatar.getAvatar().toBuilder()
                                .setAvatarViewModel(avatar.toBuilder().setImage(glowImage.toByteString()))))
                .build();
    }

    /**
     * The classic layout shows the channel, the views and the date in one text separated by spaces,
     * and the cards show the channel above the views and the date.
     *
     * @return The metadata with two rows, or the same metadata if it is already split or has only one part.
     */
    private static ContentMetadata splitMetadataRow(ContentMetadata metadata) {
        ContentMetadataViewModel viewModel = metadata.getContentMetadataViewModel();
        MetadataPart part = null;
        for (MetadataRow row : viewModel.getMetadataRowsList()) {
            if (row.getMetadataPartsCount() > 0) {
                if (part != null || row.getMetadataPartsCount() > 1) {
                    return metadata; // Already split.
                }
                part = row.getMetadataParts(0);
            }
        }
        if (part == null) {
            return metadata;
        }

        AttributedText text = part.getText();
        String content = text.getContent();
        Matcher separator = METADATA_SEPARATOR_PATTERN.matcher(content);
        if (!separator.find()) {
            return metadata;
        }

        // The views icon is an attachment on the spaces before the views.
        final int channelEnd = separator.start();
        int secondRowStart = separator.end();
        for (AttachmentRun run : text.getAttachmentRunsList()) {
            final int start = run.getStartIndex();
            if (start >= channelEnd && start < secondRowStart) {
                secondRowStart = start;
            }
        }

        AttributedText.Builder secondRowText = AttributedText.newBuilder()
                .setContent(content.substring(secondRowStart));
        for (AttachmentRun run : text.getAttachmentRunsList()) {
            if (run.getStartIndex() >= secondRowStart) {
                secondRowText.addAttachmentRuns(run.toBuilder()
                        .setStartIndex(run.getStartIndex() - secondRowStart));
            }
        }

        // The accessibility label is 'Channel, views, date'.
        String label = part.getAccessibilityLabel();
        final int labelSeparator = label.indexOf(", ");

        return ContentMetadata.newBuilder()
                .setContentMetadataViewModel(viewModel.toBuilder()
                        .clearMetadataRows()
                        .addMetadataRows(MetadataRow.newBuilder()
                                .addMetadataParts(MetadataPart.newBuilder()
                                        .setText(AttributedText.newBuilder()
                                                .setContent(content.substring(0, channelEnd)))))
                        .addMetadataRows(MetadataRow.newBuilder()
                                .addMetadataParts(MetadataPart.newBuilder()
                                        .setText(secondRowText)
                                        .setAccessibilityLabel(labelSeparator < 0
                                                ? label
                                                : label.substring(labelSeparator + 2))))
                        .setDelimiter(" "))
                .build();
    }

    private static void addActionButtons(LockupMetadataViewModel.Builder metadata, String videoId,
                                         InnertubeCommandHolder menuOnTap) throws IOException {
        Icons icons = getIcons();

        // The command of the 'Save to Watch later' item of the menu.
        // Without the item, such as in some menus, the button opens the menu.
        PlaylistQueueRenderer.NavigationEndpoint watchLaterCommand = findWatchLaterCommand(
                PlaylistQueueRenderer.Menu.parseFrom(menuOnTap.getInnertubeCommand()
                        .getOpenPopupAction().getPopup()).getMenuRenderer());
        InnertubeCommandHolder saveOnTap = watchLaterCommand == null
                ? menuOnTap
                : InnertubeCommandHolder.newBuilder()
                        .setInnertubeCommand(InnertubeCommand.parseFrom(watchLaterCommand.toByteString()))
                        .build();

        InnertubeCommandHolder savedOnTap = InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.newBuilder()
                        .setAddToPlaylistEndpoint(AddToPlaylistEndpoint.newBuilder().setVideoId(videoId)))
                .build();

        String likeEntityKey = EntityKeys.videoKey(LIKE_STATUS_ENTITY_TYPE, videoId);
        // The save button is filled while the video is saved, the same as the save button
        // of the watch page, and opens the playlists of the video once it's saved.
        String saveEntityKey = EntityKeys.videoKey(EntityKeys.SAVE_TO_PLAYLIST_LIST_ENTITY_TYPE, videoId);
        FeedVideoActionsPatch.onCardSaveButton(videoId, saveEntityKey);

        metadata.clearActionButtons()
                .addActionButtons(ActionButton.newBuilder()
                        .setLikeButtonViewModel(LikeButtonViewModel.newBuilder()
                                .setToggleButtonViewModel(toggleButton(
                                        actionButton(icons.like, "", LikeCommands.create(videoId, LIKE_STATUS_LIKE)),
                                        actionButton(icons.liked, "",
                                                LikeCommands.create(videoId, LIKE_STATUS_INDIFFERENT))))
                                .setLikeStatusEntityKey(likeEntityKey)
                                .setLikeStatusEntity(LikeStatusEntity.newBuilder()
                                        .setKey(likeEntityKey)
                                        .setLikeStatus(LIKE_STATUS_INDIFFERENT))
                                .setLikeCountEnabled(1)))
                .addActionButtons(ActionButton.newBuilder()
                        .setButtonViewModel(actionButton(icons.comment, COMMENTS_TITLE.toString(),
                                commentsPanelCommand(videoId))))
                .addActionButtons(ActionButton.newBuilder()
                        .setAddToPlaylistButtonViewModel(AddToPlaylistButtonViewModel.newBuilder()
                                .setToggleButtonViewModel(toggleButton(
                                        actionButton(icons.save, "", saveOnTap),
                                        actionButton(icons.saved, "", savedOnTap)))
                                .setAddToPlaylistEntityKey(saveEntityKey)));
    }

    /**
     * The cards that YouTube sends get the background and the buttons of the layout of the setting,
     * the same as the converted cards.
     *
     * @return The converted card, or null if the card is not changed.
     */
    @Nullable
    private static ComponentType convertServerCard(ComponentType componentType, LockupModel card)
            throws InvalidProtocolBufferException {
        LockupModel converted = card;
        LockupViewModel lockupViewModel = card.getViewModel().getLockupViewModel();
        if (!LAYOUT.actionButtons) {
            LockupModel withoutButtons = removeActionButtons(card);
            if (withoutButtons != null) {
                converted = withoutButtons;
            }
        } else if (lockupViewModel.getContentType() == LOCKUP_CONTENT_TYPE_VIDEO) {
            // The save button shows only the videos saved in the app session.
            for (ActionButton button : lockupViewModel.getMetadata().getLockupMetadataViewModel().getActionButtonsList()) {
                String saveEntityKey = button.getAddToPlaylistButtonViewModel().getAddToPlaylistEntityKey();
                if (!saveEntityKey.isEmpty()) {
                    FeedVideoActionsPatch.onCardSaveButton(lockupViewModel.getContentId(), saveEntityKey);
                }
            }
        }

        // The elements without the experiments of the cards are not shown as cards by YouTube.
        ElementsExperiments experiments = card.getContext().getElementsExperiments();
        if (experiments.hasCardLayoutExperiments() || experiments.hasLockupExperiments()) {
            final boolean isVideo = lockupViewModel.getContentType() == LOCKUP_CONTENT_TYPE_VIDEO;
            LockupModel.Builder withBackground = converted.toBuilder()
                    .setContext(withCardExperiments(card.getContext(), isVideo));
            LockupViewModel viewModel = converted.getViewModel().getLockupViewModel();
            LockupMetadataViewModel metadata = viewModel.getMetadata().getLockupMetadataViewModel();
            if (LAYOUT.avatarGlow && isVideo && metadata.hasImage()) {
                withBackground.setViewModel(converted.getViewModel().toBuilder()
                        .setLockupViewModel(viewModel.toBuilder()
                                .setMetadata(viewModel.getMetadata().toBuilder()
                                        .setLockupMetadataViewModel(metadata.toBuilder()
                                                .setImage(withGlowImage(metadata.getImage()))))));
            }
            converted = withBackground.build();
        }
        return converted.equals(card)
                ? null
                : componentType.toBuilder()
                        .setModel(componentType.getModel().toBuilder().setLockupModel(converted))
                        .build();
    }

    /**
     * @return The video or the playlist of the card with the classic layout,
     *         or null if the card has no classic layout or the version of the classic template is not known.
     */
    @Nullable
    private static ComponentType toClassic(ComponentType componentType, LockupModel card)
            throws InvalidProtocolBufferException {
        LockupViewModel lockupViewModel = card.getViewModel().getLockupViewModel();
        final int contentType = lockupViewModel.getContentType();
        final boolean isPlaylist = contentType == LOCKUP_CONTENT_TYPE_PLAYLIST
                || contentType == LOCKUP_CONTENT_TYPE_COURSE;
        ContentImage contentImage = lockupViewModel.getContentImage();
        // The playlists and the mixes show a stack of thumbnails.
        ThumbnailViewModel thumbnailViewModel = contentImage.hasCollectionThumbnailViewModel()
                ? contentImage.getCollectionThumbnailViewModel().getPrimaryThumbnail().getThumbnailViewModel()
                : contentImage.getThumbnailViewModel();
        if ((!isPlaylist && contentType != LOCKUP_CONTENT_TYPE_VIDEO) || thumbnailViewModel.getImage().isEmpty()) {
            return null;
        }

        String templateUri = CLASSIC_TEMPLATE.getUri();
        if (templateUri == null) {
            return null;
        }

        VideoThumbnail.Builder thumbnail = VideoThumbnail.newBuilder()
                .setImage(thumbnailViewModel.getImage());
        for (ThumbnailOverlay overlay : thumbnailViewModel.getOverlaysList()) {
            // The cards have the watched percentage, and the classic layout has the watched fraction.
            final float watchedPercentage = overlay.getThumbnailBottomOverlayViewModel().getProgressBar()
                    .getThumbnailOverlayProgressBarViewModel().getProgress();
            if (watchedPercentage > 0) {
                thumbnail.setProgress(watchedPercentage / 100);
            }

            List<ThumbnailBadge> badges = overlay.hasThumbnailOverlayBadgeViewModel()
                    ? overlay.getThumbnailOverlayBadgeViewModel().getThumbnailBadgesList()
                    : overlay.hasThumbnailNewOverlayBadgeViewModel()
                    ? overlay.getThumbnailNewOverlayBadgeViewModel().getThumbnailBadgesList()
                    : overlay.getThumbnailBottomOverlayViewModel().getBadgesList();
            for (ThumbnailBadge badge : badges) {
                ThumbnailBadgeViewModel badgeViewModel = badge.getThumbnailBadgeViewModel();
                if (!badgeViewModel.getText().isEmpty()) {
                    if (isPlaylist) {
                        thumbnail.setVideoCountText(badgeViewModel.getText());
                    } else {
                        thumbnail.setTimestampText(badgeViewModel.getText())
                                .setTimestampAccessibilityText(badgeViewModel.getRendererContext()
                                        .getAccessibilityContext().getLabel());
                    }
                }
            }
        }

        String playlistId = lockupViewModel.getContentId();
        Matcher mixVideoId = VIDEO_ID_PATTERN.matcher(thumbnailViewModel.getImage().toString(StandardCharsets.ISO_8859_1));
        final boolean isMix = isPlaylist && playlistId.startsWith(MIX_PLAYLIST_ID_PREFIX) && mixVideoId.find();
        if (isPlaylist) {
            // The server samples these colors from the thumbnail, so the gray values are used.
            thumbnail.setIsPlaylist(!isMix)
                    .setIsMix(isMix)
                    .setCollectionStyle1(1)
                    .setCollectionStyle2(1)
                    .setCollectionStyle3(3)
                    .setBadgeIconType(isMix ? MIX_BADGE_ICON_TYPE : PLAYLIST_BADGE_ICON_TYPE)
                    .setBadgeColor(COLLECTION_BADGE_COLOR)
                    .setBadgeDarkColor(COLLECTION_BADGE_DARK_COLOR)
                    .setStackColors(CollectionStackColors.newBuilder()
                            .setFrontColor(COLLECTION_STACK_FRONT_COLOR)
                            .setBackColor(COLLECTION_STACK_BACK_COLOR));
        }

        LockupMetadataViewModel metadata = lockupViewModel.getMetadata().getLockupMetadataViewModel();
        VideoData.Builder videoData = VideoData.newBuilder()
                .setThumbnail(thumbnail)
                .setLockupMetadata(LockupMetadata.newBuilder()
                        .setLockupMetadataViewModel(metadata.toBuilder()
                                .setMetadata(joinMetadataRows(metadata.getMetadata()))
                                .clearImage()
                                .clearMenuButton()
                                .clearTitleStyle()
                                .clearActionButtons()));
        if (isPlaylist) {
            // The mix playlists are found by the url of the mix, which the cards don't have.
            videoData.setUrl(isMix
                    ? "https://www.youtube.com/watch?v=" + mixVideoId.group(1) + "&list=" + playlistId
                    : "https://www.youtube.com/playlist?list=" + playlistId);
        }
        LockupImage image = metadata.getImage();
        if (image.hasAvatarStackViewModel()) {
            // The classic layout has the avatars of the channels of a collaboration in their own field,
            // and draws them only for the accounts of an experiment. Otherwise, it draws the plain avatar.
            AvatarStackViewModel avatarStack = image.getAvatarStackViewModel();
            RendererContext stackContext = avatarStack.getRendererContext();
            videoData.setAvatarStack(image);
            if (avatarStack.getAvatarsCount() > 0) {
                videoData.setAvatar(ChannelAvatar.newBuilder()
                        .setImage(avatarStack.getAvatars(0).getAvatarViewModel().getImage())
                        .setAccessibilityText(stackContext.getAccessibilityContext().getLabel())
                        .setAvatarImageSize(CLASSIC_AVATAR_IMAGE_SIZE)
                        .setEndpoint(stackContext.getCommandContext().getOnTap()));
            }
        } else if (image.getDecoratedAvatarViewModel().hasLiveData()) {
            // The classic layout draws the live ring only around the avatar in its own field.
            videoData.setDecoratedAvatar(image);
        } else if (image.hasDecoratedAvatarViewModel()) {
            DecoratedAvatarViewModel avatar = image.getDecoratedAvatarViewModel();
            AvatarViewModel avatarViewModel = avatar.getAvatar().getAvatarViewModel();
            videoData.setAvatar(ChannelAvatar.newBuilder()
                    .setImage(avatarViewModel.getImage())
                    .setAccessibilityText(avatar.getA11YLabel())
                    .setAvatarImageSize(avatarViewModel.getAvatarImageSize())
                    .setEndpoint(avatar.getRendererContext().getCommandContext().getOnTap()));
        }

        ButtonViewModel menuButton = metadata.getMenuButton().getButtonViewModel();
        InnertubeCommandHolder menuOnTap = menuButton.getOnTap();
        // The cards with a save button have no save items in the menu,
        // so the items are added to the menu of the classic layout, which has no save button.
        if (hasSaveButton(metadata) && !isPlaylist) {
            menuOnTap = addSaveMenuItems(menuOnTap, lockupViewModel.getContentId());
        }
        RendererContext rendererContext = lockupViewModel.getRendererContext();
        VideoWithContextModel classic = VideoWithContextModel.newBuilder()
                .setData(VideoWithContextData.newBuilder()
                        .setStyle(VideoWithContextStyle.newBuilder()
                                .setShowDecoratedAvatar(videoData.hasDecoratedAvatar()))
                        .setCollectionStack(isPlaylist ? 1 : 0)
                        .setVideoData(videoData)
                        .setAccessibilityText(rendererContext.getAccessibilityContext().getLabel())
                        .setMenuAccessibilityText(menuButton.getAccessibilityText())
                        .setOnTap(rendererContext.getCommandContext().getOnTap())
                        .setMenuOnTap(menuOnTap.toByteString())
                        .setInlinePlayback(lockupViewModel.getInlinePlayback().getInlinePlayback()))
                .setContext(withoutCardExperiments(card.getContext()))
                .setEnvironment(card.getEnvironment())
                .build();

        return componentType.toBuilder()
                .setTemplateConfig(ElementTemplate.templateConfig(templateUri))
                .setModel(ElementModel.newBuilder().setVideoWithContextModel(classic))
                .setSubscriptionConfig(CLASSIC_TEMPLATE.subscriptionConfig(componentType.getSubscriptionConfig()))
                .build();
    }

    /**
     * Joins the metadata rows of a card into one text, like the classic layout.
     */
    private static ContentMetadata joinMetadataRows(ContentMetadata rows) {
        ContentMetadataViewModel viewModel = rows.getContentMetadataViewModel();
        if (viewModel.getMetadataRowsCount() < 2) {
            return rows;
        }

        StringBuilder content = new StringBuilder();
        StringBuilder label = new StringBuilder();
        AttributedText.Builder text = AttributedText.newBuilder();
        for (MetadataRow row : viewModel.getMetadataRowsList()) {
            for (MetadataPart part : row.getMetadataPartsList()) {
                String partContent = part.getText().getContent();
                if (partContent.isEmpty()) {
                    continue;
                }
                if (Utils.isNotEmpty(content)) {
                    content.append("   ");
                }
                final int offset = content.length();
                content.append(partContent);
                for (AttachmentRun run : part.getText().getAttachmentRunsList()) {
                    text.addAttachmentRuns(run.toBuilder().setStartIndex(run.getStartIndex() + offset));
                }

                String partLabel = part.getAccessibilityLabel().isEmpty()
                        ? partContent.trim()
                        : part.getAccessibilityLabel();
                if (Utils.isNotEmpty(label)) {
                    label.append(", ");
                }
                label.append(partLabel);
            }
        }

        return ContentMetadata.newBuilder()
                .setContentMetadataViewModel(viewModel.toBuilder()
                        .clearMetadataRows()
                        .addMetadataRows(MetadataRow.newBuilder()
                                .addMetadataParts(MetadataPart.newBuilder()
                                        .setText(text.setContent(content.toString()))
                                        .setAccessibilityLabel(label.toString())))
                        .clearDelimiter())
                .build();
    }

    private static boolean hasSaveButton(LockupMetadataViewModel metadata) {
        for (ActionButton button : metadata.getActionButtonsList()) {
            if (button.hasAddToPlaylistButtonViewModel()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Removes the action buttons of the videos and the Shorts, such as the like button, which the classic layout
     * does not have. The other cards, such as the playlists and the promotions, keep their buttons,
     * as their menu may not have their actions.
     *
     * @return The card without the buttons, or null if the card is not changed.
     */
    @Nullable
    private static LockupModel removeActionButtons(LockupModel card) throws InvalidProtocolBufferException {
        LockupViewModel lockupViewModel = card.getViewModel().getLockupViewModel();
        LockupMetadataViewModel metadata = lockupViewModel.getMetadata().getLockupMetadataViewModel();
        final int contentType = lockupViewModel.getContentType();
        if (metadata.getActionButtonsCount() == 0
                || (contentType != LOCKUP_CONTENT_TYPE_VIDEO && contentType != LOCKUP_CONTENT_TYPE_SHORT)) {
            return null;
        }

        LockupMetadataViewModel.Builder withoutButtons = metadata.toBuilder().clearActionButtons();
        if (hasSaveButton(metadata)) {
            ButtonViewModel menuButton = metadata.getMenuButton().getButtonViewModel();
            withoutButtons.setMenuButton(metadata.getMenuButton().toBuilder()
                    .setButtonViewModel(menuButton.toBuilder().setOnTap(
                            addSaveMenuItems(menuButton.getOnTap(), lockupViewModel.getContentId()))));
        }
        return card.toBuilder()
                .setViewModel(card.getViewModel().toBuilder().setLockupViewModel(lockupViewModel.toBuilder()
                        .setMetadata(lockupViewModel.getMetadata().toBuilder()
                                .setLockupMetadataViewModel(withoutButtons))))
                .build();
    }

    /**
     * The experiments that the templates of the cards and of the classic layout read are sent by the server
     * for the layout of the account, and some change the layout, such as one that leaves the menu button out
     * of the cards. The converted elements would get the experiments meant for the cards, so they have none.
     */
    private static ElementContext withoutCardExperiments(ElementContext context) {
        return context.toBuilder()
                .setElementsExperiments(context.getElementsExperiments().toBuilder()
                        .clearCardLayoutExperiments()
                        .clearLockupExperiments()
                        .clearLockupMetadataExperiments())
                .build();
    }

    /**
     * The converted cards have only the experiments of the background of the cards, so the other experiments
     * of the account do not change them. The background is gray, or fades from the colors of the avatar
     * of the channel into the card.
     *
     * @param isVideo If the card is of a video. The other cards, such as of playlists, show the same source of
     *                the avatar as the avatar and as the glow, so their background is always gray,
     *                see {@link #withGlowImage(LockupImage)}.
     */
    private static ElementContext withCardExperiments(ElementContext context, boolean isVideo) {
        ElementContext withoutExperiments = withoutCardExperiments(context);
        ElementsExperiments.Builder experiments = withoutExperiments.getElementsExperiments().toBuilder();
        if (LAYOUT.avatarGlow && isVideo) {
            experiments.setCardLayoutExperiments(CardLayoutExperiments.newBuilder()
                    .setEnableColorSampledBackground(true)
                    .setEnableMetadataBackground(true));
        } else {
            experiments.setLockupExperiments(LockupExperiments.newBuilder().setEnableCardStyle(true));
        }
        return withoutExperiments.toBuilder().setElementsExperiments(experiments).build();
    }

    /**
     * The cards with a save button have no save items in their menu,
     * so the items of the classic layout are added to the menu when the save button is removed.
     *
     * @return The command of the menu button with the save items, or the same command if the menu
     *         has no items or already has the save items.
     */
    private static InnertubeCommandHolder addSaveMenuItems(InnertubeCommandHolder menuOnTap, String videoId)
            throws InvalidProtocolBufferException {
        OpenPopupAction openPopupAction = menuOnTap.getInnertubeCommand().getOpenPopupAction();
        PlaylistQueueRenderer.Menu popup = PlaylistQueueRenderer.Menu.parseFrom(openPopupAction.getPopup());
        PlaylistQueueRenderer.MenuRenderer menu = popup.getMenuRenderer();
        if (menu.getItemsCount() == 0 || findWatchLaterCommand(menu) != null) {
            return menuOnTap;
        }

        // The save items follow the items shown by a condition, such as the queue items.
        int saveItemsIndex = 0;
        while (saveItemsIndex < menu.getItemsCount()
                && (menu.getItems(saveItemsIndex).hasMenuConditionalServiceItemRenderer()
                || menu.getItems(saveItemsIndex).hasMenuConditionalNavigationItemRenderer())) {
            saveItemsIndex++;
        }

        // The commands of the save items of the classic layout.
        var saveToWatchLater = PlaylistQueueRenderer.MenuServiceItem.newBuilder()
                .setText(PlaylistQueueRenderer.Text.newBuilder()
                        .setSimpleText(SAVE_TO_WATCH_LATER.toString()))
                .setIcon(Icon.newBuilder().setYtIconType(YTIconType.ADD_TO_WATCH_LATER))
                .setServiceEndpoint(PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                        .setPlaylistEditEndpoint(PlaylistQueueRenderer.PlaylistEditEndpoint.newBuilder()
                                .setPlaylistId(SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID)
                                .addActions(PlaylistQueueRenderer.PlaylistEditAction.newBuilder()
                                        .setAction(ACTION_ADD_VIDEO)
                                        .setAddedVideoId(videoId))));
        var saveToPlaylist = PlaylistQueueRenderer.MenuNavigationItem.newBuilder()
                .setText(PlaylistQueueRenderer.Text.newBuilder()
                        .setSimpleText(SAVE_TO_PLAYLIST.toString()))
                .setIcon(Icon.newBuilder().setYtIconType(YTIconType.BOOKMARK_BORDER))
                .setNavigationEndpoint(PlaylistQueueRenderer.NavigationEndpoint.newBuilder()
                        .setAddToPlaylistEndpoint(PlaylistQueueRenderer.AddToPlaylistEndpoint.newBuilder()
                                .setVideoId(videoId)));
        menu = menu.toBuilder()
                .addItems(saveItemsIndex, PlaylistQueueRenderer.MenuItem.newBuilder()
                        .setMenuServiceItemRenderer(saveToWatchLater))
                .addItems(saveItemsIndex + 1, PlaylistQueueRenderer.MenuItem.newBuilder()
                        .setMenuNavigationItemRenderer(saveToPlaylist))
                .build();

        return menuOnTap.toBuilder()
                .setInnertubeCommand(menuOnTap.getInnertubeCommand().toBuilder()
                        .setOpenPopupAction(openPopupAction.toBuilder()
                                .setPopup(popup.toBuilder().setMenuRenderer(menu).build().toByteString())))
                .build();
    }

    /**
     * @return The command of the 'Save to Watch later' item of the menu, or null if the menu has no such item.
     */
    @Nullable
    private static PlaylistQueueRenderer.NavigationEndpoint findWatchLaterCommand(
            PlaylistQueueRenderer.MenuRenderer menu) {
        for (PlaylistQueueRenderer.MenuItem item : menu.getItemsList()) {
            PlaylistQueueRenderer.NavigationEndpoint command = item.getMenuServiceItemRenderer().getServiceEndpoint();
            if (SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID.equals(command.getPlaylistEditEndpoint().getPlaylistId())) {
                return command;
            }
        }
        return null;
    }

    /**
     * Icons of the action buttons, the bold ones of the cards sent by YouTube.
     * The bold icons are not available on older versions of the app.
     */
    @SuppressWarnings("ClassCanBeRecord")
    private static final class Icons {
        final boolean bold;
        final String like;
        final String liked;
        final String comment;
        final String save;
        final String saved;

        Icons(boolean bold, String like, String liked, String comment, String save, String saved) {
            this.bold = bold;
            this.like = like;
            this.liked = liked;
            this.comment = comment;
            this.save = save;
            this.saved = saved;
        }
    }

    private static Icons getIcons() {
        if (actionButtonIcons == null) {
            if (ResourceUtils.getDrawableIdentifier("yt_outline_experimental_thumb_up_black_24") != 0
                    && ResourceUtils.getDrawableIdentifier("yt_outline_experimental_text_bubble_black_24") != 0
                    && ResourceUtils.getDrawableIdentifier("yt_outline_experimental_bookmark_black_24") != 0) {
                actionButtonIcons = new Icons(
                        true,
                        "yt_outline_experimental_thumb_up_black_24",
                        "yt_fill_experimental_thumb_up_black_24",
                        "yt_outline_experimental_text_bubble_black_24",
                        "yt_outline_experimental_bookmark_black_24",
                        "yt_fill_experimental_bookmark_black_24"
                );
            } else {
                actionButtonIcons = new Icons(
                        false,
                        "yt_outline_thumb_up_black_24",
                        "yt_fill_thumb_up_black_24",
                        "yt_outline_message_bubble_left_black_24",
                        "yt_outline_bookmark_black_24",
                        "yt_fill_bookmark_black_24"
                );
            }
        }
        return actionButtonIcons;
    }

    private static ToggleButtonViewModelHolder toggleButton(ButtonViewModel defaultButton,
                                                            ButtonViewModel toggledButton) {
        return ToggleButtonViewModelHolder.newBuilder()
                .setToggleButtonViewModel(ToggleButtonViewModel.newBuilder()
                        .setDefaultButtonViewModel(ButtonViewModelHolder.newBuilder()
                                .setButtonViewModel(defaultButton))
                        .setToggledButtonViewModel(ButtonViewModelHolder.newBuilder()
                                .setButtonViewModel(toggledButton)))
                .build();
    }

    /**
     * The bold icons have the size and the icon style of the action buttons of the cards sent by YouTube,
     * which draw them larger.
     */
    private static ButtonViewModel actionButton(String iconName, String accessibilityText, InnertubeCommandHolder onTap) {
        ButtonViewModel.Builder button = ButtonViewModel.newBuilder()
                .setIconName(iconName)
                .setAccessibilityText(accessibilityText)
                .setOnTap(onTap)
                .setStyle(BUTTON_STYLE_MONO)
                .setType(BUTTON_TYPE_TEXT);
        if (getIcons().bold) {
            button.setButtonSize(ACTION_BUTTON_SIZE).setIconStyle(ACTION_BUTTON_ICON_STYLE);
        } else {
            button.setButtonSize(BUTTON_SIZE_COMPACT);
        }
        return button.build();
    }

    /**
     * @return The command that opens the comments panel of the video over the feed, the same as the comment button
     *         of the cards that YouTube sends.
     */
    private static InnertubeCommandHolder commentsPanelCommand(String videoId) throws IOException {
        // The token of the comments is made only from the video, the same as the token of the cards that
        // YouTube sends, so no request is needed before the comments are loaded.
        byte[] encodedId = ProtoNode.encodeString(COMMENTS_TOKEN_VIDEO_ID_FIELD, videoId);
        byte[] tokenBytes = ProtoNode.encode(output -> {
            output.writeByteArray(2, ProtoNode.encodeString(2, videoId));
            output.writeInt32(3, 6);
            output.writeByteArray(6, ProtoNode.encode(section -> {
                section.writeByteArray(4, ProtoNode.encode(comments -> {
                    comments.writeRawBytes(encodedId);
                    comments.writeInt32(6, 0);
                    comments.writeInt32(15, 2);
                }));
                section.writeInt32(6, 1);
            }));
        });
        String token = Base64.encodeToString(tokenBytes, Base64.URL_SAFE | Base64.NO_WRAP).replace("=", "%3D");

        String panelId = COMMENTS_PANEL_IDS[0];
        // The panel is shown over the feed, which hides the panels of other surfaces.
        byte[] identifier = ProtoNode.encode(output -> {
            output.writeEnum(ENGAGEMENT_PANEL_IDENTIFIER_SURFACE_FIELD, ENGAGEMENT_PANEL_SURFACE_SHORTS);
            output.writeString(ENGAGEMENT_PANEL_IDENTIFIER_TAG_FIELD, panelId);
        });
        byte[] title = ProtoNode.encodeMessage(1, ProtoNode.encodeMessage(1,
                ProtoNode.encodeString(1, COMMENTS_TITLE.toString())));
        byte[] continuation = ProtoNode.encodeMessage(2, ProtoNode.encodeMessage(
                CONTINUATION_DATA_FIELD, ProtoNode.encodeString(1, token)));
        byte[] renderer = ProtoNode.encode(output -> {
            output.writeString(ENGAGEMENT_PANEL_PANEL_ID_FIELD, panelId);
            output.writeByteArray(ENGAGEMENT_PANEL_HEADER_FIELD, ProtoNode.encodeMessage(
                    ENGAGEMENT_PANEL_TITLE_HEADER_RENDERER_FIELD, title));
            output.writeByteArray(ENGAGEMENT_PANEL_CONTENT_FIELD, ProtoNode.encodeMessage(
                    SECTION_LIST_RENDERER_FIELD, ProtoNode.concat(continuation,
                            ProtoNode.encodeString(SECTION_LIST_TARGET_ID_FIELD, panelId))));
            output.writeInt32(ENGAGEMENT_PANEL_VE_TYPE_FIELD, ENGAGEMENT_PANEL_COMMENTS_VE_TYPE);
            // The panels of the watch page are hidden until the watch page shows them.
            output.writeEnum(ENGAGEMENT_PANEL_VISIBILITY_FIELD, ENGAGEMENT_PANEL_VISIBILITY_EXPANDED);
            output.writeByteArray(ENGAGEMENT_PANEL_IDENTIFIER_FIELD, identifier);
            // The panels of all the videos have the same tag, and without this field the app keeps the panel
            // that it already has with the tag, which shows the comments of the first video.
            output.writeBool(ENGAGEMENT_PANEL_REPLACE_FIELD, true);
        });
        byte[] endpoint = ProtoNode.encode(output -> {
            output.writeString(SHOW_ENGAGEMENT_PANEL_ENDPOINT_PANEL_ID_FIELD, panelId);
            output.writeByteArray(SHOW_ENGAGEMENT_PANEL_ENDPOINT_PANEL_FIELD, ProtoNode.encodeMessage(
                    ENGAGEMENT_PANEL_SECTION_LIST_RENDERER_FIELD, renderer));
            output.writeByteArray(SHOW_ENGAGEMENT_PANEL_ENDPOINT_IDENTIFIER_FIELD, identifier);
        });
        return InnertubeCommandHolder.newBuilder()
                .setInnertubeCommand(InnertubeCommand.parseFrom(
                        ProtoNode.encodeMessage(SHOW_ENGAGEMENT_PANEL_ENDPOINT_FIELD, endpoint)))
                .build();
    }

    /**
     * Injection point.
     * The commands of the comments, such as the command that opens the replies, show their panel without a surface,
     * and the app shows a panel without a surface with the panels of the watch page, which is not open.
     *
     * @return If the panel can be shown over the feed, when the feed shows the comments panel.
     */
    public static boolean isPanelWithoutSurface(@Nullable Enum<?> surface) {
        return LAYOUT.actionButtons && surface != null && ENGAGEMENT_PANEL_SURFACE_UNKNOWN.equals(surface.name())
                && !PlayerType.getCurrent().isMaximizedOrFullscreen();
    }

    /**
     * Injection point.
     *
     * @param controller The engagement panel controller of the feed, which the app gets to show a panel over the feed.
     */
    public static void setFeedPanelController(Object controller) {
        if (LAYOUT.actionButtons && feedPanelController.get() != controller) {
            feedPanelController = new WeakReference<>(controller);
        }
    }

    /**
     * Injection point.
     * The comments panel that the cards of the watch page open is shown over the watch page, by the controller
     * of the panels of the feed, which the back button does not close while the watch page is open.
     *
     * @return The engagement panel controller that shows the comments panel of the cards, or null.
     */
    @Nullable
    public static Object getFeedPanelController() {
        return LAYOUT.actionButtons ? feedPanelController.get() : null;
    }

    /**
     * Injection point.
     *
     * @param panelId The panel that the engagement panel controller of the feed shows, if any.
     * @return If it is the comments panel, or a panel that the comments opened.
     */
    public static boolean isCommentsPanel(@Nullable String panelId) {
        return panelId != null && (Utils.equalsAny(panelId, COMMENTS_PANEL_IDS)
                || panelId.startsWith(COMMENT_REPLIES_PANEL_ID_PREFIX));
    }
}
