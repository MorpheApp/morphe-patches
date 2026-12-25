/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4114
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.shared.settings.preference;

import android.content.Context;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.annotation.ColorInt;
import androidx.annotation.Nullable;

import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.theme.ThemeUtils;

/**
 * An {@link IconListPreference} for notification icon selection.
 * <p>
 * Each entry is rendered as a theme-colored rounded square (black in dark theme, white in light)
 * with the corresponding {@code morphe_notification_icon_{value}} drawable tinted to the
 * contrasting foreground color - mirroring how Android displays notification icons in the shade.
 * <p>
 * ORIGINAL uses the app's real notification icon resource (e.g. {@code ic_stat_yt_notification_logo}),
 * injected at patch time via {@link IconListPreference#setOriginalNotificationIconName}.
 * FOLLOW mirrors the currently selected app icon's notification counterpart.
 */
@SuppressWarnings({"unused", "deprecation"})
public class NotificationIconListPreference extends IconListPreference {

    private static final float NOTIF_ICON_SIZE_FRACTION = 0.6f;

    public NotificationIconListPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Nullable
    @Override
    protected Drawable resolveIconDrawable(String value) {
        try {
            String suffix = value.toLowerCase(Locale.US);
            String currentAppIcon = "follow".equals(suffix)
                    ? getSharedPreferences().getString("morphe_custom_branding_icon", null)
                    : null;
            if (currentAppIcon != null) {
                // An app icon without a notification icon of its own, such as a launcher icon
                // of the app, keeps the original notification icon.
                String currentAppIconSuffix = currentAppIcon.toLowerCase(Locale.US);
                suffix = resolveResId("morphe_notification_icon_" + currentAppIconSuffix) != 0
                        ? currentAppIconSuffix
                        : "original";
            }

            String resourceName;
            if ("original".equals(suffix)) {
                // ORIGINAL - use the app's dedicated notification icon resource (injected at patch time).
                resourceName = IconListPreference.getOriginalNotificationIconName();
                if (resourceName == null || resourceName.isEmpty()) return null;
            } else {
                resourceName = "morphe_notification_icon_" + suffix;
            }

            int notifResId = resolveResId(resourceName);
            if (notifResId == 0) return null;

            Drawable notif = getContext().getDrawable(notifResId);
            if (notif == null) return null;

            final int fgColor = ThemeUtils.getAppForegroundColor();
            final int bgColor = isLightColor(fgColor) ? 0xFF000000 : 0xFFFFFFFF;
            return createRoundedIcon((canvas, sizePx) -> {
                canvas.drawColor(bgColor);

                int notifSize = Math.round(sizePx * NOTIF_ICON_SIZE_FRACTION);
                int notifOffset = (sizePx - notifSize) / 2;
                notif.mutate().setColorFilter(new PorterDuffColorFilter(fgColor, PorterDuff.Mode.SRC_IN));
                notif.setBounds(notifOffset, notifOffset, notifOffset + notifSize, notifOffset + notifSize);
                notif.draw(canvas);
            });
        } catch (Exception ex) {
            Logger.printException(() -> "Could not draw notification icon", ex);
            return null;
        }
    }

    private static boolean isLightColor(@ColorInt int color) {
        int r = (color >> 16) & 0xFF;
        int g = (color >> 8) & 0xFF;
        int b = color & 0xFF;
        return (0.299 * r + 0.587 * g + 0.114 * b) / 255.0 > 0.5;
    }
}
