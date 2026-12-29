/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.music.patches.MusicGlassMiniplayer;
import app.morphe.extension.music.patches.MusicGlassNavigationBar;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.settings.IntegerSetting;
import app.morphe.extension.shared.settings.preference.SeekBarsPreviewPreference;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.glass.GlassCapsuleDrawable;

/**
 * Sets the corner radius, the artwork padding, the rim brightness and the opacity of the glass miniplayer,
 * with a preview of the miniplayer that follows the sliders.
 */
@SuppressWarnings("unused")
public class MusicGlassMiniplayerPreference extends SeekBarsPreviewPreference {

    private static final IntegerSetting[] SETTINGS = {
            Settings.MINIPLAYER_GLASS_CORNER_RADIUS,
            Settings.MINIPLAYER_GLASS_ARTWORK_PADDING,
            Settings.MINIPLAYER_GLASS_RIM,
            Settings.MINIPLAYER_GLASS_OPACITY
    };

    private static final String[] TITLES = {
            "morphe_corner_radius_title",
            "morphe_music_miniplayer_glass_artwork_padding_title",
            "morphe_music_rim_brightness_title",
            "morphe_music_opacity_title"
    };

    private static final int INDEX_CORNER_RADIUS = 0;
    private static final int INDEX_ARTWORK_PADDING = 1;
    private static final int INDEX_RIM = 2;
    private static final int INDEX_OPACITY = 3;

    public MusicGlassMiniplayerPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected IntegerSetting[] getSettings() {
        return SETTINGS;
    }

    @Override
    protected String[] getTitleKeys() {
        return TITLES;
    }

    @Override
    protected View createPreview(Context context, int[] values) {
        return new PreviewView(context, values);
    }

    @Override
    protected void updatePreview(View preview, int[] values) {
        ((PreviewView) preview).update();
    }

    /**
     * The miniplayer at its real size over some content, so the translucency of the glass shows.
     */
    private static final class PreviewView extends View implements GlassCapsuleDrawable.Host {
        private static final int HEIGHT = Dim.dp(120);
        private static final int MARGIN = MusicGlassNavigationBar.MARGIN_HORIZONTAL;

        private final int[] values;
        private final GlassCapsuleDrawable glass;
        private final boolean lightTint = Settings.MINIPLAYER_GLASS_LIGHT.get();
        private final MiniplayerPreviewDrawer content = new MiniplayerPreviewDrawer();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Rect card = new Rect();

        PreviewView(Context context, int[] values) {
            super(context);
            this.values = values;
            glass = new GlassCapsuleDrawable(this, this, 1);
            glass.setTintColor(MiniplayerPreviewDrawer.getTintColor());
        }

        void update() {
            glass.setStyle(values[INDEX_OPACITY] / 50f, lightTint, values[INDEX_RIM] / 50f);
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            setMeasuredDimension(getDefaultSize(getSuggestedMinimumWidth(), widthMeasureSpec), HEIGHT);
        }

        @Override
        public void getCapsule(Rect bounds, RectF capsule) {
            capsule.set(bounds);
        }

        @Nullable
        @Override
        public View getSelectedTabView() {
            return null;
        }

        @Override
        public float getCornerRadius(RectF capsule) {
            return MusicGlassMiniplayer.getCornerRadius(Dim.dp(values[INDEX_CORNER_RADIUS]), capsule.height());
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            drawPreviewScreen(canvas, paint, rect, getWidth(), getHeight(), 0.92f);

            final int top = (getHeight() - MiniplayerPreviewDrawer.CARD_HEIGHT) / 2;
            card.set(MARGIN, top, getWidth() - MARGIN, top + MiniplayerPreviewDrawer.CARD_HEIGHT);
            glass.setBounds(card);
            glass.draw(canvas);

            content.draw(canvas, card, Dim.dp(values[INDEX_CORNER_RADIUS]), Dim.dp(values[INDEX_ARTWORK_PADDING]));
        }
    }
}
