/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.Context;
import android.graphics.Point;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.DragEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.text.Collator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.DragGrip;

/**
 * Picks any number of entries from a list. The entries picked when it opens are listed first and
 * stay in place as they are ticked, so the list never jumps under the finger. An ordered list
 * instead keeps the picked entries in a section of their own, dragged into the order they are used in.
 */
public final class MultiChoiceDialog {

    /**
     * @param searchTerms Other names the entry is found by, such as the English name of a language.
     */
    public record Choice(String value, CharSequence label, String searchTerms) {
        public Choice(String value, CharSequence label) {
            this(value, label, "");
        }

        /**
         * @param query Lower case text to look for.
         */
        boolean matches(String query) {
            return query.isEmpty()
                    || label.toString().toLowerCase(Locale.ROOT).contains(query)
                    || value.toLowerCase(Locale.ROOT).contains(query)
                    || searchTerms.toLowerCase(Locale.ROOT).contains(query);
        }

        /**
         * Sorts the choices by their labels, in the alphabet of the language.
         */
        public static void sortByLabel(List<Choice> choices, Locale locale) {
            Collator collator = Collator.getInstance(locale);
            choices.sort((first, second) -> collator.compare(first.label().toString(), second.label().toString()));
        }
    }

    /**
     * A line of the list that is not a choice: the title of a section, or a note in place of its entries.
     */
    private record Line(CharSequence text, boolean title) {
    }

    private record Row(Choice choice, boolean picked) {
    }

    private static final int ACTION_MOVE_UP = View.generateViewId();
    private static final int ACTION_MOVE_DOWN = View.generateViewId();

    public static final class Builder {
        private final Context context;
        private final CharSequence title;
        private final List<Choice> choices;
        private final List<String> picked;
        @Nullable
        private CharSequence message;
        private final List<View> content = new ArrayList<>();
        @Nullable
        private CharSequence searchHint;
        private CharSequence noMatchesMessage = "";
        private boolean ordered;
        private boolean singleChoice;
        private int limit = Integer.MAX_VALUE;
        private CharSequence limitMessage = "";
        private CharSequence pickedTitle = "";
        private CharSequence availableTitle = "";
        @Nullable
        private CharSequence emptyMessage;
        @Nullable
        private CharSequence saveText;
        private Consumer<List<String>> onSave = values -> {};

        /**
         * @param choices Every entry, in the order they are listed in.
         * @param picked  Values of the entries picked when the dialog opens.
         */
        public Builder(Context context, CharSequence title, List<Choice> choices, List<String> picked) {
            this.context = context;
            this.title = title;
            this.choices = choices;
            this.picked = picked;
        }

        /**
         * A line above the list explaining what the picked entries do.
         */
        public Builder setMessage(@Nullable CharSequence message) {
            this.message = message;
            return this;
        }

        /**
         * Adds a view above the search box.
         */
        public Builder addContent(View view) {
            content.add(view);
            return this;
        }

        /**
         * Shows a search box above the list, for a list too long to scroll through.
         *
         * @param noMatches Shown in place of the entries when none matches the search.
         */
        public Builder setSearch(CharSequence hint, CharSequence noMatches) {
            this.searchHint = hint;
            this.noMatchesMessage = noMatches;
            return this;
        }

        /**
         * Selects exactly one entry instead of toggling independent choices.
         * The caller supplies one initial value.
         */
        public Builder setSingleChoice() {
            this.singleChoice = true;
            return this;
        }

        /**
         * Keeps the picked entries in a section of their own, in the order they are dragged into.
         *
         * @param limitMessage Shown in place of the entries that can be picked once the limit is reached.
         * @param emptyMessage Shown in the section of the picked entries while none is picked.
         */
        public Builder setOrdered(int limit, CharSequence limitMessage, CharSequence pickedTitle,
                                  CharSequence availableTitle, CharSequence emptyMessage) {
            this.ordered = true;
            this.limit = limit;
            this.limitMessage = limitMessage;
            this.pickedTitle = pickedTitle;
            this.availableTitle = availableTitle;
            this.emptyMessage = emptyMessage;
            return this;
        }

        /**
         * Keeps the picked entries in a section of their own, with no limit of how many are picked.
         */
        public Builder setOrdered(CharSequence pickedTitle, CharSequence availableTitle, CharSequence emptyMessage) {
            return setOrdered(Integer.MAX_VALUE, "", pickedTitle, availableTitle, emptyMessage);
        }

        /**
         * @param text The text of the button that saves, if it does more than save, such as delete.
         */
        public Builder setSaveText(CharSequence text) {
            this.saveText = text;
            return this;
        }

        /**
         * @param onSave Receives the picked values when the dialog is saved.
         */
        public Builder setOnSave(Consumer<List<String>> onSave) {
            this.onSave = onSave;
            return this;
        }

        /** Build without showing so the caller can manage dismissal with its activity. */
        public CustomDialog build() {
            return new MultiChoiceDialog(this).customDialog;
        }

        public void show() {
            build().showFullHeight(true);
        }
    }

    private final Builder builder;
    private final Context context;
    private final Map<String, Choice> choicesByValue = new LinkedHashMap<>();
    /**
     * The entries of a list that is not ordered: the ones picked when it opens, then the rest.
     */
    private final List<Choice> listed = new ArrayList<>();
    private final List<String> picked;
    private final List<Object> rows = new ArrayList<>();
    private final Adapter adapter = new Adapter();
    private final CustomDialog customDialog;
    private final ListView list;
    @Nullable
    private final EditText search;
    private String query = "";

    private MultiChoiceDialog(Builder builder) {
        this.builder = builder;
        context = builder.context;
        for (Choice choice : builder.choices) {
            choicesByValue.put(choice.value(), choice);
        }
        picked = new ArrayList<>(builder.picked);
        for (String value : picked) {
            listed.add(choice(value));
        }
        for (Choice choice : builder.choices) {
            if (!picked.contains(choice.value())) listed.add(choice);
        }

        CustomDialog.Builder dialog = new CustomDialog.Builder(context)
                .setTitle(builder.title)
                .setOkButton(builder.saveText != null ? builder.saveText : str("morphe_settings_save"),
                        () -> builder.onSave.accept(List.copyOf(picked)))
                .setCancelButton();

        // Not the message of the dialog, which would take a share of the height the list needs.
        if (builder.message != null) {
            TextView message = new TextView(context);
            message.setText(builder.message);
            message.setTextSize(14);
            message.setTextColor(ThemeUtils.getDialogTextColor());
            dialog.addContent(message, marginBelow());
        }
        for (View view : builder.content) {
            dialog.addContent(view);
        }

        if (builder.searchHint == null) {
            search = null;
        } else {
            search = CustomDialog.createSearchBar(context, builder.searchHint.toString(), text -> {
                query = text.trim().toLowerCase(Locale.ROOT);
                refresh();
            });
            dialog.addContent(search, marginBelow());
        }

        list = createList();
        dialog.addContent(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        customDialog = dialog.build();
        refresh();
    }

    private static LinearLayout.LayoutParams marginBelow() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = Dim.dp8;
        return params;
    }

    // The keyboard closes as the list is touched, which the touch then carries on scrolling.
    @SuppressLint("ClickableViewAccessibility")
    private ListView createList() {
        ListView view = new ListView(context);
        view.setDividerHeight(0);
        view.setPadding(0, Dim.dp4, 0, Dim.dp4);
        view.setClipToPadding(false);
        view.setOverScrollMode(View.OVER_SCROLL_NEVER);
        view.setBackground(CustomDialog.createCardBackground());
        view.setAdapter(adapter);
        view.setOnItemClickListener((parent, item, position, id) -> {
            if (rows.get(position) instanceof Row row) toggle(row);
        });
        view.setOnTouchListener((list, event) -> {
            if (event.getAction() == MotionEvent.ACTION_DOWN) hideKeyboard();
            return false;
        });
        view.setOnDragListener((list, event) -> onDrag(event));
        return view;
    }

    private void hideKeyboard() {
        if (search == null) return;
        InputMethodManager manager = context.getSystemService(InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(search.getWindowToken(), 0);
        search.clearFocus();
    }

    private void toggle(Row row) {
        String value = row.choice().value();
        if (builder.singleChoice) {
            if (row.picked()) return;
            picked.clear();
            picked.add(value);
        } else if (row.picked()) {
            picked.remove(value);
        } else if (picked.size() < builder.limit) {
            picked.add(value);
        }
        refresh();
    }

    private void move(String value, int to) {
        int from = picked.indexOf(value);
        if (from < 0 || to < 0 || to >= picked.size() || from == to) return;
        picked.add(to, picked.remove(from));
        refresh();
    }

    private Choice choice(String value) {
        Choice choice = choicesByValue.get(value);
        return choice != null ? choice : new Choice(value, value);
    }

    private void refresh() {
        rows.clear();
        if (builder.ordered) {
            rows.add(new Line(builder.pickedTitle, true));
            for (String value : picked) {
                Choice choice = choice(value);
                if (choice.matches(query)) rows.add(new Row(choice, true));
            }
            if (picked.isEmpty()) rows.add(new Line(builder.emptyMessage, false));
            rows.add(new Line(builder.availableTitle, true));
        }

        if (picked.size() >= builder.limit) {
            rows.add(new Line(builder.limitMessage, false));
        } else {
            final int before = rows.size();
            for (Choice choice : builder.ordered ? builder.choices : listed) {
                final boolean isPicked = picked.contains(choice.value());
                if ((!builder.ordered || !isPicked) && choice.matches(query)) rows.add(new Row(choice, isPicked));
            }
            if (rows.size() == before) rows.add(new Line(builder.noMatchesMessage, false));
        }
        adapter.notifyDataSetChanged();
    }

    /**
     * Moves the dragged entry to the row under the finger as it goes, scrolling the list near its edges.
     */
    private boolean onDrag(DragEvent event) {
        if (!(event.getLocalState() instanceof String value)) return false;

        if (event.getAction() == DragEvent.ACTION_DRAG_LOCATION) {
            final int y = (int) event.getY();
            final int position = list.pointToPosition((int) event.getX(), y);
            if (position != ListView.INVALID_POSITION && rows.get(position) instanceof Row row && row.picked()) {
                move(value, picked.indexOf(row.choice().value()));
            }
            if (y < Dim.dp48) {
                list.smoothScrollBy(-Dim.dp16, 0);
            } else if (y > list.getHeight() - Dim.dp48) {
                list.smoothScrollBy(Dim.dp16, 0);
            }
        }
        return true;
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position) instanceof Row ? 1 : 0;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int position) {
            return rows.get(position) instanceof Row;
        }

        @Override
        public View getView(int position, @Nullable View recycled, ViewGroup parent) {
            Object item = rows.get(position);
            if (item instanceof Row row) {
                LinearLayout view = recycled instanceof LinearLayout layout ? layout : createRowView();
                bindRow(view, row);
                return view;
            }

            Line line = (Line) item;
            TextView view = recycled instanceof TextView text ? text : createLineView();
            view.setText(line.text());
            view.setTypeface(line.title() ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) view.setAccessibilityHeading(line.title());
            return view;
        }
    }

    private TextView createLineView() {
        TextView view = new TextView(context);
        view.setTextSize(14);
        view.setTextColor(ThemeUtils.getDialogTextColor());
        view.setAlpha(0.7f);
        view.setPadding(Dim.dp16, Dim.dp12, Dim.dp16, Dim.dp4);
        return view;
    }

    private LinearLayout createRowView() {
        LinearLayout row = CustomDialogListPreference.createCheckedListItem(context, ThemeUtils.getDialogTextColor());
        if (builder.ordered) row.addView(createGrip(row));
        return row;
    }

    // A drag starts as soon as the grip is touched. Screen reader users move entries with the
    // actions of the row instead.
    @SuppressLint("ClickableViewAccessibility")
    private View createGrip(LinearLayout row) {
        TextView grip = DragGrip.create(context, ThemeUtils.getDialogTextColor());
        // As tall as the row rather than taller, so a row with a grip is no taller than one without.
        grip.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp40, ViewGroup.LayoutParams.MATCH_PARENT));
        grip.setOnTouchListener((view, event) -> {
            if (event.getAction() != MotionEvent.ACTION_DOWN || !(row.getTag() instanceof Row bound)) return false;
            Point touch = new Point(view.getLeft() + (int) event.getX(), view.getTop() + (int) event.getY());
            return row.startDragAndDrop(ClipData.newPlainText("", ""),
                    DragGrip.shadow(row, touch), bound.choice().value(), 0);
        });
        return grip;
    }

    private void bindRow(LinearLayout view, Row row) {
        view.setTag(row);
        TextView text = view.findViewById(CustomDialogListPreference.ID_MORPHE_ITEM_TEXT);
        text.setText(row.choice().label());
        CustomDialogListPreference.setItemChecked(view, row.picked());
        if (builder.ordered) {
            view.getChildAt(view.getChildCount() - 1).setVisibility(row.picked() ? View.VISIBLE : View.GONE);
        }
        view.setAccessibilityDelegate(new RowAccessibility(row));
    }

    private final class RowAccessibility extends View.AccessibilityDelegate {
        private final Row row;

        RowAccessibility(Row row) {
            this.row = row;
        }

        // The boolean still works on Android 16, which only adds a partly checked state no row has.
        @SuppressWarnings("deprecation")
        @Override
        public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(host, info);
            info.setCheckable(true);
            info.setChecked(row.picked());
            if (!builder.ordered || !row.picked()) return;

            final int index = picked.indexOf(row.choice().value());
            if (index > 0) {
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        ACTION_MOVE_UP, str("morphe_settings_move_up")));
            }
            if (index + 1 < picked.size()) {
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                        ACTION_MOVE_DOWN, str("morphe_settings_move_down")));
            }
        }

        @Override
        public boolean performAccessibilityAction(@NonNull View host, int action, @Nullable Bundle arguments) {
            final int index = picked.indexOf(row.choice().value());
            if (action == ACTION_MOVE_UP) {
                move(row.choice().value(), index - 1);
                return true;
            }
            if (action == ACTION_MOVE_DOWN) {
                move(row.choice().value(), index + 1);
                return true;
            }
            return super.performAccessibilityAction(host, action, arguments);
        }
    }
}
