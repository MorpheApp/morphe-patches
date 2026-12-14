/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6285
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.askmusic;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.Menu;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.ToolbarButton;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;

@SuppressWarnings("unused")
public final class AskMusicPatch {

    private static final int MENU_ITEM_ID = ResourceUtils.getIdIdentifier("morphe_ask_music_menu_item");

    private AskMusicPatch() {
    }

    /**
     * Injection point.
     */
    public static void showToolbarButton(Menu menu) {
        if (!Settings.ASK_MUSIC_ENABLED.get()) return;

        try {
            ToolbarButton.show(menu, MENU_ITEM_ID, str("morphe_music_ask_music_screen_title"),
                    AskMusicPatch::createToolbarButton);
        } catch (Exception ex) {
            Logger.printException(() -> "showToolbarButton failure", ex);
        }
    }

    private static View createToolbarButton(Activity activity) {
        ImageView button = ToolbarButton.create(activity, MENU_ITEM_ID, str("morphe_music_ask_music_screen_title"));
        button.setImageDrawable(createDiamondSparkle(activity));
        button.setOnClickListener(v -> openStudio(v.getContext()));
        button.setOnLongClickListener(v -> {
            AskMusicPanelDialogs.showSavedPlaylists(v.getContext());
            return true;
        });
        return button;
    }

    private static Drawable createDiamondSparkle(Activity activity) {
        final int sizePx = Math.round(24f * activity.getResources().getDisplayMetrics().density);
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.FILL);
        final Path path = new Path();

        return new Drawable() {
            @Override public int getIntrinsicWidth() { return sizePx; }
            @Override public int getIntrinsicHeight() { return sizePx; }

            @Override
            public void draw(@NonNull Canvas canvas) {
                Rect b = getBounds();
                if (b.width() <= 0 || b.height() <= 0) return;
                float cx = b.exactCenterX();
                float cy = b.exactCenterY();
                float r = Math.min(b.width(), b.height()) * 0.45f;
                float inner = r * 0.21f;
                path.reset();
                path.moveTo(cx, cy - r);
                path.quadTo(cx + inner, cy - inner, cx + r, cy);
                path.quadTo(cx + inner, cy + inner, cx, cy + r);
                path.quadTo(cx - inner, cy + inner, cx - r, cy);
                path.quadTo(cx - inner, cy - inner, cx, cy - r);
                path.close();
                canvas.drawPath(path, paint);
            }

            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    public static void openStudio(Context context) {
        try {
            AskMusicStudioDialog.show(context);
        } catch (Exception ex) {
            Logger.printException(() -> "openStudio failure", ex);
        }
    }
}
