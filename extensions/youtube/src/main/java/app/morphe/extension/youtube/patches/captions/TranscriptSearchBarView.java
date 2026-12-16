/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.TranslucentDrawable;
import app.morphe.extension.youtube.patches.captions.TranscriptSearchIndex.Snippet;
import app.morphe.extension.youtube.shared.PlayerType;

/**
 * Compact top-right match navigation capsule shown alongside YouTube's player controls (or briefly
 * after seeking to a match), fading away completely to {@link View#GONE} during normal playback:
 * {@code [<] [2 / 12] [>] [x]}.
 */
@SuppressLint("ViewConstructor")
final class TranscriptSearchBarView extends LinearLayout {

    private static final int COLOR_BAR_BG = 0xDC121216;
    private static final int COLOR_BAR_STROKE = 0x34FFFFFF;
    private static final int COLOR_CHIP_BG = 0x22FFFFFF;
    private static final int COLOR_TEXT_PRIMARY = 0xFFF5F5F7;
    private static final int COLOR_TEXT_MUTED = 0xB8F5F5F7;
    private static final int COLOR_ACCENT_AMBER = 0xFFFFD54F;
    private static final int COLOR_ACCENT_EMERALD = 0xFF69F0AE;
    private static final int COLOR_RIPPLE = 0x40FFFFFF;

    static final int BAR_HEIGHT_DP = 34;
    private static final int NAV_BTN_WIDTH_DP = 32;
    private static final int CLOSE_BTN_WIDTH_DP = 30;
    private static final long FADE_IN_MS = 140L;
    private static final long FADE_OUT_MS = 180L;

    private final LinearLayout centerChip;
    private final TextView statusTextView;
    private final ImageView caretIconView;
    private final ImageView prevButton;
    private final ImageView nextButton;
    private final ImageView closeButton;

    private int boundIndex;
    private int boundTotal;
    private boolean targetShown;

    TranscriptSearchBarView(
            Context context,
            Runnable onPrev,
            Runnable onNext,
            Runnable onOpenList,
            Runnable onClose
    ) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClickable(true);
        setFocusable(true);
        setElevation(Dim.dp6);

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(COLOR_BAR_BG);
        pillBg.setCornerRadius(Dim.dp(BAR_HEIGHT_DP / 2));
        pillBg.setStroke(Dim.dp1, COLOR_BAR_STROKE);
        setBackground(pillBg);
        setPadding(Dim.dp2, 0, Dim.dp2, 0);

        prevButton = createIconButton(context, GlyphDrawable.KIND_CHEVRON_LEFT,
                str("morphe_transcript_search_previous"), () -> {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    onPrev.run();
                });
        addView(prevButton, new LayoutParams(Dim.dp(NAV_BTN_WIDTH_DP), Dim.dp(BAR_HEIGHT_DP)));

        centerChip = new LinearLayout(context);
        centerChip.setOrientation(HORIZONTAL);
        centerChip.setGravity(Gravity.CENTER_VERTICAL);
        centerChip.setPadding(Dim.dp8, 0, Dim.dp8, 0);
        centerChip.setBackground(createCircleRipple(Dim.dp(13), COLOR_CHIP_BG));
        centerChip.setContentDescription(str("morphe_transcript_search_open_list"));
        centerChip.setOnClickListener(v -> onOpenList.run());

        Drawable lensDrawable = ResourceUtils.getDrawable("morphe_transcript_search_button_idle");
        if (lensDrawable != null) {
            ImageView lensIcon = new ImageView(context);
            Drawable tinted = lensDrawable.mutate();
            tinted.setTint(COLOR_TEXT_MUTED);
            lensIcon.setImageDrawable(tinted);
            LayoutParams iconParams = new LayoutParams(Dim.dp(13), Dim.dp(13));
            iconParams.setMarginEnd(Dim.dp4);
            centerChip.addView(lensIcon, iconParams);
        }

        statusTextView = new TextView(context);
        statusTextView.setSingleLine(true);
        statusTextView.setEllipsize(TextUtils.TruncateAt.END);
        statusTextView.setTextColor(COLOR_TEXT_PRIMARY);
        statusTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        statusTextView.setFontFeatureSettings("tnum");
        statusTextView.setMaxWidth(Dim.dp(210));
        statusTextView.setGravity(Gravity.CENTER_VERTICAL);
        centerChip.addView(statusTextView, new LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));

        caretIconView = new ImageView(context);
        caretIconView.setImageDrawable(new GlyphDrawable(
                GlyphDrawable.KIND_CHEVRON_DOWN, COLOR_TEXT_MUTED, Dim.dp(11), Dim.dp(1.6f)));
        caretIconView.setScaleType(ImageView.ScaleType.CENTER);
        LayoutParams caretParams = new LayoutParams(Dim.dp(12), Dim.dp(12));
        caretParams.setMarginStart(Dim.dp(3));
        centerChip.addView(caretIconView, caretParams);

        LayoutParams chipParams = new LayoutParams(LayoutParams.WRAP_CONTENT, Dim.dp(26));
        chipParams.setMarginStart(Dim.dp1);
        chipParams.setMarginEnd(Dim.dp1);
        addView(centerChip, chipParams);

        nextButton = createIconButton(context, GlyphDrawable.KIND_CHEVRON_RIGHT,
                str("morphe_transcript_search_next"), () -> {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    onNext.run();
                });
        addView(nextButton, new LayoutParams(Dim.dp(NAV_BTN_WIDTH_DP), Dim.dp(BAR_HEIGHT_DP)));

        closeButton = createIconButton(context, GlyphDrawable.KIND_CLOSE,
                str("morphe_transcript_search_close"), onClose);
        addView(closeButton, new LayoutParams(Dim.dp(CLOSE_BTN_WIDTH_DP), Dim.dp(BAR_HEIGHT_DP)));
    }

    void bindMatch(int zeroBasedIndex, int totalCount) {
        this.boundIndex = zeroBasedIndex;
        this.boundTotal = totalCount;

        final boolean multiple = totalCount > 1;
        prevButton.setEnabled(multiple);
        nextButton.setEnabled(multiple);
        prevButton.setAlpha(multiple ? 1f : 0.38f);
        nextButton.setAlpha(multiple ? 1f : 0.38f);
        prevButton.setVisibility(View.VISIBLE);
        nextButton.setVisibility(View.VISIBLE);
        closeButton.setVisibility(View.VISIBLE);

        renderCompactCounter();
    }

    void bindSeekbarHoverPreview(
            int zeroBasedIndex,
            int totalCount,
            String timestampText,
            Snippet snippet
    ) {
        prevButton.setVisibility(View.GONE);
        nextButton.setVisibility(View.GONE);
        closeButton.setVisibility(View.GONE);
        caretIconView.setVisibility(View.GONE);

        String counter = str("morphe_transcript_search_counter",
                String.valueOf(zeroBasedIndex + 1), String.valueOf(totalCount));
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(counter);
        sb.setSpan(new StyleSpan(Typeface.BOLD), 0, counter.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ForegroundColorSpan(COLOR_ACCENT_EMERALD),
                0, counter.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        sb.append(" \u00B7 ");
        final int timeStart = sb.length();
        sb.append(timestampText);
        sb.setSpan(new StyleSpan(Typeface.BOLD), timeStart, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        sb.append("  ");
        final int snippetOffset = sb.length();
        String snippetText = snippet.text();
        sb.append(snippetText);

        final int spanCount = snippet.spanCount();
        int[] starts = snippet.highlightStarts();
        int[] ends = snippet.highlightEnds();
        for (int i = 0; i < spanCount; i++) {
            final int hStart = Math.max(0, Math.min(starts[i], snippetText.length()));
            final int hEnd = Math.max(hStart, Math.min(ends[i], snippetText.length()));
            if (hEnd > hStart) {
                sb.setSpan(new StyleSpan(Typeface.BOLD),
                        snippetOffset + hStart, snippetOffset + hEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new ForegroundColorSpan(COLOR_ACCENT_AMBER),
                        snippetOffset + hStart, snippetOffset + hEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        statusTextView.setMaxWidth(Dim.dp(248));
        statusTextView.setText(sb);
    }

    void clearSeekbarHoverPreview() {
        if (boundTotal <= 0) return;
        prevButton.setVisibility(View.VISIBLE);
        nextButton.setVisibility(View.VISIBLE);
        closeButton.setVisibility(View.VISIBLE);
        statusTextView.setMaxWidth(Dim.dp(210));
        renderCompactCounter();
    }

    private void renderCompactCounter() {
        caretIconView.setVisibility(View.VISIBLE);
        String counter = str("morphe_transcript_search_counter",
                String.valueOf(boundIndex + 1), String.valueOf(boundTotal));
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(counter);
        sb.setSpan(new StyleSpan(Typeface.BOLD), 0, counter.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ForegroundColorSpan(COLOR_ACCENT_AMBER),
                0, counter.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        statusTextView.setText(sb);
    }

    void setShownAnimated(boolean shown, boolean immediate) {
        if (immediate) {
            animate().cancel();
            targetShown = shown;
            setAlpha(shown ? 1f : 0f);
            setVisibility(shown ? View.VISIBLE : View.GONE);
            if (shown) bringToFront();
            return;
        }

        if (targetShown == shown && ((shown && getVisibility() == View.VISIBLE)
                || (!shown && getVisibility() == View.GONE))) {
            return;
        }
        targetShown = shown;
        animate().cancel();

        if (shown) {
            if (getVisibility() != View.VISIBLE) {
                setAlpha(0f);
                setVisibility(View.VISIBLE);
            }
            bringToFront();
            animate()
                    .alpha(1f)
                    .setDuration(FADE_IN_MS)
                    .withEndAction(null)
                    .start();
        } else if (getVisibility() == View.VISIBLE) {
            animate()
                    .alpha(0f)
                    .setDuration(FADE_OUT_MS)
                    .withEndAction(() -> {
                        if (!targetShown) {
                            setVisibility(View.GONE);
                        }
                    })
                    .start();
        }
    }

    void updatePlacement() {
        ViewGroup.LayoutParams rawParams = getLayoutParams();
        if (!(rawParams instanceof FrameLayout.LayoutParams params)) {
            return;
        }
        final boolean fullscreen = PlayerType.getCurrent() == PlayerType.WATCH_WHILE_FULLSCREEN;
        final int topMargin = fullscreen ? Dim.dp(54) : Dim.dp(48);
        final int endMargin = fullscreen ? Dim.dp(20) : Dim.dp(10);

        if (params.topMargin != topMargin || params.getMarginEnd() != endMargin) {
            params.topMargin = topMargin;
            params.setMarginEnd(endMargin);
            setLayoutParams(params);
        }
    }

    private static ImageView createIconButton(Context context, int glyphKind, String contentDesc, Runnable onClick) {
        ImageView btn = new ImageView(context);
        btn.setImageDrawable(new GlyphDrawable(glyphKind, COLOR_TEXT_PRIMARY));
        btn.setScaleType(ImageView.ScaleType.CENTER);
        btn.setContentDescription(contentDesc);
        btn.setBackground(createCircleRipple(Dim.dp(BAR_HEIGHT_DP / 2), Color.TRANSPARENT));
        btn.setOnClickListener(v -> onClick.run());
        return btn;
    }

    private static Drawable createCircleRipple(int radiusPx, int fillColor) {
        GradientDrawable content = null;
        if (fillColor != Color.TRANSPARENT) {
            content = new GradientDrawable();
            content.setColor(fillColor);
            content.setCornerRadius(radiusPx);
        }
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(COLOR_RIPPLE), content, mask);
    }

    /**
     * Crisp vector strokes for Previous, Next, and Close icons without extra XML assets.
     */
    static final class GlyphDrawable extends TranslucentDrawable {
        static final int KIND_CHEVRON_LEFT = 0;
        static final int KIND_CHEVRON_RIGHT = 1;
        static final int KIND_CLOSE = 2;
        static final int KIND_CHEVRON_DOWN = 3;

        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int sizePx;

        GlyphDrawable(int kind, int color) {
            this(kind, color, Dim.dp(17), Dim.dp(1.85f));
        }

        GlyphDrawable(int kind, int color, int sizePx, int strokeWidthPx) {
            this.kind = kind;
            this.sizePx = sizePx;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(strokeWidthPx);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public int getIntrinsicWidth() {
            return sizePx;
        }

        @Override
        public int getIntrinsicHeight() {
            return sizePx;
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            final float cx = b.exactCenterX();
            final float cy = b.exactCenterY();
            final float r = Math.min(b.width(), b.height()) * 0.27f;

            path.rewind();
            if (kind == KIND_CHEVRON_LEFT) {
                path.moveTo(cx + r * 0.45f, cy - r);
                path.lineTo(cx - r * 0.55f, cy);
                path.lineTo(cx + r * 0.45f, cy + r);
            } else if (kind == KIND_CHEVRON_RIGHT) {
                path.moveTo(cx - r * 0.45f, cy - r);
                path.lineTo(cx + r * 0.55f, cy);
                path.lineTo(cx - r * 0.45f, cy + r);
            } else if (kind == KIND_CHEVRON_DOWN) {
                final float dr = Math.min(b.width(), b.height()) * 0.29f;
                path.moveTo(cx - dr, cy - dr * 0.45f);
                path.lineTo(cx, cy + dr * 0.55f);
                path.lineTo(cx + dr, cy - dr * 0.45f);
            } else {
                final float cr = r * 0.82f;
                path.moveTo(cx - cr, cy - cr);
                path.lineTo(cx + cr, cy + cr);
                path.moveTo(cx + cr, cy - cr);
                path.lineTo(cx - cr, cy + cr);
            }
            canvas.drawPath(path, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }
    }
}
