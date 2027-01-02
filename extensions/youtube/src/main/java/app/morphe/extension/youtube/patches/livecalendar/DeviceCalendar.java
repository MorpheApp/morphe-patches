/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract.Calendars;
import android.provider.CalendarContract.Events;
import android.provider.CalendarContract.Reminders;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

/**
 * Reads and changes the calendars of the device. Needs the calendar permissions,
 * and must be used off the main thread.
 */
final class DeviceCalendar {
    record CalendarInfo(long id, String name, String account, int color) {
    }

    /**
     * @param savedId The calendar the user picked before.
     * @param usedIds The calendars that already have the stream.
     * @return The calendar to suggest, which is the saved or else the first calendar, or the next one
     *         that does not have the stream yet. Null if there are no calendars.
     */
    @Nullable
    static CalendarInfo getSuggested(List<CalendarInfo> calendars, long savedId, Set<Long> usedIds) {
        final int count = calendars.size();
        if (count == 0) return null;

        int first = 0;
        for (int i = 0; i < count; i++) {
            if (calendars.get(i).id() == savedId) first = i;
        }
        for (int i = 0; i < count; i++) {
            CalendarInfo calendar = calendars.get((first + i) % count);
            if (!usedIds.contains(calendar.id())) return calendar;
        }
        return calendars.get(first);
    }

    private static final int REMINDER_MINUTES = 10;

    private final ContentResolver resolver;

    DeviceCalendar(Context context) {
        resolver = context.getContentResolver();
    }

    /**
     * @return The visible calendars that events can be added to.
     */
    List<CalendarInfo> getWritableCalendars() {
        List<CalendarInfo> calendars = new ArrayList<>();
        try (Cursor cursor = resolver.query(Calendars.CONTENT_URI,
                new String[]{Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME,
                        Calendars.CALENDAR_COLOR},
                Calendars.CALENDAR_ACCESS_LEVEL + " >= ? AND " + Calendars.VISIBLE + " = 1",
                new String[]{String.valueOf(Calendars.CAL_ACCESS_CONTRIBUTOR)},
                Calendars._ID)) {
            while (cursor != null && cursor.moveToNext()) {
                calendars.add(new CalendarInfo(cursor.getLong(0), getText(cursor, 1), getText(cursor, 2),
                        cursor.getInt(3)));
            }
        }
        return calendars;
    }

    /**
     * @return The events that have the marker or the link of the video.
     */
    List<CalendarEvent> findEvents(String videoId) {
        List<CalendarEvent> events = new ArrayList<>();
        try (Cursor cursor = resolver.query(Events.CONTENT_URI,
                new String[]{Events._ID, Events.TITLE, Events.DTSTART, Events.CALENDAR_DISPLAY_NAME,
                        Events.DESCRIPTION, Events.CUSTOM_APP_URI, Events.CALENDAR_ID},
                // Video ids can have an underscore, which LIKE matches with any character.
                "(instr(" + Events.CUSTOM_APP_URI + ", ?) = 1 OR instr(" + Events.DESCRIPTION + ", ?) > 0)"
                        + " AND " + Events.DELETED + " = 0"
                        + " AND " + Events.CALENDAR_ACCESS_LEVEL + " >= " + Calendars.CAL_ACCESS_CONTRIBUTOR
                        // Removing a repeated event also removes all its other days,
                        // and removing a changed day of it can bring back the original day.
                        + " AND ifnull(" + Events.RRULE + ", '') = ''"
                        + " AND ifnull(" + Events.RDATE + ", '') = ''"
                        + " AND ifnull(" + Events.ORIGINAL_ID + ", '') = ''"
                        + " AND ifnull(" + Events.ORIGINAL_SYNC_ID + ", '') = ''",
                new String[]{CalendarEvent.getMarkerPrefix(videoId), CalendarEvent.getVideoUrl(videoId)},
                Events._ID)) {
            while (cursor != null && cursor.moveToNext()) {
                events.add(new CalendarEvent(cursor.getLong(0), getText(cursor, 1), cursor.getLong(2),
                        cursor.getLong(6), getText(cursor, 3), getText(cursor, 4),
                        CalendarEvent.parseMarker(videoId, cursor.getString(5))));
            }
        }
        return events;
    }

    private static String getText(Cursor cursor, int column) {
        String text = cursor.getString(column);
        return text == null ? "" : text;
    }

    void addEvent(long calendarId, UpcomingStream stream) {
        ContentValues event = new ContentValues();
        event.put(Events.CALENDAR_ID, calendarId);
        event.put(Events.TITLE, stream.title());
        event.put(Events.DESCRIPTION, stream.description());
        event.put(Events.CUSTOM_APP_URI,
                CalendarEvent.createMarker(stream.videoId(), stream.details()));
        event.put(Events.DTSTART, stream.startMillis());
        event.put(Events.DTEND, stream.endMillis());
        event.put(Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());

        Uri uri = resolver.insert(Events.CONTENT_URI, event);
        if (uri == null) {
            throw new IllegalStateException("Calendar did not add the event");
        }

        ContentValues reminder = new ContentValues();
        reminder.put(Reminders.EVENT_ID, ContentUris.parseId(uri));
        reminder.put(Reminders.MINUTES, REMINDER_MINUTES);
        reminder.put(Reminders.METHOD, Reminders.METHOD_ALERT);
        resolver.insert(Reminders.CONTENT_URI, reminder);
    }

    /**
     * @return If the event was removed.
     */
    boolean removeEvent(long eventId) {
        return resolver.delete(ContentUris.withAppendedId(Events.CONTENT_URI, eventId), null, null) > 0;
    }
}
