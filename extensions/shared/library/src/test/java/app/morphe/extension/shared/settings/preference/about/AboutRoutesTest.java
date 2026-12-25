/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference.about;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.BeforeClass;
import org.junit.Test;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.TestEnvironment;
import app.morphe.extension.shared.settings.preference.about.AboutRoutes.Contribution;
import app.morphe.extension.shared.settings.preference.about.AboutRoutes.People;
import app.morphe.extension.shared.settings.preference.about.AboutRoutes.Person;

public class AboutRoutesTest {

    @BeforeClass
    public static void bootstrap() {
        TestEnvironment.bootstrap();
    }

    @Test
    public void preferredDonationsAndAllSocialsAreShown() throws JSONException {
        List<MorpheAboutPreference.WebLink> links = AboutRoutes.parseLinks(new JSONObject("""
                {"donations": {"links": [
                    {"name": "First", "url": "https://example.com/1", "preferred": true},
                    {"name": "Second", "url": "https://example.com/2", "preferred": false}]},
                "socials": [{"name": "Website", "url": "https://example.com", "preferred": false}]}"""));
        assertEquals(List.of("First", "Website"), links.stream().map(link -> link.name).toList());
    }

    @Test
    public void peopleAndTheirContributions() throws JSONException {
        People people = AboutRoutes.parsePeople(new JSONObject("""
                {"contributors": [
                    {"name": "one", "url": "https://example.com/one", "avatar": "https://example.com/one.png"},
                    {"name": "bad", "url": "javascript:alert(1)"}],
                "supporters": [{"name": "two", "url": "https://example.com/two", "avatar": null, "mega": true}],
                "supporters_total": 7,
                "contributor_details": {"contributors": {
                    "one": {"summary": ["Wrote code", " "], "commits": 3, "repos": ["patches"],
                        "first": "2026-01-02T03:04:05Z", "latest": "not a date"},
                    "three": {"summary": ["English"]}}}}"""),
                Map.of("contributors", Map.of("three", List.of("Translated"))));

        assertEquals(List.of(new Person("one", "https://example.com/one", "https://example.com/one.png", false)),
                people.contributors());
        assertEquals(List.of(new Person("two", "https://example.com/two", null, true)), people.supporters());
        assertEquals("A list that is not served is empty", List.of(), people.contributors6Months());
        assertEquals(7, people.supportersTotal());

        Contribution one = people.contributions().get("contributors").get("one");
        assertEquals(new Contribution(List.of("Wrote code"), 3, List.of("patches"),
                Instant.parse("2026-01-02T03:04:05Z"), null), one);
        assertEquals(List.of("Translated"), people.contributions().get("contributors").get("three").summary());
    }

    @Test
    public void summariesByPeriodAndName() throws JSONException {
        assertEquals(Map.of("contributors", Map.of("one", List.of("a", "b"))),
                AboutRoutes.parseSummaries(new JSONObject(
                        "{\"contributors\": {\"one\": [\"a\", \" b \"], \"two\": []}}")));
    }

    @Test
    public void fileOfTheLanguage() {
        assertNull(AboutRoutes.summaryLocale(Locale.ENGLISH));
        assertNull("Not translated", AboutRoutes.summaryLocale(Locale.forLanguageTag("la")));
        String[][] files = {
                {"de", "de-DE"}, {"de-AT", "de-DE"}, {"pt", "pt-BR"}, {"pt-PT", "pt-PT"}, {"he", "iw-IL"},
                {"id", "in-ID"}, {"tl", "fil-PH"}, {"zh", "zh-CN"}, {"zh-HK", "zh-TW"}, {"zh-Hant", "zh-TW"},
                {"zh-Hans-TW", "zh-CN"}, {"sr", "sr-SP"}, {"sr-Latn", "sr-CS"}
        };
        for (String[] file : files) {
            assertEquals(file[0], file[1], AboutRoutes.summaryLocale(Locale.forLanguageTag(file[0])));
        }
    }
}
