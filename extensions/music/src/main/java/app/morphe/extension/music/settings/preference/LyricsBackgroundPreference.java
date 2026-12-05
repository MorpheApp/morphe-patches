/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.preference.Preference;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.AppearanceScope;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dedicated settings preference for customizing the lyrics panel and fullscreen background
 * independently from Share Card exports, with live preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsBackgroundPreference extends Preference {

    public static final int PICK_BG_PHOTO_REQUEST_CODE = 0xC026;

    private static final AtomicBoolean IMPORT_IN_FLIGHT = new AtomicBoolean(false);
    private static WeakReference<LyricsBackgroundPreference> shownPreference = new WeakReference<>(null);
    private volatile boolean dialogOpen;
    @Nullable
    private volatile Consumer<Bitmap> draftPhotoConsumer;

    private enum StyleOption {
        DEFAULT(BackgroundMode.BLUR_MESH, false),
        BLUR(BackgroundMode.BLUR_MESH, true),
        COVER(BackgroundMode.ALBUM_COVER, true),
        COLOR(BackgroundMode.SOLID_COLOR, true),
        PHOTO(BackgroundMode.CUSTOM_IMAGE, true);

        final BackgroundMode mode;
        final boolean enableDynamicBlur;

        StyleOption(BackgroundMode mode, boolean enableDynamicBlur) {
            this.mode = mode;
            this.enableDynamicBlur = enableDynamicBlur;
        }

        static StyleOption fromSettings() {
            BackgroundMode mode = LyricsBackgroundStyle.savedPanelMode();
            return switch (mode) {
                case ALBUM_COVER -> COVER;
                case SOLID_COLOR -> COLOR;
                case CUSTOM_IMAGE -> PHOTO;
                default -> Settings.LYRICS_DYNAMIC_BACKGROUND.get() ? BLUR : DEFAULT;
            };
        }
    }

    public LyricsBackgroundPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
        initialize();
    }

    public LyricsBackgroundPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initialize();
    }

    public LyricsBackgroundPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        initialize();
    }

    public LyricsBackgroundPreference(Context context) {
        super(context);
        initialize();
    }

    private void initialize() {
        shownPreference = new WeakReference<>(this);
        setTitle(str("morphe_music_lyrics_panel_bg_title"));
        updateSummary();
        setOnPreferenceClickListener(preference -> {
            showBackgroundDialog(getContext());
            return true;
        });
    }

    public void updateSummary() {
        StyleOption active = StyleOption.fromSettings();
        if (active == StyleOption.DEFAULT
                || (active == StyleOption.PHOTO && !LyricsBackgroundStyle.hasSavedPanelPhoto(getContext()))) {
            setSummary(str("morphe_music_lyrics_panel_bg_blur_off"));
            return;
        }
        String scopeLabel = LyricsAppearanceUi.scopeSummaryLabel(Settings.LYRICS_PANEL_BG_SCOPE.get());
        String styleLabel = switch (active) {
            case BLUR -> Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.get()
                    ? str("morphe_music_lyrics_panel_bg_blur_animated")
                    : str("morphe_music_lyrics_panel_bg_blur_static");
            case COVER -> str("morphe_music_lyrics_share_bg_cover");
            case COLOR -> str("morphe_music_lyrics_share_bg_color");
            case PHOTO -> str("morphe_music_lyrics_share_bg_photo");
            default -> str("morphe_music_lyrics_panel_bg_blur_off");
        };
        setSummary(styleLabel + " · " + scopeLabel);
    }

    private void showBackgroundDialog(Context context) {
        if (dialogOpen || context == null
                || (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed()))) {
            return;
        }
        dialogOpen = true;
        Context appContext = context.getApplicationContext();

        final StyleOption[] draftStyle = {StyleOption.fromSettings()};
        final boolean[] draftAnimateBlur = {Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.get()};
        final int[] draftColorSlot = {LyricsBackgroundStyle.savedPanelColorSlot()};
        final int[] draftCustomColor = {LyricsBackgroundStyle.savedPanelColor(
                LyricsBackgroundStyle.albumBackgroundColor())};
        final AppearanceScope[] draftScope = {Settings.LYRICS_PANEL_BG_SCOPE.get()};
        final Bitmap[] draftPickedPhoto = {null};
        final boolean[] draftRemovePhoto = {false};

        int fg = ThemeUtils.getDialogTextColor();
        int mutedFg = LyricsAppearanceUi.withAlpha(fg, 0xA8);
        int dialogBg = ThemeUtils.getDialogBackgroundColor();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        LyricsAppearanceUi.PreviewCard previewCard = LyricsAppearanceUi.createPreviewCard(context, fg);
        container.addView(previewCard.root);

        container.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_panel_bg_style_label"), fg));

        TextView defaultBtn = LyricsAppearanceUi.createModeChip(
                context, str("morphe_music_lyrics_panel_bg_default"));
        LinearLayout.LayoutParams defaultLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        defaultLp.bottomMargin = Dim.dp8;
        container.addView(defaultBtn, defaultLp);

        StyleOption[] gridStyles = {
                StyleOption.BLUR,
                StyleOption.COVER,
                StyleOption.COLOR,
                StyleOption.PHOTO
        };
        String[] gridTitles = {
                str("morphe_music_lyrics_share_bg_blur"),
                str("morphe_music_lyrics_share_bg_cover"),
                str("morphe_music_lyrics_share_bg_color"),
                str("morphe_music_lyrics_share_bg_photo")
        };
        TextView[] gridButtons = new TextView[gridStyles.length];

        LinearLayout modeGrid = new LinearLayout(context);
        modeGrid.setOrientation(LinearLayout.VERTICAL);
        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int colIdx = 0; colIdx < 2; colIdx++) {
                int idx = rowIdx * 2 + colIdx;
                TextView btn = LyricsAppearanceUi.createModeChip(context, gridTitles[idx]);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (colIdx == 0) lp.setMarginEnd(Dim.dp8);
                if (rowIdx == 0) lp.bottomMargin = Dim.dp8;
                gridButtons[idx] = btn;
                row.addView(btn, lp);
            }
            modeGrid.addView(row);
        }
        container.addView(modeGrid);

        TextView defaultPanel = new TextView(context);
        defaultPanel.setText(str("morphe_music_lyrics_panel_bg_default_hint"));
        defaultPanel.setTextColor(mutedFg);
        defaultPanel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        defaultPanel.setPadding(0, Dim.dp10, 0, Dim.dp4);
        container.addView(defaultPanel);

        final Runnable[] refreshRef = new Runnable[1];
        LyricsAppearanceUi.ToggleRow animateRow = LyricsAppearanceUi.createToggleRow(
                context,
                str("morphe_music_lyrics_dynamic_background_animated_title"),
                str("morphe_music_lyrics_dynamic_background_animated_summary"),
                draftAnimateBlur[0],
                fg,
                mutedFg,
                isChecked -> {
                    draftAnimateBlur[0] = isChecked;
                    if (refreshRef[0] != null) {
                        refreshRef[0].run();
                    }
                });
        animateRow.row().setPadding(0, Dim.dp8, 0, Dim.dp4);
        container.addView(animateRow.row());

        TextView coverPanel = new TextView(context);
        coverPanel.setText(str("morphe_music_lyrics_panel_bg_cover_hint"));
        coverPanel.setTextColor(mutedFg);
        coverPanel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        coverPanel.setPadding(0, Dim.dp10, 0, Dim.dp4);
        container.addView(coverPanel);

        LinearLayout colorPanel = new LinearLayout(context);
        colorPanel.setOrientation(LinearLayout.VERTICAL);
        colorPanel.setPadding(0, Dim.dp8, 0, Dim.dp4);
        colorPanel.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_panel_bg_color_label"), fg));
        LinearLayout bgSwatchRow = LyricsAppearanceUi.createHorizontalSwatchRow(context, colorPanel);
        container.addView(colorPanel);

        LinearLayout photoPanel = new LinearLayout(context);
        photoPanel.setOrientation(LinearLayout.VERTICAL);
        photoPanel.setPadding(0, Dim.dp8, 0, Dim.dp4);
        photoPanel.addView(LyricsAppearanceUi.createSectionHeader(
                context, str("morphe_music_lyrics_panel_bg_photo_label"), fg));

        TextView photoStatus = new TextView(context);
        photoStatus.setTextColor(mutedFg);
        photoStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        photoStatus.setPadding(0, 0, 0, Dim.dp8);
        photoPanel.addView(photoStatus);

        LinearLayout photoActions = new LinearLayout(context);
        photoActions.setOrientation(LinearLayout.HORIZONTAL);
        TextView choosePhotoBtn = LyricsAppearanceUi.createActionChip(
                context, str("morphe_music_lyrics_panel_bg_choose_photo"), fg);
        TextView clearPhotoBtn = LyricsAppearanceUi.createActionChip(
                context, str("morphe_settings_remove"), fg);
        LinearLayout.LayoutParams chooseLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clearLp.setMarginStart(Dim.dp8);
        photoActions.addView(choosePhotoBtn, chooseLp);
        photoActions.addView(clearPhotoBtn, clearLp);
        photoPanel.addView(photoActions);
        container.addView(photoPanel);

        // Scope selector: Both vs Panel only vs Fullscreen only
        LyricsAppearanceUi.ScopePicker scopePicker = LyricsAppearanceUi.createScopePicker(
                context,
                str("morphe_music_lyrics_panel_bg_scope_label"),
                draftScope,
                fg,
                () -> {
                    if (refreshRef[0] != null) {
                        refreshRef[0].run();
                    }
                });
        container.addView(scopePicker.panel);

        // Build solid background swatches
        List<LyricsAppearanceUi.SwatchHolder> bgSwatches = new ArrayList<>();
        int presetBgCount = LyricsBackgroundStyle.solidPresetCount();
        int totalBgSwatches = presetBgCount + 1;
        LyricsAppearanceUi.SwatchHolder customBgSwatch = LyricsAppearanceUi.createSwatchCell(
                context, "+", fg, str("morphe_music_lyrics_share_custom_color"));

        Runnable refreshUi = () -> {
            StyleOption current = draftStyle[0];
            LyricsAppearanceUi.styleModeChip(defaultBtn, current == StyleOption.DEFAULT, fg);
            for (int i = 0; i < gridStyles.length; i++) {
                LyricsAppearanceUi.styleModeChip(gridButtons[i], current == gridStyles[i], fg);
            }
            defaultPanel.setVisibility(current == StyleOption.DEFAULT ? View.VISIBLE : View.GONE);
            animateRow.row().setVisibility(current == StyleOption.BLUR ? View.VISIBLE : View.GONE);
            coverPanel.setVisibility(current == StyleOption.COVER ? View.VISIBLE : View.GONE);
            colorPanel.setVisibility(current == StyleOption.COLOR ? View.VISIBLE : View.GONE);
            photoPanel.setVisibility(current == StyleOption.PHOTO ? View.VISIBLE : View.GONE);
            scopePicker.panel.setVisibility(current == StyleOption.DEFAULT ? View.GONE : View.VISIBLE);
            scopePicker.refresh();

            boolean hasSaved = !draftRemovePhoto[0] && LyricsBackgroundStyle.hasSavedPanelPhoto(appContext);
            boolean hasPhoto = draftPickedPhoto[0] != null || hasSaved;
            photoStatus.setText(hasPhoto
                    ? str("morphe_music_lyrics_panel_bg_photo_saved")
                    : str("morphe_music_lyrics_panel_bg_photo_empty"));
            clearPhotoBtn.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);

            for (int i = 0; i < bgSwatches.size(); i++) {
                int color = i == 0
                        ? LyricsBackgroundStyle.albumBackgroundColor()
                        : LyricsBackgroundStyle.solidPresetColor(i);
                LyricsAppearanceUi.styleSwatchHolder(
                        bgSwatches.get(i), color, draftColorSlot[0] == i, fg, dialogBg);
            }
            LyricsAppearanceUi.styleSwatchHolder(customBgSwatch,
                    draftColorSlot[0] == -1 ? draftCustomColor[0] : LyricsAppearanceUi.withAlpha(fg, 0x22),
                    draftColorSlot[0] == -1, fg, dialogBg);

            int resolvedSolid = resolveDraftSolidColor(draftColorSlot[0], draftCustomColor[0]);
            boolean useDynamicBlur = current == StyleOption.BLUR;
            Bitmap previewPhoto = draftPickedPhoto[0] != null
                    ? draftPickedPhoto[0]
                    : (draftRemovePhoto[0] ? null : LyricsBackgroundStyle.getCachedPanelPhoto(appContext));
            Drawable previewBg = useDynamicBlur
                    ? null
                    : LyricsBackgroundStyle.createPanelPreviewDrawable(
                            current.mode, current.enableDynamicBlur, resolvedSolid, previewPhoto);

            int textSlot = Settings.LYRICS_TEXT_COLOR_SLOT.get();
            int inkColor = textSlot == 1
                    ? LyricsBackgroundStyle.autoTextColor()
                    : LyricsBackgroundStyle.resolveTextColor(
                            textSlot, Settings.LYRICS_FULLSCREEN_TEXT_COLOR.get());
            if ((textSlot == 0 || textSlot == 2)
                    && current == StyleOption.COLOR
                    && LyricsBackgroundStyle.isLightColor(resolvedSolid)) {
                inkColor = 0xFF141416;
            }
            String badge = previewBadgeLabel(current, draftAnimateBlur[0], hasPhoto);
            previewCard.update(useDynamicBlur, draftAnimateBlur[0], previewBg, inkColor, badge);
        };
        refreshRef[0] = refreshUi;

        defaultBtn.setOnClickListener(v -> {
            draftStyle[0] = StyleOption.DEFAULT;
            refreshUi.run();
        });
        for (int i = 0; i < gridStyles.length; i++) {
            final StyleOption targetStyle = gridStyles[i];
            gridButtons[i].setOnClickListener(v -> {
                draftStyle[0] = targetStyle;
                refreshUi.run();
            });
        }

        int swatchCellPx = Dim.dp(44);
        for (int i = 0; i < totalBgSwatches; i++) {
            final int slot = i;
            LyricsAppearanceUi.SwatchHolder swatch = LyricsAppearanceUi.createSwatchCell(
                    context, i == 0 ? "A" : null, fg,
                    str("morphe_music_lyrics_share_color_swatch", i + 1));
            bgSwatches.add(swatch);
            swatch.hitBox().setOnClickListener(v -> {
                draftColorSlot[0] = slot;
                refreshUi.run();
            });
            bgSwatchRow.addView(swatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));
        }
        customBgSwatch.hitBox().setOnClickListener(v -> LyricsAppearanceUi.showColorPickerDialog(
                context,
                str("morphe_music_lyrics_share_custom_color"),
                draftCustomColor[0],
                chosenColor -> {
                    draftCustomColor[0] = chosenColor;
                    draftColorSlot[0] = -1;
                    refreshUi.run();
                }));
        bgSwatchRow.addView(customBgSwatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));

        choosePhotoBtn.setOnClickListener(v -> openPhotoPicker());
        clearPhotoBtn.setOnClickListener(v -> {
            recycleDraftPhoto(draftPickedPhoto);
            draftRemovePhoto[0] = true;
            refreshUi.run();
        });

        draftPhotoConsumer = picked -> {
            recycleDraftPhoto(draftPickedPhoto);
            draftPickedPhoto[0] = picked;
            draftRemovePhoto[0] = false;
            draftStyle[0] = StyleOption.PHOTO;
            refreshUi.run();
        };
        final Runnable photoLoadedListener = () -> {
            if (dialogOpen) {
                refreshUi.run();
            }
        };
        LyricsBackgroundStyle.addPanelPhotoLoadedListener(photoLoadedListener);
        refreshUi.run();

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_panel_bg_title"),
                container,
                () -> {
                    StyleOption chosen = draftStyle[0];
                    boolean animateBlur = draftAnimateBlur[0];
                    int colorSlot = draftColorSlot[0];
                    int customColor = draftCustomColor[0];
                    AppearanceScope scope = draftScope[0];

                    final Bitmap pendingCommit = draftPickedPhoto[0];
                    draftPickedPhoto[0] = null;
                    final boolean shouldRemove = draftRemovePhoto[0];
                    if (pendingCommit != null) {
                        Utils.runOnBackgroundThread(() -> {
                            boolean saved = LyricsBackgroundStyle.savePanelPhotoBitmap(appContext, pendingCommit);
                            Utils.runOnMainThread(() -> {
                                if (saved) {
                                    commitPanelSettings(chosen, animateBlur, colorSlot, customColor, scope);
                                    Utils.showToastShort(str("morphe_music_lyrics_panel_bg_photo_applied"));
                                } else {
                                    Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed"));
                                    if (chosen != StyleOption.PHOTO
                                            || LyricsBackgroundStyle.hasSavedPanelPhoto(appContext)) {
                                        commitPanelSettings(chosen, animateBlur, colorSlot, customColor, scope);
                                    }
                                }
                                LyricsBackgroundStyle.notifyStyleChanged();
                                updateSummary();
                            });
                        });
                    } else {
                        if (shouldRemove) {
                            LyricsBackgroundStyle.clearPanelPhoto(appContext);
                        }
                        commitPanelSettings(chosen, animateBlur, colorSlot, customColor, scope);
                        LyricsBackgroundStyle.notifyStyleChanged();
                        updateSummary();
                    }
                },
                () -> {
                    recycleDraftPhoto(draftPickedPhoto);
                    draftRemovePhoto[0] = false;
                    LyricsBackgroundStyle.resetPanelBackground(appContext);
                    updateSummary();
                },
                () -> {
                    dialogOpen = false;
                    draftPhotoConsumer = null;
                    LyricsBackgroundStyle.removePanelPhotoLoadedListener(photoLoadedListener);
                    recycleDraftPhoto(draftPickedPhoto);
                },
                "Could not show lyrics background dialog"
        );
    }

    private static void commitPanelSettings(
            StyleOption chosen,
            boolean animateBlur,
            int colorSlot,
            int customColor,
            AppearanceScope scope) {
        LyricsBackgroundStyle.savePanelMode(chosen.mode);
        Settings.LYRICS_DYNAMIC_BACKGROUND.save(chosen.enableDynamicBlur);
        Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED.save(animateBlur);
        LyricsBackgroundStyle.savePanelColorSlot(colorSlot);
        LyricsBackgroundStyle.savePanelColor(customColor);
        Settings.LYRICS_PANEL_BG_SCOPE.save(scope);
    }

    private static void recycleDraftPhoto(Bitmap[] holder) {
        Bitmap old = holder[0];
        holder[0] = null;
        if (old != null && !old.isRecycled()) {
            old.recycle();
        }
    }

    private static int resolveDraftSolidColor(int slot, int customColor) {
        if (slot == 0) {
            return LyricsBackgroundStyle.albumBackgroundColor();
        }
        if (slot < 0) {
            return customColor;
        }
        return LyricsBackgroundStyle.solidPresetColor(slot);
    }

    private static String previewBadgeLabel(StyleOption style, boolean animated, boolean hasPhoto) {
        return switch (style) {
            case DEFAULT -> str("morphe_music_lyrics_panel_bg_blur_off");
            case BLUR -> animated
                    ? str("morphe_music_lyrics_panel_bg_blur_animated")
                    : str("morphe_music_lyrics_panel_bg_blur_static");
            case COVER -> str("morphe_music_lyrics_share_bg_cover");
            case COLOR -> str("morphe_music_lyrics_share_bg_color");
            case PHOTO -> hasPhoto
                    ? str("morphe_music_lyrics_share_bg_photo")
                    : str("morphe_music_lyrics_panel_bg_blur_off");
        };
    }

    private void openPhotoPicker() {
        AbstractPreferenceFragment fragment = AbstractPreferenceFragment.instance.get();
        if (fragment == null) {
            Logger.printException(() -> "No settings fragment available to open background photo picker");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            fragment.startActivityForResult(intent, PICK_BG_PHOTO_REQUEST_CODE);
        } catch (ActivityNotFoundException ex) {
            Logger.printException(() -> "No document picker found for background image", ex);
        }
    }

    /** Handles the result of {@link Intent#ACTION_OPEN_DOCUMENT} from {@link MusicPreferenceFragment}. */
    public static void handleActivityResult(@Nullable Context context, int resultCode, @Nullable Intent data) {
        try {
            if (context == null || resultCode != Activity.RESULT_OK || data == null || data.getData() == null) {
                return;
            }
            if (!IMPORT_IN_FLIGHT.compareAndSet(false, true)) {
                return;
            }
            Uri uri = data.getData();
            Context appContext = context.getApplicationContext();
            Utils.runOnBackgroundThread(() -> {
                try {
                    Bitmap decoded = LyricsBackgroundStyle.decodeSampledImage(appContext, uri);
                    if (decoded == null) {
                        Utils.runOnMainThread(() ->
                                Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed")));
                        return;
                    }
                    LyricsBackgroundPreference openPref = shownPreference.get();
                    if (openPref != null && openPref.dialogOpen && openPref.draftPhotoConsumer != null) {
                        Utils.runOnMainThread(() -> {
                            LyricsBackgroundPreference targetPref = shownPreference.get();
                            if (targetPref != null && targetPref.dialogOpen && targetPref.draftPhotoConsumer != null) {
                                targetPref.draftPhotoConsumer.accept(decoded);
                                return;
                            }
                            if (!decoded.isRecycled()) {
                                decoded.recycle();
                            }
                        });
                        return;
                    }
                    // If the dialog was recreated while picking, commit directly so the selection is not lost.
                    boolean saved = LyricsBackgroundStyle.savePanelPhotoBitmap(appContext, decoded);
                    if (saved) {
                        Settings.LYRICS_PANEL_BG_MODE.save(Settings.SHARE_BG_PHOTO);
                        Settings.LYRICS_DYNAMIC_BACKGROUND.save(true);
                    }
                    Utils.runOnMainThread(() -> {
                        if (!saved) {
                            Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed"));
                            return;
                        }
                        LyricsBackgroundStyle.notifyStyleChanged();
                        LyricsBackgroundPreference targetPref = shownPreference.get();
                        if (targetPref != null) {
                            targetPref.updateSummary();
                        }
                        Utils.showToastShort(str("morphe_music_lyrics_panel_bg_photo_applied"));
                    });
                } catch (Exception ex) {
                    Logger.printException(() -> "LyricsBackgroundPreference photo import failure", ex);
                    Utils.runOnMainThread(() -> Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed")));
                } finally {
                    IMPORT_IN_FLIGHT.set(false);
                }
            });
        } catch (Exception ex) {
            IMPORT_IN_FLIGHT.set(false);
            Logger.printException(() -> "LyricsBackgroundPreference.handleActivityResult failure", ex);
        }
    }
}
