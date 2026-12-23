/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference.about;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.requests.Route;
import app.morphe.extension.shared.settings.BaseSettings;

class AboutRoutes {
    /**
     * Links to use if fetch links api call fails.
     */
    private static final List<MorpheAboutPreference.WebLink> NO_CONNECTION_STATIC_LINKS = List.of(
            new MorpheAboutPreference.WebLink("Website", "https://morphe.software")
    );

    private static final String API_URL = "https://api.morphe.software/v2";
    private static final Route.CompiledRoute API_ROUTE_ABOUT = new Route(Route.Method.GET, "/about").compile();
    private static final Route.CompiledRoute API_ROUTE_PEOPLE = new Route(Route.Method.GET, "/people").compile();

    private static final String GITHUB_URL = "https://raw.githubusercontent.com";
    private static final Route.CompiledRoute GITHUB_ROUTE_PATCHES = new Route(Route.Method.GET,
            (Utils.isPreReleasePatches()
                    ? "/MorpheApp/morphe-patches/refs/heads/dev/patches-bundle.json"
                    : "/MorpheApp/morphe-patches/refs/heads/main/patches-bundle.json")
    ).compile();

    @Nullable
    private static volatile String latestPatchesVersion;
    private static volatile long latestPatchesVersionLastCheckedTime;

    static boolean hasFetchedPatchersVersion() {
        final long updateCheckFrequency = 5 * 60 * 1000; // 5 minutes.
        final long now = System.currentTimeMillis();

        return latestPatchesVersion != null && (now - latestPatchesVersionLastCheckedTime) < updateCheckFrequency;
    }

    private interface Parser<T> {
        T parse(JSONObject json) throws JSONException;
    }

    /**
     * @param what What is fetched, for the logs.
     * @return Null if there is no connection, or if the response could not be fetched or parsed.
     */
    @Nullable
    private static <T> T fetch(String what, String url, Route.CompiledRoute route, Parser<T> parser) {
        if (!Utils.isNetworkConnected()) return null;

        try {
            HttpURLConnection connection = Requester.getConnectionFromCompiledRoute(url, route);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            Logger.printDebug(() -> "Fetching " + what + " from: " + connection.getURL());

            // Do not show an exception toast if the server is down
            final int responseCode = connection.getResponseCode();
            if (responseCode != Requester.HTTP_STATUS_CODE_SUCCESS) {
                Logger.printDebug(() -> "Failed to get " + what + ". Response code: " + responseCode);
                return null;
            }

            return parser.parse(Requester.parseJSONObjectAndDisconnect(connection));
        } catch (SocketTimeoutException ex) {
            Logger.printInfo(() -> "Could not fetch " + what, ex); // No toast.
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not parse " + what, ex);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to get " + what, ex);
        }
        return null;
    }

    @Nullable
    static String getLatestPatchesVersion() {
        String version = latestPatchesVersion;
        if (version != null) return version;

        version = fetch("latest patches version", GITHUB_URL, GITHUB_ROUTE_PATCHES, AboutRoutes::parseVersion);
        if (version != null) {
            latestPatchesVersion = version;
            latestPatchesVersionLastCheckedTime = System.currentTimeMillis();
        }
        return version;
    }

    static String parseVersion(JSONObject json) throws JSONException {
        String version = json.getString("version");
        return version.startsWith("v") ? version.substring(1) : version;
    }

    @Nullable
    private static volatile List<MorpheAboutPreference.WebLink> fetchedLinks;

    static boolean hasFetchedLinks() {
        return fetchedLinks != null;
    }

    static List<MorpheAboutPreference.WebLink> fetchAboutLinks() {
        List<MorpheAboutPreference.WebLink> links = fetchedLinks;
        if (links != null) return links;

        links = fetch("about information", API_URL, API_ROUTE_ABOUT, AboutRoutes::parseLinks);
        if (links == null) return NO_CONNECTION_STATIC_LINKS;

        return fetchedLinks = links;
    }

    static List<MorpheAboutPreference.WebLink> parseLinks(JSONObject json) throws JSONException {
        List<MorpheAboutPreference.WebLink> links = new ArrayList<>();

        JSONArray donations = json.getJSONObject("donations").getJSONArray("links");
        for (int i = 0, length = donations.length(); i < length; i++) {
            MorpheAboutPreference.WebLink link = new MorpheAboutPreference.WebLink(donations.getJSONObject(i), true);
            if (link.preferred) {
                links.add(link);
            }
        }

        JSONArray socials = json.getJSONArray("socials");
        for (int i = 0, length = socials.length(); i < length; i++) {
            links.add(new MorpheAboutPreference.WebLink(socials.getJSONObject(i), false));
        }

        Logger.printDebug(() -> "links: " + links);
        return links;
    }

    /**
     * Someone behind Morphe, a contributor or a supporter.
     *
     * @param avatar Null for someone without a picture of their own, who goes by an initial.
     * @param mega   Whether a supporter is a Mega Supporter. Always false for a contributor.
     */
    record Person(String name, String url, @Nullable String avatar, boolean mega) {
    }

    /**
     * What someone committed in a period, as the contributor details of the API give it.
     *
     * @param summary   Lines summing up the work, in the language of the app where a translation
     *                  is served, else in English. Empty if there is no summary yet.
     * @param repos     Names of the repositories of the organization the commits are in.
     * @param first     When the first commit of the period was made, or null if unknown.
     * @param latest    When the latest commit of the period was made, or null if unknown.
     */
    record Contribution(List<String> summary, int commits, List<String> repos,
                        @Nullable Instant first, @Nullable Instant latest) {
    }

    // Keys of the periods in the API, which key the contributor details and their translations.
    static final String PERIOD_ALL_TIME = "contributors";
    static final String PERIOD_6_MONTHS = "contributors_6_months";
    static final String PERIOD_3_MONTHS = "contributors_3_months";

    /**
     * @param contributors          Everyone who committed, most first by what their commits count for.
     * @param contributors6Months   Who committed over the last 6 months, the same way.
     * @param contributors3Months   Who committed over the last 3 months, the same way.
     * @param contributions         What each contributor committed, by period key and then by name.
     *                              Empty for a period the API gives no details of.
     * @param supportersTotal       Every backer, the ones too many or too anonymous to list included.
     */
    record People(List<Person> contributors, List<Person> contributors6Months, List<Person> contributors3Months,
                  Map<String, Map<String, Contribution>> contributions,
                  List<Person> supporters, int supportersTotal) {
    }

    /**
     * The summaries are translated to the languages of the app strings, one file each, named by the
     * folder of the strings without its 'r'. A language with more than one file has its default first.
     */
    private static final String[] SUMMARY_LOCALES = {
            "af-ZA", "ar-SA", "az-AZ", "be-BY", "bg-BG", "bn-BD", "bs-BA", "ca-ES", "ckb-IR", "cs-CZ",
            "da-DK", "de-DE", "el-GR", "es-ES", "et-EE", "eu-ES", "fa-IR", "fi-FI", "fil-PH", "fr-FR",
            "ga-IE", "gl-ES", "hr-HR", "hu-HU", "in-ID", "is-IS", "it-IT", "iw-IL", "ja-JP", "kk-KZ",
            "kmr-TR", "ko-KR", "ky-KG", "lo-LA", "lt-LT", "lv-LV", "mk-MK", "mn-MN", "mr-IN", "ms-MY",
            "nb-NO", "nl-NL", "pl-PL", "pt-BR", "pt-PT", "ro-RO", "ru-RU", "sk-SK", "sl-SI", "sq-AL",
            "sr-SP", "sr-CS", "sv-SE", "sw-KE", "th-TH", "tr-TR", "uk-UA", "ur-IN", "uz-UZ", "vi-VN",
            "zh-CN", "zh-TW", "zu-ZA"
    };

    /**
     * @return The name of the file of summaries in the language of the locale, or null for English,
     *         which the people themselves are summed up in, and for a language with no translation.
     */
    @Nullable
    static String summaryLocale(Locale locale) {
        String language = switch (locale.getLanguage()) {
            // Java has given both the current and the obsolete codes of these over the years.
            case "he" -> "iw";
            case "id" -> "in";
            case "tl" -> "fil";
            default -> locale.getLanguage();
        };
        if (language.equals("en")) return null;

        String country = locale.getCountry();
        String script = locale.getScript();
        if (language.equals("zh")) {
            final boolean traditional = script.equals("Hant")
                    || (script.isEmpty() && (country.equals("TW") || country.equals("HK") || country.equals("MO")));
            return traditional ? "zh-TW" : "zh-CN";
        }
        if (language.equals("sr")) {
            return script.equals("Latn") ? "sr-CS" : "sr-SP";
        }

        String fallback = null;
        for (String summaryLocale : SUMMARY_LOCALES) {
            if (!summaryLocale.startsWith(language + "-")) continue;
            if (summaryLocale.endsWith("-" + country)) return summaryLocale;
            if (fallback == null) fallback = summaryLocale;
        }
        return fallback;
    }

    @Nullable
    private static volatile People fetchedPeople;

    /**
     * @param array Null for a list the API does not serve, which is then empty.
     */
    private static List<Person> parsePeople(@Nullable JSONArray array) throws JSONException {
        if (array == null) return List.of();

        List<Person> people = new ArrayList<>(array.length());
        for (int i = 0, length = array.length(); i < length; i++) {
            JSONObject json = array.getJSONObject(i);
            String url = json.getString("url");
            // The dialogs hand these to a browser, which should never be asked for anything else.
            if (!url.startsWith("https://") && !url.startsWith("http://")) continue;

            people.add(new Person(
                    json.getString("name"),
                    url,
                    json.isNull("avatar") ? null : json.getString("avatar"),
                    json.optBoolean("mega")
            ));
        }
        return people;
    }

    /**
     * @param details      The contributor details of the API, or null if it serves none.
     * @param translations Summaries in the language of the app, by period and then by name, which
     *                     stand in for the English ones they translate.
     */
    private static Map<String, Map<String, Contribution>> parseContributions(
            @Nullable JSONObject details, Map<String, Map<String, List<String>>> translations) throws JSONException {
        Map<String, Map<String, Contribution>> contributions = new HashMap<>();
        if (details == null) return contributions;

        for (Iterator<String> periods = details.keys(); periods.hasNext(); ) {
            String period = periods.next();
            JSONObject logins = details.getJSONObject(period);
            Map<String, List<String>> translated = translations.getOrDefault(period, Map.of());
            Map<String, Contribution> byLogin = new HashMap<>();
            for (Iterator<String> names = logins.keys(); names.hasNext(); ) {
                String login = names.next();
                JSONObject json = logins.getJSONObject(login);
                List<String> summary = translated.get(login);
                if (summary == null) summary = parseLines(json.optJSONArray("summary"));
                byLogin.put(login, new Contribution(
                        summary,
                        json.optInt("commits"),
                        parseLines(json.optJSONArray("repos")),
                        parseInstant(json, "first"),
                        parseInstant(json, "latest")
                ));
            }
            contributions.put(period, byLogin);
        }
        return contributions;
    }

    private static List<String> parseLines(@Nullable JSONArray array) throws JSONException {
        if (array == null) return List.of();

        List<String> lines = new ArrayList<>(array.length());
        for (int i = 0, length = array.length(); i < length; i++) {
            String line = array.getString(i).trim();
            if (!line.isEmpty()) lines.add(line);
        }
        return lines;
    }

    @Nullable
    private static Instant parseInstant(JSONObject json, String key) {
        if (json.isNull(key)) return null;
        String text = json.optString(key);
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException ex) {
            Logger.printInfo(() -> "Could not parse the date " + key + ": " + text, ex);
            return null;
        }
    }

    /**
     * The summaries of the contributors in the language of the app, by period and then by name.
     * Must not be called from the main thread.
     *
     * @return Empty for English, and if the translations could not be fetched, which leaves the
     *         summaries in English.
     */
    private static Map<String, Map<String, List<String>>> fetchSummaryTranslations() {
        String locale = summaryLocale(BaseSettings.MORPHE_LANGUAGE.get().getLocale());
        if (locale == null) return Map.of();

        Map<String, Map<String, List<String>>> translations = fetch("summaries", API_URL,
                new Route(Route.Method.GET, "/people-summaries/" + locale + ".json").compile(),
                AboutRoutes::parseSummaries);
        return translations == null ? Map.of() : translations;
    }

    static Map<String, Map<String, List<String>>> parseSummaries(JSONObject json) throws JSONException {
        Map<String, Map<String, List<String>>> summaries = new HashMap<>();
        for (Iterator<String> periods = json.keys(); periods.hasNext(); ) {
            String period = periods.next();
            JSONObject logins = json.getJSONObject(period);
            Map<String, List<String>> byLogin = new HashMap<>();
            for (Iterator<String> names = logins.keys(); names.hasNext(); ) {
                String login = names.next();
                List<String> lines = parseLines(logins.optJSONArray(login));
                if (!lines.isEmpty()) byLogin.put(login, lines);
            }
            summaries.put(period, byLogin);
        }
        return summaries;
    }

    /**
     * Who committed to Morphe and who backs it, as put together by the API.
     * Must not be called from the main thread, unless the lists were fetched before.
     *
     * @return null if the lists could not be fetched.
     */
    @Nullable
    static People fetchPeople() {
        People people = fetchedPeople;
        if (people != null) return people;

        people = fetch("people", API_URL, API_ROUTE_PEOPLE,
                json -> parsePeople(json, fetchSummaryTranslations()));
        if (people != null) fetchedPeople = people;
        return people;
    }

    static People parsePeople(JSONObject json, Map<String, Map<String, List<String>>> translations)
            throws JSONException {
        return new People(
                parsePeople(json.getJSONArray("contributors")),
                parsePeople(json.optJSONArray(PERIOD_6_MONTHS)),
                parsePeople(json.optJSONArray(PERIOD_3_MONTHS)),
                parseContributions(json.optJSONObject("contributor_details"), translations),
                parsePeople(json.getJSONArray("supporters")),
                json.optInt("supporters_total")
        );
    }
}
