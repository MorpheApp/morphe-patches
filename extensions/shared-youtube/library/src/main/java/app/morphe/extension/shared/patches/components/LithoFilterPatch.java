/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.shared.patches.components;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.WireFormat;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringTrieSearch;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.ElementProtoParserPatch;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;

@SuppressWarnings("unused")
public final class LithoFilterPatch {

    /**
     * What {@link SharedYouTubeSettings#DEBUG_LITHO} logs of each Litho component and RenderNext element.
     */
    public enum LithoLogging {
        DISABLED,
        /**
         * Identifier, accessibility and path.
         */
        PATH,
        /**
         * Identifier, accessibility, path and the strings of the buffer.
         */
        PATH_AND_BUFFER
    }

    /**
     * Simple wrapper to pass the litho parameters through the prefix search,
     * computing accessibility string and buffer ascii strings lazily only when needed.
     */
    private static final class LithoFilterParameters {
        final ContextInterface contextInterface;
        final String identifier;
        final CharSequence path;
        @Nullable
        private final String accessibilityId;
        @Nullable
        private final String accessibilityText;
        private String accessibility;
        @Nullable
        private final Object element;
        @Nullable
        private byte[] buffer;
        private BufferAsciiStrings asciiStrings;

        LithoFilterParameters(ContextInterface contextInterface,
                              String identifier,
                              CharSequence path,
                              @Nullable String accessibilityId,
                              @Nullable String accessibilityText,
                              @Nullable Object element) {
            this.contextInterface = contextInterface;
            this.identifier = identifier;
            this.path = path;
            this.accessibilityId = accessibilityId;
            this.accessibilityText = accessibilityText;
            this.element = element;
        }

        /**
         * The bytes of the element are encoded from its native message only when a filter
         * of a matched identifier or path needs them. Every layout converts all its elements,
         * and encoding each of them made every layout much slower.
         */
        public byte[] buffer() {
            if (buffer == null) {
                byte[] bytes;
                if (element instanceof byte[] elementBytes) {
                    bytes = elementBytes;
                } else if (element instanceof ElementBytesInterface elementBytes) {
                    bytes = elementBytes.patch_getElementBytes();
                } else {
                    bytes = null;
                }
                // Use an empty buffer if there is none, so the litho id/path filters that do not use a buffer still work.
                buffer = bytes == null ? EMPTY_BYTE_ARRAY : bytes;
            }
            return buffer;
        }

        public String accessibility() {
            if (accessibility == null) {
                if (accessibilityText != null && !accessibilityText.isBlank()) {
                    accessibility = accessibilityId + '|' + accessibilityText;
                } else if (accessibilityId != null && !accessibilityId.isBlank()) {
                    accessibility = accessibilityId;
                } else {
                    accessibility = "";
                }
            }
            return accessibility;
        }

        public BufferAsciiStrings asciiStrings() {
            if (asciiStrings == null) {
                asciiStrings = new BufferAsciiStrings(buffer());
            }
            return asciiStrings;
        }

        @NonNull
        @Override
        public String toString() {
            String acc = accessibility();
            StringBuilder builder = new StringBuilder(identifier.length() + path.length() + acc.length());

            builder.append("ID: ");
            builder.append(identifier);
            if (!acc.isEmpty()) {
                // AccessibilityId and AccessibilityText are pieces of BufferStrings.
                builder.append(" Accessibility: ");
                builder.append(acc);
            }
            builder.append(" Path: ");
            builder.append(path);
            if (SharedYouTubeSettings.DEBUG_LITHO.get() == LithoLogging.PATH_AND_BUFFER) {
                builder.append(" BufferStrings: ");
                builder.append(asciiStrings().getStrings());
            }

            return builder.toString();
        }
    }

    /**
     * Interface added to the native message of an element, passed to the filter as is.
     */
    public interface ElementBytesInterface {
        /**
         * @return The encoded bytes of the element.
         */
        byte[] patch_getElementBytes();
    }

    /**
     * Interface added to the decorator that holds the item of a list, such as the feed.
     */
    public interface ListItemDecoratorInterface {
        @Nullable
        Object patch_getListItem();
    }

    /**
     * Interface added to the item of an element in a list, such as the feed.
     */
    public interface FilteredListItemInterface {
        /**
         * @return If the whole element of the item is filtered.
         */
        boolean patch_isFiltered();

        void patch_setFiltered(boolean filtered);
    }

    /**
     * Interface added to the sections of the lists, such as the feed or the related videos.
     */
    public interface ListSectionInterface {
        /**
         * Removes the item from the section, which lays itself out again without it.
         * The rows of the grids are laid out again too, also when the section is no longer a grid.
         * The sections that put their lists in the order that fills the rows of the grid, such as
         * the feed of the tablet layout, remove the list that holds only the item, and put the
         * other lists in order again.
         *
         * @return If the section has the item.
         */
        boolean patch_removeListItem(Object item);
    }

    /**
     * Placeholder for actual filters.
     */
    private static final class DummyFilter extends Filter { }

    private static final Filter[] filters = new Filter[] {
            new DummyFilter() // Replaced during patching, do not touch.
    };

    /**
     * Litho layout fixed thread pool size override.
     * <p>
     * Unpatched YouTube uses a layout fixed thread pool between 1 and 3 threads:
     * <pre>
     * 1 thread - > Device has less than 6 cores
     * 2 threads -> Device has over 6 cores and less than 6GB of memory
     * 3 threads -> Device has over 6 cores and more than 6GB of memory
     * </pre>
     *
     * Using more than 1 thread causes layout issues such as the 'You' tab watch/playlist shelf
     * that is sometimes incorrectly hidden (Morphe is not hiding it), and seems to
     * fix a race issue if using the active navigation tab status with litho filtering.
     */
    private static final int LITHO_LAYOUT_THREAD_POOL_SIZE = 1;

    private static final byte[] EMPTY_BYTE_ARRAY = new byte[0];

    /**
     * If a filter hid the element of the last RenderNext check on the thread.
     * The app checks the elements on several threads.
     */
    private static final ThreadLocal<Boolean> renderNextCheckFiltered = ThreadLocal.withInitial(() -> false);

    private static final ThreadLocal<byte[]> renderNextCheckElement = ThreadLocal.withInitial(() -> EMPTY_BYTE_ARRAY);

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
     * List item without the spacing of the list. The lists look up the spacing of an item by the item,
     * and find no spacing for this item.
     */
    private static final Object LIST_ITEM_WITHOUT_SPACING = new Object();

    /**
     * Observable lists that hold the items of the lists, such as the feed.
     * The lists use the equality of their content, so they are kept by reference instead of in a set.
     */
    private static final List<WeakReference<List<?>>> observableLists = new ArrayList<>();

    /**
     * Sections of the lists, such as the feed or the related videos, that hold the items.
     */
    private static final List<WeakReference<ListSectionInterface>> listSections = new ArrayList<>();

    /**
     * Path of the position of an item in its grid in the element of the item, such as a Short of the grid of Shorts
     * of the search results (shorts_video_cell.e). The element lays the item out for the column of its position.
     */
    private static final int[] GRID_ITEM_POSITION_PATH = {1, 168777401, 5, 519005951, 17, 16};

    private static final StringTrieSearch pathSearchTree = new StringTrieSearch();
    private static final StringTrieSearch identifierSearchTree = new StringTrieSearch();

    static {

        for (Filter filter : filters) {
            filterUsingCallbacks(identifierSearchTree, filter,
                    filter.identifierCallbacks, Filter.FilterContentType.IDENTIFIER);
            filterUsingCallbacks(pathSearchTree, filter,
                    filter.pathCallbacks, Filter.FilterContentType.PATH);
        }

        Logger.printDebug(() -> "Using: "
                + identifierSearchTree.numberOfPatterns() + " identifier filters"
                + " (" + identifierSearchTree.getEstimatedMemorySize() + " KB), "
                + pathSearchTree.numberOfPatterns() + " path filters"
                + " (" + pathSearchTree.getEstimatedMemorySize() + " KB)");
    }

    private static void filterUsingCallbacks(StringTrieSearch pathSearchTree,
                                             Filter filter, List<StringFilterGroup> groups,
                                             Filter.FilterContentType type) {
        String filterSimpleName = filter.getClass().getSimpleName();

        for (StringFilterGroup group : groups) {
            if (!group.includeInSearch()) {
                continue;
            }

            for (CharSequence pattern : group.filters) {
                pathSearchTree.addPattern(pattern, (textSearched, matchedStartIndex,
                                                    matchedLength, callbackParameter) -> {
                            try {
                                if (!group.isEnabled()) return false;

                                LithoFilterParameters parameters = (LithoFilterParameters) callbackParameter;
                                final boolean isFiltered = filter.isFiltered(parameters.contextInterface,
                                        parameters.identifier, parameters.accessibility(), parameters.path,
                                        parameters.buffer(), parameters.asciiStrings(),
                                        group, type, matchedStartIndex);

                                if (isFiltered) {
                                    Logger.printDebug(() -> type == Filter.FilterContentType.IDENTIFIER
                                            ? filterSimpleName + " filtered identifier: " + parameters.identifier
                                            : filterSimpleName + " filtered path: " + parameters.path);
                                }

                                return isFiltered;
                            } catch (Exception ex) {
                                // Returning false continues the search with the other filters.
                                Logger.printException(() -> filterSimpleName + " isFiltered failure", ex);
                                return false;
                            }
                        }
                );
            }
        }
    }

    /**
     * Injection point.
     *
     * @param element The native message of the element, whose bytes are encoded only if a filter needs them.
     */
    public static boolean isFiltered(ContextInterface contextInterface, @Nullable Object element,
                                     @Nullable String accessibilityId, @Nullable String accessibilityText) {
        try {
            String identifier = contextInterface.patch_getIdentifier();
            StringBuilder pathBuilder = contextInterface.patch_getPathBuilder();
            if (Utils.isEmpty(identifier) || Utils.isEmpty(pathBuilder)) {
                return false;
            }

            LithoFilterParameters parameter = new LithoFilterParameters(
                    contextInterface, identifier, pathBuilder,
                    accessibilityId, accessibilityText, element);
            if (SharedYouTubeSettings.DEBUG_LITHO.get() != LithoLogging.DISABLED) {
                Logger.printDebug(() -> "Searching " + parameter);
            }

            if (identifierSearchTree.matches(identifier, parameter)
                    || pathSearchTree.matches(pathBuilder, parameter)) {
                // The root component of the element, such as 'identifier|CellType|',
                // means that the whole element is hidden. The root of some elements,
                // such as the in-feed surveys, is a template without a component type: 'identifier|'.
                final int identifierLength = identifier.length();
                final int pathLength = pathBuilder.length();
                final int nextSeparatorIndex = pathBuilder.indexOf("|", identifierLength + 1);
                if (pathLength > identifierLength
                        && pathBuilder.charAt(identifierLength) == '|'
                        && (nextSeparatorIndex < 0
                            ? pathLength == identifierLength + 1
                            : nextSeparatorIndex == pathLength - 1)
                        && Utils.startsWith(pathBuilder, identifier)) {
                    removeFilteredElementListItem(contextInterface);
                }
                return true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "isFiltered failure", ex);
        }

        return false;
    }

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

    private static byte[] getCheckedRenderNextElement(byte[] element) {
        try {
            ContextInterface context = ElementHostsPatch.getElementContext(element);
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

            if (identifierSearchTree.matches(identifier, parameter)
                    || pathSearchTree.matches(pathBuilder, parameter)) {
                if (STYLE_SHEET.check(element).isFiltered() && CLASS_PROPERTIES.check(element).isFiltered()) {
                    if (ElementHostsPatch.isUnknownValueRead(context)
                            || !ElementProtoParserPatch.hideCheckedElement(element)) {
                        Logger.printDebug(() -> "Not hiding element styled with CSS: " + identifier);
                        return element;
                    }
                    Logger.printDebug(() -> "Removing filtered element styled with CSS: " + identifier);
                    return EMPTY_BYTE_ARRAY;
                }

                Logger.printDebug(() -> "Drawing filtered element with Litho: " + identifier);
                return EMPTY_BYTE_ARRAY;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getRenderNextElement failure", ex);
        }

        return element;
    }

    /**
     * Injection point.
     * Called when an observable list, which can hold the items of a list such as the feed, is created.
     */
    public static void addObservableList(List<?> list) {
        synchronized (observableLists) {
            // Remove the lists that no longer exist.
            observableLists.removeIf(reference -> reference.get() == null);
            observableLists.add(new WeakReference<>(list));
        }
    }

    /**
     * Injection point.
     * Called when a section of a list, such as the feed or the related videos, is created.
     */
    public static void addListSection(ListSectionInterface section) {
        synchronized (listSections) {
            // Remove the sections that no longer exist.
            listSections.removeIf(reference -> reference.get() == null);
            listSections.add(new WeakReference<>(section));
        }
    }

    /**
     * Injection point.
     * Called when a section of a list is released, such as when the list is created again.
     * <p>
     * A released section can share the list of its items with the section that replaces it.
     * Removing an item through the released section would not lay out the rows of the new one
     * again, and the rows that are views of the list would throw on the next access.
     */
    public static void removeListSection(ListSectionInterface section) {
        synchronized (listSections) {
            listSections.removeIf(reference -> reference.get() == section);
        }
    }

    /**
     * Injection point.
     * Called when the whole element is hidden.
     * <p>
     * Hiding an element replaces it with an empty component, but the item of the element stays
     * in its list. The grids of the tablet layout, such as the feed or the related videos,
     * then show an empty cell in its place. To prevent this, the item is removed from the list.
     */
    public static void removeFilteredElementListItem(@Nullable ContextInterface contextInterface) {
        try {
            if (contextInterface == null) {
                return;
            }

            List<?> decorators = contextInterface.patch_getCommandEventDataDecorators();
            if (decorators == null) {
                return;
            }

            for (Object decorator : decorators) {
                if (decorator instanceof ListItemDecoratorInterface listItemDecorator) {
                    Object item = listItemDecorator.patch_getListItem();
                    if (item != null) {
                        setListItemFiltered(item);
                        removeListItem(item);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "removeFilteredElementListItem failure", ex);
        }
    }

    /**
     * Injection point.
     * Called when the item of an element in a list is created, with the bytes of the element after the element hooks.
     * <p>
     * The element hooks hide some elements by removing all their bytes, such as the YouTube Premium promotions.
     * The item of the element stays in its list, and the grids of the tablet layout, such as the feed, show an empty
     * cell in its place. The Litho filter does not see these elements, so the item is removed here.
     */
    public static void removeHiddenElementListItem(Object item, @Nullable byte[] element) {
        try {
            if (element != null && element.length == 0) {
                setListItemFiltered(item);
                removeListItem(item);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "removeHiddenElementListItem failure", ex);
        }
    }

    /**
     * Marks the item of a filtered element, which has no spacing in its list if it is not removed from the list.
     */
    private static void setListItemFiltered(Object item) {
        if (item instanceof FilteredListItemInterface listItem) {
            listItem.patch_setFiltered(true);
        }
    }

    /**
     * Injection point.
     * Called when a list, such as the feed, looks up the spacing of an item.
     * <p>
     * The item of a filtered element is not always found in its list when it is removed, and then stays in the list
     * with an empty element. The lists that add a spacing to every item, such as the feed, show a gap twice as tall
     * as the spacing between two items in its place. So the item has no spacing.
     *
     * @return The item, or an item without spacing if the whole element of the item is filtered.
     */
    public static Object getListItemSpacingItem(@Nullable Object item) {
        if (item instanceof FilteredListItemInterface listItem && listItem.patch_isFiltered()) {
            return LIST_ITEM_WITHOUT_SPACING;
        }
        return item;
    }

    /**
     * Removes the item from its list, on the main thread after the code that is running now,
     * such as the code that adds the item to its list.
     */
    private static void removeListItem(Object item) {
        // The lists can only be changed on the main thread.
        Utils.runOnMainThread(() -> {
            // The sections group their items into the rows of some grids, such as
            // the related videos, and lay the rows out again. Other grids, such as
            // the feed, have a list for each item, which some sections put in the
            // order that fills the rows.
            List<ListSectionInterface> sections = new ArrayList<>();
            synchronized (listSections) {
                Iterator<WeakReference<ListSectionInterface>> iterator = listSections.iterator();
                while (iterator.hasNext()) {
                    ListSectionInterface section = iterator.next().get();
                    if (section == null) {
                        iterator.remove();
                        continue;
                    }
                    sections.add(section);
                }
            }

            // Removing the item notifies the list observers, so it is done outside the lock.
            for (ListSectionInterface section : sections) {
                if (section.patch_removeListItem(item)) {
                    Logger.printDebug(() -> "Removed list item of hidden element: " + item);
                    return;
                }
            }

            List<?> itemList = null;
            int itemIndex = -1;
            synchronized (observableLists) {
                Iterator<WeakReference<List<?>>> iterator = observableLists.iterator();
                while (iterator.hasNext()) {
                    List<?> list = iterator.next().get();
                    if (list == null) {
                        iterator.remove();
                        continue;
                    }

                    itemIndex = list.indexOf(item);
                    if (itemIndex >= 0) {
                        itemList = list;
                        break;
                    }
                }
            }

            // Removing the item notifies the list observers, so it is done outside the lock.
            if (itemList != null) {
                itemList.remove(itemIndex);
                Logger.printDebug(() -> "Removed list item of hidden element: " + item);
            } else {
                Logger.printDebug(() -> "List item of hidden element not found: " + item);
            }
        });
    }

    /**
     * Injection point.
     * Called on the main thread when items are removed from the list of a filtered view, such as the related videos
     * of the watch page in landscape, before the view notifies its observers.
     * <p>
     * The view keeps the positions of its items in the list, and moves back the positions of its items after the
     * removed items only after the notification. The watch page reads the view during the notification,
     * so the positions are moved back here.
     *
     * @param positions The positions of the items of the view in the list, without the removed items.
     * @param start     The index in the view of the first item after the removed items.
     * @param count     The number of items removed from the list.
     */
    public static void moveFilteredViewPositionsBack(ArrayList<Integer> positions, int start, int count) {
        try {
            for (int i = start, size = positions.size(); i < size; i++) {
                positions.set(i, positions.get(i) - count);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "moveFilteredViewPositionsBack failure", ex);
        }
    }

    /**
     * Injection point.
     * Called for each item after an item that is removed from a grid, on the main thread.
     * <p>
     * The item moves back by one position, and can move to another column. The position is changed
     * in the bytes of its element, which the item is laid out with again when the grid lays out its rows again.
     * Otherwise, the item keeps the spacing of its old column, such as a Short of the left column
     * with the spacing of the right column.
     */
    public static void moveGridItemBack(@Nullable byte[] element) {
        if (element == null) {
            return;
        }
        try {
            int start = 0;
            int end = element.length;
            for (int depth = 0; depth < GRID_ITEM_POSITION_PATH.length; depth++) {
                final int field = GRID_ITEM_POSITION_PATH[depth];
                final boolean isPosition = depth == GRID_ITEM_POSITION_PATH.length - 1;
                CodedInputStream input = CodedInputStream.newInstance(element, start, end - start);
                int messageStart = -1;
                while (!input.isAtEnd()) {
                    final int tag = input.readTag();
                    final int wireType = WireFormat.getTagWireType(tag);
                    if (WireFormat.getTagFieldNumber(tag) != field) {
                        input.skipField(tag);
                    } else if (isPosition && wireType == WireFormat.WIRETYPE_VARINT) {
                        final int positionStart = start + input.getTotalBytesRead();
                        final long position = input.readRawVarint64();
                        // Positions start at 0. A position of one byte stays one byte, so it's changed in place.
                        if (position > 0 && start + input.getTotalBytesRead() == positionStart + 1) {
                            element[positionStart] = (byte) (position - 1);
                            Logger.printDebug(() -> "Moved grid item back to position: " + (position - 1));
                        }
                        return;
                    } else if (!isPosition && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                        final int length = input.readRawVarint32();
                        messageStart = start + input.getTotalBytesRead();
                        end = messageStart + length;
                        break;
                    } else {
                        input.skipField(tag);
                    }
                }
                if (messageStart < 0) {
                    return;
                }
                start = messageStart;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "moveGridItemBack failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static int getExecutorCorePoolSize(int originalCorePoolSize) {
        if (originalCorePoolSize != LITHO_LAYOUT_THREAD_POOL_SIZE) {
            Logger.printDebug(() -> "Overriding core thread pool size from: " + originalCorePoolSize
                    + " to: " + LITHO_LAYOUT_THREAD_POOL_SIZE);
        }

        return LITHO_LAYOUT_THREAD_POOL_SIZE;
    }

    /**
     * Injection point.
     */
    public static int getExecutorMaxThreads(int originalMaxThreads) {
        if (originalMaxThreads != LITHO_LAYOUT_THREAD_POOL_SIZE) {
            Logger.printDebug(() -> "Overriding max thread pool size from: " + originalMaxThreads
                    + " to: " + LITHO_LAYOUT_THREAD_POOL_SIZE);
        }

        return LITHO_LAYOUT_THREAD_POOL_SIZE;
    }
}
