/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6054
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.settings.preference.captions;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.app.Fragment;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.annotation.Nullable;

import java.util.List;
import java.util.function.IntConsumer;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.settings.StringSetting;
import app.morphe.extension.shared.utils.ActivityUtils;
import app.morphe.extension.shared.utils.DocumentPicker;
import app.morphe.extension.youtube.patches.captions.CaptionAppearanceStyle;
import app.morphe.extension.youtube.patches.captions.CaptionCustomFont;
import app.morphe.extension.youtube.patches.captions.CaptionViewportPatch;
import app.morphe.extension.youtube.settings.Settings;

/** A document picker usable from either the player or the settings dialog. */
@SuppressWarnings("deprecation")
public final class CaptionFontPicker extends Fragment {
    private static final String TAG = "MorpheCaptionFontPicker";
    private static final int REQUEST = 0xC493;
    // Only the main thread claims and releases an import. The worker installs a file, never a choice.
    @Nullable private static StringSetting importing;
    private static boolean superseded;

    static void fontChosen(StringSetting profile) {
        if (importing == profile) superseded = true;
    }

    private static final String PROFILE_ARGUMENT = "profile";
    @Nullable private IntConsumer onImported;

    static void open(Context context, StringSetting profile, IntConsumer onImported) {
        Activity activity = Utils.findActivity(context);
        if (!ActivityUtils.isActive(activity) || importing != null) return;
        var manager = activity.getFragmentManager();
        if (manager.isStateSaved() || manager.findFragmentByTag(TAG) != null) return;
        CaptionFontPicker picker = new CaptionFontPicker();
        picker.onImported = onImported;
        Bundle args = new Bundle();
        args.putInt(PROFILE_ARGUMENT, Math.max(0, profiles().indexOf(profile)));
        picker.setArguments(args);
        try {
            manager.beginTransaction().add(picker, TAG).commitNow();
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            // Providers do not consistently report the font MIME type. Validate the actual file.
            intent.setType(DocumentPicker.MIME_TYPE_ANY);
            picker.startActivityForResult(intent, REQUEST);
        } catch (Exception ex) {
            picker.remove();
            Logger.printException(() -> "Could not open caption font picker", ex);
        }
    }

    private static List<StringSetting> profiles() {
        return List.of(Settings.CAPTION_STYLE, Settings.BILINGUAL_CAPTION_STYLE,
                Settings.BILINGUAL_SECONDARY_CAPTION_STYLE);
    }

    private void remove() {
        try {
            if (isAdded()) getFragmentManager().beginTransaction().remove(this).commitAllowingStateLoss();
        } catch (Exception ex) {
            Logger.printDebug(() -> "Could not remove caption font picker", ex);
        }
    }

    static String withCustomFont(String value, String primary, boolean secondary, int id) {
        if (secondary && value.isEmpty()) value = primary;
        return CaptionAppearanceStyle.decode(value)
                .with(CaptionAppearanceStyle.Field.FONT, id).encode();
    }

    static void applyImportedFont(StringSetting profile, int id) {
        profile.save(withCustomFont(profile.get(), Settings.BILINGUAL_CAPTION_STYLE.get(),
                profile == Settings.BILINGUAL_SECONDARY_CAPTION_STYLE, id));
        CaptionViewportPatch.onAppearanceChanged();
    }

    @Override public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST) return;
        IntConsumer callback = onImported;
        onImported = null;
        Activity host = getActivity();
        Bundle args = getArguments();
        // Arguments survive activity recreation even when the editor callback does not.
        StringSetting profile = profiles().get(args == null ? 0 : args.getInt(PROFILE_ARGUMENT));
        remove();
        Uri uri = DocumentPicker.getPickedFile(resultCode, data);
        if (host == null || uri == null || importing != null) return;
        importing = profile;
        superseded = false;
        Context context = host.getApplicationContext();
        Utils.runOnBackgroundThread(() -> {
            final int id = CaptionCustomFont.importFile(context, uri);
            Utils.runOnMainThread(() -> {
                importing = null;
                if (id == CaptionCustomFont.IMPORT_FAILED) {
                    Utils.showToastLong(str("morphe_caption_appearance_custom_font_invalid"));
                } else if (superseded) {
                    Utils.showToastShort(str("morphe_caption_font_added"));
                } else if (callback != null) {
                    callback.accept(id);
                } else {
                    applyImportedFont(profile, id);
                }
            });
        });
    }
}
