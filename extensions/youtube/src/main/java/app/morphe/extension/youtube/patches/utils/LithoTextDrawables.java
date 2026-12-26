/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7133
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.utils;

import android.text.Layout;

import androidx.annotation.Nullable;

import java.util.List;

/**
 * The text drawables that Litho mounts in its component hosts.
 */
public final class LithoTextDrawables {

    /**
     * Interface added to the Litho component host class during patching.
     */
    public interface ComponentHostInterface {
        /**
         * @return The contents mounted in the host, such as its drawables and views.
         */
        List<Object> patch_getMountedContents();
    }

    /**
     * Interface added to the Litho text drawable class during patching.
     */
    public interface TextDrawableInterface {
        @Nullable
        Layout patch_getLayout();

        void patch_setLayout(Layout layout);

        @Nullable
        CharSequence patch_getText();

        void patch_setText(CharSequence text);
    }

    private LithoTextDrawables() {
    }
}
