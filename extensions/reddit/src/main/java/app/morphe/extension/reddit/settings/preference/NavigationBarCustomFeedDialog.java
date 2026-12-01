/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5665
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Pair;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.reddit.patches.CustomFeedShortcut;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Picker dialog for choosing or pasting a custom feed for the navigation bar shortcut.
 */
final class NavigationBarCustomFeedDialog {

    private static final int MAX_VISIBLE_ROWS = 5;

    interface OnPickedListener {
        void onPicked(String path, String displayName);
    }

    private interface RowAction {
        void run(View rowView);
    }

    private NavigationBarCustomFeedDialog() {}

    static void show(Context context, @Nullable String currentChosenPath, OnPickedListener onPicked) {
        int textColor = ThemeUtils.getDialogTextColor();
        int selectableBgRes = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackground);
        int borderlessBgRes = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackgroundBorderless);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);

        List<CustomFeedShortcut.FeedEntry> feeds = CustomFeedShortcut.getKnownFeeds();

        TextView emptyView = new TextView(context);
        emptyView.setText(str("morphe_navigation_bar_shortcut_custom_feed_empty"));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        emptyView.setTextColor(textColor);
        emptyView.setAlpha(0.7f);
        emptyView.setPadding(0, 0, 0, Dim.dp12);
        emptyView.setVisibility(feeds.isEmpty() ? View.VISIBLE : View.GONE);
        container.addView(emptyView);

        LinearLayout listLayout = new LinearLayout(context);
        listLayout.setOrientation(LinearLayout.VERTICAL);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scrollView.addView(listLayout);

        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                feeds.size() > MAX_VISIBLE_ROWS
                        ? Dim.dp(280)
                        : ViewGroup.LayoutParams.WRAP_CONTENT);
        scrollParams.bottomMargin = Dim.dp8;
        scrollView.setVisibility(feeds.isEmpty() ? View.GONE : View.VISIBLE);
        container.addView(scrollView, scrollParams);

        EditText input = CustomDialog.createEditText(context);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        input.setHint(str("morphe_navigation_bar_shortcut_custom_feed_hint"));
        container.addView(input);

        Dialog[] dialogRef = new Dialog[1];
        String forgetDesc = str("morphe_navigation_bar_shortcut_custom_feed_forget");

        for (CustomFeedShortcut.FeedEntry entry : feeds) {
            boolean isChosen = currentChosenPath != null && currentChosenPath.equalsIgnoreCase(entry.path);
            LinearLayout row = buildFeedRow(
                    context,
                    entry,
                    isChosen,
                    textColor,
                    selectableBgRes,
                    borderlessBgRes,
                    forgetDesc,
                    () -> {
                        if (dialogRef[0] != null) {
                            dialogRef[0].dismiss();
                        }
                        onPicked.onPicked(entry.path, entry.displayName);
                    },
                    rowView -> {
                        CustomFeedShortcut.forgetFeed(entry.path);
                        listLayout.removeView(rowView);
                        int remaining = listLayout.getChildCount();
                        if (remaining == 0) {
                            scrollView.setVisibility(View.GONE);
                            emptyView.setVisibility(View.VISIBLE);
                        } else if (remaining <= MAX_VISIBLE_ROWS) {
                            scrollParams.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                            scrollView.setLayoutParams(scrollParams);
                        }
                    });
            listLayout.addView(row);
        }

        Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                context,
                str("morphe_navigation_bar_shortcut_custom_feed_editor"),
                null,
                null,
                null,
                () -> {
                    String raw = input.getText() != null ? input.getText().toString() : "";
                    String path = CustomFeedShortcut.normalizePath(raw);
                    if (path != null) {
                        onPicked.onPicked(path, CustomFeedShortcut.nameFromPath(path));
                    }
                },
                () -> {},
                null,
                null,
                false
        );
        dialogRef[0] = dialogPair.first;
        LinearLayout mainLayout = dialogPair.second;
        mainLayout.addView(container, mainLayout.getChildCount() - 1,
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        dialogPair.first.show();
    }

    private static LinearLayout buildFeedRow(
            Context context,
            CustomFeedShortcut.FeedEntry entry,
            boolean isChosen,
            int textColor,
            int selectableBgRes,
            int borderlessBgRes,
            String forgetDesc,
            Runnable onSelect,
            RowAction onForget) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp(52));
        row.setPaddingRelative(Dim.dp4, Dim.dp6, 0, Dim.dp6);
        if (selectableBgRes != 0) {
            row.setBackgroundResource(selectableBgRes);
        }

        LinearLayout textColumn = new LinearLayout(context);
        textColumn.setOrientation(LinearLayout.VERTICAL);

        TextView nameView = new TextView(context);
        nameView.setText(entry.displayName);
        nameView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        nameView.setTextColor(textColor);
        nameView.setSingleLine(true);
        nameView.setEllipsize(TextUtils.TruncateAt.END);
        textColumn.addView(nameView);

        TextView pathView = new TextView(context);
        pathView.setText(CustomFeedShortcut.formatShortPath(entry.path));
        pathView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pathView.setTextColor(textColor);
        pathView.setAlpha(0.7f);
        pathView.setSingleLine(true);
        pathView.setEllipsize(TextUtils.TruncateAt.END);
        textColumn.addView(pathView);

        row.addView(textColumn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.0f));

        if (isChosen) {
            TextView checkView = new TextView(context);
            checkView.setText("\u2713");
            checkView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            checkView.setTypeface(Typeface.DEFAULT_BOLD);
            checkView.setTextColor(textColor);
            checkView.setPaddingRelative(Dim.dp8, 0, Dim.dp4, 0);
            row.addView(checkView);
        }

        TextView forgetButton = new TextView(context);
        forgetButton.setText("\u00D7");
        forgetButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        forgetButton.setTextColor(textColor);
        forgetButton.setAlpha(0.7f);
        forgetButton.setGravity(Gravity.CENTER);
        forgetButton.setContentDescription(forgetDesc);
        forgetButton.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp40, Dim.dp40));
        if (borderlessBgRes != 0) {
            forgetButton.setBackgroundResource(borderlessBgRes);
        }
        forgetButton.setOnClickListener(v -> onForget.run(row));
        row.addView(forgetButton);

        row.setOnClickListener(v -> onSelect.run());
        return row;
    }
}
