/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference.about;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class NativeCaptionLicensesTest {
    @Test
    public void preservesUtf8AndLineBreaks() throws IOException {
        String notice = "Copyright © author\nLGPL-2.1-or-later\n";
        assertEquals(notice, LicensesDialog.readNativeNotice(
                new ByteArrayInputStream(notice.getBytes(StandardCharsets.UTF_8))));
    }

    @Test(expected = IOException.class)
    public void rejectsOversizedNotice() throws IOException {
        LicensesDialog.readNativeNotice(new ByteArrayInputStream(new byte[2 * 1024 * 1024 + 1]));
    }
}
