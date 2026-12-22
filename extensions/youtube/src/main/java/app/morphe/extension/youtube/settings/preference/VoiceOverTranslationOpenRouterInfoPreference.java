package app.morphe.extension.youtube.settings.preference;

import static app.morphe.extension.youtube.patches.voiceovertranslation.TranscriptTranslator.TRANSLATION_SERVICE_OPENROUTER;

import android.content.Context;
import android.util.AttributeSet;

/**
 * Allows tapping the OpenRouter info preference to open the OpenRouter website.
 */
@SuppressWarnings("unused")
public class VoiceOverTranslationOpenRouterInfoPreference extends VoiceOverTranslationServiceInfoPreference {
    {
        externalURL = "https://openrouter.ai";
    }

    @Override
    String getService() {
        return TRANSLATION_SERVICE_OPENROUTER;
    }

    public VoiceOverTranslationOpenRouterInfoPreference(Context context, AttributeSet attrs, int defStyleAttr, int defStyleRes) {
        super(context, attrs, defStyleAttr, defStyleRes);
    }
    public VoiceOverTranslationOpenRouterInfoPreference(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }
    public VoiceOverTranslationOpenRouterInfoPreference(Context context, AttributeSet attrs) {
        super(context, attrs);
    }
    public VoiceOverTranslationOpenRouterInfoPreference(Context context) {
        super(context);
    }
}
