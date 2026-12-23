/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.utils;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

public class StringListsTest {

    @Test
    public void trimsItemsAndKeepsOrder() {
        assertEquals(List.of("b", "a", "c d"), StringLists.splitDistinct(" b, a ,c d ", ","));
    }

    @Test
    public void dropsEmptyItemsAndRepeats() {
        assertEquals(List.of("a", "b"), StringLists.splitDistinct("a\n\n  \nb\n a", "\n"));
    }
}
