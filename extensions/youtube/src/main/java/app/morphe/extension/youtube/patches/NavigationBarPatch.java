/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull634
 * https://github.com/MorpheApp/morphe-patches/pull/4432
 * https://github.com/MorpheApp/morphe-patches/pull/5255
 * https://github.com/MorpheApp/morphe-patches/pull/5995
 * https://github.com/MorpheApp/morphe-patches/pull/6538
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.youtube.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.support.v7.widget.RecyclerView;
import android.util.SparseArray;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewStub;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.ChecksSdkIntAtLeast;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.google.android.apps.youtube.app.application.Shell_SettingsActivity;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.Accessibility;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.AccessibilityData;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.BrowseEndpoint;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ButtonRenderer;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ButtonRendererAccessibilityData;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ButtonSheetRenderer;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.Buttons;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.CreationEntrySheetEndpoint;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.CreationMode;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.CreationModesCommand;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.CreationModesControlsRenderer;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.CreationModesControlsRendererHolder;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.CreationModesSwitcherRenderer;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.CreationModesSwitcherRendererHolder;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.DownloadsEndpoint;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.FormattedString;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.NavigationEndpoint;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.NavigationType;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.PivotBarIconOnlyItemRendererBytes;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.PivotBarItemBytes;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.PivotBarItemRenderer;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.PivotBarItemRendererBytes;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.RendererAccessibilityData;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.Runs;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ShortsCreationEntry;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.SignInEndpoint;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.TextRun;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.Title;
import app.morphe.extension.shared.innertube.IconOuterClass.Icon;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;
import app.morphe.extension.shared.innertube.utils.AuthUtils;
import app.morphe.extension.shared.patches.ButtonsOrder;
import app.morphe.extension.shared.patches.SettingsButtonMode;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.shared.ui.ViewTree;
import app.morphe.extension.shared.ui.WindowListeners;
import app.morphe.extension.shared.ui.glass.GlassBackdrop;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlass;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassNavBar;
import app.morphe.extension.youtube.patches.components.ShortsFilter;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;
import app.morphe.extension.youtube.patches.spoof.SpoofOSNamePatch;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.settings.YouTubeActivityHook;
import app.morphe.extension.youtube.shared.ActionBarMenu;
import app.morphe.extension.youtube.shared.NavigationBar;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.ShortsPlayerState;

@SuppressWarnings("unused")
public final class NavigationBarPatch {

    private static final boolean MOVE_YOU_BUTTON_TO_TOOLBAR = Settings.MOVE_YOU_BUTTON_TO_TOOLBAR.get()
            && !Settings.HIDE_YOU_BUTTON.get();

    private static final Map<NavigationBar.NavigationButton, Boolean> shouldHideMap =
            new EnumMap<>(NavigationBar.NavigationButton.class) {
        {
            put(NavigationBar.NavigationButton.HOME, Settings.HIDE_HOME_BUTTON.get());
            put(NavigationBar.NavigationButton.CREATE, Settings.HIDE_CREATE_BUTTON.get());
            put(NavigationBar.NavigationButton.NOTIFICATIONS, Settings.HIDE_NOTIFICATIONS_BUTTON.get());
            put(NavigationBar.NavigationButton.SHORTS, Settings.HIDE_SHORTS_BUTTON.get());
            put(NavigationBar.NavigationButton.SUBSCRIPTIONS, Settings.HIDE_SUBSCRIPTIONS_BUTTON.get());
            put(NavigationBar.NavigationButton.LIBRARY, Settings.HIDE_YOU_BUTTON.get() || MOVE_YOU_BUTTON_TO_TOOLBAR);
        }
    };

    private static final boolean SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON = Settings.SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON.get();

    /**
     * The package of the activity of the creation modes.
     */
    private static final String CREATION_MODES_PACKAGE = ".creationmodes.";

    public static final class HideCreateButtonAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.HIDE_NAVIGATION_BAR.get() && !Settings.SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.HIDE_NAVIGATION_BAR, Settings.SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON);
        }
    }

    public static final class HideNotificationsButtonAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.HIDE_NAVIGATION_BAR.get() && Settings.SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON.get();
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.HIDE_NAVIGATION_BAR, Settings.SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON);
        }
    }

    public static final class YouButtonAccountSwitcherAvailability implements Setting.Availability {
        @Override
        public boolean isAvailable() {
            return !Settings.HIDE_YOU_BUTTON.get()
                    && (!Settings.HIDE_NAVIGATION_BAR.get() || Settings.MOVE_YOU_BUTTON_TO_TOOLBAR.get());
        }

        @Override
        public List<Setting<?>> getParentSettings() {
            return List.of(Settings.HIDE_NAVIGATION_BAR, Settings.HIDE_YOU_BUTTON, Settings.MOVE_YOU_BUTTON_TO_TOOLBAR);
        }
    }

    public enum YouTabIcon {
        ACCOUNT_PICTURE,
        GENERIC,
        LIBRARY
    }

    public enum NavigationBarStyle {
        /**
         * The feature flags of the translucent navigation bar are left to the account,
         * and the fixes for what they break are off.
         */
        DEFAULT,
        TRANSLUCENT,
        /**
         * Translucent, without the blurred background.
         */
        TRANSPARENT,
        /**
         * Transparent, painted over with the app background.
         */
        OPAQUE
    }

    /**
     * The flags of the translucent navigation bar are also overridden without this patch,
     * see {@link #isNavigationBarBehindSystemButtons(boolean)}. They are then left to the account.
     * <p>
     * The glass navigation bar floats over the pages, so with the default style it uses the translucent
     * style, which lays the pages out behind the navigation bar. Otherwise, for an account without the
     * translucent navigation bar, the pages end above the navigation bar, and the room around the capsule
     * and behind the system navigation buttons is an empty band.
     */
    private static final NavigationBarStyle NAVIGATION_BAR_STYLE = !isPatchIncluded()
            ? NavigationBarStyle.DEFAULT
            : Settings.NAVIGATION_BAR_STYLE.get() == NavigationBarStyle.DEFAULT
                    && GlassStyle.isShown(Settings.NAVIGATION_BAR_GLASS) && !Settings.HIDE_NAVIGATION_BAR.get()
                    ? NavigationBarStyle.TRANSLUCENT
                    : Settings.NAVIGATION_BAR_STYLE.get();

    /**
     * The glass navigation bar floats over the pages, so the pages are laid out behind it also where it does not
     * cover the system navigation buttons, such as before Android 12, where the window is not drawn behind them,
     * or without the edge to edge top bar before Android 15. Otherwise, the room around the capsule is an empty band
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/4413">...</a>).
     * Only the pages are laid out behind it: the navigation bar still covers the system navigation buttons only
     * where the window is drawn behind them, see {@link #isNavigationBarBehindSystemButtons(boolean)}.
     */
    private static final boolean PAGES_BEHIND_GLASS_NAVIGATION_BAR = isPatchIncluded()
            && GlassStyle.isShown(Settings.NAVIGATION_BAR_GLASS) && !Settings.HIDE_NAVIGATION_BAR.get()
            && NAVIGATION_BAR_STYLE != NavigationBarStyle.OPAQUE;

    private static final boolean NARROW_NAVIGATION_BUTTONS = Settings.NARROW_NAVIGATION_BUTTONS.get();

    private static final boolean DISABLE_AUTO_HIDE_NAVIGATION_BAR = Settings.DISABLE_AUTO_HIDE_NAVIGATION_BAR.get();

    private static final boolean HIDE_NAVIGATION_BAR = Settings.HIDE_NAVIGATION_BAR.get();

    private static final boolean HIDE_SHORTS_NAVIGATION_BAR = Settings.HIDE_SHORTS_NAVIGATION_BAR.get();

    /**
     * The view the Shorts player is in, inside the layout of the Shorts player fragment.
     */
    private static final int shortsPlayerContainerId =
            ResourceUtils.getIdentifier(ResourceType.ID, "fragment_container_view");

    private static final int bottomBarContainerId =
            ResourceUtils.getIdentifier(ResourceType.ID, "bottom_bar_container");

    /**
     * If the room below the Shorts player is set by {@link #setShortsPlayerBottomInset(View)}.
     * The system navigation buttons are read from the window insets, available from Android 11.
     */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.R)
    private static final boolean SETS_SHORTS_PLAYER_BOTTOM_ROOM = HIDE_SHORTS_NAVIGATION_BAR
            && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;

    private static final boolean HIDE_NAVIGATION_NEW_CONTENT_DOT = Settings.HIDE_NAVIGATION_NEW_CONTENT_DOT.get();

    private static final int newContentDotId = HIDE_NAVIGATION_NEW_CONTENT_DOT
            ? ResourceUtils.getIdentifier(ResourceType.ID, "new_content_dot")
            : 0;

    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;
    }

    private static final boolean ACCOUNT_PICTURE_AS_LIBRARY =
            Settings.YOU_TAB_ICON.get() == YouTabIcon.LIBRARY;

    private static final boolean HIDE_ACCOUNT_PICTURE =
            Settings.YOU_TAB_ICON.get() != YouTabIcon.ACCOUNT_PICTURE;

    private static final int accountPictureId = HIDE_ACCOUNT_PICTURE
            ? ResourceUtils.getIdIdentifier("pivot_bar_thumbnail")
            : 0;

    /**
     * Layout that holds the account picture and everything drawn around it, or the icon of other tabs.
     */
    private static final int accountPictureLayoutId = HIDE_ACCOUNT_PICTURE
            ? ResourceUtils.getIdIdentifier("thumbnail_layout")
            : 0;

    /**
     * Injection point.
     */
    public static String swapCreateWithNotificationButton(String osName) {
        return SpoofOSNamePatch.getOSName(SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON);
    }

    /**
     * Injection point.
     */
    public static void navigationTabCreated(NavigationBar.NavigationButton button, View tabView) {
        YouTubeGlassNavigationBar.navigationTabCreated(button, tabView);

        if (HIDE_ACCOUNT_PICTURE && button == NavigationBar.NavigationButton.LIBRARY) {
            hideAccountPicture(tabView);
        }

        if (MOVE_YOU_BUTTON_TO_TOOLBAR && button == NavigationBar.NavigationButton.LIBRARY) {
            YouToolbarButtonIcon.setYouTab(tabView);
        }

        if (button == NavigationBar.NavigationButton.NOTIFICATIONS) {
            notificationsTabCreated = true;
        }

        if (SHOW_SEARCH_BUTTON && button == NavigationBar.NavigationButton.SEARCH) {
            Utils.runOnMainThread(() -> tabView.setOnClickListener(openSearchBarOnClickListener));
            return;
        }

        if (SHOW_SETTINGS_BUTTON && button == NavigationBar.NavigationButton.SETTINGS) {
            settingsTabRef = new WeakReference<>(tabView);
            Utils.runOnMainThread(() -> {
                if (SETTINGS_BUTTON_TAP_OPENS_MORPHE) {
                    tabView.setOnClickListener(NavigationBarPatch::openMorpheSettings);
                    setTabLongPressAction(tabView, NavigationBarPatch::openYouTubeSettings);
                } else {
                    tabView.setOnClickListener(NavigationBarPatch::openYouTubeSettings);
                    setTabLongPressAction(tabView, NavigationBarPatch::openMorpheSettings);
                }
            });
            return;
        }

        if (YOU_BUTTON_ACCOUNT_SWITCHER && !MOVE_YOU_BUTTON_TO_TOOLBAR && button == NavigationBar.NavigationButton.LIBRARY) {
            youTabRef = new WeakReference<>(tabView);
            // The app sets its own long press listener on the button after the button is created.
            Utils.runOnMainThread(() -> setTabLongPressAction(tabView, NavigationBarPatch::openAccountSwitcher));
        }

        // The dot is a stub that is inflated when the tab has new content, and the app shows and
        // hides it again later. It is hidden right before every draw, so no frame shows it. The
        // theme patch keeps the color of the dot the same way.
        if (HIDE_NAVIGATION_NEW_CONTENT_DOT && newContentDotId != 0) {
            try {
                ViewTreeObserver.OnPreDrawListener hideDot = () -> {
                    View dot = tabView.findViewById(newContentDotId);
                    if (dot != null && !(dot instanceof ViewStub) && dot.getVisibility() == View.VISIBLE) {
                        dot.setVisibility(View.INVISIBLE);
                    }
                    return true;
                };

                // The app creates the tabs again whenever the navigation bar changes.
                WindowListeners.addWhileAttached(tabView,
                        observer -> observer.addOnPreDrawListener(hideDot),
                        observer -> observer.removeOnPreDrawListener(hideDot));
            } catch (Exception ex) {
                Logger.printException(() -> "navigationTabCreated new content dot failure", ex);
            }
        }

        if (Boolean.TRUE.equals(shouldHideMap.get(button))) {
            tabView.setVisibility(View.GONE);
        }
    }

    /**
     * Replaces the account picture of the 'You' tab with an icon.
     */
    private static void hideAccountPicture(View tabView) {
        try {
            // The tab has a regular icon if the user is logged out or is using incognito mode.
            if (tabView.findViewById(accountPictureId) == null) return;

            ViewGroup pictureLayout = tabView.findViewById(accountPictureLayoutId);

            // The app loads the picture later, and changes the visibility and the position of these
            // views when the tab is selected or the account changes. It never changes their alpha.
            for (int i = 0, count = pictureLayout.getChildCount(); i < count; i++) {
                pictureLayout.getChildAt(i).setAlpha(0);
            }

            TextView label = tabView.findViewById(YouTubeGlassNavigationBar.BUTTON_LABEL);
            if (ACCOUNT_PICTURE_AS_LIBRARY && label != null) {
                label.setText(ResourceUtils.getString("library"));
            }

            pictureLayout.addView(new AccountTabIcon(tabView.getContext(), label),
                    new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (Exception ex) {
            Logger.printException(() -> "hideAccountPicture failure", ex);
        }
    }

    /**
     * Icon shown instead of the account picture. It is filled while the tab is selected, and has the
     * color of the label, which the app changes with the theme and for the dark bar of the Shorts player.
     */
    @SuppressLint({"AppCompatCustomView", "ViewConstructor"})
    private static final class AccountTabIcon extends ImageView implements ViewTreeObserver.OnPreDrawListener {
        @Nullable
        private final TextView label;

        AccountTabIcon(Context context, @Nullable TextView label) {
            super(context);
            this.label = label;

            final int outlineId;
            final int filledId;
            if (ACCOUNT_PICTURE_AS_LIBRARY) {
                outlineId = ResourceUtils.getDrawableIdentifier("morphe_outline_video_library_24");
                filledId = ResourceUtils.getDrawableIdentifier("morphe_fill_video_library_24");
            } else {
                final int experimentalFilledId = ResourceUtils.getDrawableIdentifier(
                        "yt_fill_experimental_person_circle_vd_theme_24");
                // 20.26 has only the outlined icon of the newer pair.
                final boolean useExperimental = experimentalFilledId != 0;
                outlineId = ResourceUtils.getDrawableIdentifier(useExperimental
                        ? "yt_outline_experimental_person_circle_vd_theme_24"
                        : "yt_outline_person_circle_black_24");
                filledId = useExperimental
                        ? experimentalFilledId
                        : ResourceUtils.getDrawableIdentifier("yt_fill_person_circle_black_24");
            }

            // The app sets the selected state on the tab, which passes it on to its children.
            StateListDrawable icon = new StateListDrawable();
            icon.addState(new int[]{android.R.attr.state_selected}, context.getDrawable(filledId));
            icon.addState(new int[0], context.getDrawable(outlineId));
            setImageDrawable(icon);
            setScaleType(ScaleType.CENTER);
            setImageTintList(label == null
                    ? ColorStateList.valueOf(ThemeUtils.getAppForegroundColor())
                    : label.getTextColors());
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (label != null) getViewTreeObserver().addOnPreDrawListener(this);
        }

        @Override
        protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnPreDrawListener(this);
            super.onDetachedFromWindow();
        }

        @Override
        public boolean onPreDraw() {
            if (label != null && getImageTintList() != label.getTextColors()) {
                setImageTintList(label.getTextColors());
            }
            return true;
        }
    }

    /**
     * Injection point.
     */
    public static void hideNavigationButtonLabels(TextView navigationLabelsView) {
        Utils.hideViewUnderCondition(Settings.HIDE_NAVIGATION_BUTTON_LABELS, navigationLabelsView);
    }

    /**
     * Injection point.
     */
    public static boolean useAnimatedNavigationButtons(boolean original) {
        return Settings.NAVIGATION_BAR_ANIMATIONS.get();
    }

    /**
     * Injection point.
     * <p>
     * The glass navigation bar sets the width of the buttons itself, from their content and spacing.
     */
    public static boolean enableNarrowNavigationButton(boolean original) {
        return (NARROW_NAVIGATION_BUTTONS && !YouTubeGlassNavigationBar.isEnabled()) || original;
    }

    /**
     * Feed scroll behavior of the navigation bar of a page that does not set it, with which it is always shown.
     */
    private static final int FEED_SCROLL_KEEPS_NAVIGATION_BAR = 1;

    /**
     * Injection point.
     * <p>
     * The server sets for each feed page if the app hides the navigation bar while scrolling, and how
     * the app hides it depends on the account, so some accounts never get the bar hidden.
     * The app never hides it, and the bar is hidden while scrolling by {@link #onListScrolled(View, int)}.
     */
    @SuppressWarnings("SameReturnValue")
    public static int getFeedScrollNavigationBarBehavior() {
        return FEED_SCROLL_KEEPS_NAVIGATION_BAR;
    }

    /**
     * If the navigation bar is hidden while scrolling the pages.
     */
    private static final boolean HIDE_NAVIGATION_BAR_ON_SCROLL = !DISABLE_AUTO_HIDE_NAVIGATION_BAR && !HIDE_NAVIGATION_BAR;

    private static final long NAVIGATION_BAR_SCROLL_ANIMATION_MILLISECONDS = 250;

    /**
     * Bottom bar container, which holds the navigation bar of any layout the app uses.
     */
    private static WeakReference<View> bottomBarContainerRef = new WeakReference<>(null);

    /**
     * Distance the lists scrolled in the same direction since the last change, accessed only on the main thread.
     */
    private static int listScrollDistance;

    /**
     * Distance in pixels a touch can move before it scrolls, or -1 if not yet read.
     */
    private static int listScrollTouchSlop = -1;

    /**
     * If the navigation bar is hidden by scrolling, accessed only on the main thread.
     */
    private static boolean navigationBarHiddenOnScroll;

    @Nullable
    private static ObjectAnimator navigationBarScrollAnimator;

    /**
     * List that hid the navigation bar.
     */
    private static WeakReference<View> hiddenOnScrollListRef = new WeakReference<>(null);

    private static boolean navigationBarScrollObserversAdded;

    /**
     * Container of the pages, whose bottom padding is the room the app leaves for the navigation bar
     * when the pages are not laid out behind it.
     */
    private static final int paneFragmentContainerId = HIDE_NAVIGATION_BAR_ON_SCROLL
            ? ResourceUtils.getIdentifier(ResourceType.ID, "pane_fragment_container")
            : 0;

    /**
     * Container of the pages whose room for the navigation bar was removed while the bar is hidden,
     * the room removed, and the padding it was left with.
     */
    private static WeakReference<View> pageRoomViewRef = new WeakReference<>(null);
    private static int pageRoomRemoved;
    private static int pageRoomPadding;

    /**
     * The heights the app keeps of the views at the bottom of the screen, with a method added during patching.
     */
    public interface BottomUiHeightsAccess {
        /**
         * Sets the height of a view at the bottom of the screen.
         */
        void patch_setBottomUiHeight(Enum<?> view, int height);
    }

    /**
     * Name of the navigation bar in the views at the bottom of the screen.
     */
    private static final String BOTTOM_UI_NAVIGATION_BAR = "PIVOT_BAR";

    /**
     * The navigation bar in the views at the bottom of the screen.
     */
    @Nullable
    private static Enum<?> bottomUiNavigationBar;

    /**
     * The heights the app set the height of the navigation bar in, as it keeps the heights in more than one place,
     * each with the last height the app set. Accessed only on the main thread.
     */
    private static final Map<BottomUiHeightsAccess, Integer> bottomUiNavigationBarHeights = new WeakHashMap<>();

    /**
     * Injection point.
     * <p>
     * The app places the miniplayer and other views above the height it keeps for the navigation bar,
     * which it sets to none only when it hides the bar itself. While the bar is hidden on scroll,
     * the height of the bar is none.
     *
     * @return The height of the view to set.
     */
    public static int getBottomUiHeight(BottomUiHeightsAccess heights, Enum<?> view, int height) {
        if (!HIDE_NAVIGATION_BAR_ON_SCROLL) return height;

        try {
            if (view != bottomUiNavigationBar) {
                if (!BOTTOM_UI_NAVIGATION_BAR.equals(view.name())) return height;
                bottomUiNavigationBar = view;
            }
            bottomUiNavigationBarHeights.put(heights, height);
            return navigationBarHiddenOnScroll ? 0 : height;
        } catch (Exception ex) {
            Logger.printException(() -> "getBottomUiHeight failure", ex);
        }

        return height;
    }

    /**
     * Injection point.
     * <p>
     * Called on the main thread when any list scrolls, before its scroll listeners.
     * The navigation bar is hidden when the list of a page scrolls down, and shown when it scrolls up.
     *
     * @param dy The vertical distance scrolled, more than zero when scrolling down.
     */
    public static void onListScrolled(View list, int dy) {
        if (!HIDE_NAVIGATION_BAR_ON_SCROLL || dy == 0) return;

        try {
            if ((dy > 0) != (listScrollDistance > 0)) {
                listScrollDistance = 0;
            }
            listScrollDistance += dy;
            if (listScrollTouchSlop < 0) {
                listScrollTouchSlop = ViewConfiguration.get(list.getContext()).getScaledTouchSlop();
            }
            if (Math.abs(listScrollDistance) < listScrollTouchSlop) return;

            final boolean hide = listScrollDistance > 0;
            listScrollDistance = 0;
            if (hide == navigationBarHiddenOnScroll) return;

            View container = bottomBarContainerRef.get();
            if (container == null || (hide && !canHideNavigationBarOnScroll(list, container))) return;

            if (!navigationBarScrollObserversAdded) {
                navigationBarScrollObserversAdded = true;
                // Opening the player, the Shorts, or another tab shows the navigation bar again.
                // The feed videos that play while scrolling, and the miniplayer, do not.
                PlayerType.getOnChange().addObserver(type -> {
                    if (!type.isNoneHiddenOrMinimized() && type != PlayerType.INLINE_MINIMAL) {
                        Utils.runOnMainThreadNowOrLater(NavigationBarPatch::showNavigationBarHiddenOnScroll);
                    }
                });
                ShortsPlayerState.getOnChange().addObserver(open ->
                        Utils.runOnMainThreadNowOrLater(NavigationBarPatch::showNavigationBarHiddenOnScroll));
                NavigationBar.addOnNavigationButtonChangedListener(button ->
                        Utils.runOnMainThreadNowOrLater(NavigationBarPatch::showNavigationBarHiddenOnScroll));
            }
            animateNavigationBarOnScroll(container, list, hide);
        } catch (Exception ex) {
            Logger.printException(() -> "onListScrolled failure", ex);
        }
    }

    /**
     * Only the lists of the pages behind or above the navigation bar hide it, also while the miniplayer is shown,
     * not the lists of the player, the Shorts or other windows, and not the navigation rail along the side.
     */
    private static boolean canHideNavigationBarOnScroll(View list, View container) {
        PlayerType playerType = PlayerType.getCurrent();
        if ((!playerType.isNoneHiddenOrMinimized() && playerType != PlayerType.INLINE_MINIMAL) || ShortsPlayerState.isOpen()) {
            return false;
        }
        if (!container.isShown() || !list.isShown() || list.getRootView() != container.getRootView()
                || container.getWidth() < container.getHeight()) {
            return false;
        }

        int[] location = new int[2];
        list.getLocationOnScreen(location);
        final int listBottom = location[1] + list.getHeight();
        container.getLocationOnScreen(location);
        return listBottom >= location[1];
    }

    /**
     * The navigation bar slides out of the screen, and is then removed from the layout, as the app does
     * when it hides the bar. It is added back before it slides in.
     * The page fills the room of the bar while the bar slides over it, so the room is removed before the bar
     * slides out, and added back after the bar has slid in. Otherwise, the empty room shows behind the sliding bar.
     */
    private static void animateNavigationBarOnScroll(View container, View list, boolean hide) {
        navigationBarHiddenOnScroll = hide;
        ObjectAnimator running = navigationBarScrollAnimator;
        if (running != null) {
            running.cancel();
        }
        setBottomUiNavigationBarHeight();

        if (hide) {
            removePageRoom(list, container);
            hiddenOnScrollListRef = new WeakReference<>(list);
        } else {
            if (container.getVisibility() == View.GONE) {
                container.setTranslationY(container.getHeight());
            }
            container.setVisibility(View.VISIBLE);
        }
        ObjectAnimator animator = ObjectAnimator.ofFloat(container, View.TRANSLATION_Y,
                hide ? container.getHeight() : 0);
        animator.setDuration(NAVIGATION_BAR_SCROLL_ANIMATION_MILLISECONDS);
        animator.addUpdateListener(animation -> drawNavigationBarBlurAgain());
        animator.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;

            @Override
            public void onAnimationCancel(Animator animation) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (cancelled) return;
                if (hide) {
                    container.setVisibility(View.GONE);
                } else {
                    restorePageRoom();
                }
            }
        });
        navigationBarScrollAnimator = animator;
        animator.start();
    }

    /**
     * Shows at once the navigation bar hidden by scrolling. Called on the main thread.
     */
    private static void showNavigationBarHiddenOnScroll() {
        if (!navigationBarHiddenOnScroll) return;

        try {
            navigationBarHiddenOnScroll = false;
            listScrollDistance = 0;
            ObjectAnimator running = navigationBarScrollAnimator;
            if (running != null) {
                running.cancel();
            }
            restorePageRoom();
            setBottomUiNavigationBarHeight();
            View container = bottomBarContainerRef.get();
            if (container != null) {
                container.setTranslationY(0);
                container.setVisibility(View.VISIBLE);
            }
            drawNavigationBarBlurAgain();
        } catch (Exception ex) {
            Logger.printException(() -> "showNavigationBarHiddenOnScroll failure", ex);
        }
    }

    /**
     * Raised each time the blur of the bar is to be recorded again, see {@link #useRecordedNavigationBarBlur(Drawable, boolean)}.
     */
    private static int navigationBarBlurRequest;

    /**
     * The {@link #navigationBarBlurRequest} each blurred background of the bar was last drawn for. Main thread only.
     */
    private static final Map<Drawable, Integer> navigationBarBlurDrawnRequests = new WeakHashMap<>();

    /**
     * Injection point. 21.45+.
     * <p>
     * Depending on the account, the blurred background of the bar draws again the copy it recorded until the size
     * of the view behind the bar or the place of the bar in the layout changes. The copy is also recorded again
     * when it was asked for since the background was last drawn ({@link #drawNavigationBarBlurAgain()}).
     *
     * @param blur     The blurred background of the bar.
     * @param recorded If the background has a recorded copy it would draw again.
     * @return If the recorded copy is drawn again.
     */
    public static boolean useRecordedNavigationBarBlur(Drawable blur, boolean recorded) {
        Integer drawnRequest = navigationBarBlurDrawnRequests.put(blur, navigationBarBlurRequest);
        return recorded && drawnRequest != null && drawnRequest == navigationBarBlurRequest;
    }

    /**
     * Draws again the blur of the bar, a copy moved back by the slide ({@link #drawNavigationBarBlurSource(View, Canvas)}),
     * which a slide alone does not draw again. Depending on the account, the app keeps the copy it recorded
     * until the size of the page changes, so the copy is recorded again ({@link #useRecordedNavigationBarBlur(Drawable, boolean)}).
     * Otherwise, the copy recorded while the bar slid in, moved back by the slide, stays once the bar is in place,
     * and the blur shows the page below the bar, which is empty.
     * On Android 12 and 13 the same goes for the views copied into the blur ({@link BlurSourceWatcher}).
     */
    private static void drawNavigationBarBlurAgain() {
        View navigationBar = blurNavigationBarRef.get();
        if (navigationBar == null) return;

        navigationBarBlurRequest++;
        navigationBar.invalidate();
    }

    /**
     * Sets again the height of the navigation bar the app last set, which is none while the bar is hidden on scroll.
     */
    private static void setBottomUiNavigationBarHeight() {
        Enum<?> view = bottomUiNavigationBar;
        if (view == null) return;

        for (Map.Entry<BottomUiHeightsAccess, Integer> entry : new ArrayList<>(bottomUiNavigationBarHeights.entrySet())) {
            BottomUiHeightsAccess heights = entry.getKey();
            if (heights != null) {
                heights.patch_setBottomUiHeight(view, entry.getValue());
            }
        }
    }

    /**
     * The pages that are not laid out behind the navigation bar keep the room for it below them,
     * which the app removes only when it hides the bar itself. The room of the bar is removed from the
     * container of the pages of the scrolled list, so the page fills the room the bar leaves while it slides out.
     */
    private static void removePageRoom(View list, View container) {
        // The room is still removed if the bar was hidden again before it had slid in.
        if (pageRoomViewRef.get() != null) return;

        for (View view = list; view != null; view = ViewParents.parentOf(view)) {
            if (view.getId() != paneFragmentContainerId) continue;

            final int padding = view.getPaddingBottom();
            final int removed = Math.min(padding, container.getHeight());
            if (removed > 0) {
                pageRoomViewRef = new WeakReference<>(view);
                pageRoomRemoved = removed;
                pageRoomPadding = padding - removed;
                view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(), pageRoomPadding);
            }
            return;
        }
    }

    /**
     * The room of the navigation bar is added back, unless the app set another room meanwhile.
     */
    private static void restorePageRoom() {
        View view = pageRoomViewRef.get();
        pageRoomViewRef = new WeakReference<>(null);
        if (view != null && view.getPaddingBottom() == pageRoomPadding) {
            view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(),
                    pageRoomPadding + pageRoomRemoved);
        }
    }

    /**
     * Injection point.
     * <p>
     * Before 21.20 this flag also hides the navigation bar while scrolling, whatever the page sets,
     * so it is turned off and only {@link #getFeedScrollNavigationBarBehavior()} decides.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean useAutoHideNavigationBarFlag(boolean original) {
        return false;
    }

    /**
     * Injection point.
     */
    public static void hideNavigationBar(View view) {
        // The navigation bar of a recreated activity is shown.
        if (bottomBarContainerRef.get() != view) {
            showNavigationBarHiddenOnScroll();
            if (HIDE_NAVIGATION_BAR_ON_SCROLL) {
                // Opening or closing a page shows the navigation bar again, as the app does, because
                // the page shown next can be at its top, where it cannot scroll up.
                // Closing a page does not lay out the pages again.
                view.getViewTreeObserver().addOnPreDrawListener(() -> {
                    if (!navigationBarHiddenOnScroll) return true;
                    View list = hiddenOnScrollListRef.get();
                    if (list == null || !list.isShown()) {
                        showNavigationBarHiddenOnScroll();
                    }
                    return true;
                });
            }
        }
        bottomBarContainerRef = new WeakReference<>(view);
        Utils.hideViewUnderCondition(HIDE_NAVIGATION_BAR, view);
    }

    /**
     * Value of the navigation bar covering the system navigation buttons flag first read by the app,
     * or null if not read yet.
     */
    @Nullable
    private static volatile Boolean accountCoversSystemButtons;

    /**
     * Value of the feed behind the navigation bar flag first read by the app, or null if not read yet.
     */
    @Nullable
    private static volatile Boolean accountFeedBehindNavigationBar;

    /**
     * Value of the blurred, translucent background flag first read by the app with
     * {@link NavigationBarStyle#DEFAULT}, or null if not read yet.
     */
    @Nullable
    private static volatile Boolean accountTranslucentBackground;

    /**
     * Value of the translucent navigation bar style flag first read by the app with
     * {@link NavigationBarStyle#DEFAULT}, or null if not read yet.
     */
    @Nullable
    private static volatile Boolean accountTranslucentStyle;

    /**
     * The translucent navigation bar comes from feature flags that not every account gets, so they
     * are turned on to make the bar look the same on every account. With the navigation bar covering
     * the system navigation buttons and the feed laid out behind it, the navigation bar and the pages
     * make room for the system navigation buttons, which is only right when the window is drawn behind
     * them. That comes from the edge to edge top bar feature flag, so without it the room is added twice:
     * the navigation bar is raised and an empty bar is left at the bottom
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/3825">...</a>), or the pages and
     * the Shorts player end the height of the navigation bar above it
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/4159">...</a>,
     * <a href="https://github.com/MorpheApp/morphe-patches/issues/4173">...</a>).
     * <p>
     * The app draws the window behind the system navigation buttons only on Android 12 and later,
     * so on older versions the flags are always turned off, or the room is added twice
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/3864">...</a>).
     * <p>
     * Android 15 and later always draw the window of the app behind the system navigation buttons,
     * as the app targets Android 15 or later, so there the flags do not need the edge to edge top bar.
     * The Hide status bar patch turns that flag off, and the pages then ended above the navigation bar,
     * with an empty band behind the translucent navigation bar and the system navigation buttons.
     * <p>
     * With {@link NavigationBarStyle#DEFAULT} the flags are left to the account, but they are still
     * turned off if the window is not drawn behind the system navigation buttons.
     *
     * @param original The value the account first got, so all the classes that read the flag
     *                 use the same value even if the account value changes while the app starts,
     *                 the same as the edge to edge top bar flag.
     */
    private static boolean isNavigationBarBehindSystemButtons(boolean original) {
        try {
            // Some devices keep the window above the system navigation buttons also with the edge
            // to edge layout, as found at a previous app start by the Hide status bar patch.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || HideStatusBarPatch.isWindowAboveNavigationBar()) {
                return false;
            }

            final boolean windowBehindSystemButtons;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                windowBehindSystemButtons = true;
            } else {
                Boolean edgeToEdge = HideStatusBarPatch.isEdgeToEdgeTopBar();
                // Null if not known yet, or the Hide status bar patch is not included.
                // The edge to edge layout is then the one of the account, which the flags of the account follow.
                if (edgeToEdge == null) {
                    return original;
                }
                windowBehindSystemButtons = edgeToEdge;
            }

            return windowBehindSystemButtons && (original || NAVIGATION_BAR_STYLE != NavigationBarStyle.DEFAULT);
        } catch (Exception ex) {
            Logger.printException(() -> "isNavigationBarBehindSystemButtons failure", ex);
            return original;
        }
    }

    /**
     * Injection point.
     * <p>
     * The navigation bar covers the system navigation buttons, see
     * {@link #isNavigationBarBehindSystemButtons(boolean)}.
     */
    public static boolean useTranslucentNavigationBar(boolean original) {
        Boolean accountValue = accountCoversSystemButtons;
        final boolean firstRead = accountValue == null;
        if (firstRead) {
            accountValue = original;
            accountCoversSystemButtons = accountValue;
        }

        final boolean translucent = isNavigationBarBehindSystemButtons(accountValue);
        if (firstRead) {
            Logger.printDebug(() -> "Navigation bar covers system buttons: " + translucent + " (account: " + original
                    + ", edge to edge: " + HideStatusBarPatch.isEdgeToEdgeTopBar()
                    + ", window above navigation bar: " + HideStatusBarPatch.isWindowAboveNavigationBar()
                    + ", style: " + NAVIGATION_BAR_STYLE + ")");
        }
        translucentNavigationBarForced = NAVIGATION_BAR_STYLE != NavigationBarStyle.DEFAULT && translucent;
        navigationBarCoversSystemButtons = translucent;
        return translucent;
    }

    /**
     * If the app was last told the navigation bar covers the system navigation buttons,
     * with any navigation bar style.
     */
    private static volatile boolean navigationBarCoversSystemButtons;

    static boolean isNavigationBarCoveringSystemButtons() {
        return navigationBarCoversSystemButtons;
    }

    /**
     * Injection point.
     * <p>
     * The feed is laid out behind the navigation bar. It follows the navigation bar covering
     * the system navigation buttons: some pages add the navigation bar height below their content
     * when the navigation bar covers the system navigation buttons, as they are expected to be
     * laid out behind it, and the list padding for the navigation bar is only set with the edge
     * to edge layout. See {@link #isNavigationBarBehindSystemButtons(boolean)}.
     * The pages are always laid out behind the glass navigation bar, see {@link #PAGES_BEHIND_GLASS_NAVIGATION_BAR}.
     */
    public static boolean useFeedBehindNavigationBar(boolean original) {
        Boolean accountValue = accountFeedBehindNavigationBar;
        final boolean firstRead = accountValue == null;
        if (firstRead) {
            accountValue = original;
            accountFeedBehindNavigationBar = accountValue;
        }

        final boolean feedBehind = PAGES_BEHIND_GLASS_NAVIGATION_BAR
                || (isNavigationBarBehindSystemButtons(accountValue) && canPagesBeBehindDefaultNavigationBar());
        if (firstRead) {
            Logger.printDebug(() -> "Feed behind navigation bar: " + feedBehind + " (account: " + original
                    + ", translucent background: " + accountTranslucentBackground
                    + ", translucent style: " + accountTranslucentStyle + ")");
        }
        return feedBehind;
    }

    /**
     * The pages are laid out behind the navigation bar only if the bar tells them they can be seen
     * through it: from Android 12 with its blurred background, otherwise with the translucent style.
     * With the feed behind the navigation bar flag, the lists get the navigation bar height as bottom
     * padding, so without them the pages end above the navigation bar and the padding is an empty band
     * above it (<a href="https://github.com/MorpheApp/morphe-patches/issues/4797">...</a>).
     * The account can get the feed behind flag without them, such as with the feature flags
     * of an older app version (Spoof app version).
     * The other navigation bar styles turn on the background or the style themselves.
     *
     * @return False only if the account got neither the blurred background nor the translucent style.
     */
    private static boolean canPagesBeBehindDefaultNavigationBar() {
        return NAVIGATION_BAR_STYLE != NavigationBarStyle.DEFAULT
                || accountTranslucentBackground != Boolean.FALSE
                || accountTranslucentStyle != Boolean.FALSE;
    }

    /**
     * If {@link #useTranslucentNavigationBar(boolean)} turned the translucent navigation bar on.
     * The fixes for what its feature flags break are only needed then, and stay off if the flags
     * are no longer turned on by this patch.
     */
    private static volatile boolean translucentNavigationBarForced;

    /**
     * Injection point.
     */
    public static boolean isTranslucentNavigationBarForced() {
        return translucentNavigationBarForced;
    }

    /**
     * Injection point.
     * <p>
     * With the navigation bar covering the system navigation buttons, the room below the bar fixed
     * at the bottom of some pages, such as the reply bar of the comment replies, already holds
     * the system navigation buttons. The flag adds the navigation bar height to it as well, so an
     * empty band is left between the two bars (<a href="https://github.com/MorpheApp/morphe-patches/issues/2300">...</a>).
     */
    public static boolean useFixedBottomBarRoom(boolean original) {
        if (original && translucentNavigationBarForced) {
            Logger.printVerbose(() -> "useFixedBottomBarRoom turned off");
            return false;
        }
        return original;
    }

    /**
     * The container of the scroll to bottom button of the live chat.
     */
    private static final int liveChatScrollButtonContainerId = NAVIGATION_BAR_STYLE != NavigationBarStyle.DEFAULT
            ? ResourceUtils.getIdentifier(ResourceType.ID, "more_comments_icon_container")
            : 0;

    /**
     * Injection point.
     * <p>
     * The live chat hides its scroll to bottom button by moving it below its container, where the bottom
     * of the chat cuts it off. With the navigation bar covering the system navigation buttons, the chat
     * keeps the room for the system navigation buttons below the container, so half of the hidden button
     * is still shown there (<a href="https://github.com/MorpheApp/morphe-patches/issues/5100">...</a>).
     * The container cuts the button off at its own bounds instead.
     */
    public static void clipLiveChatScrollButton(@Nullable View button) {
        try {
            if (translucentNavigationBarForced && button != null
                    && button.getParent() instanceof View container
                    && container.getId() == liveChatScrollButtonContainerId) {
                container.setOutlineProvider(ViewOutlineProvider.BOUNDS);
                container.setClipToOutline(true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "clipLiveChatScrollButton failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * The blurred, translucent background of the navigation bar only changes how the bar looks,
     * not the room left for the system navigation buttons, so it is turned on from Android 12 also
     * when the window is not drawn edge to edge. With {@link NavigationBarStyle#OPAQUE}, it follows
     * {@link #isNavigationBarBehindSystemButtons(boolean)} instead. With {@link NavigationBarStyle#DEFAULT}
     * it is left to the account.
     */
    public static boolean useTranslucentNavigationBarBackground(boolean original) {
        if (NAVIGATION_BAR_STYLE == NavigationBarStyle.DEFAULT) {
            // The value first read is kept, as for the other flags of the navigation bar,
            // so the pages are laid out the same way if the account value changes while the app runs.
            Boolean accountValue = accountTranslucentBackground;
            if (accountValue == null) {
                accountValue = original;
                accountTranslucentBackground = accountValue;
                Logger.printDebug(() -> "Navigation bar translucent background (account): " + original);
            }
            return accountValue;
        }

        final boolean translucent;
        if (NAVIGATION_BAR_STYLE != NavigationBarStyle.OPAQUE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            translucent = true;
        } else {
            // Before Android 12, the pages are laid out behind the navigation bar only with its translucent background.
            translucent = PAGES_BEHIND_GLASS_NAVIGATION_BAR || isNavigationBarBehindSystemButtons(original);
        }

        translucentNavigationBarBackgroundForced = translucent;
        if (translucent != original) {
            Logger.printVerbose(() -> "useTranslucentNavigationBarBackground: " + translucent + " (app: " + original + ")");
        }
        return translucent;
    }

    /**
     * Injection point.
     * <p>
     * Before Android 12, the navigation bar tells the pages that they can be seen through it, so they are
     * laid out behind it, only with this flag and its translucent background, see
     * {@link #PAGES_BEHIND_GLASS_NAVIGATION_BAR}. From Android 12 its blurred background tells it instead,
     * and this flag would replace the blurred background with a translucent color, so it is left to the account.
     */
    public static boolean useTranslucentNavigationBarStyle(boolean original) {
        if (NAVIGATION_BAR_STYLE == NavigationBarStyle.DEFAULT) {
            // The value first read is kept, see useTranslucentNavigationBarBackground.
            Boolean accountValue = accountTranslucentStyle;
            if (accountValue == null) {
                accountValue = original;
                accountTranslucentStyle = accountValue;
                Logger.printDebug(() -> "Navigation bar translucent style (account): " + original);
            }
            return accountValue;
        }
        if (!original && PAGES_BEHIND_GLASS_NAVIGATION_BAR && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Logger.printVerbose(() -> "useTranslucentNavigationBarStyle turned on");
            return true;
        }
        return original;
    }

    /**
     * If {@link #useTranslucentNavigationBarBackground(boolean)} turned the translucent background
     * of the navigation bar on. The fixes for what the blur and the feed behind the navigation bar
     * break are only needed then.
     */
    private static volatile boolean translucentNavigationBarBackgroundForced;

    /**
     * Injection point.
     */
    public static boolean isTranslucentNavigationBarBackgroundForced() {
        return translucentNavigationBarBackgroundForced;
    }

    /**
     * The room for the navigation bar the app gave each pane on the side of a two pane page.
     */
    private static final Map<View, Integer> sidePaneRooms = new WeakHashMap<>();

    /**
     * Injection point.
     * <p>
     * On a page with two panes, such as the subscriptions on a tablet, the pane on the side is given
     * the room for the navigation bar as bottom padding, so its list ends above the bar, and the room
     * beside the bar is left empty (<a href="https://github.com/MorpheApp/morphe-patches/issues/5911">...</a>).
     * With the pages laid out behind the navigation bar, the room is given to the list instead,
     * which draws into its padding, as the feed beside it. The list is created later, and the app
     * also sets the padding when the room changes, so the room is moved whenever the pane is laid out.
     *
     * @return The bottom padding of the pane.
     */
    public static int getSidePaneBottomPadding(@Nullable View pane, int room) {
        if (!translucentNavigationBarBackgroundForced || pane == null) {
            return room;
        }
        try {
            if (sidePaneRooms.put(pane, room) == null) {
                // A padding set while the pane is laid out is only used in the next layout, so it is set right after.
                pane.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                oldLeft, oldTop, oldRight, oldBottom) -> view.post(() -> {
                    try {
                        moveSidePaneRoom(view);
                    } catch (Exception ex) {
                        Logger.printException(() -> "moveSidePaneRoom failure", ex);
                    }
                }));
            }
            moveSidePaneRoom(pane);
            return 0;
        } catch (Exception ex) {
            Logger.printException(() -> "getSidePaneBottomPadding failure", ex);
            return room;
        }
    }

    private static void moveSidePaneRoom(View pane) {
        // The app also sets the padding of the pane when the room changes.
        final int padding = pane.getPaddingBottom();
        if (padding != 0) {
            sidePaneRooms.put(pane, padding);
            pane.setPadding(pane.getPaddingLeft(), pane.getPaddingTop(), pane.getPaddingRight(), 0);
        }

        Integer room = sidePaneRooms.get(pane);
        if (room != null && ViewTree.find(pane, view -> view instanceof RecyclerView) instanceof RecyclerView list
                && list.getPaddingBottom() != room) {
            list.setClipToPadding(false);
            list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(), room);
        }
    }

    /**
     * The blurred background of the navigation bar draws a copy of the watch layout. Android 12 and 13
     * crash if the player surface is drawn there too, as the two positions of the surface are sent to it
     * from two threads at the same time while the player moves
     * (<a href="https://github.com/MorpheApp/morphe-patches/pull/3684#issuecomment-6322984709">...</a>),
     * so the copy is drawn without the surface ({@link #drawNavigationBarBlurSource(View, Canvas)}).
     */
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    private static final boolean BLUR_WITHOUT_SURFACES = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            && Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE;

    /**
     * The navigation bar, which draws the blur again while it slides on scroll,
     * and on Android 12 and 13 when the copied views change.
     */
    private static WeakReference<View> blurNavigationBarRef = new WeakReference<>(null);

    /**
     * The view the blur is a copy of. Android 12 and 13 only.
     */
    private static WeakReference<View> blurSourceRef = new WeakReference<>(null);

    /**
     * Injection point.
     * <p>
     * With {@link NavigationBarStyle#TRANSPARENT} and {@link NavigationBarStyle#OPAQUE} the copy of the
     * watch layout is not drawn, so the bar keeps its translucent color, without the blur. On Android 12
     * and 13 it is also left out while the player slides or covers the bar, where it can still crash the app,
     * and while another backdrop is recording the window so the blur node of the bar is not recorded empty.
     *
     * @param hardwareAccelerated If the canvas is hardware accelerated, which the blur is drawn for.
     */
    public static boolean useNavigationBarBlur(boolean hardwareAccelerated) {
        return hardwareAccelerated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && !(translucentNavigationBarBackgroundForced
                && (NAVIGATION_BAR_STYLE == NavigationBarStyle.TRANSPARENT
                || NAVIGATION_BAR_STYLE == NavigationBarStyle.OPAQUE))
                && !(BLUR_WITHOUT_SURFACES && (isPlayerMovingOrCoveringBar() || GlassBackdrop.isRecording()));
    }

    private static boolean isPlayerMovingOrCoveringBar() {
        PlayerType type = PlayerType.getCurrent();
        return !type.isNoneHiddenOrMinimized() && type != PlayerType.INLINE_MINIMAL;
    }

    /**
     * Injection point.
     * <p>
     * Draws the watch layout into the blurred background of the navigation bar. On Android 12 and 13
     * it is drawn without the videos ({@link GlassBackdrop#drawWithoutSurfaceViews(Canvas, View)}).
     * The views around the player are then copied instead of referenced, so the bar is drawn again
     * when they change ({@link BlurSourceWatcher}).
     */
    public static void drawNavigationBarBlurSource(View source, Canvas canvas) {
        // The app places the copy for the laid out bar, so while the bar slides on scroll the copy is
        // moved back by the slide. Otherwise, the player surface drawn in the copy is moved with the bar.
        View container = bottomBarContainerRef.get();
        final float slide = container == null ? 0 : container.getTranslationY();
        final int saveCount = canvas.save();
        canvas.translate(0, -slide);

        try {
            if (!BLUR_WITHOUT_SURFACES) {
                source.draw(canvas);
                return;
            }

            // The watch layout holds glass views that draw a blurred copy of the page.
            // Inside such a copy, the blur of the bar is left out.
            if (GlassBackdrop.isRecording()) return;

            if (blurSourceRef.get() != source) {
                blurSourceRef = new WeakReference<>(source);
                source.getViewTreeObserver().addOnPreDrawListener(new BlurSourceWatcher(source));
            }
            GlassBackdrop.drawWithoutSurfaceViews(canvas, source);
        } catch (Exception ex) {
            Logger.printException(() -> "drawNavigationBarBlurSource failure", ex);
        } finally {
            canvas.restoreToCount(saveCount);
        }
    }

    /**
     * Draws the navigation bar again when the views copied into its blur change, or when the blur
     * was left out while the player moved. Android 12 and 13 only.
     */
    @RequiresApi(Build.VERSION_CODES.S)
    private static final class BlurSourceWatcher implements ViewTreeObserver.OnPreDrawListener {
        private final WeakReference<View> sourceRef;
        private boolean blurDrawn;
        private int drawnStateHash;

        BlurSourceWatcher(View source) {
            sourceRef = new WeakReference<>(source);
        }

        @Override
        public boolean onPreDraw() {
            try {
                View source = sourceRef.get();
                if (source == null) return true;
                if (blurSourceRef.get() != source) {
                    source.getViewTreeObserver().removeOnPreDrawListener(this);
                    return true;
                }

                View navigationBar = blurNavigationBarRef.get();
                if (navigationBar == null || !navigationBar.isShown() || isPlayerMovingOrCoveringBar()) {
                    blurDrawn = false;
                    return true;
                }

                final int hash = GlassBackdrop.copiedStateHash(source);
                if (!blurDrawn || hash != drawnStateHash) {
                    blurDrawn = true;
                    drawnStateHash = hash;
                    // Invalidating the bar alone draws again the old copy the app may keep.
                    drawNavigationBarBlurAgain();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "BlurSourceWatcher onPreDraw failure", ex);
            }
            return true;
        }
    }

    public static int getKeyboardMargin(int original) {
        return FixPagePaddingPatch.getKeyboardMargin(original);
    }

    static boolean isKeyboardMarginRemoved() {
        return FixPagePaddingPatch.isKeyboardMarginRemoved();
    }
    /**
     * Injection point.
     * <p>
     * When the navigation bar covers the system navigation buttons, the bottom window inset is
     * added to its height and bottom padding. With the keyboard open, that inset also holds
     * the keyboard, so the bar grows as tall as the keyboard and covers the page
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/3909">...</a>). The page above then ends
     * the height of the system bars below the top of the keyboard, so only that much room is left.
     * Only with the feature flags turned on by {@link #useTranslucentNavigationBar(boolean)}.
     */
    public static int getNavigationBarBottomPadding(View navigationBar, int original) {
        int padding = original;
        try {
            if (translucentNavigationBarForced && original != 0
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                WindowInsets insets = navigationBar.getRootWindowInsets();
                if (insets != null && insets.isVisible(WindowInsets.Type.ime())) {
                    padding = Math.min(original, insets.getInsets(WindowInsets.Type.systemBars()).bottom);
                }
            }

            padding = setSlimStatusBarRoom(navigationBar, padding);
            padding = YouTubeGlassNavigationBar.getFloatingRoom(navigationBar, padding);
            // The value is also stored as the room the bar adds to its height.
            YouTubeGlassNavigationBar.setAppRoom(padding);
        } catch (Exception ex) {
            Logger.printException(() -> "getNavigationBarBottomPadding failure", ex);
        }
        return padding;
    }

    /**
     * The bar shown below the navigation bar when the connection is lost or comes back
     * ("No connection", "Back online"), and in incognito mode.
     */
    static final int SLIM_STATUS_BAR = ResourceUtils.getIdentifier(
            ResourceType.ID, "slim_status_bar");

    static final int PIVOT_BAR = ResourceUtils.getIdentifier(
            ResourceType.ID, "pivot_bar");

    /**
     * The navigation bar, with a method added during patching.
     */
    public interface PivotBarAccess {
        /**
         * Sets the room the navigation bar leaves below itself for the system navigation buttons,
         * which is added to its height.
         */
        void patch_setSystemButtonsRoom(int room);

        /**
         * @return The room the navigation bar leaves below itself for the system navigation buttons,
         *         which is added to its height.
         */
        int patch_getSystemButtonsRoom();
    }

    /**
     * If the slim status bar is shown below the navigation bar.
     */
    private static volatile boolean slimStatusBarShown;

    /**
     * The room for the system navigation buttons the app last gave the navigation bar.
     */
    private static volatile int systemButtonsRoom;

    /**
     * When the navigation bar covers the system navigation buttons, the slim status bar is laid out
     * below it, behind the buttons, which cover it. While the slim status bar is shown, the room for
     * the buttons is left below the slim status bar instead of below the navigation bar.
     * Only with the feature flags turned on by {@link #useTranslucentNavigationBar(boolean)}.
     *
     * @return The room the navigation bar leaves for the system navigation buttons.
     */
    private static int setSlimStatusBarRoom(View navigationBar, int room) {
        if (!translucentNavigationBarForced || !(navigationBar instanceof PivotBarAccess)) {
            return room;
        }

        systemButtonsRoom = room;
        View slimStatusBar = navigationBar.getParent() instanceof ViewGroup container
                ? container.findViewById(SLIM_STATUS_BAR)
                : null;
        final boolean moveRoom = slimStatusBarShown && slimStatusBar != null && room > 0;
        if (slimStatusBar != null) {
            // The top padding is the padding of the slim status bar itself.
            final int bottomPadding = slimStatusBar.getPaddingTop() + (moveRoom ? room : 0);
            if (slimStatusBar.getPaddingBottom() != bottomPadding) {
                slimStatusBar.setPadding(slimStatusBar.getPaddingLeft(), slimStatusBar.getPaddingTop(),
                        slimStatusBar.getPaddingRight(), bottomPadding);
            }
        }
        return moveRoom ? 0 : room;
    }

    /**
     * Injection point.
     * <p>
     * The window insets are not sent again when the slim status bar is shown or hidden,
     * so the room for the system navigation buttons is moved whenever that happens.
     *
     * @param bottomBarContainer The container of the navigation bar and the slim status bar.
     */
    public static void watchSlimStatusBar(View bottomBarContainer) {
        if (SLIM_STATUS_BAR == 0 || PIVOT_BAR == 0) return;

        try {
            bottomBarContainer.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                          oldLeft, oldTop, oldRight, oldBottom) -> {
                try {
                    View slimStatusBar = view.findViewById(SLIM_STATUS_BAR);
                    final boolean shown = slimStatusBar != null && slimStatusBar.getVisibility() == View.VISIBLE;

                    // The capsule of the glass navigation bar follows the slim status bar, see GlassDrawable.draw(),
                    // which moves without changing the navigation bar.
                    View navigationBar = view.findViewById(PIVOT_BAR);
                    if (YouTubeGlassNavigationBar.isEnabled() && navigationBar != null) {
                        navigationBar.invalidate();
                    }

                    if (shown == slimStatusBarShown) return;
                    slimStatusBarShown = shown;

                    if (translucentNavigationBarForced && navigationBar instanceof PivotBarAccess access) {
                        final int room = systemButtonsRoom;
                        view.post(() -> {
                            final int slimStatusBarRoom = setSlimStatusBarRoom(navigationBar, room);
                            // Without room for the system navigation buttons, such as with the gesture handle
                            // hidden, no room is moved. The room the app gives the bar is then kept as it is,
                            // or the floating room of the glass navigation bar would be taken as room the app
                            // added to the height, and the bar would lose it for as long as the app runs
                            // (https://github.com/MorpheApp/morphe-patches/issues/4907).
                            if (room <= 0) return;

                            final int navigationBarRoom = YouTubeGlassNavigationBar.getFloatingRoom(
                                    navigationBar, slimStatusBarRoom);
                            access.patch_setSystemButtonsRoom(navigationBarRoom);
                            YouTubeGlassNavigationBar.setAppRoom(navigationBarRoom);
                            navigationBar.setPadding(navigationBar.getPaddingLeft(), navigationBar.getPaddingTop(),
                                    navigationBar.getPaddingRight(), navigationBarRoom);
                        });
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "watchSlimStatusBar layout failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "watchSlimStatusBar failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * With the translucent navigation bar turned on, the window is drawn behind the system
     * navigation buttons, the navigation bar makes room for them, and the pages end above
     * the navigation bar. With the navigation bar hidden in the Shorts player, nothing makes that
     * room, so the Shorts player is drawn behind the system navigation buttons
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/3908">...</a>). The Shorts player then makes
     * the room itself.
     * <p>
     * The room the Shorts player reserves for the navigation bar depends on how it's opened,
     * so with the navigation bar hidden that room is left out ({@link #getShortsPlayerBottomRoom(int)}),
     * and the Shorts player always ends a slight room above the system navigation buttons,
     * or the seekbar thumb at the bottom of the Shorts player overlaps them.
     * <p>
     * The layout of the Shorts player can end above the system navigation buttons, while the room the Shorts
     * player reserves below itself is the height of a navigation bar that covers them. The room for the buttons
     * is then added twice, see {@link #fixShortsPlayerBottomMargin(View, View, int[])}.
     *
     * @param shortsFragmentLayout The layout of the Shorts player fragment.
     */
    public static void setShortsPlayerBottomInset(View shortsFragmentLayout) {
        try {
            // The bottom margin last set, and the margin of the app it replaced.
            final int[] fixedMargin = {-1, 0};
            shortsFragmentLayout.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                            oldLeft, oldTop, oldRight, oldBottom) -> {
                try {
                    View shortsPlayerContainer = view.findViewById(shortsPlayerContainerId);
                    if (shortsPlayerContainer == null) return;

                    fixShortsPlayerBottomMargin(view, shortsPlayerContainer, fixedMargin);

                    if (!SETS_SHORTS_PLAYER_BOTTOM_ROOM) return;

                    WindowInsets insets = view.getRootWindowInsets();
                    if (insets == null) return;

                    // The window can already end above the system navigation buttons, such as
                    // without the translucent navigation bar, so only the room still missing
                    // is added. The padding added here is left out, or the room would be counted twice.
                    final int navigationButtonsHeight = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                    int[] location = new int[2];
                    shortsPlayerContainer.getLocationInWindow(location);
                    final int roomBelow = view.getRootView().getHeight()
                            - (location[1] + shortsPlayerContainer.getHeight())
                            - view.getPaddingBottom();
                    final int padding = Math.max(0, navigationButtonsHeight + Dim.dp12 - roomBelow);

                    if (view.getPaddingBottom() != padding) {
                        view.post(() -> view.setPadding(view.getPaddingLeft(), view.getPaddingTop(),
                                view.getPaddingRight(), padding));
                    }

                    // The room is drawn with the background of the layout, which follows the app theme.
                    // The system navigation buttons over the Shorts player are light in both themes,
                    // so with the light theme they cannot be seen. The room is black like the Shorts player.
                    if (!(view.getBackground() instanceof ColorDrawable background)
                            || background.getColor() != Color.BLACK) {
                        view.setBackgroundColor(Color.BLACK);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "setShortsPlayerBottomInset layout failure", ex);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "setShortsPlayerBottomInset failure", ex);
        }
    }

    /**
     * Leaves out of the bottom margin of the Shorts player what is not needed to end it at the navigation bar,
     * or an empty band the height of the system navigation buttons is shown between the two
     * (<a href="https://github.com/MorpheApp/morphe-patches/issues/6712">...</a>).
     * With the navigation bar hidden in the Shorts player, the margin is left out completely.
     *
     * @param fixedMargin The bottom margin last set here, and the margin of the app it replaced.
     */
    private static void fixShortsPlayerBottomMargin(View shortsFragmentLayout, View shortsPlayerContainer,
                                                    int[] fixedMargin) {
        if (!(shortsPlayerContainer.getLayoutParams() instanceof ViewGroup.MarginLayoutParams params)) {
            return;
        }
        // The app sets the margin again only if the room it reserves changes.
        final int appMargin = params.bottomMargin == fixedMargin[0] ? fixedMargin[1] : params.bottomMargin;
        if (appMargin <= 0) {
            return;
        }

        final int margin;
        if (SETS_SHORTS_PLAYER_BOTTOM_ROOM) {
            margin = 0;
        } else {
            View navigationBar = shortsFragmentLayout.getRootView().findViewById(bottomBarContainerId);
            if (navigationBar == null || !navigationBar.isShown() || navigationBar.getHeight() == 0) {
                return;
            }
            int[] location = new int[2];
            navigationBar.getLocationInWindow(location);
            final int navigationBarTop = location[1] - (int) navigationBar.getTranslationY();
            shortsFragmentLayout.getLocationInWindow(location);
            final int layoutBottom = location[1] + shortsFragmentLayout.getHeight();
            final int roomBelowLayout = shortsFragmentLayout.getRootView().getHeight() - layoutBottom;
            // Only the room that is already below the layout can be counted twice.
            final int extraRoom = Math.min(roomBelowLayout, navigationBarTop - (layoutBottom - appMargin));
            margin = appMargin - Math.max(0, Math.min(appMargin, extraRoom));
        }

        fixedMargin[0] = margin;
        fixedMargin[1] = appMargin;
        if (params.bottomMargin != margin) {
            Logger.printDebug(() -> "Shorts player bottom margin: " + margin + " (app: " + appMargin + ")");
            shortsPlayerContainer.post(() -> {
                params.bottomMargin = margin;
                shortsPlayerContainer.setLayoutParams(params);
            });
        }
    }

    /**
     * Injection point.
     *
     * @param original The room the Shorts player reserves below itself for the navigation bar.
     */
    public static int getShortsPlayerBottomRoom(int original) {
        return SETS_SHORTS_PLAYER_BOTTOM_ROOM ? 0 : original;
    }

    /**
     * Injection point.
     *
     * @param bottomBarContainer The container of the navigation bar, which also covers the area
     *                           behind the system navigation buttons or gesture handle.
     */
    public static void setNavigationBarOpaque(View bottomBarContainer) {
        if (NAVIGATION_BAR_STYLE != NavigationBarStyle.OPAQUE) return;

        try {
            OpaqueSystemBars.apply(bottomBarContainer);
        } catch (Exception ex) {
            Logger.printException(() -> "setNavigationBarOpaque failure", ex);
        }
    }

    /**
     * Injection point.
     * <p>
     * Called whenever the navigation bar is measured.
     */
    public static int getNavigationBarHeightMeasureSpec(View navigationBar, int heightMeasureSpec) {
        if (blurNavigationBarRef.get() != navigationBar) {
            blurNavigationBarRef = new WeakReference<>(navigationBar);
        }
        return YouTubeGlassNavigationBar.getHeightMeasureSpec(navigationBar, heightMeasureSpec);
    }

    /**
     * Injection point.
     * <p>
     * Called whenever the vertical translation of the navigation bar is set.
     */
    public static float getNavigationBarTranslationY(View navigationBar, float translationY) {
        return YouTubeGlassNavigationBar.getTranslationY(navigationBar, translationY);
    }

    /**
     * Injection point.
     * <p>
     * Called whenever the padding of the navigation bar is set.
     *
     * @param bottom The bottom padding, the room below the buttons.
     */
    public static int getNavigationBarPadding(View navigationBar, int bottom) {
        return YouTubeGlassNavigationBar.getFloatingRoom(navigationBar, bottom);
    }

    /**
     * Injection point.
     * <p>
     * Called when the app makes the tint paint drawn over the blurred background of the navigation bar.
     */
    public static void setNavigationBarBlurTint(Paint tint) {
        YouTubeGlassNavigationBar.lightenBlurTint(tint);
    }

    /**
     * Injection point.
     *
     * @param bottomBarContainer The container of the navigation bar.
     */
    public static void setNavigationBarGlass(View bottomBarContainer) {
        if (!YouTubeGlassNavigationBar.isEnabled()) return;

        try {
            YouTubeGlassNavigationBar.apply(bottomBarContainer);
        } catch (Exception ex) {
            Logger.printException(() -> "setNavigationBarGlass failure", ex);
        }
    }

    /**
     * Injection point.
     *
     * @param original The color the app theme gives the system navigation buttons.
     */
    public static int getSystemNavigationBarColor(int original) {
        if (NAVIGATION_BAR_STYLE != NavigationBarStyle.OPAQUE) return original;

        try {
            return OpaqueSystemBars.systemNavigationBarColor(original);
        } catch (Exception ex) {
            Logger.printException(() -> "getSystemNavigationBarColor failure", ex);
            return original;
        }
    }

    // Navigation search and settings button
    private static final boolean SHOW_SEARCH_BUTTON = Settings.SHOW_SEARCH_BUTTON.get();

    private static volatile WeakReference<TextView> searchQueryRef = new WeakReference<>(null);

    public static final String SEARCH_PIVOT_IDENTIFIER = "morphe_search";
    private static Object pivotBarRenderer = null;
    private static View.OnClickListener openSearchBar = null;

    private static final boolean SHOW_SETTINGS_BUTTON = Settings.SETTINGS_BUTTON.get() != SettingsButtonMode.OFF;
    private static final boolean SETTINGS_BUTTON_TAP_OPENS_MORPHE =
            Settings.SETTINGS_BUTTON.get() == SettingsButtonMode.MORPHE_SETTINGS;

    public static final String SETTINGS_PIVOT_IDENTIFIER = "morphe_settings";
    private static Object pivotBarSettingsRenderer = null;

    private static volatile WeakReference<View> settingsTabRef = new WeakReference<>(null);

    // 'You' button account switcher
    private static final boolean YOU_BUTTON_ACCOUNT_SWITCHER = Settings.YOU_BUTTON_ACCOUNT_SWITCHER.get()
            && Settings.YOU_BUTTON_ACCOUNT_SWITCHER.isAvailable();

    /**
     * The server rejects the request of versions before 21.35 for the content of the lite account
     * switcher, and the switcher closes right after it opens. These versions open the account dialog
     * of the 'Accounts' button of the 'You' page instead.
     */
    private static final boolean USE_LITE_ACCOUNT_SWITCHER = VersionCheckPatch.IS_21_35_OR_GREATER;

    private static final String SENDER_VIEW_KEY = "com.google.android.libraries.youtube.rendering.elements.sender_view";

    private static volatile WeakReference<View> youTabRef = new WeakReference<>(null);

    /**
     * The button with a long press that a touch of the navigation bar started on,
     * if the touch has not ended. Always accessed from the main thread.
     */
    private static WeakReference<View> touchedTabRef = new WeakReference<>(null);

    /**
     * If the touch of the button is a long press, so the tap it ends with does not click.
     * Always accessed from the main thread.
     */
    private static boolean tabLongPressed;

    private static float tabTouchX;
    private static float tabTouchY;

    @Nullable
    private static Handler tabLongPressHandler;

    private static final Runnable tabLongPress = () -> {
        View tab = touchedTabRef.get();
        // The long press of the navigation bar can already be called, if its feature flag is on.
        if (tab != null && !tabLongPressed && tab.isShown()) {
            tab.performLongClick();
        }
    };

    /**
     * The long press of the navigation bar and of the button itself can both be called for the
     * same touch.
     *
     * @return If the long press is the first one of the touch.
     */
    private static boolean isNewTabLongPress() {
        if (touchedTabRef.get() == null) {
            // Not from a touch, such as from accessibility services.
            return true;
        }
        if (tabLongPressed) return false;
        tabLongPressed = true;
        return true;
    }

    /**
     * Must be called from the main thread.
     */
    private static void setTabLongPressAction(View tab, View.OnClickListener action) {
        tab.setOnLongClickListener(v -> {
            if (isNewTabLongPress()) {
                action.onClick(v);
            }
            return true;
        });
    }

    /**
     * Runs the command of the account button of the 'You' tab. When signed in it opens the
     * account switcher, and when incognito it opens the incognito sheet.
     */
    private static void openAccountSwitcher(View view) {
        try {
            SignInEndpoint.Builder signInEndpoint = SignInEndpoint.newBuilder();
            // Some versions open the lite account switcher in incognito too, with the rows of a
            // signed in account, instead of the incognito sheet. Newer versions check it themselves.
            if (USE_LITE_ACCOUNT_SWITCHER && !AuthUtils.isIncognito()) {
                signInEndpoint.setUseAccountSwitcher(true);
            }
            byte[] command = NavigationEndpoint.newBuilder()
                    .setSignInEndpoint(signInEndpoint)
                    .build()
                    .toByteArray();
            Map<String, Object> context = new HashMap<>();
            // The app runs the command of the account button with the button as its sender.
            context.put(SENDER_VIEW_KEY, view);
            if (!CommandRouterPatch.executeCommand(command, context)) {
                Logger.printDebug(() -> "Could not open the account switcher, no activity is shown");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "openAccountSwitcher failure", ex);
        }
    }

    /**
     * @return If the touch is on a button whose long press is handled here.
     */
    public static boolean hasTabLongPress(View navigationBar, MotionEvent event) {
        return getLongPressTab(navigationBar, event) != null;
    }

    @Nullable
    private static View getLongPressTab(View navigationBar, MotionEvent event) {
        if (SHOW_SETTINGS_BUTTON) {
            View tab = settingsTabRef.get();
            if (tab != null && NavigationBar.isTouchInView(navigationBar, event, tab)) return tab;
        }
        if (YOU_BUTTON_ACCOUNT_SWITCHER) {
            View tab = youTabRef.get();
            if (tab != null && NavigationBar.isTouchInView(navigationBar, event, tab)) return tab;
        }
        return null;
    }

    /**
     * Injection point.
     * <p>
     * The navigation bar handles the touches of its buttons itself, with a gesture detector, so the buttons
     * do not get the touches and their own long press is never called. The gesture detector has long presses
     * turned off with a feature flag, and then a long press ends as a tap. The long press of the buttons
     * is found here instead, and the touch that ends it is changed to a cancel, so the button is not tapped.
     *
     * @return The touch the navigation bar handles, or null if the touch is handled and the navigation bar
     *         does not get it.
     */
    @Nullable
    public static MotionEvent navigationBarTouched(View navigationBar, MotionEvent event) {
        if (LiquidGlass.isActive()) {
            // The touches of the liquid glass search button and tab lens.
            MotionEvent filtered = LiquidGlassNavBar.onNavigationBarTouch(navigationBar, event);
            if (filtered != event) {
                if (filtered == null || filtered.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    cancelTabLongPress();
                    touchedTabRef = new WeakReference<>(null);
                    tabLongPressed = false;
                }
                return filtered;
            }
        }

        if (!SHOW_SETTINGS_BUTTON && !YOU_BUTTON_ACCOUNT_SWITCHER) return event;

        try {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    cancelTabLongPress();
                    tabLongPressed = false;
                    View tab = getLongPressTab(navigationBar, event);
                    touchedTabRef = new WeakReference<>(tab);
                    if (tab != null) {
                        tabTouchX = event.getRawX();
                        tabTouchY = event.getRawY();
                        if (tabLongPressHandler == null) {
                            tabLongPressHandler = new Handler(Looper.getMainLooper());
                        }
                        tabLongPressHandler.postDelayed(tabLongPress, ViewConfiguration.getLongPressTimeout());
                    }
                }
                case MotionEvent.ACTION_MOVE -> {
                    View tab = touchedTabRef.get();
                    if (tab != null) {
                        final int touchSlop = ViewConfiguration.get(tab.getContext()).getScaledTouchSlop();
                        if (Math.abs(event.getRawX() - tabTouchX) > touchSlop
                                || Math.abs(event.getRawY() - tabTouchY) > touchSlop) {
                            cancelTabLongPress();
                        }
                    }
                }
                case MotionEvent.ACTION_POINTER_DOWN -> cancelTabLongPress();
                case MotionEvent.ACTION_UP -> {
                    cancelTabLongPress();
                    touchedTabRef = new WeakReference<>(null);
                    if (tabLongPressed) {
                        tabLongPressed = false;
                        // The original touch is still used by the views that dispatch it.
                        MotionEvent cancel = MotionEvent.obtain(event);
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        return cancel;
                    }
                }
                case MotionEvent.ACTION_CANCEL -> {
                    cancelTabLongPress();
                    touchedTabRef = new WeakReference<>(null);
                    tabLongPressed = false;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "navigationBarTouched failure", ex);
        }

        return event;
    }

    private static void cancelTabLongPress() {
        if (tabLongPressHandler != null) {
            tabLongPressHandler.removeCallbacks(tabLongPress);
        }
    }

    private static final boolean SHOW_WATCH_LATER_BUTTON = Settings.SHOW_WATCH_LATER_BUTTON.get();
    public static final String WATCH_LATER_PIVOT_IDENTIFIER = "morphe_watch_later";
    private static final String WATCH_LATER_BROWSE_ID = "VLWL";

    @Nullable
    private static Object pivotBarWatchLaterRenderer = null;

    private static final boolean SHOW_DOWNLOADS_BUTTON = Settings.SHOW_DOWNLOADS_BUTTON.get();
    public static final String DOWNLOADS_PIVOT_IDENTIFIER = "morphe_downloads";

    @Nullable
    private static Object pivotBarDownloadsRenderer = null;

    private static final boolean SHOW_HISTORY_BUTTON = Settings.SHOW_HISTORY_BUTTON.get();
    public static final String HISTORY_PIVOT_IDENTIFIER = "morphe_history";
    private static final String HISTORY_BROWSE_ID = "FEhistory";

    @Nullable
    private static Object pivotBarHistoryRenderer = null;

    private static NavigationEndpoint browseEndpoint(String browseId) {
        return NavigationEndpoint.newBuilder()
                .setBrowseEndpoint(BrowseEndpoint.newBuilder().setBrowseId(browseId))
                .build();
    }

    private static NavigationEndpoint downloadsEndpoint() {
        // A FEdownloads browse request goes to the server and fails offline.
        // Use the same local library command as You tab.
        return NavigationEndpoint.newBuilder()
                .setDownloadsEndpoint(DownloadsEndpoint.newBuilder().setMorpheNavigationButton(true))
                .build();
    }

    /**
     * Injection point.
     * <p>
     * The app selects the 'You' button for every page that shows the local downloads library.
     * The added Downloads button is selected instead, but only if the page was opened with it
     * and not from the 'You' tab, a snackbar or a notification.
     *
     * @param pivotIdentifier Pivot identifier of the 'You' button.
     * @param endpoint        NavigationEndpoint the page was opened with.
     * @return Pivot identifier of the navigation button to select.
     */
    public static String getDownloadsPivotIdentifier(String pivotIdentifier, MessageLite endpoint) {
        if (!SHOW_DOWNLOADS_BUTTON) return pivotIdentifier;

        try {
            if (NavigationEndpoint.parseFrom(endpoint.toByteArray())
                    .getDownloadsEndpoint().getMorpheNavigationButton()) {
                return DOWNLOADS_PIVOT_IDENTIFIER;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getDownloadsPivotIdentifier failure", ex);
        }

        return pivotIdentifier;
    }

    @Nullable
    private static Object createNavigationButton(PivotBarItemRenderer renderer, String id,
                                             NavigationEndpoint endpoint, String label, YTIconType icon)
            throws InvalidProtocolBufferException {
        byte[] item = renderer.toBuilder()
                .setPivotIdentifier(id)
                .setNavigationEndpoint(endpoint)
                .setAccessibility(Accessibility.newBuilder()
                        .setAccessibilityData(AccessibilityData.newBuilder().setLabel(label)))
                .setTitle(Title.newBuilder().setRuns(Runs.newBuilder().setText(label)))
                .setIcon(Icon.newBuilder().setYtIconType(icon))
                .clearTargetId()
                .build().toByteArray();

        // The tracking params and thumbnail belong to the home button.
        var itemBytes = PivotBarItemRendererBytes.parseFrom(item).toBuilder()
                .clearTrackingParams()
                .clearThumbnail()
                .setNavigationType(NavigationType.PIVOT_BAR_NAVIGATION_TYPE_SELECT_TAB_VALUE)
                .build().toByteString();

        return buildPivotBarItem(PivotBarItemBytes.newBuilder()
                .setPivotBarItemRenderer(itemBytes)
                .build().toByteArray());
    }

    @Nullable
    private static Object createNavigationButton(PivotBarIconOnlyItemRendererBytes renderer, String id,
                                             NavigationEndpoint endpoint, String label, YTIconType icon) {
        // The tracking params and thumbnail belong to the home button.
        return buildPivotBarItem(PivotBarItemBytes.newBuilder()
                .setPivotBarIconOnlyItemRenderer(renderer.toBuilder()
                        .setPivotIdentifier(id)
                        .setNavigationEndpoint(endpoint.toByteString())
                        .setAccessibility(Title.newBuilder()
                                .setRuns(Runs.newBuilder().setText(label)))
                        .setIcon(Icon.newBuilder().setYtIconType(icon)
                                .build().toByteString())
                        .clearTargetId()
                        .clearTrackingParams()
                        .clearThumbnail()
                        .setNavigationType(NavigationType.PIVOT_BAR_NAVIGATION_TYPE_SELECT_TAB_VALUE)
                        .build().toByteString())
                .build().toByteArray());
    }

    private interface NavigationButtonFactory {
        @Nullable
        Object create(String id, NavigationEndpoint endpoint, String label, YTIconType icon)
                throws InvalidProtocolBufferException;
    }

    /**
     * Creates the additional navigation buttons that open a page of the app.
     */
    private static void createPageButtons(NavigationButtonFactory factory) throws InvalidProtocolBufferException {
        if (SHOW_WATCH_LATER_BUTTON) {
            // The Cairo icon has no drawable in some app versions.
            pivotBarWatchLaterRenderer = factory.create(WATCH_LATER_PIVOT_IDENTIFIER,
                    browseEndpoint(WATCH_LATER_BROWSE_ID), str("morphe_watch_later"), YTIconType.WATCH_LATER);
        }
        if (SHOW_DOWNLOADS_BUTTON) {
            pivotBarDownloadsRenderer = factory.create(DOWNLOADS_PIVOT_IDENTIFIER,
                    downloadsEndpoint(), str("morphe_navigation_downloads"), YTIconType.OFFLINE_DOWNLOAD);
        }
        if (SHOW_HISTORY_BUTTON) {
            pivotBarHistoryRenderer = factory.create(HISTORY_PIVOT_IDENTIFIER,
                    browseEndpoint(HISTORY_BROWSE_ID), str("morphe_navigation_history"), YTIconType.WATCH_HISTORY);
        }
    }

    private static final View.OnClickListener openSearchBarOnClickListener = v -> {
        if (NavigationBar.isSearchBarActive() && searchQueryRef.get() != null) {
            // If the search bar is active, simply click on the search query view.
            searchQueryRef.get().callOnClick();
        } else if (openSearchBar != null) {
            // If the search bar is not active, click the OnClickListener of the search button.
            openSearchBar.onClick(v);
        } else {
            // If the OnClickListener of the search button is not initialized, execute the shortcut.
            Context context = v.getContext();
            Intent intent = new Intent();
            intent.setAction("com.google.android.youtube.action.open.search");
            intent.setPackage(context.getPackageName());
            context.startActivity(intent);
        }
    };

    /**
     * Opens the search, as the search button of the navigation bar does.
     */
    public static void openSearch(View view) {
        openSearchBarOnClickListener.onClick(view);
    }

    static final int SEARCH_EDIT_TEXT = ResourceUtils.getIdIdentifier("search_edit_text");

    /**
     * Injection point.
     * <p>
     * The search page, where the query is typed, is made again every time it is opened,
     * and it shows the last query in its text field.
     */
    public static String getOpenedSearchQuery(String query) {
        return Settings.CLEAR_SEARCH_ON_OPEN.get() ? "" : query;
    }

    /**
     * Injection point.
     *
     * @param searchQuery The text view of the search query shown in the search results.
     */
    public static void searchQueryViewLoaded(TextView searchQuery) {
        if (SHOW_SEARCH_BUTTON || LiquidGlassSettings.isDetachedSearchActive()) {
            searchQueryRef = new WeakReference<>(searchQuery);
        }
    }

    /**
     * Injection point.
     *
     * @param messageLite MessageLite class of ButtonRenderer in topBarRenderer.
     * @param listener    OnClickListener for topBar buttons (Create, Notification, Search, Settings).
     */
    public static void setSearchBarOnClickListener(MessageLite messageLite, View.OnClickListener listener) {
        if (SHOW_SEARCH_BUTTON || LiquidGlassSettings.isDetachedSearchActive()) {
            try {
                var buttonRenderer = ButtonRenderer.parseFrom(messageLite.toByteArray());
                if (buttonRenderer.hasIcon()) {
                    var iconName = buttonRenderer.getIcon().getYtIconType().name();

                    // Check the icon name to see if it is the OnClickListener of the search button.
                    if (NavigationBar.NavigationButton.SEARCH.ytEnumNames.contains(iconName)) {
                        openSearchBar = listener;
                    }
                }
            } catch (Exception ex) {
                Logger.printException(() -> "Failed to set search bar OnClickListener", ex);
            }
        }
    }

    /**
     * Order of the navigation buttons, as their pivot identifiers. Empty to keep the order of the server.
     */
    private static final List<String> NAVIGATION_BUTTONS_ORDER = ButtonsOrder.parseOrder(Settings.NAVIGATION_BUTTONS_ORDER);

    /**
     * Navigation buttons seen in the navigation bar, as id and label, in the order they were seen.
     * Synchronized on itself.
     */
    public static final Map<String, String> discoveredNavigationButtons =
            ButtonsOrder.loadDiscovered(Settings.NAVIGATION_BUTTONS_DISCOVERED);

    /**
     * Ids of the navigation buttons of the last navigation bar, in their order.
     */
    public static volatile List<String> navigationButtons = Collections.emptyList();

    /**
     * Injection point.
     * Called after {@link #createPivotBarItems(MessageLite)}.
     *
     * @param list Proto list containing PivotBarRenderer.
     */
    public static List<Object> getPivotBarRendererList(List<Object> list) {
        if (list == null || list.isEmpty()) return list;

        List<Object> newList = new ArrayList<>(list);

        // The buttons added by Morphe are before You, unless a navigation buttons order is set.
        int index = ClassicSubscriptionsLayoutPatch.indexOfLibraryButton(newList);
        if (SHOW_WATCH_LATER_BUTTON && pivotBarWatchLaterRenderer != null) {
            newList.add(index++, pivotBarWatchLaterRenderer);
        }
        if (SHOW_DOWNLOADS_BUTTON && pivotBarDownloadsRenderer != null) {
            newList.add(index++, pivotBarDownloadsRenderer);
        }
        if (SHOW_HISTORY_BUTTON && pivotBarHistoryRenderer != null) {
            newList.add(index++, pivotBarHistoryRenderer);
        }
        if (SHOW_SEARCH_BUTTON && pivotBarRenderer != null) {
            newList.add(index++, pivotBarRenderer);
        }
        if (SHOW_SETTINGS_BUTTON && pivotBarSettingsRenderer != null) {
            newList.add(index, pivotBarSettingsRenderer);
        }

        String[] ids = new String[newList.size()];
        for (int i = 0; i < ids.length; i++) {
            var info = ClassicSubscriptionsLayoutPatch.getPivotBarItemInfo(newList.get(i));
            if (info == null || info.id().isEmpty()) continue;

            ids[i] = info.id();
            ButtonsOrder.discover(Settings.NAVIGATION_BUTTONS_DISCOVERED, discoveredNavigationButtons, info.id(), info.label());
        }

        navigationButtons = ButtonsOrder.sort(newList, ids, NAVIGATION_BUTTONS_ORDER);

        return newList;
    }

    /**
     * Injection point.
     * Creates the additional navigation buttons from the home button.
     * The buttons are created with the factory of the app, so the app reads their own pivot identifier.
     *
     * @param messageLite MessageLite class of PivotBarItemRenderer.
     */
    public static void createPivotBarItems(MessageLite messageLite) {
        if (!SHOW_SEARCH_BUTTON && !SHOW_SETTINGS_BUTTON && !SHOW_WATCH_LATER_BUTTON
                && !SHOW_DOWNLOADS_BUTTON && !SHOW_HISTORY_BUTTON) return;

        try {
            var renderer = PivotBarItemRenderer.parseFrom(messageLite.toByteArray());
            var iconName = renderer.getIcon().getYtIconType().name();
            if (!NavigationBar.NavigationButton.HOME.ytEnumNames.contains(iconName)) return;

            if (SHOW_SEARCH_BUTTON) {
                var searchRenderer = renderer.toBuilder()
                        .setPivotIdentifier(SEARCH_PIVOT_IDENTIFIER)
                        .setAccessibility(Accessibility.newBuilder()
                                .setAccessibilityData(AccessibilityData.newBuilder().setLabel(str("menu_search"))))
                        .setIcon(Icon.newBuilder().setYtIconType(Utils.appIsUsingBoldIcons()
                                ? YTIconType.SEARCH_BOLD
                                : YTIconType.SEARCH_CAIRO))
                        .build().toByteString();
                pivotBarRenderer = buildPivotBarItem(PivotBarItemBytes.newBuilder()
                        .setPivotBarItemRenderer(searchRenderer)
                        .build().toByteArray());
            }

            if (SHOW_SETTINGS_BUTTON) {
                var settingsRenderer = renderer.toBuilder()
                        .setPivotIdentifier(SETTINGS_PIVOT_IDENTIFIER)
                        .setAccessibility(Accessibility.newBuilder()
                                .setAccessibilityData(AccessibilityData.newBuilder().setLabel(str("menu_settings"))))
                        .setIcon(Icon.newBuilder().setYtIconType(YTIconType.SETTINGS_CAIRO))
                        .build().toByteString();
                pivotBarSettingsRenderer = buildPivotBarItem(PivotBarItemBytes.newBuilder()
                        .setPivotBarItemRenderer(settingsRenderer)
                        .build().toByteArray());
            }

            createPageButtons((id, endpoint, label, icon)
                    -> createNavigationButton(renderer, id, endpoint, label, icon));
        } catch (Exception ex) {
            Logger.printException(() -> "createPivotBarItems failure", ex);
        }
    }

    /**
     * Injection point.
     * Creates the additional navigation buttons from the home button of the A/B layout without labels,
     * if its buttons are not converted to buttons with labels, so the buttons have no label either.
     *
     * @param messageLite MessageLite class of PivotBarIconOnlyItemRenderer.
     */
    public static void createIconOnlyPivotBarItems(MessageLite messageLite) {
        if (!SHOW_SEARCH_BUTTON && !SHOW_SETTINGS_BUTTON && !SHOW_WATCH_LATER_BUTTON
                && !SHOW_DOWNLOADS_BUTTON && !SHOW_HISTORY_BUTTON) return;

        try {
            var renderer = PivotBarIconOnlyItemRendererBytes.parseFrom(messageLite.toByteArray());
            var iconName = Icon.parseFrom(renderer.getIcon()).getYtIconType().name();
            if (!NavigationBar.NavigationButton.HOME.ytEnumNames.contains(iconName)) return;

            if (SHOW_SEARCH_BUTTON) {
                pivotBarRenderer = buildPivotBarItem(PivotBarItemBytes.newBuilder()
                        .setPivotBarIconOnlyItemRenderer(renderer.toBuilder()
                                .setPivotIdentifier(SEARCH_PIVOT_IDENTIFIER)
                                .setAccessibility(Title.newBuilder()
                                        .setRuns(Runs.newBuilder().setText(str("menu_search"))))
                                .setIcon(Icon.newBuilder().setYtIconType(Utils.appIsUsingBoldIcons()
                                        ? YTIconType.SEARCH_BOLD
                                        : YTIconType.SEARCH_CAIRO).build().toByteString())
                                .build().toByteString())
                        .build().toByteArray());
            }

            if (SHOW_SETTINGS_BUTTON) {
                pivotBarSettingsRenderer = buildPivotBarItem(PivotBarItemBytes.newBuilder()
                        .setPivotBarIconOnlyItemRenderer(renderer.toBuilder()
                                .setPivotIdentifier(SETTINGS_PIVOT_IDENTIFIER)
                                .setAccessibility(Title.newBuilder()
                                        .setRuns(Runs.newBuilder().setText(str("menu_settings"))))
                                .setIcon(Icon.newBuilder().setYtIconType(YTIconType.SETTINGS_CAIRO)
                                        .build().toByteString())
                                .build().toByteString())
                        .build().toByteArray());
            }

            createPageButtons((id, endpoint, label, icon)
                    -> createNavigationButton(renderer, id, endpoint, label, icon));
        } catch (Exception ex) {
            Logger.printException(() -> "createIconOnlyPivotBarItems failure", ex);
        }
    }

    /**
     * Method is modified during patching to create the navigation bar item with the factory of the app.
     *
     * @param pivotBarItem Navigation bar item proto.
     */
    @Nullable
    @SuppressWarnings("SameReturnValue")
    private static Object buildPivotBarItem(byte[] pivotBarItem) {
        return null;
    }

    /**
     * Injection point.
     * Adds the selected icons that are missing from the map of selected navigation icons of the app.
     * The app has no selected icon for Watch later, and some app versions have none for Downloads and History,
     * so the outline icon is shown when these buttons are selected.
     */
    public static <E extends Enum<E>> void setSelectedNavigationIcons(EnumMap<E, Integer> icons,
                                                                      E watchLaterIcon,
                                                                      E downloadsIcon,
                                                                      E historyIcon) {
        if (SHOW_WATCH_LATER_BUTTON) {
            icons.put(watchLaterIcon, ResourceUtils.getIdentifier(
                    ResourceType.DRAWABLE, "morphe_watch_later_selected"));
        }
        if (SHOW_DOWNLOADS_BUTTON) {
            icons.putIfAbsent(downloadsIcon, ResourceUtils.getIdentifier(
                    ResourceType.DRAWABLE, "morphe_downloads_selected"));
        }
        if (SHOW_HISTORY_BUTTON) {
            icons.putIfAbsent(historyIcon, ResourceUtils.getIdentifier(
                    ResourceType.DRAWABLE, "morphe_history_selected"));
        }
    }

    // Toolbar
    private static final String CHAT_BUTTON_ENUMS = "MESSAGE_BUBBLE_OVERLAP";

    private static final String[] CREATE_BUTTON_ENUMS = {
            "CREATION_ENTRY", // Phone layout.
            "FAB_CAMERA" // Tablet layout.
    };

    private static final String[] NOTIFICATION_BUTTON_ENUMS = {
            "TAB_ACTIVITY_CAIRO", // New layout.
            "TAB_ACTIVITY" // Old layout.
    };

    /**
     * Icon of the Settings button of Morphe, which is also its id in the toolbar buttons order.
     */
    public static final String SETTING_BUTTON_ENUM_NAME = "SETTINGS_CAIRO";

    /**
     * The toolbar of some pages, such as the 'You' tab, comes from their own response, which still has
     * the notifications button, so it is replaced with the create button of the toolbar of another page.
     */
    @Nullable
    private static volatile MessageLite toolbarCreateButton;

    /**
     * The swap has effect only if the server added the notifications tab to the navigation bar.
     * Otherwise, the toolbar button is the only way to open the notifications.
     */
    private static volatile boolean notificationsTabCreated;

    private static final boolean HIDE_TOOLBAR_CAST_BUTTON = Settings.HIDE_TOOLBAR_CAST_BUTTON.get();

    private static final boolean HIDE_TOOLBAR_CHAT_BUTTON = Settings.HIDE_TOOLBAR_CHAT_BUTTON.get();

    private static final boolean HIDE_TOOLBAR_COMPANION_BUTTON = Settings.HIDE_TOOLBAR_COMPANION_BUTTON.get();

    private static final boolean HIDE_TOOLBAR_CREATE_BUTTON = Settings.HIDE_TOOLBAR_CREATE_BUTTON.get();

    private static final boolean HIDE_TOOLBAR_NOTIFICATION_BUTTON = Settings.HIDE_TOOLBAR_NOTIFICATION_BUTTON.get();

    private static final boolean HIDE_TOOLBAR_SEARCH_BUTTON = Settings.HIDE_TOOLBAR_SEARCH_BUTTON.get();

    private static final boolean WIDE_SEARCHBAR_ENABLED = Settings.SEARCHBAR_TYPE.get().isEnabled();

    private static final boolean HIDE_TOOLBAR_MICROPHONE_BUTTON = Settings.HIDE_TOOLBAR_MICROPHONE_BUTTON.get();

    private static final boolean SHOW_TOOLBAR_SETTINGS_BUTTON =
            Settings.TOOLBAR_SETTINGS_BUTTON.get() != SettingsButtonMode.OFF;

    /**
     * Only hide the app Settings button if a Morphe Settings button remains available.
     */
    private static final boolean HIDE_TOOLBAR_SETTINGS_BUTTON = Settings.HIDE_TOOLBAR_SETTINGS_BUTTON.get()
            && (SHOW_TOOLBAR_SETTINGS_BUTTON || (SHOW_SETTINGS_BUTTON && !HIDE_NAVIGATION_BAR));

    /**
     * Order of the toolbar buttons, as their ids. Empty to keep the order of the server.
     */
    private static final List<String> TOOLBAR_BUTTONS_ORDER = ButtonsOrder.parseOrder(Settings.TOOLBAR_BUTTONS_ORDER);

    /**
     * Toolbar buttons seen in the toolbars, as id and label, in the order they were seen.
     * Synchronized on itself.
     */
    public static final Map<String, String> discoveredToolbarButtons =
            ButtonsOrder.loadDiscovered(Settings.TOOLBAR_BUTTONS_DISCOVERED);

    /**
     * Ids of the buttons of the last toolbar, in their order.
     */
    public static volatile List<String> toolbarButtons = Collections.emptyList();
    private static final boolean TOOLBAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE =
            Settings.TOOLBAR_SETTINGS_BUTTON.get() == SettingsButtonMode.MORPHE_SETTINGS;

    /**
     * Interface to use obfuscated methods.
     */
    public interface SettingsController {
        // Methods are added during patching.
        void patch_openYouTubeSettings();
    }

    private static WeakReference<SettingsController> settingsControllerRef = new WeakReference<>(null);

    /**
     * Injection point.
     * <p>
     * The cast companion features hide the toolbar Cast button unless the cast icon awareness allows it,
     * such as with a cast device nearby, or replace it with a button that opens the companion of the watch page.
     * The Cast button is shown again, and opens the cast devices, if it is not hidden with the setting.
     */
    public static boolean useCastCompanion(boolean original) {
        return HIDE_TOOLBAR_CAST_BUTTON && original;
    }

    private static final int TOOLBAR_CAST_BUTTON_ID = ResourceUtils.getIdentifier(ResourceType.ID, "menu_cast");

    /**
     * The Companion button has the id of the Cast button, and the toolbar keeps its buttons by their id,
     * so the Companion button is given its own id.
     */
    private static final int TOOLBAR_COMPANION_BUTTON_ID = View.generateViewId();

    /**
     * The Companion button of each Cast button, as every activity has its own buttons.
     * The Companion button is kept weakly too, as it holds the activity that holds the Cast button.
     * Synchronized on itself.
     */
    private static final Map<Object, WeakReference<Object>> toolbarCompanionButtons = new WeakHashMap<>();

    /**
     * The provider of a toolbar button, with a method added during patching.
     */
    public interface ToolbarButtonProvider {
        /**
         * @return The button, which the provider creates the first time.
         */
        Object patch_getButton();
    }

    /**
     * Injection point.
     * <p>
     * The app adds either the Cast button or the Companion button, which uses the phone as a companion to the
     * video playing on a TV, to the toolbar. The Cast button is always added, and this is called if the app
     * chose the Companion button, which is then added next to it, see {@link #addToolbarCompanionButton(SparseArray)}.
     *
     * @param castButtonProvider The provider of the Cast button.
     * @param companionButton    The Companion button the app chose.
     * @return The Cast button, which the app adds to the toolbar instead.
     */
    public static Object getToolbarCastButton(ToolbarButtonProvider castButtonProvider, Object companionButton) {
        try {
            Object castButton = castButtonProvider.patch_getButton();
            Logger.printDebug(() -> "Toolbar Cast button used instead of the Companion button");

            if (!HIDE_TOOLBAR_COMPANION_BUTTON) {
                synchronized (toolbarCompanionButtons) {
                    toolbarCompanionButtons.put(castButton, new WeakReference<>(companionButton));
                }
            }
            return castButton;
        } catch (Exception ex) {
            Logger.printException(() -> "getToolbarCastButton failure", ex);
            // The button the app chose.
            return companionButton;
        }
    }

    /**
     * Injection point.
     */
    public static int getToolbarCompanionButtonId() {
        return TOOLBAR_COMPANION_BUTTON_ID;
    }

    /**
     * Injection point.
     * Called when the menu of a toolbar is created.
     *
     * @param buttons The buttons of the toolbar, by their id.
     */
    public static void addToolbarCompanionButton(SparseArray<Object> buttons) {
        if (HIDE_TOOLBAR_COMPANION_BUTTON || buttons == null || TOOLBAR_CAST_BUTTON_ID == 0) return;

        try {
            Object castButton = buttons.get(TOOLBAR_CAST_BUTTON_ID);
            if (castButton == null) return;

            WeakReference<Object> companionButtonRef;
            synchronized (toolbarCompanionButtons) {
                companionButtonRef = toolbarCompanionButtons.get(castButton);
            }
            // Only if the app chose the Companion button for this Cast button.
            Object companionButton = companionButtonRef == null ? null : companionButtonRef.get();
            if (companionButton != null) {
                buttons.put(TOOLBAR_COMPANION_BUTTON_ID, companionButton);
                Logger.printDebug(() -> "Toolbar Companion button added");
            }
        } catch (Exception ex) {
            Logger.printException(() -> "addToolbarCompanionButton failure", ex);
        }
    }

    /**
     * The views of the toolbar Cast buttons. The media route button is also used by the player,
     * whose Cast button is left as it is. Only accessed from the main thread.
     */
    private static final Set<View> toolbarCastButtonViews = Collections.newSetFromMap(new WeakHashMap<>());

    /**
     * Injection point.
     * Called whenever the app shows or hides the toolbar Cast button, which it shows if casting is available.
     * <p>
     * After a cold start, the app can find casting not available until it is opened again, such as by going
     * to the settings and back, and then keeps the button shown. The button is always shown instead.
     *
     * @param visible If the app shows the button.
     */
    public static boolean hideToolbarCastButton(MenuItem menuItem, boolean visible) {
        if (HIDE_TOOLBAR_CAST_BUTTON) return false;

        if (!visible) {
            Logger.printDebug(() -> "Toolbar Cast button shown, the app hides it as casting is not available");
        }
        return true;
    }

    /**
     * Injection point.
     * Called when the app creates the toolbar Cast button, for every toolbar menu.
     */
    public static void hideToolbarCastButton(MenuItem menuItem) {
        if (HIDE_TOOLBAR_CAST_BUTTON) {
            menuItem.setVisible(false);
            menuItem.setEnabled(false);
            return;
        }

        try {
            // The view of the button is shown and hidden separately, by the controller of the cast devices.
            View view = menuItem.getActionView();
            if (view != null) {
                toolbarCastButtonViews.add(view);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideToolbarCastButton failure", ex);
        }
    }

    /**
     * Injection point.
     * Called whenever the visibility of a media route button is set.
     */
    public static int getToolbarCastButtonVisibility(View view, int visibility) {
        try {
            return visibility != View.VISIBLE && toolbarCastButtonViews.contains(view)
                    ? View.VISIBLE
                    : visibility;
        } catch (Exception ex) {
            Logger.printException(() -> "getToolbarCastButtonVisibility failure", ex);
            return visibility;
        }
    }

    /**
     * Injection point.
     * Called whenever a media route button is enabled or disabled.
     */
    public static boolean getToolbarCastButtonEnabled(View view, boolean enabled) {
        return enabled || toolbarCastButtonViews.contains(view);
    }

    /**
     * Injection point.
     */
    public static void hideChatButton(String enumName, View parentView, ImageView imageView) {
        final boolean shouldHide = HIDE_TOOLBAR_CHAT_BUTTON && Utils.equalsAny(enumName, CHAT_BUTTON_ENUMS);
        Utils.hideViewUnderCondition(shouldHide, parentView);
    }

    /**
     * Injection point.
     * <p>
     * The top bar of the Shorts player is an element and not a toolbar.
     */
    public static byte[] hideShortsChatButton(byte[] bytes) {
        try {
            if (HIDE_TOOLBAR_CHAT_BUTTON) {
                return ShortsFilter.removeTopBarButton(bytes, ShortsFilter.TOP_BAR_CHAT_BUTTON);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideShortsChatButton failure", ex);
        }
        return bytes;
    }

    /**
     * Injection point.
     */
    public static void hideCreateButton(String enumName, View parentView, ImageView imageView) {
        final boolean shouldHide = HIDE_TOOLBAR_CREATE_BUTTON && Utils.equalsAny(enumName, CREATE_BUTTON_ENUMS);
        Utils.hideViewUnderCondition(shouldHide, parentView);
    }

    /**
     * Injection point.
     */
    public static void hideNotificationButton(String enumName, View parentView, ImageView imageView) {
        boolean shouldHide = HIDE_TOOLBAR_NOTIFICATION_BUTTON && Utils.equalsAny(enumName, NOTIFICATION_BUTTON_ENUMS);
        Utils.hideViewUnderCondition(shouldHide, parentView);
    }

    /**
     * Injection point.
     */
    public static void hideSearchButton(String enumName, View parentView, ImageView imageView) {
        boolean shouldHide = HIDE_TOOLBAR_SEARCH_BUTTON && NavigationBar.NavigationButton.SEARCH.ytEnumNames.contains(enumName);
        Utils.hideViewUnderCondition(shouldHide, parentView);
    }

    /**
     * Injection point.
     */
    public static void hideOldSearchButton(MenuItem menuItem, int original) {
        int actionEnum = HIDE_TOOLBAR_SEARCH_BUTTON ? MenuItem.SHOW_AS_ACTION_NEVER : original;
        menuItem.setShowAsAction(actionEnum);
    }

    /**
     * Injection point.
     */
    public static void hideMicrophoneButton(View view) {
        Utils.hideViewUnderCondition(HIDE_TOOLBAR_MICROPHONE_BUTTON, view);
    }

    /**
     * Injection point.
     */
    public static void hideMicrophoneButton(View view, int visibility) {
        view.setVisibility(HIDE_TOOLBAR_MICROPHONE_BUTTON ? View.GONE : visibility);
    }

    /**
     * Injection point.
     */
    public static void setSettingsController(SettingsController settingsController) {
        if (SHOW_TOOLBAR_SETTINGS_BUTTON || SHOW_SETTINGS_BUTTON) {
            settingsControllerRef = new WeakReference<>(settingsController);
        }
    }

    /**
     * Parses a message with the extension registry. The commands of the buttons are extensions,
     * which are lost if the message is parsed without the registry.
     *
     * @param message Message of the class to parse.
     */
    @SuppressWarnings({"SameReturnValue", "unused"})
    private static MessageLite parseWithRegistry(MessageLite message, byte[] bytes) {
        return null; // Modified during patching.
    }

    /**
     * @param endpoint Opens the camera of Shorts or the video picker, which works only in the creation modes.
     * @return The endpoint that opens the creation modes with the endpoint.
     */
    private static NavigationEndpoint openInCreationModes(NavigationEndpoint endpoint) {
        final boolean isCamera = endpoint.getShortsCreationEndpoint().getEntry()
                == ShortsCreationEntry.SHORTS_CREATION_ENTRY_CAMERA;
        CreationMode mode = isCamera ? CreationMode.CREATION_MODE_SHORTS : CreationMode.CREATION_MODE_UPLOADS;
        // The app ignores modes without a title, and crashes if there are none.
        String title = ResourceUtils.getString(isCamera ? "shorts" : "video_asset_capitalized");
        ButtonRenderer modeButton = ButtonRenderer.newBuilder()
                .setText(FormattedString.newBuilder().addRuns(TextRun.newBuilder().setText(title)))
                .setCommand(endpoint)
                .build();
        CreationModesSwitcherRenderer switcher = CreationModesSwitcherRenderer.newBuilder()
                .addModeButtons(Buttons.newBuilder().setButtonRenderer(modeButton))
                .addModes(mode)
                .setDefaultMode(mode)
                .build();
        CreationModesCommand creationModesCommand = CreationModesCommand.newBuilder()
                .setCreationModesControlsRenderer(CreationModesControlsRendererHolder.newBuilder()
                        .setCreationModesControlsRenderer(CreationModesControlsRenderer.newBuilder()
                                .setCreationModesSwitcherRenderer(CreationModesSwitcherRendererHolder.newBuilder()
                                        .setCreationModesSwitcherRenderer(switcher))))
                .build();

        return endpoint.toBuilder()
                .clearShortsCreationEndpoint()
                .setCreationModesCommand(creationModesCommand)
                .build();
    }

    /**
     * Injection point.
     * <p>
     * The Android Automotive layout can also show the create buttons in a sheet that is not in the toolbar button.
     * Its Short and video buttons run an endpoint that the app handles only in the creation modes, and that does
     * nothing in the main activity, so the endpoint is opened in the creation modes instead.
     *
     * @return If the command was replaced and must not run.
     */
    public static boolean onCommand(CommandRouterPatch.CommandRouter router, @Nullable MessageLite command,
                                    Map<String, Object> context) {
        if (!SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON || command == null) return false;

        try {
            NavigationEndpoint endpoint = NavigationEndpoint.parseFrom(command.toByteArray());
            if (!endpoint.hasShortsCreationEndpoint() || endpoint.hasCreationModesCommand()) return false;

            Activity activity = CommandRouterPatch.getActivity(router);
            if (activity == null || activity.getClass().getName().contains(CREATION_MODES_PACKAGE)) return false;

            Logger.printDebug(() -> "Create button opens in the creation modes");
            router.patch_executeCommand(openInCreationModes(endpoint).toByteArray(), context);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onCommand failure", ex);
            return false;
        }
    }

    /**
     * Injection point.
     * Called when a toolbar button is created, on any page, also on the pages whose toolbar comes
     * from their own response, such as the channel pages and the 'You' tab.
     * <p>
     * The toolbar create button of the Android Automotive layout, which swaps the create button with the
     * notifications button, opens a bottom sheet whose video button uses the upload endpoint, which the app
     * handles only in the creation modes. The upload endpoint is opened in the creation modes instead,
     * as the create button of the phone layout does.
     *
     * @param buttonRenderer The renderer of the button.
     * @return The renderer the button is created with.
     */
    public static MessageLite getToolbarButtonRenderer(MessageLite buttonRenderer) {
        if (buttonRenderer == null || (HIDE_TOOLBAR_CREATE_BUTTON && !SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON)) {
            return buttonRenderer;
        }

        try {
            ButtonRenderer renderer = ButtonRenderer.parseFrom(buttonRenderer.toByteArray());
            String iconName = renderer.getIcon().getYtIconType().name();

            if (Utils.equalsAny(iconName, CREATE_BUTTON_ENUMS)) {
                NavigationEndpoint endpoint = renderer.getNavigationEndpoint();
                if (!HIDE_TOOLBAR_CREATE_BUTTON && endpoint.hasCreationEntrySheetEndpoint()) {
                    CreationEntrySheetEndpoint sheetEndpoint = endpoint.getCreationEntrySheetEndpoint();
                    ButtonSheetRenderer sheet = sheetEndpoint.getButtonSheetSupportedRenderers().getButtonSheetRenderer();
                    ButtonSheetRenderer.Builder sheetBuilder = sheet.toBuilder();
                    boolean replaced = false;

                    for (int i = 0, count = sheet.getButtonsCount(); i < count; i++) {
                        Buttons button = sheet.getButtons(i);
                        ButtonRenderer buttonRendererOfSheet = button.getButtonRenderer();
                        NavigationEndpoint uploadEndpoint = buttonRendererOfSheet.getNavigationEndpoint();
                        if (!button.hasButtonRenderer() || !uploadEndpoint.hasShortsCreationEndpoint()) {
                            continue;
                        }

                        NavigationEndpoint creationModesEndpoint = openInCreationModes(uploadEndpoint);
                        sheetBuilder.setButtons(i, button.toBuilder().setButtonRenderer(
                                buttonRendererOfSheet.toBuilder().setNavigationEndpoint(creationModesEndpoint)));
                        replaced = true;
                    }

                    // Nothing is changed if the create button has no upload button.
                    if (replaced) {
                        CreationEntrySheetEndpoint creationModesSheetEndpoint = sheetEndpoint.toBuilder()
                                .setButtonSheetSupportedRenderers(sheetEndpoint.getButtonSheetSupportedRenderers().toBuilder()
                                        .setButtonSheetRenderer(sheetBuilder))
                                .build();
                        buttonRenderer = parseWithRegistry(buttonRenderer, renderer.toBuilder()
                                        .setNavigationEndpoint(endpoint.toBuilder().setCreationEntrySheetEndpoint(creationModesSheetEndpoint))
                                        .build().toByteArray());
                        Logger.printDebug(() -> "Toolbar create button opens the upload in the creation modes");
                    }
                }

                if (SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON) {
                    toolbarCreateButton = buttonRenderer;
                }
            } else if (SWAP_CREATE_WITH_NOTIFICATIONS_BUTTON && Utils.equalsAny(iconName, NOTIFICATION_BUTTON_ENUMS)
                    && notificationsTabCreated && !HIDE_NAVIGATION_BAR && !Settings.HIDE_NOTIFICATIONS_BUTTON.get()) {
                MessageLite createButton = toolbarCreateButton;
                if (createButton != null) {
                    return createButton;
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getToolbarButtonRenderer failure", ex);
        }
        return buttonRenderer;
    }

    /**
     * Injection point.
     * Called when a toolbar button is added to the menu of a toolbar, on any page. The Settings button
     * of the account page is not in the toolbar buttons of {@link #modifyToolbarButtons(List)},
     * as that page gets its toolbar buttons from its own response.
     */
    public static void hideToolbarSettingsButton(MenuItem menuItem, MessageLite buttonRenderer) {
        if (!HIDE_TOOLBAR_SETTINGS_BUTTON) return;

        try {
            ButtonRenderer renderer = ButtonRenderer.parseFrom(buttonRenderer.toByteArray());
            // The Settings button of Morphe has the same icon.
            if (!renderer.getIsMorpheButton() && NavigationBar.NavigationButton.SETTINGS.ytEnumNames.contains(
                    renderer.getIcon().getYtIconType().name())) {
                menuItem.setVisible(false);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideToolbarSettingsButton failure", ex);
        }
    }

    /**
     * Injection point.
     * The create button does not show the new content count of the notifications button it replaced.
     *
     * @param countIds The ids of the pages whose new content count the button shows.
     */
    public static List<String> getToolbarButtonCountIds(MessageLite buttonRenderer, List<String> countIds) {
        return buttonRenderer == toolbarCreateButton ? new ArrayList<>() : countIds;
    }

    /**
     * Injection point.
     */
    public static void modifyToolbarButtons(List<MessageLite> rawButtonList) {
        if (rawButtonList == null || rawButtonList.isEmpty()) return;

        try {
            // Keep a native message for parsing even if every stock button is hidden.
            MessageLite template = rawButtonList.get(0);
            boolean addYou = MOVE_YOU_BUTTON_TO_TOOLBAR;
            for (int i = rawButtonList.size() - 1; i >= 0; i--) {
                MessageLite msg = rawButtonList.get(i);
                Buttons buttons = Buttons.parseFrom(msg.toByteArray());

                if (buttons.hasButtonRenderer() && buttons.getButtonRenderer().hasIcon()) {
                    String iconName = buttons.getButtonRenderer().getIcon().getYtIconType().name();

                    if (addYou && ClassicSubscriptionsLayoutPatch.LIBRARY_BROWSE_ID.equals(
                            getToolbarButtonId(buttons.getButtonRenderer()))) {
                        addYou = false;
                    }

                    boolean isCreate = Utils.equalsAny(iconName, CREATE_BUTTON_ENUMS);
                    boolean isNotification = Utils.equalsAny(iconName, NOTIFICATION_BUTTON_ENUMS);
                    boolean isSearch = NavigationBar.NavigationButton.SEARCH.ytEnumNames.contains(iconName);
                    // The Settings button of Morphe is added after this, so only the button of the app is removed.
                    boolean isSettings = NavigationBar.NavigationButton.SETTINGS.ytEnumNames.contains(iconName);

                    // The wide search bar and the search button of the navigation bar open the search
                    // with a click on this button, which is hidden by its view. Without the button
                    // the search is opened with an intent, and then the back arrow of the search does nothing.
                    if ((HIDE_TOOLBAR_CREATE_BUTTON && isCreate) ||
                            (HIDE_TOOLBAR_NOTIFICATION_BUTTON && isNotification) ||
                            (HIDE_TOOLBAR_SETTINGS_BUTTON && isSettings) ||
                            (HIDE_TOOLBAR_SEARCH_BUTTON && isSearch && !WIDE_SEARCHBAR_ENABLED && !SHOW_SEARCH_BUTTON)) {
                        rawButtonList.remove(i);
                    }
                }
            }
            if (addYou) {
                // The Cairo account icon has no toolbar drawable on some versions.
                // Use a fresh renderer so no command or badge from another button is inherited.
                ButtonRendererAccessibilityData label = ButtonRendererAccessibilityData.newBuilder()
                        .setLabel(str("morphe_you_button")).build();
                Buttons you = Buttons.newBuilder().setButtonRenderer(ButtonRenderer.newBuilder()
                        .setIcon(Icon.newBuilder().setYtIconType(YTIconType.ACCOUNT_CIRCLE))
                        .setNavigationEndpoint(NavigationEndpoint.newBuilder().setBrowseEndpoint(
                                BrowseEndpoint.newBuilder().setBrowseId(ClassicSubscriptionsLayoutPatch.LIBRARY_BROWSE_ID)))
                        .setButtonRendererAccessibilityData(label)
                        .setRendererAccessibilityData(RendererAccessibilityData.newBuilder()
                                .setButtonRendererAccessibilityData(label))).build();
                rawButtonList.add(parseWithRegistry(template, you.toByteArray()));
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to modify toolbar buttons", ex);
        }
    }

    /**
     * Injection point.
     */
    @Nullable
    public static byte[] createToolbarSettingsButton(List<MessageLite> rawButtonList) {
        if (!SHOW_TOOLBAR_SETTINGS_BUTTON || rawButtonList == null || rawButtonList.isEmpty()) return null;
        try {
            for (MessageLite msg : rawButtonList) {
                try {
                    Buttons originalButtons = Buttons.parseFrom(msg.toByteArray());

                    if (originalButtons.hasButtonRenderer() && originalButtons.getButtonRenderer().hasIcon()) {
                        ButtonRenderer.Builder renderer = originalButtons.getButtonRenderer().toBuilder();

                        // Replace the accessibility label of the copied button.
                        ButtonRendererAccessibilityData accessibilityData = ButtonRendererAccessibilityData
                                .newBuilder().setLabel(str("settings")).build();
                        renderer.setButtonRendererAccessibilityData(accessibilityData);
                        renderer.setRendererAccessibilityData(RendererAccessibilityData.newBuilder()
                                .setButtonRendererAccessibilityData(accessibilityData).build());

                        renderer.clearIcon();
                        renderer.setIcon(Icon.newBuilder().setYtIconType(YTIconType.SETTINGS_CAIRO).build());
                        renderer.setIsMorpheButton(true);

                        return originalButtons.toBuilder().setButtonRenderer(renderer.build()).build().toByteArray();
                    }
                } catch (Exception ex) {
                    // Another button of the list can still be copied.
                    Logger.printDebug(() -> "Could not copy a toolbar button for the settings button", ex);
                }
            }
        } catch (Exception e) {
            Logger.printException(() -> "Failed to create toolbar settings button", e);
        }
        return null;
    }

    /**
     * @return ID of the toolbar button: the page it opens, or its icon.
     */
    private static String getToolbarButtonId(ButtonRenderer buttonRenderer) {
        String iconName = buttonRenderer.getIcon().getYtIconType().name();
        // The Settings button of Morphe is a copy of another button, with its navigation endpoint.
        if (SETTING_BUTTON_ENUM_NAME.equals(iconName)) return iconName;

        String browseId = buttonRenderer.getNavigationEndpoint().getBrowseEndpoint().getBrowseId();
        return browseId.isEmpty() ? iconName : browseId;
    }

    /**
     * Injection point.
     * Called after the hidden buttons are removed and the Settings button is added.
     */
    public static void applyToolbarButtonsOrder(List<MessageLite> rawButtonList) {
        if (rawButtonList == null || rawButtonList.isEmpty()) return;

        try {
            List<String> ids = new ArrayList<>(rawButtonList.size());
            for (MessageLite rawButton : rawButtonList) {
                Buttons buttons = Buttons.parseFrom(rawButton.toByteArray());
                // The chat and notifications buttons can be top bar buttons, which contain their button.
                if (buttons.hasTopbarButtonRenderer()) {
                    buttons = buttons.getTopbarButtonRenderer().getButtons();
                }
                ids.add(buttons.hasButtonRenderer() ? getToolbarButtonId(buttons.getButtonRenderer()) : null);
            }

            // Without an order, the Settings button is the third button, as it was before the order setting.
            // With an order, the toolbar buttons are sorted by getToolbarButtonOrder().
            final int settingsIndex = ids.indexOf(SETTING_BUTTON_ENUM_NAME);
            if (TOOLBAR_BUTTONS_ORDER.isEmpty() && settingsIndex >= 0) {
                final int targetIndex = Math.min(2, ids.size() - 1);
                rawButtonList.add(targetIndex, rawButtonList.remove(settingsIndex));
                ids.add(targetIndex, ids.remove(settingsIndex));
            }

            ids.removeIf(Objects::isNull);
            toolbarButtons = ids;
        } catch (Exception ex) {
            Logger.printException(() -> "applyToolbarButtonsOrder failure", ex);
        }
    }

    /**
     * Injection point.
     * The order of the menu items sets the order of the buttons of every toolbar,
     * including the toolbars that are not created from the toolbar of the guide, such as of the 'You' tab.
     *
     * @param original       Order of the button, from the order the buttons were created in.
     * @param buttonRenderer ButtonRenderer of the toolbar button.
     */
    public static int getToolbarButtonOrder(int original, MessageLite buttonRenderer) {
        try {
            ButtonRenderer renderer = ButtonRenderer.parseFrom(buttonRenderer.toByteArray());
            String id = getToolbarButtonId(renderer);
            ButtonsOrder.discover(Settings.TOOLBAR_BUTTONS_DISCOVERED, discoveredToolbarButtons,
                    id, renderer.getButtonRendererAccessibilityData().getLabel());

            final int rank = TOOLBAR_BUTTONS_ORDER.indexOf(id);
            if (rank >= 0) {
                // The original order is at least 1000, so the buttons in the order setting
                // are before the other buttons.
                return 1000 - TOOLBAR_BUTTONS_ORDER.size() + rank;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "getToolbarButtonOrder failure", ex);
        }
        return original;
    }

    /**
     * Injection point.
     */
    public static void setToolbarSettingsOnClickListener(String enumName, View parentView, ImageView imageView) {
        if (MOVE_YOU_BUTTON_TO_TOOLBAR && imageView != null) {
            final boolean isYouButton = YTIconType.ACCOUNT_CIRCLE.name().equals(enumName);
            Utils.runOnMainThread(() -> YouToolbarButtonIcon.update(imageView, isYouButton));
        }
        if (MOVE_YOU_BUTTON_TO_TOOLBAR && YOU_BUTTON_ACCOUNT_SWITCHER && imageView != null
                && YTIconType.ACCOUNT_CIRCLE.name().equals(enumName)) {
            Utils.runOnMainThread(() -> imageView.setOnLongClickListener(button -> {
                openAccountSwitcher(button);
                return true;
            }));
        }
        if (SHOW_TOOLBAR_SETTINGS_BUTTON && SETTING_BUTTON_ENUM_NAME.equals(enumName)) {
            if (imageView != null) {
                // YouTube tints the toolbar icons white in the Shorts player and may keep that color
                // on the settings button after leaving it, so track it to reset its color.
                Utils.runOnMainThread(() -> ActionBarMenu.addToolbarIcon(imageView));
            }
            Utils.runOnMainThreadDelayed(() -> {
                if (imageView != null) {
                    imageView.setClickable(true);

                    if (TOOLBAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE) {
                        imageView.setOnClickListener(NavigationBarPatch::openMorpheSettings);
                        imageView.setOnLongClickListener(button -> {
                            openYouTubeSettings(button);
                            return true;
                        });
                    } else {
                        imageView.setOnClickListener(NavigationBarPatch::openYouTubeSettings);
                        imageView.setOnLongClickListener(button -> {
                            openMorpheSettings(button);
                            return true;
                        });
                    }
                }
            }, 100);
        }
    }

    private static void openYouTubeSettings(View view) {
        SettingsController settingsController = settingsControllerRef.get();
        if (settingsController != null) {
            settingsController.patch_openYouTubeSettings();
            return;
        }

        Activity activity = Utils.getActivity();
        Context context = activity != null ? activity : view.getContext();

        try {
            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.setPackage(context.getPackageName());
            intent.setClass(context, Shell_SettingsActivity.class);

            if (activity == null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }

            context.startActivity(intent);
        } catch (Exception e) {
            Logger.printException(() -> "Failed to open YouTube settings", e);
        }
    }

    private static void openMorpheSettings(View view) {
        YouTubeActivityHook.openSettings(view.getContext(), null);
    }
}
