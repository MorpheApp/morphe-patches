/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;

/**
 * An event of the device calendar that belongs to a video.
 *
 * @param original What this patch added the event with, or null if the event has no marker of this patch.
 */
record CalendarEvent(long id, String title, long startMillis, long calendarId, String calendarName,
                     String description, @Nullable Details original) {
    /**
     * The marker is saved in a field of the event that calendar apps do not show. It tells the events
     * this patch added from the other events of the user, but not every calendar may keep it.
     */
    private static final String MARKER_PREFIX = "live-calendar:";

    record Details(String title, long startMillis) {
        Details {
            title = title.trim();
        }
    }

    /** How sure it is that this patch added the event, with the surest first. */
    enum Match {
        /** Has the marker, and nothing changed since. */
        EXACT,
        /** Has the marker, but the title, the start or the link changed since. */
        EDITED,
        /** Only has the link of the video, so it can be an event the user made. */
        LINKED
    }

    static String getVideoUrl(String videoId) {
        return "https://www.youtube.com/watch?v=" + videoId;
    }

    /**
     * @return What the marker of each event added for the video starts with.
     */
    static String getMarkerPrefix(String videoId) {
        return MARKER_PREFIX + videoId + ":";
    }

    static String createMarker(String videoId, Details details) {
        return getMarkerPrefix(videoId) + details.startMillis() + ":" + details.title();
    }

    @Nullable
    static Details parseMarker(String videoId, @Nullable String marker) {
        String prefix = getMarkerPrefix(videoId);
        if (marker == null || !marker.startsWith(prefix)) return null;

        String[] parts = marker.substring(prefix.length()).split(":", 2);
        try {
            return parts.length < 2 ? null : new Details(parts[1], Long.parseLong(parts[0]));
        } catch (NumberFormatException ex) {
            // The event is then handled as one without a marker.
            Logger.printInfo(() -> "Invalid calendar event marker: " + marker, ex);
            return null;
        }
    }

    Details details() {
        return new Details(title, startMillis);
    }

    /**
     * @return If the title, the start and the link are those of the stream. Notes the user added are fine.
     */
    boolean isFor(String videoId, Details stream) {
        return details().equals(stream) && description.contains(getVideoUrl(videoId));
    }

    Match getMatch(String videoId) {
        if (original == null) return Match.LINKED;
        return isFor(videoId, original) ? Match.EXACT : Match.EDITED;
    }

    /**
     * @return The event that is the surest to be added by this patch, or null if there are none.
     */
    @Nullable
    static CalendarEvent getSurest(List<CalendarEvent> events, String videoId) {
        CalendarEvent surest = null;
        for (CalendarEvent event : events) {
            if (surest == null || event.getMatch(videoId).compareTo(surest.getMatch(videoId)) < 0) {
                surest = event;
            }
        }
        return surest;
    }

    /**
     * @return The events with the title, the start and the link of the stream, whoever added them.
     */
    static List<CalendarEvent> getDuplicates(List<CalendarEvent> events, String videoId, Details stream) {
        List<CalendarEvent> duplicates = new ArrayList<>();
        for (CalendarEvent event : events) {
            if (event.isFor(videoId, stream)) duplicates.add(event);
        }
        return duplicates;
    }
}
