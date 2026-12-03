/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Layout follows the channel whitelist dialog. The idea of showing the user what an on-device
 * profile learned is inspired by Flow (https://github.com/Flow-Tube/Flow), no Flow code is used.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.learning;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.VideoInformation;

/**
 * Shows what Local learning learned, and lets the user take back a word or a channel,
 * block a channel, or unblock one.
 */
@SuppressWarnings("unused")
public final class LocalLearningDialog {

    private static final int ITEMS_PER_SECTION = 12;
    private static final float LABEL_ALPHA = 0.7f;
    private static final float EMPTY_LABEL_ALPHA = 0.5f;

    public static void show(Context context) {
        try {
            Utils.verifyOnMainThread();

            SheetBottomDialog.DraggableLinearLayout mainLayout =
                    SheetBottomDialog.createMainLayout(context, null);
            mainLayout.setPadding(Dim.dp16, 0, Dim.dp16, Dim.dp16);

            TextView titleView = createLabel(context, str("morphe_local_learning_learned_title"),
                    18, 1f, Dim.dp8, Dim.dp16);
            titleView.setTypeface(Typeface.DEFAULT_BOLD);
            titleView.setGravity(Gravity.CENTER_HORIZONTAL);
            mainLayout.addView(titleView);

            ScrollView scrollView = new ScrollView(context);
            scrollView.setVerticalScrollBarEnabled(false);
            scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
            scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Dim.pctHeight(60)));
            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            scrollView.addView(content);
            mainLayout.addView(scrollView);

            buildContent(context, content);

            SheetBottomDialog.SlideDialog dialog =
                    SheetBottomDialog.createSlideDialog(context, mainLayout, 300);
            dialog.show();
        } catch (Exception ex) {
            Logger.printException(() -> "show failure", ex);
        }
    }

    private static void buildContent(Context context, LinearLayout container) {
        container.removeAllViews();

        final List<String> blocked = LocalLearning.getBlockedChannels();

        // The channel of the video that was played last, so a channel can be blocked without first learning it.
        final String current = VideoInformation.getChannelName();
        if (current != null && !current.trim().isEmpty()
                && !blocked.contains(LearningEngine.cleanKey(current))) {
            container.addView(createLabel(context, str("morphe_local_learning_learned_current"),
                    13, LABEL_ALPHA, Dim.dp8, Dim.dp8));
            container.addView(createRow(context, current,
                    str("morphe_local_learning_block"), () -> {
                        LocalLearning.blockChannel(current);
                        Utils.showSnackbarShort(str("morphe_local_learning_channel_blocked"));
                        buildContent(context, container);
                    }, null, null));
        }

        addSection(context, container, str("morphe_local_learning_learned_skipped"),
                LocalLearning.getLearned(true, ITEMS_PER_SECTION));
        addSection(context, container, str("morphe_local_learning_learned_liked"),
                LocalLearning.getLearned(false, ITEMS_PER_SECTION));

        container.addView(createLabel(context, str("morphe_local_learning_learned_blocked"),
                13, LABEL_ALPHA, Dim.dp8, Dim.dp8));
        if (blocked.isEmpty()) {
            addEmpty(context, container, str("morphe_local_learning_learned_blocked_empty"));
        }
        for (String name : blocked) {
            container.addView(createRow(context, name,
                    str("morphe_settings_remove"), () -> {
                        LocalLearning.unblockChannel(name);
                        buildContent(context, container);
                    }, null, null));
        }
    }

    private static void addSection(Context context, LinearLayout container, String header,
                                   List<LearningEngine.Learned> items) {
        container.addView(createLabel(context, header, 13, LABEL_ALPHA, Dim.dp8, Dim.dp8));
        if (items.isEmpty()) {
            addEmpty(context, container, str("morphe_local_learning_learned_empty"));
            return;
        }
        for (LearningEngine.Learned item : items) {
            final String text = String.format(Locale.ROOT, "%s%s  %+.1f",
                    item.isChannel ? "\u25B6 " : "", item.label, item.weight);
            container.addView(createRow(context, text,
                    str("morphe_local_learning_forget"), () -> {
                        LocalLearning.forget(item.key);
                        buildContent(context, container);
                    },
                    item.isChannel ? str("morphe_local_learning_block") : null,
                    item.isChannel ? () -> {
                        LocalLearning.blockChannel(item.label);
                        Utils.showSnackbarShort(str("morphe_local_learning_channel_blocked"));
                        buildContent(context, container);
                    } : null));
        }
    }

    private static void addEmpty(Context context, LinearLayout container, String text) {
        TextView emptyView = createLabel(context, text, 14, EMPTY_LABEL_ALPHA, Dim.dp4, Dim.dp8);
        emptyView.setGravity(Gravity.CENTER_HORIZONTAL);
        container.addView(emptyView);
    }

    /**
     * A row with a name and one button, or two when a second button is given.
     */
    private static LinearLayout createRow(Context context, String displayName,
                                          String buttonText, Runnable onButtonClick,
                                          String secondButtonText, Runnable onSecondButtonClick) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = Dim.dp8;
        row.setLayoutParams(rowParams);

        TextView nameText = new TextView(context);
        nameText.setText(displayName);
        nameText.setTextSize(14);
        nameText.setTextColor(ThemeUtils.getAppForegroundColor());
        nameText.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        nameText.setEllipsize(TextUtils.TruncateAt.END);
        nameText.setSingleLine(true);
        row.addView(nameText);

        row.addView(createButton(context, buttonText, onButtonClick, false));
        if (secondButtonText != null && onSecondButtonClick != null) {
            row.addView(createButton(context, secondButtonText, onSecondButtonClick, true));
        }
        return row;
    }

    private static Button createButton(Context context, String text, Runnable onClick, boolean primary) {
        Button button = primary
                ? CustomDialog.createAccentButton(context, text, onClick)
                : CustomDialog.createButton(context, text, onClick);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Dim.dp36);
        params.leftMargin = Dim.dp8;
        button.setLayoutParams(params);
        return button;
    }

    private static TextView createLabel(Context context, String text, int textSize,
                                        float alpha, int topMargin, int bottomMargin) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(textSize);
        label.setTextColor(ThemeUtils.getAppForegroundColor());
        label.setAlpha(alpha);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = topMargin;
        params.bottomMargin = bottomMargin;
        label.setLayoutParams(params);
        return label;
    }

    private LocalLearningDialog() {
    }
}
