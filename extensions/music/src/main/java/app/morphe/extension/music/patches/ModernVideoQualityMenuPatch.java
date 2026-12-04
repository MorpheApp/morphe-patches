/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5843
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;

import app.morphe.extension.music.patches.RememberVideoQualityPatch.VideoQualityInterface;
import app.morphe.extension.music.patches.RememberVideoQualityPatch.VideoQualityMenuInterface;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.innertube.Menu.MenuIcon;
import app.morphe.extension.shared.innertube.Menu.MenuItem;
import app.morphe.extension.shared.innertube.Menu.MenuNavigationItemRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuRenderer;
import app.morphe.extension.shared.innertube.Menu.MenuText;
import app.morphe.extension.shared.innertube.Menu.MenuTextRun;

/**
 * Shows the qualities in the sheet of the player menu, instead of the old list of the qualities.
 */
@SuppressWarnings("unused")
public final class ModernVideoQualityMenuPatch {

    /**
     * Interface to use the obfuscated controller of the sheet of the player menu.
     */
    public interface MenuSheet {
        // Method is added during patching.

        /**
         * Shows a menu in the sheet of the player menu.
         *
         * @param menuRenderer The menu renderer.
         * @param context      Object the commands of the items are tagged with.
         * @param logger       Interaction logger of the menu.
         */
        void patch_showMenu(byte[] menuRenderer, @Nullable Object context, @Nullable Object logger);
    }

    /**
     * Icon of a check mark.
     */
    private static final int ICON_TYPE_CHECK = 216;

    private static volatile WeakReference<MenuSheet> menuSheetRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> menuContextRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> menuLoggerRef = new WeakReference<>(null);

    private static volatile WeakReference<VideoQualityMenuInterface> qualityMenuRef = new WeakReference<>(null);
    @Nullable
    private static volatile VideoQualityInterface[] qualities;
    private static volatile int selectedQualityIndex = -1;

    /**
     * Injection point.
     * <p>
     * Called when the sheet of the player menu shows a menu, such as the player menu
     * that has the Quality item.
     */
    public static void setMenuSheet(MenuSheet menuSheet, @Nullable Object context, @Nullable Object logger) {
        if (!Settings.MODERN_VIDEO_QUALITY_MENU.get()) {
            return;
        }

        menuSheetRef = new WeakReference<>(menuSheet);
        menuContextRef = new WeakReference<>(context);
        menuLoggerRef = new WeakReference<>(logger);
    }

    /**
     * Injection point.
     * <p>
     * Called when the qualities of the quality menu change, such as when a video starts.
     *
     * @param menu          The quality menu.
     * @param menuQualities Qualities of the quality menu, with the automatic quality first.
     * @param qualityIndex  Index of the quality selected in the quality menu.
     */
    public static void setQualities(Object menu, @Nullable Object[] menuQualities, int qualityIndex) {
        if (!Settings.MODERN_VIDEO_QUALITY_MENU.get()) {
            return;
        }

        qualityMenuRef = new WeakReference<>((VideoQualityMenuInterface) menu);
        qualities = (VideoQualityInterface[]) menuQualities;
        selectedQualityIndex = qualityIndex;
    }

    /**
     * Injection point.
     * <p>
     * Called when the Quality item of the player menu is clicked, after the player menu is closed.
     *
     * @return If the qualities are shown in the sheet of the player menu,
     *         instead of in the old list of the qualities.
     */
    public static boolean openQualityMenu() {
        try {
            if (!Settings.MODERN_VIDEO_QUALITY_MENU.get()) {
                return false;
            }

            MenuSheet menuSheet = menuSheetRef.get();
            VideoQualityInterface[] menuQualities = qualities;
            if (menuSheet == null || menuQualities == null || menuQualities.length == 0) {
                return false;
            }

            final int selectedIndex = selectedQualityIndex;
            MenuRenderer.Builder menu = MenuRenderer.newBuilder();
            for (int i = 0; i < menuQualities.length; i++) {
                VideoQualityInterface quality = menuQualities[i];
                MenuNavigationItemRenderer.Builder item = MenuNavigationItemRenderer.newBuilder()
                        .setText(menuText(quality.patch_getQualityName()))
                        .setMorpheVideoQualityResolution(quality.patch_getResolution());
                if (i == selectedIndex) {
                    item.setIcon(MenuIcon.newBuilder().setIconType(ICON_TYPE_CHECK));
                }
                menu.addItems(MenuItem.newBuilder().setMenuNavigationItemRenderer(item));
            }

            Logger.printDebug(() -> "Showing the qualities in the sheet of the player menu");
            menuSheet.patch_showMenu(menu.build().toByteArray(), menuContextRef.get(), menuLoggerRef.get());
            return true;
        } catch (Exception ex) {
            Logger.printException(() -> "openQualityMenu failure", ex);
            return false;
        }
    }

    private static MenuText menuText(String text) {
        return MenuText.newBuilder().addRuns(MenuTextRun.newBuilder().setText(text)).build();
    }

    /**
     * Injection point.
     * Called on the main thread when an item of a menu is clicked, before the app closes the menu.
     */
    public static void onMenuItemClick(@Nullable Object item) {
        try {
            if (!(item instanceof MessageLite message)) {
                return;
            }

            MenuNavigationItemRenderer renderer = MenuItem.parseFrom(message.toByteArray())
                    .getMenuNavigationItemRenderer();
            if (!renderer.hasMorpheVideoQualityResolution()) {
                return;
            }

            VideoQualityMenuInterface menu = qualityMenuRef.get();
            if (menu == null) {
                Logger.printException(() -> "No quality menu to set the quality with");
                return;
            }

            // The same as a quality selected in the old list of the qualities.
            final int resolution = renderer.getMorpheVideoQualityResolution();
            menu.patch_setQuality(resolution);
            RememberVideoQualityPatch.userChangedQuality(resolution);
        } catch (Exception ex) {
            Logger.printException(() -> "onMenuItemClick failure", ex);
        }
    }
}
