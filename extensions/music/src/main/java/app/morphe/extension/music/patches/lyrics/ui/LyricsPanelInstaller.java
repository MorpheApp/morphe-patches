/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/2269
 * https://github.com/MorpheApp/morphe-patches/pull/3033
 * https://github.com/MorpheApp/morphe-patches/pull/4267
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.text.Normalizer;

import app.morphe.extension.assistant.LyricsEmbeddingBridge.Category;
import app.morphe.extension.music.patches.lyrics.LyricsButtonPatch;
import app.morphe.extension.music.patches.lyrics.LyricsManager;
import app.morphe.extension.music.patches.lyrics.derive.LyricsOutputDeviceMonitor;
import app.morphe.extension.music.patches.lyrics.derive.LyricsTuningConfig;
import app.morphe.extension.music.patches.lyrics.model.LyricsEmbeddingIndex;
import app.morphe.extension.music.patches.lyrics.model.LyricsFilterDefaults;
import app.morphe.extension.music.patches.lyrics.session.LockScreenLyrics;
import app.morphe.extension.music.patches.lyrics.session.MiniplayerLyrics;
import app.morphe.extension.music.patches.lyrics.storage.LyricsCache;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.PlayerActionBar;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.ResourceType;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.Setting;
import app.morphe.extension.shared.ui.ViewTree;

/**
 * Puts the third party lyrics panel into the lyrics engagement panel or the lyrics player tab.
 *
 * <p>It is laid over the built-in content rather than replacing it, so that a track
 * without third party lyrics still shows the built-in ones.
 */
@SuppressWarnings("unused")
public final class LyricsPanelInstaller {

    /** Container the built-in panel content lives in. */
    private static final String PANEL_CONTENT_ID = "panel_content";

    /** Panel heading, which tells the lyrics panel from the other engagement panels. */
    private static final String PANEL_TITLE_ID = "modern_title";

    /** Holds the tab strip and the pages of the player tabs. */
    private static final String TABBED_VIEW_ID = "bottom_sheet_tabbed_view";

    static final int TAB_CONTENT_ID = ResourceUtils.getIdentifier(
            ResourceType.ID, "elements_component_holder");

    private static final String LYRICS_TITLE_RESOURCE = "lyrics_tab_title";

    /** Time given to the panel to attach its views after the component is built. */
    private static final long INSTALL_DELAY_MILLISECONDS = 150;

    /** Gap between attempts, about one frame. */
    private static final long INSTALL_RETRY_MILLISECONDS = 16;

    /** How long the panel is waited for before the attempt is given up. */
    private static final long INSTALL_TIMEOUT_MILLISECONDS = 2000;
    private static final long[] ENABLE_TAB_DELAYS_MS = {0, 150, 500, 1000, 2000};
    private static final long ENABLE_TAB_MIN_INTERVAL_MS = 2000;
    /** Collapses the many component callbacks of one panel opening into one attempt. */
    private static boolean installPending;
    private static WeakReference<LyricsPanelView> panelReference = new WeakReference<>(null);
    /** The Lyrics button opened the panel, and fullscreen waits for the view and the lyrics. */
    private static volatile boolean fullscreenPending;
    /** Panel the app currently has in the engagement panel container. */
    private static volatile WeakReference<Object> currentPanelReference = new WeakReference<>(null);
    /** Identifier of the current panel, or null when it has none, or it could not be read. */
    @Nullable
    private static volatile String currentPanelIdentifier;
    /** Panel the lyrics were last built into, kept to recognize it when it comes back. */
    private static volatile WeakReference<Object> lyricsPanelReference = new WeakReference<>(null);
    /** Panel last found to be another one, such as the comments. */
    private static volatile WeakReference<Object> otherPanelReference = new WeakReference<>(null);
    private static final SharedPreferences.OnSharedPreferenceChangeListener SETTINGS_LISTENER =
            (prefs, key) -> {
                if (key == null || !key.startsWith("morphe_music_lyrics")) {
                    return;
                }
                // Posted, because the settings screen may only update the setting values in
                // its own listener, which can be called after this one.
                Utils.runOnMainThread(() -> onLyricsSettingChanged(key));
            };
    private static boolean settingsListenerRegistered;
    private static long lastEnableTabUptimeMs;
    private static boolean enableTabPending;

    private LyricsPanelInstaller() {
    }

    public static void onCustomFontLoaded() {
        LyricsPanelView panelView = panelReference.get();
        if (panelView != null) {
            panelView.applyCustomFont();
        }
        LyricsBackgroundStyle.notifyPreviews();
        PlayerLiveLyricsView.onSettingsChanged();
    }

    public static void registerSettingsListener() {
        if (settingsListenerRegistered) {
            return;
        }
        if (!Settings.LYRICS_TUNING_PARAMS.isSetToDefault()) {
            Utils.runOnMainThread(LyricsPanelInstaller::reloadTuning);
        }
        Setting.preferences.preferences.registerOnSharedPreferenceChangeListener(
                SETTINGS_LISTENER);
        settingsListenerRegistered = true;
    }

    /** Main thread. */
    private static void reloadTuning() {
        LyricsTuningConfig.reload(Settings.LYRICS_TUNING_PARAMS.get());
        SpringEasing.onTuningChanged();
        LyricsViewSupport.onTuningChanged();
        WordAnimationUtils.onTuningChanged();
        LyricsScrollEngine.onTuningChanged();
        LyricsFit.onTuningChanged();
        GapLineView.onTuningChanged();
        LyricsLineView.onTuningChanged();
        DynamicBackgroundView.onTuningChanged();
    }

    private static void onLyricsSettingChanged(String key) {
        try {
            if (Settings.LYRICS_TUNING_PARAMS.key.equals(key)) {
                reloadTuning();
                PlayerLiveLyricsView.onSettingsChanged(false);
                LyricsPanelView panelView = panelReference.get();
                if (panelView != null) {
                    panelView.applyTuningSettings();
                }
                return;
            }
            if (Settings.LYRICS_ENABLED.key.equals(key)) {
                LyricsOutputDeviceMonitor.setEnabled(Settings.LYRICS_ENABLED.get());
                if (Settings.LYRICS_ENABLED.get()) {
                    if (isLyricsPanelOpen()) {
                        onLyricsPanelDetected();
                    }
                    LyricsManager.getInstance().reloadAfterSettingsChange();
                } else {
                    uninstallLyricsPanel();
                    DeviceLyricsTab.removeTabs();
                }
                MiniplayerLyrics.onSettingsChanged();
                PlayerLiveLyricsView.onSettingsChanged(false);
                return;
            }
            if (affectsPlayerLiveLyricsDerived(key)) {
                PlayerLiveLyricsView.onSettingsChanged(true);
            } else if (affectsPlayerLiveLyricsDisplay(key)) {
                PlayerLiveLyricsView.onSettingsChanged(false);
            }
            if (Settings.LYRICS_CUSTOM_FONT.key.equals(key)
                    || Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.key.equals(key)) {
                final boolean fullscreenSlot = Settings.LYRICS_FULLSCREEN_CUSTOM_FONT.key.equals(key);
                Context appContext = Utils.getContext();
                if (appContext != null) {
                    Utils.runOnBackgroundThread(() -> {
                        if (LyricsFontManager.reloadIfChanged(appContext, fullscreenSlot)) {
                            Utils.runOnMainThread(LyricsPanelInstaller::onCustomFontLoaded);
                        }
                    });
                }
                return;
            }
            if (Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS.key.equals(key)) {
                // The brackets are cut off while parsing, so parsed lyrics are of no use anymore.
                // A line that is all brackets is parsed the same either way and only drawn
                // differently, which the reload below does not see as a change.
                LyricsCache.clearMemory();
                LyricsPanelView panelView = panelReference.get();
                if (panelView != null) {
                    panelView.applyLyricLayoutSettings();
                }
                LyricsManager.getInstance().reloadAfterSettingsChange();
                return;
            }
            if (Settings.LYRICS_SPLIT_BACKGROUND.key.equals(key)) {
                // Keeping brackets needs the split, and they are cut while parsing.
                LyricsCache.clearMemory();
                LyricsManager.getInstance().reloadAfterSettingsChange();
                return;
            }
            if (isAny(key,
                    Settings.LYRICS_SOURCE,
                    LyricsFilterDefaults.LYRICS_SHOW_INSTRUMENTAL,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_REMOVE_THRESHOLD,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_MARGIN,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_MAX_REMOVE_RATIO,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_CREDIT_THRESHOLD,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_DECORATION_THRESHOLD,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_EXCLUDE_THRESHOLD,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_DRY_RUN,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_SIGMAS,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_BASELINE_MIN_SAMPLES,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_MIN_LEXICAL_OVERLAP,
                    LyricsFilterDefaults.LYRICS_EMBEDDING_MIDDLE_LEXICAL_BONUS)) {
                LyricsManager.getInstance().reloadAfterSettingsChange();
                return;
            }
            if (LyricsFilterDefaults.LYRICS_CUSTOM_REGEX.key.equals(key)
                    || LyricsFilterDefaults.LYRICS_TEXT_FILTER.key.equals(key)
                    || LyricsFilterDefaults.LYRICS_CREDIT_LINE_REGEX.key.equals(key)
                    || isAny(key,
                            Settings.LYRICS_WORD_CLOUD_PROPER_NOUNS, Settings.LYRICS_WORD_CLOUD_STOPWORDS)) {
                // Rebuild the seed index from the edited dialogs off the main thread so a URL
                // can be fetched; only seeds that changed are embedded, the rest come from disk.
                Context appContext = Utils.getContext();
                LyricsEmbeddingIndex.reset();
                Utils.runOnBackgroundThread(() -> LyricsEmbeddingIndex.ensure(
                        appContext,
                        () -> LyricsManager.getInstance().reloadAfterSettingsChange(),
                        Category.values()));
                return;
            }
            if (LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.key.equals(key)) {
                // The index is built only while the filter is on; build it off the main thread
                // so a dialog URL can be fetched, then reload so the first lyrics get cleaned.
                if (LyricsFilterDefaults.LYRICS_EMBEDDING_FILTER.get()) {
                    Context appContext = Utils.getContext();
                    Utils.runOnBackgroundThread(() -> LyricsEmbeddingIndex.prepare(appContext,
                            () -> LyricsManager.getInstance().reloadAfterSettingsChange()));
                } else {
                    LyricsEmbeddingIndex.reset();
                }
                LyricsManager.getInstance().reloadAfterSettingsChange();
                return;
            }
            if (Settings.LYRICS_KEEP_SCREEN_ON.key.equals(key)) {
                updateKeepScreenOn(isLyricsPanelOpen());
                return;
            }
            final boolean formatting = isAny(key,
                    Settings.LYRICS_FORCE_CAPITALIZE, Settings.LYRICS_STRIP_TRAILING_PUNCTUATION,
                    Settings.LYRICS_HAN_FORM);
            if (formatting) {
                // Also shown in the miniplayer and the media session.
                MiniplayerLyrics.onSettingsChanged();
                LockScreenLyrics.onSettingsChanged();
                PlayerLiveLyricsView.onSettingsChanged(Settings.LYRICS_HAN_FORM.key.equals(key));
            } else if (isAny(key,
                    Settings.LYRICS_MINIPLAYER, Settings.LYRICS_MEDIASESSION,
                    Settings.LYRICS_MINI_TRACK_FORMAT, Settings.LYRICS_MINI_ENCAPSULATION,
                    Settings.LYRICS_MINI_CHAR_LIMIT, Settings.LYRICS_MINI_ARTIST_CHAR_LIMIT,
                    Settings.LYRICS_MINI_ARTIST_MIN_MS, Settings.LYRICS_MINI_ARTIST_MAX_MS,
                    Settings.LYRICS_MINI_FULL_WIDTH_MULTIPLIER, Settings.LYRICS_MINI_INSTRUMENTAL,
                    Settings.LYRICS_MINI_NEXT_OFFSET_MS)) {
                MiniplayerLyrics.onSettingsChanged();
                LockScreenLyrics.onSettingsChanged();
                return;
            }
            final boolean translateButtonOff =
                    Settings.LYRICS_SHOW_TRANSLATE_BUTTON.key.equals(key)
                            && !Settings.LYRICS_SHOW_TRANSLATE_BUTTON.get();
            final boolean romanizeButtonOff =
                    Settings.LYRICS_SHOW_ROMANIZE_BUTTON.key.equals(key)
                            && !Settings.LYRICS_SHOW_ROMANIZE_BUTTON.get();
            final boolean textColorChanged = isAny(key,
                    Settings.LYRICS_TEXT_COLOR_SLOT, Settings.LYRICS_FULLSCREEN_TEXT_COLOR,
                    Settings.LYRICS_TEXT_COLOR_SEPARATE, Settings.LYRICS_FULLSCREEN_TEXT_COLOR_SLOT,
                    Settings.LYRICS_FULLSCREEN_CUSTOM_TEXT_COLOR);
            if (textColorChanged) {
                PlayerLiveLyricsView.onTextColorPaletteChanged();
            }
            LyricsPanelView panelView = panelReference.get();
            if (panelView == null) {
                // A panel opened later starts from the saved flags, so clear them here too:
                // otherwise hiding a button before any lyrics are shown keeps its modes alive.
                if (translateButtonOff) {
                    Settings.LYRICS_TRANSLATE_ONLY.save(false);
                    Settings.LYRICS_TRANSLATE.save(false);
                }
                if (romanizeButtonOff) {
                    Settings.LYRICS_ROMANIZE_ONLY.save(false);
                    Settings.LYRICS_ROMANIZE.save(false);
                }
                return;
            }
            if (translateButtonOff || romanizeButtonOff) {
                releaseOnlyModesForHiddenButtons(panelView, translateButtonOff, romanizeButtonOff);
            }
            if (Settings.LYRICS_LEGACY_ONLY_FALLBACK.key.equals(key)) {
                panelView.onLegacyOnlyFallbackChanged();
            } else if (LyricsDuetColors.isSettingKey(key)) {
                panelView.applyDuetColorSettings();
            } else if (isAny(key,
                    Settings.LYRICS_SHOW_COPY_BUTTON, Settings.LYRICS_SHOW_TRANSLATE_BUTTON,
                    Settings.LYRICS_SHOW_ROMANIZE_BUTTON, Settings.LYRICS_SHOW_REFRESH_BUTTON)) {
                panelView.applyToolbarButtonSettings();
            } else if (Settings.LYRICS_SHOW_CURRENT_BUTTON.key.equals(key)) {
                panelView.applyCurrentButtonSetting();
            } else if (Settings.LYRICS_SHOW_FULLSCREEN_BUTTON.key.equals(key)) {
                panelView.applyFullscreenButtonSetting();
            } else if (Settings.LYRICS_FULLSCREEN_LANDSCAPE_COVER.key.equals(key)) {
                panelView.applyLandscapeCoverSetting();
            } else if (isAny(key, Settings.LYRICS_COVER_STYLE, Settings.LYRICS_COVER_STYLE_PARAMS)) {
                panelView.applyCoverStyleSetting();
            } else if (textColorChanged) {
                panelView.applyFullscreenTextColorSetting();
            } else if (isAny(key,
                    Settings.LYRICS_TEXT_SIZE, Settings.LYRICS_FULLSCREEN_TEXT_SIZE,
                    Settings.LYRICS_LINE_SCALE)) {
                panelView.applyTextSize();
                panelView.applyLineScale();
            } else if (formatting || isAny(key,
                    Settings.LYRICS_ALIGNMENT_MODE, Settings.LYRICS_SWAP_TRANS_ROMA,
                    Settings.LYRICS_TAP_TO_SEEK)) {
                // These are read while the line is laid out, so the lines need rebuilding.
                panelView.applyLyricLayoutSettings();
            } else if (Settings.LYRICS_WORD_SYNC.key.equals(key)) {
                panelView.applyWordSyncSetting();
            } else if (Settings.LYRICS_WORD_ANIMATION_MODE.key.equals(key)) {
                panelView.applyWordAnimationSettings();
            } else if (Settings.LYRICS_SCROLL_ANIMATION.key.equals(key)) {
                panelView.applySpringScrollSetting();
            } else if (Settings.LYRICS_GAP_DOTS.key.equals(key)) {
                panelView.applyGapDotsSetting();
            } else if (isAny(key, Settings.LYRICS_FOCUS_SPOTLIGHT, Settings.LYRICS_BLUR_INACTIVE)) {
                panelView.applyFocusSpotlightSetting();
            } else if (Settings.LYRICS_HIDE_INFO.key.equals(key)) {
                panelView.applyHideInfo();
            } else if (Settings.LYRICS_SHOW_SECTION.key.equals(key)) {
                panelView.applyShowSection();
            } else if (Settings.LYRICS_HIDDEN_LINES.key.equals(key)) {
                panelView.applyLineOverlaySettings();
            } else if (isAny(key,
                    Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED,
                    Settings.LYRICS_PANEL_BG_MODE, Settings.LYRICS_PANEL_BG_COLOR,
                    Settings.LYRICS_PANEL_BG_COLOR_SLOT, Settings.LYRICS_PANEL_BG_SEPARATE,
                    Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED, Settings.LYRICS_FULLSCREEN_BG_MODE,
                    Settings.LYRICS_FULLSCREEN_BG_COLOR, Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT)) {
                panelView.applyDynamicBackgroundSettings();
            }
        } catch (Throwable ex) {
            Logger.printException(() -> "Could not apply lyrics setting change", ex);
        }
    }

    private static boolean isAny(String key, Setting<?>... settings) {
        for (Setting<?> setting : settings) {
            if (setting.key.equals(key)) return true;
        }
        return false;
    }

    private static boolean affectsPlayerLiveLyricsDisplay(String key) {
        return isAny(key,
                Settings.LYRICS_PLAYER_LIVE, Settings.LYRICS_PLAYER_LIVE_HIDE_ARTIST,
                Settings.LYRICS_WORD_SYNC, Settings.LYRICS_WORD_ANIMATION_MODE, Settings.LYRICS_GAP_DOTS,
                Settings.LYRICS_OFFSET_MS, Settings.LYRICS_SB_MATCHING, Settings.LYRICS_TRANSLATE_ONLY,
                Settings.LYRICS_ROMANIZE_ONLY, Settings.LYRICS_SWAP_TRANS_ROMA,
                Settings.LYRICS_PRESERVE_BACKGROUND_BRACKETS);
    }

    private static boolean affectsPlayerLiveLyricsDerived(String key) {
        return LyricsDuetColors.isSettingKey(key)
                || isAny(key,
                        Settings.LYRICS_TRANSLATION_PROVIDERS, Settings.LYRICS_TRANSLATION_LANGUAGE,
                        Settings.LYRICS_ROMANIZATION_PROVIDERS, Settings.LYRICS_ROMANIZE_LANGUAGE,
                        Settings.LYRICS_ALLOW_TRANSLITERATION, Settings.LYRICS_LOCAL_DICTIONARIES,
                        Settings.LYRICS_JAPANESE_DICT_ENGINE, Settings.LYRICS_CLDR_READING_STYLE,
                        Settings.LYRICS_RIME_CUSTOM_DICTS, Settings.LYRICS_RIME_BUILTIN_SELECTED,
                        Settings.LYRICS_DEEPL_API_KEY, Settings.LYRICS_AI_BASE_URL,
                        Settings.LYRICS_AI_API_TOKEN, Settings.LYRICS_AI_MODEL,
                        Settings.LYRICS_AI_REASONING_EFFORT, Settings.LYRICS_AI_ENDPOINT_SLOTS,
                        Settings.LYRICS_AI_TRANSLATION_PROMPT, Settings.LYRICS_AI_ROMANIZATION_PROMPT,
                        Settings.LYRICS_AI_EXTRA_BODY, Settings.LYRICS_AI_EXTRA_HEADERS);
    }

    private static void releaseOnlyModesForHiddenButtons(@Nullable LyricsPanelView panelView,
                                                         boolean translateOff,
                                                         boolean romanizeOff) {
        if (panelView != null) {
            panelView.releaseOnlyModesForHiddenButtons(translateOff, romanizeOff);
            return;
        }
        if (translateOff && Settings.LYRICS_TRANSLATE_ONLY.get()) {
            Settings.LYRICS_TRANSLATE_ONLY.save(false);
        }
        if (romanizeOff && Settings.LYRICS_ROMANIZE_ONLY.get()) {
            Settings.LYRICS_ROMANIZE_ONLY.save(false);
        }
    }

    private static void uninstallLyricsPanel() {
        fullscreenPending = false;
        installPending = false;
        LyricsPanelView panelView = panelReference.get();
        if (panelView == null) {
            return;
        }
        panelView.dismissForOtherPanel();
        panelReference.clear();
    }

    private static void updateKeepScreenOn(boolean lyricsPanelOpen) {
        Utils.runOnMainThreadNowOrLater(() -> {
            try {
                LyricsPanelView panelView = panelReference.get();
                if (panelView == null) {
                    return;
                }

                panelView.setKeepScreenOn(
                        Settings.LYRICS_KEEP_SCREEN_ON.get() && lyricsPanelOpen);
            } catch (Exception ex) {
                Logger.printException(() -> "updateKeepScreenOn failure", ex);
            }
        });
    }

    /**
     * Part of the identifier the app gives the lyrics engagement panel, which is
     * "music_watch_lyrics_panel". The other panels, such as "music-comment-panel", lack it.
     */
    private static final String LYRICS_PANEL_IDENTIFIER_PART = "lyrics";

    /**
     * Method is modified during patching to read the identifier through the app's own helper.
     *
     * @return Identifier of the panel, or null when it has none or the patch did not find the helper.
     */
    @Nullable
    @SuppressWarnings("SameReturnValue")
    private static String getPanelIdentifier(Object panel) {
        return null;
    }

    /**
     * Injection point.
     *
     * <p>All engagement panels share one container, and some accounts get them without a
     * heading, so the panel the app itself put in the container is what tells them apart.
     * Its identifier answers that in any language. Without one, the panel is recognized by
     * what was built into it, see {@link #onLyricsPanelDetected()} and
     * {@link #onOtherPanelDetected()}.
     *
     * @param panel Panel put in the engagement panel container, or null when it was given up.
     */
    public static void onEngagementPanelChanged(@Nullable Object panel) {
        try {
            String identifier = panel == null ? null : getPanelIdentifier(panel);
            final boolean panelChanged = panel != currentPanelReference.get();
            if (identifier != null) {
                if (identifier.contains(LYRICS_PANEL_IDENTIFIER_PART)) {
                    markLyricsPanel(panel);
                } else {
                    markOtherPanel(panel);
                }
            }
            currentPanelIdentifier = identifier;
            currentPanelReference = new WeakReference<>(panel);

            final boolean isLyricsPanel = isCurrentPanelLyrics();
            Logger.printDebug(() -> "Engagement panel: "
                    + (panel == null ? "none" : panel.getClass().getName())
                    + (identifier == null ? "" : " identifier: " + identifier)
                    + (isLyricsPanel ? " (lyrics)" : ""));

            if (!isLyricsPanel) {
                installPending = false;
                fullscreenPending = false;
            } else if (panelChanged) {
                requestFullscreen();
            }
            updateKeepScreenOn(isLyricsPanel);

            // Takes the panel out of the container when another panel took it over.
            LyricsPanelView panelView = panelReference.get();
            if (panelView != null) {
                panelView.syncOverlay();
            }

            // Showing a panel again does not always rebuild its content, so there is no
            // component callback to install from when the lyrics panel comes back.
            if (isLyricsPanel) {
                onLyricsPanelDetected();
            }
        } catch (Exception ex) {
            Logger.printException(() -> "Could not track the engagement panel", ex);
        }
    }

    /**
     * Called once when the lyrics panel opens, so that Back from fullscreen returns to the panel
     * and the panel stays as it is when the song changes.
     */
    private static void requestFullscreen() {
        Activity activity = Utils.getActivity();
        fullscreenPending = Settings.LYRICS_OPEN_FULLSCREEN_LANDSCAPE.get()
                && Settings.LYRICS_ENABLED.get()
                && activity != null && isLandscape(activity);
    }

    private static void markLyricsPanel(Object panel) {
        lyricsPanelReference = new WeakReference<>(panel);
        if (otherPanelReference.get() == panel) {
            otherPanelReference.clear();
        }
    }

    private static void markOtherPanel(Object panel) {
        otherPanelReference = new WeakReference<>(panel);
        if (lyricsPanelReference.get() == panel) {
            lyricsPanelReference.clear();
        }
    }

    /**
     * Called by the litho filter when the timed lyrics component is built, and when lyrics
     * are loaded or turned on.
     */
    public static void onLyricsPanelDetected() {
        try {
            detectLyricsPanel();
        } catch (Exception ex) {
            Logger.printException(() -> "onLyricsPanelDetected failure", ex);
            installPending = false;
        }
    }

    /**
     * Called by the litho filter when comments are built. Only needed for a panel without an
     * identifier, so that the timed lyrics updates that keep coming while the comments are
     * open do not claim the comments panel as the lyrics one.
     */
    public static void onOtherPanelDetected() {
        try {
            Object panel = currentPanelReference.get();
            if (panel == null || currentPanelIdentifier != null
                    || panel == otherPanelReference.get()) {
                return;
            }
            markOtherPanel(panel);
            installPending = false;
            fullscreenPending = false;
            Logger.printDebug(() -> "Engagement panel is not the lyrics one: "
                    + panel.getClass().getName());

            updateKeepScreenOn(false);
            LyricsPanelView panelView = panelReference.get();
            if (panelView != null) {
                Utils.runOnMainThreadNowOrLater(panelView::syncOverlay);
            }
        } catch (Exception ex) {
            Logger.printException(() -> "onOtherPanelDetected failure", ex);
        }
    }

    private static void detectLyricsPanel() {
        // Not so with lyrics in a tab, where the build happens behind whichever panel is open.
        Object panel = currentPanelReference.get();
        if (panel != null && panel != lyricsPanelReference.get()
                && !isInTab(panelReference.get())) {
            // The timed lyrics are also updated while another panel is open over the lyrics.
            if (currentPanelIdentifier != null || panel == otherPanelReference.get()) {
                return;
            }
            // With nothing else to go by, whichever panel holds the container during the
            // lyrics build is the lyrics panel.
            markLyricsPanel(panel);
            requestFullscreen();
        }

        updateKeepScreenOn(true);

        if (!Settings.LYRICS_ENABLED.get()) {
            return;
        }

        if (installPending) {
            return;
        }

        installPending = true;
        // With lyrics loaded the panel can cover the next frame, which keeps the built-in
        // lyrics from showing first; otherwise the app is given time to attach its views.
        final long delay = LyricsManager.getInstance().hasLyrics()
                ? 0
                : INSTALL_DELAY_MILLISECONDS;

        scheduleInstall(SystemClock.uptimeMillis() + INSTALL_TIMEOUT_MILLISECONDS, delay);
    }

    /**
     * The panel content is built before the views it goes into are attached, so the first
     * attempt is usually too early. Retrying frame by frame covers the built-in lyrics as
     * soon as there is something to cover them in, instead of leaving them on screen until
     * the panel happens to be built again.
     */
    private static void scheduleInstall(long deadlineUptimeMs, long delay) {
        Utils.runOnMainThreadDelayed(() -> {
            try {
                if (install() || SystemClock.uptimeMillis() >= deadlineUptimeMs) {
                    installPending = false;
                    return;
                }
                scheduleInstall(deadlineUptimeMs, retryDelay(deadlineUptimeMs));
            } catch (Exception ex) {
                installPending = false;
                Logger.printException(() -> "Could not install the lyrics panel", ex);
            }
        }, delay);
    }

    private static long retryDelay(long deadlineUptimeMs) {
        final long left = deadlineUptimeMs - SystemClock.uptimeMillis();
        if (left > 1700) {
            return INSTALL_RETRY_MILLISECONDS;
        }
        if (left > 1000) {
            return 50;
        }
        return 200;
    }

    /**
     * @return Whether the panel is in place, so that no further attempt is needed.
     */
    private static boolean install() {
        if (!Settings.LYRICS_ENABLED.get()) {
            return true;
        }
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return false;
        }

        View root = activity.getWindow().getDecorView();
        ViewGroup panel = findLyricsTabContent(root);
        if (panel == null) {
            panel = findLyricsPanelContent(root);
        }
        if (panel == null) {
            return false;
        }

        LyricsPanelView existing = panelReference.get();
        if (existing != null && existing.isFullscreen()) {
            fullscreenPending = false;
            return true;
        }

        if (existing != null && existing.getParent() instanceof ViewGroup previousParent
                && previousParent != panel) {
            previousParent.removeView(existing);
        }

        for (int i = panel.getChildCount() - 1; i >= 0; i--) {
            View child = panel.getChildAt(i);
            if (child instanceof LyricsPanelView && child != existing) {
                panel.removeViewAt(i);
            }
        }

        if (existing != null && existing.getParent() == panel) {
            // Reopening makes the app restore its own content, so the overlay state is
            // reapplied rather than assumed still correct.
            existing.setKeepScreenOn(Settings.LYRICS_KEEP_SCREEN_ON.get());
            existing.syncOverlay();
            openPendingFullscreen(existing);
            return true;
        }

        LyricsPanelView panelView = new LyricsPanelView(panel.getContext());
        panelView.setKeepScreenOn(Settings.LYRICS_KEEP_SCREEN_ON.get());
        panel.addView(panelView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        panelReference = new WeakReference<>(panelView);
        openPendingFullscreen(panelView);
        return true;
    }

    private static void openPendingFullscreen(LyricsPanelView panelView) {
        LyricsManager manager = LyricsManager.getInstance();
        // Called again when a lookup that is still running has found lyrics.
        if (!fullscreenPending || !manager.isLookupDone()) {
            return;
        }
        fullscreenPending = false;
        // The device can be rotated during the lookup.
        if (manager.hasLyrics() && isLandscape(panelView.getContext())) {
            panelView.openFullscreen();
        }
    }

    /**
     * Called when the lookup is done without lyrics. Lyrics searched by hand, or the ones of the
     * next song, then stay in the panel instead of opening fullscreen on their own.
     */
    public static void onLyricsNotFound() {
        fullscreenPending = false;
    }

    private static boolean isCurrentPanelLyrics() {
        Object current = currentPanelReference.get();
        return current != null && current == lyricsPanelReference.get();
    }

    /**
     * Injection point. Called for every tabbed view of the app.
     */
    public static void onTabSelected(ViewGroup tabbedView) {
        try {
            if (!Settings.LYRICS_ENABLED.get()
                    || tabbedView.getId() != ResourceUtils.getIdentifier(ResourceType.ID, TABBED_VIEW_ID)
                    || !isLyricsTabSelected(tabbedView)) {
                return;
            }
            // Lyrics are in a tab, so an engagement panel tagged before this is not the lyrics one.
            lyricsPanelReference.clear();
            // The page of the previous tab fills the view until the pager starts to scroll,
            // so the first attempt is delayed to not install into that page.
            scheduleTabInstall(INSTALL_DELAY_MILLISECONDS);
        } catch (Exception ex) {
            Logger.printException(() -> "onTabSelected failure", ex);
        }
    }

    /**
     * A track change replaces the page of the lyrics tab while the tab stays selected,
     * and the replacement may not build anything that signals a lyrics panel.
     */
    static void onPanelDetached(LyricsPanelView panelView) {
        Activity activity = Utils.getActivity();
        if (activity != null && Settings.LYRICS_ENABLED.get() && isInTab(panelView)
                && findLyricsTabbedView(activity.getWindow().getDecorView()) != null) {
            scheduleTabInstall(0);
        }
    }

    private static void scheduleTabInstall(long delay) {
        if (!installPending) {
            installPending = true;
            scheduleInstall(SystemClock.uptimeMillis() + INSTALL_TIMEOUT_MILLISECONDS, delay);
        }
    }

    /**
     * Keeping the screen on follows the page being on screen, because the page stays attached
     * with the player sheet collapsed or another tab selected, and neither calls the panel.
     */
    static void updateKeepScreenOnInTab(LyricsPanelView panelView) {
        if (isInTab(panelView) && panelView.getParent() instanceof View content) {
            Rect visible = new Rect();
            panelView.setKeepScreenOn(Settings.LYRICS_KEEP_SCREEN_ON.get()
                    && content.getGlobalVisibleRect(visible)
                    && visible.height() * 2 >= content.getHeight());
        }
    }

    /** Restores the flag a view loses when it is detached during a fullscreen reparent. */
    static void updateKeepScreenOnAfterReparent(LyricsPanelView panelView) {
        if (isInTab(panelView)) {
            updateKeepScreenOnInTab(panelView);
        } else {
            panelView.setKeepScreenOn(Settings.LYRICS_KEEP_SCREEN_ON.get());
        }
    }

    private static boolean isTabContent(View view) {
        return view.getId() == TAB_CONTENT_ID;
    }

    /**
     * Tab pages do not share a container, so a panel in one stays in place when another
     * tab or an engagement panel is shown, and scrolls away along with its page.
     */
    private static boolean isInTab(@Nullable LyricsPanelView panelView) {
        return panelView != null && panelView.getParent() instanceof View content
                && isTabContent(content);
    }

    /**
     * The tab strip is hidden while the player sheet is expanded, so its visibility says nothing.
     */
    private static boolean isLyricsTabSelected(ViewGroup tabbedView) {
        String title = lyricsTitle(tabbedView.getContext());
        return title != null && tabbedView.getChildCount() > 0
                && hasSelectedTitle(tabbedView.getChildAt(0), title);
    }

    private static boolean hasSelectedTitle(View root, String title) {
        return ViewTree.find(root, view -> view instanceof TextView text && text.isSelected()
                && isSameTitle(title, text.getText())) != null;
    }

    /**
     * @return The player tabs, or null when the lyrics tab is not the selected one.
     */
    @Nullable
    private static ViewGroup findLyricsTabbedView(View root) {
        return root.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, TABBED_VIEW_ID))
                instanceof ViewGroup tabbedView && isLyricsTabSelected(tabbedView)
                ? tabbedView : null;
    }

    /**
     * @return The container of the lyrics tab page, or null when the lyrics tab is not selected
     * or its page is not settled yet.
     */
    @Nullable
    private static ViewGroup findLyricsTabContent(View root) {
        ViewGroup tabbedView = findLyricsTabbedView(root);
        return tabbedView == null
                ? null
                : findFullWidthTabContent(tabbedView, tabbedView.getWidth(), new Rect());
    }

    /**
     * Pages next to the selected one can be attached too, so the page must fill the width.
     */
    @Nullable
    private static ViewGroup findFullWidthTabContent(View view, int width, Rect rect) {
        if (view.getVisibility() != View.VISIBLE) {
            return null;
        }
        if (view instanceof ViewGroup group) {
            if (isTabContent(group)) {
                return group.getGlobalVisibleRect(rect) && rect.width() == width ? group : null;
            }
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                ViewGroup found = findFullWidthTabContent(group.getChildAt(i), width, rect);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * @return Whether the lyrics panel or the lyrics tab is the one on screen.
     */
    public static boolean isLyricsPanelOpen() {
        LyricsPanelView panel = panelReference.get();
        return (panel != null && panel.isFullscreen()) || isInTab(panel) || isCurrentPanelLyrics();
    }

    /**
     * Whether lyrics are actually drawn next to the player video. Checks real visibility, unlike
     * {@link #isLyricsPanelOpen()}: tab pages stay attached when another tab is selected, and an
     * engagement panel keeps its references after it is dismissed.
     */
    public static boolean isLyricsVisibleInSplitLayout() {
        LyricsPanelView panel = panelReference.get();
        if (panel != null && isViewVisible(panel)) {
            return true;
        }
        Activity activity = Utils.getActivity();
        if (activity == null) {
            return false;
        }
        View root = activity.getWindow().getDecorView();
        // The app's own lyrics tab, used when there is no third-party lyric to draw.
        final int tabbedViewId = ResourceUtils.getIdentifier(ResourceType.ID, TABBED_VIEW_ID);
        if (tabbedViewId != 0 && root.findViewById(tabbedViewId) instanceof ViewGroup tabbedView
                && isLyricsTabSelected(tabbedView)
                && findVisibleTabContent(tabbedView, new Rect())) {
            return true;
        }
        // The built-in lyrics engagement panel, when the app draws it itself.
        if (isCurrentPanelLyrics()) {
            final int panelContentId = ResourceUtils.getIdentifier(ResourceType.ID, PANEL_CONTENT_ID);
            return panelContentId != 0
                    && findForegroundView(root, panelContentId, new Rect(), View.class) != null;
        }
        return false;
    }

    private static boolean isViewVisible(View view) {
        if (view.getVisibility() != View.VISIBLE) {
            return false;
        }
        Rect rect = new Rect();
        return view.getGlobalVisibleRect(rect) && !rect.isEmpty();
    }

    /**
     * A tab page counts as visible only when part of it is actually on screen, not merely
     * attached: the pager keeps the pages of the neighboring tabs attached as well.
     */
    private static boolean findVisibleTabContent(View view, Rect rect) {
        if (view.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (isTabContent(view)) {
            return view.getGlobalVisibleRect(rect) && !rect.isEmpty();
        }
        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                if (findVisibleTabContent(group.getChildAt(i), rect)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Answered by identity only, which keeps it cheap enough for the frequent overlay checks.
     *
     * @return Whether another engagement panel, such as the comments, holds the container.
     */
    public static boolean isOtherPanelForeground() {
        LyricsPanelView panel = panelReference.get();
        return !(panel != null && panel.isFullscreen())
                && !isInTab(panel)
                && currentPanelReference.get() != null
                && !isCurrentPanelLyrics();
    }

    /**
     * @return The container the lyrics belong in, or null when the panel on screen is
     * not the lyrics one.
     */
    @Nullable
    private static ViewGroup findLyricsPanelContent(View root) {
        if (!isCurrentPanelLyrics()) {
            return null;
        }
        // Heading and content share a panel, so the container comes from the heading's own
        // panel when there is one, rather than from a global lookup.
        TextView title = findForegroundTitle(root);
        if (title != null) {
            ViewGroup content = findPanelContent(title);
            if (content != null) {
                return content;
            }
        }
        return findForegroundPanelContent(root);
    }

    @Nullable
    private static ViewGroup findForegroundPanelContent(View root) {
        final int panelContentId = ResourceUtils.getIdentifier(ResourceType.ID, PANEL_CONTENT_ID);
        if (panelContentId == 0) {
            return null;
        }
        return findForegroundView(root, panelContentId, new Rect(), ViewGroup.class);
    }

    /**
     * Normalizes title text for locale-independent comparison across different cases,
     * accents/diacritics (e.g. Greek tonos Στίχοι vs ΣΤΙΧΟΙ), and dotted/dotless I
     * in Turkish/Azerbaijani.
     */
    public static String normalizeTitle(@Nullable CharSequence text) {
        if (text == null) {
            return "";
        }
        String s = text.toString().trim();
        if (s.isEmpty()) {
            return "";
        }
        // Normalize Turkish/Azerbaijani dotted/dotless I before generic decomposition
        s = s.replace('İ', 'I').replace('ı', 'i');
        String decomposed = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(decomposed.length());
        for (int i = 0; i < decomposed.length(); i++) {
            char c = decomposed.charAt(i);
            int type = Character.getType(c);
            if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK && type != Character.ENCLOSING_MARK) {
                sb.append(Character.toLowerCase(c));
            }
        }
        return sb.toString().trim();
    }

    public static boolean isSameTitle(@Nullable CharSequence a, @Nullable CharSequence b) {
        if (a == null || b == null) {
            return false;
        }
        if (a.equals(b)) {
            return true;
        }
        String normA = normalizeTitle(a);
        String normB = normalizeTitle(b);
        return !normA.isEmpty() && normA.equals(normB);
    }

    /**
     * Walks up from the heading to the panel, then back down to its content container.
     */
    @Nullable
    private static ViewGroup findPanelContent(View title) {
        final int panelContentId = ResourceUtils.getIdentifier(ResourceType.ID, PANEL_CONTENT_ID);
        if (panelContentId == 0) {
            return null;
        }

        View node = title;
        while (node.getParent() instanceof ViewGroup parent) {
            if (parent.findViewById(panelContentId) instanceof ViewGroup content) {
                return content;
            }
            node = parent;
        }
        return null;
    }

    @Nullable
    private static TextView findForegroundTitle(View root) {
        final int titleId = ResourceUtils.getIdentifier(ResourceType.ID, PANEL_TITLE_ID);
        if (titleId == 0) {
            Logger.printException(() -> "App is missing " + PANEL_TITLE_ID);
            return null;
        }
        Rect rect = new Rect();
        return findForegroundView(root, titleId, rect, TextView.class);
    }

    @Nullable
    private static <T extends View> T findForegroundView(View view, int targetId, Rect rect, Class<T> clazz) {
        if (view.getVisibility() != View.VISIBLE) {
            return null;
        }

        T result = null;
        if (view.getId() == targetId && clazz.isInstance(view)
                && view.getGlobalVisibleRect(rect) && !rect.isEmpty()) {
            result = clazz.cast(view);
        }

        if (view instanceof ViewGroup group) {
            for (int i = 0, count = group.getChildCount(); i < count; i++) {
                T found = findForegroundView(group.getChildAt(i), targetId, rect, clazz);
                if (found != null) {
                    result = found;
                }
            }
        }
        return result;
    }

    /**
     * The heading the app gives the lyrics panel, in the language on screen. Read through the
     * resources that drew it rather than {@link ResourceUtils}: the app can be set to a language
     * of its own, and a string then comes back in whichever language its context was configured
     * with, which is not always the one being drawn. Not cached, since a language change would
     * leave a stale answer behind.
     */
    @Nullable
    static String lyricsTitle(Context context) {
        final int id = ResourceUtils.getStringIdentifier(LYRICS_TITLE_RESOURCE);
        if (id == 0) {
            Logger.printException(() -> "App is missing: " + LYRICS_TITLE_RESOURCE);
            return null;
        }
        try {
            return context.getResources().getString(id);
        } catch (Exception ex) {
            Logger.printException(() -> "Could not read " + LYRICS_TITLE_RESOURCE, ex);
            return null;
        }
    }

    /**
     * The server disables the Lyrics tab of the player when it has no lyrics for the track, and the
     * app then disables and dims the tab. The tab is enabled again so it can show third-party lyrics,
     * or the button to search and import them if there are none.
     * The tabs can be updated after the lyrics are loaded, so it is tried more than once.
     */
    public static void enableLyricsTab() {
        try {
            if (enableTabPending) {
                return;
            }
            final long now = SystemClock.uptimeMillis();
            if (now - lastEnableTabUptimeMs < ENABLE_TAB_MIN_INTERVAL_MS) {
                return;
            }
            enableTabPending = true;
            lastEnableTabUptimeMs = now;
            scheduleEnableLyricsTab(0);
        } catch (Exception ex) {
            Logger.printException(() -> "enableLyricsTab failure", ex);
            enableTabPending = false;
        }
    }

    private static void scheduleEnableLyricsTab(final int step) {
        final long delay = step == 0
                ? ENABLE_TAB_DELAYS_MS[0]
                : ENABLE_TAB_DELAYS_MS[step] - ENABLE_TAB_DELAYS_MS[step - 1];
        Utils.runOnMainThreadDelayed(() -> {
            boolean scheduledNext = false;
            try {
                final boolean found = findAndEnableLyricsTab();
                if (found) {
                    PlayerLiveLyricsView.refreshLaunchAvailability();
                } else if (step + 1 < ENABLE_TAB_DELAYS_MS.length) {
                    scheduleEnableLyricsTab(step + 1);
                    scheduledNext = true;
                } else {
                    PlayerLiveLyricsView.refreshLaunchAvailability();
                }
            } catch (Exception ex) {
                Logger.printException(() -> "enableLyricsTab pass failure", ex);
            } finally {
                if (!scheduledNext) {
                    enableTabPending = false;
                }
            }
        }, delay);
    }

    /**
     * Returns whether tapping the player live lyrics strip currently has an actionable target
     * (a player Lyrics tab, a visible action-bar Lyrics button, or the command of the Lyrics
     * button when the button is scrolled off-screen).
     */
    public static boolean canOpenLyricsTab() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                return false;
            }
            if (findAndEnableLyricsTabView(activity) != null
                    || findActionBarLyricsButton(activity) != null
                    || LyricsButtonPatch.canOpenLyricsPanel()) {
                return true;
            }
            if (!Settings.HIDE_ACTION_BAR.get() && !Settings.HIDE_LYRICS_BUTTON.get()) {
                return !isActionBarPopulated(activity);
            }
            return false;
        } catch (Exception ex) {
            Logger.printException(() -> "canOpenLyricsTab failure", ex);
            return false;
        }
    }

    @Nullable
    private static ViewGroup findActionBar(Activity activity) {
        final int actionBarId = ResourceUtils.getIdentifier(ResourceType.ID, "video_action_bar");
        return actionBarId != 0 && activity.findViewById(actionBarId) instanceof ViewGroup actionBar
                ? actionBar
                : null;
    }

    private static boolean isActionBarPopulated(Activity activity) {
        ViewGroup actionBar = findActionBar(activity);
        if (actionBar == null) {
            return false;
        }
        ViewGroup itemsHost = PlayerActionBar.findItemsHost(actionBar);
        return itemsHost != null && itemsHost.getChildCount() > 0;
    }

    public static boolean isLandscape(Context context) {
        return context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    /**
     * Opens the lyrics in fullscreen without opening the lyrics panel, so that closing them
     * returns to what was on screen before.
     */
    public static void openFullscreenLyrics() {
        try {
            LyricsPanelView panel = panelReference.get();
            // There is no view until the lyrics panel was opened once, and another panel that took
            // the container over removes it.
            if (panel == null || !panel.isAttachedToWindow()) {
                Activity activity = Utils.getActivity();
                if (activity == null) return;
                panel = new LyricsPanelView(activity);
                panelReference = new WeakReference<>(panel);
            }
            panel.openFullscreen();
        } catch (Exception ex) {
            Logger.printException(() -> "openFullscreenLyrics failure", ex);
        }
    }

    /**
     * Opens the lyrics view by selecting the player Lyrics tab when present, or clicking the
     * Lyrics button in {@code @id/video_action_bar} on the engagement-panel layout. If the button
     * is scrolled off-screen, its command is resolved instead.
     */
    public static boolean openLyricsTab() {
        try {
            Activity activity = Utils.getActivity();
            if (activity == null) {
                return false;
            }
            View tabView = findAndEnableLyricsTabView(activity);
            if (tabView != null) {
                tabView.performClick();
                return true;
            }
            View actionBarButton = findActionBarLyricsButton(activity);
            if (actionBarButton != null) {
                actionBarButton.performClick();
                return true;
            }
            return LyricsButtonPatch.openLyricsPanel();
        } catch (Exception ex) {
            Logger.printException(() -> "openLyricsTab failure", ex);
            return false;
        }
    }

    @Nullable
    private static View findActionBarLyricsButton(Activity activity) {
        ViewGroup actionBar = findActionBar(activity);
        if (actionBar == null) {
            return null;
        }
        String title = LyricsButtonPatch.getLyricsButtonTitle();
        if (title == null || title.isEmpty()) {
            title = lyricsTitle(activity);
        }
        if (title == null || title.isEmpty()) {
            return null;
        }
        String buttonTitle = title;
        return ViewTree.find(actionBar, view -> isClickableWithTitle(view, buttonTitle));
    }

    private static boolean isClickableWithTitle(View view, String title) {
        if (!view.isClickable() || view.getVisibility() != View.VISIBLE) {
            return false;
        }
        if (isSameTitle(title, view.getContentDescription())
                || view instanceof TextView textView && isSameTitle(title, textView.getText())) {
            return true;
        }
        var nodeInfo = view.createAccessibilityNodeInfo();
        return nodeInfo != null && (isSameTitle(title, nodeInfo.getContentDescription())
                || isSameTitle(title, nodeInfo.getText()));
    }

    /**
     * @return Whether the Lyrics tab was found.
     */
    private static boolean findAndEnableLyricsTab() {
        return findAndEnableLyricsTabView(Utils.getActivity()) != null;
    }

    @Nullable
    private static View findAndEnableLyricsTabView(@Nullable Activity activity) {
        if (activity == null) {
            return null;
        }
        if (!(activity.findViewById(ResourceUtils.getIdentifier(ResourceType.ID, TABBED_VIEW_ID))
                instanceof ViewGroup tabbedView) || tabbedView.getChildCount() == 0) {
            return null;
        }
        String title = lyricsTitle(activity);
        return title != null ? enableTabWithTitle(tabbedView.getChildAt(0), title) : null;
    }

    @Nullable
    private static View enableTabWithTitle(View root, String title) {
        View tab = ViewTree.find(root, view -> isSameTitle(title, view.getContentDescription()));
        if (tab != null && !tab.isEnabled()) {
            Logger.printDebug(() -> "Enabling Lyrics tab");
            tab.setEnabled(true);
            tab.setClickable(true);
            tab.setAlpha(1.0f);
        }
        return tab;
    }
}
