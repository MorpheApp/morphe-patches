/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/3287
 * https://github.com/MorpheApp/morphe-patches/pull/3451
 * https://github.com/MorpheApp/morphe-patches/pull/6157
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.videoplayer;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.youtube.patches.shortslikephoto.ShortsCustomLikePatch;

/**
 * Replaces an icon of the app's own player or Shorts controls with the selected icon style.
 * <p>
 * The patch moves the original drawable to a new name and puts a {@code <drawable class>}
 * pointing to this class in its place, so every place that loads the icon gets this wrapper.
 * The attributes of that element name the icons:
 * <ul>
 * <li>{@code styleIcon}: base name of the style icons.</li>
 * <li>{@code originalIcon}: the app icon under its new name, shown with the default style.</li>
 * <li>{@code shortsSize}: size in dp of a Shorts icon, left out for a player icon.</li>
 * <li>{@code shortsMargin}: room in dp on each side of a Shorts icon, for the shadow in the image of the app icon.</li>
 * <li>{@code disabled}: draws the icon faded, for the disabled item of an app selector.</li>
 * <li>{@code likedHeart}: the liked heart of the Shorts player, which can be filled with a picked photo.</li>
 * </ul>
 */
@SuppressWarnings("unused")
public final class AppPlayerIconDrawable extends DrawableWrapper {

    // The opacity of the app's disabled transport icons, white at 30 percent.
    private static final int DISABLED_ALPHA = 77;

    private boolean disabled;
    private boolean likedHeart;
    // The style icons are plain vectors, while the Shorts originals are bitmaps with a shadow.
    private boolean shortsStyled;
    private int shortsSize;
    private int shortsMargin;
    /** Where the icon is drawn, without the room around it. */
    private final Rect iconBounds = new Rect();
    @Nullable
    private Bitmap shadow;

    public AppPlayerIconDrawable() {
        super(null);
    }

    // The original icon is tinted with a theme attribute, so it is loaded with the theme of the caller.
    @Override
    public void inflate(@NonNull Resources r, @NonNull XmlPullParser parser,
                        @NonNull AttributeSet attrs, @Nullable Resources.Theme theme)
            throws XmlPullParserException, IOException {
        super.inflate(r, parser, attrs, theme);

        String styleIcon = attrs.getAttributeValue(null, "styleIcon");
        String originalIcon = attrs.getAttributeValue(null, "originalIcon");
        if (styleIcon == null || originalIcon == null) {
            Logger.printException(() -> "Player icon wrapper is missing its icon names");
            return;
        }
        disabled = Boolean.parseBoolean(attrs.getAttributeValue(null, "disabled"));
        likedHeart = Boolean.parseBoolean(attrs.getAttributeValue(null, "likedHeart"));

        String shortsSizeDp = attrs.getAttributeValue(null, "shortsSize");
        String drawableName;
        if (shortsSizeDp != null) {
            drawableName = PlayerIcons.shorts(styleIcon, originalIcon);
            shortsStyled = !drawableName.equals(originalIcon);
            shortsSize = Dim.dp(Float.parseFloat(shortsSizeDp));
            shortsMargin = Dim.dp(attrs.getAttributeIntValue(null, "shortsMargin", 0));
        } else {
            drawableName = PlayerIcons.name(styleIcon, originalIcon, originalIcon);
        }

        // A wrapper inside an app selector names the app icon in android:drawable,
        // which differs per screen size, so the default style keeps that one.
        if (getDrawable() != null && drawableName.equals(originalIcon)) return;

        try {
            setDrawable(r.getDrawable(
                    ResourceUtils.getIdentifierOrThrow(ResourceType.DRAWABLE, drawableName), theme));
        } catch (Exception ex) {
            Logger.printException(() -> "Could not load player icon: " + drawableName, ex);
        }
    }

    @Override
    public int getIntrinsicWidth() {
        return shortsStyled ? shortsSize + 2 * shortsMargin : super.getIntrinsicWidth();
    }

    @Override
    public int getIntrinsicHeight() {
        return shortsStyled ? shortsSize + 2 * shortsMargin : super.getIntrinsicHeight();
    }

    @Override
    protected void onBoundsChange(@NonNull Rect bounds) {
        super.onBoundsChange(bounds);
        shadow = null;

        iconBounds.set(bounds);
        if (shortsMargin > 0) {
            // The app can draw the image in another size than its own.
            final float margin = shortsMargin / (float) (shortsSize + 2 * shortsMargin);
            iconBounds.inset(Math.round(bounds.width() * margin), Math.round(bounds.height() * margin));
            Drawable icon = getDrawable();
            // The app icon has the room in its image.
            if (shortsStyled && icon != null) icon.setBounds(iconBounds);
        }
    }

    @Override
    public void draw(@NonNull Canvas canvas) {
        if (disabled) {
            Rect bounds = getBounds();
            final int save = canvas.saveLayerAlpha(
                    bounds.left, bounds.top, bounds.right, bounds.bottom, DISABLED_ALPHA);
            super.draw(canvas);
            canvas.restoreToCount(save);
            return;
        }

        if (likedHeart && ShortsCustomLikePatch.drawLikedHeart(canvas, iconBounds)) {
            return;
        }

        if (shortsStyled && IconShadow.isAvailable()) {
            Drawable icon = getDrawable();
            if (shadow == null && icon != null && !iconBounds.isEmpty()) {
                shadow = IconShadow.build(icon, iconBounds.width(), iconBounds.height());
            }
            if (shadow != null) {
                canvas.drawBitmap(shadow, iconBounds.left, iconBounds.top, null);
            }
        }

        super.draw(canvas);
    }

    // Resources caches drawables by their constant state, and a copy made from it would be empty.
    @Nullable
    @Override
    public ConstantState getConstantState() {
        return null;
    }

    @NonNull
    @Override
    public Drawable mutate() {
        Drawable drawable = getDrawable();
        if (drawable != null) {
            drawable.mutate();
        }
        return this;
    }
}
