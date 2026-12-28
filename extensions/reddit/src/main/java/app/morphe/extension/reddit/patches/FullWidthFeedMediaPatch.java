/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3516
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.content.res.Resources;

import app.morphe.extension.reddit.settings.Settings;

@SuppressWarnings("unused")
public final class FullWidthFeedMediaPatch {

    /**
     * Implemented by the content props of the post details during patching.
     */
    public interface PostContentProps {
        Object patch_getPostContent();
    }

    /**
     * Implemented by GIF and video post content during patching.
     */
    public interface VideoContent {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Post card style also needs media without side padding, because the
     * blurred picture around the media fills the width of the card.
     */
    private static boolean isFeedMediaFullWidth() {
        return PostCardStylePatch.isEnabled()
                || (isPatchIncluded() && Settings.FULL_WIDTH_FEED_MEDIA.get());
    }

    /**
     * Injection point.
     * <p>
     * Feed post styles inset media with side padding and rounded corners when this is true.
     */
    public static boolean isFeedMediaInsetEnabled(boolean original) {
        return original && !isFeedMediaFullWidth();
    }

    /**
     * Injection point.
     * <p>
     * Height of feed media is computed for the screen width minus this inset (in pixels).
     */
    public static int getFeedMediaInset(int original) {
        if (PostCardStylePatch.isEnabled()) return PostCardStylePatch.getMediaInset();
        return isFeedMediaFullWidth() ? 0 : original;
    }

    /**
     * Injection point.
     * <p>
     * Same as {@link #getFeedMediaInset(int)}, for YouTube videos in the feed.
     */
    public static int getFeedYouTubeInset(int original) {
        if (PostCardStylePatch.isEnabled()) return PostCardStylePatch.getYouTubeInset(original);
        return isFeedMediaFullWidth() ? 0 : original;
    }

    /**
     * Injection point.
     * <p>
     * Side padding of YouTube videos in the feed, in dp.
     */
    public static float getFeedYouTubeSidePadding(float original) {
        return isFeedMediaFullWidth() ? 0 : original;
    }

    /**
     * Injection point.
     * <p>
     * Clips YouTube videos in the feed with rounded corners and an outline.
     */
    public static Object applyMediaShape(Object modifier) {
        return isFeedMediaFullWidth() ? modifier : applyOriginalMediaShape(modifier);
    }

    /**
     * @return The modifier, clipped with rounded corners and an outline.
     */
    public static Object applyOriginalMediaShape(Object modifier) {
        return modifier;  // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * The post details inset media with side padding and rounded corners when this is true.
     */
    public static boolean isMediaInsetEnabled(boolean original) {
        return original && !Settings.FULL_WIDTH_FEED_MEDIA.get();
    }

    /**
     * Injection point.
     * <p>
     * Side padding of embedded media in the post details, in dp.
     */
    public static float getMediaSidePadding(float original) {
        return Settings.FULL_WIDTH_FEED_MEDIA.get() ? 0 : original;
    }

    /**
     * Injection point.
     * <p>
     * Clips embedded media with rounded corners and an outline.
     */
    public static Object applyEmbedMediaShape(Object modifier, Object inspectorInfo, Object factory) {
        return Settings.FULL_WIDTH_FEED_MEDIA.get()
                ? modifier
                : applyOriginalEmbedMediaShape(modifier, inspectorInfo, factory);
    }

    /**
     * @return The modifier, clipped with rounded corners and an outline.
     */
    public static Object applyOriginalEmbedMediaShape(Object modifier, Object inspectorInfo, Object factory) {
        return modifier;  // Modified during patching.
    }

    /**
     * Injection point.
     * <p>
     * The post details pad videos at the sides, with the rest of the post content.
     */
    public static boolean isPostContentInset(boolean original, Object props) {
        if (!original || !Settings.FULL_WIDTH_FEED_MEDIA.get()) return original;
        return !(((PostContentProps) props).patch_getPostContent() instanceof VideoContent);
    }

    /**
     * Injection point.
     * <p>
     * Display width of a video in the post details, in pixels.
     */
    public static int getPostVideoWidth(int width) {
        if (!Settings.FULL_WIDTH_FEED_MEDIA.get() || width <= 0) return width;
        return Resources.getSystem().getDisplayMetrics().widthPixels;
    }

    /**
     * Injection point.
     * <p>
     * Display height of a video in the post details, in pixels, scaled to the full width.
     */
    public static int getPostVideoHeight(int width, int height) {
        if (!Settings.FULL_WIDTH_FEED_MEDIA.get() || width <= 0 || height <= 0) return height;
        return (int) ((long) height * getPostVideoWidth(width) / width);
    }
}
