/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5254
 *
 * Original hard forked code:
 * https://github.com/ReVanced/revanced-patches/commit/724e6d61b2ecd868c1a9a37d465a688e83a74799
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to Morphe contributions.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.subscriptions.NewEntriesDot;
import app.morphe.extension.music.patches.subscriptions.SubscriptionsFeedPatch;
import app.morphe.extension.music.settings.MusicActivityHook;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.ToolbarButton;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ButtonRenderer;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.InputType;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.NavigationEndpoint;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.PivotBarItemRendererBytes;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ReelExperienceConfig;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ReelPresentation;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ReelWatchEndpoint;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.TextRun;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.VideoType;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;
import app.morphe.extension.shared.patches.ButtonsOrder;
import app.morphe.extension.shared.patches.SettingsButtonMode;

@SuppressWarnings("unused")
public class NavigationBarPatch {
    private static String lastYTNavigationEnumName = "";

    public static void setLastAppNavigationEnum(@Nullable Enum<?> ytNavigationEnumName) {
        if (ytNavigationEnumName != null) {
            lastYTNavigationEnumName = ytNavigationEnumName.name();
        }
    }

    public static void hideNavigationLabel(TextView textview) {
        Utils.hideViewUnderCondition(Settings.HIDE_NAVIGATION_BAR_LABEL.get(), textview);
    }

    public static void hideNavigationButton(View view) {
        // Hide entire navigation bar.
        if (Settings.HIDE_NAVIGATION_BAR.get() && view.getParent() != null) {
            Utils.hideViewUnderCondition(true, (View) view.getParent());
            return;
        }

        if (BACK_OPENS_HOME && NavigationButton.HOME.ytEnumNames.contains(lastYTNavigationEnumName)) {
            homeButton = new WeakReference<>(view);
        }

        // Hide navigation buttons based on their type.
        for (NavigationButton button : NavigationButton.values()) {
            if (button.ytEnumNames.contains(lastYTNavigationEnumName)) {
                Utils.hideViewUnderCondition(button.hidden, view);
                break;
            }
        }
    }

    //
    // Samples, Subscriptions, Downloads and Settings buttons, and the order of the buttons
    //

    private static final String HOME_BUTTON_BROWSE_ID = "FEmusic_home";

    /**
     * Pivot identifier of the Samples tab, which YouTube Music removed from the navigation bar on the server.
     * The app still has the tab, and the server still serves its feed.
     */
    private static final String SAMPLES_BUTTON_BROWSE_ID = "FEmusic_immersive";

    /**
     * Name of the string used as the label of the Samples button.
     */
    private static final String SAMPLES_LABEL_STRING_NAME = "morphe_music_navigation_bar_glass_preview_samples";

    /**
     * Values of the reel watch endpoint of the Samples button of album pages, which opens the Samples player
     * with the Samples feed when it has no video.
     */
    private static final String SAMPLES_REEL_PARAMS = "KgIIAjAJ";
    private static final int SAMPLES_REEL_SEQUENCE_PROVIDER_RPC = 2;
    private static final int SAMPLES_REEL_PAGE_UI_TYPE = 171502;
    private static final int SAMPLES_REEL_PRESENTER_TYPE = 2;
    private static final int SAMPLES_REEL_EXPERIENCE_TYPE = 3;

    /**
     * Browse id of the native Offline Downloads page.
     */
    private static final String DOWNLOADS_BUTTON_BROWSE_ID = "FEmusic_offline";

    /**
     * Name of the string used as the label of the Downloads button.
     */
    private static final String DOWNLOADS_LABEL_STRING_NAME = "morphe_change_start_page_entry_downloads";

    private static final boolean SHOW_NAVIGATION_BAR_SETTINGS_BUTTON =
            Settings.NAVIGATION_BAR_SETTINGS_BUTTON.get() != SettingsButtonMode.OFF;

    /**
     * If a tap of the Settings button opens the Morphe settings and a long press the YouTube Music settings,
     * or the other way around.
     */
    private static final boolean NAVIGATION_BAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE =
            Settings.NAVIGATION_BAR_SETTINGS_BUTTON.get() == SettingsButtonMode.MORPHE_SETTINGS;

    /**
     * Browse id of the Settings button of the navigation bar, which has no page.
     */
    private static final String SETTINGS_BUTTON_BROWSE_ID = "morphe_settings";

    /**
     * Pivot identifier of the Library tab.
     */
    private static final String LIBRARY_BUTTON_BROWSE_ID = "FEmusic_library_landing";

    private static final int BUTTON_ICON_ID = ResourceUtils.getIdIdentifier("icon");

    /**
     * Icon of the Subscriptions button, which is filled if the button is selected.
     * The icon the app has for it is the one of YouTube.
     */
    private static final int SUBSCRIPTIONS_ICON_ID =
            ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "morphe_music_subscriptions");

    private static WeakReference<ImageView> subscriptionsIcon = new WeakReference<>(null);

    /**
     * Filled download icon shown when the Downloads navigation button is selected.
     */
    private static final int FILLED_DOWNLOAD_ICON_ID =
            ResourceUtils.getIdentifier(ResourceType.DRAWABLE, "yt_fill_download_white_24");

    private static WeakReference<View> downloadsButton = new WeakReference<>(null);
    private static WeakReference<ImageView> downloadsIcon = new WeakReference<>(null);
    private static WeakReference<ImageView> libraryIcon = new WeakReference<>(null);
    private static WeakReference<Object> navigationIconsController = new WeakReference<>(null);
    private static String lastActiveBrowseId = "";
    private static boolean downloadsPageActive;

    /**
     * Name of the app string used as the label of the Settings buttons.
     */
    private static final String SETTINGS_LABEL_STRING_NAME = "settings";

    /**
     * Order of the navigation buttons, as their ids. Empty to keep the order of the server.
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
     * Id and label of a navigation button.
     */
    private record NavigationButtonInfo(String id, String label) {}

    /**
     * Injection point.
     * Adds the Samples button after the Home button, the Subscriptions button before the Library button, the
     * Downloads and Settings buttons after the other buttons of the navigation bar, and sorts the buttons
     * in the order of the order setting.
     *
     * @param buttonFactory The object that holds the list of navigation buttons. Since 9.50 it
     *                      also creates the proto messages.
     * @param buttons       Proto messages of the navigation buttons.
     */
    public static List<Object> addNavigationButtons(Object buttonFactory, List<Object> buttons) {
        final boolean restoreSamples = Settings.RESTORE_NAVIGATION_BAR_SAMPLES_TAB.get()
                && !Settings.HIDE_NAVIGATION_BAR_SAMPLES_BUTTON.get();
        final boolean showSubscriptions = Settings.SHOW_NAVIGATION_BAR_SUBSCRIPTIONS_BUTTON.get();
        final boolean showDownloads = Settings.SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON.get();

        try {
            List<Object> newButtons = new ArrayList<>(buttons);
            if (restoreSamples) {
                addSamplesButton(buttonFactory, newButtons);
            }
            if (showSubscriptions) {
                final int libraryIndex = indexOfButton(newButtons, LIBRARY_BUTTON_BROWSE_ID);
                newButtons.add(libraryIndex < 0 ? newButtons.size() : libraryIndex,
                        createNavigationButton(buttonFactory, SubscriptionsFeedPatch.BROWSE_ID,
                                str(SubscriptionsFeedPatch.TITLE_STRING_NAME), YTIconType.SUBSCRIPTIONS_VALUE));
            }
            if (showDownloads) {
                newButtons.add(createNavigationButton(buttonFactory, DOWNLOADS_BUTTON_BROWSE_ID,
                        str(DOWNLOADS_LABEL_STRING_NAME), YTIconType.OFFLINE_DOWNLOAD_VALUE));
            }
            if (SHOW_NAVIGATION_BAR_SETTINGS_BUTTON) {
                newButtons.add(createNavigationButton(buttonFactory, SETTINGS_BUTTON_BROWSE_ID,
                        str(SETTINGS_LABEL_STRING_NAME), YTIconType.SETTINGS_VALUE));
            }

            String[] ids = new String[newButtons.size()];
            for (int i = 0; i < ids.length; i++) {
                NavigationButtonInfo info = getNavigationButtonInfo(newButtons.get(i));
                if (info == null) continue;

                ids[i] = info.id();
                ButtonsOrder.discover(Settings.NAVIGATION_BUTTONS_DISCOVERED, discoveredNavigationButtons,
                        info.id(), info.label());
            }
            navigationButtons = ButtonsOrder.sort(newButtons, ids, NAVIGATION_BUTTONS_ORDER);

            return newButtons;
        } catch (Exception ex) {
            Logger.printException(() -> "addNavigationButtons failure", ex);
            return buttons;
        }
    }

    /**
     * Adds the Samples button after the Home button, or first if there is no Home button,
     * unless the server sends the Samples button.
     * <p>
     * The app opens Samples in its reel player and not as a browse page, so the browse endpoint the factory
     * gives the button is replaced with a reel watch endpoint, which shows the player as the Samples tab.
     */
    private static void addSamplesButton(Object buttonFactory, List<Object> buttons) throws Exception {
        if (indexOfButton(buttons, SAMPLES_BUTTON_BROWSE_ID) >= 0) return;

        MessageLite button = (MessageLite) createNavigationButton(buttonFactory, SAMPLES_BUTTON_BROWSE_ID,
                str(SAMPLES_LABEL_STRING_NAME), YTIconType.TAB_SAMPLES_VALUE);

        NavigationEndpoint endpoint = NavigationEndpoint.newBuilder()
                .setReelWatchEndpoint(ReelWatchEndpoint.newBuilder()
                        .setParams(SAMPLES_REEL_PARAMS)
                        .setSequenceProvider(SAMPLES_REEL_SEQUENCE_PROVIDER_RPC)
                        .setInputType(InputType.REEL_WATCH_INPUT_TYPE_SEEDLESS)
                        .setPageUiType(SAMPLES_REEL_PAGE_UI_TYPE)
                        .setParentTabIdentifier(SAMPLES_BUTTON_BROWSE_ID)
                        .setVideoType(VideoType.REEL_VIDEO_TYPE_MUSIC_SAMPLES)
                        .setPresentation(ReelPresentation.newBuilder()
                                .setPresenterType(SAMPLES_REEL_PRESENTER_TYPE))
                        .setExperienceConfig(ReelExperienceConfig.newBuilder()
                                .setExperienceType(SAMPLES_REEL_EXPERIENCE_TYPE)))
                .build();
        byte[] renderer = PivotBarItemRendererBytes.parseFrom(button.toByteArray()).toBuilder()
                .setNavigationEndpoint(endpoint.toByteString())
                .build().toByteArray();

        buttons.add(indexOfButton(buttons, HOME_BUTTON_BROWSE_ID) + 1, parseWithRegistry(button, renderer));
    }

    /**
     * @return The index of the button, or -1 if there is none.
     */
    private static int indexOfButton(List<Object> buttons, String id) {
        for (int i = 0, size = buttons.size(); i < size; i++) {
            NavigationButtonInfo info = getNavigationButtonInfo(buttons.get(i));
            if (info != null && id.equals(info.id())) return i;
        }
        return -1;
    }

    /**
     * Parses a message with the extension registry. The endpoints are extensions of the command,
     * which are lost if the message is parsed without the registry.
     *
     * @param message Message of the class to parse.
     */
    @SuppressWarnings({"SameReturnValue", "unused"})
    private static MessageLite parseWithRegistry(MessageLite message, byte[] bytes) {
        return null; // Modified during patching.
    }

    /**
     * @param button PivotBarItemRenderer proto of a navigation button.
     * @return The pivot identifier and the title of the button.
     */
    @Nullable
    private static NavigationButtonInfo getNavigationButtonInfo(Object button) {
        if (!(button instanceof MessageLite message)) return null;

        try {
            PivotBarItemRendererBytes renderer = PivotBarItemRendererBytes.parseFrom(message.toByteArray());
            if (renderer.getPivotIdentifier().isEmpty()) return null;

            StringBuilder label = new StringBuilder();
            for (TextRun run : renderer.getTitle().getRunsList()) {
                label.append(run.getText());
            }
            return new NavigationButtonInfo(renderer.getPivotIdentifier(), label.toString());
        } catch (Exception ex) {
            Logger.printException(() -> "getNavigationButtonInfo failure", ex);
            return null;
        }
    }

    /**
     * Method is modified during patching to create the navigation button proto with the factory of the app.
     * Before 9.50 the factory is static and buttonFactory is not used.
     */
    @SuppressWarnings({"SameParameterValue", "unused"})
    private static Object createNavigationButton(Object buttonFactory, String browseId, String label, int iconType) {
        throw new UnsupportedOperationException();
    }

    /**
     * Method is modified during patching to refresh the navigation bar button icons.
     */
    private static void updateNavigationButtonIcons(Object controller, String activeBrowseId) {
        throw new UnsupportedOperationException();
    }

    /**
     * Injection point.
     * Called for every navigation button, after {@link #setLastAppNavigationEnum(Enum)}.
     */
    public static void setNavigationSubscriptionsButton(View view) {
        if (!YTIconType.SUBSCRIPTIONS.name().equals(lastYTNavigationEnumName)) return;

        ImageView icon = view.findViewById(BUTTON_ICON_ID);
        icon.setImageResource(SUBSCRIPTIONS_ICON_ID);
        subscriptionsIcon = new WeakReference<>(icon);
        NewEntriesDot.setButtonIcon(icon);
    }

    /**
     * Injection point.
     * Called for every navigation button, after {@link #setLastAppNavigationEnum(Enum)}.
     * Tracks the Downloads and Library buttons so selection shifts to Downloads only when
     * the Downloads button is visible in the navigation bar.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void setNavigationDownloadsButton(View view) {
        if (!Settings.SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON.get()) return;

        final boolean isDownloads = YTIconType.OFFLINE_DOWNLOAD.name().equals(lastYTNavigationEnumName);
        final boolean isLibrary = NavigationButton.LIBRARY.ytEnumNames.contains(lastYTNavigationEnumName);
        if (!isDownloads && !isLibrary) return;

        try {
            ImageView icon = BUTTON_ICON_ID == 0 ? null : view.findViewById(BUTTON_ICON_ID);
            if (isDownloads) {
                downloadsButton = new WeakReference<>(view);
                downloadsIcon = new WeakReference<>(icon);
            } else {
                libraryIcon = new WeakReference<>(icon);
            }

            view.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_UP
                        && event.getX() >= 0 && event.getX() < v.getWidth()
                        && event.getY() >= 0 && event.getY() < v.getHeight()) {
                    setDownloadsPageActive(isDownloads);
                }
                return false;
            });
        } catch (Exception ex) {
            Logger.printException(() -> "setNavigationDownloadsButton failure", ex);
        }
    }

    /**
     * Injection point.
     * Records the navigation icon controller and updates whether the Downloads page is active.
     */
    public static void onNavigationButtonIconsUpdated(Object controller, @Nullable String activeBrowseId) {
        if (!Settings.SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON.get()) return;

        navigationIconsController = new WeakReference<>(controller);
        if (activeBrowseId != null) {
            lastActiveBrowseId = activeBrowseId;
            if (DOWNLOADS_BUTTON_BROWSE_ID.equals(activeBrowseId)) {
                downloadsPageActive = true;
            } else if (!LIBRARY_BUTTON_BROWSE_ID.equals(activeBrowseId)) {
                downloadsPageActive = false;
            }
        }
    }

    /**
     * Injection point.
     * Called when the Offline Downloads page toolbar is bound.
     */
    public static void onOfflinePageShown() {
        if (!Settings.SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON.get()) return;

        setDownloadsPageActive(true);
    }

    /**
     * Injection point.
     * Called when a non-offline page toolbar is bound.
     */
    public static void onNonOfflinePageShown() {
        if (!Settings.SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON.get()) return;

        setDownloadsPageActive(false);
    }

    private static void setDownloadsPageActive(boolean active) {
        if (downloadsPageActive == active) return;
        downloadsPageActive = active;

        Object controller = navigationIconsController.get();
        if (controller != null && !lastActiveBrowseId.isEmpty()) {
            try {
                updateNavigationButtonIcons(controller, lastActiveBrowseId);
            } catch (Exception ex) {
                Logger.printException(() -> "updateNavigationButtonIcons failure", ex);
            }
        }
    }

    private static boolean isDownloadsSelected() {
        if (!downloadsPageActive || !Settings.SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON.get()) {
            return false;
        }
        View downloadsTab = downloadsButton.get();
        return downloadsTab != null && downloadsTab.getVisibility() == View.VISIBLE;
    }

    /**
     * Injection point.
     * Shifts selection from Library to Downloads when Downloads is open and visible in the bar.
     */
    public static boolean overrideNavigationButtonSelected(ImageView icon, boolean selected) {
        if (!isDownloadsSelected()) return selected;
        if (icon == downloadsIcon.get()) return true;
        if (icon == libraryIcon.get()) return false;
        return selected;
    }

    /**
     * Injection point.
     * Called for the icon of every navigation button when the app shows which button is selected.
     */
    public static void setNavigationButtonSelected(View icon, boolean selected) {
        if (icon != subscriptionsIcon.get()) return;

        icon.setSelected(selected);
        if (selected) NewEntriesDot.update();
    }

    /**
     * Injection point.
     * Called after {@link #setNavigationButtonSelected(View, boolean)}.
     *
     * @param iconId The icon of the app.
     */
    public static int getNavigationButtonIcon(ImageView icon, int iconId) {
        if (icon == subscriptionsIcon.get()) return SUBSCRIPTIONS_ICON_ID;
        if (FILLED_DOWNLOAD_ICON_ID != 0 && icon == downloadsIcon.get() && isDownloadsSelected()) {
            return FILLED_DOWNLOAD_ICON_ID;
        }
        return iconId;
    }

    /**
     * Injection point.
     * Called for every navigation button, after {@link #setLastAppNavigationEnum(Enum)}.
     * The touches of the Settings button are handled here and not by the navigation bar,
     * so the navigation bar does not select the button, which has no page.
     */
    @SuppressLint("ClickableViewAccessibility")
    public static void setNavigationSettingsButton(View view) {
        if (!SHOW_NAVIGATION_BAR_SETTINGS_BUTTON || !YTIconType.SETTINGS.name().equals(lastYTNavigationEnumName)) {
            return;
        }

        MusicGlassNavigationBar.settingsButtonCreated(view);

        try {
            GestureDetector detector = new GestureDetector(view.getContext(), new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onSingleTapUp(@NonNull MotionEvent event) {
                    openSettings(view.getContext(), NAVIGATION_BAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE);
                    return true;
                }

                @Override
                public void onLongPress(@NonNull MotionEvent event) {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                    openSettings(view.getContext(), !NAVIGATION_BAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE);
                }
            });

            view.setOnTouchListener((v, event) -> {
                final int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    v.drawableHotspotChanged(event.getX(), event.getY());
                    v.setPressed(true);
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    v.setPressed(false);
                }
                detector.onTouchEvent(event);
                return true;
            });

            // Accessibility services click the button without touches, which would select it.
            view.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override
                public boolean performAccessibilityAction(@NonNull View host, int action, @Nullable Bundle args) {
                    if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                        openSettings(host.getContext(), NAVIGATION_BAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE);
                        return true;
                    }
                    return super.performAccessibilityAction(host, action, args);
                }
            });
        } catch (Exception ex) {
            Logger.printException(() -> "setNavigationSettingsButton failure", ex);
        }
    }

    /**
     * @param morpheSettings If the Morphe settings are opened, otherwise the YouTube Music settings.
     */
    private static void openSettings(Context context, boolean morpheSettings) {
        if (morpheSettings) {
            MusicActivityHook.openSettings(context);
        } else {
            MusicActivityHook.openYouTubeMusicSettings(context);
        }
    }

    private enum NavigationButton {
        HOME(
                List.of(
                        "TAB_HOME"
                ),
                Settings.HIDE_NAVIGATION_BAR_HOME_BUTTON.get()
        ),
        SAMPLES(
                List.of(
                        "TAB_SAMPLES"
                ),
                Settings.HIDE_NAVIGATION_BAR_SAMPLES_BUTTON.get()
        ),
        EXPLORE(
                List.of(
                        "TAB_EXPLORE"
                ),
                Settings.HIDE_NAVIGATION_BAR_EXPLORE_BUTTON.get()
        ),
        LIBRARY(
                List.of(
                        "LIBRARY_MUSIC",
                        "TAB_BOOKMARK" // YouTube Music 8.24+
                ),
                Settings.HIDE_NAVIGATION_BAR_LIBRARY_BUTTON.get()
        ),
        UPGRADE(
                List.of(
                        "TAB_MUSIC_PREMIUM"
                ),
                Settings.HIDE_NAVIGATION_BAR_UPGRADE_BUTTON.get()
        );

        private final List<String> ytEnumNames;
        private final boolean hidden;

        NavigationButton(List<String> ytEnumNames, boolean hidden) {
            this.ytEnumNames = ytEnumNames;
            this.hidden = hidden;
        }
    }

    //
    // Back
    //

    /**
     * Added to the class that has the back callback of the app.
     */
    public interface BackCallback {
        /**
         * Enables the callback if back opens a page. Otherwise back closes the app.
         */
        void patch_updateBackCallback();
    }

    /**
     * Time to go back again on the Home tab, which closes the app.
     */
    private static final long BACK_AGAIN_MILLISECONDS = 3_000;

    private static final boolean BACK_OPENS_HOME = Settings.BACK_OPENS_HOME.get()
            && !Settings.HIDE_NAVIGATION_BAR_HOME_BUTTON.get();

    private static WeakReference<BackCallback> backCallback = new WeakReference<>(null);

    /**
     * Not set if the navigation bar is hidden. Back is not changed then.
     */
    private static WeakReference<View> homeButton = new WeakReference<>(null);

    private static boolean homeButtonSelected = true;

    /**
     * If there is a page to go back to, when the back callback was updated last.
     */
    private static boolean hasPreviousPage;

    /**
     * If back closes the app on the first page of the Home tab, as it was already used once.
     */
    private static boolean backClosesApp;

    private static final Runnable backAgainTimeout = () -> {
        backClosesApp = false;
        updateBackCallback();
    };

    /**
     * Injection point.
     * Called for every button when the app shows which one is selected, also if it was not tapped.
     *
     * @param id         Pivot identifier of the button.
     * @param selectedId Pivot identifier of the selected button.
     */
    public static void setSelectedButton(String id, String selectedId) {
        if (!BACK_OPENS_HOME || !id.equals(selectedId)) return;

        homeButtonSelected = id.equals(HOME_BUTTON_BROWSE_ID);
        // The Home tab can also be opened with its button, and then back must be used twice again.
        if (!homeButtonSelected) backClosesApp = false;
        // After the app closed the pages of the last tab.
        Utils.runOnMainThread(NavigationBarPatch::updateBackCallback);
    }

    private static void updateBackCallback() {
        BackCallback callback = backCallback.get();
        if (callback != null) callback.patch_updateBackCallback();
    }

    /**
     * Injection point.
     *
     * @param enabled If there is a page to go back to.
     */
    public static boolean isBackCallbackEnabled(BackCallback callback, boolean enabled) {
        if (!BACK_OPENS_HOME) return enabled;

        backCallback = new WeakReference<>(callback);
        hasPreviousPage = enabled;
        View homeTab = homeButton.get();
        if (homeTab == null) return enabled;

        // The app was in the background.
        if (!homeTab.hasWindowFocus()) backClosesApp = false;
        return enabled || !homeButtonSelected || !backClosesApp;
    }

    /**
     * Injection point.
     *
     * @return If the app must not go back.
     */
    public static boolean onBack() {
        if (!BACK_OPENS_HOME) return false;

        try {
            View homeTab = homeButton.get();
            if (homeTab == null) return false;

            homeTab.removeCallbacks(backAgainTimeout);
            // Older app versions do not update the callback when a page is opened.
            updateBackCallback();
            if (hasPreviousPage) {
                // The Search tab is a page above the last tab, so this can also open the Home tab.
                backClosesApp = !homeButtonSelected;
                return false;
            }

            backClosesApp = true;
            if (!homeButtonSelected) {
                return homeTab.performClick();
            }

            Utils.showToastShort(str("morphe_music_back_opens_home_toast"));
            updateBackCallback();
            homeTab.postDelayed(backAgainTimeout, BACK_AGAIN_MILLISECONDS);
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "onBack failure", ex);
            return false;
        }
    }

    //
    // Toolbar
    //

    private static final boolean SHOW_TOOLBAR_SETTINGS_BUTTON =
            Settings.TOOLBAR_SETTINGS_BUTTON.get() != SettingsButtonMode.OFF;

    private static final boolean TOOLBAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE =
            Settings.TOOLBAR_SETTINGS_BUTTON.get() == SettingsButtonMode.MORPHE_SETTINGS;

    /**
     * Menu item of the Settings button of the toolbar, added to the menu resource during patching.
     */
    private static final int SETTINGS_MENU_ITEM_ID = ResourceUtils.getIdIdentifier("morphe_settings_menu_item");

    /**
     * Hidden offline settings item of the toolbar, which has the gear icon of the app.
     */
    private static final int OFFLINE_SETTINGS_MENU_ITEM_ID = ResourceUtils.getIdIdentifier("offline_settings_menu_item");

    /**
     * Gear icon of the app, in the style of the other toolbar icons, such as bold icons.
     */
    @Nullable
    private static Drawable.ConstantState toolbarSettingsIcon;

    /**
     * Injection point.
     * Called after the menu of the toolbar is inflated and the app set the icons of its items,
     * and after a page added its buttons from the server, which can remove all the buttons of the menu first.
     */
    public static void showToolbarSettingsButton(Menu menu) {
        if (!SHOW_TOOLBAR_SETTINGS_BUTTON) return;

        try {
            MenuItem offlineSettingsItem = menu.findItem(OFFLINE_SETTINGS_MENU_ITEM_ID);
            Drawable icon = offlineSettingsItem == null ? null : offlineSettingsItem.getIcon();
            if (icon != null) {
                toolbarSettingsIcon = icon.getConstantState();
            }

            ToolbarButton.show(menu, SETTINGS_MENU_ITEM_ID, str(SETTINGS_LABEL_STRING_NAME),
                    NavigationBarPatch::createToolbarSettingsButton);
        } catch (Exception ex) {
            Logger.printException(() -> "showToolbarSettingsButton failure", ex);
        }
    }

    private static View createToolbarSettingsButton(Activity activity) {
        ImageView button = ToolbarButton.create(activity, SETTINGS_MENU_ITEM_ID, str(SETTINGS_LABEL_STRING_NAME));
        Drawable.ConstantState icon = toolbarSettingsIcon;
        if (icon != null) {
            button.setImageDrawable(icon.newDrawable(activity.getResources()));
        } else {
            button.setImageResource(ResourceUtils.getDrawableIdentifier("yt_outline_gear_white_24"));
        }
        button.setOnClickListener(v -> openSettings(v.getContext(), TOOLBAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE));
        button.setOnLongClickListener(v -> {
            openSettings(v.getContext(), !TOOLBAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE);
            return true;
        });
        return button;
    }

    /**
     * Injection point.
     * Called only for the activity button, as the same top bar button class also builds other
     * buttons, such as the search button on artist pages.
     */
    public static void hideActivityButton(View view) {
        if (view.getParent() instanceof ViewGroup viewGroup) {
            Utils.hideViewBy0dpUnderCondition(Settings.HIDE_ACTIVITY_BUTTON, viewGroup);
        }
    }

    /**
     * Injection point.
     * The server sends the top bar buttons without an id, so the Ask Music button and
     * the Samples button of artist and album pages are told apart by their icons.
     */
    public static void hideTopBarButton(View view, Object renderer) {
        final boolean hideAskMusic = Settings.HIDE_ASK_MUSIC_BUTTON.get();
        final boolean hideSamples = Settings.HIDE_SAMPLES_BUTTON.get();
        if ((!hideAskMusic && !hideSamples) || !(renderer instanceof MessageLite message)) {
            return;
        }
        try {
            YTIconType icon = ButtonRenderer.parseFrom(message.toByteArray()).getIcon().getYtIconType();
            final boolean hide = (hideAskMusic && icon == YTIconType.SPARK)
                    || (hideSamples && icon == YTIconType.TAB_SAMPLES);
            if (hide && view.getParent() instanceof ViewGroup viewGroup) {
                Utils.hideViewBy0dpUnderCondition(true, viewGroup);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "hideTopBarButton failure", ex);
        }
    }

    /**
     * Injection point.
     * Without a renderer the app hides the Ask Music buttons of the player, miniplayer and fullscreen.
     */
    @Nullable
    public static Object hidePlayerAskMusicButton(@Nullable Object renderer) {
        return Settings.HIDE_ASK_MUSIC_BUTTON.get() ? null : renderer;
    }

    /**
     * Injection point
     */
    public static int hideCastButton(int original) {
        return Settings.HIDE_CAST_BUTTON.get() ? View.GONE : original;
    }

    /**
     * Injection point
     */
    public static void hideCastButton(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_CAST_BUTTON, view);
    }

    /**
     * Injection point
     */
    public static boolean hideHistoryButton(boolean original) {
        return original && !Settings.HIDE_HISTORY_BUTTON.get();
    }

    /**
     * Injection point
     */
    public static void hideSearchButton(View view) {
        if (Settings.HIDE_SEARCH_BUTTON.get()) {
            Utils.hideViewBy0dpUnderCondition(true, view);
        }
    }

    /**
     * Injection point
     */
    public static void hideSoundSearchButton(View view) {
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_SOUND_SEARCH_BUTTON, view);
    }

    /**
     * Injection point
     */
    public static void hideVoiceSearchButton(View view) {
        // The app changes the visibility of this button while typing, so it is hidden by size.
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_VOICE_SEARCH_BUTTON, view);
    }
}
