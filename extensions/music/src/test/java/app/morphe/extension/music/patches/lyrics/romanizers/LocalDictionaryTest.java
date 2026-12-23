/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.romanizers;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

public class LocalDictionaryTest {

    @Test
    public void savedChoiceIsReadBack() {
        assertEquals("kuromoji,sudachi,unidict,pinyin,cldr,jieba,stopwords_iso,proper_nouns,thai",
                LocalDictionary.serialize(EnumSet.allOf(LocalDictionary.class)));

        for (LocalDictionary dictionary : LocalDictionary.values()) {
            Set<LocalDictionary> choice = EnumSet.of(dictionary, LocalDictionary.CLDR);
            assertEquals(choice, LocalDictionary.parse(LocalDictionary.serialize(choice)));
        }
    }

    @Test
    public void choiceOfNoneIsNotBlank() {
        Set<LocalDictionary> none = EnumSet.noneOf(LocalDictionary.class);

        assertEquals("none", LocalDictionary.serialize(none));
        assertEquals(none, LocalDictionary.parse("none"));
        assertEquals(none, LocalDictionary.parse(""));
        assertEquals(none, LocalDictionary.parse(" , yue,unknown"));
    }

    @Test
    public void readsEditedAndOldValues() {
        assertEquals(EnumSet.of(LocalDictionary.CLDR, LocalDictionary.THAI),
                LocalDictionary.parse(" CLDR , thai,"));
        assertEquals(EnumSet.of(LocalDictionary.SUDACHI, LocalDictionary.UNIDICT, LocalDictionary.PINYIN),
                LocalDictionary.parse("ja,zh"));
    }

    @Test
    public void addsTheDictionariesTheChoiceReads() {
        assertEquals(EnumSet.of(LocalDictionary.JIEBA, LocalDictionary.PINYIN, LocalDictionary.UNIDICT),
                LocalDictionary.withRequired(EnumSet.of(LocalDictionary.JIEBA)));
        assertEquals(EnumSet.of(LocalDictionary.PINYIN, LocalDictionary.UNIDICT),
                LocalDictionary.withRequired(EnumSet.of(LocalDictionary.PINYIN)));
        for (LocalDictionary dictionary : Arrays.asList(LocalDictionary.UNIDICT, LocalDictionary.KUROMOJI)) {
            assertEquals(EnumSet.of(dictionary), LocalDictionary.withRequired(EnumSet.of(dictionary)));
        }
    }
}
