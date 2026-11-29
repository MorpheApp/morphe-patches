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
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Typeface;
import android.preference.Preference;
import android.util.Pair;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import app.morphe.extension.reddit.patches.HideNavigationButtonsPatch;
import app.morphe.extension.reddit.patches.NavigationProfileButtonPatch;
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

        List<String> labels = new ArrayList<>(visible.size());
        for (String name : visible) {
            labels.add(getTabLabel(context, name, offeredTabs.getOrDefault(name, 0)));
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

        Editor editor = new Editor(context, textColor);
        for (String name : visibleTabs) {
            editor.addVisibleRow(name);
        }
        for (String name : removedTabs) {
            editor.addRemovedRow(name);
        }
        editor.updateRemovedHeading();

        Pair<Dialog, LinearLayout> dialogPair = CustomDialog.create(
                context,
                str("morphe_navigation_bar_tabs_title"),
                null,
                null,
                str("morphe_settings_save"),
                () -> {
                    List<String> newVisible = collectTags(editor.visibleContainer);
                    List<String> newRemoved = collectTags(editor.removedContainer);
                    boolean changed = !newVisible.equals(initialVisible)
                            || !newRemoved.equals(initialRemoved);
                    boolean migrating = Settings.NAVIGATION_BAR_TABS.get().trim().isEmpty()
                            && HideNavigationButtonsPatch.hasAnyLegacyHideSwitch();

                    if (changed || migrating) {
                        HideNavigationButtonsPatch.saveTabLists(newVisible, newRemoved);
                        updateFromSetting();
                        if (changed) {
                            AbstractPreferenceFragment.setRestartNeeded();
                        }
                    }
                },
                () -> {},
                str("morphe_settings_reset"),
                () -> {
                    if (!Settings.NAVIGATION_BAR_TABS.isSetToDefault()
                            || HideNavigationButtonsPatch.hasAnyLegacyHideSwitch()) {
                        Settings.NAVIGATION_BAR_TABS.resetToDefault();
                        HideNavigationButtonsPatch.resetLegacyHideSwitches();
                        updateFromSetting();
                        AbstractPreferenceFragment.setRestartNeeded();
                    }
                },
                true
        );

        LinearLayout mainLayout = dialogPair.second;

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
        mainLayout.addView(messageView, mainLayout.getChildCount() - 1, messageParams);

        ScrollView scrollView = new ScrollView(context);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scrollView.addView(editor.content);
        mainLayout.addView(scrollView, mainLayout.getChildCount() - 1,
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.0f));

        dialogPair.first.show();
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
        final TextView removedHeading;
        final LinearLayout removedContainer;

        @Nullable
        View draggingRow;
        float dragStartY;
        float pendingRawY;

        Editor(Context context, int textColor) {
            this.context = context;
            this.textColor = textColor;

            content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setClipChildren(false);
            content.setClipToPadding(false);

            visibleContainer = new LinearLayout(context);
            visibleContainer.setOrientation(LinearLayout.VERTICAL);
            visibleContainer.setClipChildren(false);
            visibleContainer.setClipToPadding(false);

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
            content.addView(removedHeading);
            content.addView(removedContainer);
        }

        void updateRemovedHeading() {
            removedHeading.setVisibility(
                    removedContainer.getChildCount() == 0 ? View.GONE : View.VISIBLE);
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
                    getTabLabel(context, tabName, offeredTabs.getOrDefault(tabName, 0)),
                    textColor, showHandle ? 0 : Dim.dp8);
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

            if (!HideNavigationButtonsPatch.isUnremovable(tabName)) {
                View minusButton = createActionButton(
                        context, minusIconId, "\u2212", textColor, str("morphe_settings_remove"));
                minusButton.setOnClickListener(v -> {
                    visibleContainer.removeView(row);
                    addRemovedRow(tabName);
                    updateRemovedHeading();
                });
                row.addView(minusButton);
            }

            if (reorderSupported) {
                row.setOnTouchListener((v, event) -> {
                    if (draggingRow == row) {
                        return handleDragTouch(row, event);
                    }
                    int action = event.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                        pendingRawY = event.getRawY();
                    }
                    return false;
                });
                row.setOnLongClickListener(v -> {
                    if (visibleContainer.getChildCount() <= 1 || draggingRow != null) {
                        return false;
                    }
                    startDrag(row, pendingRawY);
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    return true;
                });
            }

            visibleContainer.addView(row);
        }

        void addRemovedRow(String tabName) {
            LinearLayout row = createRowContainer(context, tabName);

            TextView label = createRowLabel(context,
                    getTabLabel(context, tabName, offeredTabs.getOrDefault(tabName, 0)),
                    textColor, Dim.dp8);
            label.setAlpha(DISABLED_ALPHA);
            row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

            View plusButton = createActionButton(
                    context, addIconId, "+", textColor, str("morphe_settings_add"));
            plusButton.setOnClickListener(v -> {
                removedContainer.removeView(row);
                addVisibleRow(tabName);
                updateRemovedHeading();
            });
            row.addView(plusButton);

            removedContainer.addView(row);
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
                    // Move the neighbour instead of the dragged row so the active touch stream stays intact.
                    if (offset > 0 && index < container.getChildCount() - 1) {
                        View next = container.getChildAt(index + 1);
                        if (offset > next.getHeight() / 2f) {
                            container.removeView(next);
                            container.addView(next, index);
                            dragStartY += next.getHeight();
                            offset -= next.getHeight();
                        }
                    } else if (offset < 0 && index > 0) {
                        View previous = container.getChildAt(index - 1);
                        if (-offset > previous.getHeight() / 2f) {
                            container.removeView(previous);
                            container.addView(previous, index);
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

    private static String getTabLabel(Context context, String tabName, int labelResId) {
        if (labelResId != 0) {
            try {
                String label = context.getString(labelResId);
                if (!label.isEmpty()) {
                    return label;
                }
            } catch (Resources.NotFoundException ignored) {
            }
        }
        return switch (tabName) {
            case "Home" -> str("morphe_navigation_bar_tab_home");
            case "Communities", "MyCommunities" -> str("morphe_navigation_bar_tab_communities");
            case "Answers" -> str("morphe_navigation_bar_tab_answers");
            case "Post" -> str("morphe_navigation_bar_tab_create");
            case "Chat" -> str("morphe_navigation_bar_tab_chat");
            case "Inbox", "UnifiedInbox" -> str("morphe_navigation_bar_tab_inbox");
            case "Games" -> str("morphe_navigation_bar_tab_games");
            case "Profile" -> str("morphe_navigation_bar_tab_profile");
            default -> tabName;
        };
    }
}
