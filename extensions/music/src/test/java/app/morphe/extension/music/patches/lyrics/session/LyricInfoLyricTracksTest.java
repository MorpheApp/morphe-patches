package app.morphe.extension.music.patches.lyrics.session;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.List;

import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;

public class LyricInfoLyricTracksTest {

    private static final String T = "[00:01.000]";
    private static final String ORIGINAL = T + "你好\n";
    private static final String TRANS = T + "hello\n";
    private static final String ROMA = T + "ni hao\n";

    private static final List<LyricsLine> LINES = List.of(new LyricsLine(1000, "你好"));
    private static final List<String> TRANSLATED = List.of("hello");
    private static final List<LyricsLine> ROMANIZED = List.of(new LyricsLine(1000, "ni hao"));

    @Test
    public void case1NormalPlusTrans() {
        LyricInfoLockScreenLyrics.TimedLyricTracks tracks = tracks("NONE", true, false, false, TRANSLATED, null);
        assertEquals(ORIGINAL, tracks.lyric());
        assertEquals(TRANS, tracks.translationLyric());
    }

    @Test
    public void case2NormalPlusRomaUsesTranslationTrack() {
        LyricInfoLockScreenLyrics.TimedLyricTracks tracks = tracks("NONE", false, true, false, null, ROMANIZED);
        assertEquals(ORIGINAL, tracks.lyric());
        assertEquals(ROMA, tracks.translationLyric());
    }

    @Test
    public void case3SingleTrackModes() {
        LyricInfoLockScreenLyrics.TimedLyricTracks normal = tracks("NONE", false, false, false, null, null);
        assertEquals(ORIGINAL, normal.lyric());
        assertNull(normal.translationLyric());

        LyricInfoLockScreenLyrics.TimedLyricTracks onlyTrans = tracks("TRANS", true, false, false, TRANSLATED, null);
        assertEquals(TRANS, onlyTrans.lyric());
        assertNull(onlyTrans.translationLyric());

        LyricInfoLockScreenLyrics.TimedLyricTracks onlyRoma = tracks("ROMA", false, true, false, null, ROMANIZED);
        assertEquals(ROMA, onlyRoma.lyric());
        assertNull(onlyRoma.translationLyric());
    }

    @Test
    public void case3SingleTrackModesFallBackToOriginalWhenSideIsMissing() {
        LyricInfoLockScreenLyrics.TimedLyricTracks onlyTrans = tracks("TRANS", true, false, false, List.of(""), null);
        assertEquals(ORIGINAL, onlyTrans.lyric());
        assertNull(onlyTrans.translationLyric());

        LyricInfoLockScreenLyrics.TimedLyricTracks onlyRoma = tracks("ROMA", false, true, false, null, List.of(new LyricsLine(1000, "")));
        assertEquals(ORIGINAL, onlyRoma.lyric());
        assertNull(onlyRoma.translationLyric());
    }

    @Test
    public void case4DualRomaTrans() {
        LyricInfoLockScreenLyrics.TimedLyricTracks tracks =
                tracks("BOTH", true, true, false, TRANSLATED, ROMANIZED);   // swap=false: roma first
        assertEquals(ROMA, tracks.lyric());
        assertEquals(TRANS, tracks.translationLyric());
    }

    @Test
    public void case4DualTransRomaRespectsSwap() {
        LyricInfoLockScreenLyrics.TimedLyricTracks tracks =
                tracks("BOTH", true, true, true, TRANSLATED, ROMANIZED);    // swap=true: translation first
        assertEquals(TRANS, tracks.lyric());
        assertEquals(ROMA, tracks.translationLyric());
    }

    @Test
    public void case4UsesDualLineFallbacksPerLine() {
        LyricInfoLockScreenLyrics.TimedLyricTracks onlyTrans = tracks("BOTH", true, true, false, TRANSLATED, null);
        assertEquals(ORIGINAL, onlyTrans.lyric());
        assertEquals(TRANS, onlyTrans.translationLyric());

        LyricInfoLockScreenLyrics.TimedLyricTracks onlyRoma = tracks("BOTH", true, true, true, null, ROMANIZED);
        assertEquals(ROMA, onlyRoma.lyric());
        assertNull(onlyRoma.translationLyric());
    }

    @Test
    public void case5NormalTransRomaShowsOriginalOnly() {
        LyricInfoLockScreenLyrics.TimedLyricTracks tracks = tracks("NONE", true, true, true, TRANSLATED, ROMANIZED);
        assertEquals(ORIGINAL, tracks.lyric());
        assertNull(tracks.translationLyric());
    }

    @Test
    public void unknownModeFallsBackToOriginal() {
        LyricInfoLockScreenLyrics.TimedLyricTracks tracks = tracks("WAT", false, false, false, TRANSLATED, ROMANIZED);
        assertEquals(ORIGINAL, tracks.lyric());
        assertNull(tracks.translationLyric());
    }

    @Test
    public void timeMapperAppliesToBothLanes() {
        LyricInfoLockScreenLyrics.TimedLyricTracks tracks =
                LyricInfoLockScreenLyrics.toLineLrcWithSecondary(LINES,
                        new LyricsPresentation.RenderState("NONE", true, false, false, TRANSLATED, null),
                        timeMs -> timeMs + 250);
        assertEquals("[00:01.250]你好\n", tracks.lyric());
        assertEquals("[00:01.250]hello\n", tracks.translationLyric());
    }

    private static LyricInfoLockScreenLyrics.TimedLyricTracks tracks(String mode, boolean translationShown,
                                                                   boolean romanizationShown, boolean swap,
                                                                   List<String> translated,
                                                                   List<LyricsLine> romanized) {
        return LyricInfoLockScreenLyrics.toLineLrcWithSecondary(LINES,
                new LyricsPresentation.RenderState(mode, translationShown, romanizationShown, swap,
                        translated, romanized));
    }
}
