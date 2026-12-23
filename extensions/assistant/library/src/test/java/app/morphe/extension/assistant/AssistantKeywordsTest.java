/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.assistant.AssistantKeywords.KeywordCandidate;
import app.morphe.extension.assistant.AssistantKeywords.MatchResult;
import app.morphe.extension.shared.TestEnvironment;

public class AssistantKeywordsTest {

    private static final FakeHost HOST = new FakeHost();
    private static final SettingEntry HIDE_SHORTS = FakeHost.entry("morphe_hide_shorts", "Hide Shorts shelf", "Shelf is hidden");
    private static final SettingEntry NAVBAR = FakeHost.entry("morphe_navbar", "Navigation bar opacity", "Bar is see through");
    private static final SettingEntry AVATARS = FakeHost.entry("morphe_avatars", "Round avatars", "",
            "Look", FakeHost.LOOK_SCREEN, "circle pictures of people");
    private static final List<SettingEntry> ENTRIES = List.of(HIDE_SHORTS, NAVBAR, AVATARS);

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static List<SettingEntry> scored(String query) {
        return AssistantKeywords.scoreKeywordCandidates(HOST, ENTRIES, query).stream()
                .map(KeywordCandidate::entry).toList();
    }

    private static List<SettingEntry> entries(List<MatchResult> results) {
        return results.stream().map(MatchResult::entry).toList();
    }

    @Test
    public void termsMatchWholeWordsAndPlurals() {
        assertTrue(AssistantKeywords.matchesWholeTerm("hide the tab bar", "tab bar"));
        assertTrue(AssistantKeywords.matchesWholeTerm("all comments, too", "comment"));
        assertTrue(AssistantKeywords.matchesWholeTerm("tablet tab", "tab"));
        assertFalse(AssistantKeywords.matchesWholeTerm("tablet", "tab"));
        assertFalse(AssistantKeywords.matchesWholeTerm("crab", "ab"));
        assertFalse(AssistantKeywords.matchesWholeTerm("tab", "tabs"));
        assertFalse(AssistantKeywords.matchesWholeTerm("tab", ""));
    }

    @Test
    public void appWordsOfTheHostCount() {
        assertTrue(AssistantKeywords.hasAppWord(HOST, "hide the button"));
        assertTrue(AssistantKeywords.hasAppWord(HOST, "no more SHORTS"));
        assertFalse(AssistantKeywords.hasAppWord(HOST, "cook dinner"));
    }

    @Test
    public void bestMatchIsFirst() {
        assertEquals(List.of(HIDE_SHORTS), scored("Shorts"));
        assertEquals("Only the synonyms are in the text",
                List.of(NAVBAR), scored("transparent toolbar"));
        assertEquals(HIDE_SHORTS, scored("remove the shorts shelf").get(0));
        assertEquals(List.of(), scored("cook dinner"));
        assertEquals("Words that fit any setting are ignored", List.of(), scored("please turn the example app"));
    }

    @Test
    public void questionsAboutTheLookFindTheScreen() {
        assertEquals(List.of(AVATARS), scored("nicer appearance"));
        assertEquals(List.of(AVATARS), entries(AssistantKeywords.selectMoreKeywords(
                HOST, ENTRIES, "nicer appearance", null, false)));
    }

    @Test
    public void shownResultsAreNotRepeated() {
        List<MatchResult> shown = List.of(new MatchResult(NAVBAR, null));
        List<MatchResult> candidates = List.of(new MatchResult(HIDE_SHORTS, "a"), new MatchResult(NAVBAR, "b"),
                new MatchResult(HIDE_SHORTS, "c"));
        assertEquals(List.of(new MatchResult(HIDE_SHORTS, "a")), AssistantKeywords.filterOutSeen(shown, candidates));
    }

    @Test
    public void builtInSettingsNeedTheDistinctiveWords() {
        BuiltInSetting privacy = FakeHost.builtIn("privacy", "Privacy", "Who can see you", "online status", "hidden");
        BuiltInSetting language = FakeHost.builtIn("language", "Language", "Language of the app", "translate");
        List<BuiltInSetting> all = List.of(privacy, language);

        assertEquals(List.of(language), AssistantKeywords.matchBuiltIns(HOST, all, "change the language"));
        assertEquals(List.of(privacy), AssistantKeywords.matchBuiltIns(HOST, all, "online status"));
        assertEquals(List.of(), AssistantKeywords.matchBuiltIns(HOST, all, "online weather"));
        assertEquals(List.of(), AssistantKeywords.matchBuiltIns(HOST, all, "change it"));
        assertEquals("Who can see you. online status, hidden", AssistantKeywords.buildBuiltInSearchText(privacy));
    }

    @Test
    public void hintsAreMatchedByTheirWords() {
        assertEquals(List.of(AVATARS), AssistantKeywords.findHintMatches(HOST, ENTRIES, "circles around people"));
        assertEquals(List.of(), AssistantKeywords.findHintMatches(HOST, ENTRIES, "shorts"));
    }

    @Test
    public void searchTextHasTheKeyTheHintAndSynonyms() {
        String text = AssistantKeywords.buildSearchText(AVATARS);
        assertTrue(text, text.startsWith("avatars. circle pictures of people. Look. "));
        assertTrue(text, text.contains("appearance"));

        String navbar = AssistantKeywords.buildSearchText(NAVBAR);
        assertTrue(navbar, navbar.contains("transparent"));
        assertFalse("Words of the text are not repeated", navbar.contains(", see through"));
    }
}
