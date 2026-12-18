/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/1972
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.preference.Preference;
import android.util.AttributeSet;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.Set;

import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.components.BufferPhraseFilter.Source;
import app.morphe.extension.shared.settings.preference.BulletPointPreference;
import app.morphe.extension.youtube.patches.components.AiSListFilter;
import app.morphe.extension.youtube.patches.utils.requests.AiSListRequester;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Populated at runtime with four rows:
 *   - videos hidden in the last 24 hours (total + per-source breakdown; tap resets the 24h tracker)
 *   - videos hidden all time (total + per-source breakdown; tap resets counters and 24h tracker)
 *   - blocklist channels loaded
 *   - warnlist channels loaded
 */
@SuppressWarnings({"deprecation", "unused"})
public class AiSListStatsPreferenceCategory extends HideStatsPreferenceCategory {

    private static final Set<String> REFRESH_KEYS = Set.of(
            Settings.AISLIST_HIDE_COUNT_HOME.key,
            Settings.AISLIST_HIDE_COUNT_SEARCH.key,
            Settings.AISLIST_HIDES_24H.key,
            Settings.AISLIST_LAST_FETCH_MS.key,
            Settings.HIDE_AISLIST_BLOCKLIST_HOME.key,
            Settings.HIDE_AISLIST_BLOCKLIST_SEARCH.key,
            Settings.HIDE_AISLIST_WARNLIST_HOME.key,
            Settings.HIDE_AISLIST_WARNLIST_SEARCH.key
    );

    static {
        // Fix bad imported data
        List.of(Settings.AISLIST_HIDE_COUNT_HOME, Settings.AISLIST_HIDE_COUNT_SEARCH).forEach(
                setting -> {
                    if (setting.get() < 0) {
                        setting.resetToDefault();
                    }
                }
        );
    }

    public AiSListStatsPreferenceCategory(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public AiSListStatsPreferenceCategory(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public AiSListStatsPreferenceCategory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public AiSListStatsPreferenceCategory(Context context) {
        super(context);
    }

    @Override
    protected Set<String> refreshKeys() {
        return REFRESH_KEYS;
    }

    @Override
    protected void buildRows() {
        Context context = getContext();

        final String homeCount24h = nf.format(AiSListFilter.hidesInLast24Hours(Source.HOME));
        final String searchCount24h = nf.format(AiSListFilter.hidesInLast24Hours(Source.SEARCH));
        final String total24h = nf.format(AiSListFilter.hidesInLast24Hours());

        Preference hidden24h = new BulletPointPreference(context);
        hidden24h.setTitle(str("morphe_hide_stats_hidden_24h_title"));
        hidden24h.setSummary(str("morphe_hide_aislist_stats_hidden_breakdown",
                homeCount24h, searchCount24h, total24h));
        hidden24h.setOnPreferenceClickListener(pref -> {
            showResetDialog(
                    str("morphe_hide_stats_hidden_24h_reset_title"),
                    AiSListFilter::resetHidesTracker);
            return true;
        });
        addPreference(hidden24h);

        final String homeAll = nf.format(Settings.AISLIST_HIDE_COUNT_HOME.get());
        final String searchAll = nf.format(Settings.AISLIST_HIDE_COUNT_SEARCH.get());
        final String totalAll = nf.format(Settings.AISLIST_HIDE_COUNT_HOME.get()
                + Settings.AISLIST_HIDE_COUNT_SEARCH.get());

        Preference hiddenAllTime = new Preference(context);
        hiddenAllTime.setTitle(str("morphe_hide_stats_hidden_all_title"));
        hiddenAllTime.setSummary(str("morphe_hide_aislist_stats_hidden_breakdown",
                homeAll, searchAll, totalAll));
        hiddenAllTime.setOnPreferenceClickListener(pref -> {
            showResetDialog(
                    str("morphe_hide_stats_hidden_all_reset_title"),
                    () -> {
                        Settings.AISLIST_HIDE_COUNT_HOME.resetToDefault();
                        Settings.AISLIST_HIDE_COUNT_SEARCH.resetToDefault();
                        AiSListFilter.resetHidesTracker();
                    });
            return true;
        });
        addPreference(hiddenAllTime);

        AiSListRequester.Lists lists = AiSListRequester.getLoadedLists();
        if (lists == null) {
            // The rows are built on the main thread, which must not wait for the disk.
            Utils.runOnBackgroundThread(() -> {
                AiSListRequester.getLists();
                Utils.runOnMainThread(this::refresh);
            });
        }

        Preference blocklistPref = new Preference(context);
        blocklistPref.setTitle(str("morphe_hide_aislist_stats_blocklist_channels_title"));
        blocklistPref.setSummary(lists == null
                ? channelsSummary(null, 0)
                : channelsSummary(lists.blocklist, lists.blocklistHandles));
        blocklistPref.setSelectable(false);
        addPreference(blocklistPref);

        Preference warnlistPref = new Preference(context);
        warnlistPref.setTitle(str("morphe_hide_aislist_stats_warnlist_channels_title"));
        warnlistPref.setSummary(lists == null
                ? channelsSummary(null, 0)
                : channelsSummary(lists.warnlist, lists.warnlistHandles));
        warnlistPref.setSelectable(false);
        addPreference(warnlistPref);
    }

    /**
     * The count is the source of truth when the cache is populated. Otherwise, the summary
     * explains the reason it is empty: no toggle is on (nothing has been requested) or the
     * fetch is still in flight after the first toggle flip.
     */
    private String channelsSummary(@Nullable String list, int handles) {
        if (list != null && !list.isBlank()) {
            return nf.format(handles);
        }
        if (Settings.HIDE_AISLIST_BLOCKLIST_HOME.get()
                || Settings.HIDE_AISLIST_BLOCKLIST_SEARCH.get()
                || Settings.HIDE_AISLIST_WARNLIST_HOME.get()
                || Settings.HIDE_AISLIST_WARNLIST_SEARCH.get()) {
            return str("morphe_hide_aislist_stats_channels_loading_summary");
        }
        return str("morphe_hide_aislist_stats_channels_disabled_summary");
    }
}
