/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */


package app.morphe.extension.youtube.patches.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.LikeButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModel;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ToggleButtonViewModelHolder;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItem;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarItemContent;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeCount;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarLikeDislike;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.VideoActionBarOverflow;

public class VideoActionBarItemsTest {
    private static final VideoActionBarItemContent SHARE = button("share");
    private static final VideoActionBarItemContent SAVE = button("save");
    private static final VideoActionBarItemContent NEW_SAVE = button("new save");

    private static VideoActionBarItemContent button(String targetId) {
        return VideoActionBarItemContent.newBuilder()
                .setButton(ButtonViewModel.newBuilder().setTargetId(targetId))
                .build();
    }

    private static VideoActionBarItem action(VideoActionBarItemContent content) {
        return VideoActionBarItem.newBuilder().setContent(content).build();
    }

    /** Replaces the Save button, wherever it is. */
    private static VideoActionBarItemContent replaceSave(VideoActionBarItemContent item) {
        if (VideoActionBarItems.hasNested(item)) {
            return VideoActionBarItems.mapNested(item, VideoActionBarItemsTest::replaceSave);
        }
        return item.equals(SAVE) ? NEW_SAVE : item;
    }

    @Test
    public void unchangedItemsAreTheSameObjects() {
        VideoActionBarItemContent overflow = VideoActionBarItemContent.newBuilder()
                .setOverflow(VideoActionBarOverflow.newBuilder().addShownItems(SHARE).addMenuItems(SHARE))
                .build();
        VideoActionBarItemContent pair = VideoActionBarItemContent.newBuilder()
                .setLikeDislikeButtons(VideoActionBarLikeDislike.newBuilder()
                        .setLikeButton(SHARE).setDislikeButton(SHARE))
                .build();

        assertSame(overflow, replaceSave(overflow));
        assertSame(pair, replaceSave(pair));
        assertNull(VideoActionBarItems.mapActions(
                List.of(action(overflow), action(pair)), VideoActionBarItemsTest::replaceSave));
    }

    @Test
    public void onlyTheChangedButtonOfTheOverflowIsReplaced() {
        VideoActionBarOverflow overflow = VideoActionBarOverflow.newBuilder()
                .addShownItems(SHARE).addShownItems(SAVE)
                .addMenuItems(SAVE).addMenuItems(SHARE)
                .build();

        List<VideoActionBarItem> actions = VideoActionBarItems.mapActions(
                List.of(action(SHARE), action(VideoActionBarItemContent.newBuilder().setOverflow(overflow).build())),
                VideoActionBarItemsTest::replaceSave);

        assertEquals(SHARE, actions.get(0).getContent());
        VideoActionBarOverflow changed = actions.get(1).getContent().getOverflow();
        assertEquals(List.of(SHARE, NEW_SAVE), changed.getShownItemsList());
        assertEquals(List.of(NEW_SAVE, SHARE), changed.getMenuItemsList());
    }

    @Test
    public void theOtherButtonOfThePairIsKept() {
        VideoActionBarItemContent pair = VideoActionBarItemContent.newBuilder()
                .setLikeDislikeButtons(VideoActionBarLikeDislike.newBuilder()
                        .setLikeButton(SHARE).setDislikeButton(SAVE))
                .build();

        VideoActionBarLikeDislike changed = replaceSave(pair).getLikeDislikeButtons();

        assertEquals(SHARE, changed.getLikeButton());
        assertEquals(NEW_SAVE, changed.getDislikeButton());
    }

    private static ButtonViewModelHolder likeState(String iconName, String title) {
        return ButtonViewModelHolder.newBuilder()
                .setButtonViewModel(ButtonViewModel.newBuilder().setIconName(iconName).setTitle(title))
                .build();
    }

    private static VideoActionBarItemContent like(String title, String likedTitle) {
        return VideoActionBarItemContent.newBuilder()
                .setLikeButton(LikeButtonViewModel.newBuilder()
                        .setLikeStatusEntityKey("status")
                        .setToggleButtonViewModel(ToggleButtonViewModelHolder.newBuilder()
                                .setToggleButtonViewModel(ToggleButtonViewModel.newBuilder()
                                        .setDefaultButtonViewModel(likeState("like", title))
                                        .setToggledButtonViewModel(likeState("liked", likedTitle)))))
                .build();
    }

    @Test
    public void likeCountIsRemovedButTheLikeButtonIsKept() {
        VideoActionBarItemContent pair = VideoActionBarItemContent.newBuilder()
                .setLikeDislikeButtons(VideoActionBarLikeDislike.newBuilder()
                        .setLikeButton(like("26K", "27K")).setDislikeButton(SHARE)
                        .setShowLikeCount(true)
                        .setLikeCount(VideoActionBarLikeCount.newBuilder().setEntityKey("count")))
                .build();
        VideoActionBarItemContent overflow = VideoActionBarItemContent.newBuilder()
                .setOverflow(VideoActionBarOverflow.newBuilder().addShownItems(like("26K", "27K")).addMenuItems(SAVE))
                .build();

        assertEquals(VideoActionBarLikeDislike.newBuilder()
                        .setLikeButton(like("", "")).setDislikeButton(SHARE).build(),
                VideoActionBarItems.withoutLikeCount(pair).getLikeDislikeButtons());
        assertEquals(VideoActionBarOverflow.newBuilder().addShownItems(like("", "")).addMenuItems(SAVE).build(),
                VideoActionBarItems.withoutLikeCount(overflow).getOverflow());
        assertSame(SHARE, VideoActionBarItems.withoutLikeCount(SHARE));
    }

    @Test
    public void likeCountEntityOfThePairIsKeptWithoutTheTitles() {
        VideoActionBarItemContent pair = VideoActionBarItemContent.newBuilder()
                .setLikeDislikeButtons(VideoActionBarLikeDislike.newBuilder()
                        .setLikeButton(like("26K", "27K")).setDislikeButton(SHARE)
                        .setShowLikeCount(true)
                        .setLikeCount(VideoActionBarLikeCount.newBuilder().setEntityKey("count")))
                .build();
        VideoActionBarItemContent overflow = VideoActionBarItemContent.newBuilder()
                .setOverflow(VideoActionBarOverflow.newBuilder().addShownItems(like("26K", "27K")).addMenuItems(SAVE))
                .build();

        assertEquals(VideoActionBarLikeDislike.newBuilder()
                        .setLikeButton(like("", "")).setDislikeButton(SHARE)
                        .setShowLikeCount(true)
                        .setLikeCount(VideoActionBarLikeCount.newBuilder().setEntityKey("count")).build(),
                VideoActionBarItems.withoutLikeCountKeepingPairEntity(pair).getLikeDislikeButtons());
        assertEquals(VideoActionBarOverflow.newBuilder().addShownItems(like("", "")).addMenuItems(SAVE).build(),
                VideoActionBarItems.withoutLikeCountKeepingPairEntity(overflow).getOverflow());
    }
}
