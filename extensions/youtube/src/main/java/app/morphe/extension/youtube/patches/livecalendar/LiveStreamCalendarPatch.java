/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import static app.morphe.extension.shared.StringRef.str;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.CalendarContract;
import android.provider.CalendarContract.Events;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.youtube.patches.livecalendar.DeviceCalendar.CalendarInfo;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Offers to add an upcoming live stream to the calendar of the device when its reminder is turned on,
 * and to remove it when the reminder is turned off.
 */
@SuppressWarnings("unused")
public final class LiveStreamCalendarPatch {

    private static final String[] PERMISSIONS = {
            Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR
    };
    private static final int PERMISSION_REQUEST_CODE = 0x4C43;

    /**
     * The last tap, to not ask about a reminder that was changed again while its video was fetched.
     */
    @Nullable
    private static volatile ReminderTap lastTap;

    private LiveStreamCalendarPatch() {
    }

    /**
     * Injection point.
     * Called for each command the command router of an activity runs.
     */
    public static void onCommand(@Nullable MessageLite command) {
        // The app also calls the command router without a command, which then does nothing.
        if (!Settings.LIVE_STREAM_CALENDAR.get() || command == null) return;

        try {
            ReminderTap tap = ReminderTap.parse(command.toByteArray());
            if (tap == null) return;

            Activity activity = Utils.getActivity();
            if (activity == null) return;

            lastTap = tap;
            inBackground(() -> {
                if (tap.isAdd()) {
                    onReminderAdded(activity, tap);
                } else {
                    onReminderRemoved(activity, tap);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onCommand failure", ex);
        }
    }

    private static void onReminderAdded(Activity activity, ReminderTap tap) throws Exception {
        UpcomingStream stream = UpcomingStream.fetch(tap.videoId());
        if (stream == null) {
            Utils.showToastLong(str("morphe_live_stream_calendar_no_start_time"));
        } else if (hasPermissions(activity)) {
            showAddDialog(activity, tap, stream, null);
        } else if (canRequestPermissions(activity)) {
            showDialog(activity, tap, () -> LiveStreamCalendarDialog.showAccess(activity, stream,
                    () -> requestPermissions(activity),
                    () -> isAccessAllowed(activity),
                    () -> inBackground(() -> showAddDialog(activity, tap, stream, null))));
        } else {
            showDialog(activity, tap, () -> LiveStreamCalendarDialog.showAddInCalendarApp(
                    activity, stream, () -> openCalendarApp(activity, stream)));
        }
    }

    /**
     * Must be called off the main thread, and with the calendar permissions.
     *
     * @param picked The calendar the user picked for this stream, or null to suggest one.
     */
    private static void showAddDialog(Activity activity, ReminderTap tap, UpcomingStream stream,
                                      @Nullable CalendarInfo picked) {
        DeviceCalendar deviceCalendar = new DeviceCalendar(activity);
        List<CalendarInfo> calendars = deviceCalendar.getWritableCalendars();
        if (calendars.isEmpty()) {
            Utils.showToastLong(str("morphe_live_stream_calendar_no_calendar"));
            return;
        }

        List<CalendarEvent> duplicates = CalendarEvent.getDuplicates(
                deviceCalendar.findEvents(stream.videoId()), stream.videoId(), stream.details());
        Set<Long> usedIds = new HashSet<>();
        for (CalendarEvent event : duplicates) {
            usedIds.add(event.calendarId());
        }
        CalendarInfo calendar = picked != null
                ? picked
                : DeviceCalendar.getSuggested(calendars, Settings.LIVE_STREAM_CALENDAR_ID.get(), usedIds);

        Runnable onChangeCalendar = calendars.size() < 2 ? null : () -> LiveStreamCalendarDialog.showPicker(
                activity, calendars, calendar, usedIds, newPicked -> {
                    // A calendar for another copy does not replace the usual calendar.
                    if (usedIds.isEmpty()) {
                        Settings.LIVE_STREAM_CALENDAR_ID.save(newPicked.id());
                    }
                    inBackground(() -> showAddDialog(activity, tap, stream, newPicked));
                });
        showDialog(activity, tap, () -> LiveStreamCalendarDialog.showAdd(
                activity, stream, calendar, duplicates, onChangeCalendar, () -> inBackground(() -> {
                    deviceCalendar.addEvent(calendar.id(), stream);
                    Utils.showToastLong(str("morphe_live_stream_calendar_added", calendar.name()));
                })));
    }

    private static void onReminderRemoved(Activity activity, ReminderTap tap) {
        // Without the permissions, no event was added.
        if (!hasPermissions(activity)) return;

        DeviceCalendar deviceCalendar = new DeviceCalendar(activity);
        CalendarEvent event = CalendarEvent.getSurest(deviceCalendar.findEvents(tap.videoId()), tap.videoId());
        if (event != null) {
            showRemoveDialog(activity, tap, deviceCalendar, event, false);
        }
    }

    /**
     * Must be called off the main thread.
     *
     * @param isAnother If an event of the same stream was just removed.
     */
    private static void showRemoveDialog(Activity activity, ReminderTap tap, DeviceCalendar deviceCalendar,
                                         CalendarEvent event, boolean isAnother) {
        String videoId = tap.videoId();
        CalendarEvent.Match match = event.getMatch(videoId);
        // Without a marker, the event can only be compared with the stream itself.
        UpcomingStream stream = match == CalendarEvent.Match.LINKED ? UpcomingStream.fetch(videoId) : null;
        CalendarEvent.Details expected = stream == null ? event.original() : stream.details();

        showDialog(activity, tap, () -> LiveStreamCalendarDialog.showRemove(
                activity, event, match, expected, isAnother, () -> inBackground(() -> {
                    if (!deviceCalendar.removeEvent(event.id())) {
                        Utils.showToastLong(str("morphe_live_stream_calendar_failed"));
                        return;
                    }
                    Utils.showToastLong(str("morphe_live_stream_calendar_removed"));

                    // The stream can be added more than once. Less sure events are not asked about
                    // after a surer one, as the event of the stream is already removed.
                    CalendarEvent next = CalendarEvent.getSurest(deviceCalendar.findEvents(videoId), videoId);
                    if (next != null && next.getMatch(videoId) == match) {
                        showRemoveDialog(activity, tap, deviceCalendar, next, true);
                    }
                })));
    }

    private static void showDialog(Activity activity, ReminderTap tap, Runnable show) {
        Utils.runOnMainThread(() -> {
            if (!activity.isFinishing() && !activity.isDestroyed() && tap == lastTap) {
                show.run();
            }
        });
    }

    private interface Action {
        void run() throws Exception;
    }

    private static void inBackground(Action action) {
        Utils.runOnBackgroundThread(() -> {
            try {
                action.run();
            } catch (Exception ex) {
                // Not logged as an error, because that would show a second toast.
                Logger.printInfo(() -> "Could not use the calendar", ex);
                Utils.showToastLong(str("morphe_live_stream_calendar_failed"));
            }
        });
    }

    private static boolean hasPermissions(Activity activity) {
        for (String permission : PERMISSIONS) {
            if (activity.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return If the manifest has the permissions. Root installs keep the original manifest, without them.
     */
    private static boolean canRequestPermissions(Activity activity) throws PackageManager.NameNotFoundException {
        String[] requested = activity.getPackageManager()
                .getPackageInfo(activity.getPackageName(), PackageManager.GET_PERMISSIONS)
                .requestedPermissions;
        return requested != null && Arrays.asList(requested).containsAll(Arrays.asList(PERMISSIONS));
    }

    /**
     * Android no longer shows its dialog after the user denied the access twice,
     * so the settings of the app are opened then.
     */
    private static void requestPermissions(Activity activity) {
        final boolean canAskAgain = activity.shouldShowRequestPermissionRationale(PERMISSIONS[0]);
        if (!canAskAgain && Settings.LIVE_STREAM_CALENDAR_ACCESS_DENIED.get()) {
            Utils.showToastLong(str("morphe_live_stream_calendar_access_settings"));
            activity.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", activity.getPackageName(), null)));
            return;
        }
        activity.requestPermissions(PERMISSIONS, PERMISSION_REQUEST_CODE);
    }

    private static boolean isAccessAllowed(Activity activity) {
        final boolean isAllowed = hasPermissions(activity);
        // Android only wants a reason to be shown if the user denied the access once.
        if (isAllowed || activity.shouldShowRequestPermissionRationale(PERMISSIONS[0])) {
            Settings.LIVE_STREAM_CALENDAR_ACCESS_DENIED.save(!isAllowed);
        }
        return isAllowed;
    }

    /**
     * Opens a new event with the stream in the calendar app, which needs no permissions.
     */
    private static void openCalendarApp(Activity activity, UpcomingStream stream) {
        try {
            // The activities of YouTube catch the exception of a missing app and show their own toast,
            // so the app context is used instead.
            activity.getApplicationContext().startActivity(new Intent(Intent.ACTION_INSERT, Events.CONTENT_URI)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(Events.TITLE, stream.title())
                    .putExtra(Events.DESCRIPTION, stream.description())
                    .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, stream.startMillis())
                    .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, stream.endMillis()));
        } catch (ActivityNotFoundException ex) {
            Logger.printInfo(() -> "No calendar app", ex);
            Utils.showToastLong(str("morphe_live_stream_calendar_no_calendar"));
        }
    }
}
