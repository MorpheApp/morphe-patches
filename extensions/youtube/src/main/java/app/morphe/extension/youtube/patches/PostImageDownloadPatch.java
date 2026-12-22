/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3966
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.LocaleList;
import android.provider.MediaStore;
import android.support.v7.widget.RecyclerView;
import android.util.TypedValue;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.LithoHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.spoof.SpoofAppVersionPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.FlyoutUtils;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Downloads the images and GIFs of posts.
 * <p>
 * Posts are drawn by Litho, so a post has no view of its own and does not know its images.
 * The element of a post includes the urls of its images and the texts it shows. When the element
 * is parsed, the label of its Share button gets an invisible marker of the post, and its texts are
 * mapped to its images. When a post is laid out, its Share button gives the images of the post.
 * Without the marker, such as for the posts of a shelf, the texts it shows are looked up,
 * and the images most of the texts belong to are the images of the post.
 * The posts of the community of a channel have a Quote button instead of the Share button, so the
 * label of their Comment button gets the marker instead. A post of the feed is a lockup like the
 * videos of the feed and has no Share button, so the label of its Like button gets the marker.
 * <p>
 * A download button is drawn left of the Share button of the post, after the last button of the row
 * of a marked Comment button, or before the menu button of a post of the feed. It downloads the image
 * the post shows, and a Download images item is added to the menu of the post, which downloads
 * all images of the post. Polls and posts with an embedded video are not used.
 * <p>
 * RenderNext draws a post with its own root view, whose element has the marker, and draws the buttons
 * of the post as icons. The download button is placed by the icons of the Share and Comment buttons.
 */
@SuppressWarnings("unused")
public final class PostImageDownloadPatch {

    public static final boolean ENABLED = isPatchIncluded() && Settings.POST_IMAGE_DOWNLOAD.get();

    private static final boolean USE_EXPERIMENTAL_ICONS = VersionCheckPatch.IS_20_31_OR_GREATER
            && !SpoofAppVersionPatch.isSpoofingToLessThan("20.31.00");

    private static final String DOWNLOAD_ICON = USE_EXPERIMENTAL_ICONS
            ? "yt_outline_experimental_download_vd_theme_24"
            : "yt_outline_download_black_24";

    /**
     * App texts of the Share button. The Share button of a post is described by a text
     * of the server, which is the same in the language of YouTube. The language of Morphe
     * can differ from it, so the texts are read in every language YouTube can use.
     */
    private static final String[] SHARE_LABEL_NAMES = {
            "reel_footer_share",
            "accessibility_send_share",
            "offline_share_button_text"
    };

    /** Folder of the saved images, inside the Pictures folder. */
    private static final String FOLDER = "YouTube";

    /** Size of the drawn icon, the same as the icons of the buttons of the post. */
    private static final int ICON_SIZE_DP = 24;
    private static final int MIN_BUTTON_DP = 36;
    private static final int MAX_BUTTON_DP = 48;
    /** Share buttons are small, which keeps other described views of the post apart. */
    private static final int MAX_SHARE_BUTTON_DP = 160;
    /** A button that ends this close to the Share button is left of it. */
    private static final int LEFT_NEIGHBOR_TOLERANCE_DP = 2;
    /** Space kept after the button, when it is placed after the last button of the row. */
    private static final int ROW_END_MARGIN_DP = 4;
    private static final int PRESSED_ALPHA = 0x1F;

    /** Smaller images of a post element are avatars, emojis and badges. */
    private static final int MIN_IMAGE_SIZE = 200;
    /** Options of an image url that ask for the image in its original size. */
    private static final String ORIGINAL_SIZE_OPTIONS = "=s0";
    private static final int MAX_DOWNLOAD_BYTES = 50 * 1024 * 1024;
    private static final int DOWNLOAD_BUFFER_SIZE = 16 * 1024;
    private static final int TIMEOUT_MS = 15_000;

    private static final int MIN_TEXT_LENGTH = 4;
    private static final int LONG_TEXT_LENGTH = 20;
    private static final int MAX_TEXTS = 2000;
    private static final int MAX_POSTS = 300;

    /** Value of a text shown by more than one post. */
    private static final String AMBIGUOUS = "";

    /**
     * Value of a text of a post that is not used, such as a poll.
     * Never a key of post images, which are urls.
     */
    private static final String NOT_IMAGE_POST = "not_image_post";

    /**
     * Included in the identifier of the post elements.
     */
    private static final String POST = "post";

    /**
     * Text of the element of a post of the feed, which is a lockup like the videos of the feed.
     */
    private static final String POSTS_LOCKUP = "posts_lockup";
    private static final byte[] POSTS_LOCKUP_BYTES = POSTS_LOCKUP.getBytes(StandardCharsets.US_ASCII);

    /** Icon of the Share button of a RenderNext post. */
    private static final String RENDER_NEXT_SHARE_ICON = "_SHARE_";
    /** Icons of the buttons of a RenderNext post the download button is placed next to, in order. */
    private static final String[] RENDER_NEXT_ANCHOR_ICONS = {RENDER_NEXT_SHARE_ICON, "_TEXT_BUBBLE_"};

    /**
     * Invisible character added to the label of the Share button of an image post, followed by
     * the number of the post in invisible tag digits (U+E0030 to U+E0039). The card of the post
     * is found by its Share button, also if its texts are too short or the post has no text.
     * Posts without a Share button have their Comment button or Like button marked instead.
     */
    private static final char BUTTON_LABEL_MARKER = '\u2064';
    private static final int TAG_DIGIT_ZERO = 0xE0030;
    /**
     * Invisible tag letter "L" (U+E004C) after the number of the post in the marker of a Like button,
     * see {@link Placement#BEFORE_LAST_BUTTON}.
     */
    private static final String LIKE_BUTTON_MARKER_SUFFIX = new String(Character.toChars(0xE004C));

    /**
     * Field numbers of the Share and Comment buttons of a post: the button runs a command with an
     * endpoint, and has the label of the button next to the command.
     */
    private static final int BUTTON_COMMAND_FIELD = 1;
    private static final int BUTTON_LABEL_FIELD = 2;
    private static final int INNERTUBE_COMMAND_FIELD = 169495254;
    private static final int SHARE_ENDPOINT_FIELD = 90650344;
    /**
     * The Comment button of a post runs a command that shows the comments panel of the post.
     */
    private static final int ENGAGEMENT_PANEL_FIELD = 138681778;
    /** Field numbers of an element inside an element, such as a post of a shelf of posts. */
    private static final int NESTED_ELEMENT_FIELD = 36905;
    private static final int NESTED_ELEMENT_ITEM_FIELD = 1;
    private static final String COMMENTS_PANEL_PREFIX = "post-comments-";
    /**
     * Field numbers of the Like button of a post of the feed: a toggle button with a button for each
     * state, and each button has its label in the label field of the button.
     */
    private static final int LIKE_TOGGLE_BUTTON_FIELD = 484585818;
    private static final int BUTTON_VIEW_MODEL_FIELD = 461054335;
    private static final int BUTTON_VIEW_MODEL_LABEL_FIELD = 5;
    private static final byte[] GGPHT_BYTES = "ggpht.com/".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] GOOGLE_USER_CONTENT_BYTES =
            "googleusercontent.com/".getBytes(StandardCharsets.US_ASCII);

    private static final Pattern IMAGE_URL_PATTERN = Pattern.compile(
            "(?:https?:)?//(?:yt\\d\\.ggpht\\.com|[a-z0-9]+\\.googleusercontent\\.com)/[^\\s\"'<>]+");
    /**
     * YouTube image host. It serves the images compressed again, while the same path on the lh3
     * host serves the image as it was uploaded.
     */
    private static final Pattern YOUTUBE_IMAGE_HOST_PATTERN =
            Pattern.compile("^https://yt\\d\\.(ggpht|googleusercontent)\\.com/");
    private static final String UPLOADED_IMAGE_HOST = "https://lh3.$1.com/";
    /** Size of an image url, such as =s1080 or =w640-h480. */
    private static final Pattern IMAGE_SIZE_PATTERN = Pattern.compile("(?:^|-)[swh](\\d{1,5})(?=-|$)");
    /** Thumbnail of a video, which an embedded video shows. */
    private static final Pattern VIDEO_THUMBNAIL_PATTERN = Pattern.compile("/vi(?:_webp)?/[A-Za-z0-9_-]{11}/");
    /** The shown text can join the lines of the post text, or show invisible format characters. */
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("[\\s\\p{Cf}]+");

    /** Text -> key of the post images, or {@link #AMBIGUOUS}. Oldest texts are removed first. */
    @GuardedBy("itself")
    private static final Map<String, String> textPostKeys = Utils
            .createSizeRestrictedMap(MAX_TEXTS, true);

    /** Key of the post images -> images of the post. */
    @GuardedBy("itself")
    private static final Map<String, List<PostImage>> postImages = Utils
            .createSizeRestrictedMap(MAX_POSTS, true);

    /** Key of the post images -> marker of the post, see {@link #BUTTON_LABEL_MARKER}. */
    @GuardedBy("postMarkers")
    private static final Map<String, String> postMarkers = Utils.createSizeRestrictedMap(MAX_POSTS, true);

    /** Marker of the post -> key of the post images. */
    @GuardedBy("postMarkers")
    private static final Map<String, String> markerPostKeys = Utils.createSizeRestrictedMap(MAX_POSTS, true);

    @GuardedBy("postMarkers")
    private static int lastPostNumber;

    /** Root host -> the post it shows. Used only on the main thread. */
    private static final Map<ViewGroup, PostCard> cards = new WeakHashMap<>();

    /**
     * Resets a button moved by {@link PostCard#placeButton}, once Litho removes its view,
     * which can be used again for another component.
     */
    private static final View.OnAttachStateChangeListener SHIFTED_BUTTON_RESET =
            new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(@NonNull View view) {
                }

                @Override
                public void onViewDetachedFromWindow(@NonNull View view) {
                    view.setTranslationX(0);
                    view.removeOnAttachStateChangeListener(this);
                }
            };

    @Nullable
    private static Drawable downloadIcon;
    @Nullable
    private static List<String> shareLabels;
    /** Languages of {@link #shareLabels}. */
    @Nullable
    private static String shareLabelLanguages;
    @Nullable
    private static PostCard pressedCard;

    /**
     * @param uploadedUrl Url of the image as it was uploaded, or the original url if the image is
     *                    not on a YouTube image host.
     * @param originalUrl Url of the image in its original size.
     * @param shownSize   Size of the shown image, from the options of its url.
     */
    private record PostImage(String uploadedUrl, String originalUrl, String shownUrl, int shownSize) {
    }

    /**
     * @param rect Bounds of the button in the root host.
     */
    private record RowButton(View view, Rect rect) {
    }

    /**
     * Where the download button is placed in the row of the anchor button.
     */
    private enum Placement {
        /** Left of the Share button, or else after the last button of the row. */
        LEFT_OF_ANCHOR,
        /** After the last button of the row, or else left of the anchor button. */
        ROW_END,
        /**
         * Before the last button of the row, the menu button of a post of the feed. The buttons from
         * the Like button to the last button are moved left, as they have no space between them.
         */
        BEFORE_LAST_BUTTON
    }

    private enum UrlKind {
        NONE,
        /** An avatar or an emoji. */
        AVATAR,
        IMAGE
    }

    private enum ImageType {
        GIF("gif", "image/gif"),
        WEBP("webp", "image/webp"),
        PNG("png", "image/png"),
        JPEG("jpg", "image/jpeg");

        final String extension;
        final String mimeType;

        ImageType(String extension, String mimeType) {
            this.extension = extension;
            this.mimeType = mimeType;
        }
    }

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private PostImageDownloadPatch() {
    }

    // region Elements

    private static boolean isPostText(String text) {
        return (text.length() >= MIN_TEXT_LENGTH || isEmojiText(text))
                && !FeedVideoCardsPatch.hasTemplate(text)
                && !text.startsWith("http");
    }

    /**
     * @return If the text has only emojis or symbols, such as the text of a post that is a single emoji.
     *         Short texts with letters or numbers, such as counts, are shown by many posts.
     */
    private static boolean isEmojiText(String text) {
        boolean hasSymbol = false;
        for (int i = 0, length = text.length(); i < length; ) {
            final int codePoint = text.codePointAt(i);
            if (Character.isLetterOrDigit(codePoint)) {
                return false;
            }
            if (Character.getType(codePoint) == Character.OTHER_SYMBOL) {
                hasSymbol = true;
            }
            i += Character.charCount(codePoint);
        }
        return hasSymbol;
    }

    private static String normalize(String text) {
        return WHITESPACE_PATTERN.matcher(text).replaceAll(" ").trim();
    }

    /**
     * @return The start of a text cut off with an ellipsis, such as a long post text
     *         followed by Read more, or null if the text is not cut off.
     */
    @Nullable
    private static String getCutOffStart(String text) {
        int index = text.indexOf("...");
        if (index < 0) {
            index = text.indexOf('…');
        }
        return index >= LONG_TEXT_LENGTH ? normalize(text.substring(0, index)) : null;
    }

    /**
     * @return The size the url asks for, or {@link Integer#MAX_VALUE} if it does not ask for one.
     */
    private static int getImageSize(String options) {
        int size = Integer.MAX_VALUE;
        Matcher matcher = IMAGE_SIZE_PATTERN.matcher(options);
        while (matcher.find()) {
            //noinspection ConstantConditions
            final int value = Integer.parseInt(matcher.group(1));
            if (value > 0) {
                size = Math.min(size, value);
            }
        }
        return size;
    }

    /** Avatars and emojis are cropped to a circle or to a square without a border. */
    private static boolean isAvatarOptions(String options) {
        return options.contains("-k-") || options.contains("no-rj");
    }

    private static UrlKind getUrlKind(String text) {
        UrlKind kind = UrlKind.NONE;
        Matcher matcher = IMAGE_URL_PATTERN.matcher(text);
        while (matcher.find()) {
            String url = matcher.group();
            final int optionsIndex = url.indexOf('=');
            String options = optionsIndex < 0 ? "" : url.substring(optionsIndex + 1);
            if (isAvatarOptions(options)) {
                kind = UrlKind.AVATAR;
            } else if (getImageSize(options) >= MIN_IMAGE_SIZE) {
                return UrlKind.IMAGE;
            }
        }
        return kind;
    }

    /**
     * Injection point.
     * <p>
     * Called when an element is parsed. Only the label of the Share, Comment or Like button
     * of image posts is changed.
     */
    public static byte[] onElementLoaded(byte[] bytes) {
        if (!ENABLED || bytes == null || (FeedVideoCardsPatch.templateTextLacks(bytes, POST)
                && !FeedVideoCardsPatch.contains(bytes, POSTS_LOCKUP_BYTES))
                || !(FeedVideoCardsPatch.contains(bytes, GGPHT_BYTES)
                || FeedVideoCardsPatch.contains(bytes, GOOGLE_USER_CONTENT_BYTES))) {
            return bytes;
        }
        try {
            List<ProtoNode> root = ProtoNode.parse(bytes);
            if (root == null) {
                return bytes;
            }
            // Post texts with line breaks are not parsed as text fields.
            List<String> texts = ProtoNode.texts(root);

            final String elementIdentifier = findIdentifier(texts);
            if (elementIdentifier == null) {
                return bytes;
            }
            if (!elementIdentifier.contains(POST)) {
                if (texts.contains(POSTS_LOCKUP)) {
                    // A post of the feed is a lockup, like the videos of the feed, and has no Share button.
                    String key = registerPost(texts, elementIdentifier, isImagePost(texts, null));
                    if (isImagePostKey(key) && !markLikeButton(root, getPostMarker(key) + LIKE_BUTTON_MARKER_SUFFIX)) {
                        Logger.printDebug(() -> "Post lockup without a Like button: " + elementIdentifier);
                    }
                } else {
                    // A shelf of posts, such as the community of a channel in the feed,
                    // has an element for each post.
                    markNestedPosts(root);
                }
                return ProtoNode.isModified(root) ? ProtoNode.write(root) : bytes;
            }

            if (!elementIdentifier.contains("shelf")) {
                String key = registerPost(texts, elementIdentifier, isImagePost(texts, elementIdentifier));
                if (isImagePostKey(key)) {
                    markShareOrCommentButton(root, getPostMarker(key), elementIdentifier);
                }
                return ProtoNode.isModified(root) ? ProtoNode.write(root) : bytes;
            }

            // A shelf of many posts. Each post starts with the avatar of its channel.
            List<List<String>> posts = new ArrayList<>();
            List<String> current = new ArrayList<>();
            boolean currentHasImage = false;
            for (String text : texts) {
                final UrlKind kind = getUrlKind(text);
                if (kind == UrlKind.AVATAR && currentHasImage) {
                    posts.add(current);
                    current = new ArrayList<>();
                    currentHasImage = false;
                } else if (kind == UrlKind.IMAGE) {
                    currentHasImage = true;
                }
                current.add(text);
            }
            if (currentHasImage) {
                posts.add(current);
            }
            Logger.printDebug(() -> "Post shelf " + elementIdentifier + " with " + posts.size() + " posts");
            for (List<String> post : posts) {
                registerPost(post, elementIdentifier, isImagePost(post, null));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
        }
        return bytes;
    }

    /**
     * @return The identifier of the element, the first text that has a template name, or null if none.
     */
    @Nullable
    private static String findIdentifier(List<String> texts) {
        for (String text : texts) {
            if (FeedVideoCardsPatch.hasTemplate(text)) {
                return text;
            }
        }
        return null;
    }

    /**
     * @param key The result of {@link #registerPost}.
     */
    private static boolean isImagePostKey(@Nullable String key) {
        return key != null && !key.equals(NOT_IMAGE_POST);
    }

    /**
     * Only posts of images. Polls with images and posts with an embedded video are not used,
     * as their images are not the images of the post.
     *
     * @param identifier The identifier of the element of the post, or null for a post of a shelf.
     */
    private static boolean isImagePost(List<String> texts, @Nullable String identifier) {
        if (identifier != null && !identifier.startsWith("images_post")) {
            Logger.printDebug(() -> "Not an image post: " + identifier);
            return false;
        }
        for (String text : texts) {
            if (FeedVideoCardsPatch.hasTemplate(text) && (text.contains("options_post") || text.contains("poll_post")
                    || text.contains("videos_post") || text.contains("shared_post"))) {
                Logger.printDebug(() -> "Not an image post: " + text);
                return false;
            }
            if (text.contains("/vi") && VIDEO_THUMBNAIL_PATTERN.matcher(text).find()) {
                Logger.printDebug(() -> "Post with an embedded video: " + identifier);
                return false;
            }
        }
        return true;
    }

    /**
     * Maps the texts of a post to its images. The texts of a post that is not used, such as
     * a poll, are mapped too, so its card is not matched to another post that shares some
     * of its texts.
     *
     * @return The key of the post images, {@link #NOT_IMAGE_POST}, or null if the post has no images.
     */
    @Nullable
    private static String registerPost(List<String> texts, String elementIdentifier,
                                       boolean isImagePost) {
        String key = NOT_IMAGE_POST;
        if (isImagePost) {
            Map<String, PostImage> images = findImages(texts);
            if (images.isEmpty()) {
                return null;
            }
            key = String.join("\n", images.keySet());
            synchronized (postImages) {
                postImages.put(key, new ArrayList<>(images.values()));
            }
            final int imageCount = images.size();
            Logger.printDebug(() -> "Post element " + elementIdentifier + " with " + imageCount + " images");
        }

        synchronized (textPostKeys) {
            for (String postText : texts) {
                String text = normalize(postText);
                if (!isPostText(text)) {
                    continue;
                }
                String previous = textPostKeys.get(text);
                if (previous == null) {
                    textPostKeys.put(text, key);
                } else if (!previous.equals(key)) {
                    textPostKeys.put(text, AMBIGUOUS);
                }
            }
        }
        return key;
    }

    /**
     * @return The marker of the post, see {@link #BUTTON_LABEL_MARKER}.
     */
    private static String getPostMarker(String key) {
        synchronized (postMarkers) {
            String marker = postMarkers.get(key);
            if (marker == null) {
                StringBuilder builder = new StringBuilder().append(BUTTON_LABEL_MARKER);
                String number = String.valueOf(++lastPostNumber);
                for (int i = 0, length = number.length(); i < length; i++) {
                    builder.appendCodePoint(TAG_DIGIT_ZERO + number.charAt(i) - '0');
                }
                marker = builder.toString();
                postMarkers.put(key, marker);
                markerPostKeys.put(marker, key);
            }
            return marker;
        }
    }

    /**
     * Adds the marker to the label, if it is a text without a marker.
     *
     * @return If the label is a text.
     */
    private static boolean addMarker(@Nullable ProtoNode label, String marker) {
        if (label == null || !label.isText()) {
            return false;
        }
        String text = label.getText();
        if (text.indexOf(BUTTON_LABEL_MARKER) < 0) {
            label.setText(text + marker);
        }
        return true;
    }

    /**
     * Adds the marker of the post to its Share button, or to its Comment button if it has no Share button.
     * The posts of the community of a channel have a Quote button instead of the Share button.
     */
    private static void markShareOrCommentButton(List<ProtoNode> element, String marker, String identifier) {
        if (markCommandButton(element, marker, SHARE_ENDPOINT_FIELD, null)
                || markCommandButton(element, marker, ENGAGEMENT_PANEL_FIELD, COMMENTS_PANEL_PREFIX)) {
            return;
        }
        Logger.printDebug(() -> "Post without a Share or Comment button: " + identifier);
    }

    /**
     * Adds the marker of the post to the label of the button that runs a command with the endpoint,
     * see {@link #BUTTON_LABEL_MARKER}.
     *
     * @param endpointField  Field number of the endpoint, such as the share endpoint.
     * @param endpointPrefix Start of a text the endpoint must include, or null for any endpoint.
     * @return If the element has such a button.
     */
    private static boolean markCommandButton(List<ProtoNode> element, String marker,
                                             int endpointField, @Nullable String endpointPrefix) {
        boolean found = false;
        for (ProtoNode endpoint : ProtoNode.findMessages(element,
                BUTTON_COMMAND_FIELD, INNERTUBE_COMMAND_FIELD, endpointField)) {
            if (endpointPrefix != null && !hasTextStartingWith(endpoint, endpointPrefix)) {
                continue;
            }
            // The endpoint is inside the command of the button.
            ProtoNode command = endpoint.getParent();
            ProtoNode button = command == null || command.getParent() == null
                    ? null
                    : command.getParent().getParent();
            if (button != null && addMarker(ProtoNode.field(button.children, BUTTON_LABEL_FIELD), marker)) {
                found = true;
            }
        }
        return found;
    }

    private static boolean hasTextStartingWith(ProtoNode message, String prefix) {
        if (message.children == null) {
            return false;
        }
        for (String text : ProtoNode.texts(message.children)) {
            if (text.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Adds the marker of the post to the labels of its Like button, see {@link #BUTTON_LABEL_MARKER}.
     * A post of the feed has no Share button, and the Like button is the first button of its row.
     *
     * @return If the element has a Like button.
     */
    private static boolean markLikeButton(List<ProtoNode> element, String marker) {
        boolean found = false;
        for (ProtoNode toggle : ProtoNode.findMessages(element, LIKE_TOGGLE_BUTTON_FIELD)) {
            // The toggle button has a button for each state: Like and Unlike.
            for (ProtoNode button : ProtoNode.findMessages(toggle.children, BUTTON_VIEW_MODEL_FIELD)) {
                if (addMarker(ProtoNode.field(button.children, BUTTON_VIEW_MODEL_LABEL_FIELD), marker)) {
                    found = true;
                }
            }
        }
        return found;
    }

    /**
     * Registers the posts of the elements inside the element, such as the posts of a shelf,
     * and adds the marker of each post to its button.
     */
    private static void markNestedPosts(List<ProtoNode> root) {
        for (ProtoNode element : ProtoNode.findMessages(root, NESTED_ELEMENT_FIELD, NESTED_ELEMENT_ITEM_FIELD)) {
            if (element.children == null) {
                continue;
            }
            List<String> texts = ProtoNode.texts(element.children);
            String identifier = findIdentifier(texts);
            if (identifier == null || !identifier.contains(POST)) {
                continue;
            }
            String key = registerPost(texts, identifier, isImagePost(texts, null));
            if (isImagePostKey(key)) {
                markShareOrCommentButton(element.children, getPostMarker(key), identifier);
            }
        }
    }

    /**
     * @return The key of the post images from the marker of the button, or null if it has no marker.
     */
    @Nullable
    private static String getMarkedPostKey(View button) {
        CharSequence description = button.getContentDescription();
        if (description == null) {
            return null;
        }
        String text = description.toString();
        final int markerIndex = text.indexOf(BUTTON_LABEL_MARKER);
        if (markerIndex < 0) {
            return null;
        }
        int markerEnd = text.length();
        if (text.endsWith(LIKE_BUTTON_MARKER_SUFFIX)) {
            markerEnd -= LIKE_BUTTON_MARKER_SUFFIX.length();
        }
        synchronized (postMarkers) {
            return markerPostKeys.get(text.substring(markerIndex, markerEnd));
        }
    }

    private static boolean isLikeButton(View button) {
        CharSequence description = button.getContentDescription();
        return description != null && description.toString().endsWith(LIKE_BUTTON_MARKER_SUFFIX);
    }

    /**
     * @return Base url -> image, in the order of the post.
     */
    private static Map<String, PostImage> findImages(List<String> texts) {
        Map<String, PostImage> images = new LinkedHashMap<>();
        for (String text : texts) {
            Matcher matcher = IMAGE_URL_PATTERN.matcher(text);
            while (matcher.find()) {
                String url = matcher.group();
                if (url.startsWith("//")) {
                    url = "https:" + url;
                }
                final int optionsIndex = url.indexOf('=');
                String base = optionsIndex < 0 ? url : url.substring(0, optionsIndex);
                String options = optionsIndex < 0 ? "" : url.substring(optionsIndex + 1);
                if (isAvatarOptions(options)) {
                    continue;
                }
                final int size = getImageSize(options);
                if (size < MIN_IMAGE_SIZE) {
                    continue;
                }
                // The largest shown size of each image.
                PostImage previous = images.get(base);
                if (previous == null || size > previous.shownSize()) {
                    String originalUrl = base + ORIGINAL_SIZE_OPTIONS;
                    String uploadedUrl = YOUTUBE_IMAGE_HOST_PATTERN.matcher(originalUrl)
                            .replaceFirst(UPLOADED_IMAGE_HOST);
                    images.put(base, new PostImage(uploadedUrl, originalUrl, url, size));
                }
            }
        }
        return images;
    }

    // endregion

    // region Cards

    private static void collectTexts(ViewGroup host, List<String> texts) {
        for (CharSequence text : ElementHostsPatch.getTexts(host)) {
            if (text != null) {
                addPostText(texts, text);
            }
        }
        for (int i = 0, count = host.getChildCount(); i < count; i++) {
            View view = host.getChildAt(i);
            CharSequence description = view.getContentDescription();
            if (description != null) {
                addPostText(texts, description);
            }
            if (view instanceof ViewGroup child && LithoHostsPatch.isLithoHost(child)) {
                collectTexts(child, texts);
            }
        }
    }

    private static void addPostText(List<String> texts, CharSequence text) {
        String item = text.toString().trim();
        if (isPostText(item) && !texts.contains(item)) {
            texts.add(item);
        }
    }

    /**
     * @return The key of the images of the post the root host shows, or null if it is not a post.
     */
    @Nullable
    private static String findPostKey(ViewGroup root) {
        List<String> texts = new ArrayList<>();
        collectTexts(root, texts);
        if (texts.isEmpty()) {
            return null;
        }

        Map<String, Integer> scores = new HashMap<>();
        synchronized (textPostKeys) {
            for (String shown : texts) {
                String text = normalize(shown);
                String key = textPostKeys.get(text);
                if (key == null) {
                    // A long post text is cut off and shows only its start,
                    // or is shown with other line breaks or links.
                    String start = getCutOffStart(shown);
                    if (start != null) {
                        key = findKeyByStart(start);
                    } else if (text.length() >= LONG_TEXT_LENGTH) {
                        key = findKeyByStart(text);
                    }
                }
                if (NOT_IMAGE_POST.equals(key)) {
                    if (text.length() >= LONG_TEXT_LENGTH) {
                        // The card shows a post that is not used, such as a poll.
                        return null;
                    }
                    continue;
                }
                if (key == null || key.equals(AMBIGUOUS)) {
                    continue;
                }
                final int score = text.length() >= LONG_TEXT_LENGTH ? 2 : 1;
                scores.merge(key, score, Integer::sum);
            }
        }
        return FeedVideoCardsPatch.findBestMatch(scores);
    }

    /**
     * @return The key of the post with a text that starts with the text,
     *         {@link #AMBIGUOUS} if many posts do, or null if none.
     */
    @GuardedBy("textPostKeys")
    @Nullable
    private static String findKeyByStart(String start) {
        String found = null;
        for (Map.Entry<String, String> entry : textPostKeys.entrySet()) {
            String key = entry.getValue();
            String text = entry.getKey();
            if (key.equals(AMBIGUOUS) || !(text.startsWith(start)
                    || (text.length() >= LONG_TEXT_LENGTH && start.startsWith(text)))) {
                continue;
            }
            if (found != null && !found.equals(key)) {
                return AMBIGUOUS;
            }
            found = key;
        }
        return found;
    }

    @Nullable
    private static List<PostImage> getImages(@Nullable String key) {
        if (key == null) {
            return null;
        }
        synchronized (postImages) {
            List<PostImage> images = postImages.get(key);
            return images == null || images.isEmpty() ? null : new ArrayList<>(images);
        }
    }

    /**
     * @return The languages YouTube can show the texts of the server in: the language of the
     *         YouTube views, the languages of the device, and the language of Morphe.
     */
    private static Set<Locale> getShareLabelLocales(View view) {
        Set<Locale> locales = new LinkedHashSet<>();
        addLocales(locales, view.getResources().getConfiguration().getLocales());
        locales.add(Locale.getDefault());
        addLocales(locales, LocaleList.getDefault());
        return locales;
    }

    private static void addLocales(Set<Locale> locales, LocaleList list) {
        for (int i = 0, size = list.size(); i < size; i++) {
            locales.add(list.get(i));
        }
    }

    /**
     * The languages are only changed to read texts of the app. If the app does not have a language
     * (such as an APKM bundle without it), the texts fall back like the texts the app shows.
     */
    @SuppressLint("AppBundleLocaleChanges")
    private static List<String> getShareLabels(View view) {
        Set<Locale> locales = getShareLabelLocales(view);
        String languages = locales.toString();
        if (shareLabels == null || !languages.equals(shareLabelLanguages)) {
            List<String> labels = new ArrayList<>();
            // Texts in the language of Morphe.
            for (String name : SHARE_LABEL_NAMES) {
                addShareLabel(labels, ResourceUtils.getString(name));
            }
            final int systemShareId = ResourceUtils.getSystemStringIdentifier("share");
            if (systemShareId != 0) {
                addShareLabel(labels, Utils.getContext().getString(systemShareId));
            }
            // Texts in the languages YouTube can use. The resources are read from the view,
            // since the resources of Morphe are in the language of Morphe.
            List<Integer> ids = new ArrayList<>();
            for (String name : SHARE_LABEL_NAMES) {
                final int id = ResourceUtils.getStringIdentifier(name);
                if (id != 0) {
                    ids.add(id);
                }
            }
            if (systemShareId != 0) {
                ids.add(systemShareId);
            }
            Context context = view.getContext();
            for (Locale locale : locales) {
                try {
                    Configuration configuration = new Configuration(view.getResources().getConfiguration());
                    configuration.setLocales(new LocaleList(locale));
                    Resources resources = context.createConfigurationContext(configuration).getResources();
                    for (int id : ids) {
                        addShareLabel(labels, resources.getString(id));
                    }
                } catch (Exception ex) {
                    Logger.printInfo(() -> "Could not read the Share labels of: " + locale, ex);
                }
            }
            Logger.printDebug(() -> "Share button labels: " + labels + " languages: " + languages);
            shareLabels = labels;
            shareLabelLanguages = languages;
        }
        return shareLabels;
    }

    private static void addShareLabel(List<String> labels, @Nullable String label) {
        if (label == null) {
            return;
        }
        label = label.trim();
        if (!label.isEmpty() && !labels.contains(label)) {
            labels.add(label);
        }
    }

    private static boolean isShareDescription(CharSequence description, List<String> labels) {
        String text = description.toString();
        final int markerIndex = text.indexOf(BUTTON_LABEL_MARKER);
        text = (markerIndex < 0 ? text : text.substring(0, markerIndex)).trim();
        for (String label : labels) {
            if (text.equalsIgnoreCase(label)) {
                return true;
            }
        }
        return false;
    }

    /**
     * @return The button the download button is placed next to: the Share button of the post,
     *         or another marked button of the post. Null if it is not shown.
     */
    @Nullable
    private static View findAnchorButton(ViewGroup root, ViewGroup group, Rect rect,
                                        List<String> labels) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE) {
                continue;
            }
            CharSequence description = child.getContentDescription();
            if (description != null && (description.toString().indexOf(BUTTON_LABEL_MARKER) >= 0
                    || isShareDescription(description, labels))) {
                rect.set(0, 0, child.getWidth(), child.getHeight());
                root.offsetDescendantRectToMyCoords(child, rect);
                if (rect.width() > 0 && rect.width() <= Dim.dp(MAX_SHARE_BUTTON_DP)) {
                    return child;
                }
            }
            if (child instanceof ViewGroup host && LithoHostsPatch.isLithoHost(host)) {
                View found = findAnchorButton(root, host, rect, labels);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * Collects the other buttons in the row of the anchor button, such as the like and comment buttons.
     */
    private static void collectRowButtons(ViewGroup root, ViewGroup group, View anchor,
                                          Rect anchorRect, List<RowButton> row) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || child == anchor) {
                continue;
            }
            if (child.getContentDescription() != null) {
                Rect rect = new Rect(0, 0, child.getWidth(), child.getHeight());
                root.offsetDescendantRectToMyCoords(child, rect);
                if (rect.width() < root.getWidth() / 2
                        && rect.centerY() >= anchorRect.top && rect.centerY() <= anchorRect.bottom) {
                    row.add(new RowButton(child, rect));
                }
            }
            if (child instanceof ViewGroup host && LithoHostsPatch.isLithoHost(host)) {
                collectRowButtons(root, host, anchor, anchorRect, row);
            }
        }
    }

    /**
     * Called by {@link FeedVideoCardsPatch} once a root host was laid out.
     * Must be called on the main thread.
     */
    public static void onRootLaidOut(ViewGroup root) {
        if (!ENABLED) {
            return;
        }
        try {
            if (isRenderNextRoot(root)) {
                onRenderNextRootLaidOut(root);
                return;
            }

            PostCard card = cards.get(root);
            // Most root hosts are not posts and have no anchor button,
            // so the texts are only looked up for the ones that do.
            Rect anchorRect = new Rect();
            List<String> shareLabels = getShareLabels(root);
            View anchor = FeedVideoCardsPatch.isInDialog(root)
                    ? null
                    : findAnchorButton(root, root, anchorRect, shareLabels);
            String key = anchor == null ? null : getMarkedPostKey(anchor);
            if (key == null && anchor != null) {
                key = findPostKey(root);
            }
            if (key == null) {
                if (card != null) {
                    card.removeButton(root);
                    cards.remove(root);
                }
                if (anchor != null) {
                    // The element of the post can be parsed after the post was laid out.
                    FeedVideoCardsPatch.scheduleRetry(root);
                }
                return;
            }
            if (card == null) {
                card = new PostCard();
                cards.put(root, card);
            }
            card.key = key;
            //noinspection ConstantConditions
            final Placement placement = isShareDescription(anchor.getContentDescription(), shareLabels)
                    ? Placement.LEFT_OF_ANCHOR
                    : isLikeButton(anchor) ? Placement.BEFORE_LAST_BUTTON : Placement.ROW_END;
            if (!card.placeButton(root, anchor, anchorRect, placement)) {
                card.removeButton(root);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRootLaidOut failure", ex);
        }
    }

    private static boolean isRenderNextRoot(ViewGroup root) {
        return RenderNextElementsPatch.isRenderNextView(root) && RenderNextElementsPatch.getRootView(root) == root;
    }

    /**
     * A RenderNext post has no button views and no labels on its views: it draws its buttons as image units
     * of a view. The key of the post is found from the marker in the labels of the element of the root view,
     * and the download button is placed by the icons the post draws: left of the Share button,
     * or after the last button of the row of the Comment button.
     */
    private static void onRenderNextRootLaidOut(ViewGroup root) {
        PostCard card = cards.get(root);
        String key = FeedVideoCardsPatch.isInDialog(root) ? null : getRenderNextPostKey(root);
        List<RowButton> row = new ArrayList<>();
        DrawnIcon anchor = key == null ? null : findRenderNextAnchor(root, row);
        if (anchor == null) {
            if (card != null) {
                card.removeButton(root);
                cards.remove(root);
            }
            return;
        }

        if (card == null) {
            card = new PostCard();
            cards.put(root, card);
        }
        card.key = key;
        final Placement placement = anchor.is(RENDER_NEXT_SHARE_ICON) ? Placement.LEFT_OF_ANCHOR : Placement.ROW_END;
        if (!card.placeButton(root, anchor.view(), new Rect(anchor.rect()), placement, row)) {
            card.removeButton(root);
        }
    }

    /**
     * @return The key of the images of the post from the marker in its element, or null if it has none.
     */
    @Nullable
    private static String getRenderNextPostKey(ViewGroup root) {
        byte[] element = RenderNextElementsPatch.getRootViewElement(root);
        if (element == null) {
            return null;
        }
        String key = renderNextPostKeys.get(element);
        if (key == null) {
            key = "";
            List<ProtoNode> message = FeedVideoCardsPatch.templateTextLacks(element, POST)
                    && !FeedVideoCardsPatch.contains(element, POSTS_LOCKUP_BYTES)
                    ? null
                    : ProtoNode.parse(element);
            if (message != null) {
                for (String text : ProtoNode.texts(message)) {
                    final int markerIndex = text.indexOf(BUTTON_LABEL_MARKER);
                    if (markerIndex < 0) {
                        continue;
                    }
                    int markerEnd = text.length();
                    if (text.endsWith(LIKE_BUTTON_MARKER_SUFFIX)) {
                        markerEnd -= LIKE_BUTTON_MARKER_SUFFIX.length();
                    }
                    String found;
                    synchronized (postMarkers) {
                        found = markerPostKeys.get(text.substring(markerIndex, markerEnd));
                    }
                    if (found != null) {
                        key = found;
                        break;
                    }
                }
            }
            renderNextPostKeys.put(element, key);
        }
        return key.isEmpty() ? null : key;
    }

    /**
     * An icon drawn by a RenderNext view, such as a button of a post.
     *
     * @param rect  Bounds of the icon in the root view.
     * @param names Names of the icon.
     */
    private record DrawnIcon(View view, Rect rect, List<String> names) {
        boolean is(String icon) {
            for (String name : names) {
                if (name.contains(icon)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * Finds the Share button the RenderNext post draws, or else its Comment button.
     *
     * @param row Gets the other buttons in the row of the button.
     * @return The button, or null if none.
     */
    @Nullable
    private static DrawnIcon findRenderNextAnchor(ViewGroup root, List<RowButton> row) {
        List<DrawnIcon> icons = new ArrayList<>();
        collectRenderNextIcons(root, root, icons);
        DrawnIcon anchor = null;
        for (String name : RENDER_NEXT_ANCHOR_ICONS) {
            for (DrawnIcon icon : icons) {
                if (icon.is(name) && icon.rect().width() <= Dim.dp(MAX_SHARE_BUTTON_DP)) {
                    anchor = icon;
                    break;
                }
            }
            if (anchor != null) {
                break;
            }
        }
        if (anchor == null) {
            return null;
        }

        for (DrawnIcon icon : icons) {
            Rect rect = icon.rect();
            if (icon != anchor && rect.width() < root.getWidth() / 2
                    && rect.centerY() >= anchor.rect().top && rect.centerY() <= anchor.rect().bottom) {
                row.add(new RowButton(icon.view(), rect));
            }
        }
        return anchor;
    }

    private static void collectRenderNextIcons(ViewGroup root, View view, List<DrawnIcon> icons) {
        if (view.getVisibility() != View.VISIBLE) {
            return;
        }
        for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
            List<String> names = RenderNextElementsPatch.getImageIcons(image.unit());
            if (!names.isEmpty()) {
                Rect rect = new Rect(image.bounds());
                root.offsetDescendantRectToMyCoords(view, rect);
                icons.add(new DrawnIcon(view, rect, names));
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                collectRenderNextIcons(root, group.getChildAt(i), icons);
            }
        }
    }

    /**
     * Elements of the RenderNext root views -> the key of the images of their post, or empty if none.
     * Used only on the main thread.
     */
    private static final Map<byte[], String> renderNextPostKeys = new WeakHashMap<>();

    private static final class PostCard {
        String key;
        final DownloadButton button = new DownloadButton();
        boolean buttonAdded;
        /**
         * Buttons moved left to make room for the download button. Kept weakly, as they are in the root host,
         * which is the key of the post cards and would otherwise never be removed.
         */
        final List<WeakReference<View>> shiftedButtons = new ArrayList<>();

        /**
         * Places the button in the row of the anchor button.
         *
         * @return If the button was placed.
         */
        boolean placeButton(ViewGroup root, View anchorView, Rect anchor, Placement placement) {
            List<RowButton> row = new ArrayList<>();
            collectRowButtons(root, root, anchorView, anchor, row);
            return placeButton(root, anchorView, anchor, placement, row);
        }

        /**
         * Places the button in the row of the anchor button.
         *
         * @param row The other buttons in the row of the anchor button.
         * @return If the button was placed.
         */
        boolean placeButton(ViewGroup root, View anchorView, Rect anchor, Placement placement, List<RowButton> row) {
            resetShiftedButtons(root);
            final int size = Math.max(Dim.dp(MIN_BUTTON_DP), Math.min(Dim.dp(MAX_BUTTON_DP), anchor.height()));

            int leftNeighbor = 0;
            int rowRight = anchor.right;
            Rect last = null;
            for (RowButton rowButton : row) {
                Rect rect = rowButton.rect();
                if (rect.right <= anchor.left + Dim.dp(LEFT_NEIGHBOR_TOLERANCE_DP)) {
                    leftNeighbor = Math.max(leftNeighbor, rect.right);
                }
                rowRight = Math.max(rowRight, rect.right);
                if (rect.left >= anchor.right && (last == null || rect.right > last.right)) {
                    last = rect;
                }
            }

            final boolean roomLeft = anchor.left - leftNeighbor >= size;
            final boolean roomAtRowEnd = root.getWidth() - rowRight >= size + Dim.dp(ROW_END_MARGIN_DP);
            final int left;
            if (placement == Placement.BEFORE_LAST_BUTTON && roomLeft && last != null) {
                left = shiftButtons(root, anchorView, anchor, row, last, size) - size;
            } else if (roomLeft && (placement == Placement.LEFT_OF_ANCHOR || !roomAtRowEnd)) {
                left = anchor.left - size;
            } else if (roomAtRowEnd) {
                left = rowRight;
            } else {
                // A narrow card, such as a card of a shelf, has a gap between its buttons.
                final int gapEnd = placement == Placement.ROW_END ? findGapEnd(anchor, row, size) : -1;
                if (gapEnd < 0) {
                    Logger.printDebug(() -> "No room for the download button");
                    return false;
                }
                left = gapEnd - size;
            }
            final int top = anchor.centerY() - size / 2;
            button.setBounds(left, top, left + size, top + size);
            button.setColor(getIconColor(root));
            if (!buttonAdded) {
                root.getOverlay().add(button);
                buttonAdded = true;
            }
            button.invalidateSelf();
            return true;
        }

        /**
         * @return The right end of the widest gap between the buttons of the row that the button fits in,
         *         or -1 if none.
         */
        private static int findGapEnd(Rect anchor, List<RowButton> row, int size) {
            List<Rect> buttons = new ArrayList<>(row.size() + 1);
            buttons.add(anchor);
            for (RowButton rowButton : row) {
                buttons.add(rowButton.rect());
            }
            buttons.sort(Comparator.comparingInt(rect -> rect.left));
            int gapEnd = -1;
            int widestGap = size - 1;
            int previousRight = buttons.get(0).right;
            for (int i = 1, count = buttons.size(); i < count; i++) {
                Rect rect = buttons.get(i);
                final int gap = rect.left - previousRight;
                if (gap > widestGap) {
                    widestGap = gap;
                    gapEnd = rect.left;
                }
                previousRight = Math.max(previousRight, rect.right);
            }
            return gapEnd;
        }

        /**
         * Moves the anchor button and the buttons up to the last button of the row left by the size.
         *
         * @return The right end of the moved buttons, before they were moved.
         */
        private int shiftButtons(ViewGroup root, View anchorView, Rect anchor,
                                 List<RowButton> row, Rect last, int size) {
            List<View> shifted = new ArrayList<>();
            shifted.add(anchorView);
            int right = anchor.right;
            for (RowButton rowButton : row) {
                Rect rect = rowButton.rect();
                if (rect.left >= anchor.left && rect.right <= last.left + Dim.dp(LEFT_NEIGHBOR_TOLERANCE_DP)) {
                    shifted.add(rowButton.view());
                    right = Math.max(right, rect.right);
                }
            }
            for (View view : shifted) {
                // A view inside a moved view is moved with it.
                if (hasAncestorIn(view, shifted, root)) {
                    continue;
                }
                view.setTranslationX(-size);
                view.addOnAttachStateChangeListener(SHIFTED_BUTTON_RESET);
                shiftedButtons.add(new WeakReference<>(view));
            }
            return right;
        }

        private static boolean hasAncestorIn(View view, List<View> views, ViewGroup root) {
            for (ViewParent parent = view.getParent(); parent instanceof View parentView && parent != root;
                 parent = parent.getParent()) {
                if (views.contains(parentView)) {
                    return true;
                }
            }
            return false;
        }

        private void resetShiftedButtons(ViewGroup root) {
            for (WeakReference<View> ref : shiftedButtons) {
                View view = ref.get();
                if (view == null) {
                    continue;
                }
                view.removeOnAttachStateChangeListener(SHIFTED_BUTTON_RESET);
                // The view can be used again for another component.
                if (isDescendant(view, root)) {
                    view.setTranslationX(0);
                }
            }
            shiftedButtons.clear();
        }

        private static boolean isDescendant(View view, ViewGroup root) {
            for (ViewParent parent = view.getParent(); parent != null; parent = parent.getParent()) {
                if (parent == root) {
                    return true;
                }
            }
            return false;
        }

        void removeButton(ViewGroup root) {
            resetShiftedButtons(root);
            if (buttonAdded) {
                root.getOverlay().remove(button);
                buttonAdded = false;
            }
        }

        boolean isHit(float x, float y) {
            return buttonAdded && button.getBounds().contains(Math.round(x), Math.round(y));
        }
    }

    /**
     * Download icon of the app, drawn like the other buttons of the post.
     */
    private static final class DownloadButton extends TranslucentDrawable {
        private final Paint pressedPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean pressed;
        private int color = Color.WHITE;

        void setColor(int color) {
            this.color = color;
        }

        void setPressed(boolean pressed) {
            if (this.pressed != pressed) {
                this.pressed = pressed;
                invalidateSelf();
            }
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect bounds = getBounds();
            if (pressed) {
                pressedPaint.setColor(color);
                pressedPaint.setAlpha(PRESSED_ALPHA);
                canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(),
                        bounds.width() / 2f, pressedPaint);
            }
            Drawable icon = getDownloadIcon(color);
            if (icon != null) {
                final int iconSize = Dim.dp(ICON_SIZE_DP);
                final int left = bounds.centerX() - iconSize / 2;
                final int top = bounds.centerY() - iconSize / 2;
                icon.setBounds(left, top, left + iconSize, top + iconSize);
                icon.draw(canvas);
            }
        }
    }

    private static int downloadIconColor;

    /** Theme attribute of the color of the text of YouTube. */
    private static final String TEXT_PRIMARY_ATTRIBUTE = "ytTextPrimary";
    private static int textPrimaryAttribute;

    /**
     * @return The color of the icons of the buttons of a post. YouTube draws them in the color of
     *         its text, which is not pure white or black. Other colors are kept, such as the colors
     *         of a custom theme.
     */
    private static int getIconColor(View view) {
        final int color = ThemeUtils.getAppForegroundColor();
        if (color != Color.WHITE && color != Color.BLACK) {
            return color;
        }
        if (textPrimaryAttribute == 0) {
            textPrimaryAttribute = ResourceUtils.getAttrIdentifier(TEXT_PRIMARY_ATTRIBUTE);
        }
        TypedValue value = new TypedValue();
        if (textPrimaryAttribute != 0
                && view.getContext().getTheme().resolveAttribute(textPrimaryAttribute, value, true)
                && value.type >= TypedValue.TYPE_FIRST_COLOR_INT
                && value.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return value.data;
        }
        return color;
    }

    /**
     * @return The download icon of the buttons drawn on posts, in the color.
     */
    @Nullable
    private static Drawable getDownloadIcon(int color) {
        if (downloadIcon == null) {
            Drawable icon = ResourceUtils.getDrawable(DOWNLOAD_ICON);
            if (icon == null) {
                return null;
            }
            downloadIcon = icon.mutate();
            downloadIconColor = ~color;
        }
        if (downloadIconColor != color) {
            downloadIconColor = color;
            downloadIcon.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
        }
        return downloadIcon;
    }

    /**
     * Injection point.
     *
     * @return If the touch was handled and must not be given to the children.
     */
    public static boolean onComponentHostTouch(ViewGroup host, MotionEvent event) {
        if (!ENABLED || LithoHostsPatch.isLithoHost(host.getParent())) {
            return false;
        }
        try {
            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                clearPressed();
                PostCard card = cards.get(host);
                if (card == null || !card.isHit(event.getX(), event.getY())) {
                    return false;
                }
                pressedCard = card;
                card.button.setPressed(true);
                return true;
            }

            PostCard card = pressedCard;
            if (card == null || cards.get(host) != card) {
                return false;
            }
            switch (action) {
                case MotionEvent.ACTION_MOVE -> card.button.setPressed(card.isHit(event.getX(), event.getY()));
                case MotionEvent.ACTION_UP -> {
                    final boolean hit = card.isHit(event.getX(), event.getY());
                    clearPressed();
                    if (hit) {
                        host.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        download(getShownImages(host, getImages(card.key)));
                    }
                }
                case MotionEvent.ACTION_CANCEL -> clearPressed();
            }
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onComponentHostTouch failure", ex);
            clearPressed();
        }
        return false;
    }

    private static void clearPressed() {
        if (pressedCard != null) {
            pressedCard.button.setPressed(false);
            pressedCard = null;
        }
    }

    /**
     * @return The image the post shows now, or all images if it is not known.
     */
    @Nullable
    private static List<PostImage> getShownImages(ViewGroup root, @Nullable List<PostImage> images) {
        if (images == null || images.size() < 2) {
            return images;
        }
        View carousel = findImageCarousel(root, null);
        final int index = carousel instanceof RecyclerView list ? getShownIndex(list) : -1;
        Logger.printDebug(() -> "Shown image " + index + " of " + images.size());
        return index >= 0 && index < images.size() ? List.of(images.get(index)) : images;
    }

    /**
     * @return The tallest horizontal list of the post, which is the carousel of its images
     *         and not the carousel of its comments.
     */
    @Nullable
    private static View findImageCarousel(ViewGroup group, @Nullable View best) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE || !(child instanceof ViewGroup childGroup)) {
                continue;
            }
            if (FeedVideoCardsPatch.isHorizontalList(child)) {
                if (childGroup.getChildCount() > 0
                        && (best == null || child.getHeight() > best.getHeight())) {
                    best = child;
                }
            } else {
                best = findImageCarousel(childGroup, best);
            }
        }
        return best;
    }

    /**
     * @return The position of the item of the carousel that is shown the most, or -1 if none.
     */
    private static int getShownIndex(RecyclerView carousel) {
        View shown = null;
        int shownWidth = 0;
        int firstLeft = Integer.MAX_VALUE;
        int secondLeft = Integer.MAX_VALUE;
        for (int i = 0, count = carousel.getChildCount(); i < count; i++) {
            View child = carousel.getChildAt(i);
            final int left = child.getLeft();
            if (left < firstLeft) {
                secondLeft = firstLeft;
                firstLeft = left;
            } else if (left < secondLeft) {
                secondLeft = left;
            }
            final int visible = Math.min(child.getRight(), carousel.getWidth()) - Math.max(left, 0);
            if (visible > shownWidth) {
                shownWidth = visible;
                shown = child;
            }
        }
        if (shown == null || shown.getWidth() <= 0) {
            return -1;
        }
        final int pitch = secondLeft != Integer.MAX_VALUE && secondLeft > firstLeft
                ? secondLeft - firstLeft
                : shown.getWidth();

        // The scroll offset is the distance of the start of the list to its first item,
        // and is the same for any adapter.
        final int position = carousel.computeHorizontalScrollOffset() + shown.getLeft()
                - carousel.getPaddingLeft();
        return Math.max(0, Math.round(position / (float) pitch));
    }

    // endregion

    // region Menu

    /**
     * Adds Download images to the menu of a post.
     *
     * @param sender The view that opened the menu.
     */
    public static int addFlyoutButton(Object flyoutPanel, int index, @Nullable View sender) {
        if (!ENABLED || sender == null) {
            return index;
        }
        try {
            ViewGroup root = FeedVideoCardsPatch.findTappedRootHost(sender);
            if (root == null) {
                Logger.printDebug(() -> "Menu sender has no root host: " + sender);
                return index;
            }
            PostCard card = cards.get(root);
            List<PostImage> images = getImages(card != null ? card.key : findPostKey(root));
            if (images == null) {
                return index;
            }

            final int nextIndex = FlyoutUtils.addFlyoutButton(
                    flyoutPanel,
                    ResourceUtils.getDrawable(DOWNLOAD_ICON),
                    str(images.size() == 1
                            ? "morphe_post_image_download_flyout_single"
                            : "morphe_post_image_download_flyout"),
                    v -> {
                        FlyoutUtils.dismissFlyout();
                        download(images);
                    },
                    index
            );
            return nextIndex < 0 ? index : nextIndex;
        } catch (Exception ex) {
            Logger.printException(() -> "addFlyoutButton failure", ex);
        }
        return index;
    }

    // endregion

    // region Download

    private static void download(@Nullable List<PostImage> images) {
        if (images == null || images.isEmpty()) {
            Utils.showSnackbarShort(str("morphe_post_image_download_not_found"));
            return;
        }
        Utils.showSnackbarShort(images.size() == 1
                ? str("morphe_post_image_download_started_single")
                : str("morphe_post_image_download_started", images.size()));

        Utils.runOnBackgroundThread(() -> {
            final long time = System.currentTimeMillis();
            int saved = 0;
            for (int i = 0; i < images.size(); i++) {
                PostImage image = images.get(i);
                try {
                    byte[] data = fetch(image.uploadedUrl());
                    if (data == null && !image.uploadedUrl().equals(image.originalUrl())) {
                        data = fetch(image.originalUrl());
                    }
                    if (data == null) {
                        data = fetch(image.shownUrl());
                    }
                    if (data == null) {
                        continue;
                    }
                    String name = images.size() == 1
                            ? "YouTube_post_" + time
                            : String.format(Locale.US, "YouTube_post_%d_%d", time, i + 1);
                    if (save(data, name)) {
                        saved++;
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "Could not download post image: " + image.originalUrl(), ex);
                }
            }

            final int savedCount = saved;
            final String folder = getSaveFolderName();
            Utils.runOnMainThread(() -> {
                String toast;
                if (savedCount == 0) {
                    toast = str("morphe_post_image_download_failed");
                } else if (savedCount == 1) {
                    toast = str("morphe_post_image_download_saved_single", folder);
                } else {
                    toast = str("morphe_post_image_download_saved", savedCount, folder);
                }
                Utils.showSnackbarShort(toast);
            });
        });
    }

    @Nullable
    private static byte[] fetch(String url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(true);
            final int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                Logger.printDebug(() -> "Post image response " + code + ": " + url);
                return null;
            }
            try (InputStream input = connection.getInputStream()) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[DOWNLOAD_BUFFER_SIZE];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    if (output.size() > MAX_DOWNLOAD_BYTES) {
                        Logger.printDebug(() -> "Post image is too large: " + url);
                        return null;
                    }
                }
                return output.size() == 0 ? null : output.toByteArray();
            }
        } catch (Exception ex) {
            Logger.printInfo(() -> "Could not fetch post image: " + url, ex);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    /**
     * @return The type of the image, found from its first bytes.
     */
    private static ImageType getType(byte[] data) {
        if (data.length >= 6 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F') {
            return ImageType.GIF;
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P') {
            return ImageType.WEBP;
        }
        if (data.length >= 8 && (data[0] & 0xFF) == 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return ImageType.PNG;
        }
        return ImageType.JPEG;
    }

    /**
     * Before Android 10, the shared Pictures folder needs a storage permission,
     * so the images are saved to the Pictures folder of the app instead.
     */
    private static File getLegacySaveFolder() {
        return new File(Utils.getContext().getExternalFilesDir(Environment.DIRECTORY_PICTURES), FOLDER);
    }

    /**
     * @return The folder the images are saved to, as shown to the user.
     */
    public static String getSaveFolderName() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? Environment.DIRECTORY_PICTURES + File.separator + FOLDER
                : getLegacySaveFolder().getPath();
    }

    /**
     * Saves an image to the pictures of the device.
     *
     * @param data Image file as JPEG, PNG, WebP or GIF.
     * @param name File name without the extension.
     * @return Whether the image was saved.
     */
    public static boolean save(byte[] data, String name) throws Exception {
        ImageType type = getType(data);
        String fileName = name + '.' + type.extension;

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            File folder = getLegacySaveFolder();
            if (!folder.exists() && !folder.mkdirs()) {
                Logger.printInfo(() -> "Could not create folder: " + folder);
                return false;
            }
            try (OutputStream output = new FileOutputStream(new File(folder, fileName))) {
                output.write(data);
            }
            return true;
        }

        Context context = Utils.getContext();
        ContentResolver resolver = context.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, type.mimeType);
        values.put(MediaStore.Images.Media.RELATIVE_PATH, getSaveFolderName());
        values.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            Logger.printInfo(() -> "Could not create the image: " + fileName);
            return false;
        }
        try (OutputStream output = resolver.openOutputStream(uri)) {
            if (output == null) {
                throw new IllegalStateException("No output stream for: " + uri);
            }
            output.write(data);
        } catch (Exception ex) {
            resolver.delete(uri, null, null);
            throw ex;
        }
        values.clear();
        values.put(MediaStore.Images.Media.IS_PENDING, 0);
        resolver.update(uri, values, null, null);
        return true;
    }

    // endregion
}
