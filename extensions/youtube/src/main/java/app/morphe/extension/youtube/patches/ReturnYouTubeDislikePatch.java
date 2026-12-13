/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3075
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislike.Vote;

import android.text.SpannableString;
import android.text.Spanned;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislike;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislikeButtons;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Handles all interaction of UI patch components.
 */
@SuppressWarnings("unused")
public class ReturnYouTubeDislikePatch {

    private static final Boolean RYD_ENABLED = Settings.RYD_ENABLED.get();

    /**
     * RYD data for the current video on screen.
     */
    @Nullable
    private static volatile ReturnYouTubeDislike currentVideoData;

    /**
     * Last video ID prefetched. Field is to prevent prefetching the same video ID multiple times in a row.
     */
    @Nullable
    private static volatile String lastPrefetchedVideoId;

    //
    // Litho player for both regular videos and Shorts.
    //

    /**
     * Called when a litho text component is created, and also when a Span is later reused
     * (such as scrolling off and back on screen). Usually called off the main thread, and
     * can be called several times for the same element.
     *
     * @param original Original char sequence created or reused by Litho.
     * @return The original char sequence, or a replacement that contains the dislikes.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence original) {
        try {
            if (!RYD_ENABLED) {
                return original;
            }

            String identifier = contextInterface.patch_getIdentifier();
            if (identifier == null || !identifier.contains("video_action_bar.e")) {
                return original;
            }

            StringBuilder pathBuilder = contextInterface.patch_getPathBuilder();
            if (pathBuilder == null || !Utils.contains(pathBuilder, "segmented_like_dislike_button.e")) {
                return original;
            }

            ReturnYouTubeDislike videoData = currentVideoData;
            if (videoData == null) {
                return original; // User enabled RYD while a video was on screen.
            }
            if (!(original instanceof Spanned)) {
                original = new SpannableString(original);
            }
            return videoData.getDislikesSpanForRegularVideo((Spanned) original);
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }
        return original;
    }

    //
    // Counts drawn over the like and dislike buttons, shared with YouTube Music.
    //

    static {
        ReturnYouTubeDislikeButtons.setVideoDataSource(() -> currentVideoData);
    }

    /**
     * Injection point.
     */
    public static void onYogaSetWidth(long nodePointer, float width) {
        if (RYD_ENABLED) {
            ReturnYouTubeDislikeButtons.onYogaSetWidth(nodePointer, width);
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static CharSequence onComponentHostContentDescription(ViewGroup host,
                                                                 @Nullable CharSequence description) {
        return ReturnYouTubeDislikeButtons.onComponentHostContentDescription(host, description);
    }

    //
    // Like and dislike buttons of the compact action bar drawn by RenderNext.
    //

    /**
     * Start of the element key path of a button of the action bar, followed by the index of the button.
     */
    private static final String ACTION_BUTTON_KEY_PATH_PREFIX = "Key_VideoActionButtonWithVmInputController,";
    private static final int LIKE_BUTTON_INDEX = 0;
    private static final int DISLIKE_BUTTON_INDEX = 1;

    private static final String LIKE_BUTTON_ID = "id.video.like.button";
    private static final String DISLIKE_BUTTON_ID = "id.video.dislike.button";
    private static final String BUTTON_ID_PREFIX = "id.video.";

    /**
     * Fields of the accessibility of a button of the action bar element.
     */
    private static final int ACCESSIBILITY_LABEL_FIELD = 5;
    private static final int ACCESSIBILITY_ID_FIELD = 17;

    private static final ByteTrieSearch dislikeButtonSearch = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes(DISLIKE_BUTTON_ID));

    /**
     * Accessibility labels of the like and dislike buttons of an action bar element.
     */
    private record ActionBarLabels(String like, String dislike) {
    }

    private static final ActionBarLabels NOT_ACTION_BAR = new ActionBarLabels("", "");

    /**
     * Element of a RenderNext root view -> the labels of its like and dislike buttons, or {@link #NOT_ACTION_BAR}.
     * The arrays are compared by identity. Main thread only.
     */
    private static final Map<byte[], ActionBarLabels> actionBarLabels = new WeakHashMap<>();

    /**
     * @return The labels of the like and dislike buttons of the element, if it is an action bar whose first buttons
     *         are the like and dislike buttons, in the order of the buttons of its views. Otherwise {@link #NOT_ACTION_BAR}.
     */
    private static ActionBarLabels parseActionBarLabels(byte[] element) {
        if (!dislikeButtonSearch.matches(element)) {
            return NOT_ACTION_BAR;
        }
        List<ProtoNode> message = ProtoNode.parse(element);
        if (message == null) {
            return NOT_ACTION_BAR;
        }
        List<ProtoNode> buttonIds = new ArrayList<>();
        addButtonIds(message, buttonIds);

        // The element has a compact and a wide action bar, each with its buttons in order.
        ProtoNode likeButton = null;
        for (ProtoNode node : buttonIds) {
            String id = node.getText();
            if (likeButton == null) {
                if (!id.equals(LIKE_BUTTON_ID)) {
                    return NOT_ACTION_BAR;
                }
                likeButton = node;
            } else if (!id.equals(LIKE_BUTTON_ID)) {
                // The like button is in the element once for each of its states.
                return id.equals(DISLIKE_BUTTON_ID)
                        ? new ActionBarLabels(accessibilityLabelOf(likeButton), accessibilityLabelOf(node))
                        : NOT_ACTION_BAR;
            }
        }
        return NOT_ACTION_BAR;
    }

    /**
     * Adds the accessibility ids of the buttons, in order. A short text such as an id can also be read
     * as a message, so the texts are checked before the messages.
     */
    private static void addButtonIds(List<ProtoNode> message, List<ProtoNode> buttonIds) {
        for (ProtoNode node : message) {
            if (node.isText()) {
                if (node.getFieldNumber() == ACCESSIBILITY_ID_FIELD && node.getText().startsWith(BUTTON_ID_PREFIX)) {
                    buttonIds.add(node);
                }
            } else if (node.children != null) {
                addButtonIds(node.children, buttonIds);
            }
        }
    }

    private static String accessibilityLabelOf(ProtoNode accessibilityId) {
        ProtoNode accessibility = accessibilityId.getParent();
        ProtoNode label = accessibility == null ? null : ProtoNode.field(accessibility.children, ACCESSIBILITY_LABEL_FIELD);
        return label != null && label.isText() ? label.getText() : "";
    }

    /**
     * Depth of the node views of the buttons below the root view of the action bar.
     */
    private static final int MAX_ACTION_BUTTON_DEPTH = 4;

    /**
     * Injection point.
     * Called on the main thread after a RenderNext view group laid out its children.
     * RenderNext moves its node views without laying them out, so the buttons are found from the root view.
     */
    public static void onRenderNextLayout(ViewGroup view) {
        if (!RYD_ENABLED) {
            return;
        }
        try {
            if (ElementHostsPatch.getRootView(view) != view) {
                return;
            }

            byte[] element = ElementHostsPatch.getRootViewElement(view);
            ActionBarLabels labels = NOT_ACTION_BAR;
            if (element != null) {
                labels = actionBarLabels.get(element);
                if (labels == null) {
                    labels = parseActionBarLabels(element);
                    actionBarLabels.put(element, labels);
                }
            }
            // The node views can be used again for another element.
            if (labels != NOT_ACTION_BAR || ReturnYouTubeDislikeButtons.hasElementButtons()) {
                updateActionButtons(view, labels, 0);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRenderNextLayout failure", ex);
        }
    }

    private static void updateActionButtons(ViewGroup group, ActionBarLabels labels, int depth) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            if (!(group.getChildAt(i) instanceof ViewGroup child) || !ElementHostsPatch.isElementHost(child)) {
                continue;
            }
            final int index = labels == NOT_ACTION_BAR
                    ? -1
                    : actionButtonIndexOf(ElementHostsPatch.getElementKeyPath(child));
            if (index == LIKE_BUTTON_INDEX || index == DISLIKE_BUTTON_INDEX) {
                final boolean isLike = index == LIKE_BUTTON_INDEX;
                ReturnYouTubeDislikeButtons.setElementButton(child, isLike, isLike ? labels.like() : labels.dislike());
                continue;
            }
            ReturnYouTubeDislikeButtons.clearElementButton(child);
            if (depth < MAX_ACTION_BUTTON_DEPTH) {
                updateActionButtons(child, labels, depth + 1);
            }
        }
    }

    /**
     * @return The index of the button of the action bar, or -1 if the key path is not of a button of the action bar.
     */
    private static int actionButtonIndexOf(@Nullable String keyPath) {
        if (keyPath == null || !keyPath.startsWith(ACTION_BUTTON_KEY_PATH_PREFIX)) {
            return -1;
        }
        final int start = ACTION_BUTTON_KEY_PATH_PREFIX.length();
        int end = keyPath.indexOf(',', start);
        if (end < 0) {
            end = keyPath.length();
        }
        try {
            return Integer.parseInt(keyPath.substring(start, end));
        } catch (NumberFormatException ex) {
            Logger.printDebug(() -> "Unknown action button key path: " + keyPath, ex);
            return -1;
        }
    }

    //
    // Video ID and voting hooks (all players).
    //

    /**
     * Injection point. Uses 'playback response' video ID hook to preload RYD.
     */
    public static void preloadVideoId(String videoId, boolean isShortAndOpeningOrPlaying) {
        try {
            if (!RYD_ENABLED) {
                return;
            }
            if (videoId.equals(lastPrefetchedVideoId)) {
                return;
            }
            if (!Utils.isNetworkConnected()) {
                Logger.printDebug(() -> "Cannot pre-fetch RYD, network is not connected");
                lastPrefetchedVideoId = null;
                return;
            }

            // Shorts shelf in home and subscription feed causes player response hook to be called,
            // and the 'is opening/playing' parameter will be false.
            //
            // Do not load RYD for any Shorts, including Shorts viewed in the regular player.
            // In June 2026 YouTube removed the dislike button from the Shorts player.
            // As of 2026/07/01, RYD's like/dislike estimates for Shorts are potentially incorrect
            // because the RYD API is still accepting Shorts like/dislike submissions.
            //
            // Since users cannot dislike content in the Shorts player, the RYD estimates
            // may be heavily or entirely biased toward "everyone likes this Short",
            // making the estimated dislikes at best unreliable and at worst completely wrong.
            if (VideoInformation.lastPlayerResponseIsShort()) {
                Logger.printDebug(() -> "Ignoring short video ID: " + videoId);
                lastPrefetchedVideoId = videoId;
                return;
            }

            Logger.printDebug(() -> "Prefetching RYD for video: " + videoId);
            ReturnYouTubeDislike fetch = ReturnYouTubeDislike.getFetchForVideoId(videoId);

            lastPrefetchedVideoId = videoId;
        } catch (Exception ex) {
            Logger.printException(() -> "preloadVideoId failure", ex);
        }
    }

    /**
     * Injection point. Uses 'current playing' video ID hook. Always called on main thread.
     */
    public static void newVideoLoaded(String videoId) {
        try {
            if (!RYD_ENABLED) return;
            if (videoId == null || videoId.isBlank()) {
                Logger.printDebug(() -> "Ignoring blank videoId");
                return;
            }

            PlayerType currentPlayerType = PlayerType.getCurrent();
            if (currentPlayerType.isNoneHiddenOrSlidingMinimized()) {
                // Must clear here, otherwise the wrong data can be used for a minimized regular video.
                // Rolling number text should not be cleared,
                // as it's used if incognito Short is opened/closed
                // while a regular video is on screen.
                currentVideoData = null;
                return;
            }

            if (videoIdIsSame(currentVideoData, videoId)) {
                return;
            }
            Logger.printDebug(() -> "New video ID: " + videoId + " playerType: " + currentPlayerType);

            if (!Utils.isNetworkConnected()) {
                Logger.printDebug(() -> "Cannot fetch RYD, network is not connected");
                currentVideoData = null;
                return;
            }

            // Do not fetch if missing, so Shorts in regular player don't show bogus Shorts data.
            currentVideoData = ReturnYouTubeDislike.getFetchForVideoIdOrNull(videoId);
            // The compact bar can mount before the video ID is known.
            ReturnYouTubeDislikeButtons.refreshIconButtonCounts();
        } catch (Exception ex) {
            Logger.printException(() -> "newVideoLoaded failure", ex);
        }
    }

    private static boolean videoIdIsSame(@Nullable ReturnYouTubeDislike fetch, @Nullable String videoId) {
        return (fetch == null && videoId == null)
                || (fetch != null && fetch.getVideoId().equals(videoId));
    }

    /**
     * Injection point.
     * <p>
     * Called when the user likes or dislikes.
     *
     * @param endpoint string that matches {@link Vote#endpoint}.
     * @param videoId  video ID included in the endpoint request body.
     */
    public static void sendVote(String endpoint, String videoId) {
        try {
            if (!RYD_ENABLED) {
                return;
            }
            if (!Utils.isNotEmpty(videoId)) {
                Logger.printDebug(() -> "Ignore playlist votes");
                return;
            }

            if (PlayerType.getCurrent().isNoneHiddenOrMinimized()) {
                return;
            }

            ReturnYouTubeDislike videoData = currentVideoData;
            if (videoData == null) {
                Logger.printDebug(() -> "Cannot send vote, as current video data is null");
                return; // User enabled RYD while a regular video was minimized.
            } else if (!videoIdIsSame(videoData, videoId)) {
                Logger.printDebug(() -> "Cannot vote for video, as video id does not match"
                        + " videoData: " + videoData.getVideoId() + ", endPoint: " + videoId);
                return;
            }

            for (Vote v : Vote.values()) {
                if (v.endpoint.equals(endpoint)) {
                    videoData.sendVote(v);
                    ReturnYouTubeDislikeButtons.invalidateIconButtonCounts();
                    return;
                }
            }

            Logger.printException(() -> "Unknown endpoint: " + endpoint);
        } catch (Exception ex) {
            Logger.printException(() -> "sendVote failure", ex);
        }
    }
}
