/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.BeforeClass;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import app.morphe.extension.assistant.AssistantCatalog.SettingEntry;
import app.morphe.extension.assistant.AssistantModel.ModelReply;
import app.morphe.extension.shared.TestEnvironment;

public class AssistantModelTest {

    private static final FakeHost HOST = new FakeHost();
    private static final SettingEntry HIDE_SHORTS = FakeHost.entry("hide_shorts", "Hide Shorts", "Shorts are hidden");
    private static final SettingEntry ORDER = FakeHost.entry("order", "Button order", "Order of the buttons");
    private static final BuiltInSetting PRIVACY = FakeHost.builtIn("privacy", "Privacy", "Who can see you");

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    private static ModelReply parse(String query, String reply) {
        return AssistantModel.parseModelReply(HOST, List.of(HIDE_SHORTS, ORDER), List.of(PRIVACY),
                Set.of("hide_shorts", "order", "builtin_privacy"), query, reply);
    }

    @Test
    public void offTopicReplies() {
        assertTrue(AssistantModel.isOffTopicReply("offtopic"));
        assertTrue(AssistantModel.isOffTopicReply("\n 1. `OffTopic`.\nmore"));
        assertTrue(AssistantModel.isOffTopicReply("- offtopic | something"));
        assertTrue(AssistantModel.isOffTopicReply("offtopic: this is not a setting"));
        assertFalse(AssistantModel.isOffTopicReply("offtopics"));
        assertFalse(AssistantModel.isOffTopicReply("page_1\nofftopic"));
        assertFalse(AssistantModel.isOffTopicReply(" \n "));
        assertFalse(AssistantModel.isOffTopicReply(null));
    }

    @Test
    public void quipIsTheFirstLineWithoutFormatting() {
        assertEquals("Nice try.", AssistantModel.parseQuipReply("\n\"Nice try.\"\nSecond line", false));
        assertEquals("Nice try.", AssistantModel.parseQuipReply("Request: cook -> Line: **Nice** try.", false));
        assertEquals("", AssistantModel.parseQuipReply(null, false));
        assertEquals("", AssistantModel.parseQuipReply(" \n", false));
    }

    @Test
    public void quipsThatRefuseOrRepeatAreRejected() {
        assertEquals("", AssistantModel.parseQuipReply("I can only help with this.", false));
        assertEquals("", AssistantModel.parseQuipReply("You're asking a settings screen for comedy. That's the joke.", false));

        AssistantModel.recordRecentQuip("Fresh joke.");
        assertEquals("", AssistantModel.parseQuipReply("fresh joke.", true));
        assertEquals("fresh joke.", AssistantModel.parseQuipReply("fresh joke.", false));
    }

    @Test
    public void longQuipIsCutAtAWord() {
        String quip = AssistantModel.parseQuipReply("word ".repeat(50), false);
        assertTrue(quip, quip.length() <= 121);
        assertTrue(quip, quip.endsWith("word…"));
    }

    @Test
    public void pageIdsAreTheKnownIdsOfTheReply() {
        Map<String, String> pages = AssistantModel.parsePageTitles(
                "feed | Feed | Hide Shorts\nno separator\nplayer | Player | Speed, …\n | empty | x");
        assertEquals(Map.of("feed", "Feed", "player", "Player"), pages);

        assertEquals(List.of("player", "feed"), AssistantModel.parsePageIds(pages,
                "1. player | because\n\n- [feed]\nplayer\nunknown"));
        assertEquals(List.of(), AssistantModel.parsePageIds(pages, "None."));
        assertEquals(List.of(), AssistantModel.parsePageIds(pages, " "));
        assertEquals(List.of(), AssistantModel.parsePageIds(pages, null));
    }

    @Test
    public void settingsOfTheReply() {
        ModelReply reply = parse("no shorts please", """
                1. `hide_shorts` | yes | turn on to hide Shorts
                order | partly | Drag the buttons
                builtin_privacy | yes | Pick Nobody
                hide_shorts | yes | Again
                unknown | yes | Turn on this""");

        assertEquals(1, reply.exactMatches().size());
        assertSame(HIDE_SHORTS, reply.exactMatches().get(0).entry());
        assertEquals("Turn on to hide Shorts.", reply.exactMatches().get(0).reason());
        assertEquals(1, reply.partialMatches().size());
        assertSame(ORDER, reply.partialMatches().get(0).entry());
        assertNull(reply.partialMatches().get(0).reason());
        assertEquals(1, reply.builtIns().size());
        assertSame(PRIVACY, reply.builtIns().get(0).setting());
        assertEquals("Pick Nobody.", reply.builtIns().get(0).reason());
    }

    @Test
    public void replyWithoutTheFitColumn() {
        assertEquals("Turn on now.", parse("shorts", "hide_shorts | turn on now").exactMatches().get(0).reason());
        assertNull(parse("shorts", "hide_shorts | yes").exactMatches().get(0).reason());
        assertEquals(1, parse("shorts", "hide_shorts | partly").partialMatches().size());
    }

    @Test
    public void hintThatOnlyRepeatsTheRequestIsNotAnExactMatch() {
        // The setting does not mention kittens, so the model made the hint up.
        ModelReply reply = parse("show kittens", "hide_shorts | yes | Turn on to show kittens");
        assertEquals(List.of(), reply.exactMatches());
        assertSame(HIDE_SHORTS, reply.partialMatches().get(0).entry());
    }

    @Test
    public void emptyReplies() {
        assertSame(ModelReply.EMPTY, parse("shorts", null));
        assertSame(ModelReply.EMPTY, parse("shorts", "none."));
        assertSame(ModelReply.EMPTY, parse("shorts", "\n"));
    }

    @Test
    public void hintsWithoutInformationAreRemoved() {
        for (String hint : new String[]{null, "", "-", "None", "n/a", "Turn on", "turn off."}) {
            assertNull(hint, AssistantModel.cleanHint(hint));
        }
        assertEquals("Pick Never.", AssistantModel.cleanHint(" pick Never "));
        assertEquals("Pick (Never)", AssistantModel.cleanHint("Pick (Never)"));
    }
}
