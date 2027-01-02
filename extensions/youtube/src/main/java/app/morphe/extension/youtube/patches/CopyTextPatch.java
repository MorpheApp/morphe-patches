/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3592
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.CommentTranslatePatch;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.WindowTouchInterceptor;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Litho texts are recognized when Litho creates them, by the path of their component.
 * RenderNext texts are recognized when touched, by the element of the RenderNext view that draws them.
 */
@SuppressWarnings("unused")
public final class CopyTextPatch {

    private static final boolean COPY_VIDEO_TITLE = Settings.COPY_VIDEO_TITLE.get();
    private static final boolean COPY_COMMENTS = Settings.COPY_COMMENTS.get();
    private static final boolean COPY_POST_TEXT = Settings.COPY_POST_TEXT.get();
    private static final boolean SELECT_TEXT = Settings.COPY_SELECT_TEXT.get();
    private static final boolean ENABLED = COPY_VIDEO_TITLE || COPY_COMMENTS || COPY_POST_TEXT || SELECT_TEXT;

    /**
     * Element of the description panel, which is a list of segments: texts, and attachments
     * such as channel cards that replace a link of the description.
     */
    private static final String DESCRIPTION_IDENTIFIER = "description_rich_text_list.e";
    /**
     * Description of the description panel of a Short, which is a single text.
     */
    private static final String SHORTS_DESCRIPTION_IDENTIFIER = "cell_description_body.e";
    /**
     * Included in the identifier of the post elements.
     */
    private static final String POST = "post";
    /**
     * Element of a comment and its replies, or of a single comment.
     */
    private static final String COMMENT_THREAD_IDENTIFIER = "comment_thread.e";
    private static final String COMMENT_IDENTIFIER = "comment.e";
    /**
     * Element of the title of the watch page, and field path of its title.
     */
    private static final String VIDEO_TITLE_IDENTIFIER = "video_metadata.e";
    private static final int[] VIDEO_TITLE_PATH = {1, 168777401, 5, 377581260, 6, 1019, 1};
    /**
     * Element of the overlay of the Shorts player drawn with RenderNext, and field path of its title.
     */
    private static final String SHORTS_OVERLAY_IDENTIFIER = "reel_player_overlay.e";
    private static final String SHORTS_OVERLAY_CSS_IDENTIFIER = "reel_player_overlay_css.e";
    private static final int[] SHORTS_TITLE_PATH = {1, 168777401, 5, 413471385, 1, 2041, 1, 1198, 1, 1080, 1};
    private static final int TITLE_TEXT_FIELD = 1;
    /**
     * RenderNext pads a text it cuts off with an ellipsis with this character, to keep the length of the text.
     */
    private static final char ELLIPSIS_PADDING = '\uFEFF';
    /**
     * Shorter texts of a post are the counts and the buttons, such as "12" or "Like".
     */
    private static final int MIN_POST_TEXT_LENGTH = 8;
    private static final int MAX_SELECTABLE_TEXTS = 300;

    private static final int MAX_COMMENTS = 200;
    /**
     * The Shorts player also lays out the next Shorts.
     */
    private static final int MAX_SHORTS_TITLES = 50;

    /**
     * Litho draws a truncated text as its start followed by an ellipsis text,
     * such as "Read more" of a collapsed comment, or nothing for a title that fades out.
     */
    private static final int MAX_ELLIPSIS_LENGTH = 40;
    private static final int MIN_TRUNCATED_TEXT_LENGTH = 20;

    /**
     * Texts of the comments laid out recently. Litho can lay out on other threads.
     */
    @GuardedBy("itself")
    private static final Map<String, Boolean> commentTexts =
            Utils.createSizeRestrictedMap(MAX_COMMENTS, true);

    /**
     * Titles of the Shorts laid out recently.
     */
    @GuardedBy("itself")
    private static final Map<String, Boolean> shortsTitles =
            Utils.createSizeRestrictedMap(MAX_SHORTS_TITLES, true);

    /**
     * Normalized texts of the posts laid out recently -> the texts, if all of the text is copied.
     */
    @GuardedBy("itself")
    private static final Map<String, String> postTexts =
            Utils.createSizeRestrictedMap(MAX_SELECTABLE_TEXTS, true);

    /**
     * Normalized texts of the descriptions and posts laid out recently -> the texts,
     * if a part of the text is selected to copy it.
     */
    @GuardedBy("itself")
    private static final Map<String, String> selectableTexts =
            Utils.createSizeRestrictedMap(MAX_SELECTABLE_TEXTS, true);

    private enum RenderNextElementType {
        OTHER,
        VIDEO_TITLE,
        SHORTS_OVERLAY,
        DESCRIPTION,
        POST,
        COMMENT
    }

    /**
     * Elements of the RenderNext views -> their type. Used only on the main thread.
     */
    private static final Map<byte[], RenderNextElementType> renderNextElementTypes = new WeakHashMap<>();

    /**
     * The view made long clickable, so the long click is removed again
     * when the recycled view shows something else.
     */
    private static WeakReference<View> longClickViewRef = new WeakReference<>(null);

    /**
     * Title of the watch page as drawn, which can be auto-translated
     * and then differs from the title of the video.
     */
    private static volatile String shownTitle = "";

    /**
     * Text of the host that was touched last, so the copied text is the one on the screen.
     */
    private static String touchedText = "";
    private static String touchedToastKey = "";
    /**
     * If the touched text is shown to select a part of it, instead of copying all of it.
     */
    private static boolean touchedTextSelectable;

    private static final View.OnLongClickListener LONG_CLICK_LISTENER = view -> {
        String text = touchedText;
        if (text.isEmpty()) {
            return false;
        }

        if (touchedTextSelectable) {
            showSelectTextDialog(view.getContext(), text);
            return true;
        }

        Utils.setClipboard(text);
        Utils.showSnackbarShort(str(touchedToastKey));
        return true;
    };

    /**
     * Injection point.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        try {
            if (text == null || !ENABLED) {
                return text;
            }

            String trimmed = text.toString().trim();
            if (trimmed.isEmpty()) {
                return text;
            }

            if (SELECT_TEXT && isDescription(contextInterface)) {
                addFullText(selectableTexts, trimmed);
            } else if ((COPY_POST_TEXT || SELECT_TEXT) && isPostText(contextInterface, trimmed)) {
                addFullText(COPY_POST_TEXT ? postTexts : selectableTexts, trimmed);
            } else if (COPY_COMMENTS && CommentTranslatePatch.isCommentTextPath(contextInterface.patch_getPathBuilder())) {
                synchronized (commentTexts) {
                    commentTexts.put(trimmed, Boolean.TRUE);
                }
            } else if (COPY_VIDEO_TITLE) {
                if (isVideoTitle(contextInterface)) {
                    shownTitle = removeTitleMarker(trimmed);
                } else if (isShortsTitle(contextInterface)) {
                    synchronized (shortsTitles) {
                        shortsTitles.put(removeTitleMarker(trimmed), Boolean.TRUE);
                    }
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
        }
        return text;
    }

    private static boolean isVideoTitle(ContextInterface contextInterface) {
        String identifier = contextInterface.patch_getIdentifier();
        if (identifier == null || !identifier.startsWith(VIDEO_TITLE_IDENTIFIER)) {
            return false;
        }
        // The subtitle with the channel and the views is in the same element.
        StringBuilder path = contextInterface.patch_getPathBuilder();
        return path != null
                && path.indexOf("video_metadata_inner.e") >= 0
                && path.indexOf("video_subtitle.e") < 0
                && Utils.endsWith(path, "|TextType|");
    }

    /**
     * The title over a Short is in the overlay of the Shorts player, next to the name of the channel.
     */
    private static boolean isShortsTitle(ContextInterface contextInterface) {
        StringBuilder path = contextInterface.patch_getPathBuilder();
        return path != null && path.indexOf("|shorts_video_title.e") >= 0 && Utils.endsWith(path, "|TextType|");
    }

    private static boolean isDescription(ContextInterface contextInterface) {
        String identifier = contextInterface.patch_getIdentifier();
        return identifier != null && (identifier.startsWith(DESCRIPTION_IDENTIFIER)
                || identifier.startsWith(SHORTS_DESCRIPTION_IDENTIFIER));
    }

    private static boolean isPostText(ContextInterface contextInterface, String text) {
        String identifier = contextInterface.patch_getIdentifier();
        if (identifier == null || text.length() < MIN_POST_TEXT_LENGTH) {
            return false;
        }
        // Only the first element of the identifier is the post itself.
        final int postIndex = identifier.indexOf(POST);
        final int elementEnd = identifier.indexOf('|');
        if (postIndex < 0 || (elementEnd >= 0 && postIndex > elementEnd)) {
            return false;
        }
        // The element of a post can include comments, such as when the post is opened.
        StringBuilder path = contextInterface.patch_getPathBuilder();
        return path != null && path.indexOf("|comment.e") < 0;
    }

    /**
     * @param fullTexts {@link #postTexts} or {@link #selectableTexts}.
     */
    private static void addFullText(Map<String, String> fullTexts, String text) {
        String key = normalize(text);
        synchronized (fullTexts) {
            fullTexts.put(key, text);
        }
    }

    /**
     * The shown text can join the lines of the text, or show invisible format characters.
     *
     * @return The text without format characters, and with single spaces.
     */
    public static String normalize(String text) {
        StringBuilder builder = new StringBuilder(text.length());
        boolean space = false;
        for (int i = 0, length = text.length(); i < length; i++) {
            final char c = text.charAt(i);
            if (Character.getType(c) == Character.FORMAT) {
                continue;
            }
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                space = Utils.isNotEmpty(builder);
                continue;
            }
            if (space) {
                builder.append(' ');
                space = false;
            }
            builder.append(c);
        }
        return builder.toString();
    }

    /**
     * Restore original titles marks the titles with invisible characters at the end,
     * and removes them only when its own text hook runs after this one.
     */
    private static String removeTitleMarker(String title) {
        int end = title.length();
        while (end > 0 && title.charAt(end - 1) >= '⁠' && title.charAt(end - 1) <= '⁤') {
            end--;
        }
        return title.substring(0, end);
    }

    /**
     * Injection point.
     */
    public static void onComponentHostTouch(ViewGroup host, MotionEvent event) {
        if (!ENABLED || event.getActionMasked() != MotionEvent.ACTION_DOWN) {
            return;
        }

        try {
            // Parents get the touch before their children, so a stale long click is
            // removed before the host that draws the text can add it again.
            View longClickView = longClickViewRef.get();
            if (longClickView == host) {
                longClickView.setOnLongClickListener(null);
                longClickView.setLongClickable(false);
                longClickViewRef = new WeakReference<>(null);
            }

            if (!findCopyableText(ElementHostsPatch.getTexts(host), true, true)) {
                return;
            }

            // The text is drawn by a host that is not clickable itself,
            // and the tap is handled by a parent.
            View clickableView = findClickableView(host);
            if (clickableView == null && touchedTextSelectable) {
                // A description is not clickable, except its links.
                clickableView = host;
            }
            if (clickableView == null || clickableView.isLongClickable()) {
                return;
            }

            clickableView.setOnLongClickListener(LONG_CLICK_LISTENER);
            longClickViewRef = new WeakReference<>(clickableView);
        } catch (Exception ex) {
            Logger.printException(() -> "onComponentHostTouch failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * RenderNext views handle a long press themselves, without a long click listener,
     * so the long press of a copyable text is detected here. Once the text is copied,
     * the touch is canceled for the RenderNext views, so the tap is not handled too,
     * and the rest of the touch is taken.
     *
     * @return If the touch is taken.
     */
    public static boolean onRenderNextTouch(ViewGroup host, MotionEvent event) {
        if (!ENABLED) {
            return false;
        }

        try {
            final int action = event.getActionMasked();
            if (renderNextLongPress.canceling) {
                return false;
            }
            if (action == MotionEvent.ACTION_DOWN) {
                // Parents get the touch before their children, so the view that draws the text
                // is the last one found.
                if (host == RenderNextElementsPatch.getRootView(host)) {
                    renderNextLongPress.reset();
                    renderNextLongPress.downX = event.getRawX();
                    renderNextLongPress.downY = event.getRawY();
                }
                // The texts of other elements can be the same as a text of a post or a comment, such as
                // the subscribe button and the preview comment of the Shorts player.
                RenderNextElementType type = getRenderNextElementType(host);
                final boolean post = type == RenderNextElementType.POST;
                if (findCopyableText(getRenderNextShownTexts(host, event),
                        post || type == RenderNextElementType.COMMENT,
                        post || type == RenderNextElementType.DESCRIPTION)) {
                    renderNextLongPress.schedule(host);
                }
                return false;
            }

            if (renderNextLongPress.copied) {
                // The root view takes the rest of the touch, so its children do not get it.
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    renderNextLongPress.reset();
                }
                return true;
            }

            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                renderNextLongPress.reset();
            } else if (action == MotionEvent.ACTION_MOVE && renderNextLongPress.isMoved(event)) {
                renderNextLongPress.reset();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onRenderNextTouch failure", ex);
        }
        return false;
    }

    /**
     * A long press of a RenderNext view. Used only on the main thread.
     */
    private static final class RenderNextLongPress implements Runnable, WindowTouchInterceptor.TouchHandler {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private WeakReference<View> viewRef = new WeakReference<>(null);
        private WeakReference<Window> windowRef = new WeakReference<>(null);
        private float downX;
        private float downY;
        /** Location of the view on the screen when the touch started. */
        private final int[] viewLocation = new int[2];
        private final int[] currentLocation = new int[2];
        private boolean scheduled;
        /** If the text was copied, so the rest of the touch is taken. */
        private boolean copied;
        /** If the touch is being canceled for the RenderNext views. */
        private boolean canceling;

        void schedule(View view) {
            handler.removeCallbacks(this);
            viewRef = new WeakReference<>(view);
            view.getLocationOnScreen(viewLocation);
            watchWindowTouches();
            scheduled = true;
            handler.postDelayed(this, ViewConfiguration.getLongPressTimeout());
        }

        /**
         * A view that does not handle the start of a touch does not get the rest of it, such as a tap
         * of the Shorts player that pauses the video, so the end of the touch is taken from the window.
         */
        private void watchWindowTouches() {
            Activity activity = Utils.getActivity();
            Window window = activity == null ? null : activity.getWindow();
            if (window != null && windowRef.get() != window) {
                windowRef = new WeakReference<>(window);
                WindowTouchInterceptor.install(window, this, null);
            }
        }

        @Override
        public boolean onWindowTouchEvent(WindowTouchInterceptor source, MotionEvent event) {
            if (scheduled && (event.getActionMasked() != MotionEvent.ACTION_MOVE || isMoved(event))) {
                unschedule();
            }
            return false;
        }

        boolean isMoved(MotionEvent event) {
            final float dx = event.getRawX() - downX;
            final float dy = event.getRawY() - downY;
            final int slop = ViewConfiguration.get(Utils.getContext()).getScaledTouchSlop();
            return dx * dx + dy * dy > slop * slop;
        }

        private void unschedule() {
            if (scheduled) {
                handler.removeCallbacks(this);
                scheduled = false;
            }
        }

        void reset() {
            unschedule();
            viewRef = new WeakReference<>(null);
            copied = false;
        }

        @Override
        public void run() {
            try {
                scheduled = false;
                View view = viewRef.get();
                if (view == null || !view.isAttachedToWindow()) {
                    return;
                }
                // A list that scrolls takes the touch, and the view can miss the end of the touch
                // if another hook took it first.
                view.getLocationOnScreen(currentLocation);
                if (currentLocation[0] != viewLocation[0] || currentLocation[1] != viewLocation[1]) {
                    return;
                }
                if (!LONG_CLICK_LISTENER.onLongClick(view)) {
                    return;
                }
                copied = true;
                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);

                View root = RenderNextElementsPatch.getRootView(view);
                if (root != null) {
                    final long now = SystemClock.uptimeMillis();
                    MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
                    canceling = true;
                    try {
                        root.dispatchTouchEvent(cancel);
                    } finally {
                        canceling = false;
                        cancel.recycle();
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "RenderNextLongPress failure", ex);
            }
        }
    }

    private static final RenderNextLongPress renderNextLongPress = new RenderNextLongPress();

    /**
     * RenderNext does not create its texts with the text hook, so the texts of a RenderNext view
     * are recognized when it is touched, by the element of the view.
     *
     * @return The texts the RenderNext view group draws under the touch, with the texts of its child views under the touch
     *         that are not view groups, such as a text with links, which do not get the touch hook.
     */
    private static List<CharSequence> getRenderNextShownTexts(ViewGroup host, MotionEvent event) {
        final int x = (int) event.getX();
        final int y = (int) event.getY();
        // A view group can be larger than its texts, such as the overlay of the Shorts player.
        List<CharSequence> hostTexts = new ArrayList<>();
        for (ElementHostsPatch.DrawnText text : ElementHostsPatch.getDrawnTexts(host)) {
            if (text.bounds().contains(x, y)) {
                hostTexts.add(text.text());
            }
        }
        List<CharSequence> childTexts = new ArrayList<>();
        Rect bounds = new Rect();
        for (int i = 0, count = host.getChildCount(); i < count; i++) {
            View child = host.getChildAt(i);
            if (child instanceof ViewGroup || child.getVisibility() != View.VISIBLE || !RenderNextElementsPatch.isRenderNextView(child)) {
                continue;
            }
            bounds.set(child.getLeft(), child.getTop(), child.getRight(), child.getBottom());
            if (bounds.contains(x, y)) {
                childTexts.addAll(ElementHostsPatch.getTexts(child));
            }
        }

        switch (getRenderNextElementType(host)) {
            case VIDEO_TITLE -> {
                String title = getRenderNextTitle(host, VIDEO_TITLE_PATH);
                if (title != null) {
                    shownTitle = title;
                }
            }
            case SHORTS_OVERLAY -> {
                String title = getRenderNextTitle(host, SHORTS_TITLE_PATH);
                if (title != null) {
                    synchronized (shortsTitles) {
                        shortsTitles.put(title, Boolean.TRUE);
                    }
                }
            }
            case DESCRIPTION -> {
                // The description is drawn as one text, while the element has it in parts.
                if (SELECT_TEXT) {
                    addSelectableTexts(hostTexts);
                    addSelectableTexts(childTexts);
                }
            }
            case COMMENT -> {
                // The comment text is not in the element. It is drawn by a child view of the column
                // with the header row, the comment text and the buttons, which is the first node of the comment.
                if (COPY_COMMENTS && host.getParent() instanceof View comment
                        && comment.getParent() == RenderNextElementsPatch.getRootView(host)) {
                    synchronized (commentTexts) {
                        for (CharSequence text : childTexts) {
                            String trimmed = removeEllipsisPadding(text.toString()).trim();
                            if (!trimmed.isEmpty()) {
                                commentTexts.put(trimmed, Boolean.TRUE);
                            }
                        }
                    }
                }
            }
            default -> {
            }
        }

        if (childTexts.isEmpty()) {
            return hostTexts;
        }
        List<CharSequence> texts = new ArrayList<>(hostTexts);
        texts.addAll(childTexts);
        return texts;
    }

    /**
     * The drawn title can be cut off, and differs from the title of the video if it is auto-translated.
     *
     * @return The full title in the element of the view, or null if titles are not copied or it has none.
     */
    @Nullable
    private static String getRenderNextTitle(View view, int[] titlePath) {
        if (!COPY_VIDEO_TITLE) {
            return null;
        }
        byte[] element = RenderNextElementsPatch.getRootViewElement(RenderNextElementsPatch.getRootView(view));
        List<ProtoNode> message = element == null ? null : ProtoNode.parse(element);
        if (message == null) {
            return null;
        }
        // Fields of the path are repeated, such as the parts of the Shorts overlay with the channel and the title.
        for (ProtoNode title : ProtoNode.findMessages(message, titlePath)) {
            ProtoNode text = ProtoNode.field(title.children, TITLE_TEXT_FIELD);
            if (text != null && text.isText()) {
                return text.getText().trim();
            }
        }
        return null;
    }

    private static void addSelectableTexts(List<CharSequence> texts) {
        for (CharSequence text : texts) {
            String trimmed = removeEllipsisPadding(text.toString()).trim();
            if (!trimmed.isEmpty()) {
                addFullText(selectableTexts, trimmed);
            }
        }
    }

    /**
     * @return The type of the element of a RenderNext view, by its identifiers. When the element is first seen,
     *         the texts of a post element are added, as a long post text is shown cut off.
     */
    private static RenderNextElementType getRenderNextElementType(View view) {
        byte[] element = RenderNextElementsPatch.getRootViewElement(RenderNextElementsPatch.getRootView(view));
        if (element == null) {
            return RenderNextElementType.OTHER;
        }
        RenderNextElementType type = renderNextElementTypes.get(element);
        if (type != null) {
            return type;
        }

        type = RenderNextElementType.OTHER;
        List<ProtoNode> message = ProtoNode.parse(element);
        List<String> texts = message == null ? Collections.emptyList() : ProtoNode.texts(message);
        // The first text with a template name is the identifier of the element.
        String identifier = null;
        for (String text : texts) {
            if (FeedVideoCardsPatch.hasTemplate(text)) {
                identifier = text;
                break;
            }
        }
        if (identifier != null) {
            if (identifier.startsWith(VIDEO_TITLE_IDENTIFIER)) {
                type = RenderNextElementType.VIDEO_TITLE;
            } else if (identifier.startsWith(SHORTS_OVERLAY_IDENTIFIER)
                    || identifier.startsWith(SHORTS_OVERLAY_CSS_IDENTIFIER)) {
                type = RenderNextElementType.SHORTS_OVERLAY;
            } else if (identifier.startsWith(DESCRIPTION_IDENTIFIER) || identifier.startsWith(SHORTS_DESCRIPTION_IDENTIFIER)) {
                type = RenderNextElementType.DESCRIPTION;
            } else if (identifier.startsWith(COMMENT_THREAD_IDENTIFIER) || identifier.startsWith(COMMENT_IDENTIFIER)) {
                type = RenderNextElementType.COMMENT;
            } else if (identifier.contains(POST)) {
                type = RenderNextElementType.POST;
                if (COPY_POST_TEXT || SELECT_TEXT) {
                    for (String text : texts) {
                        String trimmed = text.trim();
                        if (trimmed.length() >= MIN_POST_TEXT_LENGTH && !FeedVideoCardsPatch.hasTemplate(trimmed)) {
                            addFullText(COPY_POST_TEXT ? postTexts : selectableTexts, trimmed);
                        }
                    }
                }
            }
        }
        renderNextElementTypes.put(element, type);
        return type;
    }

    /**
     * @param comments            If the texts can be of a comment.
     * @param descriptionsOrPosts If the texts can be of a description or a post.
     */
    private static boolean findCopyableText(List<CharSequence> shownTexts, boolean comments,
                                            boolean descriptionsOrPosts) {
        String shown = shownTitle;
        // Restore original titles replaces the shown title when its text hook runs after this one.
        String title = COPY_VIDEO_TITLE ? VideoInformation.getVideoTitle().trim() : "";

        for (CharSequence text : shownTexts) {
            if (text == null) {
                continue;
            }
            String itemText = removeEllipsisPadding(text.toString()).trim();
            if (itemText.isEmpty()) {
                continue;
            }
            if (COPY_VIDEO_TITLE) {
                String fullTitle = isShownText(itemText, shown) ? shown
                        : isShownText(itemText, title) ? title
                        : null;
                if (fullTitle != null) {
                    setTouchedText(fullTitle, "morphe_copy_video_title_success", false);
                    return true;
                }
                String shortsTitle;
                synchronized (shortsTitles) {
                    shortsTitle = findShownText(itemText, shortsTitles.keySet());
                }
                if (shortsTitle != null) {
                    setTouchedText(shortsTitle, "morphe_copy_video_title_success", false);
                    return true;
                }
            }
            if (COPY_COMMENTS && comments) {
                // The full comment of the text, which can be a collapsed comment. The text hook of
                // the comment translation can run after the text hook of this patch.
                String comment = CommentTranslatePatch.getTranslatedComment(text);
                if (comment == null) {
                    synchronized (commentTexts) {
                        comment = findShownText(itemText, commentTexts.keySet());
                    }
                }
                if (comment != null) {
                    setTouchedText(comment, "morphe_copy_comments_success", false);
                    return true;
                }
            }
            if (COPY_POST_TEXT && descriptionsOrPosts) {
                String post = findFullText(postTexts, itemText);
                if (post != null) {
                    setTouchedText(post, "morphe_copy_select_text_success", false);
                    return true;
                }
            }
            if (SELECT_TEXT && descriptionsOrPosts) {
                String selectable = findFullText(selectableTexts, itemText);
                if (selectable != null) {
                    setTouchedText(selectable, "", true);
                    return true;
                }
            }
        }
        return false;
    }

    private static String removeEllipsisPadding(String text) {
        int end = text.length();
        while (end > 0 && text.charAt(end - 1) == ELLIPSIS_PADDING) {
            end--;
        }
        return text.substring(0, end);
    }

    private static void setTouchedText(String text, String toastKey, boolean selectable) {
        touchedText = text;
        touchedToastKey = toastKey;
        touchedTextSelectable = selectable;
    }

    /**
     * @param fullTexts {@link #postTexts} or {@link #selectableTexts}.
     * @param text      The shown text, which can be the start of a collapsed post.
     * @return The full text of a description or a post.
     */
    @Nullable
    private static String findFullText(Map<String, String> fullTexts, String text) {
        String shown = normalize(text);
        synchronized (fullTexts) {
            String key = findShownText(shown, fullTexts.keySet());
            return key == null ? null : fullTexts.get(key);
        }
    }

    /**
     * Shows the text in a dialog where any part of it can be selected and copied.
     */
    private static void showSelectTextDialog(Context context, String text) {
        try {
            new CustomDialog.Builder(context)
                    .setTitle(str("morphe_copy_select_text_dialog_title"))
                    .setMessage(text)
                    .setMessageSelectable()
                    .setOkButton(str("morphe_copy_select_text_copy_all"), () -> {
                        Utils.setClipboard(text);
                        Utils.showSnackbarShort(str("morphe_copy_select_text_success"));
                    })
                    .setCancelButton()
                    .show();
        } catch (Exception ex) {
            Logger.printException(() -> "showSelectTextDialog failure", ex);
        }
    }

    /**
     * @return The full text that is shown, which can be truncated by Litho, or null if none is.
     */
    @Nullable
    private static String findShownText(String shownText, Set<String> fullTexts) {
        if (fullTexts.contains(shownText)) {
            return shownText;
        }
        if (shownText.length() < MIN_TRUNCATED_TEXT_LENGTH) {
            return null;
        }

        // A text can start with another text, such as a comment that quotes a comment,
        // but the text that is shown matches for longer.
        String bestText = null;
        int bestLength = -1;
        for (String fullText : fullTexts) {
            final int length = shownLength(shownText, fullText);
            if (length > bestLength) {
                bestText = fullText;
                bestLength = length;
            }
        }
        return bestText;
    }

    private static boolean isShownText(String shownText, String fullText) {
        return shownLength(shownText, fullText) >= 0;
    }

    /**
     * @return The length of the full text that is shown, if the shown text is the full text
     *         or the full text truncated by Litho, or -1 if not.
     */
    private static int shownLength(String shownText, String fullText) {
        if (fullText.isEmpty()) {
            return -1;
        }
        if (shownText.equals(fullText)) {
            return fullText.length();
        }
        final int prefixLength = commonPrefixLength(shownText, fullText);
        return prefixLength >= MIN_TRUNCATED_TEXT_LENGTH
                && prefixLength < fullText.length()
                && shownText.length() - prefixLength <= MAX_ELLIPSIS_LENGTH
                ? prefixLength
                : -1;
    }

    private static int commonPrefixLength(String first, String second) {
        final int maxLength = Math.min(first.length(), second.length());
        int length = 0;
        while (length < maxLength && first.charAt(length) == second.charAt(length)) {
            length++;
        }
        return length;
    }

    @Nullable
    private static View findClickableView(View view) {
        while (true) {
            if (view.isClickable()) {
                return view;
            }
            ViewParent parent = view.getParent();
            if (!ElementHostsPatch.isElementHost(parent)) {
                return null;
            }
            view = (View) parent;
        }
    }
}
