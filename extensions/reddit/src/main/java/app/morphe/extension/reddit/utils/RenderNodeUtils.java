/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7245
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.utils;

import static app.morphe.extension.reddit.utils.ComposeUtils.unpackFirst;
import static app.morphe.extension.reddit.utils.ComposeUtils.unpackSecond;

import android.graphics.Canvas;
import android.graphics.RecordingCanvas;
import android.graphics.RenderNode;
import android.os.Build;

import androidx.annotation.ColorInt;
import androidx.annotation.RequiresApi;

import app.morphe.extension.reddit.utils.ComposeUtils.ComposeCanvas;
import app.morphe.extension.reddit.utils.ComposeUtils.ContentDrawScope;

/**
 * Records drawn content into render nodes, so it can be drawn again with an effect.
 */
@RequiresApi(Build.VERSION_CODES.Q)
public final class RenderNodeUtils {

    private RenderNodeUtils() {
    }

    /**
     * Draws the content of a scope into a render node, and the render node into the canvas.
     *
     * @return If the content was recorded. Otherwise, it is only drawn into the canvas.
     */
    public static boolean drawContentInto(ContentDrawScope scope, RenderNode node) {
        ComposeCanvas composeCanvas = scope.patch_getCanvas();
        Canvas canvas = composeCanvas.patch_getNativeCanvas();
        final long size = scope.patch_getSize();
        final int width = (int) Math.ceil(unpackFirst(size));
        final int height = (int) Math.ceil(unpackSecond(size));

        if (!canvas.isHardwareAccelerated() || width <= 0 || height <= 0) {
            scope.patch_drawContent();
            return false;
        }

        node.setPosition(0, 0, width, height);
        RecordingCanvas recording = node.beginRecording(width, height);
        composeCanvas.patch_setNativeCanvas(recording);
        try {
            scope.patch_drawContent();
        } finally {
            composeCanvas.patch_setNativeCanvas(canvas);
            node.endRecording();
        }

        canvas.drawRenderNode(node);
        return true;
    }

    /**
     * Records an area of a source render node.
     *
     * @param color Drawn below the source.
     */
    public static void recordArea(RenderNode target, RenderNode source, float left, float top,
                                  int width, int height, @ColorInt int color) {
        target.setPosition(0, 0, width, height);
        RecordingCanvas recording = target.beginRecording(width, height);
        try {
            recording.drawColor(color);
            recording.translate(-left, -top);
            recording.drawRenderNode(source);
        } finally {
            target.endRecording();
        }
    }
}
