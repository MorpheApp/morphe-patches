package app.morphe.extension.music.patches;

import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public final class GlobalSongMappingsTest {
    private static final String A = "UTOZWO1rGzE", B = "bXJl5HbHfI0", C = "yfgu1ZJEDR4";

    @Test public void choicesAreDirectAndIndependent() {
        var mappings = new GlobalSongMappings();
        assertTrue(mappings.put(A, B));
        assertTrue(mappings.put(B, C));
        assertEquals(B, mappings.get(A));
        assertEquals(C, mappings.get(B));
        mappings.remove(A);
        assertNull(mappings.get(A));
        assertEquals(C, mappings.get(B));
        mappings.clear();
        assertTrue(mappings.isEmpty());
    }

    @Test public void invalidAndLegacyEntriesAreNotPromoted() {
        var mappings = new GlobalSongMappings();
        mappings.load(Map.of(A, B, B, B, C, 123, "PL.row." + A, C));
        assertEquals(B, mappings.get(A));
        assertNull(mappings.get(B));
        assertNull(mappings.get(C));
        assertFalse(mappings.put(A, A));
        assertFalse(mappings.put(A, "invalid"));
        assertFalse(mappings.put(null, B));
        assertEquals(B, mappings.get(A));
    }

    @Test public void editingReplacementKeepsTheOriginalKeyAndIndependentMappings() {
        var mappings = new GlobalSongMappings();
        mappings.put(A, B);
        mappings.put(B, A);
        mappings.put(A, C);
        assertEquals(C, mappings.get(A));
        assertEquals(A, mappings.get(B));
        assertNull(mappings.get(C));
        mappings.remove(A);
        assertNull(mappings.get(A));
        assertEquals(A, mappings.get(B));
    }
}
