/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6842
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RenderNode;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.Size;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch.DrawnText;
import app.morphe.extension.shared.patches.components.ContextInterface;

/**
 * Reads and changes what RenderNext draws. RenderNext draws an element with a view group for each node,
 * and the texts, images and backgrounds of the node as paint units.
 * What does not depend on the engine is in {@link ElementHostsPatch}.
 */
@SuppressWarnings("unused")
public final class RenderNextElementsPatch {

    /**
     * Interface added during patching to the RenderNext views that draw paint units,
     * and to the RenderNext layers, which are paint units that draw other paint units.
     */
    public interface PaintUnitsInterface {
        /**
         * @return The paint units drawn, in drawing order.
         */
        @Nullable
        List<?> patch_getPaintUnits();
    }

    /**
     * Interface added during patching to the RenderNext views that draw a single paint unit
     * after their other paint units, such as a text with links or a "Read more" button.
     */
    public interface SinglePaintUnitInterface {
        /**
         * @return The paint unit drawn after the other paint units of the view.
         */
        @Nullable
        Object patch_getPaintUnit();
    }

    /**
     * Interface added to the RenderNext paint unit interface during patching,
     * so every paint unit has it.
     */
    public interface PaintUnitInterface {
        /**
         * @return The bounds of the paint unit, relative to the view that draws it,
         *         or null if the app version has no bounds.
         */
        @Nullable
        Rect patch_getBounds();

        /**
         * Draws the paint unit where its bounds are, on a canvas of the view that draws it.
         */
        void patch_draw(Canvas canvas);

        /**
         * @return The id of the node that the paint unit draws.
         */
        int patch_getNodeId();
    }

    /**
     * Interface added during patching to the RenderNext layers.
     */
    public interface PaintUnitLayerInterface {
        /**
         * @return The {@link RenderNode} the layer is drawn in, which clips the layer with its outline,
         *         or null if the layer has none.
         */
        @Nullable
        Object patch_getRenderNode();

        /**
         * @return The view or the layer that draws the layer, or null if nothing draws it.
         */
        @Nullable
        Object patch_getOwner();
    }

    /**
     * Interface added during patching to the RenderNext paint unit class that draws a background color.
     */
    public interface BackgroundPaintUnitInterface {
        /**
         * @return The view or the layer that draws the paint unit, or null if nothing draws it.
         */
        @Nullable
        Object patch_getOwner();

        /**
         * @return If the paint unit has no color, border or drawable, such as the space around a badge.
         */
        boolean patch_drawsNothing();
    }

    /**
     * Interface added to the RenderNext node view classes during patching.
     */
    public interface NodeViewInterface {
        /**
         * @return The path of element keys of the node the view draws, from the node to the root of the element,
         *         such as "Key_VideoActionButtonWithVmInputController,1,0,1,0,video_action_bar_cell".
         *         Null if the view is not attached to a node tree processor.
         */
        @Nullable
        String patch_getElementKeyPath();
    }

    /**
     * Interface added during patching to the class of the parsed messages, such as a parsed element.
     */
    public interface ParsedMessageInterface {
        byte[] patch_encode();
    }

    /**
     * Interface added to the RenderNext node tree processor class during patching.
     */
    public interface NodeTreeProcessorInterface {
        /**
         * Measures the node again, and resizes its element if the size changed.
         */
        void patch_relayoutNode(int nodeId);

        /**
         * Goes on with the animation of the size of the element, if it did not end.
         */
        void patch_resumeAnimation();

        /**
         * @return The pointer of the processor in the native code of RenderNext.
         */
        long patch_getNativePointer();
    }

    /**
     * Interface added to the RenderNext root view class during patching.
     */
    public interface RootViewInterface {
        /**
         * Changes the size that the view measured itself with. Must be called while the view is measured.
         */
        void patch_setMeasuredSize(int width, int height);
    }

    /**
     * Interface added to the RenderNext text paint unit class during patching.
     */
    public interface TextPaintUnitInterface {
        /**
         * @return The text drawn, or null if the paint unit has no text yet.
         */
        @Nullable
        CharSequence patch_getText();

        /**
         * @return The layout of the text, or null if the paint unit has no text yet.
         */
        @Nullable
        Layout patch_getLayout();

        /**
         * Sets the layout the paint unit draws. The view that draws the paint unit must be invalidated.
         */
        void patch_setLayout(Layout layout);
    }

    /**
     * Interface added during patching to the RenderNext paint unit classes that draw an image,
     * such as a thumbnail, an avatar or an icon.
     */
    public interface ImagePaintUnitInterface {
        /**
         * @return The image drawn, or null if the paint unit has no image yet.
         */
        @Nullable
        Drawable patch_getDrawable();

        /**
         * @return The image sources of the paint unit, such as the current and the next image.
         *         An item is null if the paint unit has no such source.
         */
        Object[] patch_getImageSources();
    }

    /**
     * Interface added during patching to the RenderNext paint unit class that draws an animation,
     * such as the like button of a liked Short.
     */
    public interface AnimationPaintUnitInterface {
    }

    /**
     * Interface added during patching to the RenderNext paint unit class that draws an animated number,
     * such as the like count of the player.
     */
    public interface RollingNumberPaintUnitInterface {
    }

    /**
     * An image drawn by a RenderNext view.
     *
     * @param unit     The paint unit that draws the image, see {@link #drawUnit(Object, Canvas)}.
     * @param drawable The image, or null if it is not loaded yet.
     * @param bounds   Where the image is drawn, relative to the view.
     */
    public record DrawnImage(Object unit, @Nullable Drawable drawable, Rect bounds) {
    }

    /**
     * The size that a root view measured an element with.
     */
    private record ElementSize(byte[] element, int width, int height) {
    }

    /**
     * The sizes of the elements that the node tree processors draw. Used only on the main thread.
     */
    private static final Map<Object, ElementSize> measuredSizes = new WeakHashMap<>();

    /**
     * The sizes that the elements whose text over an image was measured again had before,
     * see {@link #relayoutText(View, Object)}. By the hash of the element, as the lists keep the size of
     * an element, and use it again when they show the element with another processor and root view.
     * Used only on the main thread.
     */
    private static final LruCache<Integer, ElementSize> relayoutSizes = new LruCache<>(200);

    /**
     * The first height of a Short is at least this many times its height. Not another number of lines of its title.
     */
    private static final float MIN_UNSETTLED_HEIGHT = 1.25f;

    /**
     * The start of the identifier of a Short in a grid of Shorts.
     */
    private static final String SHORTS_CELL_IDENTIFIER = "shorts_video_cell.e";

    /**
     * The start of the identifier of a video shown as a card, whose title is below the thumbnail.
     */
    private static final String CARD_IDENTIFIER = "lockup.e";

    /**
     * The sizes RenderNext first measured the Shorts of a grid with, mapped to the height it measured them with again,
     * see {@link #onShortHeightSettled(Size, int)}. Used only on the main thread.
     */
    private static final Map<Size, Integer> settledShortHeights = new HashMap<>();

    /**
     * The root views of the Shorts of the grids. Used only on the main thread.
     */
    private static final Set<View> shortRootViews = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * The element that each RenderNext node tree processor draws, as the list passed it to the processor.
     */
    private static final Map<Object, byte[]> processorElements = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The RenderNext node tree processor of each native pointer. The native code can use the pointer
     * of a deleted processor again for a new one, which then replaces it here.
     */
    private static final Map<Long, WeakReference<Object>> nativeProcessors = new ConcurrentHashMap<>();

    /**
     * The RenderNext node tree processor whose method runs on the thread, such as the one that lays out the texts
     * of its element. Not cleared when the method ends, as RenderNext lays out texts only for a processor.
     * The native code can also lay out an element by itself, see {@link #onNodeMeasured(long)}.
     */
    private static final ThreadLocal<Object> runningProcessor = new ThreadLocal<>();

    /**
     * The text context of each element, see {@link #getRunningProcessorContext()}.
     */
    private static final Map<byte[], RenderNextContext> elementContexts = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The icon of each RenderNext image source that shows an icon of the app, by the name of its type,
     * such as YTICON_OUTLINE_OVERFLOW_VERTICAL_S24.
     */
    private static final Map<Object, String> imageSourceIcons = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The drawable resource of each RenderNext image source that shows a resource of the app by its name,
     * such as yt_outline_experimental_overflow_horizontal_black_24, and not by the type of an icon.
     */
    private static final Map<Object, Integer> imageSourceResources = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The image source whose icon is being loaded on the thread.
     */
    private static final ThreadLocal<Object> loadingImageSource = new ThreadLocal<>();

    /**
     * The node tree processor of each RenderNext root view. The processor keeps its root view.
     */
    private static final Map<View, WeakReference<Object>> rootViewProcessors =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Layouts of the placeholders drawn by RenderNext text paint units -> layout of the text
     * that RenderNext laid out, see {@link #createPlaceholderLayout(Layout, CharSequence)}.
     * Placeholders are created on the layout threads of RenderNext.
     */
    private static final Map<Layout, Layout> placeholderLayouts = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Injection point.
     * The element that a RenderNext node tree processor draws from now on.
     */
    public static void setProcessorElement(Object processor, byte[] element) {
        processorElements.put(processor, element);
        if (processor instanceof NodeTreeProcessorInterface tree) {
            nativeProcessors.put(tree.patch_getNativePointer(), new WeakReference<>(processor));
        }
    }

    /**
     * Injection point.
     * Same as {@link #setProcessorElement(Object, byte[])}, for an element that is already parsed,
     * such as an item of a horizontal shelf.
     */
    public static void setProcessorParsedElement(Object processor, Object element) {
        try {
            if (element instanceof ParsedMessageInterface message) {
                setProcessorElement(processor, message.patch_encode());
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setProcessorParsedElement failure", ex);
        }
    }

    /**
     * Injection point.
     * The root view that a RenderNext node tree processor draws its element in.
     */
    public static void setProcessorRootView(Object processor, View rootView) {
        rootViewProcessors.put(rootView, new WeakReference<>(processor));
    }

    /**
     * Injection point.
     * Called on the main thread after RenderNext attached a node tree processor to the root view that draws its element.
     * <p>
     * RenderNext animates the size of an element if the width of the list changes, such as when exiting fullscreen.
     * If the element is scrolled out of the list meanwhile, the animation stops, and RenderNext does not always
     * go on with it when the list shows the element again, which cuts off the element at the height it had then.
     */
    public static void onProcessorAttached(Object processor) {
        try {
            if (processor instanceof NodeTreeProcessorInterface tree) {
                tree.patch_resumeAnimation();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onProcessorAttached failure", ex);
        }
    }

    /**
     * RenderNext keeps the properties of the element in its native code, such as the accessibility label,
     * so the views only show what they draw. The element tells which element a root view is.
     *
     * @return The element that a RenderNext root view draws, or null if the view is not a RenderNext root view.
     */
    @Nullable
    public static byte[] getRootViewElement(@Nullable View view) {
        Object processor = getRootViewProcessor(view);
        return processor == null ? null : processorElements.get(processor);
    }

    /**
     * @return The node tree processor that draws an element in a RenderNext root view,
     *         or null if the view is not a RenderNext root view.
     */
    @Nullable
    public static Object getRootViewProcessor(@Nullable View view) {
        WeakReference<Object> processor = view == null ? null : rootViewProcessors.get(view);
        return processor == null ? null : processor.get();
    }

    /**
     * Injection point.
     * A method of a RenderNext node tree processor runs on the thread.
     */
    public static void setRunningProcessor(Object processor) {
        runningProcessor.set(processor);
    }

    /**
     * Injection point.
     * Called before the native code of RenderNext measures a node, such as a text, with the Java code of the app.
     * If the data of an element changes, such as the vote of the user, the native code lays out the element
     * from the thread that changed the data, without a method of its processor. That thread has no processor,
     * or the one of another element, so the processor is found by its native pointer.
     */
    public static void onNodeMeasured(long nativePointer) {
        WeakReference<Object> reference = nativeProcessors.get(nativePointer);
        Object processor = reference == null ? null : reference.get();
        if (processor != null) {
            runningProcessor.set(processor);
        }
    }

    /**
     * The context of a RenderNext element, such as of a text that RenderNext lays out. RenderNext keeps
     * the components of an element in its native code, so the identifier and the path are the identifier
     * of the whole element, such as comment_thread.eml-js-fe, and not of the component that shows the text
     * as with Litho.
     */
    private static final class RenderNextContext implements ContextInterface {
        private final String identifier;
        /** If a value was read that RenderNext does not give, so what was decided with it can be wrong. */
        private volatile boolean unknownValueRead;

        RenderNextContext(String identifier) {
            this.identifier = identifier;
        }

        @Override
        public String patch_getIdentifier() {
            return identifier;
        }

        @Override
        public StringBuilder patch_getPathBuilder() {
            return new StringBuilder(identifier).append('|');
        }

        @Nullable
        @Override
        public Integer patch_getHeightConstraint() {
            unknownValueRead = true;
            return null;
        }

        @Nullable
        @Override
        public Object patch_getHorizontalCollectionSwipeProtector() {
            unknownValueRead = true;
            return null;
        }
    }

    /**
     * @return If a value that RenderNext does not give was read from the context, such as the one that tells
     *         if the element is in the Home feed. Litho gives it, so a filter can decide otherwise with Litho.
     */
    public static boolean isUnknownValueRead(@Nullable ContextInterface context) {
        return context instanceof RenderNextContext renderNextContext && renderNextContext.unknownValueRead;
    }

    /**
     * @return If the context is of a text that RenderNext lays out, see {@link #getRunningProcessorContext()}.
     */
    public static boolean isRenderNextContext(@Nullable ContextInterface context) {
        return context instanceof RenderNextContext;
    }

    /**
     * @return The context of the element that the RenderNext node tree processor running on the thread draws,
     *         or null if no processor runs on the thread or its element has no identifier.
     */
    @Nullable
    public static ContextInterface getRunningProcessorContext() {
        Object processor = runningProcessor.get();
        byte[] element = processor == null ? null : processorElements.get(processor);
        return element == null ? null : getElementContext(element);
    }

    /**
     * @return The RenderNext node tree processor running on the thread, or null if none runs on it.
     */
    @Nullable
    public static Object getRunningProcessor() {
        return runningProcessor.get();
    }

    /**
     * @return The context of a RenderNext element, with the identifier of the whole element as the identifier
     *         and the path, see {@link RenderNextContext}. Null if the element has no identifier.
     */
    @Nullable
    public static ContextInterface getElementContext(byte[] element) {
        RenderNextContext context = elementContexts.get(element);
        if (context == null) {
            String identifier = findElementIdentifier(element);
            if (identifier == null) {
                return null;
            }
            context = new RenderNextContext(identifier);
            elementContexts.put(element, context);
        }
        return context;
    }

    private static boolean isIdentifierChar(int c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '_' || c == '-' || c == '.';
    }

    /**
     * @return The identifier of an element, such as video_metadata.eml-fe, which is the start of the first text
     *         with a template name, such as video_metadata.eml-fe|e9138002c0b28eb4, or lockup.e-w|a8d3a40ddfa892c1
     *         of a newer A/B test. Null if none is found.
     */
    @Nullable
    public static String findElementIdentifier(byte[] element) {
        for (int index = indexOfTemplateExtension(element, 0); index >= 0;
             index = indexOfTemplateExtension(element, index + 1)) {
            int end = index + TEMPLATE_EXTENSION.length;
            if (end + 1 < element.length && element[end] == 'm' && element[end + 1] == 'l') {
                end += 2;
            } else if (end < element.length && element[end] != '-' && element[end] != '|') {
                // Another text, such as a file name.
                continue;
            }
            while (end < element.length && isIdentifierChar(element[end])) {
                end++;
            }
            if (end >= element.length || element[end] != '|') {
                continue;
            }
            // The printable bytes after the separator, which can go on past the end of the text.
            int printableEnd = end + 1;
            while (printableEnd < element.length
                    && element[printableEnd] >= 0x20 && element[printableEnd] < 0x7f) {
                printableEnd++;
            }
            // The byte before a text is its length, which can be a letter or a digit,
            // so the start of the text is the first one whose length ends the text after the separator.
            int start = index;
            while (start > 0 && isIdentifierChar(element[start - 1])) {
                start--;
            }
            for (int textStart = start; textStart <= index; textStart++) {
                if (textStart > 0) {
                    int textEnd = textStart + (element[textStart - 1] & 0xff);
                    if (textEnd > end && textEnd <= printableEnd) {
                        start = textStart;
                        break;
                    }
                }
            }
            return new String(element, start, end - start, StandardCharsets.US_ASCII);
        }
        return null;
    }

    /**
     * Start of the extension of the template names, which is ".eml", or ".e" in a newer A/B test.
     */
    private static final byte[] TEMPLATE_EXTENSION = ".e".getBytes(StandardCharsets.US_ASCII);

    private static int indexOfTemplateExtension(byte[] bytes, int from) {
        outer:
        for (int i = from, last = bytes.length - TEMPLATE_EXTENSION.length; i <= last; i++) {
            for (int j = 0; j < TEMPLATE_EXTENSION.length; j++) {
                if (bytes[i + j] != TEMPLATE_EXTENSION[j]) {
                    continue outer;
                }
            }
            return i;
        }
        return -1;
    }

    /**
     * @return The path of element keys of the node a RenderNext node view draws, see
     *         {@link NodeViewInterface#patch_getElementKeyPath()}. Null if the view is not a RenderNext node view,
     *         or the app version has no key paths.
     */
    @Nullable
    public static String getElementKeyPath(@Nullable View view) {
        return view instanceof NodeViewInterface node ? node.patch_getElementKeyPath() : null;
    }

    /**
     * @return The RenderNext root view of a node view, which draws the element, or null if the view is not drawn by RenderNext.
     */
    @Nullable
    public static View getRootView(View view) {
        if (!(view instanceof PaintUnitsInterface)) {
            return null;
        }
        View root = view;
        while (root.getParent() instanceof PaintUnitsInterface && root.getParent() instanceof View parent) {
            root = parent;
        }
        return root;
    }

    /**
     * @return If the object is a RenderNext view, see {@link ElementHostsPatch#isElementHost(Object)}.
     */
    public static boolean isRenderNextView(@Nullable Object object) {
        return object instanceof View && object instanceof PaintUnitsInterface;
    }

    /**
     * Injection point.
     * Called when the icon of an image source is loaded, before {@link #setLoadingIcon(Object)}
     * or {@link #setLoadingResource(int)}.
     */
    public static void setLoadingImageSource(Object source) {
        loadingImageSource.set(source);
    }

    /**
     * Injection point.
     *
     * @param iconType The type of the icon of the image source that is loaded, whose name is the icon.
     */
    public static void setLoadingIcon(@Nullable Object iconType) {
        Object source = loadingImageSource.get();
        loadingImageSource.remove();
        if (source != null && iconType != null) {
            imageSourceIcons.put(source, iconType.toString());
        }
    }

    /**
     * Injection point.
     *
     * @param resourceId The drawable resource that the image source that is loaded names, or 0 if it names none.
     */
    public static void setLoadingResource(int resourceId) {
        Object source = loadingImageSource.get();
        loadingImageSource.remove();
        if (source != null && resourceId != 0) {
            imageSourceResources.put(source, resourceId);
        }
    }

    /**
     * @return The names of the drawable resources of an image paint unit, such as
     *         yt_outline_experimental_overflow_horizontal_black_24. Some elements name the resource of an icon
     *         instead of its type, see {@link #getImageIcons(Object)}. Empty if the image is not a resource
     *         of the app, or not loaded yet.
     */
    public static List<String> getImageResourceNames(Object unit) {
        if (!(unit instanceof ImagePaintUnitInterface imageUnit)) {
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        for (Object source : imageUnit.patch_getImageSources()) {
            Integer resourceId = source != null ? imageSourceResources.get(source) : null;
            if (resourceId != null) {
                names.add(Utils.getContext().getResources().getResourceEntryName(resourceId));
            }
        }
        return names;
    }

    /**
     * @return The names of the icon types of an image paint unit, such as YTICON_OUTLINE_OVERFLOW_VERTICAL_S24.
     *         Empty if the image is not an icon of the app, such as a thumbnail, or not loaded yet.
     */
    public static List<String> getImageIcons(Object unit) {
        if (!(unit instanceof ImagePaintUnitInterface imageUnit)) {
            return Collections.emptyList();
        }
        List<String> icons = new ArrayList<>();
        for (Object source : imageUnit.patch_getImageSources()) {
            String icon = source != null ? imageSourceIcons.get(source) : null;
            if (icon != null) {
                icons.add(icon);
            }
        }
        return icons;
    }

    /**
     * @return The images drawn by a RenderNext view itself, not by its child views, and where they are drawn.
     *         Empty if the view is not a RenderNext view, as Litho shows its images with child views.
     */
    public static List<DrawnImage> getDrawnImages(@Nullable View view) {
        if (!(view instanceof PaintUnitsInterface paintUnits)) {
            return Collections.emptyList();
        }
        List<DrawnImage> drawnImages = new ArrayList<>();
        forEachDrawnUnit(paintUnits, unit -> {
            if (unit instanceof ImagePaintUnitInterface imageUnit) {
                drawnImages.add(new DrawnImage(unit, imageUnit.patch_getDrawable(), getBounds(view, unit)));
            }
        });
        return drawnImages;
    }

    /**
     * @return If the paint unit is a RenderNext background that draws nothing, such as the space around a badge,
     *         which is not part of what is shown.
     */
    public static boolean isEmptyBackground(Object unit) {
        return unit instanceof BackgroundPaintUnitInterface background && background.patch_drawsNothing();
    }

    /**
     * @return If the RenderNext paint unit draws an animated number, such as the like count of the player.
     */
    public static boolean isRollingNumber(Object unit) {
        return unit instanceof RollingNumberPaintUnitInterface;
    }

    /**
     * @return If the RenderNext paint unit draws an animation, such as the like button of a liked Short.
     */
    public static boolean isAnimation(Object unit) {
        return unit instanceof AnimationPaintUnitInterface;
    }

    /**
     * @return The paint units drawn by a RenderNext view itself, not by its child views, in drawing order,
     *         such as its texts, images and backgrounds. The paint units of its layers are included,
     *         not the layers. Empty if the view is not a RenderNext view.
     */
    public static List<Object> getDrawnUnits(@Nullable View view) {
        if (!(view instanceof PaintUnitsInterface paintUnits)) {
            return Collections.emptyList();
        }
        List<Object> drawnUnits = new ArrayList<>();
        forEachDrawnUnit(paintUnits, drawnUnits::add);
        return drawnUnits;
    }

    /**
     * @return If the RenderNext view still draws the paint unit itself.
     */
    public static boolean isDrawnBy(@Nullable View view, Object unit) {
        return view instanceof PaintUnitsInterface paintUnits && isDrawnBy(paintUnits, unit);
    }

    /**
     * Draws a paint unit of a RenderNext view where its bounds are, so the canvas must start
     * where the view starts. Does nothing if the object is not a paint unit.
     * A paint unit inside a layer also draws in the coordinates of the view: a layer records its paint units
     * in its own render node, moved back by the position of the layer, and draws the render node there.
     */
    public static void drawUnit(Object unit, Canvas canvas) {
        if (unit instanceof PaintUnitInterface paintUnit) {
            paintUnit.patch_draw(canvas);
        }
    }

    /**
     * @return The layout of a RenderNext text paint unit, or null if the object is not a text paint unit
     *         or has no text yet.
     */
    @Nullable
    public static Layout getTextLayout(@Nullable Object unit) {
        return unit instanceof TextPaintUnitInterface textUnit ? textUnit.patch_getLayout() : null;
    }

    /**
     * Sets the layout a RenderNext text paint unit draws, such as a layout of another text with the same size.
     * Does nothing if the object is not a text paint unit. The view that draws the paint unit must be invalidated.
     * RenderNext sets the layout again when it lays out the text again.
     */
    public static void setTextLayout(@Nullable Object unit, Layout layout) {
        if (unit instanceof TextPaintUnitInterface textUnit) {
            textUnit.patch_setLayout(layout);
        }
    }

    /**
     * Measures a RenderNext text again, and resizes its element if the text size changed.
     * RenderNext sometimes also adds the position of a text over an image to the height of the element, such as
     * the title over the thumbnail of a Short, which leaves an empty space below it. The element keeps its height then,
     * as the number of lines of such a text does not change it. The cards always change their height.
     * Must be called on the main thread.
     *
     * @param view The view that draws the text paint unit.
     */
    public static void relayoutText(View view, Object unit) {
        View root = getRootView(view);
        if (getRootViewProcessor(root) instanceof NodeTreeProcessorInterface tree
                && unit instanceof PaintUnitInterface paintUnit) {
            ElementSize size = measuredSizes.get(tree);
            byte[] element = processorElements.get(tree);
            Rect textBounds = getBoundsInRoot(root, view, getBounds(view, unit));
            // The cards can have an image behind the texts below the thumbnail, such as the avatar glow or the blurred
            // thumbnail of an A/B test. The lines of these texts change the height of the card.
            String identifier = findElementIdentifier(element);
            final boolean isCard = identifier != null && identifier.startsWith(CARD_IDENTIFIER);
            final boolean overImage = !isCard && isOverImage(root, textBounds);
            // The list can pass the same element again.
            final boolean measured = size != null && Arrays.equals(size.element, element);
            if (overImage && measured && getRelayoutSize(element) == null) {
                relayoutSizes.put(Arrays.hashCode(element), size);
            }
            Logger.printDebug(() -> "Measuring text again of RenderNext element: " + describeElement(element)
                    + " size: " + root.getMeasuredWidth() + 'x' + root.getMeasuredHeight()
                    + " over image: " + overImage + " size known: " + measured + " text: " + textBounds
                    + " images: " + getImageBounds(root));
            tree.patch_relayoutNode(paintUnit.patch_getNodeId());
        }
    }

    private static Rect getBoundsInRoot(View root, View view, Rect bounds) {
        while (view != root && view.getParent() instanceof View parent) {
            bounds.offset(view.getLeft(), view.getTop());
            view = parent;
        }
        return bounds;
    }

    /**
     * The image can be drawn by another view of the element than the text.
     *
     * @param bounds Where a paint unit is drawn, relative to the view.
     * @return If the paint unit is drawn within an image that the view or its child views draw.
     */
    private static boolean isOverImage(View view, Rect bounds) {
        for (DrawnImage image : getDrawnImages(view)) {
            if (image.bounds().contains(bounds)) {
                return true;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                Rect childBounds = new Rect(bounds);
                childBounds.offset(-child.getLeft(), -child.getTop());
                if (isOverImage(child, childBounds)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * @return Where the view and its child views draw images, each relative to the view that draws it, for the logs.
     */
    private static String getImageBounds(View view) {
        StringBuilder bounds = new StringBuilder();
        for (DrawnImage image : getDrawnImages(view)) {
            bounds.append(image.bounds().toShortString()).append(image.drawable() == null ? "empty " : " ");
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                bounds.append(getImageBounds(group.getChildAt(i)));
            }
        }
        return bounds.toString();
    }

    /**
     * @return The identifier and the hash of the element, which tells the elements of a list apart in the logs.
     */
    public static String describeElement(byte[] element) {
        return findElementIdentifier(element) + '@' + Integer.toHexString(Arrays.hashCode(element));
    }

    /**
     * @return The size that the element had before its text was measured again, or null if it was not.
     */
    @Nullable
    private static ElementSize getRelayoutSize(byte[] element) {
        if (relayoutSizes.size() == 0) {
            return null;
        }
        ElementSize size = relayoutSizes.get(Arrays.hashCode(element));
        return size != null && Arrays.equals(size.element, element) ? size : null;
    }

    /**
     * Injection point.
     * Called on the main thread after a RenderNext root view measured itself.
     */
    public static void onRootViewMeasured(View root) {
        try {
            Object processor = getRootViewProcessor(root);
            byte[] element = processor == null ? null : processorElements.get(processor);
            final int width = root.getMeasuredWidth();
            final int height = root.getMeasuredHeight();
            if (element == null || width == 0 || height == 0) {
                return;
            }
            ElementSize size = getRelayoutSize(element);
            if (size != null && size.width == width && height > size.height
                    && root instanceof RootViewInterface rootView) {
                Logger.printDebug(() -> "Kept height of RenderNext element: " + size.height + " instead of: " + height
                        + " element: " + describeElement(element));
                rootView.patch_setMeasuredSize(size.width, size.height);
                return;
            }
            String identifier = findElementIdentifier(element);
            final boolean isShort = identifier != null && identifier.startsWith(SHORTS_CELL_IDENTIFIER);
            if (isShort) {
                shortRootViews.add(root);
                Integer settledHeight = settledShortHeights.get(new Size(width, height));
                if (settledHeight != null && root instanceof RootViewInterface rootView) {
                    Logger.printDebug(() -> "Settled height of RenderNext element: " + settledHeight + " instead of: "
                            + height + " element: " + describeElement(element));
                    rootView.patch_setMeasuredSize(width, settledHeight);
                    return;
                }
            }
            ElementSize measured = measuredSizes.get(processor);
            if (measured == null || measured.element != element || measured.width != width || measured.height != height) {
                if (measured != null && measured.width == width && measured.height != height
                        && Arrays.equals(measured.element, element)) {
                    Logger.printDebug(() -> "Height of RenderNext element changed from: " + measured.height
                            + " to: " + height + " element: " + describeElement(element));
                    if (isShort && measured.height > height * MIN_UNSETTLED_HEIGHT) {
                        onShortHeightSettled(new Size(width, measured.height), height);
                    }
                }
                measuredSizes.put(processor, new ElementSize(element, width, height));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRootViewMeasured failure", ex);
        }
    }

    /**
     * RenderNext first adds the position of the title over the thumbnail to the height of a Short, and measures
     * the Short again a moment later without it. Sometimes it does not measure it again, which leaves an empty
     * space below the row of the Short. All Shorts of a grid have the same size, so the height
     * of the Shorts that were measured again is used for the others.
     */
    private static void onShortHeightSettled(Size unsettled, int height) {
        if (settledShortHeights.put(unsettled, height) != null) {
            return;
        }
        for (View shortRoot : shortRootViews) {
            if (shortRoot != null && shortRoot.isAttachedToWindow()
                    && shortRoot.getMeasuredWidth() == unsettled.getWidth()
                    && shortRoot.getMeasuredHeight() == unsettled.getHeight()) {
                // Not during the layout that measures the Shorts.
                shortRoot.post(shortRoot::requestLayout);
            }
        }
    }

    /**
     * Draws another text in place of the text of a RenderNext text paint unit, laid out with the same paint
     * and in the same width and number of lines, until RenderNext lays out the text again.
     * RenderNext lays out its elements in its native code, so a text can't be laid out bigger than it was.
     * Must be called on the main thread.
     *
     * @param view            The view that draws the paint unit, which is invalidated.
     * @param layout          The current layout of the paint unit, see {@link #getTextLayout(Object)}.
     * @param allowEllipsized If the new text can be replaced even if it is cut with an ellipsis
     *                        in the bounds while the text was not.
     * @return If the text was replaced. Not replaced if the new text does not fit, and is cut with an ellipsis
     *         while the text was not (unless ellipsized replacements are allowed),
     *         or if RenderNext laid out the paint unit again meanwhile.
     */
    public static boolean replaceText(View view, Object unit, Layout layout, CharSequence newText,
                                      boolean allowEllipsized) {
        // A placeholder is replaced in the bounds of the text it's drawn in place of.
        Layout placeholderLayout = placeholderLayouts.get(layout);
        Layout laidOutLayout = placeholderLayout != null ? placeholderLayout : layout;
        Layout newLayout = buildLayout(newText, laidOutLayout);
        if ((!allowEllipsized && isEllipsized(newLayout) && !isEllipsized(laidOutLayout))
                || getTextLayout(unit) != layout) {
            return false;
        }
        setTextLayout(unit, newLayout);
        invalidateDrawnUnit(view, unit);
        return true;
    }

    /**
     * @return A layout of a placeholder drawn by a RenderNext text paint unit in place of the text of the layout,
     *         in the same width and number of lines. The text is drawn again with
     *         {@link #restorePlaceholderText(View, Object, Layout)}, and a text that replaces the placeholder
     *         with {@link #replaceText(View, Object, Layout, CharSequence, boolean)} is laid out in the bounds of the text.
     */
    public static Layout createPlaceholderLayout(Layout layout, CharSequence placeholder) {
        Layout placeholderLayout = buildLayout(placeholder, layout);
        placeholderLayouts.put(placeholderLayout, layout);
        return placeholderLayout;
    }

    /**
     * @return If the layout is a placeholder, see {@link #createPlaceholderLayout(Layout, CharSequence)}.
     */
    public static boolean isPlaceholderLayout(Layout layout) {
        return placeholderLayouts.containsKey(layout);
    }

    /**
     * Draws again the text of a RenderNext text paint unit in place of its placeholder,
     * see {@link #createPlaceholderLayout(Layout, CharSequence)}. Must be called on the main thread.
     *
     * @param view   The view that draws the paint unit, which is invalidated.
     * @param layout The current layout of the paint unit, see {@link #getTextLayout(Object)}.
     * @return If the layout was a placeholder, and the text is drawn again.
     */
    public static boolean restorePlaceholderText(View view, Object unit, Layout layout) {
        Layout laidOutLayout = placeholderLayouts.get(layout);
        if (laidOutLayout == null || getTextLayout(unit) != layout) {
            return false;
        }
        setTextLayout(unit, laidOutLayout);
        invalidateDrawnUnit(view, unit);
        return true;
    }

    /**
     * Draws a RenderNext view again after a paint unit it draws changed. The layers that draw the paint unit
     * keep what they have drawn until their display list is discarded, such as the cells of the Shorts shelves.
     */
    private static void invalidateDrawnUnit(View view, Object unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view instanceof PaintUnitsInterface paintUnits) {
            forEachLayer(paintUnits, (layer, renderNode) -> {
                if (layer instanceof PaintUnitsInterface layerUnits && isDrawnBy(layerUnits, unit)) {
                    renderNode.discardDisplayList();
                }
            });
        }
        view.invalidate();
    }

    /**
     * @return A layout of the text with the same paint, width and number of lines as the layout,
     *         cut with an ellipsis if the text does not fit.
     */
    private static Layout buildLayout(CharSequence text, Layout layout) {
        return StaticLayout.Builder.obtain(text, 0, text.length(), layout.getPaint(), layout.getWidth())
                .setAlignment(layout.getAlignment())
                .setLineSpacing(layout.getSpacingAdd(), layout.getSpacingMultiplier())
                .setIncludePad(layout.getTopPadding() != 0 || layout.getBottomPadding() != 0)
                .setEllipsize(TextUtils.TruncateAt.END)
                .setMaxLines(layout.getLineCount())
                .build();
    }

    private static boolean isEllipsized(Layout layout) {
        for (int line = 0, count = layout.getLineCount(); line < count; line++) {
            if (layout.getEllipsisCount(line) > 0) {
                return true;
            }
        }
        return false;
    }

    /**
     * Calls the action for every text drawn by the RenderNext views of the elements, with the view that draws it,
     * including the views that are not attached, such as the recycled views of lists.
     * Must be called on the main thread.
     */
    public static void forEachRenderNextDrawnText(BiConsumer<View, DrawnText> action) {
        List<View> rootViews;
        synchronized (rootViewProcessors) {
            rootViews = new ArrayList<>(rootViewProcessors.keySet());
        }
        for (View rootView : rootViews) {
            forEachDrawnText(rootView, action);
        }
    }

    private static void forEachDrawnText(View view, BiConsumer<View, DrawnText> action) {
        if (view instanceof PaintUnitsInterface) {
            for (DrawnText text : ElementHostsPatch.getDrawnTexts(view)) {
                action.accept(view, text);
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                forEachDrawnText(group.getChildAt(i), action);
            }
        }
    }

    /**
     * @return The RenderNext view on screen that draws the paint unit itself, or null if there is none.
     */
    @Nullable
    public static View findDrawingView(Object unit) {
        List<View> rootViews;
        synchronized (rootViewProcessors) {
            rootViews = new ArrayList<>(rootViewProcessors.keySet());
        }
        for (View rootView : rootViews) {
            View view = findDrawingView(rootView, unit);
            if (view != null) {
                return view;
            }
        }
        return null;
    }

    @Nullable
    private static View findDrawingView(View view, Object unit) {
        if (isDrawnBy(view, unit)) {
            return view;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View drawingView = findDrawingView(group.getChildAt(i), unit);
                if (drawingView != null) {
                    return drawingView;
                }
            }
        }
        return null;
    }

    /**
     * @return The view that draws a RenderNext background paint unit,
     *         or null if the object is not such a paint unit or no view draws it.
     */
    @Nullable
    public static View getBackgroundView(@Nullable Object unit) {
        Object owner = unit instanceof BackgroundPaintUnitInterface background ? background.patch_getOwner() : null;
        while (owner instanceof PaintUnitLayerInterface layer) {
            owner = layer.patch_getOwner();
        }
        return owner instanceof View view ? view : null;
    }

    /**
     * Draws a RenderNext view again with its layers, which otherwise keep what they have drawn.
     */
    public static void invalidateWithLayers(View view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view instanceof PaintUnitsInterface paintUnits) {
            forEachLayer(paintUnits, (layer, renderNode) -> renderNode.discardDisplayList());
        }
        view.invalidate();
    }

    /**
     * @return If a layer of a RenderNext view clips to its outline and covers the bounds,
     *         such as the rounded corners of a thumbnail or a card.
     */
    public static boolean hasClippedLayer(View view, Rect bounds, int tolerance) {
        boolean[] found = {false};
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && view instanceof PaintUnitsInterface paintUnits) {
            forEachLayer(paintUnits, (layer, renderNode) -> found[0] |= renderNode.getClipToOutline()
                    && ElementHostsPatch.coversBounds(getBounds(view, layer), bounds, tolerance));
        }
        return found[0];
    }

    /**
     * @return If the paint unit has its own bounds in this app version, see {@link #getBounds(View, Object)}.
     */
    public static boolean hasBounds(@Nullable Object unit) {
        return unit instanceof PaintUnitInterface paintUnit && paintUnit.patch_getBounds() != null;
    }

    /**
     * @return The bounds of a paint unit, relative to the view that draws it.
     *         The whole view if the paint unit has no bounds in this app version.
     */
    public static Rect getBounds(View view, Object unit) {
        Rect bounds = unit instanceof PaintUnitInterface paintUnit ? paintUnit.patch_getBounds() : null;
        return bounds != null
                ? new Rect(bounds)
                : new Rect(0, 0, view.getWidth(), view.getHeight());
    }

    /**
     * @return The paint units drawn by a RenderNext view or layer, in drawing order, or null if none.
     */
    @Nullable
    private static List<?> getPaintUnits(PaintUnitsInterface paintUnits) {
        List<?> units = paintUnits.patch_getPaintUnits();
        if (!(paintUnits instanceof SinglePaintUnitInterface single)) {
            return units;
        }
        Object unit = single.patch_getPaintUnit();
        if (unit == null) {
            return units;
        }
        if (units == null || units.isEmpty()) {
            return Collections.singletonList(unit);
        }
        List<Object> allUnits = new ArrayList<>(units.size() + 1);
        allUnits.addAll(units);
        allUnits.add(unit);
        return allUnits;
    }

    /**
     * Calls the action for every paint unit drawn by a RenderNext view or layer, in drawing order.
     * The paint units of the layers are given, which have bounds relative to the view too, and not the layers.
     */
    private static void forEachDrawnUnit(PaintUnitsInterface paintUnits, Consumer<Object> action) {
        List<?> units = getPaintUnits(paintUnits);
        if (units == null) {
            return;
        }
        for (Object unit : units) {
            if (unit instanceof PaintUnitsInterface layer) {
                forEachDrawnUnit(layer, action);
            } else if (unit != null) {
                action.accept(unit);
            }
        }
    }

    /**
     * Calls the action for every layer of a RenderNext view or layer that is drawn in a render node.
     */
    @RequiresApi(Build.VERSION_CODES.Q)
    private static void forEachLayer(PaintUnitsInterface paintUnits, BiConsumer<Object, RenderNode> action) {
        List<?> units = getPaintUnits(paintUnits);
        if (units == null) {
            return;
        }
        for (Object unit : units) {
            if (unit instanceof PaintUnitLayerInterface layer
                    && layer.patch_getRenderNode() instanceof RenderNode renderNode) {
                action.accept(unit, renderNode);
            }
            if (unit instanceof PaintUnitsInterface layer) {
                forEachLayer(layer, action);
            }
        }
    }

    private static boolean isDrawnBy(PaintUnitsInterface paintUnits, Object unit) {
        List<?> units = getPaintUnits(paintUnits);
        if (units == null) {
            return false;
        }
        for (Object item : units) {
            if (item == unit || (item instanceof PaintUnitsInterface layer && isDrawnBy(layer, unit))) {
                return true;
            }
        }
        return false;
    }

    /** The background of a text, such as of a badge, is at most this many times as tall as the text. */
    private static final int MAX_BACKGROUND_HEIGHT_OF_TEXT = 2;

    /**
     * @return The texts of the paint units drawn by a RenderNext view itself, see {@link ElementHostsPatch#getTexts(View)}.
     */
    static List<CharSequence> getTexts(PaintUnitsInterface paintUnits) {
        List<CharSequence> texts = new ArrayList<>();
        forEachDrawnUnit(paintUnits, unit -> {
            CharSequence text = unit instanceof TextPaintUnitInterface textUnit ? textUnit.patch_getText() : null;
            if (text != null) {
                texts.add(text);
            }
        });
        return texts;
    }

    /**
     * @return The texts drawn by a RenderNext view itself and their bounds,
     *         see {@link ElementHostsPatch#getDrawnTexts(View)}.
     */
    static List<DrawnText> getDrawnTexts(View view, PaintUnitsInterface paintUnits) {
        List<DrawnText> drawnTexts = new ArrayList<>();
        forEachDrawnUnit(paintUnits, unit -> {
            CharSequence text = unit instanceof TextPaintUnitInterface textUnit ? textUnit.patch_getText() : null;
            if (text != null) {
                drawnTexts.add(new DrawnText(text, getBounds(view, unit), unit));
            }
        });
        return drawnTexts;
    }

    /**
     * @return Where a RenderNext view draws its texts and images, see {@link ElementHostsPatch#getDrawnBounds(View)}.
     */
    static List<Rect> getDrawnBounds(View view, PaintUnitsInterface paintUnits) {
        List<Rect> drawnBounds = new ArrayList<>();
        for (DrawnText text : getDrawnTexts(view, paintUnits)) {
            drawnBounds.add(new Rect(text.bounds()));
        }
        for (DrawnImage image : getDrawnImages(view)) {
            drawnBounds.add(new Rect(image.bounds()));
        }
        return drawnBounds;
    }

    /**
     * @return A hash of the paint units drawn by a RenderNext view itself, and of their loaded images,
     *         see {@link ElementHostsPatch#getDrawnContentHash(View)}.
     */
    static int getDrawnUnitsHash(PaintUnitsInterface paintUnits) {
        int[] hash = {0};
        forEachDrawnUnit(paintUnits, unit -> {
            hash[0] = 31 * hash[0] + System.identityHashCode(unit);
            if (unit instanceof ImagePaintUnitInterface imageUnit) {
                hash[0] = 31 * hash[0] + System.identityHashCode(imageUnit.patch_getDrawable());
            }
        });
        return hash[0];
    }

    /**
     * @return Where a text is drawn with its background, see {@link ElementHostsPatch#getTextBackgroundBounds(View, DrawnText)}.
     */
    static Rect getTextBackgroundBounds(View view, DrawnText text) {
        Rect bounds = new Rect(text.bounds());
        Rect textBounds = text.bounds();
        if (textBounds.isEmpty()) {
            return bounds;
        }
        for (Object unit : getDrawnUnits(view)) {
            if (unit instanceof TextPaintUnitInterface || unit instanceof ImagePaintUnitInterface
                    || isEmptyBackground(unit)) {
                continue;
            }
            Rect unitBounds = getBounds(view, unit);
            if (unitBounds.contains(textBounds)
                    && unitBounds.height() <= textBounds.height() * MAX_BACKGROUND_HEIGHT_OF_TEXT) {
                bounds.union(unitBounds);
            }
        }
        return bounds;
    }
}
