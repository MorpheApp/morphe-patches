/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5733
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.patches.captions;

import androidx.annotation.Nullable;

import java.lang.ref.WeakReference;
import java.util.Locale;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.CaptionTrackInterface;
import app.morphe.extension.youtube.patches.captions.PreferredCaptionLanguagePatch.SubtitleManagerInterface;
import app.morphe.extension.youtube.settings.Settings;

/**
 * Captions that YouTube turns on by itself are not shown if the audio is in a language the user knows.
 */
@SuppressWarnings("unused")
public final class KnownCaptionLanguages {

    /**
     * Subtitle manager and the track it did not show, because the audio is in a known language.
     * If the audio track changes, YouTube selects the track of the new audio track
     * that matches the current track, so the hidden track is used for it.
     */
    private record HiddenTrack(WeakReference<Object> manager, CaptionTrackInterface track) {
    }

    @Nullable
    private static volatile HiddenTrack hiddenTrack;

    private KnownCaptionLanguages() {
    }

    /**
     * @return If a track YouTube selects by itself is not shown.
     */
    static boolean hideTrack(SubtitleManagerInterface manager, CaptionTrackInterface track) {
        String languages = Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get();
        if (languages.isEmpty() || !PreferredCaptionLanguagePatch.canDisplayTrack(track)) {
            forgetHiddenTrack();
            return false;
        }

        String audio = CaptionOriginalLanguage.currentAudioLanguage(manager, CaptionOriginalLanguage.videoId(track));
        boolean hide = audio != null && isKnownLanguage(audio, languages);
        Logger.printDebug(() -> "Audio language: " + audio + " hide captions: " + hide);
        hiddenTrack = hide ? new HiddenTrack(new WeakReference<>(manager), track) : null;
        return hide;
    }

    static void forgetHiddenTrack() {
        hiddenTrack = null;
    }

    /**
     * Injection point.
     * Called when the audio track changes, before YouTube selects the track of the new audio track.
     *
     * @param track Current caption track, or null if no track is shown.
     * @return The track to find the track of the new audio track for.
     */
    @Nullable
    public static Object restoreHiddenTrack(Object manager, @Nullable Object track) {
        if (track != null) return track;

        HiddenTrack hidden = hiddenTrack;
        if (hidden == null || hidden.manager.get() != manager
                || Settings.CAPTION_KNOWN_AUDIO_LANGUAGES.get().isEmpty()) {
            return null;
        }
        Logger.printDebug(() -> "Audio track changed, using hidden caption track: " + hidden.track);
        return hidden.track;
    }

    /**
     * @param language  Audio language.
     * @param languages Comma separated known languages.
     */
    static boolean isKnownLanguage(String language, String languages) {
        String tag = AutoTranslateCaptionsPatch.normalizeLanguageCode(language);
        int variant = tag.indexOf('-');
        String base = variant < 0 ? tag : tag.substring(0, variant);

        for (String known : languages.split(",")) {
            String choice = AutoTranslateCaptionsPatch.normalizeLanguageCode(known);
            if (choice.isEmpty()) continue;
            if (tag.equals(choice) || base.equals(choice)) return true;

            // A language with only a script, such as zh-Hant, also includes the regions of that script.
            // A language with a region is only that region.
            Locale locale = Locale.forLanguageTag(choice);
            if (!locale.getScript().isEmpty() && locale.getCountry().isEmpty()
                    && locale.getVariant().isEmpty() && locale.getExtensionKeys().isEmpty()
                    && CaptionLanguage.matchRank(tag, choice) >= 3) {
                return true;
            }
        }
        return false;
    }
}
