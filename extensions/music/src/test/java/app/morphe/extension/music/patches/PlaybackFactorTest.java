package app.morphe.extension.music.patches;

import app.morphe.extension.music.patches.lyrics.LyricsTestEnv;
import app.morphe.extension.music.settings.Settings;
import org.junit.Test;
import static org.junit.Assert.*;

public class PlaybackFactorTest {
    @Test public void acceptsBoundsDecimalCommaAndFactorSuffix() {
        LyricsTestEnv.bootstrap();
        assertEquals(0.25f, Settings.parsePlaybackFactor("0.25x"), 0f);
        assertEquals(3f, Settings.parsePlaybackFactor("3.00X"), 0f);
        assertEquals(1.23f, Settings.parsePlaybackFactor(" 1,23 "), 0f);
    }
    @Test public void rejectsNonFiniteAndOutOfRangeFactors() {
        LyricsTestEnv.bootstrap();
        for (String value : new String[]{"NaN", "Infinity", "-Infinity", "0.24", "3.01", ""}) {
            assertThrows(IllegalArgumentException.class, () -> Settings.parsePlaybackFactor(value));
        }
    }
}
