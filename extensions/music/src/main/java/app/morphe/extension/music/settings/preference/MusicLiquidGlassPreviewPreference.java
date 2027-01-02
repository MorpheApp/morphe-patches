/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;

import app.morphe.extension.music.patches.MusicGlassMiniplayer;
import app.morphe.extension.music.patches.MusicGlassNavigationBar;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.LiquidGlassPreviewPreference;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.glass.GlassStyle;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassEngine.Surface;
import app.morphe.extension.shared.ui.glass.liquid.LiquidGlassPreview;

@SuppressWarnings("unused")
public final class MusicLiquidGlassPreviewPreference extends LiquidGlassPreviewPreference {

    public MusicLiquidGlassPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected LiquidGlassPreview createPreview(Context context) {
        return new PreviewView(context);
    }

    /**
     * The navigation bar with the miniplayer above it.
     */
    @SuppressLint("ViewConstructor")
    private static final class PreviewView extends LiquidGlassPreview {
        private static final int MINIPLAYER_GAP = Dim.dp8;

        private final Surface miniplayerSurface = new Surface();
        private final RectF miniplayer = new RectF();
        private final Rect card = new Rect();
        private final MiniplayerPreviewDrawer content = new MiniplayerPreviewDrawer();

        PreviewView(Context context) {
            super(context, MusicGlassNavigationBar.LIQUID_GLASS,
                    str("morphe_music_navigation_bar_glass_preview_home"),
                    str("morphe_music_navigation_bar_glass_preview_samples"),
                    str("morphe_music_navigation_bar_glass_preview_library"));
        }

        /**
         * The sliders keep the default look of the frosted glass at 50.
         */
        private static float getScale(IntegerSetting setting) {
            return SeekBarPreference.clampToRange(setting) / 50f;
        }

        @Override
        protected float getCornerRadiusFraction() {
            return MusicGlassNavigationBar.getCornerRadiusFraction();
        }

        @Override
        protected float getOpacityScale() {
            return getScale(Settings.NAVIGATION_BAR_GLASS_OPACITY);
        }

        @Override
        protected float getRimScale() {
            return getScale(Settings.NAVIGATION_BAR_GLASS_RIM);
        }

        @Override
        protected int getTintColor() {
            return Settings.NAVIGATION_BAR_GLASS_ALBUM_TINT.get() ? MusicGlassNavigationBar.getAlbumColor() : 0;
        }

        @Override
        protected boolean isBubbleShown() {
            return !Settings.NAVIGATION_BAR_GLASS_HIDE_INDICATOR.get();
        }

        @Override
        protected void drawContent(Canvas canvas) {
            final float bottom = GlassStyle.isOff() ? bar.top : bar.top - MINIPLAYER_GAP;
            miniplayer.set(bar.left, bottom - MiniplayerPreviewDrawer.CARD_HEIGHT, bar.right, bottom);
            final float cornerRadius = Dim.dp(SeekBarPreference.clampToRange(Settings.MINIPLAYER_GLASS_CORNER_RADIUS));

            setLook(MusicGlassMiniplayer.LIQUID_GLASS, miniplayer, getScale(Settings.MINIPLAYER_GLASS_OPACITY),
                    getScale(Settings.MINIPLAYER_GLASS_RIM), MiniplayerPreviewDrawer.getTintColor());
            drawGlass(canvas, miniplayerSurface, miniplayer,
                    MusicGlassMiniplayer.getCornerRadius(cornerRadius, miniplayer.height()));

            miniplayer.round(card);
            content.draw(canvas, card, cornerRadius,
                    Dim.dp(SeekBarPreference.clampToRange(Settings.MINIPLAYER_GLASS_ARTWORK_PADDING)));
        }
    }
}
