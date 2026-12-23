/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static org.junit.Assert.assertEquals;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.TestEnvironment;

public class FeatureFlagsTest {

    /**
     * Flags with a number as the ID, like the flags of YouTube.
     */
    static final class NumericFlags extends FeatureFlags<Long> {
        @Override
        public Map<Long, Boolean> getLoggedFlags() {
            return Collections.emptyMap();
        }

        @Override
        protected Long parseFlag(String flag) {
            return Long.parseLong(flag);
        }

        @Override
        protected boolean hasNumericFlags() {
            return true;
        }
    }

    private final NumericFlags flags = new NumericFlags();

    @BeforeClass
    public static void setUpContext() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void parsesFlagsSeparatedByCommasAndWhitespace() {
        assertEquals(List.of(3L, 1L, 2L, 45L), flags.parseFlagList("\n3, 1\n2\t\r\n,45 "));
    }

    @Test
    public void skipsInvalidFlags() {
        assertEquals(List.of(1L, 2L), flags.parseFlagList("1,abc,2"));
    }

    @Test
    public void serializedFlagsCanBeParsedAgain() {
        List<Long> list = List.of(45L, 1L, 300L);

        assertEquals("45\n1\n300", flags.serializeFlags(list));
        assertEquals("45,1,300", flags.serializeFlags(list, ','));
        assertEquals("", flags.serializeFlags(List.of()));
        assertEquals(list, flags.parseFlagList(flags.serializeFlags(list)));
    }
}
