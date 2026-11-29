/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5572
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.sponsorblock;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.sponsorblock.objects.SponsorChapter;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Shows SponsorBlock chapters in the seekbar.
 * <p>
 * The app keeps the timeline markers of the current video (chapters, heatmap and others) in one
 * store. Each set of markers is stored with a key from the player response, and the store shows
 * the markers of the visible keys. SponsorBlock chapters are stored with their own key and made
 * visible, which replaces the visible original chapters until the app makes another chapters key
 * visible. Original chapters stored while SponsorBlock chapters are preferred are replaced with
 * the SponsorBlock chapters.
 */
@SuppressWarnings("unused")
public final class SponsorBlockChapters {

    public enum ChaptersMode {
        NEVER,
        PREFER_ORIGINAL,
        PREFER_SPONSORBLOCK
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
     * Gaps between chapters shorter than this are added to the chapter before the gap,
     * so the seekbar does not show a tiny untitled chapter.
     */
    private static final long MINIMUM_GAP_MILLISECONDS = 1000;

    @Nullable
    private static volatile TimelineMarkerStore markerStore;

    /**
     * Keys of the original chapters of the current video.
     */
    private static final Set<String> originalChapterKeys = Collections.synchronizedSet(new HashSet<>());

    /**
     * Marker list of the SponsorBlock chapters of the current video.
     */
    @Nullable
    private static volatile Object sponsorBlockMarkerList;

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
        originalChapterKeys.clear();
        sponsorBlockMarkerList = null;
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

            originalChapterKeys.add(key);

            Object sponsorBlockMarkers = sponsorBlockMarkerList;
            if (mode == ChaptersMode.PREFER_SPONSORBLOCK && sponsorBlockMarkers != null) {
                Logger.printDebug(() -> "Replacing original chapters: " + key);
                return sponsorBlockMarkers;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setTimelineMarkers failure", ex);
        }

        return markerList;
    }

    /**
     * Shows the SponsorBlock chapters of the current video.
     */
    public static void setChapters(List<SponsorChapter> chapters) {
        try {
            ChaptersMode mode = Settings.SB_CHAPTERS.get();
            TimelineMarkerStore store = markerStore;
            if (mode == ChaptersMode.NEVER || store == null) {
                return;
            }

            if (mode == ChaptersMode.PREFER_ORIGINAL && !originalChapterKeys.isEmpty()) {
                Logger.printDebug(() -> "Video has original chapters, ignoring SponsorBlock chapters");
                return;
            }

            Object markerList = store.patch_createMarkerList(createChapterMarkers(store, chapters));
            sponsorBlockMarkerList = markerList;

            if (mode == ChaptersMode.PREFER_SPONSORBLOCK) {
                // The app can make the original chapters visible again later.
                for (String key : originalChapterKeys.toArray(new String[0])) {
                    store.patch_setChapterMarkers(key, markerList);
                }
            }

            store.patch_setChapterMarkers(SPONSORBLOCK_CHAPTERS_KEY, markerList);
            store.patch_setMarkersVisible(SPONSORBLOCK_CHAPTERS_KEY, true);
            Logger.printDebug(() -> "Showing SponsorBlock chapters");
        } catch (Exception ex) {
            Logger.printException(() -> "setChapters failure", ex);
        }
    }

    private static final class ChapterPart {
        long start;
        long end;
        @Nullable
        final SponsorChapter chapter;

        ChapterPart(long start, long end, @Nullable SponsorChapter chapter) {
            this.start = start;
            this.end = end;
            this.chapter = chapter;
        }
    }

    /**
     * The seekbar needs chapters that follow each other from the start to the end of the video.
     * SponsorBlock chapters can be nested and can have gaps between them, so the video is split
     * at every chapter start and end. Each part gets the shortest chapter that contains it,
     * and parts that are in no chapter become untitled chapters.
     */
    private static List<Object> createChapterMarkers(TimelineMarkerStore store, List<SponsorChapter> chapters) {
        final long videoLength = VideoInformation.getVideoLength();

        TreeSet<Long> boundaries = new TreeSet<>();
        boundaries.add(0L);
        for (SponsorChapter chapter : chapters) {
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
                parts.add(new ChapterPart(partStart, partEnd, findShortestChapter(chapters, partStart, partEnd)));
            }
            partStart = partEnd;
        }

        // Add short gaps to the chapter before them, or after them for a gap at the start.
        for (int i = 0; i < parts.size() && parts.size() > 1; i++) {
            ChapterPart part = parts.get(i);
            if (part.chapter == null && part.end - part.start < MINIMUM_GAP_MILLISECONDS) {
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

        List<Object> markers = new ArrayList<>(joinedParts.size());
        for (int i = 0, size = joinedParts.size(); i < size; i++) {
            ChapterPart part = joinedParts.get(i);
            String title = part.chapter == null ? "" : part.chapter.title;
            markers.add(store.patch_createChapterMarker(part.start, part.end, i, title));
        }
        return markers;
    }

    @Nullable
    private static SponsorChapter findShortestChapter(List<SponsorChapter> chapters, long start, long end) {
        SponsorChapter shortest = null;
        for (SponsorChapter chapter : chapters) {
            if (chapter.start <= start && end <= chapter.end
                    && (shortest == null || chapter.length() < shortest.length())) {
                shortest = chapter;
            }
        }
        return shortest;
    }
}
