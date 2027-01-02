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

import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.util.Base64;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislike;
import app.morphe.extension.shared.returnyoutubedislike.ReturnYouTubeDislikeButtons;
import app.morphe.extension.shared.returnyoutubedislike.requests.RYDVoteData;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeStatusEntityKey;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Handles all interaction of UI patch components.
 */
@SuppressWarnings("unused")
public class ReturnYouTubeDislikePatch {

    private static final Boolean RYD_ENABLED = Settings.RYD_ENABLED.get();
    private static final boolean HIDE_LIKE_COUNT = Settings.HIDE_LIKE_COUNT.get();
    /**
     * If counts are drawn on the like and dislike buttons: the dislikes, and the likes of the compact action bar,
     * where YouTube shows no counts. The like count of the other action bars is drawn by YouTube.
     */
    private static final boolean DRAW_BUTTON_COUNTS = RYD_ENABLED && !Settings.RYD_HIDE_ACTION_BAR_COUNTS.get();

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

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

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
            // Without the like count, the text would be taken for the likes of a video whose owner hid them.
            if (!RYD_ENABLED || HIDE_LIKE_COUNT) {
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
        ReturnYouTubeDislikeButtons.setLikeCountHidden(HIDE_LIKE_COUNT);
    }

    /**
     * Injection point.
     */
    public static void onYogaSetWidth(long nodePointer, float width) {
        if (DRAW_BUTTON_COUNTS) {
            ReturnYouTubeDislikeButtons.onYogaSetWidth(nodePointer, width);
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static CharSequence onComponentHostContentDescription(ViewGroup host,
                                                                 @Nullable CharSequence description) {
        return DRAW_BUTTON_COUNTS
                ? ReturnYouTubeDislikeButtons.onComponentHostContentDescription(host, description)
                : description;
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
     * Root views whose buttons are updated once the current layout pass is done. Main thread only.
     */
    private static final Set<View> pendingRootViews = Collections.newSetFromMap(new WeakHashMap<>());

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
        if (!DRAW_BUTTON_COUNTS) {
            return;
        }
        try {
            // The root view can be laid out before RenderNext adds the node views of the buttons.
            View rootView = RenderNextElementsPatch.getRootView(view);
            if (!(rootView instanceof ViewGroup root)) {
                return;
            }

            byte[] element = RenderNextElementsPatch.getRootViewElement(root);
            RenderNextDislikeCount.onLayout(root);

            ActionBarLabels labels = NOT_ACTION_BAR;
            if (element != null) {
                labels = actionBarLabels.get(element);
                if (labels == null) {
                    labels = parseActionBarLabels(element);
                    actionBarLabels.put(element, labels);
                }
            }
            // The node views can be used again for another element, which lays out its root view.
            if ((labels != NOT_ACTION_BAR || (root == view && ReturnYouTubeDislikeButtons.hasElementButtons()))
                    && pendingRootViews.add(root)) {
                ActionBarLabels rootLabels = labels;
                // The node views of the element are laid out after the root view.
                root.post(() -> {
                    try {
                        pendingRootViews.remove(root);
                        updateActionButtons(root, rootLabels, 0);
                    } catch (Exception ex) {
                        Logger.printException(() -> "updateActionButtons failure", ex);
                    }
                });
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
                    : actionButtonIndexOf(RenderNextElementsPatch.getElementKeyPath(child));
            // The first button of the classic layout has both the like and the dislike button and shows the likes
            // beside the icon, and RenderNextDislikeCount shows the dislikes. The icon only buttons are about square.
            if ((index == LIKE_BUTTON_INDEX || index == DISLIKE_BUTTON_INDEX)
                    && child.getWidth() < 2 * child.getHeight()) {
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
    // Like and dislike button with counts, drawn by RenderNext.
    //

    @Nullable
    static String getOpenedVideoDislikes() {
        ReturnYouTubeDislike videoData = currentVideoData;
        return videoData == null ? null : videoData.getFormattedDislikes();
    }

    /**
     * Video id -> the like counts of its like count entity, one of which its like button shows.
     */
    private static final Map<String, Set<String>> likeCounts = Utils.createSizeRestrictedMap(20);

    /**
     * Width to add to the animated number that RenderNext measures on the thread.
     */
    private static final ThreadLocal<Integer> addedNumberWidth = new ThreadLocal<>();

    /**
     * Injection point.
     * Called before RenderNext measures an animated number. The like count of the player is measured with room
     * for the dislikes, see {@link RenderNextDislikeCount}. Litho does not use this code.
     */
    public static void onNumberMeasured(TextPaint paint, String number) {
        if (!DRAW_BUTTON_COUNTS) {
            return;
        }
        addedNumberWidth.remove();
        try {
            ReturnYouTubeDislike videoData = currentVideoData;
            boolean isLikeCount = false;
            boolean isOpenedVideo = false;
            synchronized (likeCounts) {
                for (Map.Entry<String, Set<String>> entry : likeCounts.entrySet()) {
                    if (entry.getValue().contains(number)) {
                        isLikeCount = true;
                        isOpenedVideo |= videoData != null && videoData.getVideoId().equals(entry.getKey());
                    }
                }
            }
            if (!isLikeCount) {
                return;
            }
            Object processor = RenderNextElementsPatch.getRunningProcessor();
            String dislikes = isOpenedVideo ? getOpenedVideoDislikes() : null;
            if (processor != null) {
                addedNumberWidth.set(RenderNextDislikeCount.measureRoom(processor, paint, dislikes));
            }
            // Without the added width, the dislike button is drawn over the like count.
            Logger.printDebug(() -> "Measured like count: " + number + " dislikes: " + dislikes
                    + " added width: " + addedNumberWidth.get() + " processor: " + processor);
        } catch (Exception ex) {
            Logger.printException(() -> "onNumberMeasured failure", ex);
        }
    }

    /**
     * Injection point.
     * Called after {@link #onNumberMeasured(TextPaint, String)}.
     */
    public static float getNumberWidth(float width) {
        Integer addedWidth = addedNumberWidth.get();
        return addedWidth == null ? width : width + addedWidth;
    }

    /**
     * Injection point.
     *
     * @param offset The gap before the number, which is drawn in the center of its bounds.
     */
    public static float getNumberOffset(Object unit, float offset) {
        return RenderNextDislikeCount.getNumberOffset(unit, offset);
    }

    /**
     * Injection point.
     *
     * @return If RenderNext must not draw the image.
     */
    public static boolean isRenderNextImageHidden(Object unit, Canvas canvas) {
        return RenderNextDislikeCount.isDrawnElsewhere(unit);
    }

    /**
     * Injection point.
     */
    public static int getRenderNextColor(Object unit, int color) {
        return RenderNextDislikeCount.isDrawnElsewhere(unit) ? Color.TRANSPARENT : color;
    }

    /**
     * Injection point.
     */
    public static boolean onRenderNextTouch(ViewGroup view, MotionEvent event) {
        try {
            return RenderNextDislikeCount.onTouch(view, event);
        } catch (Exception ex) {
            Logger.printException(() -> "onRenderNextTouch failure", ex);
            return false;
        }
    }

    private static final boolean FORCE_RENDERNEXT = ForceRenderNextPatch.isPatchIncluded()
            && Settings.FORCE_RENDERNEXT.get();

    /**
     * The like count entity of a video, and its key, a {@link LikeStatusEntityKey} encoded with URL safe Base64.
     */
    private static final int LIKE_COUNT_ENTITY_TYPE = 445;
    private static final int LIKE_COUNT_KEY_FIELD = 1;

    /**
     * Fields of the like count shown with each vote of the user, compact (26K) and full (26,634).
     */
    private static final int[] LIKE_COUNT_FIELDS = {4, 5, 6, 7, 8, 9};
    private static final Vote[] LIKE_COUNT_VOTES = {Vote.LIKE, Vote.DISLIKE, Vote.LIKE_REMOVE,
            Vote.LIKE, Vote.DISLIKE, Vote.LIKE_REMOVE};
    private static final int LIKE_COUNT_TEXT_FIELD = 1;

    /**
     * @param likeStatusKey The key of the like status or like count entity of a video,
     *                      a {@link LikeStatusEntityKey} encoded with URL safe Base64.
     * @return The RYD data of the video, or null if not available, such as for a Short, which is not fetched.
     */
    @Nullable
    private static RYDVoteData getVoteData(String likeStatusKey) throws IOException {
        String videoId = getVideoId(likeStatusKey);
        ReturnYouTubeDislike videoData = ReturnYouTubeDislike.getFetchForVideoIdOrNull(videoId);
        RYDVoteData voteData = videoData == null ? null : videoData.getFetchData(Utils.isCurrentlyOnMainThread()
                ? 0
                : ReturnYouTubeDislike.MAX_MILLISECONDS_TO_BLOCK_UI_WAITING_FOR_FETCH);
        if (voteData == null) {
            Logger.printDebug(() -> "RYD data not available for the RenderNext buttons: " + videoId);
        }
        return voteData;
    }

    private static String getVideoId(String likeStatusKey) throws IOException {
        return LikeStatusEntityKey.parseFrom(
                Base64.decode(Uri.decode(likeStatusKey), Base64.URL_SAFE)).getVideoId();
    }

    /**
     * RenderNext only makes room for the dislikes when it measures the like count, see
     * {@link #onNumberMeasured(TextPaint, String)}. So 'Hide like count' keeps the like count
     * of the classic like and dislike button, and its texts are emptied when they are loaded.
     *
     * @return If the like count is hidden by emptying its texts, and must not be removed from the button.
     */
    public static boolean isLikeCountEmptied() {
        return HIDE_LIKE_COUNT && DRAW_BUTTON_COUNTS && isPatchIncluded();
    }

    /**
     * If the like count entities are used, to make room for the dislikes or to replace the text of hidden likes.
     */
    private static final boolean USE_LIKE_COUNT_ENTITIES = DRAW_BUTTON_COUNTS
            || (RYD_ENABLED && FORCE_RENDERNEXT && !HIDE_LIKE_COUNT);

    /**
     * Injection point.
     * Called for each entity sent by the server, see {@link #LIKE_COUNT_ENTITY_TYPE}.
     * <p>
     * If the video owner hid the likes, the like button shows a text without a number. Litho replaces the text
     * when it creates it, but RenderNext shows the like count of the like count entity of the video for the vote
     * of the user, so it's replaced there. Litho uses the entity too, so only with Force RenderNext,
     * where the action bar is drawn with Litho only if a filter hides it.
     * <p>
     * With 'Hide like count' the texts are emptied instead, see {@link #isLikeCountEmptied()}.
     */
    public static byte[] onLikeCountLoaded(int entityType, byte[] payload) {
        if (entityType != LIKE_COUNT_ENTITY_TYPE || !USE_LIKE_COUNT_ENTITIES || payload == null) {
            return payload;
        }

        try {
            List<ProtoNode> root = ProtoNode.parse(payload);
            ProtoNode key = ProtoNode.field(root, LIKE_COUNT_KEY_FIELD);
            if (key == null || !key.isText()) {
                return payload;
            }
            RYDVoteData voteData = null;
            boolean voteDataFetched = false;
            boolean modified = false;
            Set<String> counts = new HashSet<>();
            for (int i = 0; i < LIKE_COUNT_FIELDS.length; i++) {
                ProtoNode text = ProtoNode.field(ProtoNode.message(root, LIKE_COUNT_FIELDS[i]), LIKE_COUNT_TEXT_FIELD);
                if (text == null || !text.isText()) {
                    continue;
                }
                if (HIDE_LIKE_COUNT) {
                    text.setText("");
                    counts.add("");
                    modified = true;
                    continue;
                }
                if (!FORCE_RENDERNEXT || Utils.containsNumber(text.getText())) {
                    counts.add(text.getText());
                    continue;
                }
                if (!voteDataFetched) {
                    voteDataFetched = true;
                    voteData = getVoteData(key.getText());
                }
                if (voteData == null) {
                    counts.add(text.getText());
                    continue;
                }
                text.setText(ReturnYouTubeDislike.formatHiddenLikes(voteData, LIKE_COUNT_VOTES[i]));
                counts.add(text.getText());
                modified = true;
            }
            synchronized (likeCounts) {
                likeCounts.put(getVideoId(key.getText()), counts);
            }

            return modified ? ProtoNode.write(root) : payload;
        } catch (Exception ex) {
            Logger.printException(() -> "onLikeCountLoaded failure", ex);
        }

        return payload;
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

            if (ReturnYouTubeDislikeButtons.isCurrentVideo(videoId)) {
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
            if (PlayerType.getCurrent().isNoneHiddenOrMinimized()) {
                return;
            }

            ReturnYouTubeDislikeButtons.sendVote(endpoint, videoId);
        } catch (Exception ex) {
            Logger.printException(() -> "sendVote failure", ex);
        }
    }
}
