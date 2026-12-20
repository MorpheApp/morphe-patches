package app.morphe.extension.youtube.patches.liquidglass;

import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.util.Log;
import android.view.View;
import android.widget.ImageView;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Upgrades Morphe's {@code GlassThumbnailBadgesPatch$Glass} (duration, views, likes & Watch later
 * thumbnail badges) to true AGSL Apple Liquid Glass with curved edge refraction & specular rim.
 */
@SuppressWarnings("unused")
public final class LiquidGlassBadges {

    private static final String TAG = "LiquidGlassNavBar";

    public interface BadgeAccess {
        boolean patch_lgb_isMorpheEnabled();

        boolean patch_lgb_isInlinePlaying(View owner);

        ImageView patch_lgb_findSource(View owner, RectF badge);

        boolean patch_lgb_getRectIn(View owner, View target, Rect out);

        void patch_lgb_drawCopy(Canvas canvas, View view);

        void patch_lgb_watch(View source, View owner);
    }

    private static final Map<Object, LiquidGlassEngine.Surface> SURFACES = new WeakHashMap<>();
    private static final RectF OWNER_BOUNDS = new RectF();
    private static final Rect SOURCE_RECT = new Rect();
    private static final Rect AREA = new Rect();
    private static final LiquidGlassEngine.Params PARAMS = new LiquidGlassEngine.Params();
    private static boolean loggedOnce;

    private LiquidGlassBadges() {
    }

    /**
     * Hooked at entry of {@code GlassThumbnailBadgesPatch$Glass.draw(..., boolean cover)}.
     *
     * @return 1 if we drew the badge (caller returns true), 0 to fall through to Morphe's stock draw().
     */
    public static int drawBadge(
            Object glassObj,
            Canvas canvas,
            View owner,
            RectF bounds,
            float[] radii,
            float originX,
            float originY,
            int alpha,
            boolean cover
    ) {
        if (canvas == null || owner == null || bounds == null || radii == null || alpha <= 0) {
            return 0;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !canvas.isHardwareAccelerated()) {
            return 0;
        }
        if (!(glassObj instanceof BadgeAccess access)) {
            return 0;
        }
        try {
            LiquidGlassSettings.ensureLoaded(owner.getContext());
            if (!LiquidGlassSettings.isBadgesActive() || !access.patch_lgb_isMorpheEnabled()) {
                return 0;
            }
            // Let Morphe's window blur handle inline-playing video surfaces (drawFinish adds our rim).
            if (access.patch_lgb_isInlinePlaying(owner)) {
                return 0;
            }

            OWNER_BOUNDS.set(bounds);
            OWNER_BOUNDS.offset(originX, originY);
            ImageView source = access.patch_lgb_findSource(owner, OWNER_BOUNDS);
            if (source == null) {
                return 0;
            }

            access.patch_lgb_getRectIn(owner, source, SOURCE_RECT);
            float density = owner.getResources().getDisplayMetrics().density;

            float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
            float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
            float glossScale = LiquidGlassSettings.glossPercent / 100f;
            float vibrance = LiquidGlassSettings.vibrancePercent / 100f;

            float frostPx = Math.min(8f * density, Math.max(0.8f * density, LiquidGlassSettings.blurDp * 0.9f * density));
            float shiftPx = (refractionScale <= 0.001f ? 0f : (1.5f + 5.5f * refractionScale)) * density;
            float bandPx = Math.min(bounds.height() * 0.45f, (6f + 4f * refractionScale) * density);
            float dispPx = 1.5f * dispersionScale * density;

            int pad = (int) Math.ceil(shiftPx + dispPx + frostPx + 2f * density);
            AREA.set(
                    (int) Math.floor(OWNER_BOUNDS.left) - pad,
                    (int) Math.floor(OWNER_BOUNDS.top) - pad,
                    (int) Math.ceil(OWNER_BOUNDS.right) + pad,
                    (int) Math.ceil(OWNER_BOUNDS.bottom) + pad
            );
            if (!AREA.intersect(SOURCE_RECT)) {
                return 0;
            }

            float topR = radii.length > 0 ? radii[0] : bounds.height() * 0.35f;
            float botR = radii.length > 4 ? radii[4] : topR;

            PARAMS.topRadius = topR;
            PARAMS.bottomRadius = botR;
            PARAMS.dockedBottom = false;
            PARAMS.isDark = true;
            PARAMS.overDarkOverlay = true;
            PARAMS.badgeMode = true;
            PARAMS.tintColor = 0xFF0B0E14;
            // Keep white duration/view text razor sharp over bright thumbnails.
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(
                    0.26f + (LiquidGlassSettings.tintOpacityPercent / 100f) * 0.42f, 0.24f, 0.56f);
            PARAMS.refractionScale = refractionScale;
            PARAMS.dispersionScale = dispersionScale;
            PARAMS.frostPx = frostPx;
            PARAMS.glossScale = glossScale * 0.85f;
            PARAMS.rimScale = 1f;
            PARAMS.vibrance = vibrance;
            PARAMS.shiftPx = shiftPx;
            PARAMS.bandPx = bandPx;
            PARAMS.dispPx = dispPx;
            PARAMS.shadowAlpha = 0f;
            PARAMS.shadowBlurPx = 0f;
            PARAMS.shadowOffsetY = 0f;
            PARAMS.dimAmount = 0f;
            PARAMS.alphaMul = alpha / 255f;
            PARAMS.indicator = null;

            LiquidGlassEngine.Surface surface = SURFACES.get(glassObj);
            if (surface == null) {
                surface = new LiquidGlassEngine.Surface("lg_badge");
                SURFACES.put(glassObj, surface);
            }

            // Erase stock dark Litho duration badge underneath by drawing the clean thumbnail first.
            if (cover) {
                int saveCover = canvas.save();
                canvas.clipRect(bounds);
                canvas.translate(SOURCE_RECT.left - originX, SOURCE_RECT.top - originY);
                access.patch_lgb_drawCopy(canvas, source);
                canvas.restoreToCount(saveCover);
            }

            int nodeLeft = Math.round(AREA.left - originX);
            int nodeTop = Math.round(AREA.top - originY);
            int nodeW = AREA.width();
            int nodeH = AREA.height();

            boolean ok = surface.render(
                    canvas, bounds, nodeLeft, nodeTop, nodeW, nodeH, density, PARAMS,
                    rec -> {
                        rec.translate(SOURCE_RECT.left - AREA.left, SOURCE_RECT.top - AREA.top);
                        access.patch_lgb_drawCopy(rec, source);
                        return true;
                    }
            );

            if (ok) {
                access.patch_lgb_watch(source, owner);
                if (!loggedOnce) {
                    loggedOnce = true;
                    Log.d(TAG, "LiquidGlass BADGES active! " + Math.round(bounds.width()) + "x" + Math.round(bounds.height()));
                }
                return 1;
            }
            return 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /**
     * Hooked at entry of {@code GlassThumbnailBadgesPatch$Glass.drawFinish(...)} so inline-video
     * badges blurred by SurfaceFlinger also get the crisp Liquid Glass top gloss & Fresnel rim.
     */
    public static boolean drawBadgeFinish(Canvas canvas, RectF bounds, int alpha, float density) {
        if (canvas == null || bounds == null || alpha <= 0 || !LiquidGlassSettings.isBadgesActive()) {
            return false;
        }
        try {
            float r = bounds.height() * 0.3f;
            float gloss = LiquidGlassSettings.glossPercent / 100f;
            float a = alpha / 255f;
            android.graphics.Paint tint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            tint.setColor(LiquidGlassEngine.withAlpha(0xFF0B0E14, 0.36f * a));
            canvas.drawRoundRect(bounds, r, r, tint);
            LiquidGlassEngine.drawGlassOverlayFinish(
                    canvas, bounds, r, r, true, true, gloss * 0.85f, 1f, a, density
            );
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
