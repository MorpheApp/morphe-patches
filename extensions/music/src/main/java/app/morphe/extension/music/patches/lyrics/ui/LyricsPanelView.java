/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Spannable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.text.style.AlignmentSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import app.morphe.extension.music.patches.animatedartwork.AnimatedArtworkPatch;
import app.morphe.extension.music.patches.lyrics.LyricsAvailability;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.LyricsMatch;
import app.morphe.extension.music.patches.lyrics.LyricsPresentation;
import app.morphe.extension.music.patches.lyrics.SkipSegments;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig.Feature;
import app.morphe.extension.music.patches.lyrics.derive.LyricsRomanizer;
import app.morphe.extension.music.patches.lyrics.derive.LyricsTranslator;
import app.morphe.extension.music.patches.lyrics.derive.ProcessingProviders;
import app.morphe.extension.music.patches.lyrics.derive.QuickLRCClient;
import app.morphe.extension.music.patches.lyrics.derive.SectionDetector;
import app.morphe.extension.music.patches.lyrics.model.CreditInfo;
import app.morphe.extension.music.patches.lyrics.model.CreditLink;
import app.morphe.extension.music.patches.lyrics.model.Lyrics;
import app.morphe.extension.music.patches.lyrics.model.LyricsBracketSplitter;
import app.morphe.extension.music.patches.lyrics.model.LyricsLine;
import app.morphe.extension.music.patches.lyrics.model.LyricsMerge;
import app.morphe.extension.music.patches.lyrics.model.LyricsRetiming;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.model.Word;
import app.morphe.extension.music.patches.lyrics.requests.LyricsRequests;
import app.morphe.extension.music.patches.lyrics.romanizers.RimeDictionaryStore;
import app.morphe.extension.music.patches.lyrics.romanizers.RubyGenerator;
import app.morphe.extension.music.patches.lyrics.romanizers.ScriptDetector;
import app.morphe.extension.music.patches.lyrics.session.LockScreenLyrics;
import app.morphe.extension.music.patches.lyrics.session.MiniplayerLyrics;
import app.morphe.extension.music.patches.lyrics.storage.LyricsFileSaver;
import app.morphe.extension.music.settings.preference.LyricsDuetPaletteSheet;
import app.morphe.extension.music.patches.lyrics.ui.GapLineView.GapInterval;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BaseSettings;
import app.morphe.extension.shared.settings.SharedYouTubeSettings;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.ViewAnimations;

/**
 * Third party lyrics, drawn over the content of the lyrics engagement panel.
 *
 * <p>Hides itself when there are no lyrics to show, which leaves the built-in
 * lyrics visible underneath.
 */
@SuppressLint("ClickableViewAccessibility")
public final class LyricsPanelView extends FrameLayout
        implements LyricsManager.Listener, LyricsSearchDialog.Callbacks {

    private static final float INACTIVE_LINE_ALPHA = LyricsViewSupport.INACTIVE_LINE_ALPHA;
    /** Synced lyrics keep the active line this far down the screen, as a share of its height. */
    private static final float SCROLL_ANCHOR_RATIO = 0.16f;
    /** Lower scroll anchor for hide-played mode. */
    private static final float HIDE_PLAYED_ANCHOR_RATIO = 0.45f;
    /** The scroll engine's lead time, in the place of the time to the next line. */
    private static final long DEFAULT_SCROLL_LOOK_AHEAD_MS = 350L;
    static final long JUMP_BUTTON_FADE_MS = 200L;

    static final long SECONDARY_REVEAL_MILLISECONDS = 260;

    /** Fade length when the panel appears over the built-in content. */
    private static final long OVERLAY_FADE_DURATION_MILLISECONDS = 150;

    /** How long auto scrolling stays off after the user touches the panel. */
    private static final long MANUAL_SCROLL_PAUSE_MILLISECONDS = 5000;

    private static final long MIN_TICK_INTERVAL_MS = 50;

    private static final long IDLE_TICK_INTERVAL_MS = 250;

    private static final int SCROLL_INSTANT_THRESHOLD_FACTOR = 2;
    private static final int SCROLL_SMOOTH_THRESHOLD_FACTOR = 4;

    private static final String LYRICS_CONTRIBUTE_CREDIT_KEY =
            "morphe_music_lyrics_contribute_credit";

    private static final float BUTTON_TEXT_SIZE_SP = 14;
    private static final float FOOTER_TEXT_SIZE_SP = 16f;

    private static final long SECTION_TAG_FADE_IN_MILLIS = 250;

    /** How long the duet palette button shows its label after a tap. */
    private static final long DUET_PALETTE_FLASH_MS = 3000;
    /** Below this button row width the gaps between the pills tighten. */
    private static final int NARROW_BUTTON_ROW_WIDTH_DP = 320;

    // Derived from the lyrics text size, so the pill and dots keep their proportions together.
    static final float SECTION_TAG_PADDING_HORIZONTAL_FACTOR = 0.44f;
    private static final float SECTION_TAG_PADDING_VERTICAL_FACTOR = 0.16f;
    private static final float SECTION_TAG_LETTER_SPACING = 0.08f;

    // The app's own lyrics-button resources, so the pills follow its palette and icons.
    private static final String APP_BUTTON_BACKGROUND_COLOR = "ytm_color_white_at_10pct";
    private static final int ACTIVE_BUTTON_BG_COLOR = 0xFFFFFFFF;
    static final long BUTTON_STATE_FADE_MILLISECONDS = 150;
    private static final String APP_TRANSLATE_ICON = "yt_outline_experimental_translate_vd_theme_24";

    /** Shows the pronunciation above each line, which the app's own romanize icon does. */
    private static final String APP_ROMANIZE_ICON = "morphe_yt_romanize";

    /** Own icon, because the app ships no crosshair icon of its own. */
    private static final String APP_TARGET_ICON = "morphe_yt_crosshair";

    private static final String SHARE_CANCEL_ICON = "yt_outline_experimental_x_vd_theme_18";
    private static final String SHARE_CONFIRM_ICON = "yt_outline_experimental_share_vd_theme_24";

    private static final String REFRESH_ICON = "ic_mtrl_arrow_circle";

    private static final String COPY_ICON = "morphe_yt_copy_bold";

    private static final String DUET_PALETTE_ICON = "morphe_duet_palette";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable updateTranslateLabelRunnable = this::updateTranslateLabel;
    private final Runnable updateRomanizeLabelRunnable = this::updateRomanizeLabel;
    private final Runnable duetPaletteLabelResetRunnable = this::updateDuetPaletteLabel;
    private final Runnable copyLabelResetRunnable = this::resetCopyLabel;

    /**
     * Plays the animated artwork of the song, if that background style is set.
     */
    private final FrameLayout artworkBackgroundView;
    /**
     * Empty view that the animated artwork view is added above.
     */
    private final ImageView artworkAnchorView;
    private final DynamicBackgroundView dynamicBackgroundView;
    @Nullable
    private Bitmap lastBackgroundArtwork;
    @Nullable
    private View artworkVideoView;
    @Nullable
    private File artworkVideoFile;
    /**
     * Artwork file that could not be played. The background is used instead until the file changes.
     */
    @Nullable
    private File artworkFailedFile;
    private final AnimatedArtworkPatch.ArtworkFileListener artworkFileListener = file -> {
        if (LyricsBackgroundStyle.isAnimatedArtwork(isFullscreen())) {
            applyBackground();
        }
    };

    void setDynamicBackgroundVisibility(int visibility) {
        dynamicBackgroundView.setVisibility(visibility);
    }

    void setDynamicBackgroundFullscreen(boolean fullscreen) {
        dynamicBackgroundView.setFullscreenSurface(fullscreen);
    }

    /**
     * Shows or hides the animated artwork to match the background style and the song.
     *
     * @return If the animated artwork is shown.
     */
    boolean syncAnimatedArtworkBackground() {
        File file = AnimatedArtworkPatch.currentArtworkFile();
        if (!Objects.equals(file, artworkFailedFile)) {
            artworkFailedFile = null;
        }
        if (file == null || artworkFailedFile != null
                || !LyricsBackgroundStyle.isAnimatedArtwork(isFullscreen())) {
            hideAnimatedArtworkBackground();
            return false;
        }

        if (artworkVideoView == null || !file.equals(artworkVideoFile)) {
            hideAnimatedArtworkBackground();
            View videoView = AnimatedArtworkPatch.attachAnimatedArtwork(
                    artworkAnchorView, this::onAnimatedArtworkPlaybackError);
            if (videoView == null) return false;
            artworkVideoView = videoView;
            artworkVideoFile = file;
        }
        artworkBackgroundView.setVisibility(VISIBLE);
        return true;
    }

    private void onAnimatedArtworkPlaybackError() {
        artworkFailedFile = artworkVideoFile;
        applyBackground();
    }

    private void hideAnimatedArtworkBackground() {
        artworkBackgroundView.setVisibility(GONE);
        View videoView = artworkVideoView;
        if (videoView != null) {
            artworkVideoView = null;
            artworkVideoFile = null;
            AnimatedArtworkPatch.detachAnimatedArtwork(videoView);
        }
    }

    void applyBackground() {
        Bitmap artwork = LyricsManager.getInstance().getCurrentArtworkBitmap();
        lastBackgroundArtwork = artwork;
        if (isFullscreen()) {
            fullscreenController.applyFullscreenBackground();
            return;
        }
        boolean artworkShown = syncAnimatedArtworkBackground();
        setDynamicBackgroundFullscreen(false);
        Bitmap photo = LyricsBackgroundStyle.getCachedSurfacePhoto(getContext(), false);
        if (artworkShown) {
            setBackground(null);
            dynamicBackgroundView.setVisibility(GONE);
        } else if (LyricsBackgroundStyle.usesSurfaceBlurMeshFallback(false, artwork, photo)) {
            setBackground(null);
            dynamicBackgroundView.setVisibility(
                    LyricsBackgroundStyle.shouldShowSurfaceDynamicBlur(false, photo) ? VISIBLE : GONE);
        } else {
            setBackground(LyricsBackgroundStyle.createSurfaceBackground(false, artwork, photo));
            dynamicBackgroundView.setVisibility(GONE);
        }
    }

    private void refreshBackgroundIfArtworkChanged() {
        if (LyricsBackgroundStyle.savedSurfaceMode(isFullscreen()) == LyricsShareCardRenderer.BackgroundMode.ALBUM_COVER
                && LyricsManager.getInstance().getCurrentArtworkBitmap() != lastBackgroundArtwork) {
            applyBackground();
        }
    }

    private void applyTextColorOverrideForCurrentState() {
        if (isFullscreen()) {
            fullscreenController.applyTextColorOverride();
            return;
        }
        // Default white keeps the app colors in the panel, unless the background is light.
        boolean keepAppColors = LyricsBackgroundStyle.isDefaultTextColorSlot(
                LyricsBackgroundStyle.savedTextColorSlot(false))
                && !LyricsBackgroundStyle.hasLightSolidBackground(false);
        LyricsColors.applyFullscreenOverride(keepAppColors
                ? null : LyricsBackgroundStyle.resolveSurfaceTextColor(false));
    }

    void applyTextColorForCurrentState() {
        if (isFullscreen()) {
            fullscreenController.applyTextColorSetting();
            return;
        }
        applyTextColorOverrideForCurrentState();
        applyLyricColors();
    }

    private final ScrollView scrollView;
    private final LinearLayout linesContainer;
    private final TextView creditView;
    private final TextView footerView;
    @Nullable
    private TextView translateView;
    @Nullable
    private TextView romanizeView;
    /** The pill standing in for both buttons while the dual mode is up. */
    @Nullable
    private TextView dualPillView;
    // Loaded once per pill and kept, because only their order ever changes. Loading them again
    // would drop whatever tint the button colors put on them, and a lookup that came back empty
    // would set that side of the pill to nothing.
    private Drawable dualPillTranslateIcon;
    private Drawable dualPillRomanizeIcon;
    /** Share button (long-pressed for plain text copy or file save), or {@code null} when hidden. */
    @Nullable
    private TextView copyView;
    @Nullable
    private TextView duetPaletteView;
    @Nullable
    private TextView refreshView;
    private final LinearLayout footerContainer;
    private final LinearLayout buttonRow;
    private final LinearLayout shareSelectionBar;
    private final TextView shareSelectionCountView;
    private final ImageButton shareSelectionCancelButton;
    private final ImageButton shareSelectionConfirmButton;
    private final LyricsShareSelection shareSelection = new LyricsShareSelection();
    private final Paint sharePillFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF sharePillRect = new RectF();
    private boolean isShareSelectionMode;
    private boolean shareExportInProgress;
    private final ProgressBar progressBar;
    private final TextView transcribePromptView;
    private final TextView jumpToCurrentView;
    private final LyricsFullscreenController fullscreenController;

    /** One translated line per lyrics line, or {@code null} when showing the original only. */
    @Nullable
    private List<String> translatedLines;

    /** One romanized line per lyrics line, or {@code null} when not shown. */
    @Nullable
    private List<LyricsLine> romanizedLines;
    private boolean romanizedFromGoogle;
    /** When true, the translation shown came from Google (not the provider's native one). */
    private boolean translatedFromGoogle;
    private boolean translatedFromAI;
    private boolean romanizedFromAI;
    /** The reading shown is the source's own, so no local reading may fill its gaps. */
    private boolean romanizedFromEmbedded;
    @Nullable
    private String translatedAiModel;
    @Nullable
    private String romanizedAiModel;
    @Nullable
    private String romanizedLocalDictionary;
    /** The lyric carries a reading on its words, whether a whole-line one came back too. */
    private boolean perWordRomaji;
    /** URL to the song page on the provider's platform, opened when the source label is clicked. */
    @Nullable
    private String currentSourceUrl;
    /** When true, the next LOADED state was triggered by a refresh/cycle action. */
    private boolean refreshInProgress;
    @Nullable
    private TrackInfo lastKnownTrack;
    private final Runnable refreshLabelResetRunnable = this::updateRefreshLabel;
    private int transcribeRequestId;
    private int rubyRequestId;
    /** The ruby language last applied to the lyrics, so a change re-runs and a no-op does not. */
    @Nullable
    private String appliedRubyLanguage;
    /** The lyrics as loaded from the source, before ruby enrichment, so re-applying starts clean. */
    @Nullable
    private Lyrics rawLyrics;
    @Nullable
    private StashedTranslation stashedTranslation;
    @Nullable
    private StashedRomanization stashedRomanization;
    /** Set while a run is going, so the affordances can say so before the client knows it. */
    private boolean transcribeBusy;
    /** The aligned lyrics waiting to be applied, and the track they belong to. */
    @Nullable
    private Lyrics pendingAlignment;
    @Nullable
    private TrackInfo pendingAlignmentTrack;

    // Held so its label can follow the run rather than freezing at open time.
    @Nullable
    private TextView dialogAlignButton;

    @Nullable
    private TextView dialogSectionButton;

    private final OnlyModeState onlyModeState = new OnlyModeState();

    private final List<TextView> lineViews = new ArrayList<>();
    @Nullable
    private ValueAnimator batchTransAnimator;
    @Nullable
    private ValueAnimator batchRomaAnimator;

    /** The row each of {@link #lineViews} sits in; a background vocal shares its lead line's row. */
    private final List<View> lineRows = new ArrayList<>();

    /**
     * Section labels such as "Chorus", one per line that opens a new section, in line order.
     * Views are {@code null} where the line has no section, so this list indexes alongside
     * {@link #lineViews}.
     */
    private final List<TextView> sectionTags = new ArrayList<>();

    /**
     * Agent name labels such as "Addison Rae", one per line where the lead agent changes, in line
     * order. Uses the same capsule styling as section tags but aligns to the opposite side. Only
     * created when the agent has a display name in {@code agentNames}; never shows raw IDs like v1, v2.
     * Views are {@code null} where the line has no agent label, indexing alongside {@link #lineViews}.
     */
    private final List<TextView> agentTags = new ArrayList<>();

    private boolean isDuetSong;

    private final List<List<WordTiming>> lineWordSpans = new ArrayList<>();
    private final List<List<WordTiming>> lineReadingSpans = new ArrayList<>();
    private final List<Integer> lineOriginalStarts = new ArrayList<>();
    private final List<Boolean> lineIsBackground = new ArrayList<>();
    private final List<ForegroundColorSpan> lineUnsungSpans = new ArrayList<>();

    private static final ExecutorService LINE_BUILDER_EXECUTOR = Executors.newSingleThreadExecutor();

    private final AtomicInteger buildGeneration = new AtomicInteger(0);

    private boolean wholeFadeNextBuild;
    private boolean contentOutPending;

    private boolean growthAnchorValid;
    private int growthAnchorIndex = -1;
    private float growthAnchorContainerY;

    private int pendingHideAnchorIndex = -1;
    private float pendingHideAnchorScreenY;
    private ViewTreeObserver.OnPreDrawListener pendingAnchorScroll;

    private int lastOverlayIndex = -1;
    /** Whether hide-played/unplayed was active on the last {@link #applyLineOverlay} pass. */
    private boolean lastOverlayHideActive;

    private final SeekState seekState = new SeekState();

    /** Floating ruler for temporary offset adjustment via horizontal swipe. */
    private final OffsetRulerView offsetRulerView;
    private final TextView offsetSliderBarView;
    private final GestureDetector offsetGestureDetector;
    private final OffsetModeState offsetState = new OffsetModeState();

    private final Runnable recordTickRunnable = new Runnable() {
        @Override
        public void run() {
            offsetRulerView.setRecordTimeMs(LyricsManager.getInstance().getVideoPositionMs());
            handler.postDelayed(this, 10);
        }
    };

    private static final int BLUR_MAX_DISTANCE_LINES = 6;

    private record InPlaceRowSignature(
            float textSizeSp,
            int foregroundColor,
            boolean tapToSeek,
            boolean synced,
            boolean showSection,
            String alignmentMode,
            boolean formattingEnabled,
            boolean relaxScroll,
            boolean splitBackground,
            boolean duetPaletteEnabled,
            int duetPaletteHash) {
    }

    @Nullable
    private Lyrics lyrics;
    private Lyrics lastRawInputLyrics;
    private Lyrics lastBuiltLyrics;
    @Nullable
    private InPlaceRowSignature lastBuiltInPlaceSignature;
    @Nullable
    private boolean[] lastBuiltRightAligned;
    @Nullable
    private Lyrics cachedRawTimingsLyrics;
    @SuppressWarnings("FieldCanBeLocal")
    private boolean cachedRawTimingsSplitWordless;
    @Nullable
    private List<List<WordTiming>> cachedRawWordTimings;

    private final LyricsScrollEngine scrollEngine;
    private final List<GapInterval> gapIntervals = new ArrayList<>();
    private final List<GapLineView> gapLineViews = new ArrayList<>();
    private final SparseArray<GapLineView> gapLineViewsByLine = new SparseArray<>();
    private List<LyricsRetiming.RetimedEntry> retimedLyrics = Collections.emptyList();
    private long[] retimedAdjustedEndMax = new long[0];

    private final FollowState followState = new FollowState();
    private final int touchSlop;
    private float touchDownX;
    private float touchDownY;
    private int highlightedIndex = -1;
    private int primaryActiveIndex = -1;
    private int previousPrimaryActiveIndex = -1;
    private final Set<Integer> activeIndicesSet = new TreeSet<>();
    private final Set<Integer> previousActiveSet = new HashSet<>();
    private final Runnable resumeFollowRunnable = this::onResumeFollow;
    private boolean initialBuildComplete = false;
    private boolean wordSyncWasEnabled = true;
    private boolean previousInGapBreak = false;

    private boolean creditLineActive = false;
    private float creditLookCurAlpha = 0.15f;
    private float creditLookCurScale = 0.93f;
    private float creditLookToAlpha = -1f;
    private float creditLookToScale = -1f;
    @Nullable
    private ValueAnimator creditLookAnimator = null;

    /** Whether this panel should currently cover the built-in content. */
    private final OverlayVisibilityState overlayState = new OverlayVisibilityState();

    /** Built-in views hidden by this panel, so that only what was hidden is shown again. */
    private final Set<View> hiddenSiblings = new HashSet<>();

    private final Set<View> hiddenToolbarButtons = new HashSet<>();

    private long cachedTickInterval = 16;
    @Nullable
    private String cachedRefreshRateSetting;
    private boolean cachedWordSyncTick = true;

    private boolean saveInProgress;

    private final LyricsViewSupport.BlurTarget footerBlur;

    private long computeTickInterval() {
        String rate = SharedYouTubeSettings.APP_REFRESH_RATE.get();
        // Every mode paints word colors now, so only the toggle decides how fast the tick has to be.
        final boolean wordSyncTick = Settings.LYRICS_WORD_SYNC.get();
        if (Objects.equals(rate, cachedRefreshRateSetting) && cachedWordSyncTick == wordSyncTick) {
            return cachedTickInterval;
        }
        cachedRefreshRateSetting = rate;
        cachedWordSyncTick = wordSyncTick;
        long interval;
        if ("DEFAULT".equals(rate)) {
            float deviceRate = 0f;
            try {
                android.view.Display display = getDisplay();
                if (display != null) {
                    deviceRate = display.getRefreshRate();
                }
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not get display refresh rate", ex);
            }
            interval = deviceRate > 0f ? Math.max(8L, Math.round(1000f / deviceRate)) : 16;
        } else {
            try {
                int fps = Integer.parseInt(rate);
                interval = fps > 0 ? Math.max(8L, Math.round(1000f / fps)) : 16;
            } catch (NumberFormatException ex) {
                Logger.printDebug(() -> "Could not parse refresh rate setting", ex);
                interval = 16;
            }
        }
        if (!wordSyncTick) {
            interval = Math.max(interval, MIN_TICK_INTERVAL_MS);
        }
        cachedTickInterval = interval;
        return interval;
    }

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            try {
                updateHighlight();
                // The position the highlight just used, which holds a tapped line's time
                // until the seek lands.
                updateWordSync(seekState.livePosition() > 0
                        ? seekState.livePosition()
                        : LyricsManager.getInstance().getPositionMs());
                // The app restores its own panel content asynchronously, and switching
                // to another engagement panel gives no lyrics state change to react to,
                // so the wanted state is reapplied on every tick rather than on changes.
                // The cached answer is kept here, since ticks carry no news of their own.
                applyOverlayVisibility();
                fullscreenController.onTick();
                refreshBackgroundIfArtworkChanged();
            } catch (Exception ex) {
                Logger.printDebug(() -> "Could not update lyrics panel view", ex);
            }
            // The panel stays attached after it is closed, so stop while the app is in the
            // background. onWindowVisibilityChanged starts the ticker again.
            if (getWindowVisibility() != VISIBLE) return;
            long interval = computeTickInterval();
            if (lyrics == null || lyrics.isEmpty()) {
                interval = Math.max(interval, IDLE_TICK_INTERVAL_MS);
            }
            handler.postDelayed(this, interval);
        }
    };

    public LyricsPanelView(Context context) {
        super(context);

        artworkBackgroundView = new FrameLayout(context);
        artworkBackgroundView.setVisibility(GONE);
        artworkAnchorView = new ImageView(context);
        artworkBackgroundView.addView(artworkAnchorView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        // Keeps the lyrics readable over the video, which is added below it.
        View artworkScrim = new View(context);
        artworkScrim.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, LyricsBackgroundStyle.FULLSCREEN_SCRIM_COLORS));
        artworkBackgroundView.addView(artworkScrim, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        addView(artworkBackgroundView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        AnimatedArtworkPatch.addArtworkFileListener(artworkFileListener);

        dynamicBackgroundView = new DynamicBackgroundView(context);
        dynamicBackgroundView.setVisibility(Settings.LYRICS_DYNAMIC_BACKGROUND.get() ? VISIBLE : GONE);
        addView(dynamicBackgroundView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        final int horizontalPadding = Dim.dp24;
        final int verticalPadding = Dim.dp16;

        sharePillFillPaint.setColor(ResourceUtils.getColor(APP_BUTTON_BACKGROUND_COLOR, 0x1AFFFFFF));

        linesContainer = new LinearLayout(context) {
            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                super.onDraw(canvas);
                drawShareSelectionPills(canvas);
            }
        };
        linesContainer.setWillNotDraw(false);
        linesContainer.setOrientation(LinearLayout.VERTICAL);
        linesContainer.setClipChildren(false);
        linesContainer.setClipToPadding(false);
        linesContainer.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);

        footerView = new LyricsFit.FittingTextView(context);
        LyricsViewSupport.applyFooterStyle(footerView);
        footerView.setMovementMethod(LinkMovementMethod.getInstance());
        footerView.setVisibility(GONE);

        // Same order as the buttons the app draws under its own lyrics.
        buttonRow = new LinearLayout(context);
        buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonRow.setGravity(Gravity.CENTER);
        // A child animating under LayoutTransition keeps its parent when removed; reparenting
        // the fullscreen and jump buttons would then throw.
        buttonRow.setVisibility(GONE);

        createToolbarButtons();

        // The source line lives in a container of its own, so that lyrics lines can be
        // inserted before it without depending on how many views it holds.
        footerContainer = new LinearLayout(context);
        footerBlur = new LyricsViewSupport.BlurTarget(footerContainer);
        footerContainer.setOrientation(LinearLayout.VERTICAL);
        // The bottom padding keeps the last lines clear of the pinned buttons.
        footerContainer.setPadding(0, Dim.dp24, 0, Dim.dp(128));

        creditView = new TextView(context);
        creditView.setTextSize(TypedValue.COMPLEX_UNIT_SP, FOOTER_TEXT_SIZE_SP);
        creditView.setMovementMethod(LinkMovementMethod.getInstance());
        creditView.setTextColor(LyricsColors.lineTextColor());
        creditView.setTypeface(LyricsFontManager.regularOrMainTypeface());
        creditView.setIncludeFontPadding(false);
        creditView.setLineSpacing(Dim.dp(2), 1.18f);
        creditView.setVisibility(GONE);
        creditView.setOnLongClickListener(v -> {
            CharSequence text = creditView.getText();
            if (Utils.isNotEmpty(text)) {
                Utils.setClipboard(text.toString());
                Utils.showToastShort(str("morphe_music_lyrics_copied"));
            }
            return true;
        });
        // Tapping the credit of a re-timed lyric puts the earlier one back.
        creditView.setOnClickListener(v -> LyricsManager.getInstance().revertCurrentPatch());
        LinearLayout.LayoutParams creditParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        creditParams.bottomMargin = Dim.dp16;
        footerContainer.addView(creditView, creditParams);

        footerContainer.addView(footerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        linesContainer.addView(footerContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        // Rows gliding in from outside the scroll view stay drawn on the way.
        setClipChildren(false);
        setClipToPadding(false);

        scrollView = new ScrollView(context) {
            @Override
            protected float getTopFadingEdgeStrength() {
                return 0.0f;
            }
        };
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setVerticalFadingEdgeEnabled(false);
        scrollView.setFadingEdgeLength(0);
        scrollView.setClipChildren(false);
        scrollView.setClipToPadding(false);
        attachLayoutListeners();
        scrollView.addView(linesContainer, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT));
        addView(scrollView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        scrollEngine = new LyricsScrollEngine(scrollView, linesContainer, footerContainer,
                new LyricsScrollEngine.Callback() {
                    @Override
                    public boolean isUserScrolling() {
                        return followState.isUserScrolling(SystemClock.uptimeMillis());
                    }

                    @Override
                    public void setProgrammaticScrolling(boolean isProgrammatic) {
                        followState.setProgrammaticScrolling(isProgrammatic);
                    }

                    @Override
                    public void onRecomputeAndScroll(int referenceIndex) {
                        recomputeAndScroll(referenceIndex);
                    }

                    @Override
                    public int computeReflowScrollTarget(@Nullable View targetRow) {
                        if (scrollView.getHeight() <= 0) return -1;
                        if (growthAnchorValid && growthAnchorIndex >= 0
                                && growthAnchorIndex < lineRows.size()
                                && growthAnchorIndex < lineViews.size()) {
                            final int gIdx = growthAnchorIndex;
                            growthAnchorValid = false;
                            final int maxScroll = Math.max(0, linesContainer.getHeight() - scrollView.getHeight());
                            TextView gView = lineViews.get(gIdx);
                            final int mainOffset = mainLineOffset(gView);
                            final int target = Math.max(0, Math.min(maxScroll,
                                    lineRows.get(gIdx).getTop()
                                            + gView.getTop()
                                            + mainOffset
                                            - Math.round(growthAnchorContainerY)));
                            followState.setLastScrollTarget(target);
                            return target;
                        }
                        if (targetRow instanceof GapLineView gv) {
                            return (gv.getInterval().beforeLineIndex() == 0)
                                    ? 0
                                    : Math.max(0, gv.getTop() + gv.getPendingLayoutDelta() - getScrollAnchorPx());
                        }
                        if (targetRow == footerContainer || creditLineActive) {
                            return computeBlockScrollTargetY(lineRows.size());
                        }
                        int idx = -1;
                        if (targetRow != null) {
                            idx = lineRows.indexOf(targetRow);
                            if (idx < 0) {
                                for (int i = 0; i < lineRows.size(); i++) {
                                    View r = lineRows.get(i);
                                    if (r instanceof ViewGroup vg && vg.indexOfChild(targetRow) >= 0) {
                                        idx = i;
                                        break;
                                    }
                                }
                            }
                        }
                        if (idx < 0) idx = primaryActiveIndex;
                        if (idx < 0 && highlightedIndex >= 0) idx = highlightedIndex;
                        int target = (idx >= 0) ? computeBlockScrollTargetY(idx) : -1;
                        if (target >= 0) {
                            followState.setLastScrollTarget(target);
                        }
                        return target;
                    }
                });
        scrollEngine.setSpringScrollEnabled(Settings.LYRICS_SPRING_SCROLL.get());
        scrollView.setOnScrollChangeListener((v, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (!followState.isProgrammaticScrolling()) {
                startBrowsing();
            }
        });

        progressBar = new ProgressBar(context);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(GONE);
        addView(progressBar, new LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        // The one thing left to try when a track has no lyrics and a service is configured that
        // could make some, so it takes the place of the empty panel rather than sitting in it.
        transcribePromptView = new TextView(context);
        LyricsViewSupport.applyFooterStyle(transcribePromptView);
        transcribePromptView.setGravity(Gravity.CENTER);
        transcribePromptView.setVisibility(GONE);
        transcribePromptView.setOnClickListener(view -> onTranscribePromptClicked());
        ViewAnimations.applyPressEffect(transcribePromptView);
        LayoutParams promptParams = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.CENTER);
        promptParams.leftMargin = Dim.dp32;
        promptParams.rightMargin = Dim.dp32;
        // Clears the pinned button row, which is where the rest of the panel puts its controls.
        promptParams.bottomMargin = Dim.dp(200);
        addView(transcribePromptView, promptParams);

        // Added last, and outside the scroll view, so the buttons stay pinned at the
        // bottom while the lyrics scroll behind them, the way the app does it.
        LayoutParams buttonRowParams = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        buttonRowParams.bottomMargin = Dim.dp40;
        addView(buttonRow, buttonRowParams);

        shareSelectionBar = new LinearLayout(context);
        shareSelectionBar.setOrientation(LinearLayout.HORIZONTAL);
        shareSelectionBar.setGravity(Gravity.CENTER_VERTICAL);
        shareSelectionBar.setFocusable(true);
        shareSelectionBar.setFocusableInTouchMode(true);
        shareSelectionBar.setPadding(Dim.dp16, Dim.dp10, Dim.dp12, Dim.dp10);
        shareSelectionBar.setBackground(createBarBackground());
        shareSelectionBar.setElevation(Dim.dp(8));
        shareSelectionBar.setVisibility(GONE);

        shareSelectionCountView = new TextView(context);
        shareSelectionCountView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        shareSelectionCountView.setTextColor(LyricsColors.lineTextColor());
        shareSelectionCountView.setTypeface(null, Typeface.BOLD);
        shareSelectionCountView.setSingleLine(true);
        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        shareSelectionBar.addView(shareSelectionCountView, countParams);

        GradientDrawable cancelBg = new GradientDrawable();
        cancelBg.setShape(GradientDrawable.RECTANGLE);
        cancelBg.setCornerRadius(Dim.dp(22));
        cancelBg.setColor(ResourceUtils.getColor(APP_BUTTON_BACKGROUND_COLOR, 0x1AFFFFFF));
        shareSelectionCancelButton = new ImageButton(context);
        shareSelectionCancelButton.setScaleType(ImageView.ScaleType.CENTER);
        shareSelectionCancelButton.setPadding(0, 0, 0, 0);
        shareSelectionCancelButton.setMinimumWidth(0);
        shareSelectionCancelButton.setMinimumHeight(0);
        shareSelectionCancelButton.setImageDrawable(tintedIcon(SHARE_CANCEL_ICON));
        shareSelectionCancelButton.setContentDescription(str("morphe_cancel"));
        shareSelectionCancelButton.setFocusable(true);
        attachInteractiveBackground(shareSelectionCancelButton, cancelBg,
                Dim.dp(22), 0x2AFFFFFF);
        shareSelectionCancelButton.setOnClickListener(v -> exitShareSelectionMode());
        shareSelectionBar.addView(shareSelectionCancelButton, new LinearLayout.LayoutParams(
                Dim.dp(44), Dim.dp(44)));

        GradientDrawable confirmBg = new GradientDrawable();
        confirmBg.setShape(GradientDrawable.RECTANGLE);
        confirmBg.setCornerRadius(Dim.dp(22));
        confirmBg.setColor(ACTIVE_BUTTON_BG_COLOR);
        shareSelectionConfirmButton = new ImageButton(context);
        shareSelectionConfirmButton.setScaleType(ImageView.ScaleType.CENTER);
        shareSelectionConfirmButton.setPadding(0, 0, 0, 0);
        shareSelectionConfirmButton.setMinimumWidth(0);
        shareSelectionConfirmButton.setMinimumHeight(0);
        shareSelectionConfirmButton.setImageDrawable(tintedIcon(SHARE_CONFIRM_ICON, 0xFF0F0F14));
        shareSelectionConfirmButton.setContentDescription(str("morphe_music_lyrics_share_button"));
        shareSelectionConfirmButton.setFocusable(true);
        attachInteractiveBackground(shareSelectionConfirmButton, confirmBg,
                Dim.dp(22), 0x22000000);
        shareSelectionConfirmButton.setOnClickListener(v -> onConfirmShareSelection());
        LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(
                Dim.dp(44), Dim.dp(44));
        confirmParams.setMarginStart(Dim.dp8);
        shareSelectionBar.addView(shareSelectionConfirmButton, confirmParams);

        LayoutParams shareBarParams = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        shareBarParams.leftMargin = Dim.dp16;
        shareBarParams.rightMargin = Dim.dp16;
        shareBarParams.bottomMargin = Dim.dp32;
        addView(shareSelectionBar, shareBarParams);

        setFocusableInTouchMode(true);

        jumpToCurrentView = new TextView(context);
        applyButtonStyle(jumpToCurrentView, APP_TARGET_ICON);
        jumpToCurrentView.setContentDescription(str("morphe_music_lyrics_current"));
        jumpToCurrentView.setVisibility(GONE);
        jumpToCurrentView.setAlpha(0f);
        jumpToCurrentView.setElevation(Dim.dp(8));
        jumpToCurrentView.setOnClickListener(v -> onResumeFollow());
        LayoutParams jumpParams = new LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.END);
        jumpParams.bottomMargin = Dim.dp(96);
        jumpParams.rightMargin = Dim.dp16;
        addView(jumpToCurrentView, jumpParams);
        jumpToCurrentView.bringToFront();

        fullscreenController = new LyricsFullscreenController(this);
        LyricsBackgroundStyle.setStyleChangedListener(() -> {
            applyDynamicBackgroundSettings();
            fullscreenController.applyCoverStyleSetting();
            PlayerLiveLyricsView.onTextColorPaletteChanged();
        });

        offsetRulerView = new OffsetRulerView(context);
        LayoutParams rulerParams = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        rulerParams.bottomMargin = Dim.dp8;
        addView(offsetRulerView, rulerParams);
        offsetRulerView.setOnClickListener(view -> onOffsetLabelClicked());

        offsetSliderBarView = new TextView(context);
        offsetSliderBarView.setText(str("morphe_music_lyrics_offset_slider_hint"));
        offsetSliderBarView.setTextColor(LyricsColors.lineTextColor());
        offsetSliderBarView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
        offsetSliderBarView.setGravity(Gravity.CENTER);
        offsetSliderBarView.setMaxLines(2);
        offsetSliderBarView.setPadding(Dim.dp12, Dim.dp4, Dim.dp12, Dim.dp4);
        offsetSliderBarView.setBackground(createBarBackground());
        offsetSliderBarView.setElevation(Dim.dp(8));
        offsetSliderBarView.setClickable(false);
        offsetSliderBarView.setFocusable(false);
        LayoutParams barParams = new LayoutParams(
                LayoutParams.MATCH_PARENT,
                Dim.dp(48),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        barParams.leftMargin = Dim.dp16;
        barParams.rightMargin = Dim.dp16;
        barParams.bottomMargin = Dim.dp32;
        addView(offsetSliderBarView, barParams);

        offsetGestureDetector = new GestureDetector(context,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onScroll(@Nullable MotionEvent e1, @Nullable MotionEvent e2,
                                            float distanceX, float distanceY) {
                        if (e1 == null || e2 == null) {
                            return false;
                        }
                        if (offsetState.isOffsetAdjusting()) {
                            float dx = e2.getX() - offsetState.offsetSwipeStartX();
                            int deltaMs = Math.round(-dx / getResources().getDisplayMetrics().density) * 10;
                            int newMs = Math.max(-30000, Math.min(30000,
                                    offsetState.offsetSwipeStartMs() + deltaMs));
                            LyricsManager.getInstance().setTemporaryOffsetMs(newMs);
                            offsetRulerView.setOffsetMs(newMs);
                            return true;
                        }
                        float density = getResources().getDisplayMetrics().density;
                        float touchY = e1.getY();
                        boolean inButtonArea = buttonRow.getVisibility() == VISIBLE
                                && touchY >= buttonRow.getTop() - Dim.dp8
                                && touchY <= buttonRow.getBottom() + Dim.dp8;
                        if (inButtonArea
                                && !isTouchOnJumpButton(e1)
                                && Math.abs(distanceX) > Math.abs(distanceY) * 1.5
                                && Math.abs(distanceX) > 15 * density) {
                            offsetState.beginOffsetGesture(e1.getX(),
                                    LyricsManager.getInstance().getTemporaryOffsetMs());
                            applyOffsetUi();
                            return true;
                        }
                        return false;
                    }
                });
    }

    private void attachLayoutListeners() {
        final OnLayoutChangeListener widthRelayoutListener = (v, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> {
            // Only the width reflows the lines; a height change alone keeps every line layout.
            if (right - left != oldRight - oldLeft) {
                post(this::relayoutAllLines);
            }
        };
        scrollView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if (bottom - top != oldBottom - oldTop) {
                updateLinesContainerPadding();
            }
            widthRelayoutListener.onLayoutChange(v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom);
        });
        OnLayoutChangeListener footerContentLayoutListener = createFooterContentLayoutListener();
        creditView.addOnLayoutChangeListener(footerContentLayoutListener);
        footerView.addOnLayoutChangeListener(footerContentLayoutListener);
        linesContainer.addOnLayoutChangeListener(widthRelayoutListener);
    }

    private OnLayoutChangeListener createFooterContentLayoutListener() {
        final Runnable refreshFooterPadding = () -> {
            if (isAttachedToWindow() && scrollView.getHeight() > 0) {
                updateLinesContainerPadding();
            }
        };
        return (v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            if ((bottom - top) != (oldBottom - oldTop) && scrollView.getHeight() > 0) {
                // Defer past the active layout pass so parent setPadding/requestLayout isn't dropped mid-layout.
                footerContainer.removeCallbacks(refreshFooterPadding);
                footerContainer.post(refreshFooterPadding);
            }
        };
    }

    /** Room below the footer so the last lines and credits clear the bottom toolbar without overscrolling into blank space. */
    private void updateLinesContainerPadding() {
        final int viewportH = scrollView.getHeight();
        // Hide-played collapses rows above the anchor: reserve top space instead of pinning to the top.
        final int top = Settings.LYRICS_HIDE_PLAYED.get() && viewportH > 0
                ? Math.max(Dim.dp16, getLyricFocusAnchorPx())
                : Dim.dp16;
        final int bottom = Dim.dp(32);
        if (linesContainer.getPaddingTop() != top || linesContainer.getPaddingBottom() != bottom) {
            linesContainer.setPadding(Dim.dp24, top, Dim.dp24, bottom);
        }
        if (viewportH > 0) {
            final int footerTop = Dim.dp24;
            final int footerContentH = (creditView.getVisibility() == VISIBLE ? creditView.getHeight() + Dim.dp16 : 0)
                    + (footerView.getVisibility() == VISIBLE ? footerView.getHeight() : 0);
            final int footerBottom = LyricsViewSupport.computeFooterBottomPaddingPx(
                    viewportH, footerTop, footerContentH, bottom,
                    getScrollAnchorPx(), Dim.dp(96), Dim.dp(128));
            if (footerContainer.getPaddingTop() != footerTop || footerContainer.getPaddingBottom() != footerBottom) {
                footerContainer.setPadding(0, footerTop, 0, footerBottom);
            }
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (h > 0) {
            updateLinesContainerPadding();
        }
        if (w != oldw) {
            post(this::relayoutAllLines);
            post(this::normalizeButtonRowSpacing);
        }
        fullscreenController.onSizeChanged();
    }

    void onContainerGeometryChanged() {
        post(this::relayoutAllLines);
    }

    /** Re-applies row geometry first, then re-lays-out lines, in one ordered pass. */
    private void relayoutAllLines() {
        if (linesContainer == null) {
            return;
        }
        if (linesContainer.getWidth() <= 0) {
            // Geometry is a zero-width transient pass, but tag visibility/alpha still need repair.
            applyShowSection();
            return;
        }
        refreshRowGeometry();
        invalidateLineWidths();
        requestLayout();
        // Layout never clears tags, but re-apply visibility/spacing so a transient state
        // during a resize or reparent can't leave an agent/section tag hidden or misplaced.
        applyShowSection();
    }

    private void invalidateLineWidths() {
        for (TextView view : lineViews) {
            if (view instanceof LyricsLineView llv) {
                llv.invalidateForPanelSizeChange();
            }
        }
    }

    private void refreshRowGeometry() {
        if (lineRows.isEmpty() || linesContainer == null || linesContainer.getWidth() <= 0) {
            return;  // a zero width is a transient pass, applied again once laid out
        }
        final boolean centerMode = Settings.isAlignmentCenter();
        final boolean duet = isDuetSong && !centerMode;
        final int inset = duet ? currentDuetSideInset() : 0;
        // Applied to every row each time, so a resize or reparent never leaves stale padding or
        // margins and a left or right aligned line never ends up in an over-wide row.
        final Set<View> seenRows = Collections.newSetFromMap(new IdentityHashMap<>());
        for (int i = 0; i < lineRows.size() && i < lineViews.size() && i < agentTags.size(); i++) {
            final View rowView = lineRows.get(i);
            if (!(rowView instanceof LinearLayout row) || !seenRows.add(row)) {
                continue;
            }
            final TextView lineView = lineViews.get(i);
            final boolean right = lineView instanceof LyricsLineView llv && llv.isRightAligned();
            // Single centered rule shared with newLeadRow; in normal mode this is lineCentered.
            final boolean lineCentered = lineView instanceof LyricsLineView llv2 && llv2.isCentered();
            final boolean centered = isCenteredForLayout(lineCentered, centerMode);
            applyDuetRowPadding(row, right, centered || !duet, inset);
            // The tag row cancels the row padding so the agent tag aligns with the section tag
            // at the container edge instead of the duet inset.
            for (int c = 0; c < row.getChildCount(); c++) {
                View child = row.getChildAt(c);
                if (child instanceof FrameLayout
                        && child.getLayoutParams() instanceof LinearLayout.LayoutParams tagLp) {
                    final int negLeft = -row.getPaddingLeft();
                    final int negRight = -row.getPaddingRight();
                    if (tagLp.leftMargin != negLeft || tagLp.rightMargin != negRight) {
                        tagLp.leftMargin = negLeft;
                        tagLp.rightMargin = negRight;
                        child.setLayoutParams(tagLp);
                    }
                    break;
                }
            }
            // Rows stay inside the lyrics container (the split pane's width), never stretched
            // over the cover or the panel.
            if (row.getLayoutParams() instanceof LinearLayout.LayoutParams lp
                    && (lp.leftMargin != 0 || lp.rightMargin != 0)) {
                lp.leftMargin = 0;
                lp.rightMargin = 0;
                row.setLayoutParams(lp);
            }
            final TextView agentTag = agentTags.get(i);
            if (agentTag != null && agentTag.getLayoutParams() instanceof FrameLayout.LayoutParams lp) {
                applyAgentTagMargins(lp);
                agentTag.setLayoutParams(lp);
            }
            if (i < sectionTags.size() && sectionTags.get(i) != null) {
                applyTagMetrics(sectionTags.get(i));
            }
            if (agentTag != null) {
                applyTagMetrics(agentTag);
            }
        }
    }

    private int currentDuetSideInset() {
        int width = getWidth();
        if (width <= 0) {
            width = getResources().getDisplayMetrics().widthPixels;
        }
        return LyricsLayoutCalc.duetSideInsetPx(width, Dim.dp(24));
    }

    /** Single rule for whether a line's row is centered (not inset). In normal mode this is lineCentered. */
    private static boolean isCenteredForLayout(boolean lineCentered, boolean centerMode) {
        return centerMode || (!Settings.isAlignmentSameSide() && lineCentered);
    }

    private static void applyDuetRowPadding(LinearLayout row, boolean isRightAligned,
                                            boolean centered, int inset) {
        final int side = centered ? 0 : inset;
        row.setPadding(isRightAligned ? side : 0, Dim.dp(2), isRightAligned ? 0 : side, Dim.dp(2));
    }

    /**
     * Agent tags stay flush with the lyrics content edge. A duet inset pushed the pill outside the
     * container, where an ancestor clipped it, so the margins are always zeroed instead.
     */
    private static void applyAgentTagMargins(FrameLayout.LayoutParams lp) {
        lp.leftMargin = 0;
        lp.rightMargin = 0;
        lp.setMarginStart(0);
        lp.setMarginEnd(0);
    }

    /** Touches this close around the view also count as on it. */
    private static boolean isTouchInsideView(View v, MotionEvent event) {
        if (v.getVisibility() != VISIBLE) {
            return false;
        }
        final int slop = Dim.dp16;
        float x = event.getX();
        float y = event.getY();
        return x >= (v.getLeft() - slop) && x <= (v.getRight() + slop)
                && y >= (v.getTop() - slop) && y <= (v.getBottom() + slop);
    }

    /** Panel coordinates, so a view moved into the button row still matches. */
    boolean isTouchInside(View v, MotionEvent event, int slop) {
        if (v.getVisibility() != VISIBLE) {
            return false;
        }
        int[] panelPos = new int[2];
        getLocationInWindow(panelPos);
        int[] viewPos = new int[2];
        v.getLocationInWindow(viewPos);
        float left = viewPos[0] - panelPos[0];
        float top = viewPos[1] - panelPos[1];
        float x = event.getX();
        float y = event.getY();
        return x >= left - slop && x <= left + v.getWidth() + slop
                && y >= top - slop && y <= top + v.getHeight() + slop;
    }

    /** Touches on the jump button are its alone, and never start a scroll or an offset drag. */
    private boolean isTouchOnJumpButton(MotionEvent event) {
        return isTouchInside(jumpToCurrentView, event, Dim.dp16)
                || fullscreenController.isTouchInsideButton(event);
    }

    private boolean isTouchOnOffsetBar(MotionEvent event) {
        return offsetSliderBarView.getVisibility() == VISIBLE
                && isTouchInsideView(offsetSliderBarView, event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!isTouchOnJumpButton(event)) {
            trackScrollDrag(event);
        }
        return super.dispatchTouchEvent(event);
    }

    private void trackScrollDrag(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                touchDownX = event.getX();
                touchDownY = event.getY();
                followState.setDraggingScroll(false);
            }
            case MotionEvent.ACTION_MOVE -> {
                final float dx = Math.abs(event.getX() - touchDownX);
                final float dy = Math.abs(event.getY() - touchDownY);
                if (dy > touchSlop && dy > dx * 1.2f) {
                    followState.setDraggingScroll(true);
                    startBrowsing();
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    followState.setDraggingScroll(false);
        }
    }

    /**
     * The user scrolls the lyrics by hand: auto scrolling backs off for a while, and every line
     * shows alike with a button to jump back.
     */
    private void startBrowsing() {
        scrollEngine.reset();
        if (isShareSelectionMode) {
            followState.enterBrowsing();
            handler.removeCallbacks(resumeFollowRunnable);
            return;
        }
        final boolean wasBrowsing = followState.isBrowsing();
        followState.noteUserScroll(SystemClock.uptimeMillis() + MANUAL_SCROLL_PAUSE_MILLISECONDS);
        if (!wasBrowsing) {
            showJumpToCurrentButton();
            updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, false);
        }
        handler.removeCallbacks(resumeFollowRunnable);
        handler.postDelayed(resumeFollowRunnable, MANUAL_SCROLL_PAUSE_MILLISECONDS);
    }

    private void handleOffsetGesture(MotionEvent event) {
        offsetGestureDetector.onTouchEvent(event);
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            finishOffsetAdjustment();
        }
    }

    private boolean isTouchOnShareSelectionBar(MotionEvent event) {
        if (shareSelectionBar.getVisibility() != VISIBLE) {
            return false;
        }
        float x = event.getX();
        float y = event.getY();
        return x >= shareSelectionBar.getLeft() && x <= shareSelectionBar.getRight()
                && y >= shareSelectionBar.getTop() && y <= shareSelectionBar.getBottom();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && fullscreenController.isFullscreen()) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                fullscreenController.onBackPressed();
            }
            return true;
        }
        if (isShareSelectionMode && event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled() && !shareExportInProgress) {
                exitShareSelectionMode();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (offsetState.isOffsetAdjusting()) {
            handleOffsetGesture(event);
            return true;
        }
        if (isTouchOnJumpButton(event) || isTouchOnShareSelectionBar(event)
                || isTouchOnOffsetBar(event)) {
            return false;
        }
        if (!isShareSelectionMode) {
            handleOffsetGesture(event);
        }
        return offsetState.isOffsetAdjusting() || super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (offsetState.isOffsetAdjusting()) {
            handleOffsetGesture(event);
            return true;
        }
        return super.onTouchEvent(event);
    }

    /** The guard keeps a plain tap from writing what no drag ever changed. */
    private void finishOffsetAdjustment() {
        if (!offsetState.finishOffsetAdjustment()) {
            return;
        }
        LyricsManager.getInstance().persistTemporaryOffsetMs();
        applyOffsetUi();
    }

    private void applyOffsetUi() {
        final int offsetMs = LyricsManager.getInstance().getTemporaryOffsetMs();
        final OffsetModeState.Ui ui = offsetState.ui(offsetMs != 0);
        final boolean wasButtonRowHiddenForOffset = offsetState.isButtonRowHiddenForOffset();

        offsetRulerView.animate().cancel();
        offsetSliderBarView.animate().cancel();

        if (ui.showRuler()) {
            offsetRulerView.setOffsetMs(offsetMs);
            if (offsetRulerView.getVisibility() != VISIBLE) {
                offsetRulerView.setAlpha(0f);
                offsetRulerView.setVisibility(VISIBLE);
                offsetRulerView.animate().alpha(1f).setDuration(200).start();
            } else {
                offsetRulerView.setAlpha(1f);
            }
        } else if (offsetRulerView.getVisibility() != GONE) {
            offsetRulerView.setAlpha(0f);
            offsetRulerView.setVisibility(GONE);
        }

        if (ui.showHint()) {
            offsetSliderBarView.bringToFront();
            if (offsetSliderBarView.getVisibility() != VISIBLE) {
                offsetSliderBarView.setAlpha(0f);
                offsetSliderBarView.setVisibility(VISIBLE);
                offsetSliderBarView.animate().alpha(1f).setDuration(200).start();
            } else {
                offsetSliderBarView.setAlpha(1f);
            }
            if (buttonRow.getVisibility() == VISIBLE && offsetState.hideButtonRowForOffset()) {
                buttonRow.setVisibility(GONE);
            }
        } else {
            if (offsetSliderBarView.getVisibility() != GONE) {
                offsetSliderBarView.setAlpha(0f);
                offsetSliderBarView.setVisibility(GONE);
            }
            if (wasButtonRowHiddenForOffset) {
                offsetState.restoreButtonRowAfterOffset();
                restoreButtonRowAfterOffsetUi();
            }
        }
    }

    private void restoreButtonRowAfterOffsetUi() {
        if (fullscreenController.isFullscreen()) {
            restoreButtonRowAfterFullscreen();
        } else if (!isShareSelectionMode && transcribePromptView.getVisibility() != VISIBLE) {
            updateButtonRowVisibility();
        }
    }

    private void restoreOffsetRulerIfNeeded() {
        applyOffsetUi();
    }

    private void hideTemporaryOffsetUi() {
        offsetState.cancelOffsetAdjustment();
        stopSbRecording();
        applyOffsetUi();
    }

    private void onOffsetLabelClicked() {
        LyricsManager manager = LyricsManager.getInstance();
        if (offsetState.isRecording()) {
            final long endMs = manager.getVideoPositionMs();
            final OffsetModeState.Recording recording = stopSbRecording();
            applyOffsetUi();
            if (recording == null || recording.videoId() == null
                    || !Settings.LYRICS_SB_MATCHING.get()) {
                return;
            }
            String videoId = recording.videoId();
            long startMs = recording.startMs();
            long stopMs = endMs;
            if (stopMs < startMs) {
                final long swap = startMs;
                startMs = stopMs;
                stopMs = swap;
            }
            Context context = getContext();
            if (context == null) {
                return;
            }
            SponsorBlockMusicSubmitDialog.show(context, videoId, startMs, stopMs,
                    offsetRulerView::setOffsetMs, this::applyOffsetUi);
            return;
        }
        if (!Settings.LYRICS_SB_MATCHING.get()) {
            return;
        }
        String videoId = manager.skipSegmentsVideoId();
        if (videoId == null) {
            toastError(str("morphe_music_lyrics_sb_no_video"));
            return;
        }
        offsetState.startRecording(videoId, manager.getVideoPositionMs());
        handler.removeCallbacks(recordTickRunnable);
        offsetRulerView.setRecordTimeMs(offsetState.recordingStartMs());
        applyOffsetUi();
        handler.post(recordTickRunnable);
    }

    private OffsetModeState.Recording stopSbRecording() {
        final OffsetModeState.Recording recording = offsetState.stopRecording();
        if (recording == null) {
            return null;
        }
        handler.removeCallbacks(recordTickRunnable);
        offsetRulerView.setRecordTimeMs(null);
        return recording;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            LyricsManager.getInstance().addListener(this);
            scrollEngine.attach();
            applyBackground();
            applyTextColorForCurrentState();
            handler.removeCallbacks(ticker);
            handler.post(ticker);
        } catch (Exception ex) {
            Logger.printException(() -> "onAttachedToWindow failure", ex);
        }
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        handler.removeCallbacks(ticker);
        if (visibility == VISIBLE && isAttachedToWindow()) {
            handler.post(ticker);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        fullscreenController.onConfigurationChanged();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        try {
            if (pendingAnchorScroll != null) {
                linesContainer.getViewTreeObserver().removeOnPreDrawListener(pendingAnchorScroll);
                pendingAnchorScroll = null;
            }
            setKeepScreenOn(false);
            fullscreenController.onDetached();
            footerBlur.cancel();
            scrollEngine.cleanup();
            LyricsManager.getInstance().removeListener(this);
            handler.removeCallbacksAndMessages(null);
            cachedRawTimingsLyrics = null;
            cachedRawWordTimings = null;
            stopSbRecording();
            LyricsManager.getInstance().persistTemporaryOffsetMs();
            offsetRulerView.setVisibility(GONE);
            if (!LyricsPanelInstaller.isOtherPanelForeground()) {
                restoreHiddenSiblings();
            }
            LyricsPanelInstaller.onPanelDetached(this);
        } catch (Exception ex) {
            Logger.printException(() -> "onDetachedFromWindow failure", ex);
        }
    }

    @Override
    public void onLyricsChanged(LyricsManager.State state, @Nullable Lyrics newLyrics) {
        try {
            // Bracketed background vocals get lines of their own here, for this panel only. The
            // same lyrics arriving again map to the same split, which the checks below rely on.
            if (newLyrics != null && !newLyrics.isEmpty()) {
                if (newLyrics == lastRawInputLyrics && lyrics != null) {
                    newLyrics = lyrics;
                } else if (newLyrics != lyrics) {
                    lastRawInputLyrics = newLyrics;
                    if (Settings.LYRICS_SPLIT_BACKGROUND.get()) {
                        newLyrics = LyricsBracketSplitter.apply(newLyrics);
                    }
                }
            } else {
                lastRawInputLyrics = null;
            }
            // Refresh keeps the current rendering (including scroll and translations)
            // until a replacement arrives.
            if (state == LyricsManager.State.LOADING && newLyrics == lyrics
                    && newLyrics != null && !newLyrics.isEmpty()) {
                return;
            }
            if (state == LyricsManager.State.LOADED && newLyrics == lyrics
                    && newLyrics != null && !newLyrics.isEmpty()) {
                if (refreshInProgress) {
                    refreshInProgress = false;
                    handler.removeCallbacks(refreshLabelResetRunnable);
                    updateRefreshLabel();
                }
                return;
            }
            if (state == LyricsManager.State.LOADED && newLyrics != null
                    && lyrics != null && newLyrics != lyrics && !newLyrics.isEmpty()
                    && sameLinesExceptSongPart(lyrics, newLyrics)
                    && applySectionLabelsInPlace(newLyrics)) {
                return;
            }

            TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
            if (track != lastKnownTrack) {
                lastKnownTrack = track;
                refreshInProgress = false;
                handler.removeCallbacks(refreshLabelResetRunnable);
                updateRefreshLabel();
                // The auto swatch follows the artwork of the song now playing, so extract it
                // here instead of waiting for the share panel to be opened.
                Utils.runOnBackgroundThread(() -> {
                    LyricsPaletteCache.refresh();
                    Utils.runOnMainThread(LyricsBackgroundStyle::notifyStyleChanged);
                });
            }
            lyrics = newLyrics;
            highlightedIndex = -1;
            primaryActiveIndex = -1;
            previousPrimaryActiveIndex = -1;
            activeIndicesSet.clear();
            previousActiveSet.clear();
            lastOverlayIndex = -1;
            followState.setLastScrollTarget(-1);
            seekState.reset();
            seekState.markSeekPending();
            followState.setUserScrollUntilUptimeMs(0L);
            followState.setBrowsing(false);
            handler.removeCallbacks(resumeFollowRunnable);
            handler.removeCallbacks(updateTranslateLabelRunnable);
            handler.removeCallbacks(updateRomanizeLabelRunnable);
            LyricsManager.getInstance().persistTemporaryOffsetMs();
            stopSbRecording();
            offsetState.cancelOffsetAdjustment();
            applyOffsetUi();
            // An in-flight callback from the previous track drops out on its id.
            invalidateTranslate();
            invalidateRomanize();
            clearTranslatedData();
            clearRomanizedData();
            stashedTranslation = null;
            stashedRomanization = null;
            // A transcription in flight belongs to the track that just left.
            transcribeRequestId++;
            transcribeBusy = false;
            rubyRequestId++;
            QuickLRCClient.cancel();
            pendingAlignment = null;
            pendingAlignmentTrack = null;
            updateTranscribeAffordances();
            applyModeEvent(OnlyModeState.Event.TRACK_CHANGED);
            updateFooter();
            updateSessionMainLine();

            switch (state) {
                case LOADING:
                    dynamicBackgroundView.setVideoId(VideoInformation.getVideoId());
                    if (newLyrics == null || newLyrics.isEmpty()) {
                        showLoading();
                    } else {
                        showLyrics(newLyrics);
                    }
                    setOverlayVisible(true);
                    break;
                case LOADED:
                    if (newLyrics == null || newLyrics.isEmpty()) {
                        setOverlayVisible(false);
                        if (refreshInProgress) {
                            refreshInProgress = false;
                            updateRefreshLabel();
                        }
                    } else {
                        dynamicBackgroundView.setVideoId(VideoInformation.getVideoId());
                        rawLyrics = newLyrics;
                        // Ruby follows the romanization, so readings are only made when one is on.
                        if (LyricsAvailability.ruby()
                                && (Settings.LYRICS_ROMANIZE.get() || Settings.LYRICS_ROMANIZE_ONLY.get())) {
                            applyRuby();
                            newLyrics = lyrics;
                        } else {
                            showLyrics(newLyrics);
                        }
                        setOverlayVisible(true);
                        if (LyricsAvailability.translation()) {
                            if (Settings.LYRICS_TRANSLATE_ONLY.get()) {
                                requestTranslateOnly(newLyrics);
                            } else if (Settings.LYRICS_TRANSLATE.get()) {
                                onTranslateClicked();
                            }
                        }
                        if (LyricsAvailability.romanization()) {
                            if (Settings.LYRICS_ROMANIZE_ONLY.get()) {
                                requestRomanizeOnly(newLyrics);
                            } else if (Settings.LYRICS_ROMANIZE.get()
                                    && !LyricsRequests.isRomanizationOff()) {
                                onRomanizeClicked();
                            }
                        }
                        if (refreshInProgress) {
                            refreshInProgress = false;
                            flashButtonLabel(refreshView,
                                    str("morphe_music_lyrics_refreshed"),
                                    refreshLabelResetRunnable, 1500);
                        }
                    }
                    break;
                case NOT_FOUND:
                case ERROR:
                case IDLE:
                default:
                    clearLines();
                    if (refreshInProgress) {
                        refreshInProgress = false;
                        updateRefreshLabel();
                    }
                    if (state != LyricsManager.State.ERROR && showTranscribePrompt()) {
                        // There is nothing to show but a way to get some, so the panel stays
                        // open around it instead of handing the screen back to the app.
                        setOverlayVisible(true);
                        showOnlyRefreshButton();
                    } else {
                        hideTranscribePrompt();
                        setOverlayVisible(false);
                    }
                    break;
            }
            if (newLyrics != null && !newLyrics.isEmpty()) {
                handler.removeCallbacks(ticker);
                handler.post(ticker);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onLyricsChanged failure", ex);
        }
    }

    @Override
    public void onSectionDetectionStateChanged() {
        updateSectionButton();
    }

    @Override
    public void onTemporaryOffsetChanged(int offsetMs) {
        if (offsetState.isOffsetAdjusting()) {
            return;
        }
        offsetRulerView.setOffsetMs(offsetMs);
        applyOffsetUi();
    }

    private static boolean sameLinesExceptSongPart(Lyrics a, Lyrics b) {
        return sameLineStructure(a, b, true);
    }

    static boolean sameLineStructure(Lyrics a, Lyrics b, boolean matchWords) {
        List<LyricsLine> left = a.lines();
        List<LyricsLine> right = b.lines();
        if (left.size() != right.size() || a.synced() != b.synced()
                || !Objects.equals(a.agentNames(), b.agentNames())) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            LyricsLine x = left.get(i);
            LyricsLine y = right.get(i);
            if (x.startTimeMs() != y.startTimeMs() || x.endTimeMs() != y.endTimeMs()
                    || !Objects.equals(x.text(), y.text())
                    || (matchWords && !Objects.equals(x.words(), y.words()))
                    || !Objects.equals(x.agentId(), y.agentId())
                    || x.isDuet() != y.isDuet() || x.isBG() != y.isBG()) {
                return false;
            }
        }
        return true;
    }

    private boolean applySectionLabelsInPlace(Lyrics newLyrics) {
        List<LyricsLine> newLines = newLyrics.lines();
        if (lineRows.size() != newLines.size() || lineViews.size() != newLines.size()
                || sectionTags.size() != newLines.size()
                || agentTags.size() != newLines.size()) {
            return false;
        }

        Context context = getContext();
        final boolean showSection = Settings.LYRICS_SHOW_SECTION.get();
        String previousLeadSongPart = null;
        try {
            for (int i = 0; i < newLines.size(); i++) {
                LyricsLine line = newLines.get(i);
                TextView agentTag = agentTags.get(i);
                if (agentTag != null && !(agentTag.getParent() instanceof FrameLayout)) {
                    return false;  // bail out before touching any row
                }
                String songPart = sectionLabel(line);
                final boolean opensSection = !line.isBG()
                        && songPart != null && !songPart.isEmpty()
                        && !songPart.equals(previousLeadSongPart);
                if (!line.isBG()) {
                    previousLeadSongPart = songPart;
                }

                TextView builtTag = sectionTags.get(i);
                if (opensSection && builtTag != null) {
                    builtTag.setText(songPart);
                    continue;
                }
                if (opensSection) {
                    TextView tag = createSectionTag(context, songPart);
                    if (tag == null) {
                        continue;
                    }
                    applyTagMetrics(tag);
                    boolean isRight = (lineViews.get(i) instanceof LyricsLineView llv)
                            ? llv.isRightAligned()
                            : ((lineViews.get(i).getGravity()
                                & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK) == Gravity.END);
                    if (agentTag != null && agentTag.getParent() instanceof FrameLayout existingTagRow) {
                        existingTagRow.addView(tag, tagLayoutParams(isRight));
                    } else {
                        FrameLayout tagRow = new FrameLayout(context);
                        tagRow.setClipChildren(false);
                        tagRow.addView(tag, tagLayoutParams(isRight));
                        asRow(lineRows.get(i)).addView(tagRow, 0, tagRowLayoutParams(i, showSection));
                    }
                    sectionTags.set(i, tag);
                    // Fade the label, never the whole row: a row stuck at alpha 0 hides every tag in it.
                    tag.setAlpha(0f);
                    tag.animate().alpha(1f).setDuration(SECTION_TAG_FADE_IN_MILLIS).start();
                } else if (builtTag != null) {
                    if (builtTag.getParent() instanceof FrameLayout existingTagRow) {
                        if (agentTag != null && agentTag.getParent() == existingTagRow) {
                            existingTagRow.removeView(builtTag);
                        } else {
                            asRow(lineRows.get(i)).removeView(existingTagRow);
                        }
                    }
                    sectionTags.set(i, null);
                } else {
                    continue;
                }
                GapLineView gap = gapLineViewsByLine.get(i);
                if (gap != null) {
                    gap.setHasTagBelow(showSection && (sectionTags.get(i) != null || agentTag != null));
                }
            }
            lyrics = newLyrics;
            lastBuiltLyrics = newLyrics;
            rawLyrics = newLyrics;
        } finally {
            // Agent metadata is unchanged (sameLineStructure checked it), but a reload can leave a
            // stale visibility on an agent tag; re-apply visibility/spacing even on an early out.
            applyShowSection();
        }
        return true;
    }

    private static ViewGroup asRow(View row) {
        return (ViewGroup) row;
    }

    /** Hides the built-in content along with showing this panel, so the two texts never overlap. */
    private void setOverlayVisible(boolean visible) {
        overlayState.setDesiredVisible(visible);
        applyOverlayVisibility();
    }

    /**
     * Reapplies the wanted state, because reopening the panel makes the app restore
     * its own content, and opening another engagement panel makes it take the same
     * container over, neither of which is a lyrics state change to react to.
     *
     * <p>Called when the panel on screen has just changed, so the cached answer from
     * before the change would keep the built-in lyrics visible until it expires.
     */
    public void syncOverlay() {
        overlayState.invalidateCache();
        applyOverlayVisibility();
    }

    private void applyOverlayVisibility() {
        final long now = SystemClock.uptimeMillis();
        if (overlayState.shouldRefresh(now)) {
            overlayState.refresh(LyricsPanelInstaller.isLyricsPanelOpen(),
                    LyricsPanelInstaller.isOtherPanelForeground(), now);
            LyricsPanelInstaller.updateKeepScreenOnInTab(this);
        }

        if (overlayState.isOtherPanelForeground()) {
            dismissForOtherPanel();
            return;
        }

        final boolean visible = overlayState.isEffectivelyVisible();
        final boolean wasVisible = getVisibility() == VISIBLE;
        setVisibility(visible ? VISIBLE : GONE);

        if (visible && !wasVisible) {
            animate().cancel();
            setAlpha(0f);
            animate().alpha(1f).setDuration(OVERLAY_FADE_DURATION_MILLISECONDS).start();
            onPanelReopened();
        } else if (!visible && wasVisible) {
            followState.setLastScrollTarget(-1);
            hideJumpToCurrentButton();
            resetTransientModes();
        }

        if (!(getParent() instanceof ViewGroup parent) || isFullscreen()) {
            return;
        }

        if (!visible) {
            restoreHiddenSiblings();
            return;
        }
        for (int i = 0; i < parent.getChildCount(); i++) {
            View sibling = parent.getChildAt(i);
            if (sibling == this
                    || sibling.getVisibility() != VISIBLE
                    || hiddenSiblings.contains(sibling)) {
                continue;
            }
            sibling.setVisibility(GONE);
            hiddenSiblings.add(sibling);
        }
    }

    void dismissForOtherPanel() {
        resetTransientModes();
        restoreHiddenSiblings();
        if (getParent() instanceof ViewGroup parent) {
            parent.removeView(this);
        }
        setVisibility(GONE);
    }

    /** Leaving the panel returns offset adjustment, SponsorBlock recording and sharing to normal. */
    private void resetTransientModes() {
        if (offsetState.isRecording()) {
            stopSbRecording();
        }
        offsetState.cancelOffsetAdjustment();
        hideTemporaryOffsetUi();
        exitShareSelectionMode();
    }

    /**
     * Shows the built-in views this panel hid, and only those, so that views the app
     * hides on its own and the content of a panel that took the container over are
     * left the way the app left them.
     */
    private void restoreHiddenSiblings() {
        for (View sibling : hiddenSiblings) {
            sibling.setVisibility(VISIBLE);
        }
        hiddenSiblings.clear();
    }

    private void showLoading() {
        clearLines();
        footerContainer.setVisibility(GONE);
        buttonRow.setVisibility(GONE);
        scrollView.setVisibility(GONE);
        progressBar.setVisibility(VISIBLE);
    }

    /** Re-enters the current line after a layout change, e.g. a fullscreen transition. */
    void recenterOnCurrentLineAfterLayout() {
        post(this::onPanelReopened);
    }

    private void onPanelReopened() {
        exitBrowsing();
        restoreOffsetRulerIfNeeded();
        seekState.markSeekPending();
        long nowPos = LyricsManager.getInstance().getPositionMs();
        seekState.noteLivePosition(nowPos);
        if (lyrics != null && lyrics.synced()) {
            GapInterval activeGi = getActiveGapInterval(nowPos);
            boolean inGapBreak = (activeGi != null && nowPos < activeGi.endMs());
            Set<Integer> activeSet = inGapBreak ? Collections.emptySet() : computeActiveLines(nowPos);
            int active = inGapBreak ? -1 : computePrimaryActiveIndex(activeSet, nowPos);
            if (active >= 0) {
                primaryActiveIndex = active;
                highlightedIndex = active;
                activeIndicesSet.clear();
                activeIndicesSet.addAll(activeSet);
            }
        }
        post(() -> {
            if (lyrics != null && !lineViews.isEmpty() && getVisibility() == VISIBLE) {
                jumpToPosition(nowPos);
            }
        });
    }

    /** Scrolls at once to the line, or the instrumental break, at this position. */
    private void jumpToPosition(long positionMs) {
        Lyrics current = lyrics;
        if (current == null) {
            return;
        }
        followState.setLastScrollTarget(-1);
        seekState.markSeekPending();
        GapInterval gap = getActiveGapInterval(positionMs);
        if (gap != null && positionMs < gap.endMs()) {
            GapLineView gv = gapLineViewsByLine.get(gap.beforeLineIndex());
            if (gv != null) {
                scrollToGapView(gv, true);
            }
        } else if (primaryActiveIndex >= 0) {
            scrollToActiveLine(primaryActiveIndex, true);
        } else if (current.synced() && !current.lines().isEmpty()) {
            scrollToActiveLine(0, true);
        }
        updateHighlight();
        updateWordSync(positionMs);
    }

    public void applyCurrentButtonSetting() {
        if (!Settings.LYRICS_SHOW_CURRENT_BUTTON.get()) {
            jumpToCurrentView.animate().cancel();
            jumpToCurrentView.setAlpha(0f);
            jumpToCurrentView.setVisibility(GONE);
        } else if (followState.isBrowsing()) {
            showJumpToCurrentButton();
        }
    }

    public void applyFullscreenButtonSetting() {
        fullscreenController.applySetting();
    }

    public void applyLandscapeCoverSetting() {
        fullscreenController.applyLandscapeCoverSetting();
    }

    public void applyCoverStyleSetting() {
        fullscreenController.applyCoverStyleSetting();
    }

    public void applyFullscreenTextColorSetting() {
        applyTextColorForCurrentState();
        applyTextSize();
    }

    public void applyDuetColorSettings() {
        updateDuetPaletteButtonVisibility();
        updateDuetPaletteButtonLook(LyricsDuetColors.isEnabled());
        applyLyricColors();
    }

    private boolean isDuetPaletteVisibleForCurrentLyrics() {
        return LyricsDuetColors.isDuetSong(lyrics)
                && (transcribePromptView == null || transcribePromptView.getVisibility() != VISIBLE);
    }

    private void updateDuetPaletteButtonVisibility() {
        if (duetPaletteView == null) {
            return;
        }
        duetPaletteView.setVisibility(isDuetPaletteVisibleForCurrentLyrics() ? VISIBLE : GONE);
        normalizeButtonRowSpacing();
        if (footerContainer != null && footerContainer.getVisibility() == VISIBLE) {
            updateButtonRowVisibility();
        }
    }

    private void updateDuetPaletteButtonLook(boolean active) {
        if (duetPaletteView == null) {
            return;
        }
        applyButtonAppearance(duetPaletteView, active);
    }

    private void onDuetPaletteClicked() {
        if (!isDuetPaletteVisibleForCurrentLyrics()) {
            return;
        }
        Settings.LYRICS_DUET_COLORS_ENABLED.save(!LyricsDuetColors.isEnabled());
        refreshDuetColors();
        flashDuetPaletteLabel();
    }

    private void onDuetPaletteLongPressed() {
        if (isDuetPaletteVisibleForCurrentLyrics()) {
            openDuetPaletteSheet();
            flashDuetPaletteLabel();
        }
    }

    private void flashDuetPaletteLabel() {
        flashButtonLabel(duetPaletteView, str("morphe_music_lyrics_duet_palette_flash"),
                duetPaletteLabelResetRunnable, DUET_PALETTE_FLASH_MS);
    }

    private void openDuetPaletteSheet() {
        LyricsDuetPaletteSheet.show(getContext(), lyrics, this::refreshDuetColors);
    }

    private void refreshDuetColors() {
        applyDuetColorSettings();
        refreshAgentTagColors();
        PlayerLiveLyricsView.onSettingsChanged(false);
    }

    private void applyChromeColors() {
        LyricsColors.invalidate();
        final int color = LyricsColors.lineTextColor();
        creditView.setTextColor(color);
        shareSelectionCountView.setTextColor(color);
        offsetSliderBarView.setTextColor(color);
        LyricsViewSupport.applyFooterStyle(footerView);
        LyricsViewSupport.applyFooterStyle(transcribePromptView);
        retintButton(translateView);
        retintButton(romanizeView);
        retintButton(dualPillView);
        retintButton(copyView);
        retintButton(duetPaletteView);
        retintButton(refreshView);
        retintButton(jumpToCurrentView);
        // The fullscreen button lives in the controller and is visible in both panel and
        // fullscreen states, so retint it on every pass instead of only when fullscreen.
        fullscreenController.retintButton();
        if (isFullscreen()) {
            fullscreenController.applyChromeColors();
        }
    }

    public void applyLyricColors() {
        applyChromeColors();
        applyLyricLayoutSettings();
    }

    /** Default/reset keeps the app background; an explicit surface solid background color can be used. */
    private int activeButtonForeground() {
        boolean fullscreen = isFullscreen();
        boolean solidActive = LyricsBackgroundStyle.savedSurfaceMode(fullscreen) == LyricsShareCardRenderer.BackgroundMode.SOLID_COLOR
                && LyricsBackgroundStyle.savedSurfaceColorSlot(fullscreen) != 0;
        return solidActive
                ? LyricsBackgroundStyle.surfaceSolidColor(fullscreen, ThemeUtils.getAppBackgroundColor())
                : ThemeUtils.getAppBackgroundColor();
    }

    void retintButton(@Nullable TextView button) {
        if (button == null || !(button.getBackground() instanceof GradientDrawable pill)) {
            return;
        }
        ColorStateList pillColor = pill.getColor();
        final int background = pillColor == null ? 0 : pillColor.getDefaultColor();
        final int foreground = background == ACTIVE_BUTTON_BG_COLOR
                ? activeButtonForeground() : LyricsColors.lineTextColor();
        LyricsViewSupport.setButtonColors(button, pill, button.getCompoundDrawablesRelative(),
                background, foreground);
    }

    private void showLyrics(Lyrics newLyrics) {
        try {
            applyBackground();
            applyTextColorOverrideForCurrentState();
            buildLyrics(newLyrics);
            applyChromeColors();
            fullscreenController.onLyricsChanged();
            updateSessionMainLine();
        } catch (Throwable ex) {
            Logger.printExceptionIfDebug(() -> "Debug: buildLyrics failure", ex);
        }
    }

    /**
     * Uses the taller elegant line metrics, so scripts with tall glyphs are not clipped.
     * Deprecated in Android 15 without a replacement for the older versions this still runs on.
     */
    @SuppressWarnings("deprecation")
    private static void setElegantTextHeight(Paint paint) {
        paint.setElegantTextHeight(true);
    }

    private static Paint createBaseLinePaint(android.content.res.Resources resources, float textSizeSp) {
        Paint paint = new Paint();
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSizeSp,
                resources.getDisplayMetrics()));
        LyricsViewSupport.applyLyricsBoldPaint(paint);
        setElegantTextHeight(paint);
        return paint;
    }

    @Nullable
    private boolean[] computeNearViewportMask(int count) {
        final int viewportH = scrollView.getHeight();
        final int containerH = linesContainer.getHeight();
        if (count <= 0 || viewportH <= 0 || containerH <= 0) {
            return null;
        }
        boolean[] nearViewport = new boolean[count];
        final int scrollY = scrollView.getScrollY();
        final int minVis = -viewportH / 4;
        final int maxVis = viewportH + viewportH / 4;
        for (int i = 0; i < count; i++) {
            View row = i < lineRows.size() ? lineRows.get(i) : null;
            if (row != null && row.getVisibility() != GONE) {
                int relTop = row.getTop() - scrollY;
                int relBottom = row.getBottom() - scrollY;
                nearViewport[i] = relBottom >= minVis && relTop <= maxVis;
            }
        }
        return nearViewport;
    }

    private InPlaceRowSignature currentInPlaceSignature(Lyrics targetLyrics) {
        boolean duetEnabled = LyricsDuetColors.isEnabled() && LyricsDuetColors.isDuetSong(targetLyrics);
        int duetHash = duetEnabled ? LyricsDuetColors.paletteSignature(targetLyrics) : 0;
        return new InPlaceRowSignature(
                currentTextSizeSp(),
                LyricsColors.lineTextColor(),
                Settings.LYRICS_TAP_TO_SEEK.get(),
                targetLyrics.synced(),
                Settings.LYRICS_SHOW_SECTION.get(),
                Settings.LYRICS_ALIGNMENT_MODE.get(),
                LyricsPresentation.isFormattingEnabled(),
                LyricsViewSupport.isRelaxScrollEnabled(),
                Settings.LYRICS_SPLIT_BACKGROUND.get(),
                duetEnabled,
                duetHash);
    }

    static boolean hasMatchingSongParts(Lyrics a, Lyrics b) {
        List<LyricsLine> left = a.lines();
        List<LyricsLine> right = b.lines();
        if (left.size() != right.size()) {
            return false;
        }
        for (int i = 0; i < left.size(); i++) {
            if (!Objects.equals(sectionLabel(left.get(i)), sectionLabel(right.get(i)))) {
                return false;
            }
        }
        return true;
    }

    private boolean canUpdateSameContentInPlace(
            Lyrics newLyrics, boolean sameContent, boolean contentInBuild) {
        if (!sameContent || contentInBuild || lastBuiltLyrics == null || lastBuiltInPlaceSignature == null) {
            return false;
        }
        if (lastBuiltLyrics != newLyrics && !sameLineStructure(lastBuiltLyrics, newLyrics, false)) {
            return false;
        }
        final int count = newLyrics.lines().size();
        if (count == 0
                || lineViews.size() != count
                || lineRows.size() != count
                || lineWordSpans.size() != count
                || lineReadingSpans.size() != count
                || lineOriginalStarts.size() != count
                || lineUnsungSpans.size() != count
                || lineIsBackground.size() != count
                || lastBuiltRightAligned == null
                || lastBuiltRightAligned.length != count) {
            return false;
        }
        if (!lastBuiltInPlaceSignature.equals(currentInPlaceSignature(newLyrics))) {
            return false;
        }
        if (!hasMatchingSongParts(lastBuiltLyrics, newLyrics)) {
            return false;
        }
        for (int i = 0; i < count; i++) {
            if (!(lineViews.get(i) instanceof LyricsLineView)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Updates existing {@link LyricsLineView} rows in-place on translation or romanization toggles
     * so unchanged row containers, gaps, tags, and animated word sweep caches are preserved without
     * tearing down and re-inflating the view hierarchy.
     */
    private void updateSameContentInPlace(
            Lyrics newLyrics,
            boolean preserveHidePosition,
            int preserveHideIndex,
            float preserveScreenY) {
        final int count = newLyrics.lines().size();
        final int generation = buildGeneration.incrementAndGet();
        scrollEngine.snapshotContainerFlips();
        final boolean[] nearViewport = computeNearViewportMask(count);
        lastBuiltLyrics = newLyrics;
        onlyModeState.setBuilt(onlyModeState.mode());
        initialBuildComplete = true;
        progressBar.setVisibility(GONE);
        hideTranscribePrompt();
        scrollView.setVisibility(VISIBLE);
        followState.setBrowsing(false);
        followState.setUserScrollUntilUptimeMs(0L);
        handler.removeCallbacks(resumeFollowRunnable);
        hideJumpToCurrentButton();

        final Paint baseLinePaint = createBaseLinePaint(getResources(), currentTextSizeSp());
        final boolean[] rightAligned = lastBuiltRightAligned != null
                ? lastBuiltRightAligned : new boolean[count];
        startLineBuilderPass(newLyrics, generation, onlyModeState.mode(), baseLinePaint,
                rightAligned, lineViews, nearViewport, false, preserveHidePosition,
                true, preserveHideIndex, preserveScreenY, true);

        showLyricsFooter(newLyrics);
        applyInitialLineHiding(newLyrics);

        final boolean blurInactive = Settings.LYRICS_BLUR_INACTIVE.get() && !followState.isBrowsing() && newLyrics.synced();
        animateCreditBlockLook(false, 4, 0L, !followState.isBrowsing(), newLyrics.synced(), blurInactive, true);

        // Section/agent tags are created while rows are built; apply the current show-section
        // state once the whole list exists so no rebuilt tag is left hidden or stale.
        applyShowSection();
    }

    private void buildLyrics(Lyrics newLyrics) {
        if (onlyModeState.mode() != onlyModeState.displayed() && !contentOutPending && !lineViews.isEmpty()) {
            onlyModeState.setDisplayed(onlyModeState.mode());
            fadeOutAndRebuild(newLyrics);
            return;
        }
        onlyModeState.setDisplayed(onlyModeState.mode());
        boolean preserveHidePosition = pendingHideAnchorIndex >= 0;
        int preserveHideIndex = pendingHideAnchorIndex;
        float preserveScreenY = pendingHideAnchorScreenY;
        clearPendingHideAnchor();
        final boolean sameContent = !lineRows.isEmpty() && (lastBuiltLyrics == newLyrics || preserveHidePosition
                || (lastBuiltLyrics != null && sameLineStructure(lastBuiltLyrics, newLyrics, false)));
        if (!preserveHidePosition && sameContent && newLyrics.synced()) {
            int anchorIdx = restoreAnchorIndex(-1);
            if (anchorIdx >= 0 && anchorIdx < lineRows.size() && anchorIdx < lineViews.size()
                    && lineRows.get(anchorIdx).getHeight() > 0) {
                View row = lineRows.get(anchorIdx);
                TextView child = lineViews.get(anchorIdx);
                preserveHideIndex = anchorIdx;
                preserveScreenY = row.getTop() + row.getTranslationY()
                        + child.getTop() + child.getTranslationY()
                        + mainLineOffset(child) - scrollView.getScrollY();
                preserveHidePosition = true;
            }
        }
        final int prevCount = sameContent
                ? Math.min(lineViews.size(), newLyrics.lines().size()) : 0;
        final boolean contentInBuild =
                onlyModeState.mode() != OnlyModeState.Mode.NONE || wholeFadeNextBuild;
        wholeFadeNextBuild = false;
        LyricsColors.invalidate();
        if (canUpdateSameContentInPlace(newLyrics, sameContent, contentInBuild)) {
            updateSameContentInPlace(newLyrics, preserveHidePosition,
                    preserveHidePosition ? preserveHideIndex : -1, preserveScreenY);
            return;
        }
        List<TextView> prevViews = sameContent
                ? new ArrayList<>(lineViews) : Collections.emptyList();
        List<List<WordTiming>> prevSpans = sameContent
                ? new ArrayList<>(lineWordSpans) : Collections.emptyList();
        final int prevHighlighted = highlightedIndex;
        final int prevPrimaryActive = primaryActiveIndex;
        final int prevPrevPrimaryActive = previousPrimaryActiveIndex;
        final Set<Integer> prevActiveSet = sameContent
                ? new TreeSet<>(activeIndicesSet) : Collections.emptySet();
        final Set<Integer> prevPreviousActiveSet = sameContent
                ? new HashSet<>(previousActiveSet) : Collections.emptySet();
        final boolean prevIsBrowsing = sameContent && followState.isBrowsing();
        final long prevUserScrollUntil = sameContent ? followState.userScrollUntilUptimeMs() : 0L;
        final int prevScrollTarget = sameContent ? followState.lastScrollTarget() : -1;
        boolean[] nearViewport = null;
        if (sameContent && prevCount > 0) {
            scrollEngine.snapshotContainerFlips();
            nearViewport = computeNearViewportMask(prevCount);
        }
        final boolean preserveReusableCaches = sameContent && !contentInBuild;
        if (preserveReusableCaches) {
            for (TextView tv : prevViews) {
                if (tv instanceof LyricsLineView pv) {
                    pv.stashSyllableCacheForReuse();
                }
            }
        }
        lastBuiltLyrics = newLyrics;
        clearLines(preserveReusableCaches);
        initialBuildComplete = sameContent || preserveHidePosition;
        if (sameContent || preserveHidePosition) {
            followState.setBrowsing(prevIsBrowsing);
            followState.setUserScrollUntilUptimeMs(prevUserScrollUntil);
            primaryActiveIndex = prevPrimaryActive;
            previousPrimaryActiveIndex = prevPrevPrimaryActive;
            highlightedIndex = prevHighlighted;
            activeIndicesSet.addAll(prevActiveSet);
            previousActiveSet.addAll(prevPreviousActiveSet);
            followState.setLastScrollTarget(prevScrollTarget);
        }
        progressBar.setVisibility(GONE);
        hideTranscribePrompt();
        scrollView.setVisibility(VISIBLE);
        updateLinesContainerPadding();

        final int generation = buildGeneration.get();
        LineRowBuilder rows = new LineRowBuilder(newLyrics, contentInBuild, preserveHidePosition,
                prevCount, prevViews, prevSpans, prevActiveSet, prevHighlighted);
        isDuetSong = rows.isDuetSong;
        post(this::refreshRowGeometry);
        onlyModeState.setBuilt(rows.onlySnap);
        lastBuiltInPlaceSignature = (rows.onlySnap == OnlyModeState.Mode.NONE && !contentInBuild)
                ? currentInPlaceSignature(newLyrics) : null;
        lastBuiltRightAligned = rows.lineRightAligned;

        if (rows.isSynced) {
            gapIntervals.addAll(LyricsLayoutCalc.buildGapIntervals(newLyrics.lines(), rows.isSecFlags, rows.lineRightAligned));
        }

        // The highlight of a line before a break with its own dots does not reach into the break.
        Set<Integer> manualGaps = new HashSet<>();
        for (GapInterval gi : gapIntervals) {
            if (gi.beforeLineIndex() > 0) {
                manualGaps.add(gi.beforeLineIndex() - 1);
            }
        }
        retimedLyrics = LyricsRetiming.retimeLyrics(newLyrics.lines(), manualGaps, rows.isSecFlags);
        retimedAdjustedEndMax = LyricsRetiming.buildAdjustedEndMaxByIndex(retimedLyrics);

        final int lineTotalCount = newLyrics.lines().size();
        for (int i = 0; i < lineTotalCount; i++) {
            rows.addLine(i);
        }
        if (preserveReusableCaches) {
            for (TextView tv : prevViews) {
                if (tv instanceof LyricsLineView pv) {
                    pv.releasePendingReusableCache();
                }
            }
        }
        if (sameContent) {
            scrollEngine.restoreContainerFlips();
        }

        initialBuildComplete = true;

        startLineBuilderPass(newLyrics, generation, rows.onlySnap, rows.baseLinePaint,
                rows.lineRightAligned, prevViews, nearViewport, contentInBuild, preserveHidePosition,
                sameContent, preserveHidePosition ? preserveHideIndex : -1, preserveScreenY, false);

        showLyricsFooter(newLyrics);

        applyInitialLineHiding(newLyrics);

        final boolean blurInactive = Settings.LYRICS_BLUR_INACTIVE.get() && !followState.isBrowsing() && newLyrics.synced();
        animateCreditBlockLook(false, 4, 0L, !followState.isBrowsing(), newLyrics.synced(), blurInactive, true);

        // Section/agent tags are created while rows are built; apply the current show-section
        // state once the whole list exists so no rebuilt tag is left hidden or stale.
        applyShowSection();
    }

    /**
     * Builds the rows of the lines of one build of the lyrics, one line at a time. Holds what
     * every line of the build reads, and the lead row that background vocals are added to.
     */
    private final class LineRowBuilder {
        final Lyrics newLyrics;
        final Context context;
        final int textSize;
        final int foregroundColor;
        final boolean lineGestures;
        final boolean tapToSeek;
        final boolean isSynced;
        final Paint baseLinePaint;
        final OnlyModeState.Mode onlySnap;
        final boolean[] isSecFlags;
        final boolean[] lineRightAligned;
        final boolean isDuetSong;
        final int duetSideInset;
        final boolean contentInBuild;
        final boolean preserveHidePosition;
        final int prevCount;
        final List<TextView> prevViews;
        final List<List<WordTiming>> prevSpans;
        final Set<Integer> prevActiveSet;
        final int prevHighlighted;

        @Nullable
        String previousLeadSongPart;
        @Nullable
        String previousLeadAgentId;
        final LyricsDuetColors.DuetPlan duetPlan;
        LinearLayout currentParentRow;
        int currentParentIdx = -1;
        int curParentForAlign = -1;

        LineRowBuilder(Lyrics newLyrics, boolean contentInBuild, boolean preserveHidePosition,
                       int prevCount, List<TextView> prevViews,
                       List<List<WordTiming>> prevSpans,
                       Set<Integer> prevActiveSet, int prevHighlighted) {
            this.newLyrics = newLyrics;
            this.contentInBuild = contentInBuild;
            this.preserveHidePosition = preserveHidePosition;
            this.prevCount = prevCount;
            this.prevViews = prevViews;
            this.prevSpans = prevSpans;
            this.prevActiveSet = prevActiveSet;
            this.prevHighlighted = prevHighlighted;

            context = getContext();
            textSize = currentTextSizeSp();
            foregroundColor = LyricsColors.lineTextColor();
            duetPlan = LyricsDuetColors.activePlanFor(newLyrics);
            lineGestures = Settings.LYRICS_TAP_TO_SEEK.get();
            tapToSeek = newLyrics.synced() && lineGestures;
            isSynced = newLyrics.synced();
            baseLinePaint = createBaseLinePaint(getResources(), textSize);

            onlySnap = onlyModeState.mode();
            isSecFlags = LyricsSectionTags.secondaryLineFlags(newLyrics.lines());
            lineRightAligned = LyricsLayoutCalc.rightAlignedLines(newLyrics.lines(), isSecFlags);
            boolean duet = false;
            if (!Settings.isAlignmentSameSide() && !Settings.isAlignmentCenter()) {
                for (LyricsLine l : newLyrics.lines()) {
                    if (l.isDuet()) {
                        duet = true;
                        break;
                    }
                }
            }
            isDuetSong = duet;
            duetSideInset = currentDuetSideInset();
        }

        /** Adds the view of a line, to a row of its own or to its lead line's row. */
        void addLine(int i) {
            if (!isSecFlags[i]) {
                curParentForAlign = i;
            }
            LyricsLine line = newLyrics.lines().get(i);
            final boolean isSec = isSecFlags[i] && currentParentRow != null;
            final boolean isRightAligned = lineRightAligned[i];

            if (isSynced && !isSec) {
                addGapViewBefore(context, i, tapToSeek);
            }

            LyricsLineView prevView = i < prevCount
                    && prevViews.get(i) instanceof LyricsLineView pv ? pv : null;
            final boolean reusePrevious = prevView != null && !contentInBuild;
            List<WordTiming> gapTimings = reusePrevious
                    && i < prevSpans.size()
                    ? prevSpans.get(i) : Collections.emptyList();
            lineWordSpans.add(reusePrevious ? gapTimings : new ArrayList<>());
            lineReadingSpans.add(Collections.emptyList());

            LyricsLineView lineView = new LyricsLineView(context);
            final int duetColor = duetPlan.colorForLine(i);
            lineView.setCustomBaseColor(duetColor);
            lineView.setScrollEngine(scrollEngine);
            lineView.setSeekState(seekState);
            lineView.setSecondary(isSec);
            lineView.setIsRightAligned(isRightAligned);
            lineView.setIsCentered(Settings.isAlignmentCenter()
                    || (!Settings.isAlignmentSameSide()
                    && (isSec && curParentForAlign >= 0
                    ? newLyrics.lines().get(curParentForAlign).isCentered()
                    : line.isCentered())));
            // Plain text first so the panel paints immediately; the karaoke spans are added on a
            // background thread (see the LINE_BUILDER_EXECUTOR pass below). A hide rebuild keeps
            // the surviving regions so its first frame matches the shrunken layout exactly, and a
            // same-content rebuild reuses the previous row so toggles never blink existing text.
            int gapOrigStart = 0;
            if (reusePrevious) {
                lineView.transReveal = prevView.transReveal;
                lineView.romaReveal = prevView.romaReveal;
                lineView.transScaleProgress = prevView.transScaleProgress;
                lineView.romaScaleProgress = prevView.romaScaleProgress;
                lineView.positionMs = prevView.positionMs;
                lineView.allSung = prevView.allSung;
                lineView.copyInnerFlipsFrom(prevView);
                lineView.adoptPendingReusableCache(prevView);
            }
            if (preserveHidePosition && !reusePrevious) {
                LyricsSpanBuilder.BuildResult result;
                if (LyricsPresentation.isFormattingEnabled()) {
                    LyricsSpanBuilder.PresentedLine presentation = presentRawLine(newLyrics, line,
                            i, onlySnap, baseLinePaint, isRightAligned, duetColor);
                    result = presentation.display();
                    gapTimings = presentation.words();
                    gapOrigStart = presentation.originalStart();
                    lineWordSpans.set(i, gapTimings);
                    lineReadingSpans.set(i, Collections.emptyList());
                } else {
                    result = LyricsSpanBuilder.buildLineText(line, gapTimings, i,
                            perWordRomaji, romanizedLines, translatedLines, onlyModeState.mode(),
                            baseLinePaint, isRightAligned, romanizedFromEmbedded, duetColor);
                    gapOrigStart = result.originalStart();
                }
                lineView.setText(result.text());
                lineView.setTranslationBounds(result.transStart(), result.transEnd());
                lineView.setRomanizationBounds(result.romaStart(), result.romaEnd(),
                        result.readingSpans() != null && !result.readingSpans().isEmpty(),
                        result.showSyllableRomanization());
                lineView.setRubyActive(rubyDrawn());
                lineView.setSmallRunHoldsWords(result.smallRunHoldsWords());
            } else if (reusePrevious) {
                // applyLineBuilderPass runs synchronously right after row construction for sameContent builds,
                // so skip duplicate setText/bound invalidations here.
                gapOrigStart = prevView.originalTextStart;
            } else {
                lineView.setText(plainLineText(line, isRightAligned, lineView.isCentered()));
            }
            lineOriginalStarts.add(gapOrigStart);
            if (i < retimedLyrics.size()) {
                lineView.setAdjustedEndTimeMs(retimedLyrics.get(i).adjustedEndTimeMs());
            }
            if (reusePrevious && preserveHidePosition) {
                lineView.setReadingTimings(Collections.emptyList());
                lineView.setHighlight(gapTimings, prevView.positionMs, prevView.allSung,
                        lineView.effectiveUnsungWordColor(), gapOrigStart);
            }
            final int effectiveLeadIdx = isSec ? currentParentIdx : i;
            final boolean initialActive = !newLyrics.synced()
                    || (reusePrevious && (prevActiveSet.contains(i)
                    || prevActiveSet.contains(effectiveLeadIdx)
                    || effectiveLeadIdx == prevHighlighted
                    || i == prevHighlighted));
            styleLineView(lineView, line, isSec, initialActive, textSize,
                    lineView.effectiveLineTextColor(),
                    isSynced, contentInBuild);

            setTapToSeek(lineView, line, i, effectiveLeadIdx, isSec, tapToSeek);
            setCopyOnLongClick(lineView, line, i, effectiveLeadIdx, isSec, lineGestures);

            if (lineView.isCentered()) {
                lineView.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
            } else if (isRightAligned) {
                lineView.setGravity(Gravity.END | Gravity.TOP);
            } else {
                lineView.setGravity(Gravity.START | Gravity.TOP);
            }

            // A background vocal goes into its lead line's row, above the lead when sung ahead of it.
            if (isSec && currentParentRow != null) {
                addBackgroundVocal(lineView, newLyrics.lines(), currentParentRow, currentParentIdx,
                        i, initialActive);

                lineViews.add(lineView);
                lineRows.add(currentParentRow);
                sectionTags.add(null);
                agentTags.add(null);
                lineUnsungSpans.add(null);
                lineIsBackground.add(true);
                return;
            }

            currentParentIdx = i;
            LinearLayout lineRow = newLeadRow(context, line, isDuetSong, isRightAligned,
                    duetSideInset);
            currentParentRow = lineRow;

            // The dots measure the silence on the same lines as the labels, so a label and the
            // dots standing in for it always land on the same line.
            String songPart = sectionLabel(line);
            // Only a lead line gets here, so a background vocal never opens a section of its own.
            final boolean opensSection = songPart != null && !songPart.isEmpty()
                    && !songPart.equals(previousLeadSongPart);
            previousLeadSongPart = songPart;
            TextView sectionTag = createSectionTag(context,
                    opensSection ? songPart : null);
            applyTagMetrics(sectionTag);

            final String agentId = line.agentId();
            final boolean agentChanged = agentId != null && !agentId.isEmpty()
                    && !agentId.equals(previousLeadAgentId);
            if (!line.isBG()) {
                previousLeadAgentId = agentId;
            }
            final Map<String, String> agentNames = newLyrics.agentNames();
            final String agentName = agentChanged && agentNames != null
                    ? agentNames.get(agentId) : null;
            TextView agentTag = createSectionTag(context, agentName);
            applyTagMetrics(agentTag);
            applyAgentTagColor(agentTag, duetColor);

            if (sectionTag != null || agentTag != null) {
                addTagRow(context, lineRow, sectionTag, agentTag, i, isRightAligned);
            }

            LinearLayout.LayoutParams lineViewParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lineRow.addView(lineView, lineViewParams);

            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            // Above the footer, which stays below the lyrics.
            linesContainer.addView(lineRow, linesContainer.indexOfChild(footerContainer), rowParams);
            lineViews.add(lineView);
            lineRows.add(lineRow);
            sectionTags.add(sectionTag);
            agentTags.add(agentTag);
            lineUnsungSpans.add(null);
            lineIsBackground.add(false);
        }
    }

    /**
     * The previous spans are offsets in the filtered text, so a hide rebuild builds the line
     * again from the raw word timings and filters it once more.
     */
    private LyricsSpanBuilder.PresentedLine presentRawLine(Lyrics newLyrics, LyricsLine line,
                                                           int i, OnlyModeState.Mode onlySnap,
                                                           Paint baseLinePaint,
                                                           boolean isRightAligned,
                                                           int baseColorOverride) {
        List<WordTiming> rawTimings = LyricsSpanBuilder
                .computeWordTimings(newLyrics.lines(), i, onlySnap != OnlyModeState.Mode.NONE || Settings.LYRICS_WORD_SYNC.get());
        LyricsSpanBuilder.BuildResult raw = LyricsSpanBuilder.buildLineText(line,
                rawTimings, i, perWordRomaji, romanizedLines, translatedLines, onlyModeState.mode(),
                baseLinePaint, isRightAligned, romanizedFromEmbedded, baseColorOverride);
        return LyricsSpanBuilder.present(raw,
                LyricsViewSupport.wordSpansFor(raw, onlySnap != OnlyModeState.Mode.NONE, rawTimings));
    }

    /** The plain text a line shows until its karaoke spans are built. */
    private static SpannableString plainLineText(LyricsLine line, boolean isRightAligned,
                                                 boolean isCentered) {
        String formatted = LyricsPresentation.formatText(LyricsTextUtils.displayLineText(line));
        String rawText = formatted.isEmpty() ? "♪" : formatted;
        boolean isRtl = ScriptDetector.isLineRtl(rawText);
        SpannableString initialText = new SpannableString(rawText);
        initialText.setSpan(new AlignmentSpan.Standard(LyricsSpanBuilder.resolveAlignment(
                        isRtl, isRightAligned, isCentered)),
                0, initialText.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return initialText;
    }

    /** Sets the size, color, font and starting look of a line. */
    private void styleLineView(LyricsLineView lineView, LyricsLine line, boolean isSec,
                               boolean initialActive, int textSize, int foregroundColor,
                               boolean isSynced, boolean contentInBuild) {
        lineView.setActiveLine(initialActive);
        lineView.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                LyricsViewSupport.lineTextSizeSp(isSec, textSize));
        lineView.setTextColor(foregroundColor);
        lineView.updateLineLook(initialActive, initialActive ? 0 : 2, 0L, !followState.isBrowsing(), isSynced, true);
        lineView.contentReveal = contentInBuild ? 0f : 1f;
        lineView.setPadding(0, isSec ? Dim.dp(2) : Dim.dp(8), 0, isSec ? Dim.dp(2) : Dim.dp(8));
        lineView.setIncludeFontPadding(false);
        setElegantTextHeight(lineView.getPaint());
        lineView.setTypeface(LyricsFontManager.mainTypeface());
        LyricsViewSupport.applyLyricsBoldPaint(lineView.getPaint());
        lineView.setFontVariationSettings(LyricsFontManager.mainFontVariation());
        lineView.setLetterSpacing(LyricsViewSupport.lineLetterSpacing(line.text(), textSize));

        if (isSynced) {
            lineView.setTextColor(lineView.effectiveUnsungWordColor());
        }
    }

    /** Adds a background vocal to its lead line's row, above the lead when sung ahead of it. */
    private void addBackgroundVocal(LyricsLineView lineView, List<LyricsLine> lines,
                                    LinearLayout currentParentRow, int currentParentIdx, int i,
                                    boolean initialActive) {
        final boolean bgBeforeMain = LyricsSectionTags.isBgBeforeMain(lines, currentParentIdx, i);
        lineView.setParentLineIndex(currentParentIdx);
        lineView.setBgBeforeMain(bgBeforeMain);

        final int spacingPx = LyricsLineView.secondarySpacingPx();
        LinearLayout.LayoutParams bgParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        if (bgBeforeMain && currentParentIdx >= 0 && currentParentIdx < lineViews.size()) {
            bgParams.bottomMargin = initialActive ? spacingPx : 0;
            TextView parentMainView = lineViews.get(currentParentIdx);
            final int mainIdxInRow = currentParentRow.indexOfChild(parentMainView);
            currentParentRow.addView(lineView, Math.max(0, mainIdxInRow), bgParams);
        } else {
            bgParams.topMargin = initialActive ? spacingPx : 0;
            currentParentRow.addView(lineView, bgParams);
        }
        lineView.animateSecondaryExpansion(initialActive, true);
    }

    /** The row of a lead line, which its background vocals share. */
    private static LinearLayout newLeadRow(Context context, LyricsLine line, boolean isDuetSong,
                                           boolean isRightAligned, int duetSideInset) {
        LinearLayout lineRow = new LinearLayout(context);
        lineRow.setOrientation(LinearLayout.VERTICAL);
        lineRow.setClipChildren(false);
        lineRow.setClipToPadding(false);

        // Single centered rule shared with refreshRowGeometry.
        final boolean centeredForLayout = isCenteredForLayout(line.isCentered(),
                Settings.isAlignmentCenter());
        applyDuetRowPadding(lineRow, isRightAligned, !isDuetSong || centeredForLayout, duetSideInset);
        return lineRow;
    }

    /** Adds the section and singer labels above a lead line, on opposite sides. */
    private void addTagRow(Context context, LinearLayout lineRow, @Nullable TextView sectionTag,
                           @Nullable TextView agentTag, int i, boolean isRightAligned) {
        final boolean showSection = Settings.LYRICS_SHOW_SECTION.get();
        GapLineView gv = gapLineViewsByLine.get(i);
        if (gv != null) {
            gv.setHasTagBelow(showSection && (sectionTag != null || agentTag != null));
        }
        FrameLayout tagRow = new FrameLayout(context);
        tagRow.setClipChildren(false);
        if (sectionTag != null) {
            tagRow.addView(sectionTag, tagLayoutParams(isRightAligned));
        }
        if (agentTag != null) {
            FrameLayout.LayoutParams lp = tagLayoutParams(!isRightAligned);
            applyAgentTagMargins(lp);
            tagRow.addView(agentTag, lp);
        }
        FrameLayout.LayoutParams tagRowParams = tagRowLayoutParams(i, showSection);
        // Span the full row width so the agent tag sits at the container edge like the section
        // tag, instead of inheriting the duet inset carried by the lineRow padding.
        tagRowParams.leftMargin = -lineRow.getPaddingLeft();
        tagRowParams.rightMargin = -lineRow.getPaddingRight();
        lineRow.addView(tagRow, tagRowParams);
    }

    /** Adds the dots of the break before a line, if a break ends at that line. */
    private void addGapViewBefore(Context context, int lineIndex, boolean tapToSeek) {
        for (GapInterval gi : gapIntervals) {
            if (gi.beforeLineIndex() == lineIndex) {
                GapLineView gapView = new GapLineView(context, gi);
                gapView.setScrollEngine(scrollEngine);
                gapLineViews.add(gapView);
                gapLineViewsByLine.put(lineIndex, gapView);
                if (tapToSeek) {
                    final long rawGapTime = gi.startMs();
                    gapView.setOnClickListener(view -> {
                        if (isShareSelectionMode) {
                            return;
                        }
                        seekToLyricsTime(rawGapTime, -1);
                        scrollToGapView(gapView, false);
                    });
                }
                linesContainer.addView(gapView, linesContainer.indexOfChild(footerContainer),
                        new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT, 0));
                return;
            }
        }
    }

    /** Seeks to the line on a tap, or toggles line selection in Share Selection Mode. */
    private void setTapToSeek(LyricsLineView lineView, LyricsLine line, int lineIndex,
                              int mainIndex, boolean isSec, boolean allowSeek) {
        lineView.setOnClickListener(view -> {
            if (isShareSelectionMode) {
                toggleShareLineSelection(mainIndex >= 0 ? mainIndex : lineIndex);
                return;
            }
            if (!allowSeek) {
                return;
            }
            seekToLyricsTime(line.startTimeMs(), mainIndex);
            if (mainIndex >= 0) {
                final long tapPos = Math.max(0L, line.startTimeMs());
                final Set<Integer> tapActiveSet = buildTappedActiveSet(tapPos, mainIndex, lineIndex, isSec);
                previousPrimaryActiveIndex = primaryActiveIndex;
                primaryActiveIndex = mainIndex;
                highlightedIndex = mainIndex;
                activeIndicesSet.clear();
                activeIndicesSet.addAll(tapActiveSet);
                updateWordSync(tapPos);
                // Scroll before depth-of-field so pending secondary deltas remain uncommitted during target measurement.
                scrollToActiveLine(mainIndex, false);
                updateLinesDepthOfField(activeIndicesSet, mainIndex, -1, false);
            }
        });
    }

    /** Copies the line, or the word pressed, on a long press, or opens the line selection. */
    private void setCopyOnLongClick(LyricsLineView lineView, LyricsLine line, int lineIndex,
                                    int mainIndex, boolean isSec, boolean allowCopy) {
        lineView.setOnLongClickListener(v -> {
            if (isShareSelectionMode) {
                toggleShareLineSelection(mainIndex >= 0 ? mainIndex : lineIndex);
                return true;
            }
            if (!allowCopy) {
                return false;
            }
            if (Settings.LYRICS_LONG_PRESS_SHARE_MODE.get()) {
                enterShareSelectionMode(mainIndex >= 0 ? mainIndex : lineIndex);
                return true;
            }
            LyricsLineView lv = (LyricsLineView) v;
            String textToCopy = lv.getCopyTextForTouch(lv.lastTouchX, lv.lastTouchY);
            if (textToCopy == null || textToCopy.isEmpty()) {
                textToCopy = onlyModeState.mode() != OnlyModeState.Mode.NONE
                        ? String.valueOf(lv.getText())
                        : (isSec ? LyricsBracketSplitter.stripOuterBrackets(line.text()) : line.text());
            }
            if (textToCopy.isEmpty()) {
                return false;
            }
            Utils.setClipboard(textToCopy);
            Utils.showToastShort(str("morphe_music_lyrics_copied"));
            return true;
        });
    }

    /**
     * Builds the karaoke spans, translations and readings of the plain lines on a
     * background thread, and applies them on the main thread.
     */
    private void startLineBuilderPass(Lyrics newLyrics, int generation, OnlyModeState.Mode onlySnap,
                                      Paint baseLinePaint, boolean[] lineRightAligned,
                                      List<TextView> prevViews,
                                      @Nullable boolean[] nearViewport,
                                      boolean contentInBuild, boolean preserveHidePosition,
                                      boolean sameContent, int preserveHideIndex,
                                      float preserveScreenY, boolean inPlace) {
        final boolean splitWordless = onlySnap != OnlyModeState.Mode.NONE || Settings.LYRICS_WORD_SYNC.get();
        if (sameContent || preserveHidePosition) {
            try {
                final int lineCount = newLyrics.lines().size();
                List<List<WordTiming>> allTimings;
                if (cachedRawTimingsLyrics == newLyrics
                        && cachedRawTimingsSplitWordless == splitWordless
                        && cachedRawWordTimings != null
                        && cachedRawWordTimings.size() == lineCount) {
                    allTimings = cachedRawWordTimings;
                } else {
                    allTimings = new ArrayList<>(lineCount);
                    for (int i = 0; i < lineCount; i++) {
                        allTimings.add(LyricsSpanBuilder.computeWordTimings(
                                newLyrics.lines(), i, splitWordless));
                    }
                    cachedRawTimingsLyrics = newLyrics;
                    cachedRawTimingsSplitWordless = splitWordless;
                    cachedRawWordTimings = allTimings;
                }
                applyLineBuilderPass(newLyrics, generation, allTimings,
                        baseLinePaint, lineRightAligned, prevViews, nearViewport,
                        contentInBuild, preserveHidePosition, sameContent,
                        preserveHideIndex, preserveScreenY, inPlace);
                return;
            } catch (Exception ex) {
                Logger.printDebug(() -> "synchronous line builder pass failure", ex);
            }
        }
        LINE_BUILDER_EXECUTOR.execute(() -> {
            try {
                final int lineCount = newLyrics.lines().size();
                List<List<WordTiming>> allTimings = new ArrayList<>(lineCount);
                for (int i = 0; i < lineCount; i++) {
                    if (generation != buildGeneration.get() || lyrics == null) {
                        return;
                    }
                    allTimings.add(LyricsSpanBuilder.computeWordTimings(
                            newLyrics.lines(), i, splitWordless));
                }
                handler.post(() -> {
                    if (generation == buildGeneration.get() && lyrics == newLyrics) {
                        cachedRawTimingsLyrics = newLyrics;
                        cachedRawTimingsSplitWordless = splitWordless;
                        cachedRawWordTimings = allTimings;
                    }
                    applyLineBuilderPass(newLyrics, generation, allTimings,
                            baseLinePaint, lineRightAligned, prevViews, nearViewport,
                            contentInBuild, preserveHidePosition, sameContent,
                            preserveHideIndex, preserveScreenY, false);
                });
            } catch (Exception ex) {
                Logger.printDebug(() -> "line builder pass failure", ex);
                handler.post(() -> {
                    if (generation != buildGeneration.get() || lyrics != newLyrics) {
                        return;
                    }
                    for (TextView lineView : lineViews) {
                        if (lineView instanceof LyricsLineView view
                                && view.contentReveal <= 0f) {
                            view.contentReveal = 1f;
                            view.invalidate();
                        }
                    }
                });
            }
        });
    }

    /** Applies the spans of a line builder pass, unless a newer build replaced the lines. */
    private void applyLineBuilderPass(Lyrics newLyrics, int generation,
                                      List<List<WordTiming>> allTimings,
                                      Paint baseLinePaint, boolean[] lineRightAligned,
                                      List<TextView> prevViews,
                                      @Nullable boolean[] nearViewport,
                                      boolean contentInBuild, boolean preserveHidePosition,
                                      boolean sameContent, int preserveHideIndex,
                                      float preserveScreenY, boolean inPlace) {
        if (generation != buildGeneration.get() || lyrics == null) {
            return;
        }
        final boolean only = onlyModeState.mode() != OnlyModeState.Mode.NONE;
        final int count = Math.min(allTimings.size(), lineViews.size());
        boolean[] freshTrans = new boolean[count];
        boolean[] freshRoma = new boolean[count];
        boolean[] exitTrans = new boolean[count];
        boolean[] exitRoma = new boolean[count];
        final boolean rubyNow = rubyDrawn();
        for (int i = 0; i < count; i++) {
            TextView prevRaw = i < prevViews.size() ? prevViews.get(i) : null;
            LyricsLineView prevView = prevRaw instanceof LyricsLineView pv
                    ? pv : null;
            final boolean hadTrans = prevView != null && prevView.transStart >= 0
                    && prevView.transReveal > 0.05f;
            final boolean hadRoma = prevView != null
                    && (prevView.hasRomanizationRegion() || prevView.rubyActive)
                    && prevView.romaReveal > 0.05f;
            freshTrans[i] = !hadTrans;
            freshRoma[i] = !hadRoma;
            exitTrans[i] = sameContent && hadTrans;
            exitRoma[i] = sameContent && hadRoma;
        }
        if (inPlace) {
            cancelBatchRevealAnimators();
        }
        int containerW = linesContainer.getWidth() - linesContainer.getPaddingLeft() - linesContainer.getPaddingRight();
        if (containerW <= 0 && getWidth() > 0) {
            containerW = getWidth() - Dim.dp(48);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            linesContainer.suppressLayout(true);
        }
        try {
            for (int i = 0; i < count; i++) {
                // A pass already under way when the next build began lays
                // its lines out against the new rows, so a word table built
                // for one song lands on another's text and is dropped as
                // out of range, leaving that line lit in one go.
                if (generation != buildGeneration.get() || lyrics == null
                        || i >= lineWordSpans.size()
                        || i >= lineReadingSpans.size()
                        || i >= lineViews.size()
                        || i >= lineOriginalStarts.size()) {
                    return;
                }
                TextView tv = lineViews.get(i);
                TextView prevRaw = i < prevViews.size() ? prevViews.get(i) : null;
                LyricsLineView prevView = prevRaw instanceof LyricsLineView pv ? pv : null;
                if (i < newLyrics.lines().size()) {
                    int lineDuetColor = tv instanceof LyricsLineView lv ? lv.getCustomBaseColor() : 0;
                    LyricsSpanBuilder.BuildResult result =
                            LyricsSpanBuilder.buildLineText(newLyrics.lines().get(i),
                                    allTimings.get(i), i,
                                    perWordRomaji, romanizedLines, translatedLines, onlyModeState.mode(),
                                    baseLinePaint, lineRightAligned[i], romanizedFromEmbedded, lineDuetColor);
                    LyricsSpanBuilder.PresentedLine presentation = LyricsSpanBuilder.present(result,
                            LyricsViewSupport.wordSpansFor(result, only, allTimings.get(i)));
                    result = presentation.display();
                    List<WordTiming> resolvedSpans = presentation.words();
                    final boolean hasTransNow = result.transStart() >= 0;
                    final boolean hasRomaNow = result.romaStart() >= 0
                            || result.showSyllableRomanization()
                            || rubyNow;
                    final boolean near = isRowNearViewport(nearViewport, i);
                    if (inPlace && tv instanceof LyricsLineView inPlaceView) {
                        inPlaceView.prepareForInPlaceUpdate();
                        if (!contentInBuild && sameContent) {
                            if (near) {
                                if (!hasTransNow && exitTrans[i]) {
                                    inPlaceView.captureExitingTranslationInPlace();
                                }
                                if (!hasRomaNow && exitRoma[i]) {
                                    inPlaceView.captureExitingRomanizationInPlace();
                                }
                            } else {
                                if (!hasTransNow) {
                                    inPlaceView.finishBatchRegionOutSilent(true);
                                }
                                if (!hasRomaNow) {
                                    inPlaceView.finishBatchRegionOutSilent(false);
                                }
                            }
                        }
                    }
                    lineOriginalStarts.set(i, presentation.originalStart());
                    tv.setText(result.text());
                    // When word sync is off, do not attach an unsung span; a late pass landing
                    // after the toggle must not re-light the last word.
                    if (Settings.LYRICS_WORD_SYNC.get()) {
                        lineUnsungSpans.set(i, result.unsungSpan());
                    } else {
                        lineUnsungSpans.set(i, null);
                    }
                    lineWordSpans.set(i, resolvedSpans);
                    List<WordTiming> readingSpans = LyricsViewSupport.readingSpansFor(
                            result, only, allTimings.get(i));
                    lineReadingSpans.set(i, readingSpans);
                    if (tv instanceof LyricsLineView lineView) {
                        lineView.setReadingTimings(readingSpans);
                        lineView.setDeferSyllableBuild(
                                sameContent && nearViewport != null && !near);
                        lineView.setTranslationBounds(result.transStart(), result.transEnd());
                        lineView.setRomanizationBounds(result.romaStart(), result.romaEnd(),
                                result.readingSpans() != null
                                        && !result.readingSpans().isEmpty(),
                                result.showSyllableRomanization());
                        lineView.setRubyActive(rubyNow);
                        lineView.setSmallRunHoldsWords(result.smallRunHoldsWords());
                        // Always populate wordTimings and unsungColor on the view immediately
                        // after setting text so word sync and syllable readings are ready.
                        if (Settings.LYRICS_WORD_SYNC.get()) {
                            lineView.setHighlight(resolvedSpans, lineView.positionMs,
                                    lineView.allSung, lineView.effectiveUnsungWordColor(),
                                    presentation.originalStart());
                        } else {
                            lineView.setHighlight(Collections.emptyList(), Long.MIN_VALUE,
                                    false, 0, presentation.originalStart());
                        }
                        if (!contentInBuild && sameContent) {
                            if (near) {
                                if (hasTransNow && freshTrans[i]) {
                                    lineView.setRegionAnimProgress(true, 0f, 0f);
                                } else if (!inPlace && !hasTransNow && exitTrans[i] && prevView != null) {
                                    lineView.captureExitingTranslationFrom(prevView);
                                }
                                if (hasRomaNow && freshRoma[i]) {
                                    lineView.setRegionAnimProgress(false, 0f, 0f);
                                } else if (!inPlace && !hasRomaNow && exitRoma[i] && prevView != null) {
                                    lineView.captureExitingRomanizationFrom(prevView);
                                }
                            } else {
                                if (hasTransNow && freshTrans[i]) {
                                    lineView.setRegionAnimProgress(true, 1f, 1f);
                                }
                                if (hasRomaNow && freshRoma[i]) {
                                    lineView.setRegionAnimProgress(false, 1f, 1f);
                                }
                            }
                        }
                        if (lineView.isSecondary() && containerW > 0) {
                            lineView.preMeasureSecondaryHeight(containerW);
                        }
                    }
                }
            }
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                linesContainer.suppressLayout(false);
            }
        }
        if (inPlace) {
            scrollEngine.restoreContainerFlips();
        }
        initialBuildComplete = true;
        long curPos = LyricsManager.getInstance().getPositionMs();
        seekState.noteLivePosition(curPos);
        if (!sameContent && !preserveHidePosition) {
            seekState.markSeekPending();
        }
        handleSeekOrRewind(curPos);
        updateHighlight();
        updateWordSync(curPos);
        updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, true);

        revealBuiltLines(count, contentInBuild, freshTrans, freshRoma, exitTrans, exitRoma, nearViewport);
        if (newLyrics.synced() && !lineViews.isEmpty()) {
            if (sameContent || preserveHidePosition) {
                restorePreservedScroll(preserveHidePosition ? preserveHideIndex : -1,
                        preserveScreenY);
                if (!followState.isBrowsing() && primaryActiveIndex >= 0) {
                    // The growth anchor keeps the old position; let the follow path re-anchor.
                    followState.setLastScrollTarget(-1);
                    scrollAnchorIntoView(primaryActiveIndex, true);
                }
            } else {
                followState.setProgrammaticScrolling(true);
                scrollView.scrollTo(0, 0);
                scrollView.post(() -> followState.setProgrammaticScrolling(false));
            }
        } else {
            clampScrollAfterBuild(sameContent);
        }

        if (!sameContent && !preserveHidePosition) {
            // A new song opens at the line being sung, once its rows are laid out.
            handler.post(() -> {
                try {
                    if (lyrics != null && !lineViews.isEmpty()) {
                        exitBrowsing();
                        long nowPos = LyricsManager.getInstance().getPositionMs();
                        seekState.noteLivePosition(nowPos);
                        jumpToPosition(nowPos);
                    }
                } catch (Exception ex) {
                    Logger.printException(() -> "Initial lyrics scroll failure", ex);
                } finally {
                    followState.setProgrammaticScrolling(false);
                }
            });
        }
    }

    private static boolean isRowNearViewport(@Nullable boolean[] nearViewport, int index) {
        return nearViewport == null || (index >= 0 && index < nearViewport.length && nearViewport[index]);
    }

    /** Fades in the lines, or drives one shared batch animator per toggled region. */
    private void revealBuiltLines(int count, boolean contentInBuild,
                                  boolean[] freshTrans, boolean[] freshRoma,
                                  boolean[] exitTrans, boolean[] exitRoma,
                                  @Nullable boolean[] nearViewport) {
        cancelBatchRevealAnimators();
        List<LyricsLineView> transEnterViews = null;
        List<LyricsLineView> transExitViews = null;
        List<LyricsLineView> romaEnterViews = null;
        List<LyricsLineView> romaExitViews = null;
        for (int i = 0; i < count && i < lineViews.size(); i++) {
            if (!(lineViews.get(i) instanceof LyricsLineView view)) {
                continue;
            }
            final boolean near = isRowNearViewport(nearViewport, i);
            final boolean hasRoma = view.hasRomanizationRegion() || view.rubyActive;
            if (contentInBuild) {
                if (view.transStart >= 0 && (view.transReveal < 0.999f || view.transScaleProgress < 0.999f)) {
                    view.setRegionAnimProgress(true, 1f, 1f);
                }
                if (hasRoma && (view.romaReveal < 0.999f || view.romaScaleProgress < 0.999f)) {
                    view.setRegionAnimProgress(false, 1f, 1f);
                }
                if (near) {
                    view.startContentIn();
                } else {
                    view.contentReveal = 1f;
                }
            } else if (near) {
                final boolean transIncomplete = view.transReveal < 0.999f || view.transScaleProgress < 0.999f;
                if (view.transStart >= 0 && ((freshTrans != null && i < freshTrans.length && freshTrans[i]) || transIncomplete)) {
                    if (view.transReveal < 0.99f || view.transScaleProgress < 0.99f) {
                        view.prepareBatchRegionIn(true);
                        if (transEnterViews == null) transEnterViews = new ArrayList<>();
                        transEnterViews.add(view);
                    } else {
                        view.setRegionAnimProgress(true, 1f, 1f);
                    }
                } else if (view.transStart < 0 && exitTrans != null && i < exitTrans.length
                        && exitTrans[i] && view.transReveal > 0f) {
                    if (transExitViews == null) transExitViews = new ArrayList<>();
                    transExitViews.add(view);
                }
                final boolean romaIncomplete = view.romaReveal < 0.999f || view.romaScaleProgress < 0.999f;
                if (hasRoma && ((freshRoma != null && i < freshRoma.length && freshRoma[i]) || romaIncomplete)) {
                    if (view.romaReveal < 0.99f || view.romaScaleProgress < 0.99f) {
                        view.prepareBatchRegionIn(false);
                        if (romaEnterViews == null) romaEnterViews = new ArrayList<>();
                        romaEnterViews.add(view);
                    } else {
                        view.setRegionAnimProgress(false, 1f, 1f);
                    }
                } else if (!hasRoma && exitRoma != null && i < exitRoma.length
                        && exitRoma[i] && view.romaReveal > 0f) {
                    if (romaExitViews == null) romaExitViews = new ArrayList<>();
                    romaExitViews.add(view);
                }
            } else {
                if (view.transStart >= 0 && ((freshTrans != null && i < freshTrans.length && freshTrans[i])
                        || view.transReveal < 0.999f || view.transScaleProgress < 0.999f)) {
                    view.setRegionAnimProgress(true, 1f, 1f);
                }
                if (hasRoma && ((freshRoma != null && i < freshRoma.length && freshRoma[i])
                        || view.romaReveal < 0.999f || view.romaScaleProgress < 0.999f)) {
                    view.setRegionAnimProgress(false, 1f, 1f);
                }
            }
        }
        if (!contentInBuild) {
            startBatchRegionAnimator(true, transEnterViews, transExitViews);
            startBatchRegionAnimator(false, romaEnterViews, romaExitViews);
        }
    }

    private void cancelBatchRevealAnimators() {
        if (batchTransAnimator != null) {
            batchTransAnimator.cancel();
            batchTransAnimator = null;
        }
        if (batchRomaAnimator != null) {
            batchRomaAnimator.cancel();
            batchRomaAnimator = null;
        }
    }

    /**
     * Drives entering and exiting translation/romanization views with one shared ValueAnimator
     * so toggles do not allocate or step dozens of concurrent animators and exit relayouts.
     */
    private void startBatchRegionAnimator(boolean trans,
                                          @Nullable List<LyricsLineView> enterViews,
                                          @Nullable List<LyricsLineView> exitViews) {
        final boolean hasEnter = enterViews != null && !enterViews.isEmpty();
        final boolean hasExit = exitViews != null && !exitViews.isEmpty();
        if (!hasEnter && !hasExit) {
            return;
        }
        final float baseDuration = Math.max(300f, Math.min(1200f, (float) scrollEngine.getScrollDurationMs()));
        final SpringEasing.LyricsSpring spring = hasEnter
                ? SpringEasing.springFor(Math.round(baseDuration), 0L) : null;
        final long inScaleMs = spring != null ? Math.max(1L, Math.round(spring.totalMs)) : 0L;
        final long inAlphaMs = hasEnter ? Math.max(300L, Math.min(450L, Math.round(baseDuration * 0.95f))) : 0L;
        final long enterTotalMs = Math.max(inScaleMs, inAlphaMs);
        final long outMs = hasExit ? Math.max(260L, Math.min(360L, Math.round(baseDuration * 0.8f))) : 0L;
        final long totalMs = Math.max(enterTotalMs, outMs);

        final ValueAnimator animator = ValueAnimator.ofFloat(0f, (float) totalMs);
        animator.setDuration(totalMs);
        animator.setInterpolator(new LinearInterpolator());
        final boolean[] canceled = new boolean[1];
        final boolean[] enterDone = new boolean[1];
        final boolean[] exitDone = new boolean[1];
        animator.addUpdateListener(animation -> {
            final float tMs = (Float) animation.getAnimatedValue();
            if (hasEnter && !enterDone[0]) {
                if (tMs >= enterTotalMs) {
                    enterDone[0] = true;
                    for (int i = 0; i < enterViews.size(); i++) {
                        enterViews.get(i).finishBatchRegionIn(trans);
                    }
                } else {
                    final float springVal = spring.value(Math.min(tMs, (float) inScaleMs));
                    final float alphaFrac = Math.max(0f, Math.min(1f, tMs / (float) inAlphaMs));
                    final float easedAlpha = LyricsViewSupport.LINEAR_OUT_SLOW_IN.getInterpolation(alphaFrac);
                    for (int i = 0; i < enterViews.size(); i++) {
                        enterViews.get(i).applyBatchRegionEnterFrame(trans, springVal, easedAlpha);
                    }
                }
            }
            if (hasExit && !exitDone[0] && tMs < outMs) {
                final float outFrac = Math.max(0f, Math.min(1f, tMs / (float) outMs));
                final float easedOut = LyricsViewSupport.FAST_OUT_SLOW_IN.getInterpolation(outFrac);
                for (int i = 0; i < exitViews.size(); i++) {
                    exitViews.get(i).applyBatchRegionExitFrame(trans, easedOut);
                }
            } else if (hasExit && !exitDone[0]) {
                exitDone[0] = true;
                for (int i = 0; i < exitViews.size(); i++) {
                    exitViews.get(i).applyBatchRegionExitFrame(trans, 1f);
                }
            }
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationCancel(Animator animation) {
                canceled[0] = true;
            }

            @Override
            public void onAnimationEnd(Animator animation) {
                if (trans && batchTransAnimator == animation) {
                    batchTransAnimator = null;
                } else if (!trans && batchRomaAnimator == animation) {
                    batchRomaAnimator = null;
                }
                if (canceled[0]) {
                    return;
                }
                if (hasEnter && !enterDone[0]) {
                    for (int i = 0; i < enterViews.size(); i++) {
                        enterViews.get(i).finishBatchRegionIn(trans);
                    }
                }
                if (hasExit) {
                    boolean needsReflow = false;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        linesContainer.suppressLayout(true);
                    }
                    try {
                        for (int i = 0; i < exitViews.size(); i++) {
                            if (exitViews.get(i).finishBatchRegionOutSilent(trans)) {
                                needsReflow = true;
                            }
                        }
                    } finally {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            linesContainer.suppressLayout(false);
                        }
                    }
                    if (needsReflow) {
                        scrollEngine.requestRebuildReflow();
                        linesContainer.requestLayout();
                    }
                }
            }
        });
        if (trans) {
            batchTransAnimator = animator;
        } else {
            batchRomaAnimator = animator;
        }
        animator.start();
    }

    /** Shows the credits, the footer and the toolbar of the lyrics. */
    private void showLyricsFooter(Lyrics newLyrics) {
        currentSourceUrl = newLyrics.sourceUrl();
        updateFooter();

        List<String> songwriters = newLyrics.songwriters();
        List<String> credits = newLyrics.credits();
        String about = newLyrics.about();
        boolean hasAbout = about != null && !about.isEmpty();
        boolean invitesContribution = newLyrics.synced()
                && QuickLRCClient.PROVIDER_NAME.equals(newLyrics.providerName());

        List<String> lines = new ArrayList<>();
        if (songwriters != null && !songwriters.isEmpty()) {
            lines.add(str("morphe_music_lyrics_written_by", String.join(", ", songwriters)));
        }
        if (credits != null) {
            lines.addAll(credits);
        }
        if (hasAbout) {
            lines.add(about);
        }
        if (invitesContribution) {
            lines.add(str(LYRICS_CONTRIBUTE_CREDIT_KEY));
        }

        if (!lines.isEmpty()) {
            creditView.setText(buildFooterSpannable(lines, this::openUrl));
            creditView.setVisibility(Settings.LYRICS_HIDE_INFO.get() ? GONE : VISIBLE);
        } else {
            creditView.setText("");
            creditView.setVisibility(GONE);
        }
        footerContainer.setVisibility(VISIBLE);
        footerView.setVisibility(VISIBLE);
        updateLinesContainerPadding();
        restoreToolbarButtons();
        updateDuetPaletteButtonVisibility();
        updateDuetPaletteButtonLook(LyricsDuetColors.isEnabled());
        updateButtonRowVisibility();
        updateTranslateLabel();
        updateRomanizeLabel();
    }

    /** Hides the played or the unplayed lines, as the settings ask. */
    private void applyInitialLineHiding(Lyrics newLyrics) {
        final boolean hidePlayed = Settings.LYRICS_HIDE_PLAYED.get();
        final boolean hideUnplayed = Settings.LYRICS_HIDE_UNPLAYED.get();
        if (hidePlayed || hideUnplayed) {
            final long pos = LyricsManager.getInstance().getPositionMs();
            final int initialIndex = newLyrics.indexForPosition(pos, -1);
            for (int i = 0; i < lineRows.size(); i++) {
                if (hidePlayed && i < initialIndex) {
                    lineRows.get(i).setVisibility(GONE);
                } else if (hideUnplayed && i > initialIndex) {
                    lineRows.get(i).setVisibility(GONE);
                }
            }
            lastOverlayIndex = initialIndex;
            lastOverlayHideActive = true;
        } else {
            lastOverlayIndex = -1;
            lastOverlayHideActive = false;
        }
    }

    /**
     * Scrolls a rebuild of the same lyrics back to where the line was, once the rows are
     * laid out and any row height animation is done.
     */
    private void restorePreservedScroll(int preserveIndex, float preserveScreenY) {
        final int index = restoreAnchorIndex(preserveIndex);
        // Preserve a user-chosen position only while browsing; otherwise snap to the anchor.
        final boolean preserved = index == preserveIndex && preserveIndex >= 0
                && followState.isBrowsing();
        if (index >= 0 && index < lineRows.size()) {
            growthAnchorValid = true;
            growthAnchorIndex = index;
            growthAnchorContainerY = preserved ? preserveScreenY : (float) getScrollAnchorPx();
            scrollEngine.rememberTarget(index, lineRows.get(index));
            scrollEngine.requestRebuildReflow();
        }
        updateHighlight();
        if (!followState.isBrowsing()) {
            // handlePreDrawReflowAndSync owns anchor restoration and FLIP reflow for both spring modes.
            if (pendingAnchorScroll != null) {
                linesContainer.getViewTreeObserver().removeOnPreDrawListener(pendingAnchorScroll);
                pendingAnchorScroll = null;
            }
            return;
        }
        followState.setLastScrollTarget(-1);
        final int preserveGeneration = buildGeneration.get();
        linesContainer.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        if (preserveGeneration != buildGeneration.get()
                                || lyrics == null || !lyrics.synced()
                                || lineViews.isEmpty() || lineRows.isEmpty()) {
                            linesContainer.getViewTreeObserver()
                                    .removeOnPreDrawListener(this);
                            return true;
                        }
                        linesContainer.getViewTreeObserver()
                                .removeOnPreDrawListener(this);
                        final int anchorIdx = restoreAnchorIndex(preserveIndex);
                        final boolean isPreserved = anchorIdx == preserveIndex && preserveIndex >= 0;
                        final int maxScroll = Math.max(0,
                                linesContainer.getHeight() - scrollView.getHeight());
                        TextView lineView = lineViews.get(anchorIdx);
                        final int mainOffset = mainLineOffset(lineView);
                        final int y = Math.max(0, Math.min(maxScroll,
                                lineRows.get(anchorIdx).getTop()
                                        + lineView.getTop()
                                        + mainOffset
                                        - (isPreserved
                                        ? Math.round(preserveScreenY)
                                        : getScrollAnchorPx())));
                        if (y != scrollView.getScrollY()) {
                            scrollWithoutBrowsing(y);
                            followState.setLastScrollTarget(y);
                        }
                        return true;
                    }
                });
    }

    /** Keeps the scroll position of unsynced lyrics inside the new content. */
    private void clampScrollAfterBuild(boolean sameContent) {
        if (!sameContent) {
            followState.setProgrammaticScrolling(true);
            scrollView.scrollTo(0, 0);
            scrollView.post(() -> followState.setProgrammaticScrolling(false));
        }
        final int clampGeneration = buildGeneration.get();
        linesContainer.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        linesContainer.getViewTreeObserver()
                                .removeOnPreDrawListener(this);
                        if (clampGeneration != buildGeneration.get()) {
                            return true;
                        }
                        final int maxScroll = Math.max(0,
                                linesContainer.getHeight() - scrollView.getHeight());
                        final int y = Math.max(0,
                                Math.min(maxScroll, scrollView.getScrollY()));
                        if (y != scrollView.getScrollY()) {
                            scrollWithoutBrowsing(y);
                            followState.setLastScrollTarget(y);
                        }
                        return true;
                    }
                });
    }

    private int restoreAnchorIndex(int preserveIndex) {
        final int index;
        if (highlightedIndex >= 0
                && highlightedIndex < lineViews.size()
                && highlightedIndex < lineRows.size()) {
            index = highlightedIndex;
        } else if (preserveIndex >= 0
                && preserveIndex < lineViews.size()
                && preserveIndex < lineRows.size()) {
            index = preserveIndex;
        } else {
            index = 0;
        }
        return index;
    }

    private void onTranslateClicked() {
        if (onlyModeState.dualPillActive()) {
            // The pill stands in for both buttons right now, so a tap leaves the dual mode with
            // the two still on underneath.
            exitDualMode(true);
            return;
        }
        try {
            // The saved translation state outlives the button, so a track change can
            // auto translate when there is no button to drive the translation from.
            if (translateView == null) {
                return;
            }
            if (onlyModeState.mode() != OnlyModeState.Mode.NONE
                    || Settings.LYRICS_TRANSLATE_ONLY.get()
                    || Settings.LYRICS_ROMANIZE_ONLY.get()) {
                return;
            }

            Lyrics current = lyrics;
            TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
            if (current == null || track == null) {
                return;
            }

            if (onlyModeState.isTranslateInProgress()) {
                cancelNormalTranslate();
                setButtonLabel(translateView, null, false);
                return;
            }

            followState.setBrowsing(false);
            followState.setUserScrollUntilUptimeMs(0L);
            handler.removeCallbacks(resumeFollowRunnable);
            hideJumpToCurrentButton();

            if (translatedLines != null) {
                hideSecondaryRegions(true, current);
                return;
            }

            if (restoreStashedTranslation(current)) {
                Settings.LYRICS_TRANSLATE.save(true);
                Settings.LYRICS_TRANSLATE_ONLY.save(false);
                showLyrics(current);
                updateFooter();
                flashButtonLabel(translateView,
                        str("morphe_music_lyrics_translate_hide"),
                        updateTranslateLabelRunnable, 3000);
                return;
            }

            Settings.LYRICS_TRANSLATE.save(true);
            Settings.LYRICS_TRANSLATE_ONLY.save(false);
            onlyModeState.beginTranslate();
            final int requestId = onlyModeState.nextTranslateRequestId();
            setButtonLabel(translateView, str("morphe_translating"), true);

            LyricsTranslator.translate(track, current, current.providerName(),
                    (lines, fromGoogle, fromAI, model, skipped, failureReason) -> {
                        if (!onlyModeState.isCurrentTranslate(requestId) || !onlyModeState.isTranslateInProgress()) {
                            return;
                        }
                        onlyModeState.finishTranslate();
                        if (!LyricsAvailability.translation()) {
                            return;
                        }

                        // The track moved on while the translation was in flight.
                        if (hasLyricsChanged(current)) {
                            return;
                        }

                        final Lyrics activeLyrics = lyrics != null ? lyrics : current;
                        translatedLines = LyricsViewSupport.hasTranslation(lines, activeLyrics.lines()) ? lines : null;
                        translatedFromGoogle = translatedLines != null && fromGoogle;
                        translatedFromAI = translatedLines != null && fromAI;
                        if (translatedFromAI && model != null) {
                            translatedAiModel = model;
                        }
                        if (lines == null && !skipped) {
                            toastTranslateFailed(failureReason);
                        }
                        showLyrics(activeLyrics);
                        if (translatedLines != null) {
                            flashButtonLabel(translateView,
                                    str("morphe_music_lyrics_translate_hide"),
                                    updateTranslateLabelRunnable, 3000);
                        }
                    });
        } catch (Exception ex) {
            Logger.printException(() -> "onTranslateClicked failure", ex);
        }
    }

    private void onTranslateLongPressed() {
        if (onlyModeState.dualPillActive()) {
            // A hold on the pill clears both sides, down to nothing on.
            exitDualMode(false);
            return;
        }
        try {
            if (translateView == null) {
                return;
            }
            if (onlyModeState.mode() == OnlyModeState.Mode.BOTH) {
                return;
            }
            if (onlyModeState.mode() == OnlyModeState.Mode.TRANS || Settings.LYRICS_TRANSLATE_ONLY.get()) {
                cancelTranslateOnly();
                return;
            }
            final boolean sameKeyActive = normalTranslateActive();
            final boolean otherActive = normalRomanizeActive();
            final boolean otherOnly =
                    onlyModeState.mode() == OnlyModeState.Mode.ROMA || Settings.LYRICS_ROMANIZE_ONLY.get();
            // A second hold on the side that is already alone is how that side is left; only the
            // hold that has the other side waiting builds the dual mode.
            if (sameKeyActive && !otherActive && !otherOnly) {
                return;
            }

            Lyrics current = lyrics;
            TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
            if (current == null || track == null) {
                return;
            }

            // Only a side already in its own mode can be joined into the dual one; from the
            // normal mode a hold still narrows to that side alone, as it always did.
            if (otherOnly) {
                enterDualMode();
                showLyrics(current);
                if (translatedLines == null) {
                    requestTranslateOnly(current);
                }
                return;
            }

            final boolean hadNormalRomanize = normalRomanizeActive();
            if (hadNormalRomanize) {
                disableNormalRomanize();
                updateRomanizeLabel();
            }

            invalidateTranslate();
            Settings.LYRICS_TRANSLATE_ONLY.save(true);
            Settings.LYRICS_TRANSLATE.save(false);

            restoreStashedTranslation(current);
            onlyModeState.commitMode(onlyModeState.resolveNarrow(true, translatedLines != null));
            if (translatedLines != null) {
                applyOnlyModeState();
                showLyrics(current);
                flashButtonLabel(translateView,
                        str("morphe_translated_only"),
                        updateTranslateLabelRunnable, 3000);
                return;
            }
            if (hadNormalRomanize) {
                showLyrics(current);
            }
            requestTranslateOnly(current);
        } catch (Exception ex) {
            Logger.printException(() -> "onTranslateLongPressed failure", ex);
        }
    }

    private void requestTranslateOnly(Lyrics current) {
        if (!LyricsAvailability.translation()) {
            return;
        }
        TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        if (track == null || current == null || onlyModeState.isTranslateInProgress()) {
            return;
        }
        Settings.LYRICS_TRANSLATE_ONLY.save(true);
        Settings.LYRICS_TRANSLATE.save(false);
        // The other side is mid-build for the dual mode, so its data is what this runs alongside.
        if (normalRomanizeActive() && !Settings.LYRICS_ROMANIZE_ONLY.get()) {
            disableNormalRomanize();
            updateRomanizeLabel();
        }
        restoreStashedTranslation(current);
        if (translatedLines != null) {
            onlyModeState.commitMode(onlyModeState.resolveOnly(true, Settings.LYRICS_ROMANIZE_ONLY.get()));
            applyOnlyModeState();
            updateDualPill();
            showLyrics(current);
            updateTranslateLabel();
            if (onlyModeState.mode() == OnlyModeState.Mode.BOTH && romanizedLines == null && !perWordRomaji) {
                requestRomanizeOnly(current);
            }
            return;
        }
        cancelNormalTranslate();
        onlyModeState.beginTranslate();
        final int requestId = onlyModeState.nextTranslateRequestId();
        final boolean legacyFallback = legacyOnlyFallback();
        setButtonLabel(translateView, str("morphe_translating"), true);

        LyricsTranslator.translate(track, current, current.providerName(),
                (lines, fromGoogle, fromAI, model, skipped, failureReason) -> {
                    // A side the dual mode handed back lands as the small run, not as the line.
                    final boolean asOnly = Settings.LYRICS_TRANSLATE_ONLY.get();
                    if (!onlyModeState.isCurrentTranslate(requestId) || !asOnly && !onlyModeState.isTranslateInProgress()) {
                        return;
                    }
                    onlyModeState.finishTranslate();
                    if (!LyricsAvailability.translation()) {
                        return;
                    }
                    if (hasLyricsChanged(current)) {
                        return;
                    }
                    final Lyrics activeLyrics = lyrics != null ? lyrics : current;
                    translatedLines = LyricsViewSupport.hasTranslation(lines, activeLyrics.lines()) ? lines : null;
                    translatedFromGoogle = translatedLines != null && fromGoogle;
                    translatedFromAI = translatedLines != null && fromAI;
                    if (translatedFromAI && model != null) {
                        translatedAiModel = model;
                    }
                    if (translatedLines == null) {
                        if (skipped && asOnly) {
                            if (legacyFallback) {
                                fallBackFromDualMode(false, true);
                            } else {
                                applyModeEvent(OnlyModeState.Event.TRANSLATE_SKIPPED);
                            }
                            return;
                        }
                        // Nothing to translate is not a failure.
                        if (!skipped) {
                            toastTranslateFailed(failureReason);
                        }
                        fallBackFromDualMode(false);
                        return;
                    }
                    if (!asOnly) {
                        showLyrics(activeLyrics);
                        flashButtonLabel(translateView,
                                str("morphe_music_lyrics_translate_hide"),
                                updateTranslateLabelRunnable, 3000);
                        return;
                    }
                    onlyModeState.commitMode(onlyModeState.resolveOnly(true, Settings.LYRICS_ROMANIZE_ONLY.get()));
                    applyOnlyModeState();
                    updateDualPill();
                    showLyrics(activeLyrics);
                    if (onlyModeState.mode() == OnlyModeState.Mode.BOTH) {
                        // The other side already flagged itself, so only this one was missing.
                        if (romanizedLines == null && !perWordRomaji) {
                            requestRomanizeOnly(activeLyrics);
                        }
                        return;
                    }
                    flashButtonLabel(translateView,
                            str("morphe_translated_only"),
                            updateTranslateLabelRunnable, 3000);
                });
    }

    private void requestNormalTranslate(Lyrics current, TrackInfo track) {
        if (!LyricsAvailability.translation()) {
            return;
        }
        if (restoreStashedTranslation(current)) {
            Settings.LYRICS_TRANSLATE.save(true);
            Settings.LYRICS_TRANSLATE_ONLY.save(false);
            showLyrics(current);
            updateFooter();
            flashButtonLabel(translateView,
                    str("morphe_music_lyrics_translate_hide"),
                    updateTranslateLabelRunnable, 3000);
            return;
        }
        Settings.LYRICS_TRANSLATE.save(true);
        Settings.LYRICS_TRANSLATE_ONLY.save(false);
        onlyModeState.beginTranslate();
        final int requestId = onlyModeState.nextTranslateRequestId();
        setButtonLabel(translateView, str("morphe_translating"), true);

        LyricsTranslator.translate(track, current, current.providerName(),
                (lines, fromGoogle, fromAI, model, skipped, failureReason) -> {
                    if (!onlyModeState.isCurrentTranslate(requestId) || !onlyModeState.isTranslateInProgress()) {
                        return;
                    }
                    onlyModeState.finishTranslate();
                    if (!LyricsAvailability.translation()) {
                        return;
                    }

                    // The track moved on while the translation was in flight.
                    if (hasLyricsChanged(current)) {
                        return;
                    }

                    final Lyrics activeLyrics = lyrics != null ? lyrics : current;
                    translatedLines = LyricsViewSupport.hasTranslation(lines, activeLyrics.lines()) ? lines : null;
                    translatedFromGoogle = translatedLines != null && fromGoogle;
                    translatedFromAI = translatedLines != null && fromAI;
                    if (translatedFromAI && model != null) {
                        translatedAiModel = model;
                    }
                    if (lines == null && !skipped) {
                        toastTranslateFailed(failureReason);
                    }
                    showLyrics(activeLyrics);
                    if (translatedLines != null) {
                        flashButtonLabel(translateView,
                                str("morphe_music_lyrics_translate_hide"),
                                updateTranslateLabelRunnable, 3000);
                    }
                });
    }

    private void cancelTranslateOnly() {
        clearTranslateOnlyState();
        rebuildAfterOnlyEnded();
    }

    private void cancelRomanizeOnly() {
        clearRomanizeOnlyState();
        rebuildAfterOnlyEnded();
    }

    /** The only mode has just ended, so the lines have to come back without it. */
    private void rebuildAfterOnlyEnded() {
        Lyrics current = lyrics;
        if (current != null) {
            // The romaji toggle was turned off, so the ruby riding on it has to go too.
            showLyrics(rubyDrawn() ? current : hideRuby(current));
        }
        updateTranslateLabel();
        updateRomanizeLabel();
    }

    private void clearTranslateOnlyState() {
        applyModeEvent(OnlyModeState.Event.CLEAR_TRANSLATE);
    }

    private void clearRomanizeOnlyState() {
        applyModeEvent(OnlyModeState.Event.CLEAR_ROMANIZE);
    }

    /** Leaves the modes and saved flags held by a button that is being hidden, so a mode goes with its button. */
    public void releaseOnlyModesForHiddenButtons(boolean translateOff, boolean romanizeOff) {
        // Dispatch even with no mode active: that is when a saved flag is left over from app
        // start or a track change, and the HIDE event is what clears it.
        if (translateOff) {
            applyModeEvent(OnlyModeState.Event.HIDE_TRANSLATE);
        }
        if (romanizeOff) {
            applyModeEvent(OnlyModeState.Event.HIDE_ROMANIZE);
        }
    }

    /**
     * Leaves the dual mode, the original coming back with whichever side survived as its small
     * run. Entering claims both flags before either side is known to have arrived, so both are
     * given back; reading the other flag instead would land on the normal mode whenever it had
     * already been cleared, costing the row the surviving side was holding.
     */
    private void fallBackFromDualMode(boolean romanizeFailed) {
        fallBackFromDualMode(romanizeFailed, legacyOnlyFallback());
    }

    private void fallBackFromDualMode(boolean romanizeFailed, boolean legacy) {
        if (legacy) {
            // Before the skipped-side fix, a single claimed side was cleared on a skip/failure.
            final boolean dualClaimed = onlyModeState.mode() == OnlyModeState.Mode.BOTH
                    || Settings.LYRICS_TRANSLATE_ONLY.get() && Settings.LYRICS_ROMANIZE_ONLY.get();
            if (!dualClaimed) {
                if (romanizeFailed) {
                    clearRomanizeOnlyState();
                } else {
                    clearTranslateOnlyState();
                }
                return;
            }
        }
        applyModeEvent(OnlyModeState.Event.DUAL_FAILED, romanizeFailed);
        // A survivor still fetching puts its loading text back.
        if (onlyModeState.isTranslateInProgress()) {
            setButtonLabel(translateView, str("morphe_translating"), true);
        }
        if (onlyModeState.isRomanizeInProgress()) {
            setButtonLabel(romanizeView, str("morphe_music_lyrics_romanizing"), true);
        }
    }

    private static boolean legacyOnlyFallback() {
        return Settings.LYRICS_LEGACY_ONLY_FALLBACK.get();
    }

    void onLegacyOnlyFallbackChanged() {
        onlyModeState.clearSkipped();
        updateTranslateLabel();
        updateRomanizeLabel();
        updateDualPill();
    }

    /**
     * Enters the dual mode, where both only-flags stand at once and neither side clears the other.
     */
    private void enterDualMode() {
        applyModeEvent(OnlyModeState.Event.ENTER_DUAL);
    }

    /**
     * Leaves the dual mode. With {@code keepData} both stay on and the original comes back
     * underneath them; without it everything is dropped.
     */
    private void exitDualMode(boolean keepData) {
        applyModeEvent(keepData ? OnlyModeState.Event.EXIT_DUAL_KEEP
                : OnlyModeState.Event.EXIT_DUAL_DROP);
    }

    private void disableNormalTranslate() {
        cancelNormalTranslate();
        setButtonLabel(translateView, null, false);
    }

    private void disableNormalRomanize() {
        cancelNormalRomanize();
        setButtonLabel(romanizeView, null, false);
    }

    /** The id bump is what drops an in-flight answer: its callback only lands on the current id. */
    private void invalidateTranslate() {
        onlyModeState.invalidateTranslate();
    }

    private void invalidateRomanize() {
        onlyModeState.invalidateRomanize();
    }

    /** Drops the kept translation, so its old text can never be drawn again. */
    private void clearTranslatedData() {
        translatedLines = null;
        translatedFromGoogle = false;
        translatedFromAI = false;
        translatedAiModel = null;
    }

    private void clearRomanizedData() {
        romanizedLines = null;
        perWordRomaji = false;
        romanizedFromGoogle = false;
        romanizedFromAI = false;
        romanizedFromEmbedded = false;
        romanizedAiModel = null;
        romanizedLocalDictionary = null;
        appliedRubyLanguage = null;
    }

    /** Also turns the setting off, so the panel does not ask for the translation again. */
    private void cancelNormalTranslate() {
        invalidateTranslate();
        Settings.LYRICS_TRANSLATE.save(false);
        stashTranslatedData();
        clearTranslatedData();
        updateFooter();
    }

    private void cancelNormalRomanize() {
        invalidateRomanize();
        Settings.LYRICS_ROMANIZE.save(false);
        stashRomanizedData();
        clearRomanizedData();
        updateFooter();
    }

    private void stashTranslatedData() {
        final Lyrics source = lyrics;
        if (translatedLines == null || source == null) {
            return;
        }
        stashedTranslation = new StashedTranslation(
                translatedLines, translatedFromGoogle, translatedFromAI, translatedAiModel,
                source, translateCacheSignature());
    }

    private void stashRomanizedData() {
        final Lyrics source = lyrics;
        if ((romanizedLines == null && !perWordRomaji) || source == null) {
            return;
        }
        stashedRomanization = new StashedRomanization(
                romanizedLines, perWordRomaji, romanizedFromGoogle, romanizedFromAI,
                romanizedFromEmbedded, romanizedAiModel, romanizedLocalDictionary,
                appliedRubyLanguage, hasRubyInLyrics(source) ? source : null,
                source, romanizeCacheSignature());
    }

    private boolean restoreStashedTranslation(Lyrics current) {
        final StashedTranslation stashed = stashedTranslation;
        if (stashed == null
                || lineTextsDiffer(stashed.sourceLyrics(), current)
                || !stashed.cacheSignature().equals(translateCacheSignature())) {
            return false;
        }
        translatedLines = stashed.lines();
        translatedFromGoogle = stashed.fromGoogle();
        translatedFromAI = stashed.fromAI();
        translatedAiModel = stashed.aiModel();
        stashedTranslation = null;
        return true;
    }

    private boolean restoreStashedRomanization(Lyrics current) {
        final StashedRomanization stashed = stashedRomanization;
        if (stashed == null
                || lineTextsDiffer(stashed.sourceLyrics(), current)
                || !stashed.cacheSignature().equals(romanizeCacheSignature())) {
            return false;
        }
        romanizedLines = stashed.lines();
        perWordRomaji = stashed.perWord();
        romanizedFromGoogle = stashed.fromGoogle();
        romanizedFromAI = stashed.fromAI();
        romanizedFromEmbedded = stashed.fromEmbedded();
        romanizedAiModel = stashed.aiModel();
        romanizedLocalDictionary = stashed.localDictionary();
        appliedRubyLanguage = stashed.appliedRubyLanguage();
        // Restore the ruby-bearing snapshot stripped by hideRuby on only/dual exit.
        if (stashed.rubyAppliedLyrics() != null) {
            lyrics = copySectionLabels(stashed.rubyAppliedLyrics(), current);
        }
        stashedRomanization = null;
        return true;
    }

    /**
     /** Restores a stashed ruby snapshot while adopting the live lyrics' current section labels. */
    static Lyrics copySectionLabels(Lyrics target, @Nullable Lyrics sectionSource) {
        if (sectionSource == null || target.lines().size() != sectionSource.lines().size()) {
            return target;
        }
        List<LyricsLine> base = target.lines();
        List<LyricsLine> sec = sectionSource.lines();
        List<LyricsLine> updated = null;
        for (int i = 0; i < base.size(); i++) {
            LyricsLine b = base.get(i);
            String part = sec.get(i).songPart();
            if (Objects.equals(b.songPart(), part)) {
                if (updated != null) {
                    updated.add(b);
                }
                continue;
            }
            if (updated == null) {
                updated = new ArrayList<>(base.size());
                for (int j = 0; j < i; j++) {
                    updated.add(base.get(j));
                }
            }
            updated.add(new LyricsLine(b.startTimeMs(), b.endTimeMs(), b.text(), b.words(),
                    b.agentId(), b.isDuet(), b.isBG(), part));
        }
        return updated != null ? target.withLines(updated) : target;
    }

    private static boolean lineTextsDiffer(@Nullable Lyrics a, @Nullable Lyrics b) {
        if (a == b) {
            return false;
        }
        if (a == null || b == null) {
            return true;
        }
        List<LyricsLine> left = a.lines();
        List<LyricsLine> right = b.lines();
        if (left.size() != right.size()) {
            return true;
        }
        for (int i = 0; i < left.size(); i++) {
            LyricsLine l = left.get(i);
            LyricsLine r = right.get(i);
            if (!Objects.equals(l.text(), r.text()) || l.words().size() != r.words().size()) {
                return true;
            }
        }
        return false;
    }

    private static String translateCacheSignature() {
        final LyricsAiEndpointConfig.Endpoint endpoint =
                LyricsAiEndpointConfig.effective(Feature.TRANSLATION);
        return Settings.LYRICS_TRANSLATION_PROVIDERS.get()
                + '|' + LyricsRequests.translationLanguage()
                + '|' + endpoint.baseUrl()
                + '|' + endpoint.model()
                + '|' + Settings.LYRICS_AI_TRANSLATION_PROMPT.get()
                + '|' + (Settings.LYRICS_DEEPL_API_KEY.get().isEmpty() ? 0 : 1);
    }

    private static String romanizeCacheSignature() {
        final LyricsAiEndpointConfig.Endpoint endpoint =
                LyricsAiEndpointConfig.effective(Feature.ROMANIZATION);
        return Settings.LYRICS_ROMANIZATION_PROVIDERS.get()
                + '|' + LyricsRequests.romanizationLanguage()
                + '|' + Settings.LYRICS_RUBY_LANGUAGE.get()
                + '|' + Settings.LYRICS_ALLOW_TRANSLITERATION.get()
                + '|' + Settings.LYRICS_JAPANESE_DICT_ENGINE.get()
                + '|' + Settings.LYRICS_CLDR_READING_STYLE.get()
                + '|' + RubyGenerator.activeJapaneseDictionaryName()
                + '|' + RimeDictionaryStore.isActive()
                + '|' + RimeDictionaryStore.isReady()
                + '|' + endpoint.baseUrl()
                + '|' + endpoint.model()
                + '|' + Settings.LYRICS_AI_ROMANIZATION_PROMPT.get()
                + '|' + Settings.LYRICS_AI_RUBY_PROMPT.get();
    }

    private void updateFooter() {
        Lyrics current = lyrics;
        if (current == null) {
            return;
        }
        footerView.setText(LyricsViewSupport.sourceText(current.providerName(),
                translatedLines != null, translatedFromGoogle, translatedFromAI, translatedAiModel,
                romanizedLines != null || perWordRomaji,
                romanizedFromGoogle, romanizedFromAI, romanizedFromEmbedded, romanizedAiModel, onlyModeState.mode(),
                romanizedLocalDictionary,
                () -> onTargetLanguageChanged(true),
                () -> onTargetLanguageChanged(false),
                this::onSourceClicked));
    }

    private boolean normalTranslateActive() {
        return Settings.LYRICS_TRANSLATE.get()
                || onlyModeState.isTranslateInProgress()
                || translatedLines != null;
    }

    private boolean normalRomanizeActive() {
        return Settings.LYRICS_ROMANIZE.get()
                || onlyModeState.isRomanizeInProgress()
                || romanizedLines != null
                || perWordRomaji;
    }

    /** Ruby follows the romanization: it is only drawn while a reading is being shown. */
    private boolean rubyDrawn() {
        // A reading line is not ruby; otherwise Thai takes the syllable-cache path and stays dark.
        return normalRomanizeActive() && lyrics != null && hasRubyInLyrics(lyrics);
    }

    /** Takes the readings off the words, for a romanization that was just turned off. */
    private Lyrics hideRuby(Lyrics current) {
        rubyRequestId++;
        // Clear the language so a romanize reload re-applies the readings.
        appliedRubyLanguage = null;
        final Lyrics stripped = RubyGenerator.stripRuby(current);
        lyrics = stripped;
        return stripped;
    }

    /** Whether any word in the lyrics carries a ruby reading. */
    private static boolean hasRubyInLyrics(Lyrics lyrics) {
        for (LyricsLine line : lyrics.lines()) {
            for (Word word : line.words()) {
                if (word.ruby() != null && !word.ruby().isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private void onTargetLanguageChanged(boolean translation) {
        final Lyrics current = lyrics;
        final TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        if (current == null || track == null) {
            updateFooter();
            return;
        }
        try {
            if (translation) {
                if (!LyricsAvailability.translation()) {
                    // The setting can still be changed from outside the hidden button. Drop the
                    // old result instead of leaving it on screen with no way to toggle it off.
                    invalidateTranslate();
                    stashedTranslation = null;
                    clearTranslatedData();
                    showLyrics(current);
                    updateFooter();
                    return;
                }
                stashedTranslation = null;
                if (translatedLines == null && !onlyModeState.isTranslateInProgress()) {
                    updateFooter();
                    return;
                }
                // A fresh request, not a toggle: the shown translation is the old language.
                invalidateTranslate();
                clearTranslatedData();
                if (onlyModeState.mode() != OnlyModeState.Mode.NONE) {
                    requestTranslateOnly(current);
                } else {
                    requestNormalTranslate(current, track);
                }
            } else {
                if (!LyricsAvailability.romanization()) {
                    invalidateRomanize();
                    stashedRomanization = null;
                    clearRomanizedData();
                    showLyrics(hideRuby(current));
                    updateFooter();
                    return;
                }
                // Keep the Rime row in step with the language, so the provider list needs no trip
                // to the settings.
                stashedRomanization = null;
                setRimeProviderEnabled(RimeDictionaryStore.isActive());
                if (romanizedLines == null && !perWordRomaji && !onlyModeState.isRomanizeInProgress()) {
                    // Romaji off -> ruby off; re-applied when romaji turns on
                    if (appliedRubyLanguage != null) {
                        appliedRubyLanguage = null;
                        final Lyrics currentLyrics = lyrics;
                        if (currentLyrics != null) {
                            showLyrics(hideRuby(currentLyrics));
                        }
                    }
                    updateFooter();
                    return;
                }
                invalidateRomanize();
                clearRomanizedData();
                // Ruby follows the romanization, so apply it again for the new language before
                // the reading flow reads it.
                applyRuby(false);
                final Lyrics updated = lyrics;
                if (onlyModeState.mode() != OnlyModeState.Mode.NONE) {
                    requestRomanizeOnly(updated);
                } else {
                    requestNormalRomanize(updated, track);
                }
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onTargetLanguageChanged failure", ex);
            updateFooter();
        }
    }

    /** Saves only when the flag actually changes, so an untouched list is never rewritten. */
    private static void setRimeProviderEnabled(boolean enabled) {
        final String stored = Settings.LYRICS_ROMANIZATION_PROVIDERS.get();
        final String updated = ProcessingProviders.withProviderEnabled(
                stored, ProcessingProviders.ROMANIZATION_ORDER, ProcessingProviders.RIME, enabled);
        if (!Objects.equals(updated, stored)) {
            Settings.LYRICS_ROMANIZATION_PROVIDERS.save(updated);
        }
    }

    private void applyOnlyModeState() {
        captureOnlyModeScrollAnchor();
        previousActiveSet.clear();
        clearActiveLineState();
        updateSessionMainLine();
    }

    private OnlyModeState.Context modeContext(boolean romanizeFailed) {
        return new OnlyModeState.Context(
                onlyModeState.mode(),
                Settings.LYRICS_TRANSLATE_ONLY.get(),
                Settings.LYRICS_ROMANIZE_ONLY.get(),
                translatedLines != null,
                romanizedLines != null || perWordRomaji,
                onlyModeState.dualPillActive(),
                romanizeFailed);
    }

    private void applyModeEvent(OnlyModeState.Event event) {
        applyModeEvent(event, false);
    }

    private void applyModeEvent(OnlyModeState.Event event, boolean romanizeFailed) {
        final OnlyModeState.Transition transition =
                onlyModeState.dispatch(event, modeContext(romanizeFailed));
        onlyModeState.commit(transition);
        applyEffects(transition.effects());
    }

    private void applyEffects(List<OnlyModeEffect> effects) {
        for (OnlyModeEffect effect : effects) {
            if (effect instanceof OnlyModeEffect.Save save) {
                switch (save.key()) {
                    case TRANSLATE -> Settings.LYRICS_TRANSLATE.save(save.value());
                    case TRANSLATE_ONLY -> Settings.LYRICS_TRANSLATE_ONLY.save(save.value());
                    case ROMANIZE -> Settings.LYRICS_ROMANIZE.save(save.value());
                    case ROMANIZE_ONLY -> Settings.LYRICS_ROMANIZE_ONLY.save(save.value());
                }
            } else if (effect instanceof OnlyModeEffect.ApplyMode) {
                applyOnlyModeState();
            } else if (effect instanceof OnlyModeEffect.UpdateDualPill) {
                updateDualPill();
            } else if (effect instanceof OnlyModeEffect.ShowLyrics show) {
                final Lyrics current = lyrics;
                if (current != null) {
                    showLyrics(show.keepRuby() ? current : hideRuby(current));
                }
            } else if (effect instanceof OnlyModeEffect.ShowLyricsKeepRubyIfDrawn) {
                final Lyrics current = lyrics;
                if (current != null) {
                    showLyrics(rubyDrawn() ? current : hideRuby(current));
                }
            } else if (effect instanceof OnlyModeEffect.UpdateLabels) {
                updateTranslateLabel();
                updateRomanizeLabel();
            } else if (effect instanceof OnlyModeEffect.UpdateTranslateLabel) {
                updateTranslateLabel();
            } else if (effect instanceof OnlyModeEffect.UpdateRomanizeLabel) {
                updateRomanizeLabel();
            } else if (effect instanceof OnlyModeEffect.UpdateFooter) {
                updateFooter();
            } else if (effect instanceof OnlyModeEffect.CancelNormal cancel) {
                if (cancel.side() == OnlyModeState.Side.TRANSLATE) {
                    cancelNormalTranslate();
                } else {
                    cancelNormalRomanize();
                }
            } else if (effect instanceof OnlyModeEffect.RebuildAfterOnlyEnded) {
                rebuildAfterOnlyEnded();
            }
        }
    }

    private void updateSessionMainLine() {
        OnlyModeState.Mode mode = onlyModeState.mode();
        boolean translationShown = normalTranslateActive()
                || mode == OnlyModeState.Mode.TRANS || mode == OnlyModeState.Mode.BOTH;
        boolean romanizationShown = normalRomanizeActive()
                || mode == OnlyModeState.Mode.ROMA || mode == OnlyModeState.Mode.BOTH;
        LyricsPresentation.setRenderState(
                mode.name(), translationShown, romanizationShown, Settings.LYRICS_SWAP_TRANS_ROMA.get(),
                translatedLines, romanizedLines);
        MiniplayerLyrics.onSettingsChanged();
        LockScreenLyrics.onSettingsChanged();
        if (PlayerLiveLyricsView.isLiveLyricsEnabled()) {
            PlayerLiveLyricsView.onSettingsChanged(false);
        }
    }

    private void clearActiveLineState() {
        for (TextView lineView : lineViews) {
            if (lineView instanceof LyricsLineView view) {
                view.setActiveLine(false);
            }
        }
    }

    private void clearPendingHideAnchor() {
        pendingHideAnchorIndex = -1;
        pendingHideAnchorScreenY = 0f;
    }

    private void captureOnlyModeScrollAnchor() {
        clearPendingHideAnchor();
        if (highlightedIndex < 0 || highlightedIndex >= lineRows.size()
                || highlightedIndex >= lineViews.size()) {
            return;
        }
        View row = lineRows.get(highlightedIndex);
        TextView child = lineViews.get(highlightedIndex);
        if (child.getHeight() <= 0 || linesContainer.getHeight() <= 0) {
            return;
        }
        final int mainOffset = onlyModeState.built() == OnlyModeState.Mode.NONE
                ? mainLineOffsetFor(child)
                : 0;
        pendingHideAnchorIndex = highlightedIndex;
        pendingHideAnchorScreenY = row.getTop() + child.getTop()
                + child.getTranslationY() + mainOffset
                - scrollView.getScrollY();
    }

    /**
     * Opens the lyrics source URL in a browser.
     */
    private void onSourceClicked() {
        openUrl(currentSourceUrl);
    }

    /** Opens a URL, such as the source or one carried by a credit line. */
    private void openUrl(@Nullable String url) {
        if (Utils.isNotEmpty(url)) Utils.openLink(url);
    }

    /**
     * What this line shows under the current only mode, and the original outside one. A line the
     * provider left untranslated keeps the original, the same text the panel renders for it.
     */
    private String textToCopyAt(LyricsLine line, int index) {
        if (onlyModeState.mode() == OnlyModeState.Mode.TRANS) {
            String translation = LyricsSpanBuilder.translationAt(line, index, translatedLines);
            return translation != null ? translation : line.text();
        }
        if (onlyModeState.mode() == OnlyModeState.Mode.ROMA) {
            String romanization =
                    LyricsSpanBuilder.romanizationForOnlyMode(line, index, romanizedLines);
            return romanization != null ? romanization : line.text();
        }
        if (onlyModeState.mode() == OnlyModeState.Mode.BOTH) {
            // The same call the render makes, so the copy cannot disagree with the main line.
            return LyricsSpanBuilder.dualLineFor(line, null, index,
                    LyricsSpanBuilder.translationAt(line, index, translatedLines),
                    line.text(), romanizedLines).text();
        }
        return line.text();
    }

    private void onCopyClicked() {
        try {
            Lyrics current = lyrics;
            if (current == null) {
                return;
            }

            List<LyricsLine> lines = current.lines();
            StringBuilder text = new StringBuilder();
            for (int i = 0, linesSize = lines.size(); i < linesSize; i++) {
                if (i != 0) {
                    text.append('\n');
                }
                // A copy takes what the panel is showing, so an only mode hands over the
                // translation or romanization the lines are rendered from.
                text.append(LyricsPresentation.formatText(textToCopyAt(lines.get(i), i)));
            }

            Utils.setClipboard(text.toString());
            Utils.showToastShort(str("morphe_music_lyrics_copied"));
            flashButtonLabel(copyView, str("morphe_music_lyrics_copied"),
                    copyLabelResetRunnable, 1500);
        } catch (Exception ex) {
            Logger.printException(() -> "onCopyClicked failure", ex);
        }
    }

    private void onCopyLongPressed() {
        try {
            if (saveInProgress) {
                return;
            }
            Lyrics current = lyrics;
            if (current == null) {
                return;
            }
            // SpicyLyrics' terms forbid offering community syncs as a downloadable file.
            if (LyricsMatch.isSpicyLyricsName(current.providerName())) {
                Utils.showToastShort(str("morphe_music_lyrics_save_not_allowed"));
                return;
            }
            TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
            if (track == null) {
                return;
            }
            saveInProgress = true;
            Context appContext = getContext().getApplicationContext();

            final CreditInfo creditInfo = new CreditInfo(
                    creditOf(translatedFromGoogle, translatedFromAI, translatedAiModel, null),
                    creditOf(romanizedFromGoogle, romanizedFromAI, romanizedAiModel,
                            romanizedLocalDictionary));
            // Read here, so a main thread change cannot swap the data mid-save.
            final List<String> savedTranslatedLines = translatedLines;
            final List<LyricsLine> savedRomanizedLines = romanizedLines;
            final String savedTransLang = LyricsRequests.translationLanguage();
            final String savedRomaLang = LyricsRequests.romanizationLanguage();
            final int savedLyricOffsetMs = LyricsManager.getInstance().getTemporaryOffsetMs();
            final List<SkipSegments.Seg> savedSegs = LyricsManager.getInstance().exportSegs();

            Utils.runOnBackgroundThread(() -> {
                try {
                    String savedPath = LyricsFileSaver.save(appContext, track, current, creditInfo,
                            savedTranslatedLines, savedRomanizedLines,
                            savedTransLang, savedRomaLang, savedLyricOffsetMs, savedSegs);
                    Utils.runOnMainThread(() -> {
                        saveInProgress = false;
                        if (savedPath == null) {
                            return;
                        }
                        Utils.showToastShort("Saved to " + savedPath);
                        flashButtonLabel(copyView, str("morphe_music_lyrics_saved"),
                                copyLabelResetRunnable, 1500);
                    });
                } catch (Exception ex) {
                    Logger.printDebug(() -> "onCopyLongPressed failure", ex);
                    Utils.runOnMainThread(() -> saveInProgress = false);
                }
            });
        } catch (Exception ex) {
            saveInProgress = false;
            Logger.printDebug(() -> "onCopyLongPressed failure", ex);
        }
    }

    private void updateTranslateLabel() {
        if (translateView != null) {
            final boolean on = onlyModeState.mode() == OnlyModeState.Mode.TRANS || onlyModeState.mode() == OnlyModeState.Mode.BOTH
                    || (onlyModeState.mode() == OnlyModeState.Mode.NONE && translatedLines != null)
                    || (onlyModeState.mode() == OnlyModeState.Mode.ROMA && Settings.LYRICS_TRANSLATE.get())
                    // Still on for the next track when this one had nothing to translate.
                    || !legacyOnlyFallback() && Settings.LYRICS_TRANSLATE_ONLY.get();
            setButtonLabel(translateView, null, on);
        }
    }

    /** Who a saved file credits for a translation or romanization, null when it came with the lyrics. */
    @Nullable
    private static String creditOf(boolean fromGoogle, boolean fromAI, @Nullable String aiModel,
                                   @Nullable String localDictionary) {
        if (fromGoogle) {
            return "Google";
        }
        if (fromAI) {
            return "AI:" + (aiModel != null ? aiModel : "");
        }
        return localDictionary != null && !localDictionary.isEmpty()
                ? "Local:" + localDictionary : null;
    }

    private void onRomanizeClicked() {
        try {
            // The saved romanization state outlives the button, so a track change can
            // auto romanize when there is no button to drive the romanization from.
            if (romanizeView == null) {
                return;
            }
            if (onlyModeState.mode() != OnlyModeState.Mode.NONE
                    || Settings.LYRICS_TRANSLATE_ONLY.get()
                    || Settings.LYRICS_ROMANIZE_ONLY.get()) {
                return;
            }

            Lyrics current = lyrics;
            TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
            if (current == null || track == null) {
                return;
            }

            if (onlyModeState.isRomanizeInProgress()) {
                cancelNormalRomanize();
                showLyrics(current);
                setButtonLabel(romanizeView, null, false);
                return;
            }

            followState.setBrowsing(false);
            followState.setUserScrollUntilUptimeMs(0L);
            handler.removeCallbacks(resumeFollowRunnable);
            hideJumpToCurrentButton();

            // With the romanization turned off the button only shows and hides the ruby.
            if (romanizedLines != null || perWordRomaji
                    || (LyricsRequests.isRomanizationOff() && Settings.LYRICS_ROMANIZE.get())) {
                hideSecondaryRegions(false, current);
                return;
            }

            if (restoreStashedRomanization(current)) {
                Settings.LYRICS_ROMANIZE.save(true);
                Settings.LYRICS_ROMANIZE_ONLY.save(false);
                final Lyrics targetToShow = lyrics != null ? lyrics : current;
                if (appliedRubyLanguage == null && !hasRubyInLyrics(targetToShow)) {
                    applyRuby();
                } else {
                    showLyrics(targetToShow);
                    resumeAiRubyIfNeeded(targetToShow);
                }
                updateFooter();
                if (romanizedLines != null) {
                    flashButtonLabel(romanizeView,
                            str("morphe_music_lyrics_romanize_hide"),
                            updateRomanizeLabelRunnable, 3000);
                }
                return;
            }

            final Lyrics target = current;
            Settings.LYRICS_ROMANIZE.save(true);
            Settings.LYRICS_ROMANIZE_ONLY.save(false);
            onlyModeState.beginRomanize();
            final int requestId = onlyModeState.nextRomanizeRequestId();
            setButtonLabel(romanizeView, str("morphe_music_lyrics_romanizing"), true);

            LyricsRomanizer.romanize(track, target, target.providerName(),
                    (lines, fromGoogle, fromAI, model, perWord, localDictionary, fromEmbedded, skipped) -> {
                        if (!onlyModeState.isCurrentRomanize(requestId) || !onlyModeState.isRomanizeInProgress()) {
                            return;
                        }
                        onlyModeState.finishRomanize();
                        if (!LyricsAvailability.romanization()) {
                            return;
                        }

                        // The track moved on while the romanization was in flight.
                        if (hasLyricsChanged(target)) {
                            return;
                        }

                        final Lyrics activeLyrics = lyrics != null ? lyrics : target;
                        final boolean romaOk = LyricsMerge.hasText(lines);
                        romanizedLines = romaOk ? lines : null;
                        romanizedFromGoogle = romaOk && fromGoogle;
                        romanizedFromAI = romaOk && fromAI;
                        romanizedFromEmbedded = romaOk && fromEmbedded;
                        if (romanizedFromAI && model != null) {
                            romanizedAiModel = model;
                        }
                        romanizedLocalDictionary = romaOk ? localDictionary : null;
                        // A reading on the words stands on its own: dropping it whenever the
                        // whole-line side came back empty would blank the line with nothing said.
                        perWordRomaji = perWord;
                        if (!romaOk && !perWord && !skipped) {
                            toastError(str("morphe_music_lyrics_romanize_failed"));
                        }
                        if (appliedRubyLanguage == null) {
                            applyRuby();
                        } else {
                            showLyricsAndResumeRuby(activeLyrics);
                        }
                        if (romaOk) {
                            flashButtonLabel(romanizeView,
                                    str("morphe_music_lyrics_romanize_hide"),
                                    updateRomanizeLabelRunnable, 3000);
                        }
                    });
        } catch (Exception ex) {
            Logger.printDebug(() -> "onRomanizeClicked failure", ex);
        }
    }

    private void onRomanizeLongPressed() {
        try {
            if (romanizeView == null) {
                return;
            }
            if (onlyModeState.mode() == OnlyModeState.Mode.BOTH) {
                return;
            }
            if (onlyModeState.mode() == OnlyModeState.Mode.ROMA || Settings.LYRICS_ROMANIZE_ONLY.get()) {
                cancelRomanizeOnly();
                return;
            }
            final boolean sameKeyActive = normalRomanizeActive();
            final boolean otherActive = normalTranslateActive();
            final boolean otherOnly =
                    onlyModeState.mode() == OnlyModeState.Mode.TRANS || Settings.LYRICS_TRANSLATE_ONLY.get();
            if (sameKeyActive && !otherActive && !otherOnly) {
                return;
            }

            Lyrics current = lyrics;
            TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
            if (current == null || track == null) {
                return;
            }

            if (otherOnly) {
                enterDualMode();
                showLyrics(current);
                if (romanizedLines == null && !perWordRomaji) {
                    requestRomanizeOnly(current);
                }
                return;
            }

            final boolean hadNormalTranslate = normalTranslateActive();
            if (hadNormalTranslate) {
                disableNormalTranslate();
                updateTranslateLabel();
            }

            // In-flight normal romanization is dropped so it cannot apply after ONLY starts;
            // already-fetched lines stay for the ONLY render.
            invalidateRomanize();
            Settings.LYRICS_ROMANIZE_ONLY.save(true);
            Settings.LYRICS_ROMANIZE.save(false);

            restoreStashedRomanization(current);
            onlyModeState.commitMode(onlyModeState.resolveNarrow(false, romanizedLines != null || perWordRomaji));
            if (romanizedLines != null || perWordRomaji) {
                applyOnlyModeState();
                showLyricsEnsureRuby(lyrics != null ? lyrics : current);
                flashButtonLabel(romanizeView,
                        str("morphe_music_lyrics_romanize_only"),
                        updateRomanizeLabelRunnable, 3000);
                return;
            }
            if (hadNormalTranslate) {
                showLyricsEnsureRuby(lyrics != null ? lyrics : current);
            }
            requestRomanizeOnly(current);
        } catch (Exception ex) {
            Logger.printException(() -> "onRomanizeLongPressed failure", ex);
        }
    }

    private void requestRomanizeOnly(Lyrics current) {
        if (!LyricsAvailability.romanization()) {
            return;
        }
        TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        if (track == null || current == null || onlyModeState.isRomanizeInProgress()) {
            return;
        }
        Settings.LYRICS_ROMANIZE_ONLY.save(true);
        Settings.LYRICS_ROMANIZE.save(false);
        // The other side is mid-build for the dual mode, so its data is what this runs alongside.
        if (normalTranslateActive() && !Settings.LYRICS_TRANSLATE_ONLY.get()) {
            disableNormalTranslate();
            updateTranslateLabel();
        }
        restoreStashedRomanization(current);
        if (romanizedLines != null || perWordRomaji) {
            onlyModeState.commitMode(onlyModeState.resolveOnly(false, Settings.LYRICS_TRANSLATE_ONLY.get()));
            applyOnlyModeState();
            updateDualPill();
            showLyricsEnsureRuby(lyrics != null ? lyrics : current);
            updateRomanizeLabel();
            if (onlyModeState.mode() == OnlyModeState.Mode.BOTH && translatedLines == null) {
                requestTranslateOnly(current);
            }
            return;
        }
        cancelNormalRomanize();
        onlyModeState.beginRomanize();
        final int requestId = onlyModeState.nextRomanizeRequestId();
        final boolean legacyFallback = legacyOnlyFallback();
        setButtonLabel(romanizeView, str("morphe_music_lyrics_romanizing"), true);

        LyricsRomanizer.romanize(track, current, current.providerName(),
                (lines, fromGoogle, fromAI, model, perWord, localDictionary, fromEmbedded, skipped) -> {
                    final boolean asOnly = Settings.LYRICS_ROMANIZE_ONLY.get();
                    if (!onlyModeState.isCurrentRomanize(requestId) || !asOnly && !onlyModeState.isRomanizeInProgress()) {
                        return;
                    }
                    onlyModeState.finishRomanize();
                    if (!LyricsAvailability.romanization()) {
                        return;
                    }
                    if (hasLyricsChanged(current)) {
                        return;
                    }
                    final Lyrics activeLyrics = lyrics != null ? lyrics : current;
                    final boolean romaOk = LyricsMerge.hasText(lines);
                    romanizedLines = romaOk ? lines : null;
                    romanizedFromGoogle = romaOk && fromGoogle;
                    romanizedFromAI = romaOk && fromAI;
                    romanizedFromEmbedded = romaOk && fromEmbedded;
                    if (romanizedFromAI && model != null) {
                        romanizedAiModel = model;
                    }
                    romanizedLocalDictionary = romaOk ? localDictionary : null;
                    perWordRomaji = perWord;
                    if (!romaOk && !perWord) {
                        // Romanization set to None reports a skip too, but that one ends the mode.
                        if (skipped && asOnly && !LyricsRequests.isRomanizationOff()) {
                            if (legacyFallback) {
                                fallBackFromDualMode(true, true);
                            } else {
                                applyModeEvent(OnlyModeState.Event.ROMANIZE_SKIPPED);
                            }
                            return;
                        }
                        // Nothing to romanize is not a failure.
                        if (!skipped) {
                            toastError(str("morphe_music_lyrics_romanize_failed"));
                        }
                        fallBackFromDualMode(true);
                        return;
                    }
                    if (!asOnly) {
                        if (appliedRubyLanguage == null) {
                            // Ruby follows the romanization, so make sure it is on for this reading.
                            applyRuby();
                        } else {
                            showLyricsAndResumeRuby(activeLyrics);
                        }
                        if (romaOk) {
                            flashButtonLabel(romanizeView,
                                    str("morphe_music_lyrics_romanize_hide"),
                                    updateRomanizeLabelRunnable, 3000);
                        }
                        return;
                    }
                    onlyModeState.commitMode(onlyModeState.resolveOnly(false, Settings.LYRICS_TRANSLATE_ONLY.get()));
                    applyOnlyModeState();
                    updateDualPill();
                    if (appliedRubyLanguage == null) {
                        // Ruby follows the romanization, so make sure it is on for this reading.
                        applyRuby();
                    } else {
                        showLyricsAndResumeRuby(activeLyrics);
                    }
                    if (onlyModeState.mode() == OnlyModeState.Mode.BOTH) {
                        // The other side already flagged itself, so only this one was missing.
                        if (translatedLines == null) {
                            requestTranslateOnly(activeLyrics);
                        }
                        return;
                    }
                    flashButtonLabel(romanizeView,
                            str("morphe_music_lyrics_romanize_only"),
                            updateRomanizeLabelRunnable, 3000);
                });
    }

    private void requestNormalRomanize(Lyrics current, TrackInfo track) {
        if (!LyricsAvailability.romanization()) {
            return;
        }
        if (restoreStashedRomanization(current)) {
            Settings.LYRICS_ROMANIZE.save(true);
            Settings.LYRICS_ROMANIZE_ONLY.save(false);
            final Lyrics targetToShow = lyrics != null ? lyrics : current;
            if (appliedRubyLanguage == null && !hasRubyInLyrics(targetToShow)) {
                applyRuby();
            } else {
                showLyrics(targetToShow);
                resumeAiRubyIfNeeded(targetToShow);
            }
            updateFooter();
            if (romanizedLines != null) {
                flashButtonLabel(romanizeView,
                        str("morphe_music_lyrics_romanize_hide"),
                        updateRomanizeLabelRunnable, 3000);
            }
            return;
        }
        Settings.LYRICS_ROMANIZE.save(true);
        Settings.LYRICS_ROMANIZE_ONLY.save(false);
        onlyModeState.beginRomanize();
        final int requestId = onlyModeState.nextRomanizeRequestId();
        setButtonLabel(romanizeView, str("morphe_music_lyrics_romanizing"), true);

        LyricsRomanizer.romanize(track, current, current.providerName(),
                (lines, fromGoogle, fromAI, model, perWord, localDictionary, fromEmbedded, skipped) -> {
                    if (!onlyModeState.isCurrentRomanize(requestId) || !onlyModeState.isRomanizeInProgress()) {
                        return;
                    }
                    onlyModeState.finishRomanize();
                    if (!LyricsAvailability.romanization()) {
                        return;
                    }

                    // The track moved on while the romanization was in flight.
                    if (hasLyricsChanged(current)) {
                        return;
                    }

                    final Lyrics activeLyrics = lyrics != null ? lyrics : current;
                    final boolean romaOk = LyricsMerge.hasText(lines);
                    romanizedLines = romaOk ? lines : null;
                    romanizedFromGoogle = romaOk && fromGoogle;
                    romanizedFromAI = romaOk && fromAI;
                    romanizedFromEmbedded = romaOk && fromEmbedded;
                    if (romanizedFromAI && model != null) {
                        romanizedAiModel = model;
                    }
                    romanizedLocalDictionary = romaOk ? localDictionary : null;
                    // A reading on the words stands on its own: dropping it whenever the
                    // whole-line side came back empty would blank the line with nothing said.
                    perWordRomaji = perWord;
                    if (!romaOk && !perWord && !skipped) {
                        toastError(str("morphe_music_lyrics_romanize_failed"));
                    }
                    if (appliedRubyLanguage == null) {
                        // Ruby follows the romanization, so make sure it is on for this reading.
                        applyRuby();
                    } else {
                        showLyricsAndResumeRuby(activeLyrics);
                    }
                    if (romaOk) {
                        flashButtonLabel(romanizeView,
                                str("morphe_music_lyrics_romanize_hide"),
                                updateRomanizeLabelRunnable, 3000);
                    }
                });
    }

    private void updateRomanizeLabel() {
        if (romanizeView != null) {
            final boolean on = onlyModeState.mode() == OnlyModeState.Mode.ROMA || onlyModeState.mode() == OnlyModeState.Mode.BOTH
                    || (onlyModeState.mode() == OnlyModeState.Mode.NONE && (romanizedLines != null || perWordRomaji))
                    || (onlyModeState.mode() == OnlyModeState.Mode.TRANS && Settings.LYRICS_ROMANIZE.get())
                    // Still on for the next track when this one had nothing to romanize.
                    || !legacyOnlyFallback() && Settings.LYRICS_ROMANIZE_ONLY.get();
            setButtonLabel(romanizeView, null, on);
        }
    }

    /** Shows the lyrics and, when readings were already in place, re-requests the AI ruby. */
    private void showLyricsAndResumeRuby(Lyrics target) {
        showLyrics(target);
        resumeAiRubyIfNeeded(target);
    }

    /**
     /** Shows the lyrics, rebuilding ruby when a stash restore stripped it. */
    private void showLyricsEnsureRuby(Lyrics target) {
        if (appliedRubyLanguage == null && !hasRubyInLyrics(target)) {
            applyRuby();
        } else {
            showLyricsAndResumeRuby(target);
        }
    }

    /**
     * Shows the readings that are known right away, then asks the AI provider, if one is on,
     * for the rest.
     */
    private void applyRuby() {
        applyRuby(true);
    }

    private void applyRuby(boolean rebuild) {
        if (!LyricsAvailability.ruby() || rawLyrics == null) {
            return;
        }
        final String rubyLanguage = Settings.LYRICS_RUBY_LANGUAGE.get();
        final Lyrics local = RubyGenerator.applyLocal(rawLyrics);
        lyrics = local;
        // Only mark applied if readings added; null so ruby re-applies when dicts load
        appliedRubyLanguage = hasRubyInLyrics(local) ? rubyLanguage : null;
        if (rebuild) {
            showLyrics(local);
        }

        final int requestId = ++rubyRequestId;
        TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        if (track == null || !RubyGenerator.usesAi(local)) {
            return;
        }
        RubyGenerator.requestAi(track, local, generated -> {
            if (requestId != rubyRequestId || hasLyricsChanged(local)) {
                return;
            }
            if (!LyricsAvailability.ruby()) {
                return;
            }
            if (generated != local) {
                lyrics = generated;
                showLyrics(generated);
            }
        });
    }

    private void resumeAiRubyIfNeeded(@Nullable Lyrics target) {
        if (!LyricsAvailability.ruby() || target == null) {
            return;
        }
        TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        if (track == null || !RubyGenerator.usesAi(target)) {
            return;
        }
        final int requestId = ++rubyRequestId;
        RubyGenerator.requestAi(track, target, generated -> {
            if (requestId != rubyRequestId || hasLyricsChanged(target)) {
                return;
            }
            if (!LyricsAvailability.ruby()) {
                return;
            }
            if (generated != target && !generated.lines().equals(target.lines())) {
                lyrics = generated;
                showLyrics(generated);
            }
        });
    }

    private boolean hasLyricsChanged(@Nullable Lyrics expected) {
        return expected == null || (lyrics != expected && lineTextsDiffer(lyrics, expected));
    }

    private void onRefreshClicked() {
        if (refreshView == null) {
            return;
        }
        if (refreshInProgress || LyricsManager.getInstance().getCurrentTrack() == null) {
            return;
        }
        refreshInProgress = true;
        setButtonLabel(refreshView, str("morphe_music_lyrics_refreshing"), true);
        LyricsManager.getInstance().fetchNextCandidate();
    }

    private void onRefreshLongPressed() {
        try {
            if (refreshView == null) {
                return;
            }
            LyricsSearchDialog.show(getContext(), LyricsManager.getInstance(), this);
        } catch (Throwable ex) {
            Logger.printDebug(() -> "onRefreshLongPressed failure: " + ex);
        }
    }

    /**
     * Whether the panel should offer to make the lyrics itself.
     *
     * <p>Only where there is genuinely nothing on screen and a service is configured that could
     * make something. Without a key this leaves the panel exactly as it was - hidden, with the
     * app's own lyrics showing through - rather than offering something that cannot run.
     */
    private boolean showTranscribePrompt() {
        if (!QuickLRCClient.isConfigured()) {
            return false;
        }
        TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        if (track == null) {
            return false;
        }
        transcribePromptView.setText(str("morphe_music_lyrics_transcribe_prompt"));
        transcribePromptView.setVisibility(VISIBLE);
        progressBar.setVisibility(GONE);
        return true;
    }

    private void hideTranscribePrompt() {
        if (transcribePromptView.getVisibility() != GONE) {
            transcribePromptView.setVisibility(GONE);
        }
    }

    /** Every toolbar button can be turned off, and an empty row would still take up space. */
    private void updateButtonRowVisibility() {
        buttonRow.setVisibility(buttonRow.getChildCount() > 0 ? VISIBLE : GONE);
    }

    private void showOnlyRefreshButton() {
        if (refreshView == null) {
            return;
        }
        for (int i = 0; i < buttonRow.getChildCount(); i++) {
            View button = buttonRow.getChildAt(i);
            if (button != refreshView && button.getVisibility() == VISIBLE) {
                button.setVisibility(GONE);
                hiddenToolbarButtons.add(button);
            }
        }
        updateButtonRowVisibility();
    }

    /**
     * Shows only what {@link #showOnlyRefreshButton()} hid: the dual pill hides its own two on its
     * own schedule, so restoring the row wholesale would undo that.
     */
    private void restoreToolbarButtons() {
        for (View button : hiddenToolbarButtons) {
            button.setVisibility(VISIBLE);
        }
        hiddenToolbarButtons.clear();
        updateDuetPaletteButtonVisibility();
    }

    // Also the cancel button while a run is going, so one tap has to know whether it starts or
    // stops. The search dialog's button runs through here too, which is what keeps the two
    // affordances from disagreeing about what is in flight.
    private void onTranscribePromptClicked() {
        if (QuickLRCClient.isRunning()) {
            cancelTranscription(true);
            return;
        }
        startTranscription(null);
    }

    @Override
    public void cancelTranscription(boolean announce) {
        transcribeRequestId++;
        transcribeBusy = false;
        QuickLRCClient.cancel();
        pendingAlignment = null;
        pendingAlignmentTrack = null;
        if (announce) {
            Utils.showToastShort(str("morphe_music_lyrics_transcribe_cancelled"));
        }
        updateTranscribeAffordances();
    }

    @Override
    public void startTranscription(@Nullable String lyrics) {
        TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        String videoId = VideoInformation.getVideoId();
        if (track == null || videoId == null || videoId.isEmpty()) {
            Utils.showToastShort(str("morphe_music_lyrics_transcribe_local_unsupported"));
            return;
        }
        if (!QuickLRCClient.isConfigured()) {
            return;
        }

        final int requestId = ++transcribeRequestId;
        transcribeBusy = true;
        updateTranscribeAffordances();

        QuickLRCClient.transcribe(videoId, lyrics == null ? "" : lyrics.trim(),
                () -> requestId == transcribeRequestId,
                (result, failure) -> {
                    if (requestId != transcribeRequestId) {
                        return;
                    }
                    transcribeBusy = false;
                    if (failure != null) {
                        if (failure != QuickLRCClient.Failure.CANCELLED) {
                            toastError(str(failure == QuickLRCClient.Failure.OUT_OF_CREDITS
                                    ? "morphe_music_lyrics_transcribe_out_of_credits"
                                    : "morphe_music_lyrics_transcribe_failed"));
                        }
                        updateTranscribeAffordances();
                        return;
                    }
                    if (result == null) {
                        toastError(str("morphe_music_lyrics_transcribe_failed"));
                        updateTranscribeAffordances();
                        return;
                    }
                    onTranscriptionReady(result, track);
                });
    }

    /**
     * A finished alignment waits for the user to take it, so nothing they were reading changes
     * under them because a network call came back. A transcription has no previous lyrics to
     * preserve, so it goes straight in.
     */
    private void onTranscriptionReady(Lyrics result, TrackInfo track) {
        Lyrics current = lyrics;
        if (current != null && !current.isEmpty() && current != Lyrics.NOT_FOUND) {
            pendingAlignment = result;
            pendingAlignmentTrack = track;
        } else {
            LyricsManager.getInstance().publishPreferred(result);
            hideTranscribePrompt();
        }
        updateTranscribeAffordances();
    }

    @Override
    public void applyPendingAlignment() {
        Lyrics pending = pendingAlignment;
        TrackInfo track = pendingAlignmentTrack;
        pendingAlignment = null;
        pendingAlignmentTrack = null;
        if (pending == null) {
            return;
        }
        TrackInfo current = LyricsManager.getInstance().getCurrentTrack();
        if (track != null && current != null && !track.equals(current)) {
            // The track moved on while the answer was on its way, so it belongs to neither.
            Utils.showToastShort(str("morphe_music_lyrics_transcribe_cancelled"));
            updateTranscribeAffordances();
            return;
        }
        LyricsManager.getInstance().publishPreferred(pending);
        hideTranscribePrompt();
        updateTranscribeAffordances();
    }

    private void updateTranscribeAffordances() {
        final boolean running = transcribeBusy || QuickLRCClient.isRunning();
        if (transcribePromptView.getVisibility() == VISIBLE) {
            transcribePromptView.setText(str(running
                    ? "morphe_music_lyrics_transcribe_working"
                    : "morphe_music_lyrics_transcribe_prompt"));
        }
        // A pending result is offered in the search dialog; taking this tap instead made the
        // button read as dead.
        TextView alignButton = dialogAlignButton;
        if (alignButton != null) {
            alignButton.setText(pendingAlignment != null
                    ? str("morphe_music_lyrics_transcribe_apply_align")
                    : running
                      ? str("morphe_music_lyrics_transcribe_aligning")
                      : str("morphe_music_lyrics_transcribe_align"));
        }
        updateSectionButton();
    }

    @Override
    public void updateSectionButton() {
        TextView button = dialogSectionButton;
        if (button == null) {
            return;
        }
        LyricsManager manager = LyricsManager.getInstance();
        if (manager.hasPendingSections()) {
            button.setText(str("morphe_music_lyrics_ai_section_apply"));
        } else if (manager.isSectionDetecting()) {
            button.setText(str("morphe_music_lyrics_ai_section_detecting"));
        } else {
            button.setText(str("morphe_music_lyrics_use_ai_section_title"));
        }
    }

    /**
     * Lets the user type the song and artist they want lyrics for. The terms open prefilled
     * with what was searched before, or with the track's untouched metadata - the cleaned
     * track folds fullwidth punctuation to ASCII - and what the search finds replaces the
     * whole candidate queue.
     */
    @Override
    public Lyrics getCurrentLyrics() {
        return lyrics;
    }

    @Nullable
    @Override
    public TrackInfo getCurrentTrack() {
        return LyricsManager.getInstance().getCurrentTrack();
    }

    @Nullable
    @Override
    public Lyrics getPendingAlignment() {
        return pendingAlignment;
    }

    @Override
    public void setDialogAlignButton(@Nullable TextView button) {
        dialogAlignButton = button;
    }

    @Override
    public void setDialogSectionButton(@Nullable TextView button) {
        dialogSectionButton = button;
    }

    @Override
    public void onConfirmSearch(String title, String artist, boolean defaultTerms) {
        refreshInProgress = true;
        setButtonLabel(refreshView, str("morphe_music_lyrics_refreshing"), true);
        LyricsManager.getInstance().searchWithCustomQuery(title, artist, defaultTerms);
    }

    @Override
    public void onSearchDialogDismiss() {
        // Dropped first so nothing touches a detached view. Only a run still going is cut: a
        // result already back is kept, since reopening the dialog still offers it.
        dialogAlignButton = null;
        dialogSectionButton = null;
        if (transcribeBusy || QuickLRCClient.isRunning()) {
            cancelTranscription(false);
        }
    }

    /** A failure the app hit on its own: it still reaches the log, the toast follows the debug switch. */
    private void toastTranslateFailed(@Nullable String reason) {
        toastError(reason == null
                ? str("morphe_music_lyrics_translate_failed")
                : str("morphe_music_lyrics_translate_failed_reason", reason));
    }

    @Override
    public void toastError(String message) {
        if (BaseSettings.DEBUG_TOAST_ON_ERROR.get()) {
            Utils.showToastShort(message);
        }
    }

    private void updateRefreshLabel() {
        if (refreshView != null) {
            setButtonLabel(refreshView, null, false);
        }
    }

    private void updateDuetPaletteLabel() {
        if (duetPaletteView != null) {
            setButtonLabel(duetPaletteView, null, LyricsDuetColors.isEnabled());
        }
    }

    private void resetCopyLabel() {
        setButtonLabel(copyView, null, false);
    }


    /** Height of the region rendered above the original line, i.e. how far the main lyric sits below the row top. */
    private int mainLineOffset(TextView lineView) {
        if (onlyModeState.mode() != OnlyModeState.Mode.NONE) {
            return 0;
        }
        return mainLineOffsetFor(lineView);
    }

    private int mainLineOffsetFor(TextView lineView) {
        if (!(lineView instanceof LyricsLineView view)) {
            return 0;
        }
        return view.leadingMainOffsetPx();
    }

    private void hideSecondaryRegions(boolean trans, Lyrics current) {
        boolean any = false;
        for (TextView lineView : lineViews) {
            if (!(lineView instanceof LyricsLineView view)) {
                continue;
            }
            if (trans ? view.transStart >= 0 : (view.hasRomanizationRegion() || view.rubyActive)) {
                any = true;
                break;
            }
        }
        if (!any) {
            if (trans) {
                cancelNormalTranslate();
                updateTranslateLabel();
                showLyrics(current);
            } else {
                cancelNormalRomanize();
                updateRomanizeLabel();
                showLyrics(hideRuby(current));
            }
            return;
        }

        captureHideScrollAnchor();
        if (trans) {
            cancelNormalTranslate();
            updateTranslateLabel();
            showLyrics(current);
        } else {
            cancelNormalRomanize();
            updateRomanizeLabel();
            showLyrics(hideRuby(current));
        }
    }

    private void captureHideScrollAnchor() {
        clearPendingHideAnchor();
        if (onlyModeState.mode() != OnlyModeState.Mode.NONE) {
            return;
        }
        int index = highlightedIndex;
        if (index < 0 && !lineRows.isEmpty()) {
            index = 0;
        }
        if (index < 0 || index >= lineRows.size() || index >= lineViews.size()) {
            return;
        }
        View row = lineRows.get(index);
        TextView child = lineViews.get(index);
        final int mainOffset = mainLineOffset(child);
        pendingHideAnchorIndex = index;
        pendingHideAnchorScreenY = row.getTop() + row.getTranslationY()
                + child.getTop() + child.getTranslationY() + mainOffset
                - scrollView.getScrollY();
    }

    /** {@return the height of the row's lead line, for a row whose own height is not laid out yet} */
    private static int getPrimaryChildHeight(View row) {
        if (row instanceof ViewGroup vg && vg.getChildCount() > 0) {
            for (int c = 0; c < vg.getChildCount(); c++) {
                View child = vg.getChildAt(c);
                if (child instanceof LyricsLineView llv && llv.isSecondary()) {
                    continue;
                }
                if (child.getVisibility() != View.GONE && child.getHeight() > 0) {
                    return row.getPaddingTop() + child.getHeight() + row.getPaddingBottom();
                }
            }
        }
        return row.getHeight();
    }

    /** {@return where on screen the line being sung is kept} */
    private int getScrollAnchorPx() {
        if (lyrics != null && lyrics.synced() && scrollView.getHeight() > 0) {
            return Math.max(Dim.dp(36), Math.round(scrollView.getHeight() * SCROLL_ANCHOR_RATIO));
        }
        return linesContainer.getPaddingTop() > 0 ? linesContainer.getPaddingTop() : Dim.dp(48);
    }

    /** {@return the lyric scroll-target anchor}; hide-played needs a lower anchor. */
    private int getLyricFocusAnchorPx() {
        return resolveFocusAnchorPx(scrollView.getHeight(), Settings.LYRICS_HIDE_PLAYED.get(),
                getScrollAnchorPx(), Dim.dp(36));
    }

    /** Pure so it can be unit-tested without Android. */
    static int resolveFocusAnchorPx(int viewportH, boolean hidePlayed, int baseAnchorPx,
                                    int minAnchorPx) {
        if (!hidePlayed || viewportH <= 0) {
            return baseAnchorPx;
        }
        return Math.max(minAnchorPx, Math.round(viewportH * HIDE_PLAYED_ANCHOR_RATIO));
    }

    /** {@return the lead lines whose background vocal is in the active set} */
    private Set<Integer> activeSecondaryParents(Set<Integer> activeSet) {
        Set<Integer> parents = new HashSet<>();
        for (int idx : activeSet) {
            if (idx >= 0 && idx < lineViews.size()
                    && lineViews.get(idx) instanceof LyricsLineView slv
                    && slv.isSecondary() && slv.getParentLineIndex() >= 0) {
                parents.add(slv.getParentLineIndex());
            }
        }
        return parents;
    }

    /**
     * {@return whether the background vocal at lineIndex is open for this active set}
     *
     * @param activeParents The lines from {@link #activeSecondaryParents} of the same active set.
     */
    private boolean isSecondaryExpanded(int lineIndex, int parentIndex,
                                        Set<Integer> activeSet, Set<Integer> activeParents) {
        if (lyrics == null || !lyrics.synced() || !Settings.LYRICS_SPLIT_BACKGROUND.get()
                || activeSet.contains(lineIndex)) {
            return true;
        }
        if (isShareSelectionMode) {
            return shareSelection.isSelected(parentIndex);
        }
        return activeSet.contains(parentIndex) || activeParents.contains(parentIndex);
    }

    /** {@return how much the background vocals of this row are about to grow or shrink} */
    private int pendingRowSecondaryDelta(int parentLineIndex, Set<Integer> activeParents) {
        int delta = 0;
        for (int i = 0; i < lineViews.size(); i++) {
            if (lineViews.get(i) instanceof LyricsLineView slv
                    && slv.isSecondary()
                    && slv.getParentLineIndex() == parentLineIndex) {
                delta += slv.getPendingLayoutDelta(
                        isSecondaryExpanded(i, parentLineIndex, activeIndicesSet, activeParents));
            }
        }
        return delta;
    }

    /**
     * {@return how much the gaps and background vocals up to this line are about to grow or
     * shrink, which the layout has not applied yet}
     */
    private int pendingGapDeltaBefore(int lineIndex) {
        int delta = 0;
        for (GapLineView gv : gapLineViews) {
            if (gv.getInterval().beforeLineIndex() <= lineIndex) {
                delta += gv.getPendingLayoutDelta();
            }
        }
        final Set<Integer> activeParents = activeSecondaryParents(activeIndicesSet);
        for (int i = 0; i < lineViews.size(); i++) {
            if (lineViews.get(i) instanceof LyricsLineView slv && slv.isSecondary()) {
                int pIdx = slv.getParentLineIndex();
                if (pIdx >= 0 && pIdx < lineIndex) {
                    delta += slv.getPendingLayoutDelta(
                            isSecondaryExpanded(i, pIdx, activeIndicesSet, activeParents));
                }
            }
        }
        return delta;
    }

    /**
     * {@return the first or last lead line of the run of active lines around this one, such as
     * lines sung together by several singers}
     */
    private int activeGroupEdge(int targetIndex, boolean forward) {
        if (targetIndex < 0 || targetIndex >= lineRows.size()) {
            return targetIndex;
        }
        final boolean targetActive = activeIndicesSet.contains(targetIndex)
                || targetIndex == primaryActiveIndex;
        if (!targetActive || activeIndicesSet.isEmpty()) {
            return targetIndex;
        }
        final int step = forward ? 1 : -1;
        int edge = targetIndex;
        for (int scan = targetIndex + step; scan >= 0 && scan < lineRows.size(); scan += step) {
            if (isSecondaryLineAt(scan)) {
                continue;
            }
            if (!activeIndicesSet.contains(scan)) {
                break;
            }
            if (!forward && retimedLyrics != null && scan < retimedLyrics.size()
                    && seekState.livePosition() > 0L) {
                LyricsRetiming.RetimedEntry cand = retimedLyrics.get(scan);
                if (seekState.livePosition() + LyricsRetiming.SCROLL_LOOK_AHEAD_MIN_MS >= cand.effectiveEndMs()) {
                    break;
                }
            }
            edge = scan;
        }
        return edge;
    }

    private int computeActiveGroupEndIndex(int targetIndex) {
        return activeGroupEdge(targetIndex, true);
    }

    private int clampScrollTargetY(int rawTargetY) {
        return LyricsViewSupport.clampScrollTargetY(
                rawTargetY,
                scrollView.getHeight(),
                linesContainer.getHeight(),
                pendingGapDeltaBefore(Integer.MAX_VALUE));
    }

    /**
     * {@return the scroll position that puts this line, or the whole run of active lines it is
     * in, at the anchor, or -1 when it is not laid out yet}
     *
     * @param targetIndex A line, or the line count for the footer.
     */
    private int computeBlockScrollTargetY(int targetIndex) {
        if (scrollView.getHeight() <= 0 || targetIndex < 0 || targetIndex > lineRows.size()) {
            return -1;
        }
        final int viewportH = scrollView.getHeight();
        final int anchorPx = getScrollAnchorPx();
        final int lyricAnchorPx = getLyricFocusAnchorPx();

        if (targetIndex == lineRows.size()) {
            if (footerContainer.getVisibility() == View.GONE || footerContainer.getHeight() <= 0) {
                return -1;
            }
            return clampScrollTargetY(footerContainer.getTop() + pendingGapDeltaBefore(Integer.MAX_VALUE) - anchorPx);
        }

        View targetRow = lineRows.get(targetIndex);
        if (targetRow.getHeight() <= 0 || linesContainer.getHeight() <= 0) {
            return -1;
        }

        // Ruby/reading sits above the main text; anchor that, not the row top.
        final int mainOffset = targetIndex < lineViews.size()
                ? mainLineOffset(lineViews.get(targetIndex)) : 0;

        final int runStart = activeGroupEdge(targetIndex, false);
        final int runEnd = activeGroupEdge(targetIndex, true);
        int top = Integer.MAX_VALUE;
        int bottom = Integer.MIN_VALUE;
        final Set<Integer> activeParents = activeSecondaryParents(activeIndicesSet);
        final int targetRowTop = targetRow.getTop() + pendingGapDeltaBefore(targetIndex);
        final int targetRowH = (targetRow.getHeight() > 0 ? targetRow.getHeight() : getPrimaryChildHeight(targetRow))
                + pendingRowSecondaryDelta(targetIndex, activeParents);
        final int targetRowBottom = targetRowTop + targetRowH;
        View prevRow = null;
        for (int i = runStart; i <= runEnd; i++) {
            View row = lineRows.get(i);
            // A background vocal shares its lead line's row.
            if (row == prevRow || row.getVisibility() == View.GONE) continue;
            prevRow = row;
            final int rowTop = row.getTop() + pendingGapDeltaBefore(i);
            final int rowH = (row.getHeight() > 0 ? row.getHeight() : getPrimaryChildHeight(row))
                    + pendingRowSecondaryDelta(i, activeParents);
            top = Math.min(top, rowTop);
            bottom = Math.max(bottom, rowTop + rowH);
        }
        if (top == Integer.MAX_VALUE) {
            return clampScrollTargetY(targetRowTop + mainOffset - lyricAnchorPx);
        }

        // Keep simultaneous duet pairs anchored together, while ensuring sequential 3+ line
        // overlaps or long-held upper vocals never trap the newly active primary line down low.
        int targetTop = top;
        final int comfortH = Math.max(Dim.dp(140), Math.round((viewportH - lyricAnchorPx) * 0.45f));
        if (targetRowBottom - targetTop > comfortH && comfortH > 0) {
            targetTop = Math.min(targetRowTop, Math.max(targetTop, targetRowBottom - comfortH));
        }
        final int availableH = viewportH - lyricAnchorPx - Dim.dp(80);
        if (bottom - targetTop > availableH && availableH > 0) {
            targetTop = Math.max(targetTop, bottom - availableH);
        }
        return clampScrollTargetY(targetTop + mainOffset - lyricAnchorPx);
    }

    /** {@return the row a scroll comes from: the line that was sung before, or the fallback} */
    private int scrollReferenceIndex(int fallbackIndex) {
        return previousPrimaryActiveIndex >= 0 ? previousPrimaryActiveIndex : fallbackIndex;
    }

    @Nullable
    private View lineRowAt(int index) {
        return index >= 0 && index < lineRows.size() ? lineRows.get(index) : null;
    }

    private void recomputeAndScroll(int referenceIndex) {
        if (scrollView.getHeight() <= 0) return;
        if (creditLineActive || referenceIndex == lineRows.size()) {
            final int clamped = computeBlockScrollTargetY(lineRows.size());
            if (clamped < 0) return;
            followState.setLastScrollTarget(clamped);
            final int refIdx = scrollReferenceIndex(Math.max(0, lineRows.size() - 1));
            scrollEngine.scrollTo(clamped, footerContainer, lineRows.size(), lineRowAt(refIdx), refIdx,
                    DEFAULT_SCROLL_LOOK_AHEAD_MS, false);
            return;
        }
        final int targetIdx = referenceIndex < 0 ? primaryActiveIndex : referenceIndex;
        if (targetIdx < 0 || targetIdx >= lineRows.size()) {
            return;
        }
        final int clamped = computeBlockScrollTargetY(targetIdx);
        if (clamped < 0) return;
        followState.setLastScrollTarget(clamped);
        scrollToRow(clamped, targetIdx, DEFAULT_SCROLL_LOOK_AHEAD_MS, DEFAULT_SCROLL_LOOK_AHEAD_MS);
    }

    /** Scrolls to a line together with the rest of the active run it starts. */
    private void scrollToRow(int targetY, int index, long lookAheadMs, long timeGapMs) {
        final int startIdx = activeGroupEdge(index, false);
        final View targetView = lineRowAt(startIdx) != null ? lineRowAt(startIdx) : lineRows.get(index);
        final int endIdx = computeActiveGroupEndIndex(index);
        final View endView = lineRowAt(endIdx);
        final int rawRef = scrollReferenceIndex(startIdx);
        final int refIdx = startIdx < index ? Math.min(rawRef, startIdx) : rawRef;
        final View refView = lineRowAt(refIdx);
        scrollEngine.scrollTo(targetY, targetView, startIdx, endView != null ? endView : targetView, endIdx,
                refView != null ? refView : targetView, refIdx, lookAheadMs, timeGapMs, false);
    }

    private void showJumpToCurrentButton() {
        if (lyrics == null || !lyrics.synced()) return;
        if (Settings.LYRICS_SHOW_CURRENT_BUTTON.get()) {
            if (jumpToCurrentView.getParent() == this) {
                jumpToCurrentView.bringToFront();
            }
            jumpToCurrentView.animate().cancel();
            if (jumpToCurrentView.getVisibility() != VISIBLE || jumpToCurrentView.getAlpha() != 1f) {
                jumpToCurrentView.setAlpha(0f);
                jumpToCurrentView.setVisibility(VISIBLE);
                jumpToCurrentView.animate().alpha(1f).setDuration(JUMP_BUTTON_FADE_MS).start();
            }
        }
        fullscreenController.showButton();
    }

    private void hideJumpToCurrentButton() {
        jumpToCurrentView.animate().cancel();
        jumpToCurrentView.setAlpha(0f);
        jumpToCurrentView.setVisibility(GONE);
        fullscreenController.hideButton();
    }

    public boolean isFullscreen() {
        return fullscreenController != null && fullscreenController.isFullscreen();
    }

    public void openFullscreen() {
        if (fullscreenController != null) fullscreenController.openFullscreen();
    }

    ScrollView getScrollView() {
        return scrollView;
    }

    View getTranscribePromptView() {
        return transcribePromptView;
    }

    ViewGroup getButtonRow() {
        return buttonRow;
    }

    View getJumpButton() {
        return jumpToCurrentView;
    }

    boolean isBrowsing() {
        return followState.isBrowsing();
    }

    boolean isButtonRowHiddenForOffset() {
        return offsetState.isButtonRowHiddenForOffset();
    }

    void restoreButtonRowAfterFullscreen() {
        buttonRow.animate().cancel();
        buttonRow.setAlpha(1f);
        updateButtonRowVisibility();
    }

    /**
     * Hands the scrolling back to the lyrics. A fling still running scrolls on, and so starts
     * browsing again.
     */
    private void exitBrowsing() {
        scrollEngine.reset();
        followState.exitBrowsing();
        handler.removeCallbacks(resumeFollowRunnable);
        hideJumpToCurrentButton();
    }

    /** Leaves manual scrolling and goes back to the line, or the instrumental break, being sung. */
    private void onResumeFollow() {
        exitBrowsing();

        final Lyrics current = lyrics;
        if (current == null || !current.synced()) {
            if (highlightedIndex >= 0) {
                updateLinesDepthOfField(activeIndicesSet, highlightedIndex, -1, false);
                scrollToActiveLine(highlightedIndex, false);
            }
            return;
        }
        final long currentPos = LyricsManager.getInstance().getPositionMs();
        final GapInterval activeGi = getActiveGapInterval(currentPos);
        final boolean inGapBreak = activeGi != null && currentPos < activeGi.endMs();
        Set<Integer> activeSet = inGapBreak ? Collections.emptySet() : computeActiveLines(currentPos);
        int active = inGapBreak ? -1 : computePrimaryActiveIndex(activeSet, currentPos);
        if (active < 0 && activeGi != null) {
            active = activeGi.beforeLineIndex();
        }
        if (active < 0) {
            active = primaryActiveIndex >= 0 ? primaryActiveIndex : highlightedIndex;
        }
        if (active < 0) {
            active = Math.max(0, Math.min(lineRows.size() - 1,
                    LyricsRetiming.findLastStartedLineIndex(retimedLyrics, currentPos)));
        }

        previousPrimaryActiveIndex = primaryActiveIndex;
        if (activeSet.isEmpty() && !inGapBreak && active < retimedLyrics.size()) {
            LyricsRetiming.RetimedEntry entry = retimedLyrics.get(active);
            if (currentPos + LyricsRetiming.HIGHLIGHT_LOOK_AHEAD_MS >= entry.startMs()
                    && currentPos <= entry.adjustedEndTimeMs()) {
                activeSet = Collections.singleton(active);
            }
        }
        activeIndicesSet.clear();
        activeIndicesSet.addAll(activeSet);
        highlightedIndex = active;
        primaryActiveIndex = active;
        updateLinesDepthOfField(activeIndicesSet, inGapBreak ? -1 : active,
                inGapBreak ? activeGi.beforeLineIndex() : -1, false);
        GapLineView gv = inGapBreak ? gapLineViewsByLine.get(activeGi.beforeLineIndex()) : null;
        if (gv != null) {
            scrollToGapView(gv, false);
        } else {
            scrollToActiveLine(active, false);
        }
        updateWordSync(currentPos);
    }

    /** {@return the instrumental break showing its dots at this position, if any} */
    @Nullable
    private GapInterval getActiveGapInterval(long currentTime) {
        if (!Settings.LYRICS_GAP_DOTS.get() || lyrics == null || !lyrics.synced() || gapIntervals.isEmpty()) {
            return null;
        }
        for (GapInterval gi : gapIntervals) {
            long startCheck = (gi.beforeLineIndex() == 0)
                    ? gi.startMs()
                    : (gi.startMs() - LyricsRetiming.HIGHLIGHT_LOOK_AHEAD_MS);
            if (currentTime >= startCheck && currentTime < gi.nextStartMs()) {
                return gi;
            }
        }
        return null;
    }

    /** {@return where to scroll to show the dots of a break, which opens at the top for the intro} */
    private int gapScrollTarget(GapLineView gv) {
        final int beforeIdx = gv.getInterval().beforeLineIndex();
        return beforeIdx == 0
                ? 0
                : clampScrollTargetY(gv.getTop() + pendingGapDeltaBefore(beforeIdx - 1) - getScrollAnchorPx());
    }

    private void scrollToGapView(GapLineView gv, boolean forceInstant) {
        scrollToGapView(gv, forceInstant, true);
    }

    private void scrollToGapView(GapLineView gv, boolean forceInstant, boolean retryAfterLayout) {
        if (scrollView.getHeight() <= 0) {
            return;
        }
        if (gv.getHeight() == 0 && gv.getTop() == 0 && gv.getInterval().beforeLineIndex() > 0) {
            // Not laid out yet. The tick scrolls there later if this frame does not do.
            if (retryAfterLayout) {
                gv.post(() -> scrollToGapView(gv, forceInstant, false));
            }
            return;
        }
        final int clamped = gapScrollTarget(gv);
        followState.setLastScrollTarget(clamped);
        if (!Settings.LYRICS_SPRING_SCROLL.get()) {
            if (forceInstant) {
                scrollView.scrollTo(0, clamped);
            } else {
                scrollView.smoothScrollTo(0, clamped);
            }
            return;
        }
        int idx = 0;
        for (int i = 0; i < lineRows.size(); i++) {
            if (lineRows.get(i).getTop() >= gv.getTop()) {
                idx = i;
                break;
            }
        }
        final int refIdx = scrollReferenceIndex(idx);
        final View refView = lineRowAt(refIdx);
        scrollEngine.scrollTo(clamped, gv, idx, refView != null ? refView : gv, refIdx,
                DEFAULT_SCROLL_LOOK_AHEAD_MS, forceInstant);
    }

    private void scrollToActiveLine(int index, boolean forceInstant) {
        scrollToActiveLine(index, forceInstant, true);
    }

    private void scrollToActiveLine(int index, boolean forceInstant, boolean retryAfterLayout) {
        if (index < 0 || index >= lineRows.size() || scrollView.getHeight() <= 0) {
            return;
        }
        View row = lineRows.get(index);
        final int clamped = row.getHeight() == 0 && row.getTop() == 0 && index > 0
                ? -1 : computeBlockScrollTargetY(index);
        if (clamped < 0) {
            // Not laid out yet. The tick scrolls there later if this frame does not do.
            if (retryAfterLayout) {
                row.post(() -> scrollToActiveLine(index, forceInstant, false));
            }
            return;
        }
        followState.setLastScrollTarget(clamped);
        final int refIdx = scrollReferenceIndex(index);
        final View refView = lineRowAt(refIdx);
        scrollEngine.scrollTo(clamped, row, index, refView != null ? refView : row, refIdx,
                DEFAULT_SCROLL_LOOK_AHEAD_MS, forceInstant);
    }

    /**
     * Seeks the video to this time of the lyrics, and holds the highlight there until the
     * player has caught up.
     *
     * @param mainIndex The tapped lead line, which stays the active one meanwhile, or -1.
     */
    private void seekToLyricsTime(long lyricsTimeMs, int mainIndex) {
        exitBrowsing();
        final long videoLength = VideoInformation.getVideoLength();
        LyricsManager manager = LyricsManager.getInstance();
        long target = manager.toVideoTimeMs(lyricsTimeMs
                + Settings.LYRICS_OFFSET_MS.get()
                + manager.getTemporaryOffsetMs());
        if (target < 0) {
            target = 0;
        } else if (videoLength > 0 && target > videoLength) {
            target = videoLength;
        }
        final long seekTime = target;
        final boolean sought = VideoInformation.seekTo(seekTime);
        if (!sought) {
            Logger.printDebug(() -> "Seek to lyrics failed: " + seekTime);
        } else {
            manager.notifyExplicitSeek(seekTime);
        }
        final long lyricSeekPos = Math.max(0L, lyricsTimeMs);
        seekState.requestTappedSeek(lyricSeekPos, SystemClock.uptimeMillis(), mainIndex);
        handleSeekOrRewind(lyricSeekPos);
    }

    private Set<Integer> buildTappedActiveSet(long tapPosMs, int mainIndex, int tappedLineIndex, boolean isSec) {
        if (lyrics == null || !lyrics.synced()) {
            Set<Integer> fallback = new TreeSet<>();
            fallback.add(mainIndex);
            if (isSec && tappedLineIndex >= 0 && tappedLineIndex < lineViews.size()) {
                fallback.add(tappedLineIndex);
            }
            return fallback;
        }
        Set<Integer> base = computeActiveLines(tapPosMs);
        Set<Integer> filtered = (mainIndex < retimedLyrics.size())
                ? filterPinnedTappedActiveSet(base, tapPosMs, tapPosMs, mainIndex, true)
                : new TreeSet<>(Collections.singleton(mainIndex));
        if (isSec && tappedLineIndex >= 0 && tappedLineIndex < lineViews.size()) {
            filtered.add(tappedLineIndex);
        }
        return filtered;
    }

    private Set<Integer> filterPinnedTappedActiveSet(
            Set<Integer> activeSet, long overlapAnchorMs, long cutoffPos, int pinnedTapped, boolean ensureLeadAdded) {
        Set<Integer> filtered = new TreeSet<>(activeSet);
        // Clear preceding lines inside the retiming overlap window so a tap seek does not flash them back on.
        final long overlapLimit = overlapAnchorMs + LyricsRetiming.RETIMING_OVERLAP_THRESHOLD_MS;
        filtered.removeIf(idx -> {
            if (idx == pinnedTapped || idx < 0 || idx >= retimedLyrics.size()) {
                return false;
            }
            final int lead = leadLineIndex(idx);
            if (lead == pinnedTapped) {
                return false;
            }
            if (retimedLyrics.get(idx).actualEndTimeMs() <= cutoffPos) {
                return true;
            }
            return lead < pinnedTapped
                    && lead >= 0
                    && lead < retimedLyrics.size()
                    && retimedLyrics.get(lead).actualEndTimeMs() <= overlapLimit
                    && retimedLyrics.get(idx).actualEndTimeMs() <= overlapLimit;
        });
        if (ensureLeadAdded) {
            filtered.add(pinnedTapped);
        }
        return filtered;
    }

    /** Scrolls without the scroll counting as the user's. */
    private void scrollWithoutBrowsing(int y) {
        followState.setProgrammaticScrolling(true);
        scrollView.scrollTo(0, y);
        followState.setProgrammaticScrolling(false);
    }

    private void clearLines() {
        clearLines(false);
    }

    private void clearLines(boolean preserveReusableCaches) {
        buildGeneration.incrementAndGet();
        lastBuiltInPlaceSignature = null;
        lastBuiltRightAligned = null;
        if (!preserveReusableCaches && isShareSelectionMode) {
            isShareSelectionMode = false;
            shareExportInProgress = false;
            shareSelection.clear();
            shareSelectionBar.animate().cancel();
            shareSelectionBar.setVisibility(GONE);
        }
        exitBrowsing();
        // Removing the rows clamps the scroll position on the next layout, which is no user scroll.
        followState.setProgrammaticScrolling(true);
        try {
            removeLines(preserveReusableCaches);
        } finally {
            scrollView.post(() -> followState.setProgrammaticScrolling(false));
        }
    }

    private void removeLines(boolean preserveReusableCaches) {
        growthAnchorValid = false;
        cancelBatchRevealAnimators();
        for (TextView lineView : lineViews) {
            lineView.animate().cancel();
            if (lineView instanceof LyricsLineView view) {
                // Also cancels the fade, which would otherwise keep a reference to a removed view.
                view.cancelScaleAnimation();
                view.cancelRevealAnimators();
                if (!preserveReusableCaches) {
                    view.releasePendingReusableCache();
                }
            }
        }
        for (View lineRow : lineRows) {
            lineRow.setTranslationY(0f);
        }
        for (GapLineView gv : gapLineViews) {
            gv.destroy();
            linesContainer.removeView(gv);
        }
        gapLineViews.clear();
        gapLineViewsByLine.clear();
        for (View lineRow : new LinkedHashSet<>(lineRows)) {
            linesContainer.removeView(lineRow);
        }
        gapIntervals.clear();
        lineViews.clear();
        lineRows.clear();
        sectionTags.clear();
        agentTags.clear();
        lineWordSpans.clear();
        lineReadingSpans.clear();
        lineOriginalStarts.clear();
        lineUnsungSpans.clear();
        lineIsBackground.clear();
        final ValueAnimator creditAnimator = creditLookAnimator;
        creditLookAnimator = null;
        if (creditAnimator != null) {
            creditAnimator.cancel();
        }
        footerContainer.setTranslationY(0f);
        creditLineActive = false;
        creditLookToAlpha = -1f;
        creditLookToScale = -1f;
        highlightedIndex = -1;
        primaryActiveIndex = -1;
        previousPrimaryActiveIndex = -1;
        activeIndicesSet.clear();
        previousActiveSet.clear();
        lastOverlayIndex = -1;
        lastOverlayHideActive = false;
        followState.setLastScrollTarget(-1);
        seekState.reset();
        retimedLyrics = Collections.emptyList();
        retimedAdjustedEndMax = new long[0];
        if (pendingAnchorScroll != null) {
            linesContainer.getViewTreeObserver().removeOnPreDrawListener(pendingAnchorScroll);
            pendingAnchorScroll = null;
        }
        clearPendingHideAnchor();
    }

    private void forEachBgLine(int start, Lyrics current, IntConsumer action) {
        for (int b = 1; start + b < lineViews.size()
                && start + b < current.lines().size()
                && isSecondaryLineAt(start + b); b++) {
            action.accept(start + b);
        }
    }

    /** {@return the lead line of a background vocal, or the line itself} */
    private int leadLineIndex(int index) {
        return LyricsActiveLines.leadLineIndex(index, activeContext());
    }

    /** {@return the lead lines of these lines, each once, in order} */
    private List<Integer> leadLineIndices(Iterable<Integer> indices) {
        return LyricsActiveLines.leadLineIndices(indices, activeContext());
    }

    /**
     * {@return the lines lit at this position, slightly ahead so a line lights as it is sung: the
     * lines sung, their lead lines, and the background vocals of those that are sung now}
     */
    private Set<Integer> computeActiveLines(long currentTimeMs) {
        return LyricsActiveLines.computeActiveLines(currentTimeMs, activeContext());
    }

    /** {@return the lead line the scroll follows among these active lines} */
    private int computePrimaryActiveIndex(Set<Integer> activeSet, long currentTimeMs) {
        return LyricsActiveLines.computePrimaryActiveIndex(
                activeSet, currentTimeMs, activeContext(), previousPrimaryActiveIndex);
    }

    /** {@return when the line ends: its last word, its retimed end, or else the start of the next line} */
    private long lineEndMs(List<LyricsLine> lines, int index, TextView view) {
        final long wordEnd = view instanceof LyricsLineView llv
                ? llv.getLastWordEndMs() : LyricsLine.NO_TIME;
        return LyricsActiveLines.lineEndMs(lines, index, wordEnd, activeContext());
    }

    private void handleSeekOrRewind(long targetPosMs) {
        if (lyrics == null || lineViews.isEmpty()) return;
        final int lineCount = lineViews.size();
        for (int i = 0; i < lineCount; i++) {
            LyricsLine line = (i < lyrics.lines().size()) ? lyrics.lines().get(i) : null;
            if (line == null) continue;
            long start = line.startTimeMs() - LyricsRetiming.HIGHLIGHT_LOOK_AHEAD_MS;
            TextView tv = lineViews.get(i);
            final long end = lineEndMs(lyrics.lines(), i, tv);
            if (targetPosMs < start) {
                clearWordHighlight(i);
                if (tv instanceof LyricsLineView llv) {
                    llv.setActiveLine(false);
                }
            } else if (targetPosMs >= end) {
                boolean wasActive = activeIndicesSet.contains(i) || i == primaryActiveIndex;
                if (!wasActive) {
                    applyWordColors(i, 0, true);
                    applyBgWordColors(i, 0, true);
                } else {
                    // The line was mid-word when the jump landed. Flipping activeLine alone leaves
                    // positionMs/allSung and the karaoke clip arrays frozen, so the last word keeps
                    // being painted and no invalidate follows for an inactive line.
                    clearWordHighlight(i);
                }
                if (tv instanceof LyricsLineView llv) {
                    llv.setActiveLine(false);
                }
            } else {
                applyWordColors(i, targetPosMs, false);
                applyBgWordColors(i, targetPosMs, false);
                if (tv instanceof LyricsLineView llv) {
                    llv.setActiveLine(true);
                }
            }
        }
        // Keep previousActiveSet so updateWordSync can normalize outgoing lines after a jump;
        // clearing it here (as before) made the deferred clearWordHighlight path unreachable.
    }

    /**
     * {@return the pause between the line sung at this position, with its background vocals,
     * and the next lead line, or {@link Long#MIN_VALUE} after the last line}
     */
    private long currentPauseAfterLineMs(long pos, int refIdx) {
        return LyricsActiveLines.currentPauseAfterLineMs(pos, refIdx, activeContext());
    }

    private void updateHighlight() {
        try {
            Lyrics current = lyrics;
            if (current == null || !current.synced() || lineViews.isEmpty() || !initialBuildComplete) {
                return;
            }

            LyricsManager manager = LyricsManager.getInstance();
            final boolean isPlaying = manager.isPlaying();
            final long rawPos = manager.getPositionMs();
            final boolean hasPendingSeek = seekState.hasPendingSeek();
            final long pos = seekState.resolvePosition(
                    rawPos, SystemClock.uptimeMillis(), isPlaying, manager.isExplicitSeekSettling());
            final long prevPos = seekState.livePosition();
            seekState.noteLivePosition(pos);

            final boolean isInitial = SeekState.isInitialJump(prevPos, pos);
            final boolean isBackward = SeekState.isBackwardJump(prevPos, pos);
            final boolean isForceJump = SeekState.isForceJump(prevPos, pos);
            final boolean isSeek = seekState.consumeSeekPending()
                    || hasPendingSeek || isInitial || isBackward || isForceJump;

            if (isInitial || isBackward || isForceJump) {
                handleSeekOrRewind(pos);
            }

            final boolean springScrollOn = Settings.LYRICS_SPRING_SCROLL.get();
            final boolean gapDotsOn = Settings.LYRICS_GAP_DOTS.get();
            GapInterval activeGi = getActiveGapInterval(pos);
            final boolean inGapBreak = (activeGi != null && pos < activeGi.endMs());
            final boolean gapBreakChanged = (inGapBreak != previousInGapBreak);
            previousInGapBreak = inGapBreak;
            for (GapLineView gv : gapLineViews) {
                boolean shouldBeActive = gapDotsOn && inGapBreak && gv.getInterval() == activeGi;
                gv.updateState(pos, shouldBeActive);
            }

            final int refIdx = Math.max(0, leadLineIndex(primaryActiveIndex >= 0
                    ? primaryActiveIndex : Math.max(0, previousPrimaryActiveIndex)));

            // The scroll starts ahead of the next line, by the pause before it and by how much
            // later the line at the anchor moves than the first line on screen.
            final long pauseMs = currentPauseAfterLineMs(pos, refIdx);
            final long interLineGapMs = pauseMs == Long.MIN_VALUE ? 0L : Math.max(0L, pauseMs);
            final long scrollLookAheadMs;
            if (!springScrollOn) {
                scrollLookAheadMs = LyricsRetiming.HIGHLIGHT_LOOK_AHEAD_MS;
            } else if (pauseMs == Long.MIN_VALUE) {
                scrollLookAheadMs = LyricsRetiming.SCROLL_LOOK_AHEAD_MIN_MS;
            } else {
                scrollLookAheadMs = Math.max(LyricsRetiming.SCROLL_LOOK_AHEAD_MIN_MS,
                        Math.min(LyricsRetiming.SCROLL_LOOK_AHEAD_MAX_MS, pauseMs));
            }
            final int anchorPx = scrollView.getHeight() > 0 ? getScrollAnchorPx() : 0;
            final long staggerLeadMs = springScrollOn
                    ? scrollEngine.computeStaggerLeadMs(scrollLookAheadMs, anchorPx)
                    : 0L;
            final long predictiveTime = pos + scrollLookAheadMs + staggerLeadMs;

            List<Integer> mainPredActiveList = (!inGapBreak && !retimedLyrics.isEmpty())
                    ? leadLineIndices(LyricsRetiming.findActiveRetimedLineIndices(
                    retimedLyrics, retimedAdjustedEndMax, predictiveTime, 50L))
                    : Collections.emptyList();

            final int pinnedTapped = seekState.pinnedTappedMainIndex(pos, isPlaying);
            final int suppressBeforeIdx = (!inGapBreak && pinnedTapped < 0)
                    ? seekState.postTapSuppressAfterIndex(pos)
                    : -1;
            final int filterLeadIdx = pinnedTapped >= 0 ? pinnedTapped : suppressBeforeIdx;
            final long activeLookupPos = (!inGapBreak && pinnedTapped >= 0 && pinnedTapped < retimedLyrics.size())
                    ? Math.max(pos, retimedLyrics.get(pinnedTapped).startMs())
                    : pos;
            Set<Integer> newActiveSet = inGapBreak
                    ? Collections.emptySet()
                    : computeActiveLines(activeLookupPos);
            if (!inGapBreak && filterLeadIdx >= 0 && filterLeadIdx < retimedLyrics.size()) {
                final long overlapAnchorMs = Math.max(activeLookupPos, retimedLyrics.get(filterLeadIdx).startMs());
                final long suppressAnchorMs = pinnedTapped >= 0
                        ? overlapAnchorMs
                        : retimedLyrics.get(filterLeadIdx).startMs();
                newActiveSet = filterPinnedTappedActiveSet(
                        newActiveSet, suppressAnchorMs, activeLookupPos, filterLeadIdx, pinnedTapped >= 0);
            }

            int newPrimary;
            if (inGapBreak) {
                newPrimary = -1;
            } else if (activeGi != null && pos < activeGi.nextStartMs()) {
                newPrimary = Math.max(0, Math.min(activeGi.beforeLineIndex(), lineViews.size() - 1));
            } else if (pinnedTapped >= 0) {
                newPrimary = pinnedTapped;
            } else if (!retimedLyrics.isEmpty() && (pos + LyricsRetiming.SCROLL_LOOK_AHEAD_MIN_MS) < retimedLyrics.get(0).startMs()) {
                newPrimary = 0;
            } else {
                newPrimary = Math.max(0, leadLineIndex(LyricsRetiming.calculatePrimaryRetimedLineIndex(
                        retimedLyrics, mainPredActiveList, predictiveTime, refIdx)));
                // While playing on, the scroll never steps back to an earlier line.
                if (!isSeek && manager.isPlaying() && newPrimary < refIdx
                        && SeekState.crossedForwardJump(prevPos, pos)) {
                    newPrimary = refIdx;
                }
            }
            final boolean isAfterAllLyrics = !inGapBreak
                    && retimedAdjustedEndMax.length > 0
                    && pos > retimedAdjustedEndMax[retimedAdjustedEndMax.length - 1]
                    && newActiveSet.isEmpty()
                    && footerContainer.getVisibility() == VISIBLE;

            if (!inGapBreak && !isAfterAllLyrics && newActiveSet.isEmpty()) {
                boolean primaryStillSinging = true;
                if (newPrimary < retimedLyrics.size()) {
                    LyricsRetiming.RetimedEntry entry = retimedLyrics.get(newPrimary);
                    if (pos + LyricsRetiming.HIGHLIGHT_LOOK_AHEAD_MS < entry.startMs()
                            || pos > entry.effectiveEndMs()) {
                        primaryStillSinging = false;
                    }
                }
                if (primaryStillSinging) {
                    newActiveSet = Collections.singleton(newPrimary);
                }
            }

            boolean creditActiveChanged = (isAfterAllLyrics != creditLineActive);
            creditLineActive = isAfterAllLyrics;

            boolean activeSetChanged = !newActiveSet.equals(activeIndicesSet);
            boolean primaryChanged = (newPrimary != primaryActiveIndex);

            if (activeSetChanged) {
                activeIndicesSet.clear();
                activeIndicesSet.addAll(newActiveSet);
            }
            if (primaryChanged) {
                if (primaryActiveIndex >= 0) {
                    previousPrimaryActiveIndex = primaryActiveIndex;
                }
                primaryActiveIndex = newPrimary;
                highlightedIndex = newPrimary;
            }

            applyLineOverlay(primaryActiveIndex);

            final boolean shouldUpdateLook = isSeek || activeSetChanged || primaryChanged
                    || creditActiveChanged || gapBreakChanged;

            // Scroll first so scrollEngine updates scrollDurationMs before secondary animations start.
            if (!followState.isUserScrolling(SystemClock.uptimeMillis())) {
                if (!springScrollOn) {
                    if (inGapBreak) {
                        final int targetIdx = activeGi.beforeLineIndex();
                        final GapLineView gv = gapLineViewsByLine.get(targetIdx);
                        if (targetIdx == 0) {
                            scrollView.smoothScrollTo(0, 0);
                        } else if (gv != null && gv.getTop() > 0) {
                            scrollView.smoothScrollTo(0, Math.max(0, gapScrollTarget(gv)));
                        } else if (targetIdx < lineRows.size()) {
                            scrollAnchorIntoView(targetIdx, gapBreakChanged || isSeek);
                        }
                    } else if (primaryActiveIndex >= 0 && primaryActiveIndex < lineRows.size()) {
                        // Collapsed rows above the anchor move the target even without a line change.
                        scrollAnchorIntoView(primaryActiveIndex,
                                primaryChanged || activeSetChanged || isSeek
                                        || Settings.LYRICS_HIDE_PLAYED.get());
                    }
                } else if (inGapBreak && scrollView.getHeight() > 0) {
                    final int targetIdx = activeGi.beforeLineIndex();
                    final GapLineView gv = gapLineViewsByLine.get(targetIdx);
                    final View lineRow = lineRowAt(targetIdx);
                    final int clamped;
                    if (targetIdx == 0) {
                        clamped = 0;
                    } else if (gv != null && gv.getTop() > 0) {
                        clamped = gapScrollTarget(gv);
                    } else if (lineRow != null && lineRow.getTop() > 0) {
                        // The dots are not laid out yet, but go right above the line.
                        int openGapH = gv != null ? gv.targetOpenHeightPx() : Dim.dp(GapLineView.TARGET_HEIGHT_DP);
                        clamped = clampScrollTargetY(lineRow.getTop() + pendingGapDeltaBefore(targetIdx)
                                - openGapH - anchorPx);
                    } else {
                        clamped = -1;
                    }
                    if (clamped >= 0) {
                        if (isSeek || clamped != followState.lastScrollTarget()) {
                            followState.setLastScrollTarget(clamped);
                            final View targetView = gv != null ? gv : lineRow;
                            final int prevRef = scrollReferenceIndex(targetIdx);
                            final View refView = lineRowAt(prevRef);
                            scrollEngine.scrollTo(clamped, targetView, targetIdx, null, targetIdx,
                                    refView != null ? refView : targetView, prevRef,
                                    scrollLookAheadMs, interLineGapMs, false);
                        }
                    }
                } else if (creditLineActive) {
                    final int clamped = computeBlockScrollTargetY(lineRows.size());
                    if (clamped >= 0 && (isSeek || creditActiveChanged || followState.lastScrollTarget() < 0)) {
                        followState.setLastScrollTarget(clamped);
                        final int prevRef = primaryActiveIndex >= 0
                                ? primaryActiveIndex : Math.max(0, lineRows.size() - 1);
                        final View refView = lineRowAt(prevRef);
                        scrollEngine.scrollTo(clamped, footerContainer, lineRows.size(), null, lineRows.size(),
                                refView != null ? refView : footerContainer, prevRef,
                                scrollLookAheadMs, interLineGapMs, false);
                    }
                } else if (primaryActiveIndex >= 0 && primaryActiveIndex < lineRows.size()) {
                    final int clamped = computeBlockScrollTargetY(primaryActiveIndex);
                    final boolean groupShifted = activeSetChanged && clamped != followState.lastScrollTarget();
                    if (clamped >= 0 && (isSeek || primaryChanged || groupShifted || creditActiveChanged || followState.lastScrollTarget() < 0)) {
                        if (clamped != followState.lastScrollTarget() || isSeek || primaryChanged) {
                            followState.setLastScrollTarget(clamped);
                            scrollToRow(clamped, primaryActiveIndex, scrollLookAheadMs, interLineGapMs);
                        }
                    }
                }
            }

            if (shouldUpdateLook) {
                // Update word sync before updateLinesDepthOfField so allSung is current when updateLineLook runs.
                updateWordSync(pos);
                updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex,
                        inGapBreak ? activeGi.beforeLineIndex() : -1, false);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "updateHighlight failure", ex);
        }
    }

    /**
     * Gives every line the look of its distance from the line being sung, with the lines
     * further away changing a little later.
     *
     * @param gapFocusIndex The line after the instrumental break being shown, if any.
     */
    private void updateLinesDepthOfField(Set<Integer> activeSet, int primaryIndex, int gapFocusIndex, boolean instant) {
        final boolean isAutoScrollEnabled = !followState.isBrowsing() && !isShareSelectionMode;
        final boolean isLrcSynced = (lyrics != null && lyrics.synced());
        final boolean relaxScrollOn = LyricsViewSupport.isRelaxScrollEnabled();
        final boolean blurInactiveOn = Settings.LYRICS_BLUR_INACTIVE.get() && isAutoScrollEnabled && isLrcSynced;
        final float delayIncrementMs = LyricsRetiming.calculateScrollDelayIncrement(
                scrollEngine.getScrollDurationMs(), relaxScrollOn);
        final int count = lineViews.size();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            final float gapBlurRadius = LyricsViewSupport.inactiveBlurRadius(2, Dim.dp(16f));
            for (GapLineView gv : gapLineViews) {
                boolean isGapFocused = gv.isGapActive() || (gapFocusIndex >= 0 && gv.getInterval().beforeLineIndex() == gapFocusIndex);
                gv.animateBlur((!blurInactiveOn || isGapFocused) ? 0f : gapBlurRadius, instant);
            }
        }

        final int[] mainOrd = new int[count];
        int curOrd = 0;
        for (int i = 0; i < count; i++) {
            TextView lv = lineViews.get(i);
            if (lv instanceof LyricsLineView slv && slv.isSecondary() && slv.getParentLineIndex() >= 0) {
                int pIdx = slv.getParentLineIndex();
                mainOrd[i] = pIdx < i ? mainOrd[pIdx] : Math.max(0, curOrd - 1);
            } else {
                mainOrd[i] = curOrd++;
            }
        }

        int anchorLineIdx = primaryIndex;
        if (anchorLineIdx < 0 && gapFocusIndex >= 0) {
            anchorLineIdx = gapFocusIndex;
        }
        if (anchorLineIdx < 0 && highlightedIndex >= 0) {
            anchorLineIdx = highlightedIndex;
        }
        if (anchorLineIdx < 0 && !activeSet.isEmpty()) {
            for (int act : activeSet) {
                anchorLineIdx = act;
                break;
            }
        }
        final int creditOrd = curOrd;
        final int anchorOrd = creditLineActive
                ? creditOrd
                : ((anchorLineIdx >= 0 && anchorLineIdx < count) ? mainOrd[anchorLineIdx] : -1);

        final Set<Integer> activeParentsFromSecondary = activeSecondaryParents(activeSet);

        final boolean springScrollOn = Settings.LYRICS_SPRING_SCROLL.get();
        final boolean splitBgOn = Settings.LYRICS_SPLIT_BACKGROUND.get();
        for (int i = 0; i < count; i++) {
            final TextView lv = lineViews.get(i);
            if (lv instanceof LyricsLineView slv && slv.isSecondary() && slv.getParentLineIndex() >= 0) {
                int pIdx = slv.getParentLineIndex();
                if (isShareSelectionMode) {
                    boolean parentSelected = shareSelection.isSelected(pIdx);
                    boolean isExpanded = isSecondaryExpanded(i, pIdx, activeSet, activeParentsFromSecondary);
                    slv.updateShareSelectionLook(parentSelected, instant);
                    slv.clearBlur();
                    slv.animateSecondaryExpansion(isExpanded, instant || !splitBgOn);
                    slv.setAlpha((!splitBgOn || parentSelected) ? 1.0f : 0.36f);
                    continue;
                }
                boolean isExpanded = isSecondaryExpanded(i, pIdx, activeSet, activeParentsFromSecondary);
                boolean isLineSinging = !isLrcSynced || activeSet.contains(i);
                final int secDist = lineDistance(isLineSinging, mainOrd[i], anchorOrd);
                final long secStaggerMs = (!splitBgOn && springScrollOn)
                        ? Math.min(MAX_LOOK_STAGGER_MS, Math.round(secDist * delayIncrementMs)) : 0L;
                slv.setActiveLine(isLineSinging);
                slv.setPrewarmMasks(splitBgOn ? (isExpanded || secDist <= 1) : (isLineSinging || secDist <= 1));
                if (splitBgOn && !isExpanded && secDist <= 1) {
                    slv.prewarmUpcomingSecondary();
                }
                slv.updateLineLook(isLineSinging, splitBgOn ? (isLineSinging ? 0 : 1) : secDist,
                        secStaggerMs, isAutoScrollEnabled, isLrcSynced, instant);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (splitBgOn) {
                        slv.clearBlur();
                    } else {
                        animateInactiveLineBlur(slv, blurInactiveOn, isLineSinging, secDist, instant);
                    }
                }
                slv.animateSecondaryExpansion(isExpanded, instant || !splitBgOn);
                continue;
            }

            if (isShareSelectionMode) {
                boolean selected = shareSelection.isSelected(i);
                if (lv instanceof LyricsLineView llv) {
                    llv.updateShareSelectionLook(selected, instant);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        llv.animateBlur(0f, instant);
                    }
                } else {
                    LyricsViewSupport.fadeTo(lv, selected ? 1.0f : 0.36f);
                }
                continue;
            }

            final boolean hasActiveSec = activeParentsFromSecondary.contains(i);
            final boolean isActive = !isLrcSynced || activeSet.contains(i) || hasActiveSec;

            final int dist = lineDistance(isActive, mainOrd[i], anchorOrd);
            final long staggerDelayMs = springScrollOn
                    ? Math.min(MAX_LOOK_STAGGER_MS, Math.round(dist * delayIncrementMs)) : 0L;

            if (lv instanceof LyricsLineView llv) {
                llv.setPrewarmMasks(isActive || dist <= 1);
                llv.updateLineLook(isActive, dist, staggerDelayMs, isAutoScrollEnabled, isLrcSynced, instant);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    animateInactiveLineBlur(llv, blurInactiveOn, isActive, dist, instant);
                }
            } else {
                final float targetAlpha;
                if (!isAutoScrollEnabled) {
                    targetAlpha = LyricsViewSupport.BROWSING_LINE_ALPHA;
                } else if (isActive) {
                    targetAlpha = 1.0f;
                } else {
                    targetAlpha = Settings.LYRICS_FOCUS_SPOTLIGHT.get() ? 0.12f : INACTIVE_LINE_ALPHA;
                }
                LyricsViewSupport.fadeTo(lv, targetAlpha);
            }
        }

        if (footerContainer.getVisibility() == VISIBLE) {
            final int creditDist = lineDistance(!isLrcSynced, creditOrd, anchorOrd);
            final long creditStaggerMs = Math.min(MAX_LOOK_STAGGER_MS, Math.round(creditDist * delayIncrementMs));
            animateCreditBlockLook(creditLineActive, creditDist, creditStaggerMs,
                    isAutoScrollEnabled, isLrcSynced, blurInactiveOn, instant);
        }
    }

    private static int lineDistance(boolean active, int lineOrd, int anchorOrd) {
        return (active || anchorOrd < 0) ? 0 : Math.abs(lineOrd - anchorOrd);
    }

    private static void animateInactiveLineBlur(
            LyricsLineView view, boolean blurInactiveOn, boolean isActive, int dist, boolean instant) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return;
        }
        float targetBlur = (!blurInactiveOn || isActive || dist == 0 || dist > BLUR_MAX_DISTANCE_LINES)
                ? 0f
                : LyricsViewSupport.inactiveBlurRadius(dist, view.getTextSize());
        view.animateBlur(targetBlur, instant);
    }

    private void animateCreditBlockLook(
            boolean isActive,
            int distance,
            long staggerDelayMs,
            boolean isAutoScrollEnabled,
            boolean isLrcSynced,
            boolean blurInactiveOn,
            boolean instant) {
        final boolean focusSpotlightOn = Settings.LYRICS_FOCUS_SPOTLIGHT.get();
        final float targetAlpha;
        if (!isAutoScrollEnabled || !isLrcSynced) {
            targetAlpha = LyricsViewSupport.BROWSING_LINE_ALPHA;
        } else if (isActive) {
            targetAlpha = 1.0f;
        } else if (focusSpotlightOn) {
            targetAlpha = LyricsViewSupport.spotlightAlpha(distance);
        } else {
            targetAlpha = INACTIVE_LINE_ALPHA;
        }
        final float targetScale;
        if (isActive || !isAutoScrollEnabled || !isLrcSynced || LyricsViewSupport.isLineScaleDisabled()) {
            targetScale = 1.0f;
        } else if (focusSpotlightOn) {
            targetScale = LyricsViewSupport.spotlightScale(distance);
        } else {
            targetScale = LyricsViewSupport.INACTIVE_LINE_SCALE;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            float targetBlur = 0f;
            if (blurInactiveOn && !isActive && distance > 0) {
                float em = creditView.getTextSize() > 0f ? creditView.getTextSize() : Dim.dp(16f);
                targetBlur = LyricsViewSupport.inactiveBlurRadius(distance, em);
            }
            footerBlur.animateTo(targetBlur, instant, false);
        }

        final boolean firstLook = creditLookToAlpha < 0f;
        if (!instant && !firstLook
                && Math.abs(creditLookToAlpha - targetAlpha) < 0.001f
                && Math.abs(creditLookToScale - targetScale) < 0.001f) {
            return;
        }
        // Cleared first, or the canceled animator's end listener settles the old target.
        final ValueAnimator running = creditLookAnimator;
        creditLookAnimator = null;
        if (running != null) {
            running.cancel();
        }
        creditLookToAlpha = targetAlpha;
        creditLookToScale = targetScale;
        footerContainer.setPivotX(footerContainer.getPaddingLeft());
        footerContainer.setPivotY(0f);
        if (instant || firstLook) {
            applyCreditLook(targetAlpha, targetScale);
            return;
        }

        final float fromAlpha = creditLookCurAlpha;
        final float fromScale = creditLookCurScale;
        final int alphaMs = Math.max(1, (int) (CREDIT_LOOK_ALPHA_MS + staggerDelayMs));
        final int scaleMs = Math.max(1, (int) (CREDIT_LOOK_SCALE_MS + staggerDelayMs * 2L));
        final int totalMs = Math.max(alphaMs, scaleMs);

        ValueAnimator animator = ValueAnimator.ofFloat(0f, (float) totalMs);
        animator.setDuration(totalMs);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            final float clockMs = (Float) anim.getAnimatedValue();
            final float fAlpha = LyricsViewSupport.EASE.getInterpolation(Math.min(1f, clockMs / alphaMs));
            final float fScale = LyricsViewSupport.EASE.getInterpolation(Math.min(1f, clockMs / scaleMs));
            applyCreditLook(fromAlpha + (targetAlpha - fromAlpha) * fAlpha,
                    fromScale + (targetScale - fromScale) * fScale);
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (creditLookAnimator == animation) {
                    creditLookAnimator = null;
                    applyCreditLook(targetAlpha, targetScale);
                }
            }
        });
        creditLookAnimator = animator;
        animator.start();
    }

    private void applyCreditLook(float alpha, float scale) {
        creditLookCurAlpha = alpha;
        creditLookCurScale = scale;
        footerContainer.setAlpha(alpha);
        footerContainer.setScaleX(scale);
        footerContainer.setScaleY(scale);
    }

    /**
     * Plays the dots over a silence long enough to read as an instrumental break, in place of the
     * section label of the section that comes next.
     *
     * <p>Everything here is derived from the playback position rather than accumulated, so a seek
     * into the middle of a gap simply lands on that gap's frame and a dropped tick cannot leave the
     * label or the dots stranded.
     */
    private void scrollAnchorIntoView(int anchor, boolean lineChanged) {
        if (anchor < 0 || anchor >= lineRows.size() || scrollView.getHeight() <= 0) {
            return;
        }
        if (seekState.isSeekPending() || followState.hasUserScrollGrace(SystemClock.uptimeMillis())) {
            return;
        }
        if (isLayoutRequested()) {
            deferScrollToPreDraw(anchor, lineChanged);
            return;
        }
        final int clamped = computeBlockScrollTargetY(anchor);
        if (clamped < 0) return;
        final int dist = Math.abs(scrollView.getScrollY() - clamped);
        if (dist > scrollView.getHeight() * SCROLL_INSTANT_THRESHOLD_FACTOR) {
            scrollEngine.reset();
            scrollWithoutBrowsing(clamped);
            followState.setLastScrollTarget(clamped);
        } else if (clamped != followState.lastScrollTarget()
                && (lineChanged || dist > scrollView.getHeight() / SCROLL_SMOOTH_THRESHOLD_FACTOR)) {
            followState.setLastScrollTarget(clamped);
            scrollToActiveLine(anchor, false);
        }
    }

    private void deferScrollToPreDraw(int anchor, boolean lineChanged) {
        if (!isAttachedToWindow()) {
            return;
        }
        ViewTreeObserver observer = linesContainer.getViewTreeObserver();
        if (pendingAnchorScroll != null) {
            observer.removeOnPreDrawListener(pendingAnchorScroll);
        }
        final int generation = buildGeneration.get();
        ViewTreeObserver.OnPreDrawListener listener =
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        linesContainer.getViewTreeObserver().removeOnPreDrawListener(this);
                        if (pendingAnchorScroll == this) {
                            pendingAnchorScroll = null;
                        }
                        if (generation == buildGeneration.get()) {
                            scrollAnchorIntoView(anchor, lineChanged);
                        }
                        return true;
                    }
                };
        pendingAnchorScroll = listener;
        observer.addOnPreDrawListener(listener);
    }

    private void applyLineOverlay(int index) {
        final boolean hidePlayed = Settings.LYRICS_HIDE_PLAYED.get();
        final boolean hideUnplayed = Settings.LYRICS_HIDE_UNPLAYED.get();
        final boolean hideActive = hidePlayed || hideUnplayed;
        final boolean modeChanged = hideActive != lastOverlayHideActive;
        lastOverlayHideActive = hideActive;

        if (!hideActive) {
            if (!modeChanged && index == lastOverlayIndex) {
                return;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                linesContainer.suppressLayout(true);
            }
            try {
                for (int i = 0; i < lineRows.size(); i++) {
                    if (lineRows.get(i).getVisibility() != VISIBLE) {
                        lineRows.get(i).setVisibility(VISIBLE);
                    }
                }
            } finally {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    linesContainer.suppressLayout(false);
                }
            }
            lastOverlayIndex = index;
            return;
        }

        if (!modeChanged && index == lastOverlayIndex) {
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            linesContainer.suppressLayout(true);
        }
        try {
            for (int i = 0; i < lineRows.size(); i++) {
                final int newVis;
                if (index < 0) {
                    newVis = hideUnplayed ? GONE : VISIBLE;
                } else if (hidePlayed && i < index) {
                    newVis = GONE;
                } else if (hideUnplayed && i > index) {
                    newVis = GONE;
                } else {
                    newVis = VISIBLE;
                }
                lineRows.get(i).setVisibility(newVis);
            }
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                linesContainer.suppressLayout(false);
            }
        }
        lastOverlayIndex = index;
    }

    private void updateWordSync(long positionMs) {
        if (isShareSelectionMode) {
            return;
        }
        boolean enabled = Settings.LYRICS_WORD_SYNC.get();
        if (enabled != wordSyncWasEnabled) {
            if (!enabled) {
                int count = Math.min(lineWordSpans.size(), lineViews.size());
                for (int i = 0; i < count; i++) {
                    final int lineIndex = i;
                    resetLineForWordSyncOff(lineIndex, activeIndicesSet.contains(lineIndex));
                    if (lyrics != null) {
                        forEachBgLine(lineIndex, lyrics,
                                bg -> resetLineForWordSyncOff(bg, activeIndicesSet.contains(lineIndex)));
                    }
                }
                previousActiveSet.clear();
                wordSyncWasEnabled = false;
                return;
            }
            wordSyncWasEnabled = true;
        }
        if (!enabled) {
            return;
        }

        for (int prevIdx : previousActiveSet) {
            if (activeIndicesSet.contains(prevIdx)) {
                continue;
            }
            // Keep the completion flash on exit; only clear lines before their start.
            LyricsLine prevLine = (lyrics != null && prevIdx >= 0
                    && prevIdx < lyrics.lines().size()) ? lyrics.lines().get(prevIdx) : null;
            if (prevLine != null && positionMs < prevLine.startTimeMs()) {
                clearWordHighlight(prevIdx);
            } else {
                applyFinishedLineHighlight(prevIdx);
            }
        }
        previousActiveSet.clear();
        previousActiveSet.addAll(activeIndicesSet);

        for (int activeIdx : activeIndicesSet) {
            if (activeIdx >= 0 && activeIdx < lineViews.size()) {
                TextView tv = lineViews.get(activeIdx);
                if (activeIdx < lineWordSpans.size() && tv instanceof LyricsLineView llv) {
                    List<WordTiming> spans = lineWordSpans.get(activeIdx);
                    if (spans != null && !spans.isEmpty() && !llv.hasWordTimings()) {
                        int origStart = activeIdx < lineOriginalStarts.size() ? lineOriginalStarts.get(activeIdx) : 0;
                        llv.setHighlight(spans, positionMs, false, llv.effectiveUnsungWordColor(), origStart);
                    }
                }
                final boolean hasWords = (tv instanceof LyricsLineView llv)
                        ? llv.hasWordTimings()
                        : (activeIdx < lineWordSpans.size() && !lineWordSpans.get(activeIdx).isEmpty());
                if (!hasWords) {
                    applyWordColors(activeIdx, 0, true);
                } else {
                    applyWordColors(activeIdx, positionMs, false);
                }
                applyBgWordColors(activeIdx, positionMs, false);
            }
        }
    }

    private void resetLineForWordSyncOff(int line, boolean activeLine) {
        TextView view = lineViews.get(line);
        int activeCol = view instanceof LyricsLineView llv
                ? llv.effectiveLineTextColor() : LyricsColors.lineTextColor();
        int inactiveCol = view instanceof LyricsLineView llv
                ? llv.effectiveUnsungWordColor() : LyricsColors.unsungWordColor();
        view.setTextColor(activeLine ? activeCol : inactiveCol);
        ForegroundColorSpan cached = line < lineUnsungSpans.size()
                ? lineUnsungSpans.get(line) : null;
        if (cached != null) {
            if (lineViews.get(line).getText() instanceof Spannable s) {
                s.removeSpan(cached);
            }
            lineUnsungSpans.set(line, null);
        }
        if (lineViews.get(line) instanceof LyricsLineView lineView) {
            lineView.clearWordPaintState();
            lineView.setHighlight(Collections.emptyList(), 0, false, 0, -1);
        }
    }

    private void applyBgWordColors(int parentIndex, long positionMs, boolean allSung) {
        if (isShareSelectionMode || lyrics == null || parentIndex < 0) return;
        List<LyricsLine> lines = lyrics.lines();
        for (int i = parentIndex + 1; i < lines.size() && isSecondaryLineAt(i); i++) {
            if (!allSung && positionMs != Long.MIN_VALUE) {
                if (activeIndicesSet.contains(i)) {
                    // Handled directly by the activeIndicesSet loop in updateWordSync.
                    continue;
                }
                LyricsLine secLine = lines.get(i);
                if (secLine != null && positionMs >= lineEndMs(lines, i, lineViews.get(i))) {
                    // Secondary vocal already finished singing while parent line continues: keep it allSung.
                    applyWordColors(i, 0, true);
                    continue;
                }
            }
            applyWordColors(i, positionMs, allSung);
        }
    }

    private void resetBgWordColors(int parentIndex) {
        if (lyrics == null) return;
        List<LyricsLine> lines = lyrics.lines();
        for (int i = parentIndex + 1; i < lines.size() && isSecondaryLineAt(i); i++) {
            applyWordColors(i, Long.MIN_VALUE, false);
        }
    }

    private void clearWordHighlight(int lineIndex) {
        applyWordColors(lineIndex, Long.MIN_VALUE, false);
        resetBgWordColors(lineIndex);
    }

    /** Marks a finished lyric as fully sung, so every visual line including wrapped ones lights. */
    private void applyFinishedLineHighlight(int lineIndex) {
        applyWordColors(lineIndex, 0, true);
        applyBgWordColors(lineIndex, 0, true);
    }

    private void applyWordColors(int index, long positionMs, boolean allSung) {
        if (isShareSelectionMode || index < 0 || index >= lineWordSpans.size() || index >= lineViews.size()) {
            return;
        }

        List<WordTiming> timings = lineWordSpans.get(index);
        int origStart = index < lineOriginalStarts.size() ? lineOriginalStarts.get(index) : 0;
        TextView lineView = lineViews.get(index);

        // Remove the cached unsung span when the line is fully sung (or fully cleared),
        // not only on the Long.MIN_VALUE sentinel, so a finished line drops its opaque span.
        if ((positionMs == Long.MIN_VALUE || allSung) && lineView.getText() instanceof Spannable) {
            ForegroundColorSpan cached = index < lineUnsungSpans.size()
                    ? lineUnsungSpans.get(index) : null;
            if (cached != null) {
                ((Spannable) lineView.getText()).removeSpan(cached);
                lineUnsungSpans.set(index, null);
            }
        }

        if (lineView instanceof LyricsLineView) {
            boolean isLineSung = allSung;
            if (!isLineSung && timings.isEmpty() && positionMs != Long.MIN_VALUE && lyrics != null && index < lyrics.lines().size()) {
                long lineStart = lyrics.lines().get(index).startTimeMs();
                isLineSung = (positionMs >= lineStart - 100L);
            }
            ((LyricsLineView) lineView).setHighlight(
                    timings, positionMs, isLineSung,
                    ((LyricsLineView) lineView).effectiveUnsungWordColor(), origStart);
        }
    }

    /**
     * Where the label sits inside its row: flush to the line's edge, so the text it draws lands
     * {@link #SECTION_TAG_PADDING_HORIZONTAL_FACTOR} of the lyrics text size in, a little further
     * in than the dot row below it starts.
     */
    private static FrameLayout.LayoutParams tagLayoutParams(boolean isRightAligned) {
        return new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                (isRightAligned ? Gravity.END : Gravity.START) | Gravity.CENTER_VERTICAL);
    }

    /**
     * How the label or slot is placed in its line: wrapped to what it holds, and set off the line
     * above by the same gap whether it is showing a label or making room for the dots.
     */
    private static FrameLayout.LayoutParams slotLayoutParams() {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = Dim.dp20;
        params.bottomMargin = Dim.dp(6);
        return params;
    }

    /**
     * Builds the frosted glass capsule label that introduces a section or singer
     * above the line it belongs to.
     *
     * @return {@code null} when the line opens no section. The label is always built when there
     * is one, so flipping the setting on can reveal it without rebuilding the lyrics;
     * whether it is shown is decided by its visibility.
     */
    @Nullable
    private static String sectionLabel(LyricsLine line) {
        String songPart = line.songPart();
        return SectionDetector.isSkipLabel(songPart) ? null : songPart;
    }

    @Nullable
    private static TextView createSectionTag(Context context, @Nullable String songPart) {
        if (songPart == null || songPart.isEmpty()) {
            return null;
        }
        TextView tag = new TextView(context);
        tag.setText(songPart);
        tag.setAllCaps(true);
        tag.setLetterSpacing(SECTION_TAG_LETTER_SPACING);
        int baseRgb = LyricsColors.lineTextColor() & 0x00FFFFFF;
        if (baseRgb == 0) {
            baseRgb = 0x00FFFFFF;
        }
        tag.setTextColor(0xEB000000 | baseRgb);
        tag.setTypeface(LyricsFontManager.mainTypeface());
        LyricsViewSupport.applyLyricsBoldPaint(tag.getPaint());
        tag.setSingleLine(true);
        tag.setEllipsize(TextUtils.TruncateAt.END);
        tag.setGravity(Gravity.CENTER);
        tag.setIncludeFontPadding(false);
        tag.setBackground(new PillDrawable());
        tag.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        tag.setVisibility(Settings.LYRICS_SHOW_SECTION.get() ? VISIBLE : GONE);
        return tag;
    }

    /** Tints an agent tag with its duet colour, or the lyric colour when the line has none. */
    private static void applyAgentTagColor(@Nullable TextView tag, int duetColor) {
        if (tag == null) {
            return;
        }
        final int rgb = (duetColor != 0 ? duetColor : LyricsColors.lineTextColor()) & 0x00FFFFFF;
        tag.setTextColor(0xEB000000 | rgb);
        if (tag.getBackground() instanceof PillDrawable pill) {
            pill.setBaseColor(rgb);
        }
    }

    private void refreshAgentTagColors() {
        final LyricsDuetColors.DuetPlan plan = LyricsDuetColors.activePlanFor(lyrics);
        for (int i = 0; i < agentTags.size(); i++) {
            applyAgentTagColor(agentTags.get(i), plan.colorForLine(i));
        }
    }

    private FrameLayout.LayoutParams tagRowLayoutParams(int lineIndex, boolean showSection) {
        FrameLayout.LayoutParams params = slotLayoutParams();
        applyTagRowMargins(params, lineIndex, showSection);
        return params;
    }

    private void applyTagRowMargins(ViewGroup.MarginLayoutParams mlp, int lineIndex, boolean showSection) {
        if (!showSection) {
            mlp.topMargin = 0;
            mlp.bottomMargin = 0;
            return;
        }
        mlp.topMargin = lineIndex > 0 ? Dim.dp20 : (gapLineViewsByLine.get(0) != null ? Dim.dp(6) : 0);
        mlp.bottomMargin = Dim.dp(6);
    }

    private void applyTagListVisibility(List<TextView> tags, boolean showSection, int visibility) {
        for (int i = 0; i < tags.size(); i++) {
            TextView tag = tags.get(i);
            if (tag == null) {
                continue;
            }
            tag.setAlpha(1f);
            if (tag.getVisibility() != visibility) {
                tag.setVisibility(visibility);
            }
            if (tag.getParent() instanceof View tagRow) {
                // Share selection dims the row on purpose; otherwise a row left at alpha 0 by an
                // interrupted fade would keep every label invisible despite the show-section setting.
                if (!isShareSelectionMode) {
                    tagRow.setAlpha(1f);
                }
                if (tagRow.getLayoutParams() instanceof ViewGroup.MarginLayoutParams mlp) {
                    applyTagRowMargins(mlp, i, showSection);
                    tagRow.setLayoutParams(mlp);
                }
            }
        }
    }

    public void applyShowSection() {
        final boolean show = Settings.LYRICS_SHOW_SECTION.get();
        final int visibility = show ? VISIBLE : GONE;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            linesContainer.suppressLayout(true);
        }
        try {
            // A label caught mid-swap would otherwise come back without its opacity.
            applyTagListVisibility(sectionTags, show, visibility);
            applyTagListVisibility(agentTags, show, visibility);
            for (GapLineView gv : gapLineViews) {
                int lineIdx = gv.getInterval().beforeLineIndex();
                boolean hasTag = show && ((lineIdx >= 0 && lineIdx < sectionTags.size() && sectionTags.get(lineIdx) != null)
                        || (lineIdx >= 0 && lineIdx < agentTags.size() && agentTags.get(lineIdx) != null));
                gv.setHasTagBelow(hasTag);
            }
        } finally {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                linesContainer.suppressLayout(false);
            }
        }
    }

    private void createToolbarButtons() {
        copyView = createToolbarButton(buttonRow, Settings.LYRICS_SHOW_COPY_BUTTON.get(),
                COPY_ICON,
                view -> onCopyClicked(),
                view -> {
                    onCopyLongPressed();
                    return true;
                },
                false);
        if (copyView != null) {
            copyView.setContentDescription(str("morphe_settings_copy"));
        }

        translateView = createToolbarButton(buttonRow, Settings.LYRICS_SHOW_TRANSLATE_BUTTON.get(),
                APP_TRANSLATE_ICON,
                view -> onTranslateClicked(),
                view -> {
                    onTranslateLongPressed();
                    return true;
                },
                true);

        romanizeView = createToolbarButton(buttonRow, Settings.LYRICS_SHOW_ROMANIZE_BUTTON.get(),
                APP_ROMANIZE_ICON,
                view -> onRomanizeClicked(),
                view -> {
                    onRomanizeLongPressed();
                    return true;
                },
                true);

        refreshView = createToolbarButton(buttonRow, Settings.LYRICS_SHOW_REFRESH_BUTTON.get(),
                REFRESH_ICON,
                view -> onRefreshClicked(),
                view -> {
                    onRefreshLongPressed();
                    return true;
                },
                true);

        duetPaletteView = createToolbarButton(buttonRow, true,
                DUET_PALETTE_ICON,
                view -> onDuetPaletteClicked(),
                view -> {
                    onDuetPaletteLongPressed();
                    return true;
                },
                true);
        if (duetPaletteView != null) {
            duetPaletteView.setContentDescription(str("morphe_music_lyrics_duet_palette"));
        }
        updateDuetPaletteButtonVisibility();
        updateDuetPaletteButtonLook(LyricsDuetColors.isEnabled());
        normalizeButtonRowSpacing();
    }

    void normalizeButtonRowSpacing() {
        // On a narrow/portrait width the gap tightens so all icon pills stay on screen; a label
        // that would still overflow is caught by the pre-expansion prediction in flashButtonLabel.
        final int gap = toolbarAvailableWidth() < Dim.dp(NARROW_BUTTON_ROW_WIDTH_DP)
                ? Dim.dp4 : Dim.dp12;
        boolean firstShown = true;
        for (int i = 0; i < buttonRow.getChildCount(); i++) {
            View child = buttonRow.getChildAt(i);
            ViewGroup.LayoutParams raw = child.getLayoutParams();
            if (!(raw instanceof LinearLayout.LayoutParams params)) {
                continue;
            }
            final boolean shown = child.getVisibility() != GONE;
            final int margin = shown && !firstShown ? gap : 0;
            if (shown) {
                firstShown = false;
            }
            params.leftMargin = margin;
            params.rightMargin = 0;
            params.setMarginStart(margin);
            params.setMarginEnd(0);
            child.setLayoutParams(params);
        }
    }

    public void applyToolbarButtonSettings() {
        if (isShareSelectionMode) {
            exitShareSelectionMode();
        }
        // Every button is about to be thrown away, so the pill goes with them: leaving it up
        // would strand it in a row that no longer holds the two it stands in for.
        final boolean dualWasUp = onlyModeState.mode() == OnlyModeState.Mode.BOTH;
        if (dualWasUp) {
            exitDualMode(true);
        }
        onlyModeState.setDualPillActive(false);
        buttonRow.removeAllViews();
        hiddenToolbarButtons.clear();
        createToolbarButtons();
        fullscreenController.onToolbarRebuilt();
        // The row is shown with the lyrics, so a rebuild while they are loading leaves it hidden.
        if (footerContainer.getVisibility() == VISIBLE) {
            updateButtonRowVisibility();
        }
        updateTranslateLabel();
        updateRomanizeLabel();
        updateRefreshLabel();
        if (transcribePromptView.getVisibility() == VISIBLE) {
            showOnlyRefreshButton();
        }
        // Lines laid out against the old row have to be measured again against the new one.
        final Lyrics current = lyrics;
        if (dualWasUp && current != null && !current.isEmpty()) {
            fadeOutAndRebuild(current);
        }
    }

    /** Rebuilds all lyric lines, section tags, and footer views with the newly uploaded or reset font. */
    public void applyCustomFont() {
        creditView.setTypeface(LyricsFontManager.regularOrMainTypeface());
        LyricsViewSupport.applyFooterStyle(footerView);
        LyricsViewSupport.applyFooterStyle(transcribePromptView);
        lastBuiltInPlaceSignature = null;
        Lyrics current = lyrics;
        if (current != null && !current.isEmpty()) {
            showLyrics(current);
        }
    }

    private void enterShareSelectionMode(int preselectIndex) {
        Lyrics current = lyrics;
        if (current == null || current.isEmpty()) {
            return;
        }
        if (isShareSelectionMode) {
            exitShareSelectionMode();
            return;
        }
        isShareSelectionMode = true;
        shareExportInProgress = false;
        shareSelection.preselectActiveLines(
                current.lines(),
                activeIndicesSet,
                primaryActiveIndex,
                highlightedIndex);
        if (preselectIndex >= 0 && preselectIndex < current.lines().size()
                && LyricsShareSelection.isSelectableLine(current.lines().get(preselectIndex))) {
            shareSelection.clear();
            shareSelection.toggle(preselectIndex);
        }

        List<Integer> preselected = shareSelection.selectedIndicesInOrder();
        int anchorCandidate = preselected.isEmpty()
                ? (primaryActiveIndex >= 0 ? primaryActiveIndex : highlightedIndex)
                : preselected.get(0);
        final int anchorIdx = (anchorCandidate >= 0 && anchorCandidate < lineRows.size()) ? anchorCandidate : -1;
        final int preAnchorTop = anchorIdx >= 0 ? lineRows.get(anchorIdx).getTop() : 0;

        followState.setBrowsing(true);
        scrollEngine.reset();
        handler.removeCallbacks(resumeFollowRunnable);
        hideJumpToCurrentButton();
        hideTemporaryOffsetUi();

        buttonRow.setVisibility(GONE);
        updateShareSelectionBarState();
        shareSelectionBar.animate().cancel();
        shareSelectionBar.setAlpha(0f);
        shareSelectionBar.setTranslationY(Dim.dp16);
        shareSelectionBar.setVisibility(VISIBLE);
        shareSelectionBar.bringToFront();
        shareSelectionBar.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(200L)
                .setInterpolator(LyricsViewSupport.FAST_OUT_SLOW_IN)
                .start();

        applyShareSelectionHighlights();
        updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, true);
        if (anchorIdx >= 0) {
            linesContainer.post(() -> {
                if (isShareSelectionMode && anchorIdx < lineRows.size()) {
                    int delta = lineRows.get(anchorIdx).getTop() - preAnchorTop;
                    if (delta != 0) {
                        followState.setProgrammaticScrolling(true);
                        scrollView.scrollBy(0, delta);
                        followState.setProgrammaticScrolling(false);
                    }
                }
            });
        }
        shareSelectionBar.requestFocus();
    }

    private void exitShareSelectionMode() {
        if (!isShareSelectionMode) {
            return;
        }
        isShareSelectionMode = false;
        shareExportInProgress = false;
        shareSelection.clear();
        applyShareSelectionHighlights();
        for (TextView lv : lineViews) {
            if (lv instanceof LyricsLineView llv) {
                llv.resetShareSelectionWordState();
            }
        }

        shareSelectionBar.animate().cancel();
        shareSelectionBar.setVisibility(GONE);
        buttonRow.setAlpha(1f);
        updateButtonRowVisibility();
        restoreOffsetRulerIfNeeded();
        if (lyrics != null && lyrics.synced()) {
            long pos = LyricsManager.getInstance().getPositionMs();
            handleSeekOrRewind(pos);
            updateWordSync(pos);
        }
        updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, true);
        onResumeFollow();
    }

    private void toggleShareLineSelection(int lineIndex) {
        if (!isShareSelectionMode || shareExportInProgress) {
            return;
        }
        Lyrics current = lyrics;
        if (current == null || lineIndex < 0 || lineIndex >= current.lines().size()) {
            return;
        }
        if (!LyricsShareSelection.isSelectableLine(current.lines().get(lineIndex))) {
            return;
        }
        if (!shareSelection.toggle(lineIndex)) {
            Utils.showToastShort(str("morphe_music_lyrics_share_max_lines"));
            return;
        }
        updateShareSelectionBarState();
        updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, true);
        applyShareSelectionHighlights();
    }

    private void updateShareSelectionBarState() {
        int count = shareSelection.count();
        if (count == 0) {
            shareSelectionCountView.setText(str("morphe_music_lyrics_share_select_hint"));
        } else {
            shareSelectionCountView.setText(String.format(
                    Locale.getDefault(),
                    str("morphe_music_lyrics_share_count"),
                    count,
                    LyricsShareSelection.LYRICS_SHARE_LINE_LIMIT));
        }
        boolean canShare = count >= 1 && !shareExportInProgress;
        shareSelectionConfirmButton.setEnabled(canShare);
        shareSelectionConfirmButton.setAlpha(canShare ? 1f : 0.45f);
        shareSelectionCancelButton.setEnabled(!shareExportInProgress);
        shareSelectionCancelButton.setAlpha(shareExportInProgress ? 0.45f : 1f);
    }

    private void applyShareSelectionHighlights() {
        final int count = Math.min(lineViews.size(), lineRows.size());
        for (int i = 0; i < count; i++) {
            TextView lv = lineViews.get(i);
            if (lv instanceof LyricsLineView slv && slv.isSecondary()) {
                if (!isShareSelectionMode) {
                    slv.setAlpha(1.0f);
                }
                continue;
            }
            View row = lineRows.get(i);
            if (row == null) {
                continue;
            }
            boolean selected = isShareSelectionMode && shareSelection.isSelected(i);
            View tagRow = findTagRowChild(row);
            if (tagRow != null) {
                tagRow.setAlpha(isShareSelectionMode ? (selected ? 0.90f : 0.36f) : 1.0f);
            }
        }
        linesContainer.invalidate();
    }

    /**
     * Draws frosted glass selection capsules directly on {@link #linesContainer} into its horizontal
     * padding so line views keep constant width and never re-wrap or shift scroll position.
     */
    private void drawShareSelectionPills(Canvas canvas) {
        if (!isShareSelectionMode || shareSelection.count() == 0) {
            return;
        }
        final int containerW = linesContainer.getWidth();
        if (containerW <= 0) {
            return;
        }
        final int count = Math.min(lineViews.size(), lineRows.size());
        final float padOut = Dim.dp(12);
        final float radiusPx = Dim.dp(16);

        for (int i = 0; i < count; i++) {
            TextView lv = lineViews.get(i);
            if (lv instanceof LyricsLineView slv && slv.isSecondary()) {
                continue;
            }
            if (!shareSelection.isSelected(i)) {
                continue;
            }
            View row = lineRows.get(i);
            if (row == null || row.getVisibility() != VISIBLE) {
                continue;
            }
            int childTop = row.getHeight();
            int childBottom = 0;
            if (row instanceof ViewGroup vg) {
                for (int c = 0; c < vg.getChildCount(); c++) {
                    View child = vg.getChildAt(c);
                    if (child instanceof LyricsLineView && child.getVisibility() != GONE) {
                        childTop = Math.min(childTop, child.getTop());
                        childBottom = Math.max(childBottom, child.getBottom());
                    }
                }
            }
            if (childBottom <= childTop) {
                childTop = 0;
                childBottom = row.getHeight();
            }
            float left = Math.max(0, row.getLeft() + row.getPaddingLeft() - padOut);
            float right = Math.min(containerW, row.getRight() - row.getPaddingRight() + padOut);
            float top = row.getTop() + Math.max(0, childTop - Dim.dp(2));
            float bottom = row.getTop() + Math.min(row.getHeight(), childBottom + Dim.dp(2));
            if (right <= left || bottom <= top) {
                continue;
            }
            sharePillRect.set(left, top, right, bottom);
            canvas.drawRoundRect(sharePillRect, radiusPx, radiusPx, sharePillFillPaint);
        }
    }

    @Nullable
    private static View findTagRowChild(View row) {
        if (!(row instanceof ViewGroup vg)) {
            return null;
        }
        for (int c = 0; c < vg.getChildCount(); c++) {
            View child = vg.getChildAt(c);
            if (!(child instanceof LyricsLineView)) {
                return child;
            }
        }
        return null;
    }

    private void onConfirmShareSelection() {
        if (!isShareSelectionMode || shareExportInProgress || !shareSelection.hasSelection()) {
            return;
        }
        Lyrics current = lyrics;
        if (current == null || current.isEmpty()) {
            return;
        }
        List<LyricsLine> allLines = current.lines();
        List<Integer> selectedIndices = shareSelection.selectedIndicesInOrder();
        final LyricsDuetColors.DuetPlan duetPlan = LyricsDuetColors.activePlanFor(current);
        List<LyricsShareCardRenderer.ShareLineEntry> entries = new ArrayList<>(selectedIndices.size());
        for (int idx : selectedIndices) {
            if (idx < 0 || idx >= allLines.size()) {
                continue;
            }
            LyricsLine line = allLines.get(idx);
            String origRaw = LyricsPresentation.formatText(LyricsTextUtils.displayLineText(line));
            String original = origRaw.trim();
            if (original.isEmpty() || "♪".equals(original)) {
                continue;
            }

            String roma = resolveRomanizationForShare(line, idx);
            String transRaw = LyricsSpanBuilder.translationAt(line, idx, translatedLines);
            String trans = transRaw != null ? LyricsPresentation.formatText(transRaw).trim() : null;
            if (trans != null && (trans.isEmpty() || trans.equalsIgnoreCase(original))) {
                trans = null;
            }

            StringBuilder bgBefore = new StringBuilder();
            StringBuilder bgAfter = new StringBuilder();
            for (int j = 0; j < lineViews.size() && j < allLines.size(); j++) {
                if (lineViews.get(j) instanceof LyricsLineView slv
                        && slv.isSecondary() && slv.getParentLineIndex() == idx) {
                    String bgText = LyricsPresentation.formatText(
                            LyricsTextUtils.displayLineText(allLines.get(j))).trim();
                    if (!bgText.isEmpty() && !"♪".equals(bgText)) {
                        StringBuilder target = LyricsSectionTags.isBgBeforeMain(allLines, idx, j)
                                ? bgBefore : bgAfter;
                        if (Utils.isNotEmpty(target)) target.append('\n');
                        target.append(bgText);
                    }
                }
            }

            boolean isRight = idx < lineViews.size()
                    && lineViews.get(idx) instanceof LyricsLineView llv
                    && llv.isRightAligned();
            boolean isRtl = ScriptDetector.isLineRtl(original);

            entries.add(new LyricsShareCardRenderer.ShareLineEntry(
                    original,
                    roma,
                    trans,
                    Utils.isNotEmpty(bgBefore) ? bgBefore.toString() : null,
                    Utils.isNotEmpty(bgAfter) ? bgAfter.toString() : null,
                    isRight,
                    isRtl,
                    line.isCentered(),
                    duetPlan.colorForLine(idx)));
        }
        if (entries.isEmpty()) {
            return;
        }

        final TrackInfo track = LyricsManager.getInstance().getCurrentTrack();
        LyricsTextUtils.VisibleLines visible =
                LyricsTextUtils.visibleLines(current, track, translatedLines);
        List<String> allLyricLines = visible.source();
        List<String> translatedLyricLines = visible.translated();

        shareExportInProgress = true;
        updateShareSelectionBarState();

        final Context panelContext = getContext();
        final String rawTitle = LyricsManager.getInstance().getCurrentRawTitle();
        final String rawArtist = LyricsManager.getInstance().getCurrentRawArtist();
        final boolean forceCenter = Settings.isAlignmentCenter();
        final boolean swapTransRoma = Settings.LYRICS_SWAP_TRANS_ROMA.get();
        final boolean initialRomaOn = romanizedLines != null || perWordRomaji
                || onlyModeState.mode() == OnlyModeState.Mode.ROMA || onlyModeState.mode() == OnlyModeState.Mode.BOTH;
        final boolean initialTransOn = (translatedLines != null && !translatedLines.isEmpty())
                || onlyModeState.mode() == OnlyModeState.Mode.TRANS || onlyModeState.mode() == OnlyModeState.Mode.BOTH;

        Utils.runOnBackgroundThread(() -> {
            try {
                DynamicBackgroundView.ShareSnapshot snapshot = dynamicBackgroundView.captureShareSnapshot();
                Utils.runOnMainThread(() -> {
                    if (!isAttachedToWindow() || !isShareSelectionMode) {
                        shareExportInProgress = false;
                        updateShareSelectionBarState();
                        if (snapshot.blurredMesh() != null && !snapshot.blurredMesh().isRecycled()) {
                            snapshot.blurredMesh().recycle();
                        }
                        if (snapshot.ownsArtwork() && snapshot.artwork() != null && !snapshot.artwork().isRecycled()) {
                            snapshot.artwork().recycle();
                        }
                        return;
                    }
                    LyricsShareDialog.show(
                            panelContext,
                            entries,
                            allLyricLines,
                            translatedLyricLines,
                            track,
                            rawTitle,
                            rawArtist,
                            snapshot,
                            initialRomaOn,
                            initialTransOn,
                            swapTransRoma,
                            forceCenter,
                            this::exitShareSelectionMode,
                            () -> {
                                shareExportInProgress = false;
                                updateShareSelectionBarState();
                            });
                });
            } catch (Throwable ex) {
                Logger.printException(() -> "Failed to capture share card preview snapshot", ex);
                Utils.runOnMainThread(() -> {
                    shareExportInProgress = false;
                    updateShareSelectionBarState();
                    Utils.showToastShort(str("morphe_music_lyrics_share_failed"));
                });
            }
        });
    }

    @Nullable
    private String resolveRomanizationForShare(LyricsLine line, int idx) {
        String orig = LyricsPresentation.formatText(LyricsTextUtils.displayLineText(line)).trim();
        List<WordTiming> wt = idx < lineWordSpans.size() ? lineWordSpans.get(idx) : null;
        String roma = LyricsReadingCalc.shareRomanization(
                line, idx, romanizedLines, perWordRomaji, wt, orig);
        if (roma == null) {
            return null;
        }
        String clean = LyricsPresentation.formatText(roma).trim();
        if (clean.isEmpty() || clean.equalsIgnoreCase(orig)) {
            return null;
        }
        return clean;
    }

    /** Fades the lines out, then builds them again once they are gone. */
    private void fadeOutAndRebuild(Lyrics current) {
        contentOutPending = true;
        wholeFadeNextBuild = true;
        onlyModeState.setDisplayed(onlyModeState.mode());
        final int outGeneration = buildGeneration.get();
        for (TextView lineView : lineViews) {
            if (lineView instanceof LyricsLineView view) {
                view.animateContentOut();
            }
        }
        handler.postDelayed(() -> {
            contentOutPending = false;
            if (outGeneration == buildGeneration.get() && lyrics == current) {
                showLyrics(current);
            }
        }, SECONDARY_REVEAL_MILLISECONDS);
    }

    /**
     * Re-renders the lines for a setting that only changes how the existing text is laid out,
     * such as which side leads. Rebuilding is what picks the new reading up, so without this the
     * change would only show on the next track.
     */
    public void applyLyricLayoutSettings() {
        Lyrics current = lyrics;
        if (current == null || current.isEmpty()) {
            return;
        }
        showLyrics(current);
        refreshDualPillIcons();
    }

    /**
     * Re-orders the pill's icons to lead with whichever side is the main one now. The lines were
     * just rebuilt around the new reading, so the pill has to follow or the two disagree. While
     * the label is up there is nothing to reorder; settleDualPill reads the new setting when it
     * brings the icons back.
     */
    private void refreshDualPillIcons() {
        TextView pill = dualPillView;
        if (!onlyModeState.dualPillActive() || pill == null || Utils.isNotEmpty(pill.getText())) {
            return;
        }
        renderDualPill(pill, false);
    }

    /** Word sync decides the karaoke state and lays the line out, so the lines need rebuilding. */
    public void applyWordAnimationSettings() {
        for (TextView tv : lineViews) {
            if (tv instanceof LyricsLineView llv) {
                llv.onWordAnimationSettingsChanged();
            }
        }
    }

    public void applyTuningSettings() {
        // Clear any frozen word paint left by a mid-word rebuild, then rebuild with the new values.
        for (int i = 0; i < lineViews.size(); i++) {
            clearWordHighlight(i);
        }
        SpringEasing.onTuningChanged();
        LyricsViewSupport.onTuningChanged();
        WordAnimationUtils.onTuningChanged();
        LyricsGlyphMaskCache.onTuningChanged();
        if (scrollEngine != null) {
            scrollEngine.reset();
        }
        applyLyricLayoutSettings();
        if (fullscreenController != null) {
            fullscreenController.applySetting();
        }
    }

    public void applyWordSyncSetting() {
        final boolean enabled = Settings.LYRICS_WORD_SYNC.get();
        // Drop any in-flight async build pass so it cannot re-attach an unsung span after the clear.
        buildGeneration.incrementAndGet();
        final int count = Math.min(lineViews.size(), lyrics == null ? 0 : lyrics.lines().size());
        if (!enabled && lyrics != null) {
            // The tick would spot the change and clear every line, but only on the frame it
            // notices, and the rebuild below replaces the lines before then. Turning it off
            // without that leaves the last word's highlight painted on.
            for (int i = 0; i < count; i++) {
                final boolean isActive = activeIndicesSet.contains(i);
                resetLineForWordSyncOff(i, isActive);
                forEachBgLine(i, lyrics, bg -> resetLineForWordSyncOff(bg, isActive));
            }
            previousActiveSet.clear();
        }
        wordSyncWasEnabled = enabled;
        applyLyricLayoutSettings();
    }

    public void applySpringScrollSetting() {
        final boolean enabled = Settings.LYRICS_SPRING_SCROLL.get();
        scrollEngine.setSpringScrollEnabled(enabled);
        scrollEngine.reset();
        followState.setLastScrollTarget(-1);
        if (!enabled) {
            for (View row : lineRows) {
                if (row != null) {
                    row.setTranslationY(0f);
                }
            }
            for (TextView lv : lineViews) {
                if (lv instanceof LyricsLineView llv) {
                    llv.resetInnerFlips();
                } else if (lv != null) {
                    lv.setTranslationY(0f);
                }
            }
            for (GapLineView gv : gapLineViews) {
                if (gv != null) {
                    gv.setTranslationY(0f);
                }
            }
            if (footerContainer != null) {
                footerContainer.setTranslationY(0f);
            }
            if (primaryActiveIndex >= 0 && primaryActiveIndex < lineRows.size()) {
                scrollAnchorIntoView(primaryActiveIndex, true);
            } else if (highlightedIndex >= 0 && highlightedIndex < lineRows.size()) {
                scrollAnchorIntoView(highlightedIndex, true);
            }
        }
        if (lyrics != null && !lyrics.isEmpty()) {
            updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, true);
            updateHighlight();
        }
    }

    public void applyGapDotsSetting() {
        final boolean gapDotsOn = Settings.LYRICS_GAP_DOTS.get();
        if (!gapDotsOn) {
            for (GapLineView gv : gapLineViews) {
                gv.hide();
            }
        }
        followState.setLastScrollTarget(-1);
        if (lyrics != null && !lyrics.isEmpty()) {
            updateHighlight();
        }
    }

    public void applyFocusSpotlightSetting() {
        if (lyrics != null && !lyrics.isEmpty()) {
            updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, true);
            updateHighlight();
        }
    }

    private int currentTextSizeSp() {
        return LyricsViewSupport.currentTextSizeSp(isFullscreen());
    }

    /**
     * Applies the tag's size, padding and width cap from the current text size. The padding
     * compensates the letter spacing left after the last glyph so the text stays optically
     * centered, and the cap keeps a long label inside the lyrics container.
     */
    private void applyTagMetrics(TextView tag) {
        if (tag == null) {
            return;
        }
        final int textSize = currentTextSizeSp();
        final int tagSize = LyricsViewSupport.sectionTagTextSizeSp(textSize);
        tag.setTextSize(TypedValue.COMPLEX_UNIT_SP, tagSize);
        final int insetH = LyricsViewSupport.sectionTagPaddingHorizontal(tag.getContext(), textSize);
        final int insetV = LyricsViewSupport.scaledPixels(tag.getContext(),
                SECTION_TAG_PADDING_VERTICAL_FACTOR, textSize);
        final int trailing = Math.round(SECTION_TAG_LETTER_SPACING * tag.getTextSize());
        tag.setPadding(insetH, insetV, Math.max(0, insetH - trailing), insetV);
        if (linesContainer != null) {
            final int contentW = linesContainer.getWidth()
                    - linesContainer.getPaddingLeft() - linesContainer.getPaddingRight();
            if (contentW > 0) {
                tag.setMaxWidth(contentW);
            }
        }
    }

    public void applyTextSize() {
        final int textSize = currentTextSizeSp();
        final int count = Math.min(lineViews.size(), lineIsBackground.size());
        for (int i = 0; i < count; i++) {
            final boolean isBackground = Boolean.TRUE.equals(lineIsBackground.get(i));
            TextView lineView = lineViews.get(i);
            lineView.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                    LyricsViewSupport.lineTextSizeSp(isBackground, textSize));
            // Same inputs as styleLineView, so a resize gives the spacing a rebuild would.
            LyricsLine line = (lyrics != null && i < lyrics.lines().size()) ? lyrics.lines().get(i) : null;
            if (line != null) {
                lineView.setLetterSpacing(LyricsViewSupport.lineLetterSpacing(line.text(), textSize));
            }
        }
        // Tracks the text size too, so a stale inset would not move with the text.
        for (TextView tag : sectionTags) {
            applyTagMetrics(tag);
        }
        for (TextView tag : agentTags) {
            applyTagMetrics(tag);
        }
    }

    public void applyLineScale() {
        updateLinesDepthOfField(activeIndicesSet, primaryActiveIndex, -1, false);
    }

    public void applyHideInfo() {
        CharSequence info = creditView.getText();
        final boolean visible = !Settings.LYRICS_HIDE_INFO.get()
                && Utils.isNotEmpty(info);
        creditView.setVisibility(visible ? VISIBLE : GONE);
    }

    public void applyDynamicBackgroundSettings() {
        applyBackground();
        applyTextColorForCurrentState();
        dynamicBackgroundView.onSettingsChanged();
    }

    public void applyLineOverlaySettings() {
        applyLineOverlay(highlightedIndex);
        updateLinesContainerPadding();
        // Visible rows changed height: invalidate the cached target so the panel re-anchors.
        followState.setLastScrollTarget(-1);
        final int anchor = highlightedIndex >= 0 && highlightedIndex < lineRows.size()
                ? highlightedIndex
                : primaryActiveIndex;
        if (anchor >= 0 && anchor < lineRows.size()) {
            scrollAnchorIntoView(anchor, true);
        }
    }

    /**
     * Styles the button as a pill, the shape the app uses for the buttons under its
     * own lyrics, with the background taken from the app palette so it follows the theme.
     *
     * @param iconName Drawable name for the button icon, or {@code null} for a text only button.
     */
    private TextView createToolbarButton(LinearLayout parent, boolean enabled,
                                         @Nullable String iconName,
                                         View.OnClickListener onClick,
                                         View.OnLongClickListener onLongClick,
                                         boolean startMargin) {
        if (!enabled) {
            return null;
        }
        TextView button = new TextView(parent.getContext());
        applyButtonStyle(button, iconName);
        button.setOnClickListener(onClick);
        button.setOnLongClickListener(onLongClick);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        if (startMargin) {
            params.setMarginStart(Dim.dp12);
        }
        parent.addView(button, params);
        return button;
    }

    /**
     * Folds the two buttons into a pill of their own for the dual mode. It is a real button
     * rather than one of the two stretched, so it carries both icons itself and leaves no width
     * or margin behind to undo when the mode ends.
     */
    private void mergeButtonsIntoPill() {
        TextView translate = translateView;
        TextView romanize = romanizeView;
        if (translate == null || romanize == null || onlyModeState.dualPillActive()) {
            return;
        }
        // A gesture cut short can leave either button mid-fade; start from whole.
        translate.setVisibility(VISIBLE);
        translate.setAlpha(1f);
        translate.setScaleX(1f);
        translate.setScaleY(1f);
        romanize.setVisibility(VISIBLE);
        romanize.setAlpha(1f);
        romanize.setScaleX(1f);
        romanize.setScaleY(1f);

        // Claimed before it is on screen so a tap during the cross-fade is read as the pill's.
        TextView pill = createDualPill();
        dualPillView = pill;
        onlyModeState.setDualPillActive(true);
        // The slot the translation button holds, which is where the pill ends up: the gap of the
        // button it stands in for, or it would sit flush against the copy button.
        final int at = buttonRow.indexOfChild(translate);

        // Both fade together, so the merge reads the same whichever side it was entered from.
        LyricsViewSupport.fadeDualButtonOut(translate);
        LyricsViewSupport.fadeDualButtonOut(romanize);
        handler.postDelayed(() -> {
            if (!onlyModeState.dualPillActive()) {
                return;
            }
            translate.setVisibility(GONE);
            romanize.setVisibility(GONE);
            LyricsViewSupport.resetDualButton(translate);
            LyricsViewSupport.resetDualButton(romanize);
            // Added only once the two are gone rather than alongside them: a pill sharing the
            // row with the buttons it is replacing shifts sideways the moment they stop taking
            // up space, and no amount of easing on the pill hides that.
            LinearLayout.LayoutParams pillParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            pillParams.setMarginStart(Dim.dp12);
            buttonRow.addView(pill, at < 0 ? buttonRow.getChildCount() : at, pillParams);
            pill.setAlpha(0f);
            pill.setScaleX(0.8f);
            pill.animate().alpha(1f).scaleX(1f)
                    .setDuration(BUTTON_STATE_FADE_MILLISECONDS).start();
            flashButtonLabel(pill, str("morphe_music_lyrics_dual_only"),
                    this::settleDualPill, 3000);
        }, BUTTON_STATE_FADE_MILLISECONDS);
    }

    private static void attachInteractiveBackground(
            View view, @Nullable Drawable baseDrawable, float focusCornerRadiusPx, int rippleColor) {
        GradientDrawable focusOverlay = new GradientDrawable();
        focusOverlay.setShape(GradientDrawable.RECTANGLE);
        focusOverlay.setCornerRadius(focusCornerRadiusPx);
        focusOverlay.setColor(Color.TRANSPARENT);
        focusOverlay.setStroke(Dim.dp(2), 0xFFFFFFFF);

        StateListDrawable states = new StateListDrawable();
        if (baseDrawable != null) {
            states.addState(new int[]{android.R.attr.state_focused},
                    new LayerDrawable(new Drawable[]{baseDrawable, focusOverlay}));
            states.addState(new int[0], baseDrawable);
        } else {
            states.addState(new int[]{android.R.attr.state_focused}, focusOverlay);
            states.addState(new int[0], new GradientDrawable());
        }

        GradientDrawable mask = new GradientDrawable();
        mask.setShape(GradientDrawable.RECTANGLE);
        mask.setCornerRadius(focusCornerRadiusPx);
        mask.setColor(0xFFFFFFFF);

        view.setBackground(new RippleDrawable(ColorStateList.valueOf(rippleColor), states, mask));
    }

    /** A button icon ready to be set on a view: tinted and sized to match the other buttons. */
    @Nullable
    private Drawable tintedIcon(@Nullable String iconName) {
        return tintedIcon(iconName, LyricsColors.lineTextColor());
    }

    private Drawable tintedIcon(@Nullable String iconName, int tint) {
        if (iconName == null || iconName.isEmpty()) {
            return null;
        }
        Drawable icon = ResourceUtils.getDrawable(iconName);
        if (icon == null) {
            Logger.printDebug(() -> "Missing icon: " + iconName);
            return null;
        }
        icon = icon.mutate();
        icon.setTint(tint);
        icon.setBounds(0, 0, Dim.dp24, Dim.dp24);
        return icon;
    }

    /**
     * The pill carries both icons itself rather than borrowing one of the two buttons, so it
     * starts with none: whatever it shows has to come from renderDualPill, which is the single
     * place that decides between the label and the icons.
     */
    private TextView createDualPill() {
        TextView pill = new TextView(getContext());
        applyButtonStyle(pill, null);
        pill.setOnClickListener(view -> exitDualMode(true));
        pill.setOnLongClickListener(view -> {
            exitDualMode(false);
            return true;
        });
        renderDualPill(pill, false);
        return pill;
    }

    /**
     * The pill is either the name of the mode or the two icons it stands for, never both. The
     * main side leads, the way it leads the line the pill stands for, so it goes on the left.
     * Swapping the drawables rather than hiding them keeps the label from ever sharing the pill
     * with an icon that was left behind.
     */
    private void renderDualPill(TextView pill, boolean labelling) {
        if (labelling) {
            pill.setCompoundDrawablesRelative(null, null, null, null);
            pill.setCompoundDrawablePadding(0);
            return;
        }
        if (dualPillTranslateIcon == null) {
            dualPillTranslateIcon = tintedIcon(APP_TRANSLATE_ICON);
        }
        if (dualPillRomanizeIcon == null) {
            dualPillRomanizeIcon = tintedIcon(APP_ROMANIZE_ICON);
        }
        final boolean mainIsRoma = !Settings.LYRICS_SWAP_TRANS_ROMA.get();
        pill.setCompoundDrawablesRelative(
                mainIsRoma ? dualPillRomanizeIcon : dualPillTranslateIcon, null,
                mainIsRoma ? dualPillTranslateIcon : dualPillRomanizeIcon, null);
        pill.setCompoundDrawablePadding(Dim.dp8);
    }

    private void settleDualPill() {
        TextView pill = dualPillView;
        if (!onlyModeState.dualPillActive() || pill == null) {
            return;
        }
        // The mode is still on, so the pill keeps the active look once the label steps aside.
        setButtonLabel(pill, null, true);
    }

    private void restoreButtonsFromPill() {
        TextView translate = translateView;
        TextView romanize = romanizeView;
        TextView pill = dualPillView;
        onlyModeState.setDualPillActive(false);
        dualPillView = null;
        dualPillTranslateIcon = null;
        dualPillRomanizeIcon = null;
        if (pill == null || translate == null || romanize == null) {
            return;
        }
        if (pill.getParent() == null) {
            // Left before it was ever added, so the buttons are still on screen and mid-fade.
            LyricsViewSupport.resetDualButton(translate);
            LyricsViewSupport.resetDualButton(romanize);
            return;
        }
        pill.animate().alpha(0f).scaleX(0.8f)
                .setDuration(BUTTON_STATE_FADE_MILLISECONDS)
                .withEndAction(() -> {
                    pill.animate().cancel();
                    buttonRow.removeView(pill);
                    translate.setVisibility(VISIBLE);
                    romanize.setVisibility(VISIBLE);
                    // A side that stays on after the dual mode keeps its lit state, unless the
                    // legacy fallback has already cleared the flag for this track.
                    if (legacyOnlyFallback()) {
                        setButtonLabel(translate, null, false);
                        setButtonLabel(romanize, null, false);
                    } else {
                        updateTranslateLabel();
                        updateRomanizeLabel();
                    }
                    LyricsViewSupport.fadeDualButtonIn(translate);
                    LyricsViewSupport.fadeDualButtonIn(romanize);
                }).start();
    }

    private void updateDualPill() {
        if (onlyModeState.mode() == OnlyModeState.Mode.BOTH) {
            if (!onlyModeState.dualPillActive()) {
                mergeButtonsIntoPill();
            }
        } else if (onlyModeState.dualPillActive()) {
            restoreButtonsFromPill();
        }
    }

    private static GradientDrawable createBarBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(Dim.dp16);
        background.setColor(ResourceUtils.getColor(APP_BUTTON_BACKGROUND_COLOR, 0x1AFFFFFF));
        return background;
    }

    void applyButtonStyle(TextView button, @Nullable String iconName) {
        button.setTextSize(TypedValue.COMPLEX_UNIT_SP, BUTTON_TEXT_SIZE_SP);
        button.setTextColor(LyricsColors.lineTextColor());
        button.setTypeface(null, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setPadding(Dim.dp16, Dim.dp6, Dim.dp16, Dim.dp6);

        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(Dim.dp20);
        background.setColor(ResourceUtils.getColor(APP_BUTTON_BACKGROUND_COLOR, 0x1AFFFFFF));
        button.setBackground(background);

        ViewAnimations.applyPressEffect(button);

        if (iconName == null || iconName.isEmpty()) {
            return;
        }

        Drawable icon = tintedIcon(iconName);
        if (icon == null) {
            return;
        }
        button.setCompoundDrawablesRelative(icon, null, null, null);
        // No text yet (icon-only default): without padding the icon stays centred.
        button.setCompoundDrawablePadding(0);
    }

    /**
     * Hides or brings back both icons the pill carries. They are hidden rather than dropped so
     * the pair stays intact for when the label clears again.
     */
    private void applyButtonAppearance(TextView button, boolean active) {
        CharSequence currentText = button.getText();
        final boolean labelling = Utils.isNotEmpty(currentText);
        if (button == dualPillView) {
            // The pill names the mode before it stands for the two, so the icons follow the
            // label in and back out with it. It owns its padding as well.
            renderDualPill(button, labelling);
        } else if (button.getCompoundDrawablesRelative()[0] != null) {
            // Padding is reserved only while a label shows, else it pushes the icon left.
            button.setCompoundDrawablePadding(labelling ? Dim.dp8 : 0);
        }

        LyricsViewSupport.fadeButtonColors(button,
                active ? ACTIVE_BUTTON_BG_COLOR
                        : ResourceUtils.getColor(APP_BUTTON_BACKGROUND_COLOR, 0x1AFFFFFF),
                active ? activeButtonForeground() : LyricsColors.lineTextColor());
    }

    /**
     * Sets a button's text label and whether it is in the active (white background, app
     * background color foreground) state. A {@code null} or empty text collapses the button back to icon-only, but the active
     * state is independent of the label: a button can be active and icon-only (e.g. translation or
     * romanization is on) or flash a label while staying active.
     */
    private void setButtonLabel(@Nullable TextView button, @Nullable String text, boolean active) {
        if (button == null) {
            return;
        }
        button.setText(text == null ? "" : text);
        applyButtonAppearance(button, active);
    }

    private void flashButtonLabel(@Nullable TextView button, @Nullable String text,
                                  Runnable reset, long durationMs) {
        handler.removeCallbacks(reset);
        handler.postDelayed(reset, durationMs);
        // Predict before changing the text: if growing this pill would push the row past the
        // screen edge, keep the button icon-only.
        if (button == null || !Utils.isNotEmpty(text)
                || labelRowFits(button, text, toolbarAvailableWidth())) {
            setButtonLabel(button, text, true);
        }
    }

    /**
     * Predicts the row width with {@code button} showing {@code text}: every other visible
     * button at its icon-only width, plus this button's expanded width, plus the gaps between
     * them.
     */
    private boolean labelRowFits(TextView button, String text, int availableWidth) {
        if (availableWidth <= 0) {
            return true;  // unknown width is not proof of overflow; show the label
        }
        Drawable startIcon = button.getCompoundDrawablesRelative()[0];
        int iconWidth = startIcon == null ? 0 : startIcon.getBounds().width();
        int thisExpanded = ToolbarLabelFit.expandedWidth(
                ToolbarLabelFit.iconOnlyWidth(button.getPaddingLeft(), button.getPaddingRight(), iconWidth),
                button.getPaint().measureText(text), button.getCompoundDrawablePadding());
        int rowWidth = 0;
        for (int i = 0; i < buttonRow.getChildCount(); i++) {
            View child = buttonRow.getChildAt(i);
            if (child.getVisibility() == GONE) {
                continue;
            }
            int gap = 0;
            if (child.getLayoutParams() instanceof ViewGroup.MarginLayoutParams mlp) {
                gap = mlp.leftMargin + mlp.rightMargin;
            }
            if (child == button) {
                rowWidth += thisExpanded + gap;
            } else if (child instanceof TextView other) {
                Drawable icon = other.getCompoundDrawablesRelative()[0];
                int otherIcon = icon == null ? 0 : icon.getBounds().width();
                rowWidth += ToolbarLabelFit.iconOnlyWidth(
                        other.getPaddingLeft(), other.getPaddingRight(), otherIcon) + gap;
            } else {
                rowWidth += Math.max(0, child.getWidth()) + gap;
            }
        }
        return ToolbarLabelFit.fits(rowWidth + Dim.dp4, availableWidth);
    }

    /** Width of the button row, falling back to the panel and then the screen width before layout. */
    private int toolbarAvailableWidth() {
        int total = buttonRow.getWidth();
        if (total <= 0) {
            total = getWidth();
        }
        if (total <= 0) {
            total = getResources().getDisplayMetrics().widthPixels;
        }
        return total;
    }


    /** The furthest lines change their look at most this much later than the sung one. */
    private static final long MAX_LOOK_STAGGER_MS = 200L;
    private static final long CREDIT_LOOK_ALPHA_MS = 750L;
    private static final long CREDIT_LOOK_SCALE_MS = 800L;

    private boolean isSecondaryLineAt(int index) {
        return LyricsActiveLines.isSecondaryLineAt(index, activeContext());
    }

    private LyricsActiveLines.Context activeContext() {
        return new LyricsActiveLines.Context(
                retimedLyrics, retimedAdjustedEndMax, lineIsBackground, buildSecondaryMap());
    }

    private LyricsActiveLines.SecondaryMap buildSecondaryMap() {
        final LyricsActiveLines.LineSecondary[] lines =
                new LyricsActiveLines.LineSecondary[lineViews.size()];
        for (int i = 0; i < lineViews.size(); i++) {
            final TextView tv = lineViews.get(i);
            if (tv instanceof LyricsLineView llv) {
                lines[i] = new LyricsActiveLines.LineSecondary(
                        true, llv.isSecondary(), llv.getParentLineIndex());
            } else {
                lines[i] = new LyricsActiveLines.LineSecondary(false, false, -1);
            }
        }
        return new LyricsActiveLines.SecondaryMap(lines);
    }

    private static final class LyricsBoldSpan extends android.text.style.MetricAffectingSpan {
        @Override
        public void updateDrawState(android.text.TextPaint tp) {
            if (tp != null) {
                LyricsViewSupport.applyLyricsBoldPaint(tp);
            }
        }

        @Override
        public void updateMeasureState(@NonNull android.text.TextPaint tp) {
            LyricsViewSupport.applyLyricsBoldPaint(tp);
        }
    }

    private static SpannableString buildFooterSpannable(List<String> lines,
                                                        Consumer<String> onLinkClicked) {
        StringBuilder fullText = new StringBuilder();
        List<int[]> boldRanges = new ArrayList<>();
        List<int[]> linkRanges = new ArrayList<>();
        List<String> linkUrls = new ArrayList<>();

        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) fullText.append('\n');
            CreditLink.Decoded decoded = CreditLink.decode(lines.get(i));
            String line = decoded == null ? lines.get(i) : decoded.text();
            int lineStart = fullText.length();
            fullText.append(line);

            if (decoded != null) {
                linkRanges.add(new int[]{lineStart, lineStart + line.length()});
                linkUrls.add(decoded.url());
                continue;
            }

            int colonIdx = line.indexOf(':');
            if (colonIdx < 0) colonIdx = line.indexOf('：');
            if (colonIdx >= 0 && colonIdx + 1 < line.length()) {
                int valStart = colonIdx + 1;
                while (valStart < line.length() && line.charAt(valStart) == ' ') {
                    valStart++;
                }
                if (valStart < line.length()) {
                    boldRanges.add(new int[]{lineStart + valStart, lineStart + line.length()});
                }
            }
        }

        SpannableString spannable = new SpannableString(fullText.toString());
        for (int[] range : boldRanges) {
            spannable.setSpan(new LyricsBoldSpan(), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        for (int i = 0; i < linkRanges.size(); i++) {
            final int[] range = linkRanges.get(i);
            final String url = linkUrls.get(i);
            spannable.setSpan(new ClickableSpan() {
                @Override
                public void onClick(@NonNull View widget) {
                    onLinkClicked.accept(url);
                }

                @Override
                public void updateDrawState(@NonNull TextPaint ds) {
                    ds.setUnderlineText(false);
                }
            }, range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return spannable;
    }

    private record StashedTranslation(
            List<String> lines,
            boolean fromGoogle,
            boolean fromAI,
            @Nullable String aiModel,
            Lyrics sourceLyrics,
            String cacheSignature) {
    }

    private record StashedRomanization(
            @Nullable List<LyricsLine> lines,
            boolean perWord,
            boolean fromGoogle,
            boolean fromAI,
            boolean fromEmbedded,
            @Nullable String aiModel,
            @Nullable String localDictionary,
            @Nullable String appliedRubyLanguage,
            @Nullable Lyrics rubyAppliedLyrics,
            Lyrics sourceLyrics,
            String cacheSignature) {
    }
}
