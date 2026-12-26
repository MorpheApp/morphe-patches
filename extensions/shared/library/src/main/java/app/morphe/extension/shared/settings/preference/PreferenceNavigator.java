/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7091
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ListAdapter;
import android.widget.ListView;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Leads to a preference: opens its screen, scrolls to its row and highlights it.
 */
@SuppressWarnings("deprecation")
public final class PreferenceNavigator {

    private static final long BLINK_DURATION_MILLISECONDS = 800;
    private static final int BLINK_ALPHA = 40;

    private final PreferenceFragment fragment;

    /**
     * Screens that were opened over the main screen, the top one is last. Can have closed screens.
     */
    private final List<PreferenceScreen> openScreens = new ArrayList<>();

    @Nullable
    private Animator highlight;

    PreferenceNavigator(PreferenceFragment fragment) {
        this.fragment = fragment;
    }

    /**
     * @return The screen that shows the preference, or null if it is not in the settings.
     */
    @Nullable
    public static PreferenceScreen getScreen(Preference preference) {
        PreferenceGroup group = preference.getParent();
        while (group != null && !(group instanceof PreferenceScreen)) {
            group = group.getParent();
        }
        return (PreferenceScreen) group;
    }

    void onScreenOpened(PreferenceScreen screen) {
        openScreens.remove(screen);
        openScreens.add(screen);
    }

    /**
     * Opens the screen on top of the current one, so going back returns to where the user was.
     * If the screen is already open, the screens that cover it are closed instead.
     */
    public void open(PreferenceScreen screen) {
        removeClosedScreens();
        // The main screen is not a dialog, and is below all other screens.
        final int index = openScreens.indexOf(screen);
        if (index < 0 && screen != fragment.getPreferenceScreen()) {
            AbstractPreferenceFragment.performClick(screen, fragment.getPreferenceScreen());
            return;
        }
        for (int i = openScreens.size() - 1; i > index; i--) {
            openScreens.remove(i).getDialog().dismiss();
        }
    }

    public void show(Preference preference) {
        // A switch of a dialog has no row of its own.
        SwitchesDialogPreference switchesDialog =
                preference.getParent() instanceof SwitchesDialogPreference dialog ? dialog : null;
        Preference target = switchesDialog != null ? switchesDialog : preference;
        PreferenceScreen screen = getScreen(target);
        if (screen == null) {
            return;
        }

        open(screen);
        ListView listView = getListView(screen);
        if (listView == null) {
            return;
        }

        afterLayout(listView, () -> {
            final int position = findPosition(listView, target);
            if (position < 0) {
                return;
            }
            if (!isFullyVisible(listView, getRow(listView, position))) {
                listView.setSelectionFromTop(position, Dim.dp16);
            }
            afterLayout(listView, () -> {
                View row = getRow(listView, position);
                if (row == null) {
                    return;
                }
                if (switchesDialog == null) {
                    highlight(row, 2, null);
                } else {
                    highlight(row, 1, () -> {
                        if (row.isAttachedToWindow() && isOnTop(screen)) {
                            switchesDialog.showDialog();
                        }
                    });
                }
            });
        });
    }

    private void removeClosedScreens() {
        openScreens.removeIf(screen -> screen.getDialog() == null || !screen.getDialog().isShowing());
    }

    private boolean isOnTop(PreferenceScreen screen) {
        removeClosedScreens();
        return screen == (openScreens.isEmpty()
                ? fragment.getPreferenceScreen()
                : openScreens.get(openScreens.size() - 1));
    }

    @Nullable
    private ListView getListView(PreferenceScreen screen) {
        if (screen == fragment.getPreferenceScreen()) {
            View view = fragment.getView();
            return view == null ? null : view.findViewById(android.R.id.list);
        }
        Dialog dialog = screen.getDialog();
        return dialog == null ? null : dialog.findViewById(android.R.id.list);
    }

    private static int findPosition(ListView listView, Preference preference) {
        ListAdapter adapter = listView.getAdapter();
        for (int i = 0, count = adapter == null ? 0 : adapter.getCount(); i < count; i++) {
            if (adapter.getItem(i) == preference) {
                return i;
            }
        }
        return -1;
    }

    /**
     * @return The row at the position, or null if it is scrolled out of the list.
     */
    @Nullable
    private static View getRow(ListView listView, int position) {
        return listView.getChildAt(position - listView.getFirstVisiblePosition());
    }

    private static boolean isFullyVisible(ListView listView, @Nullable View row) {
        return row != null && row.getTop() >= listView.getPaddingTop()
                && row.getBottom() <= listView.getHeight() - listView.getPaddingBottom();
    }

    /**
     * The rows of a list only exist after its layout, such as if its screen was just opened.
     */
    private static void afterLayout(View view, Runnable action) {
        view.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                // Another listener can replace the adapter of the list, which needs one more layout.
                if (!view.isLayoutRequested()) {
                    view.getViewTreeObserver().removeOnPreDrawListener(this);
                    action.run();
                }
                return true;
            }
        });
        // Nothing is drawn if the list is already shown and does not change.
        view.invalidate();
    }

    /**
     * Drawn over the row, as replacing its background would also remove its touch feedback.
     *
     * @param onEnd Not called if another row is highlighted before this one is done.
     */
    private void highlight(View row, int blinks, @Nullable Runnable onEnd) {
        if (highlight != null) {
            Animator previous = highlight;
            highlight = null;
            previous.cancel();
        }

        Drawable overlay = new ColorDrawable(
                Utils.withAlpha(ThemeUtils.getAppForegroundColor(), BLINK_ALPHA));
        overlay.setAlpha(0);
        overlay.setBounds(0, 0, row.getWidth(), row.getHeight());
        row.getOverlay().add(overlay);
        // Otherwise the list can reuse the row for another preference while it is highlighted.
        row.setHasTransientState(true);

        ObjectAnimator animator = ObjectAnimator.ofInt(overlay, "alpha", 0, 255, 0);
        animator.setDuration(BLINK_DURATION_MILLISECONDS);
        animator.setRepeatCount(blinks - 1);
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                row.getOverlay().remove(overlay);
                row.setHasTransientState(false);
                if (highlight != animation) {
                    return;
                }
                highlight = null;
                if (onEnd != null) {
                    onEnd.run();
                }
            }
        });
        highlight = animator;
        animator.start();
    }
}
