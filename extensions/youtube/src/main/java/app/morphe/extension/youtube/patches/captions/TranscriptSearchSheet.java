/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6567
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.misc.MediaTime;
import app.morphe.extension.shared.settings.preference.CustomDialogListPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;
import app.morphe.extension.youtube.patches.ChaptersHookPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Precision;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.SearchHit;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Snippet;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchLoader.Transcript;
import app.morphe.extension.youtube.shared.PipDismissHelper;

/**
 * Sheet with the search field, the language and the matches, or all transcript lines while the
 * search field is empty.
 */
final class TranscriptSearchSheet {

    private static final int QUERY_DELAY_MILLISECONDS = 120;
    private static final int KEYBOARD_DELAY_MILLISECONDS = 120;
    private static final int LIST_HEIGHT_PERCENT = 44;
    private static final int LANGUAGE_MAX_WIDTH_DP = 180;
    private static final int SNIPPET_CONTEXT_CHARS = 52;

    /**
     * A line is current slightly before it is spoken.
     */
    private static final int CURRENT_LINE_TOLERANCE_MILLISECONDS = 250;

    private final Activity activity;
    private final SheetBottomDialog.SlideDialog dialog;
    private final EditText searchBar;
    private final TextView languageButton;
    private final TextView countView;
    private final TextView truncatedView;
    private final ProgressBar loadingView;
    private final TextView messageView;
    private final ListView listView;
    private final HitAdapter adapter = new HitAdapter();
    private final Runnable searchRunnable = this::search;

    /**
     * Query of the shown matches.
     */
    private String query;

    /**
     * If the user scrolled, so the list does not jump back to the selected row.
     */
    private boolean userScrolled;

    TranscriptSearchSheet(Activity activity, String query) {
        this.activity = activity;
        this.query = query;

        LinearLayout mainLayout = SheetBottomDialog.createMainLayout(activity);
        mainLayout.setPadding(Dim.dp12, 0, Dim.dp12, Dim.dp12);

        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(Dim.dp4, Dim.dp10, Dim.dp4, Dim.dp8);
        titleRow.addView(CustomDialog.toSingleLine(CustomDialog.createBoldText(
                        activity, str("morphe_transcript_search_menu_title"), 16)),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        languageButton = CustomDialog.toSingleLine(CustomDialog.createText(activity, "", 12));
        CustomDialog.setButtonColors(languageButton, false);
        languageButton.setMaxWidth(Dim.dp(LANGUAGE_MAX_WIDTH_DP));
        languageButton.setPadding(Dim.dp10, Dim.dp6, Dim.dp10, Dim.dp6);
        languageButton.setCompoundDrawablePadding(Dim.dp4);
        languageButton.setVisibility(View.GONE);
        titleRow.addView(languageButton);
        mainLayout.addView(titleRow);

        searchBar = CustomDialog.createSearchBar(activity, str("morphe_transcript_search_hint"), this::onTextChanged);
        searchBar.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchBar.setText(query);
        searchBar.setSelection(query.length());
        searchBar.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId != EditorInfo.IME_ACTION_SEARCH
                    && (event == null || event.getKeyCode() != KeyEvent.KEYCODE_ENTER)) {
                return false;
            }
            if (event == null || event.getAction() == KeyEvent.ACTION_DOWN) {
                view.removeCallbacks(searchRunnable);
                if (!searchBar.getText().toString().equals(query)) search();
                hideKeyboard();
                if (TranscriptSearchPatch.seekToActiveHit()) dismiss();
            }
            return true;
        });
        mainLayout.addView(searchBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        countView = CustomDialog.createSecondaryText(activity, "", 12);
        countView.setPadding(Dim.dp6, Dim.dp6, Dim.dp6, Dim.dp4);
        mainLayout.addView(countView);

        truncatedView = CustomDialog.createText(activity, "", 12);
        truncatedView.setPadding(Dim.dp6, 0, Dim.dp6, Dim.dp4);
        truncatedView.setVisibility(View.GONE);
        mainLayout.addView(truncatedView);

        // The height is fixed, so the sheet does not move while typing.
        FrameLayout content = new FrameLayout(activity);
        mainLayout.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.pctHeight(LIST_HEIGHT_PERCENT)));

        loadingView = new ProgressBar(activity);
        loadingView.setIndeterminateTintList(ColorStateList.valueOf(ThemeUtils.getDialogTextColor()));
        content.addView(loadingView, new FrameLayout.LayoutParams(Dim.dp36, Dim.dp36, Gravity.CENTER));

        messageView = CustomDialog.createEmptyText(activity, "");
        content.addView(messageView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        listView = createListView();
        content.addView(listView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        dialog = SheetBottomDialog.createSlideDialog(activity, mainLayout);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                    | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        }
        PipDismissHelper.dismissOnPip(dialog, () -> {
            searchBar.removeCallbacks(searchRunnable);
            TranscriptSearchPatch.onSheetDismissed(this);
        });
    }

    private ListView createListView() {
        ListView view = new ListView(activity);
        view.setDivider(null);
        view.setAdapter(adapter);
        view.setOnItemClickListener((parent, row, position, id) -> {
            SearchHit hit = adapter.getItem(position);
            if (hit.isBrowseLine()) {
                VideoInformation.seekTo(hit.seekTargetMs());
            } else {
                TranscriptSearchPatch.seekToHit(position);
            }
            hideKeyboard();
            dismiss();
        });
        view.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView list, int scrollState) {
                if (scrollState == SCROLL_STATE_TOUCH_SCROLL) {
                    userScrolled = true;
                    hideKeyboard();
                }
            }

            @Override
            public void onScroll(AbsListView list, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
            }
        });
        // The keyboard changes the height.
        view.addOnLayoutChangeListener((list, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (!userScrolled && bottom - top != oldBottom - oldTop) scrollToSelectedRow();
        });
        return view;
    }

    void show() {
        dialog.show();
        if (query.isEmpty()) {
            searchBar.postDelayed(() -> {
                if (dialog.isShowing() && searchBar.requestFocus()) {
                    getInputMethodManager().showSoftInput(searchBar, InputMethodManager.SHOW_IMPLICIT);
                }
            }, KEYBOARD_DELAY_MILLISECONDS);
        }
    }

    private void dismiss() {
        // A search during the closing animation would change the selected match.
        searchBar.removeCallbacks(searchRunnable);
        dialog.dismiss();
    }

    void dismissImmediately() {
        dialog.dismissImmediately();
    }

    private void hideKeyboard() {
        getInputMethodManager().hideSoftInputFromWindow(searchBar.getWindowToken(), 0);
    }

    private InputMethodManager getInputMethodManager() {
        return (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    private void onTextChanged(String text) {
        searchBar.removeCallbacks(searchRunnable);
        if (text.equals(query)) return;
        if (text.isEmpty()) {
            search();
        } else {
            searchBar.postDelayed(searchRunnable, QUERY_DELAY_MILLISECONDS);
        }
    }

    private void search() {
        query = searchBar.getText().toString();
        TranscriptSearchPatch.search(query, false);
    }

    void showLoading() {
        showContent(loadingView);
    }

    void showMessage(String message) {
        messageView.setText(message);
        showContent(messageView);
    }

    private void showContent(View content) {
        loadingView.setVisibility(content == loadingView ? View.VISIBLE : View.GONE);
        messageView.setVisibility(content == messageView ? View.VISIBLE : View.GONE);
        final int listVisibility = content == listView ? View.VISIBLE : View.GONE;
        listView.setVisibility(listVisibility);
        countView.setVisibility(listVisibility);
    }

    /**
     * @param hits Matches of the query.
     */
    void showTranscript(Transcript transcript, String query, List<SearchHit> hits, int activeHitIndex) {
        TranscriptSearchIndex index = transcript.index();
        updateLanguageButton(transcript);
        truncatedView.setVisibility(index.isTruncated() ? View.VISIBLE : View.GONE);
        if (index.isTruncated()) {
            truncatedView.setText(str("morphe_transcript_search_truncated", String.valueOf(index.truncatedMinutes())));
        }

        if (index.isEmpty()) {
            showMessage(str("morphe_transcript_search_no_transcript"));
        } else if (query.trim().isEmpty()) {
            List<SearchHit> lines = index.allLines();
            showRows(index, lines, TranscriptSearchIndex.indexAtTime(lines,
                            VideoInformation.getVideoTime() + CURRENT_LINE_TOLERANCE_MILLISECONDS),
                    "morphe_transcript_search_line_one", "morphe_transcript_search_line_many");
        } else if (hits.isEmpty()) {
            showMessage(str("morphe_transcript_search_no_matches"));
        } else {
            showRows(index, hits, activeHitIndex,
                    "morphe_transcript_search_match_one", "morphe_transcript_search_match_many");
        }
    }

    private void showRows(TranscriptSearchIndex index, List<SearchHit> rows, int selectedRow,
                          String countOne, String countMany) {
        countView.setText(rows.size() == 1 ? str(countOne) : str(countMany, String.valueOf(rows.size())));
        adapter.setRows(index, rows, selectedRow);
        showContent(listView);
        userScrolled = false;
        scrollToSelectedRow();
    }

    private void scrollToSelectedRow() {
        listView.post(() -> listView.setSelectionFromTop(adapter.selectedRow, Dim.dp32));
    }

    private void updateLanguageButton(Transcript transcript) {
        List<TranscriptExportSource> sources = transcript.sources();
        final boolean hasChoice = sources.size() > 1;
        Drawable icon = null;
        if (hasChoice) {
            icon = TranscriptSearchBarView.createIcon(TranscriptSearchBarView.ICON_EXPAND,
                    ThemeUtils.getCancelOrNeutralButtonTextColor());
            icon.setBounds(0, 0, Dim.dp12, Dim.dp12);
        }
        languageButton.setText(transcript.source().label());
        languageButton.setCompoundDrawablesRelative(null, null, icon, null);
        languageButton.setOnClickListener(view -> showLanguages(sources));
        languageButton.setClickable(hasChoice);
        languageButton.setVisibility(View.VISIBLE);
    }

    private void showLanguages(List<TranscriptExportSource> sources) {
        String[] labels = new String[sources.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = sources.get(i).label();
        CustomDialogListPreference.createActionListDialog(
                activity,
                str("morphe_copy_transcript_language_title"),
                labels,
                index -> TranscriptSearchPatch.loadTranscript(labels[index])
        ).show();
    }

    /**
     * Appends the text with its matches in bold.
     *
     * @param backgroundColor Color behind the matches, or transparent.
     */
    static void appendSnippet(SpannableStringBuilder text, Snippet snippet, int color, int backgroundColor) {
        final int offset = text.length();
        text.append(snippet.text());
        for (int i = 0, count = snippet.spanCount(); i < count; i++) {
            final int start = offset + snippet.highlightStarts()[i];
            final int end = offset + snippet.highlightEnds()[i];
            text.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (backgroundColor != Color.TRANSPARENT) {
                text.setSpan(new BackgroundColorSpan(backgroundColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    private record RowViews(LinearLayout row, GradientDrawable background, TextView time,
                            GradientDrawable timeBackground, TextView details, TextView text) {
    }

    private final class HitAdapter extends BaseAdapter {
        private static final int COLOR_SELECTED = 0xFF00C853;
        private static final int SELECTED_BACKGROUND_ALPHA = 0x22;
        private static final int SELECTED_BORDER_ALPHA = 0x99;
        private static final int TIME_BACKGROUND_ALPHA = 0x14;

        private final int textColor = ThemeUtils.getDialogTextColor();
        private final int matchColor = Utils.isDarkModeEnabled() ? 0xFFFFE082 : textColor;
        private final int matchBackgroundColor = Utils.isDarkModeEnabled() ? 0x45FFB300 : 0x4DFFC107;

        @Nullable
        private TranscriptSearchIndex index;
        private List<SearchHit> rows = List.of();
        private int selectedRow;

        void setRows(TranscriptSearchIndex index, List<SearchHit> rows, int selectedRow) {
            this.index = index;
            this.rows = rows;
            this.selectedRow = selectedRow;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public SearchHit getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, @Nullable View convertView, ViewGroup parent) {
            RowViews views = convertView == null ? createRow() : (RowViews) convertView.getTag();
            SearchHit hit = rows.get(position);

            final boolean selected = position == selectedRow;
            final int selectedBackground = Utils.withAlpha(COLOR_SELECTED, SELECTED_BACKGROUND_ALPHA);
            views.background.setColor(selected ? selectedBackground : Color.TRANSPARENT);
            views.background.setStroke(selected ? Dim.dp1 : 0, Utils.withAlpha(COLOR_SELECTED, SELECTED_BORDER_ALPHA));
            views.time.setText((selected ? "\u25B6\uFE0E " : "") + MediaTime.format(hit.timeMs()));
            views.time.setTextColor(selected ? COLOR_SELECTED : textColor);
            views.timeBackground.setColor(selected
                    ? selectedBackground
                    : Utils.withAlpha(textColor, TIME_BACKGROUND_ALPHA));

            StringBuilder details = new StringBuilder();
            CharSequence chapter = ChaptersHookPatch.getChapterTitleAtTime(hit.timeMs());
            if (chapter != null) details.append(chapter);
            if (hit.isBrowseLine()) {
                views.text.setText(index.lineText(hit));
            } else {
                if (chapter != null) details.append("  ·  ");
                if (hit.occurrenceCount() > 1) {
                    details.append('×').append(hit.occurrenceCount()).append("  ·  ");
                }
                details.append(str(hit.precision() == Precision.WORD_TIME
                        ? "morphe_transcript_search_precision_word"
                        : "morphe_transcript_search_precision_line"));

                SpannableStringBuilder text = new SpannableStringBuilder();
                appendSnippet(text, index.buildSnippet(hit, SNIPPET_CONTEXT_CHARS), matchColor, matchBackgroundColor);
                views.text.setText(text);
            }
            views.details.setText(details);
            return views.row;
        }

        private RowViews createRow() {
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(Dim.dp10, Dim.dp8, Dim.dp10, Dim.dp8);
            GradientDrawable background = new GradientDrawable();
            background.setCornerRadius(Dim.dp10);
            row.setBackground(background);

            LinearLayout header = new LinearLayout(activity);
            header.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(header);

            TextView time = CustomDialog.createText(activity, "", 12);
            time.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            time.setPadding(Dim.dp6, Dim.dp2, Dim.dp6, Dim.dp2);
            GradientDrawable timeBackground = new GradientDrawable();
            timeBackground.setCornerRadius(Dim.dp6);
            time.setBackground(timeBackground);
            header.addView(time);

            TextView details = CustomDialog.toSingleLine(CustomDialog.createSecondaryText(activity, "", 12));
            details.setPaddingRelative(Dim.dp8, 0, 0, 0);
            header.addView(details);

            TextView text = CustomDialog.createText(activity, "", 14);
            text.setMaxLines(2);
            text.setEllipsize(TextUtils.TruncateAt.END);
            text.setPadding(0, Dim.dp4, 0, 0);
            row.addView(text);

            RowViews views = new RowViews(row, background, time, timeBackground, details, text);
            row.setTag(views);
            return views;
        }
    }
}
