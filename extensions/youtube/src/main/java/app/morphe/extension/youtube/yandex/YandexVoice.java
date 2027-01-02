/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7142
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.youtube.yandex;

/**
 * Yandex translates and speaks in one step, so a voice of it also replaces the translation provider.
 */
public enum YandexVoice {
    OFF,
    REGULAR,
    /**
     * Clones the original voice. Requires a Yandex account.
     */
    LIVE;

    public boolean speaks(String language) {
        return switch (this) {
            case OFF -> false;
            case REGULAR -> language.equals("ru") || language.equals("en") || language.equals("kk");
            case LIVE -> language.equals("ru");
        };
    }
}
