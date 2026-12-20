package app.morphe.extension.youtube.patches.liquidglass;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Upgrades Morphe's {@code GlassMenusPatch} (bottom sheets, popup menus, quality pickers, dialogs,
 * and Morphe sheets) from plain background blur to real AGSL Apple Liquid Glass.
 */
@SuppressWarnings("unused")
public final class LiquidGlassMenus {

    private static final String TAG = "LiquidGlassNavBar";

    public interface SurfaceAccess {
        View patch_lgm_getView();

        Object patch_lgm_getBackdrop();

        Object patch_lgm_getTint();
    }

    public interface BackdropAccess {
        View patch_lgm_getMenu();

        View patch_lgm_getApp();

        int[] patch_lgm_getDrawnLocation();

        int[] patch_lgm_getAppLocation();

        float patch_lgm_getWindowDimAmount();

        boolean patch_lgm_isExternalRecording();
    }

    public interface TintAccess {
        float patch_lgm_getRadius();

        boolean patch_lgm_getRoundTop();

        boolean patch_lgm_getRoundBottom();
    }

    private static final Map<Object, WeakReference<Object>> BACKDROP_TO_TINT = new WeakHashMap<>();
    private static final Map<Object, LiquidGlassEngine.Surface> SURFACES = new WeakHashMap<>();
    private static final Map<Object, Long> TINT_SHADER_DRAWN_MS = new WeakHashMap<>();
    private static final Map<Object, WeakReference<View>> ACTIVE_MENUS = new WeakHashMap<>();

    private static final RectF SCRATCH_RECT = new RectF();
    private static final Rect CLIP_BOUNDS = new Rect();
    private static final LiquidGlassEngine.Params PARAMS = new LiquidGlassEngine.Params();
    private static boolean loggedOnce;
    private static boolean recording;

    private LiquidGlassMenus() {
    }

    public static void invalidateActive() {
        for (WeakReference<View> ref : ACTIVE_MENUS.values()) {
            View v = ref.get();
            if (v != null) {
                v.post(v::invalidate);
            }
        }
    }

    /**
     * Hooked at entry of {@code GlassMenusPatch$GlassSurface.onPreDraw()}.
     * Links each menu's AppBackdropDrawable with its GlassDrawable so we always read live corner radii.
     */
    public static void registerSurface(Object surfaceObj) {
        if (!(surfaceObj instanceof SurfaceAccess access)) {
            return;
        }
        try {
            View view = access.patch_lgm_getView();
            Object backdrop = access.patch_lgm_getBackdrop();
            Object tint = access.patch_lgm_getTint();
            if (backdrop != null && tint != null) {
                BACKDROP_TO_TINT.put(backdrop, new WeakReference<>(tint));
            }
            if (view != null) {
                LiquidGlassSettings.ensureLoaded(view.getContext());
                ACTIVE_MENUS.put(surfaceObj, new WeakReference<>(view));
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Hooked at entry of {@code GlassMenusPatch$GlassSurface.isSystemBlurred()}.
     * When Liquid Glass menus are active on API 33+ and an Activity window sits behind the menu,
     * switch off flat OS cross-window blur so Morphe routes the unblurred Activity window through us.
     */
    public static boolean shouldDisableSystemBlur(Object surfaceObj) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        if (!(surfaceObj instanceof SurfaceAccess access)) {
            return false;
        }
        try {
            View view = access.patch_lgm_getView();
            if (view == null) {
                return false;
            }
            LiquidGlassSettings.ensureLoaded(view.getContext());
            if (!LiquidGlassSettings.isMenusActive()) {
                return false;
            }
            Activity activity = findActivity(view.getContext());
            if (activity == null || activity.getWindow() == null) {
                return false;
            }
            View decor = activity.getWindow().peekDecorView();
            return decor != null && decor != view.getRootView();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Hooked at entry of {@code AppBackdropDrawable.draw(Canvas)}.
     *
     * @return true if AGSL Liquid Glass rendered the menu backdrop and stock draw() should be skipped.
     */
    public static boolean drawMenuBackdrop(Object backdropObj, Canvas canvas) {
        if (canvas == null || recording || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        if (!canvas.isHardwareAccelerated()
                || !(backdropObj instanceof Drawable drawable)
                || !(backdropObj instanceof BackdropAccess access)) {
            return false;
        }

        try {
            View menu = access.patch_lgm_getMenu();
            View app = access.patch_lgm_getApp();
            if (menu == null || app == null || !app.isAttachedToWindow()) {
                return false;
            }
            if (access.patch_lgm_isExternalRecording()) {
                return false;
            }

            Context context = menu.getContext();
            LiquidGlassSettings.ensureLoaded(context);
            if (!LiquidGlassSettings.isMenusActive()) {
                return false;
            }

            Rect bounds = drawable.getBounds();
            if (bounds == null || bounds.isEmpty()) {
                return false;
            }

            float density = menu.getResources().getDisplayMetrics().density;
            boolean isDark = isSystemDark(context);

            WeakReference<Object> tintRef = BACKDROP_TO_TINT.get(backdropObj);
            Object tintObj = tintRef != null ? tintRef.get() : null;
            float cornerRadius = 20f * density;
            boolean roundTop = true;
            boolean roundBottom = false;
            if (tintObj instanceof TintAccess ta) {
                float r = ta.patch_lgm_getRadius();
                if (r > 0f) cornerRadius = r;
                roundTop = ta.patch_lgm_getRoundTop();
                roundBottom = ta.patch_lgm_getRoundBottom();
            }

            // Menus have dense small text: soften slightly and keep clean contrast while preserving curved glass edges.
            float refractionScale = LiquidGlassSettings.refractionPercent / 100f;
            float dispersionScale = LiquidGlassSettings.dispersionPercent / 100f;
            float glossScale = LiquidGlassSettings.glossPercent / 100f;
            float vibrance = LiquidGlassSettings.vibrancePercent / 100f;

            float frostPx = Math.min(18f * density, (LiquidGlassSettings.blurDp + 2.5f) * density);
            float shiftPx = (refractionScale <= 0.001f ? 0f : (3f + 12f * refractionScale)) * density;
            float bandPx = Math.min(bounds.height() * 0.30f, (18f + 10f * refractionScale) * density);
            float dispPx = 2.6f * dispersionScale * density;

            int pad = (int) Math.ceil(shiftPx + dispPx + frostPx + 4f * density);
            int nodeLeft = bounds.left - pad;
            int nodeTop = bounds.top - pad;
            int nodeW = bounds.width() + 2 * pad;
            int nodeH = bounds.height() + 2 * pad;

            SCRATCH_RECT.set(bounds.left, bounds.top, bounds.right, bounds.bottom);
            PARAMS.topRadius = roundTop ? cornerRadius : 0f;
            PARAMS.bottomRadius = roundBottom ? cornerRadius : 0f;
            PARAMS.dockedBottom = !roundBottom;
            PARAMS.isDark = isDark;
            PARAMS.overDarkOverlay = false;
            PARAMS.badgeMode = false;
            PARAMS.tintColor = isDark ? 0xFF151922 : 0xFFF7FAFF;
            float baseTint = LiquidGlassSettings.tintOpacityPercent / 100f;
            PARAMS.tintAlpha = LiquidGlassEngine.clamp(baseTint + (isDark ? 0.14f : 0.18f), 0.16f, 0.72f);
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
            PARAMS.dimAmount = LiquidGlassEngine.clamp(access.patch_lgm_getWindowDimAmount(), 0f, 0.65f);
            PARAMS.alphaMul = 1f;
            PARAMS.indicator = null;

            LiquidGlassEngine.Surface surface = SURFACES.get(backdropObj);
            if (surface == null) {
                surface = new LiquidGlassEngine.Surface("lg_menu");
                SURFACES.put(backdropObj, surface);
            }

            int[] menuLoc = access.patch_lgm_getDrawnLocation();
            int[] appLoc = access.patch_lgm_getAppLocation();
            int pageBg = LiquidGlassEngine.resolvePageBackground(context, isDark);

            int save = canvas.save();
            canvas.clipRect(bounds);
            boolean ok;
            try {
                ok = surface.render(
                        canvas, SCRATCH_RECT, nodeLeft, nodeTop, nodeW, nodeH, density, PARAMS,
                        rec -> {
                            recording = true;
                            try {
                                menu.getLocationOnScreen(menuLoc);
                                app.getLocationOnScreen(appLoc);
                                rec.drawColor(pageBg);
                                rec.translate(appLoc[0] - menuLoc[0] - nodeLeft,
                                        appLoc[1] - menuLoc[1] - nodeTop);
                                drawWithoutSurfaceViews(rec, app);
                                return true;
                            } finally {
                                recording = false;
                            }
                        }
                );
            } finally {
                canvas.restoreToCount(save);
            }

            if (ok) {
                if (tintObj != null) {
                    TINT_SHADER_DRAWN_MS.put(tintObj, SystemClock.uptimeMillis());
                }
                if (!loggedOnce) {
                    loggedOnce = true;
                    Log.d(TAG, "LiquidGlass MENUS active! " + bounds.width() + "x" + bounds.height()
                            + " roundTop=" + roundTop + " roundBottom=" + roundBottom);
                }
                return true;
            }
            return false;
        } catch (Throwable t) {
            Log.e(TAG, "LiquidGlassMenus draw error", t);
            return false;
        }
    }

    /**
     * Hooked at entry of {@code GlassMenusPatch$GlassDrawable.draw(Canvas)}.
     * Skips Morphe's flat tint fill & border when Liquid Glass just drew this menu's frame.
     */
    public static boolean skipStockMenuTint(Object tintObj, Canvas canvas) {
        if (tintObj == null || !LiquidGlassSettings.isMenusActive()) {
            return false;
        }
        Long lastMs = TINT_SHADER_DRAWN_MS.get(tintObj);
        if (lastMs != null && (SystemClock.uptimeMillis() - lastMs) < 120L) {
            return true;
        }
        return false;
    }

    private static void drawWithoutSurfaceViews(Canvas canvas, View view) {
        if (!(view instanceof ViewGroup group) || !holdsSurfaceView(group)) {
            if (!(view instanceof SurfaceView) && !(view instanceof TextureView)) {
                view.draw(canvas);
            }
            return;
        }
        int scrollX = group.getScrollX();
        int scrollY = group.getScrollY();
        int groupSave = canvas.save();
        Drawable bg = group.getBackground();
        if (bg != null) {
            canvas.translate(scrollX, scrollY);
            bg.draw(canvas);
            canvas.translate(-scrollX, -scrollY);
        }
        if (group.getClipToPadding()) {
            canvas.clipRect(
                    scrollX + group.getPaddingLeft(),
                    scrollY + group.getPaddingTop(),
                    scrollX + group.getWidth() - group.getPaddingRight(),
                    scrollY + group.getHeight() - group.getPaddingBottom()
            );
        }
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child instanceof SurfaceView || child instanceof TextureView
                    || child.getVisibility() != View.VISIBLE || child.getAlpha() <= 0f) {
                continue;
            }
            int w = child.getWidth();
            int h = child.getHeight();
            if (w <= 0 || h <= 0) continue;
            int save = canvas.save();
            canvas.translate(child.getLeft(), child.getTop());
            canvas.concat(child.getMatrix());
            if (group.getClipChildren()) canvas.clipRect(0, 0, w, h);
            if (child.getClipBounds(CLIP_BOUNDS)) canvas.clipRect(CLIP_BOUNDS);
            float alpha = child.getAlpha();
            if (alpha < 1f) canvas.saveLayerAlpha(0f, 0f, w, h, Math.round(255f * alpha));
            canvas.translate(-child.getScrollX(), -child.getScrollY());
            drawWithoutSurfaceViews(canvas, child);
            canvas.restoreToCount(save);
        }
        canvas.restoreToCount(groupSave);
    }

    private static boolean holdsSurfaceView(ViewGroup group) {
        for (int i = 0, count = group.getChildCount(); i < count; i++) {
            View child = group.getChildAt(i);
            if (child instanceof SurfaceView || child instanceof TextureView) {
                return true;
            }
            if (child instanceof ViewGroup cg && holdsSurfaceView(cg)) {
                return true;
            }
        }
        return false;
    }

    private static Activity findActivity(Context context) {
        Context cur = context;
        while (cur instanceof ContextWrapper wrapper) {
            if (cur instanceof Activity a) {
                return a;
            }
            cur = wrapper.getBaseContext();
        }
        return null;
    }

    private static boolean isSystemDark(Context context) {
        return (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }
}
