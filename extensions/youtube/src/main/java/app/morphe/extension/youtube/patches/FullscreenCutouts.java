/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7165
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches;

import android.app.Activity;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.view.Display;
import android.view.DisplayCutout;
import android.view.View;
import android.view.WindowInsets;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import app.morphe.extension.shared.Utils;

/** Window-relative camera bounds, refreshed on rotation, resize or inset changes. */
final class FullscreenCutouts implements DisplayManager.DisplayListener, View.OnAttachStateChangeListener {
    @Nullable
    private DisplayManager manager;
    private WeakReference<View> rootRef = new WeakReference<>(null);
    @Nullable
    private WindowInsets lastInsets;
    private int rotation = -1;
    private int width, height;
    private List<Rect> bounds = List.of();

    List<Rect> get(View root, Display display, int angle) {
        if (rootRef.get() != root) {
            stop();
            rootRef = new WeakReference<>(root);
            root.addOnAttachStateChangeListener(this);
            manager = root.getContext().getSystemService(DisplayManager.class);
            if (manager != null) {
                manager.registerDisplayListener(this, null);
            }
        }
        WindowInsets insets = root.getRootWindowInsets();
        if (rotation != angle || width != root.getWidth() || height != root.getHeight()
                || !Objects.equals(lastInsets, insets)) {
            bounds = readBounds(root, display, insets);
            rotation = angle;
            width = root.getWidth();
            height = root.getHeight();
            lastInsets = insets;
        }
        return bounds;
    }

    private static List<Rect> readBounds(View root, Display display, @Nullable WindowInsets insets) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return List.of();
        }
        List<Rect> rects = fromInsets(insets);
        if (!rects.isEmpty()) {
            return rects;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Activity activity = Utils.getActivity();
            if (activity != null) {
                rects = fromInsets(activity.getWindowManager().getCurrentWindowMetrics().getWindowInsets());
                if (!rects.isEmpty()) {
                    return rects;
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            DisplayCutout cutout = display.getCutout();
            if (cutout != null) {
                // A window can be offset from the display, for example in split screen.
                int[] location = new int[2];
                root.getLocationOnScreen(location);
                List<Rect> result = new ArrayList<>();
                for (Rect rect : cutout.getBoundingRects()) {
                    Rect local = new Rect(rect);
                    local.offset(-location[0], -location[1]);
                    result.add(local);
                }
                return result;
            }
        }
        return List.of();
    }

    private static List<Rect> fromInsets(@Nullable WindowInsets insets) {
        if (insets != null) {
            DisplayCutout cutout = insets.getDisplayCutout();
            if (cutout != null) {
                List<Rect> rects = cutout.getBoundingRects();
                if (!rects.isEmpty()) {
                    return rects;
                }
            }
            if (Build.VERSION.SDK_INT >= 35) {
                return insets.getBoundingRectsIgnoringVisibility(WindowInsets.Type.displayCutout());
            }
        }
        return List.of();
    }

    @Override
    public void onDisplayChanged(int displayId) {
        // A half turn may leave the window size unchanged and skip layout.
        View root = rootRef.get();
        Display display = root == null ? null : root.getDisplay();
        if (display != null && display.getDisplayId() == displayId) {
            rotation = -1;
            root.postInvalidateOnAnimation();
        }
    }

    void stop() {
        View root = rootRef.get();
        if (root != null) {
            root.removeOnAttachStateChangeListener(this);
            rootRef.clear();
        }
        if (manager != null) {
            manager.unregisterDisplayListener(this);
            manager = null;
        }
        rotation = -1;
        lastInsets = null;
    }

    @Override
    public void onViewDetachedFromWindow(View view) {
        stop();
    }

    @Override public void onViewAttachedToWindow(View view) { }
    @Override public void onDisplayAdded(int id) { }
    @Override public void onDisplayRemoved(int id) { }
}
