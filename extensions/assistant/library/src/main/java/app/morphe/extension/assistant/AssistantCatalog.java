/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5927
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.assistant;

import android.preference.ListPreference;
import android.preference.Preference;
import android.preference.TwoStatePreference;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.settings.preference.NewIndicatorSpan;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference.SeekBarConfig;
import app.morphe.extension.shared.settings.search.BaseSearchResultItem;
import app.morphe.extension.shared.settings.search.BaseSearchResultItem.PreferenceSearchItem;
import app.morphe.extension.shared.settings.search.BaseSearchViewController;

@SuppressWarnings("deprecation")
final class AssistantCatalog {
    static final String BUILTIN_PAGE_ID = "builtin";
    private static final int MAX_PAGE_MAP_CHARS = 6000;

    static final class SettingEntry {
        final PreferenceSearchItem searchItem;
        final String key;
        final String title;
        final String summary;
        final String allSummaryText;
        final String pageId;
        @Nullable
        final String groupId;
        final String pagePath;
        final Set<String> screenKeys;
        @Nullable
        final String[] choiceLabels;
        final String currentValue;
        final String optionsText;
        @Nullable
        final String parentKey;
        final String aiHint;
        @Nullable
        String parentTitle;

        SettingEntry(
                PreferenceSearchItem searchItem,
                String key,
                String title,
                String summary,
                String allSummaryText,
                String pageId,
                @Nullable String groupId,
                String pagePath,
                Set<String> screenKeys,
                @Nullable String[] choiceLabels,
                String currentValue,
                String optionsText,
                @Nullable String parentKey,
                String aiHint) {
            this.searchItem = searchItem;
            this.key = key;
            this.title = title;
            this.summary = summary;
            this.allSummaryText = allSummaryText;
            this.pageId = pageId;
            this.groupId = groupId;
            this.pagePath = pagePath;
            this.screenKeys = screenKeys;
            this.choiceLabels = choiceLabels;
            this.currentValue = currentValue;
            this.optionsText = optionsText;
            this.parentKey = parentKey;
            this.aiHint = aiHint;
        }

        boolean matchesScreenKeys(Set<String> targetKeys) {
            if (targetKeys == null || targetKeys.isEmpty()) {
                return false;
            }
            for (String screenKey : screenKeys) {
                if (targetKeys.contains(screenKey)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Resource ids of the AI hints by setting key, 0 if a setting has none. Looking up a
     * resource by name is slow, and doing it for every setting blocked the main thread for over
     * 200 ms, so each key is looked up only once.
     */
    private static final Map<String, Integer> AI_HINT_IDS = new ConcurrentHashMap<>();

    private AssistantCatalog() {
    }

    static List<SettingEntry> loadEntries(SettingsAssistantHost host) {
        BaseSearchViewController controller = host.getSearchController();
        if (controller == null) {
            return Collections.emptyList();
        }
        List<BaseSearchResultItem> items = controller.getSearchItems();
        if (items.isEmpty()) {
            return Collections.emptyList();
        }

        List<SettingEntry> entries = new ArrayList<>();
        Map<String, SettingEntry> byKey = new HashMap<>();
        Set<String> seenKeys = new HashSet<>();

        for (BaseSearchResultItem item : items) {
            if (!(item instanceof PreferenceSearchItem prefItem)) {
                continue;
            }
            Preference pref = prefItem.preference;
            if (pref == null) {
                continue;
            }
            String key = pref.getKey();
            if (key == null || key.isEmpty() || "no_results_placeholder".equals(key)) {
                continue;
            }
            Setting<?> setting = Setting.getSettingFromPath(key);
            // Keep dependent settings whose parent is off so users can find and enable them.
            if (!pref.isEnabled() && (setting == null || setting.getParentSettings().isEmpty())) {
                continue;
            }
            CharSequence rawTitle = NewIndicatorSpan.removeFrom(pref.getTitle());
            String title = rawTitle != null ? rawTitle.toString().trim() : "";
            if (title.isEmpty() || !seenKeys.add(key)) {
                continue;
            }

            SettingEntry entry = buildEntry(prefItem, pref, key, title, setting);
            entries.add(entry);
            byKey.put(key, entry);
        }

        for (SettingEntry entry : entries) {
            if (entry.parentKey != null) {
                SettingEntry parent = byKey.get(entry.parentKey);
                if (parent != null) {
                    entry.parentTitle = parent.title;
                } else {
                    entry.parentTitle = BuiltInSetting.optionalString(entry.parentKey + "_title");
                }
            }
        }

        return entries;
    }

    private static SettingEntry buildEntry(
            PreferenceSearchItem prefItem,
            Preference pref,
            String key,
            String title,
            Setting<?> setting) {
        String summary = resolveCurrentSummary(pref);
        String allSummaryText = resolveAllSummaryText(pref, summary);

        List<String> navKeys = prefItem.getNavigationKeys();
        String navPath = prefItem.getNavigationPath();
        String pagePath = navPath != null ? navPath.trim() : "";
        String pageId = !navKeys.isEmpty() ? navKeys.get(navKeys.size() - 1) : "root";

        String groupId = null;
        if (!pagePath.isEmpty()) {
            String[] segments = pagePath.split(" > ");
            if (segments.length > navKeys.size()) {
                String sectionTitle = sanitizeField(segments[segments.length - 1]);
                if (!sectionTitle.isEmpty()) {
                    groupId = pageId + "/" + sectionTitle;
                }
            }
        }

        Set<String> screenKeys = new HashSet<>(navKeys);
        String[] choiceLabels = null;
        String optionsText = "";
        String currentValue = "";

        if (pref instanceof TwoStatePreference twoState) {
            currentValue = twoState.isChecked() ? "on" : "off";
        } else if (pref instanceof SeekBarPreference && setting instanceof IntegerSetting intSetting) {
            SeekBarConfig config = SeekBarPreference.configFor(intSetting);
            if (config != null) {
                currentValue = SeekBarPreference.formatLabel(intSetting.get(), config);
                if (config.divisor() == 1 && config.minLabel() == null && config.maxLabel() == null) {
                    optionsText = config.min() + "–" + config.max() + sanitizeField(config.unit());
                } else {
                    optionsText = sanitizeField(SeekBarPreference.formatLabel(config.min(), config))
                            + "–"
                            + sanitizeField(SeekBarPreference.formatLabel(config.max(), config));
                }
            }
        } else if (pref instanceof ListPreference listPref) {
            CharSequence[] rawChoices = listPref.getEntries();
            if (rawChoices != null && rawChoices.length > 0) {
                List<String> labels = new ArrayList<>(rawChoices.length);
                for (CharSequence rawChoice : rawChoices) {
                    String cleaned = sanitizeField(rawChoice != null ? rawChoice.toString() : "");
                    if (!cleaned.isEmpty()) {
                        labels.add(cleaned);
                    }
                }
                choiceLabels = labels.toArray(new String[0]);
                optionsText = String.join(", ", labels);
            }
            CharSequence currentEntry = listPref.getEntry();
            currentValue = currentEntry != null ? currentEntry.toString() : "";
        }

        String parentKey = null;
        if (setting != null) {
            List<Setting<?>> parents = setting.getParentSettings();
            if (!parents.isEmpty()) {
                parentKey = parents.get(0).key;
            }
        }

        // Optional words people use to describe what the setting does or the problem it fixes.
        // Only AI search reads it, so it can say what the title and summary don't.
        int aiHintId = getAiHintId(key);
        String aiHint = aiHintId != 0 ? ResourceUtils.getString(aiHintId) : "";

        return new SettingEntry(
                prefItem,
                key,
                title,
                summary,
                allSummaryText,
                pageId,
                groupId,
                pagePath,
                screenKeys,
                choiceLabels,
                currentValue,
                optionsText,
                parentKey,
                aiHint);
    }

    private static String resolveCurrentSummary(Preference pref) {
        if (pref instanceof TwoStatePreference twoState) {
            CharSequence stateSummary = twoState.isChecked()
                    ? twoState.getSummaryOn()
                    : twoState.getSummaryOff();
            if (stateSummary != null && stateSummary.length() > 0) {
                return stateSummary.toString();
            }
        }
        CharSequence summary = pref.getSummary();
        return summary != null ? summary.toString() : "";
    }

    private static String resolveAllSummaryText(Preference pref, String currentSummary) {
        if (!(pref instanceof TwoStatePreference twoState)) {
            return currentSummary;
        }
        StringBuilder sb = new StringBuilder();
        appendDistinctLine(sb, currentSummary);
        if (twoState.getSummaryOn() != null) {
            appendDistinctLine(sb, twoState.getSummaryOn().toString());
        }
        if (twoState.getSummaryOff() != null) {
            appendDistinctLine(sb, twoState.getSummaryOff().toString());
        }
        if (pref.getSummary() != null) {
            appendDistinctLine(sb, pref.getSummary().toString());
        }
        return sb.toString();
    }

    private static void appendDistinctLine(StringBuilder sb, String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (sb.indexOf(text) >= 0) {
            return;
        }
        if (sb.length() > 0) {
            sb.append('\n');
        }
        sb.append(text);
    }

    /**
     * @param hintKeys The keys of the settings to show with their AI hint. All hints would not
     *                 fit the cap of the page map.
     */
    static String getPageMap(
            List<SettingEntry> entries, List<BuiltInSetting> builtIns, String appName,
            Set<String> hintKeys) {
        Map<String, String> pageLabels = new LinkedHashMap<>();
        Map<String, List<String>> pageTitles = new LinkedHashMap<>();

        for (SettingEntry entry : entries) {
            String id = entry.groupId != null ? entry.groupId : entry.pageId;
            String page = !entry.pagePath.isEmpty() ? sanitizePath(entry.pagePath) : sanitizeField(appName);
            pageLabels.putIfAbsent(id, page);
            List<String> titles = pageTitles.computeIfAbsent(id, key -> new ArrayList<>());
            String title = sanitizeField(entry.title);
            if (hintKeys.contains(entry.key)) {
                // First, because titles are dropped from the end if the page map is too long.
                titles.add(0, title + " (" + sanitizeField(entry.aiHint) + ")");
            } else {
                titles.add(title);
            }
        }

        if (!builtIns.isEmpty()) {
            List<String> titles = new ArrayList<>(builtIns.size());
            for (BuiltInSetting builtIn : builtIns) {
                String title = sanitizeField(builtIn.title);
                if (!title.isEmpty()) {
                    titles.add(title);
                }
            }
            if (!titles.isEmpty()) {
                pageLabels.put(BUILTIN_PAGE_ID, sanitizeField(appName) + "'s own settings (not mods)");
                pageTitles.put(BUILTIN_PAGE_ID, titles);
            }
        }

        List<String> ids = new ArrayList<>(pageTitles.keySet());
        List<List<String>> titleLists = new ArrayList<>(ids.size());
        boolean[] truncated = new boolean[ids.size()];
        for (String id : ids) {
            titleLists.add(pageTitles.get(id));
        }

        trimPageMapToCap(ids, pageLabels, titleLists, truncated);

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < ids.size(); i++) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            appendPageLine(sb, ids.get(i), pageLabels.get(ids.get(i)), titleLists.get(i), truncated[i]);
        }
        return sb.toString();
    }

    /**
     * Drops titles from the end of the longest lists until the page map fits the cap.
     */
    private static void trimPageMapToCap(
            List<String> ids,
            Map<String, String> pageLabels,
            List<List<String>> titleLists,
            boolean[] truncated) {
        int count = ids.size();
        int[] lineLengths = new int[count];
        int total = Math.max(0, count - 1); // Line breaks.
        for (int i = 0; i < count; i++) {
            lineLengths[i] = getPageLineLength(ids, pageLabels, titleLists, truncated, i);
            total += lineLengths[i];
        }
        while (total > MAX_PAGE_MAP_CHARS) {
            int bestIdx = findLineToTrim(titleLists, lineLengths);
            if (bestIdx < 0) {
                break;
            }
            List<String> list = titleLists.get(bestIdx);
            list.remove(list.size() - 1);
            truncated[bestIdx] = true;
            int newLength = getPageLineLength(ids, pageLabels, titleLists, truncated, bestIdx);
            total += newLength - lineLengths[bestIdx];
            lineLengths[bestIdx] = newLength;
        }
    }

    /**
     * @return The index of the line to drop a title from, or -1 if no titles are left.
     */
    private static int findLineToTrim(List<List<String>> titleLists, int[] lineLengths) {
        int bestIdx = -1;
        int maxCount = 1;
        for (int i = 0; i < titleLists.size(); i++) {
            int titleCount = titleLists.get(i).size();
            if (titleCount > maxCount) {
                maxCount = titleCount;
                bestIdx = i;
            }
        }
        if (bestIdx < 0) {
            // Lines with one title still exceed the cap, so drop the title of the longest.
            int longestLineLen = -1;
            for (int i = 0; i < titleLists.size(); i++) {
                if (!titleLists.get(i).isEmpty() && lineLengths[i] > longestLineLen) {
                    longestLineLen = lineLengths[i];
                    bestIdx = i;
                }
            }
        }
        return bestIdx;
    }

    private static int getPageLineLength(
            List<String> ids,
            Map<String, String> pageLabels,
            List<List<String>> titleLists,
            boolean[] truncated,
            int index) {
        StringBuilder line = new StringBuilder();
        String id = ids.get(index);
        appendPageLine(line, id, pageLabels.get(id), titleLists.get(index), truncated[index]);
        return line.length();
    }

    private static void appendPageLine(
            StringBuilder sb, String id, String page, List<String> titles, boolean isTruncated) {
        sb.append(id).append(" | ").append(page).append(" | ");
        if (!titles.isEmpty()) {
            sb.append(String.join(", ", titles));
            if (isTruncated) {
                sb.append(", …");
            }
        } else if (isTruncated) {
            sb.append('…');
        }
    }

    static String getSettingDetail(
            SettingEntry entry, List<SettingEntry> allEntries, String appName) {
        if (entry.title.isEmpty()) {
            return "";
        }
        String where = !entry.pagePath.isEmpty()
                ? sanitizePath(entry.pagePath)
                : sanitizeField(appName);

        StringBuilder sb = new StringBuilder();
        sb.append('[').append(entry.key).append(']');
        sb.append("\nwhere: ").append(where);
        sb.append("\ntitle: ").append(sanitizeField(entry.title));

        if (!entry.summary.isEmpty()) {
            sb.append("\ndoes: ").append(sanitizeField(entry.summary));
        }

        if (!entry.optionsText.isEmpty()) {
            sb.append("\noptions: ").append(entry.optionsText);
        }

        if (!entry.currentValue.isEmpty()) {
            sb.append("\nnow: ").append(sanitizeField(entry.currentValue));
        }

        if (entry.parentTitle != null && !entry.parentTitle.isEmpty()) {
            sb.append("\nneeds: ").append(sanitizeField(entry.parentTitle)).append(" turned on");
        }

        List<SettingEntry> related = findLinkedEntries(entry, allEntries);
        if (!related.isEmpty()) {
            List<String> relatedTitles = new ArrayList<>(related.size());
            for (SettingEntry rel : related) {
                if (!rel.title.isEmpty()) {
                    relatedTitles.add(sanitizeField(rel.title));
                }
            }
            if (!relatedTitles.isEmpty()) {
                sb.append("\nrelated: ").append(String.join(", ", relatedTitles));
            }
        }

        if (!entry.aiHint.isEmpty()) {
            sb.append("\ndetails: ").append(sanitizeField(entry.aiHint));
        }

        return sb.toString();
    }

    static String getBuiltInDetail(BuiltInSetting builtIn) {
        String title = sanitizeField(builtIn.title);
        if (title.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('[').append(builtIn.key).append(']');
        String path = sanitizePath(builtIn.path);
        if (!path.isEmpty()) {
            sb.append("\nwhere: ").append(path);
        }
        sb.append("\ntitle: ").append(title);
        String does = sanitizeField(builtIn.does);
        if (!does.isEmpty()) {
            sb.append("\ndoes: ").append(does);
        }
        return sb.toString();
    }

    static List<SettingEntry> findLinkedEntries(
            SettingEntry entry, List<SettingEntry> allEntries) {
        String normalizedSummary = AssistantKeywords.normalizeText(entry.summary);
        if (normalizedSummary.isEmpty()) {
            return Collections.emptyList();
        }
        List<SettingEntry> linked = new ArrayList<>();
        for (SettingEntry other : allEntries) {
            if (other.key.equals(entry.key)) {
                continue;
            }
            String normalizedOther = AssistantKeywords.normalizeText(other.title);
            if (!normalizedOther.isEmpty()
                    && AssistantKeywords.matchesWholeTerm(normalizedSummary, normalizedOther)) {
                linked.add(other);
            }
        }
        return linked;
    }

    @Nullable
    static SettingEntry findEntry(List<SettingEntry> entries, @Nullable String key) {
        if (key == null) {
            return null;
        }
        for (SettingEntry entry : entries) {
            if (key.equals(entry.key)) {
                return entry;
            }
        }
        return null;
    }

    @Nullable
    static BuiltInSetting findBuiltIn(List<BuiltInSetting> builtIns, @Nullable String key) {
        if (key == null) {
            return null;
        }
        for (BuiltInSetting builtIn : builtIns) {
            if (key.equals(builtIn.key)) {
                return builtIn;
            }
        }
        return null;
    }

    private static String sanitizePath(String path) {
        String[] parts = path.split(" > ");
        List<String> cleaned = new ArrayList<>(parts.length);
        for (String part : parts) {
            String s = sanitizeField(part);
            if (!s.isEmpty()) {
                cleaned.add(s);
            }
        }
        return String.join(" > ", cleaned);
    }

    private static String sanitizeField(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return value.replace('|', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    /**
     * Looks up the AI hints of the settings on a background thread, so loading the entries
     * does not have to. Call on the main thread once the settings search has its items.
     */
    static void loadAiHintIdsInBackground(SettingsAssistantHost host, Executor executor) {
        BaseSearchViewController controller = host.getSearchController();
        if (controller == null) {
            return;
        }
        List<String> keys = new ArrayList<>();
        for (BaseSearchResultItem item : controller.getSearchItems()) {
            if (item instanceof PreferenceSearchItem prefItem && prefItem.preference != null) {
                String key = prefItem.preference.getKey();
                if (key != null && !AI_HINT_IDS.containsKey(key)) {
                    keys.add(key);
                }
            }
        }
        if (!keys.isEmpty()) {
            executor.execute(() -> {
                for (String key : keys) {
                    getAiHintId(key);
                }
            });
        }
    }

    /**
     * @return The resource id of the AI hint of a setting, or 0 if it has none.
     */
    private static int getAiHintId(String key) {
        Integer id = AI_HINT_IDS.get(key);
        if (id == null) {
            id = ResourceUtils.getStringIdentifier(key + "_ai_hint");
            AI_HINT_IDS.put(key, id);
        }
        return id;
    }
}
