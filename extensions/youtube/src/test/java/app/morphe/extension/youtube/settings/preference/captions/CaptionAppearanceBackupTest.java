/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import app.morphe.extension.youtube.patches.captions.CaptionSettingsMigration;

import org.json.JSONObject;
import org.junit.Test;

public class CaptionAppearanceBackupTest {
    private static String migrateGeometry(String settings) {
        return CaptionSettingsMigration.prepareBackup(settings, "", "");
    }

    @Test
    public void malformedSettingsReachTheSharedImporterUnchanged() {
        String malformed = "{\"caption_width_native_percent\":";
        assertEquals(malformed, migrateGeometry(malformed));
    }

    @Test
    public void explicitDefaultWidthSurvivesTwoImportsAndAutomaticModeWins() throws Exception {
        String first = migrateGeometry("""
                {"caption_width_native_percent":100,"bilingual_caption_width":100,"bilingual_caption_width_mode":1}
                """);
        JSONObject values = new JSONObject(first);
        assertEquals(0, values.getInt("caption_width_mode"));
        assertEquals(1, values.getInt("bilingual_caption_width_mode"));
        assertEquals(first, migrateGeometry(first));
        assertEquals("{}", migrateGeometry("{}"));
    }

    @Test
    public void legacyWidthAndSizePopulateBothProfilesWithoutConvertingDpPosition() throws Exception {
        JSONObject migrated = new JSONObject(migrateGeometry(
                "\"caption_width_percent\": 80, \"caption_scale\": 120, \"caption_vertical_offset\": 30,"));
        assertEquals(68, migrated.getInt("caption_width_native_percent"));
        assertEquals(68, migrated.getInt("bilingual_caption_width"));
        assertEquals(120, migrated.getInt("bilingual_caption_scale"));
        assertFalse(migrated.has("bilingual_caption_position"));
    }

    @Test
    public void explicitBilingualValuesAndModernDefaultsArePreserved() throws Exception {
        JSONObject migrated = new JSONObject(migrateGeometry("""
                {"caption_width":80, "bilingual_caption_width":100}
                """));
        assertEquals(100, migrated.getInt("bilingual_caption_width"));
        String currentExport = "\"caption_scale\": 120";
        assertEquals(currentExport, migrateGeometry(currentExport));
    }
    @Test
    public void repeatedLegacyImportPreservesExplicitProfileValuesAndDpOffset() throws Exception {
        String first = migrateGeometry("""
                {"caption_width_percent":80,"caption_width_native_percent":91,
                 "caption_scale":125,"bilingual_caption_scale":100,
                 "caption_position":42,"bilingual_caption_position":-1,
                 "bilingual_caption_width":100,"caption_vertical_offset":30}
                """);
        JSONObject values = new JSONObject(first);
        assertEquals(91, values.getInt("caption_width_native_percent"));
        assertEquals(100, values.getInt("bilingual_caption_width"));
        assertEquals(100, values.getInt("bilingual_caption_scale"));
        assertEquals(-1, values.getInt("bilingual_caption_position"));
        assertEquals(30, values.getInt("caption_vertical_offset"));
        assertEquals(values.toString(), new JSONObject(
                migrateGeometry(first)).toString());
    }

    @Test
    public void legacyScreenWidthAndPositionPopulateMissingProfiles() throws Exception {
        JSONObject values = new JSONObject(migrateGeometry("""
                {"caption_width":80,"caption_scale":115,"caption_position":37,"caption_vertical_offset":-12}
                """));
        assertEquals(68, values.getInt("caption_width_native_percent"));
        assertEquals(68, values.getInt("bilingual_caption_width"));
        assertEquals(115, values.getInt("bilingual_caption_scale"));
        assertEquals(37, values.getInt("bilingual_caption_position"));
        assertEquals(-12, values.getInt("caption_vertical_offset"));
    }

    @Test
    public void olderBackupsPreserveStylesAndFullResetRemainsExplicit() throws Exception {
        String single = "1,-1,-1,0,-1,-1,-1,-1,-1,-1";
        String dual = "1,1,-1,-1,-1,-1,-1,-1,-1,-1";
        String old = CaptionSettingsMigration.prepareBackup(
                "\"caption_scale\": 120,", single, dual);
        assertEquals(single, new JSONObject(old).getString("caption_style_profile"));
        assertEquals(dual, new JSONObject(old).getString("bilingual_caption_style_profile"));
        assertEquals(old, CaptionSettingsMigration.prepareBackup(old, single, dual));
        assertEquals("{}", CaptionSettingsMigration.prepareBackup("{}", single, dual));
        String explicit = "\"caption_style_profile\":\"\",";
        assertEquals(explicit, CaptionSettingsMigration.prepareBackup(explicit, single, dual));
    }
    @Test
    public void oldLanguageSlotsConvertOnceAndExplicitEmptyListsWin() throws Exception {
        String old = "{\"preferred_caption_language\":\"pt-BR\",\"caption_fallback_language_1\":\"ja\","
                + "\"caption_favorite_language_2\":\"de\",\"caption_favorite_language_3\":\"ja\"}";
        String modern = CaptionSettingsMigration.prepareBackup(old, "", "");
        var values = new JSONObject(modern);
        assertEquals("pt-br,ja", values.getString("caption_language_order"));
        assertEquals("de,ja", values.getString("caption_favorites"));
        assertEquals(modern, CaptionSettingsMigration.prepareBackup(modern, "", ""));
        values.put("caption_language_order", "").put("caption_favorites", "");
        assertEquals(values.toString(), CaptionSettingsMigration.prepareBackup(values.toString(), "", ""));
    }
}
