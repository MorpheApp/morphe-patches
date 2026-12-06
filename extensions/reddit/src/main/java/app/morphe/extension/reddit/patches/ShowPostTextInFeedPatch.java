/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5897
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Shows the text of image, gallery and video posts below the media in the feed,
 * like the preview text that the feed shows for text posts.
 * <p>
 * The feed data of media posts has no post text. After a feed page is shown, Reddit loads the
 * full posts of the page in the background, and creates a {@link Link} with the text for each
 * post. Reddit creates the sections of a feed page before the full posts are loaded, and rarely
 * creates them again, so the text is added when the feed draws a post, before the post reads its
 * sections. The feed draws a post when it scrolls into view, after its text was loaded. A post
 * that the feed draws before its text arrives reads a Compose state, which is changed when the
 * text arrives, so Compose draws the post again. Without Compose state support, as in Reddit
 * versions before 2026.40.0, the post gets the text the next time it is drawn.
 * Nothing waits for the data, so loading the feed is not delayed.
 * <p>
 * The text of spoiler and quarantined posts is not shown, because Reddit always blurs their media.
 * Reddit blurs NSFW media only if the user chose so, and in the tested versions it then shows
 * the post in the compact layout, without the media, so no text is added.
 * <p>
 * Reddit creates a Link often, also for text posts and each time a post changes,
 * so the Markdown is only converted to plain text when a media post shows it.
 */
@SuppressWarnings("unused")
public final class ShowPostTextInFeedPatch {
    /**
     * Added to Reddit's feed post section during patching.
     */
    public interface PostSection {
        String patch_getPostTextLinkId();

        /**
         * @return If the post has an image, gallery or video section, and shows no text yet.
         */
        boolean patch_canAddPostText();

        /**
         * Adds a preview text section after the last image, gallery or video section.
         *
         * @return If the text was added. False if the post has no media section,
         *         or already shows a text.
         */
        boolean patch_addPostText(String text, int maxLines);
    }

    /**
     * Added to Reddit's preview text section during patching.
     */
    public interface PreviewTextSection {
        String patch_getPreviewTextLinkId();
    }

    /**
     * Markdown of a post, and the plain text that is converted from it when first shown.
     */
    private static final class PostText {
        private final String markdown;
        @Nullable
        private volatile String plainText;

        private PostText(String markdown) {
            this.markdown = markdown;
        }

        private String getPlainText() {
            String text = plainText;
            if (text == null) {
                // Two threads may both convert the same text, which gives the same result.
                text = toPlainText(markdown);
                plainText = text;
            }
            return text;
        }
    }

    private static final String POST_ID_PREFIX = "t3_";

    /**
     * Number of posts to keep the text of. More than the posts of a feed that are kept loaded.
     */
    private static final int MAX_POSTS = 1000;
    /**
     * The feed shows a few lines at most, so longer texts are cut to save memory.
     */
    private static final int MAX_TEXT_LENGTH = 1500;
    /**
     * Markdown length that is kept, which includes link URLs and formatting that are removed.
     */
    private static final int MAX_MARKDOWN_LENGTH = MAX_TEXT_LENGTH * 2;

    /**
     * Space between the media and the added text, in dp.
     */
    private static final float POST_TEXT_TOP_PADDING_DP = 6;

    /**
     * Post text by post id, most recently used last.
     */
    private static final Map<String, PostText> TEXTS = new LinkedHashMap<>(MAX_POSTS, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, PostText> eldest) {
            return size() > MAX_POSTS;
        }
    };

    /**
     * Ids of the posts that the text was added to, most recently added last.
     */
    private static final Set<String> POSTS_WITH_ADDED_TEXT = Collections.newSetFromMap(
            new LinkedHashMap<String, Boolean>(MAX_POSTS, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_POSTS;
                }
            });

    /**
     * Ids of the media posts drawn before their text was loaded, most recently added last.
     */
    private static final Set<String> POSTS_WAITING_FOR_TEXT = Collections.newSetFromMap(
            new LinkedHashMap<String, Boolean>(MAX_POSTS, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    return size() > MAX_POSTS;
                }
            });

    /**
     * Read when a post is drawn before its text is loaded, and changed when the text of such
     * a post arrives, so Compose draws the post again. Null without Compose state support.
     */
    @Nullable
    private static final MutableState TEXT_LOADED = (MutableState) ComposeUtils.newMutableState(0);
    /**
     * Changed on the main thread only.
     */
    private static int textLoadedCount;
    private static final AtomicBoolean TEXT_LOADED_PENDING = new AtomicBoolean();

    // Markdown that is removed or replaced to show the text as plain text.
    // Possessive quantifiers keep the patterns fast if a link or a spoiler is not closed.
    /**
     * A spoiler can continue on the next line, but not in the next paragraph.
     * Spoilers cannot be nested, so the text of a spoiler does not include >!
     */
    private static final Pattern SPOILER = Pattern.compile(">!(?:[^!>\\n]|!(?!<)|>(?!!)|\\n(?![ \\t]*\\n))*+!<");
    private static final Pattern IMAGE_LINK = Pattern.compile("!\\[([^\\]]*+)]\\([^)]*+\\)");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]++)]\\((?:[^()\\s]++|\\([^()]*+\\))*+(?:\\s+\"[^\"]*+\")?\\)");
    private static final Pattern REDDIT_MEDIA_URL = Pattern.compile("https?://(?:preview|i)\\.redd\\.it/\\S+");
    private static final Pattern HORIZONTAL_RULE = Pattern.compile("(?m)^\\s*(?:[-*_]\\s*){3,}$");
    private static final Pattern HEADING = Pattern.compile("(?m)^\\s{0,3}#{1,6}\\s+");
    private static final Pattern QUOTE = Pattern.compile("(?m)^\\s{0,3}(?:>\\s?)+(?!!)");
    private static final Pattern LIST_ITEM = Pattern.compile("(?m)^\\s*(?:[-*+]|\\d+[.)])\\s+");
    private static final Pattern SUPERSCRIPT = Pattern.compile("(?<!\\S)\\^\\(([^()]*+)\\)");
    private static final Pattern EMPHASIS = Pattern.compile("\\*\\*|__|~~|`+"
            + "|(?<![\\w*])\\*(?=\\S)|(?<=\\S)\\*(?![\\w*])"
            + "|(?<![\\p{L}\\p{N}_])_(?=\\S)|(?<=\\S)_(?![\\p{L}\\p{N}_])"
            + "|(?<!\\S)\\^(?=\\S)");
    private static final Pattern ESCAPE = Pattern.compile("\\\\([\\\\`*_{}\\[\\]()#+\\-.!>~|^])");
    private static final Pattern WHITESPACE = Pattern.compile("[\\s\\u200B]+");
    /**
     * Escaped characters are replaced with characters of this private use range
     * while the Markdown is removed, so they are kept as they are.
     */
    private static final char ESCAPED_CHARACTER_OFFSET = '';
    private static final int ESCAPED_CHARACTER_RANGE = 128;
    /**
     * Shown in place of a spoiler. The length of the spoiler is not shown.
     */
    private static final String SPOILER_REPLACEMENT = "████";

    private ShowPostTextInFeedPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point. Called when Reddit creates a post model.
     * The feed itself also creates post models without the text,
     * so an empty text does not mean the post has no text.
     */
    public static void rememberText(Link link) {
        if (!Settings.SHOW_POST_TEXT_IN_FEED.get()) return;
        try {
            String postId = link.getKindWithId();
            if (postId == null || postId.isEmpty()) return;
            final String fullId = getFullId(postId);

            // Reddit always blurs the media of these posts, and the text can reveal what it hides.
            if (link.getSpoiler() || link.getQuarantine()) {
                synchronized (TEXTS) {
                    // The post can be marked as a spoiler after its text was saved.
                    TEXTS.remove(fullId);
                }
                Logger.printDebug(() -> fullId + " is a spoiler or quarantined, text not shown");
                return;
            }

            String markdown = link.getSelftext();
            if (markdown == null || markdown.isEmpty()) return;
            if (markdown.length() > MAX_MARKDOWN_LENGTH) {
                markdown = truncateMarkdown(markdown);
            }

            onText(fullId, markdown);
        } catch (Exception ex) {
            Logger.printException(() -> "rememberText failure", ex);
        }
    }

    /**
     * Injection point. Called on the main thread when the feed draws a feed post,
     * before the post reads its sections.
     */
    public static void showPostText(Object section) {
        if (!Settings.SHOW_POST_TEXT_IN_FEED.get()) return;
        try {
            if (section instanceof PostSection post) {
                showText(post);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showPostText failure", ex);
        }
    }

    /**
     * Injection point. Called when a preview text section is shown.
     *
     * @return The modifier of the text, with space above it if this patch added the text
     *         below the media of the post.
     */
    public static Object addPostTextTopPadding(Object section, Object modifier) {
        if (!Settings.SHOW_POST_TEXT_IN_FEED.get()) return modifier;
        try {
            if (!(section instanceof PreviewTextSection previewText)) return modifier;

            String postId = previewText.patch_getPreviewTextLinkId();
            if (postId == null || postId.isEmpty()) return modifier;

            synchronized (POSTS_WITH_ADDED_TEXT) {
                if (!POSTS_WITH_ADDED_TEXT.contains(getFullId(postId))) return modifier;
            }

            return ((ComposeUtils.Modifier) modifier).patch_padding(0, POST_TEXT_TOP_PADDING_DP, 0, 0);
        } catch (Exception ex) {
            Logger.printException(() -> "addPostTextTopPadding failure", ex);
            return modifier;
        }
    }

    /**
     * Adds the text if the full post was already loaded.
     */
    private static void showText(PostSection post) {
        String postId = post.patch_getPostTextLinkId();
        if (postId == null || postId.isEmpty()) return;
        final String fullId = getFullId(postId);

        PostText text = getText(fullId);
        if (text == null && TEXT_LOADED != null && post.patch_canAddPostText()) {
            synchronized (POSTS_WAITING_FOR_TEXT) {
                POSTS_WAITING_FOR_TEXT.add(fullId);
            }
            // Compose draws the post again when the value changes.
            TEXT_LOADED.patch_getValue();
            // The text can arrive before the post was added to the waiting posts.
            text = getText(fullId);
        }
        if (text == null) {
            Logger.printDebug(() -> fullId + " text not loaded yet");
            return;
        }

        addText(post, fullId, text);
    }

    /**
     * Saves the text, and draws the post again if it was drawn before the text arrived.
     */
    private static void onText(String fullId, String markdown) {
        synchronized (TEXTS) {
            PostText text = TEXTS.get(fullId);
            // Keep the converted text if the post did not change.
            if (text == null || !text.markdown.equals(markdown)) {
                TEXTS.put(fullId, new PostText(markdown));
            }
        }

        final boolean waiting;
        synchronized (POSTS_WAITING_FOR_TEXT) {
            waiting = POSTS_WAITING_FOR_TEXT.remove(fullId);
        }
        if (waiting) {
            drawWaitingPostsAgain();
        }
    }

    /**
     * Changes the state that posts drawn before their text arrived read.
     * The texts of a feed page arrive together, so the posts are drawn again once.
     */
    private static void drawWaitingPostsAgain() {
        if (TEXT_LOADED == null || !TEXT_LOADED_PENDING.compareAndSet(false, true)) return;

        Utils.runOnMainThread(() -> {
            TEXT_LOADED_PENDING.set(false);
            try {
                TEXT_LOADED.patch_setValue(++textLoadedCount);
            } catch (Exception ex) {
                Logger.printException(() -> "drawWaitingPostsAgain failure", ex);
            }
        });
    }

    @Nullable
    private static PostText getText(String fullId) {
        synchronized (TEXTS) {
            return TEXTS.get(fullId);
        }
    }

    private static void addText(PostSection post, String fullId, PostText text) {
        // Text posts already show their text, and are not converted.
        if (!post.patch_canAddPostText()) return;

        String plainText = text.getPlainText();
        if (plainText.isEmpty()) return;

        // Changed before the post reads its sections, so the feed shows the text.
        final boolean added = post.patch_addPostText(plainText,
                SeekBarPreference.clampToRange(Settings.POST_TEXT_IN_FEED_MAX_LINES));
        if (added) {
            synchronized (POSTS_WITH_ADDED_TEXT) {
                POSTS_WITH_ADDED_TEXT.add(fullId);
            }
        }
        Logger.printDebug(() -> fullId + (added
                ? " post text added"
                : " already shows a text, not added"));
    }

    /**
     * Cuts the Markdown to {@link #MAX_MARKDOWN_LENGTH}. A spoiler that the cut leaves
     * without its closing mark is removed, as an unclosed spoiler is shown as plain text.
     */
    private static String truncateMarkdown(String markdown) {
        String truncated = markdown.substring(0, MAX_MARKDOWN_LENGTH);
        final int spoilerStart = truncated.lastIndexOf(">!");
        if (spoilerStart >= 0 && truncated.indexOf("!<", spoilerStart) < 0
                && markdown.indexOf("!<", spoilerStart) >= 0) {
            truncated = truncated.substring(0, spoilerStart);
        }
        return truncated;
    }

    private static String getFullId(String postId) {
        return postId.startsWith(POST_ID_PREFIX) ? postId : POST_ID_PREFIX + postId;
    }

    /**
     * Converts the Markdown of a post to a single line of plain text,
     * the same way Reddit joins the lines of the preview text of text posts.
     */
    static String toPlainText(@Nullable String markdown) {
        if (markdown == null || markdown.isEmpty()) return "";

        // &amp; is last, so an escaped entity such as &amp;lt; stays as the text &lt;
        String text = markdown.replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ")
                .replace("&#x200B;", " ")
                .replace("&#x200b;", " ")
                .replace("&amp;", "&");

        // Keep escaped characters, such as \* for a literal asterisk.
        // Matcher.replaceAll(Function) needs Android 14, so the matches are replaced here.
        Matcher escape = ESCAPE.matcher(text);
        StringBuilder unescaped = new StringBuilder(text.length());
        int end = 0;
        while (escape.find()) {
            unescaped.append(text, end, escape.start())
                    .append((char) (ESCAPED_CHARACTER_OFFSET + escape.group(1).charAt(0)));
            end = escape.end();
        }
        text = unescaped.append(text, end, text.length()).toString();

        // Spoilers first, as >![ would otherwise be an image link.
        // Spoiler marks that are not closed are shown as they are, like Reddit does.
        text = SPOILER.matcher(text).replaceAll(SPOILER_REPLACEMENT);
        text = IMAGE_LINK.matcher(text).replaceAll("$1");
        text = LINK.matcher(text).replaceAll("$1");
        text = REDDIT_MEDIA_URL.matcher(text).replaceAll(" ");
        text = HORIZONTAL_RULE.matcher(text).replaceAll(" ");
        text = HEADING.matcher(text).replaceAll("");
        text = QUOTE.matcher(text).replaceAll("");
        text = LIST_ITEM.matcher(text).replaceAll("");
        text = SUPERSCRIPT.matcher(text).replaceAll("$1");
        text = EMPHASIS.matcher(text).replaceAll("");
        text = WHITESPACE.matcher(text).replaceAll(" ").trim();

        StringBuilder plain = new StringBuilder(text.length());
        for (int i = 0, length = text.length(); i < length; i++) {
            final char c = text.charAt(i);
            plain.append(c >= ESCAPED_CHARACTER_OFFSET && c < ESCAPED_CHARACTER_OFFSET + ESCAPED_CHARACTER_RANGE
                    ? (char) (c - ESCAPED_CHARACTER_OFFSET)
                    : c);
        }
        text = plain.toString();

        if (text.length() > MAX_TEXT_LENGTH) {
            text = text.substring(0, MAX_TEXT_LENGTH);
        }
        return text;
    }
}
