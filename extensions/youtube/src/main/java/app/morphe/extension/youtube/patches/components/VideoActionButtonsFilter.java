/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import com.google.protobuf.InvalidProtocolBufferException;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroupList;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.patches.components.StringFilterGroupList;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarOverflow;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;
import app.morphe.extension.youtube.patches.RestoreOldVideoActionBarPatch;
import app.morphe.extension.youtube.patches.ReturnYouTubeDislikePatch;
import app.morphe.extension.youtube.patches.utils.Elements;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.patches.utils.VideoActionBarItems;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class VideoActionButtonsFilter extends Filter {

    public enum ActionButton {
        ASK(
                Settings.HIDE_ASK_BUTTON.get(),
                "yt_fill_experimental_spark",
                "yt_fill_spark"
        ),
        CHANNEL_PROFILE(Settings.HIDE_CHANNEL_PROFILE_BUTTON.get()),
        CLIP(Settings.HIDE_CLIP_BUTTON.get()),
        COMMENTS(
                Settings.HIDE_COMMENTS_BUTTON.get(),
                269,
                "yt_outline_experimental_text_bubble",
                "yt_outline_message_bubble"
        ),
        CONNECT(Settings.HIDE_CONNECT_BUTTON.get()),
        DISLIKE(Settings.HIDE_LIKE_DISLIKE_BUTTON.get()),
        DOWNLOAD(
                Settings.HIDE_DOWNLOAD_BUTTON.get(),
                150
        ),
        HYPE(
                Settings.HIDE_HYPE_BUTTON.get(),
                "yt_outline_experimental_hype",
                "yt_outline_star_shooting"
        ),
        LIKE(Settings.HIDE_LIKE_DISLIKE_BUTTON.get()),
        LIKE_DISLIKE(Settings.HIDE_LIKE_DISLIKE_BUTTON.get()),
        MORE(Settings.HIDE_MORE_BUTTON.get()),
        PROMOTE(
                Settings.HIDE_PROMOTE_BUTTON.get(),
                "yt_outline_experimental_megaphone",
                "yt_outline_megaphone"
        ),
        REMIX(
                Settings.HIDE_REMIX_BUTTON.get(),
                "yt_outline_youtube_shorts_plus",
                "yt_outline_experimental_remix"
        ),
        REPORT(
                Settings.HIDE_REPORT_BUTTON.get(),
                "yt_outline_experimental_flag",
                "yt_outline_flag"
        ),
        SAVE(Settings.HIDE_SAVE_BUTTON.get()),
        SHARE(
                Settings.HIDE_SHARE_BUTTON.get(),
                251,
                "yt_outline_experimental_share",
                "yt_outline_share"
        ),
        SHOP(
                Settings.HIDE_SHOP_BUTTON.get(),
                109,
                "yt_outline_experimental_bag",
                "yt_outline_bag"
        ),
        STOP_ADS(
                Settings.HIDE_STOP_ADS_BUTTON.get(),
                137,
                "yt_outline_experimental_circle_slash",
                "yt_outline_slash_circle_left"
        ),
        THANKS(
                Settings.HIDE_THANKS_BUTTON.get(),
                148,
                "yt_outline_experimental_dollar_sign_heart",
                "yt_outline_dollar_sign_heart"
        );

        public final boolean shouldHide;
        /**
         * The number of the icon, which the server sends instead of the icon name to some app versions,
         * or 0 if not known.
         */
        public final int iconNumber;
        public final List<String> iconNames;

        ActionButton(boolean shouldHide) {
            this(shouldHide, 0);
        }

        ActionButton(boolean shouldHide, String... iconNames) {
            this(shouldHide, 0, iconNames);
        }

        ActionButton(boolean shouldHide, int iconNumber, String... iconNames) {
            this.shouldHide = shouldHide;
            this.iconNumber = iconNumber;
            this.iconNames = Arrays.asList(iconNames);
        }
    }

    /**
     * Panel that the Ask button opens, which is in the button whatever its type is.
     */
    private static final String ASK_PANEL_ID = "PAyouchat";
    private static final String COMPACT_CHANNEL_BAR_PREFIX = "compact_channel_bar.e";
    private static final String COMPACTIFY_VIDEO_ACTION_BAR_PREFIX = "compactify_video_action_bar.e";
    /**
     * The buttons of the layout with two rows, which RestoreOldVideoActionBarPatch puts in a container.
     */
    private static final String TWO_ROWS_VIDEO_ACTION_BAR_PREFIX = "ContainerType|" + COMPACTIFY_VIDEO_ACTION_BAR_PREFIX;
    private static final String ELEMENT_BUTTON_ID = "id.elements.button";
    /**
     * Type of the item of the Stop ads button.
     */
    private static final int ITEM_TYPE_STOP_ADS = 2;
    /**
     * State of a button that does nothing when tapped, such as the Comments button of a video
     * that cannot have comments, which shows the number of comments.
     */
    private static final int BUTTON_STATE_DISABLED = 3;
    private static final boolean HIDE_DISABLED_COMMENTS_BUTTON = Settings.HIDE_DISABLED_COMMENTS_BUTTON.get();
    private static final boolean HIDE_LIKE_COUNT = Settings.HIDE_LIKE_COUNT.get();
    /**
     * Whether to perform {@link #hideActionButtons(byte[])}.
     */
    private static final boolean HIDE_ACTION_BUTTON;
    private static final String MORE_BUTTON_PATH = "overflow_menu_button.e";
    private static final String VIDEO_ACTION_BAR_PREFIX = "video_action_bar.e";

    static {
        boolean hideActionButton = HIDE_DISABLED_COMMENTS_BUTTON || HIDE_LIKE_COUNT;
        for (ActionButton button : ActionButton.values()) {
            if (button.shouldHide) {
                hideActionButton = true;
                break;
            }
        }
        HIDE_ACTION_BUTTON = hideActionButton;
    }

    private final StringFilterGroupList accessibilityGroupList = new StringFilterGroupList();
    private final StringFilterGroup actionBarGroup;
    private final ByteArrayFilterGroupList bufferGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup channelProfile;
    private final StringFilterGroup likeSubscribeGlow;
    private final StringFilterGroup minimalActionBarGroup;
    private final StringFilterGroup moreButton;
    private final StringFilterGroup subscribeButton;

    public VideoActionButtonsFilter() {
        actionBarGroup = new StringFilterGroup(
                null,
                VIDEO_ACTION_BAR_PREFIX
        );
        // Some layouts show the channel in its own bar above the action bar.
        StringFilterGroup channelBarGroup = new StringFilterGroup(
                Settings.HIDE_CHANNEL_PROFILE_BUTTON,
                COMPACT_CHANNEL_BAR_PREFIX
        );
        minimalActionBarGroup = new StringFilterGroup(
                null,
                COMPACTIFY_VIDEO_ACTION_BAR_PREFIX
        );
        addIdentifierCallbacks(actionBarGroup, channelBarGroup, minimalActionBarGroup);

        // The minimal layout draws no action bar without the channel in its element, so the channel is hidden here.
        channelProfile = new StringFilterGroup(
                Settings.HIDE_CHANNEL_PROFILE_BUTTON,
                "|compact_channel_bar.e"
        );

        likeSubscribeGlow = new StringFilterGroup(
                Settings.DISABLE_LIKE_SUBSCRIBE_GLOW,
                "animated_button_border.e"
        );

        moreButton = new StringFilterGroup(
                Settings.HIDE_MORE_BUTTON,
                MORE_BUTTON_PATH
        );

        subscribeButton = new StringFilterGroup(
                Settings.HIDE_CHANNEL_PROFILE_SUBSCRIBE_BUTTON,
                "|compact_channel_bar_animated_buttons.e"
        );

        addPathCallbacks(channelProfile, likeSubscribeGlow, moreButton, subscribeButton);

        //
        // All other action buttons.
        //
        accessibilityGroupList.addAll(
                new StringFilterGroup(
                        Settings.HIDE_LIKE_DISLIKE_BUTTON,
                        "id.video.dislike",
                        "id.video.like"
                ),
                new StringFilterGroup(
                        Settings.HIDE_SAVE_BUTTON,
                        "id.video.add_to.button"
                ),
                new StringFilterGroup(
                        Settings.HIDE_SHARE_BUTTON,
                        "id.video.share"
                )
        );
        bufferGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_ASK_BUTTON,
                        ASK_PANEL_ID
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_HYPE_BUTTON,
                        "yt_outline_experimental_hype",
                        "yt_outline_star_shooting"
                )
        );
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
        if (matchedGroup == actionBarGroup) {
            if (Settings.HIDE_ACTION_BAR.get() || accessibilityGroupList.check(accessibility).isFiltered()) {
                return true;
            } else if (accessibility != null && accessibility.startsWith(ELEMENT_BUTTON_ID) && !Utils.contains(path, MORE_BUTTON_PATH)) {
                return bufferGroupList.check(buffer).isFiltered();
            }
            return false;
        } else if (matchedGroup == minimalActionBarGroup) {
            return HIDE_ACTION_BUTTON && RenderNextElementsPatch.isRenderNextContext(contextInterface)
                    && hasOnlyHiddenActions(buffer);
        } else if (matchedGroup == channelProfile || matchedGroup == subscribeButton) {
            // Only the Subscribe and Join buttons next to the channel avatar in the action bar,
            // or in the channel bar above it.
            return Utils.startsWithAny(path, COMPACT_CHANNEL_BAR_PREFIX, COMPACTIFY_VIDEO_ACTION_BAR_PREFIX, VIDEO_ACTION_BAR_PREFIX);
        } else if (matchedGroup == likeSubscribeGlow) {
            return Utils.startsWithAny(path, COMPACT_CHANNEL_BAR_PREFIX, COMPACTIFY_VIDEO_ACTION_BAR_PREFIX,
                    VIDEO_ACTION_BAR_PREFIX, TWO_ROWS_VIDEO_ACTION_BAR_PREFIX);
        } else if (matchedGroup == moreButton) {
            return true;
        }

        return true;
    }

    /**
     * Injection point.
     * <p>
     * Removes the hidden buttons from the element of the action bar, for every layout of the action bar.
     */
    public static byte[] hideActionButtons(byte[] bytes) {
        if (!HIDE_ACTION_BUTTON || !FeedVideoCardsPatch.getElementText(bytes).contains(VIDEO_ACTION_BAR_PREFIX)) {
            return bytes;
        }

        try {
            Element element = Element.parseFrom(bytes);
            if (element.getType().hasContainer() && element.getChildrenCount() == 1) {
                // The buttons of the layout with two rows, in the container of RestoreOldVideoActionBarPatch.
                return element.toBuilder()
                        .setChildren(0, Element.parseFrom(hideActionButtons(element.getChildren(0).toByteArray())))
                        .build()
                        .toByteArray();
            }

            ElementModel model = element.getType().getComponentType().getModel();
            ElementModel.Builder newModel = model.toBuilder();

            if (model.hasVideoActionBarModel()) {
                VideoActionBarModel actionBarModel = model.getVideoActionBarModel();
                VideoActionBarModel.Builder newActionBarModel = actionBarModel.toBuilder();
                if (actionBarModel.hasVideoActionBarData()) {
                    newActionBarModel.setVideoActionBarData(withShownActions(actionBarModel.getVideoActionBarData()));
                }
                if (actionBarModel.getVideoActionBarDataHolder().hasVideoActionBarData()) {
                    newActionBarModel.setVideoActionBarDataHolder(actionBarModel.getVideoActionBarDataHolder().toBuilder()
                            .setVideoActionBarData(withShownActions(actionBarModel.getVideoActionBarDataHolder().getVideoActionBarData())));
                }
                newModel.setVideoActionBarModel(newActionBarModel);
            } else if (model.getLockupModel().getViewModel().hasVideoActionBarViewModel()) {
                LockupModel lockupModel = model.getLockupModel();
                VideoActionBarViewModel actionBar = lockupModel.getViewModel().getVideoActionBarViewModel();
                List<VideoActionBarItem> shownActions = getShownActions(actionBar.getActionsList());
                if (actionBar.getLayoutStyle() == RestoreOldVideoActionBarPatch.LAYOUT_STYLE_CLASSIC) {
                    // The classic layout has no More menu, the only one that draws the Stop ads item,
                    // and gives the item no width, which leaves a gap between the buttons,
                    // or a row with no button in the layout with two rows.
                    shownActions.removeIf(action -> action.getItemType() == ITEM_TYPE_STOP_ADS);
                }
                VideoActionBarViewModel.Builder newActionBar = actionBar.toBuilder()
                        .clearActions()
                        .addAllActions(shownActions);
                // The minimal layout draws no action bar without an item, not even the channel.
                // The filter hides the item that is kept, by its path or its accessibility id.
                if (shownActions.isEmpty() && actionBar.hasSubscribeButton() && actionBar.getActionsCount() > 0) {
                    newActionBar.addActions(actionBar.getActions(0));
                }
                newModel.setLockupModel(lockupModel.toBuilder()
                        .setViewModel(lockupModel.getViewModel().toBuilder()
                                .setVideoActionBarViewModel(newActionBar)));
            } else {
                return bytes;
            }

            return Elements.withModel(element, newModel.build()).toByteArray();
        } catch (Exception ex) {
            Logger.printException(() -> "hideActionButtons failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * <p>
     * Removes the like count from the line below the title of the watch page,
     * such as "@channel  1.2M views  30K likes  3d ago  ...more".
     */
    public static byte[] hideSubtitleLikeCount(byte[] bytes) {
        if (!HIDE_LIKE_COUNT) {
            return bytes;
        }

        try {
            if (!FeedVideoCardsPatch.getElementText(bytes).contains(LayoutComponentsFilter.VIDEO_METADATA_TEMPLATE)) {
                return bytes;
            }

            List<ProtoNode> element = ProtoNode.parse(bytes);
            if (element == null) {
                return bytes;
            }

            boolean modified = false;
            for (ProtoNode subtitle : ProtoNode.findMessages(element, LayoutComponentsFilter.VIDEO_METADATA_SUBTITLE_FIELD)) {
                for (int field : LayoutComponentsFilter.SUBTITLE_LIKE_COUNT_FIELDS) {
                    ProtoNode likeCount = ProtoNode.field(subtitle.children, field);
                    if (likeCount != null) {
                        likeCount.remove();
                        modified = true;
                    }
                }
            }

            if (modified) {
                Logger.printDebug(() -> "Removed the like count below the title");
                return ProtoNode.write(element);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideSubtitleLikeCount failure", ex);
        }

        return bytes;
    }

    private static boolean hasOnlyHiddenActions(byte[] bytes) {
        try {
            LockupModel lockupModel = Element.parseFrom(bytes).getType().getComponentType().getModel().getLockupModel();
            if (!lockupModel.getViewModel().hasVideoActionBarViewModel()) {
                return false;
            }
            List<VideoActionBarItem> actions = lockupModel.getViewModel().getVideoActionBarViewModel().getActionsList();
            return !actions.isEmpty() && getShownActions(actions).isEmpty();
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "hasOnlyHiddenActions failure", ex);
        }
        return false;
    }

    private static VideoActionBarData withShownActions(VideoActionBarData data) {
        return data.toBuilder()
                .clearActions()
                .addAllActions(getShownActions(data.getActionsList()))
                .build();
    }

    private static List<VideoActionBarItem> getShownActions(List<VideoActionBarItem> actions) {
        List<VideoActionBarItem> shownActions = new ArrayList<>(actions.size());
        for (VideoActionBarItem action : actions) {
            VideoActionBarItemContent content = action.getContent();
            if (!content.hasOverflow()) {
                if (!isHidden(content)) {
                    shownActions.add(action);
                }
                continue;
            }

            // The overflow menu of the minimal layout, which is not shown without its items.
            VideoActionBarOverflow.Builder overflow = content.getOverflow().toBuilder()
                    .clearMenuItems()
                    .clearShownItems();
            for (VideoActionBarItemContent item : content.getOverflow().getMenuItemsList()) {
                if (!isHidden(item)) {
                    overflow.addMenuItems(item);
                }
            }
            for (VideoActionBarItemContent item : content.getOverflow().getShownItemsList()) {
                if (!isHidden(item)) {
                    overflow.addShownItems(item);
                }
            }
            boolean hasMenuItem = false;
            for (VideoActionBarItemContent item : overflow.getMenuItemsList()) {
                hasMenuItem |= !item.hasMenuHeader();
            }
            if (!ActionButton.MORE.shouldHide && hasMenuItem) {
                shownActions.add(action.toBuilder().setContent(content.toBuilder().setOverflow(overflow)).build());
            }
        }
        if (HIDE_LIKE_COUNT) {
            List<VideoActionBarItem> newActions = VideoActionBarItems.mapActions(shownActions,
                    ReturnYouTubeDislikePatch.isLikeCountEmptied()
                            ? VideoActionBarItems::withEmptiedLikeCount
                            : VideoActionBarItems::withoutLikeCount);
            if (newActions != null) {
                return newActions;
            }
        }
        return shownActions;
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean isHidden(VideoActionBarItemContent content) {
        // Some layouts have an Ask button that is not a plain button, so it is found by the panel it opens.
        if (ActionButton.ASK.shouldHide && new String(content.toByteArray(), StandardCharsets.ISO_8859_1)
                .contains(ASK_PANEL_ID)) {
            return true;
        }

        if (content.hasButton()) {
            ButtonViewModel buttonViewModel = content.getButton();
            String iconName = buttonViewModel.getIconName();
            // Buttons without an icon name have the number of their icon. The number is checked first,
            // as the classic layout gives a button without an icon name the icon of another button,
            // such as the flag of the Report button to the Stop ads button.
            final int iconNumber = buttonViewModel.getImage().getSourcesCount() == 0 ? 0
                    : buttonViewModel.getImage().getSources(0).getType().getIcon().getNumber().getValue();
            ActionButton actionButton = null;
            if (iconNumber != 0) {
                for (ActionButton button : ActionButton.values()) {
                    if (iconNumber == button.iconNumber) {
                        actionButton = button;
                        break;
                    }
                }
            }
            if (actionButton == null) {
                buttons:
                for (ActionButton button : ActionButton.values()) {
                    for (String icon : button.iconNames) {
                        if (iconName.contains(icon)) {
                            actionButton = button;
                            break buttons;
                        }
                    }
                }
            }
            if (actionButton == null) {
                return false;
            }
            return actionButton.shouldHide || (actionButton == ActionButton.COMMENTS
                    && HIDE_DISABLED_COMMENTS_BUTTON && buttonViewModel.getState() == BUTTON_STATE_DISABLED);
        }

        ActionButton actionButton;
        if (content.hasLikeDislikeButtons()) {
            actionButton = ActionButton.LIKE_DISLIKE;
        } else if (content.hasLikeButton()) {
            actionButton = ActionButton.LIKE;
        } else if (content.hasDislikeButton()) {
            actionButton = ActionButton.DISLIKE;
        } else if (content.hasSaveButton()) {
            actionButton = ActionButton.SAVE;
        } else if (content.hasDownloadButton()) {
            actionButton = ActionButton.DOWNLOAD;
        } else if (content.hasClipButton()) {
            actionButton = ActionButton.CLIP;
        } else if (content.hasAccountLinkButton()) {
            actionButton = ActionButton.CONNECT;
        } else if (content.hasSubscribeButton()) {
            actionButton = ActionButton.CHANNEL_PROFILE;
        } else {
            return false;
        }
        return actionButton.shouldHide;
    }
}
