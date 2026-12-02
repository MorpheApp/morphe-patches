package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field.*;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle;

public class CaptionAppearanceResetTest {
    @Test
    public void primaryResetPreservesInheritedSecondaryAndSharedWindow() {
        var prior = CaptionAppearanceStyle.DEFAULT.with(FONT, 1).with(TEXT_OPACITY, 0)
                .with(WINDOW_COLOR, 3).with(WINDOW_OPACITY, 0);
        var reset = CaptionAppearanceActivity.resetPrimaryStyle(prior, "", 135, -1, 100);

        assertEquals(CaptionAppearanceStyle.DEFAULT.with(WINDOW_COLOR, 3).with(WINDOW_OPACITY, 0),
                CaptionAppearanceStyle.decode(reset.primaryStyle()));
        assertEquals(CaptionAppearanceStyle.DEFAULT.with(FONT, 1).with(TEXT_OPACITY, 0),
                CaptionAppearanceStyle.decode(reset.secondaryStyle()));
        assertEquals(135, reset.secondarySize());
    }

    @Test
    public void primaryResetLeavesExplicitSecondaryAlone() {
        var secondary = CaptionAppearanceStyle.DEFAULT.with(LINE_OPACITY, 4).encode();
        var reset = CaptionAppearanceActivity.resetPrimaryStyle(
                CaptionAppearanceStyle.DEFAULT.with(FONT, 1), secondary, 120, 80, 100);

        assertEquals("", reset.primaryStyle());
        assertEquals(secondary, reset.secondaryStyle());
        assertEquals(80, reset.secondarySize());
    }

    @Test
    public void alreadyDefaultSecondaryCanKeepFollowing() {
        var reset = CaptionAppearanceActivity.resetPrimaryStyle(
                CaptionAppearanceStyle.DEFAULT.with(WINDOW_COLOR, 3), "", 100, -1, 100);

        assertEquals("", reset.secondaryStyle());
        assertEquals(-1, reset.secondarySize());
    }
}
