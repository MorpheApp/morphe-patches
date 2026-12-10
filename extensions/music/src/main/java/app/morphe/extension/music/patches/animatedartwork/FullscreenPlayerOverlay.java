/*
 * Copyright 2026 Morphe.
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.animatedartwork;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.RectShape;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.util.Locale;

import app.morphe.extension.music.patches.lyrics.ui.PlayerLiveLyricsView;

/**
 * Mornye-style compact bottom overlay shown in full-screen animated player mode:
 * 1-line synced lyrics preview, 48dp rounded cover + title/artist + play/pause,
 * and progress bar with elapsed/remaining time.
 */
@SuppressLint("ViewConstructor")
final class FullscreenPlayerOverlay extends FrameLayout {

    private static final long TICK_INTERVAL_MS = 250L;

    private final ImageView sourceThumbnail;
    private final View bottomScrim;
    private final LinearLayout bottomContainer;
    private final PlayerLiveLyricsView lyricPreview;
    private final ImageView miniCover;
    @Nullable
    private Bitmap lastArtworkBitmap;
    @Nullable
    private Drawable lastSourceDrawable;
    private final TextView titleView;
    private final TextView artistView;
    private final ProgressBar progressBar;
    private final TextView elapsedView;
    private final TextView remainingView;

    private final int baseHorizontalPaddingPx;
    private final int baseBottomPaddingPx;
    private boolean ticking;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!ticking || !isAttachedToWindow()) return;
            refreshContent();
            postDelayed(this, TICK_INTERVAL_MS);
        }
    };

    FullscreenPlayerOverlay(Context context, ImageView sourceThumbnail) {
        super(context);
        this.sourceThumbnail = sourceThumbnail;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setAlpha(0f);
        setVisibility(GONE);

        baseHorizontalPaddingPx = dp(24);
        baseBottomPaddingPx = dp(20);

        // Seamless progressive gradient scrim behind the bottom controls (no hard top edge).
        bottomScrim = new View(context);
        ShapeDrawable scrim = new ShapeDrawable(new RectShape());
        scrim.setShaderFactory(new ShapeDrawable.ShaderFactory() {
            @Override
            public Shader resize(int width, int height) {
                return new LinearGradient(0, 0, 0, height,
                        new int[]{0x00000000, 0x20000000, 0x6E000000, 0xB3000000},
                        new float[]{0f, 0.35f, 0.72f, 1f},
                        Shader.TileMode.CLAMP);
            }
        });
        bottomScrim.setBackground(scrim);
        addView(bottomScrim, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(260),
                Gravity.BOTTOM
        ));

        bottomContainer = new LinearLayout(context);
        bottomContainer.setOrientation(LinearLayout.VERTICAL);
        bottomContainer.setPadding(baseHorizontalPaddingPx, 0, baseHorizontalPaddingPx, baseBottomPaddingPx);
        LayoutParams containerParams = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM
        );
        addView(bottomContainer, containerParams);

        // Morphe's built-in single-line live karaoke lyrics preview.
        lyricPreview = new PlayerLiveLyricsView(context);
        LinearLayout.LayoutParams lyricParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lyricParams.bottomMargin = dp(8);
        bottomContainer.addView(lyricPreview, lyricParams);

        // Compact track row: 48dp artwork + title/artist + play/pause.
        LinearLayout trackRow = new LinearLayout(context);
        trackRow.setOrientation(LinearLayout.HORIZONTAL);
        trackRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        rowParams.bottomMargin = dp(14);
        bottomContainer.addView(trackRow, rowParams);

        final int coverSize = dp(48);
        final int coverRadius = dp(8);
        miniCover = new ImageView(context);
        miniCover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniCover.setClipToOutline(true);
        miniCover.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), coverRadius);
            }
        });
        trackRow.addView(miniCover, new LinearLayout.LayoutParams(coverSize, coverSize));

        LinearLayout textCol = new LinearLayout(context);
        textCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textColParams = new LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
        );
        textColParams.setMarginStart(dp(14));
        trackRow.addView(textCol, textColParams);

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        titleView.setTextColor(Color.WHITE);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        titleView.setMarqueeRepeatLimit(-1);
        titleView.setSelected(true);
        titleView.setShadowLayer(dp(3), 0f, dp(1), 0x80000000);
        textCol.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        artistView = new TextView(context);
        artistView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        artistView.setTextColor(0xB8FFFFFF);
        artistView.setSingleLine(true);
        artistView.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        artistView.setMarqueeRepeatLimit(-1);
        artistView.setSelected(true);
        artistView.setShadowLayer(dp(3), 0f, dp(1), 0x80000000);
        LinearLayout.LayoutParams artistParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        artistParams.topMargin = dp(2);
        textCol.addView(artistView, artistParams);

        // Thin rounded progress bar.
        progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(1000);
        progressBar.setProgressDrawable(createProgressDrawable());
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(3)
        );
        progressParams.bottomMargin = dp(6);
        bottomContainer.addView(progressBar, progressParams);

        // Elapsed / Remaining time row.
        LinearLayout timeRow = new LinearLayout(context);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomContainer.addView(timeRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        elapsedView = new TextView(context);
        elapsedView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        elapsedView.setTextColor(0xB3FFFFFF);
        timeRow.addView(elapsedView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        View spacer = new View(context);
        timeRow.addView(spacer, new LinearLayout.LayoutParams(0, 0, 1f));

        remainingView = new TextView(context);
        remainingView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        remainingView.setTextColor(0xB3FFFFFF);
        timeRow.addView(remainingView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
    }

    void syncBounds(View anchorView, float visibilityAlpha, float overlayAlpha) {
        ViewGroup.LayoutParams anchorParams = anchorView.getLayoutParams();
        ViewGroup.LayoutParams params = getLayoutParams();
        if (params != null && anchorParams != null
                && (params.width != anchorParams.width || params.height != anchorParams.height)) {
            params.width = anchorParams.width;
            params.height = anchorParams.height;
            setLayoutParams(params);
        }

        final float x = anchorView.getLeft() + anchorView.getTranslationX() - getLeft();
        final float y = anchorView.getTop() + anchorView.getTranslationY() - getTop();
        if (getTranslationX() != x) setTranslationX(x);
        if (getTranslationY() != y) setTranslationY(y);

        final float effectiveAlpha = visibilityAlpha * overlayAlpha;
        final int targetVisibility = anchorView.getVisibility() == VISIBLE && effectiveAlpha > 0.01f
                ? VISIBLE : GONE;
        if (getVisibility() != targetVisibility) {
            setVisibility(targetVisibility);
        }
        if (getAlpha() != effectiveAlpha) {
            setAlpha(effectiveAlpha);
        }

        updateBottomInset();

        if (targetVisibility == VISIBLE) {
            startTicking();
        } else {
            stopTicking();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        stopTicking();
        super.onDetachedFromWindow();
    }

    boolean isTapOnLyricPreview(float rawX, float rawY) {
        if (getVisibility() != VISIBLE || lyricPreview.getVisibility() != VISIBLE) return false;
        int[] loc = new int[2];
        lyricPreview.getLocationOnScreen(loc);
        return rawX >= loc[0] && rawX <= loc[0] + lyricPreview.getWidth()
                && rawY >= loc[1] - dp(8) && rawY <= loc[1] + lyricPreview.getHeight() + dp(8);
    }

    private void startTicking() {
        if (ticking) return;
        ticking = true;
        refreshContent();
        postDelayed(tickRunnable, TICK_INTERVAL_MS);
    }

    private void stopTicking() {
        if (!ticking) return;
        ticking = false;
        removeCallbacks(tickRunnable);
    }

    private void updateBottomInset() {
        int navBottom = 0;
        WindowInsets insets = getRootWindowInsets();
        if (insets != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                navBottom = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
            } else {
                navBottom = insets.getSystemWindowInsetBottom();
            }
        }
        final int targetBottom = baseBottomPaddingPx + navBottom;
        if (bottomContainer.getPaddingBottom() != targetBottom) {
            bottomContainer.setPadding(baseHorizontalPaddingPx, 0, baseHorizontalPaddingPx, targetBottom);
        }
    }

    private void refreshContent() {
        Bitmap artBitmap = AnimatedArtworkPatch.getCurrentArtworkBitmap();
        if (artBitmap != null && artBitmap != lastArtworkBitmap) {
            lastArtworkBitmap = artBitmap;
            lastSourceDrawable = null;
            miniCover.setImageBitmap(artBitmap);
            miniCover.setImageAlpha(255);
        } else if (artBitmap == null) {
            Drawable cover = sourceThumbnail.getDrawable();
            if (cover != null && cover != lastSourceDrawable) {
                lastSourceDrawable = cover;
                Drawable.ConstantState cs = cover.getConstantState();
                Drawable copy = (cs != null ? cs.newDrawable(getResources()) : cover).mutate();
                copy.setAlpha(255);
                miniCover.setImageDrawable(copy);
                miniCover.setImageAlpha(255);
            }
        }

        String title = AnimatedArtworkPatch.getCurrentTitle();
        if (title != null && !title.contentEquals(titleView.getText())) {
            titleView.setText(title);
        }

        String artist = AnimatedArtworkPatch.getCurrentArtist();
        if (artist != null) {
            if (!artist.contentEquals(artistView.getText())) {
                artistView.setText(artist);
            }
            if (artistView.getVisibility() != VISIBLE) artistView.setVisibility(VISIBLE);
        } else if (artistView.getVisibility() != GONE) {
            artistView.setVisibility(GONE);
        }

        final long durationMs = AnimatedArtworkPatch.getCurrentDurationMs();
        final long positionMs = AnimatedArtworkPatch.getCurrentPositionMs();
        if (durationMs > 0) {
            int progress = (int) Math.max(0L, Math.min(1000L, (positionMs * 1000L) / durationMs));
            progressBar.setProgress(progress);
            elapsedView.setText(formatTime(positionMs));
            remainingView.setText("-" + formatTime(Math.max(0L, durationMs - positionMs)));
        } else {
            progressBar.setProgress(0);
            elapsedView.setText(formatTime(positionMs));
            remainingView.setText("");
        }
    }

    private Drawable createProgressDrawable() {
        float radius = dp(2);
        GradientDrawable background = new GradientDrawable();
        background.setColor(0x4DFFFFFF);
        background.setCornerRadius(radius);

        GradientDrawable fill = new GradientDrawable();
        fill.setColor(Color.WHITE);
        fill.setCornerRadius(radius);

        ClipDrawable progress = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layer = new LayerDrawable(new Drawable[]{background, progress});
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }

    private static String formatTime(long ms) {
        long totalSeconds = Math.max(0L, ms / 1000L);
        long minutes = totalSeconds / 60L;
        long seconds = totalSeconds % 60L;
        return String.format(Locale.US, "%d:%02d", minutes, seconds);
    }

    private int dp(int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }
}
