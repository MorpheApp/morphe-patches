/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6842
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches.components;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.patches.ElementProtoParserPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.LithoFilterPatch.LithoFilterParameters;
import app.morphe.extension.shared.patches.components.LithoFilterPatch.LithoLogging;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

/**
 * Applies the filters of {@link LithoFilterPatch} to the elements that RenderNext draws.
 */
@SuppressWarnings("unused")
public final class RenderNextFilterPatch {

    /**
     * If a filter hid the element of the last RenderNext check on the thread.
     * The app checks the elements on several threads.
     */
    private static final ThreadLocal<Boolean> renderNextCheckFiltered = ThreadLocal.withInitial(() -> false);

    private static final ThreadLocal<byte[]> renderNextCheckElement = ThreadLocal.withInitial(() -> LithoFilterPatch.EMPTY_BYTE_ARRAY);

    /**
     * Protobuf key of the StyleSheet extension (484616221) of the element properties,
     * the stylesheet the CSS classes of the element are resolved with.
     */
    private static final ByteArrayFilterGroup STYLE_SHEET = new ByteArrayFilterGroup(
            null,
            new byte[]{(byte) 0xEA, (byte) 0x81, (byte) 0xD5, (byte) 0xB8, 0x0E}
    );

    /**
     * Protobuf key of the ClassProperties extension (503223997) of the element properties,
     * the CSS classes of the element.
     */
    private static final ByteArrayFilterGroup CLASS_PROPERTIES = new ByteArrayFilterGroup(
            null,
            new byte[]{(byte) 0xEA, (byte) 0xEB, (byte) 0xD2, (byte) 0xFF, 0x0E}
    );

    /**
     * Injection point.
     * Called when the app checks if RenderNext draws an element of a list, such as the feed, instead of Litho.
     * <p>
     * The Litho filters don't see the elements that RenderNext draws, because RenderNext keeps the components
     * of an element in its native code. An element that a filter hides as a whole, such as an ad, is drawn
     * with Litho instead, and the filter then hides it as any other element.
     * <p>
     * Litho builds the whole element before the filter hides it, and crashes if the element is styled with CSS
     * that it can't resolve. So such an element is never drawn with Litho, and its item is removed from the list.
     * The other elements are not removed here, as the filters can decide otherwise once the element is shown,
     * such as by the selected tab.
     *
     * @param element The bytes of the element, which the check reads.
     * @return The element, or empty bytes to draw the element with Litho.
     */
    public static byte[] getRenderNextElement(byte[] element) {
        byte[] checkedElement = getCheckedRenderNextElement(element);
        renderNextCheckElement.set(element);
        renderNextCheckFiltered.set(checkedElement != element);
        return checkedElement;
    }

    public static byte[] getRenderNextCheckElement() {
        return renderNextCheckElement.get();
    }

    /**
     * @return If a filter hid the element of the last RenderNext check on this thread,
     *         see {@link #getRenderNextElement(byte[])}. The element is then drawn with Litho, or removed.
     */
    public static boolean isRenderNextCheckFiltered() {
        return renderNextCheckFiltered.get();
    }

    /**
     * @return If the element is styled with CSS. If a filter matches such an element it is removed,
     *         and not drawn with Litho, see {@link #getRenderNextElement(byte[])}.
     */
    public static boolean isStyledWithCss(byte[] element) {
        return STYLE_SHEET.check(element).isFiltered() && CLASS_PROPERTIES.check(element).isFiltered();
    }

    private static byte[] getCheckedRenderNextElement(byte[] element) {
        try {
            ContextInterface context = RenderNextElementsPatch.getElementContext(element);
            if (context == null) {
                return element;
            }

            // RenderNext only has the identifier of the element, which is also the path of its root component.
            String identifier = context.patch_getIdentifier();
            StringBuilder pathBuilder = context.patch_getPathBuilder();
            LithoFilterParameters parameter = new LithoFilterParameters(
                    context, identifier, pathBuilder, null, null, element);
            if (SharedYouTubeSettings.DEBUG_LITHO.get() != LithoLogging.DISABLED) {
                Logger.printDebug(() -> "Searching RenderNext element " + parameter);
            }

            if (LithoFilterPatch.identifierSearchTree.matches(identifier, parameter)
                    || LithoFilterPatch.pathSearchTree.matches(pathBuilder, parameter)) {
                if (isStyledWithCss(element)) {
                    if (RenderNextElementsPatch.isUnknownValueRead(context)
                            || !ElementProtoParserPatch.hideCheckedElement(element)) {
                        Logger.printDebug(() -> "Not hiding element styled with CSS: " + identifier);
                        return element;
                    }
                    Logger.printDebug(() -> "Removing filtered element styled with CSS: " + identifier);
                    return LithoFilterPatch.EMPTY_BYTE_ARRAY;
                }

                Logger.printDebug(() -> "Drawing filtered element with Litho: " + identifier);
                return LithoFilterPatch.EMPTY_BYTE_ARRAY;
            }

            // An element styled with CSS is never drawn with Litho, see above.
            if (BaseCustomFilter.canFilterNestedComponent(pathBuilder, element)
                    && !isStyledWithCss(element)) {
                Logger.printDebug(() -> "Drawing element with Litho for the custom filters: " + identifier);
                return LithoFilterPatch.EMPTY_BYTE_ARRAY;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getRenderNextElement failure", ex);
        }

        return element;
    }
}
