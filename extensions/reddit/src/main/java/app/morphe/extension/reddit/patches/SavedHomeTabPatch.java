/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import app.morphe.extension.reddit.settings.RedditActivityHook;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.Logger;
import kotlin.jvm.functions.Function1;

@SuppressWarnings("unused")
public final class SavedHomeTabPatch {
    public interface TabFactory {
        Object patch_createSavedTab(String displayName);
    }

    public interface SessionProvider {
        @Nullable
        String patch_getSignedInUsername();
    }

    public record TabBar(List<Object> tabs, Function1<Integer, Object> onClick) {
    }

    public static boolean isPatchIncluded() {
        return false;
    }

    @Nullable
    public static TabBar updateTabBar(List<Object> tabs, Function1<Integer, Object> onClick) {
        try {
            SavedTabClick savedClick = onClick instanceof SavedTabClick click ? click : null;
            Function1<Integer, Object> original = savedClick == null ? onClick : savedClick.original;
            if (Settings.HOME_SAVED_TAB.get() && Settings.HOME_SAVED_TAB.isAvailable()
                    && !tabs.isEmpty() && original instanceof SessionProvider session
                    && session.patch_getSignedInUsername() != null) {
                if (savedClick != null) return null;

                TabFactory factory = (TabFactory) tabs.get(0);
                List<Object> withSaved = new ArrayList<>(tabs.size() + 1);
                withSaved.addAll(tabs);
                withSaved.add(factory.patch_createSavedTab(str("morphe_navigation_bar_shortcut_saved")));
                return new TabBar(withSaved, new SavedTabClick(tabs, original, session));
            }

            // Compose can restart with the patched arguments after the session changes.
            return savedClick == null ? null : new TabBar(savedClick.originalTabs, original);
        } catch (Exception ex) {
            Logger.printException(() -> "updateTabBar failure", ex);
            return null;
        }
    }

    private record SavedTabClick(List<Object> originalTabs, Function1<Integer, Object> original,
                                 SessionProvider session)
            implements Function1<Integer, Object> {
        @Override
        public Object invoke(Integer index) {
            if (index != originalTabs.size()) return original.invoke(index);

            try {
                String username = session.patch_getSignedInUsername();
                Activity activity = RedditActivityHook.getFrontActivity();
                if (activity != null && username != null) {
                    openSavedProfile(activity, username);
                }
            } catch (Exception ex) {
                Logger.printException(() -> "openSavedProfile failure", ex);
            }
            return null;
        }
    }

    public static void openSavedProfile(Activity activity, String username) {
        // Added during patching.
    }
}
