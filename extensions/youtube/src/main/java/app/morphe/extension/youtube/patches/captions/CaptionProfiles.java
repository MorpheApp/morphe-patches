/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.os.Build;

import androidx.annotation.Nullable;

import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle.Field;
import app.morphe.extension.youtube.settings.Settings;

/** Resolves saved appearance profiles. An empty companion profile inherits the primary. */
public final class CaptionProfiles {
    private CaptionProfiles() {}

    private static volatile Cached single = new Cached("", CaptionAppearanceStyle.DEFAULT);
    private static volatile Cached dual = single;
    private static volatile Cached secondary = single;

    @Nullable
    private static volatile SecondaryProfile resolvedSecondary;

    private record SecondaryProfile(CaptionAppearanceStyle primary, CaptionAppearanceStyle secondary,
                                    int primarySize, int secondarySize, CaptionAppearanceStyle resolved) {}
    private record Cached(String setting, CaptionAppearanceStyle style) {}

    private static CaptionAppearanceStyle current(boolean bilingual) {
        if (!CaptionsActive.morpheStyle()) return CaptionAppearanceStyle.DEFAULT;
        String setting = (bilingual ? Settings.BILINGUAL_CAPTION_STYLE : Settings.CAPTION_STYLE).get();
        Cached cached = bilingual ? dual : single;
        if (cached.setting.equals(setting)) return cached.style;
        cached = new Cached(setting, CaptionAppearanceStyle.decode(setting));
        if (bilingual) dual = cached;
        else single = cached;
        return cached.style;
    }

    static CaptionAppearanceStyle communitySingle() {
        return current(false);
    }

    static CaptionAppearanceStyle bilingualPrimary() {
        return current(true);
    }

    static CaptionAppearanceStyle bilingualSecondary() {
        return bilingualSecondary(bilingualPrimary());
    }

    static CaptionAppearanceStyle bilingualSecondary(CaptionAppearanceStyle primary) {
        if (!CaptionsActive.morpheStyle() || !independent()) return primary;
        String setting = Settings.BILINGUAL_SECONDARY_CAPTION_STYLE.get();
        Cached cached = secondary;
        if (!setting.isEmpty() && !cached.setting.equals(setting)) {
            secondary = cached = new Cached(setting, CaptionAppearanceStyle.decode(setting));
        }
        CaptionAppearanceStyle style = setting.isEmpty() ? primary : cached.style;
        final int primarySize = Settings.BILINGUAL_CAPTION_SCALE.get();
        final int secondarySize = Settings.BILINGUAL_SECONDARY_CAPTION_SCALE.get();
        SecondaryProfile resolved = resolvedSecondary;
        if (resolved != null && resolved.primary == primary && resolved.secondary == style
                && resolved.primarySize == primarySize && resolved.secondarySize == secondarySize) {
            return resolved.resolved;
        }
        CaptionAppearanceStyle result = secondaryStyle(primary, style,
                primarySize, secondarySize);
        resolvedSecondary = new SecondaryProfile(primary, style, primarySize, secondarySize, result);
        return result;
    }

    /** Caption profiles need Android 10+ and the appearance patch. */
    static boolean stylingAvailable() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && CaptionAppearanceStyle.isPatchIncluded();
    }

    static boolean overridePublisherStyles() {
        return stylingAvailable() && CaptionsActive.morpheStyle()
                && Settings.OVERRIDE_PUBLISHER_CAPTION_STYLES.get();
    }

    static boolean independent() {
        return stylingAvailable() && Settings.BILINGUAL_CAPTION_INDEPENDENT.get();
    }

    public static CaptionAppearanceStyle secondaryStyle(CaptionAppearanceStyle primary,
            CaptionAppearanceStyle secondary, int primarySize, int secondarySize) {
        if (secondary.get(Field.WINDOW_COLOR) != primary.get(Field.WINDOW_COLOR)) {
            secondary = secondary.with(Field.WINDOW_COLOR, primary.get(Field.WINDOW_COLOR));
        }
        if (secondary.get(Field.WINDOW_OPACITY) != primary.get(Field.WINDOW_OPACITY)) {
            secondary = secondary.with(Field.WINDOW_OPACITY, primary.get(Field.WINDOW_OPACITY));
        }
        return secondary.withSizeMultiplier(sizeMultiplier(primarySize, secondarySize));
    }

    static float sizeMultiplier(int primary, int secondary) {
        if (secondary == -1) return 1f;
        return Math.max(30, Math.min(150, secondary)) / (float) Math.max(30, Math.min(150, primary));
    }

    static boolean primaryBelow() {
        return independent() && Settings.BILINGUAL_PRIMARY_BELOW.get();
    }

    static int gap() {
        return independent() ? Settings.BILINGUAL_CAPTION_GAP.get() : -1;
    }

    static int gapPixels(int dp, float density, int automatic) {
        return dp < 0 ? automatic : Math.round(Math.min(dp, 32) * density);
    }
}
