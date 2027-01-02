/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5097
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.annotation.Nullable;

import org.junit.Test;

import java.util.Collections;
import java.util.List;

import app.morphe.extension.youtube.innertube.NextResponseOuterClass.AnimatedTeaserCarouselItemModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ApplyFilterCommand;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CarouselItemDatas;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CarouselItemViewModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CarouselTitleDatas;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ChipBarModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CollapsedReplies;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CollapsedRepliesElement;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentTeaserAuthor;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentThreadModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentTeaserCarouselItemViewModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.OpenCommentsCommand;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentsSimpleboxViewModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentTeasers;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentsEntryPointTeaserViewModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentsFilterFormData;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.CommentsTopicParams;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ComponentType;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.Data;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.FilterFormData;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.FilterOnSelected;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.FilterOptions;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.Model;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.NewElement;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.SortOptions;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.Type;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.VideoMetadataCarouselModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ViewModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ViewRepliesButtonState;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.ViewRepliesButtonViewModel;
import app.morphe.extension.youtube.innertube.NextResponseOuterClass.YoutubeModel;

public class CommentsElementsTest {

    private static FilterOptions option(boolean topics) {
        var formData = CommentsFilterFormData.newBuilder();
        if (topics) {
            formData.setCommentsTopicParams(CommentsTopicParams.getDefaultInstance());
        }
        return FilterOptions.newBuilder().setOnSelected(FilterOnSelected.newBuilder()
                .setApplyFilterCommand(ApplyFilterCommand.newBuilder().setFilterFormData(
                        FilterFormData.newBuilder().setCommentsFilterFormData(formData)))).build();
    }

    private static NewElement element(Model model) {
        return NewElement.newBuilder().setType(Type.newBuilder().setComponentType(
                ComponentType.newBuilder().setModel(model))).build();
    }

    private static NewElement repliesButton(String commentId, int state, @Nullable NewElement collapsed) {
        var button = ViewRepliesButtonViewModel.newBuilder().setCommentId(commentId)
                .setState(ViewRepliesButtonState.newBuilder().setType(state));
        if (collapsed != null) {
            button.setCollapsedReplies(CollapsedReplies.newBuilder().setElement(
                    CollapsedRepliesElement.newBuilder().setNewElement(collapsed)));
        }
        return element(Model.newBuilder().setYoutubeModel(YoutubeModel.newBuilder().setViewModel(
                ViewModel.newBuilder().setViewRepliesButtonViewModel(button))).build());
    }

    private static NewElement collapsedOf(NewElement element) {
        return element.getType().getComponentType().getModel().getYoutubeModel().getViewModel()
                .getViewRepliesButtonViewModel().getCollapsedReplies().getElement().getNewElement();
    }

    @Test
    public void removesCollapsedReplies() {
        var closed = repliesButton("a", 0, null);

        assertEquals(closed, CommentsElements.setRepliesCollapse(repliesButton("a", 0, closed), false));
        assertNull(CommentsElements.setRepliesCollapse(closed, false));
        assertNull(CommentsElements.setRepliesCollapse(chipBar(0, option(false)), false));
    }

    @Test
    public void addsCollapsedReplies() {
        var closed = repliesButton("b", 0, null);
        var more = repliesButton("b", 1, null);

        // The button that the replies are collapsed to is not known.
        assertNull(CommentsElements.setRepliesCollapse(more, true));

        assertEquals(closed, collapsedOf(CommentsElements.setRepliesCollapse(closed, true)));
        assertEquals(closed, collapsedOf(CommentsElements.setRepliesCollapse(more, true)));
        assertNull(CommentsElements.setRepliesCollapse(repliesButton("c", 1, null), true));
        assertNull(CommentsElements.setRepliesCollapse(repliesButton("b", 1, closed), true));
    }

    private static NewElement commentThread(int threadStyle) {
        return element(Model.newBuilder().setCommentThreadModel(
                CommentThreadModel.newBuilder().setThreadStyle(threadStyle)).build());
    }

    @Test
    public void removesReplyShortening() {
        var container = NewElement.newBuilder().addChildElements(commentThread(1)).build();

        var result = CommentsElements.removeReplyShortening(container);

        assertNotNull(result);
        assertEquals(commentThread(0), result.getChildElements(0));
        assertNull(CommentsElements.removeReplyShortening(commentThread(0)));
        assertNull(CommentsElements.removeReplyShortening(chipBar(0, option(false))));
    }

    private static NewElement chipBar(int defaultIndex, FilterOptions... options) {
        var sortOptions = SortOptions.newBuilder();
        for (FilterOptions option : options) {
            sortOptions.addFilterOptions(option);
        }
        return element(Model.newBuilder().setChipBarModel(ChipBarModel.newBuilder()
                .addSortOptions(sortOptions).setDefaultFilterIndex(defaultIndex)).build());
    }

    private static ChipBarModel chipBarOf(NewElement element) {
        return element.getType().getComponentType().getModel().getChipBarModel();
    }

    @Test
    public void removesTopicsOptionBeforeDefault() throws Exception {
        var element = chipBar(2, option(false), option(true), option(false));

        var result = CommentsElements.removeTopicsFilter(NewElement.parseFrom(element.toByteArray()));

        assertNotNull(result);
        var chipBar = chipBarOf(result);
        assertEquals(2, chipBar.getSortOptions(0).getFilterOptionsCount());
        assertEquals(1, chipBar.getDefaultFilterIndex());
    }

    @Test
    public void defaultTopicsOptionFallsBackToFirst() {
        var result = CommentsElements.removeTopicsFilter(chipBar(1, option(false), option(true)));

        assertNotNull(result);
        assertEquals(1, chipBarOf(result).getSortOptions(0).getFilterOptionsCount());
        assertEquals(0, chipBarOf(result).getDefaultFilterIndex());
    }

    @Test
    public void removesTopicsOptionOfNestedChild() {
        var header = NewElement.newBuilder()
                .addChildElements(element(Model.getDefaultInstance()))
                .addChildElements(NewElement.newBuilder().addChildElements(chipBar(0, option(false), option(true))))
                .build();

        var result = CommentsElements.removeTopicsFilter(header);

        assertNotNull(result);
        assertEquals(1, chipBarOf(result.getChildElements(1).getChildElements(0))
                .getSortOptions(0).getFilterOptionsCount());
    }

    @Test
    public void keepsChipBarWithoutTopics() {
        assertNull(CommentsElements.removeTopicsFilter(chipBar(0, option(false), option(false))));
    }

    private static CommentTeasers teaser(boolean author) {
        var viewModel = CommentsEntryPointTeaserViewModel.newBuilder();
        if (author) {
            viewModel.setAuthor(CommentTeaserAuthor.getDefaultInstance());
        }
        return CommentTeasers.newBuilder().setCommentsEntryPointTeaserViewModel(viewModel).build();
    }

    private static NewElement carousel(String[] titles, CommentTeasers... teasers) {
        var data = Data.newBuilder();
        for (String title : titles) {
            data.addCarouselTitleDatas(CarouselTitleDatas.newBuilder().setTitle(title));
            var teaserItem = CommentTeaserCarouselItemViewModel.newBuilder();
            if (title.equals("Comments")) {
                for (CommentTeasers teaser : teasers) {
                    teaserItem.addTeasers(teaser);
                }
            }
            data.addCarouselItemDatas(CarouselItemDatas.newBuilder().setCarouselItemViewModel(
                    CarouselItemViewModel.newBuilder().setCommentTeaserCarouselItemViewModel(teaserItem)));
        }
        return element(Model.newBuilder().setVideoMetadataCarouselModel(
                VideoMetadataCarouselModel.newBuilder().setData(data)).build());
    }

    private static Data dataOf(NewElement element) {
        return element.getType().getComponentType().getModel().getVideoMetadataCarouselModel().getData();
    }

    @Test
    public void removesTopicPreviews() {
        var element = carousel(new String[]{"Comments"}, teaser(true), teaser(false), teaser(true));

        var result = CommentsElements.filterCarousel(element, true, false, Collections.emptyList(), null);

        assertNotNull(result);
        assertEquals(2, dataOf(result).getCarouselItemDatas(0).getCarouselItemViewModel()
                .getCommentTeaserCarouselItemViewModel().getTeasersCount());
    }

    @Test
    public void keepsPreviewsWithoutAnyAuthor() {
        var element = carousel(new String[]{"Comments"}, teaser(false));

        assertNull(CommentsElements.filterCarousel(element, true, false, Collections.emptyList(), null));
    }

    @Test
    public void filtersTitlesAndTopicPreviews() {
        var element = carousel(new String[]{"Comments", "Ask"}, teaser(true), teaser(false));

        var result = CommentsElements.filterCarousel(element, true, false, List.of("Ask"), null);

        assertNotNull(result);
        var data = dataOf(result);
        assertEquals(1, data.getCarouselTitleDatasCount());
        assertEquals(1, data.getCarouselItemDatasCount());
        assertEquals("Comments", data.getCarouselTitleDatas(0).getTitle());
        assertEquals(1, data.getCarouselItemDatas(0).getCarouselItemViewModel()
                .getCommentTeaserCarouselItemViewModel().getTeasersCount());
    }

    @Test
    public void filtersTitlesByPartIgnoringCase() {
        var result = CommentsElements.filterCarousel(carousel(new String[]{"Comments", "Name's Community"}, teaser(false)),
                false, false, List.of("community"), null);

        assertNotNull(result);
        assertEquals(1, dataOf(result).getCarouselTitleDatasCount());
        assertEquals("Comments", dataOf(result).getCarouselTitleDatas(0).getTitle());
    }

    @Test
    public void keepsTopicPreviewsWhenSettingIsOff() {
        var element = carousel(new String[]{"Comments"}, teaser(true), teaser(false));

        assertNull(CommentsElements.filterCarousel(element, false, false, List.of("Ask"), null));
    }

    private static CommentTeaserCarouselItemViewModel pageOf(NewElement element) {
        return dataOf(element).getCarouselItemDatas(0).getCarouselItemViewModel().getCommentTeaserCarouselItemViewModel();
    }

    @Test
    public void removesPreviewCommentsAndKeepsPage() {
        var result = CommentsElements.filterCarousel(carousel(new String[]{"Comments", "Ask"}, teaser(true), teaser(false)),
                true, true, Collections.emptyList(), null);

        assertNotNull(result);
        assertEquals(2, dataOf(result).getCarouselTitleDatasCount());
        assertEquals(2, dataOf(result).getCarouselItemDatasCount());
        assertTrue(dataOf(result).getCarouselItemDatas(0).getCarouselItemViewModel()
                .hasCommentTeaserCarouselItemViewModel());
        assertEquals(0, pageOf(result).getTeasersCount());
        assertEquals("Comments" + CommentsElements.EMPTY_PAGE_TITLE_MARKER, dataOf(result).getCarouselTitleDatas(0).getTitle());
        assertEquals("Ask" + CommentsElements.CAROUSEL_TITLE_MARKER, dataOf(result).getCarouselTitleDatas(1).getTitle());
    }

    /**
     * @return The only page of a carousel after its preview comment is hidden, or null if it is not changed.
     */
    @Nullable
    private static CarouselItemDatas hidePreviewComment(CarouselItemDatas.Builder page) {
        var result = CommentsElements.filterCarousel(element(Model.newBuilder().setVideoMetadataCarouselModel(
                VideoMetadataCarouselModel.newBuilder().setData(Data.newBuilder()
                        .addCarouselTitleDatas(CarouselTitleDatas.newBuilder().setTitle("Comments"))
                        .addCarouselItemDatas(page))).build()), false, true, Collections.emptyList(), null);
        return result == null ? null : dataOf(result).getCarouselItemDatas(0);
    }

    /**
     * @return A command with fields that are not known here, and must be kept.
     */
    private static OpenCommentsCommand openComments() throws Exception {
        return OpenCommentsCommand.parseFrom(new byte[]{8, 5});
    }

    @Test
    public void replacesCommentBoxWithPageThatOpensComments() throws Exception {
        var box = CommentsSimpleboxViewModel.newBuilder().setOpenCommentsCommand(openComments());

        var viewModel = hidePreviewComment(CarouselItemDatas.newBuilder().setCarouselItemViewModel(
                CarouselItemViewModel.newBuilder().setCommentsSimpleboxViewModel(box)));
        var model = hidePreviewComment(CarouselItemDatas.newBuilder().setCommentsSimpleboxModel(box));

        assertNotNull(viewModel);
        assertFalse(viewModel.getCarouselItemViewModel().hasCommentsSimpleboxViewModel());
        assertEquals(openComments(), viewModel.getCarouselItemViewModel()
                .getCommentTeaserCarouselItemViewModel().getOpenCommentsCommand());
        assertNotNull(model);
        assertFalse(model.hasCommentsSimpleboxModel());
        assertFalse(model.hasCarouselItemViewModel());
        assertEquals(openComments(), model.getCommentTeaserCarouselItemModel().getOpenCommentsCommand());
    }

    @Test
    public void removesPreviewCommentsOfOlderModels() throws Exception {
        var emptyPage = CommentTeaserCarouselItemViewModel.newBuilder().setOpenCommentsCommand(openComments()).build();
        var teasers = emptyPage.toBuilder().addTeasers(teaser(true));
        var teaserModels = emptyPage.toBuilder()
                .addTeaserModels(teaser(true).getCommentsEntryPointTeaserViewModel());

        for (var page : List.of(teasers, teaserModels)) {
            assertEquals(CarouselItemDatas.newBuilder().setCommentTeaserCarouselItemModel(emptyPage).build(),
                    hidePreviewComment(CarouselItemDatas.newBuilder().setCommentTeaserCarouselItemModel(page)));
            assertEquals(CarouselItemDatas.newBuilder().setCarouselItemViewModel(CarouselItemViewModel.newBuilder()
                            .setCommentTeaserCarouselItemViewModel(emptyPage)).build(),
                    hidePreviewComment(CarouselItemDatas.newBuilder().setCarouselItemViewModel(
                            CarouselItemViewModel.newBuilder().setCommentTeaserCarouselItemViewModel(page))));
        }
    }

    @Test
    public void removesAnimatedPreviewsOnlyOfComments() throws Exception {
        var animated = CarouselItemDatas.newBuilder().setAnimatedTeaserCarouselItemModel(
                AnimatedTeaserCarouselItemModel.newBuilder().setOpenCommentsCommand(openComments()));

        var result = hidePreviewComment(animated.setTeaserType(1));

        assertNotNull(result);
        assertFalse(result.hasAnimatedTeaserCarouselItemModel());
        assertEquals(openComments(), result.getCommentTeaserCarouselItemModel().getOpenCommentsCommand());
        // The 'Ask' page.
        assertNull(hidePreviewComment(animated.setTeaserType(3)));
    }

    @Test
    public void keepsPageWithoutPreviewComments() {
        assertNull(CommentsElements.filterCarousel(carousel(new String[]{"Comments"}), false, true,
                Collections.emptyList(), null));
    }
}
