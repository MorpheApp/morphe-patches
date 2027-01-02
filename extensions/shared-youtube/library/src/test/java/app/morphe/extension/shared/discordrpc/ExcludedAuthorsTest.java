/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7441
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.discordrpc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Set;

public class ExcludedAuthorsTest {

    @Test
    public void plainIdAndUrlAndHandle() {
        Set<String> ids = ExcludedAuthors.parseIds(
                "UC1234567890123456789012\n"
                        + "https://music.youtube.com/channel/UCabcdefghijklmnopqrstuv\n"
                        + "https://www.youtube.com/@SomeArtist\n"
                        + "@OtherArtist\n"
                        + "not an id\n");
        assertEquals(4, ids.size());
        assertTrue(ids.contains("UC1234567890123456789012"));
        assertTrue(ids.contains("UCabcdefghijklmnopqrstuv"));
        assertTrue(ids.contains("@someartist"));
        assertTrue(ids.contains("@otherartist"));
        assertEquals("@yeat", ExcludedAuthors.normalizeHandle("@Yeat-Topic"));
    }
}
