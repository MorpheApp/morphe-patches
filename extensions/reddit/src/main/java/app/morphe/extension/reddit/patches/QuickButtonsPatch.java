/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5758
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import com.reddit.domain.model.Link;
import com.reddit.postdetail.refactor.events.PostUnitEvents;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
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

        private boolean isPostMenuAction() {
            return menuLabelNames.length > 0;
        }
    }

    /**
     * Added during patching to the state of an action bar button.
     */
    public interface ActionBarAction {
        @Nullable
        Function0<?> patch_getOnClick();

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
        Object patch_newDownloadMedia();

        void patch_launchMediaDownload(Object block);
    }

    /**
     * Added during patching to the view model of the share sheet.
     */
    public interface ShareSheetViewModel {
        Object patch_getEventHandler();

        int patch_getCopyLinkId();

        int patch_getCopyTextId();

        int patch_getAwardId();

        void patch_clickItem(int id, String label);
    }

    /**
     * Added during patching to the click of the Repost and Share buttons of posts in the feeds.
     */
    public interface FeedPostClick {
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

    /**
     * The action chosen by a click, until the app is ready to run it.
     */
    private static final class PendingAction {
        /**
         * A share sheet or menu that fails to open must not run the action on a later click.
         */
        private static final long TIMEOUT_MILLISECONDS = 10_000;

        @Nullable
        private QuickButton button;
        private long clickTime;

        synchronized void set(QuickButton button) {
            this.button = button;
            clickTime = SystemClock.elapsedRealtime();
        }

        @Nullable
        synchronized QuickButton take() {
            QuickButton taken = button;
            button = null;
            return SystemClock.elapsedRealtime() - clickTime > TIMEOUT_MILLISECONDS
                    ? null
                    : taken;
        }
    }

    private static final PendingAction pendingShareSheetAction = new PendingAction();
    private static final PendingAction pendingFeedMenuAction = new PendingAction();
    private static final PendingAction pendingPostDetailAction = new PendingAction();

    /**
     * Clicks of the Repost and Share buttons of post pages.
     */
    private static final Set<Function0<?>> postDetailClicks =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    /**
     * Followed state of posts changed on the post page, as {@link Link#getFollowed()} is not updated.
     */
    private static final Map<String, Boolean> followedPosts = new ConcurrentHashMap<>();

    private static volatile WeakReference<ShareSheetViewModel> shareSheetViewModelRef = new WeakReference<>(null);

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
                pendingShareSheetAction.set(button);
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
                || (onClick != null && postDetailClicks.contains(onClick));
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

    /**
     * Injection point. Called when the view model of a share sheet is created.
     */
    public static void onShareSheetViewModel(ShareSheetViewModel viewModel) {
        if (isEnabled()) {
            shareSheetViewModelRef = new WeakReference<>(viewModel);
        }
    }

    /**
     * Injection point. Called when the share sheet has loaded its post.
     */
    public static void onShareSheetLinkLoaded(ShareSheetLinkLoader loader) {
        try {
            QuickButton button = pendingShareSheetAction.take();
            if (button == null) {
                return;
            }

            if (button == QuickButton.DOWNLOAD) {
                ShareActionHandler handler = loader.patch_getShareActionHandler();
                if (handler == null) {
                    return;
                }

                Object block = handler.patch_newDownloadMedia();
                if (handler instanceof DownloadAllFromGalleryPatch.ShareActionHandler galleryHandler) {
                    // Galleries then get the dialog of 'Download all from gallery'.
                    DownloadAllFromGalleryPatch.launchDownload(galleryHandler, block);
                } else {
                    handler.patch_launchMediaDownload(block);
                }
                return;
            }

            ShareSheetViewModel viewModel = shareSheetViewModelRef.get();
            if (viewModel == null || viewModel.patch_getEventHandler() != loader.patch_getEventHandler()) {
                Logger.printDebug(() -> "No view model of the share sheet");
                return;
            }

            final int id = switch (button) {
                case COPY_LINK -> viewModel.patch_getCopyLinkId();
                case COPY_TEXT -> viewModel.patch_getCopyTextId();
                case AWARD -> viewModel.patch_getAwardId();
                default -> throw new IllegalStateException("Not a share sheet action: " + button);
            };
            viewModel.patch_clickItem(id, ResourceUtils.getString(button.labelName));
        } catch (Exception ex) {
            Logger.printException(() -> "onShareSheetLinkLoaded failure", ex);
        }
    }

    @Nullable
    private static Object runPostMenuAction(Function0<?> target, QuickButton button) {
        try {
            if (target instanceof FeedPostClick feedClick) {
                pendingFeedMenuAction.set(button);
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
     * Injection point. Called before the post menu of the feeds is shown.
     *
     * @return If the chosen action was run, and the menu is not to be shown.
     */
    public static boolean runFeedMenuAction(FeedPostMenu menu) {
        try {
            QuickButton button = pendingFeedMenuAction.take();
            if (button == null) {
                return false;
            }

            List<String> labels = new ArrayList<>(button.menuLabelNames.length);
            for (String name : button.menuLabelNames) {
                labels.add(ResourceUtils.getString(name));
            }

            FeedPostMenuHandler handler = (FeedPostMenuHandler) menu.patch_getHandler();
            Map<?, ?> menuItems = handler.patch_getMenuItems();
            if (menuItems == null) {
                return false;
            }

            for (Map.Entry<?, ?> entry : menuItems.entrySet()) {
                if (entry.getKey() instanceof Integer id
                        && entry.getValue() instanceof FeedPostMenuItem item
                        && (containsIgnoreCase(labels, item.patch_getText())
                        || containsIgnoreCase(labels, item.patch_getContentDescription()))) {
                    handler.patch_handleAction(id);
                    return true;
                }
            }

            Logger.printDebug(() -> "Post menu has no item for: " + button);
        } catch (Exception ex) {
            Logger.printException(() -> "runFeedMenuAction failure", ex);
        }

        return false;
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
    public static void setPostDetailButtons(@Nullable Object repost, @Nullable Object share) {
        if (!isEnabled()) {
            return;
        }

        try {
            addPostDetailClick(repost);
            addPostDetailClick(share);
        } catch (Exception ex) {
            Logger.printException(() -> "setPostDetailButtons failure", ex);
        }
    }

    private static void addPostDetailClick(@Nullable Object action) {
        Function0<?> onClick = getOnClick(action);
        if (onClick != null) {
            postDetailClicks.add(onClick);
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
        String id = link.getId();
        Boolean changed = followedPosts.get(id);
        final boolean followed = changed == null ? link.getFollowed() : changed;
        followedPosts.put(id, !followed);

        return followed
                ? PostUnitEvents.Subscription.Unsubscribe.INSTANCE
                : PostUnitEvents.Subscription.Subscribe.INSTANCE;
    }
}
