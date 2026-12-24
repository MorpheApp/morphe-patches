/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.youtube.patches.utils;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeDislike;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarOverflow;

/**
 * Changes the buttons of the action bar of a video, also those inside another item.
 */
public final class VideoActionBarItems {

    /**
     * Changes one item.
     *
     * @param <E> The exception that the change can throw.
     */
    public interface Mapper<E extends Exception> {
        /**
         * @return The changed item, or the same object if nothing changes.
         */
        VideoActionBarItemContent map(VideoActionBarItemContent item) throws E;
    }

    private VideoActionBarItems() {
    }

    /**
     * @return The actions with the changed items, or null if no item changed.
     */
    @Nullable
    public static <E extends Exception> List<VideoActionBarItem> mapActions(
            List<VideoActionBarItem> actions, Mapper<E> mapper) throws E {
        List<VideoActionBarItem> newActions = null;
        for (int i = 0, count = actions.size(); i < count; i++) {
            VideoActionBarItem action = actions.get(i);
            VideoActionBarItemContent content = mapper.map(action.getContent());
            if (content != action.getContent()) {
                if (newActions == null) newActions = new ArrayList<>(actions);
                newActions.set(i, action.toBuilder().setContent(content).build());
            }
        }
        return newActions;
    }

    /**
     * @return If the item only holds other items, see {@link #mapNested}.
     */
    public static boolean hasNested(VideoActionBarItemContent item) {
        return item.hasOverflow() || item.hasLikeDislikeButtons();
    }

    /**
     * Changes the items inside an item: the buttons of the minimal layout and of its menu,
     * or the like and the dislike button of the classic layout.
     *
     * @return The changed item, or the same object if nothing changes.
     */
    public static <E extends Exception> VideoActionBarItemContent mapNested(
            VideoActionBarItemContent item, Mapper<E> mapper) throws E {
        if (item.hasOverflow()) {
            VideoActionBarOverflow overflow = item.getOverflow();
            VideoActionBarOverflow.Builder builder = null;
            for (int i = 0, count = overflow.getShownItemsCount(); i < count; i++) {
                VideoActionBarItemContent shown = mapper.map(overflow.getShownItems(i));
                if (shown != overflow.getShownItems(i)) {
                    if (builder == null) builder = overflow.toBuilder();
                    builder.setShownItems(i, shown);
                }
            }
            for (int i = 0, count = overflow.getMenuItemsCount(); i < count; i++) {
                VideoActionBarItemContent menuItem = mapper.map(overflow.getMenuItems(i));
                if (menuItem != overflow.getMenuItems(i)) {
                    if (builder == null) builder = overflow.toBuilder();
                    builder.setMenuItems(i, menuItem);
                }
            }
            return builder == null ? item : item.toBuilder().setOverflow(builder).build();
        }

        if (item.hasLikeDislikeButtons()) {
            VideoActionBarLikeDislike pair = item.getLikeDislikeButtons();
            VideoActionBarItemContent like = mapper.map(pair.getLikeButton());
            VideoActionBarItemContent dislike = mapper.map(pair.getDislikeButton());
            return like == pair.getLikeButton() && dislike == pair.getDislikeButton()
                    ? item
                    : item.toBuilder().setLikeDislikeButtons(pair.toBuilder()
                            .setLikeButton(like)
                            .setDislikeButton(dislike)).build();
        }

        return item;
    }

    /**
     * The number is the title of the like button until the like count entity of the video is loaded.
     *
     * @return The item with a like button that shows no number, or the same object if it has no like button.
     */
    public static VideoActionBarItemContent withoutLikeCount(VideoActionBarItemContent item) {
        if (item.hasLikeButton()) {
            return item.toBuilder().setLikeButton(withoutTitles(item.getLikeButton())
                    .clearLikeCountEnabled()).build();
        }

        VideoActionBarItemContent newItem = mapNested(item, VideoActionBarItems::withoutLikeCount);
        if (newItem != item && newItem.hasLikeDislikeButtons()) {
            return newItem.toBuilder().setLikeDislikeButtons(newItem.getLikeDislikeButtons().toBuilder()
                    .clearShowLikeCount()
                    .clearLikeCount()).build();
        }
        return newItem;
    }

    /**
     * Same as {@link #withoutLikeCount}, except the like and dislike button of the classic layout keeps
     * the key of its like count entity, for when the texts of the entity are emptied.
     *
     * @return The item with a like button that shows no number, or the same object if it has no like button.
     */
    public static VideoActionBarItemContent withEmptiedLikeCount(VideoActionBarItemContent item) {
        if (!item.hasLikeDislikeButtons()) {
            return withoutLikeCount(item);
        }
        return mapNested(item, nested -> nested.hasLikeButton()
                ? nested.toBuilder().setLikeButton(withoutTitles(nested.getLikeButton())).build()
                : nested);
    }

    private static LikeButtonViewModel.Builder withoutTitles(LikeButtonViewModel likeButton) {
        ToggleButtonViewModelHolder holder = likeButton.getToggleButtonViewModel();
        ToggleButtonViewModel toggleButton = holder.getToggleButtonViewModel();
        return likeButton.toBuilder()
                .setToggleButtonViewModel(holder.toBuilder()
                        .setToggleButtonViewModel(toggleButton.toBuilder()
                                .setDefaultButtonViewModel(withoutTitle(toggleButton.getDefaultButtonViewModel()))
                                .setToggledButtonViewModel(withoutTitle(toggleButton.getToggledButtonViewModel()))));
    }

    private static ButtonViewModelHolder withoutTitle(ButtonViewModelHolder button) {
        return button.toBuilder().setButtonViewModel(button.getButtonViewModel().toBuilder().clearTitle()).build();
    }
}
