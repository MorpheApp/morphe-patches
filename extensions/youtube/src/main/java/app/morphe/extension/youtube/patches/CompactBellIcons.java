/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7289
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.ElementHostsPatch;
import app.morphe.extension.shared.ui.AfterAttached;
import app.morphe.extension.shared.ui.ViewDirection;
import app.morphe.extension.shared.ui.ViewParents;

/** Restack the native notification artwork without replacing its button or click handler. */
final class CompactBellIcons extends Drawable
        implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private static final Map<View, CompactBellIcons> active = new WeakHashMap<>();

    /** A row that is shown again, such as by scrolling back to it, is not always laid out again. */
    private static final AfterAttached shownAgain = new AfterAttached() {
        @Override
        public void onViewAttachedToWindow(@NonNull View control) {
            control.removeOnAttachStateChangeListener(this);
            PortraitActionButtonsPatch.onLayout((ViewGroup) control);
        }
    };

    private final Icon bell;
    private final Icon arrow;
    // Standalone layout owns its horizontal scale; the single-row layout manages its own.
    private final float originalScaleX;
    private final float appliedScaleX;
    private final boolean ownsScale;

    private CompactBellIcons(ImageView bell, ImageView arrow, View control, float scaleX, float scaleY, boolean ownsScale) {
        this.ownsScale = ownsScale;
        originalScaleX = control.getScaleX();
        appliedScaleX = scaleX;
        float height = control.getHeight() * scaleY;
        float width = control.getWidth() * scaleX;
        float bellSize = ActionButtonGeometry.compactBellSize(width, height);
        float arrowWidth = ActionButtonGeometry.compactArrowWidth(width, height);
        float arrowHeight = ActionButtonGeometry.compactArrowHeight(width, height);
        float gap = ActionButtonGeometry.compactBellGap(height);
        float top = (height - bellSize - arrowHeight - gap) / 2;
        this.bell = new Icon(control, bell, iconBounds(width, top, bellSize, bellSize, scaleX, scaleY), true);
        this.arrow = new Icon(control, arrow, iconBounds(width, top + bellSize + gap, arrowWidth, arrowHeight,
                scaleX, scaleY), false);
        setBounds(0, 0, control.getWidth(), control.getHeight());
    }

    private static RectF iconBounds(float width, float top, float iconWidth, float iconHeight,
                                    float scaleX, float scaleY) {
        return new RectF((width - iconWidth) / (2 * scaleX), top / scaleY,
                (width + iconWidth) / (2 * scaleX), (top + iconHeight) / scaleY);
    }

    private record IconPair(ImageView bell, ImageView arrow) {}

    @Nullable
    private static IconPair findPair(View control) {
        if (!(control instanceof ViewGroup group)) return null;
        List<ImageView> icons = new ArrayList<>(2);
        CharSequence desc = control.getContentDescription();
        if (desc == null || desc.length() == 0) {
            var node = control.createAccessibilityNodeInfo();
            desc = node.getContentDescription();
            node.recycle();
        }
        boolean nativeNotification = desc != null && desc.toString().contains("notification setting");
        if (!collect(group, icons, 0, nativeNotification) || icons.size() != 2) return null;
        ImageView first = icons.get(0);
        ImageView second = icons.get(1);
        Rect a = new Rect(0, 0, first.getWidth(), first.getHeight());
        Rect b = new Rect(0, 0, second.getWidth(), second.getHeight());
        group.offsetDescendantRectToMyCoords(first, a);
        group.offsetDescendantRectToMyCoords(second, b);
        // Only restack a side-by-side icon pair; do not guess at a flattened icon or replace text buttons.
        if (Math.abs(a.centerY() - b.centerY()) > Math.min(a.height(), b.height()) / 2
                || Math.abs(a.centerX() - b.centerX()) < Math.min(a.width(), b.width()) / 2) return null;
        boolean rtl = ViewDirection.isRightToLeft(control);
        boolean firstIsBell = rtl ? a.centerX() > b.centerX() : a.centerX() < b.centerX();
        // The native chevron is sometimes a smaller drawable or ImageView. Prefer that evidence.
        if (a.height() > b.height() * 1.3f) firstIsBell = true;
        else if (b.height() > a.height() * 1.3f) firstIsBell = false;
        ImageView bell = firstIsBell ? first : second;
        ImageView arrow = firstIsBell ? second : first;
        return new IconPair(bell, arrow);
    }

    static boolean isSupported(View control) {
        return findPair(control) != null;
    }

    static void applyStandalone(View control) {
        restore(control);
        IconPair pair = findPair(control);
        if (pair == null) {
            // Native artwork may be mounted after the channel header's first layout.
            Utils.runOnMainThreadDelayed(() -> {
                if (control.isAttachedToWindow() && !active.containsKey(control) && findPair(control) != null) {
                    applyStandalone(control);
                }
            }, 200);
            return;
        }
        float sx = control.getScaleX();
        float sy = control.getScaleY();
        float compactX = ActionButtonGeometry.compactBellScaleX(control.getWidth(), control.getHeight(), sx, sy);
        applyPair(control, pair, compactX, sy, true);
    }

    static void apply(View control, float scaleX, float scaleY) {
        restore(control);
        IconPair pair = findPair(control);
        if (pair != null) applyPair(control, pair, scaleX, scaleY, false);
    }

    private static void applyPair(View control, IconPair pair, float scaleX, float scaleY, boolean ownsScale) {
        if (scaleX <= 0 || scaleY <= 0) return;
        CompactBellIcons overlay = new CompactBellIcons(pair.bell(), pair.arrow(), control, scaleX, scaleY, ownsScale);
        if (ownsScale) control.setScaleX(scaleX);
        overlay.bell.hide();
        overlay.arrow.hide();
        active.put(control, overlay);
        control.getOverlay().add(overlay);
        control.addOnAttachStateChangeListener(overlay);
        control.getViewTreeObserver().addOnPreDrawListener(overlay);
    }

    private static boolean collect(View view, List<ImageView> icons, int depth, boolean nativeNotification) {
        if (depth > 6 || view.getVisibility() != View.VISIBLE) return true;
        if ((!nativeNotification && ElementHostsPatch.getTexts(view).stream().anyMatch(text -> text != null && !text.toString().isBlank()))
                || view instanceof TextView text && text.length() != 0) return false;
        if (view instanceof ImageView image) {
            if (image.getWidth() > 0 && image.getHeight() > 0) {
                icons.add(image);
            }
            return icons.size() <= 2;
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                if (!collect(group.getChildAt(i), icons, depth + 1, nativeNotification)) return false;
            }
        }
        return true;
    }

    static void restore(View control) {
        CompactBellIcons overlay = active.remove(control);
        if (overlay == null) return;
        control.getOverlay().remove(overlay);
        control.removeOnAttachStateChangeListener(overlay);
        control.getViewTreeObserver().removeOnPreDrawListener(overlay);
        if (overlay.ownsScale && control.getScaleX() == overlay.appliedScaleX) {
            control.setScaleX(overlay.originalScaleX);
        }
        overlay.bell.restore();
        overlay.arrow.restore();
    }

    @Override public void onViewAttachedToWindow(View view) {}
    @Override public void onViewDetachedFromWindow(View view) {
        restore(view);
        view.addOnAttachStateChangeListener(shownAgain);
    }

    /** The native icons are often loaded after they are laid out, and only redraw themselves then. */
    @Override public boolean onPreDraw() {
        try {
            // The app can show an icon again, such as after it is loaded.
            bell.hide();
            arrow.hide();
            final boolean bellChanged = bell.measure();
            final boolean arrowChanged = arrow.measure();
            if (bellChanged || arrowChanged) invalidateSelf();
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
        return true;
    }

    @Override public void draw(@NonNull Canvas canvas) {
        bell.draw(canvas);
        arrow.draw(canvas);
    }

    private static final class Icon {
        private final WeakReference<View> control;
        private final WeakReference<ImageView> image;
        private final float alpha;
        private final RectF target;
        private final boolean preserveAspect;
        private WeakReference<Drawable> measured = new WeakReference<>(null);
        /** Null until the native icon draws something. */
        @Nullable
        private Rect ink;

        Icon(View control, ImageView image, RectF target, boolean preserveAspect) {
            this.control = new WeakReference<>(control);
            this.image = new WeakReference<>(image);
            this.target = target;
            this.preserveAspect = preserveAspect;
            alpha = image.getAlpha();
            measure();
        }

        /** @return If the native icon has changed. */
        boolean measure() {
            ImageView view = image.get();
            Drawable drawable = view == null ? null : view.getDrawable();
            if (drawable == null || (ink != null && drawable == measured.get())) return false;
            measured = new WeakReference<>(drawable);
            // Kept if the icon cannot be measured, so it is not tried again for each frame.
            ink = new Rect(drawable.getBounds());
            ink = artworkBounds(view, drawable);
            return ink != null;
        }

        void hide() {
            ImageView view = image.get();
            View container = control.get();
            if (view == null || container == null) return;
            if (!ViewParents.isInside(view, container)) {
                // The app took the view away, and can use it for another image.
                restore();
                image.clear();
            } else if (view.getAlpha() != 0f) {
                view.setAlpha(0f);
            }
        }

        void draw(Canvas canvas) {
            drawIcon(canvas, image.get(), target, ink, preserveAspect);
        }

        void restore() {
            ImageView view = image.get();
            if (view != null && view.getAlpha() == 0f) view.setAlpha(alpha);
        }
    }

    /**
     * The native icon drawable can include transparent insets (notably the chevron).
     * Measure the ink once so the compact geometry sizes the artwork, not its padding.
     *
     * @return Null if the drawable draws nothing, such as an icon that is not loaded yet.
     */
    @Nullable
    private static Rect artworkBounds(ImageView image, Drawable drawable) {
        Rect original = new Rect(drawable.getBounds());
        if (original.isEmpty()) drawable.setBounds(0, 0, image.getWidth(), image.getHeight());
        Rect bounds = new Rect(drawable.getBounds());
        if (bounds.isEmpty() || bounds.width() > 512 || bounds.height() > 512) {
            drawable.setBounds(original);
            return bounds;
        }
        try {
            int[] pixels = ActionButtonOutline.pixelsOf(bounds.width(), bounds.height(), canvas -> {
                canvas.translate(-bounds.left, -bounds.top);
                drawable.draw(canvas);
            });
            int left = bounds.width(), top = bounds.height(), right = 0, bottom = 0;
            for (int y = 0; y < bounds.height(); y++) {
                for (int x = 0; x < bounds.width(); x++) {
                    if ((pixels[y * bounds.width() + x] >>> 24) < 24) continue;
                    left = Math.min(left, x);
                    top = Math.min(top, y);
                    right = Math.max(right, x + 1);
                    bottom = Math.max(bottom, y + 1);
                }
            }
            return right > left && bottom > top ? new Rect(bounds.left + left, bounds.top + top,
                    bounds.left + right, bounds.top + bottom) : null;
        } finally {
            if (original.isEmpty()) drawable.setBounds(original);
        }
    }

    private static void drawIcon(Canvas canvas, @Nullable ImageView image, RectF target,
                                 @Nullable Rect ink, boolean preserveAspect) {
        if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) return;
        Drawable drawable = image.getDrawable();
        if (drawable == null) {
            // Some native ImageView subclasses render via their own canvas implementation.
            int save = canvas.save();
            canvas.translate(target.left, target.top);
            canvas.scale(target.width() / image.getWidth(), target.height() / image.getHeight());
            image.draw(canvas);
            canvas.restoreToCount(save);
            return;
        }
        if (ink == null) return;
        Rect nativeBounds = new Rect(drawable.getBounds());
        boolean restoreBounds = nativeBounds.isEmpty();
        if (restoreBounds) {
            drawable.setBounds(0, 0, Math.max(1, image.getWidth()), Math.max(1, image.getHeight()));
        }
        Rect bounds = ink.isEmpty() ? drawable.getBounds() : ink;
        // Canvas scaling leaves the drawable's native state, tint and bounds unchanged.
        int save = canvas.save();
        float aspect = bounds.width() / (float) bounds.height();
        // The bell remains proportional; the chevron deliberately fills a wide, shallow box.
        float width = target.width() * (preserveAspect ? Math.min(1f, aspect) : 1f);
        float height = target.height() * (preserveAspect ? Math.min(1f, 1f / aspect) : 1f);
        canvas.translate(target.centerX() - width / 2, target.centerY() - height / 2);
        canvas.scale(width / bounds.width(), height / bounds.height());
        canvas.translate(-bounds.left, -bounds.top);
        drawable.draw(canvas);
        canvas.restoreToCount(save);
        if (restoreBounds) drawable.setBounds(nativeBounds);
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
