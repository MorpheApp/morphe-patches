/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6567
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Snippet;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Bar in the top corner of the player to move between the matches. Shown with the player controls,
 * after a seek to a match, and as a preview of the match while the seekbar is dragged over it.
 */
@SuppressLint("ViewConstructor")
final class TranscriptSearchBarView extends LinearLayout {

    private static final String ICON_PREVIOUS = "yt_outline_experimental_chevron_left_vd_theme_24";
    private static final String ICON_NEXT = "yt_outline_experimental_chevron_right_vd_theme_24";
    private static final String ICON_CLOSE = "yt_outline_experimental_x_vd_theme_24";
    static final String ICON_EXPAND = "yt_outline_experimental_chevron_down_vd_theme_24";
    static final String ICON_SEARCH = "morphe_transcript_search_button_idle";

    private static final int COLOR_BACKGROUND = 0xDC121216;
    private static final int COLOR_BORDER = 0x34FFFFFF;
    private static final int COLOR_CHIP = 0x22FFFFFF;
    private static final int COLOR_RIPPLE = 0x40FFFFFF;
    private static final int COLOR_TEXT = 0xFFF5F5F7;
    private static final int COLOR_ICON_MUTED = 0xB8F5F5F7;
    private static final int COLOR_MATCH = 0xFFFFD54F;
    private static final int COLOR_PREVIEW = 0xFF69F0AE;

    private static final int HEIGHT_DP = 34;
    private static final int CHIP_HEIGHT_DP = 26;
    private static final int BUTTON_WIDTH_DP = 32;
    private static final int COUNTER_MAX_WIDTH_DP = 210;
    private static final int PREVIEW_MAX_WIDTH_DP = 248;

    private static final int FADE_IN_MILLISECONDS = 140;
    private static final int FADE_OUT_MILLISECONDS = 180;

    private final TextView textView;
    private final ImageView expandIcon;
    private final ImageView previousButton;
    private final ImageView nextButton;
    private final ImageView closeButton;

    private boolean shown;

    TranscriptSearchBarView(Context context, Runnable onPrevious, Runnable onNext,
                            Runnable onOpenList, Runnable onClose) {
        super(context);
        setOrientation(HORIZONTAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setGravity(Gravity.CENTER_VERTICAL);
        // Keeps a touch between the buttons from the player below.
        setClickable(true);
        setElevation(Dim.dp6);
        setPadding(Dim.dp2, 0, Dim.dp2, 0);
        setAlpha(0);
        setVisibility(GONE);

        GradientDrawable background = new GradientDrawable();
        background.setColor(COLOR_BACKGROUND);
        background.setCornerRadius(Dim.dp(HEIGHT_DP) / 2f);
        background.setStroke(Dim.dp1, COLOR_BORDER);
        setBackground(background);

        previousButton = addButton(ICON_PREVIOUS, "morphe_transcript_search_previous", view -> {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onPrevious.run();
        });

        LinearLayout chip = new LinearLayout(context);
        chip.setOrientation(HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPadding(Dim.dp8, 0, Dim.dp8, 0);
        chip.setBackground(createRipple(CHIP_HEIGHT_DP / 2,
                CustomDialog.createRoundedBackground(CHIP_HEIGHT_DP / 2, COLOR_CHIP)));
        chip.setContentDescription(str("morphe_transcript_search_open_list"));
        chip.setOnClickListener(view -> onOpenList.run());
        addView(chip, new LayoutParams(LayoutParams.WRAP_CONTENT, Dim.dp(CHIP_HEIGHT_DP)));

        ImageView searchIcon = new ImageView(context);
        searchIcon.setImageDrawable(createIcon(ICON_SEARCH, COLOR_ICON_MUTED));
        chip.addView(searchIcon, new LayoutParams(Dim.dp12, Dim.dp12));

        textView = CustomDialog.toSingleLine(CustomDialog.createText(context, "", 12));
        textView.setTextColor(COLOR_TEXT);
        // Digits of the same width, so the bar does not move with the number.
        textView.setFontFeatureSettings("tnum");
        textView.setPaddingRelative(Dim.dp4, 0, Dim.dp2, 0);
        chip.addView(textView);

        expandIcon = new ImageView(context);
        expandIcon.setImageDrawable(createIcon(ICON_EXPAND, COLOR_ICON_MUTED));
        chip.addView(expandIcon, new LayoutParams(Dim.dp12, Dim.dp12));

        nextButton = addButton(ICON_NEXT, "morphe_transcript_search_next", view -> {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            onNext.run();
        });
        closeButton = addButton(ICON_CLOSE, "morphe_transcript_search_close", view -> onClose.run());
    }

    private ImageView addButton(String icon, String contentDescription, OnClickListener onClick) {
        ImageView button = new ImageView(getContext());
        button.setImageDrawable(createIcon(icon, COLOR_TEXT));
        button.setPadding(Dim.dp8, Dim.dp8, Dim.dp8, Dim.dp8);
        button.setContentDescription(str(contentDescription));
        button.setBackground(createRipple(HEIGHT_DP / 2, null));
        button.setOnClickListener(onClick);
        addView(button, new LayoutParams(Dim.dp(BUTTON_WIDTH_DP), Dim.dp(HEIGHT_DP)));
        return button;
    }

    static Drawable createIcon(String name, int color) {
        Drawable icon = ResourceUtils.getDrawableOrThrow(name).mutate();
        icon.setTint(color);
        return icon;
    }

    private static Drawable createRipple(int radiusDp, @Nullable Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(COLOR_RIPPLE), content,
                CustomDialog.createRoundedBackground(radiusDp, Color.WHITE));
    }

    static FrameLayout.LayoutParams createLayoutParams() {
        return new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, Dim.dp(HEIGHT_DP),
                Gravity.TOP | Gravity.END);
    }

    /**
     * Shows the number of the selected match.
     */
    void setMatch(int index, int count) {
        setPreviewMode(false);
        CustomDialog.setEnabled(previousButton, count > 1);
        CustomDialog.setEnabled(nextButton, count > 1);
        textView.setText(createCounter(index, count, COLOR_MATCH));
    }

    /**
     * Shows the match under the finger while the seekbar is dragged.
     */
    void setPreview(int index, int count, String time, Snippet snippet) {
        setPreviewMode(true);
        SpannableStringBuilder text = createCounter(index, count, COLOR_PREVIEW);
        text.append(" · ");
        text.append(time, new StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append("  ");
        TranscriptSearchSheet.appendSnippet(text, snippet, COLOR_MATCH, Color.TRANSPARENT);
        textView.setText(text);
    }

    private void setPreviewMode(boolean preview) {
        final int visibility = preview ? GONE : VISIBLE;
        previousButton.setVisibility(visibility);
        nextButton.setVisibility(visibility);
        closeButton.setVisibility(visibility);
        expandIcon.setVisibility(visibility);
        textView.setMaxWidth(Dim.dp(preview ? PREVIEW_MAX_WIDTH_DP : COUNTER_MAX_WIDTH_DP));
    }

    private static SpannableStringBuilder createCounter(int index, int count, int color) {
        SpannableStringBuilder text = new SpannableStringBuilder(str("morphe_transcript_search_counter",
                String.valueOf(index + 1), String.valueOf(count)));
        text.setSpan(new StyleSpan(Typeface.BOLD), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new ForegroundColorSpan(color), 0, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    void setShown(boolean show) {
        if (shown == show) return;
        shown = show;

        animate().cancel();
        if (show) {
            setVisibility(VISIBLE);
            bringToFront();
            animate().alpha(1).setDuration(FADE_IN_MILLISECONDS);
        } else {
            animate().alpha(0).setDuration(FADE_OUT_MILLISECONDS).withEndAction(() -> setVisibility(GONE));
        }
    }

    /**
     * Hides the bar without a fade.
     */
    void hide() {
        shown = false;
        animate().cancel();
        setAlpha(0);
        setVisibility(GONE);
    }

    /**
     * Keeps the bar below the top buttons of the player.
     */
    void updatePlacement() {
        final boolean fullscreen = PlayerType.getCurrent() == PlayerType.WATCH_WHILE_FULLSCREEN;
        final int topMargin = Dim.dp(fullscreen ? 54 : 48);
        final int endMargin = Dim.dp(fullscreen ? 20 : 10);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) getLayoutParams();
        if (params.topMargin != topMargin || params.getMarginEnd() != endMargin) {
            params.topMargin = topMargin;
            params.setMarginEnd(endMargin);
            setLayoutParams(params);
        }
    }
}
