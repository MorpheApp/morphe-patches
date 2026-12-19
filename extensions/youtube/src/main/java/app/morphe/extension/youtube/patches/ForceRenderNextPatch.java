/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6685
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;

import app.morphe.extension.shared.patches.components.LithoFilterPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Draws with RenderNext every element that the app can draw with it, instead of Litho.
 * <p>
 * The elements that a Litho filter hides are still drawn with Litho, so the filters keep hiding them.
 */
@SuppressWarnings("unused")
public final class ForceRenderNextPatch {

    private static final boolean FORCE_RENDERNEXT = Settings.FORCE_RENDERNEXT.get();

    private static WeakReference<Context> lastServicesContext = new WeakReference<>(null);
    private static WeakReference<Object> lastServices = new WeakReference<>(null);

    /**
     * Injection point.
     * Called with the result of the check if RenderNext draws an element of a list, such as the feed.
     */
    public static boolean forceRenderNextElement(boolean renderNext) {
        return renderNext || (FORCE_RENDERNEXT && !LithoFilterPatch.isRenderNextCheckFiltered());
    }

    /**
     * Injection point.
     * Called with each flag of the configuration of RenderNext, the features of the drawing of
     * the elements. They are all turned on, as the app is meant to draw with them where it uses
     * RenderNext: without them, some elements are drawn by old code that is not meant to run,
     * such as the blur of the header of a playlist, which crashes on hardware bitmaps.
     */
    public static boolean forceRenderConfigFlag(boolean enabled) {
        return enabled || FORCE_RENDERNEXT;
    }

    /**
     * Injection point.
     * Called with the flag that lets the app draw an element outside of a list with RenderNext,
     * such as the overlay of the Shorts player. The element is then checked as an element of a list.
     */
    public static boolean forceRenderNextUi(boolean enabled) {
        return enabled || FORCE_RENDERNEXT;
    }

    /**
     * Injection point.
     * Called when an element outside of a list is drawn with RenderNext, with the width it is drawn in.
     * Some callers give no width, as they only give one to RenderNext with the flag of their own layout.
     * The element is then as wide as its container, or as the screen if the container is not laid out yet.
     */
    public static int getRenderNextUiWidthSpec(ViewGroup container, int widthSpec) {
        if (!FORCE_RENDERNEXT || View.MeasureSpec.getMode(widthSpec) != View.MeasureSpec.UNSPECIFIED) {
            return widthSpec;
        }
        int width = container.getWidth();
        if (width == 0) {
            width = container.getResources().getDisplayMetrics().widthPixels;
        }
        return View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY);
    }

    /**
     * Injection point.
     * Called with the services of RenderNext that the presentation of an element gives,
     * by an element drawn in a view of its own. The header of the You tab is presented
     * without them, so it gets the ones of the last element presented with the same context.
     */
    @Nullable
    public static Object getElementsServices(@Nullable Object services, Context context) {
        if (!FORCE_RENDERNEXT) {
            return services;
        }

        if (services != null) {
            lastServicesContext = new WeakReference<>(context);
            lastServices = new WeakReference<>(services);
            return services;
        }

        return lastServicesContext.get() == context
                ? lastServices.get()
                : null;
    }
}
