/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.support.v7.widget.RecyclerView;
import android.text.Layout;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ClickableSpan;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;

import androidx.annotation.GuardedBy;
import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.LithoRelayoutPatch.ComponentTreeInterface;
import app.morphe.extension.shared.patches.LithoRelayoutPatch.LithoViewInterface;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.patches.components.ContextInterface;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.utils.FeedVideoCardsPatch;
import app.morphe.extension.youtube.patches.utils.LithoTextDrawables.ComponentHostInterface;
import app.morphe.extension.youtube.patches.utils.LithoTextDrawables.TextDrawableInterface;
import app.morphe.extension.youtube.patches.utils.ProtoNode;
import app.morphe.extension.youtube.settings.Settings;

/**
 * The posts of a community shelf, which shows the community of a channel in the feed.
 * The app cuts off a long text of these posts, and opens the community if any part of a post is tapped,
 * including its text and its images.
 */
@SuppressWarnings("unused")
public final class CommunityShelfPostsPatch {

    /**
     * What happens to a text that is cut off.
     */
    public enum PostTextMode {
        DEFAULT,
        EXPAND,
        FULL
    }

    /**
     * Added to the commands of a post, and not used by the app. All parts of a post can run the same command,
     * so what is tapped is known only when the command is run.
     */
    private static final int POST_TAP_FIELD = 500_000_001;
    /**
     * Fields of {@link #POST_TAP_FIELD}: the urls of the images of the post, if they open in fullscreen,
     * if the command is only of the images, and if the community is not opened.
     */
    private static final int POST_TAP_IMAGE_URL_FIELD = 1;
    private static final int POST_TAP_OF_IMAGES_FIELD = 2;
    private static final int POST_TAP_NAVIGATION_DISABLED_FIELD = 3;

    /**
     * Component of the text of a post.
     */
    private static final String POST_TEXT_COMPONENT = "|post_text.e";
    private static final String SENDER_VIEW_KEY = "com.google.android.libraries.youtube.rendering.elements.sender_view";

    private static final int MAX_TEXTS = 300;
    /**
     * Smaller images of a post are avatars and emojis.
     */
    private static final int MIN_IMAGE_SIZE_DP = 64;
    /**
     * A command that is run later is not run by the last touch, such as a click of an accessibility service.
     */
    private static final int MAX_COMMAND_DELAY_MILLISECONDS = 500;

    private static final boolean OPEN_IMAGES = Settings.OPEN_POST_IMAGES_FULLSCREEN.get();
    private static final boolean SHOW_FULL_TEXT = Settings.FEED_POST_TEXT.get() == PostTextMode.FULL;
    private static final boolean EXPAND_TEXT = Settings.FEED_POST_TEXT.get() == PostTextMode.EXPAND;
    private static final boolean DISABLE_NAVIGATION = Settings.DISABLE_POST_CARD_COMMUNITY_NAVIGATION.get();
    private static final boolean ENABLED = OPEN_IMAGES || SHOW_FULL_TEXT || EXPAND_TEXT || DISABLE_NAVIGATION;

    /**
     * Texts of the posts of the shelves loaded recently -> if the text is shown in full.
     * Litho can lay out on other threads.
     */
    @GuardedBy("itself")
    private static final Map<String, Boolean> postTexts = Utils.createSizeRestrictedMap(MAX_TEXTS, true);

    /**
     * If a community shelf was loaded. Most sessions have none, and then no text, touch or command is checked.
     */
    private static volatile boolean shelfLoaded;

    /**
     * Added to the text of a post. A text laid out again with another state differs from
     * the previous text, so Litho does not use the previous size of the text again.
     *
     * @param postText The full text of the post.
     */
    private record PostTextSpan(String postText, boolean shownInFull) {
    }

    /**
     * A touch that started on a text of a post that can be expanded or collapsed.
     *
     * @param downTime Time of the start of the touch, which all events of the touch have.
     */
    private record TextTouch(String postText, boolean shownInFull, WeakReference<View> hostRef,
                             long downTime, float rawX, float rawY) {
    }

    @Nullable
    private static TextTouch textTouch;

    private static float lastTouchRawX;
    private static float lastTouchRawY;
    private static long lastTouchTime;

    private CommunityShelfPostsPatch() {
    }

    /**
     * Injection point.
     */
    @Nullable
    public static byte[] onElementLoaded(@Nullable byte[] bytes) {
        if (!ENABLED || bytes == null) {
            return bytes;
        }

        try {
            if (!FeedVideoCardsPatch.getElementText(bytes).contains(OpenPostImagesFullscreenPatch.COMMUNITY_BROWSE_ID)) {
                return bytes;
            }
            return PostData.changePosts(bytes, OPEN_IMAGES, DISABLE_NAVIGATION, text -> {
                shelfLoaded = true;
                if ((SHOW_FULL_TEXT || EXPAND_TEXT) && !text.isEmpty()) {
                    synchronized (postTexts) {
                        postTexts.putIfAbsent(text, SHOW_FULL_TEXT);
                    }
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "onElementLoaded failure", ex);
            return bytes;
        }
    }

    /**
     * The data of the posts. Does not use the settings, so the unit tests can load it without the app.
     */
    static final class PostData {
        /**
         * Model of a post of a shelf, with the fields of its data.
         */
        private static final int POST_MODEL_FIELD = 263835042;
        private static final int[] POST_DATA_PATH = {4, 1};
        private static final int[] POST_ATTACHMENT_PATH = {2, 1};
        private static final int[] POST_TEXT_PATH = {2, 3, 7};
        private static final int POST_TEXT_CONTENT_FIELD = 1;
        private static final int POST_COMMAND_FIELD = 17;
        /**
         * The images of a post, in its attachment. The attachment and the images can have their own command.
         */
        private static final int IMAGES_FIELD = 15;
        private static final int IMAGES_COMMAND_FIELD = 7;
        private static final int ATTACHMENT_COMMAND_FIELD = 3;

        private PostData() {
        }

        /**
         * @param textConsumer Gets the text of each post of a community shelf, which is empty if the post has no text.
         * @return The element with changed commands, or the same bytes if no command is changed.
         */
        static byte[] changePosts(byte[] bytes, boolean openImages, boolean disableNavigation,
                                  Consumer<String> textConsumer) throws IOException {
            List<ProtoNode> root = ProtoNode.parse(bytes);
            if (root == null) {
                return bytes;
            }

            for (ProtoNode model : ProtoNode.findMessages(root, POST_MODEL_FIELD)) {
                List<ProtoNode> post = ProtoNode.message(model.children, POST_DATA_PATH);
                ProtoNode postCommand = ProtoNode.field(post, POST_COMMAND_FIELD);
                if (!opensCommunity(postCommand)) {
                    continue;
                }

                ProtoNode text = ProtoNode.field(ProtoNode.message(post, POST_TEXT_PATH), POST_TEXT_CONTENT_FIELD);
                String postText = text == null ? null : text.decodeText();
                textConsumer.accept(postText == null ? "" : postText.trim());

                List<ProtoNode> attachment = ProtoNode.message(post, POST_ATTACHMENT_PATH);
                ProtoNode images = ProtoNode.field(attachment, IMAGES_FIELD);
                List<String> imageUrls = new ArrayList<>();
                if (openImages && images != null && images.children != null) {
                    for (PostImageDownloadPatch.PostImage image
                            : PostImageDownloadPatch.findImages(ProtoNode.texts(images.children)).values()) {
                        imageUrls.add(image.shownUrl());
                    }
                }
                if (imageUrls.isEmpty() && !disableNavigation) {
                    continue;
                }

                addPostTap(postCommand, imageUrls, false, disableNavigation);
                addPostTap(ProtoNode.field(attachment, ATTACHMENT_COMMAND_FIELD), imageUrls, true, disableNavigation);
                if (images != null) {
                    addPostTap(ProtoNode.field(images.children, IMAGES_COMMAND_FIELD), imageUrls, true,
                            disableNavigation);
                }
            }
            return ProtoNode.isModified(root) ? ProtoNode.write(root) : bytes;
        }

        private static boolean opensCommunity(@Nullable ProtoNode command) {
            return command != null && OpenPostImagesFullscreenPatch.COMMUNITY_BROWSE_ID.equals(
                    OpenPostImagesFullscreenPatch.getBrowseId(command));
        }

        private static void addPostTap(@Nullable ProtoNode command, List<String> imageUrls, boolean ofImages,
                                       boolean disableNavigation) throws IOException {
            if (!opensCommunity(command)) {
                return;
            }
            byte[] postTap = ProtoNode.encode(output -> {
                for (String url : imageUrls) {
                    output.writeString(POST_TAP_IMAGE_URL_FIELD, url);
                }
                output.writeBool(POST_TAP_OF_IMAGES_FIELD, ofImages);
                output.writeBool(POST_TAP_NAVIGATION_DISABLED_FIELD, disableNavigation);
            });
            ProtoNode innerTubeCommand = ProtoNode.field(command.children,
                    OpenPostImagesFullscreenPatch.INNERTUBE_COMMAND_FIELD);
            innerTubeCommand.setPayload(ProtoNode.concat(innerTubeCommand.getPayload(),
                    ProtoNode.encodeMessage(POST_TAP_FIELD, postTap)));
        }
    }

    // region Text

    /**
     * Injection point.
     */
    public static CharSequence onLithoTextLoaded(ContextInterface contextInterface, CharSequence text) {
        if (!shelfLoaded || text == null || !(SHOW_FULL_TEXT || EXPAND_TEXT)) {
            return text;
        }

        try {
            StringBuilder path = contextInterface.patch_getPathBuilder();
            if (path == null || path.indexOf(POST_TEXT_COMPONENT) < 0) {
                return text;
            }
            String postText = text.toString().trim();
            Boolean shownInFull;
            synchronized (postTexts) {
                shownInFull = postTexts.get(postText);
            }
            if (shownInFull == null) {
                return text;
            }
            SpannableString markedText = new SpannableString(text);
            markedText.setSpan(new PostTextSpan(postText, shownInFull), 0, markedText.length(),
                    Spannable.SPAN_INCLUSIVE_INCLUSIVE);
            return markedText;
        } catch (Exception ex) {
            Logger.printException(() -> "onLithoTextLoaded failure", ex);
            return text;
        }
    }

    /**
     * Injection point.
     * Called before a Litho text is laid out.
     *
     * @param maxLines The most lines that the app gives the text.
     */
    public static int getTextMaxLines(@Nullable CharSequence text, int maxLines) {
        PostTextSpan span = shelfLoaded ? getPostTextSpan(text) : null;
        return span != null && span.shownInFull() ? Integer.MAX_VALUE : maxLines;
    }

    @Nullable
    private static PostTextSpan getPostTextSpan(@Nullable CharSequence text) {
        if (!(text instanceof Spanned spanned)) {
            return null;
        }
        PostTextSpan[] spans = spanned.getSpans(0, spanned.length(), PostTextSpan.class);
        return spans.length == 0 ? null : spans[0];
    }

    /**
     * Injection point.
     * Called for the Litho component hosts, and for the RenderNext views.
     * <p>
     * Parents get the touch before their children. The host that draws the text of a post does not get the rest
     * of the touch, as the tap is handled by the host of the whole post.
     *
     * @return If the touch is taken.
     */
    public static boolean onHostTouch(ViewGroup host, MotionEvent event) {
        if (!shelfLoaded) {
            return false;
        }

        try {
            lastTouchRawX = event.getRawX();
            lastTouchRawY = event.getRawY();
            lastTouchTime = event.getEventTime();
            if (!EXPAND_TEXT) {
                return false;
            }

            final int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                // The texts that RenderNext draws are not expanded.
                TextTouch touch = host instanceof ComponentHostInterface componentHost
                        ? findTouchedText(host, componentHost, event)
                        : null;
                if (touch != null) {
                    textTouch = touch;
                }
                return false;
            }

            TextTouch touch = textTouch;
            if (action != MotionEvent.ACTION_UP || touch == null || touch.downTime() != event.getDownTime()) {
                return false;
            }
            textTouch = null;
            View textHost = touch.hostRef().get();
            if (textHost == null || !isTap(host, touch, event)) {
                return false;
            }

            // Otherwise the tap also opens the community.
            MotionEvent cancelEvent = MotionEvent.obtain(event);
            cancelEvent.setAction(MotionEvent.ACTION_CANCEL);
            host.dispatchTouchEvent(cancelEvent);
            cancelEvent.recycle();

            synchronized (postTexts) {
                postTexts.put(touch.postText(), !touch.shownInFull());
            }
            relayoutPost(textHost);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onHostTouch failure", ex);
        }
        return false;
    }

    private static boolean isTap(View view, TextTouch touch, MotionEvent upEvent) {
        final float dx = upEvent.getRawX() - touch.rawX();
        final float dy = upEvent.getRawY() - touch.rawY();
        final int slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        return dx * dx + dy * dy <= slop * slop
                && upEvent.getEventTime() - upEvent.getDownTime() < ViewConfiguration.getLongPressTimeout();
    }

    /**
     * @return The touch of the text of a post that can be expanded or collapsed, or null if the host
     *         does not draw such a text where it is touched, or if a link of the text is touched.
     */
    @Nullable
    private static TextTouch findTouchedText(View host, ComponentHostInterface componentHost, MotionEvent event) {
        final int x = (int) event.getX();
        final int y = (int) event.getY();
        for (Object content : componentHost.patch_getMountedContents()) {
            if (content instanceof TextDrawableInterface textDrawable && content instanceof Drawable drawable
                    && drawable.getBounds().contains(x, y)) {
                Layout layout = textDrawable.patch_getLayout();
                PostTextSpan span = layout == null ? null : getPostTextSpan(layout.getText());
                if (span == null || !canToggle(span, layout)
                        || isLink(layout, x - drawable.getBounds().left, y - drawable.getBounds().top)) {
                    return null;
                }
                return new TextTouch(span.postText(), span.shownInFull(), new WeakReference<>(host),
                        event.getDownTime(), event.getRawX(), event.getRawY());
            }
        }
        return null;
    }

    /**
     * @return If the text is expanded, or is cut off. The end of a cut off text is replaced with a text
     *         such as "Read more", or with an ellipsis.
     */
    private static boolean canToggle(PostTextSpan span, Layout layout) {
        return span.shownInFull()
                || !span.postText().contentEquals(layout.getText().toString().trim())
                || layout.getEllipsisCount(layout.getLineCount() - 1) != 0;
    }

    private static boolean isLink(Layout layout, int x, int y) {
        final int offset = layout.getOffsetForHorizontal(layout.getLineForVertical(y), x);
        return ((Spanned) layout.getText()).getSpans(offset, offset, ClickableSpan.class).length != 0;
    }

    /**
     * Lays out again the post that draws the text. The app then changes the height of the shelf,
     * which is as tall as its tallest post.
     */
    private static void relayoutPost(View textHost) {
        for (View view = textHost; view != null; view = view.getParent() instanceof View parent ? parent : null) {
            if (view instanceof LithoViewInterface lithoView) {
                ComponentTreeInterface componentTree = lithoView.patch_getComponentTree();
                if (componentTree != null) {
                    componentTree.patch_forceStateUpdateAsync();
                }
                return;
            }
        }
    }

    // endregion

    // region Commands

    /**
     * Injection point.
     * Called when a command is run, such as the command of a tapped post.
     *
     * @return If the command is not run.
     */
    public static boolean onCommand(MessageLite command, @Nullable Map<String, Object> context) {
        if (!shelfLoaded || !(OPEN_IMAGES || DISABLE_NAVIGATION) || !Utils.isCurrentlyOnMainThread()) {
            return false;
        }

        try {
            List<ProtoNode> fields = ProtoNode.parseShallow(command.toByteArray());
            ProtoNode postTap = fields == null ? null : ProtoNode.field(fields, POST_TAP_FIELD);
            List<ProtoNode> postTapFields = postTap == null ? null : postTap.parseChildren();
            if (postTapFields == null) {
                return false;
            }

            List<String> imageUrls = new ArrayList<>();
            for (ProtoNode field : postTapFields) {
                if (field.getFieldNumber() == POST_TAP_IMAGE_URL_FIELD) {
                    imageUrls.add(field.decodeText());
                }
            }
            if (!imageUrls.isEmpty()) {
                final int imageIndex = findTouchedImage(
                        context != null && context.get(SENDER_VIEW_KEY) instanceof View sender ? sender : null);
                if ((imageIndex >= 0 || isSet(postTapFields, POST_TAP_OF_IMAGES_FIELD))
                        && PostImageViewer.show(imageUrls, Math.max(0, imageIndex))) {
                    return true;
                }
            }
            return isSet(postTapFields, POST_TAP_NAVIGATION_DISABLED_FIELD);
        } catch (Exception ex) {
            Logger.printException(() -> "onCommand failure", ex);
            return false;
        }
    }

    private static boolean isSet(List<ProtoNode> message, int fieldNumber) {
        ProtoNode field = ProtoNode.field(message, fieldNumber);
        Long value = field == null ? null : field.getVarint();
        return value != null && value != 0;
    }

    /**
     * @param sender The view that runs the command, or null if not known.
     * @return The position of the image of the post that was just touched, or -1 if no image was touched.
     */
    private static int findTouchedImage(@Nullable View sender) {
        if (sender == null || SystemClock.uptimeMillis() - lastTouchTime > MAX_COMMAND_DELAY_MILLISECONDS) {
            return -1;
        }
        View post = getPostView(sender);
        int[] location = new int[2];
        post.getLocationOnScreen(location);
        View image = findImageView(post, (int) lastTouchRawX - location[0], (int) lastTouchRawY - location[1]);
        if (image == null) {
            return -1;
        }
        // Many images are shown in a list that scrolls sideways. The shelf is also a list.
        for (View view = image; view != post && view.getParent() instanceof View parent; view = parent) {
            if (parent instanceof RecyclerView list) {
                return isParentOf(parent, sender) ? 0 : Math.max(0, PostImageDownloadPatch.getShownIndex(list));
            }
        }
        return 0;
    }

    /**
     * @return The view that shows the post. A Litho post is shown by the sender itself, and the sender
     *         of a RenderNext post is an empty view over what the root view draws.
     */
    private static View getPostView(View sender) {
        for (View view = sender; view != null; view = view.getParent() instanceof View parent ? parent : null) {
            View root = RenderNextElementsPatch.getRootView(view);
            if (root != null) {
                return root;
            }
        }
        return sender;
    }

    private static boolean isParentOf(View parent, View view) {
        for (ViewParent current = view.getParent(); current != null; current = current.getParent()) {
            if (current == parent) {
                return true;
            }
        }
        return false;
    }

    /**
     * Litho shows an image with a view of its own, and RenderNext draws it in one of its views.
     *
     * @return The view that shows an image at the position, or null if none.
     */
    @Nullable
    private static View findImageView(View view, int x, int y) {
        if (view instanceof ViewGroup group) {
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                final int childX = x + group.getScrollX() - child.getLeft();
                final int childY = y + group.getScrollY() - child.getTop();
                if (child.getVisibility() == View.VISIBLE && childX >= 0 && childY >= 0
                        && childX < child.getWidth() && childY < child.getHeight()) {
                    View image = findImageView(child, childX, childY);
                    if (image != null) {
                        return image;
                    }
                }
            }
            for (RenderNextElementsPatch.DrawnImage image : RenderNextElementsPatch.getDrawnImages(view)) {
                if (image.bounds().contains(x, y) && isPostImageSize(image.bounds().width(), image.bounds().height())) {
                    return view;
                }
            }
            return null;
        }
        // An empty view only handles clicks.
        return view.getClass() != View.class && isPostImageSize(view.getWidth(), view.getHeight()) ? view : null;
    }

    private static boolean isPostImageSize(int width, int height) {
        final int minSize = Dim.dp(MIN_IMAGE_SIZE_DP);
        return width >= minSize && height >= minSize;
    }

    // endregion
}
