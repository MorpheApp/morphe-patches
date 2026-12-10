/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6190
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
import app.morphe.extension.shared.ui.Dim;

/**
 * Bar shown at the bottom of the player while the full-screen player hides the player controls:
 * the live lyrics line, the cover, title and artist of the song, and the playback progress.
 */
@SuppressLint("ViewConstructor")
final class FullscreenPlayerOverlay extends FrameLayout {

    private static final long REFRESH_INTERVAL_MS = 250;
    private static final int PROGRESS_MAX = 1000;
    private static final int SCRIM_HEIGHT_DP = 260;
    private static final int HORIZONTAL_PADDING_DP = 24;
    private static final int BOTTOM_PADDING_DP = 20;
    private static final int COVER_SIZE_DP = 48;
    private static final int COVER_RADIUS_DP = 8;
    /**
     * Extra height above and below the lyrics line that still counts as a tap on it.
     */
    private static final int LYRICS_TAP_SLOP_DP = 8;
    private static final int TEXT_SHADOW_COLOR = 0x80000000;
    private static final int ARTIST_TEXT_COLOR = 0xB8FFFFFF;
    private static final int TIME_TEXT_COLOR = 0xB3FFFFFF;
    private static final int PROGRESS_BACKGROUND_COLOR = 0x4DFFFFFF;

    /**
     * Player artwork, used for the cover if the metadata has none.
     */
    private final ImageView playerThumbnail;
    private final LinearLayout bottomContainer;
    private final PlayerLiveLyricsView lyricsView;
    private final ImageView coverView;
    private final TextView titleView;
    private final TextView artistView;
    private final ProgressBar progressBar;
    private final TextView elapsedView;
    private final TextView remainingView;

    @Nullable
    private Bitmap shownCover;
    @Nullable
    private Drawable shownThumbnailDrawable;
    private boolean refreshing;

    private final Runnable refreshRunnable = new Runnable() {
        @Override
        public void run() {
            refreshContent();
            postDelayed(this, REFRESH_INTERVAL_MS);
        }
    };

    FullscreenPlayerOverlay(Context context, ImageView playerThumbnail) {
        super(context);
        this.playerThumbnail = playerThumbnail;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setAlpha(0);
        setVisibility(GONE);

        // Darkens the bottom of the video, so the bar can be read over bright frames.
        View scrim = new View(context);
        ShapeDrawable scrimDrawable = new ShapeDrawable(new RectShape());
        scrimDrawable.setShaderFactory(new ShapeDrawable.ShaderFactory() {
            @Override
            public Shader resize(int width, int height) {
                return new LinearGradient(0, 0, 0, height,
                        new int[]{Color.TRANSPARENT, 0x20000000, 0x6E000000, 0xB3000000},
                        new float[]{0f, 0.35f, 0.72f, 1f},
                        Shader.TileMode.CLAMP);
            }
        });
        scrim.setBackground(scrimDrawable);
        addView(scrim, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(SCRIM_HEIGHT_DP), Gravity.BOTTOM));

        bottomContainer = new LinearLayout(context);
        bottomContainer.setOrientation(LinearLayout.VERTICAL);
        addView(bottomContainer, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        updateBottomInset();

        lyricsView = new PlayerLiveLyricsView(context);
        LinearLayout.LayoutParams lyricsParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lyricsParams.bottomMargin = Dim.dp(8);
        bottomContainer.addView(lyricsView, lyricsParams);

        LinearLayout songRow = new LinearLayout(context);
        songRow.setOrientation(LinearLayout.HORIZONTAL);
        songRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams songRowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        songRowParams.bottomMargin = Dim.dp(14);
        bottomContainer.addView(songRow, songRowParams);

        final int coverRadius = Dim.dp(COVER_RADIUS_DP);
        coverView = new ImageView(context);
        coverView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverView.setClipToOutline(true);
        coverView.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), coverRadius);
            }
        });
        final int coverSize = Dim.dp(COVER_SIZE_DP);
        songRow.addView(coverView, new LinearLayout.LayoutParams(coverSize, coverSize));

        LinearLayout textColumn = new LinearLayout(context);
        textColumn.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams textColumnParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        textColumnParams.setMarginStart(Dim.dp(14));
        songRow.addView(textColumn, textColumnParams);

        titleView = createMarqueeText(context, 16, Color.WHITE);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        textColumn.addView(titleView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        artistView = createMarqueeText(context, 14, ARTIST_TEXT_COLOR);
        LinearLayout.LayoutParams artistParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        artistParams.topMargin = Dim.dp(2);
        textColumn.addView(artistView, artistParams);

        progressBar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(PROGRESS_MAX);
        progressBar.setProgressDrawable(createProgressDrawable());
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Dim.dp(3));
        progressParams.bottomMargin = Dim.dp(6);
        bottomContainer.addView(progressBar, progressParams);

        LinearLayout timeRow = new LinearLayout(context);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        bottomContainer.addView(timeRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        elapsedView = createTimeText(context);
        timeRow.addView(elapsedView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        remainingView = createTimeText(context);
        timeRow.addView(remainingView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private static TextView createMarqueeText(Context context, float sizeSp, int color) {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.MARQUEE);
        view.setMarqueeRepeatLimit(-1);
        // Marquee scrolls only while the view is selected.
        view.setSelected(true);
        view.setShadowLayer(Dim.dp(3), 0, Dim.dp(1), TEXT_SHADOW_COLOR);
        return view;
    }

    private static TextView createTimeText(Context context) {
        TextView view = new TextView(context);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        view.setTextColor(TIME_TEXT_COLOR);
        return view;
    }

    private static Drawable createProgressDrawable() {
        final float radius = Dim.dp(2);
        GradientDrawable background = new GradientDrawable();
        background.setColor(PROGRESS_BACKGROUND_COLOR);
        background.setCornerRadius(radius);

        GradientDrawable fill = new GradientDrawable();
        fill.setColor(Color.WHITE);
        fill.setCornerRadius(radius);

        LayerDrawable layer = new LayerDrawable(new Drawable[]{
                background, new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)
        });
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }

    /**
     * Gives this view the bounds and visibility of the anchor view.
     *
     * @param alpha Transparency of this view.
     */
    void update(View anchor, float alpha) {
        ViewGroup.LayoutParams anchorParams = anchor.getLayoutParams();
        ViewGroup.LayoutParams params = getLayoutParams();
        if (params.width != anchorParams.width || params.height != anchorParams.height) {
            params.width = anchorParams.width;
            params.height = anchorParams.height;
            setLayoutParams(params);
        }

        // The parent may lay out this view elsewhere than the anchor.
        final float x = anchor.getLeft() + anchor.getTranslationX() - getLeft();
        final float y = anchor.getTop() + anchor.getTranslationY() - getTop();
        if (getTranslationX() != x) setTranslationX(x);
        if (getTranslationY() != y) setTranslationY(y);

        final boolean shown = anchor.getVisibility() == VISIBLE && alpha > 0;
        final int visibility = shown ? VISIBLE : GONE;
        if (getVisibility() != visibility) setVisibility(visibility);
        if (getAlpha() != alpha) setAlpha(alpha);

        if (shown) {
            updateBottomInset();
        }
        setRefreshing(shown);
    }

    @Override
    protected void onDetachedFromWindow() {
        setRefreshing(false);
        super.onDetachedFromWindow();
    }

    /**
     * @return If the screen position is on the live lyrics line.
     */
    boolean isOnLyrics(float rawX, float rawY) {
        if (getVisibility() != VISIBLE || lyricsView.getVisibility() != VISIBLE) return false;

        int[] location = new int[2];
        lyricsView.getLocationOnScreen(location);
        final int slop = Dim.dp(LYRICS_TAP_SLOP_DP);
        return rawX >= location[0] && rawX <= location[0] + lyricsView.getWidth()
                && rawY >= location[1] - slop && rawY <= location[1] + lyricsView.getHeight() + slop;
    }

    private void setRefreshing(boolean refreshing) {
        if (this.refreshing == refreshing) return;
        this.refreshing = refreshing;
        removeCallbacks(refreshRunnable);
        if (refreshing) {
            refreshRunnable.run();
        }
    }

    /**
     * Keeps the bar above the navigation bar.
     */
    @SuppressWarnings("deprecation")
    private void updateBottomInset() {
        int navigationBarHeight = 0;
        WindowInsets insets = getRootWindowInsets();
        if (insets != null) {
            navigationBarHeight = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                    : insets.getSystemWindowInsetBottom();
        }
        final int horizontal = Dim.dp(HORIZONTAL_PADDING_DP);
        final int bottom = Dim.dp(BOTTOM_PADDING_DP) + navigationBarHeight;
        if (bottomContainer.getPaddingBottom() != bottom || bottomContainer.getPaddingStart() != horizontal) {
            bottomContainer.setPaddingRelative(horizontal, 0, horizontal, bottom);
        }
    }

    private void refreshContent() {
        updateCover();
        setTextIfChanged(titleView, AnimatedArtworkPatch.getCurrentTitle());
        setTextIfChanged(artistView, AnimatedArtworkPatch.getCurrentArtist());

        final long duration = AnimatedArtworkPatch.getCurrentDurationMs();
        final long position = AnimatedArtworkPatch.getCurrentPositionMs();
        setTextIfChanged(elapsedView, formatTime(position));
        if (duration > 0) {
            progressBar.setProgress((int) Math.min(PROGRESS_MAX, position * PROGRESS_MAX / duration));
            setTextIfChanged(remainingView, "-" + formatTime(duration - position));
        } else {
            progressBar.setProgress(0);
            setTextIfChanged(remainingView, "");
        }
    }

    private void updateCover() {
        Bitmap cover = AnimatedArtworkPatch.getCurrentCover();
        if (cover != null) {
            if (cover != shownCover) {
                shownCover = cover;
                shownThumbnailDrawable = null;
                coverView.setImageBitmap(cover);
            }
            return;
        }

        // A drawable can be shown by only one view, so show a copy of the player artwork.
        Drawable thumbnailDrawable = playerThumbnail.getDrawable();
        if (thumbnailDrawable == null || thumbnailDrawable == shownThumbnailDrawable) return;
        Drawable.ConstantState state = thumbnailDrawable.getConstantState();
        if (state == null) return;

        shownCover = null;
        shownThumbnailDrawable = thumbnailDrawable;
        Drawable copy = state.newDrawable(getResources()).mutate();
        // The animated artwork makes the player artwork transparent.
        copy.setAlpha(255);
        coverView.setImageDrawable(copy);
    }

    private static void setTextIfChanged(TextView view, @Nullable String text) {
        if (text == null) text = "";
        if (!text.contentEquals(view.getText())) {
            view.setText(text);
        }
    }

    private static String formatTime(long milliseconds) {
        final long seconds = Math.max(0, milliseconds / 1000);
        return String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }
}
