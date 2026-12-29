/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/4576
 * https://github.com/MorpheApp/morphe-patches/pull/6375
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.ambientlight;

import static app.morphe.extension.youtube.shared.LithoDrawables.getDrawableView;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LightingColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.Xfermode;
import android.graphics.drawable.Drawable;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.patches.RenderNextElementsPatch;
import app.morphe.extension.shared.settings.preference.SeekBarPreference;
import app.morphe.extension.shared.theme.ThemeColorPatch;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.AfterAttached;
import app.morphe.extension.shared.ui.ColorLuma;
import app.morphe.extension.shared.ui.ViewParents;
import app.morphe.extension.youtube.patches.AmbientModePatch;
import app.morphe.extension.youtube.patches.utils.BackgroundHandler;
import app.morphe.extension.youtube.settings.Settings;
import app.morphe.extension.youtube.shared.PlayerType;
import app.morphe.extension.youtube.shared.VideoSurfaces;

/**
 * Fills the watch page around the player with the light of the video.
 * <p>
 * Everything is sized for the lowest battery use: a small readback a few times a second,
 * and nothing at all when neither the picture nor the light would change.
 */
@SuppressWarnings("unused")
public final class AmbientLightController {
    private AmbientLightController() {
    }

    // Half float bitmaps are linear before Android 10, and the light is encoded for extended sRGB.
    private static final boolean ENABLED = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && Settings.ENHANCED_AMBIENT_MODE.get();

    private static final int PICTURE_WIDTH = 48;
    private static final int PICTURE_HEIGHT = 27;
    private static final int READBACK_SCALE = 2;
    private static final int READBACK_WIDTH = PICTURE_WIDTH * READBACK_SCALE;
    private static final int READBACK_HEIGHT = PICTURE_HEIGHT * READBACK_SCALE;
    private static final int FAR_WIDTH = PICTURE_WIDTH;
    private static final int FAR_HEIGHT = 2;
    /** Light pixels across the width of the window. */
    private static final int LIGHT_COLUMNS = 64;
    private static final int LIGHT_CHANNELS = 3;
    private static final int BITMAP_CHANNELS = 4;

    /**
     * Where Enhanced Ambient mode renders its glow.
     */
    public enum AmbientPlacement {
        EVERYWHERE,
        WATCH_PAGE_ONLY,
        FULLSCREEN_ONLY
    }

    private static final long CAPTURE_INTERVAL_MS = 66;

    /**
     * Fewer captures of the video, for less work. Each new light then comes in over the one before it in
     * steps on the GPU, so the light changes as often as it does without this and follows the video a little
     * later. A scene cut would be seen late between two captures, so a frame that is likely one is captured
     * as it goes to the screen.
     */
    public enum BatterySaving {
        OFF(CAPTURE_INTERVAL_MS, 1),
        BALANCED(2 * CAPTURE_INTERVAL_MS, 2),
        MAXIMUM(3 * CAPTURE_INTERVAL_MS, 3);

        /** Milliseconds from one capture to the next. */
        final long captureInterval;
        /** In how many frames a new light comes in. */
        final int steps;

        BatterySaving(long captureInterval, int steps) {
            this.captureInterval = captureInterval;
            this.steps = steps;
        }
    }

    /**
     * Read once, as the codec hooks must follow every frame of a decoder from its start.
     */
    private static final BatterySaving BATTERY_SAVING = ENABLED
            ? Settings.ENHANCED_AMBIENT_MODE_BATTERY_SAVING.get() : BatterySaving.OFF;

    private static final long STILL_CAPTURE_INTERVAL_MS = 500;
    /** Failed captures in a row after which capturing slows down, as with DRM protected video. */
    private static final int CAPTURE_FAILURES_BEFORE_BACKOFF = 8;
    private static final long FAILED_CAPTURE_INTERVAL_MS = 1_000;
    /** Smaller changes of the light than this, out of 1, are less than one step of an 8 bit display. */
    private static final float MIN_VISIBLE_CHANGE = 0.4f / 255f;
    private static final int STILL_CAPTURES_BEFORE_SLOWDOWN = 8;
    /** Video time reports stop while paused, and arrive about once a second while playing. */
    private static final long PLAYING_TIMEOUT_MS = 2_000;
    /** How often the page is cleared again while its layout changes. */
    private static final long PAGE_SCAN_INTERVAL_MS = 1_000;
    /** How often the page is cleared again while its layout stays the same. */
    private static final long PAGE_IDLE_SCAN_INTERVAL_MS = 5_000;
    /** How far into a video its first light waits for a picture that is not black and that stays. */
    private static final long VIDEO_START_MS = 1_000;
    private static final long RETRY_DELAY_MS = 300;
    private static final int MAX_RETRIES = 20;
    /** Captures the black bars of a video are judged over. */
    private static final int BARS_STABLE_CAPTURES = 30;
    /** Captures that must agree, out of {@link #BARS_STABLE_CAPTURES}. */
    private static final int BARS_MIN_VOTES = 15;
    /** Readback pixels the edge of a picture can move between captures. */
    private static final int BARS_TOLERANCE = 2;
    /** A video that leaves less room than this on every side of the window fills it: there is no light then. */
    private static final int MIN_RECT_SIZE = 4;

    /** Strength of the light while the page is being used, out of 256. */
    private static final int DIMMED_STRENGTH = AmbientLightPolicy.DIMMED_STRENGTH;
    private static final int FULL_STRENGTH = AmbientLightPolicy.FULL_STRENGTH;
    private static final long DIM_DURATION_MS = 180;
    private static final long RESTORE_DURATION_MS = 1_600;
    /** Scrolling has stopped once no scroll was seen for this long, as the scrolls are throttled. */
    private static final long SCROLL_END_MS = 200;
    private static final long FADE_STEP_MS = 33;
    /** The surface shows the light again once nothing has moved for this long. */
    private static final long REST_MS = 300;
    /** Time for a buffer of the surface to get on screen after it was drawn. */
    private static final long SURFACE_SETTLE_MS = 50;
    /** Share of the way to the wanted cover for each capture, so that scene cuts do not pump. */
    private static final float COVER_EASING = 0.25f;
    private static final float COVER_SETTLED = 0.004f;
    /** Scrolls this soon after a touch on the page are the user's. Other views scroll by themselves. */
    private static final long TOUCH_SCROLL_WINDOW_MS = 3_000;
    private static final long INTERACTION_THROTTLE_MS = 100;
    private static final int[] FULL_READBACK = {0, 0, READBACK_WIDTH, READBACK_HEIGHT};
    private static final int[] FULL_PICTURE = {0, 0, PICTURE_WIDTH, PICTURE_HEIGHT};

    /** Mean channel difference (out of 255) that the light does not need to follow. */
    private static final int UNCHANGED_DIFFERENCE = 1;
    /** Mean channel difference of a scene cut, which the light follows without smoothing. */
    private static final int SCENE_CUT_DIFFERENCE = 40;
    /** Share of the previous light kept for each capture, out of 256. */
    private static final int SMOOTHING_KEEP = 64;
    /** Captures in a row that can be converted ones. A change that stays longer is a change of the video. */
    private static final int MAX_CONVERTED_CAPTURES = 15;

    /** A background this small is a button, and keeps its color. Of the width of a panel, too. */
    private static final float BUTTON_MAX_WIDTH_SCREEN_RATIO = 0.45f;
    private static final float BUTTON_MAX_HEIGHT_DP = 64f;
    private static final int MAX_PLAYER_ANCESTORS = 8;

    private static final int[] WATCH_PAGE_IDS = {
            ResourceUtils.getIdentifier(ResourceType.ID, "next_gen_watch_layout_no_player_fragment_container"),
            ResourceUtils.getIdentifier(ResourceType.ID, "next_gen_watch_layout"),
            ResourceUtils.getIdentifier(ResourceType.ID, "watch_while_layout"),
    };

    /**
     * A rectangle of the window that shows the light, in window coordinates.
     *
     * @param onPage   If it shows the light as a page does: over the page color, with the cover for text.
     * @param inPlayer If it is a part of the player, where the window is not see-through by itself.
     */
    record Region(int left, int top, int right, int bottom, boolean onPage, boolean inPlayer) {
    }

    /**
     * Immutable snapshot of where the video and the light are. Layouts are compared by
     * identity, never with equals. The panel is a panel of the player that shows the light,
     * such as the comments of fullscreen, or null.
     */
    private record Layout(int[] video, int[] player, @Nullable int[] panel, int windowWidth, int windowHeight,
                          int gridHeight, List<Region> regions, boolean hasLight) {
    }

    private static final Handler mainHandler = new Handler(Looper.getMainLooper());
    private static final BackgroundHandler worker = new BackgroundHandler("AmbientLight");

    private static WeakReference<ViewGroup> overlayRef = new WeakReference<>(null);
    private static WeakReference<View> videoRef = new WeakReference<>(null);
    private static WeakReference<ViewGroup> playerRef = new WeakReference<>(null);
    private static WeakReference<View> pageRef = new WeakReference<>(null);
    private static WeakReference<View> rootRef = new WeakReference<>(null);

    private static boolean observerRegistered;
    private static boolean active;
    private static boolean tickScheduled;
    private static boolean unveilScheduled;
    /** The timer on the main thread starts captures, and so does the thread of the player for a scene cut. */
    private static final AtomicBoolean captureInFlight = new AtomicBoolean();
    private static final AtomicInteger captureFailures = new AtomicInteger();

    /** Per-video-decoder coded frame state, supporting multiple simultaneous decoders and AVC B-frames. */
    private static final class CodecState {
        @Nullable
        String readMime;
        float inputPeak;
        final CodedFrameQueue queue = new CodedFrameQueue();

        CodecState(@Nullable String readMime) {
            this.readMime = readMime;
        }
    }

    private static final Object codedLock = new Object();
    /** Active video decoders mapped to their PTS-ordered frame queues. Guarded by {@link #codedLock}. */
    private static final Map<MediaCodec, CodecState> videoCodecs = new WeakHashMap<>();
    /** Non-video or encoder codecs ignored on subsequent inputs. Guarded by {@link #codedLock}. */
    private static final Set<MediaCodec> otherCodecs = Collections.newSetFromMap(new WeakHashMap<>());
    private static final float INPUT_PEAK_DECAY = 0.98f;
    /** Where the frame type cannot be read, a frame this much larger than the peak is likely a cut. */
    private static final float LARGE_FRAME_RATIO = 2f;
    /** A coded frame of fewer bytes holds no new picture. */
    private static final int MIN_PICTURE_BYTES = 1_500;
    /** The codec may queue a frame a moment after it was told to release it. */
    private static final long CUT_CAPTURE_DELAY_MS = 6;
    /** A frame is released to the screen less than this before it is shown. */
    private static final long MAX_RELEASE_AHEAD_NS = 250_000_000;
    /** If the capture in flight is of a frame that is likely a scene cut. */
    private static volatile boolean captureOfCut;
    /** When the frame of such a capture is shown, on the clock of System.nanoTime(). */
    private static volatile long captureShownAt;
    /** The coded size of the frame of such a capture. */
    private static volatile int captureCodedSize;
    /** When such a frame is shown that was released while a capture was in flight, or 0. */
    private static final AtomicLong pendingCut = new AtomicLong();
    private static volatile int pendingCutSize;
    /**
     * The coded size of the last key frame whose capture found nothing new, or 0. A video of a still
     * picture repeats its key frame every few seconds, nearly to the byte.
     */
    private static volatile int stillKeySize;
    /** If the newest light is shown at once, and not in steps. Worker thread. */
    private static boolean snapLight;
    /** The layout and the light the surface shows, for the steps to the next one. Worker thread. */
    @Nullable
    private static Layout steppedLayout;
    private static int steppedVersion = -1;
    /** Counts the lights that come in by steps, so that the steps of a light end with the next one. Worker thread. */
    private static int stepRun;
    private static long lastPageScan;
    /** If the layout of the window changed since the page was last cleared. Main thread. */
    private static boolean pageLayoutChanged;
    /** If the page must be cleared again before the next frame, as the page color changed. Main thread. */
    private static boolean pageScanNeeded;
    private static volatile int pageColor;
    private static volatile int appPageColor;
    /** Set once the first light frame is showing, so the page is never see-through over nothing. */
    private static volatile boolean pageCleared;
    private static int retries;
    @Nullable
    private static int[] lastGeometry;
    /** Reusable main-thread scratch arrays so per-frame onPreDraw layout checks allocate nothing. */
    private static final int[] layoutPlayerLocation = new int[2];
    private static final int[] layoutVideoLocation = new int[2];
    private static final int[] layoutVideoBounds = new int[4];
    private static final int[] layoutGeometry = new int[14];
    private static final int[] touchPlayerLocation = new int[2];
    private static final Rect drawableBoundsScratch = new Rect();
    private static final int[] panelBounds = new int[4];
    private static long lastPageTouch;
    private static long lastInteraction;
    private static long lastFadeStep;
    private static boolean dimmed;
    /** Smooth entry fade-in multiplier, out of {@link #FULL_STRENGTH}. */
    private static volatile int entryAlpha = FULL_STRENGTH;
    /** Main-thread uptime timestamp when the entry fade-in started, or 0 when idle. */
    private static long entryFadeStart;
    private static WeakReference<View> touchWatcherRef = new WeakReference<>(null);
    /** Shows the light under the window. Written on the main thread. */
    @Nullable
    private static volatile LightSurface lightSurface;

    /**
     * While the player moves or the page fades, the light is drawn in the app window, over the
     * surface: the window is drawn in the frame of everything else, and a surface is not.
     * Written on the main thread.
     */
    private static volatile boolean veiled;
    /** If the layout has the regions of the window as it rests. Main thread. */
    private static boolean surfacePlaced;
    /** Since when the surface is in view with the light of the layout, or 0. Main thread. */
    private static long surfaceShownSince;
    /** Times the unveiling waited for the surface to be emptied. Main thread. */
    private static int clearRetries;
    private static final int MAX_CLEAR_RETRIES = 10;
    private static long lastMove;
    private static WeakReference<LightView> windowLightRef = new WeakReference<>(null);
    private static WeakReference<LightView> playerLightRef = new WeakReference<>(null);
    private static final int[] drawLocation = new int[2];
    /** What the window draws: the light as the page shows it, and as the player shows it. Main thread. */
    private static final Paint[] windowPaints = {
            new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG)};
    private static final int[] windowFilterMul = {0xFFFFFF, 0xFFFFFF};
    private static final int[] windowFilterAdd = new int[2];
    private static final Paint windowColorPaint = new Paint();
    private static final Xfermode REPLACING = new PorterDuffXfermode(PorterDuff.Mode.SRC);
    private static final Matrix windowShaderMatrix = new Matrix();
    @Nullable
    private static BitmapShader windowShader;
    @Nullable
    private static Bitmap windowShaderBitmap;
    private static int windowShaderVersion = -1;
    private static int windowGridHeight;
    /** Up to two rectangles that a view does not fill, and the edges of the bands between them. */
    private static final int[] windowHoles = new int[8];
    private static final int[] windowBands = new int[6];
    private static final Rect windowHoleBounds = new Rect();
    private static final Paint copiedLightPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private static final Rect copiedLightBounds = new Rect();
    /** The newest light, for the window. Written by the worker thread. */
    @Nullable
    private static volatile Bitmap newestLightBitmap;
    private static volatile int newestLightBitmapVersion;
    /** Counts the new buffers of the surface, which are empty. Written on the main thread. */
    private static volatile int surfaceBuffers;
    /** The layout whose light the surface got, when {@link #surfaceBuffers} was {@link #shownBuffers}. */
    @Nullable
    private static volatile Layout shownLayout;
    private static volatile int shownBuffers;

    private static volatile boolean seeThrough;
    /** The page scrolled or was laid out since it was last looked at for the blurred images of the thumbnails. */
    private static boolean thumbnailBlursUnchecked;
    private static volatile int buttonMaxWidth;
    private static volatile int buttonMaxHeight;
    private static volatile long lastVideoTime = -1;
    private static volatile long lastVideoTimeChange;
    /** False while the light still has to reach the current picture. */
    private static volatile boolean settled;
    private static final AtomicInteger stillCaptures = new AtomicInteger();
    /** Set when a surface got a new buffer, which is empty until the light is drawn again. */
    private static volatile boolean redraw;
    /** Strength of the light over the page color, out of 256. */
    private static volatile int strength = FULL_STRENGTH;
    /** The part of the video the colors of the light come from, without black bars. In readback pixels. */
    private static volatile int[] readbackBounds = FULL_READBACK;
    @Nullable
    private static volatile Layout layout;

    /** Created on first use, as the hooks load this class even if the light is off. */
    @Nullable
    private static Bitmap readback;
    // Used only on the worker thread.
    private static final int[] readbackPixels = new int[READBACK_WIDTH * READBACK_HEIGHT];
    private static final int[] pictureColors = new int[PICTURE_WIDTH * PICTURE_HEIGHT];
    /** The last capture as it came, and as the light used it. */
    private static final int[] lastCapture = new int[PICTURE_WIDTH * PICTURE_HEIGHT];
    private static final int[] lastPicture = new int[PICTURE_WIDTH * PICTURE_HEIGHT];
    private static boolean hasLastPicture;
    /** Pictures in a row that are not black and close to the one before, until the first light. */
    private static int steadyPictures;
    private static int convertedCaptures;
    private static int brighterCaptures;
    private static final int[] near = new int[PICTURE_WIDTH * PICTURE_HEIGHT];
    /** The colors of {@code near} before rounding, 3 floats for each pixel. */
    private static final float[] nearExact = new float[PICTURE_WIDTH * PICTURE_HEIGHT * LIGHT_CHANNELS];
    private static long lastBlend;
    /** The blur the light was last made with. */
    private static float madeBlur = -1f;
    private static final int[] far = new int[FAR_WIDTH * FAR_HEIGHT];
    private static final float[] nearLinear = new float[PICTURE_WIDTH * PICTURE_HEIGHT * LIGHT_CHANNELS];
    private static final float[] farLinear = new float[FAR_WIDTH * FAR_HEIGHT * LIGHT_CHANNELS];
    private static final float[] pageLinear = new float[LIGHT_CHANNELS];
    private static float[] light = new float[0];
    private static float wantedCover;
    /** Written by the worker thread. */
    private static volatile float cover;
    /** Where the video was when the cover was last chosen. */
    private static int[] coverVideo = new int[0];
    /** If a panel was open over the page when the cover was last chosen. */
    private static boolean coverPanel;
    private static float[] lightSoft = new float[0];
    private static float[] lightScratch = new float[0];
    /** The light that is made, as half floats. It replaces {@link #halfFloats} if it differs visibly. */
    private static short[] newHalfFloats = new short[0];
    /** The light that is shown, as half floats. */
    private static short[] halfFloats = new short[0];
    /** Counts the lights in {@link #halfFloats}. Worker thread. */
    private static int lightVersion;
    /** The {@link #lightVersion} last copied into {@link #lightBitmaps}, or -1. Worker thread. */
    private static int bitmapLightVersion = -1;
    private static final float[] gridVideoScratch = new float[4];
    private static final Paint lightPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private static final Paint clearPaint = new Paint();

    static {
        clearPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
    }
    /** The worker writes one while the other is drawn. */
    private static final Bitmap[] lightBitmaps = new Bitmap[2];
    private static int nextLightBitmap;
    @Nullable
    private static int[] barsCandidate;
    private static int barsCaptures;
    private static int barsVotes;
    private static boolean resetSmoothing;
    @Nullable
    private static Layout drawnLayout;
    @Nullable
    private static volatile Layout litLayout;

    private static final ViewTreeObserver.OnPreDrawListener preDrawListener = () -> {
        onPreDraw();
        return true;
    };

    private static final ViewTreeObserver.OnGlobalLayoutListener globalLayoutListener = () -> {
        pageLayoutChanged = true;
        thumbnailBlursUnchecked = true;
    };

    private static final ViewTreeObserver.OnScrollChangedListener scrollListener = () -> {
        thumbnailBlursUnchecked = true;
        if (SystemClock.uptimeMillis() - lastPageTouch <= TOUCH_SCROLL_WINDOW_MS) onInteraction(true);
    };

    /**
     * The overlay is attached a moment after the player comes back from the miniplayer, and
     * the player cannot be found before that.
     */
    private static final AfterAttached overlayAttachListener =
            overlay -> mainHandler.post(AmbientLightController::onStateChanged);

    private static final Runnable restoreLight = () -> setDimmed(false);
    private static final Runnable fadeStep = AmbientLightController::stepFade;
    private static final Runnable tickRunnable = AmbientLightController::tick;
    private static final Runnable updateRunnable = AmbientLightController::update;
    private static final Runnable unveilRunnable = AmbientLightController::unveilWhenRested;
    private static final Runnable windowLightRunnable = AmbientLightController::showNewestLight;

    /**
     * Drawables that keep their color until they are mounted in the watch page.
     * Main thread.
     */
    private static final Map<Drawable, Boolean> pendingDrawables = new WeakHashMap<>();
    /** Drawables the light shows through. Main thread. */
    private static final Map<Drawable, Boolean> seeThroughDrawables = new WeakHashMap<>();
    /** RenderNext views with a background of the page color, and if the light shows through it. Main thread. */
    private static final Map<View, Boolean> renderNextViews = new WeakHashMap<>();

    /**
     * Injection point.
     */
    public static void initialize(ViewGroup controlsOverlay) {
        if (!ENABLED) return;

        try {
            overlayRef = new WeakReference<>(controlsOverlay);
            controlsOverlay.removeOnAttachStateChangeListener(overlayAttachListener);
            controlsOverlay.addOnAttachStateChangeListener(overlayAttachListener);
            if (!observerRegistered) {
                observerRegistered = true;
                AmbientModePatch.observeAmbientModeAllowed(AmbientLightController::onStateChanged);
                PlayerType.getOnChange().addObserver(type -> onStateChanged());
            }
            mainHandler.post(updateRunnable);
        } catch (Exception ex) {
            Logger.printException(() -> "initialize failure", ex);
        }
    }

    /**
     * Injection point.
     */
    public static void setVideoTime(long videoTime) {
        if (!ENABLED || videoTime == lastVideoTime) return;

        lastVideoTime = videoTime;
        lastVideoTimeChange = SystemClock.uptimeMillis();
        mainHandler.post(AmbientLightController::scheduleTick);
    }

    /**
     * Injection point.
     */
    public static int getLithoColor(Drawable drawable, int color) {
        // The glow of the home and channel pages.
        final int feedGlowColor = PageAmbientColors.getLithoColor(drawable, color);
        if (feedGlowColor != color) return feedGlowColor;

        if (!ENABLED) return color;

        try {
            // The colors of the page are not known before the first video is opened.
            if (pageColor == 0) updatePageColors();
            final int replacement = AmbientLightMath.seeThroughColor(color, pageColor, appPageColor);
            if (replacement == color) return color;
            if (!Utils.isCurrentlyOnMainThread()) {
                mainHandler.post(() -> pendingDrawables.put(drawable, Boolean.TRUE));
                return color;
            }
            if (!seeThrough) {
                // Litho can mount the drawable again in the watch page, as one of the comments of a feed card
                // in the comment box of the video, and does not choose its color again if its bounds are the same.
                pendingDrawables.put(drawable, Boolean.TRUE);
                return color;
            }
            Rect bounds = drawable.getBounds();
            View host = getDrawableView(drawable);
            if (replacement == 0 && bounds.width() < maxButtonWidth(host) && bounds.height() < buttonMaxHeight) {
                return color;
            }
            // A color is often chosen before its drawable is on screen, and only the window of the
            // watch page has the light behind it. Another window, such as the comment box that
            // opens with the keyboard, would show its own background through the drawable.
            if (host != null && host.getRootView() == rootRef.get()) {
                pendingDrawables.remove(drawable);
                seeThroughDrawables.put(drawable, Boolean.TRUE);
                // A drawable keeps the color it has when it is given the color 0. One that was
                // drawn with its own color before, as a header that has moved out of its list
                // to stick to the top or the comment box after the comments left the window,
                // would stay opaque. A black page is 0 without its alpha, so a bit is kept.
                return replacement == 0 ? (pageColor & 0x00FFFFFF) | 1 : replacement;
            }

            seeThroughDrawables.remove(drawable);
            pendingDrawables.put(drawable, Boolean.TRUE);
            return color;
        } catch (Exception ex) {
            Logger.printException(() -> "getLithoColor failure", ex);
            return color;
        }
    }

    /**
     * Injection point.
     *
     * @param unit The RenderNext paint unit that draws a background.
     * @return The color to draw the background with, as {@link #getLithoColor(Drawable, int)} does for Litho.
     */
    public static int getRenderNextColor(Object unit, int color) {
        // The glow of the home and channel pages.
        final int feedGlowColor = PageAmbientColors.getRenderNextColor(unit, color);
        if (feedGlowColor != color) return feedGlowColor;

        if (!ENABLED) return color;

        try {
            final int replacement = AmbientLightMath.seeThroughColor(color, pageColor, appPageColor);
            if (replacement == color) {
                PageAmbientColors.keepRenderNextColor(unit);
                return color;
            }
            View view = RenderNextElementsPatch.getBackgroundView(unit);
            if (view == null || !Utils.isCurrentlyOnMainThread()) return color;
            if (!seeThrough) {
                PageAmbientColors.keepRenderNextColor(unit);
                return color;
            }
            Rect bounds = RenderNextElementsPatch.getBounds(view, unit);
            if (replacement == 0 && (SeeThroughPage.keepsRenderNextBackground(view)
                    || (bounds.width() < maxButtonWidth(view) && bounds.height() < buttonMaxHeight))) {
                PageAmbientColors.keepRenderNextColor(unit);
                return color;
            }
            if (!isInWatchPage(view)) {
                renderNextViews.putIfAbsent(view, Boolean.FALSE);
                PageAmbientColors.keepRenderNextColor(unit);
                return color;
            }
            renderNextViews.put(view, Boolean.TRUE);
            return PageAmbientColors.seeThroughRenderNextColor(view, unit, bounds, color, replacement);
        } catch (Exception ex) {
            Logger.printException(() -> "getRenderNextColor failure", ex);
            return color;
        }
    }

    private static boolean isInWatchPage(View view) {
        View page = pageRef.get();
        View root = rootRef.get();
        if (page == null || root == null || view.getRootView() != root) return false;
        return ViewParents.isInside(view, page);
    }

    /**
     * Draws the RenderNext views again that entered or left the watch page.
     */
    private static void updateRenderNextViews() {
        if (renderNextViews.isEmpty()) return;
        for (Iterator<Map.Entry<View, Boolean>> iterator = renderNextViews.entrySet().iterator(); iterator.hasNext(); ) {
            Map.Entry<View, Boolean> entry = iterator.next();
            View view = entry.getKey();
            if (view == null) continue;
            final boolean inWatchPage = isInWatchPage(view);
            if (entry.getValue() == inWatchPage) continue;
            iterator.remove();
            if (!inWatchPage) PageAmbientColors.clearRenderNextView(view);
            RenderNextElementsPatch.invalidateWithLayers(view);
        }
    }

    /**
     * @return How wide a button can be. A panel of a wide screen is a narrow column, and a bar across it,
     *         as the comment box at the bottom of the comments, is no button.
     */
    private static int maxButtonWidth(@Nullable View host) {
        final int panelWidth = SeeThroughPage.panelWidth(host);
        return panelWidth > 0 ? Math.min(buttonMaxWidth, (int) (BUTTON_MAX_WIDTH_SCREEN_RATIO * panelWidth))
                : buttonMaxWidth;
    }

    /**
     * Injection point. YouTube's drawable for touch feedback draws the background of its view
     * under the feedback.
     */
    public static void drawTouchFeedbackBackground(Drawable background, Canvas canvas, Drawable feedback) {
        try {
            if (seeThrough && SeeThroughPage.drawPanelLight(background, canvas, feedback)) return;
        } catch (Exception ex) {
            Logger.printException(() -> "drawTouchFeedbackBackground failure", ex);
        }
        background.draw(canvas);
    }

    /**
     * @return If YouTube's own ambient mode is replaced by this light.
     */
    public static boolean replacesAmbientMode() {
        return ENABLED;
    }

    private static void onStateChanged() {
        retries = 0;
        update();
    }

    private static void update() {
        try {
            PlayerType type = PlayerType.getCurrent();
            AmbientPlacement placement = Settings.ENHANCED_AMBIENT_MODE_PLACEMENT.get();
            final boolean allowedHere = AmbientLightPolicy.allowsPlacement(placement, type, active);
            // The toggle of the player flyout menu and battery saver turn the light off like Ambient mode.
            final boolean on = allowedHere && AmbientModePatch.isAmbientModeAllowed();
            // The page content can be built before the light shows, and must be see-through already.
            // On its way to the miniplayer, the page fades out, and the light with it. On its way
            // back they fade in.
            final boolean miniplayerSlide = type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED
                    && (active || playerIsShown());
            final boolean sliding = type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN || miniplayerSlide;
            final boolean watching = on && (type == PlayerType.WATCH_WHILE_MAXIMIZED
                    || type == PlayerType.WATCH_WHILE_FULLSCREEN || sliding);
            final boolean wasSeeThrough = seeThrough;
            final boolean colorsChanged = watching && updatePageColors();
            seeThrough = watching;
            // Drawables that show the light get their own color back when the page stops being
            // see-through, and a new page color of the theme while it stays see-through.
            if (wasSeeThrough && (!watching || colorsChanged)) {
                chooseSeeThroughColorsAgain();
            }

            if (!on) {
                stop();
            } else if (type == PlayerType.WATCH_WHILE_MAXIMIZED || type == PlayerType.WATCH_WHILE_FULLSCREEN) {
                if (!active && !start(false) && retries++ < MAX_RETRIES) scheduleUpdate();
            } else if (!sliding) {
                stop();
            } else if (miniplayerSlide && !active) {
                start(true);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "update failure", ex);
        }
    }

    /**
     * @return If the page color changed.
     */
    private static boolean updatePageColors() {
        Resources resources = Resources.getSystem();
        buttonMaxWidth = (int) (BUTTON_MAX_WIDTH_SCREEN_RATIO * Math.min(
                resources.getDisplayMetrics().widthPixels, resources.getDisplayMetrics().heightPixels));
        buttonMaxHeight = (int) (BUTTON_MAX_HEIGHT_DP * resources.getDisplayMetrics().density);
        final int newAppPageColor = Utils.isDarkModeEnabled()
                ? AmbientLightMath.APP_DARK_PAGE_COLOR
                : AmbientLightMath.APP_LIGHT_PAGE_COLOR;
        // A theme color of the Theme patch is the background of the whole page.
        final int newPageColor = ThemeColorPatch.isPatchIncluded() && !ThemeColorPatch.isAppDefaultColor()
                ? ThemeUtils.getAppBackgroundColor()
                : newAppPageColor;
        if (newPageColor == pageColor && newAppPageColor == appPageColor) return false;

        appPageColor = newAppPageColor;
        pageColor = newPageColor;
        // The page is cleared again, and the light is made again for the new color.
        pageScanNeeded = true;
        settled = false;
        if (active) scheduleTick();
        return true;
    }

    /**
     * Gives every drawable that shows the light the color the page has now. One that keeps
     * its own color waits to be mounted in the watch page again.
     */
    private static void chooseSeeThroughColorsAgain() {
        List<Drawable> drawables = new ArrayList<>(seeThroughDrawables.keySet());
        seeThroughDrawables.clear();
        for (Drawable drawable : drawables) {
            pendingDrawables.put(drawable, Boolean.TRUE);
            chooseColorAgain(drawable);
        }
        PageAmbientColors.restoreRenderNextViews(new ArrayList<>(), renderNextViews);
    }

    private static boolean start(boolean fromMiniplayer) {
        ViewGroup overlay = overlayRef.get();
        // The controls are detached while the player is in the miniplayer and on its way back.
        if (overlay == null || !(overlay.isAttachedToWindow() ? findPlayer(overlay) : playerIsShown())) return false;

        View video = videoRef.get();
        Activity activity = Utils.getActivity();
        if (activity != null && activity.isInPictureInPictureMode()) return false;

        View root = video.getRootView();
        View page = findWatchPage(root, video);
        if (page == null || !(root instanceof FrameLayout)) return false;

        if (readback == null) {
            readback = Bitmap.createBitmap(READBACK_WIDTH, READBACK_HEIGHT, Bitmap.Config.ARGB_8888, false);
        }
        pageRef = new WeakReference<>(page);
        rootRef = new WeakReference<>(root);
        active = true;
        settled = false;
        pageCleared = false;
        // Cold entry smoothly fades the glow in from the page color; miniplayer slide uses SeeThroughPage's fade.
        entryAlpha = fromMiniplayer ? FULL_STRENGTH : 0;
        entryFadeStart = 0;
        // Failed captures of an earlier video must not slow the first ones of this video down.
        captureFailures.set(0);
        stillCaptures.set(0);
        ViewTreeObserver viewTreeObserver = root.getViewTreeObserver();
        if (viewTreeObserver.isAlive()) {
            viewTreeObserver.addOnPreDrawListener(preDrawListener);
            viewTreeObserver.addOnGlobalLayoutListener(globalLayoutListener);
            viewTreeObserver.addOnScrollChangedListener(scrollListener);
        }
        View touchWatcher = new TouchWatcher(root.getContext());
        ((ViewGroup) root).addView(touchWatcher);
        touchWatcherRef = new WeakReference<>(touchWatcher);
        // Under everything else in the window, as the surface is.
        LightView windowLight = new LightView(root.getContext(), false);
        ((ViewGroup) root).addView(windowLight, 0);
        windowLightRef = new WeakReference<>(windowLight);
        updateLayout();
        scheduleTick();
        return true;
    }

    private static void stop() {
        mainHandler.removeCallbacks(updateRunnable);
        if (!active) return;
        active = false;
        layout = null;
        lastGeometry = null;
        retries = 0;

        View root = rootRef.get();
        if (root != null) {
            ViewTreeObserver viewTreeObserver = root.getViewTreeObserver();
            if (viewTreeObserver.isAlive()) {
                viewTreeObserver.removeOnPreDrawListener(preDrawListener);
                viewTreeObserver.removeOnGlobalLayoutListener(globalLayoutListener);
                viewTreeObserver.removeOnScrollChangedListener(scrollListener);
            }
            ((ViewGroup) root).removeView(touchWatcherRef.get());
            ((ViewGroup) root).removeView(windowLightRef.get());
        }
        removeSurface();
        LightView playerLight = playerLightRef.get();
        if (playerLight != null && playerLight.getParent() instanceof ViewGroup parent) parent.removeView(playerLight);
        playerLightRef = new WeakReference<>(null);
        veiled = false;
        surfacePlaced = false;
        shownLayout = null;
        newestLightBitmap = null;
        windowGridHeight = 0;
        windowShader = null;
        windowShaderBitmap = null;
        windowShaderVersion = -1;
        for (Paint paint : windowPaints) paint.setShader(null);
        mainHandler.removeCallbacks(tickRunnable);
        tickScheduled = false;
        mainHandler.removeCallbacks(unveilRunnable);
        unveilScheduled = false;
        mainHandler.removeCallbacks(windowLightRunnable);
        mainHandler.removeCallbacks(restoreLight);
        mainHandler.removeCallbacks(fadeStep);
        dimmed = false;
        strength = FULL_STRENGTH;
        entryAlpha = FULL_STRENGTH;
        entryFadeStart = 0;
        pendingCut.set(0);
        SeeThroughPage.restore();
        PageAmbientColors.fadeSeeThroughPageThumbnailBlurs(null);
        // The next video must not start from the black bars and colors of this one.
        postIfStarted(AmbientLightController::resetPicture);
    }

    /**
     * Worker thread.
     */
    private static void resetPicture() {
        drawnLayout = null;
        steppedLayout = null;
        steppedVersion = -1;
        stepRun++;
        stillKeySize = 0;
        resetSmoothing = true;
        hasLastPicture = false;
        bitmapLightVersion = -1;
        steadyPictures = 0;
        convertedCaptures = 0;
        brighterCaptures = 0;
        madeBlur = -1f;
        readbackBounds = FULL_READBACK;
        barsCandidate = null;
        barsCaptures = 0;
        barsVotes = 0;
    }

    /**
     * Only runs when the app redraws, so an idle page costs nothing.
     */
    private static void onPreDraw() {
        try {
            if (!active) return;
            updateDrawables();
            updateRenderNextViews();
            updateLayout();
            if (!active) return;
            if (!pageCleared) {
                // The first light can wait for the video to start, which nothing reports. The
                // app draws when it does, and the captures go on.
                captureSoon();
                // The page content is see-through before the light shows, and the related videos can come
                // in before it does.
                if (seeThrough && thumbnailBlursUnchecked) {
                    thumbnailBlursUnchecked = false;
                    PageAmbientColors.fadeSeeThroughPageThumbnailBlurs(pageRef.get());
                }
                return;
            }

            final boolean pageChanged = SeeThroughPage.keep();
            final long now = SystemClock.uptimeMillis();
            // Clearing the page looks at all of its views, so it waits for the layout to change.
            final long sinceScan = now - lastPageScan;
            if (pageChanged || pageScanNeeded || sinceScan >= PAGE_IDLE_SCAN_INTERVAL_MS
                    || (pageLayoutChanged && sinceScan >= PAGE_SCAN_INTERVAL_MS)) {
                clearPage(now);
            } else if (thumbnailBlursUnchecked) {
                // Litho mounts the images of a row while the list scrolls, without a layout, and the
                // rows that replace the placeholders of a loading page come between two scans of the page.
                thumbnailBlursUnchecked = false;
                PageAmbientColors.fadeSeeThroughPageThumbnailBlurs(pageRef.get());
            }
            // The page fades too, without the player moving. A panel over the player hides the
            // video, and the surfaces leave the video out, so the window draws the light.
            final boolean pinned = mustStayVeiled();
            if (pinned || SeeThroughPage.isPageContentFading()) {
                onMoved(pinned);
            } else if (veiled && !unveilScheduled) {
                lastMove = now;
                unveilScheduled = true;
                mainHandler.postDelayed(unveilRunnable, REST_MS);
            }
            if (veiled) SeeThroughPage.invalidateMovedLight();
        } catch (Exception ex) {
            Logger.printException(() -> "onPreDraw failure", ex);
        }
    }

    private static boolean mustStayVeiled() {
        return isSliding() || SeeThroughPage.isPanelOverPlayer() || isPlayerPanelOverVideo(layout);
    }

    /**
     * Litho mounts a drawable again, also in another window of the app such as the comment box,
     * and keeps its color when its bounds stay the same. This runs before the watch page draws,
     * so a drawable shows the light only while it is in the window of the watch page.
     */
    private static void updateDrawables() {
        if (seeThroughDrawables.isEmpty() && pendingDrawables.isEmpty()) return;
        View root = rootRef.get();
        List<Drawable> changed = null;

        // Drawables that left the watch page get their own color back, and wait to be mounted again.
        for (Iterator<Drawable> iterator = seeThroughDrawables.keySet().iterator(); iterator.hasNext(); ) {
            Drawable drawable = iterator.next();
            View host = getDrawableView(drawable);
            if (host == null || host.getRootView() != root) {
                iterator.remove();
                if (changed == null) changed = new ArrayList<>(4);
                changed.add(drawable);
            }
        }
        // Drawables that are mounted elsewhere, such as in the feed or the window of a flyout menu, keep
        // their own color, and wait as Litho can mount them in the watch page later. A drawable can
        // also stay in a view that has left the window, as the comments closed with the back button.
        for (Iterator<Drawable> iterator = pendingDrawables.keySet().iterator(); iterator.hasNext(); ) {
            Drawable drawable = iterator.next();
            View host = getDrawableView(drawable);
            if (host == null || !isInWatchPage(host)) {
                continue;
            }
            iterator.remove();
            if (changed == null) changed = new ArrayList<>(4);
            changed.add(drawable);
        }

        if (changed == null) return;
        // This calls getLithoColor, which adds the drawables to the maps again.
        for (Drawable drawable : changed) {
            chooseColorAgain(drawable);
        }
    }

    /**
     * The color of a drawable is chosen when its bounds change.
     */
    private static void chooseColorAgain(Drawable drawable) {
        drawableBoundsScratch.set(drawable.getBounds());
        drawable.setBounds(0, 0, 0, 0);
        drawable.setBounds(drawableBoundsScratch);
        drawable.invalidateSelf();
    }

    private static void clearPage(long now) {
        lastPageScan = now;
        pageLayoutChanged = false;
        pageScanNeeded = false;
        thumbnailBlursUnchecked = false;
        View page = pageRef.get();
        View video = videoRef.get();
        ViewGroup player = playerRef.get();
        if (page instanceof ViewGroup pageViewGroup && video != null && player != null) {
            View branch = childContaining(pageViewGroup, video);
            SeeThroughPage.apply(page, branch == null ? player : branch, pageColor, appPageColor);
            PageAmbientColors.fadeSeeThroughPageThumbnailBlurs(page);
        }
    }

    /**
     * Places the light around the video surface: on the page around the player, and on the part
     * of the player the surface does not cover. Nothing is ever painted over the video itself,
     * so black bars that are part of the video stay as they are.
     */
    private static void updateLayout() {
        if (!active) return;
        View root = rootRef.get();
        View video = videoRef.get();
        ViewGroup player = playerRef.get();
        if (root == null || video == null || player == null || !video.isAttachedToWindow()) {
            stop();
            scheduleUpdate();
            return;
        }

        player.getLocationInWindow(layoutPlayerLocation);
        final int left = layoutPlayerLocation[0];
        final int top = layoutPlayerLocation[1];
        final int right = left + player.getWidth();
        final int bottom = top + player.getHeight();
        // While the page scrolls, the player gets shorter and crops the video, which keeps its size.
        videoInWindow(video);
        layoutVideoBounds[0] = Math.max(layoutVideoBounds[0], left);
        layoutVideoBounds[1] = Math.max(layoutVideoBounds[1], top);
        layoutVideoBounds[2] = Math.min(layoutVideoBounds[2], right);
        layoutVideoBounds[3] = Math.min(layoutVideoBounds[3], bottom);

        LightView playerLight = playerLightRef.get();
        if (player instanceof FrameLayout && (playerLight == null || playerLight.getParent() != player)) {
            if (playerLight != null && playerLight.getParent() instanceof ViewGroup parent) parent.removeView(playerLight);
            playerLight = new LightView(player.getContext(), true);
            // Above the video and below the controls of the player.
            player.addView(playerLight, player.indexOfChild(childContaining(player, video)) + 1);
            playerLightRef = new WeakReference<>(playerLight);
        }

        // A panel of the player takes one side of the player, over all of its height.
        final boolean hasPanel = SeeThroughPage.playerPanel(panelBounds) && panelBounds[1] <= top
                && panelBounds[3] >= bottom && panelBounds[0] < right && panelBounds[2] > left
                && panelBounds[2] > panelBounds[0];
        // This runs for every frame the app draws, and the answer rarely changes.
        layoutGeometry[0] = left;
        layoutGeometry[1] = top;
        layoutGeometry[2] = right;
        layoutGeometry[3] = bottom;
        layoutGeometry[4] = layoutVideoBounds[0];
        layoutGeometry[5] = layoutVideoBounds[1];
        layoutGeometry[6] = layoutVideoBounds[2];
        layoutGeometry[7] = layoutVideoBounds[3];
        layoutGeometry[8] = root.getWidth();
        layoutGeometry[9] = root.getHeight();
        layoutGeometry[10] = panelBounds[0];
        layoutGeometry[11] = panelBounds[1];
        layoutGeometry[12] = panelBounds[2];
        layoutGeometry[13] = panelBounds[3];
        if (layout != null && Arrays.equals(layoutGeometry, lastGeometry)) return;
        // The sizes of a button and the colors of the page are read again when the window changes size.
        final boolean windowSizeChanged = lastGeometry == null
                || lastGeometry[8] != layoutGeometry[8] || lastGeometry[9] != layoutGeometry[9];
        lastGeometry = layoutGeometry.clone();
        if (windowSizeChanged && seeThrough && updatePageColors()) chooseSeeThroughColorsAgain();

        // A video that fills the window leaves no room for light, unless a panel lies over it.
        final boolean hasLight = hasPanel || layoutVideoBounds[0] >= MIN_RECT_SIZE || layoutVideoBounds[1] >= MIN_RECT_SIZE
                || root.getWidth() - layoutVideoBounds[2] >= MIN_RECT_SIZE
                || root.getHeight() - layoutVideoBounds[3] >= MIN_RECT_SIZE;
        // Without regions: the window draws the light until the player rests.
        layout = new Layout(layoutVideoBounds.clone(), new int[]{left, top, right, bottom},
                hasPanel ? panelBounds.clone() : null, root.getWidth(), root.getHeight(), gridHeight(root),
                Collections.emptyList(), hasLight);
        settled = false;
        onMoved(mustStayVeiled());
        // The view draws the light around the video, and the video has moved in the view.
        if (playerLight != null) playerLight.invalidate();
        SeeThroughPage.invalidateBackdropLight();
        scheduleTick();
    }

    private static int gridHeight(View root) {
        return Math.max(2, LIGHT_COLUMNS * root.getHeight() / Math.max(1, root.getWidth()));
    }

    private static boolean isSliding() {
        PlayerType type = PlayerType.getCurrent();
        return type == PlayerType.WATCH_WHILE_SLIDING_MAXIMIZED_FULLSCREEN
                || type == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED;
    }

    /**
     * @return If a panel of the player overlaps the video, as with a stretched or zoomed video.
     *         The surface leaves the video out, so the window draws the light over the covered part.
     */
    private static boolean isPlayerPanelOverVideo(@Nullable Layout current) {
        if (current == null || current.panel() == null) return false;
        int[] panel = current.panel();
        int[] video = current.video();
        return panel[0] < video[2] && panel[2] > video[0] && panel[1] < video[3] && panel[3] > video[1];
    }

    private static boolean isPanelAtEnd(int[] panel, int[] player) {
        return panel[0] + panel[2] >= player[0] + player[2];
    }

    /**
     * Something moves in this frame. From this frame on the window draws the light, until
     * all has rested and the surface shows the light again.
     */
    private static void onMoved(boolean pinned) {
        lastMove = SystemClock.uptimeMillis();
        surfaceShownSince = 0;
        if (surfacePlaced) {
            surfacePlaced = false;
            // First the layout without regions, so that no capture draws them again once the surface is emptied.
            Layout current = layout;
            if (current != null && !current.regions().isEmpty()) {
                layout = new Layout(current.video(), current.player(), current.panel(), current.windowWidth(),
                        current.windowHeight(), current.gridHeight(), Collections.emptyList(), current.hasLight());
                settled = false;
                scheduleTick();
            }
            moveSurfaceAway();
        }
        if (!veiled) {
            veiled = true;
            showNewestLight();
            postIfStarted(AmbientLightController::syncWindowBitmap);
        }
        if (pinned) {
            if (unveilScheduled) {
                mainHandler.removeCallbacks(unveilRunnable);
                unveilScheduled = false;
            }
        } else if (!unveilScheduled) {
            unveilScheduled = true;
            mainHandler.postDelayed(unveilRunnable, REST_MS);
        }
    }

    /**
     * A surface follows its view in the frame the view is drawn in, so the surface is gone in
     * this frame. Hiding or removing a surface is not tied to the frame on every version of
     * Android. The surface keeps its light out of view: emptied now, it could be on screen
     * empty a frame before the window draws the light. It is emptied before it comes back.
     */
    private static void moveSurfaceAway() {
        LightSurface surface = lightSurface;
        View root = rootRef.get();
        if (surface == null || root == null) return;
        surface.setTranslationX(2f * root.getWidth());
        clearRetries = 0;
    }

    private static void removeSurface() {
        LightSurface surface = lightSurface;
        if (surface != null && surface.getParent() instanceof ViewGroup parent) parent.removeView(surface);
        lightSurface = null;
    }

    /**
     * Gives the light back to the surface once nothing has moved for a while: puts the empty
     * surface back under the light of the window, has the light drawn where the window now
     * shows it, and stops drawing in the window when the surface is on screen with it. The
     * worker thread runs this again whenever it has drawn the surface.
     */
    private static void unveilWhenRested() {
        try {
            mainHandler.removeCallbacks(unveilRunnable);
            unveilScheduled = false;
            if (!active || !veiled) return;
            final long now = SystemClock.uptimeMillis();
            // The surface cannot fade with the page, which a player that is held on its way leaves faded.
            if (mustStayVeiled()) {
                lastMove = now;
                return;
            }
            if (now - lastMove < REST_MS) {
                unveilScheduled = true;
                mainHandler.postDelayed(unveilRunnable, REST_MS - (now - lastMove));
                return;
            }
            LightSurface surface = lightSurface;
            if (!surfacePlaced && surface != null && !surface.isClear()) {
                // It would lie over the video with the light of the layout before. A capture of
                // that layout can also draw after the surface was emptied, so this is checked
                // again. A surface that cannot be emptied is replaced.
                if (++clearRetries <= MAX_CLEAR_RETRIES) {
                    worker.get().post(surface::clear);
                    unveilScheduled = true;
                    mainHandler.postDelayed(unveilRunnable, SURFACE_SETTLE_MS);
                    return;
                }
                removeSurface();
            }
            if (!surfacePlaced) placeSurface();
            Layout current = layout;
            if (!surfacePlaced || current == null || (!current.regions().isEmpty()
                    && (shownLayout != current || shownBuffers != surfaceBuffers))) {
                surfaceShownSince = 0;
                return;
            }
            // A buffer is on screen a few frames after it was drawn.
            if (surfaceShownSince == 0) surfaceShownSince = now;
            final long shown = now - surfaceShownSince;
            if (shown < SURFACE_SETTLE_MS) {
                unveilScheduled = true;
                mainHandler.postDelayed(unveilRunnable, SURFACE_SETTLE_MS - shown);
                return;
            }
            veiled = false;
            invalidateWindowLight();
        } catch (Exception ex) {
            Logger.printException(() -> "unveilWhenRested failure", ex);
        }
    }

    /**
     * Notes where the window, as it is now, shows the light, and puts the surface back in view
     * to be drawn for that. The surface is as large as the window, so one buffer holds all
     * the light, and a new light is one draw. Main thread.
     */
    private static void placeSurface() {
        View root = rootRef.get();
        View video = videoRef.get();
        ViewGroup player = playerRef.get();
        Layout current = layout;
        int[] geometry = lastGeometry;
        if (root == null || video == null || player == null || current == null || geometry == null) return;
        final int left = geometry[0];
        final int top = geometry[1];
        final int right = geometry[2];
        final int bottom = geometry[3];
        int[] videoBounds = current.video();

        // The surface takes the window background away wherever the page is see-through, so
        // every part of the window around the video is a region, however thin. A video that
        // fills the window has none.
        List<Region> regions = new ArrayList<>(9);
        // The page around the player.
        if (current.hasLight()) {
            addRegion(regions, 0, 0, root.getWidth(), top, true, false);
            addRegion(regions, 0, top, left, bottom, true, false);
            addRegion(regions, right, top, root.getWidth(), bottom, true, false);
            addRegion(regions, 0, bottom, root.getWidth(), root.getHeight(), true, false);
        }

        // The part of the player the video does not cover. A panel of the player has text, so
        // the light under it is the light of a page.
        int[] panel = isPlayerPanelOverVideo(current) ? null : current.panel();
        final int playerLeft = panel != null && panel[2] <= videoBounds[0] ? Math.max(left, panel[2]) : left;
        final int playerRight = panel != null && panel[0] >= videoBounds[2] ? Math.min(right, panel[0]) : right;
        if (current.hasLight() && player instanceof FrameLayout) {
            addRegion(regions, playerLeft, top, playerRight, videoBounds[1], false, true);
            addRegion(regions, playerLeft, videoBounds[1], videoBounds[0], videoBounds[3], false, true);
            addRegion(regions, videoBounds[2], videoBounds[1], playerRight, videoBounds[3], false, true);
            addRegion(regions, playerLeft, videoBounds[3], playerRight, bottom, false, true);
            if (panel != null) {
                regions.add(new Region(Math.max(left, panel[0]), top, Math.min(right, panel[2]), bottom, true, true));
            }
        }

        LightSurface surface = lightSurface;
        // A window of another size, as after a rotation, gets a new surface: a surface that
        // changed its size kept showing only the part that its old size covers.
        if (surface != null && (surface.getLayoutParams().width != root.getWidth()
                || surface.getLayoutParams().height != root.getHeight())) {
            removeSurface();
            surface = null;
        }
        // Without regions the surface stays out of view: an empty one would still be a layer over the video.
        if (!regions.isEmpty()) {
            if (surface != null) {
                surface.setTranslationX(0f);
            } else {
                surface = new LightSurface(root.getContext(), AmbientLightController::requestFrame, worker.get());
                ((ViewGroup) root).addView(surface, 0, new FrameLayout.LayoutParams(root.getWidth(), root.getHeight()));
                lightSurface = surface;
            }
        }
        surfacePlaced = true;
        // A new layout, so that the light is drawn on the surface also when the picture is still.
        layout = new Layout(videoBounds, current.player(), current.panel(), current.windowWidth(),
                current.windowHeight(), current.gridHeight(), regions, current.hasLight());
        settled = false;
        scheduleTick();
    }

    private static void videoInWindow(View video) {
        video.getLocationInWindow(layoutVideoLocation);
        // Zooming the video scales a parent of the surface, and the surface keeps its size.
        float scaleX = 1f;
        float scaleY = 1f;
        Object view = video;
        while (view instanceof View scaled) {
            scaleX *= scaled.getScaleX();
            scaleY *= scaled.getScaleY();
            view = scaled.getParent();
        }
        layoutVideoBounds[0] = layoutVideoLocation[0];
        layoutVideoBounds[1] = layoutVideoLocation[1];
        layoutVideoBounds[2] = layoutVideoLocation[0] + Math.round(video.getWidth() * scaleX);
        layoutVideoBounds[3] = layoutVideoLocation[1] + Math.round(video.getHeight() * scaleY);
    }

    private static void addRegion(List<Region> regions, int left, int top, int right, int bottom,
                                  boolean onPage, boolean inPlayer) {
        if (right > left && bottom > top) regions.add(new Region(left, top, right, bottom, onPage, inPlayer));
    }

    private static void requestFrame() {
        redraw = true;
        // Only the main thread writes the count.
        final int buffers = surfaceBuffers;
        surfaceBuffers = buffers + 1;
        captureSoon();
    }

    private static void captureSoon() {
        settled = false;
        // The next capture is half a second away while the picture is still.
        if (stillCaptures.get() >= STILL_CAPTURES_BEFORE_SLOWDOWN) {
            stillCaptures.set(0);
            tickNow();
        } else {
            scheduleTick();
        }
    }

    private static void tickNow() {
        mainHandler.removeCallbacks(tickRunnable);
        tickScheduled = false;
        scheduleTick();
    }

    private static void scheduleUpdate() {
        mainHandler.removeCallbacks(updateRunnable);
        mainHandler.postDelayed(updateRunnable, RETRY_DELAY_MS);
    }

    private static void scheduleTick() {
        if (active && !tickScheduled) {
            tickScheduled = true;
            mainHandler.post(tickRunnable);
        }
    }

    private static void tick() {
        tickScheduled = false;
        if (!active) return;

        try {
            View video = videoRef.get();
            Layout current = layout;
            // Changes of the layout schedule a tick again.
            if (video == null || video.getWindowVisibility() != View.VISIBLE
                    || current == null || !current.hasLight()) return;

            final boolean playing = SystemClock.uptimeMillis() - lastVideoTimeChange < PLAYING_TIMEOUT_MS;
            if (!playing && settled) return;

            final int failures = captureFailures.get();
            final boolean failing = failures >= CAPTURE_FAILURES_BEFORE_BACKOFF;
            final boolean surfaceInvalid = video instanceof SurfaceView surfaceView
                    && !surfaceView.getHolder().getSurface().isValid();
            // The surface that is read is not shown or went invalid, so the video can be on another surface by now.
            if (video.getAlpha() == 0 || (surfaceInvalid && failures >= 2)
                    || (failing && failures % CAPTURE_FAILURES_BEFORE_BACKOFF == 0)) {
                findVideoAgain();
            }
            if (failing && !playing) return;

            final long interval = failing ? FAILED_CAPTURE_INTERVAL_MS
                    : stillCaptures.get() >= STILL_CAPTURES_BEFORE_SLOWDOWN ? STILL_CAPTURE_INTERVAL_MS
                    : saving().captureInterval;
            if (!captureInFlight.get()) capture(video, current);

            tickScheduled = true;
            mainHandler.postDelayed(tickRunnable, interval);
        } catch (Exception ex) {
            Logger.printException(() -> "tick failure", ex);
        }
    }

    /**
     * Runs the action on the worker thread, or not at all if nothing was captured or drawn yet.
     */
    private static void postIfStarted(Runnable action) {
        Handler handler = worker.getIfStarted();
        if (handler != null) handler.post(action);
    }

    private static void capture(View video, Layout current) {
        if (video.getWidth() <= 0 || video.getHeight() <= 0) {
            captureFailures.incrementAndGet();
            return;
        }

        Bitmap bitmap = readback;
        // Created when the light starts, before the first tick.
        if (bitmap == null || !captureInFlight.compareAndSet(false, true)) return;
        captureOfCut = false;
        if (video instanceof SurfaceView) {
            // Before Android 14 the request blocks until the copy is finished.
            worker.get().post(() -> copySurface((SurfaceView) video, bitmap, current));
        } else {
            ((TextureView) video).getBitmap(bitmap);
            worker.get().post(() -> {
                process(bitmap, current);
                onCaptureEnded();
            });
        }
    }

    /**
     * Battery saving. Thread of the player. A frame that is likely a scene cut was released to the screen:
     * its picture is captured now, in place of up to a capture interval later.
     */
    private static void captureCut(long shownAt, int size, boolean again) {
        View video = videoRef.get();
        Layout current = layout;
        Bitmap bitmap = readback;
        Handler handler = worker.getIfStarted();
        if (!(video instanceof SurfaceView surface) || current == null || !current.hasLight() || bitmap == null
                || handler == null || captureFailures.get() >= CAPTURE_FAILURES_BEFORE_BACKOFF) return;
        if (!captureInFlight.compareAndSet(false, true)) {
            pendingCutSize = size;
            pendingCut.set(shownAt);
            if (!again && !captureInFlight.get()) {
                final long pending = pendingCut.getAndSet(0);
                if (pending != 0) captureCut(pending, pendingCutSize, true);
            }
            return;
        }
        captureOfCut = true;
        captureShownAt = shownAt;
        captureCodedSize = size;
        handler.postDelayed(() -> copySurface(surface, bitmap, current), CUT_CAPTURE_DELAY_MS);
    }

    /**
     * Worker thread.
     */
    private static void onCaptureEnded() {
        captureInFlight.set(false);
        final long shownAt = pendingCut.getAndSet(0);
        if (shownAt != 0) captureCut(shownAt, pendingCutSize, false);
    }

    /**
     * Main thread. A capture for a scene cut has found a new picture, and stands for the next capture of the timer.
     */
    private static void tickAfterCut() {
        if (!active) return;
        mainHandler.removeCallbacks(tickRunnable);
        tickScheduled = true;
        mainHandler.postDelayed(tickRunnable, saving().captureInterval);
    }

    /**
     * Any thread. A new light comes in by steps only where the surface can mix two lights,
     * and not while the window draws the light.
     */
    private static BatterySaving saving() {
        LightSurface surface = lightSurface;
        return surface != null && surface.mixesLights() && !veiled ? BATTERY_SAVING : BatterySaving.OFF;
    }

    /**
     * Worker thread.
     */
    private static void copySurface(SurfaceView video, Bitmap bitmap, Layout current) {
        try {
            if (!video.getHolder().getSurface().isValid()) {
                onCaptureFailed();
                return;
            }
            VideoSurfaces.requestCopy(video.getHolder().getSurface(), bitmap, result -> {
                if (result == PixelCopy.SUCCESS) {
                    // The next capture is a second away after failed ones, as while a video loads.
                    if (captureFailures.getAndSet(0) >= CAPTURE_FAILURES_BEFORE_BACKOFF) {
                        mainHandler.post(AmbientLightController::tickNow);
                    }
                    process(bitmap, current);
                } else {
                    captureFailures.incrementAndGet();
                }
                onCaptureEnded();
            }, worker.get());
        } catch (IllegalArgumentException ex) {
            Logger.printDebug(() -> "Video surface went away during the capture");
            onCaptureFailed();
        }
    }

    private static void onCaptureFailed() {
        captureFailures.incrementAndGet();
        pendingCut.set(0);
        captureInFlight.set(false);
    }

    /**
     * Injection point. Thread of the player. A coded frame goes into a codec. For video decoders,
     * each codec keeps its own PTS-ordered queue so multiple simultaneous decoders and AVC/HEVC
     * B-frame reordering stay aligned with released output frames.
     */
    public static void onCodecInput(MediaCodec codec, int index, int offset, int size, long presentationTimeUs,
                                    int flags) {
        try {
            if (BATTERY_SAVING == BatterySaving.OFF || size <= 0
                    || (flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                return;
            }
            CodecState state;
            synchronized (codedLock) {
                state = videoCodecs.get(codec);
                if (state == null && otherCodecs.contains(codec)) return;
            }
            if (state == null) {
                String mime = null;
                try {
                    if (!codec.getCodecInfo().isEncoder()) mime = codec.getInputFormat().getString(MediaFormat.KEY_MIME);
                } catch (RuntimeException ex) {
                    Logger.printDebug(() -> "Codec does not report its input format", ex);
                }
                synchronized (codedLock) {
                    if (mime == null || !mime.startsWith("video/")) {
                        otherCodecs.add(codec);
                        return;
                    }
                    state = videoCodecs.get(codec);
                    if (state == null) {
                        state = new CodecState(CodedFrame.canRead(mime) ? mime : null);
                        videoCodecs.put(codec, state);
                    }
                }
                stillKeySize = 0;
            }

            int kind = CodedFrame.UNKNOWN;
            String mime = state.readMime;
            if (mime != null) {
                if (size < MIN_PICTURE_BYTES) {
                    kind = CodedFrame.OTHER;
                } else {
                    try {
                        ByteBuffer data = codec.getInputBuffer(index);
                        if (data != null) kind = CodedFrame.kind(mime, data, offset, size);
                    } catch (RuntimeException ex) {
                        // Frames of this codec are then told apart by their size.
                        Logger.printDebug(() -> "Codec input buffer cannot be read", ex);
                        state.readMime = null;
                    }
                }
            }
            synchronized (codedLock) {
                final boolean isCut = kind == CodedFrame.UNKNOWN
                        ? state.inputPeak > 0f && size >= MIN_PICTURE_BYTES && size > state.inputPeak * LARGE_FRAME_RATIO
                        : kind == CodedFrame.KEY;
                state.queue.enqueue(presentationTimeUs, isCut, size);
                state.inputPeak = Math.max(size, state.inputPeak * INPUT_PEAK_DECAY);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCodecInput failure", ex);
        }
    }

    /**
     * Injection point. Thread of the player. A video frame is released to the screen at {@code releaseTime}.
     */
    public static void onVideoFrameReleased(MediaCodec codec, int index, long releaseTime) {
        try {
            if (BATTERY_SAVING == BatterySaving.OFF) return;
            final boolean cut;
            final int size;
            synchronized (codedLock) {
                CodecState state = videoCodecs.get(codec);
                if (state == null || !state.queue.dequeue()) return;
                cut = state.queue.lastCut;
                size = state.queue.lastSize;
            }
            if (!cut || saving() == BatterySaving.OFF) return;
            if (CodedFrameQueue.isRepeatedStillKey(size, stillKeySize)) return;
            captureCut(releaseTime, size, false);
        } catch (Exception ex) {
            Logger.printException(() -> "onVideoFrameReleased failure", ex);
        }
    }

    /**
     * Injection point. Thread of the player. A frame released without a timestamp (dropped/skipped).
     */
    public static void onOutputBufferReleased(MediaCodec codec, int index, boolean render) {
        try {
            if (BATTERY_SAVING == BatterySaving.OFF) return;
            synchronized (codedLock) {
                CodecState state = videoCodecs.get(codec);
                if (state != null) state.queue.dequeue();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onOutputBufferReleased failure", ex);
        }
    }

    /**
     * Injection point. Thread of the player. A codec flushes its buffered frames, as after a seek.
     */
    public static void onCodecFlushed(MediaCodec codec) {
        try {
            if (BATTERY_SAVING == BatterySaving.OFF) return;
            synchronized (codedLock) {
                CodecState state = videoCodecs.get(codec);
                if (state != null) state.queue.clear();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onCodecFlushed failure", ex);
        }
    }

    /**
     * YouTube can replace the video surface while the old one stays attached.
     */
    private static void findVideoAgain() {
        ViewGroup overlay = overlayRef.get();
        if (overlay != null && overlay.isAttachedToWindow() && findPlayer(overlay)) updateLayout();
    }

    /**
     * Worker thread.
     */
    private static void process(Bitmap bitmap, Layout current) {
        try {
            bitmap.getPixels(readbackPixels, 0, READBACK_WIDTH, 0, 0, READBACK_WIDTH, READBACK_HEIGHT);
            updateBars();
            AmbientLightMath.downsample(readbackPixels, READBACK_WIDTH, readbackBounds,
                    pictureColors, PICTURE_WIDTH, PICTURE_HEIGHT);

            // A device cannot convert a converted capture again, so two such steps in a row are
            // the video getting brighter.
            final boolean captureConverted = hasLastPicture && AmbientLightMath.isConverted(lastCapture, pictureColors);
            brighterCaptures = captureConverted ? brighterCaptures + 1 : 0;
            // The last picture is the last capture unless that capture was converted.
            final boolean converted = hasLastPicture && brighterCaptures < 2
                    && convertedCaptures < MAX_CONVERTED_CAPTURES
                    && (convertedCaptures == 0 ? captureConverted : AmbientLightMath.isConverted(lastPicture, pictureColors));
            System.arraycopy(pictureColors, 0, lastCapture, 0, lastCapture.length);
            if (converted) {
                convertedCaptures++;
                AmbientLightMath.undoConversion(pictureColors);
            } else {
                convertedCaptures = 0;
            }
            // Many videos start with a black picture, which is on the surface under the thumbnail
            // before the video plays, and with a fade from it. Its light would turn a white page
            // dark for a moment before the video is seen. So the first light of a video waits
            // for a picture that is not black and that is close to the picture before it.
            if (!pageCleared) {
                steadyPictures = AmbientLightMath.isBlack(pictureColors) ? 0
                        : hasLastPicture && steadyPictures > 0 && AmbientLightMath.difference(
                        lastPicture, pictureColors) < SCENE_CUT_DIFFERENCE ? steadyPictures + 1 : 1;
            }
            final boolean ready = steadyPictures >= 2 || lastVideoTime >= VIDEO_START_MS;
            hasLastPicture = true;
            System.arraycopy(pictureColors, 0, lastPicture, 0, lastPicture.length);

            final int difference = AmbientLightMath.difference(near, pictureColors);
            final boolean unchanged = difference <= UNCHANGED_DIFFERENCE;
            final boolean ofCut = captureOfCut;
            snapLight = ofCut || difference >= SCENE_CUT_DIFFERENCE;
            if (ofCut) {
                if (unchanged) {
                    stillKeySize = captureCodedSize;
                } else {
                    mainHandler.post(AmbientLightController::tickAfterCut);
                }
            }
            if (!unchanged) stillKeySize = 0;
            final boolean emptySurface = redraw;
            redraw = false;
            final float blur = SeekBarPreference.clampToRange(Settings.ENHANCED_AMBIENT_MODE_BLUR) / 100f;
            if (unchanged && current == drawnLayout && blur == madeBlur) {
                stillCaptures.incrementAndGet();
                // A panel that opens or closes over a picture that stays the same changes the cover.
                final boolean coverMoved = SeeThroughPage.hasPanel() == coverPanel
                        || light.length != LIGHT_COLUMNS * current.gridHeight() * LIGHT_CHANNELS
                        ? stepCover() : chooseCover(current, LIGHT_COLUMNS, current.gridHeight());
                if (!coverMoved && !emptySurface) {
                    settled = true;
                } else if (!present(current)) {
                    redraw = true;
                    return;
                }
                if (ready) onLightShown();
                return;
            }
            settled = false;
            stillCaptures.set(0);
            final long now = SystemClock.uptimeMillis();
            final float smoothing = SeekBarPreference.clampToRange(Settings.ENHANCED_AMBIENT_MODE_SMOOTHING) / 10f;
            final float keep;
            if (resetSmoothing) {
                keep = 0f;
            } else if (smoothing > 0f) {
                // The user wants a light that takes its time. The light of a scene cut comes in over that time too.
                keep = AmbientLightMath.keptShare(now - lastBlend, smoothing);
            } else {
                // A light that comes in by steps is smooth without blending the previous picture.
                keep = difference >= SCENE_CUT_DIFFERENCE || saving() != BatterySaving.OFF ? 0f : SMOOTHING_KEEP / 256f;
            }
            lastBlend = now;
            AmbientLightMath.blend(nearExact, pictureColors, keep, near);
            resetSmoothing = false;
            madeBlur = blur;
            AmbientLightMath.downsample(near, PICTURE_WIDTH, FULL_PICTURE, far, FAR_WIDTH, FAR_HEIGHT);

            AmbientLightMath.toLinear(near, nearLinear);
            AmbientLightMath.toLinear(far, farLinear);
            final int width = LIGHT_COLUMNS;
            final int height = current.gridHeight();
            final int length = width * height * LIGHT_CHANNELS;
            if (light.length != length) {
                light = new float[length];
                lightSoft = new float[length];
                lightScratch = new float[length];
            }
            AmbientLightMath.render(nearLinear, PICTURE_WIDTH, PICTURE_HEIGHT, farLinear, FAR_WIDTH, FAR_HEIGHT,
                    current.video(), current.windowWidth(), current.windowHeight(), blur, light, width, height);
            AmbientLightMath.toLinear(pageColor, pageLinear);
            final float toGridX = width / (float) current.windowWidth();
            final float toGridY = height / (float) current.windowHeight();
            int visibleLeft = current.video()[0];
            int visibleRight = current.video()[2];
            int[] panel = current.panel();
            if (panel != null) {
                if (isPanelAtEnd(panel, current.player())) {
                    visibleRight = Math.max(visibleLeft, Math.min(visibleRight, panel[0]));
                } else {
                    visibleLeft = Math.min(visibleRight, Math.max(visibleLeft, panel[2]));
                }
            }
            float[] gridVideo = gridVideoScratch;
            gridVideo[0] = visibleLeft * toGridX;
            gridVideo[1] = current.video()[1] * toGridY;
            gridVideo[2] = visibleRight * toGridX;
            gridVideo[3] = current.video()[3] * toGridY;
            AmbientLightMath.soften(light, lightSoft, lightScratch, width, height, gridVideo, pageLinear, blur);
            final boolean coverMoved = chooseCover(current, width, height);

            final int halfLength = width * height * BITMAP_CHANNELS;
            if (halfFloats.length != halfLength) {
                newHalfFloats = new short[halfLength];
                halfFloats = new short[halfLength];
                AmbientLightMath.fillAlpha(newHalfFloats);
                AmbientLightMath.fillAlpha(halfFloats);
                bitmapLightVersion = -1;
            }
            final float change = AmbientLightMath.encodeToHalfFloats(light, newHalfFloats, halfFloats,
                    width, height, gridVideo);
            final boolean visible = current != drawnLayout || change >= MIN_VISIBLE_CHANGE;
            if (!visible && !coverMoved && !emptySurface) {
                if (ready) onLightShown();
                return;
            }

            if (visible) {
                short[] shown = newHalfFloats;
                newHalfFloats = halfFloats;
                halfFloats = shown;
                lightVersion++;
                // Only copy into a Bitmap / create a BitmapShader when the window or Canvas actually needs it.
                LightSurface surface = lightSurface;
                if (veiled || surface == null || !surface.usesGl()) {
                    materializeLightBitmap(height);
                }
            }
            litLayout = current;
            if (present(current)) {
                drawnLayout = current;
                if (ready) onLightShown();
            } else {
                redraw = true;
            }
        } catch (Exception ex) {
            Logger.printException(() -> "process failure", ex);
        }
    }

    /**
     * Worker thread. Copies {@link #halfFloats} into the double-buffered RGBA_F16 Bitmap and updates
     * {@link #lightPaint} / {@link #newestLightBitmap} lazily (only when veiled or Canvas fallback).
     */
    private static void materializeLightBitmap(int height) {
        final int width = LIGHT_COLUMNS;
        if (halfFloats.length != width * height * BITMAP_CHANNELS) return;
        // The window can still be drawing the last bitmap.
        final int index = nextLightBitmap;
        nextLightBitmap = 1 - index;
        Bitmap bitmap = lightBitmaps[index];
        if (bitmap == null || bitmap.getHeight() != height) {
            bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGBA_F16);
            lightBitmaps[index] = bitmap;
        }
        bitmap.copyPixelsFromBuffer(ShortBuffer.wrap(halfFloats));
        // A shader keeps the pixels the bitmap had when the shader was created.
        lightPaint.setShader(new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        newestLightBitmap = bitmap;
        newestLightBitmapVersion = lightVersion;
        bitmapLightVersion = lightVersion;
    }

    /**
     * Worker thread. Ensures {@link #lightPaint} and {@link #newestLightBitmap} hold the latest light.
     */
    private static void ensureLightBitmap(int height) {
        Bitmap bitmap = newestLightBitmap;
        if (bitmapLightVersion == lightVersion && bitmap != null
                && bitmap.getHeight() == height && lightPaint.getShader() != null) {
            return;
        }
        materializeLightBitmap(height);
    }

    /**
     * Worker thread. Called on transition to veiled so the window gets an up-to-date light bitmap.
     */
    private static void syncWindowBitmap() {
        try {
            if (!veiled || lightVersion == 0) return;
            Layout current = litLayout != null ? litLayout : layout;
            if (current == null) return;
            ensureLightBitmap(current.gridHeight());
            mainHandler.post(windowLightRunnable);
        } catch (Exception ex) {
            Logger.printException(() -> "syncWindowBitmap failure", ex);
        }
    }

    /**
     * Main thread. Gets the light that the surface shows now for {@link #drawSurfaceLight(Canvas)}.
     *
     * @param onChanged Called on the main thread if it is not the light that was drawn there before.
     */
    public static void copySurfaceLight(Runnable onChanged) {
        if (!active || veiled) return;
        final int version = newestLightBitmapVersion;
        worker.get().post(() -> {
            try {
                Layout current = litLayout;
                if (current == null || lightVersion == 0) return;
                ensureLightBitmap(current.gridHeight());
                if (newestLightBitmapVersion != version) mainHandler.post(onChanged);
            } catch (Exception ex) {
                Logger.printException(() -> "copySurfaceLight failure", ex);
            }
        });
    }

    /**
     * Main thread. Draws the light of the surface under the window, for a copy of the window. Draws nothing while the
     * window shows the light, as the copy then has it.
     *
     * @param canvas A canvas that starts where the window starts, filled with the page color.
     */
    public static void drawSurfaceLight(Canvas canvas) {
        View root = rootRef.get();
        Bitmap bitmap = newestLightBitmap;
        if (!active || veiled || !pageCleared || root == null || bitmap == null
                || bitmap.getHeight() != gridHeight(root)) {
            return;
        }
        final float shown = shownStrength() / (float) FULL_STRENGTH;
        copiedLightPaint.setAlpha(Math.round(255 * shown * (1 - shownCover(shown))));
        copiedLightBounds.set(0, 0, root.getWidth(), root.getHeight());
        canvas.drawBitmap(bitmap, null, copiedLightBounds, copiedLightPaint);
    }

    /**
     * Main thread. Gives the window the newest light.
     */
    private static void showNewestLight() {
        if (!active) return;
        final int version = newestLightBitmapVersion;
        Bitmap bitmap = newestLightBitmap;
        if (bitmap != null && (bitmap != windowShaderBitmap || version != windowShaderVersion)) {
            // The shader goes on with the colors of its edge, also outside the window.
            windowShader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            for (Paint paint : windowPaints) paint.setShader(windowShader);
            windowGridHeight = bitmap.getHeight();
            windowShaderBitmap = bitmap;
            windowShaderVersion = version;
        }
        invalidateWindowLight();
    }

    /**
     * Main thread. The light that the window draws has changed, or the window starts or stops drawing it.
     */
    static void invalidateWindowLight() {
        SeeThroughPage.invalidateLight();
        LightView windowLight = windowLightRef.get();
        if (windowLight != null) windowLight.invalidate();
        LightView playerLight = playerLightRef.get();
        if (playerLight != null) playerLight.invalidate();
    }

    /**
     * @return If the player is on its way to the miniplayer, or back from there.
     */
    static boolean isSlidingToMiniplayer() {
        return PlayerType.getCurrent() == PlayerType.WATCH_WHILE_SLIDING_MINIMIZED_MAXIMIZED;
    }

    /**
     * Main thread. While the window shows the light, draws the light of the window on a view of
     * the window, in the frame the view is drawn in.
     *
     * @param alpha How much of the view the light covers, from 0 to 1. The rest shows what is under the view.
     * @param covered The part of the window that is drawn again over this view, or null.
     * @param hidesVideo If the view hides the video, as a panel dragged up over the player does,
     *                   so the light is drawn where the video is too.
     * @param replaces If the light replaces what the window holds there, in place of going over it.
     *                 Nothing is drawn under the view that lies under everything else, and a
     *                 buffer of the window holds anything there until it is drawn.
     * @return False if the surface shows the light, and nothing was drawn.
     */
    static boolean drawWindowLight(Canvas canvas, View view, boolean onPage, float alpha, @Nullable Rect covered,
                                   boolean hidesVideo, boolean replaces) {
        if (!veiled) return false;
        // Not before the first light of this video.
        if (!pageCleared || (alpha <= 0f && !replaces)) return true;

        View root = rootRef.get();
        BitmapShader shader = windowShader;
        final int gridHeight = windowGridHeight;
        // The light of a window of another shape, as right after a rotation, cannot be shown.
        final boolean lit = root != null && shader != null && gridHeight != 0 && gridHeight == gridHeight(root);
        // A dimmed light shows what is under it. The bars of the player are not white on a light page.
        final int under = onPage || ColorLuma.of(pageColor) < 128 ? pageColor : Color.BLACK;
        // The surface gets the color, then the light at its strength, then the cover of the page.
        // That comes to the color with this much of the light over it.
        final float shown = shownStrength() / (float) FULL_STRENGTH;
        final int share = !lit ? 0 : Math.round(255 * (onPage ? shown * (1f - shownCover(shown)) : shown));

        view.getLocationInWindow(drawLocation);
        Paint paint = windowColorPaint;
        if (share == 0) {
            paint.setColor(under);
        } else {
            // Every pixel that is filled twice costs time while the player moves, so the color
            // and the light go on in one fill: the filter turns the light into the two mixed.
            final int index = onPage ? 0 : 1;
            final int rest = 255 - share;
            final int mul = share << 16 | share << 8 | share;
            final int add = Color.red(under) * rest / 255 << 16 | Color.green(under) * rest / 255 << 8
                    | Color.blue(under) * rest / 255;
            paint = windowPaints[index];
            if (mul != windowFilterMul[index] || add != windowFilterAdd[index]) {
                windowFilterMul[index] = mul;
                windowFilterAdd[index] = add;
                paint.setColorFilter(share == 255 ? null : new LightingColorFilter(mul, add));
            }
            windowShaderMatrix.setScale(root.getWidth() / (float) LIGHT_COLUMNS, root.getHeight() / (float) gridHeight);
            windowShaderMatrix.postTranslate(-drawLocation[0], -drawLocation[1]);
            shader.setLocalMatrix(windowShaderMatrix);
        }
        paint.setAlpha(Math.round(255 * alpha));
        paint.setXfermode(replaces ? REPLACING : null);

        // Not where the video is, and not where the light is drawn again over this view: the
        // player draws its own light around the video. A view that hides the video shows the light there too.
        int holes = 0;
        Layout current = layout;
        LightView playerLight = playerLightRef.get();
        if (!hidesVideo && onPage && playerLight != null && SeeThroughPage.isDrawnPlain(playerLight, null)
                && playerLight.getGlobalVisibleRect(windowHoleBounds)) {
            holes = addWindowHole(holes, windowHoleBounds.left, windowHoleBounds.top, windowHoleBounds.right,
                    windowHoleBounds.bottom, view);
        } else if (!hidesVideo && current != null) {
            int[] video = current.video();
            holes = addWindowHole(holes, video[0], video[1], video[2], video[3], view);
        }
        if (covered != null) {
            holes = addWindowHole(holes, covered.left, covered.top, covered.right, covered.bottom, view);
        }
        int edges = 0;
        windowBands[edges++] = 0;
        windowBands[edges++] = view.getHeight();
        for (int i = 0; i < holes; i++) {
            windowBands[edges++] = windowHoles[i * 4 + 1];
            windowBands[edges++] = windowHoles[i * 4 + 3];
        }
        Arrays.sort(windowBands, 0, edges);
        // In the band between two edges a hole reaches from the top to the bottom, or it is not there.
        for (int band = 0; band + 1 < edges; band++) {
            final int top = windowBands[band];
            final int bottom = windowBands[band + 1];
            if (bottom <= top) continue;
            int left = 0;
            while (true) {
                int next = -1;
                for (int i = 0; i < holes; i++) {
                    if (windowHoles[i * 4 + 1] <= top && windowHoles[i * 4 + 3] >= bottom && windowHoles[i * 4 + 2] > left
                            && (next < 0 || windowHoles[i * 4] < windowHoles[next * 4])) {
                        next = i;
                    }
                }
                if (next < 0) break;
                if (windowHoles[next * 4] > left) canvas.drawRect(left, top, windowHoles[next * 4], bottom, paint);
                left = windowHoles[next * 4 + 2];
            }
            if (left < view.getWidth()) canvas.drawRect(left, top, view.getWidth(), bottom, paint);
        }
        return true;
    }

    /**
     * Notes a rectangle of the window that a view does not fill, in the coordinates of the view.
     * {@link #drawLocation} holds the place of the view.
     *
     * @return The number of rectangles noted.
     */
    private static int addWindowHole(int count, int left, int top, int right, int bottom, View view) {
        left = Math.max(0, left - drawLocation[0]);
        top = Math.max(0, top - drawLocation[1]);
        right = Math.min(view.getWidth(), right - drawLocation[0]);
        bottom = Math.min(view.getHeight(), bottom - drawLocation[1]);
        if (right <= left || bottom <= top) return count;
        windowHoles[count * 4] = left;
        windowHoles[count * 4 + 1] = top;
        windowHoles[count * 4 + 2] = right;
        windowHoles[count * 4 + 3] = bottom;
        return count + 1;
    }

    /**
     * Main thread. The window is not see-through in the player by itself, so the view of the
     * player clears it where the surface shows the light of the player.
     */
    static void clearPlayerLight(Canvas canvas, View view) {
        Layout current = layout;
        if (current == null) return;
        view.getLocationInWindow(drawLocation);
        for (Region region : current.regions()) {
            if (region.inPlayer()) {
                canvas.drawRect(region.left() - drawLocation[0], region.top() - drawLocation[1],
                        region.right() - drawLocation[0], region.bottom() - drawLocation[1], clearPaint);
            }
        }
    }

    /**
     * Worker thread. Shows the current light at the current strength.
     *
     * @return False if the surface has no buffer yet.
     */
    private static boolean present(Layout current) {
        if (veiled) mainHandler.post(windowLightRunnable);
        LightSurface surface = lightSurface;
        // Not the light of a layout that is gone: the surface is back in view for the next one.
        if (current.regions().isEmpty() || surface == null || current != layout) return true;
        final int buffers = surfaceBuffers;
        final int shown = shownStrength();
        lightPaint.setAlpha(Math.min(255, shown * 255 / FULL_STRENGTH));
        final float scaleX = current.windowWidth() / (float) LIGHT_COLUMNS;
        final float scaleY = current.windowHeight() / (float) current.gridHeight();
        final int coverAlpha = Math.round(255 * shownCover(shown / (float) FULL_STRENGTH));
        final int coverColor = coverAlpha << 24 | (pageColor & 0xFFFFFF);
        // A dimmed light shows what is under it. The bars of the player are not white on a light page.
        final int barColor = ColorLuma.of(pageColor) < 128 ? pageColor : Color.BLACK;
        BatterySaving saving = saving();
        final int version = lightVersion;
        final boolean newLight = version != steppedVersion;
        final boolean inSteps = saving.steps > 1 && !veiled && current == steppedLayout && !snapLight;
        long shownAt = 0;
        if (newLight && captureOfCut && !veiled && captureShownAt - System.nanoTime() < MAX_RELEASE_AHEAD_NS) {
            shownAt = captureShownAt;
        }
        final boolean drawn = surface.draw(lightPaint, halfFloats, version, current.regions(), scaleX, scaleY,
                LIGHT_COLUMNS, current.gridHeight(), pageColor, barColor, coverColor,
                inSteps ? 1f / saving.steps : 1f, shownAt, () -> ensureLightBitmap(current.gridHeight()));
        if (drawn) {
            steppedLayout = current;
            steppedVersion = version;
            if (newLight && inSteps) scheduleSteps(surface, saving);
        }
        if (drawn && veiled) {
            shownBuffers = buffers;
            shownLayout = current;
            mainHandler.post(unveilRunnable);
        }
        return drawn;
    }

    /**
     * Worker thread. Schedules interpolated GPU frames between sparse captures.
     */
    private static void scheduleSteps(LightSurface surface, BatterySaving saving) {
        final int run = ++stepRun;
        for (int step = 2; step <= saving.steps; step++) {
            final float share = step / (float) saving.steps;
            worker.get().postDelayed(() -> {
                if (run == stepRun) surface.step(share);
            }, (step - 1) * saving.captureInterval / saving.steps);
        }
    }

    /**
     * @return The strength set by the user, which the light has at rest.
     */
    private static int restStrength() {
        return FULL_STRENGTH * SeekBarPreference.clampToRange(Settings.ENHANCED_AMBIENT_MODE_STRENGTH) / 100;
    }

    /**
     * @return The strength the light is shown with: the strength set by the user at rest, faded by
     *         both scroll dimming and the smooth entry fade-in on video start.
     */
    private static int shownStrength() {
        return AmbientLightPolicy.computeShownStrength(restStrength(), strength, entryAlpha);
    }

    /**
     * @param shown The share of the light that is shown, from 0 to 1.
     * @return How much of the page color covers the light so that the text stays readable, from
     *         0 to 1: what the light needs at the strength set by the user, fading with the light
     *         and with the content of the page. Without the content, as in fullscreen, there is
     *         no text to keep readable, and a cover would show as a darker frame around a
     *         fullscreen player that is pulled down. A panel of the player has its text without
     *         the content of the page.
     */
    private static float shownCover(float shown) {
        final float rest = restStrength() / (float) FULL_STRENGTH;
        if (rest <= 0f) return 0f;
        final float text = SeeThroughPage.hasPlayerPanel() ? 1f : SeeThroughPage.contentAlpha();
        return text * AmbientLightMath.coverAtStrength(cover, rest) * shown / rest;
    }

    /**
     * Worker thread. Chooses the cover for the light of this capture.
     *
     * @return If the cover changed.
     */
    private static boolean chooseCover(Layout current, int width, int height) {
        // A panel over the page, such as the comments, is there to be read.
        coverPanel = SeeThroughPage.hasPanel();
        int[] panel = current.panel();
        final boolean darkPage = ColorLuma.of(pageColor) < 128;
        if (!Settings.ENHANCED_AMBIENT_MODE_READABLE_TEXT.get() && !coverPanel) {
            wantedCover = 0f;
        } else if (panel != null) {
            // The text is in the panel, which lies next to the video over the height of the
            // window. What the panel leaves free counts as the player.
            final int panelLeft = panel[0] * width / current.windowWidth();
            final int panelRight = (panel[2] * width + current.windowWidth() - 1) / current.windowWidth();
            final boolean atEnd = isPanelAtEnd(panel, current.player());
            wantedCover = AmbientLightMath.readabilityCover(light, width, height, height, 0,
                    atEnd ? 0 : panelRight, atEnd ? panelLeft : width, darkPage);
        } else if (SeeThroughPage.contentAlpha() == 0f) {
            // Without the content of the page there is nothing below the video to choose the cover
            // for. The cover of before stays, and is chosen again when the content is back.
            return false;
        } else {
            int[] player = current.player();
            wantedCover = AmbientLightMath.readabilityCover(light, width, height,
                    current.video()[3] * height / current.windowHeight(), player[1] * height / current.windowHeight(),
                    player[0] * width / current.windowWidth(), player[2] * width / current.windowWidth(), darkPage);
        }
        // The cover follows the light of a video that stays in its place with a delay, so that
        // scene cuts do not pump. A video that has moved, as on its way back from fullscreen or
        // the miniplayer, has other light below it, and that light has its own cover at once.
        if (Arrays.equals(current.video(), coverVideo)) return stepCover();

        coverVideo = current.video();
        if (cover == wantedCover) return false;
        cover = wantedCover;
        return true;
    }

    /**
     * Main thread. A panel has opened over the page or has closed, and the light gets another
     * cover, also while the video is paused.
     */
    static void onPanelChanged() {
        updateLayout();
        settled = false;
        stillCaptures.set(0);
        scheduleTick();
    }

    /**
     * Worker thread.
     *
     * @return If the cover changed.
     */
    private static boolean stepCover() {
        // Only the worker thread writes the cover.
        final float current = cover;
        final float gap = wantedCover - current;
        if (Math.abs(gap) < COVER_SETTLED) return false;
        cover = current + gap * COVER_EASING;
        return true;
    }

    private static void onInteraction(boolean scrolled) {
        if (!Settings.ENHANCED_AMBIENT_MODE_DIM_WHILE_SCROLLING.get()) return;

        final long now = SystemClock.uptimeMillis();
        if (now - lastInteraction < INTERACTION_THROTTLE_MS) return;
        final long restoreDelay = SeekBarPreference.clampToRange(Settings.ENHANCED_AMBIENT_MODE_DIM_DURATION) * 1_000L;
        // Without a delay, a touch that does not scroll would only make the light blink.
        if (restoreDelay == 0 && !scrolled) return;

        lastInteraction = now;
        setDimmed(true);
        mainHandler.removeCallbacks(restoreLight);
        mainHandler.postDelayed(restoreLight, Math.max(restoreDelay, SCROLL_END_MS));
    }

    private static void setDimmed(boolean value) {
        if (dimmed == value) return;
        dimmed = value;
        lastFadeStep = SystemClock.uptimeMillis();
        mainHandler.removeCallbacks(fadeStep);
        mainHandler.post(fadeStep);
    }

    /**
     * The only time the light is drawn without a new capture, so scroll dimming and entry fade-in
     * are smooth without extra video readbacks.
     */
    private static void stepFade() {
        if (!active) return;
        final long now = SystemClock.uptimeMillis();
        final long elapsed = Math.max(1, now - lastFadeStep);
        lastFadeStep = now;
        final int range = FULL_STRENGTH - DIMMED_STRENGTH;
        final int current = strength;
        final int targetScroll = dimmed ? DIMMED_STRENGTH : FULL_STRENGTH;
        final int next = dimmed
                ? Math.max(DIMMED_STRENGTH, current - (int) (range * elapsed / DIM_DURATION_MS))
                : Math.min(FULL_STRENGTH, current + Math.max(1, (int) (range * elapsed / RESTORE_DURATION_MS)));
        strength = next;

        int nextEntry = entryAlpha;
        if (entryFadeStart != 0 && nextEntry < FULL_STRENGTH) {
            nextEntry = AmbientLightPolicy.entryFadeAlpha(now - entryFadeStart);
            entryAlpha = nextEntry;
            if (nextEntry >= FULL_STRENGTH) entryFadeStart = 0;
        }

        if (veiled) invalidateWindowLight();
        worker.get().post(AmbientLightController::presentFade);
        if (next != targetScroll || nextEntry < FULL_STRENGTH) mainHandler.postDelayed(fadeStep, FADE_STEP_MS);
    }

    private static void presentFade() {
        try {
            Layout current = litLayout;
            if (current != null && current == layout) present(current);
        } catch (Exception ex) {
            Logger.printException(() -> "presentFade failure", ex);
        }
    }

    /**
     * Sees touches without taking them, which the scroll callbacks cannot tell apart.
     */
    private static final class TouchWatcher extends View {
        TouchWatcher(Context context) {
            super(context);
            setWillNotDraw(true);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        /**
         * Sees each touch as it passes, then lets it go on to the views below, which do their own
         * clicks. A view that takes touches in onTouchEvent would have to click itself as well.
         */
        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN && !isOnPlayer(event)) {
                lastPageTouch = SystemClock.uptimeMillis();
                onInteraction(false);
            }
            // False, as this view is not clickable and has no touch listener.
            return super.dispatchTouchEvent(event);
        }

        private static boolean isOnPlayer(MotionEvent event) {
            ViewGroup player = playerRef.get();
            if (player == null) return false;
            player.getLocationInWindow(touchPlayerLocation);
            return event.getRawY() >= touchPlayerLocation[1]
                    && event.getRawY() <= touchPlayerLocation[1] + player.getHeight();
        }
    }

    /**
     * Worker thread. Black bars in the video would darken the light, so colors are only taken
     * from what most captures agree is the picture. A wrong guess only changes the colors a
     * little. A dark scene only makes the picture look smaller, so it does not count against it.
     */
    private static void updateBars() {
        int[] seen = AmbientLightMath.pictureBounds(readbackPixels, READBACK_WIDTH, READBACK_HEIGHT);
        if (seen == null) return;

        if (drawnLayout == null) {
            barsCandidate = null;
            barsVotes = 0;
            barsCaptures = 0;
            setPictureBounds(seen);
            return;
        }

        int[] candidate = barsCandidate;
        if (candidate != null && isCloseTo(seen, candidate)) {
            barsVotes++;
        } else if (candidate == null || !isInside(seen, candidate)) {
            if (--barsVotes < 0) {
                barsCandidate = seen;
                barsVotes = 1;
            }
        }
        if (++barsCaptures < BARS_STABLE_CAPTURES) return;

        int[] agreed = barsVotes >= BARS_MIN_VOTES ? barsCandidate : null;
        barsCandidate = null;
        barsVotes = 0;
        barsCaptures = 0;
        if (agreed != null) setPictureBounds(agreed);
    }

    private static void setPictureBounds(int[] seen) {
        int[] bounds = AmbientLightMath.withoutOneSidedBars(seen, READBACK_WIDTH, READBACK_HEIGHT);
        if (isCloseTo(bounds, readbackBounds)) return;

        readbackBounds = bounds;
        resetSmoothing = true;
    }

    private static boolean isInside(int[] inner, int[] outer) {
        return inner[0] >= outer[0] && inner[1] >= outer[1] && inner[2] <= outer[2] && inner[3] <= outer[3];
    }

    private static boolean isCloseTo(int[] first, int[] second) {
        for (int i = 0; i < first.length; i++) {
            if (Math.abs(first[i] - second[i]) > BARS_TOLERANCE) return false;
        }
        return true;
    }

    /**
     * Worker thread. The surface shows the light of the picture that the video has now.
     */
    private static void onLightShown() {
        if (!pageCleared) mainHandler.post(AmbientLightController::onFrameShown);
    }

    private static void onFrameShown() {
        if (active && !pageCleared) {
            pageCleared = true;
            final long now = SystemClock.uptimeMillis();
            clearPage(now);
            if (entryAlpha < FULL_STRENGTH) {
                entryFadeStart = now;
                lastFadeStep = now;
                mainHandler.removeCallbacks(fadeStep);
                mainHandler.post(fadeStep);
            }
        }
    }

    /**
     * Finds the video surface that is underneath the player controls,
     * as related videos can have autoplaying previews with surfaces of their own.
     */
    private static boolean findPlayer(ViewGroup overlay) {
        int[] location = new int[2];
        overlay.getLocationInWindow(location);
        final float x = location[0] + overlay.getWidth() / 2f;
        final float y = location[1] + overlay.getHeight() / 2f;

        ViewParent parent = overlay.getParent();
        for (int i = 0; i < MAX_PLAYER_ANCESTORS && parent instanceof ViewGroup; i++, parent = parent.getParent()) {
            View video = findSurface((View) parent, x, y, null);
            if (video != null) {
                videoRef = new WeakReference<>(video);
                playerRef = new WeakReference<>((ViewGroup) parent);
                return true;
            }
        }
        return false;
    }

    /**
     * On some devices the player holds two surfaces of the same size, and YouTube shows only one
     * of them. The other one is fully transparent and never gets a picture.
     *
     * @return If the surface is a better match for the video than the best one found so far.
     */
    private static boolean isBetterSurface(View surface, long area, View best) {
        final boolean shown = surface.getAlpha() > 0;
        if (shown != best.getAlpha() > 0) return shown;
        return area > (long) best.getWidth() * best.getHeight();
    }

    /**
     * @return If the player that was found before is still on screen.
     */
    private static boolean playerIsShown() {
        View video = videoRef.get();
        ViewGroup player = playerRef.get();
        return video != null && player != null && video.isShown() && childContaining(player, video) != null;
    }

    @Nullable
    private static View findSurface(View view, float x, float y, @Nullable View best) {
        if (view.getVisibility() != View.VISIBLE) return best;

        if (VideoSurfaces.isVideoSurface(view)) {
            int[] location = new int[2];
            view.getLocationInWindow(location);
            final boolean contains = x >= location[0] && x <= location[0] + view.getWidth()
                    && y >= location[1] && y <= location[1] + view.getHeight();
            final long area = (long) view.getWidth() * view.getHeight();
            if (contains && area > 0 && (best == null || isBetterSurface(view, area, best))) {
                best = view;
            }
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                best = findSurface(group.getChildAt(i), x, y, best);
            }
        }
        return best;
    }

    @Nullable
    private static View findWatchPage(View root, View video) {
        for (int id : WATCH_PAGE_IDS) {
            View found = id == 0 ? null : root.findViewById(id);
            if (found instanceof ViewGroup && childContaining((ViewGroup) found, video) != null) {
                return found;
            }
        }
        return null;
    }

    @Nullable
    private static View childContaining(ViewGroup ancestor, View descendant) {
        View current = descendant;
        while (current != null) {
            ViewParent parent = current.getParent();
            if (parent == ancestor) return current;
            current = parent instanceof View ? (View) parent : null;
        }
        return null;
    }
}
