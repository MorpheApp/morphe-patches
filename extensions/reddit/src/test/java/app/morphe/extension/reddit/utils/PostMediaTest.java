/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import com.reddit.domain.model.Link;

import org.junit.Test;

import java.io.IOException;
import java.net.URL;
import java.util.List;

import app.morphe.extension.shared.requests.FakeHttpConnection;

public class PostMediaTest {

    private static Link crosspost(List<Link> parents) {
        return new Link() {
            @Override
            public List<Link> getCrossPostParentList() {
                return parents;
            }
        };
    }

    private static String contentType(String header) throws IOException {
        return PostMedia.getContentType(new FakeHttpConnection(new URL("https://example.com"), 200, "") {
            @Override
            public String getContentType() {
                return header;
            }
        });
    }

    @Test
    public void contentOfACrosspostIsInTheOriginalPost() {
        Link original = crosspost(null);
        assertSame(original, PostMedia.getContentPost(original));
        assertSame(original, PostMedia.getContentPost(crosspost(List.of(original))));

        Link withoutParents = crosspost(List.of());
        assertSame(withoutParents, PostMedia.getContentPost(withoutParents));
    }

    @Test
    public void galleryUrlsCanBeDownloaded() {
        assertEquals("https://i.redd.it/a.jpg?width=1&s=2",
                PostMedia.toDownloadUrl("https://i.redd.it/a.jpg?width=1&amp;s=2"));
        assertEquals("https://i.redd.it/b.jpg", PostMedia.toDownloadUrl("//i.redd.it/b.jpg"));
    }

    @Test
    public void contentTypeHasNoParameters() throws IOException {
        assertEquals("image/jpeg", contentType("Image/JPEG; charset=binary"));
        assertEquals("video/mp4", contentType("video/mp4"));
        assertNull(contentType(" ; charset=binary"));
        assertNull(contentType(null));
    }

    @Test
    public void extensionOfAContentTypeMatchesItsMimeType() {
        for (String type : List.of("image/jpeg", "image/png", "image/gif", "image/webp", "video/mp4")) {
            assertEquals(type, PostMedia.getMimeTypeFromExtension(PostMedia.getExtension(type, "")));
        }
        assertEquals("image/jpeg", PostMedia.getMimeTypeFromExtension("jpeg"));
        assertEquals("application/octet-stream", PostMedia.getMimeTypeFromExtension("bin"));
    }
}
