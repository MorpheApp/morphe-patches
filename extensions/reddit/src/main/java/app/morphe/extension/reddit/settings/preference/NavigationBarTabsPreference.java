/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import static app.morphe.extension.shared.StringRef.str;
import static app.morphe.extension.shared.settings.preference.ColorPickerPreference.DISABLED_ALPHA;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.preference.Preference;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import app.morphe.extension.reddit.patches.CustomFeedShortcut;
import app.morphe.extension.reddit.patches.GlassNavigationBarPreview;
import app.morphe.extension.reddit.patches.HideNavigationButtonsPatch;
import app.morphe.extension.reddit.patches.NavigationProfileButtonPatch;
import app.morphe.extension.reddit.patches.NavigationShortcuts;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.settings.preference.SettingPreference;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;

/**
 * Edits the order and visibility of the navigation bar tabs.
 */
@SuppressWarnings("deprecation")
public final class NavigationBarTabsPreference extends Preference implements SettingPreference {

    public NavigationBarTabsPreference(Context context) {
        super(context);

        setKey(Settings.NAVIGATION_BAR_TABS.key);
        setPersistent(false);
        setTitle(str("morphe_navigation_bar_tabs_title"));
        refreshSummary();
        setOnPreferenceClickListener(preference -> {
            showEditorDialog();
            return true;
        });
    }

    @Override
    public void updateFromSetting() {
        refreshSummary();
        // The settings screen refreshes only the first preference of a key, and the profile switch shows this setting too.
        if (findPreferenceInHierarchy(NavigationProfileButtonPreference.KEY)
                instanceof NavigationProfileButtonPreference profileButton) {
            profileButton.updateFromSetting();
        }
    }

    private void refreshSummary() {
        Context context = getContext();
        Map<String, Integer> offeredTabs = HideNavigationButtonsPatch.getOfferedTabs();
        List<String> visible = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        HideNavigationButtonsPatch.computeTabLists(visible, removed);

        String favoriteSubreddit = NavigationShortcuts.getFavoriteSubreddit();
        String customFeedName = CustomFeedShortcut.getChosenName();
        List<String> labels = new ArrayList<>(visible.size());
        for (String name : visible) {
            labels.add(getTabLabel(context, name, getOfferedLabelResId(offeredTabs, name),
                    favoriteSubreddit, customFeedName));
        }
        setSummary(String.join(" · ", labels));
    }

    private void showEditorDialog() {
        Context context = getContext();
        List<String> visibleTabs = new ArrayList<>();
        List<String> removedTabs = new ArrayList<>();
        HideNavigationButtonsPatch.computeTabLists(visibleTabs, removedTabs);

        List<String> initialVisible = new ArrayList<>(visibleTabs);
        List<String> initialRemoved = new ArrayList<>(removedTabs);
        final int textColor = ThemeUtils.getDialogTextColor();
        GlassNavigationBarPreview preview = GlassNavigationBarPreview.isSupported()
                && context.getResources().getConfiguration().screenHeightDp >= 600
                ? new GlassNavigationBarPreview(context)
                : null;

        Editor editor = new Editor(context, textColor, preview);
        String initialFavorite = editor.pendingFavorite;
        String initialCustomFeedPath = editor.pendingCustomFeedPath;
        String initialCustomFeedName = editor.pendingCustomFeedName;
        for (String name : visibleTabs) {
            editor.addVisibleRow(name);
        }
        for (String name : removedTabs) {
            editor.addRemovedRow(name);
        }
        editor.updateEditorState();

        CustomDialog customDialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_navigation_bar_tabs_title"))
                .setOkButton(str("morphe_settings_save"), () -> {
                    List<String> newVisible = collectTags(editor.visibleContainer);
                    List<String> newRemoved = collectTags(editor.removedContainer);
                    boolean listsChanged = !newVisible.equals(initialVisible) || !newRemoved.equals(initialRemoved);
                    if (listsChanged) {
                        HideNavigationButtonsPatch.saveTabLists(newVisible, newRemoved);
                    }

                    // A removed shortcut forgets its subreddit or feed.
                    String newFavorite = newVisible.contains(NavigationShortcuts.FAVORITE_ID)
                            ? editor.pendingFavorite
                            : null;
                    String newCustomFeedPath = newVisible.contains(NavigationShortcuts.CUSTOM_FEED_ID)
                            ? editor.pendingCustomFeedPath
                            : null;
                    String newCustomFeedName = newCustomFeedPath == null ? null : editor.pendingCustomFeedName;
                    boolean shortcutsChanged = !Objects.equals(newFavorite, initialFavorite)
                            || !Objects.equals(newCustomFeedPath, initialCustomFeedPath)
                            || !Objects.equals(newCustomFeedName, initialCustomFeedName);
                    if (shortcutsChanged) {
                        NavigationShortcuts.setFavoriteSubreddit(newFavorite);
                        CustomFeedShortcut.setChosen(newCustomFeedPath, newCustomFeedName);
                    }

                    if (listsChanged || shortcutsChanged) {
                        updateFromSetting();
                        AbstractPreferenceFragment.setRestartNeeded();
                    }
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset"), () -> {
                    boolean changed = !Settings.NAVIGATION_BAR_TABS.isSetToDefault()
                            || !Settings.NAVIGATION_BAR_FAVORITE_SUBREDDIT.isSetToDefault()
                            || !Settings.NAVIGATION_BAR_CUSTOM_FEED.isSetToDefault()
                            || !Settings.NAVIGATION_BAR_CUSTOM_FEED_NAME.isSetToDefault();
                    if (changed) {
                        Settings.NAVIGATION_BAR_TABS.resetToDefault();
                        NavigationShortcuts.setFavoriteSubreddit(null);
                        CustomFeedShortcut.setChosen(null, null);
                        updateFromSetting();
                        AbstractPreferenceFragment.setRestartNeeded();
                    }
                })
                .build();

        if (preview != null) {
            LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            previewParams.bottomMargin = Dim.dp12;
            customDialog.addContent(preview, previewParams);
        }

        TextView messageView = new TextView(context);
        messageView.setText(str(NavigationProfileButtonPatch.isPatchIncluded()
                ? "morphe_navigation_bar_tabs_dialog_summary_profile"
                : "morphe_navigation_bar_tabs_dialog_summary"));
        messageView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        messageView.setTextColor(textColor);
        LinearLayout.LayoutParams messageParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        messageParams.bottomMargin = Dim.dp12;
        customDialog.addContent(messageView, messageParams);

        customDialog.addScrollableContent(editor.content);

        customDialog.show();
    }

    private static final class Editor {
        final Context context;
        final Map<String, Integer> offeredTabs = HideNavigationButtonsPatch.getOfferedTabs();
        final boolean reorderSupported = HideNavigationButtonsPatch.isReorderSupported();
        final int dragIconId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "icon_drag");
        final int minusIconId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "icon_minus");
        final int addIconId = ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "icon_add");
        final int textColor;
        final LinearLayout content;
        final LinearLayout visibleContainer;
        final TextView fullNote;
        final TextView removedHeading;
        final LinearLayout removedContainer;
        final List<View> plusButtons = new ArrayList<>();
        @Nullable
        final GlassNavigationBarPreview preview;

        @Nullable
        View draggingRow;
        float dragStartY;
        float pendingRawY;
        @Nullable
        String pendingFavorite = NavigationShortcuts.getFavoriteSubreddit();
        @Nullable
        String pendingCustomFeedPath = CustomFeedShortcut.getChosenPath();
        @Nullable
        String pendingCustomFeedName = CustomFeedShortcut.getChosenName();

        Editor(Context context, int textColor, @Nullable GlassNavigationBarPreview preview) {
            this.context = context;
            this.textColor = textColor;
            this.preview = preview;

            content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setClipChildren(false);
            content.setClipToPadding(false);

            visibleContainer = new LinearLayout(context);
            visibleContainer.setOrientation(LinearLayout.VERTICAL);
            visibleContainer.setClipChildren(false);
            visibleContainer.setClipToPadding(false);

            fullNote = new TextView(context);
            fullNote.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            fullNote.setTextColor(textColor);
            fullNote.setAlpha(0.7f);
            fullNote.setPadding(Dim.dp4, Dim.dp8, Dim.dp4, Dim.dp4);
            fullNote.setVisibility(View.GONE);

            removedHeading = new TextView(context);
            removedHeading.setText(str("morphe_navigation_bar_tabs_removed"));
            removedHeading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            removedHeading.setTypeface(Typeface.DEFAULT_BOLD);
            removedHeading.setTextColor(textColor);
            removedHeading.setAlpha(0.7f);
            removedHeading.setPadding(Dim.dp4, Dim.dp16, Dim.dp4, Dim.dp4);

            removedContainer = new LinearLayout(context);
            removedContainer.setOrientation(LinearLayout.VERTICAL);

            content.addView(visibleContainer);
            content.addView(fullNote);
            content.addView(removedHeading);
            content.addView(removedContainer);
        }

        private String getEditorTabLabel(String tabName) {
            return getTabLabel(context, tabName, getOfferedLabelResId(offeredTabs, tabName),
                    pendingFavorite, pendingCustomFeedName);
        }

        /**
         * Asks for the subreddit or feed of a Favorite or Custom feed shortcut.
         */
        private void promptShortcutConfig(String tabName, Runnable onConfigured) {
            if (NavigationShortcuts.FAVORITE_ID.equals(tabName)) {
                showFavoriteDialog(onConfigured);
            } else if (NavigationShortcuts.CUSTOM_FEED_ID.equals(tabName)) {
                NavigationBarCustomFeedDialog.show(context, pendingCustomFeedPath, (path, name) -> {
                    pendingCustomFeedPath = path;
                    pendingCustomFeedName = name;
                    onConfigured.run();
                });
            }
        }

        private void clearPendingShortcut(String tabName) {
            if (NavigationShortcuts.FAVORITE_ID.equals(tabName)) {
                pendingFavorite = null;
            } else if (NavigationShortcuts.CUSTOM_FEED_ID.equals(tabName)) {
                pendingCustomFeedPath = null;
                pendingCustomFeedName = null;
            }
        }

        private int currentMaxVisibleTabs() {
            boolean searchInBar = false;
            for (int i = 0, count = visibleContainer.getChildCount(); i < count; i++) {
                if (HideNavigationButtonsPatch.TAB_SEARCH.equals(visibleContainer.getChildAt(i).getTag())) {
                    searchInBar = true;
                    break;
                }
            }
            return HideNavigationButtonsPatch.getMaxVisibleTabs(searchInBar);
        }

        private int countVisibleForLimit() {
            int count = 0;
            for (int i = 0, n = visibleContainer.getChildCount(); i < n; i++) {
                if (!NavigationShortcuts.AUTO_SCROLL_ID.equals(visibleContainer.getChildAt(i).getTag())) {
                    count++;
                }
            }
            return count;
        }

        void updateEditorState() {
            if (preview != null) {
                preview.setLabelOverrides(pendingFavorite, pendingCustomFeedName);
                preview.setTabs(collectTags(visibleContainer));
            }
            removedHeading.setVisibility(
                    removedContainer.getChildCount() == 0 ? View.GONE : View.VISIBLE);

            int max = currentMaxVisibleTabs();
            boolean full = countVisibleForLimit() >= max;
            for (View plusButton : plusButtons) {
                plusButton.setEnabled(!full);
                plusButton.setClickable(!full);
                plusButton.setAlpha(full ? DISABLED_ALPHA : 1.0f);
            }
            if (full) {
                fullNote.setText(str("morphe_navigation_bar_tabs_full", max));
                fullNote.setVisibility(View.VISIBLE);
            } else {
                fullNote.setVisibility(View.GONE);
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        private void attachDragListeners(View target, LinearLayout row) {
            target.setOnTouchListener((v, event) -> {
                if (draggingRow == row) {
                    return handleDragTouch(row, event);
                }
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    pendingRawY = event.getRawY();
                }
                return false;
            });
            target.setOnLongClickListener(v -> {
                if (visibleContainer.getChildCount() <= 1 || draggingRow != null) {
                    return false;
                }
                startDrag(row, pendingRawY);
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                return true;
            });
        }

        @SuppressLint("ClickableViewAccessibility")
        void addVisibleRow(String tabName) {
            LinearLayout row = createRowContainer(context, tabName);
            boolean showHandle = reorderSupported && dragIconId != 0;

            if (showHandle) {
                ImageView handle = createIconView(context, dragIconId, textColor, null);
                handle.setOnTouchListener((v, event) -> {
                    if (visibleContainer.getChildCount() <= 1) {
                        return false;
                    }
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        if (draggingRow != null) {
                            return false;
                        }
                        startDrag(row, event.getRawY());
                        return true;
                    }
                    return draggingRow == row && handleDragTouch(row, event);
                });
                row.addView(handle);
            }

            TextView label = createRowLabel(context,
                    getEditorTabLabel(tabName),
                    textColor, showHandle ? 0 : Dim.dp8);
            if (NavigationShortcuts.isConfigurable(tabName)) {
                label.setOnClickListener(v -> promptShortcutConfig(tabName, () -> {
                    label.setText(getEditorTabLabel(tabName));
                    if (preview != null) {
                        preview.setLabelOverrides(pendingFavorite, pendingCustomFeedName);
                        preview.refresh();
                    }
                }));
            }
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

            if (HideNavigationButtonsPatch.isRemovable(tabName)) {
                View minusButton = createActionButton(
                        context, minusIconId, "−", textColor, str("morphe_settings_remove"));
                minusButton.setOnClickListener(v -> {
                    clearPendingShortcut(tabName);
                    visibleContainer.removeView(row);
                    addRemovedRow(tabName);
                    updateEditorState();
                });
                row.addView(minusButton);
            }

            if (reorderSupported) {
                attachDragListeners(row, row);
                // The clickable label would otherwise take the long press of its row.
                if (NavigationShortcuts.isConfigurable(tabName)) {
                    attachDragListeners(label, row);
                }
            }

            visibleContainer.addView(row);
        }

        void addRemovedRow(String tabName) {
            LinearLayout row = createRowContainer(context, tabName);

            TextView label = createRowLabel(context,
                    getEditorTabLabel(tabName),
                    textColor, Dim.dp8);
            label.setAlpha(DISABLED_ALPHA);
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

            View plusButton = createActionButton(
                    context, addIconId, "+", textColor, str("morphe_settings_add"));
            plusButtons.add(plusButton);
            Runnable addBack = () -> {
                // The row may already be added back while the shortcut dialog was open.
                if (row.getParent() != removedContainer
                        || countVisibleForLimit() >= currentMaxVisibleTabs()) {
                    return;
                }
                plusButtons.remove(plusButton);
                removedContainer.removeView(row);
                addVisibleRow(tabName);
                updateEditorState();
            };
            plusButton.setOnClickListener(v -> {
                if (NavigationShortcuts.isConfigurable(tabName)) {
                    promptShortcutConfig(tabName, addBack);
                } else {
                    addBack.run();
                }
            });
            row.addView(plusButton);

            removedContainer.addView(row);
        }

        private void showFavoriteDialog(Runnable onSaved) {
            EditText input = CustomDialog.createEditText(context);
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
            input.setHint(str("morphe_navigation_bar_shortcut_favorite_hint"));
            if (pendingFavorite != null) {
                input.setText(pendingFavorite);
                input.setSelection(pendingFavorite.length());
            }

            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_navigation_bar_shortcut_favorite_editor"))
                    .setEditText(input)
                    .setOkButton(() -> {
                        String raw = input.getText() != null ? input.getText().toString() : "";
                        String normalized = NavigationShortcuts.normalizeSubreddit(raw);
                        if (normalized != null) {
                            pendingFavorite = normalized;
                            onSaved.run();
                        }
                    })
                    .setCancelButton()
                    .show();
        }

        private void startDrag(View row, float rawY) {
            row.animate().cancel();
            row.setTranslationY(0);
            visibleContainer.requestDisallowInterceptTouchEvent(true);
            draggingRow = row;
            dragStartY = rawY;
            row.setAlpha(0.7f);
            row.setElevation(Dim.dp6);
        }

        private boolean handleDragTouch(View row, MotionEvent event) {
            LinearLayout container = visibleContainer;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_MOVE -> {
                    float offset = event.getRawY() - dragStartY;
                    final int index = container.indexOfChild(row);
                    // Move the neighbor instead of the dragged row so the active touch stream stays intact.
                    if (offset > 0 && index < container.getChildCount() - 1) {
                        View next = container.getChildAt(index + 1);
                        if (offset > next.getHeight() / 2f) {
                            container.removeView(next);
                            container.addView(next, index);
                            if (preview != null) {
                                preview.setTabs(collectTags(container));
                            }
                            dragStartY += next.getHeight();
                            offset -= next.getHeight();
                        }
                    } else if (offset < 0 && index > 0) {
                        View previous = container.getChildAt(index - 1);
                        if (-offset > previous.getHeight() / 2f) {
                            container.removeView(previous);
                            container.addView(previous, index);
                            if (preview != null) {
                                preview.setTabs(collectTags(container));
                            }
                            dragStartY -= previous.getHeight();
                            offset += previous.getHeight();
                        }
                    }
                    row.setTranslationY(offset);
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    container.requestDisallowInterceptTouchEvent(false);
                    row.animate().translationY(0).setDuration(150).start();
                    row.setAlpha(1f);
                    row.setElevation(0f);
                    draggingRow = null;
                    updateEditorState();
                    return true;
                }
                default -> {
                    return false;
                }
            }
        }
    }

    private static LinearLayout createRowContainer(Context context, String tabName) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(Dim.dp48);
        row.setTag(tabName);
        return row;
    }

    private static TextView createRowLabel(Context context, String text, int textColor, int startPadding) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        label.setTextColor(textColor);
        label.setPaddingRelative(startPadding, 0, Dim.dp8, 0);
        return label;
    }

    private static ImageView createIconView(Context context, int iconId, int tintColor,
                                            @Nullable String contentDescription) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(iconId);
        icon.setImageTintList(ColorStateList.valueOf(tintColor));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setPadding(Dim.dp12, Dim.dp12, Dim.dp12, Dim.dp12);
        icon.setContentDescription(contentDescription);
        icon.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));
        return icon;
    }

    private static View createActionButton(Context context, int iconId, String fallbackText,
                                           int tintColor, String contentDescription) {
        View button;
        if (iconId != 0) {
            button = createIconView(context, iconId, tintColor, contentDescription);
        } else {
            TextView textButton = new TextView(context);
            textButton.setText(fallbackText);
            textButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            textButton.setTextColor(tintColor);
            textButton.setGravity(Gravity.CENTER);
            textButton.setContentDescription(contentDescription);
            textButton.setLayoutParams(new LinearLayout.LayoutParams(Dim.dp48, Dim.dp48));
            button = textButton;
        }
        int rippleResId = ThemeUtils.getThemeResourceId(context, android.R.attr.selectableItemBackgroundBorderless);
        if (rippleResId != 0) {
            button.setBackgroundResource(rippleResId);
        }
        return button;
    }

    private static List<String> collectTags(LinearLayout container) {
        List<String> tags = new ArrayList<>(container.getChildCount());
        for (int i = 0, count = container.getChildCount(); i < count; i++) {
            tags.add((String) container.getChildAt(i).getTag());
        }
        return tags;
    }

    /**
     * @return The label resource of the offered tab, or 0 if it has none.
     */
    private static int getOfferedLabelResId(Map<String, Integer> offeredTabs, String tabName) {
        Integer labelResId = offeredTabs.get(tabName);
        return labelResId != null ? labelResId : 0;
    }

    private static String getTabLabel(Context context, String tabName, int labelResId,
                                      @Nullable String favoriteSubreddit, @Nullable String customFeedName) {
        String shortcutLabel = NavigationShortcuts.getEditorLabel(tabName, favoriteSubreddit, customFeedName);
        if (shortcutLabel != null) {
            return shortcutLabel;
        }
        if (labelResId != 0) {
            return context.getString(labelResId);
        }
        return switch (tabName) {
            case HideNavigationButtonsPatch.TAB_HOME -> str("morphe_navigation_bar_tab_home");
            case "Communities", "MyCommunities" -> str("morphe_navigation_bar_tab_communities");
            case "Answers" -> str("morphe_navigation_bar_tab_answers");
            case HideNavigationButtonsPatch.TAB_POST -> str("morphe_navigation_bar_tab_create");
            case "Chat" -> str("morphe_navigation_bar_tab_chat");
            case "Inbox", "UnifiedInbox" -> str("morphe_navigation_bar_tab_inbox");
            case "Games" -> str("morphe_navigation_bar_tab_games");
            case HideNavigationButtonsPatch.TAB_PROFILE -> str("morphe_navigation_bar_tab_profile");
            case HideNavigationButtonsPatch.TAB_SEARCH -> str("morphe_navigation_bar_tab_search");
            default -> tabName;
        };
    }
}
