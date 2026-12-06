/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.restorehomefeed;

import static app.morphe.extension.shared.StringRef.str;

import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ButtonRenderer;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ButtonRendererAccessibilityData;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.Buttons;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.RendererAccessibilityData;
import app.morphe.extension.shared.innertube.IconOuterClass.Icon;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.SectionList;

/**
 * One step of undo and redo for the Home feed.
 *
 * <p>A refresh throws away what was on screen, and what was on screen is sometimes what the viewer
 * meant to go back to. The feed the app last put on Home is kept with the one before it, so that
 * either can be put back.
 *
 * <p>Nothing is rebuilt here. What the app was given is handed back to it untouched, through the
 * same method it shows a feed with, so a restored feed is built the way a fetched one is.
 */
@SuppressWarnings("unused")
public final class RestoreHomeFeedPatch {

    /**
     * The browse id of Home, which the app writes into the Home feed and gives the Home page.
     */
    private static final String HOME_BROWSE_ID = "FEwhat_to_watch";

    /**
     * Stands for the search results, which are not a browse page and have no browse id.
     */
    private static final String SEARCH_RESULTS = "";

    private static final String BUTTON_ENUM = YTIconType.UNDO.name();
    private static final String SETTINGS_BUTTON_ENUM = YTIconType.SETTINGS_CAIRO.name();

    /**
     * How long the app is left to finish setting the button up before its taps are taken over.
     * The button is a copy of one of the app's own, and the app gives it that button's tap handler.
     */
    private static final long CLAIM_CLICKS_MS = 100;

    /**
     * How long a restored feed is given to come back through the app before the restore is taken
     * to have failed. The app puts it up on the main thread, usually within a frame or two.
     */
    private static final long RESTORE_CONFIRM_MS = 700;

    /**
     * How long after a tap a feed that did not reach the screen is still put into the next list
     * the app fills with the Home feed.
     */
    private static final long RESTORE_RETRY_MS = 8_000;

    /**
     * The most cells a feed is put back with: the feed and the pages scrolled in after it.
     */
    private static final int MOST_CELLS_KEPT = 100;

    private static final Object LOCK = new Object();

    private static final View.OnClickListener CLICK_LISTENER = ignored -> toggleHistory();

    /**
     * A list of sections, given a method to show a feed while patching.
     */
    public interface FeedSink {
        void patch_setFeed(Object model);
    }

    private enum ButtonState {
        HIDDEN,
        UNDO,
        REDO
    }

    /**
     * A feed as it was seen: what the app was given, and the cells of the pages scrolled in after
     * it, which are put back with it.
     *
     * <p>The pages are held beside the feed rather than added to it as they arrive, because adding
     * them throws away what the app worked out from the feed, which is wanted just before the feed
     * is shown again and unwanted while the app is still showing it.
     */
    private static final class Kept {
        final Object model;
        final List<Object> pages = new ArrayList<>();
        int cells;

        Kept(Object model) {
            this.model = model;
            this.cells = FeedModel.cellsOf(model).size();
        }

        void add(Object page) {
            for (Object cell : FeedModel.cellsOf(page)) {
                if (cells >= MOST_CELLS_KEPT) break;
                pages.add(cell);
                cells++;
            }
        }

        /**
         * @return The feed with the pages scrolled in after it, to hand to the app.
         */
        Object whole() {
            if (!pages.isEmpty()) {
                final int now = FeedModel.addCells(model, pages, MOST_CELLS_KEPT);
                Logger.printDebug(() -> "Restore feed: putting back a feed of " + now + " cells");
                // They are part of the feed now, and adding them again would show them twice.
                pages.clear();
            }
            return model;
        }
    }

    /**
     * The feed as it is now, and the one before it. The button shows once there are both.
     */
    @Nullable
    private static Kept newer;
    @Nullable
    private static Kept older;

    /**
     * Whether the newer of the two is the one on screen.
     */
    private static boolean showingNewer = true;

    /**
     * The list the app last filled with the Home feed, which is where a restore is put.
     */
    private static WeakReference<FeedSink> sinkRef = new WeakReference<>(null);

    /**
     * The browse id of the page on screen, {@link #SEARCH_RESULTS}, or null before any page.
     */
    @Nullable
    private static volatile String shownPage;

    /**
     * Whether a feed is being put back, so that doing so is not itself kept.
     */
    private static volatile boolean restoring;

    /**
     * The feed a restore is waiting to see come back, the list it was put into, and whether it
     * has come back. A list the app has replaced still takes a feed and says it showed it, so its
     * coming back through the list on screen is the only proof that a restore did anything.
     */
    @Nullable
    private static volatile Object awaitedModel;
    @Nullable
    private static volatile FeedSink awaitedSink;
    private static volatile boolean restoreArrived;
    private static volatile long restoreAskedAt;

    /**
     * A feed that arrived before anything said which page it is for. The app fills Home as it
     * starts, before its pages say which is shown.
     */
    @Nullable
    private static Object waitingModel;
    private static WeakReference<FeedSink> waitingSinkRef = new WeakReference<>(null);

    private static WeakReference<View> buttonParentRef = new WeakReference<>(null);
    private static WeakReference<ImageView> buttonImageRef = new WeakReference<>(null);
    @Nullable
    private static ViewTreeObserver.OnPreDrawListener preDrawListener;
    @Nullable
    private static Drawable undoDrawable;
    @Nullable
    private static Drawable redoDrawable;

    private RestoreHomeFeedPatch() {
    }

    private static boolean enabled() {
        return Settings.RESTORE_HOME_FEED.get();
    }

    /**
     * Injection point.
     *
     * @return A copy of one of the toolbar buttons with the undo icon, or null.
     */
    @Nullable
    public static byte[] createToolbarButton(List<MessageLite> rawButtonList) {
        if (!enabled() || rawButtonList == null || rawButtonList.isEmpty()) return null;

        try {
            for (MessageLite message : rawButtonList) {
                try {
                    Buttons buttons = Buttons.parseFrom(message.toByteArray());
                    if (!buttons.hasButtonRenderer()) continue;

                    ButtonRendererAccessibilityData accessibilityData = ButtonRendererAccessibilityData
                            .newBuilder().setLabel(str("morphe_restore_home_feed_undo_description")).build();
                    ButtonRenderer renderer = buttons.getButtonRenderer().toBuilder()
                            .setButtonRendererAccessibilityData(accessibilityData)
                            .setRendererAccessibilityData(RendererAccessibilityData.newBuilder()
                                    .setButtonRendererAccessibilityData(accessibilityData).build())
                            .setIcon(Icon.newBuilder().setYtIconType(YTIconType.UNDO).build())
                            .build();
                    return buttons.toBuilder().setButtonRenderer(renderer).build().toByteArray();
                } catch (Exception ex) {
                    Logger.printDebug(() -> "Could not copy a toolbar button", ex);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not create the Restore home feed button", ex);
        }
        return null;
    }

    /**
     * Injection point.
     *
     * <p>Called with this button last in the list. Moves it ahead of the settings button, so the
     * settings button stays at the end of the row.
     */
    public static void applyToolbarButtonIndex(List<MessageLite> rawButtonList) {
        if (!enabled() || rawButtonList == null || rawButtonList.size() < 2) return;

        try {
            final int last = rawButtonList.size() - 1;
            for (int i = 0; i < last; i++) {
                Buttons buttons = Buttons.parseFrom(rawButtonList.get(i).toByteArray());
                if (buttons.hasButtonRenderer() && buttons.getButtonRenderer().hasIcon()
                        && SETTINGS_BUTTON_ENUM.equals(
                        buttons.getButtonRenderer().getIcon().getYtIconType().name())) {
                    rawButtonList.add(i, rawButtonList.remove(last));
                    return;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not place the Restore home feed button", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void hookToolbarButton(String enumName, View parentView, ImageView imageView) {
        if (!enabled() || !BUTTON_ENUM.equals(enumName) || parentView == null || imageView == null) {
            return;
        }

        // The app builds its toolbar again whenever it likes. Only the newest button is watched.
        View previousParent = buttonParentRef.get();
        if (previousParent != null && preDrawListener != null) {
            previousParent.getViewTreeObserver().removeOnPreDrawListener(preDrawListener);
        }

        buttonParentRef = new WeakReference<>(parentView);
        buttonImageRef = new WeakReference<>(imageView);

        Utils.runOnMainThreadDelayed(() -> claimClicks(parentView, imageView), CLAIM_CLICKS_MS);

        preDrawListener = () -> {
            applyButtonState(parentView, imageView);
            return true;
        };
        parentView.getViewTreeObserver().addOnPreDrawListener(preDrawListener);
        refreshButton();
    }

    private static void claimClicks(View parentView, ImageView imageView) {
        imageView.setOnClickListener(CLICK_LISTENER);
        imageView.setClickable(true);
        parentView.setOnClickListener(CLICK_LISTENER);
    }

    /**
     * Injection point. Called with the browse id of each browse page shown, including a page
     * returned to.
     */
    public static void setBrowseId(@Nullable String browseId) {
        if (!enabled()) return;
        shownPage = browseId;
        if (HOME_BROWSE_ID.equals(browseId)) {
            takeUpWaitingFeed();
        }
        refreshButton();
    }

    /**
     * Injection point. Called when search results are shown.
     */
    public static void onSearchResultsShown() {
        if (!enabled()) return;
        shownPage = SEARCH_RESULTS;
        refreshButton();
    }

    /**
     * Injection point.
     *
     * <p>Called with every feed the app fills a list of sections with. The Home feed is one of
     * them, and so are the search results, the pages of channels and the page under a video.
     *
     * @param slot Where the cells go, if this is a page scrolled in after a feed rather than a
     *             feed. Such a page holds the videos that follow and nothing of what sits above
     *             them.
     * @param emptiedFirst Whether the list is emptied before it is filled, which is a feed being
     *                     put in place of another rather than the page being built again.
     */
    public static void onFeedLoaded(FeedSink sink, Object model, int mode, @Nullable Object slot,
                                    boolean first, boolean second, boolean emptiedFirst) {
        try {
            if (!enabled() || sink == null || model == null) return;

            if (slot != null) {
                // A page scrolled in belongs to the feed of the list it is scrolled into.
                if (sink == sinkRef.get() && !restoring) {
                    synchronized (LOCK) {
                        Kept current = showingNewer ? newer : older;
                        if (current != null) current.add(model);
                    }
                }
                return;
            }

            String page = FeedModel.pageOf(model);
            if (page != null) {
                if (!HOME_BROWSE_ID.equals(page)) return;
            } else if (!isHomeShown() || !canBeRefreshed(sink)) {
                // The feed does not say which page it is for, so it is told by what is on screen.
                if (shownPage == null && isNoPlayerInTheWay() && canBeRefreshed(sink)) {
                    waitingModel = model;
                    waitingSinkRef = new WeakReference<>(sink);
                }
                return;
            }

            onHomeFeed(sink, model, emptiedFirst);
        } catch (Exception ex) {
            Logger.printException(() -> "Keeping the Home feed failed", ex);
        }
    }

    /**
     * Injection point.
     *
     * <p>Called when the app shows a feed it already has, such as on returning to a page, and
     * when a refresh is shown directly rather than through {@link #onFeedLoaded}.
     */
    public static void onFeedDisplayed(FeedSink sink, Object model, boolean replace,
                                       boolean second, boolean emptiedFirst) {
        onFeedLoaded(sink, model, -1, null, replace, second, emptiedFirst);
    }

    private static void onHomeFeed(FeedSink sink, Object model, boolean emptiedFirst) {
        // Whatever the app fills with the Home feed is where a restore has to go, even while
        // restoring, because a restore is often what makes the app build a new list.
        sinkRef = new WeakReference<>(sink);

        if (model == awaitedModel) {
            restoreArrived = true;
            return;
        }

        if (restoring || retryRestore(sink)) {
            return;
        }

        synchronized (LOCK) {
            // A refresh replaces whichever of the two is on screen, which is not the newer one
            // once an undo has been done.
            Kept current = showingNewer ? newer : older;

            if (current != null && current.model == model) {
                // The same feed shown again, such as on returning to Home.
                return;
            }

            if (current != null && !emptiedFirst) {
                // A list being filled without being emptied first is the page being built again
                // around the feed, not a refresh: the history stays as it was.
                Kept built = new Kept(model);
                built.pages.addAll(current.pages);
                built.cells += current.pages.size();
                if (showingNewer) {
                    newer = built;
                } else {
                    older = built;
                }
                return;
            }

            older = current;
            newer = new Kept(model);
            showingNewer = true;
            Logger.printDebug(() -> "Restore feed: kept a feed, undo "
                    + (older == null ? "unavailable" : "available"));
        }

        refreshButton();
    }

    private static void takeUpWaitingFeed() {
        Object model = waitingModel;
        FeedSink sink = waitingSinkRef.get();
        waitingModel = null;
        waitingSinkRef = new WeakReference<>(null);

        if (model != null && sink != null && enabled()) {
            Logger.printDebug(() -> "Restore feed: the feed kept before Home was shown is Home's");
            onHomeFeed(sink, model, false);
        }
    }

    /**
     * @return Whether the Home page is on screen and not covered by a player.
     */
    private static boolean isHomeShown() {
        String page = shownPage;
        final boolean home = page != null
                ? HOME_BROWSE_ID.equals(page)
                : NavigationBar.NavigationButton.getSelectedNavigationButton()
                == NavigationBar.NavigationButton.HOME;
        return home && isNoPlayerInTheWay();
    }

    private static boolean isNoPlayerInTheWay() {
        return switch (PlayerType.getCurrent()) {
            case NONE, INLINE_MINIMAL, WATCH_WHILE_MINIMIZED,
                 WATCH_WHILE_SLIDING_MINIMIZED_DISMISSED,
                 WATCH_WHILE_SLIDING_FULLSCREEN_DISMISSED -> true;
            default -> false;
        };
    }

    /**
     * Whether a list is one that can be pulled down to refresh, which a feed is and the page under
     * a video is not.
     */
    private static boolean canBeRefreshed(Object sink) {
        return refreshableView(sink) != null;
    }

    /**
     * @return Whether the list is on screen. The app replaces the list of a page without saying
     * so, and the one left behind still takes a feed, says it showed it, and shows nothing.
     */
    private static boolean isOnScreen(Object sink) {
        View view = refreshableView(sink);
        return view != null && view.isAttachedToWindow() && view.isShown();
    }

    /**
     * @return The view of a list that sits in a pull to refresh layout, or null.
     */
    @Nullable
    private static View refreshableView(Object sink) {
        View view = ((SectionList.Access) sink).patch_getListView();
        for (Object at = view; at instanceof View; at = ((View) at).getParent()) {
            for (Class<?> c = at.getClass(); c != null; c = c.getSuperclass()) {
                if (c.getName().endsWith(".SwipeRefreshLayout")) {
                    return view;
                }
            }
        }
        return null;
    }

    private static void toggleHistory() {
        try {
            if (getButtonState() == ButtonState.HIDDEN) {
                refreshButton();
                return;
            }

            Object replacement;
            synchronized (LOCK) {
                if (newer == null || older == null) return;
                replacement = (showingNewer ? older : newer).whole();
            }

            Logger.printDebug(() -> showingNewer ? "Restore feed: undo" : "Restore feed: redo");

            FeedSink target = sinkRef.get();
            askFor(replacement, target != null && isOnScreen(target) ? target : null);

            synchronized (LOCK) {
                showingNewer = !showingNewer;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not restore the Home feed", ex);
        } finally {
            refreshButton();
        }
    }

    /**
     * Puts a feed into a list, or waits for the app to fill the list on screen if none is known,
     * and starts waiting to see it come back.
     */
    private static void askFor(Object replacement, @Nullable FeedSink target) {
        awaitedModel = replacement;
        awaitedSink = target;
        restoreArrived = false;
        restoreAskedAt = SystemClock.uptimeMillis();

        if (target == null) {
            Logger.printDebug(() -> "Restore feed: no list on screen, waiting for the app to fill one");
        } else {
            restoring = true;
            try {
                target.patch_setFeed(replacement);
            } finally {
                restoring = false;
            }
        }

        Utils.runOnMainThreadDelayed(() -> confirmRestore(replacement), RESTORE_CONFIRM_MS);
    }

    /**
     * Puts the feed a restore is still waiting on into a list that has just been filled with the
     * Home feed.
     *
     * @return Whether it was asked to.
     */
    private static boolean retryRestore(FeedSink sink) {
        Object wanted = awaitedModel;
        if (wanted == null || restoreArrived || sink == awaitedSink
                || SystemClock.uptimeMillis() - restoreAskedAt > RESTORE_RETRY_MS) {
            return false;
        }

        Logger.printDebug(() -> "Restore feed: putting the feed into the list on screen");
        // Once the app has finished filling the list, as an ordinary tap would have found it.
        Utils.runOnMainThread(() -> {
            if (awaitedModel == wanted && !restoreArrived) {
                askFor(wanted, sink);
            }
        });
        return true;
    }

    /**
     * Puts the button back the way it was if the feed asked for never came back.
     */
    private static void confirmRestore(Object replacement) {
        if (awaitedModel != replacement) return;

        if (restoreArrived) {
            awaitedModel = null;
            awaitedSink = null;
            return;
        }

        final long waited = SystemClock.uptimeMillis() - restoreAskedAt;
        if (waited < RESTORE_RETRY_MS) {
            Utils.runOnMainThreadDelayed(() -> confirmRestore(replacement), RESTORE_RETRY_MS - waited);
            return;
        }

        awaitedModel = null;
        awaitedSink = null;
        Logger.printDebug(() -> "Restore feed: the feed never came back");
        synchronized (LOCK) {
            showingNewer = !showingNewer;
        }
        refreshButton();
    }

    private static ButtonState getButtonState() {
        if (!enabled() || !isHomeShown() || sinkRef.get() == null) {
            return ButtonState.HIDDEN;
        }

        synchronized (LOCK) {
            if (newer == null || older == null) return ButtonState.HIDDEN;
            if (showingNewer) return ButtonState.UNDO;
            return Settings.RESTORE_HOME_FEED_REDO.get() ? ButtonState.REDO : ButtonState.HIDDEN;
        }
    }

    private static void refreshButton() {
        Utils.runOnMainThread(() -> {
            View parent = buttonParentRef.get();
            ImageView image = buttonImageRef.get();
            if (parent != null && image != null) applyButtonState(parent, image);
        });
    }

    private static void applyButtonState(View parent, ImageView image) {
        ButtonState state = getButtonState();
        parent.setVisibility(state == ButtonState.HIDDEN ? View.GONE : View.VISIBLE);
        if (state == ButtonState.HIDDEN) return;

        claimClicks(parent, image);

        if (undoDrawable == null) {
            undoDrawable = ResourceUtils.getDrawable("yt_outline_experimental_undo_vd_theme_24");
        }
        if (redoDrawable == null) {
            redoDrawable = ResourceUtils.getDrawable("yt_outline_experimental_redo_vd_theme_24");
        }

        Drawable drawable = state == ButtonState.UNDO ? undoDrawable : redoDrawable;
        if (drawable != null && image.getDrawable() != drawable) {
            image.setImageDrawable(drawable);
        }
        image.setContentDescription(str(state == ButtonState.UNDO
                ? "morphe_restore_home_feed_undo_description"
                : "morphe_restore_home_feed_redo_description"));
    }
}
