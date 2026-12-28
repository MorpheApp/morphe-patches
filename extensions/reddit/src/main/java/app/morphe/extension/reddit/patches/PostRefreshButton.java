/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7257
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import kotlin.jvm.functions.Function0;
import kotlin.jvm.functions.Function1;
import kotlin.jvm.functions.Function2;

/**
 * Draws a refresh button in the post top bar when a post is shown in a bottom sheet,
 * because pulling down closes the sheet.
 */
@SuppressWarnings("unused")
public final class PostRefreshButton {

    private PostRefreshButton() {
    }

    /**
     * Injection point.
     * Draws a refresh button directly left of the search button in the post bottom sheet.
     */
    public static void drawRefreshButton(Object composer, long color, Function1<Object, Object> onEvent) {
        try {
            if (!PostSidePanelPatch.isPostSheetShown()) {
                return;
            }

            // Must use anonymous declarations.
            // Using a lambda creates a different bytecode that throws AbstractMethodError when called.
            // noinspection Convert2Lambda
            Function0<Object> onClick = new Function0<>() {
                @Override
                public Object invoke() {
                    try {
                        onEvent.invoke(getRefreshEvent());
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

    private static void drawRefreshIcon(Object composer, String description, long color) {
        // Modified during patching.
    }

    private static void drawButton(Function0<Object> onClick, Function2<Object, Object, Object> icon, Object composer) {
        // Modified during patching.
    }

    private static Object getRefreshEvent() {
        return null; // Modified during patching.
    }
}
