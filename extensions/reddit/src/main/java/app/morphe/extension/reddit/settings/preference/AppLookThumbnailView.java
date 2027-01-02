/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7456
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.settings.preference;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;

import androidx.annotation.ColorInt;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import app.morphe.extension.reddit.patches.AppLook;
import app.morphe.extension.reddit.patches.CornerStylePatch;
import app.morphe.extension.reddit.patches.CornerStylePatch.CornerStyle;
import app.morphe.extension.reddit.patches.GlassNavigationBarPatch.GlassStyle;
import app.morphe.extension.reddit.patches.PostButtonStylePatch.PostButtonStyle;
import app.morphe.extension.reddit.patches.PostCardStylePatch.PostCardStyle;
import app.morphe.extension.reddit.patches.RoundedPostCardsPatch;
import app.morphe.extension.reddit.patches.TabStylePatch.TabStyle;
import app.morphe.extension.reddit.patches.ThemePatch.PreviewColors;
import app.morphe.extension.reddit.settings.Settings;
import app.morphe.extension.shared.ui.Dim;

/**
 * Drawing of an {@link AppLook}, or of a plus sign if there is no look yet.
 */
final class AppLookThumbnailView extends CardThumbnailView {

    private static final int TITLE_ALPHA = Math.round(0.75f * 255);
    private static final int BUTTON_ON_IMAGE_FILL = 0x55000000;
    private static final int BUTTON_ON_IMAGE_BORDER = 0xAAFFFFFF;
    private static final int TITLE_ON_IMAGE_FADE = 0xCC000000;
    private static final int BOTTOM_TABS = 4;
    private static final float[] BUTTON_WIDTHS_DP = {18f, 14f, 12f};

    private final Paint emptyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fadePaint = new Paint();
    private final Path hillPath = new Path();
    private final RectF rect = new RectF();
    private final RectF card = new RectF();
    private final RectF image = new RectF();
    private final float pad = Dim.dp(6f);

    @Nullable
    private AppLook look;
    @Nullable
    private PreviewColors colors;
    private boolean dark;

    AppLookThumbnailView(Context context) {
        super(context);
        emptyPaint.setStyle(Paint.Style.STROKE);
    }

    void setLook(AppLook look, PreviewColors colors, boolean dark) {
        this.look = look;
        this.colors = colors;
        this.dark = dark;
        invalidate();
    }

    void setEmpty() {
        look = null;
        colors = null;
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (look == null) {
            drawEmpty(canvas);
        } else {
            super.onDraw(canvas);
        }
    }

    private void drawEmpty(Canvas canvas) {
        final float inset = Dim.dp1;
        emptyPaint.setColor(ThemePreviewPreference.getDividerColor(
                RedditSettingsStyle.getSettingsBackgroundColor(), RedditSettingsStyle.getSettingsTextColor()));
        emptyPaint.setStrokeWidth(Dim.dp(1.5f));
        emptyPaint.setStrokeCap(Paint.Cap.BUTT);
        emptyPaint.setPathEffect(new DashPathEffect(new float[]{Dim.dp6, Dim.dp4}, 0f));
        canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset,
                cornerRadius - inset, cornerRadius - inset, emptyPaint);

        final float centerX = getWidth() / 2f;
        final float centerY = getHeight() / 2f;
        final float arm = Dim.dp(9f);
        emptyPaint.setColor(RedditSettingsStyle.getSettingsSecondaryTextColor());
        emptyPaint.setStrokeWidth(Dim.dp2);
        emptyPaint.setStrokeCap(Paint.Cap.ROUND);
        emptyPaint.setPathEffect(null);
        canvas.drawLine(centerX - arm, centerY, centerX + arm, centerY, emptyPaint);
        canvas.drawLine(centerX, centerY - arm, centerX, centerY + arm, emptyPaint);
    }

    @Override
    void drawApp(Canvas canvas, float width, float height) {
        AppLook look = this.look;
        PreviewColors colors = this.colors;
        if (look == null || colors == null) {
            return;
        }
        canvas.drawColor(colors.canvas());
        drawTopBar(canvas, look, colors, width);
        drawPost(canvas, look, colors, width, height);
        drawBottomBar(canvas, look, colors, width, height);
    }

    /**
     * @return White for the dark theme or black for the light theme, with the alpha of that theme.
     */
    @ColorInt
    private int contrastColor(int lightAlpha, int darkAlpha) {
        return dark ? Color.argb(darkAlpha, 255, 255, 255) : Color.argb(lightAlpha, 0, 0, 0);
    }

    private void drawTopBar(Canvas canvas, AppLook look, PreviewColors colors, float width) {
        final float avatarSize = Dim.dp10;
        final float avatarTop = (Dim.dp(TOP_BAR_HEIGHT_DP) - avatarSize) / 2f;
        final int avatarPercent = look.valueOf(Settings.AVATAR_SHAPE).cornerPercent;
        final float avatarRadius = avatarSize * (avatarPercent < 0 ? 50 : avatarPercent) / 100f;
        rect.set(pad, avatarTop, pad + avatarSize, avatarTop + avatarSize);
        fillPaint.setColor(LOGO_COLOR);
        canvas.drawRoundRect(rect, avatarRadius, avatarRadius, fillPaint);

        TabStyle style = look.valueOf(Settings.TAB_STYLE);
        final float left = rect.right + Dim.dp4;
        final float right = width - pad;
        final float top = Dim.dp7;
        final float bottom = Dim.dp(19f);
        final float inset = style.glass ? Dim.dp2 : 0f;
        if (style.glass) {
            rect.set(left, top, right, bottom);
            fillPaint.setColor(contrastColor(18, 30));
            drawPill(canvas, rect, fillPaint);
            strokePaint.setStrokeWidth(Dim.dp(0.75f));
            strokePaint.setColor(contrastColor(35, 65));
            drawPill(canvas, rect, strokePaint);
        }

        final float gap = Dim.dp2;
        final float tabWidth = (right - left - 2 * inset - 2 * gap) / 3f;
        for (int i = 0; i < 3; i++) {
            final boolean selected = i == 0;
            final float tabLeft = left + inset + i * (tabWidth + gap);
            rect.set(tabLeft, top + inset, tabLeft + tabWidth, bottom - inset);

            if (style.filled || style.glass) {
                if (!selected) {
                    fillPaint.setColor(style.glass
                            ? ColorUtils.setAlphaComponent(colors.foreground(), 80)
                            : colors.boxes());
                } else {
                    fillPaint.setColor(style.filled ? colors.accentContent() : contrastColor(28, 55));
                }
                drawPill(canvas, rect, fillPaint);
                continue;
            }

            // Tab text, and a line below the selected tab.
            rect.inset(Dim.dp1, 0);
            final float textHeight = Dim.dp(2.5f);
            final float textTop = rect.centerY() - textHeight / 2f;
            if (selected) {
                fillPaint.setColor(colors.accentContent());
                canvas.drawRect(rect.left, bottom - Dim.dp(1.5f), rect.right, bottom, fillPaint);
            }
            rect.set(rect.left, textTop, rect.right, textTop + textHeight);
            fillPaint.setColor(ColorUtils.setAlphaComponent(colors.foreground(), 140));
            drawPill(canvas, rect, fillPaint);
        }
    }

    private void drawPost(Canvas canvas, AppLook look, PreviewColors colors, float width, float height) {
        CornerStyle cornerStyle = look.valueOf(Settings.CORNER_STYLE);
        final float top = Dim.dp(TOP_BAR_HEIGHT_DP);
        final boolean separateCards = look.sets(Settings.FEED_CARDS) && look.valueOf(Settings.FEED_CARDS);
        if (!separateCards) {
            final float sheetRadius = Dim.dp(CornerStylePatch.getCornerSize(8f, cornerStyle));
            rect.set(0, top, width, height);
            fillPaint.setColor(colors.background());
            canvas.drawPath(getRoundedPath(rect, sheetRadius, sheetRadius, 0, 0), fillPaint);
        }

        PostCardStyle cardStyle = look.valueOf(Settings.POST_CARD_STYLE);
        final int frontHillColor = dark ? 0xFF204338 : 0xFF477A65;
        final int baseCardColor;
        if (separateCards && look.sets(Settings.FEED_CARDS_COLOR)) {
            baseCardColor = RoundedPostCardsPatch.getCardColor(
                    colors.background(), look.valueOf(Settings.FEED_CARDS_COLOR));
        } else if (separateCards && !(dark && colors.background() == colors.canvas())) {
            baseCardColor = colors.background();
        } else {
            baseCardColor = colors.boxes();
        }
        final int cardColor = cardStyle == PostCardStyle.MATCH
                ? ColorUtils.blendARGB(baseCardColor, frontHillColor, dark ? 0.42f : 0.28f)
                : baseCardColor;
        final float cardRadius = Math.min(Dim.dp(14f), Dim.dp(CornerStylePatch.getCornerSize(6f, cornerStyle)));
        card.set(pad, top + Dim.dp6, width - pad, height - Dim.dp(25f));
        fillPaint.setColor(cardColor);
        canvas.drawRoundRect(card, cardRadius, cardRadius, fillPaint);

        float imageRadius = cardRadius;
        image.set(card);
        switch (cardStyle) {
            case REDDIT -> {
                // The title is above the image.
                rect.set(card.left + Dim.dp(5f), card.top + Dim.dp(5f),
                        card.right - Dim.dp(14f), card.top + Dim.dp(5f) + Dim.dp4);
                image.set(card.left + Dim.dp(5f), rect.bottom + Dim.dp4,
                        card.right - Dim.dp(5f), card.bottom - Dim.dp(14f));
                imageRadius = Math.max(Dim.dp2, cardRadius * 0.45f);
            }
            case FADE, MATCH -> {
                image.bottom -= Dim.dp12;
                rect.set(card.left + Dim.dp6, card.bottom - Dim.dp(21f),
                        card.right - Dim.dp(14f), card.bottom - Dim.dp(17f));
            }
            case FULL -> rect.set(card.left + Dim.dp6, card.bottom - Dim.dp20,
                    card.right - Dim.dp(14f), card.bottom - Dim.dp16);
        }

        drawImage(canvas, imageRadius, frontHillColor, switch (cardStyle) {
            case REDDIT -> null;
            case FADE, MATCH -> createFade(0.42f, cardColor);
            case FULL -> createFade(0.35f, TITLE_ON_IMAGE_FADE);
        });

        fillPaint.setColor(cardStyle == PostCardStyle.FULL
                ? Color.WHITE
                : ColorUtils.setAlphaComponent(colors.foreground(), TITLE_ALPHA));
        drawPill(canvas, rect, fillPaint);

        drawPostButtons(canvas, look.valueOf(Settings.POST_BUTTON_STYLE), colors,
                cardStyle == PostCardStyle.FULL);
    }

    private Shader createFade(float start, @ColorInt int color) {
        return new LinearGradient(0, image.top + image.height() * start, 0, image.bottom,
                ColorUtils.setAlphaComponent(color, 0), color, Shader.TileMode.CLAMP);
    }

    private void drawImage(Canvas canvas, float radius, @ColorInt int frontHillColor, @Nullable Shader fade) {
        final int saveCount = canvas.save();
        canvas.clipPath(getRoundedPath(image, radius, radius, radius, radius));
        canvas.drawColor(dark ? 0xFF2B4C73 : 0xFF7CB2E8);

        final float width = image.width();
        final float height = image.height();
        canvas.translate(image.left, image.top);

        fillPaint.setColor(dark ? 0xFFEBC860 : 0xFFFFDF7A);
        canvas.drawCircle(width * 0.76f, height * 0.28f,
                Math.max(Dim.dp(2.5f), Math.min(width, height) * 0.14f), fillPaint);

        hillPath.rewind();
        hillPath.moveTo(0, height);
        hillPath.lineTo(0, height * 0.7f);
        hillPath.quadTo(width * 0.34f, height * 0.32f, width * 0.72f, height * 0.72f);
        hillPath.lineTo(width, height * 0.56f);
        hillPath.lineTo(width, height);
        hillPath.close();
        fillPaint.setColor(dark ? 0xFF2F5E4E : 0xFF6DA68A);
        canvas.drawPath(hillPath, fillPaint);

        hillPath.rewind();
        hillPath.moveTo(0, height);
        hillPath.lineTo(0, height * 0.82f);
        hillPath.quadTo(width * 0.62f, height * 0.42f, width, height * 0.84f);
        hillPath.lineTo(width, height);
        hillPath.close();
        fillPaint.setColor(frontHillColor);
        canvas.drawPath(hillPath, fillPaint);

        canvas.translate(-image.left, -image.top);
        if (fade != null) {
            fadePaint.setShader(fade);
            canvas.drawRect(image, fadePaint);
        }
        canvas.restoreToCount(saveCount);
    }

    private void drawPostButtons(Canvas canvas, PostButtonStyle style, PreviewColors colors, boolean onImage) {
        final boolean joined = style != PostButtonStyle.REDDIT;
        final boolean tonal = style == PostButtonStyle.JOINED_TONAL;
        final float gap = Dim.dp(joined ? 1.5f : 3.5f);
        final float bottom = card.bottom - Dim.dp(3.5f);
        final float top = bottom - Dim.dp(7.5f);
        final float outerRadius = (bottom - top) / 2f;
        final float innerRadius = joined ? Dim.dp(1.5f) : outerRadius;
        strokePaint.setStrokeWidth(Dim.dp(0.9f));
        strokePaint.setColor(onImage ? BUTTON_ON_IMAGE_BORDER : colors.outline());
        fillPaint.setColor(tonal
                ? ColorUtils.setAlphaComponent(colors.upvote(), dark ? 0x66 : 0x40)
                : BUTTON_ON_IMAGE_FILL);

        float left = card.left + Dim.dp(5f);
        for (int i = 0, last = BUTTON_WIDTHS_DP.length - 1; i <= last; i++) {
            rect.set(left, top, left + Dim.dp(BUTTON_WIDTHS_DP[i]), bottom);
            final float leftRadius = i == 0 ? outerRadius : innerRadius;
            final float rightRadius = i == last ? outerRadius : innerRadius;
            Path button = getRoundedPath(rect, leftRadius, rightRadius, rightRadius, leftRadius);
            if (tonal || onImage) {
                canvas.drawPath(button, fillPaint);
            }
            if (!tonal) {
                canvas.drawPath(button, strokePaint);
            }
            left = rect.right + gap;
        }
    }

    private void drawBottomBar(Canvas canvas, AppLook look, PreviewColors colors, float width, float height) {
        if (look.valueOf(Settings.GLASS_NAVIGATION_BAR)) {
            drawGlassBar(canvas, look, colors, width, height);
        } else {
            rect.set(0, height - Dim.dp16, width, height);
            fillPaint.setColor(colors.canvas());
            canvas.drawRect(rect, fillPaint);
            strokePaint.setStrokeWidth(Dim.dp(0.75f));
            strokePaint.setColor(colors.outline());
            canvas.drawLine(rect.left, rect.top, rect.right, rect.top, strokePaint);
        }

        for (int i = 0; i < BOTTOM_TABS; i++) {
            fillPaint.setColor(i == 0
                    ? colors.accentContent()
                    : ColorUtils.setAlphaComponent(colors.foreground(), 120));
            canvas.drawCircle(getBottomTabCenter(i), rect.centerY(), Dim.dp2, fillPaint);
        }
    }

    /**
     * @return Center of a tab of the bar that {@link #rect} is set to.
     */
    private float getBottomTabCenter(int index) {
        final float inset = Dim.dp(5f);
        return rect.left + inset + (index + 0.5f) / BOTTOM_TABS * (rect.width() - 2 * inset);
    }

    private void drawGlassBar(Canvas canvas, AppLook look, PreviewColors colors, float width, float height) {
        final int opacity = Math.max(40, Math.min(96, look.valueOf(Settings.GLASS_NAVIGATION_BAR_OPACITY)));
        final int barColor = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(colors.canvas(), dark ? Color.WHITE : Color.BLACK, dark ? 0.14f : 0.04f),
                Math.round(opacity * 2.55f));
        final int edgeColor = look.valueOf(Settings.GLASS_NAVIGATION_BAR_STYLE) == GlassStyle.FROSTED
                ? contrastColor(36, 70)
                : colors.outline();
        final float bottom = height - Dim.dp6;
        final float top = bottom - Dim.dp(14f);

        if (look.valueOf(Settings.GLASS_NAVIGATION_BAR_SEARCH_BUTTON)) {
            rect.set(width - pad - (bottom - top), top, width - pad, bottom);
            drawGlassPill(canvas, barColor, edgeColor);

            final float centerX = Math.round(rect.centerX());
            final float centerY = Math.round(rect.centerY());
            strokePaint.setStrokeWidth(Dim.dp(1.1f));
            strokePaint.setColor(colors.foreground());
            canvas.drawCircle(centerX - Dim.dp(0.6f), centerY - Dim.dp(0.6f), Dim.dp(2.6f), strokePaint);
            canvas.drawLine(centerX + Dim.dp(1.2f), centerY + Dim.dp(1.2f),
                    centerX + Dim.dp(3.2f), centerY + Dim.dp(3.2f), strokePaint);

            rect.set(pad, top, rect.left - Dim.dp(3f), bottom);
        } else {
            rect.set(pad + Dim.dp2, top, width - pad - Dim.dp2, bottom);
        }
        drawGlassPill(canvas, barColor, edgeColor);

        if (look.valueOf(Settings.GLASS_NAVIGATION_BAR_SLIDING_SELECTION)) {
            final float centerX = getBottomTabCenter(0);
            final float halfWidth = (rect.width() / BOTTOM_TABS + Dim.dp2) / 2f;
            final float radius = rect.height() / 2f - Dim.dp2;
            fillPaint.setColor(contrastColor(22, 45));
            canvas.drawRoundRect(centerX - halfWidth, top + Dim.dp2, centerX + halfWidth, bottom - Dim.dp2,
                    radius, radius, fillPaint);
        }
    }

    private void drawGlassPill(Canvas canvas, @ColorInt int color, @ColorInt int edgeColor) {
        fillPaint.setColor(color);
        drawPill(canvas, rect, fillPaint);
        strokePaint.setStrokeWidth(Dim.dp(0.9f));
        strokePaint.setColor(edgeColor);
        drawPill(canvas, rect, strokePaint);
    }
}
