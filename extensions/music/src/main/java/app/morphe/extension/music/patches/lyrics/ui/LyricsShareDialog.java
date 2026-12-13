/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Dialog;
import android.app.Fragment;
import android.app.FragmentManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import app.morphe.extension.music.patches.lyrics.LyricsAvailability;
import app.morphe.extension.music.patches.lyrics.derive.LyricsAiEndpointConfig;
import app.morphe.extension.music.patches.lyrics.derive.OpenAIClient;
import app.morphe.extension.music.patches.lyrics.derive.StoryAiResult;
import app.morphe.extension.music.patches.lyrics.derive.WeightedWord;
import app.morphe.extension.music.patches.lyrics.derive.WordCloudBuilder;
import app.morphe.extension.music.patches.lyrics.derive.ProperNounFilter;
import app.morphe.extension.music.patches.lyrics.derive.WordCloudLanguage;
import app.morphe.extension.music.patches.lyrics.derive.WordCloudStopwords;
import app.morphe.extension.music.patches.lyrics.romanizers.StopwordsIsoStore;
import app.morphe.extension.music.patches.lyrics.model.MetadataCleaner;
import app.morphe.extension.music.patches.lyrics.model.TrackInfo;
import app.morphe.extension.music.patches.lyrics.requests.StoryFactFetcher;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.CardMode;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.CardPalette;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.CardSwatch;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.ShareLineEntry;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.ShareRenderOptions;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.ColorPickerView;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.ui.SheetBottomDialog;

/**
 * Share Lyrics preview &amp; customization sheet, with controls for background modes, optional
 * content layers, remembered footer branding, plain-text copy, and high-resolution PNG sharing.
 */
final class LyricsShareDialog {

    private static final int PREVIEW_WIDTH_PX = 900;
    /** The card shows at most five hashtags; the full weighted list still feeds the word cloud. */
    static final int MAX_CARD_KEYWORDS = 5;
    private static final String PICKER_FRAGMENT_TAG = "MorpheSharePhotoPickerFragment";
    private static final String ICON_ROMAJI = "morphe_yt_romanize";
    private static final String ICON_TRANSLATE = "yt_outline_experimental_translate_vd_theme_24";
    private static final String ICON_BG = "morphe_share_bg_tag";
    private static final String ICON_WEEKDAY = "morphe_share_weekday_tag";
    private static final String ICON_DATE = "morphe_share_date_tag";
    private static final String ICON_TIME = "morphe_share_time_tag";
    private static final String ICON_GUESS = "morphe_share_guess_tag";
    private static final String ICON_KEYWORD = "morphe_share_keyword_tag";
    private static final String ICON_MOOD = "morphe_share_mood_tag";
    private static final String ICON_STORY_TEXT = "morphe_share_story_tag";
    private static final String ICON_HOOK = "morphe_share_hook_tag";
    private static final String ICON_SOURCE = "morphe_share_source_tag";
    private static final String ICON_BRANDING = "morphe_lyrics_brand";
    private static final String ICON_COPY = "morphe_yt_copy_bold";
    private static final String ICON_SHARE = "yt_outline_experimental_share_vd_theme_24";

    private static String timeModeLabelKey(String mode) {
        if (Settings.TIME_MODE_CLOCK.equals(mode)) return "morphe_music_lyrics_share_time_clock";
        if (Settings.TIME_MODE_PERIOD.equals(mode)) return "morphe_music_lyrics_share_time_period";
        return "morphe_music_lyrics_share_time_literary";
    }

    private final Context context;
    private final List<ShareLineEntry> entries;
    @Nullable
    private final List<String> allLyricLines;
    @Nullable
    private final List<String> translatedLyricLines;
    @Nullable
    private final TrackInfo track;
    @Nullable
    private final String rawTitle;
    @Nullable
    private final String rawArtist;
    private final DynamicBackgroundView.ShareSnapshot snapshot;
    private final boolean swapTransRoma;
    private final boolean forceCenter;
    private final Runnable onShared;
    private final Runnable onFinished;

    private final CardPalette albumPalette;
    private final List<CardSwatch> solidSwatches;
    private final boolean hasBgOption;
    private final boolean hasRomaOption;
    private final boolean hasTransOption;
    private final boolean hasArtworkCover;
    private final boolean aiEnabled;
    private final boolean storyAvailable;
    private final String displayTitle;
    private final String displayArtist;
    private final String videoId;

    private final LinearLayout sheet;
    private final Dialog dialog;
    private final LinearLayout root;
    private final ImageView previewImage;
    private final LinearLayout loadingPill;
    private final TextView loadingLabel;
    private final List<FrameLayout> swatchTargets = new ArrayList<>();
    private final List<View> swatchDiscs = new ArrayList<>();
    private final FrameLayout customColorTarget;
    private final View customColorDisc;
    private final Drawable customPaletteGlyph = new CustomPaletteDrawable();

    private BackgroundMode bgMode;
    private int solidIndex;
    private int customSolidColor;
    @Nullable
    private Integer customTextColor;
    private boolean usingCustomSolid;
    @Nullable
    private Bitmap customPhotoBitmap;
    private boolean showBranding;
    private boolean showWeekday;
    private boolean showDate;
    private boolean showTimeOfDay;
    private String timeMode;
    private String timeModeLabel;
    private boolean guessMode;
    private CardMode cardMode = CardMode.LYRICS;
    private boolean keywordEnabled;
    @Nullable
    private String keywordLine;
    private boolean moodEnabled;
    @Nullable
    private String moodLine;
    private int storyVariant;
    private boolean showHook = true;
    private boolean showSourceLine = true;
    @Nullable
    private Runnable pendingMood;
    @Nullable
    private StoryAiResult story;
    private final AtomicInteger storySeq = new AtomicInteger();
    private final AtomicInteger wordCloudSeq = new AtomicInteger();
    private final AtomicReference<List<WeightedWord>> wordCloud = new AtomicReference<>();
    private boolean includeBg;
    private boolean includeRoma;
    private boolean includeTrans;
    @Nullable
    private Bitmap currentPreview;
    private boolean busy;
    private boolean dismissed;
    private boolean exportInFlight;

    @Nullable
    private Button lyricsModeTab;
    @Nullable
    private Button wordCloudModeTab;
    @Nullable
    private Button storyModeTab;
    @Nullable
    private Button blurTab;
    @Nullable
    private Button coverTab;
    @Nullable
    private Button colorTab;
    @Nullable
    private Button photoTab;
    @Nullable
    private HorizontalScrollView swatchScroll;
    @Nullable
    private Button bgSwitch;
    @Nullable
    private Button romaSwitch;
    @Nullable
    private Button transSwitch;
    @Nullable
    private Button keywordSwitch;
    @Nullable
    private Button moodSwitch;
    @Nullable
    private Button storyTextSwitch;
    @Nullable
    private Button hookSwitch;
    @Nullable
    private Button sourceSwitch;
    @Nullable
    private View copyBtn;
    @Nullable
    private View shareBtn;

    private LyricsShareDialog(
            Context context,
            List<ShareLineEntry> entries,
            @Nullable List<String> allLyricLines,
            @Nullable List<String> translatedLyricLines,
            @Nullable TrackInfo track,
            @Nullable String rawTitle,
            @Nullable String rawArtist,
            DynamicBackgroundView.ShareSnapshot snapshot,
            boolean initialRomajiOn,
            boolean initialTranslateOn,
            boolean swapTransRoma,
            boolean forceCenter,
            Runnable onShared,
            Runnable onFinished) {
        this.context = context;
        this.entries = entries;
        this.allLyricLines = allLyricLines;
        this.translatedLyricLines = translatedLyricLines;
        this.track = track;
        this.rawTitle = rawTitle;
        this.rawArtist = rawArtist;
        this.snapshot = snapshot;
        this.swapTransRoma = swapTransRoma;
        this.forceCenter = forceCenter;
        this.onShared = onShared;
        this.onFinished = onFinished;

        this.albumPalette = LyricsPaletteCache.albumPalette();
        this.solidSwatches = collectSolidSwatches(albumPalette);

        boolean anyBg = false;
        boolean anyRoma = false;
        boolean anyTrans = false;
        for (ShareLineEntry e : entries) {
            if (e.hasBgVocals()) anyBg = true;
            if (e.hasRomanization()) anyRoma = true;
            if (e.hasTranslation()) anyTrans = true;
        }
        this.hasBgOption = anyBg;
        this.hasRomaOption = anyRoma;
        this.hasTransOption = anyTrans;
        this.hasArtworkCover = snapshot.artwork() != null && !snapshot.artwork().isRecycled();
        this.aiEnabled = Settings.LYRICS_SHARE_USE_AI.get();
        this.storyAvailable = isStoryAvailable(track, rawTitle, allLyricLines, aiEnabled);
        this.displayTitle = displayText(track == null ? null : track.title(), rawTitle);
        this.displayArtist = displayText(track == null ? null : track.artist(), rawArtist);
        this.videoId = VideoInformation.getVideoId();

        this.bgMode = LyricsBackgroundStyle.savedMode();
        int savedSlot = LyricsBackgroundStyle.savedColorSlot();
        this.solidIndex = savedSlot >= 0 && savedSlot < solidSwatches.size() ? savedSlot : 0;
        this.customSolidColor = LyricsBackgroundStyle.savedColor(albumPalette.backgroundColor());
        this.customTextColor = readCardTextColor();
        this.usingCustomSolid = savedSlot == -1;
        this.showBranding = Settings.LYRICS_SHARE_SHOW_BRANDING.get();
        this.showWeekday = Settings.LYRICS_SHARE_SHOW_WEEKDAY.get();
        this.showDate = Settings.LYRICS_SHARE_SHOW_DATE.get();
        this.showTimeOfDay = Settings.LYRICS_SHARE_SHOW_TIME_OF_DAY.get();
        this.timeMode = Settings.LYRICS_SHARE_TIME_MODE.get();
        this.timeModeLabel = timeModeLabelKey(timeMode);
        this.guessMode = Settings.LYRICS_SHARE_GUESS_MODE.get();
        this.includeBg = hasBgOption;
        this.includeRoma = hasRomaOption && initialRomajiOn;
        this.includeTrans = hasTransOption && initialTranslateOn;

        this.sheet = SheetBottomDialog.createMainLayout(context);
        this.sheet.setPadding(Dim.dp(20), 0, Dim.dp(20), Dim.dp(16));
        this.sheet.addView(SheetBottomDialog.createTitle(context,
                str("morphe_music_lyrics_share_preview_title")));
        this.dialog = SheetBottomDialog.createSlideDialog(context, sheet);
        this.root = new LinearLayout(context);
        this.root.setOrientation(LinearLayout.VERTICAL);
        this.previewImage = new ImageView(context);
        this.loadingPill = new LinearLayout(context);
        this.loadingLabel = new TextView(context);
        this.customColorTarget = new FrameLayout(context);
        this.customColorDisc = new View(context);
    }

    private static List<CardSwatch> collectSolidSwatches(CardPalette albumPalette) {
        List<CardSwatch> swatches = new ArrayList<>();
        for (CardSwatch s : LyricsShareCardRenderer.buildPaletteSwatches(albumPalette)) {
            if (s.backgroundMode() == BackgroundMode.SOLID_COLOR) {
                swatches.add(s);
            }
        }
        if (swatches.isEmpty()) {
            swatches.add(LyricsShareCardRenderer.forCustomSolidColor(albumPalette.backgroundColor()));
        }
        return swatches;
    }

    private static boolean isStoryAvailable(
            @Nullable TrackInfo track,
            @Nullable String rawTitle,
            @Nullable List<String> allLyricLines,
            boolean aiEnabled) {
        boolean enoughLyrics = allLyricLines != null && allLyricLines.size() >= 4;
        String songTitle = displayText(track == null ? null : track.title(), rawTitle);
        String lowerTitle = songTitle.toLowerCase(Locale.ROOT);
        boolean instrumental = lowerTitle.contains("instrumental")
                || lowerTitle.contains("纯音乐") || lowerTitle.contains("伴奏")
                || lowerTitle.contains("off vocal");
        return aiEnabled && enoughLyrics && !instrumental;
    }

    static void show(
            Context context,
            List<ShareLineEntry> entries,
            @Nullable List<String> allLyricLines,
            @Nullable List<String> translatedLyricLines,
            @Nullable TrackInfo track,
            @Nullable String rawTitle,
            @Nullable String rawArtist,
            DynamicBackgroundView.ShareSnapshot snapshot,
            boolean initialRomajiOn,
            boolean initialTranslateOn,
            boolean swapTransRoma,
            boolean forceCenter,
            Runnable onShared,
            Runnable onFinished) {
        new LyricsShareDialog(
                context, entries, allLyricLines, translatedLyricLines, track, rawTitle, rawArtist,
                snapshot, initialRomajiOn, initialTranslateOn, swapTransRoma, forceCenter,
                onShared, onFinished).display();
    }

    private void display() {
        buildPreviewStage();

        LinearLayout bottomDock = new LinearLayout(context);
        bottomDock.setOrientation(LinearLayout.VERTICAL);

        buildCardModeTabs(bottomDock);
        buildBackgroundControls(bottomDock);
        buildOptionsStrip(bottomDock);

        root.addView(bottomDock);
        ScrollView sheetScroll = SheetBottomDialog.createCappedScrollView(context, 85);
        sheetScroll.addView(root);
        sheet.addView(sheetScroll);
        addActionRow();

        refreshCardModeTabs();
        refreshOptionChips();
        refreshModeTabs();
        updateSwatchBorders();
        updatePreview();

        dialog.setOnDismissListener(d -> onDialogClosed());
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printException(() -> "Failed to show share preview sheet", ex);
            onDialogClosed();
        }
    }

    private void buildPreviewStage() {
        // Center preview stage with explicit loading state overlay
        FrameLayout previewContainer = new FrameLayout(context);
        previewContainer.setPadding(0, 0, 0, Dim.dp12);

        previewImage.setAdjustViewBounds(true);
        previewImage.setScaleType(ImageView.ScaleType.FIT_CENTER);
        previewImage.setContentDescription(str("morphe_music_lyrics_share_preview_title"));
        previewImage.setElevation(Dim.dp(8));
        FrameLayout.LayoutParams imgParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        imgParams.gravity = Gravity.CENTER;
        previewContainer.addView(previewImage, imgParams);

        loadingPill.setOrientation(LinearLayout.HORIZONTAL);
        loadingPill.setGravity(Gravity.CENTER);
        loadingPill.setPadding(Dim.dp16, Dim.dp10, Dim.dp16, Dim.dp10);
        GradientDrawable loadingBg = new GradientDrawable();
        loadingBg.setShape(GradientDrawable.RECTANGLE);
        loadingBg.setCornerRadius(Dim.dp(20));
        loadingBg.setColor(0xE6141418);
        loadingBg.setStroke(Math.max(1, Dim.dp(1)), 0x33FFFFFF);
        loadingPill.setBackground(loadingBg);
        loadingPill.setVisibility(View.GONE);

        ProgressBar progressSpinner = new ProgressBar(context);
        progressSpinner.setIndeterminateTintList(ColorStateList.valueOf(0xFFFFFFFF));
        LinearLayout.LayoutParams spinParams = new LinearLayout.LayoutParams(Dim.dp(18), Dim.dp(18));
        spinParams.rightMargin = Dim.dp10;
        loadingPill.addView(progressSpinner, spinParams);

        loadingLabel.setTextColor(0xFFFFFFFF);
        loadingLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        loadingLabel.setTypeface(null, Typeface.BOLD);
        loadingPill.addView(loadingLabel);

        FrameLayout.LayoutParams loadParams = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        loadParams.gravity = Gravity.CENTER;
        previewContainer.addView(loadingPill, loadParams);

        int screenHeight = context.getResources().getDisplayMetrics().heightPixels;
        int previewHeight = Math.max(Dim.dp(200), Math.min(Dim.dp(360), (int) (screenHeight * 0.45f)));
        root.addView(previewContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, previewHeight));
    }

    /** @param tabs A null tab is left out. */
    private void addTabs(LinearLayout bottomDock, Button... tabs) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        boolean first = true;
        for (Button tab : tabs) {
            if (tab == null) {
                continue;
            }
            tab.setMinHeight(Dim.dp(48));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, Dim.dp(48), 1.0f);
            if (!first) {
                params.setMarginStart(Dim.dp(8));
            }
            first = false;
            row.addView(tab, params);
        }
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.setMargins(0, 0, 0, Dim.dp8);
        row.setLayoutParams(rowParams);
        bottomDock.addView(row);
    }

    private void buildCardModeTabs(LinearLayout bottomDock) {
        lyricsModeTab = CustomDialog.createButton(context, str("morphe_music_lyrics_share_mode_lyrics"), null);
        wordCloudModeTab = CustomDialog.createButton(context, str("morphe_music_lyrics_share_mode_word_cloud"), null);
        storyModeTab = storyAvailable
                ? CustomDialog.createButton(context, str("morphe_music_lyrics_share_mode_story"), null)
                : null;

        addTabs(bottomDock, lyricsModeTab, wordCloudModeTab, storyModeTab);

        lyricsModeTab.setOnClickListener(v -> {
            if (busy) return;
            if (cardMode == CardMode.STORY) moodEnabled = false;
            cardMode = CardMode.LYRICS;
            refreshCardModeTabs();
            refreshOptionChips();
            updatePreview();
        });
        wordCloudModeTab.setOnClickListener(v -> {
            if (busy) return;
            if (cardMode == CardMode.STORY) moodEnabled = false;
            cardMode = CardMode.WORD_CLOUD;
            refreshCardModeTabs();
            refreshOptionChips();
            requestWordCloud();
        });
        if (storyModeTab != null) {
            storyModeTab.setOnClickListener(v -> {
                if (busy) return;
                cardMode = CardMode.STORY;
                refreshCardModeTabs();
                refreshOptionChips();
                requestStory();
            });
        }
    }

    private void buildBackgroundControls(LinearLayout bottomDock) {
        // 1. Unified segmented background-mode control (Blur | Cover | Color | Photo)
        blurTab = CustomDialog.createButton(context, str("morphe_music_lyrics_share_bg_blur"), null);
        coverTab = hasArtworkCover
                ? CustomDialog.createButton(context, str("morphe_music_lyrics_share_bg_cover"), null)
                : null;
        colorTab = CustomDialog.createButton(context, str("morphe_music_lyrics_share_bg_color"), null);
        photoTab = CustomDialog.createButton(context, str("morphe_music_lyrics_share_bg_photo"), null);

        addTabs(bottomDock, blurTab, coverTab, colorTab, photoTab);

        // 2. Flat color swatches strip (48dp touch targets; visible only when Color mode is active)
        HorizontalScrollView scroll = new HorizontalScrollView(context);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setVisibility(View.GONE);
        LinearLayout swatchRow = new LinearLayout(context);
        swatchRow.setOrientation(LinearLayout.HORIZONTAL);
        swatchRow.setGravity(Gravity.CENTER_VERTICAL);
        swatchRow.setPadding(Dim.dp2, Dim.dp2, Dim.dp2, Dim.dp10);
        scroll.addView(swatchRow);
        bottomDock.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        this.swatchScroll = scroll;

        addSolidSwatches(swatchRow);
        configureCustomColorTarget(swatchRow);

        blurTab.setOnClickListener(v -> selectSimpleBackgroundMode(BackgroundMode.BLUR_MESH));
        if (coverTab != null) {
            coverTab.setOnClickListener(v -> selectSimpleBackgroundMode(BackgroundMode.ALBUM_COVER));
        }
        colorTab.setOnLongClickListener(v -> {
            if (!busy) showTextColorPicker();
            return true;
        });
        colorTab.setOnClickListener(v -> {
            if (busy) return;
            bgMode = BackgroundMode.SOLID_COLOR;
            applyCardBackground(bgMode, usingCustomSolid
                    ? customSolidColor
                    : solidSwatches.get(solidIndex).swatchColor());
            refreshModeTabs();
            updateSwatchBorders();
            updatePreview();
        });
        photoTab.setOnClickListener(v -> openPhotoPicker());
    }

    private void selectSimpleBackgroundMode(BackgroundMode mode) {
        if (busy) return;
        bgMode = mode;
        applyCardBackground(bgMode, null);
        refreshModeTabs();
        updatePreview();
    }

    private void addSolidSwatches(LinearLayout swatchRow) {
        // 48dp accessible swatch targets wrapping 32dp color discs
        int touchPx = Dim.dp(48);
        int discPx = Dim.dp(32);
        for (int i = 0; i < solidSwatches.size(); i++) {
            final int idx = i;
            FrameLayout hitBox = new FrameLayout(context);
            hitBox.setFocusable(true);
            hitBox.setContentDescription(String.format(
                    Locale.getDefault(), str("morphe_music_lyrics_share_color_swatch"), i + 1));
            hitBox.setBackgroundResource(ThemeUtils.getThemeResourceId(
                    context, android.R.attr.selectableItemBackgroundBorderless));

            View disc = new View(context);
            hitBox.addView(disc, new FrameLayout.LayoutParams(discPx, discPx, Gravity.CENTER));
            hitBox.setOnClickListener(v -> {
                if (busy) return;
                usingCustomSolid = false;
                solidIndex = idx;
                bgMode = BackgroundMode.SOLID_COLOR;
                LyricsBackgroundStyle.saveColorSlot(idx);
                applyCardBackground(bgMode, solidSwatches.get(idx).swatchColor());
                updateSwatchBorders();
                updatePreview();
            });
            swatchTargets.add(hitBox);
            swatchDiscs.add(disc);
            swatchRow.addView(hitBox, new LinearLayout.LayoutParams(touchPx, touchPx));
        }
    }

    private void configureCustomColorTarget(LinearLayout swatchRow) {
        int touchPx = Dim.dp(48);
        int discPx = Dim.dp(32);
        customColorTarget.setFocusable(true);
        customColorTarget.setContentDescription(str("morphe_music_lyrics_share_custom_color"));
        customColorTarget.setBackgroundResource(ThemeUtils.getThemeResourceId(
                context, android.R.attr.selectableItemBackgroundBorderless));
        customColorTarget.addView(customColorDisc, new FrameLayout.LayoutParams(discPx, discPx, Gravity.CENTER));
        customColorTarget.setOnClickListener(v -> {
            if (busy) return;
            LyricsAppearanceUi.showColorPickerDialog(context,
                    str("morphe_music_lyrics_share_custom_color"), customSolidColor, chosenColor -> {
                        customSolidColor = chosenColor;
                        usingCustomSolid = true;
                        bgMode = BackgroundMode.SOLID_COLOR;
                        LyricsBackgroundStyle.saveColorSlot(-1);
                        applyCardBackground(bgMode, chosenColor);
                        updateSwatchBorders();
                        updatePreview();
                    });
        });
        customColorTarget.setOnLongClickListener(v -> {
            if (!busy) showTextColorPicker();
            return true;
        });
        swatchRow.addView(customColorTarget, new LinearLayout.LayoutParams(touchPx, touchPx));
    }

    private void buildOptionsStrip(LinearLayout bottomDock) {
        // 3. Structured options strip: content toggles (BG vocals, Romaji, Translate) | YT Music logo
        HorizontalScrollView optionsScroll = new HorizontalScrollView(context);
        optionsScroll.setHorizontalScrollBarEnabled(false);
        optionsScroll.setFillViewport(true);
        LinearLayout optionsRow = new LinearLayout(context);
        optionsRow.setOrientation(LinearLayout.HORIZONTAL);
        optionsRow.setGravity(Gravity.CENTER);
        optionsScroll.addView(optionsRow, new HorizontalScrollView.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams optionsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        optionsParams.bottomMargin = Dim.dp(14);
        bottomDock.addView(optionsScroll, optionsParams);

        if (hasBgOption) {
            bgSwitch = addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_bg"),
                    ICON_BG, () -> includeBg, () -> includeBg = !includeBg);
        }
        if (hasRomaOption) {
            romaSwitch = addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_romaji"),
                    ICON_ROMAJI, () -> includeRoma, () -> includeRoma = !includeRoma);
        }
        if (hasTransOption) {
            transSwitch = addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_translate"),
                    ICON_TRANSLATE, () -> includeTrans, () -> includeTrans = !includeTrans);
        }
        addToggleChip(optionsRow, str("morphe_music_lyrics_share_branding_logo"),
                ICON_BRANDING, () -> showBranding, () -> {
                    showBranding = !showBranding;
                    Settings.LYRICS_SHARE_SHOW_BRANDING.save(showBranding);
                    return showBranding;
                });

        if (aiEnabled) {
            Button chip = createOptionChip(context, str("morphe_music_lyrics_share_layer_keyword"));
            styleOptionChip(chip, false, ICON_KEYWORD);
            chip.setOnClickListener(v -> onKeywordChipClicked());
            optionsRow.addView(chip, iconOptionLayoutParams(optionsRow.getChildCount() > 0));
            keywordSwitch = chip;
        }
        if (storyAvailable) {
            buildStoryOptionChips(optionsRow);
        }

        addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_weekday"),
                ICON_WEEKDAY, () -> showWeekday, () -> {
                    showWeekday = !showWeekday;
                    Settings.LYRICS_SHARE_SHOW_WEEKDAY.save(showWeekday);
                    return showWeekday;
                });
        addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_date"),
                ICON_DATE, () -> showDate, () -> {
                    showDate = !showDate;
                    Settings.LYRICS_SHARE_SHOW_DATE.save(showDate);
                    return showDate;
                });
        buildTimeChip(optionsRow);
        addToggleChip(optionsRow, str("morphe_music_lyrics_share_guess"),
                ICON_GUESS, () -> guessMode, () -> {
                    guessMode = !guessMode;
                    Settings.LYRICS_SHARE_GUESS_MODE.save(guessMode);
                    return guessMode;
                });
    }

    private Button addToggleChip(
            LinearLayout optionsRow,
            String label,
            String iconName,
            BooleanSupplier initialState,
            BooleanSupplier toggledState) {
        Button chip = createOptionChip(context, label);
        styleOptionChip(chip, initialState.getAsBoolean(), iconName);
        chip.setOnClickListener(v -> {
            if (busy) return;
            styleOptionChip(chip, toggledState.getAsBoolean(), iconName);
            updatePreview();
        });
        optionsRow.addView(chip, iconOptionLayoutParams(optionsRow.getChildCount() > 0));
        return chip;
    }

    private void buildStoryOptionChips(LinearLayout optionsRow) {
        Button moodChip = createOptionChip(context, str("morphe_music_lyrics_share_layer_mood"));
        styleOptionChip(moodChip, false, ICON_MOOD);
        moodChip.setOnClickListener(v -> onMoodChipClicked());
        optionsRow.addView(moodChip, iconOptionLayoutParams(optionsRow.getChildCount() > 0));
        moodSwitch = moodChip;

        Button storyTextChip = createOptionChip(context, storyVariantLabel(0));
        styleOptionChip(storyTextChip, false, ICON_STORY_TEXT);
        storyTextChip.setOnClickListener(v -> {
            if (busy) return;
            storyVariant = (storyVariant + 1) % 3;
            storyTextChip.setText(storyVariantLabel(storyVariant));
            refreshOptionChips();
            updatePreview();
        });
        optionsRow.addView(storyTextChip, iconOptionLayoutParams(optionsRow.getChildCount() > 0));
        storyTextSwitch = storyTextChip;

        hookSwitch = addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_hook"),
                ICON_HOOK, () -> showHook, () -> showHook = !showHook);
        sourceSwitch = addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_source"),
                ICON_SOURCE, () -> showSourceLine, () -> showSourceLine = !showSourceLine);
    }

    private void buildTimeChip(LinearLayout optionsRow) {
        Button timeChip = addToggleChip(optionsRow, str("morphe_music_lyrics_share_layer_time"),
                ICON_TIME, () -> showTimeOfDay, () -> {
                    showTimeOfDay = !showTimeOfDay;
                    Settings.LYRICS_SHARE_SHOW_TIME_OF_DAY.save(showTimeOfDay);
                    return showTimeOfDay;
                });
        updateTimeChipDescription(timeChip);
        timeChip.setOnLongClickListener(v -> {
            if (busy) return true;
            // Morphe locales cycle through three styles; unsupported ones use only clock and period.
            boolean literary = LyricsShareCardRenderer.supportsLiteraryTime(
                    LyricsShareCardRenderer.shareCardLocale());
            if (Settings.TIME_MODE_CLOCK.equals(timeMode)) {
                timeMode = Settings.TIME_MODE_PERIOD;
            } else if (Settings.TIME_MODE_PERIOD.equals(timeMode)) {
                timeMode = literary ? Settings.TIME_MODE_LITERARY : Settings.TIME_MODE_CLOCK;
            } else {
                timeMode = Settings.TIME_MODE_CLOCK;
            }
            Settings.LYRICS_SHARE_TIME_MODE.save(timeMode);
            timeModeLabel = timeModeLabelKey(timeMode);
            updateTimeChipDescription(timeChip);
            updatePreview();
            return true;
        });
    }

    private void updateTimeChipDescription(Button timeChip) {
        timeChip.setContentDescription(str("morphe_music_lyrics_share_layer_time")
                + " · " + str(timeModeLabel));
    }

    private void addActionRow() {
        Button copy = CustomDialog.createButton(context,
                str("morphe_music_lyrics_copy_text_cta"), this::onCopyClicked);
        styleOptionChip(copy, false, ICON_COPY);
        Button share = CustomDialog.createButton(context,
                str("morphe_music_lyrics_share_card_cta"), this::onShareClicked);
        styleOptionChip(share, true, ICON_SHARE);
        LinearLayout actions = new LinearLayout(context);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams copyParams = new LinearLayout.LayoutParams(0, Dim.dp(48), 1);
        copyParams.setMarginEnd(Dim.dp(8));
        copy.setMinHeight(Dim.dp(48));
        share.setMinHeight(Dim.dp(48));
        actions.addView(copy, copyParams);
        actions.addView(share, new LinearLayout.LayoutParams(0, Dim.dp(48), 1));
        sheet.addView(actions);
        this.copyBtn = copy;
        this.shareBtn = share;
    }

    private ShareRenderOptions buildOptions() {
        CardPalette activePalette;
        if (bgMode == BackgroundMode.SOLID_COLOR) {
            CardSwatch chosen = usingCustomSolid
                    ? LyricsShareCardRenderer.forCustomSolidColor(customSolidColor)
                    : solidSwatches.get(solidIndex);
            activePalette = chosen.palette();
        } else {
            activePalette = albumPalette;
        }
        boolean lyricsMode = cardMode == CardMode.LYRICS;
        boolean storyMode = cardMode == CardMode.STORY;
        // Only the lyrics card uses the layer toggles; the mood band replaces keywords on the
        // story card, and neither band belongs on the word cloud.
        String band = cardMode == CardMode.WORD_CLOUD
                ? null
                : (storyMode && moodEnabled
                        ? moodLine
                        : (keywordEnabled ? keywordLine : null));
        return new ShareRenderOptions(
                bgMode,
                activePalette,
                customPhotoBitmap,
                showBranding,
                lyricsMode && includeBg,
                lyricsMode && includeRoma,
                lyricsMode && includeTrans,
                swapTransRoma,
                forceCenter,
                showWeekday,
                showDate,
                showTimeOfDay,
                guessMode,
                cardMode,
                band,
                story,
                wordCloud.get(),
                customTextColor,
                timeMode,
                storyVariant,
                showHook,
                showSourceLine);
    }

    private void updatePreview() {
        ShareRenderOptions opts = buildOptions();

        // A story card without its generated result would fall back to lyric lines and read
        // as a failure. Keep the preview blank until the story is actually available.
        if (cardMode == CardMode.STORY && story == null) {
            Bitmap stale = currentPreview;
            currentPreview = null;
            previewImage.setImageBitmap(null);
            recycleBitmap(stale);
            return;
        }

        Bitmap bmp = LyricsShareCardRenderer.renderRichCardBitmap(
                entries, track, rawTitle, rawArtist, snapshot, opts, PREVIEW_WIDTH_PX);
        Bitmap old = currentPreview;
        currentPreview = bmp;
        previewImage.setImageBitmap(bmp);
        recycleBitmap(old);
    }

    private void showTextColorPicker() {
        showTextColorDialog(context,
                Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.get(), readTextColor(), () -> {
                    customTextColor = readCardTextColor();
                    updatePreview();
                });
    }

    private void updateSwatchBorders() {
        for (int i = 0; i < swatchDiscs.size(); i++) {
            boolean active = !usingCustomSolid && i == solidIndex;
            swatchDiscs.get(i).setBackground(
                    createSwatchCircle(solidSwatches.get(i).swatchColor(), active));
            swatchTargets.get(i).setSelected(active);
        }
        if (usingCustomSolid) {
            customColorDisc.setBackground(createSwatchCircle(customSolidColor, true));
        } else {
            customColorDisc.setBackground(customPaletteGlyph);
        }
        customColorTarget.setSelected(usingCustomSolid);
    }

    private void setBusyState(boolean isBusy) {
        busy = isBusy;
        if (shareBtn != null) {
            shareBtn.setEnabled(!isBusy);
            shareBtn.setAlpha(isBusy ? 0.55f : 1f);
        }
        if (copyBtn != null) {
            copyBtn.setEnabled(!isBusy);
            copyBtn.setAlpha(isBusy ? 0.55f : 1f);
        }
        if (!isBusy) {
            loadingPill.setVisibility(View.GONE);
        }
    }

    private void refreshCardModeTabs() {
        if (lyricsModeTab != null) {
            CustomDialog.setButtonColors(lyricsModeTab, cardMode == CardMode.LYRICS);
        }
        if (wordCloudModeTab != null) {
            CustomDialog.setButtonColors(wordCloudModeTab, cardMode == CardMode.WORD_CLOUD);
        }
        if (storyModeTab != null) {
            CustomDialog.setButtonColors(storyModeTab, cardMode == CardMode.STORY);
        }
    }

    private void refreshModeTabs() {
        if (blurTab != null) CustomDialog.setButtonColors(blurTab, bgMode == BackgroundMode.BLUR_MESH);
        if (coverTab != null) CustomDialog.setButtonColors(coverTab, bgMode == BackgroundMode.ALBUM_COVER);
        if (colorTab != null) CustomDialog.setButtonColors(colorTab, bgMode == BackgroundMode.SOLID_COLOR);
        if (photoTab != null) CustomDialog.setButtonColors(photoTab, bgMode == BackgroundMode.CUSTOM_IMAGE);
        if (swatchScroll != null) {
            swatchScroll.setVisibility(bgMode == BackgroundMode.SOLID_COLOR ? View.VISIBLE : View.GONE);
        }
    }

    private void refreshOptionChips() {
        boolean lyricsMode = cardMode == CardMode.LYRICS;
        boolean storyMode = cardMode == CardMode.STORY;
        if (bgSwitch != null) {
            bgSwitch.setVisibility(lyricsMode ? View.VISIBLE : View.GONE);
            styleOptionChip(bgSwitch, includeBg, ICON_BG);
        }
        if (romaSwitch != null) {
            romaSwitch.setVisibility(lyricsMode ? View.VISIBLE : View.GONE);
            styleOptionChip(romaSwitch, includeRoma, ICON_ROMAJI);
        }
        if (transSwitch != null) {
            transSwitch.setVisibility(lyricsMode ? View.VISIBLE : View.GONE);
            styleOptionChip(transSwitch, includeTrans, ICON_TRANSLATE);
        }
        if (keywordSwitch != null) {
            keywordSwitch.setVisibility(cardMode == CardMode.WORD_CLOUD ? View.GONE : View.VISIBLE);
            styleOptionChip(keywordSwitch, keywordEnabled, ICON_KEYWORD);
        }
        if (moodSwitch != null) {
            moodSwitch.setVisibility(storyMode ? View.VISIBLE : View.GONE);
            styleOptionChip(moodSwitch, moodEnabled, ICON_MOOD);
        }
        if (storyTextSwitch != null) {
            storyTextSwitch.setVisibility(storyMode ? View.VISIBLE : View.GONE);
            styleOptionChip(storyTextSwitch, storyMode, ICON_STORY_TEXT);
        }
        if (hookSwitch != null) {
            hookSwitch.setVisibility(storyMode ? View.VISIBLE : View.GONE);
            styleOptionChip(hookSwitch, showHook, ICON_HOOK);
        }
        if (sourceSwitch != null) {
            sourceSwitch.setVisibility(storyMode ? View.VISIBLE : View.GONE);
            styleOptionChip(sourceSwitch, showSourceLine, ICON_SOURCE);
        }
    }

    private void onKeywordChipClicked() {
        if (busy) return;
        if (keywordEnabled) {
            keywordEnabled = false;
            refreshOptionChips();
            updatePreview();
            return;
        }
        if (cardMode == CardMode.STORY && moodEnabled) {
            moodEnabled = false;
        }
        if (keywordLine != null) {
            keywordEnabled = true;
            refreshOptionChips();
            updatePreview();
            return;
        }
        if (allLyricLines == null || allLyricLines.isEmpty()) {
            Utils.showToastShort(str("morphe_music_lyrics_share_keyword_failed"));
            return;
        }
        loadingLabel.setText(str("morphe_music_lyrics_share_keyword_loading"));
        loadingPill.setVisibility(View.VISIBLE);
        setBusyState(true);
        Utils.runOnBackgroundThread(this::fetchKeywordsInBackground);
    }

    private void fetchKeywordsInBackground() {
        String shown = null;
        try {
            String language = LyricsAvailability.translationLanguage();
            String promptTemplate = Settings.LYRICS_AI_KEYWORD_PROMPT.get();
            LyricsAiEndpointConfig.Endpoint endpoint =
                    LyricsAiEndpointConfig.effective(LyricsAiEndpointConfig.Feature.SHARE);
            // Keywords follow the translation target language; the word cloud stays source-language.
            List<String> keywordSource = translatedLyricLines != null && !translatedLyricLines.isEmpty()
                    ? translatedLyricLines : allLyricLines;
            List<String> cappedLines = capKeywordInput(keywordSource != null ? keywordSource : List.of());
            String cached = LyricsCache.getCardAi(track, "keyword", language, promptTemplate, cappedLines);
            if (cached == null) {
                cached = LyricsCache.getCardAi(track, "keyword_gemini_nano", language, promptTemplate, cappedLines);
            }
            List<WeightedWord> weighted = cached == null ? null
                    : WordCloudBuilder.parseWeightedKeywords(
                            WordCloudBuilder.normalizeCachedKeywords(cached), 12);
            boolean fromOnDevice = false;
            if (weighted == null) {
                String prompt = OpenAIClient.renderPrompt(
                        promptTemplate, "keywords", language, displayTitle, displayArtist, cappedLines);
                weighted = OpenAIClient.extractWeightedKeywords(endpoint, prompt, 12);
                if (weighted == null || weighted.isEmpty()) {
                    // Cloud failed: try on-device Gemini Nano as a last resort.
                    String local = app.morphe.extension.assistant.LyricsGenerativeAiBridge
                            .generate(Utils.getContext(), prompt);
                    weighted = local == null ? null : WordCloudBuilder.parseWeightedKeywords(local, 12);
                    fromOnDevice = weighted != null && !weighted.isEmpty();
                }
            }
            if (weighted != null && !weighted.isEmpty()) {
                // Cache one weighted word per line so the round trip never joins
                // separate keywords into a single dot-separated string.
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < weighted.size(); i++) {
                    WeightedWord word = weighted.get(i);
                    sb.append(i + 1).append(". ").append(word.word())
                            .append('|').append(word.weight()).append('\n');
                }
                shown = buildHashtagLine(weighted, MAX_CARD_KEYWORDS);
                LyricsCache.putCardAi(track, fromOnDevice ? "keyword_gemini_nano" : "keyword",
                        language, promptTemplate, cappedLines, sb.toString());
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed to extract share-card keywords", ex);
        }
        final String result = shown;
        Utils.runOnMainThread(() -> {
            if (dismissed) return;
            setBusyState(false);
            if (result == null) {
                Utils.showToastShort(str("morphe_music_lyrics_share_keyword_failed"));
                return;
            }
            keywordLine = result;
            wordCloud.set(null); // Re-layout if the word-cloud tab is active.
            keywordEnabled = true;
            moodEnabled = false;
            refreshOptionChips();
            updatePreview();
        });
    }

    private void onMoodChipClicked() {
        if (busy) return;
        if (moodEnabled) {
            moodEnabled = false;
            refreshOptionChips();
            updatePreview();
            return;
        }
        if (story == null) {
            pendingMood = this::applyMoodAction;
            requestStory();
            return;
        }
        applyMoodAction();
    }

    private void applyMoodAction() {
        StoryAiResult currentStory = story;
        if (currentStory == null) return;
        String line = buildMoodLine(currentStory.moodTags(), MAX_CARD_KEYWORDS);
        if (line.isEmpty()) {
            Utils.showToastShort(str("morphe_music_lyrics_share_story_failed"));
            return;
        }
        moodLine = line;
        moodEnabled = true;
        keywordEnabled = false;
        refreshOptionChips();
        updatePreview();
    }

    private void requestWordCloud() {
        if (busy) return;
        if (wordCloud.get() != null || allLyricLines == null || allLyricLines.isEmpty()) {
            updatePreview();
            return;
        }
        int seq = wordCloudSeq.incrementAndGet();
        previewImage.setImageDrawable(null);
        loadingLabel.setText(str("morphe_music_lyrics_share_word_cloud_loading"));
        loadingPill.setVisibility(View.VISIBLE);
        setBusyState(true);
        Utils.runOnBackgroundThread(() -> buildWordCloudInBackground(seq));
    }

    private void buildWordCloudInBackground(int seq) {
        List<WeightedWord> weightedResult = null;
        try {
            List<String> lines = allLyricLines;
            if (lines != null) {
                String cloudLanguage = WordCloudLanguage.detect(lines);
                Set<String> stopwords = resolveCustomWords(Settings.LYRICS_WORD_CLOUD_STOPWORDS.get(), true);
                if (StopwordsIsoStore.isReady()) {
                    stopwords = new HashSet<>(stopwords);
                    stopwords.addAll(StopwordsIsoStore.forLanguage(cloudLanguage));
                }
                Set<String> customProperNouns = resolveCustomWords(
                        Settings.LYRICS_WORD_CLOUD_PROPER_NOUNS.get(), false);
                ProperNounFilter properNouns = ProperNounFilter.from(cloudLanguage, customProperNouns);
                Collection<String> banned = guessMode ? buildBannedWords(track, rawTitle, rawArtist) : null;
                weightedResult = WordCloudBuilder.build(
                        lines, 18, stopwords, banned, properNouns, cloudLanguage);
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed to build share-card word cloud", ex);
        }
        final List<WeightedWord> result = weightedResult;
        Utils.runOnMainThread(() -> {
            if (dismissed || seq != wordCloudSeq.get()) return;
            setBusyState(false);
            wordCloud.set(result);
            updatePreview();
        });
    }

    private static Set<String> buildBannedWords(
            @Nullable TrackInfo track, @Nullable String rawTitle, @Nullable String rawArtist) {
        String title = track != null ? track.title() : (rawTitle != null ? rawTitle : "");
        String artist = track != null ? track.artist() : (rawArtist != null ? rawArtist : "");
        Set<String> set = new HashSet<>();
        if (title != null && !title.isEmpty()) set.add(title.toLowerCase(Locale.ROOT));
        if (artist != null && !artist.isEmpty()) set.add(artist.toLowerCase(Locale.ROOT));
        return set;
    }

    private void requestStory() {
        if (busy) return;
        // Fetch only when a story card is requested; clear the preview so a stale card is not
        // mistaken for the result.
        if (story != null) {
            updatePreview();
            return;
        }
        if (allLyricLines == null || allLyricLines.size() < 4) {
            Utils.showToastShort(str("morphe_music_lyrics_share_story_failed"));
            return;
        }
        int seq = storySeq.incrementAndGet();
        previewImage.setImageDrawable(null);
        loadingLabel.setText(str("morphe_music_lyrics_share_story_loading"));
        loadingPill.setVisibility(View.VISIBLE);
        setBusyState(true);
        Utils.runOnBackgroundThread(() -> fetchStoryInBackground(seq));
    }

    private void fetchStoryInBackground(int seq) {
        StoryAiResult result = null;
        try {
            String language = LyricsAvailability.translationLanguage();
            String promptTemplate = Settings.LYRICS_AI_STORY_PROMPT.get();
            LyricsAiEndpointConfig.Endpoint endpoint =
                    LyricsAiEndpointConfig.effective(LyricsAiEndpointConfig.Feature.SHARE);
            List<String> cappedLines = capKeywordInput(allLyricLines != null ? allLyricLines : List.of());
            String cached = LyricsCache.getCardAi(track, "story", language, promptTemplate, cappedLines);
            if (cached == null) {
                cached = LyricsCache.getCardAi(track, "story_gemini_nano", language, promptTemplate, cappedLines);
            }
            if (cached != null) {
                result = StoryAiResult.fromJson(cached);
            }
            if (result == null) {
                StoryFactFetcher.Facts facts = StoryFactFetcher.fetch(
                        track == null ? new TrackInfo(displayTitle, displayArtist, null, 0) : track, language);
                String factsBlock = facts.text().isEmpty() ? "(No external references available)" : facts.text();
                String template = promptTemplate.replace("{facts}", factsBlock);
                String prompt = OpenAIClient.renderPrompt(
                        template, "story", language, displayTitle, displayArtist, cappedLines);

                boolean fromOnDevice = false;
                result = OpenAIClient.parseStoryJson(OpenAIClient.complete(endpoint, prompt), 240);
                if (result == null) {
                    // Cloud failed or returned an unusable story: try on-device Gemini Nano.
                    String local = app.morphe.extension.assistant.LyricsGenerativeAiBridge
                            .generate(Utils.getContext(), prompt);
                    result = OpenAIClient.parseStoryJson(local, 240);
                    fromOnDevice = result != null;
                }
                if (result != null) {
                    // No external references: the story is AI interpretation only.
                    String label = facts.sourceLabel().isEmpty()
                            ? (fromOnDevice ? "AI (Gemini Nano)" : "AI")
                            : facts.sourceLabel();
                    result = new StoryAiResult(
                            facts.verified(), result.oneLineHook(),
                            result.background(), result.lyricStory(),
                            result.keyMetaphor(), result.moodTags(), label);
                    LyricsCache.putCardAi(track, fromOnDevice ? "story_gemini_nano" : "story",
                            language, promptTemplate, cappedLines, result.toJson());
                }
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed to build share-card story", ex);
        }
        final StoryAiResult loaded = result;
        Utils.runOnMainThread(() -> {
            if (dismissed || seq != storySeq.get()) return;
            setBusyState(false);
            if (loaded == null) {
                pendingMood = null;
                Utils.showToastShort(str("morphe_music_lyrics_share_story_failed"));
                updatePreview();
                return;
            }
            story = loaded;
            Runnable applyPendingMood = pendingMood;
            pendingMood = null;
            if (applyPendingMood != null) {
                applyPendingMood.run();
            } else {
                updatePreview();
            }
        });
    }

    private void openPhotoPicker() {
        if (busy || dismissed) return;
        launchGalleryImagePicker(
                context,
                () -> {
                    if (dismissed) return;
                    loadingLabel.setText(str("morphe_music_lyrics_share_loading_photo"));
                    loadingPill.setVisibility(View.VISIBLE);
                    setBusyState(true);
                },
                this::onPhotoPicked);
    }

    private void onPhotoPicked(@Nullable Bitmap picked, boolean failed) {
        if (dismissed) {
            recycleBitmap(picked);
            return;
        }
        setBusyState(false);
        if (failed || picked == null) {
            if (failed) {
                Utils.showToastShort(str("morphe_music_lyrics_share_photo_failed"));
            }
            return;
        }
        Bitmap previousCustom = customPhotoBitmap;
        customPhotoBitmap = picked;
        bgMode = BackgroundMode.CUSTOM_IMAGE;
        applyCardBackground(bgMode, null);
        refreshModeTabs();
        updatePreview();
        recycleBitmap(previousCustom);
    }

    private void onCopyClicked() {
        if (busy) return;
        Utils.setClipboard(buildCardCopyText(buildOptions(), entries,
                displayTitle, displayArtist,
                str("morphe_music_lyrics_share_source_line"),
                str("morphe_music_lyrics_share_source_ai_line"),
                str("morphe_music_lyrics_share_word_cloud_empty")));
        Utils.showToastShort(str("morphe_music_lyrics_copied"));
        dialog.dismiss();
        onShared.run();
    }

    private void onShareClicked() {
        if (busy) return;
        loadingLabel.setText(str("morphe_music_lyrics_share_preparing"));
        loadingPill.setVisibility(View.VISIBLE);
        setBusyState(true);
        exportInFlight = true;

        ShareRenderOptions finalOpts = buildOptions();
        String shareMenuText = buildShareCaption(displayTitle, displayArtist, videoId,
                guessMode, str("morphe_music_lyrics_share_guess_caption"));
        Context appContext = context.getApplicationContext();
        Utils.runOnBackgroundThread(() -> exportAndShareInBackground(appContext, finalOpts, shareMenuText));
    }

    private void exportAndShareInBackground(
            Context appContext, ShareRenderOptions finalOpts, String shareMenuText) {
        try {
            Bitmap exportBmp = LyricsShareCardRenderer.renderRichCardBitmap(
                    entries, track, rawTitle, rawArtist, snapshot, finalOpts,
                    LyricsShareCardRenderer.DEFAULT_CARD_SIZE_PX);
            File pngFile;
            try {
                pngFile = LyricsShareCardRenderer.saveCardPng(appContext, exportBmp);
            } finally {
                exportBmp.recycle();
            }
            Uri contentUri = LyricsShareImageProvider.uriForFile(appContext, pngFile);
            Utils.runOnMainThread(() -> onExportReady(pngFile, contentUri, shareMenuText));
        } catch (Throwable ex) {
            Logger.printException(() -> "Failed to export share card PNG", ex);
            Utils.runOnMainThread(() -> {
                exportInFlight = false;
                if (dismissed) {
                    recycleAllBitmaps();
                    return;
                }
                setBusyState(false);
                Utils.showToastShort(str("morphe_music_lyrics_share_failed"));
            });
        }
    }

    private void onExportReady(File pngFile, Uri contentUri, String shareMenuText) {
        exportInFlight = false;
        if (dismissed) {
            Utils.deleteQuietly(pngFile);
            recycleAllBitmaps();
            return;
        }
        setBusyState(false);
        dialog.dismiss();
        onShared.run();
        try {
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setType("image/png");
            sendIntent.putExtra(Intent.EXTRA_STREAM, contentUri);
            if (!shareMenuText.isEmpty()) {
                sendIntent.putExtra(Intent.EXTRA_TEXT, shareMenuText);
            }
            sendIntent.setClipData(ClipData.newRawUri("lyrics_card", contentUri));
            sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);

            Intent chooser = Intent.createChooser(sendIntent, str("morphe_music_lyrics_share_button"));
            if (!(context instanceof Activity)) {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            context.startActivity(chooser);
        } catch (Exception ex) {
            Logger.printException(() -> "Failed to open share chooser for lyrics card", ex);
            Utils.showToastShort(str("morphe_music_lyrics_share_failed"));
        }
    }

    private void onDialogClosed() {
        dismissed = true;
        if (!exportInFlight) {
            recycleAllBitmaps();
        }
        onFinished.run();
    }

    private void recycleAllBitmaps() {
        Bitmap leftover = currentPreview;
        currentPreview = null;
        previewImage.setImageDrawable(null);
        recycleBitmap(leftover);

        Bitmap customLeftover = customPhotoBitmap;
        customPhotoBitmap = null;
        recycleBitmap(customLeftover);

        recycleBitmap(snapshot.blurredMesh());
        if (snapshot.ownsArtwork()) {
            recycleBitmap(snapshot.artwork());
        }
    }

    private static void recycleBitmap(@Nullable Bitmap bitmap) {
        if (bitmap != null && !bitmap.isRecycled()) {
            bitmap.recycle();
        }
    }

    private static GradientDrawable createSwatchCircle(int fillColor, boolean active) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(fillColor);
        gd.setStroke(active ? Dim.dp(3) : Dim.dp(1),
                Utils.withAlpha(ThemeUtils.getDialogTextColor(), active ? 0xFF : 0x66));
        return gd;
    }

    /** Resolves a custom word list; failed remote lists fall back to defaults only for stopwords. */
    private static Set<String> resolveCustomWords(@Nullable String value,
                                                  boolean fallbackToDefault) {
        if (value == null || value.trim().isEmpty()) {
            return fallbackToDefault ? WordCloudStopwords.parse(null) : WordCloudStopwords.parseCustom(null);
        }
        String trimmed = value.trim();
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            MetadataCleaner.resolveSettingBlocking(trimmed);
            String resolved = MetadataCleaner.resolveSetting(trimmed);
            if (resolved == null || resolved.trim().isEmpty()) {
                return fallbackToDefault ? WordCloudStopwords.parse(null)
                        : WordCloudStopwords.parseCustom(null);
            }
            return WordCloudStopwords.parseCustom(resolved);
        }
        return WordCloudStopwords.parseCustom(trimmed);
    }

    /** Guess mode emits only the neutral prompt so the caption cannot leak the answer. */
    static String buildShareCaption(
            String title, String artist, String videoId, boolean guessMode, String neutralCaption) {
        if (guessMode) {
            return neutralCaption != null ? neutralCaption : "";
        }
        String caption = (title == null || title.isEmpty())
                ? ""
                : ((artist == null || artist.isEmpty()) ? title : title + " - " + artist);
        if (videoId == null || videoId.isEmpty()) {
            return caption;
        }
        return (caption.isEmpty() ? "" : caption + '\n')
                + "https://music.youtube.com/watch?v=" + videoId;
    }

    /** Persists the chosen share-card background without affecting the lyrics panel. */
    private static void applyCardBackground(BackgroundMode mode, @Nullable Integer colorArgb) {
        LyricsBackgroundStyle.saveMode(mode);
        if (colorArgb != null) {
            LyricsBackgroundStyle.saveColor(colorArgb);
        }
    }

    /**
     * @return The track's own text when it is not empty, otherwise the raw fallback or an empty string.
     */
    private static String displayText(@Nullable String trackText, @Nullable String fallback) {
        if (trackText != null && !trackText.isEmpty()) {
            return trackText;
        }
        return fallback != null ? fallback : "";
    }

    /** Keeps a multi-word tag unbreakable; only spaces between tags allow line wrapping. */
    private static String unbreakable(String text) {
        return text.trim().replaceAll("\\s+", "\u00A0");
    }

    /** Builds the card's hashtag band from the first {@code limit} weighted words. */
    static String buildHashtagLine(@Nullable List<WeightedWord> weighted, int limit) {
        if (weighted == null || weighted.isEmpty() || limit <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(limit, weighted.size()); i++) {
            String word = weighted.get(i).word();
            if (word == null || word.trim().isEmpty()) {
                continue;
            }
            if (Utils.isNotEmpty(sb)) {
                sb.append(' ');
            }
            sb.append('#').append(unbreakable(word));
        }
        return sb.toString();
    }

    static String storyVariantLabel(int variant) {
        if (variant == 1) {
            return str("morphe_music_lyrics_share_layer_background");
        }
        if (variant == 2) {
            return str("morphe_music_lyrics_share_layer_imagery");
        }
        return str("morphe_music_lyrics_share_layer_story_text");
    }

    /** Builds the story card's mood band from the first {@code limit} AI tags. */
    static String buildMoodLine(@Nullable List<String> tags, int limit) {
        if (tags == null || tags.isEmpty() || limit <= 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String tag : tags) {
            if (count >= limit) {
                break;
            }
            if (tag == null || tag.trim().isEmpty()) {
                continue;
            }
            if (Utils.isNotEmpty(sb)) {
                // The dot stays with the previous tag; the plain space after it is the wrap point.
                sb.append("\u00A0· ");
            }
            sb.append(unbreakable(tag));
            count++;
        }
        return sb.toString();
    }

    /** Copies the text actually visible on the card, minus the footer and guess-mode identity. */
    static String buildCardCopyText(
            LyricsShareCardRenderer.ShareRenderOptions opts,
            List<ShareLineEntry> entries,
            String title,
            String artist,
            String sourceTemplate,
            String sourceAiTemplate,
            String cloudEmpty) {
        List<String> parts = new ArrayList<>();
        if (!opts.guessMode()) {
            if (title != null && !title.isEmpty()) parts.add(title);
            if (artist != null && !artist.isEmpty()) parts.add(artist);
        }
        switch (opts.cardMode()) {
            case LYRICS -> {
                String body = buildCopyTextForSelection(entries,
                        opts.includeBgVocals(), opts.includeRomaji(), opts.includeTranslation(),
                        opts.swapTransRoma(), null);
                if (!body.isEmpty()) parts.add(body);
            }
            case WORD_CLOUD -> {
                List<WeightedWord> cloud = opts.wordCloud();
                if (cloud == null || cloud.isEmpty()) {
                    parts.add(cloudEmpty);
                } else {
                    List<WeightedWord> sorted = new ArrayList<>(cloud);
                    sorted.sort(Comparator.comparingInt(WeightedWord::weight).reversed());
                    StringBuilder words = new StringBuilder();
                    for (int i = 0; i < sorted.size(); i++) {
                        if (i > 0) words.append(", ");
                        words.append(sorted.get(i).word());
                    }
                    parts.add(words.toString());
                }
            }
            case STORY -> {
                StoryAiResult story = opts.story();
                if (story != null) {
                    String hook = null;
                    if (opts.showStoryHook() && story.oneLineHook() != null) {
                        String raw = story.oneLineHook().trim();
                        if (!raw.isEmpty()) {
                            hook = raw;
                            parts.add("“" + raw + "”");
                        }
                    }
                    String paragraph = LyricsShareCardRenderer.storyParagraph(
                            story, opts.storyVariant());
                    if (!paragraph.isEmpty() && !paragraph.equals(hook)) {
                        parts.add(paragraph);
                    }
                }
            }
        }
        if (opts.keywordLine() != null && !opts.keywordLine().isEmpty()) {
            parts.add(opts.keywordLine());
        }
        if (opts.story() != null && opts.showSourceLine()) {
            String source = LyricsShareCardRenderer.buildSourceLine(
                    sourceTemplate, sourceAiTemplate, opts.story().sourceLabel());
            if (!source.isEmpty()) {
                parts.add(source);
            }
        }
        return String.join("\n", parts);
    }

    /** Caps the lyric input to stay within the AI endpoint's single-request character budget. */
    private static List<String> capKeywordInput(List<String> lines) {
        final int maxChars = 2800; // OpenAIClient.MAX_CHARS is 3000; leave headroom for the prompt.
        List<String> out = new ArrayList<>();
        int total = 0;
        for (String line : lines) {
            if (line == null) continue;
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (total + t.length() + 1 > maxChars) break;
            out.add(t);
            total += t.length() + 1;
        }
        return out;
    }

    static String buildCopyTextForSelection(
            List<ShareLineEntry> entries,
            boolean includeBg,
            boolean includeRoma,
            boolean includeTrans,
            boolean swapTransRoma,
            String shareCaption) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            ShareLineEntry e = entries.get(i);
            if (i > 0) sb.append('\n');
            if (includeBg && e.bgBeforeText() != null && !e.bgBeforeText().trim().isEmpty()) {
                sb.append(e.bgBeforeText().trim()).append('\n');
            }
            sb.append(e.originalText());
            if (includeBg && e.bgAfterText() != null && !e.bgAfterText().trim().isEmpty()) {
                sb.append('\n').append(e.bgAfterText().trim());
            }
            final String romaText = e.romanizationText();
            final String transText = e.translationText();
            String roma = includeRoma && romaText != null && e.hasRomanization() ? romaText.trim() : null;
            String trans = includeTrans && transText != null && e.hasTranslation() ? transText.trim() : null;
            if (swapTransRoma) {
                if (trans != null) sb.append('\n').append(trans);
                if (roma != null) sb.append('\n').append(roma);
            } else {
                if (roma != null) sb.append('\n').append(roma);
                if (trans != null) sb.append('\n').append(trans);
            }
        }
        if (shareCaption != null && !shareCaption.isEmpty()) {
            sb.append("\n\n").append(shareCaption);
        }
        return sb.toString();
    }

    private static int readTextColor() {
        return LyricsTextColor.resolve(Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.get(),
                Settings.LYRICS_SHARE_TEXT_COLOR.get());
    }

    /** Cards keep their original palette for default and auto; only explicit colors override it. */
    @Nullable
    static Integer readCardTextColor() {
        int slot = Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.get();
        if (slot == LyricsTextColor.DEFAULT_SLOT || slot == LyricsTextColor.AUTO_SLOT) {
            return null;
        }
        int color = readTextColor();
        return color == 0xFFFFFFFF ? null : color;
    }

    /** Long-press entry: 0=default white, 1=auto, 2..9=presets, -1=custom. */
    private static void showTextColorDialog(Context context, int currentSlot, int initialColor,
                                            Runnable onChanged) {
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp8, 0, Dim.dp8);

        ColorPickerView pickerView = new ColorPickerView(context);
        pickerView.setOpacitySliderEnabled(false);
        pickerView.setColor(0xFF000000 | (initialColor & 0x00FFFFFF));

        CustomDialog colorDialog = new CustomDialog.Builder(context)
                .setTitle(str("morphe_music_lyrics_share_text_color"))
                .setOkButton(str("morphe_settings_save"), () -> {
                    Settings.LYRICS_SHARE_TEXT_COLOR.save(Utils.getColorHexString(pickerView.getColor()));
                    Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.save(-1);
                    onChanged.run();
                })
                .setCancelButton()
                .setNeutralButton(str("morphe_settings_reset_color"), () -> {
                    Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.resetToDefault();
                    onChanged.run();
                })
                .build();

        LinearLayout presetRow = new LinearLayout(context);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        presetRow.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView presetScroll = new HorizontalScrollView(context);
        presetScroll.setHorizontalScrollBarEnabled(false);
        presetScroll.addView(presetRow, new HorizontalScrollView.LayoutParams(
                HorizontalScrollView.LayoutParams.WRAP_CONTENT,
                HorizontalScrollView.LayoutParams.WRAP_CONTENT));
        container.addView(presetScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        int[] slots = new int[LyricsShareCardRenderer.TEXT_COLOR_PRESET_COLORS.length + 2];
        slots[0] = LyricsTextColor.DEFAULT_SLOT;
        slots[1] = LyricsTextColor.AUTO_SLOT;
        for (int i = 2; i < slots.length; i++) {
            slots[i] = i;
        }
        for (int slot : slots) {
            int preset = slot == LyricsTextColor.DEFAULT_SLOT
                    ? LyricsTextColor.defaultWhite()
                    : (slot == LyricsTextColor.AUTO_SLOT
                            ? LyricsTextColor.auto()
                            : LyricsShareCardRenderer.textColorPreset(slot));
            FrameLayout target = new FrameLayout(context);
            target.setFocusable(true);
            target.setBackgroundResource(ThemeUtils.getThemeResourceId(
                    context, android.R.attr.selectableItemBackgroundBorderless));
            View disc = new View(context);
            boolean active = slot == currentSlot;
            disc.setBackground(createSwatchCircle(preset, active));
            target.addView(disc, new FrameLayout.LayoutParams(Dim.dp(32), Dim.dp(32), Gravity.CENTER));
            target.setOnClickListener(v -> {
                Settings.LYRICS_SHARE_TEXT_COLOR_SLOT.save(slot);
                onChanged.run();
                colorDialog.dismiss();
            });
            presetRow.addView(target, new LinearLayout.LayoutParams(Dim.dp(48), Dim.dp(48)));
        }

        container.addView(pickerView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Dim.dp(220)));

        colorDialog.addScrollableContent(container);
        try {
            colorDialog.show();
        } catch (WindowManager.BadTokenException ex) {
            Logger.printException(() -> "Failed to show lyrics text colour picker", ex);
        }
    }

    interface PhotoPickCallback {
        void onComplete(@Nullable Bitmap bitmap, boolean failed);
    }

    @SuppressWarnings("deprecation")
    private static void launchGalleryImagePicker(
            Context context, Runnable onDecodeStarted, PhotoPickCallback callback) {
        Activity activity = Utils.findActivity(context);
        if (activity == null || activity.isFinishing()) {
            callback.onComplete(null, true);
            return;
        }
        FragmentManager fm = null;
        PhotoPickerFragment picker = null;
        try {
            fm = activity.getFragmentManager();
            Fragment existing = fm.findFragmentByTag(PICKER_FRAGMENT_TAG);
            picker = new PhotoPickerFragment();
            picker.setCallback(onDecodeStarted, callback, context.getApplicationContext());
            if (existing != null) {
                fm.beginTransaction().remove(existing).add(picker, PICKER_FRAGMENT_TAG).commitAllowingStateLoss();
            } else {
                fm.beginTransaction().add(picker, PICKER_FRAGMENT_TAG).commitAllowingStateLoss();
            }
            fm.executePendingTransactions();
            picker.launch();
        } catch (Throwable ex) {
            if (fm != null && picker != null && picker.isAdded()) {
                try {
                    fm.beginTransaction().remove(picker).commitAllowingStateLoss();
                } catch (Throwable removeEx) {
                    Logger.printDebug(() -> "Could not remove the gallery picker: " + removeEx);
                }
            }
            Logger.printException(() -> "Failed to start gallery photo picker", ex);
            callback.onComplete(null, true);
        }
    }

    @SuppressWarnings("deprecation")
    public static class PhotoPickerFragment extends Fragment {
        private static final int REQ_CODE = 0xC492;
        @Nullable
        private Runnable onDecodeStarted;
        @Nullable
        private PhotoPickCallback callback;
        @Nullable
        private Context appContext;

        void setCallback(
                Runnable onDecodeStarted,
                PhotoPickCallback callback,
                Context appContext) {
            this.onDecodeStarted = onDecodeStarted;
            this.callback = callback;
            this.appContext = appContext;
        }

        void launch() {
            Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("image/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(Intent.createChooser(intent, str("morphe_music_lyrics_share_bg_photo")), REQ_CODE);
        }

        @Override
        public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
            super.onActivityResult(requestCode, resultCode, data);
            Runnable started = this.onDecodeStarted;
            PhotoPickCallback cb = this.callback;
            Context ctx = this.appContext;
            this.onDecodeStarted = null;
            this.callback = null;
            this.appContext = null;
            try {
                if (getActivity() != null && isAdded()) {
                    getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
                }
            } catch (Throwable ex) {
                Logger.printDebug(() -> "onActivityResult failure: " + ex);
            }
            if (requestCode != REQ_CODE || cb == null || ctx == null) {
                return;
            }
            if (resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                // User canceled gallery chooser cleanly without failure toast.
                cb.onComplete(null, false);
                return;
            }
            if (started != null) {
                started.run();
            }
            Uri uri = data.getData();
            Utils.runOnBackgroundThread(() -> {
                Bitmap decoded = LyricsBackgroundStyle.decodeSampledImage(ctx, uri);
                Utils.runOnMainThread(() -> cb.onComplete(decoded, decoded == null));
            });
        }
    }

    private static LinearLayout.LayoutParams iconOptionLayoutParams(boolean leftSpace) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, Dim.dp(48));
        if (leftSpace) params.leftMargin = Dim.dp8;
        return params;
    }

    private static Button createOptionChip(Context context, String label) {
        Button chip = CustomDialog.createButton(context, label, null);
        chip.setMinHeight(Dim.dp(48));
        chip.setContentDescription(label);
        return chip;
    }

    private static void styleOptionChip(Button chip, boolean active, String iconName) {
        CustomDialog.setButtonColors(chip, active);
        Drawable icon = ResourceUtils.getDrawable(iconName);
        if (icon == null) return;

        icon = icon.mutate();
        icon.setTint(chip.getCurrentTextColor());
        icon.setBounds(0, 0, Dim.dp(18), Dim.dp(18));
        chip.setCompoundDrawablePadding(Dim.dp4);
        chip.setCompoundDrawablesRelative(icon, null, null, null);
    }

    /** Custom color wheel + plus icon drawn without literal text characters. */
    private static final class CustomPaletteDrawable extends Drawable {
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint plusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        CustomPaletteDrawable() {
            fillPaint.setColor(0xFF282832);
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(Dim.dp(2.5f));
            ringPaint.setColor(0xFFD6D6E2);
            plusPaint.setStyle(Paint.Style.STROKE);
            plusPaint.setStrokeCap(Paint.Cap.ROUND);
            plusPaint.setStrokeWidth(Dim.dp(2f));
            plusPaint.setColor(0xFFFFFFFF);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float cx = b.exactCenterX();
            float cy = b.exactCenterY();
            float r = Math.min(b.width(), b.height()) * 0.44f;
            canvas.drawCircle(cx, cy, r, fillPaint);
            canvas.drawCircle(cx, cy, r, ringPaint);
            float arm = r * 0.46f;
            canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint);
            canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint);
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            ringPaint.setAlpha(alpha);
            plusPaint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            ringPaint.setColorFilter(colorFilter);
            plusPaint.setColorFilter(colorFilter);
        }

        @Deprecated
        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
