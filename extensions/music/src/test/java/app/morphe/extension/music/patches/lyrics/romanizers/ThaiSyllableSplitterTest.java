/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5757
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Mirrors PyThaiNLP's dictionary syllable tokenizer on the common greeting words. */
public class ThaiSyllableSplitterTest {

    private static final String[] SYLLABLES = {
            "สวัส", "ดี", "กรุง", "เทพ", "ภา", "ษา", "ไทย", "ที่", "คน", "ครับ",
            "ขอบ", "คุณ", "ดู", "ที", "วี", "ประ", "เทศ", "มหา", "วิทยา", "ลัย",
            "การ", "เมือง", "หวัด", "ผม", "รัก", "วัน", "นี้", "พรุ่ง", "อ่าน",
            "หนัง", "สือ", "ไป", "โรง", "เรียน", "กิน", "ข้าว", "น้ำ", "ใจ",
            "ความ", "ภาษ"
    };

    private static ThaiSyllableSplitter splitter() throws Exception {
        Path file = Files.createTempFile("thai-syllables-test", ".bin");
        file.toFile().deleteOnExit();
        WordReadingTable.Builder builder =
                new WordReadingTable.Builder(file, WordListStore.THAI_SYLLABLES.magic, 1 << 12);
        for (String s : SYLLABLES) builder.put(s, "1");
        builder.finish(0);
        WordReadingTable table = WordReadingTable.open(file, WordListStore.THAI_SYLLABLES.magic);
        return new ThaiSyllableSplitter(table);
    }

    @Test
    public void splitsGreetingWordsIntoSyllables() throws Exception {
        ThaiSyllableSplitter splitter = splitter();
        assertEquals(List.of("สวัส", "ดี"), splitter.split("สวัสดี"));
        assertEquals(List.of("กรุง", "เทพ"), splitter.split("กรุงเทพ"));
        // The TCC constraint picks pha and sa rather than a longer match that ends inside a cluster.
        assertEquals(List.of("ภา", "ษา"), splitter.split("ภาษา"));
        assertEquals(List.of("ไทย"), splitter.split("ไทย"));
        assertEquals(List.of("ที่"), splitter.split("ที่"));
        assertEquals(List.of("คน"), splitter.split("คน"));
        assertEquals(List.of("สวัส", "ดี", "ครับ"), splitter.split("สวัสดีครับ"));
        assertEquals(List.of("ขอบ", "คุณ"), splitter.split("ขอบคุณ"));
        assertEquals(List.of("ดู", "ที", "วี"), splitter.split("ดูทีวี"));
    }

    @Test
    public void keepsUnknownClusters() throws Exception {
        ThaiSyllableSplitter splitter = splitter();
        // The preposed vowel sara e is a TCC on its own; it is kept, never dropped.
        List<String> parts = splitter.split("เ");
        assertEquals(1, parts.size());
        assertEquals("เ", parts.get(0));
    }
}
