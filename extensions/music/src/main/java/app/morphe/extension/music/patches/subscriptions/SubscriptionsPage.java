/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7098
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.subscriptions;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.text.format.DateUtils;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;

import app.morphe.extension.music.patches.subscriptions.FeedItem.Release;
import app.morphe.extension.music.patches.subscriptions.FeedItem.Video;
import app.morphe.extension.music.patches.subscriptions.SubscriptionsFeed.Entry;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;
import app.morphe.extension.shared.innertube.page.MusicPage.BrowseEndpoint;
import app.morphe.extension.shared.innertube.page.MusicPage.BrowseEndpointContext;
import app.morphe.extension.shared.innertube.page.MusicPage.BrowseEndpointMusicConfig;
import app.morphe.extension.shared.innertube.page.MusicPage.Chip;
import app.morphe.extension.shared.innertube.page.MusicPage.ChipCloudRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.ChipRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.ChipSelectionBehavior;
import app.morphe.extension.shared.innertube.page.MusicPage.Command;
import app.morphe.extension.shared.innertube.page.MusicPage.Continuation;
import app.morphe.extension.shared.innertube.page.MusicPage.ContinuationContents;
import app.morphe.extension.shared.innertube.page.MusicPage.HeaderContent;
import app.morphe.extension.shared.innertube.page.MusicPage.ItemMenu;
import app.morphe.extension.shared.innertube.page.MusicPage.ItemSectionContent;
import app.morphe.extension.shared.innertube.page.MusicPage.ItemSectionRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.ItemThumbnail;
import app.morphe.extension.shared.innertube.page.MusicPage.MenuIcon;
import app.morphe.extension.shared.innertube.page.MusicPage.MenuItem;
import app.morphe.extension.shared.innertube.page.MusicPage.MenuItemRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.MenuRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.MenuStyle;
import app.morphe.extension.shared.innertube.page.MusicPage.MessageRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.MusicHeaderRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.MusicShelfRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.MusicThumbnailRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.NextContinuationData;
import app.morphe.extension.shared.innertube.page.MusicPage.Page;
import app.morphe.extension.shared.innertube.page.MusicPage.PageContents;
import app.morphe.extension.shared.innertube.page.MusicPage.PageHeader;
import app.morphe.extension.shared.innertube.page.MusicPage.PageType;
import app.morphe.extension.shared.innertube.page.MusicPage.PivotHeaderRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.QueueAddEndpoint;
import app.morphe.extension.shared.innertube.page.MusicPage.QueueInsertPosition;
import app.morphe.extension.shared.innertube.page.MusicPage.QueueTarget;
import app.morphe.extension.shared.innertube.page.MusicPage.ReloadContinuationData;
import app.morphe.extension.shared.innertube.page.MusicPage.ResponseContext;
import app.morphe.extension.shared.innertube.page.MusicPage.Section;
import app.morphe.extension.shared.innertube.page.MusicPage.SectionListHeader;
import app.morphe.extension.shared.innertube.page.MusicPage.SectionListReloadEndpoint;
import app.morphe.extension.shared.innertube.page.MusicPage.SectionListRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.ShareEntity;
import app.morphe.extension.shared.innertube.page.MusicPage.ShareEntityEndpoint;
import app.morphe.extension.shared.innertube.page.MusicPage.ShelfContent;
import app.morphe.extension.shared.innertube.page.MusicPage.ShelfDivider;
import app.morphe.extension.shared.innertube.page.MusicPage.ShelfDividerRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.SingleColumnBrowseResultsRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.SnackbarAction;
import app.morphe.extension.shared.innertube.page.MusicPage.SnackbarCommand;
import app.morphe.extension.shared.innertube.page.MusicPage.SnackbarRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.Tab;
import app.morphe.extension.shared.innertube.page.MusicPage.TabContent;
import app.morphe.extension.shared.innertube.page.MusicPage.TabRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.Text;
import app.morphe.extension.shared.innertube.page.MusicPage.TextRun;
import app.morphe.extension.shared.innertube.page.MusicPage.Thumbnail;
import app.morphe.extension.shared.innertube.page.MusicPage.ThumbnailDetails;
import app.morphe.extension.shared.innertube.page.MusicPage.ThumbnailScale;
import app.morphe.extension.shared.innertube.page.MusicPage.ThumbnailSize;
import app.morphe.extension.shared.innertube.page.MusicPage.TwoColumnItemRenderer;
import app.morphe.extension.shared.innertube.page.MusicPage.WatchEndpoint;
import app.morphe.extension.shared.innertube.page.MusicPage.WatchPlaylistEndpoint;
import app.morphe.extension.shared.requests.UrlEncoding;

/**
 * Creates the page of the feed as a browse response, so the app shows it with its own list and rows.
 */
final class SubscriptionsPage {

    private static final String SEPARATOR = " • ";

    /**
     * The app loads the page again if it is opened after this time.
     */
    private static final int MAX_AGE_SECONDS = 5 * 60;
    private static final int INCOMPLETE_MAX_AGE_SECONDS = 1;

    private static final int PIVOT_HEADER_STYLE = 2;
    private static final int SHARE_PANEL_TYPE_UNIFIED = 1;

    /**
     * Plays an album in random order.
     */
    private static final String SHUFFLE_PARAMS = "wAEB8gECKAE%3D";

    private static final int VIDEO_THUMBNAIL_WIDTH = 320;
    private static final int VIDEO_THUMBNAIL_HEIGHT = 180;
    private static final int RELEASE_THUMBNAIL_SIZE = 544;

    private SubscriptionsPage() {
    }

    /**
     * Rows that are added to the page at a time.
     */
    static final int ROWS_PER_REQUEST = 20;

    /**
     * The next rows are added when only this many rows are left, so there is no end of the page while scrolling.
     */
    private static final int PRELOAD_REMAINING_ROWS = 12;

    /**
     * @param entries  All entries of the filter. The page starts with the first ones.
     * @param complete If the entries are not only a part of the first update.
     */
    static Page create(FeedFilter filter, List<Entry> entries, boolean complete) {
        SectionListRenderer.Builder sections = createSections(RowsRequest.filter(filter), entries)
                .setHeader(SectionListHeader.newBuilder().setChipCloudRenderer(createFilterBar(filter)));
        String title = str(SubscriptionsFeedPatch.TITLE_STRING_NAME);
        return Page.newBuilder()
                .setResponseContext(ResponseContext.newBuilder().setMaxAgeSeconds(complete
                        ? MAX_AGE_SECONDS
                        : INCOMPLETE_MAX_AGE_SECONDS))
                .setHeader(PageHeader.newBuilder().setMusicHeaderRenderer(MusicHeaderRenderer.newBuilder()
                        .setTitle(text(title))
                        .setContent(HeaderContent.newBuilder().setPivotHeaderRenderer(PivotHeaderRenderer.newBuilder()
                                .setTitle(text(title))
                                .setTextStyle(PIVOT_HEADER_STYLE)
                                .setHeaderStyle(PIVOT_HEADER_STYLE)))))
                .setContents(PageContents.newBuilder()
                        .setSingleColumnBrowseResultsRenderer(SingleColumnBrowseResultsRenderer.newBuilder()
                                .addTabs(Tab.newBuilder().setTabRenderer(TabRenderer.newBuilder()
                                        .setEndpoint(Command.newBuilder().setBrowseEndpoint(BrowseEndpoint.newBuilder()
                                                .setBrowseId(SubscriptionsFeedPatch.BROWSE_ID)))
                                        .setTitle(title)
                                        .setSelected(true)
                                        .setContent(TabContent.newBuilder().setSectionListRenderer(sections))
                                        .setTabIdentifier(SubscriptionsFeedPatch.BROWSE_ID)))))
                .build();
    }

    /**
     * @param entries All entries of the filter.
     * @return The response to the request of the app.
     */
    static Page createRows(RowsRequest request, List<Entry> entries) {
        return Page.newBuilder()
                .setContinuationContents(ContinuationContents.newBuilder()
                        .setSectionListRenderer(createSections(request, entries)))
                .build();
    }

    private static ChipCloudRenderer createFilterBar(FeedFilter selectedFilter) {
        ChipCloudRenderer.Builder filterBar = ChipCloudRenderer.newBuilder()
                .setSelectionBehavior(ChipSelectionBehavior.CHIP_SELECTION_BEHAVIOR_SINGLE_SELECT_ALWAYS_SELECTED);
        for (FeedFilter filter : FeedFilter.values()) {
            Command reload = Command.newBuilder().setSectionListReloadEndpoint(SectionListReloadEndpoint.newBuilder()
                    .setContinuation(createReloadContinuation(RowsRequest.filter(filter)))).build();
            filterBar.addChips(Chip.newBuilder().setChipRenderer(ChipRenderer.newBuilder()
                    .setText(text(str(filter.labelName)))
                    .setOnTap(reload)
                    .setSelected(filter == selectedFilter)));
        }
        return filterBar.build();
    }

    private static Continuation createReloadContinuation(RowsRequest request) {
        return Continuation.newBuilder().setReloadContinuationData(ReloadContinuationData.newBuilder()
                .setContinuation(request.toContinuation())).build();
    }

    private static SectionListRenderer.Builder createSections(RowsRequest request, List<Entry> entries) {
        SectionListRenderer.Builder sections = SectionListRenderer.newBuilder();
        final long now = System.currentTimeMillis();
        final boolean firstRows = request.type() != RowsRequest.Type.NEXT;
        List<Entry> rows = request.select(entries);
        final boolean hasMoreRows = rows.size() > ROWS_PER_REQUEST;
        if (hasMoreRows) rows = rows.subList(0, ROWS_PER_REQUEST);

        if (firstRows && rows.isEmpty()) {
            sections.addContents(Section.newBuilder().setItemSectionRenderer(ItemSectionRenderer.newBuilder()
                    .addContents(ItemSectionContent.newBuilder().setMessageRenderer(MessageRenderer.newBuilder()
                            .setText(text(str("morphe_music_subscriptions_empty")))))));
        } else {
            addShelves(sections, request, rows, now);
        }

        // Requested when the page is pulled down.
        sections.addContinuations(createReloadContinuation(RowsRequest.refresh(request.filter())));
        // The next rows are always requested after the first ones, as the request has the list of the open page.
        if (firstRows || hasMoreRows) {
            NextContinuationData.Builder next = NextContinuationData.newBuilder()
                    .setContinuation(RowsRequest.next(request.filter(), rows, now).toContinuation())
                    .setPreload(true);
            if (firstRows) {
                next.setPreloadImmediately(true);
            } else {
                next.setPreloadRemainingRows(PRELOAD_REMAINING_ROWS);
            }
            sections.addContinuations(Continuation.newBuilder().setNextContinuationData(next));
        }
        return sections;
    }

    /**
     * Adds a shelf for today, for yesterday, and for each month before.
     */
    private static void addShelves(SectionListRenderer.Builder sections, RowsRequest request, List<Entry> entries,
                                   long now) {
        LocalDate today = getDate(now);
        // The first rows can continue the last shelf of the page, which already has the title.
        String shelfTitle = request.type() == RowsRequest.Type.NEXT ? getShelfTitle(request.time(), today, now) : "";
        MusicShelfRenderer.Builder shelf = null;
        for (Entry entry : entries) {
            String title = getShelfTitle(entry.item().time(), today, now);
            final boolean newTitle = !title.equals(shelfTitle);
            if (shelf == null || newTitle) {
                if (shelf != null) addShelf(sections, shelf);
                shelf = MusicShelfRenderer.newBuilder().setDivider(ShelfDivider.newBuilder()
                        .setShelfDividerRenderer(ShelfDividerRenderer.newBuilder().setHidden(true)));
                if (newTitle) {
                    shelfTitle = title;
                    shelf.setTitle(text(title));
                }
            }
            shelf.addContents(ShelfContent.newBuilder().setTwoColumnItemRenderer(createRow(entry, now)));
        }
        if (shelf != null) addShelf(sections, shelf);
    }

    private static void addShelf(SectionListRenderer.Builder sections, MusicShelfRenderer.Builder shelf) {
        sections.addContents(Section.newBuilder().setMusicShelfRenderer(shelf));
    }

    private static LocalDate getDate(long time) {
        return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    private static String getShelfTitle(long time, LocalDate today, long now) {
        // The names of the days and months are texts of Android, in the language of the device.
        if (ChronoUnit.DAYS.between(getDate(time), today) <= 1) {
            return DateUtils.getRelativeTimeSpanString(time, now, DateUtils.DAY_IN_MILLIS).toString();
        }
        return DateUtils.formatDateTime(Utils.getContext(), time,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_NO_MONTH_DAY | DateUtils.FORMAT_SHOW_YEAR);
    }

    private static TwoColumnItemRenderer createRow(Entry entry, long now) {
        FeedItem item = entry.item();
        TwoColumnItemRenderer.Builder row = TwoColumnItemRenderer.newBuilder()
                .setTitle(text(item.title()))
                .setMenuStyle(MenuStyle.MENU_STYLE_BUTTON)
                .setThumbnailSize(ThumbnailSize.THUMBNAIL_SIZE_EXTRA_LARGE);

        // Such as "3 hr. ago", and the date if it is more than a week ago. The row has little space for it.
        String subtitle = entry.artist().getName() + SEPARATOR
                + DateUtils.getRelativeTimeSpanString(item.time(), now, DateUtils.MINUTE_IN_MILLIS,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_ABBREV_RELATIVE);
        MenuRenderer.Builder menu = MenuRenderer.newBuilder();
        if (item instanceof Release release) {
            Command play = Command.newBuilder().setWatchPlaylistEndpoint(WatchPlaylistEndpoint.newBuilder()
                    .setPlaylistId(release.id())).build();
            Command shuffle = Command.newBuilder().setWatchPlaylistEndpoint(WatchPlaylistEndpoint.newBuilder()
                    .setPlaylistId(release.id())
                    .setParams(SHUFFLE_PARAMS)).build();
            QueueTarget target = QueueTarget.newBuilder()
                    .setPlaylistId(release.id())
                    .setWatchCommand(play).build();

            row.setThumbnail(createThumbnail(release.thumbnailUrl(), RELEASE_THUMBNAIL_SIZE, RELEASE_THUMBNAIL_SIZE))
                    .setSubtitle(text(subtitle + SEPARATOR + ResourceUtils.getString(release.type().labelName)))
                    .setOnTap(createBrowseCommand(release.browseId(), PageType.PAGE_TYPE_ALBUM));
            menu.addItems(createNavigationItem(ResourceUtils.getString("shuffle_play_button"),
                    YTIconType.SHUFFLE, shuffle));
            addQueueItems(menu, target, "play_next_toast_album", "add_to_queue_toast_album");
        } else if (item instanceof Video video) {
            Command play = Command.newBuilder().setWatchEndpoint(WatchEndpoint.newBuilder()
                    .setVideoId(video.id())).build();
            QueueTarget target = QueueTarget.newBuilder()
                    .setVideoId(video.id())
                    .setWatchCommand(play).build();

            row.setThumbnail(createThumbnail(video.thumbnailUrl(), VIDEO_THUMBNAIL_WIDTH, VIDEO_THUMBNAIL_HEIGHT))
                    .setSubtitle(text(subtitle))
                    .setOnTap(play);
            addQueueItems(menu, target, "play_next_toast_song", "add_to_queue_toast_song");
        }

        menu.addItems(createNavigationItem(str("morphe_music_subscriptions_go_to_artist"),
                YTIconType.ARTIST, createBrowseCommand(entry.artist().id, PageType.PAGE_TYPE_ARTIST)));
        menu.addItems(createNavigationItem(ResourceUtils.getString("menu_share"),
                YTIconType.SHARE, createShareCommand(item)));
        return row.setMenu(ItemMenu.newBuilder().setMenuRenderer(menu)).build();
    }

    private static Text text(String text) {
        return Text.newBuilder().addRuns(TextRun.newBuilder().setText(text)).build();
    }

    private static ItemThumbnail createThumbnail(String url, int width, int height) {
        return ItemThumbnail.newBuilder().setMusicThumbnailRenderer(MusicThumbnailRenderer.newBuilder()
                .setThumbnail(ThumbnailDetails.newBuilder().addThumbnails(Thumbnail.newBuilder()
                        .setUrl(url)
                        .setWidth(width)
                        .setHeight(height)))
                .setScale(width == height
                        ? ThumbnailScale.THUMBNAIL_SCALE_ASPECT_FILL
                        : ThumbnailScale.THUMBNAIL_SCALE_ASPECT_FIT)).build();
    }

    private static Command createBrowseCommand(String browseId, PageType pageType) {
        return Command.newBuilder().setBrowseEndpoint(BrowseEndpoint.newBuilder()
                .setBrowseId(browseId)
                .setContext(BrowseEndpointContext.newBuilder()
                        .setBrowseEndpointMusicConfig(BrowseEndpointMusicConfig.newBuilder()
                                .setPageType(pageType)))).build();
    }

    private static Command createShareCommand(FeedItem item) {
        ShareEntity.Builder entity = ShareEntity.newBuilder();
        if (item instanceof Release) {
            entity.setPlaylistId(item.id());
        } else {
            entity.setVideoId(item.id());
        }
        String serializedEntity = Base64.getUrlEncoder().encodeToString(entity.build().toByteArray());
        return Command.newBuilder().setShareEntityEndpoint(ShareEntityEndpoint.newBuilder()
                .setSerializedShareEntity(UrlEncoding.encode(serializedEntity))
                .setSharePanelType(SHARE_PANEL_TYPE_UNIFIED)).build();
    }

    private static void addQueueItems(MenuRenderer.Builder menu, QueueTarget target,
                                      String playNextToastName, String addToQueueToastName) {
        menu.addItems(createQueueItem("queue_play_next", YTIconType.QUEUE_PLAY_NEXT, target,
                QueueInsertPosition.QUEUE_INSERT_AFTER_CURRENT_VIDEO, playNextToastName));
        menu.addItems(createQueueItem("queue_add", YTIconType.ADD_TO_REMOTE_QUEUE, target,
                QueueInsertPosition.QUEUE_INSERT_AT_END, addToQueueToastName));
    }

    private static MenuItem createQueueItem(String labelName, YTIconType icon, QueueTarget target,
                                            QueueInsertPosition position, String toastName) {
        Command toast = Command.newBuilder().setSnackbarCommand(SnackbarCommand.newBuilder()
                .setAction(SnackbarAction.newBuilder().setSnackbarRenderer(SnackbarRenderer.newBuilder()
                        .setText(text(ResourceUtils.getString(toastName)))))).build();
        Command command = Command.newBuilder().setQueueAddEndpoint(QueueAddEndpoint.newBuilder()
                .setQueueTarget(target)
                .setQueueInsertPosition(position)
                .addCommands(toast)).build();
        return MenuItem.newBuilder().setMenuServiceItemRenderer(
                createMenuItem(ResourceUtils.getString(labelName), icon, command)).build();
    }

    private static MenuItem createNavigationItem(String label, YTIconType icon, Command command) {
        return MenuItem.newBuilder().setMenuNavigationItemRenderer(createMenuItem(label, icon, command)).build();
    }

    private static MenuItemRenderer createMenuItem(String label, YTIconType icon, Command command) {
        return MenuItemRenderer.newBuilder()
                .setText(text(label))
                .setIcon(MenuIcon.newBuilder().setIconType(icon.getNumber()))
                .setCommand(command).build();
    }
}
