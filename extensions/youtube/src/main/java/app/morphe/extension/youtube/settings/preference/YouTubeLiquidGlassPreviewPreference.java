/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;

import java.util.Arrays;

import app.morphe.extension.shared.settings.preference.LiquidGlassPreviewPreference;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPreview;
import app.morphe.extension.youtube.patches.YouTubeGlassNavigationBar;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassBadges;
import app.morphe.extension.youtube.patches.liquidglass.LiquidGlassSettings;

@SuppressWarnings("unused")
public final class YouTubeLiquidGlassPreviewPreference extends LiquidGlassPreviewPreference {

    public YouTubeLiquidGlassPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected LiquidGlassPreview createPreview(Context context) {
        return new PreviewView(context);
    }

    /**
     * The navigation bar with a thumbnail badge above it.
     */
    @SuppressLint("ViewConstructor")
    private static final class PreviewView extends LiquidGlassPreview {
        private static final String BADGE_TEXT = "12:34";
        private static final float BADGE_WIDTH_DP = 52;
        private static final float BADGE_HEIGHT_DP = 24;
        private static final float BADGE_CORNERS = 0.35f;
        private static final int PLAIN_BADGE_COLOR = 0x99000000;

        private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF badge = new RectF();
        private final float[] badgeRadii = new float[8];
        private final Rect sceneBounds = new Rect();

        PreviewView(Context context) {
            super(context, LiquidGlassSettings.NAVIGATION_BAR,
                    str("morphe_unwatched_videos_home_title"),
                    str("morphe_shorts_title"),
                    str("morphe_liquid_glass_studio_preview_tab_subscriptions"),
                    str("morphe_you_button"));
            badgePaint.setColor(PLAIN_BADGE_COLOR);
            textPaint.setColor(Color.WHITE);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTextSize(11 * density);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
        }

        @Override
        protected float getCornerRadiusFraction() {
            return YouTubeGlassNavigationBar.getCornerRadiusFraction();
        }

        @Override
        protected float getOpacityScale() {
            return YouTubeGlassNavigationBar.getOpacityScale();
        }

        @Override
        protected float getRimScale() {
            return YouTubeGlassNavigationBar.getRimScale();
        }

        @Override
        protected void drawContent(Canvas canvas) {
            final float margin = MARGIN_DP * density;
            badge.set(margin, margin, margin + BADGE_WIDTH_DP * density, margin + BADGE_HEIGHT_DP * density);
            final float radius = badge.height() * BADGE_CORNERS;
            Arrays.fill(badgeRadii, radius);
            sceneBounds.set(0, 0, getWidth(), getHeight());
            if (!LiquidGlassBadges.isActive(canvas) || !LiquidGlassBadges.drawBadge(this, canvas, badge, badgeRadii,
                    badge, sceneBounds, 0, 0, 255, density, this::drawScene)) {
                canvas.drawRoundRect(badge, radius, radius, badgePaint);
            }
            canvas.drawText(BADGE_TEXT, badge.centerX(), badge.centerY() + 4 * density, textPaint);
        }
    }
}
