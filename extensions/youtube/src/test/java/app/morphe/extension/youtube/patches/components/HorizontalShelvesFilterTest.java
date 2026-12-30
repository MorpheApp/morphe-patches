/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class HorizontalShelvesFilterTest {

    private static final String SHELF = "horizontal_shelf.eml-fe|55cabb168a83161f|CellType|";
    private static final String SHELF_ITEMS = SHELF
            + "horizontal_shelf_content.eml-fe|a4d1a44a2d347de5|ContainerType|ContainerType|CollectionType|";

    @Test
    public void onlyTheShelfIsTheRoot() {
        assertTrue(HorizontalShelvesFilter.isShelfRoot(SHELF));
        assertFalse(HorizontalShelvesFilter.isShelfRoot(SHELF_ITEMS));
        // https://github.com/MorpheApp/morphe-patches/issues/7053
        assertFalse(HorizontalShelvesFilter.isShelfRoot(
                SHELF_ITEMS + "post_base_wrapper_slim.eml-fe|86f4e8dc47c2f0c1|CellType|"));
        assertFalse(HorizontalShelvesFilter.isShelfRoot(SHELF_ITEMS + "card.eml-fe|bafe0e5c0187c556|CellType|"));
        assertFalse(HorizontalShelvesFilter.isShelfRoot("horizontal_shelf.eml-js-fe|"));
    }
}
