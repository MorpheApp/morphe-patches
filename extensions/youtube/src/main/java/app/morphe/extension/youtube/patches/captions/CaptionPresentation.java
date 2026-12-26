/*
 * Copyright 2026 Morphe.
 * Adapted from https://github.com/itolkien/morphe-universal-captions
 * https://github.com/MorpheApp/morphe-patches/pull/5788
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.AfterDetached;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPolicy.Bounds;

/** Final viewport layout in presenter-local pixels. Source timelines and user choices remain with their owners. */
public final class CaptionPresentation {
    private static final Rect EMPTY = new Rect();
    private static final WeakHashMap<View, Adjustment> adjustments = new WeakHashMap<>();
    /** One temporary transform per modified window. Plan from the host values and write each property once. */
    private static final class Adjustment {
        float baseX, baseY, appliedX, appliedY, x, y;
        boolean hidden, hide;
        Rect originalClip;

        void begin(View view) {
            final float currentX = view.getTranslationX(), currentY = view.getTranslationY();
            if (currentX != appliedX) baseX = currentX;
            if (currentY != appliedY) baseY = currentY;
            x = baseX;
            y = baseY;
            hide = false;
        }

        void publish(View view) {
            if (x != view.getTranslationX()) view.setTranslationX(x);
            if (y != view.getTranslationY()) view.setTranslationY(y);
            appliedX = x;
            appliedY = y;
            if (hide || hidden) {
                Rect current = view.getClipBounds();
                if (hide && (!hidden || !EMPTY.equals(current))) {
                    originalClip = current;
                    view.setClipBounds(EMPTY);
                } else if (!hide && EMPTY.equals(current)) view.setClipBounds(originalClip);
            }
            hidden = hide;
        }
    }

    private static final AfterDetached retirement = CaptionPresentation::restore;

    private CaptionPresentation() {}

    static void adjust(View view, float dx, float dy, boolean hidden) {
        if (dx == 0 && dy == 0 && !hidden) return;
        Adjustment a = adjustments.get(view);
        if (a == null) {
            a = new Adjustment();
            a.begin(view);
            adjustments.put(view, a);
            view.addOnAttachStateChangeListener(retirement);
        }
        a.x += dx;
        a.y += dy;
        a.hide |= hidden;
    }

    static float x(View view) {
        Adjustment a = adjustments.get(view);
        return view.getLeft() + (a == null ? view.getTranslationX() : a.x);
    }

    static float y(View view) {
        Adjustment a = adjustments.get(view);
        return view.getTop() + (a == null ? view.getTranslationY() : a.y);
    }

    static void restore(View view) {
        Adjustment a = adjustments.remove(view);
        if (a == null) return;
        a.begin(view);
        a.publish(view);
        view.removeOnAttachStateChangeListener(retirement);
    }

    private static void publish(ViewGroup parent) {
        for (int i = 0; !adjustments.isEmpty() && i < parent.getChildCount(); i++) {
            View view = parent.getChildAt(i);
            Adjustment a = adjustments.get(view);
            if (a == null) continue;
            a.publish(view);
            if (!a.hidden && a.x == a.baseX && a.y == a.baseY) {
                adjustments.remove(view);
                view.removeOnAttachStateChangeListener(retirement);
            }
        }
    }

    /** Attached controls observe their exact request. Published geometry stays owned by the presenter. */
    private static final ArrayList<Runnable> observers = new ArrayList<>();

    static void observe(Runnable listener, boolean attached) {
        if (attached) observers.add(listener);
        else observers.remove(listener);
    }

    /** The menu asks about the installed request on the UI thread, including after seek or recycling. */
    static boolean hiddenCompanion(@Nullable CaptionTracks.NativeRequest request) {
        if (request == null) return false;
        for (View view : adjustments.keySet()) {
            if (view != null && suppressed(view) && view.isShown() && ownedFrame(view, request) != null) return true;
        }
        return DualCaptionOverlay.hiddenCompanion(request);
    }

    /** A clipped native window remains attached, visible and active in the host timeline. */
    static boolean suppressed(View view) {
        Adjustment a = adjustments.get(view);
        return a != null && a.hidden && EMPTY.equals(view.getClipBounds());
    }

    @Nullable
    static StableCaptionBlocks.Frame ownedFrame(View view, @Nullable CaptionTracks.NativeRequest request) {
        if (request == null || !(view instanceof StableCaptionBlocks.Window window)
                || !(window.patch_getCaptionCue() instanceof StableCaptionBlocks.Cue cue)) return null;
        // The community layer clips the presenter, leaving its native children shown and live.
        if (view.getParent() instanceof View presenter && suppressed(presenter)) return null;
        var frame = cue.patch_getBlockFrame();
        if (frame == null || frame.origin != request) return null;
        return CaptionTracks.isCurrentMerge(frame.state, request)
                || CaptionTracks.currentTranslation(frame.state, request) != null ? frame : null;
    }

    static Bounds area(ViewGroup viewport, int height, @Nullable Bounds clip) {
        var safe = CaptionPosition.nativeVerticalBounds(viewport, height);
        var area = new Bounds(viewport.getPaddingLeft(), safe.top(),
                viewport.getMeasuredWidth() - viewport.getPaddingRight(), safe.bottom());
        if (clip == null) return area;
        var visible = area.intersect(clip);
        return visible == null ? EMPTY_AREA : visible;
    }

    private static final Bounds EMPTY_AREA = new Bounds(0, 0, 0, 0);

    private static boolean visibleWindow(View child) {
        Adjustment a = adjustments.get(child);
        return child instanceof StableCaptionBlocks.Window && child.getVisibility() == View.VISIBLE
                && child.getHeight() > 0 && (a == null || !a.hide);
    }

    private static void centerOrdinaryWindows(ViewGroup parent) {
        Bounds content = CaptionViewportPatch.contentBounds(parent);
        if (content == null) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View view = parent.getChildAt(i);
            if (!visibleWindow(view) || !(CaptionPosition.hasDefaultHorizontalPlacement(view)
                    || StableCaptionBlocks.showsLocalPage(view))) continue;
            var w = NativeCaptionPlacement.Bounds.of(view);
            int left = w.left(), width = w.right() - left;
            if (view instanceof ViewGroup window && view.getScaleX() == 1) {
                View row = window.getChildAt(0);
                final int textWidth = StableCaptionBlocks.unpaddedBlockWidth(row);
                if (textWidth > 0) {
                    left += row.getLeft();
                    width = textWidth;
                }
            }
            adjust(view, CaptionViewportPolicy.centeredWindowLeft(content, left, width) - left, 0, false);
        }
    }

    /** Apply the explicit percentage to the final visible group, keeping all inter-lane distances. */
    private static void positionGroup(ViewGroup parent, Bounds safe) {
        final int position = CaptionPosition.position();
        if (position < 0 || !(parent instanceof CaptionPosition.Viewport)) return;
        float top = Float.POSITIVE_INFINITY, bottom = Float.NEGATIVE_INFINITY;
        View single = null;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!visibleWindow(child)) continue;
            if (!CaptionPosition.hasDefaultPlacement(child)) return;
            single = top == Float.POSITIVE_INFINITY ? child : null;
            final float y = y(child) + child.getPivotY() * (1 - child.getScaleY());
            top = Math.min(top, y);
            bottom = Math.max(bottom, y + child.getHeight() * child.getScaleY());
        }
        float dy = CaptionViewportPolicy.positionOffset(position, top, bottom,
                (int) Math.ceil(safe.top()), (int) Math.floor(safe.bottom()));
        if (single != null) {
            final float shift = DualCaptionOverlay.reservationOffset(single, position);
            if (shift != 0 && bottom - top <= safe.height())
                dy = Math.max(safe.top() - top, Math.min(dy + shift, safe.bottom() - bottom));
        }
        if (dy == 0) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (visibleWindow(child)) adjust(child, 0, dy, false);
        }
    }

    /** Injected after the host has positioned its children, including during paused surface changes. */
    public static void afterViewportLayout(View view) {
        if (!CaptionsActive.captions()) return;
        if (!(view instanceof ViewGroup parent)) return;
        try {
            for (int i = 0; !adjustments.isEmpty() && i < parent.getChildCount(); i++) {
                View child = parent.getChildAt(i);
                Adjustment a = adjustments.get(child);
                if (a != null) a.begin(child);
            }
            CaptionViewportPatch.onViewportLayout(parent);
            final boolean regular = CaptionVideoGeometry.isRegularCaptionViewport();
            final boolean compact = CaptionVideoGeometry.isCompactCaptionViewport();
            // Clip only the native caption presenter. Keep its selection, clock, and live
            // windows intact so disabling the community layer also works during a pause.
            if ((regular || compact) && parent instanceof CaptionPosition.Viewport && NekoCapPlayback.presentsOver(parent)) {
                Adjustment previous = adjustments.get(parent);
                if (previous != null) previous.begin(parent);
                adjust(parent, 0, 0, true);
                adjustments.get(parent).publish(parent);
            } else {
                restore(parent);
            }
            if (regular) centerOrdinaryWindows(parent);
            final boolean blocks = StableCaptionBlocks.isEnabled();
            if ((blocks || compact || regular) && parent.getChildCount() != 0) {
                var clip = CaptionVideoGeometry.positionClip(parent);
                var safe = area(parent, parent.getHeight(), clip);
                if (blocks || compact) NativeCaptionPlacement.afterLayout(parent, safe, compact);
                if (regular && clip != null) positionGroup(parent, safe);
                publish(parent);
                if (blocks) for (int i = 0; i < parent.getChildCount(); i++)
                    DualCaptionOverlay.placeInViewport(parent.getChildAt(i), safe);
            } else publish(parent);
            if (CaptionPlaybackTrace.enabled()) CaptionPlaybackTrace.viewportLayout(parent);
            for (int i = 0; i < observers.size(); i++) observers.get(i).run();
        } catch (Exception ex) {
            restore(parent);
            for (int i = 0; i < parent.getChildCount(); i++) restore(parent.getChildAt(i));
            Logger.printException(() -> "caption viewport layout failure", ex);
        }
    }
}
