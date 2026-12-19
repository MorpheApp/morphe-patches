/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3768
 * https://github.com/MorpheApp/morphe-patches/pull/3769
 * https://github.com/MorpheApp/morphe-patches/pull/3801
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.IconOuterClass.Icon;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;
import app.morphe.extension.shared.innertube.queue.PlaylistQueueRenderer;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ActionButton;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AttachmentRun;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AttributedText;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AvatarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ChannelAvatar;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CollectionStackColors;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentMetadata;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ContentMetadataViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.DecoratedAvatarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementsExperiments;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupMetadata;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupMetadataViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.MetadataPart;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.MetadataRow;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.OpenPopupAction;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.RendererContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadge;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailBadgeViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailOverlay;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ThumbnailViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoThumbnail;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextModel;
import app.morphe.extension.youtube.innertube.PlaylistEdit;
import app.morphe.extension.youtube.patches.utils.ElementTemplate;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Shows the feed videos that YouTube sends as cards in an A/B test with the classic layout.
 */
@SuppressWarnings("unused")
public class FeedCardLayoutPatch {

    public enum FeedCardLayout {
        /**
         * The layout that the server sends to the account.
         */
        DEFAULT,
        CLASSIC
    }

    private static final boolean CLASSIC_LAYOUT = Settings.FEED_CARD_LAYOUT.get() == FeedCardLayout.CLASSIC;

    /**
     * Template names without the end of the extension, as YouTube sends the same templates with the extension ".eml",
     * or ".e" in a newer A/B test, followed by "|hash" or by a suffix and "|hash", such as ".eml-fe|hash" or ".e-w|hash".
     */
    private static final String CLASSIC_TEMPLATE_NAME = "video_lockup_with_attachment.e";
    private static final String CARD_TEMPLATE_NAME = "lockup.e";

    /**
     * Template of the classic feed videos, with the field of its model and the known fields of the model
     * where the theme and the capabilities are written when the element is bound.
     */
    private static final ElementTemplate CLASSIC_TEMPLATE = new ElementTemplate(
            CLASSIC_TEMPLATE_NAME, null, 232954548, 6, 29);

    private static final int LOCKUP_CONTENT_TYPE_VIDEO = 1;
    private static final int LOCKUP_CONTENT_TYPE_PLAYLIST = 2;
    private static final int LOCKUP_CONTENT_TYPE_SHORT = 3;
    /**
     * Playlist whose videos are the lessons of a course.
     */
    private static final int LOCKUP_CONTENT_TYPE_COURSE = 21;
    private static final String MIX_PLAYLIST_ID_PREFIX = "RD";
    /**
     * Values of the playlists and the mixes of the classic layout.
     */
    private static final int PLAYLIST_BADGE_ICON_TYPE = 4;
    private static final int MIX_BADGE_ICON_TYPE = 8;
    private static final int COLLECTION_BADGE_COLOR = 0xCC595959;
    private static final int COLLECTION_BADGE_DARK_COLOR = 0xCC232323;
    private static final int COLLECTION_STACK_FRONT_COLOR = 0xCC999999;
    private static final int COLLECTION_STACK_BACK_COLOR = 0xCC8C8C8C;
    private static final int ACTION_ADD_VIDEO = PlaylistEdit.PlaylistEditActionType.ACTION_ADD_VIDEO_VALUE;

    private static final StringRef SAVE_TO_WATCH_LATER = StringRef.sfc("morphe_save_to_watch_later_title");
    private static final StringRef SAVE_TO_PLAYLIST = StringRef.sfc("accessibility_save_to_playlists");

    /**
     * Thumbnail url, such as /vi/, /vi_webp/ or /vi_lc/ (localized thumbnails).
     */
    private static final Pattern VIDEO_ID_PATTERN = Pattern.compile("/vi(?:_\\w+)?/([\\w-]{11})/");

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
     * Injection point.
     * Called off the main thread for every resource that the app receives, such as a template,
     * before the elements of the same response are shown.
     *
     * @param identifier The name and the version of the resource, such as "lockup.eml-fe|a8d3a40ddfa892c1".
     */
    public static void onResourceReceived(@Nullable String identifier) {
        try {
            if (CLASSIC_LAYOUT && identifier != null) {
                CLASSIC_TEMPLATE.onReceived(identifier);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onResourceReceived failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static byte[] setFeedCardLayout(byte[] bytes) {
        if (!CLASSIC_LAYOUT) {
            return bytes;
        }

        try {
            // Every element is searched on the main thread, so the element is searched as a string in native code.
            final String elementText = FeedVideoCardsPatch.getElementText(bytes);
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

            return element.toBuilder()
                    .setType(element.getType().toBuilder().setComponentType(converted))
                    .build()
                    .toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "setFeedCardLayout failure", ex);
        }

        return bytes;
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

        final String playlistId = lockupViewModel.getContentId();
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
            // The classic layout has the avatars of the channels of a collaboration in their own field.
            videoData.setAvatarStack(image);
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
        if (menu.getItemsCount() == 0 || hasWatchLaterItem(menu)) {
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

    private static boolean hasWatchLaterItem(PlaylistQueueRenderer.MenuRenderer menu) {
        for (PlaylistQueueRenderer.MenuItem item : menu.getItemsList()) {
            if (SaveToWatchLaterPatch.WATCH_LATER_PLAYLIST_ID.equals(item.getMenuServiceItemRenderer()
                    .getServiceEndpoint().getPlaylistEditEndpoint().getPlaylistId())) {
                return true;
            }
        }
        return false;
    }
}
