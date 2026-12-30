/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7304
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;

import app.morphe.extension.music.patches.MusicGlassMiniplayer;
import app.morphe.extension.music.patches.MusicGlassNavigationBar;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Draws what the glass miniplayer holds, for the previews in the settings.
 */
final class MiniplayerPreviewDrawer {

    /**
     * The height of the floating miniplayer of the app.
     */
    static final int CARD_HEIGHT = Dim.dp(56);
    private static final int BUTTON_SIZE = Dim.dp(42);
    private static final float ICON_HALF_SIZE = Dim.dp(6);

    /**
     * The color of the album art when no song played yet.
     */
    private static final int SAMPLE_ALBUM_COLOR = 0xFF7B3B5E;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path icon = new Path();

    /**
     * @return The color of the glass, or 0 if it is not tinted.
     */
    static int getTintColor() {
        if (!Settings.MINIPLAYER_GLASS_ALBUM_TINT.get()) return 0;
        final int albumColor = MusicGlassNavigationBar.getAlbumColor();
        return albumColor != 0 ? albumColor : SAMPLE_ALBUM_COLOR;
    }

    /**
     * @param card The glass, of {@link #CARD_HEIGHT}.
     */
    void draw(Canvas canvas, Rect card, float cornerRadius, float artworkPadding) {
        final boolean dark = Utils.isDarkModeEnabled();
        final int foreground = ThemeUtils.getAppForegroundColor();
        final int tintColor = getTintColor();
        final boolean round = Settings.MINIPLAYER_GLASS_SPINNING_ARTWORK.get();

        // The artwork, inset and with corners that follow the card, or round.
        final float cardRadius = MusicGlassMiniplayer.getCornerRadius(cornerRadius, CARD_HEIGHT);
        final float artworkSize = CARD_HEIGHT - 2 * artworkPadding;
        final float artworkRadius = round ? artworkSize / 2
                : MusicGlassMiniplayer.getArtworkRadius(cardRadius, artworkPadding);
        rect.set(card.left + artworkPadding, card.top + artworkPadding, card.left + artworkPadding + artworkSize,
                card.bottom - artworkPadding);
        paint.setColor(tintColor != 0 ? tintColor | 0xFF000000 : dark ? 0xFF5A78A8 : 0xFF7898C8);
        canvas.drawRoundRect(rect, artworkRadius, artworkRadius, paint);
        if (round) {
            // The hole of a record.
            paint.setColor(dark ? Color.rgb(24, 24, 24) : Color.rgb(236, 236, 236));
            canvas.drawCircle(rect.centerX(), rect.centerY(), artworkSize * 0.16f, paint);
        }

        // The title and the artist.
        final float textLeft = rect.right + Dim.dp10;
        final float lineHeight = Dim.dp6;
        final float titleTop = card.top + CARD_HEIGHT * 0.36f - lineHeight / 2;
        rect.set(textLeft, titleTop, textLeft + card.width() * 0.3f, titleTop + lineHeight);
        paint.setColor(foreground);
        paint.setAlpha(225);
        canvas.drawRoundRect(rect, lineHeight / 2, lineHeight / 2, paint);
        final float subtitleTop = card.top + CARD_HEIGHT * 0.64f - lineHeight / 2;
        rect.set(textLeft, subtitleTop, textLeft + card.width() * 0.2f, subtitleTop + lineHeight);
        paint.setAlpha(140);
        canvas.drawRoundRect(rect, lineHeight / 2, lineHeight / 2, paint);

        // The previous, the pause and the next buttons, away from the rounded end.
        paint.setColor(foreground);
        final float centerY = card.exactCenterY();
        final float nextX = card.right - Dim.dp8 - BUTTON_SIZE / 2f;
        final float pauseX = nextX - BUTTON_SIZE;
        final float previousX = pauseX - BUTTON_SIZE;
        drawSkip(canvas, nextX, centerY, 1);
        drawSkip(canvas, previousX, centerY, -1);
        final float bar = Dim.dp(2.5f);
        canvas.drawRect(pauseX - ICON_HALF_SIZE * 0.65f, centerY - ICON_HALF_SIZE,
                pauseX - ICON_HALF_SIZE * 0.65f + bar, centerY + ICON_HALF_SIZE, paint);
        canvas.drawRect(pauseX + ICON_HALF_SIZE * 0.65f - bar, centerY - ICON_HALF_SIZE,
                pauseX + ICON_HALF_SIZE * 0.65f, centerY + ICON_HALF_SIZE, paint);

        // The progress bar, which ends before the rounded corners.
        if (!Settings.MINIPLAYER_GLASS_HIDE_PROGRESS_BAR.get()) {
            final float barHeight = Dim.dp2;
            final float left = card.left + cardRadius;
            final float right = card.right - cardRadius;
            rect.set(left, card.bottom - barHeight, right, card.bottom);
            paint.setAlpha(56);
            canvas.drawRect(rect, paint);
            rect.right = left + (right - left) * 0.45f;
            paint.setAlpha(220);
            canvas.drawRect(rect, paint);
        }
    }

    /**
     * A triangle and a bar, pointing right for the next button and left for the previous button.
     */
    private void drawSkip(Canvas canvas, float x, float y, int direction) {
        final float half = ICON_HALF_SIZE;
        icon.reset();
        icon.moveTo(x - direction * half, y - half);
        icon.lineTo(x - direction * half, y + half);
        icon.lineTo(x + direction * half * 0.5f, y);
        icon.close();
        canvas.drawPath(icon, paint);
        final float barLeft = x + direction * half * 0.5f;
        final float barRight = x + direction * half;
        canvas.drawRect(Math.min(barLeft, barRight), y - half, Math.max(barLeft, barRight), y + half, paint);
    }
}
