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
import android.view.LayoutInflater;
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

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.MessageLite;
import com.google.protobuf.WireFormat;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.settings.MusicActivityHook;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.innertube.GuideResponseOuterClass.ButtonRenderer;
import app.morphe.extension.shared.innertube.IconOuterClass.YTIconType;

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

        // Hide navigation buttons based on their type.
        for (NavigationButton button : NavigationButton.values()) {
            if (button.ytEnumNames.contains(lastYTNavigationEnumName)) {
                Utils.hideViewUnderCondition(button.hidden, view);
                break;
            }
        }
    }

    //
    // Downloads, Settings, and button ordering
    //

    /**
     * Browse id and localized label of a navigation button.
     */
    public record NavButtonInfo(String id, String label) {}

    private static final int PIVOT_BAR_ITEM_RENDERER_FIELD = 117501096;
    private static final int BROWSE_ENDPOINT_FIELD = 48687626;
    private static final int ACCESSIBILITY_DATA_FIELD = 75730170;

    private static final Map<Object, NavButtonInfo> parsedButtonCache =
            Collections.synchronizedMap(new IdentityHashMap<>());

    /**
     * Browse id of the native Offline Downloads page.
     */
    private static final String DOWNLOADS_BUTTON_BROWSE_ID = "FEmusic_offline";

    /**
     * Name of the string used as the label of the Downloads button.
     */
    private static final String DOWNLOADS_LABEL_STRING_NAME = "morphe_change_start_page_entry_downloads";

    private static final boolean SHOW_NAVIGATION_BAR_SETTINGS_BUTTON = Settings.SHOW_NAVIGATION_BAR_SETTINGS_BUTTON.get();

    /**
     * If a tap of the Settings button opens the Morphe settings and a long press the YouTube Music settings,
     * or the other way around.
     */
    private static final boolean NAVIGATION_BAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE =
            Settings.SHOW_NAVIGATION_BAR_SETTINGS_BUTTON_TYPE.get();

    /**
     * Browse id of the Settings button of the navigation bar, which has no page.
     */
    private static final String SETTINGS_BUTTON_BROWSE_ID = "morphe_settings";

    /**
     * Name of the app string used as the label of the Settings buttons.
     */
    private static final String SETTINGS_LABEL_STRING_NAME = "settings";

    /**
     * Injection point.
     * Adds the Downloads and Settings buttons after the other buttons of the navigation bar,
     * records discovered buttons, and applies the user-defined button order.
     *
     * @param buttonFactory The object that holds the list of navigation buttons. Since 9.50 it
     *                      also creates the navigation button protos.
     * @param buttons       Proto messages of the navigation buttons.
     */
    public static List<Object> addNavigationButtons(Object buttonFactory, List<Object> buttons) {
        final boolean showDownloads = Settings.SHOW_NAVIGATION_BAR_DOWNLOADS_BUTTON.get();
        final boolean showSettings = SHOW_NAVIGATION_BAR_SETTINGS_BUTTON;

        try {
            List<Object> newButtons = buttons;
            if (showDownloads || showSettings) {
                newButtons = new ArrayList<>(buttons);
                if (showDownloads) {
                    newButtons.add(createNavigationButton(buttonFactory, DOWNLOADS_BUTTON_BROWSE_ID,
                            str(DOWNLOADS_LABEL_STRING_NAME), YTIconType.OFFLINE_DOWNLOAD_VALUE));
                }
                if (showSettings) {
                    newButtons.add(createNavigationButton(buttonFactory, SETTINGS_BUTTON_BROWSE_ID,
                            str(SETTINGS_LABEL_STRING_NAME), YTIconType.SETTINGS_VALUE));
                }
            }

            discoverNavigationButtons(newButtons);
            return applyNavigationButtonsOrder(newButtons);
        } catch (Exception ex) {
            Logger.printException(() -> "addNavigationButtons failure", ex);
            return buttons;
        }
    }

    /**
     * Extracts the browse identifier and display label from a navigation button proto.
     */
    @Nullable
    private static NavButtonInfo getNavigationButtonInfo(@Nullable Object button) {
        if (!(button instanceof MessageLite message)) {
            return null;
        }
        NavButtonInfo cached = parsedButtonCache.get(button);
        if (cached != null) {
            return cached;
        }
        try {
            NavButtonInfo info = parsePivotBarSupportedRenderers(message.toByteArray());
            if (info != null) {
                parsedButtonCache.put(button, info);
            }
            return info;
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to parse navigation button proto", ex);
            return null;
        }
    }

    @Nullable
    private static NavButtonInfo parsePivotBarSupportedRenderers(byte[] bytes) throws IOException {
        CodedInputStream input = CodedInputStream.newInstance(bytes);
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 0) break;
            int fieldNumber = WireFormat.getTagFieldNumber(tag);
            int wireType = WireFormat.getTagWireType(tag);
            if (fieldNumber == PIVOT_BAR_ITEM_RENDERER_FIELD && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                return parsePivotBarItemRenderer(input.readByteArray());
            } else if (fieldNumber == 1 && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                // Direct PivotBarItemRenderer fallback.
                return parsePivotBarItemRenderer(bytes);
            } else {
                input.skipField(tag);
            }
        }
        return null;
    }

    @Nullable
    private static NavButtonInfo parsePivotBarItemRenderer(byte[] bytes) throws IOException {
        String pivotId = "";
        String endpointBrowseId = "";
        String title = "";
        String accessibilityLabel = "";

        CodedInputStream input = CodedInputStream.newInstance(bytes);
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 0) break;
            int fieldNumber = WireFormat.getTagFieldNumber(tag);
            int wireType = WireFormat.getTagWireType(tag);

            if (wireType != WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                input.skipField(tag);
                continue;
            }

            switch (fieldNumber) {
                case 1 -> pivotId = input.readStringRequireUtf8();
                case 2 -> endpointBrowseId = parseBrowseEndpointId(input.readByteArray());
                case 3 -> title = parseFormattedString(input.readByteArray());
                case 6 -> accessibilityLabel = parseAccessibilityLabel(input.readByteArray());
                default -> input.skipField(tag);
            }
        }

        String id = !pivotId.isEmpty() ? pivotId : endpointBrowseId;
        if (id.isEmpty()) {
            return null;
        }
        String label = !title.isEmpty() ? title : accessibilityLabel;
        return new NavButtonInfo(id, label.isEmpty() ? id : label);
    }

    private static String parseBrowseEndpointId(byte[] bytes) throws IOException {
        CodedInputStream input = CodedInputStream.newInstance(bytes);
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 0) break;
            if (WireFormat.getTagFieldNumber(tag) == BROWSE_ENDPOINT_FIELD
                    && WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                CodedInputStream endpoint = CodedInputStream.newInstance(input.readByteArray());
                while (!endpoint.isAtEnd()) {
                    int innerTag = endpoint.readTag();
                    if (innerTag == 0) break;
                    if (WireFormat.getTagFieldNumber(innerTag) == 2
                            && WireFormat.getTagWireType(innerTag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                        return endpoint.readStringRequireUtf8();
                    }
                    endpoint.skipField(innerTag);
                }
            } else {
                input.skipField(tag);
            }
        }
        return "";
    }

    private static String parseFormattedString(byte[] bytes) throws IOException {
        StringBuilder runsText = new StringBuilder();
        String simpleText = "";
        CodedInputStream input = CodedInputStream.newInstance(bytes);
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 0) break;
            int fieldNumber = WireFormat.getTagFieldNumber(tag);
            int wireType = WireFormat.getTagWireType(tag);
            if (fieldNumber == 1 && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                CodedInputStream run = CodedInputStream.newInstance(input.readByteArray());
                while (!run.isAtEnd()) {
                    int runTag = run.readTag();
                    if (runTag == 0) break;
                    if (WireFormat.getTagFieldNumber(runTag) == 1
                            && WireFormat.getTagWireType(runTag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                        runsText.append(run.readStringRequireUtf8());
                    } else {
                        run.skipField(runTag);
                    }
                }
            } else if (fieldNumber == 4 && wireType == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                simpleText = input.readStringRequireUtf8();
            } else {
                input.skipField(tag);
            }
        }
        return runsText.length() > 0 ? runsText.toString() : simpleText;
    }

    private static String parseAccessibilityLabel(byte[] bytes) throws IOException {
        CodedInputStream input = CodedInputStream.newInstance(bytes);
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 0) break;
            if (WireFormat.getTagFieldNumber(tag) == ACCESSIBILITY_DATA_FIELD
                    && WireFormat.getTagWireType(tag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                CodedInputStream data = CodedInputStream.newInstance(input.readByteArray());
                while (!data.isAtEnd()) {
                    int dataTag = data.readTag();
                    if (dataTag == 0) break;
                    if (WireFormat.getTagFieldNumber(dataTag) == 2
                            && WireFormat.getTagWireType(dataTag) == WireFormat.WIRETYPE_LENGTH_DELIMITED) {
                        return data.readStringRequireUtf8();
                    }
                    data.skipField(dataTag);
                }
            } else {
                input.skipField(tag);
            }
        }
        return "";
    }

    /**
     * Persists discovered navigation button identifiers and localized labels.
     */
    private static void discoverNavigationButtons(List<Object> buttons) {
        Map<String, String> discovered = loadDiscoveredMap();
        boolean changed = false;

        for (Object button : buttons) {
            NavButtonInfo info = getNavigationButtonInfo(button);
            if (info == null || info.id().isEmpty()) {
                continue;
            }
            String existingLabel = discovered.get(info.id());
            if (!info.label().equals(existingLabel)) {
                discovered.put(info.id(), info.label());
                changed = true;
            }
        }

        if (changed) {
            StringBuilder serialized = new StringBuilder();
            for (Map.Entry<String, String> entry : discovered.entrySet()) {
                if (serialized.length() > 0) {
                    serialized.append('\n');
                }
                serialized.append(entry.getKey()).append('\t').append(entry.getValue());
            }
            Settings.NAVIGATION_BUTTONS_DISCOVERED.save(serialized.toString());
        }
    }

    private static Map<String, String> loadDiscoveredMap() {
        Map<String, String> map = new LinkedHashMap<>();
        String raw = Settings.NAVIGATION_BUTTONS_DISCOVERED.get();
        if (raw == null || raw.isEmpty()) {
            return map;
        }
        for (String line : raw.split("\n")) {
            int tab = line.indexOf('\t');
            if (tab > 0) {
                String id = line.substring(0, tab);
                String label = line.substring(tab + 1);
                map.put(id, label);
            }
        }
        return map;
    }

    /**
     * Returns discovered navigation buttons ordered according to {@link Settings#NAVIGATION_BUTTONS_ORDER}.
     */
    public static List<NavButtonInfo> getOrderedNavigationButtons() {
        Map<String, String> discovered = loadDiscoveredMap();
        if (discovered.isEmpty()) {
            // Fallback before the navigation bar has been rendered.
            discovered.put("FEmusic_home", str("morphe_music_navigation_bar_glass_preview_home"));
            discovered.put("FEmusic_immersive", str("morphe_music_navigation_bar_glass_preview_samples"));
            discovered.put("FEmusic_explore", str("morphe_music_navigation_bar_glass_preview_explore"));
            discovered.put("FEmusic_library_landing", str("morphe_music_navigation_bar_glass_preview_library"));
        }

        List<NavButtonInfo> result = new ArrayList<>();
        String orderRaw = Settings.NAVIGATION_BUTTONS_ORDER.get();
        if (orderRaw != null && !orderRaw.isEmpty()) {
            for (String id : orderRaw.split(",")) {
                String label = discovered.remove(id);
                if (label != null) {
                    result.add(new NavButtonInfo(id, label));
                }
            }
        }
        for (Map.Entry<String, String> remaining : discovered.entrySet()) {
            result.add(new NavButtonInfo(remaining.getKey(), remaining.getValue()));
        }
        return result;
    }

    private static List<Object> applyNavigationButtonsOrder(List<Object> list) {
        String orderRaw = Settings.NAVIGATION_BUTTONS_ORDER.get();
        if (orderRaw == null || orderRaw.isEmpty() || list.size() < 2) {
            return list;
        }

        List<String> preferredOrder = Arrays.asList(orderRaw.split(","));
        String[] ids = new String[list.size()];
        List<Integer> positions = new ArrayList<>();

        for (int i = 0; i < list.size(); i++) {
            NavButtonInfo info = getNavigationButtonInfo(list.get(i));
            ids[i] = info != null ? info.id() : null;
            if (ids[i] != null && preferredOrder.indexOf(ids[i]) >= 0) {
                positions.add(i);
            }
        }

        if (positions.size() < 2) {
            return list;
        }

        List<Integer> sortedPositions = new ArrayList<>(positions);
        sortedPositions.sort(Comparator.comparingInt(i -> preferredOrder.indexOf(ids[i])));

        List<Object> reordered = new ArrayList<>(list);
        for (int i = 0; i < positions.size(); i++) {
            reordered.set(positions.get(i), list.get(sortedPositions.get(i)));
        }
        return reordered;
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
    // Toolbar
    //

    private static final boolean SHOW_TOOLBAR_SETTINGS_BUTTON = Settings.SHOW_TOOLBAR_SETTINGS_BUTTON.get();

    private static final boolean TOOLBAR_SETTINGS_BUTTON_TAP_OPENS_MORPHE =
            Settings.SHOW_TOOLBAR_SETTINGS_BUTTON_TYPE.get();

    /**
     * Menu item of the Settings button of the toolbar, added to the menu resource during patching.
     */
    private static final int SETTINGS_MENU_ITEM_ID = ResourceUtils.getIdIdentifier("morphe_settings_menu_item");

    /**
     * Hidden offline settings item of the toolbar, which has the gear icon of the app.
     */
    private static final int OFFLINE_SETTINGS_MENU_ITEM_ID = ResourceUtils.getIdIdentifier("offline_settings_menu_item");

    /**
     * Order of the menu items of the toolbar, the same as the order of the buttons of the app.
     */
    private static final int TOOLBAR_MENU_ITEM_ORDER = 2;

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

            MenuItem item = menu.findItem(SETTINGS_MENU_ITEM_ID);
            if (item == null) {
                item = menu.add(Menu.NONE, SETTINGS_MENU_ITEM_ID, TOOLBAR_MENU_ITEM_ORDER, str(SETTINGS_LABEL_STRING_NAME));
                item.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }

            // A view of its own, as menu items have no long press.
            if (item.getActionView() == null) {
                Activity activity = Utils.getActivity();
                if (activity == null) return;
                item.setActionView(createToolbarSettingsButton(activity));
            }
            item.setVisible(true);
        } catch (Exception ex) {
            Logger.printException(() -> "showToolbarSettingsButton failure", ex);
        }
    }

    /**
     * @return The Settings button of the toolbar, made from the layout of the search button so it looks the same.
     */
    private static View createToolbarSettingsButton(Activity activity) {
        ImageView button = (ImageView) LayoutInflater.from(activity)
                .inflate(ResourceUtils.getLayoutIdentifier("search_button"), null);
        button.setId(SETTINGS_MENU_ITEM_ID);
        Drawable.ConstantState icon = toolbarSettingsIcon;
        if (icon != null) {
            button.setImageDrawable(icon.newDrawable(activity.getResources()));
        } else {
            button.setImageResource(ResourceUtils.getDrawableIdentifier("yt_outline_gear_white_24"));
        }
        button.setContentDescription(str(SETTINGS_LABEL_STRING_NAME));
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
        Utils.hideViewBy0dpUnderCondition(Settings.HIDE_SEARCH_BUTTON, view);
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
