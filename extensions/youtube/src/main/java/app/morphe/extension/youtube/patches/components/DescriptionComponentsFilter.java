/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.components;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroupList;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.patches.LayoutReloadObserverPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.EngagementPanel;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public final class DescriptionComponentsFilter extends Filter {

    private static final String INFOCARDS_SECTION_PATH = "infocards_section.e";

    private final StringFilterGroup askGeminiButton;
    private final ByteArrayFilterGroup askGeminiButtonBuffer;
    private final StringFilterGroup askLearnButton;
    private final ByteArrayFilterGroup askLearnButtonBuffer;
    private final StringFilterGroup attributesSection;
    private final ByteArrayFilterGroup attributesSectionBuffer;
    private final ByteArrayFilterGroup podcastSectionBuffer;
    private final StringFilterGroup featuredSection;
    private final ByteArrayFilterGroupList featuredSectionGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup hashtagSection;
    private final ByteArrayFilterGroupList hashtagSectionGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup infoCardsSection;
    private final StringFilterGroup linksSection;
    private final StringFilterGroup macroMarkersCarousel;
    private final ByteArrayFilterGroupList macroMarkersCarouselGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup playlistSection;
    private final ByteArrayFilterGroupList playlistSectionGroupList = new ByteArrayFilterGroupList();
    private final StringFilterGroup shortsHowThisWasMadeSection;
    private final StringFilterGroup subscribeButton;
    private final StringFilterGroup videoDetails;
    private final ByteArrayFilterGroup videoDetailsBuffer;

    public DescriptionComponentsFilter() {
        StringFilterGroup aiGeneratedVideoSummarySection = new StringFilterGroup(
                Settings.HIDE_AI_GENERATED_VIDEO_SUMMARY_SECTION,
                "cell_expandable_metadata.e"
        );

        // 'Ask Gemini' Play Store promo button inside the Ask about this video panel (chat_footer).
        // Only match button paths so the chat_footer root (which holds the text input) is kept.
        askGeminiButton = new StringFilterGroup(
                null,
                "chat_footer.e"
        );
        askGeminiButtonBuffer = new ByteArrayFilterGroup(
                Settings.HIDE_ASK_GEMINI_BUTTON,
                "com.google.android.apps.bard"
        );

        // Ask button at the bottom of the Learn panel. The component is a generic button,
        // so only match the button that opens the Ask panel.
        askLearnButton = new StringFilterGroup(
                Settings.HIDE_ASK_SECTION,
                "cell_button.e"
        );
        askLearnButtonBuffer = new ByteArrayFilterGroup(
                null,
                "PAyouchat"
        );

        StringFilterGroup askSection = new StringFilterGroup(
                Settings.HIDE_ASK_SECTION,
                "input_composer_button.e",
                "youchat_entrypoint.e"
        );

        attributesSection = new StringFilterGroup(
                null,
                "card.e"
        );

        attributesSectionBuffer = new ByteArrayFilterGroup(
                Settings.HIDE_ATTRIBUTES_SECTION,
                "album_hero_card",
                "gaming_hero_card"
        );

        podcastSectionBuffer = new ByteArrayFilterGroup(
                null,
                "podcast_hero_card"
        );

        StringFilterGroup correctionsSection = new StringFilterGroup(
                Settings.HIDE_CORRECTIONS_SECTION,
                "error_corrections_section"
        );

        StringFilterGroup courseProgressSection = new StringFilterGroup(
                Settings.HIDE_COURSE_PROGRESS_SECTION,
                "course_progress"
        );

        featuredSection = new StringFilterGroup(
                null,
                "compact_infocard.e"
        );

        featuredSectionGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_FEATURED_CHANNELS_SECTION,
                        "structured_description_channel_lockup"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_FEATURED_LINKS_SECTION,
                        "media_lockup"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_FEATURED_PLAYLISTS_SECTION,
                        "structured_description_playlist_lockup"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_FEATURED_VIDEOS_SECTION,
                        "structured_description_video_lockup"
                )
        );

        hashtagSection = new StringFilterGroup(
                null,
                "|CellType|ScrollableContainerType|"
        );

        hashtagSectionGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_ATTRIBUTES_SECTION,
                        "yt_outline_location_point",
                        "yt_outline_experimental_location_pin"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_HASHTAG_SECTION,
                        "FEhashtag",
                        "/charts" // https://charts.youtube.com/charts/
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_HYPE_POINTS,
                        "yt_outline_star_shooting",
                        "yt_fill_experimental_hype"
                )
        );

        StringFilterGroup howThisWasMadeSection = new StringFilterGroup(
                Settings.HIDE_HOW_THIS_WAS_MADE_SECTION,
                "how_this_was_made_section"
        );

        StringFilterGroup hypePoints = new StringFilterGroup(
                Settings.HIDE_HYPE_POINTS,
                "hype_points_factoid"
        );

        infoCardsSection = new StringFilterGroup(
                null,
                INFOCARDS_SECTION_PATH
        );

        StringFilterGroup lensSection = new StringFilterGroup(
                Settings.HIDE_SEARCH_INSIDE_THIS_VIDEO_SECTION,
                "lens_section.e"
        );

        linksSection = new StringFilterGroup(
                Settings.HIDE_CHANNEL_LINKS_SECTION,
                "|ContainerType|ScrollableContainerType|"
        );

        macroMarkersCarousel = new StringFilterGroup(
                null,
                "macro_markers_carousel.e"
        );

        macroMarkersCarouselGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_AUTO_GENERATED_CHAPTERS,
                        "auto-chapters"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_CHAPTERS_SECTION,
                        "chapters_horizontal_shelf",
                        "auto-chapters",
                        "description-chapters"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_KEY_CONCEPTS_SECTION,
                        "learning_concept_macro_markers_carousel_shelf",
                        "learning-concept"
                )
        );

        playlistSection = new StringFilterGroup(
                // YT v20.14.43 doesn't use any buffer for Courses and Podcasts.
                // So this component is also needed.
                null,
                "playlist_section.e"
        );

        playlistSectionGroupList.addAll(
                new ByteArrayFilterGroup(
                        Settings.HIDE_EXPLORE_COURSE_SECTION,
                        "yt_outline_creator_academy",
                        "yt_outline_experimental_graduation_cap"
                ),
                new ByteArrayFilterGroup(
                        Settings.HIDE_EXPLORE_PODCAST_SECTION,
                        "FEpodcasts_destination",
                        "yt_outline_experimental_podcast"
                )
        );

        shortsHowThisWasMadeSection = new StringFilterGroup(
                Settings.HIDE_HOW_THIS_WAS_MADE_SECTION,
                "shelf_header.e",
                "cell_video_attribute.e"
        );

        subscribeButton = new StringFilterGroup(
                Settings.HIDE_SUBSCRIBE_BUTTON,
                "subscribe_button"
        );

        StringFilterGroup transcriptSection = new StringFilterGroup(
                Settings.HIDE_TRANSCRIPT_SECTION,
                "transcript_section"
        );

        videoDetails = new StringFilterGroup(
                null,
                "linear_layout.e"
        );

        videoDetailsBuffer = new ByteArrayFilterGroup(
                Settings.HIDE_VIDEO_DETAILS_SECTION,
                "section_header"
        );

        addPathCallbacks(
                aiGeneratedVideoSummarySection,
                askGeminiButton,
                askLearnButton,
                askSection,
                attributesSection,
                correctionsSection,
                courseProgressSection,
                featuredSection,
                hashtagSection,
                howThisWasMadeSection,
                hypePoints,
                infoCardsSection,
                lensSection,
                linksSection,
                macroMarkersCarousel,
                playlistSection,
                shortsHowThisWasMadeSection,
                subscribeButton,
                transcriptSection,
                videoDetails
        );
    }

    @Override
    public boolean isFiltered(ContextInterface contextInterface,
                              String identifier,
                              String accessibility,
                              CharSequence path,
                              byte[] buffer,
                              BufferAsciiStrings asciiStrings,
                              StringFilterGroup matchedGroup,
                              FilterContentType contentType,
                              int contentIndex) {
        // Ask Gemini lives in the PAyouchat engagement panel, not the description panel.
        if (matchedGroup == askGeminiButton) {
            return Utils.contains(path, "button.e")
                    && askGeminiButtonBuffer.check(buffer).isFiltered();
        }

        // Immediately after the layout is refreshed, litho components are updated before the UI is drawn.
        // In this case, EngagementPanel.isDescription() cannot be used, and isActionBarVisible.get() should be used.
        if (!EngagementPanel.isDescription() && !(PlayerType.getCurrent().isMaximizedOrFullscreen() ||
                LayoutReloadObserverPatch.isActionBarVisible.get() || ShortsPlayerState.isOpen())) {
            return false;
        }

        if (matchedGroup == askLearnButton) {
            final boolean opensAskPanel = askLearnButtonBuffer.check(buffer).isFiltered();
            if (!opensAskPanel) {
                Logger.printDebug(() -> "Button does not open the Ask panel, last opened panel: "
                        + EngagementPanel.getLastOpenedPanelId() + " path: " + path);
            }
            return opensAskPanel;
        }

        if (matchedGroup == attributesSection) {
            return attributesSectionBuffer.check(buffer).isFiltered()
                    || ((Settings.HIDE_EXPLORE_SECTION.get()
                    || Settings.HIDE_EXPLORE_PODCAST_SECTION.get())
                    && podcastSectionBuffer.check(buffer).isFiltered());
        }

        if (matchedGroup == featuredSection) {
            return featuredSectionGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == hashtagSection) {
            return hashtagSectionGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == infoCardsSection) {
            if (Settings.HIDE_INFO_CARDS_SECTION.get()) {
                return true;
            }
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                return Settings.HIDE_SUBSCRIBE_BUTTON.get()
                        || Settings.HIDE_CHANNEL_LINKS_SECTION.get()
                        || Settings.HIDE_FEATURED_CHANNELS_SECTION.get()
                        || Settings.HIDE_FEATURED_LINKS_SECTION.get()
                        || Settings.HIDE_FEATURED_PLAYLISTS_SECTION.get()
                        || Settings.HIDE_FEATURED_VIDEOS_SECTION.get();
            }
            return false;
        }

        if (matchedGroup == linksSection) {
            return Utils.startsWith(path, INFOCARDS_SECTION_PATH) && Utils.contains(path, "button.e");
        }

        if (matchedGroup == macroMarkersCarousel) {
            return contentIndex == 0 && macroMarkersCarouselGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == playlistSection) {
            if (contentIndex != 0) return false;
            return Settings.HIDE_EXPLORE_SECTION.get() || playlistSectionGroupList.check(buffer).isFiltered();
        }

        if (matchedGroup == shortsHowThisWasMadeSection) {
            return ShortsPlayerState.isOpen() && EngagementPanel.isDescription();
        }

        if (matchedGroup == subscribeButton) {
            return Utils.startsWith(path, INFOCARDS_SECTION_PATH);
        }

        if (matchedGroup == videoDetails) {
            return videoDetailsBuffer.check(buffer).isFiltered();
        }

        return true;
    }
}
