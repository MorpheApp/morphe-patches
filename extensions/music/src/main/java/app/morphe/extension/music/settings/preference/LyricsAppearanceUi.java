/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.preference.Preference;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import java.util.function.Consumer;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.ColorPickerView;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.RoundedCorners;

/**
 * Controls shared by the lyrics settings and dialogs.
 */
public final class LyricsAppearanceUi {

    private LyricsAppearanceUi() {
    }

    /**
     * @return If the row is for fullscreen lyrics, and not for the lyrics panel or both.
     */
    @SuppressWarnings("deprecation")
    static boolean isFullscreenRow(Preference preference) {
        return preference.getKey().startsWith("morphe_music_lyrics_fullscreen_");
    }

    /**
     * Runs the update when a background photo or the lyrics font changes, for as long as the view is shown.
     */
    static void followPhotoAndFont(View view, Runnable update) {
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(@NonNull View attached) {
                LyricsBackgroundStyle.addPreviewListener(update);
            }

            @Override
            public void onViewDetachedFromWindow(@NonNull View detached) {
                LyricsBackgroundStyle.removePreviewListener(update);
            }
        });
    }

    static FrameLayout createRoundedPreviewFrame(Context context, int heightDp) {
        int radiusPx = Dim.dp(14);
        FrameLayout root = new FrameLayout(context);
        RoundedCorners.clip(root, radiusPx);
        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(heightDp));
        rootLp.bottomMargin = Dim.dp8;
        root.setLayoutParams(rootLp);
        return root;
    }

    static TextView addPreviewBadge(FrameLayout root) {
        Context context = root.getContext();
        TextView badge = new TextView(context);
        badge.setTextColor(0xFFFFFFFF);
        badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        badge.setTypeface(null, Typeface.BOLD);
        badge.setPadding(Dim.dp8, Dim.dp(3), Dim.dp8, Dim.dp(3));
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.RECTANGLE);
        badgeBg.setCornerRadius(Dim.dp(999));
        badgeBg.setColor(0x99000000);
        badge.setBackground(badgeBg);
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.END);
        badgeLp.topMargin = Dim.dp8;
        badgeLp.setMarginEnd(Dim.dp10);
        root.addView(badge, badgeLp);
        return badge;
    }

    static void addPreviewBorder(FrameLayout root, int fg) {
        View borderOverlay = new View(root.getContext());
        GradientDrawable border = new GradientDrawable();
        border.setShape(GradientDrawable.RECTANGLE);
        border.setCornerRadius(Dim.dp(14));
        border.setColor(Color.TRANSPARENT);
        border.setStroke(Dim.dp(1), Utils.withAlpha(fg, 0x2C));
        borderOverlay.setBackground(border);
        root.addView(borderOverlay, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    public static void showColorPickerDialog(
            Context context, String title, int initialColor, Consumer<Integer> onPicked) {
        ColorPickerView pickerView = new ColorPickerView(context);
        pickerView.setOpacitySliderEnabled(false);
        pickerView.setColor(0xFF000000 | (initialColor & 0x00FFFFFF));

        LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, Dim.dp8, 0, Dim.dp8);
        wrap.addView(pickerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(220)));

        CustomDialog dialog = new CustomDialog.Builder(context)
                .setTitle(title)
                .addScrollableContent(wrap)
                .setOkButton(str("morphe_settings_save"),
                        () -> onPicked.accept(0xFF000000 | (pickerView.getColor() & 0x00FFFFFF)))
                .setCancelButton()
                .build();
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printDebug(() -> "Could not show color picker dialog", ex);
        }
    }

    static int[] buildTextColorSlots(int presetCount) {
        int[] slots = new int[Math.max(0, presetCount - 1) + 2];
        slots[0] = 0; // Default white
        slots[1] = 1; // Auto (album sampled)
        int pos = 2;
        for (int s = 3; s < presetCount + 2 && pos < slots.length; s++) {
            slots[pos++] = s;
        }
        return slots;
    }
}
