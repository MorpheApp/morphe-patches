/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.ui.DrawableContainer;

/**
 * A background that draws light together with the background the view had before.
 */
abstract class BackgroundLight extends Drawable implements DrawableContainer {

    @Nullable
    final Drawable original;

    BackgroundLight(@Nullable Drawable original) {
        this.original = original;
        if (original != null) {
            original.setCallback(this);
        }
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        if (original != null) original.setBounds(bounds);
    }

    @Override
    public void setAlpha(int alpha) {
        if (original != null) original.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(@Nullable ColorFilter colorFilter) {
        if (original != null) original.setColorFilter(colorFilter);
    }

    @Deprecated
    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }

    @Override
    public boolean getPadding(@NonNull Rect padding) {
        return original != null && original.getPadding(padding);
    }
}
