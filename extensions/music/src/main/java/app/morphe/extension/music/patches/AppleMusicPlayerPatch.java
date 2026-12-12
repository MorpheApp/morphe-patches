/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6312
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import app.morphe.extension.music.patches.animatedartwork.AnimatedArtworkPatch;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;

/**
 * Shows the artwork of a song edge to edge at the top of the player, fading into the player
 * background. Music videos are not changed.
 */
@SuppressWarnings("unused")
public final class AppleMusicPlayerPatch {

    /**
     * Injection point.
     *
     * @param thumbnail Artwork of the player.
     */
    public static void setPlayerThumbnail(ImageView thumbnail) {
        if (!Settings.APPLE_MUSIC_PLAYER.get()) return;

        try {
            // Called while the player is constructed. Wait until the artwork has a parent.
            Controller controller = new Controller(thumbnail);
            thumbnail.addOnAttachStateChangeListener(controller);
            if (thumbnail.isAttachedToWindow()) {
                controller.onViewAttachedToWindow(thumbnail);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "setPlayerThumbnail failure", ex);
        }
    }

    /**
     * Keeps the artwork view in step with the player artwork.
     */
    private static final class Controller
            implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {

        private static final int PLAYER_PAGE_ID =
                ResourceUtils.getIdentifier(ResourceType.ID, "player_page");
        private static final int MINI_PLAYER_ID =
                ResourceUtils.getIdentifier(ResourceType.ID, "mini_player");

        private static final float MINI_PLAYER_SHOWN_ALPHA = 0.85f;
        private static final float MIN_PLAYER_PAGE_HEIGHT_FRACTION = 0.5f;
        /**
         * Song artwork is square. Video thumbnails are 4:3 or 16:9.
         */
        private static final float SQUARE_TOLERANCE = 0.03f;
        /**
         * Limits of the artwork height, as a multiple of the player width.
         */
        private static final float MIN_HEIGHT_RATIO = 1.1f;
        private static final float MAX_HEIGHT_RATIO = 1.25f;
        /**
         * How far the faded edge reaches below the original artwork.
         */
        private static final float OVERLAP_RATIO = 0.05f;

        /**
         * How much the bounds of a view may differ from the artwork to count as the same.
         */
        private static final float BOUNDS_TOLERANCE = 0.15f;

        private final ImageView thumbnail;
        private final Map<View, Float> hiddenAlphas = new IdentityHashMap<>();
        private final Map<View, Drawable> hiddenBackgrounds = new IdentityHashMap<>();
        private final Map<View, Drawable> hiddenForegrounds = new IdentityHashMap<>();

        // Reused for each frame.
        private final int[] pageLocation = new int[2];
        private final int[] parentLocation = new int[2];
        private final int[] thumbnailLocation = new int[2];
        private final int[] viewLocation = new int[2];

        @Nullable
        private ArtworkView artworkView;
        @Nullable
        private ViewGroup playerPage;
        @Nullable
        private View miniplayer;
        @Nullable
        private List<ClipState> clipStates;

        @Nullable
        private Drawable shownDrawable;
        @Nullable
        private Bitmap shownBitmap;
        private boolean active;
        private boolean addPending;

        Controller(ImageView thumbnail) {
            this.thumbnail = thumbnail;
        }

        @Override
        public void onViewAttachedToWindow(@NonNull View view) {
            ViewTreeObserver observer = thumbnail.getViewTreeObserver();
            observer.removeOnPreDrawListener(this);
            observer.addOnPreDrawListener(this);
        }

        @Override
        public void onViewDetachedFromWindow(@NonNull View view) {
            thumbnail.getViewTreeObserver().removeOnPreDrawListener(this);
            deactivate();
        }

        @Override
        public boolean onPreDraw() {
            try {
                update();
            } catch (Exception ex) {
                Logger.printException(() -> "onPreDraw failure", ex);
            }
            return true;
        }

        private void update() {
            // Animated artwork has its own views, and takes priority.
            if (AnimatedArtworkPatch.currentArtworkFile() != null
                    // The player hides the artwork while it shows a video.
                    || !thumbnail.isShown()
                    || !findPlayerPage()
                    || !isFullPlayerShown()) {
                deactivate();
                return;
            }

            Bitmap bitmap = getSquareArtwork();
            if (bitmap == null) {
                deactivate();
                return;
            }

            if (thumbnail.getWidth() == 0 || thumbnail.getHeight() == 0) return;

            ViewGroup parent = (ViewGroup) thumbnail.getParent();
            ArtworkView view = artworkView;
            if (view == null) {
                view = new ArtworkView(thumbnail.getContext());
                artworkView = view;
            }
            if (view.getParent() != parent) {
                addArtworkView(view, parent);
                return;
            }
            if (view.getVisibility() != View.VISIBLE) view.setVisibility(View.VISIBLE);
            // Keep the player artwork until the new view is laid out.
            if (!view.isLaidOut()) return;

            ViewGroup page = playerPage;
            page.getLocationInWindow(pageLocation);
            parent.getLocationInWindow(parentLocation);
            thumbnail.getLocationInWindow(thumbnailLocation);

            // Also cover the status bar if the page starts just below it.
            int top = pageLocation[1];
            if (top > 0 && top <= statusBarHeight(page)) top = 0;

            final int width = page.getWidth();
            final float thumbnailBottom = thumbnailLocation[1] + thumbnail.getHeight() - top;
            final int height = Math.round(Math.max(width * MIN_HEIGHT_RATIO,
                    Math.min(width * MAX_HEIGHT_RATIO, thumbnailBottom + width * OVERLAP_RATIO)));

            final float x = pageLocation[0] - parentLocation[0] - view.getLeft();
            final float y = top - parentLocation[1] - view.getTop();
            if (view.getTranslationX() != x) view.setTranslationX(x);
            if (view.getTranslationY() != y) view.setTranslationY(y);
            if (view.getAlpha() != thumbnail.getAlpha()) view.setAlpha(thumbnail.getAlpha());
            view.setArtwork(bitmap, width, height);

            disableClipping();
            hideViewsBehind(view);
            if (thumbnail.getImageAlpha() != 0) thumbnail.setImageAlpha(0);
            active = true;
        }

        /**
         * The app keeps a black box with the bounds of the player artwork behind it,
         * which shows through the faded edge of the new artwork.
         */
        private void hideViewsBehind(View artwork) {
            hideBackground(thumbnail);
            Drawable foreground = thumbnail.getForeground();
            if (foreground != null) {
                hiddenForegrounds.put(thumbnail, foreground);
                thumbnail.setForeground(null);
            }

            View path = thumbnail;
            while (path != playerPage && path.getParent() instanceof ViewGroup group) {
                // Only views drawn before the artwork, which are behind it.
                for (int i = 0, end = group.indexOfChild(path); i < end; i++) {
                    View child = group.getChildAt(i);
                    if (child == artwork || !hasArtworkBounds(child)) continue;
                    if (!hiddenAlphas.containsKey(child)) {
                        hiddenAlphas.put(child, child.getAlpha());
                        Logger.printDebug(() -> "Hiding view behind the artwork: " + child);
                    }
                    if (child.getAlpha() != 0) child.setAlpha(0);
                }
                // A parent can't be made transparent, so only its background is removed.
                if (group != playerPage && hasArtworkBounds(group)) hideBackground(group);
                path = group;
            }
        }

        private void hideBackground(View view) {
            Drawable background = view.getBackground();
            if (background == null) return;
            hiddenBackgrounds.put(view, background);
            view.setBackground(null);
        }

        /**
         * @return If the view is about as large as the player artwork and at the same place.
         * Larger views, such as the player background, are kept.
         */
        private boolean hasArtworkBounds(View view) {
            view.getLocationInWindow(viewLocation);
            thumbnail.getLocationInWindow(thumbnailLocation);
            final int width = thumbnail.getWidth();
            final int height = thumbnail.getHeight();
            final float toleranceX = width * BOUNDS_TOLERANCE;
            final float toleranceY = height * BOUNDS_TOLERANCE;

            return Math.abs(view.getWidth() - width) <= toleranceX
                    && Math.abs(view.getHeight() - height) <= toleranceY
                    && Math.abs(viewLocation[0] - thumbnailLocation[0]) <= toleranceX
                    && Math.abs(viewLocation[1] - thumbnailLocation[1]) <= toleranceY;
        }

        private void restoreViewsBehind() {
            for (Map.Entry<View, Float> entry : hiddenAlphas.entrySet()) {
                entry.getKey().setAlpha(entry.getValue());
            }
            for (Map.Entry<View, Drawable> entry : hiddenBackgrounds.entrySet()) {
                entry.getKey().setBackground(entry.getValue());
            }
            for (Map.Entry<View, Drawable> entry : hiddenForegrounds.entrySet()) {
                entry.getKey().setForeground(entry.getValue());
            }
            hiddenAlphas.clear();
            hiddenBackgrounds.clear();
            hiddenForegrounds.clear();
        }

        private void addArtworkView(ArtworkView view, ViewGroup parent) {
            if (addPending) return;
            addPending = true;
            // Views can't be added while the hierarchy is drawn.
            thumbnail.post(() -> {
                addPending = false;
                if (thumbnail.getParent() != parent) return;
                if (view.getParent() instanceof ViewGroup oldParent) {
                    oldParent.removeView(view);
                }
                parent.addView(view, parent.indexOfChild(thumbnail) + 1,
                        new ViewGroup.LayoutParams(thumbnail.getWidth(), thumbnail.getHeight()));
            });
        }

        private void deactivate() {
            if (!active) return;
            active = false;

            if (artworkView != null) artworkView.setVisibility(View.GONE);
            restoreClipping();
            restoreViewsBehind();
            thumbnail.setImageAlpha(255);
        }

        private boolean findPlayerPage() {
            if (playerPage != null && playerPage.isAttachedToWindow()) return true;

            for (ViewParent parent = thumbnail.getParent(); parent instanceof ViewGroup group;
                 parent = group.getParent()) {
                if (group.getId() == PLAYER_PAGE_ID) {
                    playerPage = group;
                    miniplayer = group.findViewById(MINI_PLAYER_ID);
                    return true;
                }
            }
            return false;
        }

        /**
         * @return If the full player is shown in portrait.
         */
        private boolean isFullPlayerShown() {
            View mini = miniplayer;
            if (mini != null && mini.isShown() && mini.getHeight() > 0
                    && mini.getAlpha() >= MINI_PLAYER_SHOWN_ALPHA) {
                return false;
            }

            ViewGroup page = playerPage;
            return page != null && page.getWidth() > 0 && page.getHeight() > page.getWidth()
                    && page.getHeight() >= page.getRootView().getHeight() * MIN_PLAYER_PAGE_HEIGHT_FRACTION;
        }

        /**
         * @return The player artwork if it is square, which means it is song artwork.
         */
        @Nullable
        private Bitmap getSquareArtwork() {
            Drawable drawable = thumbnail.getDrawable();
            if (drawable == null) return null;

            final int width = drawable.getIntrinsicWidth();
            final int height = drawable.getIntrinsicHeight();
            if (width <= 1 || height <= 1
                    || Math.abs((float) width / height - 1) > SQUARE_TOLERANCE) {
                return null;
            }

            // While the artwork fades in, the new artwork is the top layer.
            if (drawable instanceof LayerDrawable layers && layers.getNumberOfLayers() > 0
                    && layers.getDrawable(layers.getNumberOfLayers() - 1) instanceof BitmapDrawable top) {
                return top.getBitmap();
            }
            if (drawable instanceof BitmapDrawable bitmapDrawable) {
                return bitmapDrawable.getBitmap();
            }

            if (drawable != shownDrawable) {
                shownDrawable = drawable;
                shownBitmap = null;
                Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
                Rect bounds = drawable.copyBounds();
                final int alpha = thumbnail.getImageAlpha();
                thumbnail.setImageAlpha(255);
                drawable.setBounds(0, 0, width, height);
                drawable.draw(new Canvas(bitmap));
                drawable.setBounds(bounds);
                thumbnail.setImageAlpha(alpha);
                shownBitmap = bitmap;
            }
            return shownBitmap;
        }

        @SuppressWarnings("deprecation")
        private static int statusBarHeight(View view) {
            WindowInsets insets = view.getRootWindowInsets();
            if (insets == null) return 0;
            return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                    ? insets.getInsets(WindowInsets.Type.statusBars()).top
                    : insets.getSystemWindowInsetTop();
        }

        /**
         * The artwork is drawn outside the bounds of its parents.
         */
        private void disableClipping() {
            if (clipStates != null) return;

            List<ClipState> states = new ArrayList<>();
            for (ViewParent parent = thumbnail.getParent(); parent instanceof ViewGroup group;
                 parent = group.getParent()) {
                if (group.getId() == android.R.id.content) break;
                states.add(new ClipState(group, group.getClipChildren(),
                        group.getClipToPadding(), group.getClipToOutline()));
                group.setClipChildren(false);
                group.setClipToPadding(false);
                group.setClipToOutline(false);
            }
            clipStates = states;
        }

        private void restoreClipping() {
            List<ClipState> states = clipStates;
            if (states == null) return;
            clipStates = null;

            for (ClipState state : states) {
                state.group.setClipChildren(state.clipChildren);
                state.group.setClipToPadding(state.clipToPadding);
                state.group.setClipToOutline(state.clipToOutline);
            }
        }
    }

    private record ClipState(ViewGroup group, boolean clipChildren, boolean clipToPadding,
                             boolean clipToOutline) {
    }

    /**
     * Draws the artwork beyond its own bounds, so the layout of the player is not changed.
     */
    @SuppressLint("ViewConstructor")
    private static final class ArtworkView extends View {
        /**
         * Extra zoom, so rounded corners of the source artwork are outside the screen.
         */
        private static final float ZOOM = 1.02f;

        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint fadePaint = new Paint();
        private final Paint scrimPaint = new Paint();
        private final Rect source = new Rect();
        private final RectF target = new RectF();

        @Nullable
        private Bitmap artwork;
        private int artworkWidth;
        private int artworkHeight;

        ArtworkView(Context context) {
            super(context);
            fadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void setArtwork(Bitmap bitmap, int width, int height) {
            if (bitmap == artwork && width == artworkWidth && height == artworkHeight) return;

            if (width != artworkWidth || height != artworkHeight) {
                // Alpha of the artwork, from fully shown to fully faded out.
                fadePaint.setShader(new LinearGradient(0, 0, 0, height,
                        new int[]{0xFF000000, 0xFF000000, 0xD9000000, 0x8C000000, 0x33000000, 0},
                        new float[]{0f, 0.58f, 0.70f, 0.82f, 0.92f, 1f},
                        Shader.TileMode.CLAMP));
                // Keeps the status bar and the top buttons readable.
                scrimPaint.setShader(new LinearGradient(0, 0, 0, height * 0.16f,
                        0x66000000, Color.TRANSPARENT, Shader.TileMode.CLAMP));
            }
            artwork = bitmap;
            artworkWidth = width;
            artworkHeight = height;
            invalidate();
        }

        /**
         * Without this a partly transparent view is clipped to its bounds.
         */
        @Override
        public boolean hasOverlappingRendering() {
            return false;
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            Bitmap bitmap = artwork;
            if (bitmap == null || bitmap.isRecycled()) return;

            // Center crop.
            final float scale = Math.max((float) artworkWidth / bitmap.getWidth(),
                    (float) artworkHeight / bitmap.getHeight()) * ZOOM;
            final int cropWidth = Math.min(bitmap.getWidth(), Math.round(artworkWidth / scale));
            final int cropHeight = Math.min(bitmap.getHeight(), Math.round(artworkHeight / scale));
            final int left = (bitmap.getWidth() - cropWidth) / 2;
            final int top = (bitmap.getHeight() - cropHeight) / 2;
            source.set(left, top, left + cropWidth, top + cropHeight);
            target.set(0, 0, artworkWidth, artworkHeight);

            // Fading to transparent blends with any background color of the player.
            final int layer = canvas.saveLayer(target, null);
            canvas.drawBitmap(bitmap, source, target, bitmapPaint);
            canvas.drawRect(target, scrimPaint);
            canvas.drawRect(target, fadePaint);
            canvas.restoreToCount(layer);
        }
    }
}
