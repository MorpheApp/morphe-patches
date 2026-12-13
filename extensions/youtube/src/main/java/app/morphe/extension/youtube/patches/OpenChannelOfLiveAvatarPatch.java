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

import java.util.Map;

import com.google.protobuf.ByteString;
import com.google.protobuf.InvalidProtocolBufferException;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.AccessibilityContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.BrowseEndpoint;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ChannelAvatar;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.DecoratedAvatarViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommand;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.InnertubeCommandHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupImage;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupMetadataViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LockupViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.RendererContext;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoWithContextModel;
import app.morphe.extension.youtube.patches.utils.requests.ChannelIdRequest;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class OpenChannelOfLiveAvatarPatch {

    private static final String ELEMENTS_SENDER_VIEW =
            "com.google.android.libraries.youtube.rendering.elements.sender_view";
    /**
     * Invisible character at the end of the accessibility label of the live ring of the feed videos.
     * The live ring of the channel header opens the live video too, and its label has no marker.
     */
    private static final char LIVE_AVATAR_LABEL_MARKER = '\u180E';
    /**
     * Templates of the feed videos: the cards and the classic layout.
     */
    private static final ByteTrieSearch feedVideoTemplateSearch = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes("lockup.e", "video_lockup_with_attachment.e"));
    private static volatile ChannelIdRequest channelIdRequest;

    /**
     * Injection point.
     * <p>
     * The live ring of the avatar of the feed videos opens the live video or the live tab of the channel.
     * The live tab is changed to the home of the channel. The label of the live ring that opens the live video
     * ends with the marker, so a tap on it is told apart from the other views that open the live video,
     * and the channel of the live video is fetched at once, so the tap does not wait for it.
     */
    public static byte[] onElementLoaded(byte[] bytes) {
        if (!Settings.OPEN_CHANNEL_OF_LIVE_AVATAR.get() || !feedVideoTemplateSearch.matches(bytes)) {
            return bytes;
        }
        try {
            Element element = Element.parseFrom(bytes);
            ComponentType componentType = element.getType().getComponentType();
            ElementModel model = componentType.getModel();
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

            VideoWithContextModel classic = model.getVideoWithContextModel();
            VideoWithContextData classicData = classic.getData();
            VideoData videoData = classicData.getVideoData();
            VideoData.Builder markedVideoData = null;
            LockupImage classicAvatar = markLiveAvatar(videoData.getDecoratedAvatar());
            if (classicAvatar != null) {
                markedVideoData = videoData.toBuilder().setDecoratedAvatar(classicAvatar);
            } else if (videoData.hasAvatar()) {
                // The cards changed to the classic layout by the feed card layout patch have the avatar
                // of the live channels without the live ring, and the avatar still opens the live video
                // or the live tab of the channel. The other avatars open the home of the channel.
                ChannelAvatar avatar = videoData.getAvatar();
                InnertubeCommandHolder onTap = InnertubeCommandHolder.parseFrom(avatar.getEndpoint());
                InnertubeCommand command = onTap.getInnertubeCommand();
                if (!command.getBrowseEndpoint().getParams().isEmpty()) {
                    markedVideoData = videoData.toBuilder().setAvatar(avatar.toBuilder()
                            .setEndpoint(openChannelHome(onTap)));
                } else if (command.hasWatchEndpoint() || command.hasReelWatchEndpoint()) {
                    fetchChannelId(command);
                    markedVideoData = videoData.toBuilder().setAvatar(avatar.toBuilder()
                            .setAccessibilityText(avatar.getAccessibilityText() + LIVE_AVATAR_LABEL_MARKER));
                }
            }
            if (markedVideoData != null) {
                markedModel = model.toBuilder().setVideoWithContextModel(classic.toBuilder()
                        .setData(classicData.toBuilder().setVideoData(markedVideoData)));
            }

            if (markedModel != null) {
                return element.toBuilder().setType(element.getType().toBuilder()
                        .setComponentType(componentType.toBuilder().setModel(markedModel))).build().toByteArray();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }

        return bytes;
    }

    /**
     * @return The avatar that opens the home of the channel or with the marker at the end of its labels,
     * or null if it is not the avatar of a live channel.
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
        return image.toBuilder().setDecoratedAvatarViewModel(avatar.toBuilder()
                .setA11YLabel(avatar.getA11YLabel() + LIVE_AVATAR_LABEL_MARKER)
                .setRendererContext(context.toBuilder()
                        .setAccessibilityContext(accessibility.toBuilder()
                                .setLabel(accessibility.getLabel() + LIVE_AVATAR_LABEL_MARKER)))).build();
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
        } catch (Exception ex) {
            Logger.printException(() -> "openChannel failure", ex);
        }
        return false;
    }
}
