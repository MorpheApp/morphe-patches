/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

import app.morphe.extension.youtube.patches.livecalendar.CalendarEvent.Match;
import app.morphe.extension.youtube.patches.livecalendar.DeviceCalendar.CalendarInfo;

public class LiveStreamCalendarTest {
    private static final String ADD_PARAMS = "Cgs5TFY4X0xaeTczWRAAIAAyBAgAEAA%3D";
    private static final String REMOVE_PARAMS = "Cgs5TFY4X0xaeTczWSAAMgQIABAA";
    private static final int SNACKBAR_COMMAND = 77297283;

    private static byte[] field(int number, byte[] value) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (long varint : new long[]{(long) number << 3 | 2, value.length}) {
            for (; varint > 0x7F; varint >>>= 7) bytes.write((int) (varint & 0x7F | 0x80));
            bytes.write((int) varint);
        }
        bytes.write(value, 0, value.length);
        return bytes.toByteArray();
    }

    private static byte[] command(int number, String params) {
        return field(number, field(1, params.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void parsesAddAndRemove() {
        assertEquals(new ReminderTap("9LV8_LZy73Y", true), ReminderTap.parse(command(123790168, ADD_PARAMS)));
        assertEquals(new ReminderTap("9LV8_LZy73Y", false), ReminderTap.parse(command(124510444, REMOVE_PARAMS)));
    }

    @Test
    public void findsTheCommandAfterOtherFields() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        // A number, a 64 bit, a 32 bit and a string field.
        byte[] others = {0x08, (byte) 0x96, 0x01, 0x11, 1, 2, 3, 4, 5, 6, 7, 8, 0x1D, 1, 2, 3, 4, 0x22, 1, 'a'};
        bytes.write(others, 0, others.length);
        byte[] add = command(123790168, ADD_PARAMS);
        bytes.write(add, 0, add.length);
        assertEquals(new ReminderTap("9LV8_LZy73Y", true), ReminderTap.parse(bytes.toByteArray()));
        assertNull(ReminderTap.parse(new byte[]{0x22, 5, 'a'}));
    }

    @Test
    public void ignoresTheCommandInsideTheUndoSnackbar() {
        assertNull(ReminderTap.parse(field(SNACKBAR_COMMAND, command(123790168, ADD_PARAMS))));
        assertNull(ReminderTap.parse(new byte[0]));
    }

    @Test
    public void readsStartAndLength() throws Exception {
        UpcomingStream live = UpcomingStream.parse("id", new JSONObject("""
                {"playabilityStatus":{"liveStreamability":{"liveStreamabilityRenderer":{"offlineSlate":
                {"liveStreamOfflineSlateRenderer":{"scheduledStartTime":"1797951600"}}}}},
                "videoDetails":{"title":"T","author":"A","lengthSeconds":"0"}}"""));
        assertEquals(new UpcomingStream("id", "T", "A", 1797951600000L, 1797955200000L), live);

        UpcomingStream premiere = UpcomingStream.parse("id", new JSONObject("""
                {"microformat":{"playerMicroformatRenderer":{"liveBroadcastDetails":
                {"startTimestamp":"2026-12-22T15:00:00+00:00"}}},
                "videoDetails":{"title":"T","author":"A","lengthSeconds":"60"}}"""));
        assertEquals(new UpcomingStream("id", "T", "A", 1797951600000L, 1797951660000L), premiere);
    }

    private static final String ID = "9LV8_LZy73Y";
    private static final String LINK = "The Dice Tower\n" + CalendarEvent.getVideoUrl(ID);
    private static final CalendarEvent.Details STREAM = new CalendarEvent.Details("Live: Q&A", 1000);
    private static final String MARKER = CalendarEvent.createMarker(ID, STREAM);

    private static CalendarEvent event(String marker, String title, long start, String description) {
        return new CalendarEvent(1, title, start, 1, "Calendar", description,
                CalendarEvent.parseMarker(ID, marker));
    }

    @Test
    public void readsTheMarker() {
        assertEquals(STREAM, CalendarEvent.parseMarker(ID, MARKER));
        assertNull(CalendarEvent.parseMarker(ID, null));
        assertNull(CalendarEvent.parseMarker(ID, "other-app:" + ID));
        assertNull(CalendarEvent.parseMarker(ID, "live-calendar:" + ID));
        assertNull(CalendarEvent.parseMarker(ID, "live-calendar:" + ID + ":x:Live"));
        assertNull(CalendarEvent.parseMarker("9LV8xLZy73Y", MARKER));
    }

    @Test
    public void isOnlySureIfEverythingMatches() {
        assertEquals(Match.EXACT, event(MARKER, "Live: Q&A", 1000, LINK).getMatch(ID));
        assertEquals(Match.EXACT, event(MARKER, "Live: Q&A", 1000, "My note\n" + LINK).getMatch(ID));

        assertEquals(Match.EDITED, event(MARKER, "Dinner", 1000, LINK).getMatch(ID));
        assertEquals(Match.EDITED, event(MARKER, "Live: Q&A", 2000, LINK).getMatch(ID));
        assertEquals(Match.EDITED, event(MARKER, "Live: Q&A", 1000, "No link").getMatch(ID));

        assertEquals(Match.LINKED, event(null, "Live: Q&A", 1000, LINK).getMatch(ID));
        assertEquals(Match.LINKED, event("other-app:" + ID, "Live: Q&A", 1000, LINK).getMatch(ID));
    }

    @Test
    public void picksTheSurestEvent() {
        CalendarEvent exact = event(MARKER, "Live: Q&A", 1000, LINK);
        CalendarEvent edited = event(MARKER, "Dinner", 1000, LINK);
        CalendarEvent linked = event(null, "Live: Q&A", 1000, LINK);
        assertEquals(exact, CalendarEvent.getSurest(List.of(linked, edited, exact), ID));
        assertEquals(edited, CalendarEvent.getSurest(List.of(linked, edited), ID));
        assertEquals(linked, CalendarEvent.getSurest(List.of(linked), ID));
        assertNull(CalendarEvent.getSurest(List.of(), ID));
    }

    @Test
    public void findsDuplicatesWithoutTheMarker() {
        CalendarEvent same = event(null, " Live: Q&A ", 1000, "My note\n" + LINK);
        assertEquals(List.of(same), CalendarEvent.getDuplicates(List.of(same), ID, STREAM));
        assertEquals(List.of(), CalendarEvent.getDuplicates(List.of(
                event(MARKER, "Dinner", 1000, LINK),
                event(MARKER, "Live: Q&A", 2000, LINK),
                event(MARKER, "Live: Q&A", 1000, "No link")), ID, STREAM));
    }

    @Test
    public void suggestsTheNextCalendarWithoutTheStream() {
        CalendarInfo a = new CalendarInfo(1, "A", "", 0);
        CalendarInfo b = new CalendarInfo(2, "B", "", 0);
        CalendarInfo c = new CalendarInfo(3, "C", "", 0);
        List<CalendarInfo> all = List.of(a, b, c);

        assertEquals(b, DeviceCalendar.getSuggested(all, 2, Set.of()));
        assertEquals(b, DeviceCalendar.getSuggested(all, 2, Set.of(1L)));
        assertEquals(c, DeviceCalendar.getSuggested(all, 2, Set.of(2L)));
        assertEquals(a, DeviceCalendar.getSuggested(all, 2, Set.of(2L, 3L)));
        // Each calendar has it, so any choice is a duplicate.
        assertEquals(b, DeviceCalendar.getSuggested(all, 2, Set.of(1L, 2L, 3L)));

        // No calendar was picked before.
        assertEquals(a, DeviceCalendar.getSuggested(all, -1, Set.of()));
        assertEquals(b, DeviceCalendar.getSuggested(all, -1, Set.of(1L)));
        assertEquals(a, DeviceCalendar.getSuggested(List.of(a), -1, Set.of()));
        assertNull(DeviceCalendar.getSuggested(List.of(), 2, Set.of(1L)));
    }

    @Test
    public void ignoresVideosWithoutStart() throws Exception {
        assertNull(UpcomingStream.parse("id", new JSONObject("{\"videoDetails\":{\"title\":\"T\"}}")));
    }
}
