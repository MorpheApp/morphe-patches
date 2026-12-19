package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptTranslator.TRANSLATION_SERVICE_MY_MEMORY;

import android.content.Context;
import android.util.AttributeSet;

/**
 * Allows tapping the MyMemory info preference to open the MyMemory website.
 */
@SuppressWarnings("unused")
public class VoiceOverTranslationMyMemoryInfoPreference extends VoiceOverTranslationServiceInfoPreference {
    {
        externalURL = "https://mymemory.translated.net";
    }

    @Override
    String getService() {
        return TRANSLATION_SERVICE_MY_MEMORY;
    }

    public VoiceOverTranslationMyMemoryInfoPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public VoiceOverTranslationMyMemoryInfoPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public VoiceOverTranslationMyMemoryInfoPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public VoiceOverTranslationMyMemoryInfoPreference(Context context) {
        super(context);
    }
}
