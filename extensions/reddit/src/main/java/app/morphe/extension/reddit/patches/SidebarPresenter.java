/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import android.app.Activity;

import androidx.annotation.Nullable;

/**
 * Interface to use obfuscated methods of the sidebar presenter (CommunityDrawerPresenter).
 */
public interface SidebarPresenter {
    // Methods are added during patching.
    void patch_closeSidebar();

    @Nullable
    Activity patch_getActivity();
}
