/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6297
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import kotlin.jvm.functions.Function1;

@SuppressWarnings("unused")
public final class SavedHomeTabPatch {

    /**
     * Added during patching to the model of a home feed tab.
     */
    public interface TabFactory {
        /**
         * @return A new tab model with the given title.
         */
        Object patch_createSavedTab(String title);
    }

    /**
     * Added during patching to the click handler of the home feed tab bar.
     */
    public interface TabClick {
        /**
         * @return The username of the signed in user, or null if signed out.
         */
        @Nullable
        String patch_getSignedInUsername();

        /**
         * Opens the saved posts of the user.
         */
        void patch_openSavedPosts(Context context, String username);
    }

    /**
     * Tabs and click handler to show in the home feed tab bar.
     */
    public record TabBar(List<Object> tabs, Function1<Integer, Object> onClick) {
    }

    /**
     * Click handler of the tab bar with the Saved tab, which is the tab after the original tabs.
     */
    private record SavedTabClick(List<Object> originalTabs,
                                 Function1<Integer, Object> original,
                                 TabClick click)
            implements Function1<Integer, Object> {
        @Override
        @Nullable
        public Object invoke(Integer index) {
            if (index != originalTabs.size()) {
                return original.invoke(index);
            }

            try {
                String username = click.patch_getSignedInUsername();
                Activity activity = RedditActivityHook.getFrontActivity();
                if (username != null && activity != null) {
                    click.patch_openSavedPosts(activity, username);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "invoke failure", ex);
            }
            return null;
        }
    }

    /**
     * @return If this patch was included during patching.
     */
    @SuppressWarnings("SameReturnValue")
    public static boolean isPatchIncluded() {
        return false;  // Modified during patching.
    }

    /**
     * Injection point.
     *
     * @return The tabs and click handler with the Saved tab added,
     *         or null to keep the tabs and click handler of the app.
     */
    @Nullable
    public static TabBar updateTabBar(List<Object> tabs, Function1<Integer, Object> onClick) {
        if (!Settings.HOME_SAVED_TAB.get() || !Settings.HOME_SAVED_TAB.isAvailable()) {
            return null;
        }

        try {
            // Compose can restart the tab bar with the tabs and click handler returned here.
            if (onClick instanceof SavedTabClick savedClick) {
                if (savedClick.click.patch_getSignedInUsername() != null) {
                    return null;
                }
                // Signed out since, so remove the Saved tab again.
                return new TabBar(savedClick.originalTabs, savedClick.original);
            }

            if (tabs.isEmpty() || !(onClick instanceof TabClick click)
                    || click.patch_getSignedInUsername() == null) {
                return null;
            }

            TabFactory factory = (TabFactory) tabs.get(0);
            List<Object> withSaved = new ArrayList<>(tabs.size() + 1);
            withSaved.addAll(tabs);
            withSaved.add(factory.patch_createSavedTab(str("morphe_navigation_bar_shortcut_saved")));
            return new TabBar(withSaved, new SavedTabClick(tabs, onClick, click));
        } catch (Exception ex) {
            Logger.printException(() -> "updateTabBar failure", ex);
            return null;
        }
    }
}
