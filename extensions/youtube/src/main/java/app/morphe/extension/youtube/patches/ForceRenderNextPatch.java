/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6685
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.content.Context;
import android.util.TypedValue;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.RenderNextFilterPatch;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Draws with RenderNext every element that the app can draw with it, instead of Litho.
 * <p>
 * The elements that a Litho filter hides are still drawn with Litho, so the filters keep hiding them.
 * <p>
 * YouTube can also draw with RenderNext by itself, so what only fixes the elements drawn with RenderNext
 * does not depend on the setting.
 */
@SuppressWarnings("unused")
public final class ForceRenderNextPatch {

    /**
     * Added to the class that gives the services of RenderNext to the elements of a list.
     */
    public interface ElementsServicesDecoratorInterface {
        @Nullable
        Object patch_getElementsServices();
    }

    private static final boolean FORCE_RENDERNEXT = Settings.FORCE_RENDERNEXT.get();

    private static final ByteArrayFilterGroup LITHO_ELEMENTS = new ByteArrayFilterGroup(
            null,
            "comment_thread.e",
            "view_replies_button_cell.e",
            "suggested_chip_list.e"
    );

    private static final ByteArrayFilterGroup DRAG_HANDLE = new ByteArrayFilterGroup(
            null,
            "drag_handle.e"
    );

    private static final int THEME_TYPE_ATTRIBUTE =
            ResourceUtils.getIdentifier(ResourceType.ATTR, "ytThemeType");

    private static WeakReference<Context> lastServicesContext = new WeakReference<>(null);
    private static WeakReference<Object> lastServices = new WeakReference<>(null);

    private static volatile WeakReference<ElementsServicesDecoratorInterface> lastServicesDecorator
            = new WeakReference<>(null);

    private static volatile WeakReference<Object> renderNextPresenterProvider = new WeakReference<>(null);

    /**
     * @return If the patch was included, which needs YouTube 21.51 or newer. The setting can still be turned on
     *         from an app version that had it.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     * Called with the result of the check if RenderNext draws an element of a list, such as the feed.
     * <p>
     * The rows with a drag handle, such as the videos of Watch later, are still drawn with Litho
     * if an option of the Playlist improvements patch uses the handle: RenderNext gives the touches
     * of the handle to the row, and the videos can't be reordered.
     * The comments and the buttons that show their replies are also drawn with Litho: with RenderNext,
     * the replies can't be shown or hidden.
     * The suggested questions of the "Ask about this video" panel are also drawn with Litho: with
     * RenderNext, tapping a suggestion only removes it, and the question is never sent.
     */
    public static boolean forceRenderNextElement(boolean renderNext) {
        if (renderNext || !FORCE_RENDERNEXT || RenderNextFilterPatch.isRenderNextCheckFiltered()) {
            return renderNext;
        }

        byte[] element = RenderNextFilterPatch.getRenderNextCheckElement();
        return !LITHO_ELEMENTS.check(element).isFiltered()
                && !(PlaylistPatch.isDragHandleUsed() && DRAG_HANDLE.check(element).isFiltered());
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
     * Called with the flag of RenderNext that draws the texts with a paragraph of native code.
     * It is turned off, as the paragraph is released once laid out: the patches can't read or
     * replace these texts, such as the likes and the views of the videos, the titles of DeArrow
     * and the dislikes of the player. Also turned off if RenderNext is not forced,
     * as YouTube can draw with it by itself. Litho does not use the flag.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean disableRenderTextEngineFlag(boolean enabled) {
        return false;
    }

    /**
     * Injection point.
     * Called with the providers of the presenters of a new list, by the class of the item they
     * present. Keeps the provider of the presenter of the elements drawn with RenderNext.
     */
    public static void setRenderNextPresenterProvider(Map<?, ?> presenters, Map<?, ?> otherPresenters,
                                                      Class<?> renderNextElementClass) {
        Object provider = presenters.get(renderNextElementClass);
        if (provider == null) {
            provider = otherPresenters.get(renderNextElementClass);
        }
        if (provider != null) {
            renderNextPresenterProvider = new WeakReference<>(provider);
        }
    }

    /**
     * Injection point.
     * Called with the class of an item of a list, to find its presenter. Some lists, such as the
     * menu of the player, have no presenter for the elements drawn with RenderNext, and draw them
     * as an empty space.
     *
     * @return The provider of the presenter of the elements drawn with RenderNext, to register in
     *         the list, or null if the list has a presenter for the item.
     */
    @Nullable
    public static Object getMissingRenderNextPresenterProvider(Map<?, ?> viewTypes, Class<?> itemClass,
                                                               Class<?> renderNextElementClass) {
        if (itemClass == renderNextElementClass && !viewTypes.containsKey(itemClass)) {
            return renderNextPresenterProvider.get();
        }
        return null;
    }

    /**
     * Injection point.
     * Called with the flags that let the app draw an element outside of a list with RenderNext,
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
        if (View.MeasureSpec.getMode(widthSpec) != View.MeasureSpec.UNSPECIFIED) {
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
     * by an element drawn in a view of its own. The headers of the You tab, of the channels and
     * of the playlists are presented without them, so they get the ones of the last element
     * presented with the same context. If there is none, such as for the header of a channel that
     * a link opens the app with, they get the ones that the last created list gives to its elements.
     */
    @Nullable
    public static Object getElementsServices(@Nullable Object services, Context context) {
        try {
            if (services != null) {
                lastServicesContext = new WeakReference<>(context);
                lastServices = new WeakReference<>(services);
                return services;
            }

            if (lastServicesContext.get() == context) {
                Object contextServices = lastServices.get();
                if (contextServices != null) {
                    return contextServices;
                }
            }

            ElementsServicesDecoratorInterface decorator = lastServicesDecorator.get();
            if (decorator != null) {
                return decorator.patch_getElementsServices();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getElementsServices failure", ex);
        }

        return services;
    }

    /**
     * Injection point.
     * Called when a list is created, with what gives the services of RenderNext to its elements.
     */
    public static void setElementsServicesDecorator(ElementsServicesDecoratorInterface decorator) {
        lastServicesDecorator = new WeakReference<>(decorator);
    }

    /**
     * Injection point.
     * Called with the context that the color of a tinted icon is read from, from a background thread.
     *
     * @return The context, or if it has no theme of the app, such as the application context,
     *         the context with the theme the app uses.
     */
    public static Context getThemedContext(Context context) {
        if (context.getTheme().resolveAttribute(THEME_TYPE_ATTRIBUTE, new TypedValue(), true)) {
            return context;
        }
        return new ContextThemeWrapper(context, ResourceUtils.getIdentifierOrThrow(ResourceType.STYLE,
                Utils.isDarkModeEnabled() ? "Theme.YouTube.Dark" : "Theme.YouTube.Light"));
    }

}
