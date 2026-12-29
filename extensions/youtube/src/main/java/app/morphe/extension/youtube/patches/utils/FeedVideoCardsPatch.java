/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.RenderNextRelayoutPatch;
import app.morphe.extension.shared.ui.AfterDetached;
import app.morphe.extension.shared.utils.DaemonThreads;
import app.morphe.extension.youtube.patches.FeedEngagementCountsPatch;
import app.morphe.extension.youtube.patches.FeedThumbnailScrubPatch;
import app.morphe.extension.youtube.patches.FeedVideoActionsPatch;
import app.morphe.extension.youtube.patches.FeedViewCountPatch;
import app.morphe.extension.youtube.patches.GlassThumbnailBadgesPatch;
import app.morphe.extension.youtube.patches.PostImageDownloadPatch;
import app.morphe.extension.youtube.patches.PostTranslatePatch;
import app.morphe.extension.youtube.patches.ShortsDurationPatch;
import app.morphe.extension.youtube.patches.VideoInformation;
import app.morphe.extension.youtube.patches.dearrow.DeArrowTitleIcon;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.InlinePlayerContainer;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

/**
 * Finds the full width video cards of the feeds, and the video id of each card.
 * <p>
 * Feed videos are drawn by Litho, so a card has no view of its own and does not know its video.
 * The root Litho host of a full width video is recognized by its shape:
 * a 16:9 thumbnail at the top and the texts of the video below it.
 * <p>
 * The element of a video includes its thumbnail url, which has the video id, and the texts the
 * card shows. When an element of a single video is parsed, its texts are mapped to its video id.
 * When a card is laid out, the texts it shows are looked up, and the video id most of the texts
 * belong to is the video of the card. Texts that more than one video shows, such as the name of
 * a channel, do not belong to any video.
 */
@SuppressWarnings("unused")
public final class FeedVideoCardsPatch {

    private static final boolean ENABLED = FeedEngagementCountsPatch.ENABLED
            || FeedViewCountPatch.ENABLED
            || FeedThumbnailScrubPatch.ENABLED
            || ShortsDurationPatch.ENABLED
            || Settings.FEED_WATCH_LATER_BUTTON.get()
            // FeedVideoActionsPatch is given every card, so its long press also works
            // when its own features are the only ones on.
            || Settings.FEED_LONG_PRESS_MENU.get()
            || FeedVideoActionsPatch.QUEUE_BUTTON_ENABLED
            || PostImageDownloadPatch.ENABLED
            || PostTranslatePatch.ENABLED
            || GlassThumbnailBadgesPatch.ENABLED;

    /**
     * If the video of every card is needed. The posts are found by their own texts, so with only
     * the post features on, the elements of the videos are not parsed and the cards are not matched
     * to their videos. The elements are parsed on the main thread, while the page loads.
     * {@link FeedVideoActionsPatch} is also given the video of the card for its long press menu.
     */
    private static final boolean VIDEO_CARDS = ENABLED
            && (FeedEngagementCountsPatch.ENABLED
            || FeedViewCountPatch.ENABLED
            || FeedThumbnailScrubPatch.ENABLED
            || ShortsDurationPatch.ENABLED
            || Settings.FEED_WATCH_LATER_BUTTON.get()
            || Settings.FEED_LONG_PRESS_MENU.get()
            || FeedVideoActionsPatch.QUEUE_BUTTON_ENABLED
            // The glass is not drawn on a card that plays its video in the feed.
            || GlassThumbnailBadgesPatch.ENABLED);

    public static final float THUMBNAIL_RATIO = 9f / 16f;
    /** Fade in of the badges drawn on the thumbnails. */
    public static final long BADGE_FADE_IN_MS = 100;
    /**
     * Not relative to the screen, as the cards of a grid, such as the feed in landscape, are any part of it:
     * the insets of the display cutout and of the system bars are at the sides of the grid.
     */
    private static final int MIN_WIDTH_DP = 240;

    /** Shorter texts, such as a duration, are shown by too many videos. */
    private static final int MIN_TEXT_LENGTH = 4;
    /** A text this long is almost always a title, and alone finds the video. */
    private static final int TITLE_TEXT_LENGTH = 20;
    /**
     * Texts that are kept. A video has tens of texts, such as its title, channel, view count,
     * accessibility labels and urls, so this is enough for the videos of a long feed.
     */
    private static final int MAX_TEXTS = 4000;

    /**
     * A card whose texts are not drawn yet, or whose video is not known yet, is checked again,
     * because its texts can be drawn without a layout of the card.
     */
    private static final int MAX_RETRIES = 3;
    private static final long RETRY_DELAY_MS = 500;
    /**
     * Delays of the checks after the first retries, while the card is shown. What the card needs can be
     * found later without a layout of the card. The texts of its element can be parsed after the card
     * is laid out, and a title can replace the title of its video.
     */
    private static final long[] LATE_RETRY_DELAYS_MS = {2000, 5000, 10_000};

    /** Duration of a turn of the loading spinner of the badges. */
    private static final long SPINNER_TURN_MS = 1000;
    private static final float SPINNER_SWEEP_DEGREES = 270;
    private static final float SPINNER_STROKE_DP = 1.6f;

    /**
     * Result of {@link #findVideoId(ViewGroup)} for a video card whose texts are not drawn yet,
     * such as while the app returns from the background. The card keeps its last known video
     * until its texts are drawn.
     */
    private static final String NOT_READY = "not_ready";

    /** Value of a text shown by more than one video. */
    private static final String AMBIGUOUS = "";

    /**
     * Delimiter of the parts of the accessibility description of a video card,
     * such as "Title - 12 minutes - Channel - 4.7M views - 2 days ago - play video".
     */
    private static final String DESCRIPTION_DELIMITER = " - ";

    /**
     * Result for a card without a duration on its thumbnail, such as a mix or a playlist,
     * which shows the thumbnail of its first video. Nothing is drawn on these cards.
     * Elements of videos can include playlist ids too, such as the mix a music video
     * starts, so only the duration decides. Never an 11 character video id.
     */
    private static final String PLAYLIST = "playlist";

    /**
     * Invisible format characters, such as the ones the elements of the classic layout add
     * after the title (U+2060 to U+2064), which the card does not show.
     */
    private static final Pattern FORMAT_CHARACTERS_PATTERN = Pattern.compile("\\p{Cf}+");

    /** Text -> video id, or {@link #AMBIGUOUS}. Oldest texts are removed first. */
    @GuardedBy("itself")
    private static final Map<String, String> textVideoIds = Utils
            .createSizeRestrictedMap(MAX_TEXTS, true);

    /**
     * Text -> video id, of only the elements of a single video with a duration, or {@link #AMBIGUOUS} if the text
     * is also shown by another video or by another element, such as of a Short, a mix, a playlist or a live video.
     * Used to know a card by its description before its duration is drawn,
     * see {@link #findVideoIdByDescription(ViewGroup, boolean)}. Oldest texts are removed first.
     */
    @GuardedBy("textVideoIds")
    private static final Map<String, String> durationTextVideoIds = Utils
            .createSizeRestrictedMap(MAX_TEXTS, true);

    /** Titles of the cards whose video was found that are kept. */
    private static final int MAX_FOUND_TITLES = 1000;

    /**
     * Title of a card whose video was found -> its video id, or {@link #AMBIGUOUS}.
     * While other pages are browsed, the texts of their elements replace the texts of the feed,
     * and the feed can be shown again without its elements being parsed again.
     * Used only on the main thread.
     */
    private static final Map<String, String> foundTitleVideoIds = Utils
            .createSizeRestrictedMap(MAX_FOUND_TITLES, true);

    /** Number of live videos that are kept. */
    private static final int MAX_LIVE_VIDEOS = 200;

    /** Live videos, by video id. Oldest videos are removed first. */
    @GuardedBy("itself")
    private static final Map<String, Boolean> liveVideoIds = Utils
            .createSizeRestrictedMap(MAX_LIVE_VIDEOS, true);

    /**
     * Root host -> video of the card, of the cards laid out last, and card inside a root host -> its video,
     * see {@link #innerCards}. Used only on the main thread.
     */
    private static final Map<ViewGroup, String> cardVideoIds = Collections.synchronizedMap(
            new WeakHashMap<>());

    /**
     * Root host that is not shaped like a full width card -> the hosts inside it that the like count is drawn on:
     * the host of a thumbnail beside the texts (see {@link #findSideThumbnail(ViewGroup)}), or the cards
     * of a row of a grid, such as the shelves of a channel on tablets, which are shaped like full width cards.
     * The hosts are kept weakly, as they are in the root host, which would otherwise never be removed.
     * Used only on the main thread.
     */
    private static final Map<ViewGroup, List<WeakReference<ViewGroup>>> innerCards = new WeakHashMap<>();

    /** Shorts that are kept. */
    private static final int MAX_SHORTS = 500;

    /**
     * Shorts, by video id, found by their elements. The cards of Shorts have no duration on their thumbnail,
     * so they are known by their video. Oldest videos are removed first.
     */
    @GuardedBy("itself")
    private static final Map<String, Boolean> shortsVideoIds = Utils
            .createSizeRestrictedMap(MAX_SHORTS, true);

    /** Badge labels that are kept. */
    private static final int MAX_BADGE_LABELS = 500;

    /**
     * Texts of the badges that thumbnails show in place of the duration, such as of a Short or a mix,
     * found by their elements, and if they are the red badge of a live video.
     */
    @GuardedBy("itself")
    private static final Map<String, Boolean> badgeLabels = Utils
            .createSizeRestrictedMap(MAX_BADGE_LABELS, true);

    /**
     * Text of a Short in its element, followed by its video id, such as 'shorts-shelf-item-abcdefghijk'.
     * Also in the elements of many videos, such as a row of the Shorts grid of a channel.
     */
    public static final String SHORTS_ITEM_PREFIX = "shorts-shelf-item-";

    /**
     * A card of a Short is a vertical thumbnail with the title of the Short on it,
     * from 2:3 in the grids up to 9:16 in the shelves.
     */
    private static final float MIN_SHORTS_HEIGHT_OF_WIDTH = 1.3f;
    private static final float MAX_SHORTS_HEIGHT_OF_WIDTH = 1.9f;
    private static final int MIN_SHORTS_WIDTH_DP = 100;
    /**
     * Space between the title on the thumbnail of a Short and the row above it, where the badges are drawn,
     * which is the row of the duration on the thumbnails of videos.
     */
    private static final int SHORTS_TITLE_GAP_DP = 4;
    /** Height of the row above the title, the same as the duration badge, and its margin from the edges. */
    private static final int SHORTS_ROW_HEIGHT_DP = 20;
    private static final int SHORTS_ROW_MARGIN_DP = 8;

    /**
     * Root hosts that draw a row of Shorts themselves -> the number of Shorts, if more than one.
     * Used only on the main thread.
     */
    private static final Map<ViewGroup, Integer> shortsRowColumns = new WeakHashMap<>();

    /** Cards of Shorts, which show the badges above their title. Used only on the main thread. */
    private static final Set<ViewGroup> shortsCards = Collections.newSetFromMap(new WeakHashMap<>());

    /** Inline cards whose geometry match was logged. Used only on the main thread. */
    private static final Set<ViewGroup> loggedInlineCards =
            Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Thumbnail of a compact video, which is not drawn by Litho, such as a video of the watch history,
     * -> its video. Used only on the main thread.
     */
    private static final Map<View, String> compactVideoIds = new WeakHashMap<>();

    static {
        if (ENABLED) {
            // The inline player shows its buttons over the thumbnail, so what is drawn
            // on the thumbnail is hidden while the video of the card plays in the feed.
            // A card can be classified before the player state and video are known, so it is
            // checked again rather than only drawn again.
            PlayerType.getOnChange().addObserver(type -> redrawCards());
            VideoInformation.onVideoIdChange.addObserver(videoId -> redrawCards());
            ShortsPlayerState.getOnChange().addObserver(open -> {
                if (!open) {
                    redrawCards();
                }
            });
            // RenderNext can move a text without a layout of the card, such as the title of a Short that has
            // more lines once it's replaced with the original title, and the badges are placed above the title.
            RenderNextRelayoutPatch.addTextRelayoutListener(view -> {
                ViewGroup root = view instanceof ViewGroup host ? findRootHost(host) : null;
                if (VIDEO_CARDS && root != null) {
                    requestUpdate(root);
                    // The new bounds of the text can be known only later.
                    scheduleRetry(root);
                }
            });
        }
    }

    /**
     * @return If what is drawn on the thumbnail of the card is hidden now, because the video plays
     *         in the feed. The inline player then shows its own buttons over the thumbnail,
     *         such as the mute and the captions buttons.
     */
    public static boolean isCardPlayingInline(ViewGroup host) {
        // The video of the card that was laid out, or null if it is not known.
        // The player over the card then tells if it plays, as for the card of another video.
        String videoId = cardVideoIds.get(host);
        if (PLAYLIST.equals(videoId) || PlayerType.getCurrent() != PlayerType.INLINE_MINIMAL) {
            return false;
        }
        if (videoId != null && (videoId.equals(VideoInformation.getVideoId())
                || videoId.equals(VideoInformation.getPlayerResponseVideoId()))) {
            return true;
        }
        final boolean overInline = isOverInlinePlayer(host);
        if (overInline && loggedInlineCards.add(host)) {
            String description = findVideoIdByDescription(host, false);
            Logger.printDebug(() -> "Inline card geometry match: videoId=" + videoId
                    + " description=" + description
                    + " type=" + PlayerType.getCurrent()
                    + " player=" + VideoInformation.getVideoId()
                    + " response=" + VideoInformation.getPlayerResponseVideoId()
                    + " previous=" + cardVideoIds.get(host)
                    + " -> true");
        }
        return overInline;
    }

    /**
     * @return What {@link #isCardPlayingInline(ViewGroup)} uses, for the log.
     */
    public static String describeInlinePlayback(ViewGroup host) {
        return "video: " + cardVideoIds.get(host) + ", player: " + PlayerType.getCurrent()
                + " " + VideoInformation.getVideoId() + ", inline: " + isCardPlayingInline(host);
    }

    /**
     * @return If the card covers the inline player. The player can be of another video than
     *         {@link VideoInformation} reports after the Shorts player closes.
     */
    private static boolean isOverInlinePlayer(View host) {
        if (PlayerType.getCurrent() != PlayerType.INLINE_MINIMAL) {
            return false;
        }
        ViewGroup container = InlinePlayerContainer.findShown(host);
        if (container == null) {
            return false;
        }
        int[] hostLocation = new int[2];
        host.getLocationInWindow(hostLocation);
        final int hostRight = hostLocation[0] + host.getWidth();
        final int hostBottom = hostLocation[1] + host.getHeight();
        int[] location = new int[2];
        for (int i = 0, count = container.getChildCount(); i < count; i++) {
            View player = container.getChildAt(i);
            if (player.getVisibility() != View.VISIBLE || player.getWidth() == 0 || player.getHeight() == 0) {
                continue;
            }
            player.getLocationInWindow(location);
            final int x = location[0] + Math.round(player.getWidth() * player.getScaleX() / 2);
            final int y = location[1] + Math.round(player.getHeight() * player.getScaleY() / 2);
            if (x >= hostLocation[0] && x < hostRight && y >= hostLocation[1] && y < hostBottom) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If the card is a playlist or a mix, which nothing is drawn on.
     */
    public static boolean isPlaylistCard(ViewGroup host) {
        return PLAYLIST.equals(cardVideoIds.get(host));
    }

    /**
     * @return If the card is a live video, which has no like count yet and shows its number of viewers.
     */
    public static boolean isLiveCard(ViewGroup host) {
        String videoId = cardVideoIds.get(host);
        return videoId != null && isLiveVideo(videoId);
    }

    /**
     * @return If the text of an element is the icon of the live badge of a thumbnail.
     */
    public static boolean isLiveIconText(String text) {
        return ElementVideoParser.isLiveIconText(text);
    }

    /**
     * @return If the video is live, such as of a card that enters the list, which is not known by its texts yet.
     */
    public static boolean isLiveVideo(String videoId) {
        awaitElementAnalyses();
        synchronized (liveVideoIds) {
            return liveVideoIds.containsKey(videoId);
        }
    }

    /**
     * @return If the host was laid out as a Shorts card. Must be called on the main thread.
     */
    public static boolean isShortsCard(ViewGroup host) {
        return shortsCards.contains(host);
    }

    /**
     * @return If the video id belongs to a Short parsed from an element.
     */
    public static boolean isShortVideo(@Nullable String videoId) {
        if (videoId == null) {
            return false;
        }
        awaitElementAnalyses();
        synchronized (shortsVideoIds) {
            return shortsVideoIds.containsKey(videoId);
        }
    }

    /**
     * @return The known 11-character video id of a laid-out card, or null if not yet resolved.
     */
    @Nullable
    public static String getKnownCardVideoId(ViewGroup host) {
        String videoId = cardVideoIds.get(host);
        return isUnknownVideo(videoId) ? null : videoId;
    }

    /**
     * @return The child card containing {@code (rootX, rootY)} inside a multi-column grid row,
     *         or null if {@code root} is a single card. Must be called on the main thread.
     */
    @Nullable
    public static ViewGroup findInnerCardAt(ViewGroup root, float rootX, float rootY) {
        List<WeakReference<ViewGroup>> cards = innerCards.get(root);
        if (cards == null || cards.size() < 2) {
            return null;
        }
        Rect bounds = new Rect();
        final int x = Math.round(rootX);
        final int y = Math.round(rootY);
        for (WeakReference<ViewGroup> cardRef : cards) {
            ViewGroup card = cardRef.get();
            if (card == null || !card.isShown()) {
                continue;
            }
            bounds.set(0, 0, card.getWidth(), card.getHeight());
            root.offsetDescendantRectToMyCoords(card, bounds);
            if (bounds.contains(x, y)) {
                return card;
            }
        }
        return null;
    }

    /**
     * @return The paint of the loading spinner of a badge, shown until what the badge shows is found.
     */
    public static Paint createSpinnerPaint(float density, int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(SPINNER_STROKE_DP * density);
        return paint;
    }

    /**
     * Draws the loading spinner of a badge, an arc that turns with the time.
     * The badge draws itself again after it, so the arc keeps turning while it's shown.
     */
    public static void drawSpinner(Canvas canvas, RectF oval, Paint paint) {
        final float inset = paint.getStrokeWidth() / 2;
        oval.inset(inset, inset);
        final float start = (SystemClock.uptimeMillis() % SPINNER_TURN_MS) * 360f / SPINNER_TURN_MS;
        canvas.drawArc(oval, start, SPINNER_SWEEP_DEGREES, false, paint);
    }

    private static void redrawCards() {
        Utils.runOnMainThread(() -> {
            try {
                for (ViewGroup host : cardVideoIds.keySet().toArray(new ViewGroup[0])) {
                    if (host == null) {
                        continue;
                    }
                    host.invalidate();
                    ViewGroup root = findRootHost(host);
                    if (root != null) {
                        requestUpdate(root);
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "redrawCards failure", ex);
            }
        });
    }

    /**
     * Injection point.
     * Called when a video is loaded, such as the next video that plays in the feed.
     */
    public static void onVideoLoaded(String videoId) {
        if (ENABLED) {
            redrawCards();
        }
    }

    private FeedVideoCardsPatch() {
    }

    /**
     * @return If the bytes include the search bytes, such as an ASCII text of an element.
     */
    public static boolean contains(byte[] bytes, byte[] search) {
        return ElementVideoParser.contains(bytes, search);
    }

    /**
     * @return The start of the extension of the first template name in the text, such as "lockup.eml-fe|hash"
     *         or "lockup.e-w|hash" of a newer A/B test, or -1 if the text has no template name.
     */
    public static int indexOfTemplateExtension(String text, int start) {
        return ElementVideoParser.indexOfTemplateExtension(text, start);
    }

    /**
     * @return If the text has the name of a template, such as the identifier of an element.
     */
    public static boolean hasTemplate(String text) {
        return ElementVideoParser.hasTemplate(text);
    }

    /**
     * @return If no text of the element that includes a template name, such as the identifier of the element,
     *         can include the search text. Every text around the name is checked as a whole, from the
     *         bytes before and after it that are printable ASCII, so any such text that includes
     *         the search text is found. Faster than parsing the element to read its texts, as words
     *         such as "post" are found in most elements.
     */
    public static boolean templateTextLacks(byte[] bytes, String search) {
        String element = getElementText(bytes);
        int index = indexOfTemplateExtension(element, 0);
        // The first search text from the start of the current text. The texts come one after another,
        // so it's searched again only once a text starts after it.
        int found = Integer.MIN_VALUE;
        while (index >= 0) {
            int start = index;
            while (start > 0 && element.charAt(start - 1) >= 0x20 && element.charAt(start - 1) <= 0x7E) {
                start--;
            }
            int end = index + 2;
            while (end < element.length() && element.charAt(end) >= 0x20 && element.charAt(end) <= 0x7E) {
                end++;
            }
            if (found < start) {
                found = element.indexOf(search, start);
                if (found < 0) {
                    // Not in the rest of the element.
                    return true;
                }
            }
            if (found + search.length() <= end) {
                return false;
            }
            index = indexOfTemplateExtension(element, end);
        }
        return true;
    }

    /**
     * @return The bytes as a string with one character for each byte.
     */
    public static String getElementText(byte[] bytes) {
        return ElementVideoParser.getElementText(bytes);
    }

    /**
     * The opposite of {@link Utils#containsAny(CharSequence, CharSequence...)}, for the string of the bytes
     * of an element, see {@link #getElementText(byte[])}. The element hooks search every element on the
     * main thread while a list loads, and the string search is much faster than a loop over the characters
     * of a char sequence, as most elements include none of the texts and are searched to the end.
     * <p>
     * Texts with the same end, such as the templates that end with ".e", are found by searching the element
     * once for the end, and each text is then compared where the end is found.
     *
     * @return If the text includes none of the texts that are not empty.
     */
    public static boolean lacksAll(String elementText, String[] texts) {
        // The end of the texts that are not empty, which every text found in the element ends with.
        String end = null;
        for (String text : texts) {
            if (text.isEmpty()) {
                continue;
            }
            if (end == null) {
                end = text;
                continue;
            }
            int length = 0;
            final int maxLength = Math.min(end.length(), text.length());
            while (length < maxLength
                    && end.charAt(end.length() - 1 - length) == text.charAt(text.length() - 1 - length)) {
                length++;
            }
            end = end.substring(end.length() - length);
        }
        if (end == null) {
            return true;
        }
        if (end.isEmpty()) {
            for (String text : texts) {
                if (!text.isEmpty() && elementText.contains(text)) {
                    return false;
                }
            }
            return true;
        }
        for (int index = elementText.indexOf(end); index >= 0; index = elementText.indexOf(end, index + 1)) {
            final int textEnd = index + end.length();
            for (String text : texts) {
                final int start = textEnd - text.length();
                if (!text.isEmpty() && start >= 0 && elementText.startsWith(text, start)) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * @return The text as it's matched between an element and a card.
     */
    private static String normalizeText(CharSequence text) {
        // Most texts have no format characters, and the texts of the elements are normalized
        // on the main thread while a list loads, so the pattern is used only for the texts that can have them.
        // Characters outside the BMP are left to the pattern.
        for (int i = 0, length = text.length(); i < length; i++) {
            final int type = Character.getType(text.charAt(i));
            if (type == Character.FORMAT || type == Character.SURROGATE) {
                return FORMAT_CHARACTERS_PATTERN.matcher(text).replaceAll("").trim();
            }
        }
        return text.toString().trim();
    }

    private static boolean isVideoText(String text) {
        return text.length() >= MIN_TEXT_LENGTH
                && !text.contains("/vi")
                && !hasTemplate(text)
                && !text.startsWith("http")
                && !text.contains("://");
    }

    /**
     * Analyses of the elements of videos, and the texts added for videos, that did not run yet,
     * in the order they were added. The elements are parsed on the main thread while a list loads,
     * so they run on another thread, see {@link #awaitElementAnalyses()}.
     */
    @GuardedBy("itself")
    private static final ArrayDeque<Runnable> pendingAnalyses = new ArrayDeque<>();
    /** Number of analyses added, changed with the lock of {@link #pendingAnalyses}. */
    private static volatile long addedAnalyses;
    /** Number of analyses that ran, changed with {@link #analysisLock}. */
    private static volatile long finishedAnalyses;
    /** Held while an analysis runs, so the analyses run one at a time in the order they were added. */
    private static final Object analysisLock = new Object();
    private static final ExecutorService analysisExecutor = DaemonThreads.newSingleThreadExecutor("morphe-feed-elements");

    private static void addAnalysis(Runnable analysis) {
        synchronized (pendingAnalyses) {
            pendingAnalyses.add(analysis);
            addedAnalyses++;
        }
        analysisExecutor.execute(FeedVideoCardsPatch::runNextAnalysis);
    }

    private static void runNextAnalysis() {
        synchronized (analysisLock) {
            Runnable analysis;
            synchronized (pendingAnalyses) {
                analysis = pendingAnalyses.poll();
            }
            if (analysis == null) {
                // Run already by a thread that reads what the analyses find.
                return;
            }
            try {
                analysis.run();
            } finally {
                finishedAnalyses++;
            }
        }
    }

    /**
     * Runs the analyses that were added before and did not run yet, on the current thread if they are not running.
     * Called before what the analyses find is read, so it's read as if the analysis of each element ran when it was parsed.
     */
    public static void awaitElementAnalyses() {
        if (Thread.holdsLock(analysisLock)) {
            // Read by an analysis, which finds what the analyses before it found.
            return;
        }
        final long added = addedAnalyses;
        while (finishedAnalyses < added) {
            runNextAnalysis();
        }
    }

    /**
     * Injection point.
     * <p>
     * Called when an element is parsed. The element is not changed.
     */
    public static byte[] onElementLoaded(byte[] bytes) {
        if (!VIDEO_CARDS || bytes == null || !ElementVideoParser.hasThumbnailPath(bytes)) {
            return bytes;
        }
        // The bytes are the buffer of the element, which is never changed.
        addAnalysis(() -> analyzeElement(bytes));
        return bytes;
    }

    private static void analyzeElement(byte[] bytes) {
        try {
            List<ProtoNode> root = ProtoNode.parse(bytes);
            if (root == null) {
                return;
            }
            List<ProtoNode> textNodes = ProtoNode.textNodes(root);

            if (GlassThumbnailBadgesPatch.ENABLED) {
                Map<String, Boolean> labels = ElementVideoParser.findBadgeLabels(textNodes);
                synchronized (badgeLabels) {
                    badgeLabels.putAll(labels);
                }
            }

            ElementVideoParser.Thumbnails thumbnails = ElementVideoParser.findThumbnails(textNodes);
            if (thumbnails.videoIdCounts().isEmpty()) {
                return;
            }
            // Video id -> its texts.
            Map<String, List<ProtoNode>> videoTextNodes = new LinkedHashMap<>();
            // If the element shows a single video. Elements of many videos can have the durations
            // of their videos too, such as a playlist, which has the first videos of the playlist.
            String singleVideoId = thumbnails.findSingleVideoId();
            final boolean singleVideo = singleVideoId != null;
            if (singleVideo) {
                videoTextNodes.put(singleVideoId, textNodes);
            } else {
                // An element of many videos, such as a row of a grid or a shelf, which keeps the texts
                // of each video in a message with the thumbnails of only that video.
                // Message -> the video of all thumbnails inside it, or AMBIGUOUS.
                Map<ProtoNode, String> messageVideoIds = new IdentityHashMap<>();
                for (ProtoNode node : textNodes) {
                    String text = node.getText();
                    if (!text.contains("/vi")) {
                        continue;
                    }
                    Matcher matcher = ElementVideoParser.THUMBNAIL_VIDEO_ID_PATTERN.matcher(text);
                    if (!matcher.find()) {
                        continue;
                    }
                    String thumbnailVideoId = matcher.group(1);
                    // A message that has this video already was set by another thumbnail of the video,
                    // with the surrounding messages. A message of another video becomes AMBIGUOUS,
                    // and so do the surrounding messages.
                    boolean mixed = false;
                    for (ProtoNode message = node.getParent(); message != null; message = message.getParent()) {
                        String previous = messageVideoIds.get(message);
                        if (previous == null) {
                            messageVideoIds.put(message, mixed ? AMBIGUOUS : thumbnailVideoId);
                        } else if (previous.equals(AMBIGUOUS)) {
                            break;
                        } else if (!previous.equals(thumbnailVideoId)) {
                            messageVideoIds.put(message, AMBIGUOUS);
                            mixed = true;
                        } else if (mixed) {
                            messageVideoIds.put(message, AMBIGUOUS);
                        } else {
                            break;
                        }
                    }
                }
                // A text belongs to the video of the smallest message around it with thumbnails.
                // Texts of the whole element, such as the title of a shelf, belong to no video.
                for (ProtoNode node : textNodes) {
                    for (ProtoNode message = node.getParent(); message != null; message = message.getParent()) {
                        String messageVideoId = messageVideoIds.get(message);
                        if (messageVideoId != null) {
                            if (!messageVideoId.equals(AMBIGUOUS)) {
                                videoTextNodes.computeIfAbsent(messageVideoId, id -> new ArrayList<>()).add(node);
                            }
                            break;
                        }
                    }
                }
            }

            for (Map.Entry<String, List<ProtoNode>> entry : videoTextNodes.entrySet()) {
                String videoId = entry.getKey();
                List<ProtoNode> videoNodes = entry.getValue();
                final boolean live = ElementVideoParser.hasLiveIcon(videoNodes);
                synchronized (liveVideoIds) {
                    if (live) {
                        liveVideoIds.put(videoId, Boolean.TRUE);
                    } else if (ElementVideoParser.hasDuration(videoNodes)) {
                        // The live stream ended. A mix of the live stream has its video id too, but no live icon.
                        liveVideoIds.remove(videoId);
                    }
                }

                final boolean isShort = ElementVideoParser.hasShortsItem(videoNodes, videoId);
                // Shorts can have a duration in their element, such as in the search results.
                final boolean hasDuration = singleVideo && !isShort
                        && ElementVideoParser.hasDuration(videoNodes);
                synchronized (textVideoIds) {
                    for (ProtoNode node : videoNodes) {
                        String text = normalizeText(node.getText());
                        if (!isVideoText(text)) {
                            continue;
                        }
                        putVideoText(textVideoIds, text, videoId);
                        if (hasDuration) {
                            putVideoText(durationTextVideoIds, text, videoId);
                        } else {
                            durationTextVideoIds.put(text, AMBIGUOUS);
                        }
                    }
                }
                if (isShort) {
                    synchronized (shortsVideoIds) {
                        shortsVideoIds.put(videoId, Boolean.TRUE);
                    }
                    if (ShortsDurationPatch.ENABLED) {
                        ShortsDurationPatch.onShortsElementLoaded(videoId,
                                ElementVideoParser.findShortsDuration(videoNodes));
                    }
                }
                if (!live) {
                    FeedViewCountPatch.onVideoElementLoaded(videoId, videoNodes, isShort);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }
    }

    /**
     * Adds a text shown by the cards of a video. Also called for the titles that replace the title
     * of a video on its cards, such as original titles and DeArrow titles, which the elements
     * of the video do not include. Can be called on any thread.
     */
    public static void addVideoText(String videoId, @Nullable String text) {
        if (!VIDEO_CARDS || text == null) {
            return;
        }
        String normalized = normalizeText(text);
        if (!isVideoText(normalized)) {
            return;
        }
        // Added after the texts of the elements that were parsed before, as they replace each other.
        addAnalysis(() -> {
            synchronized (textVideoIds) {
                putVideoText(textVideoIds, normalized, videoId);
            }
        });
    }

    /**
     * Adds the text of the video, or marks it as {@link #AMBIGUOUS} if another video shows it too.
     */
    private static void putVideoText(Map<String, String> textVideoIds, String text, String videoId) {
        String previous = textVideoIds.get(text);
        if (previous == null) {
            textVideoIds.put(text, videoId);
        } else if (!previous.equals(videoId)) {
            textVideoIds.put(text, AMBIGUOUS);
        }
    }

    public static boolean isVideoShaped(ViewGroup host) {
        final int width = host.getWidth();
        final float density = host.getResources().getDisplayMetrics().density;
        return width >= MIN_WIDTH_DP * density
                && host.getHeight() >= width * THUMBNAIL_RATIO + 40 * density
                // Not the Shorts shelf, or the Shorts player.
                // Square thumbnails are used too, such as in the Music feed.
                && host.getHeight() <= width + MAX_BELOW_THUMBNAIL_DP * density;
    }

    /** Height of the texts of a video below its thumbnail, at most. */
    private static final int MAX_BELOW_THUMBNAIL_DP = 300;

    /** Depth of the views of a card that are searched for the thumbnail. */
    private static final int MAX_THUMBNAIL_SEARCH_DEPTH = 4;

    /** Views of the compact videos: the thumbnail, its duration and the text below the channel. */
    private static final int COMPACT_THUMBNAIL_ID = ResourceUtils.getIdIdentifier("thumbnail_layout");
    private static final int COMPACT_DURATION_ID = ResourceUtils.getIdIdentifier("duration");
    private static final int COMPACT_DETAILS_ID = ResourceUtils.getIdIdentifier("details");

    /**
     * @return The bottom of the thumbnail of a card, relative to the root host.
     *         Vertical videos show a taller thumbnail, so the height is not always 16:9.
     *         The thumbnail is the smallest view at the top of the card that is as wide as
     *         the card and at least as tall as a 16:9 thumbnail.
     */
    public static int getThumbnailBottom(ViewGroup root) {
        final int width = root.getWidth();
        final int minHeight = Math.round(width * THUMBNAIL_RATIO);
        final int bottom = findThumbnailBottom(root, 0, 0, width, minHeight, MAX_THUMBNAIL_SEARCH_DEPTH);
        return bottom == Integer.MAX_VALUE ? minHeight : bottom;
    }

    /**
     * @return The smallest bottom of a thumbnail shaped child, or {@link Integer#MAX_VALUE}
     *         if there is none.
     */
    private static int findThumbnailBottom(ViewGroup group, int left, int top,
                                           int width, int minHeight, int depth) {
        int best = Integer.MAX_VALUE;
        // RenderNext draws the thumbnail as an image of the view of the element.
        for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(group)) {
            Rect bounds = image.bounds();
            if (left + bounds.left == 0 && top + bounds.top == 0 && bounds.width() == width
                    && bounds.height() >= minHeight) {
                best = Math.min(best, top + bounds.bottom);
            }
        }
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            final int childLeft = left + child.getLeft();
            final int childTop = top + child.getTop();
            if (childLeft != 0 || childTop != 0 || child.getWidth() != width) {
                continue;
            }
            if (child.getHeight() >= minHeight) {
                best = Math.min(best, child.getHeight());
            }
            if (depth > 1 && child instanceof ViewGroup childGroup) {
                best = Math.min(best, findThumbnailBottom(childGroup, childLeft, childTop,
                        width, minHeight, depth - 1));
            }
        }
        return best;
    }

    /** A short badge in capital letters, such as the live badge. */
    private static final Pattern BADGE_PATTERN = Pattern.compile("^\\p{Lu}{2,12}$");

    /**
     * @return If the text is a duration, such as 4:05, or a badge such as the live badge.
     */
    public static boolean isVideoBadgeText(String text) {
        if (isDurationText(text)) {
            return true;
        }
        // Every text of the elements is checked, so the pattern is used only for the texts that can match:
        // 2 to 12 uppercase letters, which are 2 characters each outside the BMP.
        final int length = text.length();
        if (length < 2 || length > 24) {
            return false;
        }
        final int firstType = Character.getType(text.charAt(0));
        return (firstType == Character.UPPERCASE_LETTER || firstType == Character.SURROGATE)
                && BADGE_PATTERN.matcher(text).matches();
    }

    public static boolean isDurationText(String text) {
        return ElementVideoParser.isDurationText(text);
    }

    /**
     * @return Null if the text is not a badge that a thumbnail shows in place of the duration, such as of a Short,
     *         otherwise if it is the red badge of a live video.
     *         Other views can show the same text, such as the title of the Shorts shelf.
     */
    @Nullable
    public static Boolean getBadgeLabel(String text) {
        synchronized (badgeLabels) {
            return badgeLabels.get(text);
        }
    }

    /**
     * Classify the actual tapped card without the optional text-to-video cache.
     * Music-video cards have a duration even when their watch command starts a Mix.
     * An intentional Mix/playlist card has no duration. Unknown layouts are left alone.
     * Must be called on the main thread while the tap's source view is still mounted.
     */
    public static boolean isIndividualVideoTap(View sender) {
        ViewGroup root = findTappedRootHost(sender);
        return root != null && isVideoShaped(root) && !hasHorizontalList(root) && !isInDialog(root)
                && hasDuration(root);
    }

    /**
     * Classify a mounted card whose command already identifies a Mix. Unlike an
     * individual music video, a Mix card has no duration. Do not impose the full
     * width feed geometry: Mix cards also appear in smaller library grids/shelves.
     */
    public static boolean isPlaylistTap(View sender) {
        ViewGroup root = findTappedRootHost(sender);
        return root != null && root.isAttachedToWindow() && !isInDialog(root) && !hasDuration(root);
    }

    /**
     * @return The root host of the card that contains the tapped view.
     */
    @Nullable
    public static ViewGroup findTappedRootHost(View sender) {
        ViewParent parent = sender instanceof ViewGroup host && ElementHostsPatch.isElementHost(host)
                ? host : sender.getParent();
        while (parent instanceof View view && !ElementHostsPatch.isElementHost(parent)) {
            parent = view.getParent();
        }
        return parent instanceof ViewGroup host && ElementHostsPatch.isElementHost(host) ? findRootHost(host) : null;
    }

    /**
     * @return If the view, or a view inside it, shows a duration, not including the badges drawn by the patches.
     */
    public static boolean hasDuration(View view) {
        if (view instanceof TextView textView) {
            CharSequence text = textView.getText();
            if (text != null && isDurationText(text.toString().trim())) {
                return true;
            }
        } else {
            for (CharSequence text : ElementHostsPatch.getTexts(view)) {
                if (text != null && isDurationText(text.toString().trim())) {
                    return true;
                }
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && hasDuration(child)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Largest space between the thumbnail and the left, top and right edges of the card.
     * Cards of some layouts show the thumbnail inset from their edges, such as by 12 dp.
     */
    public static final int MAX_THUMBNAIL_INSET_DP = 16;

    /**
     * @param rect The host that shows a badge text, such as a duration or 'LIVE', relative to the root host.
     * @return If the text is a badge of the thumbnail: the host is as wide as the thumbnail and starts in it,
     *         such as the host of the whole thumbnail, or it's drawn on an image much larger than it, such as
     *         the thumbnail, on the side of the duration (the right, or the left in right to left languages).
     *         Not a badge text elsewhere on the card, such as a channel name in capital letters below the
     *         thumbnail, or the live badge on the avatar of a channel that is live, at the top of its page.
     */
    public static boolean isThumbnailBadge(ViewGroup root, Rect rect) {
        final float density = root.getResources().getDisplayMetrics().density;
        final int width = root.getWidth();
        if (rect.width() >= width - 2 * MAX_THUMBNAIL_INSET_DP * density
                && rect.top < width * THUMBNAIL_RATIO) {
            return true;
        }
        // A host only as large as the badge is on the thumbnail, on the side of the duration.
        Rect image = findBadgeImage(root, rect);
        return image != null && (FeedViewCountPatch.isRtl(root)
                ? rect.centerX() < image.centerX()
                : rect.centerX() > image.centerX());
    }

    /**
     * The bounds of a text of Litho are the whole host, which can also hold the thumbnail, such as if a Short draws
     * its title with the same host.
     *
     * @return Where a text of a card is drawn, relative to the view.
     */
    public static Rect getTextBounds(View view, ElementHostsPatch.DrawnText text) {
        if (view instanceof LithoTextDrawables.ComponentHostInterface host
                && view instanceof ViewGroup group && group.getChildCount() != 0) {
            String shown = text.text().toString();
            for (Object content : host.patch_getMountedContents()) {
                if (content instanceof LithoTextDrawables.TextDrawableInterface textDrawable
                        && content instanceof Drawable drawable && textDrawable.patch_getText() != null
                        && shown.contentEquals(textDrawable.patch_getText())) {
                    return new Rect(drawable.getBounds());
                }
            }
        }
        return new Rect(text.bounds());
    }

    /** An image that a badge of its video is drawn on, such as the thumbnail, is at least this many times as large. */
    private static final int MIN_IMAGE_SIZE_OF_BADGE = 2;

    /**
     * @param badge The host of a badge text, relative to the root host.
     * @return The image of the card that the badge is drawn on, such as the thumbnail, relative to the root host.
     *         Null if the badge is not on an image much larger than it, such as a text below the thumbnail
     *         or the live badge on the avatar of a channel.
     */
    @Nullable
    public static Rect findBadgeImage(ViewGroup root, Rect badge) {
        Rect rect = new Rect();
        ArrayDeque<View> views = new ArrayDeque<>();
        views.add(root);
        View view;
        // The queue holds no nulls, so poll() is null only once it is empty.
        while ((view = views.poll()) != null) {
            if (view instanceof ImageView) {
                rect.set(0, 0, view.getWidth(), view.getHeight());
                root.offsetDescendantRectToMyCoords(view, rect);
                if (isBadgeImage(rect, badge)) {
                    return rect;
                }
            }
            // RenderNext draws the images on the views of the element.
            for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
                rect.set(image.bounds());
                root.offsetDescendantRectToMyCoords(view, rect);
                if (isBadgeImage(rect, badge)) {
                    return rect;
                }
            }
            if (view instanceof ViewGroup group) {
                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                    View child = group.getChildAt(i);
                    if (child.getVisibility() == View.VISIBLE) {
                        views.add(child);
                    }
                }
            }
        }
        return null;
    }

    private static boolean isBadgeImage(Rect image, Rect badge) {
        return image.contains(badge) && image.width() >= badge.width() * MIN_IMAGE_SIZE_OF_BADGE
                && image.height() >= badge.height() * MIN_IMAGE_SIZE_OF_BADGE;
    }

    /**
     * Videos show their duration, or a badge such as the live badge, on the thumbnail.
     * Mixes, playlists and Shorts do not.
     */
    private static boolean hasVideoBadge(ViewGroup root, View host, Rect rect) {
        for (ElementHostsPatch.DrawnText text : ElementHostsPatch.getDrawnTexts(host)) {
            if (isVideoBadgeText(text.text().toString().trim())) {
                rect.set(text.bounds());
                root.offsetDescendantRectToMyCoords(host, rect);
                if (isThumbnailBadge(root, rect)) {
                    return true;
                }
            }
        }
        if (host instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && ElementHostsPatch.isElementHost(child)
                        && hasVideoBadge(root, child, rect)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void collectTexts(View host, List<String> texts) {
        for (CharSequence text : ElementHostsPatch.getTexts(host)) {
            if (text != null) {
                // The titles of the video are known without the DeArrow icon.
                String item = normalizeText(DeArrowTitleIcon.removeIcon(text));
                if (isVideoText(item) && !texts.contains(item)) {
                    texts.add(item);
                }
            }
        }
        if (host instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                View child = group.getChildAt(i);
                if (child.getVisibility() == View.VISIBLE && ElementHostsPatch.isElementHost(child)) {
                    collectTexts(child, texts);
                }
            }
        }
    }

    /**
     * The share sheet and other bottom sheets are dialogs that can show the thumbnail and the texts
     * of the opened video, so they look like a card. Feeds are in the window of the activity.
     */
    public static boolean isInDialog(ViewGroup host) {
        Activity activity = Utils.findActivity(host.getContext());
        if (activity != null && activity.getWindow() != null) {
            View decorView = activity.getWindow().peekDecorView();
            if (decorView != null && host.getRootView() != decorView) {
                return true;
            }
        }

        // Bottom sheets that are shown in the window of the activity.
        ViewParent parent = host.getParent();
        while (parent instanceof View parentView) {
            final int id = parentView.getId();
            // Generated ids, which have no package, are not resources.
            if (id != View.NO_ID && (id >>> 24) != 0
                    && parentView.getResources().getResourceEntryName(id).contains("bottom_sheet")) {
                return true;
            }
            parent = parentView.getParent();
        }
        return false;
    }

    /**
     * @return If the view is a list that scrolls sideways, such as a shelf of videos.
     */
    public static boolean isHorizontalList(View view) {
        if (ElementHostsPatch.isElementHost(view)) {
            return false;
        }
        String name = view.getClass().getName();
        return name.contains("RecyclerView") || name.contains("HorizontalScrollView")
                || name.contains("ViewPager")
                || view.canScrollHorizontally(1) || view.canScrollHorizontally(-1);
    }

    /**
     * @return The visible views in the view, without the lists that scroll sideways, whose items
     *         are not part of the card.
     */
    public static List<View> getCardChildren(View view) {
        if (!(view instanceof ViewGroup group)) {
            return List.of();
        }
        final int count = group.getChildCount();
        List<View> children = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE && !isHorizontalList(child)) {
                children.add(child);
            }
        }
        return children;
    }

    /**
     * Cards of some layouts show the thumbnail beside the texts, such as the search results on tablets.
     * The host of the thumbnail is then shaped like a full width card without texts below its thumbnail,
     * so what is drawn on the thumbnail of a full width card is drawn on it.
     *
     * @return The host of the thumbnail at the start side of a card shaped like that: as tall as the card,
     *         16:9 and at least {@link FeedEngagementCountsPatch#MIN_THUMBNAIL_HEIGHT_DP} tall. Null if the card is not
     *         shaped like that.
     */
    @Nullable
    public static ViewGroup findSideThumbnail(ViewGroup root) {
        final float density = root.getResources().getDisplayMetrics().density;
        return findSideThumbnail(root, root, 0, 0, Math.round(MAX_THUMBNAIL_INSET_DP * density),
                FeedViewCountPatch.isRtl(root), MAX_THUMBNAIL_SEARCH_DEPTH);
    }

    @Nullable
    private static ViewGroup findSideThumbnail(ViewGroup root, ViewGroup host, int left, int top,
                                                   int inset, boolean rtl, int depth) {
        final int width = root.getWidth();
        final float density = root.getResources().getDisplayMetrics().density;
        for (int i = 0, count = host.getChildCount(); i < count; i++) {
            if (!(host.getChildAt(i) instanceof ViewGroup child
                    && ElementHostsPatch.isElementHost(child)) || child.getVisibility() != View.VISIBLE) {
                continue;
            }
            final int childLeft = left + child.getLeft();
            final int childTop = top + child.getTop();
            if (childTop > inset || (rtl ? childLeft + child.getWidth() < width - inset : childLeft > inset)) {
                continue;
            }
            if (child.getHeight() >= root.getHeight() - 2 * inset
                    && child.getHeight() >= FeedEngagementCountsPatch.MIN_THUMBNAIL_HEIGHT_DP * density
                    && child.getWidth() <= width / 2
                    && Math.abs(child.getWidth() * THUMBNAIL_RATIO - child.getHeight())
                    <= child.getHeight() * SIDE_THUMBNAIL_RATIO_TOLERANCE) {
                return child;
            }
            // A host as large as the host around it only wraps the card, such as the RenderNext view that swipes
            // the rows of a playlist, so it does not count as a level of the card.
            final boolean wrapper = child.getWidth() == host.getWidth() && child.getHeight() == host.getHeight();
            if (depth > 1 || wrapper) {
                ViewGroup thumbnail = findSideThumbnail(root, child, childLeft, childTop, inset, rtl,
                        wrapper ? depth : depth - 1);
                if (thumbnail != null) {
                    return thumbnail;
                }
            }
        }
        return null;
    }

    /** How far the height of a thumbnail beside the texts may differ from 16:9, relative to its height. */
    private static final float SIDE_THUMBNAIL_RATIO_TOLERANCE = 0.1f;
    /** Largest width of the image of a thumbnail beside the texts, relative to the width of the card. */
    private static final float MAX_SIDE_THUMBNAIL_WIDTH_OF_CARD = 0.75f;

    /**
     * @return The bounds of the thumbnail beside the texts of a card, relative to the root host,
     *         or null if the card has no such thumbnail.
     */
    @Nullable
    public static Rect findSideThumbnailBounds(ViewGroup root) {
        ViewGroup sideThumbnail = findSideThumbnail(root);
        if (sideThumbnail == null) {
            return findSideThumbnailImage(root);
        }
        Rect bounds = new Rect(0, 0, sideThumbnail.getWidth(), sideThumbnail.getHeight());
        root.offsetDescendantRectToMyCoords(sideThumbnail, bounds);
        return bounds;
    }

    /**
     * RenderNext draws the thumbnail beside the texts as an image of the view of the card,
     * so it has no host of its own, see {@link #findSideThumbnail(ViewGroup)}.
     *
     * @return The bounds of the image of the thumbnail, relative to the root host, or null if not found.
     */
    @Nullable
    private static Rect findSideThumbnailImage(ViewGroup root) {
        final float density = root.getResources().getDisplayMetrics().density;
        final int inset = Math.round(MAX_THUMBNAIL_INSET_DP * density);
        final float minHeight = FeedEngagementCountsPatch.MIN_THUMBNAIL_HEIGHT_DP * density;
        final boolean rtl = FeedViewCountPatch.isRtl(root);
        List<Rect> images = new ArrayList<>();
        collectImageBounds(root, root, minHeight, images);
        for (Rect image : images) {
            if (isSideThumbnailShaped(root, image, inset, rtl)
                    // The cards of a row of a grid show another thumbnail beside this one, or texts below it.
                    && (image.height() >= root.getHeight() - 2 * inset
                    || (!hasImageBeside(images, image)
                    && !hasTextBelowSideThumbnail(root, root, image, inset, new Rect())))) {
                return image;
            }
        }
        return null;
    }

    /**
     * Adds the bounds of the images of the card, relative to the root host, that are at least
     * as wide and tall as the size. The images of horizontal lists are not used.
     */
    private static void collectImageBounds(ViewGroup root, View view, float minSize, List<Rect> images) {
        if (view instanceof ImageView) {
            addImageBounds(root, view, new Rect(0, 0, view.getWidth(), view.getHeight()), minSize, images);
        }
        for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
            addImageBounds(root, view, new Rect(image.bounds()), minSize, images);
        }
        for (View child : getCardChildren(view)) {
            collectImageBounds(root, child, minSize, images);
        }
    }

    private static void addImageBounds(ViewGroup root, View view, Rect bounds, float minSize, List<Rect> images) {
        if (bounds.width() >= minSize && bounds.height() >= minSize) {
            root.offsetDescendantRectToMyCoords(view, bounds);
            images.add(bounds);
        }
    }

    /**
     * @return If the image is 16:9, at the start side of the card, and not below the middle of the card.
     */
    private static boolean isSideThumbnailShaped(ViewGroup root, Rect image, int inset, boolean rtl) {
        final int width = root.getWidth();
        final int centeredTop = Math.max(0, (root.getHeight() - image.height()) / 2);
        return image.top >= 0 && image.top <= centeredTop + inset
                && (rtl ? image.right >= width - inset : image.left <= inset)
                && image.width() <= width * MAX_SIDE_THUMBNAIL_WIDTH_OF_CARD
                && Math.abs(image.width() * THUMBNAIL_RATIO - image.height())
                <= image.height() * SIDE_THUMBNAIL_RATIO_TOLERANCE;
    }

    private static boolean hasImageBeside(List<Rect> images, Rect thumbnail) {
        for (Rect image : images) {
            if (!Rect.intersects(image, thumbnail)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return If a text that is not a badge, such as a title, is below the thumbnail and not only beside it.
     */
    private static boolean hasTextBelowSideThumbnail(ViewGroup root, View view, Rect thumbnail,
                                                     int inset, Rect rect) {
        for (ElementHostsPatch.DrawnText drawnText : ElementHostsPatch.getDrawnTexts(view)) {
            if (isVideoBadgeText(drawnText.text().toString().trim())) {
                continue;
            }
            rect.set(drawnText.bounds());
            root.offsetDescendantRectToMyCoords(view, rect);
            if (rect.top >= thumbnail.bottom
                    && Math.min(rect.right, thumbnail.right) - Math.max(rect.left, thumbnail.left) > inset) {
                return true;
            }
        }
        for (View child : getCardChildren(view)) {
            if (hasTextBelowSideThumbnail(root, child, thumbnail, inset, rect)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A shelf shows many videos, and is shaped like a single video. The texts of its first video
     * would decide the video of the whole shelf, and stay when the shelf is scrolled.
     */
    public static boolean hasHorizontalList(ViewGroup group) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (isHorizontalList(child)
                    || (child instanceof ViewGroup childGroup && hasHorizontalList(childGroup))) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The video of a full width video card, or null if it is not known.
     */
    @Nullable
    public static String findVideoId(ViewGroup root) {
        if (!isVideoShaped(root)) {
            // The badge of a card with the thumbnail beside the texts is on the host of the thumbnail,
            // or on the card if RenderNext draws the thumbnail.
            ViewGroup thumbnail = findSideThumbnail(root);
            if (thumbnail == null && findSideThumbnailImage(root) != null) {
                thumbnail = root;
            }
            return findVideoId(root, thumbnail);
        }
        String videoId = findVideoId(root, root);
        // A row of a grid of Shorts is shaped like a full width card, and a text of a Short at the right
        // of the row, such as a channel name in capital letters, can look like the duration of a video.
        // The row is not the card of one of its Shorts, which have no duration, so it looks like a mix.
        synchronized (shortsVideoIds) {
            return videoId != null && shortsVideoIds.containsKey(videoId) ? PLAYLIST : videoId;
        }
    }

    /**
     * @param thumbnail The host that what is drawn on the thumbnail of the card is drawn on,
     *                  or null if the card is not shaped like a video card.
     */
    @Nullable
    private static String findVideoId(ViewGroup root, @Nullable ViewGroup thumbnail) {
        if (thumbnail == null || hasHorizontalList(root)) {
            return null;
        }
        List<String> texts = new ArrayList<>();
        collectTexts(root, texts);
        if (texts.isEmpty()) {
            return NOT_READY;
        }
        if (!hasVideoBadge(thumbnail, thumbnail, new Rect())) {
            // The inline player hides the duration badge of the card it plays. The card is still a
            // single video, recognized only by a video with a duration, or by a single video known
            // before and still playing, so a mix or a playlist that plays inline stays a playlist.
            if (PlayerType.getCurrent() == PlayerType.INLINE_MINIMAL) {
                final boolean overInline = isOverInlinePlayer(root);
                String previous = cardVideoIds.get(root);
                String byDuration = findVideoIdByDescription(root, true);
                String described = findVideoIdByDescription(root, false);
                String playerId = VideoInformation.getVideoId();
                String responseId = VideoInformation.getPlayerResponseVideoId();
                final boolean previousSingle = isKnownSingleVideoId(previous);
                final boolean collection = isCollectionCard(root);
                String result;
                // A duration-qualified single video can be known before a collection signal clears,
                // such as on a new-UI card parsed before its duration badge is drawn.
                if (byDuration != null && (byDuration.equals(playerId)
                        || byDuration.equals(responseId) || overInline)) {
                    result = byDuration;
                } else if (collection) {
                    result = PLAYLIST;
                } else if (previousSingle && (previous.equals(playerId)
                        || previous.equals(responseId) || previous.equals(byDuration))) {
                    result = previous;
                } else if (overInline || previousSingle) {
                    // The player or the description is not ready yet, so do not latch a playlist.
                    result = NOT_READY;
                } else {
                    result = PLAYLIST;
                }
                Logger.printDebug(() -> "Inline feed card: described=" + described
                        + " byDuration=" + byDuration + " previous=" + previous
                        + " type=" + PlayerType.getCurrent() + " player=" + playerId
                        + " response=" + responseId + " overInline=" + overInline
                        + " collection=" + collection + " -> " + result);
                return result;
            }
            // A mix or a playlist, which shows a badge without a duration.
            return PLAYLIST;
        }

        Map<String, Integer> scores = new HashMap<>();
        awaitElementAnalyses();
        synchronized (textVideoIds) {
            for (String text : texts) {
                String videoId = textVideoIds.get(text);
                if (videoId == null || videoId.equals(AMBIGUOUS)) {
                    continue;
                }
                final int score = text.length() >= TITLE_TEXT_LENGTH ? 2 : 1;
                scores.merge(videoId, score, Integer::sum);
            }
        }
        // The texts of a mix or a playlist, which are never shared with a video.
        // A single short text can belong to an element of another video that was not seen.
        String videoId = findBestMatch(scores);
        if (videoId != null) {
            for (String text : texts) {
                if (text.length() >= TITLE_TEXT_LENGTH) {
                    putVideoText(foundTitleVideoIds, text, videoId);
                }
            }
            return videoId;
        }
        return scores.isEmpty() ? findVideoIdByFoundTitles(texts) : null;
    }

    /**
     * The texts of the element of the card were removed, so the card is found by the titles
     * of the cards that were found before. A long text of the card can be shared with another
     * video of the same channel that was found, such as the channel and the view count,
     * so at least two texts must match.
     */
    @Nullable
    private static String findVideoIdByFoundTitles(List<String> texts) {
        Map<String, Integer> scores = new HashMap<>();
        for (String text : texts) {
            if (text.length() < TITLE_TEXT_LENGTH) {
                continue;
            }
            String videoId = foundTitleVideoIds.get(text);
            if (videoId != null && !videoId.equals(AMBIGUOUS)) {
                scores.merge(videoId, 1, Integer::sum);
            }
        }
        return findBestMatch(scores);
    }

    /**
     * Litho draws only the part of a card that is shown, so a card that enters from the bottom
     * of the list shows its thumbnail before its texts, and its video is not known by its texts.
     * The accessibility description of the card is set already, and starts with the title,
     * such as "Title - 12 minutes - Channel - 4.7M views - 2 days ago - play video".
     * <p>
     * RenderNext sets the description only while a screen reader is used, so without a description
     * the video is found in the element of the card.
     *
     * @param withDuration If only the texts of the elements of videos with a duration are used, so the card
     *                     is known to be such a video before its duration is drawn. Never a mix or a playlist,
     *                     whose elements can have the thumbnail of a video.
     * @return The video of the card found by its description or its element, or null if not known.
     */
    @Nullable
    public static String findVideoIdByDescription(ViewGroup root, boolean withDuration) {
        // The host of the card can be inside the root host.
        View described = root.getContentDescription() != null
                ? root
                : Utils.getChildView(root, true, view -> view.getContentDescription() != null);
        if (described == null) {
            return findVideoIdByElement(root, withDuration);
        }
        String text = described.getContentDescription().toString();
        awaitElementAnalyses();
        synchronized (textVideoIds) {
            // A title can contain the delimiter too, so the longest start of the description
            // that is a text of a video is used. The element of a Short has the whole description.
            Map<String, String> videoIds = withDuration ? durationTextVideoIds : textVideoIds;
            for (int end = text.length(); end > 0;
                 end = text.lastIndexOf(DESCRIPTION_DELIMITER, end - 1)) {
                String videoId = videoIds.get(normalizeText(text.substring(0, end)));
                if (videoId != null) {
                    if (!videoId.equals(AMBIGUOUS)) {
                        return videoId;
                    }
                    break;
                }
            }
        }
        // The description text was not seen, such as after the feed was refreshed, so use the element.
        return findVideoIdByElement(root, withDuration);
    }

    @Nullable
    private static String findVideoIdByElement(ViewGroup root, boolean withDuration) {
        byte[] element = RenderNextElementsPatch.getRootViewElement(RenderNextElementsPatch.getRootView(root));
        return element != null ? ElementVideoParser.findVideoId(element, withDuration) : null;
    }

    private static boolean isKnownSingleVideoId(@Nullable String videoId) {
        return videoId != null && !isUnknownVideo(videoId) && VideoInformation.isVideoId(videoId);
    }

    private static boolean isCollectionCard(ViewGroup root) {
        try {
            byte[] element = RenderNextElementsPatch.getRootViewElement(RenderNextElementsPatch.getRootView(root));
            return element != null && Boolean.TRUE.equals(ElementVideoParser.isCollection(element));
        } catch (Exception ex) {
            Logger.printException(() -> "isCollectionCard failure", ex);
            return false;
        }
    }

    /**
     * @param scores Match -> score of the texts that belong to it, where a long text scores 2.
     * @return The match with the highest score, or null if there is a tie
     *         or the best match has only a single short text.
     */
    @Nullable
    public static String findBestMatch(Map<String, Integer> scores) {
        String best = null;
        int bestScore = 0;
        boolean tie = false;
        for (Map.Entry<String, Integer> entry : scores.entrySet()) {
            final int score = entry.getValue();
            if (score > bestScore) {
                best = entry.getKey();
                bestScore = score;
                tie = false;
            } else if (score == bestScore) {
                tie = true;
            }
        }
        return tie || bestScore < 2 ? null : best;
    }

    @Nullable
    private static ViewGroup findRootHost(ViewGroup host) {
        ViewGroup root = null;
        ViewParent parent = host;
        while (parent instanceof ViewGroup componentHost && ElementHostsPatch.isElementHost(componentHost)) {
            root = componentHost;
            parent = componentHost.getParent();
        }
        return root;
    }

    /**
     * Root hosts with a layout change, which are checked once the layout pass is done.
     * The root host is a LithoView, which may not call the layout method of its super class,
     * so the layout of any host schedules its root host.
     */
    private static final Map<ViewGroup, Boolean> rootsToUpdate = Collections.synchronizedMap(
            new WeakHashMap<>());
    private static volatile boolean rootsUpdateScheduled;

    /** Root host -> number of checks since its last layout. Used only on the main thread. */
    private static final Map<ViewGroup, Integer> retries = new WeakHashMap<>();
    /** Cards that are checked again after a delay. Used only on the main thread. */
    private static final Map<ViewGroup, Boolean> pendingRetries = new WeakHashMap<>();
    /**
     * Cards that are checked again after a longer delay, see {@link #LATE_RETRY_DELAYS_MS}.
     * Used only on the main thread.
     */
    private static final Map<ViewGroup, Boolean> pendingLateRetries = new WeakHashMap<>();

    /**
     * Root hosts that are checked again when the list scrolls. Litho mounts only the part of a card
     * that is shown, so what is drawn on it can be found once more of it is shown.
     * Used only on the main thread.
     */
    private static final Set<ViewGroup> scrollChecks = Collections.newSetFromMap(new WeakHashMap<>());
    /**
     * Root host -> what it showed when it was last checked by a scroll, see {@link #getShownContentHash(ViewGroup)}.
     * Used only on the main thread.
     */
    private static final Map<ViewGroup, Integer> scrollCheckHashes = new WeakHashMap<>();
    /**
     * A card that is attached again is always checked, as what is drawn on it is not shown until then.
     */
    private static final View.OnAttachStateChangeListener scrollCheckDetachListener = new AfterDetached() {
        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            view.removeOnAttachStateChangeListener(this);
            scrollCheckHashes.remove((ViewGroup) view);
        }
    };
    /**
     * Root hosts that were laid out before their content was drawn, which are checked again before each frame
     * until it is. The content of an element can be drawn later without a new layout, such as by RenderNext
     * after the feed is refreshed, or the title of a Short, so what is drawn on the card is shown with its
     * content. Litho and RenderNext roots are checked the same way.
     * Used only on the main thread.
     */
    private static final Set<ViewGroup> contentChecks = Collections.newSetFromMap(new WeakHashMap<>());
    /** Tree observers of the windows the listeners were added to. Used only on the main thread. */
    private static final Map<ViewTreeObserver, Boolean> treeObservers = new WeakHashMap<>();
    private static final Rect visibleRect = new Rect();

    /**
     * Must be called on the main thread.
     */
    private static void scheduleUpdate(ViewGroup root) {
        rootsToUpdate.put(root, Boolean.TRUE);
        addTreeListeners(root);
        if (!rootsUpdateScheduled) {
            rootsUpdateScheduled = true;
            // Checked before the next frame is drawn by the tree listeners, or here if no frame is drawn.
            Utils.runOnMainThread(updateRootsRunnable);
        }
    }

    /**
     * Adds the listeners that check the cards before a frame is drawn, to the window of the view.
     * Must be called on the main thread.
     */
    private static void addTreeListeners(View view) {
        // The observer of a view that is not attached is merged into the observer of the window when attached.
        if (!view.isAttachedToWindow()) {
            return;
        }
        ViewTreeObserver observer = view.getViewTreeObserver();
        if (observer.isAlive() && treeObservers.put(observer, Boolean.TRUE) == null) {
            observer.addOnPreDrawListener(preDrawListener);
            observer.addOnScrollChangedListener(scrollListener);
        }
    }

    /**
     * Checks the card again when the list scrolls, if the card is partly shown.
     * Litho mounts only the part of a card that is shown, so what is drawn on it can be found
     * once more of it is shown. Must be called on the main thread.
     *
     * @return If the card is partly shown, so it is checked again.
     */
    public static boolean scheduleScrollCheck(ViewGroup root) {
        final boolean partlyShown = root.isAttachedToWindow()
                && (!root.getLocalVisibleRect(visibleRect) || visibleRect.height() < root.getHeight()
                || visibleRect.width() < root.getWidth());
        if (partlyShown) {
            scrollChecks.add(root);
            addTreeListeners(root);
        }
        return partlyShown;
    }

    /**
     * @return If the card is checked again later, such as while its video is not found yet.
     *         Must be called on the main thread.
     */
    public static boolean isRetryPending(ViewGroup host) {
        // The host can be a card inside the root host, see innerCards.
        return pendingRetries.containsKey(findRootHost(host));
    }

    /**
     * Checks the card again a little later, such as when what is drawn on it was not found yet,
     * and when the list scrolls while the card is partly shown. After the first retries, the card
     * is checked a few more times with longer delays while it's shown.
     * Must be called on the main thread.
     */
    public static void scheduleRetry(ViewGroup root) {
        final boolean partlyShown = scheduleScrollCheck(root);

        // Every patch that draws on the card can ask for a retry when the card is checked,
        // and the card is checked again once for all of them.
        if (pendingRetries.containsKey(root)) {
            return;
        }
        Integer count = retries.get(root);
        final int attempt = count == null ? 0 : count;
        if (attempt >= MAX_RETRIES + LATE_RETRY_DELAYS_MS.length) {
            return;
        }
        if (attempt >= MAX_RETRIES) {
            // A late retry of an earlier layout of the card can still be pending.
            if (pendingLateRetries.containsKey(root)) {
                return;
            }
            retries.put(root, attempt + 1);
            // Not a pending retry, so what is drawn while the card is checked again soon is not kept
            // for as long.
            pendingLateRetries.put(root, Boolean.TRUE);
            root.postDelayed(() -> {
                pendingLateRetries.remove(root);
                if (root.isShown()) {
                    scheduleUpdate(root);
                }
            }, LATE_RETRY_DELAYS_MS[attempt - MAX_RETRIES]);
            return;
        }
        retries.put(root, attempt + 1);
        pendingRetries.put(root, Boolean.TRUE);
        root.postDelayed(() -> {
            pendingRetries.remove(root);
            if (root.isAttachedToWindow()) {
                scheduleUpdate(root);
            }
        }, RETRY_DELAY_MS);
    }

    /**
     * A host of a card search, with its depth below the root host, which is 1.
     */
    private record HostAtDepth(ViewGroup host, int depth) {
    }

    /**
     * The badges of a Short are drawn above its title on the thumbnail, in the row of the duration on the thumbnails
     * of videos: the view count at the start, the duration at the end, and the like count above the row.
     * The title is the highest text in the bottom half of the thumbnail. While the title is not drawn yet, such as
     * while only the top of a Short that enters the list is shown, the row is placed as high as the title can be,
     * and only the like count, which is at the top of the Short, is drawn until the title is drawn.
     *
     * @param thumbnailFound If the thumbnail is drawn, or the card is used until it is.
     * @param column         See {@link FeedViewCountPatch.ThumbnailFrame#column()}.
     */
    private static FeedViewCountPatch.ThumbnailFrame createShortsFrame(ViewGroup card, Rect thumbnail,
                                                                       boolean thumbnailFound, List<Rect> textRects,
                                                                       int column) {
        int titleTop = Integer.MAX_VALUE;
        for (Rect textRect : textRects) {
            if (textRect.top >= thumbnail.centerY() && textRect.top < thumbnail.bottom
                    && textRect.left < thumbnail.right && textRect.right > thumbnail.left) {
                titleTop = Math.min(titleTop, textRect.top);
            }
        }
        final boolean titleShown = titleTop != Integer.MAX_VALUE;
        if (!titleShown) {
            titleTop = thumbnail.centerY();
        }
        // The row above the title, as the duration badge at the end of the row.
        final float density = card.getResources().getDisplayMetrics().density;
        final int rowBottom = titleTop - Math.round(SHORTS_TITLE_GAP_DP * density);
        final int rowTop = rowBottom - Math.round(SHORTS_ROW_HEIGHT_DP * density);
        final int margin = Math.round(SHORTS_ROW_MARGIN_DP * density);
        final int durationWidth = ShortsDurationPatch.getBadgeWidth(card, rowBottom - rowTop);
        final int durationLeft = FeedViewCountPatch.isRtl(card)
                ? thumbnail.left + margin
                : thumbnail.right - margin - durationWidth;
        return new FeedViewCountPatch.ThumbnailFrame(
                new Rect(durationLeft, rowTop, durationLeft + durationWidth, rowBottom), thumbnail,
                !titleShown || !thumbnailFound, column);
    }

    /**
     * @return If the root host does not show one known video: none was found, its element is not
     *         parsed yet, or it is a mix or a playlist.
     */
    private static boolean isUnknownVideo(@Nullable String videoId) {
        return videoId == null || NOT_READY.equals(videoId) || PLAYLIST.equals(videoId);
    }

    private static final Runnable updateRootsRunnable = () -> {
        rootsUpdateScheduled = false;
        try {
            ViewGroup[] roots = rootsToUpdate.keySet().toArray(new ViewGroup[0]);
            rootsToUpdate.clear();
            for (ViewGroup root : roots) {
                if (root == null) {
                    continue;
                }
                // Added again below if the card is still checked again.
                scrollChecks.remove(root);
                contentChecks.remove(root);
                if (!root.isAttachedToWindow() || ElementHostsPatch.isElementHost(root.getParent())) {
                    continue;
                }
                GlassThumbnailBadgesPatch.onRootLaidOut(root);
                if (!VIDEO_CARDS) {
                    // Only the post features are on, which do not use the video of the card.
                    PostImageDownloadPatch.onRootLaidOut(root);
                    PostTranslatePatch.onRootLaidOut(root);
                    continue;
                }
                String videoId = findVideoId(root);
                // RenderNext can add the views of an element after its layout, without a new layout,
                // such as the rows of a playlist, so the root draws nothing yet.
                if (videoId == null && RenderNextElementsPatch.isRenderNextView(root) && root.getChildCount() == 0
                        && RenderNextElementsPatch.getDrawnUnits(root).isEmpty()) {
                    videoId = NOT_READY;
                }
                final boolean fullWidthCard = isVideoShaped(root);
                boolean retry = NOT_READY.equals(videoId)
                        || (videoId == null && fullWidthCard && !hasHorizontalList(root))
                        // A card that enters from the top of the list shows its texts before the
                        // duration of its thumbnail, so it looks like a mix until its top is shown.
                        || (PLAYLIST.equals(videoId) && fullWidthCard
                        && (!root.getLocalVisibleRect(visibleRect) || visibleRect.top > 0));
                // A card that enters from the bottom of the list shows the top of its thumbnail before its texts
                // and its duration, and then only some of its texts, so it's not known by them yet. The like count
                // and the view count of the thumbnail are shown at once if the description of the card is a text
                // of only a video with a duration. A card shown up to its bottom without a duration is a mix or
                // a playlist. A card with a badge that is not known by its texts, such as if its title is cut off,
                // is known by its description also while its top is above the list.
                String enteringVideoId = null;
                if (fullWidthCard && isUnknownVideo(videoId)
                        && root.getLocalVisibleRect(visibleRect) && (videoId == null || visibleRect.top == 0)
                        && (!PLAYLIST.equals(videoId) || visibleRect.bottom < root.getHeight())) {
                    enteringVideoId = findVideoIdByDescription(root, true);
                    // A row of a grid of Shorts is shaped like a card too, and its Shorts have their own badges.
                    // The thumbnail of the card is as wide as the card.
                    synchronized (shortsVideoIds) {
                        if (enteringVideoId != null && shortsVideoIds.containsKey(enteringVideoId)) {
                            enteringVideoId = null;
                        }
                    }
                    if (enteringVideoId != null && FeedViewCountPatch.findThumbnailFrame(root).thumbnail() == null) {
                        enteringVideoId = null;
                    }
                    retry |= enteringVideoId != null;
                }

                // The like count of a card with the thumbnail beside the texts is drawn on the host of
                // the thumbnail, and the like count of the cards of a row of a grid on each card. They are
                // shaped like full width cards. The other features use the shape of a full width card,
                // so they are given the root host as before.
                List<ViewGroup> cards = new ArrayList<>();
                List<String> cardIds = new ArrayList<>();
                ViewGroup sideThumbnail = null;
                // Where the thumbnail beside the texts is, if RenderNext draws it on the root host.
                FeedViewCountPatch.ThumbnailFrame sideFrame = null;
                if (!fullWidthCard && !hasHorizontalList(root)) {
                    sideThumbnail = findSideThumbnail(root);
                    Rect sideImage = sideThumbnail == null ? findSideThumbnailImage(root) : null;
                    if (sideThumbnail != null || sideImage != null) {
                        // A thumbnail beside the texts can show its duration after the texts are shown.
                        retry |= videoId == null || PLAYLIST.equals(videoId);
                        // A row that enters from the top of the list shows the texts below its title first,
                        // such as the channel and the upload time, which other videos show too, so it's known
                        // by its description until its title is shown. Checked again until then.
                        // The rows of a playlist of songs share the channel, and their short titles are
                        // not enough to know them, so they are known by their description too.
                        if (videoId == null) {
                            videoId = findVideoIdByDescription(root, true);
                        }
                        if (sideImage != null) {
                            Rect duration = FeedViewCountPatch.findThumbnailFrame(root).duration();
                            if (duration == null || !Rect.intersects(duration, sideImage)) {
                                duration = FeedViewCountPatch.estimateDurationBadge(root, sideImage, null);
                            }
                            sideFrame = new FeedViewCountPatch.ThumbnailFrame(duration, sideImage, false, 0);
                        }
                        cards.add(sideImage == null ? sideThumbnail : root);
                        cardIds.add(videoId);
                    } else {
                        // The cards of a row can be inside hosts around all of them, such as in the tabs of a channel.
                        ViewGroup row = root;
                        for (int depth = 1; depth < MAX_THUMBNAIL_SEARCH_DEPTH; depth++) {
                            ViewGroup single = null;
                            int hosts = 0;
                            for (int i = 0, count = row.getChildCount(); i < count; i++) {
                                if (row.getChildAt(i) instanceof ViewGroup child && ElementHostsPatch.isElementHost(child)
                                        && child.getVisibility() == View.VISIBLE) {
                                    single = child;
                                    hosts++;
                                }
                            }
                            if (hosts != 1) {
                                break;
                            }
                            row = single;
                        }
                        for (int i = 0, count = row.getChildCount(); i < count; i++) {
                            // The cards of a row of many columns, such as in the tabs of a channel on large tablets,
                            // can be narrower than a full width card, so only their shape is checked.
                            if (row.getChildAt(i) instanceof ViewGroup child && ElementHostsPatch.isElementHost(child)
                                    && child.getVisibility() == View.VISIBLE && isVideoShaped(child)) {
                                cards.add(child);
                            }
                        }
                        if (cards.size() < 2) {
                            cards.clear();
                        }
                        for (ViewGroup card : cards) {
                            String cardId = findVideoId(card, card);
                            cardIds.add(cardId);
                            retry |= NOT_READY.equals(cardId) || cardId == null
                                    || (PLAYLIST.equals(cardId)
                                    && (!card.getLocalVisibleRect(visibleRect) || visibleRect.top > 0));
                        }
                    }
                }
                // The cards of Shorts have no duration on their thumbnail, so they look like a mix.
                // A grid row of Shorts is shaped like a full width card, and a shelf has a root host for each Short.
                List<FeedViewCountPatch.ThumbnailFrame> shortsFrames = new ArrayList<>();
                // The number of Shorts the root host draws itself, if it's a row of Shorts.
                int rowColumns = 0;
                // A row of Shorts that enters the list shows the top of the Shorts before any text.
                if (cards.isEmpty() && isUnknownVideo(videoId)
                        && !hasHorizontalList(root)) {
                    final float density = root.getResources().getDisplayMetrics().density;
                    // Host -> its depth. A card is the smallest host shaped like the card of a Short,
                    // as the column of a grid around it can be shaped like it too, with a margin around the card.
                    // The hosts inside a card are not searched.
                    ArrayDeque<HostAtDepth> hosts = new ArrayDeque<>();
                    hosts.add(new HostAtDepth(root, 1));
                    HostAtDepth next;
                    // The queue holds no nulls, so poll() is null only once it is empty.
                    while ((next = hosts.poll()) != null) {
                        ViewGroup card = next.host();
                        final int depth = next.depth();
                        final int width = card.getWidth();
                        boolean isCard = width >= MIN_SHORTS_WIDTH_DP * density
                                && card.getHeight() >= width * MIN_SHORTS_HEIGHT_OF_WIDTH
                                && card.getHeight() <= width * MAX_SHORTS_HEIGHT_OF_WIDTH;
                        List<ViewGroup> children = new ArrayList<>();
                        for (int i = 0, count = card.getChildCount(); depth < MAX_THUMBNAIL_SEARCH_DEPTH && i < count; i++) {
                            if (card.getChildAt(i) instanceof ViewGroup child && ElementHostsPatch.isElementHost(child)
                                    && child.getVisibility() == View.VISIBLE) {
                                children.add(child);
                                final int childWidth = child.getWidth();
                                // A host inside the card as large as the card is a part of the card.
                                if (childWidth < width && childWidth >= MIN_SHORTS_WIDTH_DP * density
                                        && child.getHeight() >= childWidth * MIN_SHORTS_HEIGHT_OF_WIDTH
                                        && child.getHeight() <= childWidth * MAX_SHORTS_HEIGHT_OF_WIDTH) {
                                    isCard = false;
                                }
                            }
                        }
                        if (!isCard) {
                            for (ViewGroup child : children) {
                                hosts.add(new HostAtDepth(child, depth + 1));
                            }
                            continue;
                        }
                        String cardId = findVideoIdByDescription(card, false);
                        final boolean isShort;
                        synchronized (shortsVideoIds) {
                            isShort = cardId != null && shortsVideoIds.containsKey(cardId);
                        }
                        if (!isShort) {
                            continue;
                        }

                        // The card can be larger than the thumbnail, such as a RenderNext column of a grid
                        // with its margins, so the thumbnail is the smallest image shaped like a Short:
                        // an image view of Litho, or an image drawn by RenderNext.
                        Rect thumbnail = null;
                        List<Rect> textRects = new ArrayList<>();
                        Rect rect = new Rect();
                        ArrayDeque<View> cardHosts = new ArrayDeque<>();
                        cardHosts.add(card);
                        View host;
                        while ((host = cardHosts.poll()) != null) {
                            for (ElementHostsPatch.DrawnText text : ElementHostsPatch.getDrawnTexts(host)) {
                                Rect textRect = getTextBounds(host, text);
                                card.offsetDescendantRectToMyCoords(host, textRect);
                                textRects.add(textRect);
                            }
                            List<Rect> images = new ArrayList<>();
                            for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(host)) {
                                images.add(new Rect(image.bounds()));
                            }
                            if (host instanceof ViewGroup group) {
                                for (int i = 0, count = group.getChildCount(); i < count; i++) {
                                    View child = group.getChildAt(i);
                                    if (child.getVisibility() != View.VISIBLE) {
                                        continue;
                                    }
                                    if (ElementHostsPatch.isElementHost(child)) {
                                        cardHosts.add(child);
                                    } else if (child instanceof ImageView) {
                                        images.add(new Rect(child.getLeft(), child.getTop(),
                                                child.getRight(), child.getBottom()));
                                    }
                                }
                            }
                            for (Rect image : images) {
                                rect.set(image);
                                card.offsetDescendantRectToMyCoords(host, rect);
                                final int imageWidth = rect.width();
                                if (imageWidth >= MIN_SHORTS_WIDTH_DP * density
                                        && rect.height() >= imageWidth * MIN_SHORTS_HEIGHT_OF_WIDTH
                                        && rect.height() <= imageWidth * MAX_SHORTS_HEIGHT_OF_WIDTH
                                        && (thumbnail == null || rect.height() < thumbnail.height())) {
                                    thumbnail = new Rect(rect);
                                }
                            }
                        }
                        // The images are not drawn yet. The card is used until they are.
                        final boolean thumbnailFound = thumbnail != null;
                        if (!thumbnailFound) {
                            thumbnail = new Rect(0, 0, width, card.getHeight());
                            retry = true;
                        }
                        FeedViewCountPatch.ThumbnailFrame frame =
                                createShortsFrame(card, thumbnail, thumbnailFound, textRects, 0);
                        // The title is not drawn yet.
                        retry |= frame.estimated();
                        cards.add(card);
                        cardIds.add(cardId);
                        shortsFrames.add(frame);
                    }
                    // RenderNext can draw a row of Shorts on the root host, without a host for each Short,
                    // such as in the Shorts tab of a channel.
                    byte[] element = !cards.isEmpty() ? null
                            : RenderNextElementsPatch.getRootViewElement(RenderNextElementsPatch.getRootView(root));
                    List<String> rowVideoIds = element == null ? List.of()
                            : ElementVideoParser.findShortsVideoIds(element);
                    if (!rowVideoIds.isEmpty()) {
                        final boolean rtl = FeedViewCountPatch.isRtl(root);
                        List<Rect> textRects = new ArrayList<>();
                        for (ElementHostsPatch.DrawnText text : ElementHostsPatch.getDrawnTexts(root)) {
                            textRects.add(text.bounds());
                        }
                        int columns = 1;
                        // Column -> thumbnail. More images can be drawn over the same thumbnail.
                        Map<Integer, Rect> thumbnails = new TreeMap<>();
                        for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(root)) {
                            Rect bounds = image.bounds();
                            final int width = bounds.width();
                            if (width >= MIN_SHORTS_WIDTH_DP * density
                                    && bounds.height() >= width * MIN_SHORTS_HEIGHT_OF_WIDTH
                                    && bounds.height() <= width * MAX_SHORTS_HEIGHT_OF_WIDTH) {
                                // The element has the Shorts of the next rows too, after the Shorts of the row,
                                // and a thumbnail is drawn only once it's loaded, so a Short is known by its column.
                                columns = Math.round(root.getWidth() / (float) width);
                                final int start = rtl ? root.getWidth() - bounds.right : bounds.left;
                                thumbnails.put(Math.round(start * columns / (float) root.getWidth()), new Rect(bounds));
                            }
                        }
                        retry |= thumbnails.size() < Math.min(columns, rowVideoIds.size());
                        for (Map.Entry<Integer, Rect> entry : thumbnails.entrySet()) {
                            final int column = entry.getKey();
                            if (column >= rowVideoIds.size()) {
                                break;
                            }
                            FeedViewCountPatch.ThumbnailFrame frame = createShortsFrame(
                                    root, entry.getValue(), true, textRects, column);
                            retry |= frame.estimated();
                            cards.add(root);
                            cardIds.add(rowVideoIds.get(column));
                            shortsFrames.add(frame);
                            rowColumns = column + 1;
                        }
                    }
                }
                if (retry) {
                    scheduleRetry(root);
                } else {
                    retries.remove(root);
                }
                // The root host was a row of more Shorts before. The first column is the root host itself.
                Integer previousColumns = rowColumns > 1
                        ? shortsRowColumns.put(root, rowColumns)
                        : shortsRowColumns.remove(root);
                for (int column = Math.max(1, rowColumns); previousColumns != null && column < previousColumns; column++) {
                    FeedViewCountPatch.ThumbnailFrame removed =
                            new FeedViewCountPatch.ThumbnailFrame(null, null, false, column);
                    FeedEngagementCountsPatch.onCardLaidOut(root, null, removed);
                    FeedViewCountPatch.onCardLaidOut(root, null, removed);
                    ShortsDurationPatch.onCardLaidOut(root, null, removed);
                }
                boolean contentPending = NOT_READY.equals(videoId);
                for (FeedViewCountPatch.ThumbnailFrame frame : shortsFrames) {
                    // The title or the thumbnail of the Short is not drawn yet.
                    contentPending |= frame.estimated();
                }
                if (contentPending) {
                    // Checked before each frame only until the first retries are done, as a card that never
                    // draws its texts is not checked again before each frame.
                    Integer attempt = retries.get(root);
                    if (attempt == null || attempt < MAX_RETRIES) {
                        contentChecks.add(root);
                    }
                }
                if (NOT_READY.equals(videoId)) {
                    if (enteringVideoId != null && cards.isEmpty()) {
                        FeedEngagementCountsPatch.onCardLaidOut(root, enteringVideoId, null);
                        FeedViewCountPatch.onCardLaidOut(root, enteringVideoId, null);
                        ShortsDurationPatch.onCardLaidOut(root, null, null);
                    }
                    // The like count of the Shorts whose title is not drawn yet.
                    for (int i = 0; i < shortsFrames.size(); i++) {
                        FeedViewCountPatch.ThumbnailFrame frame = shortsFrames.get(i);
                        if (frame.estimated()) {
                            if (rowColumns <= 1) {
                                cardVideoIds.put(cards.get(i), cardIds.get(i));
                            }
                            FeedEngagementCountsPatch.onCardLaidOut(cards.get(i), cardIds.get(i), frame);
                            ShortsDurationPatch.onCardLaidOut(cards.get(i), cardIds.get(i), frame);
                        }
                    }
                    FeedVideoActionsPatch.onCardLaidOut(root, null, false);
                    continue;
                }
                if (videoId == null) {
                    cardVideoIds.remove(root);
                } else {
                    cardVideoIds.put(root, videoId);
                }
                String cardVideoId = PLAYLIST.equals(videoId) ? null : videoId;

                List<WeakReference<ViewGroup>> previousCards;
                if (cards.isEmpty()) {
                    previousCards = innerCards.remove(root);
                } else {
                    List<WeakReference<ViewGroup>> cardRefs = new ArrayList<>(cards.size());
                    for (ViewGroup card : cards) {
                        cardRefs.add(new WeakReference<>(card));
                    }
                    previousCards = innerCards.put(root, cardRefs);
                }
                if (previousCards != null) {
                    for (WeakReference<ViewGroup> previousRef : previousCards) {
                        ViewGroup previous = previousRef.get();
                        // Litho reuses the hosts, so a previous card can be in another root host now,
                        // which draws on it.
                        if (previous != null && !cards.contains(previous) && findRootHost(previous) == root) {
                            cardVideoIds.remove(previous);
                            FeedEngagementCountsPatch.onCardLaidOut(previous, null, null);
                            if (shortsCards.remove(previous)) {
                                FeedViewCountPatch.onCardLaidOut(previous, null, null);
                                ShortsDurationPatch.onCardLaidOut(previous, null, null);
                            }
                            FeedViewCountPatch.onRowThumbnailLaidOut(previous, null, null);
                        }
                    }
                }
                for (int i = 0; i < cards.size(); i++) {
                    ViewGroup card = cards.get(i);
                    String cardId = cardIds.get(i);
                    if (NOT_READY.equals(cardId)) {
                        continue;
                    }
                    if (cardId == null || rowColumns > 1) {
                        // A row of Shorts is not the card of one of them.
                        cardVideoIds.remove(card);
                    } else {
                        cardVideoIds.put(card, cardId);
                    }
                    FeedViewCountPatch.ThumbnailFrame shortsFrame = i < shortsFrames.size() ? shortsFrames.get(i) : null;
                    if (shortsFrame != null && shortsFrame.estimated()) {
                        FeedEngagementCountsPatch.onCardLaidOut(card, cardId, shortsFrame);
                        ShortsDurationPatch.onCardLaidOut(card, cardId, shortsFrame);
                        continue;
                    }
                    if (shortsFrame != null) {
                        shortsCards.add(card);
                        FeedEngagementCountsPatch.onCardLaidOut(card, cardId, shortsFrame);
                        FeedViewCountPatch.onCardLaidOut(card, cardId, shortsFrame);
                        ShortsDurationPatch.onCardLaidOut(card, cardId, shortsFrame);
                        continue;
                    }
                    if (shortsCards.remove(card)) {
                        FeedViewCountPatch.onCardLaidOut(card, null, null);
                        ShortsDurationPatch.onCardLaidOut(card, null, null);
                    }
                    FeedEngagementCountsPatch.onCardLaidOut(card, PLAYLIST.equals(cardId) ? null : cardId, sideFrame);
                    if (card == sideThumbnail || sideFrame != null) {
                        FeedViewCountPatch.onRowThumbnailLaidOut(card, PLAYLIST.equals(cardId) ? null : cardId, sideFrame);
                    }
                }
                // Not the video of a card with the thumbnail beside the texts.
                String fullWidthCardVideoId = fullWidthCard && cards.isEmpty() ? cardVideoId : null;
                // The root host of a Short of a shelf is the card of the Short.
                if (!cards.contains(root)) {
                    String rootVideoId = enteringVideoId != null && cards.isEmpty()
                            ? enteringVideoId
                            : fullWidthCardVideoId;
                    FeedEngagementCountsPatch.onCardLaidOut(root, rootVideoId, null);
                    FeedViewCountPatch.onCardLaidOut(root, rootVideoId, null);
                    ShortsDurationPatch.onCardLaidOut(root, null, null);
                }
                FeedVideoActionsPatch.onCardLaidOut(root, fullWidthCardVideoId, true);
                PostImageDownloadPatch.onRootLaidOut(root);
                PostTranslatePatch.onRootLaidOut(root);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "updateRoots failure", ex);
        }
    };

    /**
     * Checks the cards after the layout pass, before the frame is drawn, so what is drawn on a card
     * is shown with the card, such as on a card that enters the list.
     */
    private static final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        if (!contentChecks.isEmpty()) {
            for (ViewGroup root : contentChecks.toArray(new ViewGroup[0])) {
                if (root != null) {
                    rootsToUpdate.put(root, Boolean.TRUE);
                }
            }
            contentChecks.clear();
            rootsUpdateScheduled = true;
        }
        if (rootsUpdateScheduled) {
            updateRootsRunnable.run();
        }
        return true;
    };

    /**
     * @return A hash of all that a check of the card uses and that a scroll can change: what is drawn on the card,
     *         and if the edges of the card, and of the cards inside it, are shown.
     */
    private static int getShownContentHash(ViewGroup root) {
        int hash = 31 * ElementHostsPatch.getDrawnContentHash(root) + getShownEdges(root);
        List<WeakReference<ViewGroup>> cards = innerCards.get(root);
        if (cards != null) {
            for (WeakReference<ViewGroup> cardRef : cards) {
                ViewGroup card = cardRef.get();
                hash = 31 * hash + (card == null ? 0 : getShownEdges(card));
            }
        }
        return hash;
    }

    private static int getShownEdges(ViewGroup card) {
        if (!card.getLocalVisibleRect(visibleRect)) {
            return 0;
        }
        return 1 + (visibleRect.top > 0 ? 1 : 0) + (visibleRect.bottom < card.getHeight() ? 2 : 0)
                + (visibleRect.left > 0 ? 4 : 0) + (visibleRect.right < card.getWidth() ? 8 : 0);
    }

    /**
     * Checks the cards that are partly shown when the list scrolls, before the frame is drawn,
     * so what is drawn on a card that enters the list is shown as soon as it's drawn by Litho.
     */
    private static final ViewTreeObserver.OnScrollChangedListener scrollListener = () -> {
        if (scrollChecks.isEmpty()) {
            return;
        }
        boolean changed = false;
        for (ViewGroup root : scrollChecks.toArray(new ViewGroup[0])) {
            if (root == null || !root.isAttachedToWindow()) {
                continue;
            }
            // Most scroll steps only move the card, and a check of the same content finds the same.
            // Unless the last check asked for a retry, such as for a video whose element is not parsed yet.
            Integer hash = getShownContentHash(root);
            Integer checkedHash = scrollCheckHashes.put(root, hash);
            if (checkedHash == null) {
                root.addOnAttachStateChangeListener(scrollCheckDetachListener);
            }
            if (!hash.equals(checkedHash) || retries.containsKey(root)) {
                rootsToUpdate.put(root, Boolean.TRUE);
                changed = true;
            }
        }
        if (changed) {
            updateRootsRunnable.run();
        }
    };

    /**
     * Injection point.
     * Called when a compact video is bound, such as a video of the watch history, which is not drawn by Litho.
     * The like count and the view count are drawn on its thumbnail, the same as on the thumbnails beside the texts
     * of the Litho lists, and its duration is drawn as glass.
     */
    public static void onCompactVideoBound(TextView titleView, @Nullable String videoId) {
        if (!FeedEngagementCountsPatch.ENABLED && !FeedViewCountPatch.ENABLED && !GlassThumbnailBadgesPatch.ENABLED) {
            return;
        }
        try {
            View thumbnail = null;
            ViewParent parent = titleView.getParent();
            for (int depth = 0; depth < MAX_THUMBNAIL_SEARCH_DEPTH && thumbnail == null
                    && parent instanceof ViewGroup group; depth++) {
                thumbnail = group.findViewById(COMPACT_THUMBNAIL_ID);
                parent = group.getParent();
            }
            if (!(thumbnail instanceof ViewGroup)) {
                return;
            }
            if (!compactVideoIds.containsKey(thumbnail)) {
                // The duration is set after the title, and is placed when the thumbnail is laid out.
                thumbnail.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                     oldLeft, oldTop, oldRight, oldBottom) -> updateCompactVideo(view));
            }
            compactVideoIds.put(thumbnail, videoId);
            updateCompactVideo(thumbnail);
        } catch (Exception ex) {
            Logger.printException(() -> "onCompactVideoBound failure", ex);
        }
    }

    private static void updateCompactVideo(View thumbnail) {
        if (thumbnail.getWidth() == 0) {
            return;
        }
        Rect duration = null;
        View durationView = thumbnail.findViewById(COMPACT_DURATION_ID);
        if (durationView != null && durationView.getVisibility() == View.VISIBLE && durationView.getWidth() > 0) {
            duration = new Rect(0, 0, durationView.getWidth(), durationView.getHeight());
            ((ViewGroup) thumbnail).offsetDescendantRectToMyCoords(durationView, duration);
        }
        GlassThumbnailBadgesPatch.onCompactVideoLaidOut(thumbnail, durationView);
        Rect frame = new Rect(0, 0, thumbnail.getWidth(), thumbnail.getHeight());
        if (duration == null) {
            // The duration is not found, so its position is estimated, and the badge does not overlap it.
            duration = FeedViewCountPatch.estimateDurationBadge(thumbnail, frame, null);
        }
        String videoId = compactVideoIds.get(thumbnail);
        FeedViewCountPatch.ThumbnailFrame thumbnailFrame = new FeedViewCountPatch.ThumbnailFrame(duration, frame, false, 0);
        FeedEngagementCountsPatch.onCardLaidOut(thumbnail, videoId, thumbnailFrame);
        // The view count is the text below the channel, in the row of the thumbnail.
        TextView details = null;
        if (thumbnail.getParent() instanceof View row
                && row.findViewById(COMPACT_DETAILS_ID) instanceof TextView text) {
            details = text;
        }
        FeedViewCountPatch.onCompactVideoLaidOut(thumbnail, videoId, details, thumbnailFrame);
    }

    /**
     * Injection point.
     * Called after a host has laid out its children.
     */
    public static void onComponentHostLayout(ViewGroup host) {
        if (!ENABLED) {
            return;
        }
        try {
            ViewGroup root = findRootHost(host);
            if (root == null) {
                return;
            }
            requestUpdate(root);
        } catch (Exception ex) {
            Logger.printException(() -> "onComponentHostLayout failure", ex);
        }
    }

    /**
     * Checks the root host once the layout pass is done, such as after it was attached again.
     * Must be called on the main thread.
     */
    public static void requestUpdate(ViewGroup host) {
        // The host can be a card inside the root host, see innerCards.
        ViewGroup root = findRootHost(host);
        // A new layout can show another video, which is checked again as many times.
        retries.remove(root);
        scheduleUpdate(root);
    }

    /**
     * A badge drawn on the thumbnail of a card, which fades in when shown.
     */
    public abstract static class FadeInBadge extends Drawable {
        /** How opaque the badge is drawn, such as while it fades in. */
        protected int alpha = 255;
        @Nullable
        private ValueAnimator fadeIn;

        protected void startFadeIn() {
            endFadeIn();
            ValueAnimator animator = ValueAnimator.ofInt(0, 255);
            animator.setDuration(BADGE_FADE_IN_MS);
            animator.addUpdateListener(animation -> setAlpha((int) animation.getAnimatedValue()));
            fadeIn = animator;
            setAlpha(0);
            animator.start();
        }

        /**
         * Ends the fade in, so the badge is fully shown.
         */
        protected void endFadeIn() {
            if (fadeIn != null) {
                ValueAnimator animator = fadeIn;
                fadeIn = null;
                animator.end();
            }
        }

        @Override
        public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
