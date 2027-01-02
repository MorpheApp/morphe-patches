/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7173
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.settings.preference;

import static app.morphe.extension.shared.StringRef.str;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.preference.Preference;
import android.util.AttributeSet;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Arrays;

import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle;
import app.morphe.extension.music.patches.lyrics.ui.LyricsBackgroundStyle.PreviewBackground;
import app.morphe.extension.music.patches.lyrics.ui.LyricsShareCardRenderer.BackgroundMode;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.ColorDraft;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.ColorRow;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.PreviewCard;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.SurfaceTabs;
import app.morphe.extension.music.settings.preference.LyricsAppearanceUi.ToggleRow;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.BooleanSetting;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.ui.CustomDialog;
import app.morphe.extension.shared.ui.Dim;
import app.morphe.extension.shared.utils.ActivityUtils;
import app.morphe.extension.shared.utils.DocumentPicker;

/**
 * Background of the lyrics panel and fullscreen, with a preview.
 */
@SuppressWarnings({"unused", "deprecation"})
public class LyricsBackgroundPreference extends Preference {

    private static final int PICK_PANEL_PHOTO_REQUEST_CODE = 0xC026;
    private static final int PICK_FULLSCREEN_PHOTO_REQUEST_CODE = 0xC027;

    private static final String STYLE_ARRAY = "morphe_music_lyrics_bg_style";
    private static final String COLOR_ARRAY = "morphe_music_lyrics_bg_color";

    private interface PhotoConsumer {
        void accept(boolean fullscreen, Bitmap photo);
    }

    /** Row whose dialog was opened last, or else the last created one. Gets the photo of the file picker. */
    private static WeakReference<LyricsBackgroundPreference> shownPreference = new WeakReference<>(null);

    /** Gets a picked photo while the dialog is open. */
    @Nullable
    private PhotoConsumer photoConsumer;

    /** Unsaved background of the panel or fullscreen. */
    private static final class SurfaceDraft {
        private final boolean fullscreen;
        private final StringSetting styleSetting;
        private final BooleanSetting animatedSetting;
        final ColorDraft color;
        /** Value of the style setting. */
        String style;
        boolean animated;
        /** Picked photo that is not saved yet. */
        @Nullable
        private Bitmap pickedPhoto;
        private boolean removePhoto;
        /** Panel to copy the photo from, if fullscreen starts with the background of the panel. */
        @Nullable
        private SurfaceDraft photoSource;

        SurfaceDraft(boolean fullscreen) {
            this.fullscreen = fullscreen;
            styleSetting = fullscreen
                    ? Settings.LYRICS_FULLSCREEN_BG_MODE : Settings.LYRICS_PANEL_BG_MODE;
            animatedSetting = fullscreen
                    ? Settings.LYRICS_FULLSCREEN_DYNAMIC_BACKGROUND_ANIMATED
                    : Settings.LYRICS_DYNAMIC_BACKGROUND_ANIMATED;
            color = fullscreen
                    ? new ColorDraft(Settings.LYRICS_FULLSCREEN_BG_COLOR_SLOT, Settings.LYRICS_FULLSCREEN_BG_COLOR)
                    : new ColorDraft(Settings.LYRICS_PANEL_BG_COLOR_SLOT, Settings.LYRICS_PANEL_BG_COLOR);
            style = styleSetting.get();
            animated = animatedSetting.get();
        }

        void copyFrom(SurfaceDraft panel) {
            style = panel.style;
            animated = panel.animated;
            color.copyFrom(panel.color);
            photoSource = panel;
        }

        void reset() {
            style = styleSetting.defaultValue;
            animated = animatedSetting.defaultValue;
            color.reset();
            setPhoto(null);
        }

        /** @param photo The new photo, or null to remove the current one. */
        void setPhoto(@Nullable Bitmap photo) {
            pickedPhoto = photo;
            removePhoto = photo == null;
            photoSource = null;
        }

        boolean hasPhoto(Context context) {
            if (photoSource != null) {
                return photoSource.hasPhoto(context);
            }
            return pickedPhoto != null
                    || (!removePhoto && LyricsBackgroundStyle.hasSavedSurfacePhoto(context, fullscreen));
        }

        /** {@return the photo to preview, or null if there is none or it is still loading} */
        @Nullable
        Bitmap previewPhoto(Context context) {
            if (photoSource != null) {
                return photoSource.previewPhoto(context);
            }
            if (pickedPhoto != null || removePhoto) {
                return pickedPhoto;
            }
            return LyricsBackgroundStyle.getOwnSurfacePhoto(context, fullscreen);
        }

        /**
         * Off the main thread. The photo of the panel must be saved first, because fullscreen can copy it.
         *
         * @return If the photo was saved, or there was none to save.
         */
        boolean savePhoto(Context context) {
            if (pickedPhoto != null) {
                return LyricsBackgroundStyle.saveSurfacePhotoBitmap(context, fullscreen, pickedPhoto);
            }
            if (removePhoto) {
                LyricsBackgroundStyle.clearSurfacePhoto(context, fullscreen);
            } else if (photoSource != null && photoSource.hasPhoto(context)) {
                return LyricsBackgroundStyle.copyPanelPhotoToFullscreen(context);
            }
            return true;
        }

        void saveSettings() {
            color.save();
            animatedSetting.save(animated);
            styleSetting.save(style);
        }
    }

    private boolean dialogOpen;

    public LyricsBackgroundPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
        shownPreference = new WeakReference<>(this);
        setTitle(str("morphe_music_lyrics_panel_bg_title"));
    }

    @Override
    public CharSequence getSummary() {
        return Settings.LYRICS_PANEL_BG_SEPARATE.get()
                ? LyricsAppearanceUi.formatPairSummary(surfaceSummary(false), surfaceSummary(true))
                : surfaceSummary(false);
    }

    private String surfaceSummary(boolean fullscreen) {
        return styleLabel(getContext(), new SurfaceDraft(fullscreen));
    }

    private static String styleLabel(Context context, SurfaceDraft draft) {
        if (draft.style.equals(Settings.SHARE_BG_BLUR)) {
            return str(draft.animated
                    ? "morphe_music_lyrics_panel_bg_dynamic_animated"
                    : "morphe_music_lyrics_panel_bg_dynamic_static");
        }
        // A photo style without a photo shows the background of the app.
        String shownStyle = draft.style.equals(Settings.SHARE_BG_PHOTO) && !draft.hasPhoto(context)
                ? Settings.LYRICS_BG_DEFAULT : draft.style;
        final int index = Arrays.asList(ResourceUtils.getStringArray(STYLE_ARRAY + "_entry_values"))
                .indexOf(shownStyle);
        return ResourceUtils.getStringArray(STYLE_ARRAY + "_entries")[Math.max(0, index)];
    }

    @Override
    protected void onClick() {
        Context context = getContext();
        if (!dialogOpen && ActivityUtils.canShowDialog(context)) {
            dialogOpen = true;
            shownPreference = new WeakReference<>(this);
            showDialog(context);
        }
    }

    private void showDialog(Context context) {
        Context appContext = context.getApplicationContext();
        SurfaceDraft panel = new SurfaceDraft(false);
        SurfaceDraft fullscreen = new SurfaceDraft(true);
        boolean[] wasReset = {false};
        Runnable[] refresh = new Runnable[1];

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(0, Dim.dp4, 0, Dim.dp4);

        SurfaceTabs tabs = new SurfaceTabs(
                context,
                str("morphe_music_lyrics_bg_separate_summary"),
                Settings.LYRICS_PANEL_BG_SEPARATE.get(),
                () -> {
                    // Fullscreen starts with the background of the panel, unless it had one before.
                    if (!LyricsBackgroundStyle.hasSavedFullscreenBackground(appContext)) {
                        fullscreen.copyFrom(panel);
                    }
                },
                () -> refresh[0].run());
        container.addView(tabs.root);

        PreviewCard previewCard = LyricsAppearanceUi.createPreviewCard(context);
        container.addView(previewCard.root);

        container.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_panel_bg_style_label")));
        String[] styles = ResourceUtils.getStringArray(STYLE_ARRAY + "_entry_values");
        String[] styleNames = ResourceUtils.getStringArray(STYLE_ARRAY + "_entries");
        TextView[] styleButtons = new TextView[styles.length];
        LinearLayout styleRow = LyricsAppearanceUi.createSwipeRow(context, container);
        for (int i = 0; i < styles.length; i++) {
            String style = styles[i];
            styleButtons[i] = LyricsAppearanceUi.addSwipeCard(context, styleRow, styleNames[i], () -> {
                (tabs.isEditingFullscreen() ? fullscreen : panel).style = style;
                refresh[0].run();
            });
        }

        TextView hint = CustomDialog.createSecondaryText(context, "", 14);
        hint.setPadding(0, Dim.dp12, 0, Dim.dp4);
        container.addView(hint);

        ToggleRow animateRow = LyricsAppearanceUi.createToggleRow(
                context,
                str("morphe_music_lyrics_dynamic_background_animated_title"),
                str("morphe_music_lyrics_dynamic_background_animated_summary"),
                panel.animated,
                checked -> {
                    (tabs.isEditingFullscreen() ? fullscreen : panel).animated = checked;
                    refresh[0].run();
                });
        animateRow.row().setPadding(0, Dim.dp8, 0, Dim.dp4);
        container.addView(animateRow.row());

        LinearLayout colorPanel = new LinearLayout(context);
        colorPanel.setOrientation(LinearLayout.VERTICAL);
        colorPanel.setPadding(0, Dim.dp8, 0, Dim.dp4);
        ColorRow colors = new ColorRow(
                context, colorPanel, str("morphe_music_lyrics_panel_bg_color_label"), COLOR_ARRAY,
                LyricsBackgroundStyle::resolveBackgroundColor,
                () -> (tabs.isEditingFullscreen() ? fullscreen : panel).color,
                () -> refresh[0].run());
        container.addView(colorPanel);

        LinearLayout photoPanel = new LinearLayout(context);
        photoPanel.setOrientation(LinearLayout.VERTICAL);
        photoPanel.setPadding(0, Dim.dp8, 0, Dim.dp4);
        photoPanel.addView(CustomDialog.createSectionTitle(
                context, str("morphe_music_lyrics_panel_bg_photo_label")));
        TextView photoStatus = CustomDialog.createSecondaryText(context, "", 13);
        photoStatus.setPadding(0, 0, 0, Dim.dp8);
        photoPanel.addView(photoStatus);
        Button choosePhoto = CustomDialog.createButton(context, str("morphe_music_lyrics_panel_bg_choose_photo"),
                () -> DocumentPicker.open(tabs.isEditingFullscreen()
                        ? PICK_FULLSCREEN_PHOTO_REQUEST_CODE : PICK_PANEL_PHOTO_REQUEST_CODE, "image/*"));
        Button removePhoto = CustomDialog.createButton(context, str("morphe_settings_remove"), () -> {
            (tabs.isEditingFullscreen() ? fullscreen : panel).setPhoto(null);
            refresh[0].run();
        });
        LinearLayout photoActions = new LinearLayout(context);
        photoActions.addView(choosePhoto, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams removeLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        removeLp.setMarginStart(Dim.dp8);
        photoActions.addView(removePhoto, removeLp);
        photoPanel.addView(photoActions);
        container.addView(photoPanel);

        refresh[0] = () -> {
            final boolean editFullscreen = tabs.isEditingFullscreen();
            SurfaceDraft draft = editFullscreen ? fullscreen : panel;

            for (int i = 0; i < styles.length; i++) {
                CustomDialog.setButtonColors(styleButtons[i], styles[i].equals(draft.style));
            }
            String hintKey = switch (draft.style) {
                case Settings.LYRICS_BG_DEFAULT -> "morphe_music_lyrics_panel_bg_default_hint";
                case Settings.SHARE_BG_COVER -> "morphe_music_lyrics_panel_bg_cover_hint";
                case Settings.SHARE_BG_ANIMATED_ARTWORK -> "morphe_music_lyrics_panel_bg_animated_artwork_hint";
                default -> null;
            };
            hint.setText(hintKey == null ? "" : str(hintKey));
            hint.setVisibility(hintKey == null ? View.GONE : View.VISIBLE);
            animateRow.toggle().setChecked(draft.animated);
            animateRow.row().setVisibility(visibleIf(draft.style.equals(Settings.SHARE_BG_BLUR)));
            colorPanel.setVisibility(visibleIf(draft.style.equals(Settings.SHARE_BG_COLOR)));
            colors.update(draft.color);

            final boolean hasPhoto = draft.hasPhoto(appContext);
            photoPanel.setVisibility(visibleIf(draft.style.equals(Settings.SHARE_BG_PHOTO)));
            photoStatus.setText(str(hasPhoto
                    ? "morphe_music_lyrics_panel_bg_photo_saved"
                    : "morphe_music_lyrics_panel_bg_photo_empty"));
            removePhoto.setVisibility(visibleIf(hasPhoto));

            PreviewBackground background = LyricsBackgroundStyle.resolvePreviewBackground(
                    draft.style, draft.animated,
                    LyricsBackgroundStyle.resolveBackgroundColor(draft.color.slot(), draft.color.customColor()),
                    draft.style.equals(Settings.SHARE_BG_PHOTO) ? draft.previewPhoto(appContext) : null);
            previewCard.update(
                    background,
                    LyricsBackgroundStyle.resolveTextColor(
                            LyricsBackgroundStyle.savedTextColorSlot(editFullscreen),
                            LyricsBackgroundStyle.savedCustomTextColor(editFullscreen),
                            background.lightSolidBackground()),
                    tabs.previewLabel(styleLabel(appContext, draft)));
        };
        refresh[0].run();

        photoConsumer = (forFullscreen, photo) -> {
            SurfaceDraft draft = forFullscreen ? fullscreen : panel;
            draft.setPhoto(photo);
            draft.style = Settings.SHARE_BG_PHOTO;
            refresh[0].run();
        };
        LyricsBackgroundStyle.addPreviewListener(refresh[0]);

        LyricsAppearanceUi.showSettingsDialog(
                context,
                str("morphe_music_lyrics_panel_bg_title"),
                container,
                () -> save(appContext, tabs.isSeparate(), panel,
                        tabs.isSeparate() || wasReset[0] ? fullscreen : null),
                () -> {
                    wasReset[0] = true;
                    panel.reset();
                    fullscreen.reset();
                    tabs.turnOffSeparate();
                    refresh[0].run();
                },
                () -> {
                    dialogOpen = false;
                    photoConsumer = null;
                    LyricsBackgroundStyle.removePreviewListener(refresh[0]);
                });
    }

    private static int visibleIf(boolean shown) {
        return shown ? View.VISIBLE : View.GONE;
    }

    /** @param fullscreen Null to keep what is saved for fullscreen. */
    private void save(Context appContext, boolean separate, SurfaceDraft panel, @Nullable SurfaceDraft fullscreen) {
        Utils.runOnBackgroundThread(() -> {
            final boolean panelSaved = panel.savePhoto(appContext);
            final boolean fullscreenSaved = fullscreen == null || fullscreen.savePhoto(appContext);

            Utils.runOnMainThread(() -> {
                Settings.LYRICS_PANEL_BG_SEPARATE.save(separate);
                panel.saveSettings();
                if (fullscreen != null) {
                    fullscreen.saveSettings();
                }
                LyricsBackgroundStyle.notifyPhotoChanged();
                notifyChanged();
                if (!panelSaved || !fullscreenSaved) {
                    Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed"));
                }
            });
        });
    }

    /**
     * Called by the settings fragment with the result of a file picker, which can be of another preference.
     */
    static void handleActivityResult(Context context, int requestCode, int resultCode, @Nullable Intent data) {
        if (requestCode != PICK_PANEL_PHOTO_REQUEST_CODE && requestCode != PICK_FULLSCREEN_PHOTO_REQUEST_CODE) {
            return;
        }
        final boolean fullscreen = requestCode == PICK_FULLSCREEN_PHOTO_REQUEST_CODE;
        Context appContext = context.getApplicationContext();
        Bitmap[] photo = new Bitmap[1];
        DocumentPicker.importPickedFile(context, resultCode, data,
                (importContext, uri, fileName) -> {
                    photo[0] = LyricsBackgroundStyle.decodeSampledImage(importContext, uri);
                    return photo[0] != null;
                },
                fileName -> {
                    LyricsBackgroundPreference preference = shownPreference.get();
                    if (preference != null && preference.photoConsumer != null) {
                        preference.photoConsumer.accept(fullscreen, photo[0]);
                    } else {
                        savePickedPhoto(appContext, fullscreen, photo[0]);
                    }
                },
                str("morphe_music_lyrics_share_photo_failed"));
    }

    /** Uses the photo at once, because the dialog was closed while the file picker was open. */
    private static void savePickedPhoto(Context appContext, boolean fullscreen, Bitmap photo) {
        Utils.runOnBackgroundThread(() -> {
            final boolean saved = LyricsBackgroundStyle.saveSurfacePhotoBitmap(appContext, fullscreen, photo);
            Utils.runOnMainThread(() -> {
                if (!saved) {
                    Utils.showToastLong(str("morphe_music_lyrics_share_photo_failed"));
                    return;
                }
                if (fullscreen) {
                    Settings.LYRICS_PANEL_BG_SEPARATE.save(true);
                }
                LyricsBackgroundStyle.saveSurfaceMode(fullscreen, BackgroundMode.CUSTOM_IMAGE);
                LyricsBackgroundStyle.notifyPhotoChanged();
                LyricsBackgroundPreference preference = shownPreference.get();
                if (preference != null) {
                    preference.notifyChanged();
                }
                Utils.showToastShort(str("morphe_music_lyrics_panel_bg_photo_applied"));
            });
        });
    }
}
