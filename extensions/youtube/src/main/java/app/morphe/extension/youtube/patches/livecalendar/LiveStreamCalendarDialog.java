/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6970
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.livecalendar;

import static app.morphe.extension.shared.StringRef.str;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.ImageSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver.OnWindowFocusChangeListener;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.ChoiceGroup;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.youtube.patches.livecalendar.CalendarEvent.Match;
import app.morphe.extension.youtube.patches.livecalendar.DeviceCalendar.CalendarInfo;

/**
 * The dialogs of {@link LiveStreamCalendarPatch}. They have no cancel button,
 * as a tap outside or the back gesture closes them.
 */
final class LiveStreamCalendarDialog {

    private static final int MONTH_COLOR_DARK = 0xFFFF6B62;
    private static final int MONTH_COLOR_LIGHT = 0xFFCC0000;
    private static final float LOCKED_ALPHA = 0.45f;
    private static final float BLINK_ALPHA = 0.3f;
    private static final int BLINK_DURATION_MILLISECONDS = 900;

    private LiveStreamCalendarDialog() {
    }

    /**
     * @param calendar         The calendar the stream is added to.
     * @param duplicates       The events of the stream that are already in the calendars.
     * @param onChangeCalendar Runs when the calendar is tapped, or null if there is no other calendar.
     */
    static void showAdd(Context context, UpcomingStream stream, CalendarInfo calendar,
                        List<CalendarEvent> duplicates, @Nullable Runnable onChangeCalendar, Runnable onAdd) {
        Set<String> usedNames = new LinkedHashSet<>();
        boolean isDuplicate = false;
        for (CalendarEvent event : duplicates) {
            usedNames.add(event.calendarName());
            isDuplicate |= event.calendarId() == calendar.id();
        }

        String title;
        String note;
        if (isDuplicate) {
            title = str("morphe_live_stream_calendar_duplicate_title");
            note = str("morphe_live_stream_calendar_duplicate_message");
        } else if (!duplicates.isEmpty()) {
            title = str("morphe_live_stream_calendar_another_title");
            note = str("morphe_live_stream_calendar_another_message", String.join(", ", usedNames));
        } else {
            title = str("morphe_live_stream_calendar_add_title");
            note = null;
        }

        LinearLayout content = createContent(context, note);
        addHeader(content, stream.title(), stream.channel(), stream.startMillis());
        LinearLayout calendarCard = createCalendarCard(context, calendar, onChangeCalendar != null);
        addCard(content, calendarCard);

        CustomDialog.Builder builder = new CustomDialog.Builder(context)
                .setTitle(title)
                .addScrollableContent(content);
        CustomDialog dialog = isDuplicate
                ? setUnsureButton(builder, str("morphe_live_stream_calendar_add_duplicate"), onAdd).build()
                : builder.setOkButton(str("morphe_live_stream_calendar_add"), onAdd).build();
        if (onChangeCalendar != null) {
            calendarCard.setOnClickListener(v -> {
                dialog.dismiss();
                onChangeCalendar.run();
            });
        }
        dialog.show();
    }

    /**
     * Shows the stream with a card that asks for access to the calendars in the place of the calendar.
     * The dialog stays open behind the system dialog, so nothing is lost if the access is not allowed.
     *
     * @param onAllow   Runs when the user wants to allow the access.
     * @param isAllowed If the access is allowed.
     * @param onAllowed Runs once the access is allowed and the dialog closes.
     */
    static void showAccess(Context context, UpcomingStream stream, Runnable onAllow,
                           BooleanSupplier isAllowed, Runnable onAllowed) {
        LinearLayout content = createContent(context, null);
        addHeader(content, stream.title(), stream.channel(), stream.startMillis());
        LinearLayout accessCard = createAccessCard(context, onAllow);
        addCard(content, accessCard);

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_live_stream_calendar_add_title"))
                .addScrollableContent(content)
                .setOkButton(str("morphe_live_stream_calendar_add"))
                .build();

        // Still reacts to a tap, to point the user to what is missing.
        Button addButton = dialog.getOkButton();
        addButton.setAlpha(LOCKED_ALPHA);
        addButton.setOnClickListener(v -> {
            Utils.showToastShort(str("morphe_live_stream_calendar_access_first"));
            ObjectAnimator.ofFloat(accessCard, View.ALPHA, 1, BLINK_ALPHA, 1, BLINK_ALPHA, 1)
                    .setDuration(BLINK_DURATION_MILLISECONDS)
                    .start();
        });

        // The system dialog and the settings of the app take the focus until they are closed.
        OnWindowFocusChangeListener focusListener = hasFocus -> {
            if (hasFocus && isAllowed.getAsBoolean()) {
                // Android still uses the window after the listener, so it is closed later.
                content.post(() -> {
                    dialog.dismiss();
                    onAllowed.run();
                });
            }
        };
        WindowListeners.addWhileAttached(content,
                observer -> observer.addOnWindowFocusChangeListener(focusListener),
                observer -> observer.removeOnWindowFocusChangeListener(focusListener));
        dialog.show();
    }

    /**
     * Shows the stream without a calendar, which the user picks in the calendar app.
     */
    static void showAddInCalendarApp(Context context, UpcomingStream stream, Runnable onOpen) {
        LinearLayout content = createContent(context, null);
        addHeader(content, stream.title(), stream.channel(), stream.startMillis());
        new CustomDialog.Builder(context)
                .setTitle(str("morphe_live_stream_calendar_add_title"))
                .addScrollableContent(content)
                .setOkButton(str("morphe_live_stream_calendar_open_app"), onOpen)
                .show();
    }

    /**
     * @param expected  What the event should have, or null if it is not known.
     * @param isAnother If an event of the same stream was just removed.
     */
    static void showRemove(Context context, CalendarEvent event, Match match,
                           @Nullable CalendarEvent.Details expected, boolean isAnother, Runnable onRemove) {
        final boolean isSure = match == Match.EXACT;
        String title = str(isAnother
                ? "morphe_live_stream_calendar_remove_another_title"
                : isSure
                ? "morphe_live_stream_calendar_remove_title"
                : "morphe_live_stream_calendar_remove_unsure_title");
        String note = isSure ? null : str(match == Match.EDITED
                ? "morphe_live_stream_calendar_edited_message"
                : "morphe_live_stream_calendar_linked_message");

        LinearLayout content = createContent(context, note);
        addHeader(content, event.title(), event.calendarName(), event.startMillis());
        if (!isSure && expected != null) {
            addDifferences(content, event.details(), expected, match == Match.EDITED);
        }

        CustomDialog.Builder builder = new CustomDialog.Builder(context)
                .setTitle(title)
                .addScrollableContent(content);
        String remove = str("morphe_live_stream_calendar_remove");
        if (isSure) {
            builder.setOkButton(remove, onRemove);
        } else {
            setUnsureButton(builder, remove, onRemove);
        }
        builder.show();
    }

    /**
     * @param usedIds The calendars that already have the stream.
     */
    static void showPicker(Context context, List<CalendarInfo> calendars, CalendarInfo selected,
                           Set<Long> usedIds, Consumer<CalendarInfo> onPicked) {
        ChoiceGroup<CalendarInfo> choices = ChoiceGroup.list(context);
        choices.setOptions(calendars, LiveStreamCalendarDialog::getCalendarLabel);
        choices.setChecked(selected);
        for (CalendarInfo calendar : calendars) {
            if (usedIds.contains(calendar.id())) {
                choices.setSummary(calendar, str("morphe_live_stream_calendar_already_added"));
            }
        }

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_live_stream_calendar_choose_title"))
                .addScrollableContent(choices.getView())
                .build();
        choices.setOnPicked(calendar -> {
            dialog.dismiss();
            onPicked.accept(calendar);
        });
        dialog.show();
    }

    /**
     * Sets a button without the accent color, as closing the dialog is what the user most likely wants.
     */
    private static CustomDialog.Builder setUnsureButton(CustomDialog.Builder builder, String text, Runnable onClick) {
        return builder.setCancelButton(text, onClick);
    }

    private static LinearLayout createContent(Context context, @Nullable String note) {
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        if (note != null) {
            TextView noteView = CustomDialog.createSecondaryText(context, note, 14);
            LinearLayout.LayoutParams params = fullWidth(0);
            params.bottomMargin = Dim.dp16;
            content.addView(noteView, params);
        }
        return content;
    }

    private static LinearLayout createCard(Context context) {
        LinearLayout card = new LinearLayout(context);
        card.setGravity(Gravity.CENTER_VERTICAL);
        CustomDialog.styleCard(card);
        return card;
    }

    private static void addCard(LinearLayout content, View card) {
        content.addView(card, fullWidth(Dim.dp16));
    }

    /**
     * Adds the date as a calendar page, beside the title, a detail and the time.
     */
    private static void addHeader(LinearLayout content, String title, String detail, long startMillis) {
        Context context = content.getContext();
        LinearLayout header = new LinearLayout(context);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(createDatePage(context, startMillis),
                new LinearLayout.LayoutParams(Dim.dp(64), Dim.dp(68)));

        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(toTwoLines(CustomDialog.createBoldText(context, title, 16)));
        texts.addView(CustomDialog.toSingleLine(CustomDialog.createSecondaryText(context, detail, 14)),
                fullWidth(Dim.dp2));
        texts.addView(CustomDialog.createText(context, formatTime(context, startMillis), 14),
                fullWidth(Dim.dp4));

        LinearLayout.LayoutParams textParams = fillWidth();
        textParams.setMarginStart(Dim.dp16);
        header.addView(texts, textParams);
        content.addView(header, fullWidth(0));
    }

    private static View createDatePage(Context context, long millis) {
        LinearLayout page = createCard(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setPadding(0, 0, 0, 0);
        // The time beside it has the date too.
        page.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        TextView month = CustomDialog.createBoldText(context,
                DateFormat.format("MMM", millis).toString().toUpperCase(Locale.getDefault()), 12);
        month.setTextColor(Utils.isDarkModeEnabled() ? MONTH_COLOR_DARK : MONTH_COLOR_LIGHT);
        month.setGravity(Gravity.CENTER);
        page.addView(month);

        TextView day = CustomDialog.createBoldText(context, DateFormat.format("d", millis), 24);
        day.setIncludeFontPadding(false);
        day.setGravity(Gravity.CENTER);
        page.addView(day);
        return page;
    }

    /**
     * @return The day and the time, with the day as a word if it is today or tomorrow.
     */
    private static String formatTime(Context context, long startMillis) {
        final boolean isNear = DateUtils.isToday(startMillis)
                || DateUtils.isToday(startMillis - DateUtils.DAY_IN_MILLIS);
        CharSequence day = isNear
                ? DateUtils.getRelativeTimeSpanString(startMillis, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS)
                : DateUtils.formatDateTime(context, startMillis,
                DateUtils.FORMAT_SHOW_WEEKDAY | DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_ALL);
        return day + " \u00B7 " + DateUtils.formatDateTime(context, startMillis, DateUtils.FORMAT_SHOW_TIME);
    }

    private static LinearLayout createCalendarCard(Context context, CalendarInfo calendar, boolean canChange) {
        LinearLayout card = createCard(context);
        card.setMinimumHeight(Dim.dp48);
        card.addView(CustomDialog.createText(context, getCalendarLabel(calendar), 16), fillWidth());
        if (canChange) {
            TextView change = CustomDialog.createSecondaryText(
                    context, str("morphe_live_stream_calendar_change"), 14);
            change.setPadding(Dim.dp12, 0, 0, 0);
            card.addView(change);
            card.setForeground(context.getDrawable(ThemeUtils.getThemeResourceId(
                    context, android.R.attr.selectableItemBackground)));
        }
        return card;
    }

    /**
     * @return The name of the calendar after a dot in its color, above its account.
     */
    private static CharSequence getCalendarLabel(CalendarInfo calendar) {
        Drawable dot = CustomDialog.createCircleBackground(calendar.color() | 0xFF000000);
        dot.setBounds(0, 0, Dim.dp12, Dim.dp12);
        SpannableStringBuilder label = new SpannableStringBuilder()
                .append(" ", new ImageSpan(dot, ImageSpan.ALIGN_BASELINE), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                .append("  ").append(calendar.name());

        String account = calendar.account();
        if (!TextUtils.isEmpty(account) && !account.equals(calendar.name())) {
            label.append("\n");
            final int start = label.length();
            label.append(account);
            for (Object span : new Object[]{
                    new RelativeSizeSpan(0.75f),
                    new ForegroundColorSpan(ThemeUtils.getDialogSecondaryTextColor()),
                    // Below the name, and not below the dot.
                    new LeadingMarginSpan.Standard(Dim.dp20)
            }) {
                label.setSpan(span, start, label.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return label;
    }

    private static LinearLayout createAccessCard(Context context, Runnable onAllow) {
        LinearLayout card = createCard(context);
        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(CustomDialog.createBoldText(context, str("morphe_live_stream_calendar_access_title"), 14));
        texts.addView(CustomDialog.createSecondaryText(
                context, str("morphe_live_stream_calendar_access_message"), 12), fullWidth(Dim.dp2));
        card.addView(texts, fillWidth());

        Button allow = CustomDialog.createAccentButton(
                context, str("morphe_live_stream_calendar_access_allow"), onAllow);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) allow.getLayoutParams();
        params.setMarginStart(Dim.dp12);
        card.addView(allow);
        return card;
    }

    /**
     * Adds a card with the title and the time the event should have, where they are not the same.
     */
    private static void addDifferences(LinearLayout content, CalendarEvent.Details event,
                                       CalendarEvent.Details expected, boolean isEdited) {
        Context context = content.getContext();
        LinearLayout card = createCard(context);
        card.setOrientation(LinearLayout.VERTICAL);

        if (!event.title().equals(expected.title())) {
            addDifference(card, str(isEdited
                    ? "morphe_live_stream_calendar_original_title"
                    : "morphe_live_stream_calendar_stream_title"), expected.title());
        }
        if (event.startMillis() != expected.startMillis()) {
            addDifference(card, str(isEdited
                    ? "morphe_live_stream_calendar_original_time"
                    : "morphe_live_stream_calendar_stream_time"), formatTime(context, expected.startMillis()));
        }
        if (card.getChildCount() > 0) {
            addCard(content, card);
        }
    }

    private static void addDifference(LinearLayout card, String label, String value) {
        Context context = card.getContext();
        card.addView(CustomDialog.createSecondaryText(context, label, 12),
                fullWidth(card.getChildCount() == 0 ? 0 : Dim.dp8));
        card.addView(toTwoLines(CustomDialog.createText(context, value, 14)), fullWidth(Dim.dp2));
    }

    private static TextView toTwoLines(TextView view) {
        view.setMaxLines(2);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    private static LinearLayout.LayoutParams fullWidth(int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMargin;
        return params;
    }

    /**
     * Takes the width left by the views beside it.
     */
    private static LinearLayout.LayoutParams fillWidth() {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
    }
}
