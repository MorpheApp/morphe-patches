/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Layout follows the channel whitelist dialog. The idea of a taste screen with a persona and a radar
 * chart is inspired by Flow (https://github.com/Flow-Tube/Flow), no Flow code is used.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;

/**
 * Shows numbers about how the user watches: a persona, a radar chart of the profile against the current
 * time of the week, length preference, activity by time of the week and the raw counts.
 */
@SuppressWarnings("unused")
public final class LocalLearningTasteDialog {

    private static final float LABEL_ALPHA = 0.7f;
    private static final float HINT_ALPHA = 0.55f;

    private static final String[] AXIS_KEYS = {"depth", "finishing", "long_form", "variety", "picky"};
    private static final String[] LENGTH_KEYS = {"under_5", "5_15", "15_30", "30_60", "over_60"};

    public static void show(Context context) {
        try {
            Utils.verifyOnMainThread();

            SheetBottomDialog.DraggableLinearLayout mainLayout =
                    SheetBottomDialog.createMainLayout(context, null);
            mainLayout.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);

            TextView titleView = text(context, str("morphe_local_learning_taste_title"), 18, 1f, true);
            titleView.setGravity(Gravity.CENTER_HORIZONTAL);
            addTo(mainLayout, titleView, Dim.dp8, Dim.dp16);

            ScrollView scrollView = new ScrollView(context);
            scrollView.setVerticalScrollBarEnabled(false);
            scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.pctHeight(70)));
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            scrollView.addView(content);
            mainLayout.addView(scrollView);

            buildContent(context, content, LocalLearning.getTaste());

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, mainLayout, 300);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
        }
    }

    private static void buildContent(Context context, LinearLayout c, TasteProfile.Snapshot s) {
        // Persona and maturity.
        final String persona = s.persona.name().toLowerCase(Locale.ROOT);
        addTo(c, text(context, str("morphe_local_learning_persona_" + persona + "_title"), 20, 1f, true),
                Dim.dp4, Dim.dp4);
        addTo(c, text(context, str("morphe_local_learning_persona_" + persona + "_summary"), 14, LABEL_ALPHA, false),
                0, Dim.dp12);
        addTo(c, twoColumns(context, str("morphe_local_learning_taste_maturity"), percent(s.maturity), 13),
                0, Dim.dp4);
        addTo(c, bar(context, s.maturity, -1), 0, Dim.dp8);
        if (s.videos < TasteProfile.PERSONA_MIN_VIDEOS) {
            addTo(c, text(context, str("morphe_local_learning_taste_maturity_hint"), 12, HINT_ALPHA, false),
                    0, Dim.dp8);
        }

        // Radar chart.
        addTo(c, section(context, str("morphe_local_learning_taste_shape")), Dim.dp16, Dim.dp8);
        final String[] axisNames = new String[TasteProfile.AXES];
        for (int i = 0; i < axisNames.length; i++) {
            axisNames[i] = str("morphe_local_learning_axis_" + AXIS_KEYS[i]);
        }
        TasteRadarView radar = new TasteRadarView(context, axisNames);
        radar.setData(s.profileAxes, s.nowAxes);
        c.addView(radar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(260)));
        TextView legend = text(context, str(s.nowAxes != null
                ? "morphe_local_learning_taste_legend_now"
                : "morphe_local_learning_taste_legend"), 12, LABEL_ALPHA, false);
        legend.setGravity(Gravity.CENTER_HORIZONTAL);
        addTo(c, legend, Dim.dp4, Dim.dp4);
        TextView note = text(context, str(s.nowAxes != null
                ? "morphe_local_learning_taste_now_note"
                : "morphe_local_learning_taste_now_missing"), 12, HINT_ALPHA, false);
        note.setGravity(Gravity.CENTER_HORIZONTAL);
        addTo(c, note, 0, Dim.dp8);

        // One row for each axis.
        for (int i = 0; i < TasteProfile.AXES; i++) {
            addTo(c, twoColumns(context, axisNames[i], percent(s.profileAxes[i]), 14), Dim.dp8, 0);
            addTo(c, text(context, str("morphe_local_learning_axis_" + AXIS_KEYS[i] + "_summary"),
                    12, HINT_ALPHA, false), 0, Dim.dp4);
            addTo(c, bar(context, s.profileAxes[i], s.nowAxes != null ? s.nowAxes[i] : -1), 0, Dim.dp2);
            if (s.nowAxes != null) {
                addTo(c, text(context, str("morphe_local_learning_taste_now", percent(s.nowAxes[i])),
                        12, HINT_ALPHA, false), 0, Dim.dp4);
            }
        }

        // Length of the videos that were watched.
        addTo(c, section(context, str("morphe_local_learning_taste_length")), Dim.dp16, Dim.dp8);
        addTo(c, text(context, str("morphe_local_learning_taste_length_summary"), 12, HINT_ALPHA, false),
                0, Dim.dp8);
        for (int i = 0; i < WatchTally.LENGTH_CLASSES; i++) {
            addTo(c, twoColumns(context, str("morphe_local_learning_length_" + LENGTH_KEYS[i]),
                    percent(s.lengthShare[i]), 14), Dim.dp4, 0);
            addTo(c, bar(context, s.lengthShare[i], s.lengthShareNow != null ? s.lengthShareNow[i] : -1),
                    0, Dim.dp4);
        }

        // Activity by time of the week.
        addTo(c, section(context, str("morphe_local_learning_taste_when")), Dim.dp16, Dim.dp8);
        long most = 1;
        for (long v : s.videosByBucket) most = Math.max(most, v);
        for (int i = 0; i < s.videosByBucket.length; i++) {
            final boolean current = i == s.currentBucket;
            LinearLayout row = twoColumns(context, str("morphe_local_learning_bucket_" + i),
                    String.valueOf(s.videosByBucket[i]), 14);
            if (current) boldAll(row);
            addTo(c, row, Dim.dp4, 0);
            addTo(c, bar(context, (double) s.videosByBucket[i] / most, -1), 0, Dim.dp4);
        }

        // Raw counts.
        addTo(c, section(context, str("morphe_local_learning_taste_numbers")), Dim.dp16, Dim.dp8);
        final long minutes = s.watchedMs / 60_000L;
        addNumber(context, c, "morphe_local_learning_number_videos", String.valueOf(s.videos));
        addNumber(context, c, "morphe_local_learning_number_time",
                str("morphe_local_learning_number_time_format", minutes / 60, minutes % 60));
        addNumber(context, c, "morphe_local_learning_number_average", percent(s.averageWatched));
        addNumber(context, c, "morphe_local_learning_number_finished", percent(s.finishedRate));
        addNumber(context, c, "morphe_local_learning_number_skipped", percent(s.skippedRate));
        addNumber(context, c, "morphe_local_learning_number_words", String.valueOf(s.words));
        addNumber(context, c, "morphe_local_learning_number_channels", String.valueOf(s.channels));
        addNumber(context, c, "morphe_local_learning_number_titles", String.valueOf(s.titlesSeen));
        addNumber(context, c, "morphe_local_learning_number_blocked", String.valueOf(s.blockedChannels));

        addTo(c, text(context, str("morphe_local_learning_taste_footer"), 12, HINT_ALPHA, false),
                Dim.dp16, Dim.dp8);
    }

    private static void addNumber(Context context, LinearLayout c, String key, String value) {
        addTo(c, twoColumns(context, str(key), value, 14), Dim.dp4, Dim.dp4);
    }

    private static String percent(double fraction) {
        return String.format(Locale.ROOT, "%d%%", Math.round(fraction * 100));
    }

    private static TextView section(Context context, String title) {
        return text(context, title, 13, LABEL_ALPHA, true);
    }

    private static TasteBarView bar(Context context, double value, double marker) {
        TasteBarView bar = new TasteBarView(context);
        bar.setValues(value, marker);
        bar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(12)));
        return bar;
    }

    /**
     * A line with a label on the left and a value on the right.
     */
    private static LinearLayout twoColumns(Context context, String left, String right, int size) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView label = text(context, left, size, 1f, false);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = text(context, right, size, LABEL_ALPHA, false);
        value.setGravity(Gravity.END);
        row.addView(label);
        row.addView(value);
        return row;
    }

    private static void boldAll(LinearLayout row) {
        for (int i = 0; i < row.getChildCount(); i++) {
            ((TextView) row.getChildAt(i)).setTypeface(Typeface.DEFAULT_BOLD);
        }
    }

    private static TextView text(Context context, String text, int size, float alpha, boolean bold) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(ThemeUtils.getAppForegroundColor());
        view.setAlpha(alpha);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        return view;
    }

    private static void addTo(LinearLayout parent, View view, int topMargin, int bottomMargin) {
        final ViewGroup.LayoutParams existing = view.getLayoutParams();
        final int height = existing != null && existing.height > 0
                ? existing.height : LinearLayout.LayoutParams.WRAP_CONTENT;
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, height);
        params.topMargin = topMargin;
        params.bottomMargin = bottomMargin;
        parent.addView(view, params);
    }

    private LocalLearningTasteDialog() {
    }
}
