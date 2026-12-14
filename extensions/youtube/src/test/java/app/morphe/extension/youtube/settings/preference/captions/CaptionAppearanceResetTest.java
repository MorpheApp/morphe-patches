/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static org.junit.Assert.assertEquals;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.FONT;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.LINE_OPACITY;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.TEXT_OPACITY;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.WINDOW_COLOR;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.WINDOW_OPACITY;

import org.junit.Test;

import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle;

public class CaptionAppearanceResetTest {
    @Test
    public void primaryResetPreservesInheritedSecondaryAndSharedWindow() {
        var prior = CaptionAppearanceStyle.DEFAULT.with(FONT, 1).with(TEXT_OPACITY, 0)
                .with(WINDOW_COLOR, 3).with(WINDOW_OPACITY, 0);
        var reset = CaptionAppearanceEditor.resetPrimaryStyle(prior, "", 135, -1, 100);

        assertEquals(CaptionAppearanceStyle.DEFAULT.with(WINDOW_COLOR, 3).with(WINDOW_OPACITY, 0),
                CaptionAppearanceStyle.decode(reset.primaryStyle()));
        assertEquals(CaptionAppearanceStyle.DEFAULT.with(FONT, 1).with(TEXT_OPACITY, 0),
                CaptionAppearanceStyle.decode(reset.secondaryStyle()));
        assertEquals(135, reset.secondarySize());
    }

    @Test
    public void primaryResetLeavesExplicitSecondaryAlone() {
        var secondary = CaptionAppearanceStyle.DEFAULT.with(LINE_OPACITY, 4).encode();
        var reset = CaptionAppearanceEditor.resetPrimaryStyle(
                CaptionAppearanceStyle.DEFAULT.with(FONT, 1), secondary, 120, 80, 100);

        assertEquals("", reset.primaryStyle());
        assertEquals(secondary, reset.secondaryStyle());
        assertEquals(80, reset.secondarySize());
    }

    @Test
    public void alreadyDefaultSecondaryCanKeepFollowing() {
        var reset = CaptionAppearanceEditor.resetPrimaryStyle(
                CaptionAppearanceStyle.DEFAULT.with(WINDOW_COLOR, 3), "", 100, -1, 100);

        assertEquals("", reset.secondaryStyle());
        assertEquals(-1, reset.secondarySize());
    }

    @Test
    public void importedFontsAreIndependentAndDeletingOnePreservesOtherFields() {
        var single = CaptionFontPicker.withCustomFont("", "", false, 1024);
        var primary = CaptionFontPicker.withCustomFont(
                CaptionAppearanceStyle.DEFAULT.with(TEXT_OPACITY, 3).encode(), "", false, 2048);
        var secondary = CaptionFontPicker.withCustomFont("", primary, true, 3072);
        assertEquals(1024, CaptionAppearanceStyle.decode(single).get(FONT));
        assertEquals(2048, CaptionAppearanceStyle.decode(primary).get(FONT));
        assertEquals(3072, CaptionAppearanceStyle.decode(secondary).get(FONT));
        assertEquals(3, CaptionAppearanceStyle.decode(secondary).get(TEXT_OPACITY));
        assertEquals("", CaptionAppearanceEditor.withoutFont(single, 1024, false));
        assertEquals(primary, CaptionAppearanceEditor.withoutFont(primary, 1024, false));
        assertEquals(secondary, CaptionAppearanceEditor.withoutFont(secondary, 1024, true));
        var reset = CaptionAppearanceStyle.decode(CaptionAppearanceEditor.withoutFont(secondary, 3072, true));
        assertEquals(-1, reset.get(FONT));
        assertEquals(3, reset.get(TEXT_OPACITY));
    }

    @Test
    public void deletingExplicitSecondaryFontDoesNotRestorePrimaryInheritance() {
        var explicit = CaptionAppearanceStyle.DEFAULT.with(FONT, 2048).encode();
        assertEquals(CaptionAppearanceStyle.EXPLICIT_DEFAULT,
                CaptionAppearanceEditor.withoutFont(explicit, 2048, true));
        assertEquals("", CaptionAppearanceEditor.withoutFont("", 2048, true));
    }
}
