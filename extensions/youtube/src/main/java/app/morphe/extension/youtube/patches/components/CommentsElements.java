/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5097
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CarouselItemDatas;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ChipBarModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CollapsedReplies;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CollapsedRepliesElement;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentsFilterFormData;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.FilterOptions;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.Model;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.NewElement;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.SortOptions;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.YoutubeModel;
import app.morphe.extension.youtube.settings.DiscoveredNames;

/**
 * Changes the elements of the comments, such as the filter bar and the carousel below the video.
 */
final class CommentsElements {

    private static final int NO_REPLIES_SHOWN = 0;

    /**
     * Sort of the 'Newest' option of the comments filter bar.
     */
    private static final int SORT_BY_NEWEST = 2;

    private static final int MAX_COLLAPSED_REPLIES = 200;

    /**
     * Buttons of the comments whose replies are not shown, by comment id.
     */
    private static final Map<String, NewElement> collapsedReplies = Collections.synchronizedMap(
            Utils.createSizeRestrictedMap(MAX_COLLAPSED_REPLIES));

    private CommentsElements() {
    }

    /**
     * The button that shows the replies of a comment includes the button that the replies are collapsed to,
     * which accounts get depending on a server experiment. Without it, tapping the comments does nothing.
     *
     * @param collapse If the replies are collapsed and expanded by tapping the comments.
     * @return The changed element, or null if nothing is changed.
     */
    @Nullable
    static NewElement setRepliesCollapse(NewElement element, boolean collapse) {
        Model model = element.getType().getComponentType().getModel();
        YoutubeModel youtubeModel = model.getYoutubeModel();
        if (!youtubeModel.getViewModel().hasViewRepliesButtonViewModel()) {
            return null;
        }

        var button = youtubeModel.getViewModel().getViewRepliesButtonViewModel();
        if (button.hasCollapsedReplies() == collapse) {
            return null;
        }

        var newButton = button.toBuilder();
        if (collapse) {
            // The replies are collapsed to the button that was shown before them.
            if (button.getState().getType() == NO_REPLIES_SHOWN) {
                collapsedReplies.put(button.getCommentId(), element);
            }
            NewElement collapsed = collapsedReplies.get(button.getCommentId());
            if (collapsed == null) {
                return null;
            }
            newButton.setCollapsedReplies(CollapsedReplies.newBuilder().setElement(
                    CollapsedRepliesElement.newBuilder().setNewElement(collapsed)));
        } else {
            newButton.clearCollapsedReplies();
        }

        return setModel(element, model.toBuilder().setYoutubeModel(youtubeModel.toBuilder().setViewModel(
                youtubeModel.getViewModel().toBuilder().setViewRepliesButtonViewModel(newButton))).build());
    }

    /**
     * Tapping a reply of a comment thread that shows its replies below the comment shortens the reply
     * to one line, or shows it whole again. The thread style without it opens the replies on their own page.
     * The thread is the element itself or one of its child elements.
     *
     * @return The element with the thread style without it, or null if nothing is changed.
     */
    @Nullable
    static NewElement removeReplyShortening(NewElement element) {
        Model model = element.getType().getComponentType().getModel();
        if (model.hasCommentThreadModel()) {
            if (model.getCommentThreadModel().getThreadStyle() == 0) {
                return null;
            }
            return setModel(element, model.toBuilder().setCommentThreadModel(
                    model.getCommentThreadModel().toBuilder().clearThreadStyle()).build());
        }

        NewElement.Builder builder = null;
        for (int i = 0, count = element.getChildElementsCount(); i < count; i++) {
            NewElement child = removeReplyShortening(element.getChildElements(i));
            if (child != null) {
                if (builder == null) {
                    builder = element.toBuilder();
                }
                builder.setChildElements(i, child);
            }
        }
        return builder == null ? null : builder.build();
    }

    /**
     * Changes the comments filter bar. The filter bar is the element itself or one of its child elements.
     *
     * @param removeTopics Removes the 'Topics' option, so the comments are never grouped by topic.
     * @param sortByNewest Selects the 'Newest' option by default instead of 'Top'.
     *                     The comments are then loaded with that sort, and the option can still be changed.
     * @return The changed element, or null if nothing is changed.
     */
    @Nullable
    static NewElement changeFilterBar(NewElement element, boolean removeTopics, boolean sortByNewest) {
        Model model = element.getType().getComponentType().getModel();
        if (model.hasChipBarModel()) {
            ChipBarModel original = model.getChipBarModel();
            ChipBarModel chipBar = original;
            if (removeTopics) {
                chipBar = removeTopicsFilter(chipBar);
            }
            if (sortByNewest) {
                chipBar = setDefaultSortNewest(chipBar);
            }
            return chipBar == original
                    ? null
                    : setModel(element, model.toBuilder().setChipBarModel(chipBar).build());
        }

        NewElement.Builder builder = null;
        for (int i = 0, count = element.getChildElementsCount(); i < count; i++) {
            NewElement child = changeFilterBar(element.getChildElements(i), removeTopics, sortByNewest);
            if (child != null) {
                if (builder == null) {
                    builder = element.toBuilder();
                }
                builder.setChildElements(i, child);
            }
        }
        return builder == null ? null : builder.build();
    }

    /**
     * @return The filter bar without the 'Topics' option, or the same filter bar if it has no such option.
     */
    private static ChipBarModel removeTopicsFilter(ChipBarModel chipBar) {
        final int defaultIndex = chipBar.getDefaultFilterIndex();
        int newDefaultIndex = defaultIndex;
        // Index of the option over all sort options, as the default index counts them all.
        int optionIndex = 0;
        ChipBarModel.Builder builder = null;

        for (int i = 0, sortCount = chipBar.getSortOptionsCount(); i < sortCount; i++) {
            SortOptions sortOptions = chipBar.getSortOptions(i);
            SortOptions.Builder sortOptionsBuilder = null;
            int removed = 0;

            for (int j = 0, optionCount = sortOptions.getFilterOptionsCount(); j < optionCount; j++, optionIndex++) {
                if (!getCommentsFilterFormData(sortOptions.getFilterOptions(j)).hasCommentsTopicParams()) {
                    continue;
                }

                Logger.printDebug(() -> "Removing comments Topics filter");
                if (sortOptionsBuilder == null) {
                    sortOptionsBuilder = sortOptions.toBuilder();
                }
                sortOptionsBuilder.removeFilterOptions(j - removed);
                removed++;

                if (optionIndex == defaultIndex) {
                    // Use the first option, usually 'Top'.
                    newDefaultIndex = 0;
                } else if (optionIndex < defaultIndex) {
                    newDefaultIndex--;
                }
            }

            if (sortOptionsBuilder != null) {
                if (builder == null) {
                    builder = chipBar.toBuilder();
                }
                builder.setSortOptions(i, sortOptionsBuilder);
            }
        }

        return builder == null
                ? chipBar
                : builder.setDefaultFilterIndex(newDefaultIndex).build();
    }

    /**
     * The 'Newest' option is found by its sort, as its position differs, such as after a 'Timed' option.
     * Filter bars of other screens have no comments sort, and are not changed.
     *
     * @return The filter bar with the 'Newest' option as default, or the same filter bar if
     *         it already is the default or there is no such option.
     */
    private static ChipBarModel setDefaultSortNewest(ChipBarModel chipBar) {
        // Index of the option over all sort options, as the default index counts them all.
        int optionIndex = 0;
        for (int i = 0, sortCount = chipBar.getSortOptionsCount(); i < sortCount; i++) {
            SortOptions sortOptions = chipBar.getSortOptions(i);
            for (int j = 0, optionCount = sortOptions.getFilterOptionsCount(); j < optionCount; j++, optionIndex++) {
                if (getCommentsFilterFormData(sortOptions.getFilterOptions(j))
                        .getCommentsFilter().getSortBy() != SORT_BY_NEWEST) {
                    continue;
                }

                if (optionIndex == chipBar.getDefaultFilterIndex()) {
                    return chipBar;
                }
                Logger.printDebug(() -> "Setting comments default sort to Newest");
                return chipBar.toBuilder().setDefaultFilterIndex(optionIndex).build();
            }
        }
        return chipBar;
    }

    private static CommentsFilterFormData getCommentsFilterFormData(FilterOptions option) {
        return option.getOnSelected().getApplyFilterCommand().getFilterFormData().getCommentsFilterFormData();
    }

    /**
     * Removes the preview comments or the box to write a comment from the comments page of the carousel
     * below the video, or else the 'Topic' previews from its comment previews, and the carousel items
     * whose title includes any of the hidden titles.
     *
     * @param titles Saves the titles of the carousel, or null to not save them.
     * @return The changed element, or null if nothing is removed.
     */
    @Nullable
    static NewElement filterCarousel(NewElement element, boolean hideTopicPreviews, boolean hidePreviewComment,
                                     List<String> hiddenTitles, @Nullable DiscoveredNames titles) {
        Model model = element.getType().getComponentType().getModel();
        if (!model.hasVideoMetadataCarouselModel()) {
            return null;
        }

        var carousel = model.getVideoMetadataCarouselModel();
        var data = carousel.getData().toBuilder();
        boolean modified = false;

        if (hidePreviewComment) {
            for (int i = 0, count = data.getCarouselItemDatasCount(); i < count; i++) {
                CarouselItemDatas item = data.getCarouselItemDatas(i);
                var viewModel = item.getCarouselItemViewModel();
                // The page is kept with its title, which opens the comments.
                if (viewModel.hasCommentTeaserCarouselItemViewModel() || viewModel.hasCommentsSimpleboxViewModel()) {
                    data.setCarouselItemDatas(i, item.toBuilder().clearCarouselItemViewModel());
                    modified = true;
                }
            }
        }

        if (hideTopicPreviews && !hidePreviewComment) {
            for (int i = 0, count = data.getCarouselItemDatasCount(); i < count; i++) {
                CarouselItemDatas item = removeTopicPreviews(data.getCarouselItemDatas(i));
                if (item != null) {
                    data.setCarouselItemDatas(i, item);
                    modified = true;
                }
            }
        }

        if (!hiddenTitles.isEmpty() || titles != null) {
            // The items and their titles have the same index.
            for (int i = data.getCarouselTitleDatasCount() - 1; i >= 0; i--) {
                String title = data.getCarouselTitleDatas(i).getTitle();
                Logger.printDebug(() -> "Comments carousel title: " + title);
                if (titles != null) {
                    titles.add(title);
                }

                for (String hiddenTitle : hiddenTitles) {
                    if (title.contains(hiddenTitle)) {
                        data.removeCarouselItemDatas(i);
                        data.removeCarouselTitleDatas(i);
                        modified = true;
                        break;
                    }
                }
            }
        }

        if (!modified) {
            return null;
        }

        return setModel(element, model.toBuilder()
                .setVideoMetadataCarouselModel(carousel.toBuilder().setData(data))
                .build());
    }

    /**
     * Tapping a 'Topic' preview opens the comments grouped by that topic.
     *
     * @return The item without its 'Topic' previews, or null if it has none.
     */
    @Nullable
    private static CarouselItemDatas removeTopicPreviews(CarouselItemDatas item) {
        var viewModel = item.getCarouselItemViewModel();
        if (!viewModel.hasCommentTeaserCarouselItemViewModel()) {
            return null;
        }

        var teaserItem = viewModel.getCommentTeaserCarouselItemViewModel().toBuilder();
        final int teaserCount = teaserItem.getTeasersCount();
        for (int i = teaserCount - 1; i >= 0; i--) {
            // Unlike the comment previews, a 'Topic' preview has no author.
            if (!teaserItem.getTeasers(i).getCommentsEntryPointTeaserViewModel().hasAuthor()) {
                teaserItem.removeTeasers(i);
            }
        }

        // Keep previews without an author when they are all there is, as they are then no
        // 'Topic' previews shown next to comments, and the item would be empty without them.
        final int newTeaserCount = teaserItem.getTeasersCount();
        if (newTeaserCount == teaserCount || newTeaserCount == 0) {
            return null;
        }

        Logger.printDebug(() -> "Removing " + (teaserCount - newTeaserCount) + " comments Topic previews");
        return item.toBuilder().setCarouselItemViewModel(viewModel.toBuilder()
                .setCommentTeaserCarouselItemViewModel(teaserItem)).build();
    }

    private static NewElement setModel(NewElement element, Model model) {
        var type = element.getType();
        return element.toBuilder().setType(type.toBuilder().setComponentType(
                type.getComponentType().toBuilder().setModel(model))).build();
    }
}
