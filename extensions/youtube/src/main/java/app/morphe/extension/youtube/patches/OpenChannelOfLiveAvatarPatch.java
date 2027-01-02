/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.Intent;
import android.net.Uri;
import android.util.Pair;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AccessibilityContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.BrowseEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ChannelBarHeaderViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.CompactChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.DecoratedAvatarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupMetadataViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelChannelBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelMetapanelViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ReelPlayerOverlayViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.RendererContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.WatchEndpoint;
import app.morphe.extension.youtube.patches.utils.Elements;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRequest;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class OpenChannelOfLiveAvatarPatch {

    private static final String ELEMENTS_SENDER_VIEW =
            "com.google.android.libraries.youtube.rendering.elements.sender_view";
    /**
     * Invisible character at the end of the accessibility label of the live ring of the feed videos
     * and of the channel bar of the watch page.
     * The live ring of the channel header opens the live video too, and its label has no marker.
     * RenderNext keeps the label in its native code, so the command of the live ring is marked too.
     */
    private static final char LIVE_AVATAR_LABEL_MARKER = '\u180E';
    /**
     * Templates of the feed videos (the cards and the classic layout), of the channel bar of the watch page:
     * beside the buttons of the action bar (also compactify_video_action_bar.e) or in its own row,
     * and of the channel bar of the Shorts player: in the overlay, or in its own element on older app versions.
     */
    private static final ByteTrieSearch liveAvatarTemplateSearch = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes("lockup.e", "video_lockup_with_attachment.e",
                    "video_action_bar.e", "compact_channel_bar.e",
                    "reel_player_overlay.e", "reel_player_overlay_css.e", "reel_metapanel.e"));
    private static volatile ChannelIdRequest channelIdRequest;

    /**
     * Injection point.
     * <p>
     * The live ring of the avatar of the feed videos and of the channel bar of the watch page and the Shorts player
     * opens the live video or the live tab of the channel.
     * The live tab is changed to the home of the channel. The label of the live ring that opens the live video
     * ends with the marker and its command is marked, so a tap on it is told apart from the other views
     * that open the live video,
     * and the channel of the live video is fetched at once, so the tap does not wait for it.
     */
    public static byte[] onElementLoaded(byte[] bytes) {
        if (!Settings.OPEN_CHANNEL_OF_LIVE_AVATAR.get() || !liveAvatarTemplateSearch.matches(bytes)) {
            return bytes;
        }
        try {
            Element element = Element.parseFrom(bytes);
            ElementModel model = element.getType().getComponentType().getModel();
            ElementModel.Builder markedModel = null;

            LockupModel card = model.getLockupModel();
            LockupViewModel lockup = card.getViewModel().getLockupViewModel();
            LockupMetadataViewModel cardMetadata = lockup.getMetadata().getLockupMetadataViewModel();
            LockupImage cardAvatar = markLiveAvatar(cardMetadata.getImage());
            if (cardAvatar != null) {
                markedModel = model.toBuilder().setLockupModel(card.toBuilder()
                        .setViewModel(card.getViewModel().toBuilder()
                                .setLockupViewModel(lockup.toBuilder()
                                        .setMetadata(lockup.getMetadata().toBuilder()
                                                .setLockupMetadataViewModel(cardMetadata.toBuilder()
                                                        .setImage(cardAvatar))))));
            }

            // The channel bar is beside the buttons, or one of the buttons with the classic layouts.
            VideoActionBarViewModel actionBar = card.getViewModel().getVideoActionBarViewModel();
            VideoActionBarItemContent actionBarChannel = actionBar.getSubscribeButton();
            ByteString markedActionBarChannel = markChannelBar(actionBarChannel.getSubscribeButton());
            List<VideoActionBarItem> actionBarItems = markChannelBar(actionBar.getActionsList());
            if (markedActionBarChannel != null || actionBarItems != null) {
                VideoActionBarViewModel.Builder markedActionBar = actionBar.toBuilder();
                if (markedActionBarChannel != null) {
                    markedActionBar.setSubscribeButton(actionBarChannel.toBuilder()
                            .setSubscribeButton(markedActionBarChannel));
                }
                if (actionBarItems != null) {
                    markedActionBar.clearActions().addAllActions(actionBarItems);
                }
                markedModel = model.toBuilder().setLockupModel(card.toBuilder()
                        .setViewModel(card.getViewModel().toBuilder().setVideoActionBarViewModel(markedActionBar)));
            }

            // Channel bar of the Shorts player.
            LockupViewModelHolder cardViewModel = card.getViewModel();
            ReelPlayerOverlayViewModel shortsOverlay = cardViewModel.getReelPlayerOverlayViewModel();
            ReelMetapanelViewModel overlayMetapanel = markMetapanel(
                    shortsOverlay.getMetapanel().getReelMetapanelViewModel());
            if (overlayMetapanel != null) {
                markedModel = model.toBuilder().setLockupModel(card.toBuilder()
                        .setViewModel(cardViewModel.toBuilder()
                                .setReelPlayerOverlayViewModel(shortsOverlay.toBuilder()
                                        .setMetapanel(shortsOverlay.getMetapanel().toBuilder()
                                                .setReelMetapanelViewModel(overlayMetapanel)))));
            }
            ReelMetapanelViewModel metapanel = markMetapanel(cardViewModel.getReelMetapanelViewModel());
            if (metapanel != null) {
                markedModel = model.toBuilder().setLockupModel(card.toBuilder()
                        .setViewModel(cardViewModel.toBuilder().setReelMetapanelViewModel(metapanel)));
            }

            // Action bar of the large screens.
            VideoActionBarModel largeScreenActionBar = model.getVideoActionBarModel();
            VideoActionBarData largeScreenActionBarData = largeScreenActionBar.getVideoActionBarData();
            List<VideoActionBarItem> largeScreenItems = markChannelBar(largeScreenActionBarData.getActionsList());
            if (largeScreenItems != null) {
                markedModel = model.toBuilder().setVideoActionBarModel(largeScreenActionBar.toBuilder()
                        .setVideoActionBarData(largeScreenActionBarData.toBuilder()
                                .clearActions().addAllActions(largeScreenItems)));
            }

            // Channel bar in its own row above the action bar.
            CompactChannelBarModel channelRow = model.getCompactChannelBarModel();
            CompactChannelBarViewModel markedChannelRow = markChannelBar(
                    channelRow.getViewModel().getCompactChannelBarViewModel());
            if (markedChannelRow != null) {
                markedModel = model.toBuilder().setCompactChannelBarModel(channelRow.toBuilder()
                        .setViewModel(channelRow.getViewModel().toBuilder()
                                .setCompactChannelBarViewModel(markedChannelRow)));
            }

            VideoWithContextModel classic = model.getVideoWithContextModel();
            VideoWithContextData classicData = classic.getData();
            VideoData videoData = classicData.getVideoData();
            // The cards changed to the classic layout by the feed card layout patch
            // have the avatar of the live channels in the same field.
            LockupImage classicAvatar = markLiveAvatar(videoData.getDecoratedAvatar());
            if (classicAvatar != null) {
                markedModel = model.toBuilder().setVideoWithContextModel(classic.toBuilder()
                        .setData(classicData.toBuilder().setVideoData(videoData.toBuilder()
                                .setDecoratedAvatar(classicAvatar))));
            }

            if (markedModel != null) {
                return Elements.withModel(element, markedModel.build()).toByteArray();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }

        return bytes;
    }

    /**
     * @return The avatar that opens the home of the channel, or with the marker at the end of its labels
     * and its command marked, or null if it is not the avatar of a live channel.
     * The feed card layout patch can change the card to the classic layout after this hook,
     * and the avatar of the classic layout has the command and the accessibility label of the avatar of the card.
     */
    @Nullable
    private static LockupImage markLiveAvatar(LockupImage image) throws InvalidProtocolBufferException {
        DecoratedAvatarViewModel avatar = image.getDecoratedAvatarViewModel();
        if (!avatar.hasLiveData()) {
            return null;
        }

        RendererContext context = avatar.getRendererContext();
        InnertubeCommandHolder onTap = InnertubeCommandHolder.parseFrom(context.getCommandContext().getOnTap());
        InnertubeCommand command = onTap.getInnertubeCommand();
        if (command.hasBrowseEndpoint()) {
            return image.toBuilder().setDecoratedAvatarViewModel(avatar.toBuilder()
                    .setRendererContext(context.toBuilder()
                            .setCommandContext(context.getCommandContext().toBuilder()
                                    .setOnTap(openChannelHome(onTap))))).build();
        }

        fetchChannelId(command);
        AccessibilityContext accessibility = context.getAccessibilityContext();
        DecoratedAvatarViewModel.Builder markedAvatar = avatar.toBuilder()
                .setRendererContext(context.toBuilder()
                        .setCommandContext(context.getCommandContext().toBuilder()
                                .setOnTap(markLiveAvatarCommand(onTap)))
                        .setAccessibilityContext(accessibility.toBuilder()
                                .setLabel(accessibility.getLabel() + LIVE_AVATAR_LABEL_MARKER)));
        // The avatar of the channel bar of the watch page has only the label of the accessibility context.
        if (!avatar.getA11YLabel().isEmpty()) {
            markedAvatar.setA11YLabel(avatar.getA11YLabel() + LIVE_AVATAR_LABEL_MARKER);
        }
        return image.toBuilder().setDecoratedAvatarViewModel(markedAvatar).build();
    }

    /**
     * @return The channel bar with the avatar of {@link #markLiveAvatar(LockupImage)},
     * or null if it is not the channel bar of a live channel.
     */
    @Nullable
    private static CompactChannelBarViewModel markChannelBar(CompactChannelBarViewModel channelBar)
            throws InvalidProtocolBufferException {
        ChannelBarHeaderViewModel header = channelBar.getChannelBarHeader().getChannelBarHeaderViewModel();
        LockupImage avatar = markLiveAvatar(header.getAvatar());
        if (avatar == null) {
            return null;
        }
        return channelBar.toBuilder().setChannelBarHeader(channelBar.getChannelBarHeader().toBuilder()
                .setChannelBarHeaderViewModel(header.toBuilder().setAvatar(avatar))).build();
    }

    /**
     * @return The bytes of the channel bar of the action bar with the avatar of {@link #markLiveAvatar(LockupImage)},
     * or null if they are not the channel bar of a live channel.
     */
    @Nullable
    private static ByteString markChannelBar(ByteString channelBar) throws InvalidProtocolBufferException {
        if (channelBar.isEmpty()) {
            return null;
        }
        CompactChannelBarViewModel marked = markChannelBar(CompactChannelBarViewModel.parseFrom(channelBar));
        return marked == null ? null : marked.toByteString();
    }

    /**
     * @return The buttons of the action bar with the channel bar of {@link #markChannelBar(ByteString)},
     * or null if none is the channel bar of a live channel.
     */
    @Nullable
    private static List<VideoActionBarItem> markChannelBar(List<VideoActionBarItem> items)
            throws InvalidProtocolBufferException {
        List<VideoActionBarItem> markedItems = null;
        for (int i = 0, size = items.size(); i < size; i++) {
            VideoActionBarItemContent content = items.get(i).getContent();
            ByteString channelBar = markChannelBar(content.getSubscribeButton());
            if (channelBar != null) {
                if (markedItems == null) {
                    markedItems = new ArrayList<>(items);
                }
                markedItems.set(i, items.get(i).toBuilder()
                        .setContent(content.toBuilder().setSubscribeButton(channelBar)).build());
            }
        }
        return markedItems;
    }

    /**
     * @return The texts over a Short with the avatar of {@link #markLiveAvatar(LockupImage)},
     * or null if none is the channel bar of a live channel.
     */
    @Nullable
    private static ReelMetapanelViewModel markMetapanel(ReelMetapanelViewModel metapanel)
            throws InvalidProtocolBufferException {
        for (int i = 0, count = metapanel.getMetadataItemsCount(); i < count; i++) {
            ReelMetapanelItem item = metapanel.getMetadataItems(i);
            ReelChannelBarViewModel channelBar = item.getReelChannelBarViewModel();
            LockupImage avatar = markLiveAvatar(channelBar.getAvatar());
            if (avatar != null) {
                return metapanel.toBuilder().setMetadataItems(i, item.toBuilder()
                        .setReelChannelBarViewModel(channelBar.toBuilder().setAvatar(avatar))).build();
            }
        }
        return null;
    }

    /**
     * @return The command that opens the home of the channel instead of the tab of the params, such as the live tab.
     */
    private static ByteString openChannelHome(InnertubeCommandHolder onTap) {
        InnertubeCommand command = onTap.getInnertubeCommand();
        BrowseEndpoint browseEndpoint = command.getBrowseEndpoint();
        return onTap.toBuilder().setInnertubeCommand(command.toBuilder()
                .setBrowseEndpoint(browseEndpoint.toBuilder().clearParams())).build().toByteString();
    }

    /**
     * A live video for the Shorts player is changed to a video of the regular player, which is never opened:
     * only the regular player gets the mark of the command, and the live ring of the Shorts player has no label.
     *
     * @return The command of the live ring that opens the live video, with the mark of {@link #onWatchCommand}.
     */
    private static ByteString markLiveAvatarCommand(InnertubeCommandHolder onTap) {
        InnertubeCommand command = onTap.getInnertubeCommand();
        InnertubeCommand.Builder marked = command.toBuilder().setOpenChannelOfLiveAvatar(true);
        if (command.hasReelWatchEndpoint()) {
            marked.clearReelWatchEndpoint().setWatchEndpoint(WatchEndpoint.newBuilder()
                    .setVideoId(command.getReelWatchEndpoint().getVideoId()));
        }
        return onTap.toBuilder().setInnertubeCommand(marked).build().toByteString();
    }

    /**
     * Starts the request of the channel of the live video opened by the avatar, if it was not started yet.
     */
    private static void fetchChannelId(InnertubeCommand command) {
        String videoId = command.hasReelWatchEndpoint()
                ? command.getReelWatchEndpoint().getVideoId()
                : command.getWatchEndpoint().getVideoId();
        if (!videoId.isEmpty()) {
            ChannelIdRequest.fetchRequestIfNeeded(videoId);
        }
    }

    /**
     * Injection point.
     * <p>
     * The tap on the live ring with the marked command, with any renderer.
     */
    public static boolean onWatchCommand(@Nullable MessageLite endpoint, @Nullable Map<?, ?> context) {
        if (!Settings.OPEN_CHANNEL_OF_LIVE_AVATAR.get() || endpoint == null) {
            return false;
        }
        try {
            InnertubeCommand command = InnertubeCommand.parseFrom(endpoint.toByteArray());
            String videoId = command.getWatchEndpoint().getVideoId();
            if (!command.getOpenChannelOfLiveAvatar() || videoId.isEmpty()) {
                return false;
            }
            return openChannel(videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "onWatchCommand failure", ex);
        }
        return false;
    }

    /**
     * Injection point.
     * <p>
     * The tap on the live ring with the marker at the end of its label.
     */
    public static boolean onVideoIntentLoaded(Map<Object, Object> playbackStartDescriptorMap, String videoId) {
        if (!Settings.OPEN_CHANNEL_OF_LIVE_AVATAR.get()) {
            return false;
        }
        try {
            if (!(playbackStartDescriptorMap.get(ELEMENTS_SENDER_VIEW) instanceof View senderView)) {
                return false;
            }
            CharSequence description = senderView.getContentDescription();
            if (description == null || description.toString().indexOf(LIVE_AVATAR_LABEL_MARKER) < 0) {
                return false;
            }
            return openChannel(videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "openChannel failure", ex);
        }
        return false;
    }

    /**
     * Opens the channel of the live video, when its ID is fetched.
     */
    private static boolean openChannel(String videoId) {
        // The channel of a previous tap is still being fetched, and opens when it is done.
        if (channelIdRequest != null && !channelIdRequest.fetchIsDone()) {
            return true;
        }

        // Fetched when the avatar was loaded: the tap waits for the request only if it is not done yet.
        ChannelIdRequest request = ChannelIdRequest.fetchRequestIfNeeded(videoId);
        channelIdRequest = request;
        Utils.runOnBackgroundThread(() -> {
            Pair<String, String> channelInfo;
            try {
                channelInfo = request.getFuture().get();
            } catch (Exception ex) {
                Logger.printInfo(() -> "Could not get channel ID of video: " + videoId, ex);
                return;
            }
            if (channelInfo != null) {
                String channelId = channelInfo.second;
                if (Utils.isNotEmpty(channelId)) {
                    Logger.printDebug(() -> "channel ID response: " + channelId);

                    Utils.runOnMainThread(() -> {
                        var context = Utils.getActivity();
                        if (context != null) {
                            Intent videoChannelIntent = new Intent(Intent.ACTION_VIEW);
                            videoChannelIntent.setData(Uri.parse("https://www.youtube.com/channel/" + channelId));
                            videoChannelIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            videoChannelIntent.setPackage(context.getPackageName());
                            context.startActivity(videoChannelIntent);
                        }
                    });

                    return;
                }
            }

            Logger.printDebug(() -> "Could not get channel ID, string parameter is null: " + videoId);
        });
        return true;
    }
}
