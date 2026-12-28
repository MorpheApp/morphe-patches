/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.text.Layout;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import app.morphe.extension.music.patches.lyrics.derive.StoryAiResult;
import app.morphe.extension.music.patches.lyrics.derive.WeightedWord;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;

public class LyricsFontAndShareTest {

    @Before
    public void bootstrap() {
        app.morphe.extension.music.patches.lyrics.LyricsTestEnv.bootstrap();
        LyricsShareCardRenderer.setStringResolverForTests((key, locale) -> key);
    }

    @After
    public void clearStringResolver() {
        LyricsShareCardRenderer.setStringResolverForTests(null);
    }

    private static byte[] buildSyntheticSfnt(
            int sfntMagic,
            int weightClass,
            String fullFontName,
            boolean includeVariableAxes) {
        // Build OS/2 table (64 bytes minimum so fsSelection at offset 62 is present)
        ByteBuffer os2 = ByteBuffer.allocate(68).order(ByteOrder.BIG_ENDIAN);
        os2.putShort(0, (short) 4); // version
        os2.putShort(4, (short) weightClass); // usWeightClass
        os2.putShort(62, (short) (0x40)); // fsSelection (ITALIC vs REGULAR)
        byte[] os2Bytes = os2.array();

        // Build 'name' table with 1 UTF-16BE Windows record (platformID=3, encodingID=1, nameID=4)
        byte[] strBytes = fullFontName.getBytes(StandardCharsets.UTF_16BE);
        ByteBuffer name = ByteBuffer.allocate(6 + 12 + strBytes.length).order(ByteOrder.BIG_ENDIAN);
        name.putShort((short) 0); // format
        name.putShort((short) 1); // count
        name.putShort((short) (6 + 12)); // stringOffset
        name.putShort((short) 3); // platformID = Windows
        name.putShort((short) 1); // encodingID = Unicode BMP
        name.putShort((short) 0x0409); // languageID = en-US
        name.putShort((short) 4); // nameID = Full font name
        name.putShort((short) strBytes.length);
        name.putShort((short) 0);
        name.put(strBytes);
        byte[] nameBytes = name.array();

        byte[] fvarBytes = null;
        if (includeVariableAxes) {
            // fvar header (16 bytes) + 2 axis records (20 bytes each: 'wght' and 'wdth')
            ByteBuffer fvar = ByteBuffer.allocate(16 + 40).order(ByteOrder.BIG_ENDIAN);
            fvar.putShort((short) 1); // majorVersion
            fvar.putShort((short) 0); // minorVersion
            fvar.putShort((short) 16); // axesArrayOffset
            fvar.putShort((short) 2); // reserved
            fvar.putShort((short) 2); // axisCount = 2
            fvar.putShort((short) 20); // axisSize = 20
            fvar.putShort((short) 0); // instanceCount
            fvar.putShort((short) 0); // instanceSize
            // Axis 0: 'wght'
            fvar.putInt(0x77676874);
            fvar.put(new byte[16]);
            // Axis 1: 'wdth'
            fvar.putInt(0x77647468);
            fvar.put(new byte[16]);
            fvarBytes = fvar.array();
        }

        int numTables = includeVariableAxes ? 3 : 2;
        int headerSize = 12 + numTables * 16;
        int nameOff = headerSize + os2Bytes.length;
        int fvarOff = nameOff + nameBytes.length;

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteBuffer dir = ByteBuffer.allocate(headerSize).order(ByteOrder.BIG_ENDIAN);
        dir.putInt(sfntMagic);
        dir.putShort((short) numTables);
        dir.putShort((short) 32);
        dir.putShort((short) 1);
        dir.putShort((short) 0);

        // Record 1: OS/2
        dir.putInt(0x4F532F32);
        dir.putInt(0);
        dir.putInt(headerSize);
        dir.putInt(os2Bytes.length);
        // Record 2: name
        dir.putInt(0x6E616D65);
        dir.putInt(0);
        dir.putInt(nameOff);
        dir.putInt(nameBytes.length);
        if (includeVariableAxes) {
            // Record 3: fvar
            dir.putInt(0x66766172);
            dir.putInt(0);
            dir.putInt(fvarOff);
            dir.putInt(fvarBytes.length);
        }

        out.writeBytes(dir.array());
        out.writeBytes(os2Bytes);
        out.writeBytes(nameBytes);
        if (fvarBytes != null) {
            out.writeBytes(fvarBytes);
        }
        return out.toByteArray();
    }

    @Test
    public void fullscreenFontFollowsPanelUntilSeparatedAndSet() {
        boolean prevSeparate =
                app.morphe.extension.music.settings.Settings.LYRICS_TEXT_COLOR_SEPARATE.get();
        String prevPanel = app.morphe.extension.music.settings.Settings.LYRICS_CUSTOM_FONT.get();
        String prevFullscreen =
                app.morphe.extension.music.settings.Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.get();
        try {
            app.morphe.extension.music.settings.Settings.LYRICS_CUSTOM_FONT.save("panel.ttf|Panel Font");
            app.morphe.extension.music.settings.Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.save("");
            app.morphe.extension.music.settings.Settings.LYRICS_TEXT_COLOR_SEPARATE.save(false);
            assertEquals("Panel Font", LyricsFontManager.activeFontSummaryName(true));
            app.morphe.extension.music.settings.Settings.LYRICS_TEXT_COLOR_SEPARATE.save(true);
            assertEquals("Panel Font", LyricsFontManager.activeFontSummaryName(true));
            app.morphe.extension.music.settings.Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.save(
                    "fullscreen.ttf|Fullscreen Font");
            assertEquals("Fullscreen Font", LyricsFontManager.activeFontSummaryName(true));
            assertEquals("Panel Font", LyricsFontManager.activeFontSummaryName(false));
            app.morphe.extension.music.settings.Settings.LYRICS_TEXT_COLOR_SEPARATE.save(false);
            assertEquals("Panel Font", LyricsFontManager.activeFontSummaryName(true));
        } finally {
            app.morphe.extension.music.settings.Settings.LYRICS_TEXT_COLOR_SEPARATE.save(prevSeparate);
            app.morphe.extension.music.settings.Settings.LYRICS_CUSTOM_FONT.save(prevPanel);
            app.morphe.extension.music.settings.Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.save(prevFullscreen);
        }
    }

    @Test
    public void parsesStaticTrueTypeBoldFontMetadata() {
        byte[] sfProBold = buildSyntheticSfnt(0x00010000, 700, "SF Pro Bold", false);
        LyricsFontManager.FontMetadata meta = LyricsFontManager.parseFontMetadata(sfProBold);
        assertTrue(meta.valid());
        assertEquals("SF Pro Bold", meta.displayName());
        assertEquals(700, meta.weight());
        assertFalse(meta.italic());
        assertFalse(meta.hasWeightAxis());
        assertFalse(meta.hasWidthAxis());
    }

    @Test
    public void parsesOpenTypeExtraBoldVariableFontMetadata() {
        byte[] interExtraBold = buildSyntheticSfnt(0x4F54544F, 800, "Inter ExtraBold", true);
        LyricsFontManager.FontMetadata meta = LyricsFontManager.parseFontMetadata(interExtraBold);
        assertTrue(meta.valid());
        assertEquals("Inter ExtraBold", meta.displayName());
        assertEquals(800, meta.weight());
        assertTrue(meta.hasWeightAxis());
        assertTrue(meta.hasWidthAxis());
    }

    @Test
    public void rejectsNonFontBytes() {
        assertFalse(LyricsFontManager.parseFontMetadata((byte[]) null).valid());
        assertFalse(LyricsFontManager.parseFontMetadata(new byte[]{1, 2, 3, 4}).valid());
        assertFalse(LyricsFontManager.parseFontMetadata(
                "not a font file at all".getBytes(StandardCharsets.UTF_8)).valid());
    }

    @Test
    public void shareSelectionPreselectsActiveLinesAndEnforcesFiveLineLimit() {
        List<LyricsLine> lines = List.of(
                new LyricsLine(0, 1000, "♪", List.of()),
                new LyricsLine(1000, 2000, "Line one", List.of()),
                new LyricsLine(2000, 3000, "Line two", List.of()),
                new LyricsLine(3000, 4000, "Line three", List.of()),
                new LyricsLine(4000, 5000, "Line four", List.of()),
                new LyricsLine(5000, 6000, "Line five", List.of()),
                new LyricsLine(6000, 7000, "Line six", List.of())
        );

        LyricsShareSelection sel = new LyricsShareSelection();
        // Active set has musical note line 0 plus lines 2 and 3 -> preselects lines 2 and 3.
        sel.preselectActiveLines(lines, Set.of(0, 2, 3), 2, -1);
        assertEquals(2, sel.count());
        assertFalse(sel.isSelected(0));
        assertTrue(sel.isSelected(2));
        assertTrue(sel.isSelected(3));

        // Select up to 5 lines out of order (6, 1, 4)
        assertTrue(sel.toggle(6));
        assertTrue(sel.toggle(1));
        assertTrue(sel.toggle(4));
        assertEquals(5, sel.count());
        assertTrue(sel.isLimitReached());

        // Attempting to select a 6th line (5) is blocked
        assertFalse(sel.toggle(5));
        assertEquals(5, sel.count());

        // Exported lines are always in ascending song order
        assertEquals(List.of(1, 2, 3, 4, 6), sel.selectedIndicesInOrder());

        // Deselecting one allows selecting another
        assertTrue(sel.toggle(6));
        assertEquals(4, sel.count());
        assertTrue(sel.toggle(5));
        assertEquals(5, sel.count());
    }

    @Test
    public void visibleLinesDropCreditsAndKeepTranslationsAligned() {
        List<LyricsLine> lines = List.of(
                new LyricsLine(0, 1000, "Produced: Someone", List.of()),
                new LyricsLine(1000, 2000, "♪", List.of()),
                new LyricsLine(2000, 3000, "Line one", List.of()),
                new LyricsLine(3000, 4000, "Line two", List.of()));
        Lyrics lyrics = new Lyrics(lines, "Test", true, null, null, null, null,
                null, null, null);
        LyricsTextUtils.VisibleLines visible = LyricsTextUtils.visibleLines(
                lyrics, new TrackInfo("Song", "Artist", null, 0),
                List.of("Produced: Someone", "♪", "一行", "两行"));
        assertEquals(List.of("Line one", "Line two"), visible.source());
        assertEquals(List.of("一行", "两行"), visible.translated());
    }

    @Test
    public void cardCopyTextMirrorsVisibleElements() {
        List<WeightedWord> cloud = List.of(
                new WeightedWord("dream", 2), new WeightedWord("love", 5),
                new WeightedWord("night", 1));
        LyricsShareCardRenderer.ShareRenderOptions cloudOpts =
                new LyricsShareCardRenderer.ShareRenderOptions(
                        LyricsShareCardRenderer.BackgroundMode.BLUR_MESH,
                        LyricsShareCardRenderer.CardPalette.DEFAULT, null,
                        false, false, false, false, false, false,
                        false, false, false, false,
                        LyricsShareCardRenderer.CardMode.WORD_CLOUD, null,
                        null, cloud, null, "literary", 0, false, false);
        assertEquals("Title\nArtist\nlove, dream, night",
                LyricsShareDialog.buildCardCopyText(cloudOpts, List.of(),
                        "Title", "Artist", "Generated from %1$s", "Generated by AI", "No words to cloud"));

        StoryAiResult story = new StoryAiResult(false, "hook", "bg", "story", "meta", List.of(), "Genius");
        LyricsShareCardRenderer.ShareRenderOptions storyOpts =
                new LyricsShareCardRenderer.ShareRenderOptions(
                        LyricsShareCardRenderer.BackgroundMode.BLUR_MESH,
                        LyricsShareCardRenderer.CardPalette.DEFAULT, null,
                        false, false, false, false, false, false,
                        false, false, false, false,
                        LyricsShareCardRenderer.CardMode.STORY, null,
                        story, null, null, "literary", 0, true, true);
        assertEquals("Title\nArtist\n“hook”\nstory\nGenerated from Genius",
                LyricsShareDialog.buildCardCopyText(storyOpts, List.of(),
                        "Title", "Artist", "Generated from %1$s", "Generated by AI", "No words to cloud"));
        assertEquals("“hook”\nstory\nGenerated from Genius",
                LyricsShareDialog.buildCardCopyText(
                        new LyricsShareCardRenderer.ShareRenderOptions(
                                LyricsShareCardRenderer.BackgroundMode.BLUR_MESH,
                                LyricsShareCardRenderer.CardPalette.DEFAULT, null,
                                false, false, false, false, false, false,
                                false, false, false, true,
                                LyricsShareCardRenderer.CardMode.STORY, null,
                                story, null, null, "literary", 0, true, true),
                        List.of(), "Title", "Artist", "Generated from %1$s", "Generated by AI", "No words to cloud"));
    }

    @Test
    public void literaryTimeUsesNamedPeriodStrings() {
        assertEquals("morphe_music_lyrics_share_time_literary_00_02",
                LyricsShareCardRenderer.literaryTimeKey(java.time.LocalTime.of(1, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_02_04",
                LyricsShareCardRenderer.literaryTimeKey(java.time.LocalTime.of(3, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_17_18",
                LyricsShareCardRenderer.literaryTimeKey(java.time.LocalTime.of(17, 30)));
        assertEquals("morphe_music_lyrics_share_time_literary_21_00",
                LyricsShareCardRenderer.literaryTimeKey(java.time.LocalTime.of(23, 0)));
    }

    @Test
    public void footerRowsKeepOneUniformGapWhenHidden() {
        LyricsShareCardRenderer.FooterRows all = LyricsShareCardRenderer.footerRows(
                true, true, 1, 1);
        assertEquals(0f, all.keywordTop(), 0.01f);
        assertEquals(26f, all.sourceTop(), 0.01f);
        assertEquals(48f, all.dateTop(), 0.01f);
        assertEquals(78f, all.logoTop(), 0.01f);
        assertEquals(102f, all.totalHeight(), 0.01f);

        LyricsShareCardRenderer.FooterRows noDate = LyricsShareCardRenderer.footerRows(
                true, false, 1, 1);
        assertEquals(26f, noDate.sourceTop(), 0.01f);
        assertEquals(48f, noDate.logoTop(), 0.01f);
        assertEquals(72f, noDate.totalHeight(), 0.01f);
    }

    @Test
    public void shareCardRendererFitsTypographyAndCardGeometry() {
        LyricsShareCardRenderer.CardLayout square = LyricsShareCardRenderer.computeLayout(2);
        assertEquals(340f, square.cardWidth(), 0.01f);
        assertEquals(334f, square.cardHeight(), 0.01f);
        assertEquals(24f, square.padding(), 0.01f);
        assertEquals(48f, square.artworkSize(), 0.01f);

        LyricsShareCardRenderer.CardLayout fiveLine = LyricsShareCardRenderer.computeLayout(5);
        assertTrue(fiveLine.cardHeight() > square.cardHeight());
        assertTrue(fiveLine.lyricsHeight() > square.lyricsHeight());

        // 4 lines -> height = fontSize * 5.0; maxHeight = 90 -> fits ~18sp
        LyricsShareCardRenderer.TextFit fit = LyricsShareCardRenderer.fitLyricsImageText(
                90f, fontSize -> fontSize * 5.0);
        assertEquals(18f, fit.fontSize(), 0.1f);
        assertEquals(1f, fit.drawScale(), 0.001f);

        // Overflow even at minimum 13sp -> shrinks drawScale smoothly
        LyricsShareCardRenderer.TextFit overflow = LyricsShareCardRenderer.fitLyricsImageText(
                65f, fontSize -> fontSize * 10.0);
        assertEquals(13f, overflow.fontSize(), 0.01f);
        assertEquals(0.5f, overflow.drawScale(), 0.01f);

        List<LyricsShareCardRenderer.CardSwatch> swatches =
                LyricsShareCardRenderer.buildPaletteSwatches(LyricsShareCardRenderer.CardPalette.DEFAULT);
        assertTrue(swatches.size() >= 5);
        assertEquals(LyricsShareCardRenderer.BackgroundMode.BLUR_MESH, swatches.get(0).backgroundMode());
        assertEquals(LyricsShareCardRenderer.BackgroundMode.SOLID_COLOR, swatches.get(1).backgroundMode());

        // Custom flat color picks contrasting text ink automatically
        LyricsShareCardRenderer.CardSwatch bright = LyricsShareCardRenderer.forCustomSolidColor(0xFFFFFFFF);
        assertEquals(0xFF141416, bright.palette().textColor());
        LyricsShareCardRenderer.CardSwatch dark = LyricsShareCardRenderer.forCustomSolidColor(0xFF121218);
        assertEquals(0xFFFFFFFF, dark.palette().textColor());

        LyricsShareCardRenderer.CardPalette recoloured =
                LyricsShareCardRenderer.withTextColor(dark.palette(), 0xFFFFD54F);
        assertEquals(0xFFFFFFFF, recoloured.textColor());
        assertEquals(0xFFFFD54F, recoloured.accentColor());
        assertEquals(0xD0FFD54F, recoloured.secondaryTextColor());
        assertSame(dark.palette(), LyricsShareCardRenderer.withTextColor(dark.palette(), null));

        // Duet alignment: only split left/right when both sides appear in selection
        List<LyricsShareCardRenderer.ShareLineEntry> mixedDuet = List.of(
                new LyricsShareCardRenderer.ShareLineEntry("Part A", null, null, null, null, false, false),
                new LyricsShareCardRenderer.ShareLineEntry("Part B", null, null, null, null, true, false));
        boolean[] mixedAlign = LyricsShareCardRenderer.resolveEntryRightAlignments(mixedDuet, false);
        assertFalse(mixedAlign[0]);
        assertTrue(mixedAlign[1]);

        List<LyricsShareCardRenderer.ShareLineEntry> singleSideDuet = List.of(
                new LyricsShareCardRenderer.ShareLineEntry("Only B1", null, null, null, null, true, false),
                new LyricsShareCardRenderer.ShareLineEntry("Only B2", null, null, null, null, true, false));
        boolean[] singleAlign = LyricsShareCardRenderer.resolveEntryRightAlignments(singleSideDuet, false);
        assertFalse(singleAlign[0]);
        assertFalse(singleAlign[1]);

        LyricsShareCardRenderer.ShareLineEntry normalEntry =
                new LyricsShareCardRenderer.ShareLineEntry("x", null, null, null, null, false, false);
        LyricsShareCardRenderer.ShareLineEntry centeredEntry =
                new LyricsShareCardRenderer.ShareLineEntry("x", null, null, null, null, false, false, true);
        assertEquals(Layout.Alignment.ALIGN_NORMAL,
                LyricsShareCardRenderer.entryAlignment(normalEntry, false, false));
        assertEquals(Layout.Alignment.ALIGN_CENTER,
                LyricsShareCardRenderer.entryAlignment(centeredEntry, false, false));
        assertEquals(Layout.Alignment.ALIGN_CENTER,
                LyricsShareCardRenderer.entryAlignment(centeredEntry, true, true));

        // Branding off trims card height cleanly while still giving lyrics more headroom
        LyricsShareCardRenderer.CardLayout withBrand = LyricsShareCardRenderer.computeLayout(2, 1, true);
        LyricsShareCardRenderer.CardLayout noBrand = LyricsShareCardRenderer.computeLayout(2, 1, false);
        assertTrue(noBrand.cardHeight() < withBrand.cardHeight());
        assertTrue(noBrand.lyricsHeight() > withBrand.lyricsHeight());

        // Copy helper preserves BG vocals, Romaji, Translation cleanly
        String copied = LyricsShareDialog.buildCopyTextForSelection(
                List.of(new LyricsShareCardRenderer.ShareLineEntry(
                        "夢を見て", "Yume wo mite", "Dreaming", "(Ooh)", "(Yeah)", false, false)),
                true, true, true, false, "Song - Artist");
        assertEquals("(Ooh)\n夢を見て\n(Yeah)\nYume wo mite\nDreaming\n\nSong - Artist", copied);

        // Card width clamping and ShareSnapshot artwork ownership defaults
        assertEquals(120, LyricsShareCardRenderer.clampCardWidthPx(40));
        assertEquals(900, LyricsShareCardRenderer.clampCardWidthPx(900));
        DynamicBackgroundView.ShareSnapshot unowned = new DynamicBackgroundView.ShareSnapshot(
                null, null, LyricsShareCardRenderer.CardPalette.DEFAULT);
        assertFalse(unowned.ownsArtwork());
        DynamicBackgroundView.ShareSnapshot owned = new DynamicBackgroundView.ShareSnapshot(
                null, true, null, LyricsShareCardRenderer.CardPalette.DEFAULT);
        assertTrue(owned.ownsArtwork());

        LocalDate sample = LocalDate.of(2026, 11, 25);
        assertEquals("Wed, Nov 25, 2026",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, true, true));
        assertEquals("Wednesday",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, true, false));
        assertEquals("Nov 25, 2026",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, false, true));
        assertEquals("",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, false, false));

        assertEquals("morphe_music_lyrics_share_time_literary_00_02",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(1, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_02_04",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(3, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_04_06",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(5, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_06_08",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(7, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_08_11",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(9, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_11_13",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(12, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_13_15",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(14, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_15_17",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(16, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_17_18",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(17, 30)));
        assertEquals("morphe_music_lyrics_share_time_literary_18_19",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(18, 30)));
        assertEquals("morphe_music_lyrics_share_time_literary_19_21",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(20, 0)));
        assertEquals("morphe_music_lyrics_share_time_literary_21_00",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(23, 0)));
        assertEquals("Wed, Nov 25, 2026 · morphe_music_lyrics_share_time_literary_17_18",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, java.time.LocalTime.of(17, 30),
                        true, true, true));
        assertEquals("Wednesday · morphe_music_lyrics_share_time_literary_17_18",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, java.time.LocalTime.of(17, 30),
                        true, false, true));
        assertEquals("morphe_music_lyrics_share_time_literary_17_18",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, java.time.LocalTime.of(17, 30),
                        false, false, true));
        assertEquals("3 a.m.",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(3, 0), true));
        assertEquals("12 p.m.",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(12, 0), true));
        assertEquals("12 a.m.",
                LyricsShareCardRenderer.buildFooterTimeOfDaySuffix(java.time.LocalTime.of(0, 0), true));
        assertEquals("Wed, Nov 25, 2026 · 5 p.m.",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, java.time.LocalTime.of(17, 30),
                        true, true, true, true));

        // Locale-specific order: CJK puts the weekday after the date, others before.
        assertEquals("2026年11月25日 周三",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, null,
                        true, true, false, "literary", java.util.Locale.forLanguageTag("zh")));
        assertEquals("2026/11/25 水",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, null,
                        true, true, false, "literary", java.util.Locale.forLanguageTag("ja")));
        assertEquals("Mi., 25.11.2026",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, null,
                        true, true, false, "literary", java.util.Locale.forLanguageTag("de")));
        // Toggles still work with localized order: weekday off, date+time on in Chinese.
        // CLOCK uses ICU's natural short time (24-hour in Chinese).
        assertEquals("2026年11月25日 · 17:00",
                LyricsShareCardRenderer.buildFooterDateSuffix(sample, java.time.LocalTime.of(17, 0),
                        false, true, true, "clock", java.util.Locale.forLanguageTag("zh")));

        LyricsShareCardRenderer.CardLayout brandOnly =
                LyricsShareCardRenderer.computeLayout(2, 1, true, false, false);
        LyricsShareCardRenderer.CardLayout brandAndDate =
                LyricsShareCardRenderer.computeLayout(2, 1, true, true, true);
        LyricsShareCardRenderer.CardLayout dateOnly =
                LyricsShareCardRenderer.computeLayout(2, 1, false, true, true);
        assertEquals(brandOnly.cardHeight() + 30f, brandAndDate.cardHeight(), 0.01f);
        assertEquals(brandOnly.footerTop(), brandAndDate.footerTop(), 0.01f);
        assertEquals(brandAndDate.cardHeight() - 30f, dateOnly.cardHeight(), 0.01f);
        assertEquals(brandAndDate.footerTop(), dateOnly.footerTop(), 0.01f);
        assertEquals(dateOnly.lyricsHeight(), brandAndDate.lyricsHeight(), 0.01f);
        LyricsShareCardRenderer.CardLayout noFooter =
                LyricsShareCardRenderer.computeLayout(2, 1, false, false, false);
        assertTrue(noFooter.cardHeight() < brandOnly.cardHeight());
        assertTrue(noFooter.lyricsHeight() > brandOnly.lyricsHeight());

        LyricsShareCardRenderer.CardLayout withKeywords =
                LyricsShareCardRenderer.computeLayout(2, 1, true, false, false, true);
        assertEquals(withKeywords.cardHeight(), brandOnly.cardHeight() + 26f, 0.01f);
        assertEquals(withKeywords.footerTop(), brandOnly.footerTop(), 0.01f);
        assertEquals(withKeywords.lyricsHeight(), brandOnly.lyricsHeight(), 0.01f);

        String neutral = "Guess the song!";
        assertEquals(neutral, LyricsShareDialog.buildShareCaption(
                "Title", "Artist", "vid123", true, neutral));
        String normal = LyricsShareDialog.buildShareCaption(
                "Title", "Artist", "vid123", false, neutral);
        assertTrue(normal.contains("Title - Artist"));
        assertTrue(normal.contains("https://music.youtube.com/watch?v=vid123"));
        assertEquals("Title", LyricsShareDialog.buildShareCaption(
                "Title", "", "", false, neutral));
        assertEquals("", LyricsShareDialog.buildShareCaption(
                "", "", "", false, neutral));

        LyricsShareCardRenderer.ShareRenderOptions guess =
                new LyricsShareCardRenderer.ShareRenderOptions(
                        LyricsShareCardRenderer.BackgroundMode.BLUR_MESH,
                        LyricsShareCardRenderer.CardPalette.DEFAULT, null,
                        true, true, true, true, false, false,
                        true, true, true, true,
                        LyricsShareCardRenderer.CardMode.STORY, "love · dream · night",
                        new StoryAiResult(true, "hook", "bg", "story", "meta", List.of("mood"), "Genius"),
                        List.of(new WeightedWord("love", 5)), null, "literary", 0, true, true);
        assertTrue(guess.guessMode());
        assertTrue(guess.showTimeOfDay());
        assertEquals(LyricsShareCardRenderer.CardMode.STORY, guess.cardMode());
        assertEquals("love · dream · night", guess.keywordLine());
        assertNotNull(guess.wordCloud());
        assertEquals(1, guess.wordCloud().size());
        assertNotNull(guess.story());
        assertEquals("Genius", guess.story().sourceLabel());

        LyricsShareCardRenderer.CardLayout withStory =
                LyricsShareCardRenderer.computeLayout(2, 1, true, false, false, 0);
        assertEquals(brandOnly.cardHeight(), withStory.cardHeight(), 0.01f);

        LyricsShareCardRenderer.CardLayout twoKeywordLines =
                LyricsShareCardRenderer.computeLayout(2, 1, true, false, false, 2);
        assertEquals(brandOnly.cardHeight() + 46f, twoKeywordLines.cardHeight(), 0.01f);

        LyricsShareCardRenderer.CardLayout oneSourceLine =
                LyricsShareCardRenderer.computeLayout(2, 1, true, false, false, false, 0, 1);
        LyricsShareCardRenderer.CardLayout twoSourceLines =
                LyricsShareCardRenderer.computeLayout(2, 1, true, false, false, false, 0, 2);
        assertEquals(oneSourceLine.cardHeight(), twoSourceLines.cardHeight() - 16f, 0.01f);
        assertEquals(oneSourceLine.footerTop(), twoSourceLines.footerTop(), 0.01f);
        assertEquals(oneSourceLine.lyricsHeight(), twoSourceLines.lyricsHeight(), 0.01f);
        assertEquals("Generated from Genius Verified · Last.fm",
                LyricsShareCardRenderer.buildSourceLine(
                        "Generated from %1$s", "Generated by AI", "Genius Verified · Last.fm"));
        assertEquals("Generated by AI", LyricsShareCardRenderer.buildSourceLine(
                "Generated from %1$s", "Generated by AI", "AI"));
        assertEquals("Generated by AI", LyricsShareCardRenderer.buildSourceLine(
                "Generated from %1$s", "Generated by AI", "Lyrics imagery"));
        assertEquals("", LyricsShareCardRenderer.buildSourceLine(
                "Generated from %1$s", "Generated by AI", ""));

        List<WeightedWord> seven = List.of(
                new WeightedWord("a", 7), new WeightedWord("b", 6), new WeightedWord("c", 5),
                new WeightedWord("d", 4), new WeightedWord("e", 3), new WeightedWord("f", 2),
                new WeightedWord("g", 1));
        assertEquals("#a #b #c #d #e", LyricsShareDialog.buildHashtagLine(seven, 5));
        assertEquals("#heart\u00A0break #dream", LyricsShareDialog.buildHashtagLine(
                List.of(new WeightedWord("heart break", 5), new WeightedWord("dream", 4)), 5));
        assertEquals("", LyricsShareDialog.buildHashtagLine(null, 5));

        assertEquals("calm\u00A0· wistful\u00A0· raw", LyricsShareDialog.buildMoodLine(
                List.of("calm", "", "wistful", "raw", "tender", "hopeful"), 3));
        assertEquals("", LyricsShareDialog.buildMoodLine(null, 5));

        StringBuilder tooLong = new StringBuilder();
        for (int i = 0; i < StoryAiResult.MAX_STORY_WORDS + 5; i++) {
            tooLong.append(i == 0 ? "word" : " word").append(i);
        }
        String limited = StoryAiResult.limitStoryWords(tooLong.toString());
        assertEquals(StoryAiResult.MAX_STORY_WORDS, limited.split("\\s+").length);
        assertFalse(limited.endsWith("…"));
        assertEquals(tooLong.toString(), StoryAiResult.normalizeOrNull(tooLong.toString()));
        assertNull(StoryAiResult.normalizeOrNull("none"));

        StoryAiResult variants = new StoryAiResult(false, "hook", "bg", "story", "img", List.of(), "");
        assertEquals("story", LyricsShareCardRenderer.storyParagraph(variants, 0));
        assertEquals("bg", LyricsShareCardRenderer.storyParagraph(variants, 1));
        assertEquals("img", LyricsShareCardRenderer.storyParagraph(variants, 2));
        assertEquals("story", LyricsShareCardRenderer.storyParagraph(
                new StoryAiResult(false, "hook", "", "story", "", List.of(), ""), 1));
        assertEquals("", LyricsShareCardRenderer.storyParagraph(null, 2));

        assertEquals(StoryAiResult.MAX_HOOK_CHARS,
                StoryAiResult.limitHook("x".repeat(40)).length());
        assertEquals("one short line", StoryAiResult.limitHook("  one   short line  "));
    }

    @Test
    public void wordAnimationModeHelpersReflectStoredValue() {
        app.morphe.extension.music.settings.Settings.LYRICS_WORD_ANIMATION_MODE.save(
                app.morphe.extension.music.settings.Settings.WORD_ANIM_SMOOTH);
        assertTrue(app.morphe.extension.music.settings.Settings.isWordAnimSmooth());
        assertFalse(app.morphe.extension.music.settings.Settings.isWordAnimCharacter());
        assertFalse(app.morphe.extension.music.settings.Settings.isWordAnimKaraoke());

        app.morphe.extension.music.settings.Settings.LYRICS_WORD_ANIMATION_MODE.save(
                app.morphe.extension.music.settings.Settings.WORD_ANIM_CHARACTER);
        assertFalse(app.morphe.extension.music.settings.Settings.isWordAnimSmooth());
        assertTrue(app.morphe.extension.music.settings.Settings.isWordAnimCharacter());

        app.morphe.extension.music.settings.Settings.LYRICS_WORD_ANIMATION_MODE.save(
                app.morphe.extension.music.settings.Settings.WORD_ANIM_KARAOKE);
        assertTrue(app.morphe.extension.music.settings.Settings.isWordAnimKaraoke());

        app.morphe.extension.music.settings.Settings.LYRICS_WORD_ANIMATION_MODE.save(
                app.morphe.extension.music.settings.Settings.WORD_ANIM_SHARP);
        assertFalse(app.morphe.extension.music.settings.Settings.isWordAnimSmooth());
        assertFalse(app.morphe.extension.music.settings.Settings.isWordAnimCharacter());
        assertFalse(app.morphe.extension.music.settings.Settings.isWordAnimKaraoke());
    }

    @Test
    public void reloadIncrementsFontRevision() {
        int before = LyricsFontManager.revision();
        LyricsFontManager.reload(null);
        int after = LyricsFontManager.revision();
        assertEquals(before + 1, after);
    }
}
