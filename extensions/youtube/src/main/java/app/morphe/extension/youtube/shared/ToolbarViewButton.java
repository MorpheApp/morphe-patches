/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5992
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.shared;

import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * A button that is added as a view to the toolbars of the app. Only used on the main thread.
 */
public final class ToolbarViewButton {

    private static final int TOOLBAR_ID = ResourceUtils.getIdIdentifier("toolbar");

    /**
     * Name of the icon, and the tag of the button.
     */
    private final String drawableName;
    private final View.OnClickListener clickListener;

    /**
     * Sets how a button looks, such as if it is visible.
     */
    private final Consumer<View> updater;

    private final Set<View> buttons = Collections.newSetFromMap(new WeakHashMap<>());

    private boolean listenersRegistered;

    public ToolbarViewButton(String drawableName, View.OnClickListener clickListener, Consumer<View> updater) {
        this.drawableName = drawableName;
        this.clickListener = clickListener;
        this.updater = updater;
    }

    /**
     * Calls the listener each time a tab, the player or a Short is opened or closed.
     * Does nothing if the listener of the button is already registered.
     */
    public void registerPageListener(Runnable listener) {
        if (listenersRegistered) {
            return;
        }

        listenersRegistered = true;
        NavigationBar.addOnNavigationButtonChangedListener(button -> listener.run());
        ShortsPlayerState.getOnChange().addObserver(open -> listener.run());
        PlayerType.getOnChange().addObserver(type -> listener.run());
    }

    /**
     * Adds the button before the menu item of the view, if the view is in a toolbar menu item.
     *
     * @param view View of a toolbar icon, which can be given before it is in the toolbar.
     */
    public void addBeforeMenuItem(View view) {
        view.post(() -> {
            try {
                View item = view;
                while (item.getParent() instanceof ViewGroup menu) {
                    if (isMenuItem(item)) {
                        add(menu, menu.indexOfChild(item), item);
                        return;
                    }
                    item = menu;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "addBeforeMenuItem failure", ex);
            }
        });
    }

    private static boolean isMenuItem(View view) {
        final int id = view.getId();
        // Generated ids, such as of Litho views, have no resource name.
        return id != View.NO_ID && (id >>> 24) != 0
                && view.getResources().getResourceEntryName(id).startsWith("menu_item_");
    }

    /**
     * Adds the button to the toolbar of a page if the toolbar has no icons,
     * such as if all of them are hidden, and {@link #addBeforeMenuItem} is never called.
     *
     * @param pageView Any view of the page.
     */
    public void addToPageWithoutIcons(View pageView) {
        View toolbar = null;
        for (ViewParent parent = pageView.getParent(); toolbar == null && parent instanceof View view;
             parent = parent.getParent()) {
            toolbar = view.findViewById(TOOLBAR_ID);
        }
        if (!(toolbar instanceof ViewGroup toolbarGroup)) {
            return;
        }

        View menuView = Utils.getChildView(toolbarGroup, true,
                view -> view.getClass().getSimpleName().equals("ActionMenuView"));
        if (!(menuView instanceof ViewGroup menu)) {
            return;
        }
        for (int i = 0, count = menu.getChildCount(); i < count; i++) {
            if (isMenuItem(menu.getChildAt(i))) {
                return;
            }
        }

        // The Cast button can still be in the menu.
        add(menu, 0, menu.getChildAt(0));
    }

    /**
     * @return If a toolbar that is in the window has the button, even if the button is not visible.
     */
    public boolean isInToolbar() {
        for (View button : buttons) {
            if (button.isAttachedToWindow()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds the button if the menu does not have it, and updates it.
     *
     * @param sizeTemplate View whose layout parameters are copied, so the button has the height of the others,
     *                     or null if the menu has no other view.
     */
    public void add(ViewGroup menu, int index, @Nullable View sizeTemplate) {
        FrameLayout button = menu.findViewWithTag(drawableName);
        if (button == null) {
            Drawable drawable = ResourceUtils.getDrawable(drawableName);
            if (drawable == null) {
                return;
            }
            drawable.mutate().setTint(ThemeUtils.getAppForegroundColor());

            ImageView icon = new ImageView(menu.getContext());
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            icon.setImageDrawable(drawable);

            button = new FrameLayout(menu.getContext());
            button.setTag(drawableName);
            button.setClickable(true);
            button.setFocusable(true);
            button.setOnClickListener(clickListener);
            button.addView(icon, new FrameLayout.LayoutParams(Dim.dp24, Dim.dp24, Gravity.CENTER));

            menu.addView(button, index, createLayoutParams(
                    sizeTemplate == null ? null : sizeTemplate.getLayoutParams()));
            buttons.add(button);
        }

        updater.accept(button);
    }

    private static ViewGroup.LayoutParams createLayoutParams(@Nullable ViewGroup.LayoutParams template) {
        if (template instanceof LinearLayout.LayoutParams linear) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(linear);
            params.width = Dim.dp48;
            params.weight = 0;
            if (params.height <= 0) {
                params.height = Dim.dp48;
            }
            return params;
        }

        return new ViewGroup.LayoutParams(Dim.dp48, Dim.dp48);
    }

    /**
     * Updates the buttons of all toolbars.
     */
    public void update() {
        buttons.forEach(updater);
    }
}
