/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7062
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Utils;

/**
 * The pitches and the length of time the picture shows. Gestures change it often, so it is saved
 * only when a gesture ends.
 */
final class SpectrogramRange {
    static final float LOWEST_HZ = 20;
    static final float HIGHEST_HZ = 24000;
    static final float MAX_SECONDS = 30;
    private static final float MIN_SECONDS = 2;

    /** Closest zoom, as a difference in Hz with even spacing and as a factor with musical spacing. */
    private static final double MIN_DIFFERENCE_HZ = 200;
    private static final double MIN_FACTOR = 1.5;

    private float minHz;
    private float maxHz;
    private float seconds;
    /** If each octave is as high as the others, as on a piano, instead of each Hz. */
    private final boolean musical;
    /** Highest pitch the audio can hold. */
    private float highestHz = HIGHEST_HZ;

    // Range at the start of a pinch.
    private double startLow;
    private double startSpan;
    private float startSeconds;

    /**
     * @return The range of the settings.
     */
    static SpectrogramRange load() {
        return new SpectrogramRange(
                Settings.SPECTROGRAM_MIN_HZ.get(),
                Settings.SPECTROGRAM_MAX_HZ.get(),
                Settings.SPECTROGRAM_SECONDS.get(),
                Settings.SPECTROGRAM_LOGARITHMIC.get()
        );
    }

    SpectrogramRange(float minHz, float maxHz, float seconds, boolean musical) {
        this.musical = musical;
        // Imported settings can have any value.
        this.minHz = Utils.clamp(minHz, LOWEST_HZ, HIGHEST_HZ);
        this.maxHz = Utils.clamp(maxHz, LOWEST_HZ, HIGHEST_HZ);
        this.seconds = Utils.clamp(seconds, MIN_SECONDS, MAX_SECONDS);
    }

    void save() {
        Settings.SPECTROGRAM_MIN_HZ.save(minHz);
        Settings.SPECTROGRAM_MAX_HZ.save(maxHz);
        Settings.SPECTROGRAM_SECONDS.save(seconds);
    }

    /**
     * @return If the range is different with this sample rate.
     */
    boolean setSampleRate(int sampleRate) {
        final float highest = Math.min(HIGHEST_HZ, sampleRate / 2f);
        if (highest == highestHz) return false;
        highestHz = highest;
        return true;
    }

    float getSeconds() {
        return seconds;
    }

    /**
     * @param height Fraction of the height of the picture, where 0 is the bottom.
     */
    float getHz(double height) {
        return (float) toHz(low() + span() * height);
    }

    void startPinch() {
        startLow = low();
        startSpan = span();
        startSeconds = seconds;
    }

    /**
     * @param factor Length to show, relative to the one at the start of the pinch.
     */
    void zoomTime(float factor) {
        seconds = Utils.clamp(startSeconds * factor, MIN_SECONDS, MAX_SECONDS);
    }

    /**
     * @param factor Range to show, relative to the one at the start of the pinch.
     * @param height Height between the fingers. The pitch there stays under the fingers.
     */
    void zoomPitch(float factor, float height) {
        final double span = Math.max(minSpan(), Math.min(scale(highestHz) - scale(LOWEST_HZ), startSpan * factor));
        setRange(startLow + (startSpan - span) * height, span);
    }

    /**
     * Moves the range without changing the zoom.
     *
     * @param height Fraction of the height of the picture to move by.
     */
    void pan(float height) {
        final double span = span();
        setRange(low() + span * height, span);
    }

    void showAllPitches() {
        minHz = LOWEST_HZ;
        maxHz = HIGHEST_HZ;
    }

    private void setRange(double low, double span) {
        final double highest = scale(highestHz);
        low = Math.max(scale(LOWEST_HZ), Math.min(highest - span, low));
        minHz = (float) toHz(low);
        // The next song can have higher pitches than this one.
        maxHz = low + span >= highest ? HIGHEST_HZ : (float) toHz(low + span);
    }

    private double low() {
        return Math.min(scale(minHz), high() - minSpan());
    }

    private double high() {
        return scale(Math.max(LOWEST_HZ, Math.min(maxHz, highestHz)));
    }

    private double span() {
        return high() - low();
    }

    private double minSpan() {
        return musical ? Math.log(MIN_FACTOR) : MIN_DIFFERENCE_HZ;
    }

    private double scale(double hz) {
        return musical ? Math.log(hz) : hz;
    }

    private double toHz(double scaled) {
        return musical ? Math.exp(scaled) : scaled;
    }
}
