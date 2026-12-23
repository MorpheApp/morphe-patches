/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.patches.shared.misc.version

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppVersionCheckTest {

    private fun isOrGreater(version: String, minimum: String) =
        isVersionOrGreater(parseVersion(version), parseVersion(minimum))

    /**
     * No supported app has such a version yet, so patching does not show if this is wrong.
     */
    @Test
    fun `a major version with more digits is newer`() {
        assertTrue(isOrGreater("10.01.50", "9.51"))
        assertFalse(isOrGreater("9.51.51", "10.01"))
    }
}
