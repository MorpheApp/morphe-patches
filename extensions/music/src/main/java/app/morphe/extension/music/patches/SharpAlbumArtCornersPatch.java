/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6651
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.content.res.Resources;
import android.content.res.TypedArray;
import android.util.TypedValue;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Removes the rounded corners of the album art of the full size player,
 * by using no corner radius for the player card.
 */
@SuppressWarnings("unused")
public final class SharpAlbumArtCornersPatch {

    /**
     * Corner radius dimensions of the full size player. Medium is only in older app versions.
     */
    private static final String[] MAXIMIZED_RADIUS_NAMES = {
            "watch_fragment_corner_radius_maximized_large",
            "watch_fragment_corner_radius_maximized_medium"
    };

    /**
     * Ids of {@link #MAXIMIZED_RADIUS_NAMES}, looked up once the setting is first used.
     */
    @Nullable
    private static int[] maximizedRadiusIds;

    /**
     * Ids of {@link #MAXIMIZED_RADIUS_NAMES} with references resolved. A layout attribute gives
     * the id of the last resource of a reference chain, and in newer app versions the large
     * radius refers to a shared radius.
     */
    @Nullable
    private static int[] resolvedMaximizedRadiusIds;

    private static void loadIds(Resources resources) {
        if (maximizedRadiusIds != null) return;

        final int count = MAXIMIZED_RADIUS_NAMES.length;
        int[] ids = new int[count];
        int[] resolvedIds = new int[count];
        TypedValue value = new TypedValue();
        for (int i = 0; i < count; i++) {
            final int id = ResourceUtils.getIdentifier(ResourceType.DIMEN, MAXIMIZED_RADIUS_NAMES[i]);
            if (id == 0) continue;

            ids[i] = id;
            resources.getValue(id, value, true);
            resolvedIds[i] = value.resourceId;
        }

        maximizedRadiusIds = ids;
        resolvedMaximizedRadiusIds = resolvedIds;
    }

    private static boolean contains(@Nullable int[] ids, int id) {
        if (ids == null || id == 0) return false;

        for (int candidate : ids) {
            if (candidate == id) return true;
        }
        return false;
    }

    private SharpAlbumArtCornersPatch() {
    }

    /**
     * Injection point. Replaces the layout attribute reads of the player layout.
     */
    public static int getDimensionPixelSize(TypedArray array, int index, int defaultValue) {
        if (Settings.SHARP_ALBUM_ART_CORNERS.get()) {
            try {
                loadIds(array.getResources());
                if (contains(resolvedMaximizedRadiusIds, array.getResourceId(index, 0))) {
                    return 0;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getDimensionPixelSize failure", ex);
            }
        }

        return array.getDimensionPixelSize(index, defaultValue);
    }

    /**
     * Injection point. Replaces the dimension reads of the swiped artwork pages.
     */
    public static int getDimensionPixelSize(Resources resources, int id) {
        if (Settings.SHARP_ALBUM_ART_CORNERS.get()) {
            try {
                loadIds(resources);
                if (contains(maximizedRadiusIds, id)) {
                    return 0;
                }
            } catch (Exception ex) {
                Logger.printException(() -> "getDimensionPixelSize failure", ex);
            }
        }

        return resources.getDimensionPixelSize(id);
    }
}
