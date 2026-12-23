/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.patches;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.StringReader;
import java.util.List;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.patches.PatchesUpdateNoticePatch.UpdateInfo;

public class PatchesUpdateNoticePatchTest {

    private static final String CHANGELOG = """
            # [2.2.0-dev.1](https://example.com) (2026-03-01)

            ### Features

            * **YouTube - New patch:** Add `something` ([#12](https://example.com)) ([aaa1](https://example.com/commit/aaa1))
            * **Reddit:** Other app ([aaa2](https://example.com/commit/aaa2))

            ## [2.1.0](https://example.com) (2026-02-01)

            ### Bug Fixes

            * **YouTube:** Fix one ([bbb1](https://example.com/commit/bbb1))
            * **YouTube / YouTube Music - Shared patch:** Fix two ([bbb2](https://example.com/commit/bbb2))
            * **Settings:** Not of an app ([bbb3](https://example.com/commit/bbb3))
            * without a scope

            ### Performance

            * **YouTube:** Faster ([bbb4](https://example.com/commit/bbb4))

            ## [2.1.0-dev.2](https://example.com) (2026-01-20)

            ### Bug Fixes

            * **YouTube:** Fix one ([bbb1](https://example.com/commit/bbb1))

            ## [2.1.0-dev.1](https://example.com) (2026-01-10)

            ### Bug Fixes

            * **YouTube / YouTube Music - Shared patch:** Fix two ([bbb2](https://example.com/commit/bbb2))

            # 2.0.0 (2026-01-01)

            ### Features

            * **YouTube:** Old change ([ccc1](https://example.com/commit/ccc1))
            """;

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static UpdateInfo parse(String app, String installed, boolean includeDev) throws IOException {
        return PatchesUpdateNoticePatch.parseChangelog(new BufferedReader(new StringReader(CHANGELOG)), app,
                installed, PatchesUpdateNoticePatch.parseVersion(installed), includeDev);
    }

    @Test
    public void changesOfNewerStableReleases() throws IOException {
        UpdateInfo info = parse("YouTube", "2.0.0", false);
        assertEquals("2.1.0", info.latestVersion);
        assertEquals("2.0.0", info.installedVersion);
        assertEquals(List.of(), info.features);
        assertEquals(List.of("Fix one", "Shared patch: Fix two"), info.fixes);
        assertEquals(List.of("Faster"), info.other);
        assertEquals(3, info.changeCount());
    }

    @Test
    public void devReleasesAreIncludedIfWanted() throws IOException {
        UpdateInfo info = parse("YouTube", "2.0.0", true);
        assertEquals("2.2.0-dev.1", info.latestVersion);
        assertEquals("Links and code formatting are removed", List.of("New patch: Add something"), info.features);
        assertEquals("Changes listed by two releases are used once", 2, info.fixes.size());
    }

    @Test
    public void changesOfTheInstalledDevReleasesAreNotShown() throws IOException {
        UpdateInfo info = parse("YouTube", "2.1.0-dev.1", false);
        assertEquals("2.1.0", info.latestVersion);
        assertEquals(List.of("Fix one"), info.fixes);

        assertEquals(List.of(), parse("YouTube", "2.1.0-dev.2", false).fixes);
    }

    @Test
    public void noNoticeWithoutChangesForTheApp() throws IOException {
        assertNull("Up to date", parse("YouTube", "2.1.0", false));
        assertNull("Newer than all releases", parse("YouTube", "3.0.0", true));
        assertNull("Only a dev release has changes", parse("Reddit", "2.0.0", false));
        assertEquals(List.of("Other app"), parse("Reddit", "2.0.0", true).features);
        assertEquals(List.of("Shared patch: Fix two"), parse("YouTube Music", "2.0.0", false).fixes);
    }

    @Test
    public void versionsAreCompared() {
        assertArrayEquals(new int[]{2, 1, 0, Integer.MAX_VALUE}, PatchesUpdateNoticePatch.parseVersion("v2.1.0"));
        assertArrayEquals(new int[]{2, 1, 0, 3}, PatchesUpdateNoticePatch.parseVersion("2.1.0-dev.3"));
        assertNull(PatchesUpdateNoticePatch.parseVersion("2.1"));
        assertNull(PatchesUpdateNoticePatch.parseVersion("2.1.0-beta.1"));

        String[] versions = {"1.9.9", "2.0.0-dev.2", "2.0.0-dev.10", "2.0.0", "2.0.1-dev.1", "2.1.0", "10.0.0"};
        for (int i = 1; i < versions.length; i++) {
            assertTrue(versions[i], PatchesUpdateNoticePatch.compareVersions(
                    PatchesUpdateNoticePatch.parseVersion(versions[i - 1]),
                    PatchesUpdateNoticePatch.parseVersion(versions[i])) < 0);
        }
    }
}
