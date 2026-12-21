/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import org.junit.After;
import org.junit.Before;

/** Keep the restart-scoped settings local to tests that exercise caption hooks. */
public abstract class CaptionsEnabledTest {
    @Before
    public void enableCaptions() {
        CaptionsActive.overrideForTest(true, true);
    }

    @After
    public void clearCaptionOverrides() {
        CaptionsActive.overrideForTest(null, null);
    }
}
