/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import app.morphe.extension.music.settings.Settings;

/** Values of the spectrogram page while it is open, loaded from and saved to the app settings. */
final class SpectrogramOptions {
    static final float LOWEST = 20;
    static final float HIGHEST = 24000;

    float minHz, maxHz, seconds;
    int palette, floor, delay, size;
    boolean log;

    SpectrogramOptions() {
        load();
    }

    private void load() {
        minHz = Settings.SPECTROGRAM_MIN_HZ.get();
        maxHz = Settings.SPECTROGRAM_MAX_HZ.get();
        seconds = Settings.SPECTROGRAM_SECONDS.get();
        palette = Settings.SPECTROGRAM_COLORS.get();
        floor = Settings.SPECTROGRAM_FLOOR.get();
        delay = Settings.SPECTROGRAM_SYNC.get();
        log = Settings.SPECTROGRAM_LOGARITHMIC.get();
        setSize(Settings.SPECTROGRAM_FFT_SIZE.get());
    }

    void save() {
        Settings.SPECTROGRAM_MIN_HZ.save(minHz);
        Settings.SPECTROGRAM_MAX_HZ.save(maxHz);
        Settings.SPECTROGRAM_SECONDS.save(seconds);
        Settings.SPECTROGRAM_COLORS.save(palette);
        Settings.SPECTROGRAM_FLOOR.save(floor);
        Settings.SPECTROGRAM_SYNC.save(delay);
        Settings.SPECTROGRAM_LOGARITHMIC.save(log);
        Settings.SPECTROGRAM_FFT_SIZE.save(size);
    }

    void reset() {
        Settings.SPECTROGRAM_MIN_HZ.resetToDefault();
        Settings.SPECTROGRAM_MAX_HZ.resetToDefault();
        Settings.SPECTROGRAM_SECONDS.resetToDefault();
        Settings.SPECTROGRAM_COLORS.resetToDefault();
        Settings.SPECTROGRAM_FLOOR.resetToDefault();
        Settings.SPECTROGRAM_SYNC.resetToDefault();
        Settings.SPECTROGRAM_LOGARITHMIC.resetToDefault();
        Settings.SPECTROGRAM_FFT_SIZE.resetToDefault();
        load();
    }

    void setSize(int value) {
        size = value;
        SpectrogramAnalyzer.fftSize = value;
        SpectrogramAnalyzer.hop = Math.max(256, value / 8);
    }

    /** Half the sample rate, the highest pitch the audio can hold. */
    static float top() {
        return SpectrogramAnalyzer.rate > 0 ? SpectrogramAnalyzer.rate / 2f : HIGHEST;
    }

    void fullRange() {
        setRange(LOWEST, HIGHEST);
        save();
    }

    void setRange(float low, float high) {
        low = clamp(low, LOWEST, 20000);
        high = clamp(high, 100, HIGHEST);
        if (high - low < 100) return;
        minHz = low;
        maxHz = high;
    }

    static float clamp(float v, float low, float high) {
        return Math.max(low, Math.min(high, v));
    }
}
