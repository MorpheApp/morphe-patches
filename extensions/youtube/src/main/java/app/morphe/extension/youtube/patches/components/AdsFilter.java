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

import android.view.View;

import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.nio.charset.StandardCharsets;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringTrieSearch;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.BufferAsciiStrings;
import app.morphe.extension.shared.patches.components.ByteArrayFilterGroup;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.patches.components.Filter;
import app.morphe.extension.shared.patches.components.StringFilterGroup;
import app.morphe.extension.youtube.innertube.ElementTexts;
import app.morphe.extension.youtube.innertube.ElementTexts.LockupMetadataViewModel;
import app.morphe.extension.youtube.innertube.ElementTexts.MetadataBadge;
import app.morphe.extension.youtube.innertube.ElementTexts.MetadataRow;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.Element;
import app.morphe.extension.youtube.innertube.FeedCardLayoutOuterClass.ElementModel;
import app.morphe.extension.youtube.patches.NavigationBarPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.spoof.SpoofOSNamePatch;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.whitelist.ChannelWhitelist;
import app.morphe.extension.youtube.whitelist.WhitelistType;

@SuppressWarnings("unused")
public final class AdsFilter extends Filter {

    private static final byte[] EMPTY_BYTE_ARRAY = new byte[0];
    private static final boolean HIDE_END_SCREEN_STORE_BANNER =
            Settings.HIDE_END_SCREEN_STORE_BANNER.get();
    private static final String[] PLAYER_POPUP_AD_PANEL_IDS = {
            "PAproduct", // Shopping.
            "jumpahead" // Premium promotion.
    };
    /**
     * Help page opened by the paid promotion label of a Short.
     * <a href="https://support.google.com/youtube?p=ppp">...</a>
     */
    static final String PAID_PROMOTION_HELP_PAGE = "/youtube?p=ppp";
    /**
     * Style of the 'Premium' badge below the metadata of a video.
     */
    private static final int PREMIUM_BADGE_STYLE = 11;
    /**
     * Style of the badge of the movies to pay for, such as 'Buy or rent', and 'Try now' of the Primetime channels.
     * The 'Members only' badge and the age rating next to this badge have other styles.
     */
    private static final int COMMERCE_BADGE_STYLE = 3;
    private static final String PLAYLIST_BROWSE_ID_PREFIX = "VL";
    /**
     * Browse id of the Premium page, opened by the buttons of the Premium promotions.
     */
    private static final String PREMIUM_BROWSE_ID = "SPunlimited";
    /**
     * End of the path of the root of an element, such as {@code identifier|CellType|}.
     */
    private static final String ROOT_PATH_END = "|CellType|";
    /**
     * Images of the YouTube promotions, such as <a href="https://www.gstatic.com/youtube/img/promos/growth/abc_960x300.png">...</a>.
     * The images of the videos are on other hosts.
     */
    private static final String PROMOTION_IMAGE_PATH = "gstatic.com/youtube/img/promos/";
    /**
     * Searched in every element on the main thread, see FeedVideoCardsPatch.getElementText().
     */
    private static final String STATEMENT_BANNER = "statement_banner";
    // https://encrypted-tbn0.gstatic.com/shopping?q=abc
    private static final String STORE_BANNER_DOMAIN = "gstatic.com/shopping";
    private static final String YOODLE = "EgliaWd5b29kbGU"; // Base64 chunk that decodes to 'bigyoodle'

    private final StringTrieSearch exceptions = new StringTrieSearch();

    private final StringFilterGroup buyMovieAd;
    private final ByteArrayFilterGroup buyMovieAdBuffer;
    private final StringFilterGroup premiumShelf;
    private final ByteArrayFilterGroup premiumShelfBuffer;
    private final ByteArrayFilterGroup premiumShelfExceptionsBuffer;
    private final StringFilterGroup paidMovie;
    private final StringFilterGroup premiumVideo;
    private final StringFilterGroup productCard;
    private final ByteArrayFilterGroup productCardBuffer;
    private final StringFilterGroup shortsPaidPromotionLabel;
    private final ByteArrayFilterGroup shortsPaidPromotionLabelBuffer;

    public AdsFilter() {
        exceptions.addPatterns(
                "|comment.", // Don't filter anything in the comments replies.
                "comment_thread", // Don't filter anything in the comments.
                "home_video_with_context", // Don't filter anything in the home page video component.
                "library_recent_shelf",
                "related_video_with_context" // Don't filter anything in the related video component.
        );

        // Identifiers.

        var carouselAd = new StringFilterGroup(
                Settings.HIDE_GENERAL_ADS,
                "carousel_ad"
        );
        addIdentifierCallbacks(carouselAd);

        // Paths.

        buyMovieAd = new StringFilterGroup(
                Settings.HIDE_MOVIES_SECTION,
                "video_lockup_with_attachment.e"
        );

        buyMovieAdBuffer = new ByteArrayFilterGroup(
                null,
                "FEstorefront",
                // Button of the movies of the Primetime channels, such as 'Watch with MUBI', shown as videos in the
                // search results. The free episodes of the show pages have the same attachment without the button.
                "tvfilm_purchase_flow"
        );

        var generalAds = new StringFilterGroup(
                Settings.HIDE_GENERAL_ADS,
                "_ad_with",
                "_buttoned_layout",
                "ads_video_with_context",
                "banner_text_icon",
                "brand_video_shelf",
                "brand_video_singleton",
                "carousel_footered_layout",
                "carousel_headered_layout",
                "compact_landscape_image_layout", // Tablet layout search results.
                "composite_concurrent_carousel_layout",
                "full_width_portrait_image_layout",
                // full_width_square_image_button_group_layout, landscape_image_button_group_layout, text_image_button_group_layout
                "full_width_square_image_carousel_layout",
                "full_width_square_image_layout",
                "hero_promo_image",
                "image_button_group_layout",
                "landscape_image_carousel_layout",
                "landscape_image_wide_button_layout",
                "primetime_promo",
                "product_details",
                "shopping_timely_shelf.", // Injection point below hides the empty space.
                "square_image_layout",
                "text_image_button_layout",
                "text_image_no_button_layout", // Tablet layout search results.
                "video_display_button_group_layout",
                "video_display_carousel_button_group_layout",
                "video_display_carousel_buttoned_short_dr_layout",
                "video_display_full_buttoned_short_dr_layout",
                "video_display_full_layout",
                "watch_metadata_app_promo"
        );

        var merchandise = new StringFilterGroup(
                Settings.HIDE_MERCHANDISE_BANNERS,
                "product_carousel",
                "shopping_carousel.e" // Channel profile shopping shelf.
        );

        var movieAds = new StringFilterGroup(
                Settings.HIDE_MOVIES_SECTION,
                "browsy_bar",
                "compact_movie",
                "compact_tvfilm_item",
                "horizontal_movie_shelf",
                "movie_and_show_upsell_card",
                "offer_module_root"
        );

        var paidPromotionLabel = new StringFilterGroup(
                Settings.HIDE_PAID_PROMOTION_LABELS,
                "paid_content_overlay",
                "reel_player_disclosure.e",
                "shorts_disclosures.e"
        );

        // Shelves of videos with a button that opens the Premium page, such as
        // 'Listen to music in the background with YouTube Premium'.
        premiumShelf = new StringFilterGroup(
                Settings.HIDE_YOUTUBE_PREMIUM_PROMOTIONS,
                "horizontal_shelf.e",
                "horizontal_shelf_slots.e"
        );

        premiumShelfBuffer = new ByteArrayFilterGroup(
                null,
                PREMIUM_BROWSE_ID
        );

        // Shelves of the 'You' tab that can hold the Premium browse id without being a promotion.
        // For accounts without Premium, the 'Play next in queue' item of a playlist menu opens
        // the Premium page, so any shelf that shows a playlist holds the Premium browse id.
        premiumShelfExceptionsBuffer = new ByteArrayFilterGroup(
                null,
                "FEhistory", // Browse id of the History page, opened by the History shelf header.
                "FEplaylist_aggregation" // Browse id of the Playlists page, opened by the Playlists shelf header.
        );

        // Root elements of the videos, which hold the badges of the video.
        // The videos that only YouTube Premium can play are hidden as Premium promotions.
        premiumVideo = new StringFilterGroup(
                Settings.HIDE_YOUTUBE_PREMIUM_PROMOTIONS,
                "video_lockup_with_attachment.e",
                "lockup.e" // Card layout.
        );

        // The movies of the Primetime channels in the feed have no link to the movies page,
        // and the text of their badge is localized, so they are found by the style of the badge.
        paidMovie = new StringFilterGroup(
                Settings.HIDE_MOVIES_SECTION,
                "video_lockup_with_attachment.e",
                "lockup.e" // Card layout.
        );

        productCard = new StringFilterGroup(
                Settings.HIDE_SHOPPING_LINKS,
                "expandable_metadata.e",
                "inline_expander"
        );

        productCardBuffer = new ByteArrayFilterGroup(
                null,
                STORE_BANNER_DOMAIN
        );

        var productSticker = new StringFilterGroup(
                Settings.HIDE_PLAYER_POPUP_ADS,
                "product_sticker.e", // Product sticker that appears on Shorts.
                "stickers_layer.e"
        );

        var selfSponsor = new StringFilterGroup(
                Settings.HIDE_SELF_SPONSOR,
                "cta_shelf_card"
        );

        var shoppingLinks = new StringFilterGroup(
                Settings.HIDE_SHOPPING_LINKS,
                "shopping_description_item.e",
                "shopping_description_shelf.e"
        );

        shortsPaidPromotionLabel = new StringFilterGroup(
                Settings.HIDE_PAID_PROMOTION_LABELS,
                "reel_carousel.e"
        );

        shortsPaidPromotionLabelBuffer = new ByteArrayFilterGroup(
                null,
                PAID_PROMOTION_HELP_PAGE
        );

        var viewProducts = new StringFilterGroup(
                Settings.HIDE_PLAYER_POPUP_ADS,
                "product_item",
                "products_in_video",
                "shopping_overlay.e" // Video player overlay shopping links.
        );

        addPathCallbacks(
                buyMovieAd,
                generalAds,
                merchandise,
                movieAds,
                paidPromotionLabel,
                premiumShelf,
                paidMovie,
                premiumVideo,
                productCard,
                productSticker,
                selfSponsor,
                shoppingLinks,
                shortsPaidPromotionLabel,
                viewProducts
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
        if (contentType == FilterContentType.IDENTIFIER) {
            return true;
        }

        if (matchedGroup == buyMovieAd) {
            return contentIndex == 0 && !isPlaylistPage() && buyMovieAdBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == premiumShelf) {
            // The Premium page is not a promotion. Only the root of the shelf is checked: it holds
            // the whole shelf, including the header that marks the exceptions. The parts below it,
            // such as the list of videos, can hold the Premium browse id without the header.
            if (RenderNextElementsPatch.isRenderNextContext(contextInterface)) {
                // RenderNext only has the root, whose buffer is the whole shelf. The element is then
                // drawn with Litho, and hidden there.
                return !PREMIUM_BROWSE_ID.equals(LayoutComponentsFilter.browseId)
                        && premiumShelfBuffer.check(buffer).isFiltered()
                        && !premiumShelfExceptionsBuffer.check(buffer).isFiltered();
            }
            return contentIndex == 0 && isRootPath(identifier, path)
                    && !PREMIUM_BROWSE_ID.equals(LayoutComponentsFilter.browseId)
                    && premiumShelfBuffer.check(buffer).isFiltered()
                    && !premiumShelfExceptionsBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == paidMovie) {
            return contentIndex == 0 && !isPlaylistPage() && isPaidMovie(buffer);
        }

        if (matchedGroup == premiumVideo) {
            return contentIndex == 0 && !isPlaylistPage() && hasBadge(buffer, PREMIUM_BADGE_STYLE);
        }

        if (matchedGroup == productCard) {
            return productCardBuffer.check(buffer).isFiltered();
        }

        if (matchedGroup == shortsPaidPromotionLabel) {
            return Utils.contains(path, "|button.e") && shortsPaidPromotionLabelBuffer.check(buffer).isFiltered();
        }

        return !exceptions.matches(path);
    }

    /**
     * The page of a show is the playlist of its episodes, and hiding them leaves the page empty
     * while YouTube loads all the episodes (https://github.com/MorpheApp/morphe-patches/issues/7055).
     * The browse id stays the one of the playlist while the watch page covers it,
     * and the related videos below the player are not part of the playlist.
     *
     * @return If the page of a playlist or a show is shown, whose videos are not promotions.
     */
    private static boolean isPlaylistPage() {
        return LayoutComponentsFilter.browseId.startsWith(PLAYLIST_BROWSE_ID_PREFIX)
                && !PlayerType.getCurrent().isMaximizedOrFullscreen();
    }

    /**
     * @return If the path is the root of the element, {@code identifier|CellType|}, and not
     *         an element nested in it, such as a video of a shelf.
     */
    private static boolean isRootPath(@Nullable String identifier, CharSequence path) {
        return identifier != null
                && path.length() == identifier.length() + ROOT_PATH_END.length()
                && Utils.endsWith(path, ROOT_PATH_END);
    }

    /**
     * @param buffer Buffer of the root element of a video.
     * @return If the video is a movie to buy or rent, or a movie of a Primetime channel.
     */
    public static boolean isPaidMovie(byte[] buffer) {
        return hasBadge(buffer, COMMERCE_BADGE_STYLE);
    }

    /**
     * The text of the badge is localized, so the badge is found by its style.
     *
     * @param buffer Buffer of the root element of a video.
     * @return If the video has a badge of the style below its metadata.
     */
    private static boolean hasBadge(byte[] buffer, int badgeStyle) {
        try {
            ElementTexts.ElementModel model = KeywordContentFilter.findModel(ElementTexts.Element.parseFrom(buffer));
            if (model == null) {
                return false;
            }

            LockupMetadataViewModel metadata = model.hasVideoWithContextModel()
                    ? model.getVideoWithContextModel().getData().getVideoData()
                            .getLockupMetadata().getLockupMetadataViewModel()
                    : model.getYoutubeModel().getViewModel().getLockupViewModel()
                            .getMetadata().getLockupMetadataViewModel();

            for (MetadataRow row : metadata.getMetadata().getContentMetadataViewModel().getMetadataRowsList()) {
                for (MetadataBadge badge : row.getBadgesList()) {
                    if (badge.getBadgeViewModel().getBadgeStyle() == badgeStyle) {
                        Logger.printDebug(() -> "Video has the badge style: " + badgeStyle);
                        return true;
                    }
                }
            }
        } catch (InvalidProtocolBufferException ex) {
            Logger.printException(() -> "hasBadge failure", ex);
        }

        return false;
    }

    /**
     * Injection point.
     */
    public static boolean allowAds(boolean original) {
        if (Settings.HIDE_GENERAL_ADS.get()) return false;
        return original;
    }

    /**
     * Hide the view, which shows ads in the homepage.
     *
     * @param view The view, which shows ads.
     */
    public static void hideAdAttributionView(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_GENERAL_ADS, view);
    }

    /**
     * Injection point.
     */
    public static boolean hideAds() {
        return Settings.HIDE_GENERAL_ADS.get();
    }

    /**
     * Injection point.
     */
    public static boolean hideAds(boolean original) {
        return (Settings.HIDE_GENERAL_ADS.get() && blockVideoAdsInRequests()) || original;
    }

    /**
     * Injection point.
     */
    public static String hideAds(String osName) {
        return SpoofOSNamePatch.getOSName(Settings.HIDE_GENERAL_ADS.get());
    }

    /**
     * Injection point.
     *
     * @param elementsList List of components of the end screen container.
     * @param protobufList Component (ProtobufList).
     */
    public static void hideEndScreenStoreBanner(List<Object> elementsList, Object protobufList) {
        if (HIDE_END_SCREEN_STORE_BANNER && protobufList.toString().contains(STORE_BANNER_DOMAIN)) {
            Logger.printDebug(() -> "Hiding store banner");
            return;
        }

        elementsList.add(protobufList);
    }

    /**
     * @return If the Hide ads patch is included, so its settings can be changed.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point.
     */
    public static boolean hideGetPremiumView() {
        return Settings.HIDE_YOUTUBE_PREMIUM_PROMOTIONS.get();
    }

    /**
     * Injection point.
     */
    public static void hideMiniplayerPaidPromotionLabelView(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_PAID_PROMOTION_LABELS, view);
    }

    /**
     * Injection point.
     */
    public static boolean hidePlayerPopupAds(String panelId) {
        return Settings.HIDE_PLAYER_POPUP_ADS.get()
                && Utils.containsAny(panelId, PLAYER_POPUP_AD_PANEL_IDS);
    }

    /**
     * Injection point.
     * <p>
     * The ads of the Shorts feed are placed between the Shorts of every channel,
     * so they are not ads of a whitelisted channel.
     */
    public static String hideShortsAds(String osName) {
        return SpoofOSNamePatch.getOSName(Settings.HIDE_VIDEO_ADS.get());
    }

    /**
     * Injection point.
     */
    public static byte[] hideStatementBanner(byte[] bytes) {
        try {
            String elementText = FeedVideoCardsPatch.getElementText(bytes);
            if (elementText.contains(PREMIUM_BROWSE_ID) && elementText.contains(PROMOTION_IMAGE_PATH)
                    && Settings.HIDE_YOUTUBE_PREMIUM_PROMOTIONS.get()) {
                // The accounts of a newer A/B test of the feed cards get the Premium promotion as a card,
                // with a promotion image instead of the thumbnail of a video.
                ElementModel model = Element.parseFrom(bytes).getType().getComponentType().getModel();
                if (model.hasLockupModel() && model.getLockupModel().getViewModel().getLockupViewModel()
                        .getContentImage().getThumbnailViewModel().getImage()
                        .toString(StandardCharsets.ISO_8859_1).contains(PROMOTION_IMAGE_PATH)) {
                    Logger.printDebug(() -> "Hiding YouTube Premium promotion card");
                    return EMPTY_BYTE_ARRAY;
                }
            }

            if (elementText.contains(STATEMENT_BANNER)) {
                final boolean isDoodle = elementText.contains(YOODLE);

                if (isDoodle) {
                    if (Settings.HIDE_YOUTUBE_DOODLES.get()) {
                        Logger.printDebug(() -> "Hiding YouTube Doodles");
                        return EMPTY_BYTE_ARRAY;
                    }
                } else {
                    if (Settings.HIDE_YOUTUBE_PREMIUM_PROMOTIONS.get()) {
                        Logger.printDebug(() -> "Hiding YouTube Premium promotions");
                        return EMPTY_BYTE_ARRAY;
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideStatementBanner failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     */
    public static boolean hideVideoAds() {
        if (!Settings.HIDE_VIDEO_ADS.get()) {
            return false;
        }

        final boolean whitelisted = ChannelWhitelist.isCurrentChannelWhitelisted(WhitelistType.ADS);
        Logger.printDebug(() -> (whitelisted ? "Allowing" : "Hiding") + " video ads of channel: "
                + VideoInformation.getChannelId());

        return !whitelisted;
    }

    /**
     * Injection point.
     */
    public static String hideVideoAds(String osName) {
        return SpoofOSNamePatch.getOSName(blockVideoAdsInRequests());
    }

    /**
     * A request is built before its channel is known, so it cannot opt out of ads
     * for a single channel. Any whitelisted channel therefore stops the requests
     * from hiding ads, leaving {@link #hideVideoAds()} to block them per channel.
     */
    private static boolean blockVideoAdsInRequests() {
        return Settings.HIDE_VIDEO_ADS.get() && ChannelWhitelist.isEmpty(WhitelistType.ADS);
    }

    /**
     * Injection point.
     */
    public static String overrideGuideOSName(String osName) {
        if (NavigationBarPatch.isPatchIncluded()) {
            return osName;
        }

        return SpoofOSNamePatch.getOSName(false);
    }
}
