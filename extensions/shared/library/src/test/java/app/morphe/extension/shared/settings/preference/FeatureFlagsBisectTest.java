/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.shared.settings.SharedSettings.DISABLED_FEATURE_FLAGS;
import static app.morphe.extension.shared.settings.SharedSettings.FEATURE_FLAGS_BISECT;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.preference.FeatureFlagsBisect.Result;

public class FeatureFlagsBisectTest {

    private final FeatureFlagsTest.NumericFlags flags = new FeatureFlagsTest.NumericFlags();

    @BeforeClass
    public static void setUpContext() {
        TestEnvironment.bootstrap();
    }

    @Before
    public void resetSettings() {
        DISABLED_FEATURE_FLAGS.resetToDefault();
        FEATURE_FLAGS_BISECT.resetToDefault();
    }

    /**
     * Every answer is given after an app restart, so the search is always loaded again.
     */
    private FeatureFlagsBisect<Long> load() {
        FeatureFlagsBisect<Long> bisect = FeatureFlagsBisect.load(flags);
        assertNotNull(bisect);
        return bisect;
    }

    private Set<Long> blockedFlags() {
        return flags.parseFlags(DISABLED_FEATURE_FLAGS.get());
    }

    @Test
    public void startBlocksFirstHalfOfFlags() {
        FeatureFlagsBisect.start(flags, List.of(5L, 4L, 3L, 2L, 1L));

        assertTrue(FeatureFlagsBisect.isActive());
        assertEquals(Set.of(1L, 2L, 3L), blockedFlags());

        FeatureFlagsBisect<Long> bisect = load();
        assertEquals(1, bisect.getStep());
        assertEquals(5, bisect.getRemainingCount());
        assertEquals(3, bisect.getTestingCount());
        assertFalse(bisect.behaviorEverAbsent());
    }

    @Test
    public void findsEveryPossibleFlag() {
        List<Long> all = List.of(1L, 2L, 3L, 4L, 5L, 6L, 7L);

        for (Long cause : all) {
            resetSettings();
            FeatureFlagsBisect.start(flags, all);

            Result result;
            FeatureFlagsBisect<Long> bisect;
            int answers = 0;
            do {
                bisect = load();
                result = bisect.answer(!blockedFlags().contains(cause));
                assertTrue("Too many steps", ++answers <= 4);
            } while (result == Result.CONTINUE);

            assertEquals(Result.FOUND, result);
            assertEquals(cause, bisect.getFoundFlag());
            // Only the found flag stays blocked.
            assertEquals(Set.of(cause), blockedFlags());
            assertFalse(FeatureFlagsBisect.isActive());
        }
    }

    @Test
    public void exhaustedIfNoFlagIsTheCause() {
        FeatureFlagsBisect.start(flags, List.of(1L, 2L, 3L));

        Result result;
        FeatureFlagsBisect<Long> bisect;
        do {
            bisect = load();
            result = bisect.answer(true);
        } while (result == Result.CONTINUE);

        assertEquals(Result.EXHAUSTED, result);
        assertNull(bisect.getFoundFlag());
        assertFalse(bisect.behaviorEverAbsent());
        assertEquals(Set.of(), blockedFlags());
    }

    @Test
    public void remembersThatBehaviorWasAbsent() {
        FeatureFlagsBisect.start(flags, List.of(1L, 2L, 3L, 4L));

        assertEquals(Result.CONTINUE, load().answer(false));

        assertTrue(load().behaviorEverAbsent());
        assertEquals(2, load().getStep());
        assertEquals(2, load().getRemainingCount());
    }

    @Test
    public void flagsBlockedByUserAreNotSearchedAndStayBlocked() {
        DISABLED_FEATURE_FLAGS.save("2\n9");
        FeatureFlagsBisect.start(flags, List.of(1L, 2L, 3L));

        assertEquals(2, load().getRemainingCount());
        assertEquals(Set.of(1L, 2L, 9L), blockedFlags());

        load().cancel();

        assertEquals(Set.of(2L, 9L), blockedFlags());
        assertFalse(FeatureFlagsBisect.isActive());
    }

    @Test
    public void invalidStateEndsSearch() {
        FEATURE_FLAGS_BISECT.save("1;2");

        assertNull(FeatureFlagsBisect.load(flags));
        assertFalse(FeatureFlagsBisect.isActive());
    }

    @Test
    public void loadsStateWithoutAbsentField() {
        FEATURE_FLAGS_BISECT.save("3;1,2,3;1,2;7");

        FeatureFlagsBisect<Long> bisect = load();

        assertEquals(3, bisect.getStep());
        assertEquals(3, bisect.getRemainingCount());
        assertEquals(2, bisect.getTestingCount());
        assertFalse(bisect.behaviorEverAbsent());
    }
}
