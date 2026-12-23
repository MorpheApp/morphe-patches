/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.components;

import com.google.protobuf.MessageLite;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.BrowseTab;
import app.morphe.extension.shared.innertube.BrowseResponseOuterClass.TabRenderer;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroupList;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.youtube.patches.ClassicSubscriptionsLayoutPatch;
import app.morphe.extension.youtube.settings.Settings;

@SuppressWarnings("unused")
public final class ExploreMenuFilter extends Filter {

    /**
     * Tab identifiers of the items of the explore menu that the A/B layout with tabs at the top of Home
     * shows as tabs, such as "Home, Music, Live, Podcasts, More", and the settings that hide them.
     * The "More" tab has the other items of the explore menu, so it is hidden with the Explore button.
     */
    private static final Map<String, BooleanSetting> EXPLORE_TABS = new HashMap<>();

    static {
        EXPLORE_TABS.put("ATTRIBUTE_FILTER_TYPE_MUSIC_BROAD", Settings.HIDE_MUSIC_MENU);
        EXPLORE_TABS.put("ATTRIBUTE_FILTER_TYPE_BROWSE_FEED_LIVE", Settings.HIDE_LIVE_MENU);
        EXPLORE_TABS.put("ATTRIBUTE_FILTER_TYPE_BROWSE_FEED_PODCASTS", Settings.HIDE_PODCASTS_MENU);
        // Not seen in a response yet. Named as the other tabs of the explore menu.
        EXPLORE_TABS.put("ATTRIBUTE_FILTER_TYPE_BROWSE_FEED_POSTS", Settings.HIDE_POSTS_MENU);
        EXPLORE_TABS.put("ATTRIBUTE_FILTER_TYPE_BROWSE_FEED_MORE", Settings.HIDE_EXPLORE_BUTTON);
    }

    private final StringFilterGroup divider;
    private final StringFilterGroup exploreMenu;
    private final ByteArrayFilterGroupList exploreMenuGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup incognitoExploreButton;
    private final ByteArrayFilterGroup incognitoExploreButtonBuffer;
    private final StringFilterGroup moreTabItem;
    private final StringFilterGroup searchBarMicrophoneButton;
    private final ByteArrayFilterGroup searchBarMicrophoneButtonBuffer;

    public ExploreMenuFilter() {
        divider = new StringFilterGroup(
                null,
                "|divider.e"
        );

        exploreMenu = new StringFilterGroup(
                null,
                "|ContainerType|CollectionType|CellType|"
        );

        exploreMenuGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_COURSES_MENU,
                        "yt_outline_creator_academy",
                        "yt_outline_experimental_graduation_cap"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_FASHION_MENU,
                        "yt_outline_fashion",
                        "yt_outline_experimental_fashion"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_GAMING_MENU,
                        "yt_outline_gaming",
                        "yt_outline_experimental_gaming"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_HYPE_MENU,
                        "yt_outline_star_shooting",
                        "yt_outline_experimental_hype",
                        // "Charts" of the "More" tab of Home, which has no icon name.
                        "FEhype_leaderboard"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_LEARNING_MENU,
                        "yt_outline_lightbulb",
                        "yt_outline_experimental_lightbulb"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_LIVE_MENU,
                        "yt_outline_radar_live",
                        "yt_outline_experimental_live"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_MEMBERSHIPS_MENU,
                        "yt_fill_memberships",
                        "yt_fill_experimental_star_circle",
                        // The item of the "More" tab of Home can have no icon name.
                        "FEchannel_memberships"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_MOVIES_MENU,
                        "yt_outline_clapperboard",
                        "yt_outline_experimental_clapperboard"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_MUSIC_MENU,
                        "yt_outline_audio",
                        "yt_outline_experimental_audio"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_NEWS_MENU,
                        "yt_outline_news",
                        "yt_outline_experimental_news"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PLAYABLES_MENU,
                        "yt_outline_tic_tac_toe",
                        "yt_outline_experimental_playables"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_PODCASTS_MENU,
                        "yt_outline_podcast",
                        "yt_outline_experimental_podcast"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_POSTS_MENU,
                        // Found by its page, the same as "Charts".
                        "FEpost_home"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SHOPPING_MENU,
                        "yt_outline_bag",
                        "yt_outline_experimental_bag"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_SPORTS_MENU,
                        "yt_outline_trophy",
                        "yt_outline_experimental_trophy"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_YOUTUBE_CREATE_MENU,
                        "product_logo_youtube_create"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_YOUTUBE_KIDS_MENU,
                        "product_logo_youtube_kids"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_YOUTUBE_MUSIC_MENU,
                        "product_logo_youtube_music"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_YOUTUBE_PREMIUM_MENU,
                        // Not the logos of the other apps, such as product_logo_youtube_studio_color_24.
                        "product_logo_youtube_2024",
                        "product_logo_youtube_color"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_YOUTUBE_STUDIO_MENU,
                        "product_logo_youtube_studio"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_YOUTUBE_WORKS_MENU,
                        "yt_outline_info_circle",
                        "yt_outline_experimental_info_circle"
                )
        );

        incognitoExploreButton = new StringFilterGroup(
                Settings.HIDE_EXPLORE_BUTTON,
                "|CellType|ContainerType|ContainerType|ContainerType|"
        );

        incognitoExploreButtonBuffer = new ByteArrayFilterGroup(
                null,
                "more_drawer"
        );

        final var legalDisclosureAndPrivacyToS = new StringFilterGroup(
                Settings.HIDE_PRIVACY_TOS_FOOTER,
                "legal_disclosure.e",
                "privacy_tos.e"
        );

        final var moreDrawerButton = new StringFilterGroup(
                Settings.HIDE_EXPLORE_BUTTON,
                "more_drawer_button.e"
        );

        // The A/B layout with tabs at the top of Home has the items of the explore menu in its "More" tab.
        // Each item is an element of its own, with the icon and the destination of the item.
        moreTabItem = new StringFilterGroup(
                null,
                "list_item.e"
        );

        // Search bar at the top of the Home feed in incognito mode and for some accounts.
        searchBarMicrophoneButton = new StringFilterGroup(
                Settings.HIDE_TOOLBAR_MICROPHONE_BUTTON,
                "|CellType|ContainerType|ContainerType|ContainerType|"
        );

        // The voice search button runs a search endpoint (field 48687709) with field 11 set.
        // The search box runs the same endpoint without it. The label is localized and the icon
        // is not always a name in the buffer, so the button is found by its command.
        searchBarMicrophoneButtonBuffer = new ByteArrayFilterGroup(
                null,
                new byte[]{(byte) 0xEA, (byte) 0xA5, (byte) 0xDD, (byte) 0xB9, 0x01, 0x02, 0x58, 0x01}
        );

        addPathCallbacks(
                divider,
                exploreMenu,
                incognitoExploreButton,
                legalDisclosureAndPrivacyToS,
                moreDrawerButton,
                moreTabItem,
                searchBarMicrophoneButton
        );
    }

    /**
     * Injection point.
     * <p>
     * Removes the tabs of the hidden items of the explore menu from the tabs at the top of Home.
     * All of them are hidden with the Explore button, as the items of the explore menu.
     * The selected tab is always shown.
     *
     * @param tabs Tab protos of the browse response.
     * @return The tabs that are shown.
     */
    public static List<Object> filterBrowseTabs(List<Object> tabs) {
        if (tabs == null || tabs.size() <= 1) return tabs;

        boolean hideAnyTab = false;
        for (BooleanSetting setting : EXPLORE_TABS.values()) {
            hideAnyTab |= setting.get();
        }
        if (!hideAnyTab) return tabs;

        try {
            final boolean hideExploreButton = Settings.HIDE_EXPLORE_BUTTON.get();
            List<Object> filtered = new ArrayList<>(tabs.size());
            for (Object tab : tabs) {
                TabRenderer tabRenderer = BrowseTab.parseFrom(
                        ((MessageLite) tab).toByteArray()
                ).getTabRenderer();

                String tabIdentifier = tabRenderer.getTabIdentifier();
                BooleanSetting setting = EXPLORE_TABS.get(tabIdentifier);
                if (setting != null && !tabRenderer.getSelected() && (hideExploreButton || setting.get())) {
                    Logger.printDebug(() -> "Hiding explore menu tab: " + tabIdentifier);
                    continue;
                }
                filtered.add(tab);
            }
            return filtered;
        } catch (Exception ex) {
            Logger.printException(() -> "filterBrowseTabs failure", ex);
        }

        return tabs;
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              Filter.FilterContentType contentType,
                              int contentIndex) {

        if (matchedGroup == divider) {
            return Utils.contains(path, "more_drawer.e");
        }

        if (matchedGroup == exploreMenu) {
            return Utils.startsWith(path, "more_drawer.e") && exploreMenuGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == incognitoExploreButton) {
            return Utils.startsWith(path, "search_bar_entry_point.e") && incognitoExploreButtonBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == moreTabItem) {
            return Utils.startsWith(path, "list_item.e")
                    && ClassicSubscriptionsLayoutPatch.HOME_BROWSE_ID.equals(LayoutComponentsFilter.browseId)
                    && exploreMenuGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == searchBarMicrophoneButton) {
            return Utils.startsWith(path, "search_bar_entry_point.e") && searchBarMicrophoneButtonBuffer.check(buffer).isFiltered();
        }

        return true;
    }
}
