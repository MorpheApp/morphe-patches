/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.Space;

import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ui.Dim;

/**
 * Spectrogram button in the top bar of the player, inflated from the layout of the patch.
 * The bar has little room, so the button takes the place of the Cast button while that is empty,
 * and otherwise the empty space next to the collapse button.
 */
@SuppressLint("AppCompatCustomView")
@SuppressWarnings("unused")
public final class SpectrogramPlayerButton extends ImageButton {
    @Nullable
    private LinearLayout bar;
    @Nullable
    private FrameLayout leftSlot;

    public SpectrogramPlayerButton(Context context) {
        this(context, null);
    }

    public SpectrogramPlayerButton(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public SpectrogramPlayerButton(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        setPadding(Dim.dp10, Dim.dp10, Dim.dp10, Dim.dp10);
        setScaleType(ScaleType.FIT_CENTER);
        setImageDrawable(new SpectrogramIcon(SpectrogramIcon.WAVES, Color.WHITE));
        setContentDescription(str("morphe_music_spectrogram_title"));
        setVisibility(Settings.SPECTROGRAM.get() ? VISIBLE : GONE);
        setOnClickListener(v -> {
            try {
                SpectrogramScreen.open(v.getContext());
            } catch (Exception ex) {
                Logger.printException(() -> "onClick failure", ex);
            }
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (bar != null || !Settings.SPECTROGRAM.get() || !(getParent() instanceof LinearLayout parent)) return;

        bar = parent;
        parent.getViewTreeObserver().addOnPreDrawListener(() -> {
            try {
                chooseSlot(parent);
            } catch (Exception ex) {
                Logger.printException(() -> "chooseSlot failure", ex);
            }
            return true;
        });
    }

    private void chooseSlot(LinearLayout parent) {
        final int castId = getResources().getIdentifier("cast_button_container", "id", getContext().getPackageName());
        if (!(parent.findViewById(castId) instanceof ViewGroup cast)) return;

        boolean casting = false;
        for (int i = 0; i < cast.getChildCount(); i++) {
            casting |= cast.getChildAt(i).getVisibility() == View.VISIBLE;
        }
        final int castVisibility = casting ? View.VISIBLE : View.GONE;
        if (cast.getVisibility() != castVisibility) cast.setVisibility(castVisibility);

        if (casting && getParent() == parent) {
            if (leftSlot == null) leftSlot = replaceSpace(parent);
            if (leftSlot == null) return;
            parent.removeView(this);
            leftSlot.addView(this, new FrameLayout.LayoutParams(getMeasuredWidth(), getMeasuredHeight()));
        } else if (!casting && leftSlot != null && getParent() == leftSlot) {
            leftSlot.removeView(this);
            parent.addView(this, parent.indexOfChild(cast),
                    new LinearLayout.LayoutParams(getMeasuredWidth(), getMeasuredHeight()));
        }
    }

    @Nullable
    private FrameLayout replaceSpace(LinearLayout parent) {
        for (int i = 0; i < parent.getChildCount(); i++) {
            if (parent.getChildAt(i) instanceof Space space) {
                FrameLayout slot = new FrameLayout(getContext());
                parent.removeViewAt(i);
                parent.addView(slot, i, space.getLayoutParams());
                return slot;
            }
        }
        return null;
    }
}
