/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6768
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.shortslikephoto;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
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
import android.view.View;
import android.widget.Button;
import android.widget.Switch;

import java.util.List;

import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.settings.preference.PreviewSettingsDialog;

/**
 * Dialog that picks the photo of the Shorts liked heart, with a preview of the heart.
 */
public final class ShortsLikePhotoStudio {

    private static final int PREVIEW_HEIGHT_DP = 168;
    private static final float PREVIEW_ICON_SIZE_DP = 88;
    private static final int LIKED_HEART_COLOR = 0xFFFF0033;

    private ShortsLikePhotoStudio() {
    }

    public static void show(Activity activity, Runnable onDismissed) {
        HeartPreviewView preview = new HeartPreviewView(activity);
        PreviewSettingsDialog dialog = new PreviewSettingsDialog(activity,
                str("morphe_shorts_like_photo_studio_title"), preview, Dim.dp(PREVIEW_HEIGHT_DP));

        Switch[] enabledSwitch = new Switch[1];
        Button pickButton = CustomDialog.createAccentButton(activity, photoButtonText(), null);
        Button removeButton = CustomDialog.createButton(activity, str("morphe_settings_remove"), null);
        removeButton.setVisibility(ShortsLikePhotoSettings.hasPhoto() ? View.VISIBLE : View.GONE);
        pickButton.setOnClickListener(v -> ShortsLikePhotoSettings.launchPicker(() -> {
            pickButton.setText(photoButtonText());
            removeButton.setVisibility(View.VISIBLE);
            enabledSwitch[0].setChecked(true);
            preview.liked = true;
            preview.invalidate();
        }));
        removeButton.setOnClickListener(v -> {
            ShortsLikePhotoSettings.clearPhoto();
            pickButton.setText(photoButtonText());
            removeButton.setVisibility(View.GONE);
            preview.invalidate();
        });
        dialog.addButtonRow(pickButton, removeButton);

        dialog.addSectionTitle(str("morphe_shorts_like_photo_studio_section_shape"));
        dialog.addChips(List.of(Boolean.TRUE, Boolean.FALSE),
                heart -> heart
                        ? str("morphe_shorts_like_photo_studio_heart_fill")
                        : str("morphe_shorts_like_photo_studio_original"),
                ShortsLikePhotoSettings.heartMask,
                heart -> {
                    ShortsLikePhotoSettings.heartMask = heart;
                    ShortsLikePhotoSettings.saveAll();
                    ShortsLikePhotoSettings.invalidateRenderCache();
                    preview.invalidate();
                });

        dialog.addSectionTitle(str("morphe_shorts_like_photo_studio_section_options"));
        enabledSwitch[0] = dialog.addSwitch(
                str("morphe_shorts_like_photo_studio_enabled_title"),
                str("morphe_shorts_like_photo_studio_enabled_summary"),
                ShortsLikePhotoSettings.enabled,
                checked -> {
                    ShortsLikePhotoSettings.enabled = checked;
                    ShortsLikePhotoSettings.saveAll();
                    ShortsCustomLikePatch.invalidateAll();
                    preview.invalidate();
                });
        dialog.addSwitch(
                str("morphe_shorts_like_photo_studio_big_heart_title"),
                str("morphe_shorts_like_photo_studio_big_heart_summary"),
                ShortsLikePhotoSettings.bigHeartEnabled,
                checked -> {
                    ShortsLikePhotoSettings.bigHeartEnabled = checked;
                    ShortsLikePhotoSettings.saveAll();
                    ShortsCustomLikePatch.invalidateAll();
                });
        dialog.addSlider(
                str("morphe_shorts_like_photo_studio_size_title"),
                str("morphe_shorts_like_photo_studio_size_summary"),
                ShortsLikePhotoSettings.SIZE_MIN, ShortsLikePhotoSettings.SIZE_MAX,
                ShortsLikePhotoSettings.sizePercent, "%d%%",
                value -> {
                    ShortsLikePhotoSettings.sizePercent = value;
                    ShortsCustomLikePatch.invalidateAll();
                    preview.invalidate();
                }, ShortsLikePhotoSettings::saveAll);
        dialog.addSwitch(
                str("morphe_shorts_like_photo_studio_rim_title"),
                str("morphe_shorts_like_photo_studio_rim_summary"),
                ShortsLikePhotoSettings.borderEnabled,
                checked -> {
                    ShortsLikePhotoSettings.borderEnabled = checked;
                    ShortsLikePhotoSettings.saveAll();
                    ShortsLikePhotoSettings.invalidateRenderCache();
                    preview.invalidate();
                });

        dialog.addNote(str("morphe_shorts_like_photo_studio_hint"));

        dialog.show(() -> {
            ShortsLikePhotoSettings.clearPendingPickCallback();
            ShortsLikePhotoSettings.saveAll();
            ShortsCustomLikePatch.invalidateAll();
            onDismissed.run();
        });
    }

    private static String photoButtonText() {
        return ShortsLikePhotoSettings.hasPhoto()
                ? str("morphe_shorts_like_photo_studio_change")
                : str("morphe_shorts_like_photo_studio_pick");
    }

    /**
     * Preview of the liked heart, which is unliked with a tap.
     */
    private static final class HeartPreviewView extends View {
        boolean liked = true;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dst = new RectF();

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
        protected void onDraw(Canvas canvas) {
            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            paint.setShader(new LinearGradient(
                    0, 0, w, h,
                    new int[]{0xFF1F2430, 0xFF3E2235, 0xFF1C2B3D},
                    new float[]{0f, 0.55f, 1f},
                    Shader.TileMode.CLAMP
            ));
            canvas.drawRect(0, 0, w, h, paint);
            paint.setShader(null);

            final float iconSize = Dim.dp(PREVIEW_ICON_SIZE_DP);
            final float heartBox = iconSize * ShortsLikePhotoSettings.HEART_ICON_FRACTION;
            float cx = w * 0.5f;
            float cy = h * 0.44f;

            // Default outline heart when unliked, or custom photo / default red heart when liked.
            if (!liked) {
                Path p = ShortsLikePhotoSettings.createHeartPath(heartBox, heartBox * 0.04f);
                canvas.save();
                canvas.translate(cx - heartBox * 0.5f, cy - heartBox * 0.5f);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Dim.dp(3.2f));
                paint.setColor(Color.WHITE);
                canvas.drawPath(p, paint);
                canvas.restore();
                paint.setStyle(Paint.Style.FILL);
                canvas.drawText(str("morphe_shorts_like_photo_studio_preview_unliked"), cx, h - Dim.dp(20), text);
                return;
            }

            Bitmap bm = ShortsLikePhotoSettings.getRenderBitmap();
            if (bm != null && ShortsLikePhotoSettings.enabled) {
                float scaled = heartBox * (ShortsLikePhotoSettings.sizePercent / 100f);
                dst.set(cx - scaled * 0.5f, cy - scaled * 0.5f,
                        cx + scaled * 0.5f, cy + scaled * 0.5f);
                canvas.drawBitmap(bm, null, dst, paint);
                canvas.drawText(str("morphe_shorts_like_photo_studio_preview_liked_custom"), cx, h - Dim.dp(20), text);
            } else {
                Path p = ShortsLikePhotoSettings.createHeartPath(heartBox, heartBox * 0.04f);
                canvas.save();
                canvas.translate(cx - heartBox * 0.5f, cy - heartBox * 0.5f);
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(LIKED_HEART_COLOR);
                canvas.drawPath(p, paint);
                canvas.restore();
                String msg = bm == null
                        ? str("morphe_shorts_like_photo_studio_preview_liked_no_photo")
                        : str("morphe_shorts_like_photo_studio_preview_liked_off");
                canvas.drawText(msg, cx, h - Dim.dp(20), text);
            }
        }
    }
}
