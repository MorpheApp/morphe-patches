/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.shared.settings.preference.SettingsPreviewPreference;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.shortslikephoto.ShortsLikePhotoSettings;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Row with the liked heart of the Shorts player, filled with the picked photo.
 */
@SuppressWarnings("unused")
public final class ShortsLikePhotoPreviewPreference extends SettingsPreviewPreference {

    private static final int HEIGHT_DP = 168;
    private static final int CORNER_RADIUS_DP = 12;
    private static final float PREVIEW_ICON_SIZE_DP = 88;
    private static final int LIKED_HEART_COLOR = 0xFFFF0033;

    @Nullable
    private HeartPreviewView preview;

    public ShortsLikePhotoPreviewPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override
    protected View createView(Context context) {
        preview = new HeartPreviewView(context);
        preview.setBackground(CustomDialog.createRoundedBackground(CORNER_RADIUS_DP, 0));
        preview.setClipToOutline(true);
        return createRow(preview, Dim.dp(HEIGHT_DP));
    }

    @Override
    protected void refresh() {
        if (preview != null) {
            preview.invalidate();
        }
    }

    /**
     * Preview of the liked heart, which is unliked with a tap.
     */
    private static final class HeartPreviewView extends View {
        private boolean liked = true;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint background = new Paint();
        private final RectF dst = new RectF();
        private final float heartBox = Dim.dp(PREVIEW_ICON_SIZE_DP) * ShortsLikePhotoSettings.HEART_ICON_FRACTION;
        private final Path heart = ShortsLikePhotoSettings.createHeartPath(heartBox, heartBox * 0.04f);

        HeartPreviewView(Context context) {
            super(context);
            text.setColor(0xDDFFFFFF);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Typeface.DEFAULT_BOLD);
            text.setTextSize(Dim.dp(12));
            setOnClickListener(v -> {
                liked = !liked;
                invalidate();
            });
        }

        @Override
        protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            if (width <= 0 || height <= 0) return;
            background.setShader(new LinearGradient(0, 0, width, height,
                    new int[]{0xFF1F2430, 0xFF3E2235, 0xFF1C2B3D},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            canvas.drawRect(0, 0, w, h, background);

            float cx = w * 0.5f;
            float cy = h * 0.44f;

            // Default outline heart when unliked, or custom photo / default red heart when liked.
            if (!liked) {
                canvas.save();
                canvas.translate(cx - heartBox * 0.5f, cy - heartBox * 0.5f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Dim.dp(3.2f));
                paint.setColor(Color.WHITE);
                canvas.drawPath(heart, paint);
                canvas.restore();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawText(str("morphe_shorts_like_photo_studio_preview_unliked"), cx, h - Dim.dp(20), text);
                return;
            }

            Bitmap bm = ShortsLikePhotoSettings.getRenderBitmap();
            if (bm != null && Settings.SHORTS_LIKE_PHOTO_ENABLED.get()) {
                float scaled = heartBox * ShortsLikePhotoSettings.getScale();
                dst.set(cx - scaled * 0.5f, cy - scaled * 0.5f,
                        cx + scaled * 0.5f, cy + scaled * 0.5f);
                canvas.drawBitmap(bm, null, dst, paint);
                canvas.drawText(str("morphe_shorts_like_photo_studio_preview_liked_custom"), cx, h - Dim.dp(20), text);
            } else {
                canvas.save();
                canvas.translate(cx - heartBox * 0.5f, cy - heartBox * 0.5f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(LIKED_HEART_COLOR);
                canvas.drawPath(heart, paint);
                canvas.restore();
                String msg = bm == null
                        ? str("morphe_shorts_like_photo_studio_preview_liked_no_photo")
                        : str("morphe_shorts_like_photo_studio_preview_liked_off");
                canvas.drawText(msg, cx, h - Dim.dp(20), text);
            }
        }
    }
}
