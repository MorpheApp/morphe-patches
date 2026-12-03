/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2214
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.utils.TranscriptFormat.Chapter;

@SuppressWarnings("unused")
public class ChaptersHookPatch {
    public interface TimelineMarker {
        long patch_getStartMillis();
        long patch_getEndMillis();
        CharSequence patch_getTitle();
    }

    @Nullable
    private static volatile TimelineMarker[] chapterMarkers;
    private static volatile String chapterMarkersVideoId = "";
    private static boolean heatMapPeakPoint = false;

    @Nullable
    public static CharSequence getChapterTitleAtTime(long currentMillis) {
        TimelineMarker[] markers = chapterMarkers;
        if (markers != null) {
            for (TimelineMarker marker : markers) {
                if (currentMillis >= marker.patch_getStartMillis()
                        && currentMillis < marker.patch_getEndMillis()) {
                    CharSequence title = marker.patch_getTitle();
                    return Utils.isNotEmpty(title) ? title : null;
                }
            }
        }
        return null;
    }

    /**
     * @return The chapters of the video, or empty if the video has none or is not the video
     *         that the chapters were loaded for, such as a Short opened from a menu of the feed.
     */
    public static List<Chapter> getChapters(String videoId) {
        List<Chapter> chapters = new ArrayList<>();
        TimelineMarker[] markers = chapterMarkers;
        if (markers != null && videoId.equals(chapterMarkersVideoId)) {
            for (TimelineMarker marker : markers) {
                CharSequence title = marker.patch_getTitle();
                if (Utils.isNotEmpty(title)) {
                    chapters.add(new Chapter(marker.patch_getStartMillis(), title.toString()));
                }
            }
        }
        return chapters;
    }

    /**
     * Injection point.
     */
    public static void newVideoLoaded(@Nullable String videoId) {
        chapterMarkers = null;
        chapterMarkersVideoId = videoId == null ? "" : videoId;
    }

    /**
     * Injection point.
     */
    public static void setTimelineMarkers(TimelineMarker[] markers) {
        if (markers.length > 0 && markers[0].patch_getTitle() == null) {
            // Chapters array can alternate between an array with
            // no titles and an identical array with titles.
            // Ignore the no title array as it's of no use here.
            return;
        }

        Logger.printDebug(() -> Arrays.equals(markers, chapterMarkers)
                ? null
                : "TimelineMarkers: " + Arrays.toString(markers));
        chapterMarkers = markers;
    }

    /**
     * Injection point.
     */
    public static void setHeatMapPeakPoint(boolean value) {
        heatMapPeakPoint = value;
    }

    public static boolean getHeatMapPeakPoint() {
        return heatMapPeakPoint;
    }
}
