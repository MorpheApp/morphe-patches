/*
 * A reminder to anyone using any code from this software project:
 * https://github.com/MorpheApp/morphe-patches
 *
 * Refer to GPLv3 Section 5(d) on your obligations to preserve
 * interactive notices such as in-app licenses and in-app credits.
 *
 * Moving in-app notices outside the app does not satisfy
 * section 5(d) requirement to preserve notices in-app.
 */

package app.morphe.extension.shared.settings.preference.about;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.icu.text.DateIntervalFormat;
import android.icu.text.PluralRules;
import android.icu.util.DateInterval;
import android.icu.util.ULocale;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.BaseSettings;

/**
 * Who wrote the patches: everyone who committed to Morphe, for all time or a recent period, over
 * the projects Morphe grew out of.
 */
class MorpheCreditsDialog extends AboutWebViewDialog {

    /**
     * A project the patches are, or grew out of, credited by a link to the people who wrote it.
     *
     * @param period When the project was worked on.
     * @param owner  GitHub account whose picture the project goes by. Null for a project of
     *               others, which goes by its initial: their logos are not ours to show.
     */
    private record Project(String name, String period, String url, @Nullable String owner) {
        @Nullable
        String avatarUrl() {
            return owner == null ? null : "https://github.com/" + owner + ".png?size=96";
        }
    }

    // The organization the contributor details count commits in.
    private static final String GITHUB_ORGANIZATION = "MorpheApp";

    private static final List<Project> WORKS_LINKS_CURRENT = List.of(
            new Project("Morphe",
                    str("morphe_settings_about_links_morphe"),
                    "https://github.com/morpheapp/morphe-patches/graphs/contributors",
                    "MorpheApp"
            )
    );

    private static final List<Project> WORKS_LINKS_PRIOR = List.of(
            new Project("RVX",
                    str("morphe_settings_about_links_rvx"),
                    "https://github.com/inotia00/revanced-patches/graphs/contributors?from=3%2F1%2F2022&to=12%2F1%2F2025",
                    null
            ),
            new Project("ReVanced",
                    str("morphe_settings_about_links_rv"),
                    "https://revanced.app/contributors",
                    null
            )
    );

    private static final Project WORKS_VANCED = new Project("Vanced",
            str("morphe_settings_about_links_vanced"),
            "https://github.com/TeamVanced",
            null
    );

    // Dummy url. Tapping it opens the license notices rather than a page.
    static final String LICENSES_LINK_PLACEHOLDER_URL = "https://license/";

    static boolean showVancedAsPastContributor = true;

    /**
     * A period the contributors are listed for, picked from a menu in the header.
     *
     * @param contributions What each contributor committed in the period, by name.
     */
    private record Period(String label, List<AboutRoutes.Person> contributors,
                          Map<String, AboutRoutes.Contribution> contributions) {
    }

    /**
     * Opens and closes the menu of periods, and lays out the one list for the period picked. Each
     * person holds their place in every period, so a change of period only reorders and hides the
     * people already drawn: a list made anew is blank until it is drawn, the first time it is
     * shown. Everyone listed before moves from where they stood to their new place, and only
     * someone not listed before comes in as the list does on opening. A move from far down is cut
     * to a few rows, as in Morphe Manager.
     */
    private static final String PERIOD_SCRIPT = """
            <script>(function () {
                var MAX_ROWS = 6;
                var reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
                var picker = document.querySelector('.period-picker');
                var button = picker.querySelector('.period-button');
                var grid = document.querySelector('.period-list .people-grid');
                var people = Array.prototype.slice.call(grid.querySelectorAll('.person'));
                people.forEach(function (person) {
                    person.periodPlaces = person.getAttribute('data-places').split(',').map(Number);
                });

                function setMenuOpen(open) {
                    picker.classList.toggle('open', open);
                    button.setAttribute('aria-expanded', open);
                }

                button.addEventListener('click', function () {
                    setMenuOpen(!picker.classList.contains('open'));
                });

                document.querySelectorAll('.period-option').forEach(function (option) {
                    option.addEventListener('click', function () {
                        setMenuOpen(false);
                    });
                });

                // A tap past the open menu only closes it, as a menu of the app does, rather than
                // also opening the page of whoever is under it.
                document.addEventListener('click', function (event) {
                    if (!picker.classList.contains('open') || picker.contains(event.target)) return;
                    event.preventDefault();
                    event.stopPropagation();
                    setMenuOpen(false);
                }, true);

                // Where everyone shown stands in the grid. Someone still moving is where they are drawn.
                function places() {
                    var origin = grid.getBoundingClientRect();
                    var result = new Map();
                    people.forEach(function (person) {
                        if (person.style.display === 'none') return;
                        var rect = person.getBoundingClientRect();
                        result.set(person, { x: rect.left - origin.left, y: rect.top - origin.top });
                    });
                    return result;
                }

                document.querySelectorAll('.period-input').forEach(function (input) {
                    var period = Number(input.id.substring('period-'.length));
                    input.addEventListener('change', function () {
                        var before = places();
                        people.forEach(function (person) {
                            var place = person.periodPlaces[period];
                            person.style.display = place < 0 ? 'none' : '';
                            person.style.order = place;
                        });
                        var after = places();
                        var first = people.find(function (person) { return after.has(person); });
                        var maxShift = first ? MAX_ROWS * (first.offsetHeight + parseFloat(getComputedStyle(grid).rowGap)) : 0;
                        after.forEach(function (to, person) {
                            var from = before.get(person);
                            person.classList.toggle('moved', !!from);
                            // Whoever is new comes in with the others moving, not in the wave of opening.
                            person.querySelector('.avatar').style.animationDelay = '0ms';
                            if (!from || reduceMotion.matches) return;
                            var dx = from.x - to.x;
                            var dy = Math.max(-maxShift, Math.min(maxShift, from.y - to.y));
                            if (dx === 0 && dy === 0) return;
                            person.animate([
                                { transform: 'translate(' + dx + 'px, ' + dy + 'px)' },
                                { transform: 'none' }
                            ], { duration: 450, easing: 'cubic-bezier(0.2, 0.9, 0.3, 1.05)' });
                        });
                    });
                });
            })();</script>
            """;

    /**
     * Opens the card of what someone committed in the period picked when their picture is tapped,
     * and closes it on a tap anywhere else, on a change of period and as the screen turns. Someone
     * with nothing to show for the period opens their page as before. The card is filled in with
     * text only, from {@code CONTRIBUTIONS}, which the page sets: for each period, by name,
     * {range, commits, summary}.
     */
    private static final String CONTRIBUTION_SCRIPT = """
            <script>(function () {
                var MARGIN = 12;
                var GAP = 8;
                var ARROW_INSET = 22;
                var reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
                var card = document.querySelector('.contribution');
                var arrow = card.querySelector('.contribution-arrow');
                var grid = document.querySelector('.period-list .people-grid');
                var current = null;

                function contributionOf(person) {
                    var checked = document.querySelector('.period-input:checked');
                    var period = CONTRIBUTIONS[checked ? Number(checked.id.substring('period-'.length)) : 0];
                    var login = person.getAttribute('data-login');
                    return period && Object.prototype.hasOwnProperty.call(period, login) ? period[login] : null;
                }

                function setText(selector, text) {
                    var element = card.querySelector(selector);
                    element.textContent = text || '';
                    return element;
                }

                function fill(person, contribution) {
                    var avatar = person.querySelector('.avatar').cloneNode(true);
                    avatar.style.animationDelay = '';
                    card.querySelector('.contribution-avatar').replaceChildren(avatar);
                    var login = person.getAttribute('data-login');
                    setText('.contribution-name', login);
                    card.setAttribute('aria-label', login);
                    setText('.contribution-range', contribution.range).hidden = !contribution.range;
                    setText('.contribution-commits', contribution.commits).setAttribute('href', contribution.commitsUrl);
                    var summary = card.querySelector('.contribution-summary');
                    summary.replaceChildren();
                    contribution.summary.forEach(function (line) {
                        var item = document.createElement('li');
                        item.textContent = line;
                        summary.appendChild(item);
                    });
                    summary.hidden = contribution.summary.length === 0;
                    card.querySelector('.contribution-profile').setAttribute('href', person.getAttribute('href'));
                }

                // Under the person, or over them if it fits there and not under them, pointing at their
                // picture. A card fitting neither side goes where scrolling makes the most of it: the
                // page can only scroll back as far as its start, so near the top a card over someone
                // would be cut off, while under them the page always scrolls on.
                function place(person) {
                    var target = person.getBoundingClientRect();
                    var picture = person.querySelector('.avatar').getBoundingClientRect();
                    var width = card.offsetWidth;
                    var height = card.offsetHeight;
                    var viewWidth = document.documentElement.clientWidth;
                    var top = document.querySelector('.list-header').getBoundingClientRect().bottom;
                    // The footer fades in over the list, so the card can stand over it down to its button.
                    var bottom = document.querySelector('.footer .close').getBoundingClientRect().top - GAP;
                    var spaceBelow = bottom - target.bottom - GAP;
                    var spaceAbove = picture.top - GAP - top;
                    var below = spaceBelow >= height
                            || (spaceAbove < height && (spaceBelow >= spaceAbove || spaceAbove + window.scrollY < height));
                    var center = picture.left + picture.width / 2;
                    var left = Math.max(MARGIN, Math.min(viewWidth - MARGIN - width, center - width / 2));
                    var cardTop = below ? target.bottom + GAP : picture.top - GAP - height;
                    var arrowLeft = Math.max(ARROW_INSET, Math.min(width - ARROW_INSET, center - left));

                    card.classList.toggle('above', !below);
                    card.style.left = (left + window.scrollX) + 'px';
                    card.style.top = (cardTop + window.scrollY) + 'px';
                    arrow.style.left = arrowLeft + 'px';
                    card.style.transformOrigin = arrowLeft + 'px ' + (below ? '0' : '100%');

                    // A card taller than the room on either side scrolls the list until it is all in view,
                    // or for a card taller than the screen, until its top is under the head of the list.
                    var overflow = below
                            ? Math.min(cardTop + height - bottom, cardTop - (top + MARGIN))
                            : top + MARGIN - cardTop;
                    if (overflow > 0) {
                        window.scrollBy({
                            top: below ? overflow : -overflow,
                            behavior: reduceMotion.matches ? 'auto' : 'smooth'
                        });
                    }
                }

                function open(person, contribution) {
                    if (current) current.classList.remove('selected');
                    current = person;
                    person.classList.add('selected');
                    grid.classList.add('focused');
                    fill(person, contribution);
                    card.hidden = false;
                    place(person);
                    if (reduceMotion.matches) return;
                    card.animate([
                        { opacity: 0, transform: 'scale(0.9)' },
                        { opacity: 1, transform: 'none' }
                    ], { duration: 200, easing: 'cubic-bezier(0.2, 0.9, 0.3, 1.05)' });
                }

                function close(animate) {
                    if (!current) return;
                    current.classList.remove('selected');
                    current = null;
                    grid.classList.remove('focused');
                    if (!animate || reduceMotion.matches) {
                        card.hidden = true;
                        return;
                    }
                    card.animate([
                        { opacity: 1 },
                        { opacity: 0, transform: 'scale(0.96)' }
                    ], { duration: 120, easing: 'ease-in' }).onfinish = function () {
                        // Someone else may have been opened while this one was closing.
                        if (!current) card.hidden = true;
                    };
                }

                // Taps are taken before they reach a link, so a tap past the open card only closes it.
                document.addEventListener('click', function (event) {
                    // Taken by the menu of periods.
                    if (event.defaultPrevented || card.contains(event.target)) return;

                    var person = event.target.closest('.person');
                    var contribution = person && grid.contains(person) ? contributionOf(person) : null;
                    if (contribution) {
                        event.preventDefault();
                        event.stopPropagation();
                        if (person === current) {
                            close(true);
                        } else {
                            open(person, contribution);
                        }
                    } else if (current) {
                        event.preventDefault();
                        event.stopPropagation();
                        close(true);
                    }
                }, true);

                document.querySelectorAll('.period-input').forEach(function (input) {
                    input.addEventListener('change', function () {
                        close(false);
                    });
                });
                window.addEventListener('resize', function () {
                    close(false);
                });
            })();</script>
            """;

    /**
     * @param contributions What each contributor committed in the period, by name. Empty if the
     *                      API does not say.
     */
    private static void addPeriod(List<Period> periods, String labelKey, List<AboutRoutes.Person> contributors,
                                  Map<String, AboutRoutes.Contribution> contributions) {
        // A period with no one in it, or that the API does not serve, is not offered.
        if (!contributors.isEmpty()) periods.add(new Period(str(labelKey), contributors, contributions));
    }

    private static String createDialogHtml(Context context, @Nullable AboutRoutes.People people) {
        StringBuilder html = new StringBuilder(AboutDialogStyle.documentStart(context))
                .append(AboutDialogStyle.pageStart(false));

        List<Period> periods = new ArrayList<>();
        if (people != null) {
            Map<String, Map<String, AboutRoutes.Contribution>> contributions = people.contributions();
            addPeriod(periods, "morphe_settings_about_contributors_all_time", people.contributors(),
                    contributions.getOrDefault(AboutRoutes.PERIOD_ALL_TIME, Map.of()));
            addPeriod(periods, "morphe_settings_about_contributors_6_months", people.contributors6Months(),
                    contributions.getOrDefault(AboutRoutes.PERIOD_6_MONTHS, Map.of()));
            addPeriod(periods, "morphe_settings_about_contributors_3_months", people.contributors3Months(),
                    contributions.getOrDefault(AboutRoutes.PERIOD_3_MONTHS, Map.of()));
        }

        String icon = AboutDialogStyle.linkIcon(MorpheAboutPreference.CREDITS_LINK_PLACEHOLDER_URL);
        String title = str("morphe_settings_about_contributors");
        if (periods.isEmpty()) {
            html.append(AboutDialogStyle.peopleHeader(icon, title, str("morphe_settings_about_people_unavailable")));
            // The people of the project itself, where the list cannot name them.
            appendContributors(html, str("morphe_settings_about_contributors_current"), WORKS_LINKS_CURRENT);
        } else {
            appendPeriods(html, icon, title, periods);
        }

        List<Project> prior = new ArrayList<>(WORKS_LINKS_PRIOR);
        if (showVancedAsPastContributor) {
            prior.add(WORKS_VANCED);
        }
        appendContributors(html, str("morphe_settings_about_contributors_prior"), prior);

        // In-app user-facing attribution of licenses and notices (Apache 2.0 criteria).
        html.append("<div class=\"section\"><div class=\"settings-group\">")
                .append("<a href=\"").append(LICENSES_LINK_PLACEHOLDER_URL).append("\" class=\"settings-item\">")
                .append("<span class=\"item-icon\">")
                .append(AboutDialogStyle.linkIcon(LICENSES_LINK_PLACEHOLDER_URL))
                .append("</span>")
                .append("<div class=\"item-text\"><div class=\"item-title\">")
                .append(str("morphe_settings_about_links_licenses"))
                .append("</div></div>")
                .append(AboutDialogStyle.chevron())
                .append("</a>")
                .append("</div></div>");

        html.append(AboutDialogStyle.pageEnd(str("morphe_settings_close"), null))
                .append(AboutDialogStyle.DOCUMENT_END);

        return html.toString();
    }

    /**
     * Appends the header, with a button opening a menu of the periods, and the list. The periods
     * are radio buttons that come before everything they switch, so the stylesheet shows the count
     * and menu entry of the checked one. A script opens the menu and lays out the list.
     */
    private static void appendPeriods(StringBuilder html, String icon, String title, List<Period> periods) {
        final int size = periods.size();
        for (int i = 0; i < size; i++) {
            html.append("<input type=\"radio\" name=\"period\" class=\"period-input\" id=\"period-")
                    .append(i).append(i == 0 ? "\" checked>" : "\">");
        }

        // Switching the period says what the list now holds.
        StringBuilder subtitle = new StringBuilder();
        for (int i = 0; i < size; i++) {
            Period period = periods.get(i);
            subtitle.append("<span class=\"period-count period-").append(i).append("\">")
                    .append(str("morphe_settings_about_contributors_count", period.contributors().size()))
                    .append(" · ").append(period.label())
                    .append("</span>");
        }

        String actions = null;
        if (size > 1) {
            // The menu hangs off the button, so it opens under the end of the header.
            StringBuilder picker = new StringBuilder("<div class=\"period-picker\">")
                    .append("<button type=\"button\" class=\"period-button\" aria-haspopup=\"menu\" aria-expanded=\"false\" aria-label=\"")
                    .append(AboutDialogStyle.escapeHtml(str("morphe_settings_about_contributors_period_menu")))
                    .append("\">").append(AboutDialogStyle.dateRangeIcon())
                    .append("<span class=\"period-mark\"></span></button>")
                    .append("<div class=\"period-menu\" role=\"menu\">");
            for (int i = 0; i < size; i++) {
                picker.append("<label for=\"period-").append(i).append("\" class=\"period-option period-").append(i)
                        .append("\" role=\"menuitemradio\"><span>").append(periods.get(i).label()).append("</span>")
                        .append(AboutDialogStyle.checkIcon()).append("</label>");
            }
            actions = picker.append("</div></div>").toString();
        }
        html.append(AboutDialogStyle.peopleHeader(icon, title, subtitle.toString(), actions));

        appendPeriodList(html, periods);

        if (size > 1) {
            html.append(PERIOD_SCRIPT);
        }

        appendContributions(html, periods);
    }

    /**
     * Appends the card of what someone committed, see {@link #CONTRIBUTION_SCRIPT}, if the API
     * says what anyone committed.
     */
    private static void appendContributions(StringBuilder html, List<Period> periods) {
        if (periods.stream().allMatch(period -> period.contributions().isEmpty())) return;

        String data;
        try {
            data = contributionsJson(periods).toString();
        } catch (JSONException ex) {
            Logger.printException(() -> "Could not write the contributions", ex);
            return;
        }

        html.append("<div class=\"contribution\" role=\"dialog\" hidden>")
                .append("<span class=\"contribution-arrow\"></span>")
                .append("<div class=\"contribution-head\"><div class=\"contribution-avatar\"></div>")
                .append("<div class=\"contribution-title\"><div class=\"contribution-name\"></div>")
                .append("<div class=\"contribution-range\"></div></div>")
                .append("<a class=\"contribution-commits\" href=\"\"></a></div>")
                .append("<ul class=\"contribution-summary\"></ul>")
                .append("<a class=\"contribution-profile\" href=\"\"><span class=\"item-icon\">")
                .append(AboutDialogStyle.linkIcon("https://github.com/"))
                .append("</span><span>").append(str("morphe_settings_about_contributor_profile")).append("</span>")
                .append(AboutDialogStyle.chevron())
                .append("</a></div>");

        // The JSON escapes every slash, so nothing in it can end the script early.
        html.append("<script>var CONTRIBUTIONS = ").append(data).append(";</script>")
                .append(CONTRIBUTION_SCRIPT);
    }

    /**
     * @return For each period, by name, what someone committed as it is shown, in the language of
     *         the app: {range, commits, summary}.
     */
    private static JSONArray contributionsJson(List<Period> periods) throws JSONException {
        Locale locale = BaseSettings.MORPHE_LANGUAGE.get().getLocale();
        NumberFormat numbers = NumberFormat.getIntegerInstance(locale);
        PluralRules plurals = PluralRules.forLocale(locale);
        DateIntervalFormat months = DateIntervalFormat.getInstance("yMMM", ULocale.forLocale(locale));

        JSONArray json = new JSONArray();
        for (Period period : periods) {
            JSONObject byLogin = new JSONObject();
            for (AboutRoutes.Person person : period.contributors()) {
                AboutRoutes.Contribution contribution = period.contributions().get(person.name());
                if (contribution == null) continue;

                final int commits = contribution.commits();
                String commitsKey = PluralRules.KEYWORD_ONE.equals(plurals.select(commits))
                        ? "morphe_settings_about_contributor_commits_one"
                        : "morphe_settings_about_contributor_commits";
                JSONObject entry = new JSONObject()
                        .put("commits", str(commitsKey, numbers.format(commits)))
                        .put("commitsUrl", commitsUrl(person.name(), contribution))
                        .put("summary", new JSONArray(contribution.summary()));
                if (contribution.first() != null && contribution.latest() != null) {
                    DateInterval interval = new DateInterval(contribution.first().toEpochMilli(),
                            contribution.latest().toEpochMilli());
                    entry.put("range", months.format(interval, new StringBuffer(), new FieldPosition(0)).toString());
                }
                byLogin.put(person.name(), entry);
            }
            json.put(byLogin);
        }
        return json;
    }

    /**
     * @return A search of GitHub for the commits of the login in the repositories of the period,
     *         from the day of its first commit. GitHub searches default branches only, so it
     *         does not find commits that are only on a dev branch yet.
     */
    static String commitsUrl(String login, AboutRoutes.Contribution contribution) {
        StringBuilder query = new StringBuilder("author:").append(login);
        Instant first = contribution.first();
        if (first != null) {
            // A day early, as GitHub dates a commit in the time zone it was made in.
            query.append(" author-date:>=")
                    .append(LocalDate.ofInstant(first, ZoneOffset.UTC).minusDays(1));
        }
        if (contribution.repos().isEmpty()) {
            query.append(" org:").append(GITHUB_ORGANIZATION);
        } else {
            for (String repo : contribution.repos()) {
                query.append(" repo:").append(GITHUB_ORGANIZATION).append('/').append(repo);
            }
        }
        return "https://github.com/search?q=" + URLEncoder.encode(query.toString(), StandardCharsets.UTF_8)
                + "&type=commits&s=author-date&o=desc";
    }

    /**
     * Appends everyone listed for any of the periods as one grid, in their order for the first
     * period, each with their place in every period (-1 where they are not listed), see
     * {@link #PERIOD_SCRIPT}. Anyone not listed for the first period starts hidden.
     */
    private static void appendPeriodList(StringBuilder html, List<Period> periods) {
        final int size = periods.size();
        List<Map<String, Integer>> placesByPeriod = new ArrayList<>(size);
        Map<String, AboutRoutes.Person> everyone = new LinkedHashMap<>();
        for (Period period : periods) {
            Map<String, Integer> places = new HashMap<>();
            List<AboutRoutes.Person> contributors = period.contributors();
            for (int i = 0, count = contributors.size(); i < count; i++) {
                AboutRoutes.Person person = contributors.get(i);
                places.putIfAbsent(person.url(), i);
                everyone.putIfAbsent(person.url(), person);
            }
            placesByPeriod.add(places);
        }

        html.append("<div class=\"section period-list\"><div class=\"people-grid\">");
        for (AboutRoutes.Person person : everyone.values()) {
            StringBuilder attributes = new StringBuilder(" data-login=\"")
                    .append(AboutDialogStyle.escapeHtml(person.name()))
                    .append("\" data-places=\"");
            for (int i = 0; i < size; i++) {
                if (i > 0) attributes.append(',');
                attributes.append(placesByPeriod.get(i).getOrDefault(person.url(), -1));
            }
            attributes.append('"');
            Integer firstPlace = placesByPeriod.get(0).get(person.url());
            if (firstPlace == null) attributes.append(" style=\"display: none\"");
            AboutDialogStyle.appendPerson(html, person, firstPlace == null ? Integer.MAX_VALUE : firstPlace,
                    attributes.toString());
        }
        html.append("</div></div>");
    }

    /**
     * Appends projects under a heading, each a row as wide as the dialog led by the round picture
     * the people above go by.
     */
    private static void appendContributors(StringBuilder html, String title, List<Project> projects) {
        html.append("<div class=\"section\">")
                .append(AboutDialogStyle.sectionTitle(title))
                .append("<div class=\"settings-group\">");

        for (int i = 0, size = projects.size(); i < size; i++) {
            Project project = projects.get(i);
            html.append("<a href=\"").append(project.url()).append("\" class=\"settings-item\">")
                    .append(AboutDialogStyle.avatar(project.name(), project.avatarUrl(), i))
                    .append("<div class=\"item-text\"><div class=\"item-title\">")
                    .append(project.name())
                    .append("</div><div class=\"item-subtitle\">").append(project.period()).append("</div></div>")
                    .append(AboutDialogStyle.chevron())
                    .append("</a>");
        }

        html.append("</div></div>");
    }

    /**
     * @param people The people behind Morphe, or null if they could not be fetched. The dialog
     *               then credits the project by a link to its contributors.
     */
    MorpheCreditsDialog(Context context, @Nullable AboutRoutes.People people) {
        super(context, createDialogHtml(context, people), false);
    }

    @Override
    protected boolean hasListHeader() {
        return true;
    }
}
