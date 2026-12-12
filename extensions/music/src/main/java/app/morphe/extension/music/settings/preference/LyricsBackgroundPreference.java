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
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment;
import app.morphe.extension.shared.theme.ThemeUtils;
import app.morphe.extension.shared.ui.Dim;

/**
 * Dedicated settings preference for customizing the lyrics panel and fullscreen background
 * (shared or per-surface) independently of Share Card exports, with live preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsBackgroundPreference extends Preference {

    public static final int PICK_BG_PHOTO_REQUEST_CODE = 0xC026;

    private static final AtomicBoolean IMPORT_IN_FLIGHT = new AtomicBoolean(false);
    private static WeakReference<LyricsBackgroundPreference> shownPreference = new WeakReference<>(null);
    private static volatile boolean pendingPickFullscreen;
    private boolean dialogOpen;
    @Nullable
    private Consumer<Bitmap> draftPhotoConsumer;

    private enum StyleOption {
        DEFAULT(BackgroundMode.BLUR_MESH, false),
        DYNAMIC(BackgroundMode.BLUR_MESH, true),
        COVER(BackgroundMode.ALBUM_COVER, true),
        COLOR(BackgroundMode.SOLID_COLOR, true),
        PHOTO(BackgroundMode.CUSTOM_IMAGE, true),
        ANIMATED_ARTWORK(BackgroundMode.ANIMATED_ARTWORK, true);

        final BackgroundMode mode;
        final boolean enableDynamicBlur;

        StyleOption(BackgroundMode mode, boolean enableDynamicBlur) {
            this.mode = mode;
            this.enableDynamicBlur = enableDynamicBlur;
        }

        static StyleOption fromSurface(boolean fullscreen) {
            BackgroundMode mode = LyricsBackgroundStyle.savedSurfaceMode(fullscreen);
            return switch (mode) {
                case ALBUM_COVER -> COVER;
                case SOLID_COLOR -> COLOR;
                case CUSTOM_IMAGE -> PHOTO;
                case ANIMATED_ARTWORK -> ANIMATED_ARTWORK;
                default -> LyricsBackgroundStyle.isDynamicBlurEnabled(fullscreen) ? DYNAMIC : DEFAULT;
            };
        }
    }

    private static final class SurfaceDraft {
        StyleOption style;
        boolean animateBlur;
        int colorSlot;
        int customColor;
        @Nullable
        Bitmap pickedPhoto;
        boolean removePhoto;
        boolean copyPanelPhotoOnSave;

        SurfaceDraft(boolean fullscreen) {
            this.style = StyleOption.fromSurface(fullscreen);
            this.animateBlur = LyricsBackgroundStyle.isDynamicBlurAnimated(fullscreen);
            this.colorSlot = LyricsBackgroundStyle.savedSurfaceColorSlot(fullscreen);
            this.customColor = LyricsBackgroundStyle.savedSurfaceColor(
                    fullscreen, LyricsBackgroundStyle.albumBackgroundColor());
        }

        void copyScalarsFrom(SurfaceDraft source) {
            this.style = source.style;
            this.animateBlur = source.animateBlur;
            this.colorSlot = source.colorSlot;
            this.customColor = source.customColor;
        }

        void recyclePickedPhoto() {
            Bitmap old = pickedPhoto;
            pickedPhoto = null;
            if (old != null && !old.isRecycled()) {
                old.recycle();
            }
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
        Context context = getContext();
        if (!Settings.LYRICS_PANEL_BG_SEPARATE.get()) {
            String label = surfaceSummaryLabel(context, false);
            if (isEffectiveDefault(context, false)) {
                setSummary(label);
            } else {
                setSummary(label + " · " + str("morphe_music_lyrics_panel_bg_scope_both"));
            }
            return;
        }
        setSummary(LyricsAppearanceUi.formatPairSummary(
                surfaceSummaryLabel(context, false),
                surfaceSummaryLabel(context, true)));
    }

    private static boolean isEffectiveDefault(@Nullable Context context, boolean fullscreen) {
        StyleOption active = StyleOption.fromSurface(fullscreen);
        return active == StyleOption.DEFAULT
                || (active == StyleOption.PHOTO
                        && !LyricsBackgroundStyle.hasSavedSurfacePhoto(context, fullscreen));
    }

    private static String surfaceSummaryLabel(@Nullable Context context, boolean fullscreen) {
        if (isEffectiveDefault(context, fullscreen)) {
            return str("morphe_music_lyrics_panel_bg_off");
        }
        return switch (StyleOption.fromSurface(fullscreen)) {
            case DYNAMIC -> LyricsBackgroundStyle.isDynamicBlurAnimated(fullscreen)
                    ? str("morphe_music_lyrics_panel_bg_dynamic_animated")
                    : str("morphe_music_lyrics_panel_bg_dynamic_static");
            case COVER -> str("morphe_music_lyrics_share_bg_cover");
            case COLOR -> str("morphe_music_lyrics_share_bg_color");
            case PHOTO -> str("morphe_music_lyrics_share_bg_photo");
            case ANIMATED_ARTWORK -> str("morphe_music_lyrics_panel_bg_animated_artwork");
            default -> str("morphe_music_lyrics_panel_bg_off");
        };
    }

    private void showBackgroundDialog(Context context) {
        if (dialogOpen || context == null
                || (context instanceof Activity activity
                && (activity.isFinishing() || activity.isDestroyed()))) {
            return;
        }
        dialogOpen = true;
        Context appContext = context.getApplicationContext();

        final boolean initialSeparate = Settings.LYRICS_PANEL_BG_SEPARATE.get();
        final boolean[] draftSeparate = {initialSeparate};
        final boolean[] draftTabFullscreen = {false};
        final boolean[] seededFullscreen = {initialSeparate};

        final SurfaceDraft panelDraft = new SurfaceDraft(false);
        final SurfaceDraft fullscreenDraft = new SurfaceDraft(true);

        int fg = ThemeUtils.getDialogTextColor();
        int mutedFg = LyricsAppearanceUi.withAlpha(fg, 0xA8);
        int dialogBg = ThemeUtils.getDialogBackgroundColor();

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        final Runnable[] refreshRef = new Runnable[1];
        LyricsAppearanceUi.SurfaceTabs surfaceTabs = LyricsAppearanceUi.createSurfaceTabs(
                context,
                str("morphe_music_lyrics_bg_separate_summary"),
                draftSeparate,
                draftTabFullscreen,
                fg,
                mutedFg,
                checked -> {
                    if (checked && !seededFullscreen[0]) {
                        seededFullscreen[0] = true;
                        if (!LyricsBackgroundStyle.hasSavedFullscreenBackground(appContext)) {
                            fullscreenDraft.copyScalarsFrom(panelDraft);
                            fullscreenDraft.removePhoto = panelDraft.removePhoto;
                            fullscreenDraft.copyPanelPhotoOnSave = !panelDraft.removePhoto
                                    && (panelDraft.pickedPhoto != null
                                            || LyricsBackgroundStyle.hasSavedSurfacePhoto(appContext, false, false));
                        }
                    }
                },
                () -> {
                    if (refreshRef[0] != null) {
                        refreshRef[0].run();
                    }
                });
        container.addView(surfaceTabs.root);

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
                StyleOption.DYNAMIC,
                StyleOption.COVER,
                StyleOption.COLOR,
                StyleOption.PHOTO,
                StyleOption.ANIMATED_ARTWORK
        };
        String[] gridTitles = {
                str("morphe_music_lyrics_panel_bg_dynamic"),
                str("morphe_music_lyrics_share_bg_cover"),
                str("morphe_music_lyrics_share_bg_color"),
                str("morphe_music_lyrics_share_bg_photo"),
                str("morphe_music_lyrics_panel_bg_animated_artwork")
        };
        TextView[] gridButtons = new TextView[gridStyles.length];

        final int gridColumns = 3;
        final int gridRows = (gridStyles.length + gridColumns - 1) / gridColumns;
        LinearLayout modeGrid = new LinearLayout(context);
        modeGrid.setOrientation(LinearLayout.VERTICAL);
        for (int rowIdx = 0; rowIdx < gridRows; rowIdx++) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int colIdx = 0; colIdx < gridColumns; colIdx++) {
                int idx = rowIdx * gridColumns + colIdx;
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                if (colIdx > 0) lp.setMarginStart(Dim.dp8);
                if (rowIdx < gridRows - 1) lp.bottomMargin = Dim.dp8;
                if (idx >= gridStyles.length) {
                    // Keeps the chips of the last row as wide as the others.
                    row.addView(new View(context), lp);
                    continue;
                }
                TextView btn = LyricsAppearanceUi.createModeChip(context, gridTitles[idx]);
                gridButtons[idx] = btn;
                row.addView(btn, lp);
            }
            modeGrid.addView(row);
        }
        container.addView(modeGrid);

        TextView defaultPanel = createHintText(
                context, str("morphe_music_lyrics_panel_bg_default_hint"), mutedFg);
        container.addView(defaultPanel);

        final boolean[] syncingToggle = {false};
        LyricsAppearanceUi.ToggleRow animateRow = LyricsAppearanceUi.createToggleRow(
                context,
                str("morphe_music_lyrics_dynamic_background_animated_title"),
                str("morphe_music_lyrics_dynamic_background_animated_summary"),
                panelDraft.animateBlur,
                fg,
                mutedFg,
                isChecked -> {
                    if (syncingToggle[0]) {
                        return;
                    }
                    SurfaceDraft activeDraft = surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft;
                    activeDraft.animateBlur = isChecked;
                    if (refreshRef[0] != null) {
                        refreshRef[0].run();
                    }
                });
        animateRow.row().setPadding(0, Dim.dp8, 0, Dim.dp4);
        container.addView(animateRow.row());

        TextView coverPanel = createHintText(
                context, str("morphe_music_lyrics_panel_bg_cover_hint"), mutedFg);
        container.addView(coverPanel);

        TextView animatedArtworkPanel = createHintText(
                context, str("morphe_music_lyrics_panel_bg_animated_artwork_hint"), mutedFg);
        container.addView(animatedArtworkPanel);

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

        List<LyricsAppearanceUi.SwatchHolder> bgSwatches = new ArrayList<>();
        int presetBgCount = LyricsBackgroundStyle.solidPresetCount();
        int totalBgSwatches = presetBgCount + 1;
        LyricsAppearanceUi.SwatchHolder customBgSwatch = LyricsAppearanceUi.createSwatchCell(
                context, "+", fg, str("morphe_music_lyrics_share_custom_color"));

        Runnable refreshUi = () -> {
            boolean editingFullscreen = surfaceTabs.isEditingFullscreen();
            SurfaceDraft activeDraft = editingFullscreen ? fullscreenDraft : panelDraft;
            StyleOption current = activeDraft.style;

            LyricsAppearanceUi.styleModeChip(defaultBtn, current == StyleOption.DEFAULT, fg);
            for (int i = 0; i < gridStyles.length; i++) {
                LyricsAppearanceUi.styleModeChip(gridButtons[i], current == gridStyles[i], fg);
            }
            defaultPanel.setVisibility(current == StyleOption.DEFAULT ? View.VISIBLE : View.GONE);
            animateRow.row().setVisibility(current == StyleOption.DYNAMIC ? View.VISIBLE : View.GONE);
            if (animateRow.toggle().isChecked() != activeDraft.animateBlur) {
                syncingToggle[0] = true;
                animateRow.toggle().setChecked(activeDraft.animateBlur);
                syncingToggle[0] = false;
            }
            coverPanel.setVisibility(current == StyleOption.COVER ? View.VISIBLE : View.GONE);
            colorPanel.setVisibility(current == StyleOption.COLOR ? View.VISIBLE : View.GONE);
            photoPanel.setVisibility(current == StyleOption.PHOTO ? View.VISIBLE : View.GONE);
            animatedArtworkPanel.setVisibility(
                    current == StyleOption.ANIMATED_ARTWORK ? View.VISIBLE : View.GONE);

            Bitmap previewPhoto = resolveDraftPhoto(appContext, panelDraft, fullscreenDraft, editingFullscreen);
            boolean hasPhoto = previewPhoto != null && !previewPhoto.isRecycled();
            if (!hasPhoto && !activeDraft.removePhoto) {
                hasPhoto = editingFullscreen
                        ? (activeDraft.copyPanelPhotoOnSave
                                && LyricsBackgroundStyle.hasSavedSurfacePhoto(appContext, false, false))
                                || LyricsBackgroundStyle.hasSavedSurfacePhoto(appContext, true, false)
                        : LyricsBackgroundStyle.hasSavedSurfacePhoto(appContext, false, false);
            }
            photoStatus.setText(hasPhoto
                    ? str("morphe_music_lyrics_panel_bg_photo_saved")
                    : str("morphe_music_lyrics_panel_bg_photo_empty"));
            clearPhotoBtn.setVisibility(hasPhoto ? View.VISIBLE : View.GONE);

            for (int i = 0; i < bgSwatches.size(); i++) {
                int color = i == 0
                        ? LyricsBackgroundStyle.albumBackgroundColor()
                        : LyricsBackgroundStyle.solidPresetColor(i);
                LyricsAppearanceUi.styleSwatchHolder(
                        bgSwatches.get(i), color, activeDraft.colorSlot == i, fg, dialogBg);
            }
            LyricsAppearanceUi.styleSwatchHolder(customBgSwatch,
                    activeDraft.colorSlot == -1 ? activeDraft.customColor : LyricsAppearanceUi.withAlpha(fg, 0x22),
                    activeDraft.colorSlot == -1, fg, dialogBg);

            int resolvedSolid = resolveDraftSolidColor(activeDraft.colorSlot, activeDraft.customColor);
            boolean useDynamicBlur = current == StyleOption.DYNAMIC
                    || current == StyleOption.ANIMATED_ARTWORK
                    || (current == StyleOption.COVER && LyricsBackgroundStyle.isArtworkUnavailable());
            Drawable previewBg = useDynamicBlur
                    ? null
                    : LyricsBackgroundStyle.createPanelPreviewDrawable(
                            current.mode, current.enableDynamicBlur, resolvedSolid, previewPhoto);

            int inkColor = LyricsBackgroundStyle.resolveTextColor(
                    LyricsBackgroundStyle.savedTextColorSlot(editingFullscreen),
                    LyricsBackgroundStyle.savedCustomTextColor(editingFullscreen),
                    current == StyleOption.COLOR && LyricsBackgroundStyle.isLightColor(resolvedSolid));
            String badge = previewBadgeLabel(current, activeDraft.animateBlur, hasPhoto)
                    + " · " + LyricsAppearanceUi.activeSurfaceBadgeSuffix(draftSeparate[0], editingFullscreen);
            previewCard.update(useDynamicBlur, activeDraft.animateBlur, previewBg, inkColor, badge);
        };
        refreshRef[0] = refreshUi;

        defaultBtn.setOnClickListener(v -> {
            (surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft).style = StyleOption.DEFAULT;
            refreshUi.run();
        });
        for (int i = 0; i < gridStyles.length; i++) {
            final StyleOption targetStyle = gridStyles[i];
            gridButtons[i].setOnClickListener(v -> {
                (surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft).style = targetStyle;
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
                (surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft).colorSlot = slot;
                refreshUi.run();
            });
            bgSwatchRow.addView(swatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));
        }
        customBgSwatch.hitBox().setOnClickListener(v -> {
            SurfaceDraft targetDraft = surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft;
            LyricsAppearanceUi.showColorPickerDialog(
                    context,
                    str("morphe_music_lyrics_share_custom_color"),
                    targetDraft.customColor,
                    chosenColor -> {
                        targetDraft.customColor = chosenColor;
                        targetDraft.colorSlot = -1;
                        refreshUi.run();
                    });
        });
        bgSwatchRow.addView(customBgSwatch.hitBox(), new LinearLayout.LayoutParams(swatchCellPx, swatchCellPx));

        choosePhotoBtn.setOnClickListener(v -> {
            pendingPickFullscreen = surfaceTabs.isEditingFullscreen();
            openPhotoPicker();
        });
        clearPhotoBtn.setOnClickListener(v -> {
            SurfaceDraft targetDraft = surfaceTabs.isEditingFullscreen() ? fullscreenDraft : panelDraft;
            targetDraft.recyclePickedPhoto();
            targetDraft.removePhoto = true;
            targetDraft.copyPanelPhotoOnSave = false;
            refreshUi.run();
        });

        draftPhotoConsumer = picked -> {
            SurfaceDraft targetDraft = pendingPickFullscreen ? fullscreenDraft : panelDraft;
            targetDraft.recyclePickedPhoto();
            targetDraft.pickedPhoto = picked;
            targetDraft.removePhoto = false;
            targetDraft.copyPanelPhotoOnSave = false;
            targetDraft.style = StyleOption.PHOTO;
            refreshUi.run();
        };
        final Runnable photoLoadedListener = () -> {
            if (dialogOpen) {
                refreshUi.run();
            }
        };
        LyricsBackgroundStyle.addPhotoLoadedListener(photoLoadedListener);
        refreshUi.run();

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_panel_bg_title"),
                container,
                () -> commitAllDrafts(appContext, draftSeparate[0], panelDraft, fullscreenDraft),
                () -> {
                    panelDraft.recyclePickedPhoto();
                    fullscreenDraft.recyclePickedPhoto();
                    LyricsBackgroundStyle.resetPanelBackground(appContext);
                    updateSummary();
                },
                () -> {
                    dialogOpen = false;
                    draftPhotoConsumer = null;
                    LyricsBackgroundStyle.removePhotoLoadedListener(photoLoadedListener);
                    panelDraft.recyclePickedPhoto();
                    fullscreenDraft.recyclePickedPhoto();
                },
                "Could not show lyrics background dialog"
        );
    }

    private static TextView createHintText(Context context, String text, int mutedFg) {
        TextView hint = new TextView(context);
        hint.setText(text);
        hint.setTextColor(mutedFg);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        hint.setPadding(0, Dim.dp10, 0, Dim.dp4);
        return hint;
    }

    @Nullable
    private static Bitmap resolveDraftPhoto(
            Context appContext,
            SurfaceDraft panelDraft,
            SurfaceDraft fullscreenDraft,
            boolean editingFullscreen) {
        if (!editingFullscreen) {
            if (panelDraft.pickedPhoto != null && !panelDraft.pickedPhoto.isRecycled()) {
                return panelDraft.pickedPhoto;
            }
            return panelDraft.removePhoto
                    ? null : LyricsBackgroundStyle.getCachedSurfacePhoto(appContext, false, false);
        }
        if (fullscreenDraft.pickedPhoto != null && !fullscreenDraft.pickedPhoto.isRecycled()) {
            return fullscreenDraft.pickedPhoto;
        }
        if (fullscreenDraft.removePhoto) {
            return null;
        }
        if (fullscreenDraft.copyPanelPhotoOnSave) {
            if (panelDraft.pickedPhoto != null && !panelDraft.pickedPhoto.isRecycled()) {
                return panelDraft.pickedPhoto;
            }
            return panelDraft.removePhoto
                    ? null : LyricsBackgroundStyle.getCachedSurfacePhoto(appContext, false, false);
        }
        return LyricsBackgroundStyle.getCachedSurfacePhoto(appContext, true, false);
    }

    private void commitAllDrafts(
            Context appContext,
            boolean separate,
            SurfaceDraft panelDraft,
            SurfaceDraft fullscreenDraft) {
        Bitmap panelPending = panelDraft.pickedPhoto;
        panelDraft.pickedPhoto = null;
        Bitmap fullscreenPending = separate ? fullscreenDraft.pickedPhoto : null;
        fullscreenDraft.pickedPhoto = null;

        boolean needBackgroundWork = panelPending != null
                || fullscreenPending != null
                || (separate && fullscreenDraft.copyPanelPhotoOnSave && !fullscreenDraft.removePhoto);

        if (!needBackgroundWork) {
            if (panelDraft.removePhoto) {
                LyricsBackgroundStyle.clearSurfacePhoto(appContext, false);
            }
            if (separate && fullscreenDraft.removePhoto) {
                LyricsBackgroundStyle.clearSurfacePhoto(appContext, true);
            }
            persistScalarDrafts(separate, panelDraft, fullscreenDraft);
            LyricsBackgroundStyle.notifyStyleChanged();
            updateSummary();
            return;
        }

        final boolean panelRemove = panelDraft.removePhoto;
        final boolean fullscreenRemove = separate && fullscreenDraft.removePhoto;
        final boolean copyToFullscreen = separate && fullscreenDraft.copyPanelPhotoOnSave && !fullscreenRemove;

        Utils.runOnBackgroundThread(() -> {
            boolean panelSaved = true;
            boolean fullscreenSaved = true;
            boolean copySucceeded = true;
            if (panelPending != null) {
                panelSaved = LyricsBackgroundStyle.saveSurfacePhotoBitmap(appContext, false, panelPending);
            } else if (panelRemove) {
                LyricsBackgroundStyle.clearSurfacePhoto(appContext, false);
            }

            if (separate) {
                if (fullscreenPending != null) {
                    fullscreenSaved = LyricsBackgroundStyle.saveSurfacePhotoBitmap(
                            appContext, true, fullscreenPending);
                } else if (fullscreenRemove) {
                    LyricsBackgroundStyle.clearSurfacePhoto(appContext, true);
                } else if (copyToFullscreen) {
                    copySucceeded = LyricsBackgroundStyle.copyPanelPhotoToFullscreen(appContext);
                }
            }

            final boolean anySavedPhoto = (panelPending != null && panelSaved)
                    || (fullscreenPending != null && fullscreenSaved)
                    || (copyToFullscreen && copySucceeded);
            final boolean anyFailedPhoto = (panelPending != null && !panelSaved)
                    || (fullscreenPending != null && !fullscreenSaved)
                    || (copyToFullscreen && !copySucceeded);

            Utils.runOnMainThread(() -> {
                persistScalarDrafts(separate, panelDraft, fullscreenDraft);
                LyricsBackgroundStyle.notifyStyleChanged();
                updateSummary();
                if (anyFailedPhoto) {
                    Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed"));
                } else {
                    Utils.showToastShort(str("morphe_music_lyrics_panel_bg_photo_applied"));
                }
            });
        });
    }

    private static void persistScalarDrafts(
            boolean separate, SurfaceDraft panelDraft, SurfaceDraft fullscreenDraft) {
        Settings.LYRICS_PANEL_BG_SEPARATE.save(separate);
        commitSurfaceScalars(false, panelDraft);
        if (separate) {
            commitSurfaceScalars(true, fullscreenDraft);
        }
    }

    private static void commitSurfaceScalars(boolean fullscreen, SurfaceDraft draft) {
        LyricsBackgroundStyle.saveSurfaceMode(fullscreen, draft.style.mode);
        LyricsBackgroundStyle.saveDynamicBlurEnabled(fullscreen, draft.style.enableDynamicBlur);
        LyricsBackgroundStyle.saveDynamicBlurAnimated(fullscreen, draft.animateBlur);
        LyricsBackgroundStyle.saveSurfaceColorSlot(fullscreen, draft.colorSlot);
        LyricsBackgroundStyle.saveSurfaceColor(fullscreen, draft.customColor);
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
            case DEFAULT -> str("morphe_music_lyrics_panel_bg_off");
            case DYNAMIC -> animated
                    ? str("morphe_music_lyrics_panel_bg_dynamic_animated")
                    : str("morphe_music_lyrics_panel_bg_dynamic_static");
            case COVER -> str("morphe_music_lyrics_share_bg_cover");
            case COLOR -> str("morphe_music_lyrics_share_bg_color");
            case PHOTO -> hasPhoto
                    ? str("morphe_music_lyrics_share_bg_photo")
                    : str("morphe_music_lyrics_panel_bg_off");
            case ANIMATED_ARTWORK -> str("morphe_music_lyrics_panel_bg_animated_artwork");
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

    private static void saveImportedPhoto(Context appContext, boolean fullscreen, Bitmap decoded) {
        boolean saved = LyricsBackgroundStyle.saveSurfacePhotoBitmap(appContext, fullscreen, decoded);
        Utils.runOnMainThread(() -> {
            if (!saved) {
                Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed"));
                return;
            }
            if (fullscreen) {
                Settings.LYRICS_PANEL_BG_SEPARATE.save(true);
            }
            LyricsBackgroundStyle.saveSurfaceMode(fullscreen, BackgroundMode.CUSTOM_IMAGE);
            LyricsBackgroundStyle.saveDynamicBlurEnabled(fullscreen, true);
            LyricsBackgroundStyle.notifyStyleChanged();
            LyricsBackgroundPreference pref = shownPreference.get();
            if (pref != null) {
                pref.updateSummary();
            }
            Utils.showToastShort(str("morphe_music_lyrics_panel_bg_photo_applied"));
        });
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
            boolean targetFullscreen = pendingPickFullscreen;
            Utils.runOnBackgroundThread(() -> {
                Bitmap decoded = LyricsBackgroundStyle.decodeSampledImage(appContext, uri);
                Utils.runOnMainThread(() -> {
                    IMPORT_IN_FLIGHT.set(false);
                    if (decoded == null) {
                        Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed"));
                        return;
                    }
                    LyricsBackgroundPreference pref = shownPreference.get();
                    Consumer<Bitmap> draftConsumer = pref != null ? pref.draftPhotoConsumer : null;
                    if (draftConsumer != null) {
                        draftConsumer.accept(decoded);
                        return;
                    }
                    // The settings screen was recreated while the document picker was open,
                    // so the dialog is gone. Save the photo directly.
                    Utils.runOnBackgroundThread(() -> saveImportedPhoto(appContext, targetFullscreen, decoded));
                });
            });
        } catch (Exception ex) {
            IMPORT_IN_FLIGHT.set(false);
            Logger.printException(() -> "LyricsBackgroundPreference.handleActivityResult failure", ex);
        }
    }
}
