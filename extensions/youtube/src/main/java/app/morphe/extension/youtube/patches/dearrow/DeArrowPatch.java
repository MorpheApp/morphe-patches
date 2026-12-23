/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3447
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches.dearrow;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.net.Uri;
import android.util.Base64;
import android.view.View;

import androidx.annotation.Nullable;

import org.chromium.net.UrlRequest;
import org.chromium.net.UrlResponseInfo;
import org.chromium.net.impl.CronetUrlRequest;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.LithoRelayoutPatch;
import app.morphe.extension.shared.requests.NetworkReconnect;
import app.morphe.extension.shared.requests.Requester;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * DeArrow titles and alternative YouTube thumbnails.
 * <p>
 * Titles are replaced by {@link app.morphe.extension.youtube.patches.originaltitles.RestoreOriginalTitlesPatch},
 * which fetches them with {@link DeArrowBrandingRequest}. Titles and thumbnails each have a setting
 * for the player, the search results, and each navigation tab.
 * <p>
 * Can show YouTube provided screen captures of beginning/middle/end of the video.
 * (ie: sd1.jpg, sd2.jpg, sd3.jpg).
 * <p>
 * Or can show crowdsourced thumbnails provided by DeArrow (<a href="http://dearrow.ajay.app">...</a>).
 * The DeArrow thumbnail is fetched with {@link DeArrowBrandingRequest}, and the original thumbnail is
 * used if the video has no crowdsourced thumbnail. The thumbnail cache API is not used without
 * a crowdsourced thumbnail, as it can return a random video frame that was cached for other clients.
 * <p>
 * Or can use DeArrow and fall back to screen captures if DeArrow is not available.
 * Any thumbnail the DeArrow thumbnail cache API provides is used, without waiting for the branding.
 * <p>
 * The thumbnail cache redirects to the fallback thumbnail if it has no thumbnail. If it cannot redirect,
 * then DeArrow is not used for the video for a while, and the Litho views are mounted again
 * to load the fallback thumbnail.
 * <p>
 * Still captures are used without first verifying if the image exists, so the UI loading time
 * is the same as using original thumbnails. Still captures are not available for live streams,
 * unreleased, and occasionally very old videos. If a still capture fails to load, then the quality
 * is remembered as not available and the Litho views are mounted again, which loads the thumbnail
 * again with a lower quality still capture or the original thumbnail.
 * DeArrow thumbnails that fail to load are also loaded again with the original thumbnail.
 */
@SuppressWarnings("unused")
public final class DeArrowPatch {

    // These must be class declarations if declared here,
    // otherwise the app will not load due to cyclic initialization errors.
    public static final class DeArrowTitlesAvailability implements Setting.Availability {
        public static boolean usingDeArrowTitlesAnywhere() {
            return Settings.DEARROW_TITLES_HOME.get()
                    || Settings.DEARROW_TITLES_SUBSCRIPTIONS.get()
                    || Settings.DEARROW_TITLES_LIBRARY.get()
                    || Settings.DEARROW_TITLES_PLAYER.get()
                    || Settings.DEARROW_TITLES_SEARCH.get();
        }

        public static boolean usingDeArrowTitlesEverywhere() {
            return Settings.DEARROW_TITLES_HOME.get()
                    && Settings.DEARROW_TITLES_SUBSCRIPTIONS.get()
                    && Settings.DEARROW_TITLES_LIBRARY.get()
                    && Settings.DEARROW_TITLES_PLAYER.get()
                    && Settings.DEARROW_TITLES_SEARCH.get();
        }

        /**
         * Built when called, as the settings are not yet initialized when this class is initialized.
         */
        static List<Setting<?>> titleSettings() {
            return List.of(
                    Settings.DEARROW_TITLES_HOME,
                    Settings.DEARROW_TITLES_SUBSCRIPTIONS,
                    Settings.DEARROW_TITLES_LIBRARY,
                    Settings.DEARROW_TITLES_PLAYER,
                    Settings.DEARROW_TITLES_SEARCH
            );
        }

        @Override
        public boolean isAvailable() {
            return usingDeArrowTitlesAnywhere();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return titleSettings();
        }
    }

    public static final class DeArrowThumbnailsAvailability implements Setting.Availability {
        public static boolean usingDeArrowThumbnailsAnywhere() {
            return Settings.DEARROW_THUMBNAIL_HOME.get().useDeArrow
                    || Settings.DEARROW_THUMBNAIL_SUBSCRIPTIONS.get().useDeArrow
                    || Settings.DEARROW_THUMBNAIL_LIBRARY.get().useDeArrow
                    || Settings.DEARROW_THUMBNAIL_PLAYER.get().useDeArrow
                    || Settings.DEARROW_THUMBNAIL_SEARCH.get().useDeArrow;
        }

        /**
         * Built when called, as the settings are not yet initialized when this class is initialized.
         */
        static List<Setting<?>> thumbnailSettings() {
            return List.of(
                    Settings.DEARROW_THUMBNAIL_HOME,
                    Settings.DEARROW_THUMBNAIL_SUBSCRIPTIONS,
                    Settings.DEARROW_THUMBNAIL_LIBRARY,
                    Settings.DEARROW_THUMBNAIL_PLAYER,
                    Settings.DEARROW_THUMBNAIL_SEARCH
            );
        }

        @Override
        public boolean isAvailable() {
            return usingDeArrowThumbnailsAnywhere();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return thumbnailSettings();
        }
    }

    /**
     * Available if DeArrow is used for titles or thumbnails.
     */
    public static final class DeArrowAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return DeArrowTitlesAvailability.usingDeArrowTitlesAnywhere()
                    || DeArrowThumbnailsAvailability.usingDeArrowThumbnailsAnywhere();
        }

        /**
         * Built when called, as the settings are not yet initialized when this class is initialized.
         */
        static List<Setting<?>> deArrowSettings() {
            List<Setting<?>> settings = new ArrayList<>(DeArrowTitlesAvailability.titleSettings());
            settings.addAll(DeArrowThumbnailsAvailability.thumbnailSettings());
            return settings;
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return deArrowSettings();
        }
    }

    /**
     * Available if the DeArrow icon can be shown before the titles: if DeArrow titles are used,
     * or if thumbnails are replaced with DeArrow thumbnails or still captures and the original titles
     * are restored, as the icon is shown only where titles are replaced.
     */
    public static final class DeArrowTitleIconAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return DeArrowTitlesAvailability.usingDeArrowTitlesAnywhere()
                    || (replacesThumbnailsAnywhere() && Settings.RESTORE_ORIGINAL_TITLES.get());
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            List<Setting<?>> settings = DeArrowAvailability.deArrowSettings();
            settings.add(Settings.RESTORE_ORIGINAL_TITLES);
            return settings;
        }
    }

    /**
     * Available if titles that are not DeArrow titles are replaced: in the navigations
     * with DeArrow titles, or everywhere if the original titles are restored.
     */
    public static final class DeArrowTitleCleanupAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return DeArrowTitlesAvailability.usingDeArrowTitlesAnywhere() || Settings.RESTORE_ORIGINAL_TITLES.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            List<Setting<?>> settings = new ArrayList<>(DeArrowTitlesAvailability.titleSettings());
            settings.add(Settings.RESTORE_ORIGINAL_TITLES);
            return settings;
        }
    }

    /**
     * Available if the thumbnails of any navigation are replaced, with DeArrow thumbnails or still captures.
     */
    public static final class ReplacedThumbnailsAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return replacesThumbnailsAnywhere();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return DeArrowThumbnailsAvailability.thumbnailSettings();
        }
    }

    public static final class StillImagesAvailability implements Setting.Availability {
        public static boolean usingStillImagesAnywhere() {
            return Settings.DEARROW_THUMBNAIL_HOME.get().useStillImages
                    || Settings.DEARROW_THUMBNAIL_SUBSCRIPTIONS.get().useStillImages
                    || Settings.DEARROW_THUMBNAIL_LIBRARY.get().useStillImages
                    || Settings.DEARROW_THUMBNAIL_PLAYER.get().useStillImages
                    || Settings.DEARROW_THUMBNAIL_SEARCH.get().useStillImages;
        }

        @Override
        public boolean isAvailable() {
            return usingStillImagesAnywhere();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return DeArrowThumbnailsAvailability.thumbnailSettings();
        }
    }

    /**
     * Interface added to the Glide view target class during patching.
     */
    public interface ImageTargetInterface {
        /**
         * Loads the image again with the request of the target, such as after it failed to load.
         * Must be called on the main thread.
         *
         * @return If the target has a request, which is loaded again.
         */
        boolean patch_restartRequest();
    }

    /**
     * Thumbnail loaded into a view, and the Glide target that loads it.
     *
     * @param target The target, or a cleared reference if the target is not a view target.
     */
    private record ThumbnailLoad(String videoId, WeakReference<ImageTargetInterface> target) {
    }

    /**
     * Interface added to the RenderNext image paint unit class during patching, from 21.12.
     */
    public interface ImagePaintUnitInterface {
        /**
         * Loads the image source of the paint unit again, which it does not do otherwise
         * for a source that it loaded. Does nothing if the paint unit has no image or no source.
         * Must be called on the main thread.
         */
        void patch_loadImageAgain(Context context);
    }

    /**
     * Interface added to the Glide target class of the RenderNext image paint units during patching, from 21.12.
     */
    public interface ImagePaintUnitTargetInterface {
        /**
         * @return The paint unit that the target loads the image of.
         */
        @Nullable
        ImagePaintUnitInterface patch_getPaintUnit();
    }

    public enum ThumbnailOption {
        ORIGINAL(false, false),
        DEARROW(true, false),
        DEARROW_STILL_IMAGES(true, true),
        STILL_IMAGES(false, true);

        final boolean useDeArrow;
        final boolean useStillImages;

        ThumbnailOption(boolean useDeArrow, boolean useStillImages) {
            this.useDeArrow = useDeArrow;
            this.useStillImages = useStillImages;
        }
    }

    public enum DeArrowIconOption {
        NONE(false, false),
        TITLES(true, false),
        THUMBNAILS(false, true),
        TITLES_AND_THUMBNAILS(true, true);

        /**
         * If the icon is shown before DeArrow titles.
         */
        public final boolean showForTitles;
        /**
         * If the icon is shown before the titles of videos with replaced thumbnails.
         */
        public final boolean showForThumbnails;

        DeArrowIconOption(boolean showForTitles, boolean showForThumbnails) {
            this.showForTitles = showForTitles;
            this.showForThumbnails = showForThumbnails;
        }
    }

    public enum ThumbnailStillTime {
        BEGINNING(1),
        MIDDLE(2),
        END(3);

        /**
         * The url alt image number. Such as the 2 in 'hq720_2.jpg'
         */
        final int altImageNumber;

        ThumbnailStillTime(int altImageNumber) {
            this.altImageNumber = altImageNumber;
        }
    }

    private static final Uri dearrowAPIURI;

    /**
     * The scheme and host of {@link #dearrowAPIURI}.
     */
    private static final String deArrowAPIURLPrefix;

    /**
     * How long to temporarily turn off DeArrow if it fails for any reason.
     */
    private static final long DEARROW_FAILURE_API_BACKOFF_MILLISECONDS = 5 * 60 * 1000; // 5 Minutes.

    /**
     * How long to wait for the DeArrow branding before using the original thumbnail.
     */
    static final long DEARROW_BRANDING_TIMEOUT_MILLISECONDS = 2 * 1000;

    /**
     * How long until a crowdsourced thumbnail the thumbnail cache did not provide is tried again.
     */
    private static final long DEARROW_THUMBNAIL_RETRY_MILLISECONDS = 5 * 60 * 1000; // 5 Minutes.

    /**
     * Video id -> system time when the crowdsourced thumbnail the thumbnail cache did not provide
     * can be tried again.
     */
    private static final Map<String, Long> unavailableThumbnailRetryTimes =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Added to the image model of the original thumbnail of a video whose DeArrow icon was tapped,
     * so the image cache does not show the replaced thumbnail cached for the same URL.
     * The image URL hook removes it, so the thumbnail is fetched and cached on disk by its URL.
     */
    private static final String ORIGINAL_THUMBNAIL_MARKER = "#morphe_original_thumbnail";

    /**
     * If non-zero, then the system time of when DeArrow API calls can resume.
     */
    private static volatile long timeToResumeDeArrowAPICalls;

    /**
     * Loads again the thumbnails that failed to load while the device was offline.
     */
    private static final Runnable REMOUNT_LIST_VIEWS = LithoRelayoutPatch::remountListViews;

    /**
     * View that loads a video thumbnail -> thumbnail loaded into the view, so a thumbnail that is loaded again
     * loads again only the views that show it. A view reused for another image is updated when the image
     * starts loading. Accessed on the main thread and the network threads.
     */
    private static final Map<View, ThumbnailLoad> thumbnailViewLoads =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Video ids of thumbnails that were loaded without a view, such as by a view whose image target
     * is not known. The views that show them are not known, so all the shown views are mounted again.
     */
    private static final Set<String> untrackedThumbnailVideoIds = Collections.synchronizedSet(
            Collections.newSetFromMap(Utils.createSizeRestrictedMap(100)));

    /**
     * RenderNext image paint unit that loads a video thumbnail -> video id of the thumbnail. A paint unit
     * that loads another image is updated when the image starts loading. Accessed on the main thread
     * and the image loading threads.
     */
    private static final Map<ImagePaintUnitInterface, String> paintUnitThumbnailLoads =
            Collections.synchronizedMap(new WeakHashMap<>());

    static {
        dearrowAPIURI = validateSettings();
        final int port = dearrowAPIURI.getPort();
        String portString = port == -1 ? "" : (":" + port);
        deArrowAPIURLPrefix = dearrowAPIURI.getScheme() + "://" + dearrowAPIURI.getHost() + portString + "/";
        Logger.printDebug(() -> "Using DeArrow API address: " + deArrowAPIURLPrefix);
    }

    /**
     * Fix any bad imported data.
     */
    private static Uri validateSettings() {
        Uri apiURI = Uri.parse(Settings.DEARROW_API_URL.get());
        // Cannot use unsecured 'http', otherwise the connections fail to start and no callbacks hooks are made.
        String scheme = apiURI.getScheme();
        if (scheme == null || scheme.equals("http") || apiURI.getHost() == null) {
            Utils.showSnackbarLong("Invalid DeArrow API URL. Using default");
            Settings.DEARROW_API_URL.resetToDefault();
            return validateSettings();
        }
        return apiURI;
    }

    /**
     * @return The value of the setting of the current navigation: the player, the search results,
     *         or the selected navigation tab.
     */
    private static <T> T settingForCurrentNavigation(Setting<T> player, Setting<T> search, Setting<T> home,
                                                     Setting<T> subscriptions, Setting<T> library) {
        // Must check player type first, as search bar can be active behind the player.
        if (PlayerType.getCurrent().isMaximizedOrFullscreen()) {
            return player.get();
        }

        // Must check second, as search can be from any tab.
        if (NavigationBar.isSearchBarActive()) {
            return search.get();
        }

        // Avoid checking which navigation button is selected, if all other settings are the same.
        T homeValue = home.get();
        T subscriptionsValue = subscriptions.get();
        T libraryValue = library.get();
        if (homeValue.equals(subscriptionsValue) && homeValue.equals(libraryValue)) {
            return homeValue; // All are the same value.
        }

        NavigationBar.NavigationButton selectedNavButton = NavigationBar.NavigationButton.getSelectedNavigationButton();
        if (selectedNavButton == null) {
            // Unknown tab, treat as the home tab;
            return homeValue;
        }

        return switch (selectedNavButton) {
            case SUBSCRIPTIONS, NOTIFICATIONS -> subscriptionsValue;
            case LIBRARY -> libraryValue;
            // Home or explore tab.
            default -> homeValue;
        };
    }

    private static ThumbnailOption thumbnailOptionForCurrentNavigation() {
        return settingForCurrentNavigation(
                Settings.DEARROW_THUMBNAIL_PLAYER,
                Settings.DEARROW_THUMBNAIL_SEARCH,
                Settings.DEARROW_THUMBNAIL_HOME,
                Settings.DEARROW_THUMBNAIL_SUBSCRIPTIONS,
                Settings.DEARROW_THUMBNAIL_LIBRARY
        );
    }

    /**
     * Can be called on any thread.
     *
     * @return If DeArrow titles are shown for the current navigation.
     */
    public static boolean useDeArrowTitlesForCurrentNavigation() {
        return settingForCurrentNavigation(
                Settings.DEARROW_TITLES_PLAYER,
                Settings.DEARROW_TITLES_SEARCH,
                Settings.DEARROW_TITLES_HOME,
                Settings.DEARROW_TITLES_SUBSCRIPTIONS,
                Settings.DEARROW_TITLES_LIBRARY
        );
    }

    private static boolean showsDeArrowThumbnail(ThumbnailOption option, String videoId) {
        return option.useDeArrow && canUseDeArrowAPI()
                && !isThumbnailUnavailable(videoId) && DeArrowBrandingRequest.hasThumbnailIfFetched(videoId);
    }

    /**
     * Does not start fetching the branding. Can be called on any thread.
     *
     * @return If the thumbnail of the video is replaced for the current navigation, with its DeArrow thumbnail
     *         or a still capture. Without a DeArrow thumbnail or still captures, the original thumbnail is used.
     */
    static boolean replacesThumbnailForCurrentNavigation(String videoId) {
        ThumbnailOption option = thumbnailOptionForCurrentNavigation();
        return (option.useStillImages && isStillCaptureAvailable(videoId)) || showsDeArrowThumbnail(option, videoId);
    }

    /**
     * @return If a still capture of the video is shown instead of the original thumbnail,
     *         which is not known until a still capture fails to load.
     */
    private static boolean isStillCaptureAvailable(String videoId) {
        UnavailableQualities unavailable = UnavailableQualities.unavailableVideoIdLookup.get(videoId);
        // The highest quality, which falls back to a lower quality if available.
        return unavailable == null
                || unavailable.getAvailableQuality(videoId, ThumbnailQuality.MAXRESDEFAULT) != null;
    }

    /**
     * Build the alternative thumbnail URL using YouTube provided still video captures.
     *
     * @param decodedURL Decoded original thumbnail request url.
     * @return The alternative thumbnail URL, or if not available NULL.
     */
    @Nullable
    private static String buildYouTubeVideoStillURL(DecodedThumbnailURL decodedURL,
                                                    ThumbnailQuality qualityToUse) {
        // The quality if it has not failed to load, a lower quality,
        // or null if the original thumbnail must be used.
        UnavailableQualities unavailable = UnavailableQualities.unavailableVideoIdLookup.get(decodedURL.videoId);
        ThumbnailQuality quality = unavailable == null
                ? qualityToUse // Unknown if it exists. Use the URL anyway and update afterward if loading fails.
                : unavailable.getAvailableQuality(decodedURL.videoId, qualityToUse);
        if (quality == null) {
            return null;
        }

        return decodedURL.createStillsURL(quality);
    }

    /**
     * The time is not sent as the official time, since the thumbnail cache then uses it
     * for requests of the video without a time, and the thumbnail may not be the best one.
     *
     * @param thumbnailTime Time in seconds of a submitted thumbnail.
     * @return URL of the image of the thumbnail in the thumbnail cache, which generates it
     *         if needed. There is no image if it could not be generated in time.
     */
    static String getSubmittedThumbnailURL(String videoId, double thumbnailTime) {
        return dearrowAPIURI
                .buildUpon()
                .appendQueryParameter("videoID", videoId)
                .appendQueryParameter("time", String.valueOf(thumbnailTime))
                .appendQueryParameter("generateNow", "true")
                .build()
                .toString();
    }

    /**
     * Build the alternative thumbnail URL using DeArrow thumbnail cache.
     *
     * @param videoId ID of the video to get a thumbnail of.  Can be any video (regular or Short).
     * @param thumbnailTime Time in seconds of the video frame of the crowdsourced thumbnail,
     *                      or null to use any thumbnail the thumbnail cache has for the video.
     * @param fallbackURL URL the thumbnail cache redirects to if it has no thumbnail.
     *                    The thumbnail cache only redirects to URLs of the primary thumbnail domain.
     * @return The alternative thumbnail URL, without tracking parameters.
     */
    private static String buildDeArrowThumbnailURL(String videoId, @Nullable Double thumbnailTime,
                                                   String fallbackURL) {
        // Build thumbnail request URL.
        // See https://github.com/ajayyy/DeArrowThumbnailCache/blob/d5e9ae6844e214aeedfbb2ae8d563942f72dc0a1/app.py#L38
        Uri.Builder builder = dearrowAPIURI
                .buildUpon()
                .appendQueryParameter("videoID", videoId);
        if (thumbnailTime != null) {
            // The time of the crowdsourced thumbnail, which the thumbnail cache also uses
            // for requests without a time.
            builder.appendQueryParameter("time", String.valueOf(thumbnailTime))
                    .appendQueryParameter("officialTime", "true");
        }
        return builder
                .appendQueryParameter("redirectUrl", fallbackURL)
                .build()
                .toString();
    }

    /**
     * @return If the thumbnail cache recently did not provide the crowdsourced thumbnail of the video.
     */
    private static boolean isThumbnailUnavailable(String videoId) {
        Long retryTime = unavailableThumbnailRetryTimes.get(videoId);
        if (retryTime == null) {
            return false;
        }
        if (retryTime < System.currentTimeMillis()) {
            unavailableThumbnailRetryTimes.remove(videoId);
            return false;
        }
        return true;
    }

    /**
     * The thumbnail cache did not provide the crowdsourced thumbnail, such as a thumbnail
     * that failed to generate or is not generated yet.
     *
     * @param url DeArrow thumbnail URL.
     * @return The video id of the thumbnail, or null if the URL has none.
     */
    @Nullable
    private static String setThumbnailUnavailable(String url) {
        String videoId = Uri.parse(url).getQueryParameter("videoID");
        if (videoId == null) {
            return null;
        }
        Logger.printDebug(() -> "DeArrow thumbnail not available for video: " + videoId);
        unavailableThumbnailRetryTimes.put(videoId,
                System.currentTimeMillis() + DEARROW_THUMBNAIL_RETRY_MILLISECONDS);
        return videoId;
    }

    /**
     * Loads again the thumbnail of the video. With the same image model, such as with another URL
     * for a thumbnail that failed to load, only the image requests of the views that show it are loaded again.
     * Otherwise, the Litho views that show it are mounted again, which load it with the current image model.
     * A view that shows it later loads it with the current settings, and is not loaded again.
     * Can be called on any thread.
     *
     * @param imageModelChanged If the image model of the thumbnail changed,
     *                          such as after the DeArrow icon of the video was tapped.
     */
    static void loadThumbnailAgain(String videoId, boolean imageModelChanged) {
        // A paint unit does not load again its image source when its Litho view is mounted again.
        List<ImagePaintUnitInterface> paintUnits = new ArrayList<>();
        synchronized (paintUnitThumbnailLoads) {
            for (Map.Entry<ImagePaintUnitInterface, String> entry : paintUnitThumbnailLoads.entrySet()) {
                if (videoId.equals(entry.getValue())) {
                    paintUnits.add(entry.getKey());
                }
            }
        }
        if (!paintUnits.isEmpty()) {
            Utils.runOnMainThread(() -> {
                Context context = Utils.getContext();
                for (ImagePaintUnitInterface paintUnit : paintUnits) {
                    // A paint unit that loaded another image meanwhile is not loaded again.
                    if (videoId.equals(paintUnitThumbnailLoads.get(paintUnit))) {
                        paintUnit.patch_loadImageAgain(context);
                    }
                }
            });
        }
        if (untrackedThumbnailVideoIds.contains(videoId)) {
            // The thumbnail can be shown by a view that is not known.
            LithoRelayoutPatch.remountListViews();
            return;
        }
        Map<View, ThumbnailLoad> loads = new HashMap<>();
        synchronized (thumbnailViewLoads) {
            for (Map.Entry<View, ThumbnailLoad> entry : thumbnailViewLoads.entrySet()) {
                if (videoId.equals(entry.getValue().videoId())) {
                    loads.put(entry.getKey(), entry.getValue());
                }
            }
        }
        if (imageModelChanged) {
            LithoRelayoutPatch.remountListViews(loads.keySet());
        } else if (!loads.isEmpty()) {
            Utils.runOnMainThread(() -> restartThumbnailRequests(loads));
        }
    }

    /**
     * Loads again the thumbnails of the views that still load them, with the image requests of the views.
     * The Litho views of the views without a request are mounted again instead. Must be called on the main thread.
     */
    private static void restartThumbnailRequests(Map<View, ThumbnailLoad> loads) {
        try {
            List<View> remountViews = new ArrayList<>();
            for (Map.Entry<View, ThumbnailLoad> entry : loads.entrySet()) {
                View view = entry.getKey();
                ThumbnailLoad load = entry.getValue();
                // A view that is no longer shown loads its thumbnail again when it's bound again,
                // and a view reused meanwhile loads another image.
                if (!LithoRelayoutPatch.isShownOrInBackground(view) || thumbnailViewLoads.get(view) != load) {
                    continue;
                }
                ImageTargetInterface target = load.target().get();
                if (target == null || !target.patch_restartRequest()) {
                    remountViews.add(view);
                }
            }
            LithoRelayoutPatch.remountListViews(remountViews);
        } catch (Exception ex) {
            Logger.printException(() -> "restartThumbnailRequests failure", ex);
        }
    }

    /**
     * @return If the thumbnails of any navigation are replaced, with DeArrow thumbnails or still captures.
     */
    static boolean replacesThumbnailsAnywhere() {
        return Settings.DEARROW_THUMBNAIL_HOME.get() != ThumbnailOption.ORIGINAL
                || Settings.DEARROW_THUMBNAIL_SUBSCRIPTIONS.get() != ThumbnailOption.ORIGINAL
                || Settings.DEARROW_THUMBNAIL_LIBRARY.get() != ThumbnailOption.ORIGINAL
                || Settings.DEARROW_THUMBNAIL_PLAYER.get() != ThumbnailOption.ORIGINAL
                || Settings.DEARROW_THUMBNAIL_SEARCH.get() != ThumbnailOption.ORIGINAL;
    }

    private static boolean urlIsDeArrow(String imageURL) {
        return imageURL.startsWith(deArrowAPIURLPrefix);
    }

    /**
     * @return If this client has not recently experienced any DeArrow API errors.
     */
    static boolean canUseDeArrowAPI() {
        if (timeToResumeDeArrowAPICalls == 0) {
            return true;
        }
        if (timeToResumeDeArrowAPICalls < System.currentTimeMillis()) {
            Logger.printDebug(() -> "Resuming DeArrow API calls");
            timeToResumeDeArrowAPICalls = 0;
            return true;
        }
        return false;
    }

    /**
     * Turns off DeArrow titles and thumbnails for a while, unless the request failed because the device is offline.
     */
    static void handleDeArrowError(String url, int statusCode) {
        if (statusCode == 0 && NetworkReconnect.runWhenOnline(REMOUNT_LIST_VIEWS)) {
            // Not an error of DeArrow, so DeArrow is used again as soon as the device is online.
            Logger.printDebug(() -> "DeArrow request failed while offline.  URL: " + url);
            return;
        }
        Logger.printDebug(() -> "Encountered DeArrow error.  URL: " + url);
        final long now = System.currentTimeMillis();
        if (timeToResumeDeArrowAPICalls < now) {
            timeToResumeDeArrowAPICalls = now + DEARROW_FAILURE_API_BACKOFF_MILLISECONDS;
            if (Settings.DEARROW_CONNECTION_TOAST.get()) {
                String toastMessage = (statusCode != 0)
                        ? str("morphe_dearrow_error", statusCode)
                        : str("morphe_dearrow_error_generic");
                Utils.showSnackbarLong(toastMessage);
            }
            // Load the DeArrow thumbnails again, which now use the fallback thumbnails.
            LithoRelayoutPatch.remountListViews();
        }
    }

    /**
     * @return If the titles that are not DeArrow titles are cleaned up with {@link TitleCleanup}.
     */
    public static boolean cleansUpTitles() {
        return isPatchIncluded() && Settings.DEARROW_CLEAN_UP_TITLES.get();
    }

    /**
     * Changed during patching, so other patches only use DeArrow if this patch is included.
     */
    @SuppressWarnings("SameReturnValue")
    private static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    /**
     * Injection point. Called off the main thread and by multiple threads at the same time.
     *
     * @param originalURL Image URL for all URL images loaded, including video thumbnails.
     */
    public static String overrideImageURL(String originalURL) {
        if (originalURL.endsWith(ORIGINAL_THUMBNAIL_MARKER)) {
            // The original thumbnail of a video whose DeArrow icon was tapped.
            return originalURL.substring(0, originalURL.length() - ORIGINAL_THUMBNAIL_MARKER.length());
        }
        return replaceImageURL(originalURL, thumbnailOptionForCurrentNavigation());
    }

    /**
     * Injection point. Called when an image starts loading, before it's fetched.
     *
     * @param view   View that the image is loaded into, or null if the image is not loaded into a view.
     * @param target Glide target that loads the image.
     * @param model  Image model, such as the URL of the image.
     */
    public static void onImageLoadStarted(@Nullable View view, Object target, @Nullable Object model) {
        try {
            if (!replacesThumbnailsAnywhere()) {
                return;
            }
            String url = model instanceof String || model instanceof Uri ? model.toString() : null;
            DecodedThumbnailURL decodedURL = url == null ? null : DecodedThumbnailURL.decodeImageURL(url);
            ImagePaintUnitInterface paintUnit = view == null
                    && target instanceof ImagePaintUnitTargetInterface paintUnitTarget
                    ? paintUnitTarget.patch_getPaintUnit()
                    : null;
            if (paintUnit != null) {
                if (decodedURL == null) {
                    paintUnitThumbnailLoads.remove(paintUnit);
                } else {
                    paintUnitThumbnailLoads.put(paintUnit, decodedURL.videoId);
                }
            } else if (view == null) {
                if (decodedURL != null) {
                    untrackedThumbnailVideoIds.add(decodedURL.videoId);
                }
            } else if (decodedURL == null) {
                thumbnailViewLoads.remove(view);
            } else {
                thumbnailViewLoads.put(view, new ThumbnailLoad(decodedURL.videoId, new WeakReference<>(
                        target instanceof ImageTargetInterface imageTarget ? imageTarget : null)));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onImageLoadStarted failure", ex);
        }
    }

    /**
     * Injection point. Called when an image is loaded, with its image model, such as the URL of the image.
     * <p>
     * Images are cached by the image model, which is the URL before it's replaced. The original thumbnail of
     * a video whose DeArrow icon was tapped is loaded with a marked URL instead, so it's not the replaced
     * thumbnail cached for the URL, and the replaced thumbnail is shown again from the cache when tapped again.
     */
    public static Object getImageModel(Object model) {
        try {
            if (!DeArrowTitleIcon.isAnyOriginalBrandingSelected()) {
                return model;
            }
            if (model instanceof String url) {
                return isSelectedOriginalThumbnail(url) ? url + ORIGINAL_THUMBNAIL_MARKER : model;
            }
            if (model instanceof Uri uri) {
                String url = uri.toString();
                return isSelectedOriginalThumbnail(url) ? Uri.parse(url + ORIGINAL_THUMBNAIL_MARKER) : model;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getImageModel failure", ex);
        }
        return model;
    }

    /**
     * @return If the URL is of a thumbnail replaced for the current navigation,
     *         of a video whose DeArrow icon was tapped to show the original thumbnail.
     *         A thumbnail that is not replaced keeps its image model, so it's not loaded again.
     */
    private static boolean isSelectedOriginalThumbnail(String url) {
        if (url.endsWith(ORIGINAL_THUMBNAIL_MARKER)) {
            return false;
        }
        DecodedThumbnailURL decodedURL = DecodedThumbnailURL.decodeImageURL(url);
        return decodedURL != null && DeArrowTitleIcon.isOriginalBrandingSelected(decodedURL.videoId)
                && replacesThumbnailForCurrentNavigation(decodedURL.videoId);
    }

    /**
     * For the thumbnail of a search result that is not loaded by the app, such as a result shown by
     * another patch. The thumbnail is not loaded again with the fallback thumbnail if it fails to load.
     * Can wait for the DeArrow branding, so it must be called off the main thread.
     *
     * @return The thumbnail URL for the search results setting, or the original URL if not replaced
     *         or if this patch is not included.
     */
    public static String getSearchResultThumbnailURL(String originalURL) {
        if (!isPatchIncluded()) {
            return originalURL;
        }
        return replaceImageURL(originalURL, Settings.DEARROW_THUMBNAIL_SEARCH.get());
    }

    private static String replaceImageURL(String originalURL, ThumbnailOption option) {
        try {
            if (option == ThumbnailOption.ORIGINAL) {
                return originalURL;
            }

            var decodedURL = DecodedThumbnailURL.decodeImageURL(originalURL);
            if (decodedURL == null) {
                return originalURL; // Not a thumbnail.
            }
            if (DeArrowTitleIcon.isOriginalBrandingSelected(decodedURL.videoId)) {
                return originalURL; // The DeArrow icon of the video was tapped to show the original thumbnail.
            }

            Logger.printDebug(() -> "Original URL: " + decodedURL.sanitizedURL);

            ThumbnailQuality qualityToUse = ThumbnailQuality.getQualityToUse(decodedURL.imageQuality);
            if (qualityToUse == null) {
                // Thumbnail is a Short or a Storyboard image used for seekbar thumbnails (must not replace these).
                return originalURL;
            }
            if (!Settings.DEARROW_UNBLUR_THUMBNAILS.get() && decodedURL.isBlurred()) {
                // YouTube blurs the thumbnail as sensitive content. The replacement would not be blurred.
                return originalURL;
            }

            String sanitizedReplacementURL;
            final boolean includeTracking;
            if (option.useDeArrow && canUseDeArrowAPI() && !isThumbnailUnavailable(decodedURL.videoId)) {
                includeTracking = false; // Do not include view tracking parameters with API call.
                if (option.useStillImages) {
                    // Any thumbnail of the thumbnail cache is used, and the still capture otherwise.
                    String stillURL = buildYouTubeVideoStillURL(decodedURL, qualityToUse);
                    sanitizedReplacementURL = buildDeArrowThumbnailURL(decodedURL.videoId, null,
                            stillURL != null ? stillURL : decodedURL.sanitizedURL);
                } else {
                    // Without a time, the thumbnail cache can return a random video frame.
                    Double thumbnailTime = DeArrowBrandingRequest.fetchThumbnailTime(
                            decodedURL.videoId, DEARROW_BRANDING_TIMEOUT_MILLISECONDS);
                    if (thumbnailTime == null) {
                        return originalURL; // No crowdsourced thumbnail.
                    }
                    sanitizedReplacementURL = buildDeArrowThumbnailURL(decodedURL.videoId, thumbnailTime,
                            decodedURL.sanitizedURL);
                }
            } else if (option.useStillImages) {
                includeTracking = true; // Include view tracking parameters if present.
                sanitizedReplacementURL = buildYouTubeVideoStillURL(decodedURL, qualityToUse);
                if (sanitizedReplacementURL == null) {
                    return originalURL; // Still capture is not available.  Return the untouched original url.
                }
            } else {
                return originalURL; // DeArrow is not available and video stills are not enabled.
            }

            // Do not log any tracking parameters.
            Logger.printDebug(() -> "Replacement URL: " + sanitizedReplacementURL);

            return includeTracking
                    ? sanitizedReplacementURL + decodedURL.viewTrackingParameters
                    : sanitizedReplacementURL;
        } catch (Exception ex) {
            Logger.printException(() -> "replaceImageURL failure", ex);
            return originalURL;
        }
    }

    /**
     * Injection point.
     * <p>
     * Cronet considers all completed connections as a success, even if the response is 404 or 5xx.
     */
    public static void handleCronetSuccess(UrlRequest request, UrlResponseInfo responseInfo) {
        try {
            final int statusCode = responseInfo.getHttpStatusCode();
            if (statusCode == Requester.HTTP_STATUS_CODE_SUCCESS) {
                return;
            }

            String url = responseInfo.getUrl();

            if (urlIsDeArrow(url)) {
                Logger.printDebug(() -> "handleCronetSuccess, statusCode: " + statusCode);
                if (statusCode == 304) {
                    // https://developer.mozilla.org/en-US/docs/Web/HTTP/Status/304
                    return; // Normal response.
                }
                if (statusCode == 204) {
                    // The thumbnail cache has no thumbnail, and does not redirect to fallback urls
                    // that are not of the primary thumbnail domain. Load the original thumbnail instead.
                    String videoId = setThumbnailUnavailable(url);
                    if (videoId != null) {
                        loadThumbnailAgain(videoId, false);
                    }
                    return;
                }
                handleDeArrowError(url, statusCode);
                return;
            }

            if (statusCode == 404) {
                // The still capture is not available. The video is:
                // - live stream
                // - upcoming unreleased video
                // - very old
                // - very low view count
                // - does not have the higher quality still capture
                // Take note of this, and load the image again with a lower quality or the original thumbnail.
                DecodedThumbnailURL decodedURL = DecodedThumbnailURL.decodeImageURL(url);
                if (decodedURL == null) {
                    return; // Not a thumbnail.
                }

                Logger.printDebug(() -> "handleCronetSuccess, image not available: " + decodedURL.sanitizedURL);

                ThumbnailQuality quality = ThumbnailQuality.altNameToEnum.get(decodedURL.imageQuality);
                if (quality == null) {
                    // Video is a short or a seekbar thumbnail, but somehow did not load.  Should not happen.
                    Logger.printDebug(() -> "Failed to recognize image quality of URL: " + decodedURL.sanitizedURL);
                    return;
                }

                UnavailableQualities.unavailableVideoIdLookup.computeIfAbsent(
                        decodedURL.videoId, key -> new UnavailableQualities()
                ).setNotAvailable(decodedURL.videoId, quality);
                loadThumbnailAgain(decodedURL.videoId, false);
                if (!isStillCaptureAvailable(decodedURL.videoId)) {
                    // The original thumbnail is shown, so the DeArrow icon of the still capture is removed.
                    LithoRelayoutPatch.relayoutOutdatedTexts();
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Callback success error", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * To test failure cases, try changing the API URL to each of:
     * - A non-existent domain.
     * - A url path of something incorrect (ie: /v1/nonExistentEndPoint).
     * <p>
     * Cronet uses a very long timeout (several minutes), so if the API never responds
     * this hook can take a while to be called. But this does not appear to be a problem,
     * as the DeArrow API has not been observed to 'go silent' Instead if there's a problem
     * it returns an error code status response, which is handled in this patch.
     */
    public static void handleCronetFailure(UrlRequest request,
                                           @Nullable UrlResponseInfo responseInfo,
                                           IOException exception) {
        try {
            String url = ((CronetUrlRequest) request).getHookedUrl();
            if (urlIsDeArrow(url)) {
                Logger.printDebug(() -> "handleCronetFailure, exception: " + exception);
                final int statusCode = (responseInfo != null)
                        ? responseInfo.getHttpStatusCode()
                        : 0;
                handleDeArrowError(url, statusCode);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Callback failure error", ex);
        }
    }

    private enum ThumbnailQuality {
        // In order of lowest to highest resolution.
        DEFAULT("default", ""), // effective alt name is 1.jpg, 2.jpg, 3.jpg
        MQDEFAULT("mqdefault", "mq"),
        HQDEFAULT("hqdefault", "hq"),
        SDDEFAULT("sddefault", "sd"),
        HQ720("hq720", "hq720_"),
        MAXRESDEFAULT("maxresdefault", "maxres");

        /**
         * Lookup map of original name to enum.
         */
        private static final Map<String, ThumbnailQuality> originalNameToEnum = new HashMap<>();

        /**
         * Lookup map of alt name to enum.  ie: "hq720_1" to {@link #HQ720}.
         */
        private static final Map<String, ThumbnailQuality> altNameToEnum = new HashMap<>();

        static {
            for (ThumbnailQuality quality : values()) {
                originalNameToEnum.put(quality.originalName, quality);

                for (ThumbnailStillTime time : ThumbnailStillTime.values()) {
                    // 'custom' thumbnails set by the content creator.
                    // These show up in place of regular thumbnails
                    // and seem to be limited to the same [1, 3] range as the still captures.
                    originalNameToEnum.put(quality.originalName + "_custom_" + time.altImageNumber, quality);

                    altNameToEnum.put(quality.altImageName + time.altImageNumber, quality);
                }
            }
        }

        /**
         * Original quality to effective alt quality to use.
         * ie: "sddefault" returns {@link #HQ720}.
         */
        @Nullable
        static ThumbnailQuality getQualityToUse(String originalSize) {
            ThumbnailQuality quality = originalNameToEnum.get(originalSize);
            if (quality == null) {
                return null; // Not a thumbnail for a regular video.
            }

            return switch (quality) {
                // SD alt images have somewhat worse quality with washed out color and poor contrast.
                // But the 720 images look much better and don't suffer from these issues.
                // For unknown reasons, the 720 thumbnails are used only for the home feed,
                // while SD is used for the search and subscription feed
                // (even though search and subscriptions use the exact same layout as the home feed).
                // Of note, this image quality issue only appears with the alt thumbnail images,
                // and the regular thumbnails have identical color/contrast quality for all sizes.
                // Fix this by falling through and upgrading SD to 720.
                case SDDEFAULT, HQ720 -> HQ720;
                default -> quality;
            };
        }

        final String originalName;
        final String altImageName;

        ThumbnailQuality(String originalName, String altImageName) {
            this.originalName = originalName;
            this.altImageName = altImageName;
        }

        String getAltImageNameToUse() {
            return altImageName + Settings.DEARROW_THUMBNAIL_STILLS_TIME.get().altImageNumber;
        }
    }

    /**
     * Keeps track of which still capture qualities failed to load.
     */
    private static class UnavailableQualities {
        /**
         * After a quality fails to load, how long until the quality is tried again.
         * Intended for live streams and unreleased videos that are now finished and available
         * (and thus, the alt thumbnails are also now available).
         */
        private static final long NOT_AVAILABLE_TIMEOUT_MILLISECONDS = 10 * 60 * 1000; // 10 minutes.

        /**
         * Video id -> qualities that failed to load.
         */
        private static final Map<String, UnavailableQualities> unavailableVideoIdLookup =
                Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

        /**
         * Lowest quality that failed to load. Higher qualities are assumed to also not be available.
         */
        @Nullable
        private ThumbnailQuality lowestQualityNotAvailable;

        /**
         * System time, of when to invalidate {@link #lowestQualityNotAvailable}.
         */
        private long timeToRetryLowestQuality;

        private synchronized void setNotAvailable(String videoId, ThumbnailQuality quality) {
            if (lowestQualityNotAvailable == null || lowestQualityNotAvailable.ordinal() > quality.ordinal()) {
                lowestQualityNotAvailable = quality;
                timeToRetryLowestQuality = System.currentTimeMillis() + NOT_AVAILABLE_TIMEOUT_MILLISECONDS;
            }
            Logger.printDebug(() -> quality + " not available for video: " + videoId);
        }

        @Nullable
        private synchronized ThumbnailQuality getAvailableQuality(String videoId, ThumbnailQuality quality) {
            if (lowestQualityNotAvailable == null || quality.ordinal() < lowestQualityNotAvailable.ordinal()) {
                return quality;
            }

            if (timeToRetryLowestQuality < System.currentTimeMillis()) {
                // Enough time has passed, and should try again.
                Logger.printDebug(() -> "Resetting lowest unavailable quality for: " + videoId);
                lowestQualityNotAvailable = null;
                return quality;
            }

            // A higher quality is not available, but SD is available for almost all videos with still captures.
            if (lowestQualityNotAvailable.ordinal() > ThumbnailQuality.SDDEFAULT.ordinal()) {
                return ThumbnailQuality.SDDEFAULT;
            }

            return null; // Use the original thumbnail.
        }
    }

    /**
     * YouTube video thumbnail url, decoded into its relevant parts.
     */
    private static class DecodedThumbnailURL {
        private static final String YOUTUBE_THUMBNAIL_DOMAIN = "https://i.ytimg.com/";
        /**
         * Query parameter of the image options, a base64 encoded proto message.
         */
        private static final String IMAGE_OPTIONS_PARAMETER = "sqp";
        private static final int IMAGE_OPTIONS_FIELD = 40734831;
        private static final int IMAGE_EFFECTS_FIELD = 111432382;
        private static final int IMAGE_BLUR_RADIUS_FIELD = 29;
        /**
         * URL path of the thumbnails that the creator localized. The name of the image ends with the language,
         * such as 'vi_lc/dQw4w9WgXcQ/hq720_it.jpg' or 'hq720_zh-Hant.jpg'.
         */
        private static final String LOCALIZED_URL_PATH = "vi_lc";
        private static final String DEFAULT_URL_PATH = "vi";

        @Nullable
        static DecodedThumbnailURL decodeImageURL(String url) {
            final int urlPathStartIndex = url.indexOf('/', "https://".length()) + 1;
            if (urlPathStartIndex <= 0) return null;

            final int urlPathEndIndex = url.indexOf('/', urlPathStartIndex);
            if (urlPathEndIndex < 0) return null;

            final int videoIdStartIndex = url.indexOf('/', urlPathEndIndex) + 1;
            if (videoIdStartIndex <= 0) return null;

            final int videoIdEndIndex = url.indexOf('/', videoIdStartIndex);
            if (videoIdEndIndex < 0) return null;

            final int imageSizeStartIndex = videoIdEndIndex + 1;
            final int imageSizeEndIndex = url.indexOf('.', imageSizeStartIndex);
            if (imageSizeEndIndex < 0) return null;

            int imageExtensionEndIndex = url.indexOf('?', imageSizeEndIndex);
            if (imageExtensionEndIndex < 0) imageExtensionEndIndex = url.length();

            return new DecodedThumbnailURL(url, urlPathStartIndex, urlPathEndIndex, videoIdStartIndex, videoIdEndIndex,
                    imageSizeStartIndex, imageSizeEndIndex, imageExtensionEndIndex);
        }

        /** Full usable url, but stripped of any tracking information. */
        final String sanitizedURL;
        /** URL path, such as 'vi' or 'vi_webp' */
        final String urlPath;
        final String videoId;
        /** Quality, such as hq720 or sddefault. */
        final String imageQuality;
        /** JPG or WEBP */
        final String imageExtension;
        /** User view tracking parameters, only present on some images. */
        final String viewTrackingParameters;

        DecodedThumbnailURL(String fullURL, int urlPathStartIndex, int urlPathEndIndex, int videoIdStartIndex, int videoIdEndIndex,
                            int imageSizeStartIndex, int imageSizeEndIndex, int imageExtensionEndIndex) {
            String path = fullURL.substring(urlPathStartIndex, urlPathEndIndex);
            String quality = fullURL.substring(imageSizeStartIndex, imageSizeEndIndex);
            videoId = fullURL.substring(videoIdStartIndex, videoIdEndIndex);
            imageExtension = fullURL.substring(imageSizeEndIndex + 1, imageExtensionEndIndex);

            final int languageIndex = quality.lastIndexOf('_');
            if (path.equals(LOCALIZED_URL_PATH) && languageIndex > 0) {
                // A localized thumbnail only loads with its signed query parameters, and has no still captures.
                // So the thumbnail of the video that is not localized is used instead.
                urlPath = DEFAULT_URL_PATH;
                imageQuality = quality.substring(0, languageIndex);
                sanitizedURL = YOUTUBE_THUMBNAIL_DOMAIN + urlPath + '/' + videoId + '/' + imageQuality + '.' + imageExtension;
            } else {
                urlPath = path;
                imageQuality = quality;
                sanitizedURL = fullURL.substring(0, imageExtensionEndIndex);
            }
            viewTrackingParameters = (imageExtensionEndIndex == fullURL.length())
                    ? "" : fullURL.substring(imageExtensionEndIndex);
        }

        /**
         * YouTube blurs a thumbnail with the image options of the 'sqp' query parameter,
         * which also has the size of the image and is signed with the 'rs' parameter.
         * A blurred thumbnail has a blur radius in the options.
         *
         * @return If YouTube blurs the thumbnail, such as a sensitive search result.
         */
        boolean isBlurred() {
            if (viewTrackingParameters.isEmpty()) {
                return false;
            }
            String options = Uri.parse(sanitizedURL + viewTrackingParameters).getQueryParameter(IMAGE_OPTIONS_PARAMETER);
            if (options == null) {
                return false;
            }
            List<ProtoNode> message = ProtoNode.parse(Base64.decode(options, Base64.URL_SAFE));
            if (message == null) {
                return false;
            }
            return ProtoNode.field(ProtoNode.message(message, IMAGE_OPTIONS_FIELD, IMAGE_EFFECTS_FIELD),
                    IMAGE_BLUR_RADIUS_FIELD) != null;
        }

        /**
         * @return The still capture URL, without view tracking parameters.
         */
        String createStillsURL(ThumbnailQuality qualityToUse) {
            // Images could be upgraded to webp if they are not already, but this fails quite often,
            // especially for new videos uploaded in the last hour.
            // And even if alt webp images do exist, sometimes they can load much slower than the original jpg alt images.
            // (as much as 4x slower network response has been observed, despite the alt webp image being a smaller file).
            // Many different "i.ytimage.com" domains exist such as "i9.ytimg.com",
            // but still captures are frequently not available on the other domains (especially newly uploaded videos).
            // So always use the primary domain for a higher success rate.
            return YOUTUBE_THUMBNAIL_DOMAIN + urlPath + '/'
                    + videoId + '/' + qualityToUse.getAltImageNameToUse() + '.' + imageExtension;
        }
    }
}
