/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5897
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;

/**
 * Shows the text of image, gallery and video posts below the media in the feed,
 * like the preview text that the feed shows for text posts.
 * <p>
 * The feed data of media posts has no post text. After a feed page is shown, Reddit loads the
 * full posts of the page in the background, and creates a {@link Link} with the text for each
 * post. Feed posts shown before the text is available are kept, and the text is added when the
 * Link is created. Nothing waits for the data, so loading the feed is not delayed.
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
     * Number of waiting post ids, after which posts that no longer exist are removed.
     */
    private static final int WAITING_POSTS_CLEANUP_SIZE = 500;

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
     * Feed posts shown before their text was available, by post id.
     */
    private static final ConcurrentMap<String, List<WeakReference<PostSection>>> WAITING_POSTS
            = new ConcurrentHashMap<>();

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

            String markdown = link.getSelftext();
            if (markdown == null || markdown.isEmpty()) return;
            if (markdown.length() > MAX_MARKDOWN_LENGTH) {
                markdown = truncateMarkdown(markdown);
            }

            onText(getFullId(postId), markdown);
        } catch (Exception ex) {
            Logger.printException(() -> "rememberText failure", ex);
        }
    }

    /**
     * Injection point. Called when Reddit creates the section of a feed post.
     */
    public static Object showPostText(Object section) {
        if (!Settings.SHOW_POST_TEXT_IN_FEED.get()) return section;
        try {
            if (section instanceof PostSection post) {
                showText(post);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "showPostText failure", ex);
        }
        return section;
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
     * Adds the text if it is available, otherwise keeps the post until the text arrives.
     */
    private static void showText(PostSection post) {
        String postId = post.patch_getPostTextLinkId();
        if (postId == null || postId.isEmpty()) return;
        final String fullId = getFullId(postId);

        PostText text = getText(fullId);
        if (text == null) {
            if (WAITING_POSTS.size() > WAITING_POSTS_CLEANUP_SIZE) {
                WAITING_POSTS.values().removeIf(references -> {
                    references.removeIf(reference -> reference.get() == null);
                    return references.isEmpty();
                });
            }
            WAITING_POSTS.computeIfAbsent(fullId, id -> new CopyOnWriteArrayList<>())
                    .add(new WeakReference<>(post));

            // The text can arrive after it was looked up and before the post was added
            // to the waiting posts, and then the text is not added by onText().
            text = getText(fullId);
            if (text == null) return;
        }

        addText(post, fullId, text);
    }

    /**
     * Saves the text, and adds it to the posts waiting for it.
     */
    private static void onText(String fullId, String markdown) {
        PostText text;
        synchronized (TEXTS) {
            text = TEXTS.get(fullId);
            // Keep the converted text if the post did not change.
            if (text == null || !text.markdown.equals(markdown)) {
                text = new PostText(markdown);
                TEXTS.put(fullId, text);
            }
        }

        List<WeakReference<PostSection>> waitingPosts = WAITING_POSTS.remove(fullId);
        if (waitingPosts == null) return;

        for (WeakReference<PostSection> reference : waitingPosts) {
            PostSection post = reference.get();
            if (post != null) {
                addText(post, fullId, text);
            }
        }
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

        // Saved before the text is added, as the feed can show the post right after.
        synchronized (POSTS_WITH_ADDED_TEXT) {
            POSTS_WITH_ADDED_TEXT.add(fullId);
        }

        final boolean added;
        // The feed and the background load can both add the text to the same post.
        synchronized (post) {
            added = post.patch_addPostText(plainText,
                    SeekBarPreference.clampToRange(Settings.POST_TEXT_IN_FEED_MAX_LINES));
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
