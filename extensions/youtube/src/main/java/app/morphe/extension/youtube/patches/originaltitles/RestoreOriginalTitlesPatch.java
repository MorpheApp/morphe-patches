/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3384
 * https://github.com/MorpheApp/morphe-patches/pull/3447
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.originaltitles;

import android.app.Activity;
import android.app.Application;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.net.Uri;
import android.os.Build;
import android.os.SystemClock;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.util.Base64;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.InvalidProtocolBufferException;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.ByteTrieSearch;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.StringRef;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.LithoRelayoutPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.requests.NetworkReconnect;
import app.morphe.extension.shared.ui.AfterTextChanged;
import app.morphe.extension.shared.utils.ActivityLifecycleAdapter;
import app.morphe.extension.youtube.innertube.ElementTexts.Element;
import app.morphe.extension.youtube.patches.CopyTextPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.components.FeedTitleModels;
import app.morphe.extension.youtube.patches.dearrow.DeArrowBrandingRequest;
import app.morphe.extension.youtube.patches.dearrow.DeArrowPatch;
import app.morphe.extension.youtube.patches.dearrow.DeArrowTitleIcon;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Replaces the auto-translated video titles and descriptions with the original titles and descriptions,
 * and replaces the video titles with the titles submitted to DeArrow if enabled by the DeArrow patch.
 * DeArrow titles are used instead of the original titles, and videos without a DeArrow title
 * show the original title only if original titles are restored.
 * <p>
 * Responses do not include the original title, so it's fetched with {@link OriginalTitleRequest}.
 * The original description of the opened video is fetched with {@link OriginalDescriptionRequest}
 * when the video is opened, so it's available when the description panel is opened.
 * <p>
 * Elements are parsed on the main thread, where the original title cannot be fetched.
 * The element hook finds the translated titles and starts fetching the original titles.
 * If an original title is already available, the element is modified (including the
 * accessibility label). Otherwise, the text hook replaces the title when it's laid out.
 * <p>
 * Elements do not show which text is the title, so a text is replaced only if it's verified
 * to be the title: the original title, which the element shows if the title is not translated,
 * or the title in the language of the app fetched with {@link LocalizedTitleRequest}, which is
 * fetched only if the element does not show the original title. If the text found as the title
 * is neither, the title is also fetched as shown in the lists, where titles can be auto-translated,
 * and in the language of the text, as elements can show the title in another language, such as
 * a search result shown in the language of the search.
 * Until the title is verified, the text found as the title by the layout of the element is shown
 * as loading, and it's shown again if it's not the title.
 */
@SuppressWarnings({"unused", "GrazieStyle"})
public final class RestoreOriginalTitlesPatch {

    /**
     * If the original titles and descriptions are restored.
     */
    static final boolean RESTORE_ORIGINAL = Settings.RESTORE_ORIGINAL_TITLES.get();

    /**
     * If the titles are replaced with the DeArrow titles, for any navigation.
     */
    static final boolean USE_DEARROW = DeArrowPatch.DeArrowTitlesAvailability.usingDeArrowTitlesAnywhere();

    private static final boolean REPLACE_TITLES = RESTORE_ORIGINAL || USE_DEARROW;

    /**
     * If the titles that are not DeArrow titles are cleaned up.
     */
    static final boolean CLEAN_UP_TITLES = DeArrowPatch.cleansUpTitles();

    private static final String DESCRIPTION_IDENTIFIER = "description_rich_text_list.e";
    /**
     * Description of the description panel of a Short, which is a single text with its runs.
     */
    private static final String SHORTS_DESCRIPTION_IDENTIFIER = "cell_description_body.e";

    private static final String DESCRIPTION_REDIRECT_PATH = "/redirect";

    /**
     * Title of the player overlay, which does not include the video id.
     */
    private static final String PLAYER_OVERLAY_IDENTIFIER = "player_overlay_video_heading.e";

    /**
     * Field path of the command that a video card opens when tapped: element, element type, component type,
     * model, card model, card, command, innertube command.
     */
    private static final int[] CARD_COMMAND_PATH = {1, 168777401, 5, 232954548, 18, 4, 169495254};
    /**
     * Opens the downloads, relative to {@link #CARD_COMMAND_PATH}.
     */
    private static final int DOWNLOADS_ENDPOINT_FIELD = 167315449;

    /**
     * Title of the description panel of the opened video, which is shown with the player.
     */
    private static final String DESCRIPTION_PANEL_TITLE_IDENTIFIER = "video_title_header.e";

    /**
     * Header of the channel page, with the first line of the channel description.
     */
    private static final String CHANNEL_HEADER_IDENTIFIER = "page_header.e";
    /**
     * Panel opened from the channel header, with the entire channel description.
     */
    private static final String CHANNEL_ABOUT_IDENTIFIER = "about_channel_view.e";

    /**
     * State of the description body, which is in the component of the title of the opened video
     * as tapping the title expands the description, such as the title of the watch page and of a Short.
     * Other elements that open the description panel do not include it, such as the transcript section.
     */
    private static final String DESCRIPTION_BODY_STATE = "structured-description-body-state-id";

    /**
     * Top bar of the Shorts player. Its menu includes the item that opens the description panel,
     * which has the description state, but the top bar does not show the title.
     */
    private static final String SHORTS_TOP_BAR_IDENTIFIER = "top_bar.e";

    /**
     * Video of the card layout, such as the feed videos of a newer A/B test.
     * Its accessibility label is in the renderer context of the view model, two messages below the view model
     * that includes the title, and not a field of the view model as in the other video components.
     */
    private static final String LOCKUP_IDENTIFIER = "lockup.e";

    /**
     * Notification of the inbox, also of a group ('expandable_inbox_notification.e'). It includes the id
     * and the thumbnail of a video, but its accessibility label starts with the text of the notification,
     * such as 'You got 1 like' of a comment, and not with the title of the video.
     */
    private static final String NOTIFICATION_IDENTIFIER = "inbox_notification.e";

    /**
     * Messages between the view model of {@link #LOCKUP_IDENTIFIER} and its accessibility label
     * (renderer context, then accessibility context).
     */
    private static final int LOCKUP_LABEL_DEPTH = 2;

    /**
     * Accessibility id of the link of a Short to a related video, such as the full video of the Short.
     */
    private static final String SHORTS_VIDEO_LINK_ID = "id.reel_multi_format_link";

    /**
     * Video id encoded in a key as any of the first fields, such as the key of a hashtag of a description.
     */
    private static final Pattern KEY_VIDEO_ID_PATTERN =
            Pattern.compile("[\\x0A\\x12\\x1A\\x22\\x2A]\\x0B([A-Za-z0-9_-]{11})");

    private static final Pattern HASHTAG_PATTERN = Pattern.compile("#[\\p{L}\\p{M}\\p{N}_]+");

    /**
     * Start of the key of a Short in a Shorts shelf or grid, such as 'shorts-shelf-item-videoId'.
     */
    private static final String SHORTS_ITEM_KEY_PREFIX = "shorts-shelf-item-";

    /**
     * Elements with video thumbnails, the title elements of the opened video,
     * the description of the description panel, and the channel description.
     */
    private static final ByteTrieSearch elementSearch = new ByteTrieSearch(
            ByteTrieSearch.convertStringsToBytes(
                    "/vi/",
                    "/vi_webp/",
                    "/vi_lc/", // Localized thumbnails, usually of videos with translated titles.
                    DESCRIPTION_BODY_STATE,
                    PLAYER_OVERLAY_IDENTIFIER,
                    DESCRIPTION_IDENTIFIER,
                    SHORTS_DESCRIPTION_IDENTIFIER,
                    CHANNEL_HEADER_IDENTIFIER,
                    CHANNEL_ABOUT_IDENTIFIER
            ));

    /**
     * Shown until the original title is fetched.
     */
    private static final StringRef LOADING_TITLE = StringRef.sfc("morphe_restore_original_titles_loading");

    /**
     * Longest time the title of a video is shown as loading, such as with a slow or failing network.
     * After that, the title of the app is shown until the title is fetched.
     */
    private static final long MAX_LOADING_MILLISECONDS = 10_000;

    /**
     * Video id -> time when its title was first shown as loading. Removed when the title is shown.
     */
    private static final Map<String, Long> loadingStartTimes =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Marks the Litho loading texts with the video id of the title that is loading.
     * The loading texts are laid out again when the title is fetched, or shown as loading for too long.
     *
     * @param loading If the loading text is shown, and not the title of the app.
     */
    private record LoadingTitleSpan(String videoId, boolean loading) implements LithoRelayoutPatch.RelayoutSpan {
        @Override
        public boolean isOutdated() {
            return !OriginalTitleRequest.isPending(videoId) || (loading && isLoadingExpired(videoId));
        }
    }

    /**
     * Marks the original titles shown because the DeArrow title failed to fetch.
     * The texts are laid out again when the DeArrow title is fetched.
     */
    private record MissingDeArrowTitleSpan(String videoId) implements LithoRelayoutPatch.RelayoutSpan {
        @Override
        public boolean isOutdated() {
            OriginalTitleRequest.Titles titles = OriginalTitleRequest.getIfFetched(videoId);
            return titles != null && titles.deArrowTitle() != null
                    && DeArrowPatch.useDeArrowTitlesForCurrentNavigation();
        }
    }

    /**
     * Span of a text that can be the title of a video and is not yet verified.
     */
    private interface UnverifiedTitleSpan extends LithoRelayoutPatch.RelayoutSpan {
        /**
         * @return The video of the text, or null if not known.
         */
        @Nullable
        String videoId();
    }

    /**
     * Marks the translated titles shown because the original title failed to fetch. The texts are laid out again
     * when the title can be fetched again, or was fetched meanwhile, such as for another element.
     */
    private record FailedTitleSpan(String videoId) implements LithoRelayoutPatch.RelayoutSpan {
        @Override
        public boolean isOutdated() {
            return !OriginalTitleRequest.isFailed(videoId)
                    || OriginalTitleRequest.retryRemainingMilliseconds(videoId) == 0;
        }
    }

    /**
     * Marks the Litho texts that can be the title of a video that is not yet verified,
     * such as the loading text of the text found as the title by the layout of the element.
     * The texts are laid out again when the title is verified, whether the text is the title or not,
     * or when the title is shown as loading for too long.
     *
     * @param loading If the loading text is shown, and not the title of the app.
     */
    private record PendingTitleSpan(String videoId, boolean loading) implements UnverifiedTitleSpan {
        @Override
        public boolean isOutdated() {
            return verifiedTitles(videoId) != null || (loading && isLoadingExpired(videoId));
        }
    }

    /**
     * Marks the Litho loading texts found as the title of a video whose other titles failed to fetch
     * because of network errors or temporary errors of the server, which are shown as loading until
     * the title is verified or the titles are no longer fetched again.
     * The texts are laid out again when the titles are fetched again, when they are no longer fetched again,
     * and when the text is verified meanwhile, such as by another element of the video.
     *
     * @param loading If the loading text is shown, and not the title of the app.
     */
    private record RetryTitleSpan(CandidateRetry retry, boolean loading) implements UnverifiedTitleSpan {
        @Override
        public String videoId() {
            return retry.videoId;
        }

        @Override
        public boolean isOutdated() {
            return retry.started || retry.done.isDone() || retry.isVerified()
                    || (loading && isLoadingExpired(retry.videoId));
        }
    }

    /**
     * Replaces the span of an outdated text that RenderNext laid out, which RenderNext does not lay out again.
     * The text is found again from the text that RenderNext gave, and drawn in place of the outdated text
     * if its title changed.
     *
     * @param span      The span that the text had.
     * @param component Name of the element of the text, or null if not known.
     * @param text      The text that RenderNext gave to the text hook.
     * @param loading   If the title is loading, so the card is sized for the loading text.
     */
    private record RenderNextTextSpan(LithoRelayoutPatch.RelayoutSpan span, @Nullable String component,
                                      CharSequence text, boolean loading) implements UnverifiedTitleSpan {
        @Nullable
        @Override
        public String videoId() {
            return span instanceof UnverifiedTitleSpan titleSpan ? titleSpan.videoId() : null;
        }

        @Override
        public boolean isOutdated() {
            return span.isOutdated();
        }

        @Override
        public boolean canRelayoutHost(View host) {
            return span.canRelayoutHost(host);
        }

        @Override
        public boolean allowsEllipsizedReplacement() {
            // Titles are cut with an ellipsis by Litho, so showing them cut is better than the title they replace.
            return true;
        }

        @Nullable
        @Override
        public CharSequence getPlaceholderText() {
            return loading ? LOADING_TITLE.toString() : null;
        }

        @Nullable
        @Override
        public CharSequence getUpdatedText(Spanned outdatedText) {
            try {
                CharSequence updatedText = renderNextText(component, text);
                if (loading) {
                    return TextUtils.equals(updatedText, LOADING_TITLE.toString()) ? null : updatedText;
                }
                // A text whose title did not change is kept, as the text hooks after this one
                // can have changed it, such as the view count removed from the text below the title.
                final int markerStart = findTitleMarker(text);
                CharSequence shownText = markerStart < 0 ? text : text.subSequence(0, markerStart);
                return TextUtils.equals(updatedText.toString(), shownText.toString()) ? null : updatedText;
            } catch (Exception ex) {
                Logger.printException(() -> "getUpdatedText failure", ex);
                return null;
            }
        }
    }

    /**
     * Span of the DeArrow icon of a title, which toggles the title and the thumbnail of the video between
     * DeArrow and the original when tapped. Litho texts handle the taps of clickable spans themselves,
     * before the element that shows the title, so tapping the icon does not open the video.
     * The Litho texts of the video are laid out again when the title is toggled.
     */
    private static final class DeArrowIconSpan extends ClickableSpan implements LithoRelayoutPatch.RelayoutSpan {
        final String videoId;
        /**
         * Title shown with the DeArrow thumbnail: the DeArrow title, or the title of a video
         * that has only a DeArrow thumbnail.
         */
        final String title;
        /**
         * If the title is a DeArrow title. Otherwise, only the thumbnail is from DeArrow,
         * and tapping the icon toggles only the thumbnail.
         */
        final boolean isDeArrowTitle;
        /**
         * If the icon was tapped to show the original title and thumbnail.
         */
        final boolean showsOriginal;

        DeArrowIconSpan(String videoId, String title, boolean isDeArrowTitle, boolean showsOriginal) {
            this.videoId = videoId;
            this.title = title;
            this.isDeArrowTitle = isDeArrowTitle;
            this.showsOriginal = showsOriginal;
        }

        @Override
        public void onClick(@NonNull View widget) {
            toggleOriginalBranding(videoId, isDeArrowTitle, showsOriginal);
        }

        @Override
        public void updateDrawState(@NonNull TextPaint paint) {
            // The icon keeps the color of the title, instead of the link color.
        }

        @Nullable
        @Override
        public CharSequence getUpdatedText(Spanned text) {
            try {
                // The text with the other title is drawn instead, like in RenderNextTextSpan.
                return updatedDeArrowTitle(text);
            } catch (Exception ex) {
                Logger.printException(() -> "getUpdatedText failure", ex);
                return null;
            }
        }

        @Override
        public boolean allowsEllipsizedReplacement() {
            return true;
        }

        @Override
        public boolean isOutdated() {
            if (changedTitle() != null) {
                return true;
            }
            if (isDeArrowTitle) {
                return showsOriginal == (selectedOriginalTitle(videoId) == null);
            }
            return showsOriginal != DeArrowTitleIcon.isOriginalBrandingSelected(videoId)
                    || !DeArrowTitleIcon.isShownForThumbnail(videoId);
        }

        /**
         * @return The title shown instead after the titles of the video were fetched again following a vote
         *         on its DeArrow titles, or null if the title did not change. If DeArrow now keeps
         *         the original title, then the original title is shown if it was fetched.
         *         A video that has only a DeArrow thumbnail can now have a DeArrow title.
         */
        @Nullable
        String changedTitle() {
            OriginalTitleRequest.Titles titles = OriginalTitleRequest.getIfFetched(videoId);
            if (titles == null) {
                return null;
            }
            String changed = titles.deArrowTitle();
            if (!isDeArrowTitle) {
                if (!DeArrowPatch.useDeArrowTitlesForCurrentNavigation()) {
                    return null;
                }
            } else if (changed == null) {
                OriginalTitleRequest.OriginalVideo original = OriginalTitleRequest.getOriginalIfFetched(videoId);
                changed = original == null ? null : original.title();
            }
            return changed == null || changed.trim().equals(title) ? null : changed;
        }
    }

    /**
     * Different videos can have the same title, such as a video and its reupload, and the Litho
     * texts do not include the video id. So the titles that are not yet fetched when the elements
     * are parsed are marked with the video id, and the text hook removes the marker.
     * The marker is made of invisible characters: a start character, and each character of the
     * video id as 3 digits of base 4.
     */
    private static final char TITLE_MARKER_START = '\u2060'; // Word joiner.
    private static final char TITLE_MARKER_FIRST_DIGIT = '\u2061'; // Invisible operators U+2061 to U+2064.
    private static final String VIDEO_ID_CHARACTERS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final int TITLE_MARKER_DIGITS_PER_CHARACTER = 3;
    private static final int TITLE_MARKER_LENGTH = 1 + VideoInformation.VIDEO_ID_LENGTH * TITLE_MARKER_DIGITS_PER_CHARACTER;

    /**
     * Minimum length of a translated title that is replaced inside other texts,
     * and in elements without the video id. Short titles can match other texts, such as
     * a title that is the same as the channel name.
     */
    private static final int MIN_TITLE_LENGTH = 8;

    private static final Pattern THUMBNAIL_VIDEO_ID_PATTERN =
            Pattern.compile("/vi(?:_\\w+)?/([A-Za-z0-9_-]{11})/");

    /**
     * Entity keys are base64 encoded protos, and can include the video id as field 1 or 2.
     */
    private static final Pattern ENTITY_KEY_PATTERN =
            Pattern.compile("^[A-Za-z0-9_-]{12,}(?:%3D)*$");
    private static final Pattern ENCODED_VIDEO_ID_PATTERN =
            Pattern.compile("[\\x0A\\x12]\\x0B([A-Za-z0-9_-]{11})");

    /**
     * Litho identifiers of components, such as 'video_lockup_with_attachment.eml-fe|c0c4a49b6544b5fb'.
     * Elements can start with other identifiers without a component name, such as 'theme|83f890a67c133c77'.
     * The hash is in hexadecimal without the leading zeros, such as 'about_channel_view.eml-fe|e0cd03134bb123e'.
     */
    private static final Pattern IDENTIFIER_PATTERN =
            Pattern.compile("^[^\\s|]+\\.[^\\s|]+\\|[0-9a-f]{1,16}$");

    private static final Pattern CHANNEL_ID_PATTERN = Pattern.compile("^UC[A-Za-z0-9_-]{22}$");

    /**
     * The server can send a title with its emojis replaced by the replacement character,
     * such as the title of a notification. The emojis are the characters outside the BMP.
     */
    private static final Pattern DAMAGED_CHARACTERS_PATTERN =
            Pattern.compile("[\\uFFFD\\x{10000}-\\x{10FFFF}]+");
    /**
     * The replacement character, or a surrogate without its pair, which is shown as the replacement character.
     */
    private static final Pattern DAMAGED_TEXT_PATTERN = Pattern.compile("[\\uFFFD\\uD800-\\uDFFF]");

    private static final Pattern LETTER_PATTERN = Pattern.compile("\\p{L}");

    /**
     * Title view -> video id of the title to set.
     */
    private static final Map<TextView, String> titleViewVideoIds =
            Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Views that replace the translated titles seen before, such as the title of the next video of a playlist.
     */
    private static final Set<TextView> knownTitleViews = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Views that show the title of the opened video, such as the title of the minimal miniplayer.
     */
    private static final Set<TextView> playerTitleViews = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * View that shows the title of the opened video -> video id of the title that the app set last.
     * Accessed only on the main thread.
     */
    private static final Map<TextView, String> playerTitleViewVideoIds = new WeakHashMap<>();

    /**
     * Litho components of the elements of the opened video that include no video id, such as the title
     * of the watch page and of the player overlay. They show no thumbnail, as the player shows the video,
     * so their titles have the DeArrow icon only before a DeArrow title, and not for a replaced thumbnail.
     * A component is found again by the elements that include a video id.
     */
    private static final Set<String> playerComponents = ConcurrentHashMap.newKeySet();

    /**
     * Component and video id of the titles that expand the description, which are the titles of the opened video
     * shown with the player, such as the watch page title of an element that includes the video id.
     * They show no thumbnail, so their titles have the DeArrow icon only before a DeArrow title.
     */
    private static final Set<String> playerTitles =
            Collections.newSetFromMap(Collections.synchronizedMap(Utils.createSizeRestrictedMap(100)));

    /**
     * Translated title -> video ids of the videos with the title, of the titles that are verified.
     * Different videos can have the same title, such as a video and its reupload.
     */
    private static final Map<String, Set<String>> translatedTitles =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Component and text of an element -> video ids of the elements with the text, of the texts
     * that can be the title of a video whose title is not yet verified when the element is parsed.
     * The text hook replaces the text when it's laid out, if it's verified to be the title.
     */
    private static final Map<String, Set<String>> pendingTitleTexts =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(2000));

    /**
     * Text found as the title of the video by the layout of an element. Elements can show different texts
     * of the same title, such as the title truncated.
     */
    private record LayoutTitle(String videoId, String title) {
    }

    /**
     * Text found as the title by the layout of the element, such as the title of the opened video, which is
     * replaced even if no request returns the text, such as a title tested by the uploader -> if the element
     * includes the video id, so the title is of the video even if other videos have the same translated title.
     */
    private static final Map<LayoutTitle, Boolean> layoutTitles =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Requests of the titles in the language of the app that register the title when done.
     */
    private static final Set<CompletableFuture<String>> localizedTitleRequests = ConcurrentHashMap.newKeySet();

    /**
     * Video id and language of the app -> text found as the title -> request of the other title that
     * the text can be, for the elements that show neither the original title nor the title in the
     * language of the app: the title shown in the lists, or the title in the language of the text.
     * The title is null if neither is the text. The titles are fetched once, as the requests are cached.
     */
    private static final Map<String, Map<String, CompletableFuture<String>>> candidateTitleRequests =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Maximum number of texts found as the title of a video whose other titles are fetched.
     */
    private static final int MAX_CANDIDATE_REQUESTS_PER_VIDEO = 5;

    /**
     * Time before the other titles of a text that failed to fetch because of network errors
     * are fetched again. The text is shown as loading meanwhile, so the time is short.
     */
    private static final long CANDIDATE_RETRY_MILLISECONDS = 5000;

    /**
     * Time after the time when an original title that failed to fetch can be fetched again,
     * before a view that shows it as loading fetches it again.
     */
    private static final long VIEW_TITLE_RETRY_MARGIN_MILLISECONDS = 100;

    /**
     * Maximum number of times the other titles of a text that failed to fetch are fetched again
     * without waiting for the element to be loaded again, such as by scrolling.
     */
    private static final int MAX_CANDIDATE_RETRIES = 5;

    /**
     * Time after a Litho view is measured, such as while scrolling, before the texts whose other titles
     * are fetched again when shown are checked, so the views measured at the same time are checked once.
     */
    private static final long HIDDEN_RETRY_CHECK_DELAY_MILLISECONDS = 300;

    /**
     * Maximum number of texts whose other titles are waiting to be fetched again, or to be shown again,
     * such as the elements scrolled while the requests are paused. The oldest are no longer fetched again.
     */
    private static final int MAX_PENDING_RETRIES = 100;

    /**
     * Fetching again of the other titles of a text found as the title, after they failed to fetch.
     */
    private static final class CandidateRetry {
        final String videoId;
        final Set<String> texts;
        final String candidate;
        final int retries;
        final Map<String, CompletableFuture<String>> requests;
        final CompletableFuture<String> failedRequest;

        /**
         * Done when the titles fetched again are fetched, or when they are no longer fetched again.
         */
        final CompletableFuture<Void> done = new CompletableFuture<>();

        /**
         * If the titles are being fetched again.
         */
        volatile boolean started;

        /**
         * Time when the titles can be fetched again. Accessed only on the main thread.
         */
        long retryTime;

        CandidateRetry(String videoId, Set<String> texts, String candidate, int retries,
                       Map<String, CompletableFuture<String>> requests, CompletableFuture<String> failedRequest) {
            this.videoId = videoId;
            this.texts = texts;
            this.candidate = candidate;
            this.retries = retries;
            this.requests = requests;
            this.failedRequest = failedRequest;
        }

        /**
         * @return If the text is verified to be the title meanwhile, such as by another element of the video,
         *         so the titles are no longer fetched again.
         */
        boolean isVerified() {
            List<String> titles = verifiedTitles(videoId);
            return titles != null && findTitle(videoId, Collections.singleton(candidate), titles) != null;
        }
    }

    /**
     * Video id and language of the app -> last fetching again of the other titles of a text of the video.
     */
    private static final Map<String, CandidateRetry> candidateRetries =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(1000));

    /**
     * Texts whose other titles are waiting to be fetched again, in the order they failed to fetch.
     * Accessed only on the main thread.
     */
    private static final List<CandidateRetry> pendingRetries = new ArrayList<>();

    /**
     * Texts whose other titles were not fetched again as they were not shown, such as the elements
     * scrolled off-screen. They are fetched again when shown again, which is checked only when Litho views
     * are measured, as Litho does not load again the texts of the elements scrolled on screen again
     * from the cache of the list, and when the app is opened again. Nothing is done meanwhile.
     * Accessed only on the main thread.
     */
    private static final List<CandidateRetry> hiddenRetries = new ArrayList<>();

    /**
     * Time of the next check of the pending retries, or 0 if none. Accessed only on the main thread.
     */
    private static long retryCheckTime;

    /**
     * If the hidden retries are checked. Accessed only on the main thread.
     */
    private static boolean hiddenRetryCheckScheduled;

    /**
     * Callback when an activity is resumed. No text is shown while the app is in the background,
     * as the window of a stopped activity is hidden, so the pending retries checked meanwhile are hidden.
     * The Litho views are not always measured again when the app is opened again, so the hidden retries
     * are checked once the window is shown again.
     */
    private static final Application.ActivityLifecycleCallbacks HIDDEN_RETRIES_LIFECYCLE_CALLBACKS
            = new ActivityLifecycleAdapter() {
        public void onActivityResumed(@NonNull Activity activity) {
            if (!hiddenRetries.isEmpty()) {
                onLithoViewMeasured();
            }
        }
    };

    private static boolean hiddenRetriesLifecycleCallbacksRegistered;

    /**
     * View or media session -> sets its title again, if the title failed to fetch or is loading.
     * Only the last one is kept, such as if the app sets the same title again.
     */
    private static final Map<Object, Runnable> titleRetries = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Fetches again at once the titles that failed to fetch while the device was offline,
     * instead of after the retry time, and lays out again their loading texts. Runs on the main thread.
     */
    static final Runnable RETRY_FAILED_TITLES = () -> {
        OriginalTitleRequest.retryFailedTitlesNow();
        final long now = System.currentTimeMillis();
        for (CandidateRetry retry : pendingRetries) {
            retry.retryTime = Math.min(retry.retryTime, now);
        }
        checkPendingRetries();
        List<Runnable> retries;
        synchronized (titleRetries) {
            retries = new ArrayList<>(titleRetries.values());
            titleRetries.clear();
        }
        for (Runnable retry : retries) {
            retry.run();
        }
        LithoRelayoutPatch.relayoutOutdatedTexts();
    };

    /**
     * Length of the longest translated title, so longer texts are ignored without copying them.
     */
    private static final AtomicInteger maxTranslatedTitleLength = new AtomicInteger();

    /**
     * Title requests that lay out the loading texts again when done.
     */
    private static final Set<CompletableFuture<?>> relayoutRequests = ConcurrentHashMap.newKeySet();

    /**
     * Video id of the opened video.
     */
    private static volatile String openedVideoId;

    /**
     * Metadata of the media notification, as set by the app, and its media session.
     * The metadata is set again if the original title is fetched after the metadata is set.
     */
    @Nullable
    private static volatile MediaMetadata mediaMetadata;
    private static volatile WeakReference<MediaSession> mediaSessionRef = new WeakReference<>(null);

    /**
     * Language of the app when the translated titles were found. The language can be changed
     * without restarting the app, and the translated titles of the other language are not shown anymore.
     */
    private static volatile String titlesLanguage;

    /**
     * Description preview of a channel header, and the translated description it shows.
     * The preview also includes the truncation text that opens the description panel, such as '...more'.
     */
    private record ChannelPreview(String channelId, String translatedDescription) {
    }

    /**
     * Shown text of a translated description preview -> preview.
     */
    private static final Map<String, ChannelPreview> translatedChannelPreviews =
            Collections.synchronizedMap(Utils.createSizeRestrictedMap(50));

    /**
     * Length of the longest translated description preview, so longer texts are ignored without copying them.
     */
    private static final AtomicInteger maxTranslatedChannelPreviewLength = new AtomicInteger();

    /**
     * Channel id of the opened channel page, and its translated description preview.
     * The description panel does not include the channel id.
     */
    private static volatile String openedChannelId;
    private static volatile String openedChannelPreview;

    /**
     * Marks the translated description previews of channels whose original description is not
     * yet fetched. The previews are laid out again when the original description is fetched.
     */
    private record ChannelPreviewSpan(String channelId) implements LithoRelayoutPatch.RelayoutSpan {
        @Override
        public boolean isOutdated() {
            return !OriginalChannelDescriptionRequest.isPending(channelId);
        }
    }

    /**
     * Injection point.
     */
    public static void newVideoLoaded(String videoId) {
        try {
            if (!REPLACE_TITLES || videoId == null || videoId.isEmpty()) {
                return;
            }

            openedVideoId = videoId;
            if (RESTORE_ORIGINAL) {
                OriginalDescriptionRequest.fetchRequestIfNeeded(videoId);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "newVideoLoaded failure", ex);
        }
    }

    /**
     * DeArrow titles can be used only for some navigations, such as only for the search results.
     * Can be called on any thread.
     *
     * @return If titles are replaced for the current navigation.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    private static boolean replacesTitlesForCurrentNavigation() {
        return RESTORE_ORIGINAL || DeArrowPatch.useDeArrowTitlesForCurrentNavigation();
    }

    /**
     * Does not wait for the title to be fetched.
     *
     * @return The title that replaces the title of the video, or the title if not replaced or not yet fetched.
     */
    public static String getTitle(String videoId, String title) {
        if (!REPLACE_TITLES || videoId.isEmpty()) {
            return title;
        }
        // A title reused from a parsed element can carry this patch's internal marker.
        title = removeTitleMarker(title);

        // The title and the video id can be of different videos while the video changes.
        if (!isTranslatedTitle(title.trim(), videoId)) {
            return title;
        }

        String replacement = OriginalTitleRequest.getIfAvailable(videoId, title);
        return replacement == null ? title : replacement;
    }

    /**
     * Injection point.
     */
    public static byte[] restoreOriginalTitle(byte[] bytes) {
        try {
            if (!REPLACE_TITLES || !elementSearch.matches(bytes) || !replacesTitlesForCurrentNavigation()) {
                return bytes;
            }
            // Clears the translated titles and descriptions found in another language.
            // The original titles and descriptions do not depend on the language, and are kept.
            String language = Locale.getDefault().toLanguageTag();
            String previousLanguage = titlesLanguage;
            titlesLanguage = language;
            if (previousLanguage != null && !previousLanguage.equals(language)) {
                Logger.printDebug(() -> "Language changed from: " + previousLanguage + " to: " + language);
                translatedTitles.clear();
                maxTranslatedTitleLength.set(0);
                pendingTitleTexts.clear();
                translatedChannelPreviews.clear();
                maxTranslatedChannelPreviewLength.set(0);
                openedChannelPreview = null;
                TitleLayouts.clearCandidates();
            }

            List<ProtoNode> root = ProtoNode.parse(bytes);
            if (root == null) {
                return bytes;
            }

            List<ProtoNode> textNodes = ProtoNode.textNodes(root);
            String identifier = null;
            for (ProtoNode node : textNodes) {
                String text = node.getText();
                if (IDENTIFIER_PATTERN.matcher(text).matches()) {
                    identifier = text;
                    break;
                }
            }

            if (Logger.isDebugEnabled()) {
                for (ProtoNode node : textNodes) {
                    logDamagedText("Text received from the server", identifier, node.getText());
                }
            }

            if (identifier != null) {
                final boolean isShortsDescription = identifier.startsWith(SHORTS_DESCRIPTION_IDENTIFIER);
                if (isShortsDescription || identifier.startsWith(DESCRIPTION_IDENTIFIER)) {
                    return RESTORE_ORIGINAL && restoreDescription(root, textNodes, isShortsDescription)
                            ? ProtoNode.write(root) : bytes;
                }
                if (identifier.startsWith(CHANNEL_HEADER_IDENTIFIER)) {
                    return RESTORE_ORIGINAL && restoreChannelHeader(textNodes)
                            ? ProtoNode.write(root) : bytes;
                }
                if (identifier.startsWith(CHANNEL_ABOUT_IDENTIFIER)) {
                    return RESTORE_ORIGINAL && restoreChannelAbout(root)
                            ? ProtoNode.write(root) : bytes;
                }
            }

            if (ProtoNode.field(ProtoNode.message(root, CARD_COMMAND_PATH), DOWNLOADS_ENDPOINT_FIELD) != null) {
                // The Downloads row of the You tab uses the thumbnail of the last downloaded video,
                // but its title is the name of the page it opens.
                return bytes;
            }

            Set<String> thumbnailVideoIds = new HashSet<>();
            for (ProtoNode node : textNodes) {
                addThumbnailVideoIds(node.getText(), thumbnailVideoIds);
            }
            Map<List<ProtoNode>, Set<String>> messageVideoIds = new IdentityHashMap<>();
            findVideoIds(root, thumbnailVideoIds, messageVideoIds);
            String component = identifier == null ? "" : identifier.substring(0, identifier.indexOf('|'));
            Supplier<Set<String>> cardTitles = cardTitles(bytes);
            boolean modified = restoreVideoTitles(root, messageVideoIds, component, cardTitles);
            if (Objects.requireNonNull(messageVideoIds.get(root)).isEmpty()) {
                // Elements of the opened video that do not include the video id, such as the watch page title.
                playerComponents.add(component);
                String videoId = openedVideoId;
                if (videoId != null) {
                    modified |= restoreVideoTitle(root, videoId, false, component, cardTitles);
                }
            } else {
                playerComponents.remove(component);
            }
            modified |= restoreLinkedVideoTitles(textNodes, component);

            // Replaces titles seen before in other elements, such as the player overlay title
            // that does not include the video id but shows the same title as the watch page.
            // The player overlay shows the title of the opened video.
            String preferredVideoId = identifier != null && identifier.startsWith(PLAYER_OVERLAY_IDENTIFIER)
                    ? openedVideoId
                    : null;
            for (ProtoNode node : textNodes) {
                String nodeText = node.getText();
                if (findTitleMarker(nodeText) >= 0) {
                    continue;
                }
                String text = nodeText.trim();
                String videoId = text.length() >= MIN_TITLE_LENGTH
                        ? findVideoIdOfTitle(text, preferredVideoId)
                        : null;
                if (videoId == null) {
                    continue;
                }

                String originalTitle = OriginalTitleRequest.getIfAvailable(videoId, text);
                if (originalTitle != null && !originalTitle.trim().equals(text) && !isChannelName(videoId, text)) {
                    modified |= replaceTitle(textNodes, videoId, text, Collections.emptySet(), originalTitle, null);
                }
            }

            return modified ? ProtoNode.write(root) : bytes;
        } catch (Exception ex) {
            Logger.printException(() -> "restoreOriginalTitle failure", ex);
        }

        return bytes;
    }

    /**
     * Injection point.
     * <p>
     * Called when a Litho text is created or reused. Usually called off the main thread.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        try {
            if (!REPLACE_TITLES || text == null) {
                return text;
            }
            // The component is the name of the element, such as 'video_lockup_with_attachment.eml-fe'.
            String component = contextInterface == null ? null : contextInterface.patch_getIdentifier();
            if (component != null && component.indexOf('|') >= 0) {
                component = component.substring(0, component.indexOf('|'));
            }
            final boolean renderNext = RenderNextElementsPatch.isRenderNextContext(contextInterface);
            CharSequence shownText = renderNext
                    ? renderNextText(component, text)
                    : restoreText(component, text);
            if (Logger.isDebugEnabled()) {
                String engine = renderNext ? "RenderNext" : "Litho";
                logDamagedText("Text loaded by " + engine, component, text);
                logDamagedText("Text shown by " + engine, component, shownText);
            }
            return shownText;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }

        return text;
    }

    /**
     * Logs a text with damaged emojis, to find if the text is damaged by the server, by a request
     * or by the app. The characters that are not ASCII are logged as their code,
     * as the log can not show the surrogates without their pair.
     */
    static void logDamagedText(String source, @Nullable String component, CharSequence text) {
        if (!Logger.isDebugEnabled() || !DAMAGED_TEXT_PATTERN.matcher(text).find()) {
            return;
        }
        Logger.printDebug(() -> {
            StringBuilder builder = new StringBuilder();
            for (int i = 0, length = text.length(); i < length; i++) {
                final char c = text.charAt(i);
                if (c >= ' ' && c < 0x7F) {
                    builder.append(c);
                } else {
                    builder.append(String.format(Locale.ROOT, "\\u%04X", (int) c));
                }
            }
            return "Damaged text. " + source + " component: " + component + " text: " + builder;
        });
    }

    /**
     * @return The text of {@link #restoreText(String, CharSequence)}, with the spans of a text that is laid out again
     *         replaced with {@link RenderNextTextSpan}, as RenderNext does not lay out its texts again.
     *         The card is sized for the loading text, and sized again for the title when it is found.
     */
    private static CharSequence renderNextText(@Nullable String component, CharSequence text) {
        CharSequence restored = restoreText(component, text);
        if (!(restored instanceof Spannable spannable)) {
            return restored;
        }
        final boolean loading = TextUtils.equals(restored, LOADING_TITLE.toString());
        for (LithoRelayoutPatch.RelayoutSpan span : spannable.getSpans(
                0, spannable.length(), LithoRelayoutPatch.RelayoutSpan.class)) {
            // The DeArrow icon is shown again by the text hook when RenderNext lays out the element again.
            if (span instanceof DeArrowIconSpan || span instanceof RenderNextTextSpan) {
                continue;
            }
            final int start = spannable.getSpanStart(span);
            final int end = spannable.getSpanEnd(span);
            final int flags = spannable.getSpanFlags(span);
            spannable.removeSpan(span);
            spannable.setSpan(new RenderNextTextSpan(span, component, text, loading), start, end, flags);
        }
        return restored;
    }

    /**
     * Starts the loading time of the title if it was not shown as loading before.
     *
     * @return Time the title of the video can still be shown as loading, or 0 if it's shown as loading for too long.
     */
    private static long loadingRemainingMilliseconds(String videoId) {
        final long now = SystemClock.elapsedRealtime();
        Long startTime = loadingStartTimes.putIfAbsent(videoId, now);
        if (startTime != null) {
            return Math.max(0, startTime + MAX_LOADING_MILLISECONDS - now);
        }
        Utils.runOnMainThreadDelayed(() -> {
            if (loadingStartTimes.containsKey(videoId)) {
                LithoRelayoutPatch.relayoutOutdatedTexts();
            }
        }, MAX_LOADING_MILLISECONDS);
        return MAX_LOADING_MILLISECONDS;
    }

    private static boolean isLoadingExpired(String videoId) {
        Long startTime = loadingStartTimes.get(videoId);
        return startTime != null && SystemClock.elapsedRealtime() - startTime >= MAX_LOADING_MILLISECONDS;
    }

    /**
     * @param createSpan Creates the span of the text, from whether the loading text is shown.
     * @return The loading text, or the same text if the title is shown as loading for too long.
     */
    private static CharSequence loadingText(CharSequence text, String videoId,
                                            Function<Boolean, LithoRelayoutPatch.RelayoutSpan> createSpan) {
        final boolean loading = loadingRemainingMilliseconds(videoId) > 0;
        return spannedText(text, loading ? LOADING_TITLE.toString() : text, createSpan.apply(loading));
    }

    /**
     * @return The text marked to be laid out again when the original title that failed to fetch
     *         can be fetched again, or null if no original title of the videos failed to fetch.
     */
    @Nullable
    private static CharSequence failedTitleText(CharSequence text, Set<String> videoIds) {
        for (String videoId : videoIds) {
            if (OriginalTitleRequest.isFailed(videoId)) {
                return spannedText(text, text, new FailedTitleSpan(videoId));
            }
        }
        return null;
    }

    /**
     * @return The title marked to be laid out again when the DeArrow title that failed to fetch is fetched,
     *         or the same title if it did not fail.
     */
    private static CharSequence missingDeArrowTitleText(CharSequence title, String videoId) {
        return OriginalTitleRequest.isDeArrowFailed(videoId)
                ? spannedText(title, title, new MissingDeArrowTitleSpan(videoId))
                : title;
    }

    /**
     * @param component Name of the element of the text, such as 'video_lockup_with_attachment.eml-fe',
     *                  or null if not known.
     * @return The text with the original or DeArrow title, a loading text, or the same text.
     */
    private static CharSequence restoreText(@Nullable String component, CharSequence text) {
        if (DeArrowTitleIcon.hasIcon(text)) {
            // A reused title can be outdated after its DeArrow icon was tapped.
            return updatedDeArrowTitle(text);
        }
        if (!replacesTitlesForCurrentNavigation()) {
            // A title can be marked when the element was parsed for another navigation.
            final int markerStart = findTitleMarker(text);
            return markerStart < 0 ? text : text.subSequence(0, markerStart);
        }

        CharSequence channelPreview = restoreChannelPreview(text);
        if (channelPreview != null) {
            return channelPreview;
        }

        CharSequence translatedText = text;
        Set<String> videoIds = null;
        String markedVideoId = null;
        final int markerStart = findTitleMarker(text);
        if (markerStart >= 0) {
            translatedText = text.subSequence(0, markerStart);
            markedVideoId = decodeTitleMarker(text, markerStart);
            if (markedVideoId != null) {
                videoIds = Collections.singleton(markedVideoId);
            }
        }
        String trimmedText = translatedText.toString().trim();
        final int length = trimmedText.length();
        if (length == 0) {
            return translatedText;
        }
        if (markedVideoId != null && DeArrowTitleIcon.isShownForThumbnail(markedVideoId)) {
            String replacement = OriginalTitleRequest.getIfAvailable(markedVideoId, trimmedText);
            if (replacement != null && replacement.trim().equals(trimmedText)) {
                // The title was replaced when the element was parsed,
                // and is marked to show the DeArrow icon of the thumbnail.
                return missingDeArrowTitleText(titleText(translatedText, translatedText.toString(),
                        showsThumbnail(component, markedVideoId) ? markedVideoId : null), markedVideoId);
            }
        }
        if (markerStart < 0 && DeArrowTitleIcon.isShown(trimmedText)) {
            // The title was replaced when the element was parsed.
            return titleText(translatedText, translatedText.toString(), null);
        }
        if (videoIds == null && component != null && component.startsWith(DESCRIPTION_PANEL_TITLE_IDENTIFIER)) {
            // The element does not include the video id. If its text is the title that the watch page shows,
            // it's replaced as the title of the watch page, even if no request verified it.
            String watchVideoId = openedVideoId;
            if (watchVideoId != null && layoutTitles.containsKey(new LayoutTitle(watchVideoId, trimmedText))) {
                videoIds = Collections.singleton(watchVideoId);
            }
        }

        String videoId = null;
        if (videoIds != null) {
            // The text was found as the title, and is shown as loading until it's verified.
            // The marker can be of another video, such as an element of the opened video parsed
            // before the new video is loaded, so a text that is not the title of the marked video
            // is found as any other text.
            String pendingVideoId = findPendingVerification(videoIds);
            if (pendingVideoId != null) {
                return loadingText(translatedText, pendingVideoId,
                        loading -> new PendingTitleSpan(pendingVideoId, loading));
            }
            videoId = findVerifiedVideoId(videoIds, trimmedText);
            if (videoId == null) {
                // The other titles of the text are fetched again, and the fetching is not yet started.
                // A retry whose candidate is already verified, such as by another element of the video,
                // is not fetched again. Its span would be outdated at once, and the text laid out again
                // in a loop until the retry is done, so the text is found as after the retry instead.
                for (String candidateVideoId : videoIds) {
                    CandidateRetry retry = candidateRetries.get(candidateKey(candidateVideoId));
                    if (retry != null && !retry.started && !retry.done.isDone() && !retry.isVerified()) {
                        return loadingText(translatedText, candidateVideoId,
                                loading -> new RetryTitleSpan(retry, loading));
                    }
                }
                // The title found by the layout of the element is replaced even if no request verified it,
                // unless it's the title of other videos, such as of an element of the opened video
                // parsed before the new video is loaded.
                for (String layoutVideoId : videoIds) {
                    Boolean elementVideoId = layoutTitles.get(new LayoutTitle(layoutVideoId, trimmedText));
                    if (elementVideoId == null || (!elementVideoId && isTitleOfOtherVideos(trimmedText, layoutVideoId))) {
                        continue;
                    }
                    String replacement = OriginalTitleRequest.getIfAvailable(layoutVideoId, trimmedText);
                    if (replacement != null && !replacement.trim().equals(trimmedText)) {
                        loadingStartTimes.remove(layoutVideoId);
                        return missingDeArrowTitleText(titleText(translatedText, replacement,
                                showsThumbnail(component, layoutVideoId) ? layoutVideoId : null), layoutVideoId);
                    }
                }
                CharSequence failedText = failedTitleText(translatedText, videoIds);
                if (failedText != null) {
                    return failedText;
                }
            }
        }
        if (videoId == null && length >= MIN_TITLE_LENGTH && length <= maxTranslatedTitleLength.get()) {
            // Texts without the marker can be any text, such as a comment or a username.
            // Short texts are more likely to be the same as a title by chance.
            videoId = findVideoIdOfTitle(trimmedText, openedVideoId);
        }
        if (videoId == null) {
            // The text can be the title of an element whose title was not yet verified,
            // which is found in the same component for short texts.
            if (component == null && length < MIN_TITLE_LENGTH) {
                return translatedText;
            }
            synchronized (pendingTitleTexts) {
                Set<String> pendingVideoIds = pendingTitleTexts.get((component == null ? "" : component) + '\n' + trimmedText);
                videoIds = pendingVideoIds == null ? null : new HashSet<>(pendingVideoIds);
            }
            if (videoIds == null) {
                return translatedText;
            }
            String pendingVideoId = findPendingVerification(videoIds);
            if (pendingVideoId != null) {
                return spannedText(translatedText, translatedText, new PendingTitleSpan(pendingVideoId, false));
            }
            videoId = findVerifiedVideoId(videoIds, trimmedText);
            if (videoId == null) {
                CharSequence failedText = failedTitleText(translatedText, videoIds);
                return failedText == null ? translatedText : failedText;
            }
        }
        putTranslatedTitle(trimmedText, Collections.emptySet(), videoId);

        // Litho texts are loaded on a single thread, so the title is not waited for.
        String translatedTitle = translatedText.toString();
        if (isChannelName(videoId, translatedTitle.trim())) {
            return translatedText;
        }
        String originalTitle = OriginalTitleRequest.getIfAvailable(videoId, translatedTitle);
        final boolean showsThumbnail = showsThumbnail(component, videoId);
        if (originalTitle == null) {
            if (!OriginalTitleRequest.isPending(videoId)) {
                // The title is not replaced.
                CharSequence shownText = showsThumbnail ? thumbnailIconText(translatedText, videoId) : translatedText;
                if (OriginalTitleRequest.isFailed(videoId)) {
                    return spannedText(shownText, shownText, new FailedTitleSpan(videoId));
                }
                loadingStartTimes.remove(videoId);
                return shownText;
            }
            relayoutWhenFetched(OriginalTitleRequest.fetch(videoId));
            String loadingVideoId = videoId;
            return loadingText(translatedText, videoId, loading -> new LoadingTitleSpan(loadingVideoId, loading));
        }
        loadingStartTimes.remove(videoId);
        if (originalTitle.trim().equals(translatedTitle.trim())) {
            return missingDeArrowTitleText(
                    showsThumbnail ? thumbnailIconText(translatedText, videoId) : translatedText, videoId);
        }

        return missingDeArrowTitleText(
                titleText(translatedText, originalTitle, showsThumbnail ? videoId : null), videoId);
    }

    /**
     * @param component Name of the Litho component of the title, or null if not known.
     * @return If the title of the video is shown with the thumbnail of the video, so the DeArrow icon is also shown
     *         for a replaced thumbnail. The elements of the player show the video instead, so their titles have
     *         the DeArrow icon only before a DeArrow title.
     */
    private static boolean showsThumbnail(@Nullable String component, String videoId) {
        return component == null
                || !(playerComponents.contains(component) || playerTitles.contains(component + '\n' + videoId)
                || component.startsWith(DESCRIPTION_PANEL_TITLE_IDENTIFIER));
    }

    /**
     * Same as {@link #spannedText(CharSequence, CharSequence, LithoRelayoutPatch.RelayoutSpan)}
     * without a relayout span, and shows the DeArrow icon before the title if the title is a DeArrow title,
     * or if the thumbnail of the video is replaced with its DeArrow thumbnail.
     * The original title is shown instead of a DeArrow title if the DeArrow icon of the video was tapped.
     *
     * @param videoId The video of the title, or null to show the icon only before a DeArrow title.
     */
    private static SpannableString titleText(CharSequence text, String title, @Nullable String videoId) {
        String deArrowVideoId = DeArrowTitleIcon.findVideoId(title);
        if (deArrowVideoId != null) {
            String originalTitle = selectedOriginalTitle(deArrowVideoId);
            final boolean showsOriginal = originalTitle != null;
            return iconText(text, showsOriginal ? originalTitle : title,
                    new DeArrowIconSpan(deArrowVideoId, title.trim(), true, showsOriginal));
        }
        if (videoId != null && DeArrowTitleIcon.isShownForThumbnail(videoId)) {
            // Only the thumbnail is toggled, and the title is the same.
            return iconText(text, title, new DeArrowIconSpan(videoId, title.trim(), false,
                    DeArrowTitleIcon.isOriginalBrandingSelected(videoId)));
        }
        return spannedText(text, title, null);
    }

    /**
     * @return The title with the DeArrow icon if the thumbnail of the video is replaced
     *         with its DeArrow thumbnail, or the same title.
     */
    private static CharSequence thumbnailIconText(CharSequence title, String videoId) {
        return DeArrowTitleIcon.isShownForThumbnail(videoId) && !DeArrowTitleIcon.hasIcon(title)
                ? titleText(title, title.toString(), videoId)
                : title;
    }

    /**
     * @return The title with the DeArrow icon before it.
     */
    private static SpannableString iconText(CharSequence text, String title, DeArrowIconSpan iconSpan) {
        // Spans of the entire text are also applied to the icon, such as the color of the text.
        SpannableString spannedTitle = spannedText(text, DeArrowTitleIcon.addIcon(title), null);
        DeArrowTitleIcon.setIconSpans(spannedTitle, iconSpan.showsOriginal, iconSpan);
        return spannedTitle;
    }

    /**
     * @return The text with the other title or icon if its DeArrow icon was tapped meanwhile,
     *         the text with the title that won the vote on the DeArrow titles, or the same text.
     */
    private static CharSequence updatedDeArrowTitle(CharSequence text) {
        DeArrowIconSpan[] spans = ((Spanned) text).getSpans(0, text.length(), DeArrowIconSpan.class);
        if (spans.length == 0 || !spans[0].isOutdated()) {
            return text;
        }
        String changedTitle = spans[0].changedTitle();
        return titleText(text, changedTitle != null ? changedTitle : spans[0].title, spans[0].videoId);
    }

    /**
     * Fetches the titles of the video again after a vote on its DeArrow titles,
     * and lays out the shown titles again when fetched. Can be called on any thread.
     */
    public static void fetchTitlesAgain(String videoId) {
        if (USE_DEARROW) {
            OriginalTitleRequest.fetchAgain(videoId).thenRun(LithoRelayoutPatch::relayoutOutdatedTexts);
        } else {
            DeArrowBrandingRequest.removeFromCache(videoId);
        }
    }

    /**
     * Fetches the original title if it was not fetched before.
     *
     * @return The title as set by the uploader, which is not translated,
     *         or null if the video has no available title, or it failed to fetch.
     */
    public static CompletableFuture<String> fetchOriginalTitle(String videoId) {
        return OriginalTitleRequest.fetchOriginalTitleIfNeeded(videoId);
    }

    /**
     * @return The original title shown instead of the DeArrow title of the video after its DeArrow icon was tapped,
     *         or null if the DeArrow title is shown.
     */
    @Nullable
    private static String selectedOriginalTitle(String videoId) {
        if (!DeArrowTitleIcon.isOriginalBrandingSelected(videoId)) {
            return null;
        }
        OriginalTitleRequest.OriginalVideo original = OriginalTitleRequest.getOriginalIfFetched(videoId);
        return original == null ? null : original.title();
    }

    /**
     * Called on the main thread when the DeArrow icon of a title is tapped.
     * The original title is fetched first if needed, such as when original titles are not restored,
     * and the original thumbnail is shown with the original title.
     *
     * @param isDeArrowTitle If the title is a DeArrow title. Otherwise, only the thumbnail is toggled.
     * @param showsOriginal  If the tapped title shows the original title and thumbnail.
     */
    private static void toggleOriginalBranding(String videoId, boolean isDeArrowTitle, boolean showsOriginal) {
        try {
            if (showsOriginal || !isDeArrowTitle) {
                DeArrowTitleIcon.setOriginalBrandingSelected(videoId, !showsOriginal);
                return;
            }

            OriginalTitleRequest.fetchOriginalTitleIfNeeded(videoId).thenAccept(originalTitle -> {
                if (originalTitle == null) {
                    Logger.printDebug(() -> "No original title to show instead of the DeArrow title of: " + videoId);
                    return;
                }
                DeArrowTitleIcon.setOriginalBrandingSelected(videoId, true);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "toggleOriginalBranding failure", ex);
        }
    }

    /**
     * Only spans that style the entire text can be applied to a different text.
     *
     * @param relayoutSpan Span of the entire new text, or null if none.
     * @return The new text with the spans of the text that style the entire text.
     */
    private static SpannableString spannedText(CharSequence text, CharSequence newText,
                                               @Nullable LithoRelayoutPatch.RelayoutSpan relayoutSpan) {
        SpannableString spannedText = new SpannableString(newText);
        final int newLength = spannedText.length();
        if (newText != text && text instanceof Spanned spanned) {
            final int length = spanned.length();
            for (Object span : spanned.getSpans(0, length, Object.class)) {
                if (spanned.getSpanStart(span) == 0 && spanned.getSpanEnd(span) == length) {
                    spannedText.setSpan(span, 0, newLength, spanned.getSpanFlags(span));
                }
            }
        }
        if (relayoutSpan != null) {
            spannedText.setSpan(relayoutSpan, 0, newLength, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return spannedText;
    }

    /**
     * Replaces the description of the channel header or the description panel when it's laid out,
     * if the original description was not yet fetched when the element was parsed.
     * The loading text is shown until the original description is fetched.
     *
     * @return The original description, the loading text marked to be laid out again,
     *         or null if the text is not a translated channel description, the original description
     *         is the same, or it failed to fetch.
     */
    @Nullable
    private static CharSequence restoreChannelPreview(CharSequence text) {
        if (text.length() > maxTranslatedChannelPreviewLength.get()) {
            return null;
        }

        String translatedText = text.toString();
        ChannelPreview preview = translatedChannelPreviews.get(translatedText.trim());
        if (preview == null) {
            return null;
        }

        String channelId = preview.channelId();
        // A request that failed is fetched again, but the loading text is shown only once,
        // so a failing network does not keep loading.
        final boolean wasPending = OriginalChannelDescriptionRequest.isPending(channelId);
        String originalPreview = getOriginalChannelPreview(channelId);
        if (originalPreview == null) {
            if (!wasPending || !OriginalChannelDescriptionRequest.isPending(channelId)) {
                return null;
            }
            relayoutWhenFetched(OriginalChannelDescriptionRequest.fetch(channelId));
            return spannedText(text, LOADING_TITLE.toString(), new ChannelPreviewSpan(channelId));
        }
        if (originalPreview.equals(preview.translatedDescription())) {
            return null;
        }

        return spannedText(text, translatedText.replace(preview.translatedDescription(), originalPreview), null);
    }

    /**
     * Injection point.
     * <p>
     * Sets the original title of a view that shows the title of a video,
     * such as a video of the playlist panel.
     */
    public static void restoreOriginalTitle(TextView view, String videoId) {
        restoreViewTitle(view, videoId, USE_DEARROW && DeArrowPatch.useDeArrowTitlesForCurrentNavigation(), true);
    }

    /**
     * Same as {@link #restoreOriginalTitle(TextView, String)}, for a view that shows a search result
     * that is not shown by the app, such as a result of another patch. DeArrow titles are used
     * if they are used for the search results.
     */
    public static void restoreSearchResultTitle(TextView view, String videoId) {
        restoreViewTitle(view, videoId, USE_DEARROW && Settings.DEARROW_TITLES_SEARCH.get(), true);
    }

    /**
     * @param useDeArrow If the DeArrow title is used if the video has one.
     * @param showsThumbnail If the view is shown with the thumbnail of the video, so the DeArrow icon is also shown
     *                       for a replaced thumbnail, and not only before a DeArrow title.
     */
    private static void restoreViewTitle(@Nullable TextView view, @Nullable String videoId, boolean useDeArrow,
                                         boolean showsThumbnail) {
        try {
            if (!REPLACE_TITLES || view == null || videoId == null || !(RESTORE_ORIGINAL || useDeArrow)) {
                return;
            }

            CharSequence translatedTitle = view.getText();
            String translatedTitleText = removeTitleMarker(translatedTitle.toString()).trim();
            // Reused views can still show the loading title or a DeArrow title.
            final boolean showsTitle = !translatedTitleText.isEmpty()
                    && !translatedTitleText.equals(LOADING_TITLE.toString())
                    && !DeArrowTitleIcon.hasIcon(translatedTitle);
            if (showsTitle) {
                putTranslatedTitle(translatedTitleText, Collections.emptySet(), videoId);
            }
            String shownTitle = showsTitle ? translatedTitleText : null;

            // Views are reused for other videos, so the title is only set if the view
            // still shows the same video when the title is fetched.
            titleViewVideoIds.put(view, videoId);

            WeakReference<TextView> viewRef = new WeakReference<>(view);
            if (OriginalTitleRequest.getIfAvailable(videoId, shownTitle) == null && OriginalTitleRequest.isPending(videoId)) {
                final long loadingRemaining = loadingRemainingMilliseconds(videoId);
                if (loadingRemaining > 0) {
                    view.setText(LOADING_TITLE.toString());
                    Utils.runOnMainThreadDelayed(() -> {
                        TextView loadingView = viewRef.get();
                        if (loadingView != null && showsTitle && videoId.equals(titleViewVideoIds.get(loadingView))
                                && loadingView.getText().toString().equals(LOADING_TITLE.toString())) {
                            loadingView.setText(translatedTitle);
                        }
                    }, loadingRemaining);
                }
            }

            setViewTitleWhenFetched(viewRef, videoId, useDeArrow, showsThumbnail, translatedTitle, shownTitle);
        } catch (Exception ex) {
            Logger.printException(() -> "restoreOriginalTitle failure", ex);
        }
    }

    /**
     * Sets the title of the view when it's fetched. The view shows the loading title meanwhile,
     * also while the original title that failed to fetch is fetched again, until the maximum number of retries
     * or loading time. After that, the view shows the title of the app, and the title is still fetched again.
     * The title is null if the video has no available title, or if it failed to fetch.
     *
     * @param shownTitle The title shown by the view before it was replaced, or null if it showed another text.
     */
    private static void setViewTitleWhenFetched(WeakReference<TextView> viewRef, String videoId,
                                                boolean useDeArrow, boolean showsThumbnail, CharSequence translatedTitle,
                                                @Nullable String shownTitle) {
        OriginalTitleRequest.fetch(videoId).thenAccept(titles -> Utils.runOnMainThreadNowOrLater(() -> {
            TextView titleView = viewRef.get();
            if (titleView == null || !videoId.equals(titleViewVideoIds.get(titleView))) {
                return;
            }
            String originalTitle = titles.replacement(shownTitle, useDeArrow);
            CharSequence title = originalTitle == null
                    ? (showsThumbnail ? thumbnailIconText(translatedTitle, videoId) : translatedTitle)
                    : titleText(translatedTitle, originalTitle, showsThumbnail ? videoId : null);
            final boolean pending = OriginalTitleRequest.isPending(videoId);
            // The view can be shown later, such as when the app is opened again or a panel is expanded,
            // so the title is still fetched again meanwhile.
            if (originalTitle == null && titleView.isAttachedToWindow()
                    && (pending || OriginalTitleRequest.isFailed(videoId))) {
                retryTitle(titleView, () -> {
                    // The app can set another text meanwhile.
                    String text = titleView.getText().toString();
                    if (text.equals(LOADING_TITLE.toString()) || text.equals(translatedTitle.toString())
                            || text.equals(title.toString())) {
                        setViewTitleWhenFetched(viewRef, videoId, useDeArrow, showsThumbnail, translatedTitle, shownTitle);
                    }
                }, OriginalTitleRequest.retryRemainingMilliseconds(videoId));
                if (pending) {
                    return;
                }
            } else {
                titleViewVideoIds.remove(titleView, videoId);
                loadingStartTimes.remove(videoId);
            }
            // Setting the same text again would notify the text listeners again.
            if (!TextUtils.equals(title, titleView.getText())) {
                titleView.setText(title);
            }
        }));
    }

    /**
     * Sets the title of a view or a media session again after the delay, or as soon as the device is online again.
     *
     * @param target The view or media session. Replaces the retry it already has.
     * @param retry  Called on the main thread.
     */
    private static void retryTitle(Object target, Runnable retry, long delay) {
        titleRetries.put(target, retry);
        Utils.runOnMainThreadDelayed(() -> {
            if (titleRetries.remove(target, retry)) {
                retry.run();
            }
        }, delay + VIEW_TITLE_RETRY_MARGIN_MILLISECONDS);
    }

    /**
     * Injection point.
     * <p>
     * Replaces the translated titles seen before in other views or elements,
     * for a view that shows a title without the video id.
     */
    public static void restoreKnownTitles(TextView view) {
        restoreKnownTitles(view, true);
    }

    /**
     * Injection point.
     * <p>
     * Same as {@link #restoreKnownTitles(TextView)}, for the title of the video information shown on the watch page
     * while the video is loading. The player shows no thumbnail, so the DeArrow icon is shown only before a DeArrow title.
     */
    public static void restoreLoadingVideoTitle(TextView view) {
        restoreKnownTitles(view, false);
    }

    private static void restoreKnownTitles(TextView view, boolean showsThumbnail) {
        // Views can be bound again for other videos, and only need one listener.
        if (view == null || !knownTitleViews.add(view)) {
            return;
        }

        view.addTextChangedListener((AfterTextChanged) text -> {
            if (!REPLACE_TITLES || !replacesTitlesForCurrentNavigation()) {
                return;
            }

            String title = text.toString().trim();
            if (title.equals(LOADING_TITLE.toString()) || DeArrowTitleIcon.hasIcon(text)) {
                return;
            }

            // The title of the element that opened the video can be marked with the video id,
            // such as the title shown on the watch page while the video is loading.
            final int markerStart = findTitleMarker(text);
            String videoId = markerStart >= 0
                    ? decodeTitleMarker(text, markerStart)
                    : findVideoIdOfTitle(title, null);
            if (videoId == null) {
                titleViewVideoIds.remove(view);
                return;
            }

            // The text is replaced before the view is drawn, so a title fetched before,
            // such as the title of the element that opened the video, is not shown translated first.
            restoreViewTitle(view, videoId, USE_DEARROW && DeArrowPatch.useDeArrowTitlesForCurrentNavigation(),
                    showsThumbnail);
        });
    }

    /**
     * Injection point.
     * <p>
     * Replaces the translated title of the media notification.
     *
     * @return The metadata with the title replaced, or the same metadata if the title is not replaced.
     */
    public static MediaMetadata restoreMediaMetadataTitle(MediaSession session, MediaMetadata metadata) {
        try {
            if (!REPLACE_TITLES || metadata == null) {
                return metadata;
            }

            mediaMetadata = metadata;
            mediaSessionRef = new WeakReference<>(session);
            return replaceMediaMetadataTitle(metadata);
        } catch (Exception ex) {
            Logger.printException(() -> "restoreMediaMetadataTitle failure", ex);
            return metadata;
        }
    }

    /**
     * Injection point.
     * <p>
     * Replaces the translated title of a view that shows the title of the opened video,
     * such as the fullscreen engagement overlay (shown by swiping up in fullscreen)
     * and the minimal miniplayer.
     */
    public static void restorePlayerTitle(TextView view) {
        // Views can be set up again, and only need one listener.
        if (view == null || !playerTitleViews.add(view)) {
            return;
        }

        view.addTextChangedListener((AfterTextChanged) text -> {
            // An empty text is not a title, such as the text of the miniplayer while a Short is opened.
            if (!REPLACE_TITLES || Utils.isEmpty(text) || DeArrowTitleIcon.hasIcon(text)
                    || text.toString().equals(LOADING_TITLE.toString())) {
                return;
            }

            // The text is replaced before the view is drawn,
            // so a title fetched before is not shown translated first.
            setPlayerTitle(view, text, null);
        });
    }

    /**
     * @param videoId Video of the title, or null to find it from the text.
     */
    private static void setPlayerTitle(TextView view, CharSequence text, @Nullable String videoId) {
        try {
            // The title is of the video found when the text was set, also when it's fetched after another video
            // was opened, such as a Short opened while the video is in the miniplayer.
            String titleVideoId = videoId == null ? playerTitleVideoId(text.toString()) : videoId;
            if (videoId == null) {
                // The app set the text, so a title fetched later for a text set before is not set,
                // such as the title of the previous video while the title of the new video is loading.
                if (titleVideoId == null) {
                    playerTitleViewVideoIds.remove(view);
                } else {
                    playerTitleViewVideoIds.put(view, titleVideoId);
                }
            }
            if (titleVideoId == null) {
                return;
            }
            String shownTitle = text.toString();
            String replacement = playerTitle(view, shownTitle, titleVideoId, () -> {
                // The view is set again only if it still shows the loading title of this text, or this text.
                String viewText = view.getText().toString();
                if (titleVideoId.equals(playerTitleViewVideoIds.get(view))
                        && (viewText.equals(LOADING_TITLE.toString()) || viewText.equals(shownTitle))) {
                    setPlayerTitle(view, text, titleVideoId);
                }
            });
            if (replacement == null) {
                // The view still shows the loading title if the title fetched is not replaced,
                // such as a title that is already the original title.
                if (view.getText().toString().equals(LOADING_TITLE.toString())) {
                    view.setText(text);
                }
                return;
            }

            // The DeArrow icon is shown only before a DeArrow title, as the player title has no thumbnail.
            CharSequence title = titleText(text, replacement, null);
            if (!TextUtils.equals(title, view.getText())) {
                view.setText(title);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayerTitle failure", ex);
        }
    }

    /**
     * The title is shown as loading until it's fetched, or until the fetch is no longer retried.
     */
    private static MediaMetadata replaceMediaMetadataTitle(MediaMetadata metadata) {
        String title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (title == null || title.isBlank()) {
            return metadata;
        }

        String videoId = playerTitleVideoId(title);
        if (videoId == null) {
            return metadata;
        }
        MediaSession titleSession = mediaSessionRef.get();
        String replacement = playerTitle(titleSession == null ? metadata : titleSession, title, videoId, () -> {
            try {
                MediaSession session = mediaSessionRef.get();
                if (session == null || mediaMetadata != metadata) {
                    return; // The metadata was changed meanwhile.
                }

                MediaMetadata replaced = replaceMediaMetadataTitle(metadata);
                MediaMetadata shown = session.getController().getMetadata();
                // Setting the same title again would update the notification each time the title fails to fetch.
                if (shown == null || !TextUtils.equals(shown.getString(MediaMetadata.METADATA_KEY_TITLE),
                        replaced.getString(MediaMetadata.METADATA_KEY_TITLE))) {
                    session.setMetadata(replaced);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "replaceMediaMetadataTitle failure", ex);
            }
        });
        if (replacement == null) {
            return metadata;
        }

        if (!replacement.equals(LOADING_TITLE.toString())) {
            Logger.printDebug(() -> "Restored media notification title: " + replacement);
        }
        MediaMetadata.Builder builder = new MediaMetadata.Builder(metadata)
                .putString(MediaMetadata.METADATA_KEY_TITLE, replacement);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // The images are not scaled again, as scaling some images fails, such as on YouTube 20.21.
            // The media session scales them when the metadata is set.
            builder.setBitmapDimensionLimit(Integer.MAX_VALUE);
        }
        return builder.build();
    }

    /**
     * @return The video of a title of the opened video shown outside the player, such as the media notification,
     *         or null if the title is of other videos.
     */
    @Nullable
    private static String playerTitleVideoId(String title) {
        // The title is of the opened video, unless the title is of another video.
        String titleVideoId = findVideoIdOfTitle(title.trim(), openedVideoId);
        String videoId = titleVideoId == null ? openedVideoId : titleVideoId;
        if (videoId == null) {
            return null;
        }
        if (titleVideoId == null && isTitleOfOtherVideos(title.trim(), videoId)) {
            // The title is of other videos, such as the next video of a playlist
            // that plays before the new video is loaded.
            return null;
        }
        return videoId;
    }

    /**
     * The title shown by the player, from any navigation, for a title of the opened video
     * shown outside the player, such as the media notification.
     *
     * @param target    View or media session of the title.
     * @param videoId   Video of the title (see {@link #playerTitleVideoId(String)}).
     * @param onFetched Called on the main thread when the title is fetched, failed to fetch and can be fetched again,
     *                  or is shown as loading for too long.
     * @return The title that replaces the title, the loading title until it's fetched, no longer retried
     *         or shown as loading for too long, or null if the title is not replaced.
     */
    @Nullable
    private static String playerTitle(Object target, String title, String videoId, Runnable onFetched) {
        CompletableFuture<OriginalTitleRequest.Titles> future = OriginalTitleRequest.fetch(videoId);
        final boolean fetching = !future.isDone();
        if (fetching) {
            future.whenComplete((result, ex) -> Utils.runOnMainThread(onFetched));
        }
        if (fetching || OriginalTitleRequest.isPending(videoId)) {
            final long loadingRemaining = loadingRemainingMilliseconds(videoId);
            final long retryRemaining = OriginalTitleRequest.retryRemainingMilliseconds(videoId);
            if (loadingRemaining > 0) {
                retryTitle(target, onFetched, fetching ? loadingRemaining : Math.min(loadingRemaining, retryRemaining));
                return LOADING_TITLE.toString();
            }
            if (!fetching) {
                retryTitle(target, onFetched, retryRemaining);
            }
            return null;
        }

        OriginalTitleRequest.Titles titles = future.getNow(null);
        String replacement = titles == null ? null : titles.replacement(title, Settings.DEARROW_TITLES_PLAYER.get());
        if (replacement == null && OriginalTitleRequest.isFailed(videoId)) {
            retryTitle(target, onFetched, OriginalTitleRequest.retryRemainingMilliseconds(videoId));
        } else {
            loadingStartTimes.remove(videoId);
        }
        return replacement == null || replacement.equals(title) ? null : replacement;
    }

    /**
     * @param isShortsDescription If the description is of a Short, which is a single text with its runs
     *                            instead of a list of segments.
     * @return If the description was replaced.
     */
    private static boolean restoreDescription(List<ProtoNode> root, List<ProtoNode> textNodes,
                                              boolean isShortsDescription) {
        String videoId = openedVideoId;
        if (videoId == null) {
            return false;
        }

        // Links of the description are redirects that include the video id.
        for (ProtoNode node : textNodes) {
            Uri uri = Uri.parse(node.getText());
            if (DESCRIPTION_REDIRECT_PATH.equals(uri.getPath()) && uri.getHost() != null
                    && !videoId.equals(uri.getQueryParameter("v"))) {
                return false;
            }
        }

        String originalDescription = OriginalDescriptionRequest.fetchRequestIfNeeded(videoId)
                .getDescriptionIfFetched();
        if (originalDescription == null) {
            Logger.printDebug(() -> "Original description is not yet available for: " + videoId);
            return false;
        }
        if (!isShortsDescription) {
            return OriginalDescription.restore(root, originalDescription);
        }

        ProtoNode description = findShortsDescription(root, null);
        if (description == null || description.decodeUtf8().equals(originalDescription)
                || !isShortsDescriptionOfVideo(textNodes, description.decodeUtf8(), originalDescription, videoId)) {
            return false;
        }
        OriginalDescription.restore(description, originalDescription);
        Logger.printDebug(() -> "Restored description of Short: " + videoId);
        return true;
    }

    /**
     * Adds the video ids of an entity key, which is base64 of a message with the id.
     */
    private static void addKeyVideoIds(String key, Pattern videoIdPattern, Set<String> videoIds) {
        try {
            byte[] decoded = Base64.decode(key.replace("%3D", ""),
                    Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            Matcher matcher = videoIdPattern.matcher(new String(decoded, StandardCharsets.ISO_8859_1));
            while (matcher.find()) {
                videoIds.add(matcher.group(1));
            }
        } catch (IllegalArgumentException ignored) {
            // Not an entity key, such as the name of an icon. Not logged, as elements include many of them.
        }
    }

    /**
     * The description panel does not include the video id, and the opened video can change before
     * the panel is parsed. The keys of the hashtags and links of the description can include the
     * video id, and the hashtags are not translated, so they must be the same in the original description.
     *
     * @return If the description is of the video.
     */
    private static boolean isShortsDescriptionOfVideo(List<ProtoNode> textNodes, String shownDescription,
                                                      String originalDescription, String videoId) {
        Set<String> keyVideoIds = new HashSet<>();
        for (ProtoNode node : textNodes) {
            String text = node.getText();
            if (!ENTITY_KEY_PATTERN.matcher(text).matches()) {
                continue;
            }
            addKeyVideoIds(text, KEY_VIDEO_ID_PATTERN, keyVideoIds);
        }
        if (!keyVideoIds.isEmpty() && !keyVideoIds.contains(videoId)) {
            Logger.printDebug(() -> "Description of Short is of other videos: " + keyVideoIds + " opened: " + videoId);
            return false;
        }

        Set<String> originalHashtags = new HashSet<>();
        Matcher originalMatcher = HASHTAG_PATTERN.matcher(originalDescription.toLowerCase(Locale.ROOT));
        while (originalMatcher.find()) {
            originalHashtags.add(originalMatcher.group());
        }
        Matcher shownMatcher = HASHTAG_PATTERN.matcher(shownDescription.toLowerCase(Locale.ROOT));
        while (shownMatcher.find()) {
            if (!originalHashtags.contains(shownMatcher.group())) {
                String hashtag = shownMatcher.group();
                Logger.printDebug(() -> "Description of Short has hashtag not in the original: " + hashtag);
                return false;
            }
        }
        return true;
    }

    /**
     * The description of a Short is the content of a text, and the other texts of the element
     * are keys, identifiers and names. Paths of the fields depend on the app version.
     *
     * @return The longest content of a text that can be shown, or null if none.
     */
    @Nullable
    private static ProtoNode findShortsDescription(List<ProtoNode> message, @Nullable ProtoNode description) {
        for (ProtoNode field : message) {
            if (field.children != null) {
                description = findShortsDescription(field.children, description);
                continue;
            }
            if (field.getFieldNumber() != OriginalDescription.TEXT_CONTENT_FIELD) {
                continue;
            }
            String text = field.decodeText();
            if (text != null && isLabelCandidate(text) && !ENTITY_KEY_PATTERN.matcher(text).matches()
                    && (description == null || text.length() > description.decodeUtf8().length())) {
                description = field;
            }
        }
        return description;
    }

    /**
     * Lays out the outdated Litho texts again when the request is done, such as the texts
     * that show the loading title, or the translated description preview of a channel.
     * Each request lays out the texts once, including requests made again after a failure.
     */
    private static void relayoutWhenFetched(CompletableFuture<?> request) {
        if (!relayoutRequests.add(request)) {
            return;
        }

        request.thenRun(() -> {
            relayoutRequests.remove(request);
            LithoRelayoutPatch.relayoutOutdatedTexts();
        });
    }

    /**
     * Replaces the description preview of the channel header, and its accessibility label.
     * If the original description is not yet fetched, the preview is replaced
     * by the text hook when the header is laid out again.
     *
     * @return If the preview was replaced.
     */
    private static boolean restoreChannelHeader(List<ProtoNode> textNodes) {
        // The preview is the first line of the description, and the preview message includes
        // the accessibility label of the preview, which includes the start of the preview and other texts.
        // The label is used to find the preview, as the label and the preview texts are localized.
        ProtoNode preview = null;
        ProtoNode label = null;
        int longestPrefix = MIN_TITLE_LENGTH - 1;
        for (ProtoNode node : textNodes) {
            String text = node.getText().trim();
            ProtoNode previewText = node.getParent();
            ProtoNode previewMessage = previewText == null ? null : previewText.getParent();
            // Keys can also be included at the start of other texts of the preview message.
            if (!isLabelCandidate(text) || ENTITY_KEY_PATTERN.matcher(text).matches()
                    || previewMessage == null || previewMessage.children == null) {
                continue;
            }
            for (ProtoNode labelNode : ProtoNode.textNodes(previewMessage.children)) {
                String labelText = labelNode.getText();
                final int prefixLength = previewPrefixLength(labelText, text);
                // The label also includes other texts, such as 'Description' and 'Tap to read more'.
                // Copies of the same text, such as copies of the label, are not a preview and its label.
                if (prefixLength > longestPrefix && prefixLength < labelText.trim().length()) {
                    preview = node;
                    label = labelNode;
                    longestPrefix = prefixLength;
                }
            }
        }
        if (preview == null) {
            Logger.printDebug(() -> "Channel description preview not found");
            return false;
        }

        // The preview message includes the truncation text and the command that opens
        // the description panel of the channel.
        ProtoNode previewMessage = preview.getParent().getParent();
        List<ProtoNode> previewTextNodes = previewMessage == null || previewMessage.children == null
                ? textNodes
                : ProtoNode.textNodes(previewMessage.children);

        String channelId = null;
        for (List<ProtoNode> nodes : List.of(previewTextNodes, textNodes)) {
            for (ProtoNode node : nodes) {
                if (CHANNEL_ID_PATTERN.matcher(node.getText()).matches()) {
                    channelId = node.getText();
                    break;
                }
            }
            if (channelId != null) {
                break;
            }
        }
        if (channelId == null) {
            return false;
        }

        // The preview ends with the localized truncation text that opens the description panel,
        // such as '...more', which is also a text of the preview message.
        // The truncation text is the longest other text of the preview message that ends the preview.
        String shownPreview = preview.getText();
        String translatedPreview = getTranslatedPreview(previewTextNodes, preview, shownPreview);

        openedChannelId = channelId;
        openedChannelPreview = translatedPreview;
        translatedChannelPreviews.put(shownPreview.trim(), new ChannelPreview(channelId, translatedPreview));
        maxTranslatedChannelPreviewLength.accumulateAndGet(shownPreview.length(), Math::max);

        String originalPreview = getOriginalChannelPreview(channelId);
        if (originalPreview == null) {
            relayoutWhenFetched(OriginalChannelDescriptionRequest.fetch(channelId));
            return false;
        }
        if (originalPreview.equals(translatedPreview)) {
            return false;
        }

        OriginalDescription.restore(preview, shownPreview.replace(translatedPreview, originalPreview));

        // Replaces the start of the preview in the accessibility label,
        // which can be truncated, such as 'Description. First line of the descr... Tap to read more.'
        String labelText = label.getText();
        final int prefixLength = previewPrefixLength(labelText, translatedPreview);
        if (prefixLength > 0) {
            final int prefixStart = labelText.indexOf(translatedPreview.substring(0, prefixLength));
            final int originalPreviewLength = originalPreview.length();
            int restoredLength = prefixLength == translatedPreview.length()
                    ? originalPreviewLength
                    : Math.min(prefixLength, originalPreviewLength);
            if (restoredLength < originalPreviewLength
                    && Character.isHighSurrogate(originalPreview.charAt(restoredLength - 1))) {
                restoredLength--;
            }
            label.setText(labelText.substring(0, prefixStart)
                    + originalPreview.substring(0, restoredLength)
                    + labelText.substring(prefixStart + prefixLength));
        }

        String restoredChannelId = channelId;
        Logger.printDebug(() -> "Restored description preview of channel: " + restoredChannelId);
        return true;
    }

    private static String getTranslatedPreview(List<ProtoNode> previewTextNodes, ProtoNode preview, String shownPreview) {
        int truncationLength = 0;
        for (ProtoNode node : previewTextNodes) {
            String text = node.getText();
            final int textLength = text.length();
            if (node != preview && textLength < shownPreview.length() && textLength > truncationLength
                    && shownPreview.endsWith(text) && !text.isBlank()) {
                truncationLength = textLength;
            }
        }
        return shownPreview.substring(0, shownPreview.length() - truncationLength).trim();
    }

    /**
     * @return The length of the start of the preview that the label includes,
     *         or 0 if the label does not include the start of the preview.
     */
    private static int previewPrefixLength(String label, String preview) {
        final int previewLength = preview.length();
        if (previewLength < MIN_TITLE_LENGTH) {
            return 0;
        }
        final int start = label.indexOf(preview.substring(0, MIN_TITLE_LENGTH));
        if (start < 0) {
            return 0;
        }
        final int labelLength = label.length();
        int length = MIN_TITLE_LENGTH;
        while (length < previewLength) {
            if (!(start + length < labelLength
                    && label.charAt(start + length) == preview.charAt(length))) break;
            length++;
        }
        return length;
    }

    /**
     * Replaces the description of the panel opened from the channel header,
     * which starts with the translated preview of the header.
     *
     * @return If the description was replaced.
     */
    private static boolean restoreChannelAbout(List<ProtoNode> root) {
        String channelId = openedChannelId;
        String translatedPreview = openedChannelPreview;
        if (channelId == null || translatedPreview == null) {
            return false;
        }

        String originalDescription = OriginalChannelDescriptionRequest.getIfAvailable(channelId);
        if (originalDescription == null) {
            Logger.printDebug(() -> "Original description is not yet available for channel: " + channelId);
            return false;
        }

        ProtoNode description = findContentStartingWith(root, translatedPreview);
        if (description == null || description.decodeUtf8().trim().equals(originalDescription)) {
            return false;
        }

        OriginalDescription.restore(description, originalDescription);
        Logger.printDebug(() -> "Restored description of channel: " + channelId);
        return true;
    }

    /**
     * Texts with line breaks, such as a description with more than one line, are not text nodes,
     * as control characters are not parsed as text.
     *
     * @return The first length delimited field that is not a message and starts with the text.
     */
    @Nullable
    private static ProtoNode findContentStartingWith(List<ProtoNode> message, String text) {
        for (ProtoNode node : message) {
            List<ProtoNode> children = node.children;
            if (children != null) {
                ProtoNode content = findContentStartingWith(children, text);
                if (content != null) {
                    return content;
                }
            } else if (node.getVarint() == null && node.decodeUtf8().trim().startsWith(text)) {
                return node;
            }
        }
        return null;
    }

    /**
     * @return The first line of the original channel description,
     *         or null if not yet fetched or the channel has no description.
     */
    @Nullable
    private static String getOriginalChannelPreview(String channelId) {
        String description = OriginalChannelDescriptionRequest.getIfAvailable(channelId);
        if (description == null) {
            return null;
        }
        for (String line : description.split("\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                return trimmed;
            }
        }
        return null;
    }

    /**
     * @return If the code point is part of a word in any script: a letter, a digit,
     *         or a combining mark such as the vowel signs of Indic scripts.
     */
    static boolean isWordCodePoint(int codePoint) {
        if (Character.isLetterOrDigit(codePoint)) {
            return true;
        }
        final int type = Character.getType(codePoint);
        return type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK;
    }

    /**
     * Saves the translated title of the video, and the texts that are the title truncated with an ellipsis.
     * Elements can show the title truncated, such as 'Start of the title...', and the entire title
     * in other texts. The truncated title can also be in other texts, such as the accessibility label.
     *
     * @param texts Texts of the element of the title.
     * @return The texts that are the title truncated.
     */
    private static Set<String> putTranslatedTitle(String translatedTitle, Set<String> texts, String videoId) {
        Set<String> truncatedTitles = new HashSet<>();
        for (String text : texts) {
            if (isTruncatedTitle(text, translatedTitle)) {
                truncatedTitles.add(text);
            }
        }

        List<String> titles = new ArrayList<>(truncatedTitles);
        titles.add(translatedTitle);
        for (String title : titles) {
            synchronized (translatedTitles) {
                translatedTitles.computeIfAbsent(title, key -> new HashSet<>()).add(videoId);
            }
            maxTranslatedTitleLength.accumulateAndGet(title.length(), Math::max);
        }
        return truncatedTitles;
    }

    private static boolean isTranslatedTitle(String translatedTitle, String videoId) {
        synchronized (translatedTitles) {
            Set<String> videoIds = translatedTitles.get(translatedTitle);
            return videoIds != null && videoIds.contains(videoId);
        }
    }

    /**
     * The opened video can change before its video id is known, so elements and views
     * of the opened video can show the title of the new video while the video id is of the previous video.
     *
     * @return If the text is a title seen before only for other videos, and is not a verified title of the video.
     */
    private static boolean isTitleOfOtherVideos(String text, String videoId) {
        synchronized (translatedTitles) {
            Set<String> videoIds = translatedTitles.get(text);
            if (videoIds == null || videoIds.contains(videoId)) {
                return false;
            }
        }
        List<String> titles = verifiedTitles(videoId);
        return titles == null || findTitle(videoId, Collections.singleton(text), titles) == null;
    }

    /**
     * @param preferredVideoId Video used if different videos have the title, such as the opened video.
     * @return The video id of the translated title, or null if the title is unknown,
     *         or different videos have the title and none is the preferred video.
     */
    @Nullable
    private static String findVideoIdOfTitle(String translatedTitle, @Nullable String preferredVideoId) {
        synchronized (translatedTitles) {
            Set<String> videoIds = translatedTitles.get(translatedTitle);
            if (videoIds == null) {
                return null;
            }
            if (videoIds.size() == 1) {
                return videoIds.iterator().next();
            }
            return preferredVideoId != null && videoIds.contains(preferredVideoId)
                    ? preferredVideoId
                    : null;
        }
    }

    /**
     * @return The index of the title marker at the end of the text, or -1 if the text has no marker.
     */
    private static int findTitleMarker(CharSequence text) {
        final int markerStart = text.length() - TITLE_MARKER_LENGTH;
        return markerStart >= 0 && text.charAt(markerStart) == TITLE_MARKER_START
                ? markerStart
                : -1;
    }

    /**
     * @return The video id of the title marker, or null if the marker is not valid.
     */
    @Nullable
    private static String decodeTitleMarker(CharSequence text, int markerStart) {
        char[] videoId = new char[VideoInformation.VIDEO_ID_LENGTH];
        int index = markerStart + 1;
        for (int i = 0; i < VideoInformation.VIDEO_ID_LENGTH; i++) {
            int value = 0;
            for (int digit = 0; digit < TITLE_MARKER_DIGITS_PER_CHARACTER; digit++) {
                final int digitValue = text.charAt(index++) - TITLE_MARKER_FIRST_DIGIT;
                if (digitValue < 0 || digitValue > 3) {
                    return null;
                }
                value = (value << 2) | digitValue;
            }
            videoId[i] = VIDEO_ID_CHARACTERS.charAt(value);
        }
        return new String(videoId);
    }

    private static String removeTitleMarker(String text) {
        final int markerStart = findTitleMarker(text);
        return markerStart < 0 ? text : text.substring(0, markerStart);
    }

    /**
     * Marks the texts that are the title with the video id, so the text hook finds the video
     * of the title. Texts that include the title, such as the accessibility label, are not marked.
     *
     * @return If any text was marked.
     */
    private static boolean markTitle(List<ProtoNode> textNodes, String translatedTitle,
                                     Set<String> truncatedTitles, String videoId) {
        boolean marked = false;
        for (ProtoNode node : textNodes) {
            String nodeText = node.getText();
            String text = nodeText.trim();
            if (findTitleMarker(nodeText) < 0 && (text.equals(translatedTitle) || truncatedTitles.contains(text))) {
                // The marker of the video id is added after the title.
                StringBuilder builder = getBuilder(videoId, nodeText);
                node.setText(builder.toString());
                marked = true;
            }
        }
        return marked;
    }

    private static StringBuilder getBuilder(String videoId, String nodeText) {
        StringBuilder builder = new StringBuilder(nodeText.length() + TITLE_MARKER_LENGTH)
                .append(nodeText)
                .append(TITLE_MARKER_START);
        for (int i = 0; i < VideoInformation.VIDEO_ID_LENGTH; i++) {
            final int value = VIDEO_ID_CHARACTERS.indexOf(videoId.charAt(i));
            for (int shift = 2 * (TITLE_MARKER_DIGITS_PER_CHARACTER - 1); shift >= 0; shift -= 2) {
                builder.append((char) (TITLE_MARKER_FIRST_DIGIT + ((value >> shift) & 3)));
            }
        }
        return builder;
    }

    private static void addThumbnailVideoIds(String text, Set<String> videoIds) {
        if (text.contains("/vi")) {
            Matcher matcher = THUMBNAIL_VIDEO_ID_PATTERN.matcher(text);
            while (matcher.find()) {
                videoIds.add(matcher.group(1));
            }
        }
    }

    /**
     * Finds the video ids of the message and all sub messages. Thumbnail urls and video id fields
     * are used, or if the element has no thumbnails then the video ids encoded in entity keys.
     *
     * @param messageVideoIds Message -> video ids, of the message and all sub messages.
     */
    private static Set<String> findVideoIds(List<ProtoNode> message, Set<String> thumbnailVideoIds,
                                            Map<List<ProtoNode>, Set<String>> messageVideoIds) {
        Set<String> videoIds = new HashSet<>();

        for (ProtoNode node : message) {
            List<ProtoNode> children = node.children;
            if (children != null) {
                videoIds.addAll(findVideoIds(children, thumbnailVideoIds, messageVideoIds));
                continue;
            }

            if (!node.isText()) {
                continue;
            }
            String text = node.getText();
            if (!thumbnailVideoIds.isEmpty()) {
                if (thumbnailVideoIds.contains(text)) {
                    videoIds.add(text);
                } else {
                    addThumbnailVideoIds(text, videoIds);
                }
            } else if (ENTITY_KEY_PATTERN.matcher(text).matches()) {
                addKeyVideoIds(text, ENCODED_VIDEO_ID_PATTERN, videoIds);
            }
        }

        messageVideoIds.put(message, videoIds);
        return videoIds;
    }

    /**
     * Restores the title of the largest parts of the message that each show a single video,
     * such as a feed video, a Short in a Shorts shelf, or the watch page title.
     *
     * @return If any title was replaced.
     */
    private static boolean restoreVideoTitles(List<ProtoNode> message,
                                              Map<List<ProtoNode>, Set<String>> messageVideoIds,
                                              String component, Supplier<Set<String>> cardTitles) {
        Set<String> videoIds = messageVideoIds.get(message);
        if (videoIds == null || videoIds.isEmpty()) {
            return false;
        }
        if (videoIds.size() == 1) {
            return restoreVideoTitle(message, videoIds.iterator().next(), true, component, cardTitles);
        }

        boolean modified = false;
        for (ProtoNode node : message) {
            List<ProtoNode> children = node.children;
            if (children == null) {
                continue;
            }
            Set<String> childVideoIds = messageVideoIds.get(children);
            if ((childVideoIds == null || childVideoIds.isEmpty()) && isOpenedVideoTitle(children)) {
                // The title of a Short that links to another video. The title does not include the video id.
                modified |= restoreVideoTitle(children, findMostUsedVideoId(message, videoIds), false,
                        component, cardTitles);
            } else {
                modified |= restoreVideoTitles(children, messageVideoIds, component, cardTitles);
            }
        }
        return modified;
    }

    /**
     * @return If the message includes the title that expands the description.
     */
    private static boolean isOpenedVideoTitle(List<ProtoNode> message) {
        for (ProtoNode node : ProtoNode.textNodes(message)) {
            if (node.getText().equals(DESCRIPTION_BODY_STATE)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The player of a Short includes the video id of the Short for most of its buttons,
     * and the video id of a linked video only for the link.
     *
     * @return The video id that is the text of the most fields of the message.
     */
    private static String findMostUsedVideoId(List<ProtoNode> message, Set<String> videoIds) {
        List<ProtoNode> textNodes = ProtoNode.textNodes(message);
        String mostUsedVideoId = null;
        int mostUses = -1;
        for (String videoId : videoIds) {
            int uses = 0;
            for (ProtoNode node : textNodes) {
                if (node.getText().equals(videoId)) {
                    uses++;
                }
            }
            if (uses > mostUses) {
                mostUses = uses;
                mostUsedVideoId = videoId;
            }
        }
        return mostUsedVideoId;
    }

    /**
     * Replaces the title if a text of the element is verified to be the title.
     * Until the title is verified, the text found as the title is shown as loading.
     *
     * @param elementVideoId If the video id is included in the message. Otherwise, the video
     *                       is the opened video, and only titles of the opened video are found.
     * @param component      Name of the Litho component of the element.
     * @param cardTitles     Video titles in the models of the cards of the element.
     * @return If the title was replaced, or the element was marked.
     */
    private static boolean restoreVideoTitle(List<ProtoNode> message, String videoId,
                                             boolean elementVideoId, String component,
                                             Supplier<Set<String>> cardTitles) {
        List<ProtoNode> textNodes = ProtoNode.textNodes(message);
        for (ProtoNode node : textNodes) {
            if (node.getText().equals(DESCRIPTION_BODY_STATE)) {
                // The title of the opened video, which is shown with the player.
                playerTitles.add(component + '\n' + videoId);
                break;
            }
        }
        // The models of playlists and mixes have no video title.
        final boolean isVideoCard = elementVideoId && !cardTitles.get().isEmpty();
        // Texts of the text nodes without the title markers, and the texts that are not empty.
        List<String> nodeTexts = new ArrayList<>(textNodes.size());
        Set<String> texts = new LinkedHashSet<>();
        for (ProtoNode node : textNodes) {
            String text = removeTitleMarker(node.getText()).trim();
            // Lists use the thumbnail of the first video, but show the list title, such as a playlist
            // or a mix. Their urls include the list, but not the index of a video in the list.
            if (!isVideoCard && text.contains("list=")) {
                try {
                    Uri uri = Uri.parse(text);
                    if (uri.isHierarchical() && uri.getQueryParameter("list") != null
                            && uri.getQueryParameter("index") == null) {
                        return false;
                    }
                } catch (Exception ex) {
                    Logger.printDebug(() -> "restoreVideoTitle failure", ex);
                }
            }
            nodeTexts.add(text);
            if (!text.isEmpty()) {
                texts.add(text);
            }
        }

        return restoreTitle(textNodes, texts, videoId, component, elementVideoId,
                // The title found by the layout of the element, and not only by its text: the title
                // of the opened video that expands the description, the title in the model of the card,
                // or the title that starts the accessibility label.
                () -> {
                    String layoutTitle = videoId.equals(openedVideoId) ? findOpenedVideoTitle(textNodes, texts) : null;
                    if (layoutTitle != null || !elementVideoId) {
                        return layoutTitle;
                    }
                    String cardTitle = findCardTitle(texts, cardTitles.get());
                    return cardTitle == null ? findLabeledCandidateTitle(textNodes, texts, component) : cardTitle;
                },
                () -> findCandidateTitle(textNodes, nodeTexts, texts, videoId, elementVideoId, component, cardTitles),
                title -> {
                    if (elementVideoId) {
                        TitleLayouts.confirmTitle(component, videoId, () -> TitleLayouts.fieldPaths(textNodes), nodeTexts, title);
                    }
                });
    }

    /**
     * Replaces the title if a text of the element is verified to be the title. Until the title
     * is verified, the text found as the title is shown as loading.
     *
     * @param texts             Texts of the element that can be the title.
     * @param elementVideoId    If the video id is included in the element.
     * @param findLayoutTitle   Finds the title by the layout of the element, or null to not find it.
     *                          The title found by the layout is replaced even if no text is verified to be the title.
     * @param findCandidate     Finds the text that can be the title, which is shown as loading until verified.
     * @param onTitleVerified   Called with the text that is verified to be the title, or null if none.
     * @return If the title was replaced, or the element was marked.
     */
    private static boolean restoreTitle(List<ProtoNode> textNodes, Set<String> texts, String videoId,
                                        String component, boolean elementVideoId,
                                        @Nullable Supplier<String> findLayoutTitle,
                                        Supplier<String> findCandidate,
                                        @Nullable Consumer<String> onTitleVerified) {
        requestVerification(videoId, texts);
        List<String> titles = verifiedTitles(videoId);
        String title;
        if (titles != null) {
            title = findTitle(videoId, texts, titles);
        } else {
            // The original title or a title seen before for the video is the title even while other texts
            // of the video are verified, such as another title shown by an element of the opened video,
            // so the title of the opened video that was shown before in a feed is not shown as loading.
            OriginalTitleRequest.OriginalVideo originalVideo = OriginalTitleRequest.getOriginalIfFetched(videoId);
            title = findTitle(videoId, texts, originalVideo == null
                    ? Collections.emptyList()
                    : Collections.singletonList(originalVideo.title()));
        }
        if (Logger.isDebugEnabled()) {
            for (String text : texts) {
                logDamagedText("Text of: " + videoId + " found title: " + title
                        + " verified titles: " + titles, component, text);
            }
        }
        if (title == null) {
            // The titles can be verified before the element was parsed, such as for another element
            // of the video, and the element can show the title auto-translated or in another language.
            if (titles == null) {
                addPendingTitleTexts(texts, videoId, component);
            }
            String candidate = findCandidate.get();
            if (candidate == null || isChannelName(videoId, candidate)) {
                return false;
            }
            final boolean layoutTitle = findLayoutTitle != null && candidate.equals(findLayoutTitle.get());
            // Also marked if the original title failed to fetch, such as while the requests are paused,
            // so the text hook replaces the title when it's fetched again.
            if (requestCandidateTitle(videoId, texts, candidate, 0) || titles == null
                    || OriginalTitleRequest.isFailed(videoId)) {
                if (titles != null) {
                    addPendingTitleTexts(texts, videoId, component);
                }
                if (layoutTitle) {
                    layoutTitles.put(new LayoutTitle(videoId, candidate), elementVideoId);
                }
                return markTitle(textNodes, candidate, Collections.emptySet(), videoId);
            }
            // The video can show a title that no request returns, such as a title tested by the uploader.
            // The title is not saved as a translated title, as no request verified it.
            // A title of other videos is not replaced, such as the title of the next video of a playlist
            // shown by an element of the opened video parsed before the new video is loaded.
            String replacement = layoutTitle && (elementVideoId || !isTitleOfOtherVideos(candidate, videoId))
                    ? OriginalTitleRequest.getIfAvailable(videoId, candidate)
                    : null;
            return replacement != null && !candidate.equals(replacement.trim())
                    && replaceTitle(textNodes, videoId, candidate, Collections.emptySet(), replacement,
                    findLabelOfTitle(candidate, texts));
        }
        if (isChannelName(videoId, title)) {
            return false;
        }
        if (onTitleVerified != null) {
            onTitleVerified.accept(title);
        }

        // Titles are saved even if not replaced, so titles of different videos are known.
        Set<String> truncatedTitles = putTranslatedTitle(title, texts, videoId);
        String originalTitle = OriginalTitleRequest.getIfAvailable(videoId, title);
        if (originalTitle == null
                ? !OriginalTitleRequest.isPending(videoId) && !OriginalTitleRequest.isFailed(videoId)
                : title.equals(originalTitle.trim())) {
            // The title is not replaced. The text hook shows the DeArrow icon of the thumbnail,
            // or the DeArrow title when it's fetched again.
            return (DeArrowTitleIcon.isShownForThumbnail(videoId) || OriginalTitleRequest.isDeArrowFailed(videoId))
                    && markTitle(textNodes, title, truncatedTitles, videoId);
        }
        if (originalTitle == null) {
            // The text hook replaces the title when the element is laid out.
            return markTitle(textNodes, title, truncatedTitles, videoId);
        }
        return replaceTitle(textNodes, videoId, title, truncatedTitles, originalTitle, findLabelOfTitle(title, texts));
    }

    /**
     * The text that can be the title is found in order of reliability: a title seen before
     * for the video, the title of the opened video that expands the description, the title
     * in the model of the card, the title that starts the accessibility label of the video, or the title at the field path learned
     * by {@link TitleLayouts} for the elements without an accessibility label.
     * The opened video title is found before the labeled title, as the element can include
     * other labels that look like a video label, such as the channel label of an artist
     * '@handle, Official Artist Channel' of a Short.
     * The layout of a notification does not show which text is the title.
     * <p>
     * The text is only shown as loading until the title is verified, so it can be another text,
     * such as the name of a product shown with the video.
     *
     * @return The text that can be the title, or null if none.
     */
    @Nullable
    private static String findCandidateTitle(List<ProtoNode> textNodes, List<String> nodeTexts, Set<String> texts,
                                             String videoId, boolean elementVideoId, String component,
                                             Supplier<Set<String>> cardTitles) {
        // The longest text that is a title seen before for the video.
        String title = null;
        synchronized (translatedTitles) {
            for (String text : texts) {
                Set<String> videoIds = translatedTitles.get(text);
                if (videoIds != null && videoIds.contains(videoId)
                        && (title == null || text.length() > title.length())) {
                    title = text;
                }
            }
        }
        if (title == null && component.contains(NOTIFICATION_IDENTIFIER)) {
            // Only a verified title is replaced.
            Logger.printDebug(() -> "Notification has no verified title of: " + videoId + " component: " + component);
            return null;
        }
        if (title == null && !component.startsWith(SHORTS_TOP_BAR_IDENTIFIER)) {
            title = findOpenedVideoTitle(textNodes, texts);
        }
        if (title == null) {
            if (!elementVideoId) {
                return null;
            }

            title = findCardTitle(texts, cardTitles.get());
            if (title == null) {
                title = findLabeledCandidateTitle(textNodes, texts, component);
            }
            if (title == null) {
                // The title at the title path learned for the component.
                List<String> paths = TitleLayouts.fieldPaths(textNodes);
                title = TitleLayouts.findTitle(component, paths, nodeTexts);
                if (title == null || !isLabelCandidate(title) || isChannelHandle(title, texts)) {
                    // Saves the texts of the element, so the title path of the component is learned
                    // if the title is not translated.
                    if (RESTORE_ORIGINAL) {
                        TitleLayouts.addCandidates(component, videoId, paths, nodeTexts);
                        OriginalTitleRequest.OriginalVideo originalVideo = OriginalTitleRequest.getOriginalIfFetched(videoId);
                        if (originalVideo != null) {
                            TitleLayouts.originalTitleFetched(videoId, originalVideo.title());
                        }
                    }
                    return null;
                }
            }
        }
        return isChannelName(videoId, title) ? null : title;
    }

    /**
     * The model of a card shows which text is the title when the card is loaded for the first time,
     * so the translated title is never shown while the title is verified.
     *
     * @return The video titles in the models of the cards of the element. The element is parsed only if used.
     */
    private static Supplier<Set<String>> cardTitles(byte[] bytes) {
        return new Supplier<>() {
            @Nullable
            private Set<String> titles;

            @Override
            public Set<String> get() {
                if (titles == null) {
                    titles = new HashSet<>();
                    try {
                        FeedTitleModels.collect(Element.parseFrom(bytes), titles);
                    } catch (InvalidProtocolBufferException ex) {
                        Logger.printDebug(() -> "Element is not a card", ex);
                    }
                }
                return titles;
            }
        };
    }

    /**
     * @return The text of the video that is the title of a card, or null if none or more than one.
     */
    @Nullable
    private static String findCardTitle(Set<String> texts, Set<String> cardTitles) {
        String title = null;
        for (String cardTitle : cardTitles) {
            String text = cardTitle.trim();
            if (!texts.contains(text) || text.equals(title)) {
                continue;
            }
            if (title != null) {
                return null;
            }
            title = text;
        }
        return title;
    }

    /**
     * @return The title that starts the accessibility label of the video, or null if none.
     */
    @Nullable
    private static String findLabeledCandidateTitle(List<ProtoNode> textNodes, Set<String> texts, String component) {
        String[] labelAndTitle = findLabeledTitle(texts);
        String labeledLabel = labelAndTitle == null ? null : labelAndTitle[0];
        String labeledTitle = labelAndTitle == null ? null : labelAndTitle[1];
        if (labeledTitle == null) {
            return null;
        }
        // The accessibility label of a video is a field of the component that includes the title,
        // such as the lockup of the video. Other components shown with the video can have their own
        // label and title, such as a product: their label is not a field of a component that
        // includes the title of the video.
        List<ProtoNode> titleNodes = new ArrayList<>();
        List<ProtoNode> labelMessages = new ArrayList<>();
        for (ProtoNode node : textNodes) {
            String text = removeTitleMarker(node.getText()).trim();
            if (text.equals(labeledTitle)) {
                titleNodes.add(node);
            } else if (text.equals(labeledLabel) && node.getParent() != null) {
                labelMessages.add(node.getParent());
                if (component.startsWith(LOCKUP_IDENTIFIER)) {
                    // The label is in the renderer context of the view model that includes the title.
                    ProtoNode labelMessage = node.getParent();
                    for (int depth = 0; depth < LOCKUP_LABEL_DEPTH && labelMessage.getParent() != null; depth++) {
                        labelMessage = labelMessage.getParent();
                    }
                    labelMessages.add(labelMessage);
                }
            }
        }
        boolean labelOfTitle = false;
        for (ProtoNode titleNode : titleNodes) {
            for (ProtoNode parent = titleNode.getParent(); parent != null && !labelOfTitle;
                 parent = parent.getParent()) {
                labelOfTitle = labelMessages.contains(parent);
            }
        }
        if (!labelOfTitle) {
            return null;
        }
        // The label of a long title can include the title truncated, and the element the entire title.
        // Texts that include the truncated title with the ellipsis are not the entire title,
        // such as the accessibility label 'Start of the title... - play Short'.
        for (String text : texts) {
            if (isTruncatedTitle(labeledTitle, text) && !text.contains(labeledTitle)) {
                return text;
            }
        }
        return labeledTitle;
    }

    /**
     * Starts fetching the titles that verify which text of an element is the title,
     * if not yet fetched, such as a title removed from the cache. The title in the language
     * of the app is fetched only if the element does not show the original title, which is fetched first.
     *
     * @param texts Texts of the element, or null if not known, such as in the text hook.
     *              The title in the language of the app is then not fetched.
     */
    private static void requestVerification(String videoId, @Nullable Set<String> texts) {
        CompletableFuture<?> originalRequest = OriginalTitleRequest.fetch(videoId);
        if (originalRequest.isDone()) {
            if (texts != null) {
                requestLocalizedTitleIfNeeded(videoId, texts);
            }
        } else {
            if (texts != null) {
                originalRequest.thenRun(() -> requestLocalizedTitleIfNeeded(videoId, texts));
            }
            relayoutWhenFetched(originalRequest);
        }
    }

    private static void requestLocalizedTitleIfNeeded(String videoId, Set<String> texts) {
        OriginalTitleRequest.OriginalVideo originalVideo = OriginalTitleRequest.getOriginalIfFetched(videoId);
        if (originalVideo != null && findTitle(videoId, texts, Collections.singletonList(originalVideo.title())) != null) {
            return;
        }

        if (RequestBackoff.isPaused()) {
            // Not fetched while paused, so the elements loaded meanwhile do not lay out the texts again,
            // such as when scrolling a feed. The texts found as the title are fetched again later.
            return;
        }
        CompletableFuture<String> request = LocalizedTitleRequest.fetch(videoId);
        if (!localizedTitleRequests.add(request)) {
            return;
        }
        String language = Locale.getDefault().toLanguageTag();
        request.thenAccept(localizedTitle -> {
            localizedTitleRequests.remove(request);
            // Other elements can show the title without the video id, such as the player overlay.
            if (localizedTitle != null && language.equals(titlesLanguage)) {
                putTranslatedTitle(localizedTitle.trim(), Collections.emptySet(), videoId);
            }
            LithoRelayoutPatch.relayoutOutdatedTexts();
        });
    }

    /**
     * Starts fetching the other titles that the text found as the title can be, if no text of the
     * element is the original title or the title in the language of the app, which are fetched first:
     * the title shown in the lists, and then the title in the language of the text.
     * The titles of each text found as the title of the video are fetched once, or again if they
     * failed to fetch because of network errors.
     *
     * @param texts   Texts of the element.
     * @param retries Number of times the titles were fetched again after failing to fetch.
     * @return If the other titles of the text are being fetched.
     */
    private static boolean requestCandidateTitle(String videoId, Set<String> texts, String candidate,
                                                 int retries) {
        Map<String, CompletableFuture<String>> requests = candidateTitleRequests.computeIfAbsent(
                candidateKey(videoId),
                key -> Collections.synchronizedMap(
                        Utils.createSizeRestrictedMap(MAX_CANDIDATE_REQUESTS_PER_VIDEO)));
        CompletableFuture<String> request;
        synchronized (requests) {
            request = requests.get(candidate);
            if (request != null) {
                return !request.isDone();
            }
            request = new CompletableFuture<>();
            requests.put(candidate, request);
        }

        CompletableFuture<String> candidateRequest = request;
        CandidateRetry waitingRetry = candidateRetries.get(candidateKey(videoId));
        if (waitingRetry != null && !waitingRetry.started && waitingRetry.candidate.equals(candidate)) {
            // The element was loaded again before the retry, such as after it was scrolled off-screen,
            // so the text is no longer shown as loading for the retry once this request is done.
            candidateRequest.whenComplete((title, ex) -> waitingRetry.done.complete(null));
        }
        List<String> elementTexts = new ArrayList<>(texts);
        OriginalTitleRequest.fetch(videoId).thenComposeAsync(titles -> {
            OriginalTitleRequest.OriginalVideo originalVideo = OriginalTitleRequest.getOriginalIfFetched(videoId);
            if (originalVideo != null && findTitle(videoId, elementTexts,
                    Collections.singletonList(originalVideo.title())) != null) {
                return CompletableFuture.completedFuture(false);
            }
            // The title in the language of the app is already fetched or being fetched.
            return LocalizedTitleRequest.fetch(videoId).thenCompose(localizedTitle -> {
                if (localizedTitle != null && findTitle(videoId, elementTexts,
                        Collections.singletonList(localizedTitle)) != null) {
                    return CompletableFuture.completedFuture(false);
                }
                return LocalizedTitleRequest.fetchListTitle(videoId).thenCompose(listTitle -> {
                    if (listTitle != null && findTitle(videoId, elementTexts,
                            Collections.singletonList(listTitle)) != null) {
                        Logger.printDebug(() -> "Title shown in the lists of: " + videoId + " is: " + listTitle);
                        candidateRequest.complete(listTitle);
                        return CompletableFuture.completedFuture(true);
                    }
                    return LocalizedTitleRequest.fetchInLanguageOf(videoId, candidate).thenCompose(title -> {
                        if (title != null && findTitle(videoId, elementTexts,
                                Collections.singletonList(title)) != null) {
                            candidateRequest.complete(title);
                            return CompletableFuture.completedFuture(true);
                        }
                        // The language of the text is not always detected on the device, and the title
                        // can be auto-translated to the language of a search, so the title is searched.
                        return LocalizedTitleRequest.fetchSearchTitle(videoId, candidate).thenApply(searchTitle -> {
                            if (searchTitle != null) {
                                Logger.printDebug(() -> "Title shown in the search of the text of: " + videoId
                                        + " is: " + searchTitle);
                            } else if (localizedTitle == null && LocalizedTitleRequest.getRequest(videoId) == null) {
                                // The title in the language of the app failed to fetch, and can be the text.
                                throw new CompletionException(new IOException("Could not fetch localized title"));
                            }
                            candidateRequest.complete(searchTitle);
                            return true;
                        });
                    });
                });
            });
        }, Utils::runOnBackgroundThread).whenComplete((fetched, ex) -> {
            if (ex == null) {
                if (!fetched) {
                    // The element shows the original title or the title in the language of the app,
                    // so other elements of the video can still show the title in another language.
                    requests.remove(candidate, candidateRequest);
                    candidateRequest.complete(null);
                }
                return;
            }
            Throwable cause = ex instanceof CompletionException && ex.getCause() != null ? ex.getCause() : ex;
            if (cause instanceof IOException ioException) {
                Logger.printInfo(() -> "Could not fetch other titles of: " + videoId, ioException);
                retryCandidateTitle(videoId, texts, candidate, retries, requests, candidateRequest);
            } else {
                Logger.printException(() -> "requestCandidateTitle failure", cause);
            }
            candidateRequest.complete(null);
        });

        if (candidateRequest.isDone()) {
            return false;
        }
        relayoutWhenFetched(candidateRequest);
        return true;
    }

    private static String candidateKey(String videoId) {
        return videoId + ' ' + Locale.getDefault().toLanguageTag();
    }

    /**
     * Fetches again the other titles of a text that failed to fetch, only if the text is shown,
     * so the elements scrolled off-screen do not fetch at the same time. The text is shown as loading
     * until the title is verified. After the maximum number of retries, or while the requests to the server
     * are paused for longer than a retry, such as after too many requests, the text shows the title of the app,
     * and the titles are fetched again only when the element is loaded again after the pause.
     */
    private static void retryCandidateTitle(String videoId, Set<String> texts, String candidate, int retries,
                                            Map<String, CompletableFuture<String>> requests,
                                            CompletableFuture<String> failedRequest) {
        final long delay = Math.max(CANDIDATE_RETRY_MILLISECONDS, RequestBackoff.pauseRemainingMilliseconds());
        if (retries >= MAX_CANDIDATE_RETRIES || delay > CANDIDATE_RETRY_MILLISECONDS) {
            Utils.runOnMainThreadDelayed(() -> requests.remove(candidate, failedRequest), delay);
            return;
        }

        CandidateRetry retry = new CandidateRetry(videoId, texts, candidate, retries, requests, failedRequest);
        NetworkReconnect.runWhenOnline(RETRY_FAILED_TITLES);
        // Saved before the failed request is done, so the texts laid out again find the retry.
        candidateRetries.put(candidateKey(videoId), retry);
        final long retryTime = System.currentTimeMillis() + delay;
        Utils.runOnMainThreadNowOrLater(() -> {
            retry.retryTime = retryTime;
            pendingRetries.add(retry);
            if (pendingRetries.size() > MAX_PENDING_RETRIES) {
                cancelRetry(pendingRetries.remove(0));
            }
            scheduleRetryCheck();
        });
    }

    /**
     * Checks the pending retries when the next one can be fetched again.
     * Must be called on the main thread.
     */
    private static void scheduleRetryCheck() {
        long checkTime = Long.MAX_VALUE;
        for (CandidateRetry retry : pendingRetries) {
            checkTime = Math.min(checkTime, retry.retryTime);
        }
        if (checkTime == Long.MAX_VALUE) {
            return;
        }
        if (retryCheckTime != 0 && retryCheckTime <= checkTime) {
            return;
        }
        retryCheckTime = checkTime;
        Utils.runOnMainThreadDelayed(RestoreOriginalTitlesPatch::checkPendingRetries,
                Math.max(0, checkTime - System.currentTimeMillis()));
    }

    /**
     * Fetches again the other titles of the texts that can be fetched again and are shown,
     * and keeps the others until they are shown again. While the requests to the server are paused,
     * which is longer than a retry, the texts are no longer shown as loading and show the title of the app.
     * Must be called on the main thread.
     */
    private static void checkPendingRetries() {
        retryCheckTime = 0;
        try {
            if (RequestBackoff.isPaused()) {
                List<CandidateRetry> cancelledRetries = new ArrayList<>(pendingRetries);
                pendingRetries.clear();
                for (CandidateRetry retry : cancelledRetries) {
                    cancelRetry(retry);
                }
                return;
            }
            final long now = System.currentTimeMillis();
            List<CandidateRetry> readyRetries = new ArrayList<>();
            Iterator<CandidateRetry> iterator = pendingRetries.iterator();
            while (iterator.hasNext()) {
                CandidateRetry retry = iterator.next();
                if (now >= retry.retryTime) {
                    iterator.remove();
                    // Loading the element again also fetches the titles again, such as after it's no longer shown.
                    retry.requests.remove(retry.candidate, retry.failedRequest);
                    readyRetries.add(retry);
                }
            }
            if (!readyRetries.isEmpty()) {
                startShownRetries(readyRetries, true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "checkPendingRetries failure", ex);
        } finally {
            scheduleRetryCheck();
        }
    }

    /**
     * Litho texts show the span of the last retry of the video. RenderNext does not lay out a loading text again,
     * so its texts can still show the span they had before the titles failed to fetch.
     * Must be called on the main thread.
     */
    private static Set<String> findShownUnverifiedVideoIds() {
        Set<String> videoIds = new HashSet<>();
        for (UnverifiedTitleSpan span : LithoRelayoutPatch.findShownSpans(UnverifiedTitleSpan.class)) {
            videoIds.add(span.videoId());
        }
        return videoIds;
    }

    /**
     * Fetches again the other titles of the texts that are shown, together with the other waiting texts
     * of the same videos, as the title of a video is shown as loading until the other titles of all the
     * texts of the video are fetched. The texts that are not shown are kept until they are shown again.
     * The shown texts are found once for all the retries, so the check does not slow down the app.
     * Must be called on the main thread.
     *
     * @param hideNotShown If the retries that are not shown are kept until they are shown again.
     */
    private static void startShownRetries(List<CandidateRetry> retries, boolean hideNotShown) {
        Set<String> shownVideoIds = findShownUnverifiedVideoIds();

        Set<String> startedVideoIds = new HashSet<>();
        for (CandidateRetry retry : retries) {
            if (retry.isVerified()) {
                // Verified meanwhile, so the text shows the title without fetching again.
                retry.done.complete(null);
            } else if (shownVideoIds.contains(retry.videoId)) {
                startedVideoIds.add(retry.videoId);
                startRetry(retry);
            } else if (hideNotShown) {
                Logger.printDebug(() -> "Title of: " + retry.videoId + " is not shown, fetched again when shown");
                hiddenRetries.add(retry);
                if (hiddenRetries.size() > MAX_PENDING_RETRIES) {
                    cancelRetry(hiddenRetries.remove(0));
                }
                LithoRelayoutPatch.setLithoViewMeasuredListener(RestoreOriginalTitlesPatch::onLithoViewMeasured);
                if (!hiddenRetriesLifecycleCallbacksRegistered) {
                    hiddenRetriesLifecycleCallbacksRegistered = true;
                    ((Application) Utils.getContext().getApplicationContext())
                            .registerActivityLifecycleCallbacks(HIDDEN_RETRIES_LIFECYCLE_CALLBACKS);
                }
            }
        }
        if (startedVideoIds.isEmpty()) {
            return;
        }
        for (List<CandidateRetry> waitingRetries : Arrays.asList(pendingRetries, hiddenRetries)) {
            Iterator<CandidateRetry> iterator = waitingRetries.iterator();
            while (iterator.hasNext()) {
                CandidateRetry retry = iterator.next();
                if (startedVideoIds.contains(retry.videoId)) {
                    iterator.remove();
                    retry.requests.remove(retry.candidate, retry.failedRequest);
                    startRetry(retry);
                }
            }
        }
        if (hiddenRetries.isEmpty()) {
            LithoRelayoutPatch.setLithoViewMeasuredListener(null);
        }
    }

    /**
     * The titles are no longer fetched again, so the text shows the title of the app,
     * and the titles are fetched again only when the element is loaded again.
     */
    private static void cancelRetry(CandidateRetry retry) {
        retry.requests.remove(retry.candidate, retry.failedRequest);
        retry.done.complete(null);
        // No request is done when the retry is cancelled, so its loading texts are laid out again here.
        LithoRelayoutPatch.relayoutOutdatedTexts();
    }

    /**
     * Called on the main thread when a Litho view is measured or a RenderNext text is drawn,
     * while any retry is hidden.
     */
    private static void onLithoViewMeasured() {
        if (!hiddenRetryCheckScheduled) {
            hiddenRetryCheckScheduled = true;
            Utils.runOnMainThreadDelayed(RestoreOriginalTitlesPatch::checkHiddenRetries,
                    HIDDEN_RETRY_CHECK_DELAY_MILLISECONDS);
        }
    }

    /**
     * Fetches again the other titles of the hidden texts that are shown again.
     * While the requests are paused, the texts shown again show the title of the app.
     * Must be called on the main thread.
     */
    private static void checkHiddenRetries() {
        hiddenRetryCheckScheduled = false;
        try {
            if (hiddenRetries.isEmpty()) {
                LithoRelayoutPatch.setLithoViewMeasuredListener(null);
                return;
            }
            Set<String> shownVideoIds = findShownUnverifiedVideoIds();
            List<CandidateRetry> shownRetries = new ArrayList<>();
            Iterator<CandidateRetry> iterator = hiddenRetries.iterator();
            while (iterator.hasNext()) {
                CandidateRetry retry = iterator.next();
                if (shownVideoIds.contains(retry.videoId)) {
                    iterator.remove();
                    shownRetries.add(retry);
                }
            }
            if (shownRetries.isEmpty()) {
                return;
            }
            if (RequestBackoff.isPaused()) {
                for (CandidateRetry retry : shownRetries) {
                    cancelRetry(retry);
                }
            } else {
                for (CandidateRetry retry : shownRetries) {
                    Logger.printDebug(() -> "Title of: " + retry.videoId + " is shown again, fetching again");
                }
                startShownRetries(shownRetries, false);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "checkHiddenRetries failure", ex);
        } finally {
            if (hiddenRetries.isEmpty()) {
                LithoRelayoutPatch.setLithoViewMeasuredListener(null);
            }
        }
    }

    /**
     * Must be called on the main thread.
     */
    private static void startRetry(CandidateRetry retry) {
        retry.started = true;
        Utils.runOnBackgroundThread(() -> {
            requestCandidateTitle(retry.videoId, retry.texts, retry.candidate, retry.retries + 1);
            Map<String, CompletableFuture<String>> requests = candidateTitleRequests.get(candidateKey(retry.videoId));
            CompletableFuture<String> request = requests == null ? null : requests.get(retry.candidate);
            if (request == null) {
                retry.done.complete(null);
            } else {
                request.whenComplete((title, ex) -> retry.done.complete(null));
            }
            // The text shows the loading text until the title is verified.
            LithoRelayoutPatch.relayoutOutdatedTexts();
        });
    }

    /**
     * @return The titles that a text can be if it's the title of the video: the original title,
     *         the title in the language of the app if it was fetched, and the other titles of the texts
     *         found as the title that were fetched. Null if the titles are being fetched.
     */
    @Nullable
    private static List<String> verifiedTitles(String videoId) {
        if (OriginalTitleRequest.isPending(videoId) || LocalizedTitleRequest.isPending(videoId)) {
            return null;
        }
        List<String> candidateTitles = null;
        Map<String, CompletableFuture<String>> candidateRequests = candidateTitleRequests.get(candidateKey(videoId));
        if (candidateRequests != null) {
            synchronized (candidateRequests) {
                for (CompletableFuture<String> request : candidateRequests.values()) {
                    if (!request.isDone()) {
                        return null;
                    }
                    String title = request.getNow(null);
                    if (title != null) {
                        if (candidateTitles == null) {
                            candidateTitles = new ArrayList<>(1);
                        }
                        candidateTitles.add(title);
                    }
                }
            }
        }

        List<String> titles = new ArrayList<>(3);
        OriginalTitleRequest.OriginalVideo originalVideo = OriginalTitleRequest.getOriginalIfFetched(videoId);
        if (originalVideo != null) {
            titles.add(originalVideo.title());
        }
        CompletableFuture<String> localizedRequest = LocalizedTitleRequest.getRequest(videoId);
        String localizedTitle = localizedRequest == null ? null : localizedRequest.getNow(null);
        if (localizedTitle != null) {
            titles.add(localizedTitle);
        }
        if (candidateTitles != null) {
            titles.addAll(candidateTitles);
        }
        return titles;
    }

    /**
     * Elements can show the title truncated, such as 'Start of the title...',
     * or with damaged emojis, which match any emojis of the title.
     *
     * @param titles Titles that the text can be, from {@link #verifiedTitles(String)}.
     * @return The text that is a title seen before for the video or one of the titles,
     *         preferring the entire title to a truncated title, or null if none.
     */
    @Nullable
    private static String findTitle(String videoId, Collection<String> texts, List<String> titles) {
        List<String> normalizedTitles = new ArrayList<>(titles.size());
        for (String title : titles) {
            normalizedTitles.add(normalizeTitle(title));
        }

        String bestTitle = null;
        int bestRank = 0;
        for (String text : texts) {
            if (text.isEmpty()) {
                continue;
            }
            String normalizedText = normalizeTitle(text);
            final boolean damagedText = normalizedText.indexOf('\uFFFD') >= 0;
            if (damagedText) {
                normalizedText = DAMAGED_CHARACTERS_PATTERN.matcher(normalizedText).replaceAll("\uFFFD");
            }
            int rank = 0;
            for (String title : normalizedTitles) {
                if (damagedText) {
                    title = DAMAGED_CHARACTERS_PATTERN.matcher(title).replaceAll("\uFFFD");
                }
                if (normalizedText.equals(title)) {
                    rank = 2;
                    break;
                }
                if (isTruncatedTitle(normalizedText, title)) {
                    rank = 1;
                }
            }
            if (rank == 0 && isTranslatedTitle(text, videoId)) {
                rank = 1;
            }
            if (rank > bestRank || (rank > 0 && rank == bestRank && text.length() > bestTitle.length())) {
                bestTitle = text;
                bestRank = rank;
            }
        }
        return bestTitle;
    }

    /**
     * Titles of the responses and of the elements can have different invisible characters,
     * such as the bidirectional marks of right to left languages, different spaces,
     * and different forms of the same characters, such as the precomposed and decomposed
     * forms of the Devanagari letters with a nukta, or the full width forms of punctuation.
     *
     * @return The title in the compatibility composed form, without format characters,
     *         and with single spaces.
     */
    private static String normalizeTitle(String title) {
        return CopyTextPatch.normalize(Normalizer.normalize(title, Normalizer.Form.NFKC));
    }

    /**
     * Saves the texts of an element whose title is not yet verified, so the text hook replaces
     * the text that is the title when the title is verified. Texts are saved with the component
     * of the element, as other components can show the same text, such as a comment.
     * Texts of elements without a component are saved only if they are not short.
     */
    private static void addPendingTitleTexts(Set<String> texts, String videoId, String component) {
        for (String text : texts) {
            if (!isLabelCandidate(text) || (component.isEmpty() && text.length() < MIN_TITLE_LENGTH)) {
                continue;
            }
            synchronized (pendingTitleTexts) {
                pendingTitleTexts.computeIfAbsent(component + '\n' + text, key -> new HashSet<>()).add(videoId);
            }
        }
    }

    /**
     * Starts fetching the titles that verify the text if not yet fetched.
     *
     * @return A video whose title is being verified, or null if the titles of all the videos are verified.
     */
    @Nullable
    private static String findPendingVerification(Set<String> videoIds) {
        String pendingVideoId = null;
        for (String videoId : videoIds) {
            requestVerification(videoId, null);
            if (verifiedTitles(videoId) == null) {
                pendingVideoId = videoId;
            }
        }
        return pendingVideoId;
    }

    /**
     * The Litho text does not show which element it's of, so the text is the title only if
     * it's the title of all the videos whose elements show the text, and the titles have the same
     * replacement, such as Shorts with the same title. A text that is the title of a video and
     * another text of an element of another video is not replaced, such as a short title that is
     * the same as the name of a channel.
     *
     * @param videoIds Videos whose titles are verified.
     * @return The video id of the title, or null if the text is not the title of all the videos.
     */
    @Nullable
    private static String findVerifiedVideoId(Set<String> videoIds, String text) {
        String videoId = null;
        String replacement = null;
        for (String id : videoIds) {
            List<String> titles = verifiedTitles(id);
            if (titles == null || findTitle(id, Collections.singleton(text), titles) == null) {
                return null;
            }
            String idReplacement = OriginalTitleRequest.getIfAvailable(id, text);
            if (videoId == null) {
                videoId = id;
                replacement = idReplacement;
            } else if (replacement == null || !replacement.equals(idReplacement)) {
                return null;
            }
        }
        return videoId;
    }

    /**
     * The link of a Short to a related video includes the video id as a text, and not in a thumbnail
     * or in a key, so the video of the element is the Short. The texts of the link are the video id,
     * the title and the accessibility id of the link, in this order and in the same message.
     * Other texts of the element can look like a video id, such as 'shortswatch',
     * so the texts are found by their order and not by their pattern only.
     *
     * @return If any title was replaced.
     */
    private static boolean restoreLinkedVideoTitles(List<ProtoNode> textNodes, String component) {
        boolean modified = false;
        for (int i = 2, size = textNodes.size(); i < size; i++) {
            ProtoNode linkNode = textNodes.get(i);
            if (!SHORTS_VIDEO_LINK_ID.equals(linkNode.getText())) {
                continue;
            }
            ProtoNode titleNode = textNodes.get(i - 1);
            String title = removeTitleMarker(titleNode.getText()).trim();
            // Keys can be between the video id and the title.
            ProtoNode videoIdNode = null;
            for (int j = i - 2; j >= Math.max(0, i - 1 - LINK_MAX_TEXTS_BEFORE_TITLE); j--) {
                ProtoNode candidate = textNodes.get(j);
                if (VideoInformation.isVideoId(candidate.getText().trim())) {
                    videoIdNode = candidate;
                    break;
                }
            }
            if (videoIdNode != null && isLabelCandidate(title)
                    && isNearby(linkNode, titleNode) && isNearby(linkNode, videoIdNode)) {
                modified |= restoreTitle(Arrays.asList(videoIdNode, titleNode, linkNode),
                        Collections.singleton(title), videoIdNode.getText().trim(), component, true,
                        // The title of the link, between the video id and the id of the link.
                        () -> title, () -> title, null);
            }
        }
        return modified;
    }

    /**
     * Maximum number of texts of a link of a Short before its title, to find the video id.
     */
    private static final int LINK_MAX_TEXTS_BEFORE_TITLE = 3;

    /**
     * Fields of the same small component, such as a link, have a common ancestor within a few levels.
     */
    private static final int NEARBY_ANCESTOR_LEVELS = 6;

    /**
     * @return If the fields have a common ancestor within a few levels of both.
     */
    private static boolean isNearby(ProtoNode first, ProtoNode second) {
        Set<ProtoNode> ancestors = Collections.newSetFromMap(new IdentityHashMap<>());
        ProtoNode ancestor = first.getParent();
        for (int level = 0; ancestor != null && level < NEARBY_ANCESTOR_LEVELS; level++) {
            ancestors.add(ancestor);
            ancestor = ancestor.getParent();
        }
        ancestor = second.getParent();
        for (int level = 0; ancestor != null && level < NEARBY_ANCESTOR_LEVELS; level++) {
            if (ancestors.contains(ancestor)) {
                return true;
            }
            ancestor = ancestor.getParent();
        }
        return false;
    }

    /**
     * The accessibility label of a video starts with the title, and can include
     * the other texts of the video (duration, channel, views, date).
     * Texts that contain other texts are tried as the label, starting with the texts
     * that contain the most other texts. Keys and identifiers are ignored,
     * as they can contain other short keys.
     *
     * @return The accessibility label and the title, or null if not found.
     */
    @Nullable
    private static String[] findLabeledTitle(Set<String> texts) {
        List<String> candidates = new ArrayList<>();
        for (String text : texts) {
            if (isLabelCandidate(text)) {
                candidates.add(text);
            }
        }

        List<Map.Entry<String, Integer>> labels = getLabels(candidates);
        // Labels of some languages do not start with the title, so these labels are tried
        // only if no label starts with the title.
        for (boolean afterColon : new boolean[]{false, true}) {
            for (Map.Entry<String, Integer> entry : labels) {
                String label = entry.getKey();
                String title = findTitleOfLabel(label, texts, afterColon);
                if (title != null) {
                    return new String[]{label, title};
                }
            }
        }
        return null;
    }

    private static List<Map.Entry<String, Integer>> getLabels(List<String> candidates) {
        Map<String, Integer> containedCounts = new HashMap<>();
        for (String text : candidates) {
            final int length = text.length();
            int containedCount = 0;
            for (String other : candidates) {
                if (other.length() < length && text.contains(other)) {
                    containedCount++;
                }
            }
            if (containedCount > 0) {
                containedCounts.put(text, containedCount);
            }
        }

        List<Map.Entry<String, Integer>> labels = new ArrayList<>(containedCounts.entrySet());
        labels.sort((a, b) -> {
            final int countComparison = Integer.compare(b.getValue(), a.getValue());
            return countComparison != 0
                    ? countComparison
                    : Integer.compare(b.getKey().length(), a.getKey().length());
        });
        return labels;
    }

    /**
     * @return The longest accessibility label that starts with the title, or null if none.
     */
    @Nullable
    private static String findLabelOfTitle(String title, Set<String> texts) {
        final int titleLength = title.length();
        String label = null;
        for (String text : texts) {
            if (text.length() > titleLength && text.startsWith(title) && isFollowedBySeparator(text, titleLength)
                    && (label == null || text.length() > label.length())) {
                label = text;
            }
        }
        return label;
    }

    /**
     * Elements without an accessibility label can have other texts that start with a text,
     * such as the views and date 'Views - Date', or a title that starts with the channel name
     * 'Channel - Song'. The accessibility label of a video also includes the other texts
     * of the video after the title, such as the channel or the views.
     * The accessibility label of a channel includes the channel handle after the channel name.
     * The accessibility label of a Short can include only the title and the action to play it,
     * such as 'Title - play Short' of a Short without views or with a long title.
     *
     * @param afterColon If the title follows a colon instead of starting the label, as the labels
     *                   of some languages, such as the Russian label that translates to
     *                   'Play video "Duration" - on channel "Channel"; - duration: Title - Channel - Views - Date'.
     * @return The title, which is the longest text that starts the accessibility label
     *         and is followed by a punctuation separator, such as 'Title - 10 minutes'.
     *         Any text can be the title, including titles that look like keys such as 'a-ha'.
     *         Null if not found, or if the label is not the accessibility label of the video.
     */
    @Nullable
    private static String findTitleOfLabel(String label, Set<String> texts, boolean afterColon) {
        String title = null;
        int titleStart = 0;
        int titleLength = 0;
        for (String text : texts) {
            final int length = text.length();
            if (length <= titleLength || length >= label.length() || isChannelHandle(text, texts)) {
                continue;
            }
            int start = afterColon ? label.indexOf(text) : (label.startsWith(text) ? 0 : -1);
            while (start >= 0 && !(isFollowedBySeparator(label, start + length)
                    && (!afterColon || isPrecededByColon(label, start)))) {
                start = afterColon ? label.indexOf(text, start + 1) : -1;
            }
            if (start >= 0) {
                title = text;
                titleStart = start;
                titleLength = length;
            }
        }
        if (title == null) {
            return null;
        }

        String otherTexts = label.substring(0, titleStart) + label.substring(titleStart + titleLength);
        boolean includesOtherText = false;
        boolean isShort = false;
        for (String text : texts) {
            if (text.startsWith(SHORTS_ITEM_KEY_PREFIX)) {
                isShort = true;
            }
            if (text.length() < 2 || text.length() >= label.length() || !otherTexts.contains(text)
                    || title.contains(text) || !isLabelCandidate(text)) {
                continue;
            }
            if (isChannelHandle(text, texts)) {
                return null;
            }
            includesOtherText = true;
        }
        return includesOtherText || isShort ? title : null;
    }

    /**
     * @return If the text at the index, after any whitespace, starts with a punctuation character.
     *         Texts followed by words, such as '10 views', are not titles of the label.
     */
    private static boolean isFollowedBySeparator(String label, int index) {
        final int labelLength = label.length();
        while (index < labelLength && Character.isWhitespace(label.charAt(index))) {
            index++;
        }
        return index < labelLength && !isWordCodePoint(label.codePointAt(index));
    }

    /**
     * @return If the text at the index is preceded by a colon, before any whitespace
     *         (including no-break spaces).
     */
    private static boolean isPrecededByColon(String label, int index) {
        while (index > 0 && (Character.isWhitespace(label.charAt(index - 1))
                || Character.isSpaceChar(label.charAt(index - 1)))) {
            index--;
        }
        return index > 0 && label.charAt(index - 1) == ':';
    }

    /**
     * @return If the text is the start of the title followed by an ellipsis.
     */
    private static boolean isTruncatedTitle(String text, String title) {
        final int ellipsisLength = text.endsWith("…") ? 1 : text.endsWith("...") ? 3 : 0;
        if (ellipsisLength == 0) {
            return false;
        }
        String start = text.substring(0, text.length() - ellipsisLength).trim();
        return start.length() >= MIN_TITLE_LENGTH && start.length() < title.length() && title.startsWith(start);
    }

    /**
     * The title of the opened video expands the description, so the component of the title
     * includes the title and then the command with the state of the description. Other texts
     * can be between them, such as the commands of the hashtags of the title.
     *
     * @return The title of the opened video, or null if the element does not show it.
     */
    @Nullable
    private static String findOpenedVideoTitle(List<ProtoNode> textNodes, Set<String> texts) {
        for (ProtoNode node : textNodes) {
            if (!node.getText().equals(DESCRIPTION_BODY_STATE)) {
                continue;
            }
            // The first ancestor that starts with a label is the component of the title.
            for (ProtoNode parent = node.getParent(); parent != null; parent = parent.getParent()) {
                List<ProtoNode> parentTextNodes = parent.children == null
                        ? null
                        : ProtoNode.textNodes(parent.children);
                if (parentTextNodes == null || parentTextNodes.isEmpty()) {
                    continue;
                }
                String text = removeTitleMarker(parentTextNodes.get(0).getText()).trim();
                if (isLabelCandidate(text)) {
                    return isChannelHandle(text, texts) ? null : text;
                }
            }
            return null;
        }
        return null;
    }

    /**
     * Texts found as the title can be the name of the channel, such as the name of a channel
     * in an element without the title. The name of the channel is fetched with the original title.
     *
     * @return If the text is the name of the channel of the video.
     */
    private static boolean isChannelName(String videoId, String text) {
        OriginalTitleRequest.OriginalVideo originalVideo = OriginalTitleRequest.getOriginalIfFetched(videoId);
        return originalVideo != null && text.equals(originalVideo.channelName());
    }

    /**
     * Channel handles are not titles, such as the handle of the label '@handle, Verified',
     * as the element includes the channel url '/@handle'.
     */
    private static boolean isChannelHandle(String text, Set<String> texts) {
        return texts.contains("/" + text);
    }

    /**
     * @return If the text can be a part of an accessibility label, and is not a key, url or identifier.
     */
    static boolean isLabelCandidate(String text) {
        // Called for most texts of the elements, which are parsed on the main thread while a list loads,
        // so the characters are checked without patterns. The letters outside the BMP are left to the pattern.
        // The whitespace is the White_Space characters of Unicode, which the "\s" of the Android patterns
        // matches, and which are all in the BMP.
        boolean letter = false;
        boolean token = false;
        boolean whitespace = false;
        boolean supplementary = false;
        for (int i = 0, length = text.length(); i < length; i++) {
            final char c = text.charAt(i);
            switch (Character.getType(c)) {
                case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                     Character.MODIFIER_LETTER, Character.OTHER_LETTER -> letter = true;
                case Character.SURROGATE -> supplementary = true;
                default -> {
                    if (c == '_' || c == '.' || c == '/' || c == ':' || c == '=' || c == '|' || c == '-') {
                        token = true;
                    } else if ((c >= '\t' && c <= '\r') || c == ' ' || c == '\u0085' || c == '\u00A0'
                            || c == '\u1680' || (c >= '\u2000' && c <= '\u200A') || c == '\u2028'
                            || c == '\u2029' || c == '\u202F' || c == '\u205F' || c == '\u3000') {
                        whitespace = true;
                    }
                }
            }
        }
        if (!letter && (!supplementary || !LETTER_PATTERN.matcher(text).find())) {
            return false;
        }
        return !token || whitespace;
    }

    /**
     * Replaces the texts that are the title, the start of the accessibility label,
     * and the title in other labels (such as the accessibility label of the menu button).
     * Keys and urls are not changed, even if they include the title.
     * The replaced titles are marked with the video id if the text hook shows the DeArrow icon
     * of the thumbnail before them, or the DeArrow title when it's fetched again.
     *
     * @return If any text was replaced.
     */
    private static boolean replaceTitle(List<ProtoNode> textNodes, String videoId, String translatedTitle,
                                        Set<String> truncatedTitles, String originalTitle,
                                        @Nullable String label) {
        boolean replaced = false;
        final int translatedLength = translatedTitle.length();
        final boolean replaceInsideTexts = translatedLength >= MIN_TITLE_LENGTH;
        String title = DeArrowTitleIcon.isShownForThumbnail(videoId) || OriginalTitleRequest.isDeArrowFailed(videoId)
                ? getBuilder(videoId, originalTitle).toString()
                : originalTitle;

        for (ProtoNode node : textNodes) {
            String nodeText = node.getText();
            String text = removeTitleMarker(nodeText).trim();
            if (text.equals(translatedTitle) || truncatedTitles.contains(text)) {
                // Truncated titles are replaced by the entire title, which the view truncates.
                node.setText(title);
            } else if (text.equals(label)) {
                node.setText(originalTitle + label.substring(translatedLength));
            } else if (isLabelCandidate(text)) {
                String restored = replaceInsideTexts ? text.replace(translatedTitle, originalTitle) : text;
                for (String truncatedTitle : truncatedTitles) {
                    restored = restored.replace(truncatedTitle, originalTitle);
                }
                if (restored.equals(text)) {
                    continue;
                }
                node.setText(restored);
            } else {
                continue;
            }
            replaced = true;
        }

        if (replaced) {
            Logger.printDebug(() -> "Restored title: " + translatedTitle + " to: " + originalTitle);
        }
        return replaced;
    }
}
