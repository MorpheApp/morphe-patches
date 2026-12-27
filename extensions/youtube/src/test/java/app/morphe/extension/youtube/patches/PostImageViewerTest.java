/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PostImageViewerTest {
    @Test
    public void decodesLargeImagesCloseToScreenSize() {
        final int screenSize = 2400;
        assertEquals(1, PostImageViewer.getSampleSize(1080, 1350, screenSize));
        assertEquals(1, PostImageViewer.getSampleSize(4799, 1000, screenSize));
        assertEquals(2, PostImageViewer.getSampleSize(4800, 1000, screenSize));
        assertEquals(4, PostImageViewer.getSampleSize(9000, 12000, screenSize));
    }
}
