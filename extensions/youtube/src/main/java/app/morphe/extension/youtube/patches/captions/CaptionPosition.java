/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.ParagraphStyle;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.List;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.VerticalBounds;
import app.morphe.extension.youtube.settings.Settings;

/** Moves the measured caption windows together inside the native subtitle viewport. */
public final class CaptionPosition {
    public interface Viewport {
        int patch_getCaptionSafeInset(int dimension);

        int patch_getCaptionSafeSize(int dimension);

        default int patch_getCaptionLeftReservation() { return -1; }

        default int patch_getCaptionRightReservation() { return -1; }

        default float patch_getCaptionUserScale() {
            return Float.NaN;
        }
    }

    private CaptionPosition() {}

    static int position() {
        return SeekBarPreference.clampToRange(CaptionViewportPatch.useBilingualAppearance()
                ? Settings.BILINGUAL_CAPTION_POSITION : Settings.CAPTION_POSITION);
    }

    /** Authored non-default windows must not follow the Watch player's control-avoidance animation. */
    public static boolean preservePublisherAnchor(Object cue) {
        if (!CaptionsActive.captions()) return false;
        try {
            return CaptionVideoGeometry.isRegularCaptionViewport()
                    && !CaptionTracks.hasBilingualAppearance()
                    && NativeCaptionFormatting.hasPublisherPlacement(cue)
                    && cue instanceof StableCaptionBlocks.Cue nativeCue
                    && !nativeCue.patch_hasDefaultCaptionPlacement();
        } catch (Exception ex) {
            Logger.printException(() -> "preservePublisherAnchor failure", ex);
            return false;
        }
    }

    /** Only explicit static horizontal publisher placement uses the Web safe area. */
    public static boolean useWebPublisherPlacement(Object object) {
        try {
            if (!preservePublisherAnchor(object) || !(object instanceof NativeCaptionFormatting.Cue cue)
                    || cue.patch_getPublisherHorizontalPercent() < 0) return false;
            var style = cue.patch_getCaptionStyle();
            var window = style == null ? null : style.patch_getPublisherWindowStyle();
            return window == null || !window.directionalDrawing();
        } catch (Exception ex) {
            Logger.printException(() -> "useWebPublisherPlacement failure", ex);
            return false;
        }
    }

    /** The native Watch rewrite only affects lists with exactly one visible, nonempty cue. */
    public static boolean preserveSinglePublisherPlacement(@Nullable List<?> cues) {
        if (!CaptionsActive.captions()) return false;
        try {
            if (cues == null) return false;
            StableCaptionBlocks.Cue active = null;
            for (Object item : cues) {
                if (!(item instanceof StableCaptionBlocks.Cue cue)) return false;
                if (!cue.patch_isCaptionVisible() || TextUtils.isEmpty(cue.patch_getOriginalCaptionVisible())) continue;
                if (active != null) return false;
                active = cue;
            }
            return active != null && preservePublisherAnchor(active);
        } catch (Exception ex) {
            Logger.printException(() -> "preserveSinglePublisherPlacement failure", ex);
            return false;
        }
    }

    static boolean hasDefaultPlacement(View view) {
        return view instanceof StableCaptionBlocks.Window window
                && window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue
                && cue.patch_hasDefaultCaptionPlacement() && !hasPublisherFormatting(cue);
    }

    static boolean hasDefaultHorizontalPlacement(View view) {
        return view instanceof StableCaptionBlocks.Window window
                && window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue
                && cue.patch_hasDefaultCaptionHorizontalPlacement() && !hasPublisherFormatting(cue);
    }

    private static boolean hasPublisherFormatting(StableCaptionBlocks.Cue cue) {
        if (!NativeCaptionFormatting.ordinary(cue)) return true;
        CharSequence text = cue.patch_getOriginalCaptionFull();
        return text instanceof Spanned spans && (spans.getSpans(0, text.length(), CharacterStyle.class).length != 0
                || spans.getSpans(0, text.length(), ParagraphStyle.class).length != 0);
    }

    static VerticalBounds nativeVerticalBounds(ViewGroup parent, int height) {
        int inset = 0, safeHeight = height;
        if (parent instanceof Viewport viewport) {
            inset = viewport.patch_getCaptionSafeInset(height);
            safeHeight = viewport.patch_getCaptionSafeSize(height);
        }
        return CaptionViewportPolicy.verticalBounds(height, parent.getPaddingTop(), parent.getPaddingBottom(),
                inset, safeHeight);
    }

    /** Uses the active cue rather than the cue last bound to a reused window. */
    public static void applyAlternatePublisherPositions(ViewGroup parent, SparseArray<?> cues, SparseArray<?> windows) {
        if (!CaptionsActive.captions()) return;
        try {
            final int width = parent.getWidth();
            if (width <= 0) return;

            for (int i = 0; i < cues.size(); i++) {
                if (!(cues.valueAt(i) instanceof NativeCaptionFormatting.Cue cue) || !cue.patch_hasPublisherPlacement()
                        || !(windows.get(cues.keyAt(i)) instanceof View window)
                        || window.getParent() != parent || window.getVisibility() != View.VISIBLE
                        || window.isLayoutRequested()) continue;

                final int current = window.getLeft();
                final int left = CaptionViewportPolicy.publisherWindowLeft(width, window.getWidth(),
                        cue.patch_getPublisherAnchor(), cue.patch_getPublisherHorizontalPercent(), current);
                if (left != current) window.offsetLeftAndRight(left - current);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "applyAlternatePublisherPositions failure", ex);
        }
    }
}
