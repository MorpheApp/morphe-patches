/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MicroGVersionTest {

    private static MicroGVersion parse(String name) {
        return MicroGVersion.parse(name);
    }

    @Test
    public void versionNamesAreParsed() {
        assertEquals(new MicroGVersion(7, 1, 0), parse("7.1.0-dev.2"));
        assertEquals(new MicroGVersion(6, 0, 0), parse("6"));
        assertEquals(new MicroGVersion(0, 3, 13), parse("0.3.13.250932"));
        assertEquals("Parts after an unknown part are not used", new MicroGVersion(7, 0, 0), parse("7.x.3"));
        assertNull(parse("v7.1.0"));
        assertNull(parse(""));
        assertNull(parse(null));
    }

    @Test
    public void onlyMajorAndMinorUpdatesAreShown() {
        assertTrue(parse("6.9.9").isOutdated(parse("7.0.0")));
        assertTrue(parse("7.1.5").isOutdated(parse("7.2.0")));
        assertFalse(parse("7.1.0").isOutdated(parse("7.1.5")));
        assertFalse(parse("7.2.0").isOutdated(parse("7.1.5")));
        assertFalse(parse("8.0.0").isOutdated(parse("7.9.0")));
    }

    @Test
    public void selfUpdateNeedsVersion722() {
        for (String version : new String[]{"7.2.2", "7.2.3", "7.3.0", "8.0.0", "7.2.2-dev.1"}) {
            assertTrue(version, parse(version).canSelfUpdate());
        }
        for (String version : new String[]{"7.2.1", "7.1.9", "6.9.9"}) {
            assertFalse(version, parse(version).canSelfUpdate());
        }
    }
}
