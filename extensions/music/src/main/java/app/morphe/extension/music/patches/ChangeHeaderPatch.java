/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.graphics.drawable.Drawable;

import androidx.annotation.Nullable;

import java.util.Objects;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.HeaderLogoListPreference;
import app.morphe.extension.music.settings.Settings;

@SuppressWarnings("unused")
public class ChangeHeaderPatch {

    public enum HeaderLogo implements HeaderLogoListPreference.Logo {
        DEFAULT(null),
        MORPHE("morphe_header_dark"),
        CUSTOM("morphe_header_custom_dark");

        private final String drawableName;

        HeaderLogo(String drawableName) {
            this.drawableName = drawableName;
        }

        private int findDrawableId() {
            return drawableName == null ? 0 : ResourceUtils.getIdentifier(ResourceType.DRAWABLE, drawableName);
        }

        @Nullable
        @Override
        public Drawable getPreview() {
            final int id = findDrawableId();
            return id != 0 ? Utils.getContext().getDrawable(id) : null;
        }

        private Integer getDrawableId() {
            if (drawableName == null) {
                return null;
            }

            int id = findDrawableId();
            if (id == 0) {
                Logger.printException(() ->
                        "Header drawable not found: " + drawableName
                );
                Settings.HEADER_LOGO.resetToDefault();
                return null;
            }

            return id;
        }
    }

    /**
     * Injection point.
     */
    public static int getHeaderDrawableId(int original) {
        return Objects.requireNonNullElse(
                Settings.HEADER_LOGO.get().getDrawableId(),
                original
        );
    }
}
