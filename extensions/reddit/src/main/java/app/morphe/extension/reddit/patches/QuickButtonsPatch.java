/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.os.SystemClock;
import android.util.LruCache;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;
import com.reddit.postdetail.refactor.events.PostUnitEvents;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.reddit.utils.ComposeUtils;
import app.morphe.extension.reddit.utils.ComposeUtils.MutableState;
import app.morphe.extension.reddit.utils.PostIds;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import kotlin.jvm.functions.Function0;

/**
 * Replaces the two buttons right of the comment button of posts, which are Repost and Share.
 * <p>
 * The other actions are not reimplemented. A click of a replaced button runs the stock Repost or
 * Share click, remembers the chosen action, and runs it once the app has opened the share sheet
 * or the post menu, or sent the click event of the post page.
 */
@SuppressWarnings("unused")
public final class QuickButtonsPatch {

    public enum QuickButton {
        NONE(null, null),
        REPOST("icon_crosspost", null),
        SHARE("icon_share", null),
        DOWNLOAD("icon_download", "action_download"),
        COPY_LINK("icon_link", "label_copy_link_v2"),
        COPY_TEXT("icon_duplicate", "label_copy_text"),
        AWARD("icon_award", "label_overflow_award_post"),
        SAVE("icon_save", "action_save",
                "label_save_post", "label_unsave_post", "action_save", "action_unsave"),
        FOLLOW("icon_notifications", "action_subscribe_to_post",
                "action_subscribe_to_post", "action_unsubscribe_from_post"),
        HIDE("icon_hide", "action_hide",
                "label_hide_post", "action_hide");

        /**
         * Drawable of the app. The patch has the same names.
         */
        @Nullable
        private final String iconName;

        /**
         * String of the app that describes the button.
         */
        @Nullable
        private final String labelName;

        /**
         * Strings of the app that the item of the post menu can have, if the action is in that menu.
         */
        private final String[] menuLabelNames;

        QuickButton(@Nullable String iconName, @Nullable String labelName, String... menuLabelNames) {
            this.iconName = iconName;
            this.labelName = labelName;
            this.menuLabelNames = menuLabelNames;
        }

        @Nullable
        String getIconName() {
            return iconName;
        }

        private boolean isPostMenuAction() {
            return menuLabelNames.length > 0;
        }

        String[] getMenuLabelNames() {
            return menuLabelNames;
        }
    }

    /**
     * Added during patching to the state of an action bar button.
     */
    public interface ActionBarAction {
        @Nullable
        Function0<?> patch_getOnClick();

        String patch_getContentDescription();

        /**
         * @return A button without a label, with the modifier of this button.
         */
        Object patch_newAction(String contentDescription, Function0<?> onClick);

        /**
         * @return A copy of this button with another click.
         */
        Object patch_copyWithOnClick(Function0<?> onClick);
    }

    /**
     * Added during patching to the coroutine that loads the post of the share sheet.
     */
    public interface ShareSheetLinkLoader {
        @Nullable
        ShareActionHandler patch_getShareActionHandler();

        Object patch_getEventHandler();
    }

    /**
     * Added during patching to the share sheet action handler.
     */
    public interface ShareActionHandler {
        /**
         * @return The download to pass to {@link #patch_launchMediaDownload(Object)}.
         */
        Object patch_newDownloadMedia();

        void patch_launchMediaDownload(Object block);

        /**
         * Launches the actions in the coroutine scope of the user session instead of the scope of
         * the share sheet, so they continue after the share sheet is closed.
         */
        void patch_useSessionScope();
    }

    /**
     * Added during patching to the view model of the share sheet.
     */
    public interface ShareSheetViewModel {
        /**
         * Starts loading the post. Does nothing if this was already started.
         */
        void patch_start();

        Object patch_getEventHandler();

        /**
         * @return The id of the shared post with its prefix, or null if the share sheet is not for a post.
         */
        @Nullable
        String patch_getPostId();

        int patch_getCopyLinkId();

        int patch_getCopyTextId();

        int patch_getAwardId();

        void patch_clickItem(int id, String label);
    }

    /**
     * Added during patching to the share sheet screen.
     */
    public interface ShareSheet {
        ShareSheetViewModel patch_getViewModel();

        /**
         * Does nothing if the share sheet is already closed.
         */
        void patch_close();

        boolean patch_isClosed();
    }

    /** Before 2026.42.0 Reddit requests media access through the share sheet. */
    public interface LegacyDownloadSheet {
        /** Returns true if access is already granted. */
        boolean patch_requestDownloadPermission();
    }

    /**
     * Added during patching to the click of the Repost and Share buttons of posts in the feeds.
     */
    public interface FeedPostClick {
        @Nullable
        String patch_getLinkId();

        /**
         * @return The result of the click, or null if the post menu cannot be opened.
         */
        @Nullable
        Object patch_openPostMenu();
    }

    /**
     * Added during patching to the coroutine that shows the post menu of the feeds.
     */
    public interface FeedPostMenu {
        Object patch_getHandler();

        @Nullable
        Link patch_getLink();
    }

    /**
     * Added during patching to the handler of the post menu of the feeds.
     */
    public interface FeedPostMenuHandler {
        @Nullable
        Map<?, ?> patch_getMenuItems();

        void patch_handleAction(int id);
    }

    /**
     * Added during patching to the items of the post menu of the feeds.
     */
    public interface FeedPostMenuItem {
        @Nullable
        String patch_getText();

        @Nullable
        String patch_getContentDescription();
    }

    /**
     * Added during patching to the view model of the post page.
     */
    public interface PostDetailViewModel {
        @Nullable
        Link patch_getLink();
    }

    public interface FeedMenuCallback {
        /**
         * @param done   If the menu item was run.
         * @param linkId Post of the menu, if the item was run.
         */
        void onResult(boolean done, @Nullable String linkId);
    }

    private static final class FeedMenuRequest {
        final String[] menuLabelNames;
        final boolean hideMenu;
        @Nullable
        private FeedMenuCallback callback;

        FeedMenuRequest(String[] menuLabelNames, @Nullable FeedMenuCallback callback) {
            this.menuLabelNames = menuLabelNames;
            this.hideMenu = callback != null;
            this.callback = callback;
        }

        /**
         * Calls the callback, only the first time this is called.
         */
        void finish(boolean done, @Nullable String linkId) {
            FeedMenuCallback finished = callback;
            callback = null;
            if (finished != null) {
                finished.onResult(done, linkId);
            }
        }
    }

    /**
     * The action chosen by a click, until the app is ready to run it.
     */
    private static final class PendingAction<T> {
        /**
         * A menu that fails to open must not run the action on a later click.
         */
        private static final long TIMEOUT_MILLISECONDS = 10_000;

        @Nullable
        private T action;
        private long clickTime;

        synchronized void set(T action) {
            this.action = action;
            clickTime = SystemClock.elapsedRealtime();
        }

        @Nullable
        synchronized T take() {
            T taken = action;
            action = null;
            return isExpired() ? null : taken;
        }

        private boolean isExpired() {
            return SystemClock.elapsedRealtime() - clickTime > TIMEOUT_MILLISECONDS;
        }
    }

    /**
     * Click of a button with an action of the share sheet. The click opens a share sheet that is
     * not drawn, and that closes once the action was run.
     */
    static final class ShareSheetClick {
        /**
         * A share sheet that is not open or not closed by then cannot run the action.
         */
        private static final long TIMEOUT_MILLISECONDS = 10_000;

        final QuickButton button;

        /**
         * Post of the button without the prefix, or null if it is not known.
         */
        @Nullable
        final String postId;

        /**
         * Share sheet of this click, which is empty until it is opened.
         */
        private WeakReference<ShareSheet> sheetRef = new WeakReference<>(null);
        private boolean actionStarted;
        private boolean permissionRequested;

        ShareSheetClick(QuickButton button, @Nullable String postId) {
            this.button = button;
            this.postId = postId == null ? null : PostIds.withoutPrefix(postId);
        }

        /**
         * Removes the first click that can have opened a share sheet.
         *
         * @param sheetPostId Post of the share sheet, or null if it is not for a post.
         * @return The click, or null if the share sheet was not opened by a quick button.
         */
        @Nullable
        static ShareSheetClick take(List<ShareSheetClick> clicks, @Nullable String sheetPostId) {
            if (sheetPostId == null) {
                return null;
            }

            String postId = PostIds.withoutPrefix(sheetPostId);
            for (ShareSheetClick click : clicks) {
                if (click.postId == null || click.postId.equals(postId)) {
                    clicks.remove(click);
                    return click;
                }
            }
            return null;
        }
    }

    /**
     * Clicks that did not open their share sheet yet. Only changed on the main thread.
     */
    private static final List<ShareSheetClick> pendingShareSheetClicks =
            Collections.synchronizedList(new ArrayList<>());

    /**
     * Event handlers of the share sheets that were opened, with the click that opened the share sheet
     * or null if it was not opened by a quick button. The screen init event can run on another thread.
     */
    private static final Map<Object, ShareSheetClick> shareSheetClicks =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final PendingAction<FeedMenuRequest> pendingFeedMenuAction = new PendingAction<>();
    private static final PendingAction<QuickButton> pendingPostDetailAction = new PendingAction<>();

    /**
     * Clicks of the Repost and Share buttons of post pages, with the post ID when available.
     */
    private static final Map<Function0<?>, String> postDetailClickIds =
            Collections.synchronizedMap(new WeakHashMap<>());

    private static final int MAX_TRACKED_POSTS = 512;

    /**
     * @param awaitingSnapshot If the state came from a successful action and the post model
     *                         has yet to report the same state.
     */
    private record PostActionState(boolean active, boolean awaitingSnapshot) {}

    /** Compose observes these states when drawing the Save and Follow buttons. */
    private static final LruCache<String, MutableState> savedPostStates = newPostActionStates();
    private static final LruCache<String, MutableState> followedPostStates = newPostActionStates();

    /**
     * Followed state of posts toggled on a post page while their state is not tracked,
     * which is always the case before Reddit 2026.47.0.
     */
    private static final Map<String, Boolean> untrackedFollowedPosts = new ConcurrentHashMap<>();

    private static LruCache<String, MutableState> newPostActionStates() {
        return new LruCache<>(MAX_TRACKED_POSTS) {
            @Override
            protected MutableState create(String postId) {
                return (MutableState) ComposeUtils.newMutableState(null);
            }
        };
    }

    /**
     * Click of a replaced button. A record, as Compose compares the buttons
     * and recompositions must stay equal.
     *
     * @param target Stock Repost or Share click.
     * @param button Action of the button.
     */
    private record QuickButtonClick(Function0<?> target, QuickButton button) implements Function0<Object> {
        @Override
        @Nullable
        public Object invoke() {
            if (button.isPostMenuAction()) {
                return runPostMenuAction(target, button);
            }

            // Repost and Share moved to the other position only run their own click.
            if (button != QuickButton.REPOST && button != QuickButton.SHARE) {
                addShareSheetClick(target, button);
            }
            return target.invoke();
        }
    }

    private QuickButtonsPatch() {
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false; // Modified during patching.
    }

    private static boolean isEnabled() {
        return Settings.QUICK_BUTTON_1.get() != QuickButton.REPOST
                || Settings.QUICK_BUTTON_2.get() != QuickButton.SHARE;
    }

    /**
     * Injection point. Called by the action bar of posts.
     *
     * @return The button to show in place of the Repost button.
     */
    @Nullable
    public static Object getFirstButton(@Nullable Object repost, @Nullable Object share) {
        return getButton(Settings.QUICK_BUTTON_1.get(), repost, repost, share);
    }

    /**
     * Injection point. Called by the action bar of posts.
     *
     * @return The button to show in place of the Share button.
     */
    @Nullable
    public static Object getSecondButton(@Nullable Object repost, @Nullable Object share) {
        return getButton(Settings.QUICK_BUTTON_2.get(), share, repost, share);
    }

    @Nullable
    private static Object getButton(QuickButton button,
                                    @Nullable Object stock,
                                    @Nullable Object repost,
                                    @Nullable Object share) {
        if (!isEnabled()) {
            return stock;
        }

        try {
            // A recomposition of the action bar passes the buttons that were already replaced.
            if (getQuickButtonClick(repost) != null || getQuickButtonClick(share) != null) {
                return stock;
            }

            return switch (button) {
                case NONE -> null;
                case REPOST -> stock == repost ? repost : copyButton(repost, button);
                case SHARE -> stock == share ? share : copyButton(share, button);
                default -> newButton(button, stock, repost, share);
            };
        } catch (Exception ex) {
            Logger.printException(() -> "getButton failure", ex);
            return stock;
        }
    }

    /**
     * @param hasRepost If the Repost button is not removed by {@link HidePostButtonsPatch}.
     * @param hasShare  If the Share button is not removed by {@link HidePostButtonsPatch}.
     * @return The button that the current settings show in place of the Repost button.
     */
    static QuickButton getShownFirstButton(boolean hasRepost, boolean hasShare) {
        return getShownButton(isPatchIncluded() ? Settings.QUICK_BUTTON_1.get() : QuickButton.REPOST,
                hasRepost ? QuickButton.REPOST : QuickButton.NONE, hasRepost, hasShare);
    }

    /**
     * @return The button that the current settings show in place of the Share button.
     * @see #getShownFirstButton(boolean, boolean)
     */
    static QuickButton getShownSecondButton(boolean hasRepost, boolean hasShare) {
        return getShownButton(isPatchIncluded() ? Settings.QUICK_BUTTON_2.get() : QuickButton.SHARE,
                hasShare ? QuickButton.SHARE : QuickButton.NONE, hasRepost, hasShare);
    }

    /**
     * Same choice as {@link #getButton}, for a post in a feed.
     */
    static QuickButton getShownButton(QuickButton button, QuickButton stock, boolean hasRepost, boolean hasShare) {
        return switch (button) {
            case NONE -> QuickButton.NONE;
            case REPOST -> hasRepost ? QuickButton.REPOST : QuickButton.NONE;
            case SHARE -> hasShare ? QuickButton.SHARE : QuickButton.NONE;
            // Post menu actions run from the click of either button, and the others need the share sheet.
            default -> hasShare || (hasRepost && button.isPostMenuAction()) ? button : stock;
        };
    }

    /**
     * @return A Repost or Share button to show in the other position, which needs its own icon.
     */
    @Nullable
    private static Object copyButton(@Nullable Object source, QuickButton button) {
        Function0<?> onClick = getOnClick(source);
        return onClick == null
                ? source
                : ((ActionBarAction) source).patch_copyWithOnClick(new QuickButtonClick(onClick, button));
    }

    /**
     * @return The button of the action, or the stock button if the action cannot run on this post.
     */
    @Nullable
    private static Object newButton(QuickButton button,
                                    @Nullable Object stock,
                                    @Nullable Object repost,
                                    @Nullable Object share) {
        Object source = share;
        if (button.isPostMenuAction()) {
            if (canOpenPostMenu(getOnClick(repost))) {
                source = repost;
            } else if (!canOpenPostMenu(getOnClick(share))) {
                return stock;
            }
        }

        Function0<?> onClick = getOnClick(source);
        if (onClick == null) {
            return stock;
        }

        Object template = stock == null ? source : stock;
        return ((ActionBarAction) template).patch_newAction(
                ResourceUtils.getString(button.labelName), new QuickButtonClick(onClick, button));
    }

    /**
     * The media viewer and the older feed layout have clicks that cannot open the post menu.
     */
    private static boolean canOpenPostMenu(@Nullable Function0<?> onClick) {
        return onClick instanceof FeedPostClick
                || (onClick != null && postDetailClickIds.containsKey(onClick));
    }

    @Nullable
    private static Function0<?> getOnClick(@Nullable Object action) {
        return action == null ? null : ((ActionBarAction) action).patch_getOnClick();
    }

    @Nullable
    private static QuickButtonClick getQuickButtonClick(@Nullable Object action) {
        return getOnClick(action) instanceof QuickButtonClick click ? click : null;
    }

    /**
     * Injection point. Called by the action bar buttons of posts and comments.
     *
     * @return The drawable name of the icon of a replaced button, or null to keep the icon.
     */
    @Nullable
    public static String getIconName(@Nullable Object action) {
        if (!isEnabled()) {
            return null;
        }

        try {
            QuickButtonClick click = getQuickButtonClick(action);
            return click == null ? null : click.button().iconName;
        } catch (Exception ex) {
            Logger.printException(() -> "getIconName failure", ex);
            return null;
        }
    }

    /** Injection point. Selects the icon style for the quick button. */
    public static boolean useFilledIcon(Object action, Object iconStyle, Object filledStyle) {
        try {
            Boolean active = getPostActionState(getQuickButtonClick(action));
            if (active != null) {
                return active;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "useFilledIcon failure", ex);
        }
        return iconStyle == filledStyle;
    }

    /** Injection point. Announces the action that activating the button will perform. */
    public static Object updateActionDescription(Object action) {
        try {
            QuickButtonClick click = getQuickButtonClick(action);
            Boolean active = getPostActionState(click);
            if (active != null) {
                ActionBarAction button = (ActionBarAction) action;
                String label = !active ? click.button().labelName
                        : click.button() == QuickButton.SAVE ? "action_unsave" : "action_unsubscribe_from_post";
                String description = ResourceUtils.getString(label);
                if (!description.equals(button.patch_getContentDescription())) {
                    Object copy = button.patch_newAction(description, click);
                    PostButtonStylePatch.copyButton(action, copy);
                    return copy;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "updateActionDescription failure", ex);
        }
        return action;
    }

    /**
     * @return If the post of the click is saved or followed, or null if the button
     *         has no such state or the post is not known.
     */
    @Nullable
    private static Boolean getPostActionState(@Nullable QuickButtonClick click) {
        if (click == null) {
            return null;
        }
        LruCache<String, MutableState> states = switch (click.button()) {
            case SAVE -> savedPostStates;
            case FOLLOW -> followedPostStates;
            default -> null;
        };
        String postId = states == null ? null : getPostId(click.target());
        if (postId == null) {
            return null;
        }
        return states.get(PostIds.withoutPrefix(postId)).patch_getValue() instanceof PostActionState state
                && state.active();
    }

    @Nullable
    private static String getPostId(Function0<?> target) {
        String detailPostId = postDetailClickIds.get(target);
        if (detailPostId != null) {
            return detailPostId;
        }
        return target instanceof FeedPostClick feedClick ? feedClick.patch_getLinkId() : null;
    }

    private static void addShareSheetClick(Function0<?> target, QuickButton button) {
        try {
            ShareSheetClick click = new ShareSheetClick(button, getPostId(target));
            pendingShareSheetClicks.add(click);

            Utils.runOnMainThreadDelayed(() -> {
                if (click.permissionRequested) {
                    return;
                }
                ShareSheet sheet = click.sheetRef.get();
                if (pendingShareSheetClicks.remove(click) || (sheet != null && !sheet.patch_isClosed())) {
                    Logger.printDebug(() -> "Share sheet did not run: " + button);
                    failShareSheetClick(click);
                }
            }, ShareSheetClick.TIMEOUT_MILLISECONDS);
        } catch (Exception ex) {
            Logger.printException(() -> "addShareSheetClick failure", ex);
        }
    }

    private static void closeShareSheet(ShareSheetClick click) {
        ShareSheet sheet = click.sheetRef.get();
        if (sheet != null) {
            // Not closed while the app is still loading the post or drawing the share sheet.
            Utils.runOnMainThread(sheet::patch_close);
        }
    }

    private static void failShareSheetClick(ShareSheetClick click) {
        closeShareSheet(click);
        Utils.showToastShort(str("morphe_quick_buttons_action_failed"));
    }

    /**
     * Injection point. Called when the app picks the share sheet to open, if it has an older one.
     *
     * @return If the newer share sheet is to be opened, as only it can run the chosen action.
     */
    public static boolean useNewShareSheet(boolean original) {
        return original || !pendingShareSheetClicks.isEmpty();
    }

    static boolean isQuickButtonShareSheet(Object eventHandler) {
        return isPatchIncluded() && isEnabled() && shareSheetClicks.get(eventHandler) != null;
    }

    /**
     * Injection point. Called when the content of any bottom sheet is drawn.
     *
     * @return If the content is not to be drawn, as a quick button opened the share sheet.
     */
    public static boolean hideShareSheetContent(Object screen) {
        if (!(screen instanceof ShareSheet sheet) || !isEnabled()) {
            return false;
        }

        try {
            ShareSheetViewModel viewModel = sheet.patch_getViewModel();
            Object eventHandler = viewModel.patch_getEventHandler();
            if (shareSheetClicks.containsKey(eventHandler)) {
                // Still hidden after it was closed, as it can be drawn again while it leaves.
                return shareSheetClicks.get(eventHandler) != null;
            }

            ShareSheetClick click = ShareSheetClick.take(pendingShareSheetClicks, viewModel.patch_getPostId());
            shareSheetClicks.put(eventHandler, click);
            if (click == null) {
                return false;
            }

            click.sheetRef = new WeakReference<>(sheet);
            // Otherwise done by the content.
            viewModel.patch_start();
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "hideShareSheetContent failure", ex);
            return false;
        }
    }

    /**
     * Injection point. Called when the share sheet has loaded its post.
     */
    public static void onShareSheetLinkLoaded(ShareSheetLinkLoader loader) {
        // The app can load the post on another thread.
        Utils.runOnMainThreadNowOrLater(() -> runShareSheetAction(loader));
    }

    public static boolean isQuickDownloadPermissionRequest(ShareSheet sheet) {
        if (!isEnabled()) {
            return false;
        }

        try {
            ShareSheetClick click = shareSheetClicks.get(sheet.patch_getViewModel().patch_getEventHandler());
            return click != null && click.permissionRequested;
        } catch (Exception ex) {
            Logger.printException(() -> "isQuickDownloadPermissionRequest failure", ex);
            return false;
        }
    }

    private static void runShareSheetAction(ShareSheetLinkLoader loader) {
        ShareSheetClick click = null;
        try {
            click = shareSheetClicks.get(loader.patch_getEventHandler());
            // The share sheet can load its post more than once.
            if (click == null || click.actionStarted) {
                return;
            }
            click.actionStarted = true;

            ShareActionHandler handler = loader.patch_getShareActionHandler();
            ShareSheet sheet = click.sheetRef.get();
            if (handler == null || sheet == null) {
                failShareSheetClick(click);
                return;
            }
            handler.patch_useSessionScope();

            if (click.button == QuickButton.DOWNLOAD) {
                if (sheet instanceof LegacyDownloadSheet legacy && !legacy.patch_requestDownloadPermission()) {
                    // Reddit resumes the download and closes the sheet after permission is granted.
                    click.permissionRequested = true;
                    return;
                }
                Object block = handler.patch_newDownloadMedia();
                if (handler instanceof DownloadAllFromGalleryPatch.ShareActionHandler galleryHandler) {
                    // Galleries then get the dialog to download every item.
                    DownloadAllFromGalleryPatch.launchDownload(galleryHandler, block);
                } else {
                    handler.patch_launchMediaDownload(block);
                }
                closeShareSheet(click);
                return;
            }

            // The app closes the share sheet after these actions.
            ShareSheetViewModel viewModel = sheet.patch_getViewModel();
            final int id = switch (click.button) {
                case COPY_LINK -> viewModel.patch_getCopyLinkId();
                case COPY_TEXT -> viewModel.patch_getCopyTextId();
                case AWARD -> viewModel.patch_getAwardId();
                default -> throw new IllegalStateException("Not a share sheet action: " + click.button);
            };
            viewModel.patch_clickItem(id, ResourceUtils.getString(click.button.labelName));
        } catch (Exception ex) {
            Logger.printException(() -> "runShareSheetAction failure", ex);
            if (click != null) {
                failShareSheetClick(click);
            }
        }
    }

    @Nullable
    private static Object runPostMenuAction(Function0<?> target, QuickButton button) {
        try {
            if (target instanceof FeedPostClick feedClick) {
                pendingFeedMenuAction.set(new FeedMenuRequest(button.menuLabelNames, null));
                Object result = feedClick.patch_openPostMenu();
                if (result == null) {
                    pendingFeedMenuAction.take();
                }
                return result;
            }

            // The stock click of the post page sends an event, which is replaced with the action.
            pendingPostDetailAction.set(button);
            return target.invoke();
        } catch (Exception ex) {
            Logger.printException(() -> "runPostMenuAction failure", ex);
            return null;
        }
    }

    /**
     * Opens the post menu and runs the item with one of the labels instead of showing the menu.
     * Never shows the menu, even if it has no such item.
     *
     * @param callback Always called once, also if the menu fails to open.
     */
    static void runFeedPostMenuItem(Function0<?> openMenu, String[] menuLabelNames, FeedMenuCallback callback) {
        FeedMenuRequest request = new FeedMenuRequest(menuLabelNames, callback);
        pendingFeedMenuAction.set(request);
        try {
            openMenu.invoke();
            Utils.runOnMainThreadDelayed(() -> request.finish(false, null), PendingAction.TIMEOUT_MILLISECONDS);
        } catch (Exception ex) {
            Logger.printException(() -> "runFeedPostMenuItem failure", ex);
            pendingFeedMenuAction.take();
            request.finish(false, null);
        }
    }

    /**
     * Injection point. Called before the post menu of the feeds is shown.
     *
     * @return If the menu is not to be shown.
     */
    public static boolean runFeedMenuAction(FeedPostMenu menu) {
        FeedMenuRequest request = pendingFeedMenuAction.take();
        if (request == null) {
            return false;
        }

        boolean done = false;
        try {
            List<String> labels = new ArrayList<>(request.menuLabelNames.length);
            for (String name : request.menuLabelNames) {
                labels.add(ResourceUtils.getString(name));
            }

            FeedPostMenuHandler handler = (FeedPostMenuHandler) menu.patch_getHandler();
            Map<?, ?> menuItems = handler.patch_getMenuItems();
            if (menuItems != null) {
                for (Map.Entry<?, ?> entry : menuItems.entrySet()) {
                    if (entry.getKey() instanceof Integer id
                            && entry.getValue() instanceof FeedPostMenuItem item
                            && (containsIgnoreCase(labels, item.patch_getText())
                            || containsIgnoreCase(labels, item.patch_getContentDescription()))) {
                        handler.patch_handleAction(id);
                        done = true;
                        break;
                    }
                }
            }

            if (!done) {
                Logger.printDebug(() -> "Post menu has no item for: " + Arrays.toString(request.menuLabelNames));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "runFeedMenuAction failure", ex);
        }

        try {
            Link link = done ? menu.patch_getLink() : null;
            request.finish(done, link != null ? link.getKindWithId() : null);
        } catch (Exception ex) {
            Logger.printException(() -> "runFeedMenuAction callback failure", ex);
        }
        return done || request.hideMenu;
    }

    private static boolean containsIgnoreCase(List<String> labels, @Nullable String text) {
        for (String label : labels) {
            if (label.equalsIgnoreCase(text)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Injection point. Called before the action bar of a post page.
     */
    public static void setPostDetailButtons(@Nullable Object repost, @Nullable Object share, @Nullable String postId) {
        if (!isEnabled()) {
            return;
        }

        try {
            addPostDetailClick(repost, postId);
            addPostDetailClick(share, postId);
        } catch (Exception ex) {
            Logger.printException(() -> "setPostDetailButtons failure", ex);
        }
    }

    private static void addPostDetailClick(@Nullable Object action, @Nullable String postId) {
        Function0<?> onClick = getOnClick(action);
        if (onClick != null) {
            postDetailClickIds.put(onClick, postId);
        }
    }

    /** Injection point. Publishes state from a full feed or post detail model. */
    public static void onPostLink(@Nullable Link link) {
        if (link == null) {
            return;
        }

        try {
            updateFromLink(link, hasQuickButton(QuickButton.SAVE), hasQuickButton(QuickButton.FOLLOW));
        } catch (Exception ex) {
            Logger.printException(() -> "onPostLink failure", ex);
        }
    }

    /**
     * Injection point. Publishes the states of a post preview that has the saved state.
     *
     * @param followedStatus Followed status of the preview, or null if it has none.
     */
    public static void onPostPreviewLink(Link link, @Nullable Object followedStatus) {
        try {
            updateFromLink(link, hasQuickButton(QuickButton.SAVE),
                    followedStatus != null && hasQuickButton(QuickButton.FOLLOW));
        } catch (Exception ex) {
            Logger.printException(() -> "onPostPreviewLink failure", ex);
        }
    }

    private static void updateFromLink(Link link, boolean readSaved, boolean readFollowed) {
        if (readSaved) {
            updatePostActionState(savedPostStates, link.getId(), link.getSaved(), false);
        }
        if (readFollowed) {
            updatePostActionState(followedPostStates, link.getId(), link.getSubscribed(), false);
        }
    }

    /** Injection point. Keeps the secondary fetch when previews can omit state used by a button. */
    public static boolean isPostPreviewSecondaryFetchRemoved(boolean original) {
        return original && !hasQuickButton(QuickButton.SAVE) && !hasQuickButton(QuickButton.FOLLOW);
    }

    /** Injection point. Publishes state from the full posts fetched for the feed. */
    public static void onFeedPostLinks(List<?> posts) {
        boolean readSaved = hasQuickButton(QuickButton.SAVE);
        boolean readFollowed = hasQuickButton(QuickButton.FOLLOW);
        if (!readSaved && !readFollowed) {
            return;
        }

        try {
            for (Object post : posts) {
                if (post instanceof Link link) {
                    updateFromLink(link, readSaved, readFollowed);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onFeedPostLinks failure", ex);
        }
    }

    /** Injection point. Called after Reddit successfully saves or unsaves a post. */
    public static void onLinkSaveCompleted(String postId, boolean saved) {
        if (!hasQuickButton(QuickButton.SAVE)) {
            return;
        }

        try {
            updatePostActionState(savedPostStates, postId, saved, true);
        } catch (Exception ex) {
            Logger.printException(() -> "onLinkSaveCompleted failure", ex);
        }
    }

    /** Injection point. Called when Reddit receives the result of a follow or unfollow request. */
    public static void onLinkFollowCompleted(Link link, boolean succeeded, boolean followed) {
        if (!succeeded || !hasQuickButton(QuickButton.FOLLOW)) {
            return;
        }

        try {
            updatePostActionState(followedPostStates, link.getId(), followed, true);
        } catch (Exception ex) {
            Logger.printException(() -> "onLinkFollowCompleted failure", ex);
        }
    }

    /** Injection point. Clears tracked post actions when the active account changes. */
    public static void clearPostActionStates() {
        savedPostStates.evictAll();
        followedPostStates.evictAll();
    }

    private static boolean hasQuickButton(QuickButton button) {
        return Settings.QUICK_BUTTON_1.get() == button || Settings.QUICK_BUTTON_2.get() == button;
    }

    private static void updatePostActionState(LruCache<String, MutableState> states,
                                              @Nullable String postId, boolean active, boolean fromMutation) {
        if (postId == null) {
            return;
        }
        MutableState state = states.get(PostIds.withoutPrefix(postId));
        synchronized (state) {
            // A model created before a successful request can arrive after its completion.
            if (!fromMutation && state.patch_getValue() instanceof PostActionState previous
                    && previous.awaitingSnapshot() && previous.active() != active) {
                return;
            }
            state.patch_setValue(new PostActionState(active, fromMutation));
        }
    }

    /**
     * Injection point. Called for every event of a post page.
     *
     * @return The event to handle.
     */
    public static Object replacePostDetailEvent(PostDetailViewModel viewModel, Object event) {
        if (!(event instanceof PostUnitEvents.RepostButton)
                && !(event instanceof PostUnitEvents.Share.ShareButton)) {
            return event;
        }

        try {
            QuickButton button = pendingPostDetailAction.take();
            if (button == null) {
                return event;
            }

            Link link = viewModel.patch_getLink();
            if (link == null) {
                return event;
            }

            return switch (button) {
                case SAVE -> link.getSaved()
                        ? PostUnitEvents.UnsavePost.INSTANCE
                        : PostUnitEvents.SavePost.INSTANCE;
                case FOLLOW -> toggleFollow(link);
                case HIDE -> PostUnitEvents.HidePost.INSTANCE;
                default -> event;
            };
        } catch (Exception ex) {
            Logger.printException(() -> "replacePostDetailEvent failure", ex);
            return event;
        }
    }

    private static Object toggleFollow(Link link) {
        String postId = PostIds.withoutPrefix(link.getId());
        final boolean followed;
        if (followedPostStates.get(postId).patch_getValue() instanceof PostActionState state) {
            followed = state.active();
        } else {
            // The post model may not be updated after a follow or unfollow.
            Boolean toggled = untrackedFollowedPosts.get(postId);
            followed = toggled == null ? link.getSubscribed() : toggled;
            untrackedFollowedPosts.put(postId, !followed);
        }

        return followed
                ? PostUnitEvents.Subscription.Unsubscribe.INSTANCE
                : PostUnitEvents.Subscription.Subscribe.INSTANCE;
    }
}
