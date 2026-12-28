/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7257
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.view.View;

import com.reddit.postdetail.refactor.events.PostDetailRefreshEvent;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.ViewParents;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

/**
 * Draws a refresh button in the post top bar when the post is shown in a bottom sheet,
 * because pulling down closes the sheet.
 */
@SuppressWarnings("unused")
public final class PostRefreshButton {

    private PostRefreshButton() {
    }

    /**
     * Injection point.
     * Draws a refresh button directly left of the search button in the post bottom sheet.
     *
     * @param composer Compose composer.
     * @param color    Icon color of the top bar buttons.
     * @param onEvent  Event handler of the post.
     * @param view     Compose view that contains the top bar.
     */
    public static void drawRefreshButton(Object composer, long color, Function1<Object, ?> onEvent, Object view) {
        try {
            if (!Settings.POST_BOTTOM_SHEET.get() || !isInBottomSheet((View) view)) {
                return;
            }

            // Must use anonymous declarations.
            // Using a lambda creates a different bytecode that throws AbstractMethodError when called.
            // noinspection Convert2Lambda
            Function0<Object> onClick = new Function0<>() {
                @Override
                public Object invoke() {
                    try {
                        onEvent.invoke(PostDetailRefreshEvent.INSTANCE);
                    } catch (Exception ex) {
                        Logger.printException(() -> "onRefreshClick failure", ex);
                    }
                    return null;
                }
            };

            // noinspection Convert2Lambda
            Function2<Object, Object, Object> icon = new Function2<>() {
                @Override
                public Object invoke(Object iconComposer, Object changed) {
                    drawRefreshIcon(iconComposer, ResourceUtils.getString("action_refresh"), color);
                    return null;
                }
            };

            drawButton(onClick, icon, composer);
        } catch (Exception ex) {
            Logger.printException(() -> "drawRefreshButton failure", ex);
        }
    }

    /**
     * Checks the parents of the top bar itself, because more than one post can be open. After
     * rotating a tablet, a post in a side panel can be behind a post in a bottom sheet.
     */
    private static boolean isInBottomSheet(View view) {
        for (View parent = view; parent != null; parent = ViewParents.parentOf(parent)) {
            if (parent instanceof PostSheetDragLayout) {
                return true;
            }
        }
        return false;
    }

    /**
     * Not private, so the nested class calls it directly and not through a synthetic accessor.
     */
    static void drawRefreshIcon(Object composer, String description, long color) {
        // Modified during patching.
    }

    private static void drawButton(Object onClick, Object icon, Object composer) {
        // Modified during patching.
    }
}
