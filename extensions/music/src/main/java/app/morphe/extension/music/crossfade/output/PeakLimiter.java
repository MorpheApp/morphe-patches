/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.output;

/**
 * holds what a transition makes louder at full scale
 * two mastered songs peak past it together, or one alone once filters take it apart, and clipped there they burst out loud and harsh
 */
public final class PeakLimiter {
    // below this a song isnt heard yet or anymore, about 60 dB down
    public static final float SILENCE = 0.001f;
    private static final double ATTACK_SECONDS = 0.002, RELEASE_SECONDS = 0.15;

    private final int channels;
    private final float attack, release;
    private float gain = 1f;
    private float ceiling = 1f;
    private float[] need = new float[0];

    public PeakLimiter(int rate, int channels) {
        this.channels = channels;
        this.attack = (float) (1.0 / (ATTACK_SECONDS * rate));
        this.release = (float) (1.0 - Math.exp(-1.0 / (RELEASE_SECONDS * rate)));
    }

    public void reset() {
        gain = ceiling = 1f;
    }

    public void process(float[] pcm, int offset, int frames, float[] own) {
        if (own == null) ceiling = 1f;
        if (own == null && gain == 1f || frames <= 0) return;
        if (need.length < frames) need = new float[frames];
        for (int f = 0; f < frames; f++) {
            float peak = 0f;
            if (own != null) {
                ceiling = Math.max(own[f], ceiling + (1f - ceiling) * release);
                for (int c = 0; c < channels; c++) peak = Math.max(peak, Math.abs(pcm[(offset + f) * channels + c]));
            }
            need[f] = peak > ceiling ? ceiling / peak : 1f;
        }
        for (int f = frames - 2; f >= 0; f--) need[f] = Math.min(need[f], need[f + 1] + attack);
        float g = gain;
        for (int f = 0; f < frames; f++) {
            g = Math.min(need[f], g + (1f - g) * release);
            for (int c = 0; c < channels; c++) pcm[(offset + f) * channels + c] *= g;
        }
        gain = g > 0.9999f ? 1f : g;
    }
}
