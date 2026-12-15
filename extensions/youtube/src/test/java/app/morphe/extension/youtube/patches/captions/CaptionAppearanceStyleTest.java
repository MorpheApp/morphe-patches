/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.FONT;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.LINE_COLOR;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.LINE_OPACITY;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.SHADOW;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.SHADOW_COLOR;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.TEXT_COLOR;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.TEXT_OPACITY;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.WINDOW_COLOR;
import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.WINDOW_OPACITY;

import org.junit.Test;

public class CaptionAppearanceStyleTest {
    @Test public void delayedPeerUsesResolvedRelativeSizeWithoutApplyingPrimaryPercentageTwice() {
        var main = CaptionAppearanceStyle.DEFAULT;
        var small = CaptionProfiles.secondaryStyle(main, main, 135, 85);
        var inherited = CaptionProfiles.secondaryStyle(main, main, 135, -1);
        assertEquals(85, main.relativeHeight(135, small));
        assertEquals(135, small.relativeHeight(85, main));
        assertEquals(135, main.relativeHeight(135, inherited));
    }

    @Test public void colorsAndAlphaInheritIndependently() {
        int authored = 0x80456789;
        assertEquals(authored, CaptionAppearanceStyle.DEFAULT.lineColor(authored));
        var black = CaptionAppearanceStyle.DEFAULT.with(LINE_COLOR, 1);
        assertEquals(0x80000000, black.lineColor(authored));
        assertEquals(0x00456789, CaptionAppearanceStyle.DEFAULT.with(LINE_OPACITY, 0).lineColor(authored));
        assertEquals(authored, black.windowColor(authored));
        assertEquals(0x00456789, CaptionAppearanceStyle.DEFAULT.with(WINDOW_OPACITY, 0).windowColor(authored));
    }

    @Test public void textAndOutlineOpacityRespectTheNativeRunAfterSettingTheRowDefault() {
        var style = CaptionAppearanceStyle.DEFAULT.with(TEXT_COLOR, 3).with(TEXT_OPACITY, 10);
        assertEquals(0x0000FFFF, style.foregroundColor(0x00996633));
        assertEquals(0x4000FFFF, style.foregroundColor(0x40996633));
        assertEquals(0x8000FFFF, style.with(TEXT_OPACITY, 5).foregroundColor(0xFF996633));
        assertEquals(0x40000000, style.outlineColor(0x40996633));
        assertEquals(0x00000000, style.outlineColor(0x00996633));
        assertEquals(0xFF996633, style.with(LINE_OPACITY, 10).lineColor(0x40996633));
    }

    @Test public void profileRoundTripPreservesExplicitZeroAndReset() {
        var single = CaptionAppearanceStyle.DEFAULT.with(TEXT_OPACITY, 0).with(FONT, 1);
        var dual = CaptionAppearanceStyle.DEFAULT.with(TEXT_COLOR, 0).with(WINDOW_OPACITY, 10);
        assertEquals(single, CaptionAppearanceStyle.decode(single.encode()));
        assertEquals(dual, CaptionAppearanceStyle.decode(dual.encode()));
        assertEquals(0, CaptionAppearanceStyle.decode(single.encode()).get(TEXT_OPACITY));
        assertEquals(-1, dual.get(TEXT_OPACITY));
        assertEquals("", single.with(TEXT_OPACITY, -1).with(FONT, -1).encode());
    }

    @Test public void incompatibleBackupFallsBackAndInvalidFieldDoesNotAffectValidFields() {
        assertSame(CaptionAppearanceStyle.DEFAULT, CaptionAppearanceStyle.decode("2,1,2"));
        assertSame(CaptionAppearanceStyle.DEFAULT, CaptionAppearanceStyle.decode(""));
        var decoded = CaptionAppearanceStyle.decode("1,80,-1,0,-1,-1,-1,-1,-1,-1");
        assertEquals(-1, decoded.get(FONT));
        assertEquals(0, decoded.get(TEXT_OPACITY));
    }
    @Test public void importedFontOptionRoundTripsAndFallsBackWhenUnavailable() {
        var custom = CaptionAppearanceStyle.DEFAULT.with(FONT, CaptionCustomFont.FIRST_IMPORTED_ID);
        assertEquals(CaptionCustomFont.FIRST_IMPORTED_ID, custom.get(FONT));
        assertEquals(-1, CaptionAppearanceStyle.decode("1,4,-1,-1,-1,-1,-1,-1,-1,-1").get(FONT));
        assertEquals(custom, CaptionAppearanceStyle.decode(custom.encode()));
        assertFalse(custom.hasFontOverride());
        assertFalse(custom.changesText());
        assertEquals(CaptionAppearanceStyle.DEFAULT, custom.with(FONT, -1));
        assertEquals(3, CaptionAppearanceStyle.decode("1,3,-1,-1,-1,-1,-1,-1,-1,-1").get(FONT));
        assertTrue(CaptionAppearanceStyle.DEFAULT.with(FONT, 3).hasFontOverride());
    }

    @Test public void outlineRoundTripsWithoutChangingExistingShadowIds() {
        var base = CaptionAppearanceStyle.DEFAULT;
        var outline = base.with(SHADOW, CaptionAppearanceStyle.OUTLINE).with(SHADOW_COLOR, 2);
        assertTrue(CaptionAppearanceStyle.decode(outline.encode()).hasOutline());
        assertFalse(CaptionAppearanceStyle.decode(base.with(SHADOW, 0).encode()).hasOutline());
        assertFalse(CaptionAppearanceStyle.decode(base.with(SHADOW, 1).encode()).hasOutline());
        assertEquals(0x80FFFF00, outline.outlineColor(0x80456789));
        assertEquals(0x00FFFF00, outline.with(TEXT_OPACITY, 0).outlineColor(0xFF456789));
    }

    @Test public void distinctImportedFontIdsRoundTripIndependently() {
        var first = CaptionAppearanceStyle.DEFAULT.with(FONT, 1024);
        var second = CaptionAppearanceStyle.DEFAULT.with(FONT, 2048);
        assertEquals(first, CaptionAppearanceStyle.decode(first.encode()));
        assertEquals(second, CaptionAppearanceStyle.decode(second.encode()));
        assertEquals(2048, CaptionProfiles.secondaryStyle(first, second, 100, 130).get(FONT));
        assertFalse(first.hasFontOverride());
        assertFalse(second.hasFontOverride());
        assertEquals(-1, CaptionAppearanceStyle.decode("1,1024,-1,1024,-1,-1,-1,-1,-1,-1").get(TEXT_OPACITY));
    }

    @Test public void explicitNoneDiffersFromDefaultAndPreservesExistingIds() {
        var base = CaptionAppearanceStyle.DEFAULT;
        assertFalse(base.hasNoEdge());
        assertEquals(-1, base.get(SHADOW));
        assertEquals(base, CaptionAppearanceStyle.decode(CaptionAppearanceStyle.EXPLICIT_DEFAULT));
        var none = base.with(SHADOW, CaptionAppearanceStyle.NONE);
        assertTrue(CaptionAppearanceStyle.decode(none.encode()).hasNoEdge());
        assertEquals(3, none.get(SHADOW));
    }

    @Test public void independentSecondaryKeepsItsOwnTextAndLineStyleButSharesTheWindow() {
        var primary = CaptionAppearanceStyle.DEFAULT.with(FONT, 2).with(TEXT_COLOR, 4)
                .with(WINDOW_COLOR, 5).with(WINDOW_OPACITY, 0);
        var secondary = CaptionAppearanceStyle.DEFAULT.with(FONT, 1).with(TEXT_COLOR, 3)
                .with(LINE_OPACITY, 0).with(WINDOW_COLOR, 0).with(WINDOW_OPACITY, 10);
        var resolved = CaptionProfiles.secondaryStyle(primary, secondary, 100, 130);
        assertEquals(1, resolved.get(FONT));
        assertEquals(3, resolved.get(TEXT_COLOR));
        assertEquals(0, resolved.get(LINE_OPACITY));
        assertEquals(5, resolved.get(WINDOW_COLOR));
        assertEquals(0, resolved.get(WINDOW_OPACITY));
        assertEquals(1.3f, CaptionProfiles.sizeMultiplier(100, 130), 0.001f);
        assertEquals(1f, CaptionProfiles.sizeMultiplier(100, -1), 0.001f);
        assertEquals(primary, CaptionProfiles.secondaryStyle(primary, primary, 100, -1));
        assertEquals(0, CaptionProfiles.gapPixels(0, 2f, 8));
        assertEquals(8, CaptionProfiles.gapPixels(-1, 2f, 8));
        assertEquals(64, CaptionProfiles.gapPixels(99, 2f, 8));
    }
}
