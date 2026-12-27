/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7186
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.sponsorblock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.Configuration;
import app.morphe.extension.shared.sponsorblock.SponsorBlockApi.SettingsAdapter;

public class DownvotedSegmentsTest {

    private static StringSetting setting;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
        setting = new StringSetting("test_sb_downvoted_segments", "");
    }

    @Before
    public void setUp() {
        setting.resetToDefault();
        configure(setting);
    }

    private static void configure(StringSetting downvotedSegments) {
        SettingsAdapter settings = proxy(SettingsAdapter.class, "downvotedSegments", downvotedSegments);
        SponsorBlockApi.configure(proxy(Configuration.class, "settings", settings));
    }

    /**
     * @return An implementation of the interface that supports only a single method.
     */
    private static <T> T proxy(Class<T> type, String methodName, Object result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (instance, method, args) -> {
                    if (method.getName().equals(methodName)) return result;
                    throw new UnsupportedOperationException(method.getName());
                }));
    }

    @Test
    public void nothingIsHiddenByDefault() {
        assertTrue(DownvotedSegments.load().isEmpty());
        // Unsubmitted segments have no UUID.
        assertFalse(DownvotedSegments.load().contains(null));
    }

    @Test
    public void upvoteRestoresOnlyTheVotedSegment() {
        assertTrue(DownvotedSegments.save("a", true));
        assertTrue(DownvotedSegments.save("b", true));
        assertTrue(DownvotedSegments.save("a", false));
        assertEquals(Set.of("b"), DownvotedSegments.load());
    }

    @Test
    public void repeatedVotesChangeNothing() {
        assertFalse(DownvotedSegments.save("a", false));
        assertTrue(DownvotedSegments.save("a", true));
        assertFalse(DownvotedSegments.save("a", true));
        assertFalse(DownvotedSegments.save("b", false));
        assertEquals(Set.of("a"), DownvotedSegments.load());
    }

    @Test
    public void oldestDownvoteIsForgottenFirst() {
        for (int i = 0; i <= DownvotedSegments.MAX_SAVED; i++) {
            DownvotedSegments.save("uuid" + i, true);
        }
        List<String> saved = List.copyOf(DownvotedSegments.load());
        assertEquals(DownvotedSegments.MAX_SAVED, saved.size());
        assertFalse(saved.contains("uuid0"));
        assertTrue(saved.contains("uuid1"));
        assertTrue(saved.contains("uuid" + DownvotedSegments.MAX_SAVED));
    }

    @Test
    public void appWithoutVotingSavesNothing() {
        configure(null);
        assertFalse(DownvotedSegments.save("a", true));
        assertTrue(DownvotedSegments.load().isEmpty());
    }
}
