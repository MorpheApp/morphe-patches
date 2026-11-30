/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5572
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.sponsorblock;

import android.annotation.SuppressLint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.sponsorblock.objects.SponsorChapter;
import app.morphe.extension.youtube.patches.ChaptersHookPatch.TimelineMarker;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.sponsorblock.ui.SponsorBlockChaptersSheet;
import app.morphe.extension.youtube.sponsorblock.ui.SponsorBlockChaptersSheet.ListedChapter;

/**
 * Shows SponsorBlock chapters in the seekbar.
 * <p>
 * The app keeps the timeline markers of the current video (chapters, heatmap and others) in one
 * store. Each set of markers is stored with a key from the player response, and the store shows
 * the markers of the visible keys. SponsorBlock chapters are stored with their own key and made
 * visible, which replaces the visible original chapters until the app makes another chapters key
 * visible. Original chapters stored while SponsorBlock chapters are preferred are replaced with
 * the SponsorBlock chapters. When combining, the SponsorBlock chapters are combined with each
 * stored list of original chapters.
 * <p>
 * Hiding the SponsorBlock key makes the previously visible chapters key visible again.
 * <p>
 * The chapter title next to the video time opens a list of the chapters when tapped, if the app
 * has a list of the chapters. For SponsorBlock chapters this class shows a list of the chapters.
 */
@SuppressWarnings("unused")
public final class SponsorBlockChapters {

    public enum ChaptersMode {
        NEVER,
        PREFER_ORIGINAL,
        PREFER_SPONSORBLOCK,
        COMBINE
    }

    /**
     * Methods added during patching to the app class that stores the timeline markers.
     */
    public interface TimelineMarkerStore {
        /**
         * @return A new chapter timeline marker.
         */
        Object patch_createChapterMarker(long startMillis, long endMillis, int index, CharSequence title);

        /**
         * @return A new list object of timeline markers, as the store keeps them.
         */
        Object patch_createMarkerList(List<Object> markers);

        /**
         * @return The timeline markers of a list object.
         */
        List<TimelineMarker> patch_getMarkers(Object markerList);

        /**
         * Stores chapter markers with a key.
         *
         * @param markerList Created with {@link #patch_createMarkerList(List)}.
         */
        void patch_setChapterMarkers(String key, Object markerList);

        /**
         * Shows or hides the markers of a key.
         */
        void patch_setMarkersVisible(String key, boolean visible);
    }

    /**
     * Key of the SponsorBlock chapters in the timeline marker store.
     * The original keys are names such as DESCRIPTION_CHAPTERS.
     */
    private static final String SPONSORBLOCK_CHAPTERS_KEY = "morphe_sponsorblock_chapters";

    /**
     * Name of the app enum value of chapter timeline markers.
     */
    private static final String CHAPTER_MARKER_TYPE = "CHAPTER";

    /**
     * Parts of the video shorter than this that are in no SponsorBlock chapter are added to the
     * part before them, so the seekbar does not show a tiny chapter. Such parts are gaps between
     * chapters, or the end of an original chapter that ends just after a SponsorBlock chapter.
     */
    private static final long MINIMUM_PART_MILLISECONDS = 1000;

    /**
     * Title of the parts of the video that are in no chapter.
     * Not empty, because the app keeps showing the previous chapter title if a chapter has no title.
     */
    private static final String UNTITLED_CHAPTER_TITLE = " ";

    @Nullable
    private static volatile TimelineMarkerStore markerStore;

    /**
     * Keys and marker lists of the original chapters of the current video.
     */
    private static final Map<String, Object> originalChapters = Collections.synchronizedMap(new LinkedHashMap<>());

    /**
     * Marker list of the SponsorBlock chapters of the current video.
     */
    @Nullable
    private static volatile Object sponsorBlockMarkerList;

    /**
     * SponsorBlock chapters of the current video, while they are shown.
     */
    @Nullable
    private static volatile List<SponsorChapter> sponsorBlockChapters;

    /**
     * Marker lists created by this class, so they are not taken as original chapters
     * when this class stores them, and the chapters of each list to show when the chapter title is tapped.
     */
    private static final Map<Object, List<ListedChapter>> createdMarkerLists =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * Chapters of the chapter title next to the video time, if the chapter title shows chapters
     * created by this class.
     */
    @Nullable
    private static volatile List<ListedChapter> chapterTitleChapters;

    /**
     * Thumbnails of the original chapter lists that have them, in the order of the markers of each list.
     * The marker lists do not keep their thumbnails.
     */
    private static final Map<Object, List<?>> originalChapterThumbnails =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Views of the chapter title that the app opens the chapter list with when tapped.
     * Newer app versions put the chapter title in a container, which then gets the taps.
     */
    private static final int[] CHAPTER_TITLE_VIEW_IDS = {
            ResourceUtils.getIdIdentifier("time_bar_chapter_title_container"),
            ResourceUtils.getIdIdentifier("time_bar_chapter_title")
    };

    @SuppressLint("ClickableViewAccessibility")
    private static final View.OnTouchListener chapterTitleTouchListener = (view, event) -> {
        List<ListedChapter> chapters = chapterTitleChapters;
        if (chapters == null) {
            // Chapters of the app, which runs its own command when the chapter title is tapped.
            return false;
        }

        try {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    view.drawableHotspotChanged(event.getX(), event.getY());
                    view.setPressed(true);
                }
                case MotionEvent.ACTION_UP -> {
                    view.setPressed(false);
                    if (event.getX() >= 0 && event.getX() <= view.getWidth()
                            && event.getY() >= 0 && event.getY() <= view.getHeight()) {
                        SponsorBlockChaptersSheet.show(view.getContext(), chapters);
                    }
                }
                case MotionEvent.ACTION_CANCEL -> view.setPressed(false);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "chapterTitleTouchListener failure", ex);
        }

        // The app gets no part of the tap, so it does not run the empty command of the chapter title.
        return true;
    };

    /**
     * Injection point.
     */
    public static void setTimelineMarkerStore(Object store) {
        markerStore = (TimelineMarkerStore) store;
    }

    /**
     * Injection point.
     * Called when the timeline markers of the previous video are removed.
     */
    public static void timelineMarkersCleared() {
        originalChapters.clear();
        clearSponsorBlockChapters();
    }

    private static void clearSponsorBlockChapters() {
        sponsorBlockMarkerList = null;
        sponsorBlockChapters = null;
        createdMarkerLists.clear();
    }

    /**
     * Injection point.
     * Called when the app stores timeline markers.
     *
     * @return The markers to store.
     */
    public static Object setTimelineMarkers(String key, Enum<?> type, Object markerList) {
        try {
            ChaptersMode mode = Settings.SB_CHAPTERS.get();
            if (mode == ChaptersMode.NEVER
                    || !type.name().equals(CHAPTER_MARKER_TYPE)
                    || key.equals(SPONSORBLOCK_CHAPTERS_KEY)) {
                return markerList;
            }

            if (createdMarkerLists.containsKey(markerList)) {
                // Stored by this class.
                return markerList;
            }

            originalChapters.put(key, markerList);

            Object sponsorBlockMarkers = sponsorBlockMarkerList;
            if (mode == ChaptersMode.PREFER_SPONSORBLOCK && sponsorBlockMarkers != null) {
                Logger.printDebug(() -> "Replacing original chapters: " + key);
                return sponsorBlockMarkers;
            }

            List<SponsorChapter> chapters = sponsorBlockChapters;
            TimelineMarkerStore store = markerStore;
            if (mode == ChaptersMode.COMBINE && chapters != null && store != null) {
                Logger.printDebug(() -> "Combining original chapters: " + key);
                return createMarkerList(store, chapters, markerList);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setTimelineMarkers failure", ex);
        }

        return markerList;
    }

    /**
     * Injection point.
     * Called when the chapter title next to the video time is updated.
     *
     * @param markerList The marker list of the chapter title, or null if there are no chapters.
     * @return If the chapter title should be shown as a button, as the app does for chapters
     *         that it has a chapter list of.
     */
    public static boolean showChapterTitleAsButton(@Nullable Object markerList) {
        List<ListedChapter> chapters = markerList == null ? null : createdMarkerLists.get(markerList);
        chapterTitleChapters = chapters;
        return chapters != null;
    }

    /**
     * Injection point.
     * Called when the player controls are created.
     */
    public static void setChapterTitleViews(View controlsView) {
        try {
            for (int id : CHAPTER_TITLE_VIEW_IDS) {
                View view = id == 0 ? null : controlsView.findViewById(id);
                if (view != null) {
                    view.setOnTouchListener(chapterTitleTouchListener);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setChapterTitleViews failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the app creates a list of chapters that have a chapter list.
     *
     * @param thumbnails Thumbnail of each chapter, in the order of the markers.
     */
    public static void setChapterThumbnails(Object markerList, List<?> thumbnails) {
        if (Settings.SB_CHAPTERS.get() == ChaptersMode.COMBINE) {
            originalChapterThumbnails.put(markerList, thumbnails);
        }
    }

    /**
     * Shows the SponsorBlock chapters of the current video,
     * or replaces the SponsorBlock chapters that are already shown.
     *
     * @param chapters If empty, the SponsorBlock chapters are removed.
     */
    public static void setChapters(List<SponsorChapter> chapters) {
        try {
            ChaptersMode mode = Settings.SB_CHAPTERS.get();
            TimelineMarkerStore store = markerStore;
            if (mode == ChaptersMode.NEVER || store == null) {
                return;
            }

            if (mode == ChaptersMode.PREFER_ORIGINAL && !originalChapters.isEmpty()) {
                Logger.printDebug(() -> "Video has original chapters, ignoring SponsorBlock chapters");
                return;
            }

            if (sponsorBlockMarkerList != null) {
                // The store copies the markers of a key when the key is made visible,
                // so the key must be hidden before its markers can be replaced.
                removeChapters(store);
            }

            if (chapters.isEmpty()) {
                return;
            }

            Object originalMarkers = null;
            if (mode == ChaptersMode.COMBINE) {
                String[] keys = getOriginalChapterKeys();
                if (keys.length > 0) {
                    // Usually a video has only one list of original chapters.
                    originalMarkers = originalChapters.get(keys[keys.length - 1]);
                }
            }

            Object markerList = createMarkerList(store, chapters, originalMarkers);
            sponsorBlockMarkerList = markerList;
            sponsorBlockChapters = chapters;

            // The app can make the original chapters visible again later.
            if (mode == ChaptersMode.PREFER_SPONSORBLOCK) {
                for (String key : getOriginalChapterKeys()) {
                    store.patch_setChapterMarkers(key, markerList);
                }
            } else if (mode == ChaptersMode.COMBINE) {
                for (String key : getOriginalChapterKeys()) {
                    Object keyMarkers = originalChapters.get(key);
                    store.patch_setChapterMarkers(key, keyMarkers == originalMarkers
                            ? markerList
                            : createMarkerList(store, chapters, keyMarkers));
                }
            }

            store.patch_setChapterMarkers(SPONSORBLOCK_CHAPTERS_KEY, markerList);
            store.patch_setMarkersVisible(SPONSORBLOCK_CHAPTERS_KEY, true);
            Logger.printDebug(() -> "Showing SponsorBlock chapters");
        } catch (Exception ex) {
            Logger.printException(() -> "setChapters failure", ex);
        }
    }

    /**
     * Removes the SponsorBlock chapters and restores the original chapters.
     */
    private static void removeChapters(TimelineMarkerStore store) {
        // Must be cleared first, otherwise the restored original chapters are replaced again.
        clearSponsorBlockChapters();

        for (String key : getOriginalChapterKeys()) {
            Object originalMarkers = originalChapters.get(key);
            if (originalMarkers != null) {
                store.patch_setChapterMarkers(key, originalMarkers);
            }
        }

        store.patch_setMarkersVisible(SPONSORBLOCK_CHAPTERS_KEY, false);
        Logger.printDebug(() -> "Removed SponsorBlock chapters");
    }

    private static String[] getOriginalChapterKeys() {
        synchronized (originalChapters) {
            return originalChapters.keySet().toArray(new String[0]);
        }
    }

    /**
     * A SponsorBlock or an original chapter.
     */
    private static final class Chapter {
        final long start;
        final long end;
        final CharSequence title;
        final boolean isSponsorBlock;
        @Nullable
        final MessageLite thumbnail;

        Chapter(long start, long end, CharSequence title, boolean isSponsorBlock, @Nullable MessageLite thumbnail) {
            this.start = start;
            this.end = end;
            this.title = title;
            this.isSponsorBlock = isSponsorBlock;
            this.thumbnail = thumbnail;
        }

        long length() {
            return end - start;
        }
    }

    private static final class ChapterPart {
        long start;
        long end;
        @Nullable
        final Chapter chapter;

        ChapterPart(long start, long end, @Nullable Chapter chapter) {
            this.start = start;
            this.end = end;
            this.chapter = chapter;
        }
    }

    /**
     * @param originalMarkers Original chapters to combine the SponsorBlock chapters with.
     */
    private static Object createMarkerList(TimelineMarkerStore store,
                                           List<SponsorChapter> sponsorBlockChapters,
                                           @Nullable Object originalMarkers) {
        List<Chapter> chapters = new ArrayList<>();
        for (SponsorChapter chapter : sponsorBlockChapters) {
            chapters.add(new Chapter(chapter.start, chapter.end, chapter.title, true, null));
        }
        if (originalMarkers != null) {
            List<TimelineMarker> timelineMarkers = store.patch_getMarkers(originalMarkers);
            List<?> thumbnails = originalChapterThumbnails.get(originalMarkers);
            for (int i = 0, size = timelineMarkers.size(); i < size; i++) {
                TimelineMarker marker = timelineMarkers.get(i);
                CharSequence title = marker.patch_getTitle();
                MessageLite thumbnail = thumbnails != null && i < thumbnails.size()
                        ? (MessageLite) thumbnails.get(i)
                        : null;
                chapters.add(new Chapter(marker.patch_getStartMillis(), marker.patch_getEndMillis(),
                        title == null ? UNTITLED_CHAPTER_TITLE : title, false, thumbnail));
            }
        }

        List<ChapterPart> parts = splitIntoParts(chapters);
        List<Object> markers = new ArrayList<>(parts.size());
        List<ListedChapter> listedChapters = new ArrayList<>(parts.size());
        for (int i = 0, size = parts.size(); i < size; i++) {
            ChapterPart part = parts.get(i);
            CharSequence title = part.chapter == null ? UNTITLED_CHAPTER_TITLE : part.chapter.title;
            markers.add(store.patch_createChapterMarker(part.start, part.end, i, title));
            if (part.chapter != null && TextUtils.getTrimmedLength(title) > 0) {
                listedChapters.add(new ListedChapter(part.start, part.end, title,
                        part.chapter.isSponsorBlock, part.chapter.thumbnail));
            }
        }

        Object markerList = store.patch_createMarkerList(markers);
        createdMarkerLists.put(markerList, listedChapters);
        return markerList;
    }

    /**
     * The seekbar needs chapters that follow each other from the start to the end of the video.
     * SponsorBlock chapters can be nested and can have gaps between them, so the video is split
     * at every chapter start and end. Each part gets the shortest SponsorBlock chapter that
     * contains it, otherwise the shortest original chapter, and parts that are in no chapter
     * become untitled chapters.
     */
    private static List<ChapterPart> splitIntoParts(List<Chapter> chapters) {
        final long videoLength = VideoInformation.getVideoLength();

        TreeSet<Long> boundaries = new TreeSet<>();
        boundaries.add(0L);
        for (Chapter chapter : chapters) {
            boundaries.add(chapter.start);
            boundaries.add(chapter.end);
        }
        if (videoLength > 0) {
            boundaries.add(videoLength);
            boundaries = new TreeSet<>(boundaries.headSet(videoLength, true));
        }

        List<ChapterPart> parts = new ArrayList<>();
        Long partStart = null;
        for (Long partEnd : boundaries) {
            if (partStart != null) {
                Chapter chapter = findShortestChapter(chapters, partStart, partEnd, true);
                if (chapter == null) {
                    chapter = findShortestChapter(chapters, partStart, partEnd, false);
                }
                parts.add(new ChapterPart(partStart, partEnd, chapter));
            }
            partStart = partEnd;
        }

        // Add short parts to the part before them, or after them for a part at the start.
        for (int i = 0; i < parts.size() && parts.size() > 1; i++) {
            ChapterPart part = parts.get(i);
            if ((part.chapter == null || !part.chapter.isSponsorBlock)
                    && part.end - part.start < MINIMUM_PART_MILLISECONDS) {
                if (i > 0) {
                    parts.get(i - 1).end = part.end;
                } else {
                    parts.get(1).start = part.start;
                }
                parts.remove(i--);
            }
        }

        // Join parts of the same chapter.
        List<ChapterPart> joinedParts = new ArrayList<>(parts.size());
        for (ChapterPart part : parts) {
            ChapterPart previous = joinedParts.isEmpty() ? null : joinedParts.get(joinedParts.size() - 1);
            if (previous != null && previous.chapter == part.chapter) {
                previous.end = part.end;
            } else {
                joinedParts.add(part);
            }
        }

        return joinedParts;
    }

    @Nullable
    private static Chapter findShortestChapter(List<Chapter> chapters, long start, long end,
                                               boolean isSponsorBlock) {
        Chapter shortest = null;
        for (Chapter chapter : chapters) {
            if (chapter.isSponsorBlock == isSponsorBlock
                    && chapter.start <= start && end <= chapter.end
                    && (shortest == null || chapter.length() < shortest.length())) {
                shortest = chapter;
            }
        }
        return shortest;
    }
}
