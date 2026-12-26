/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class NestedPostImageViewerTest {
    @Test
    public void removesCropOptionsAndUsesUploadedImageHost() {
        assertEquals("https://lh3.ggpht.com/image=s0",
                NestedPostImageViewer.originalImageUrl("https://yt3.ggpht.com/image=w640-h480-c", true));
    }

    @Test
    public void preservesGoogleusercontentDomainAndQuery() {
        assertEquals("https://lh3.googleusercontent.com/image=s0?key=value",
                NestedPostImageViewer.originalImageUrl("https://yt4.googleusercontent.com/image=s320-c?key=value", true));
    }

    @Test
    public void requestsOriginalSizeWithoutChangingOtherHosts() {
        assertEquals("https://lh3.googleusercontent.com/image=s0",
                NestedPostImageViewer.originalImageUrl("https://lh3.googleusercontent.com/image", true));
    }

    @Test
    public void fallbackStillRequestsOriginalSize() {
        assertEquals("https://yt3.ggpht.com/image=s0",
                NestedPostImageViewer.originalImageUrl("https://yt3.ggpht.com/image=w640-h480-c", false));
    }
}
