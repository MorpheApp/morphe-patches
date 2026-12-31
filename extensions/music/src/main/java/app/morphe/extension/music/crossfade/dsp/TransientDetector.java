/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

/** causal transient vs sustain weight of one band, cheap stand in for a drums vs tonal split */
public final class TransientDetector {

    private final double fastAttack, fastRelease, slowAttack, slowRelease;
    private final double weightAttack, weightRelease;
    private final double sensitivity;
    private double fast, slow, weight;

    // bass needs longer, a period alone is 10 to 20 ms
    public TransientDetector(double sampleRate, double timeScale, double sensitivity) {
        fastAttack = coefficient(sampleRate, 0.0005 * timeScale);
        fastRelease = coefficient(sampleRate, 0.015 * timeScale);
        slowAttack = coefficient(sampleRate, 0.025 * timeScale);
        slowRelease = coefficient(sampleRate, 0.300 * timeScale);
        weightAttack = coefficient(sampleRate, 0.001);
        weightRelease = coefficient(sampleRate, 0.040 * timeScale);
        this.sensitivity = sensitivity;
    }

    private static double coefficient(double sampleRate, double seconds) {
        return Math.exp(-1.0 / (Math.max(1e-5, seconds) * sampleRate));
    }

    public double next(double level) {
        fast = level + (fast - level) * (level > fast ? fastAttack : fastRelease);
        slow = level + (slow - level) * (level > slow ? slowAttack : slowRelease);
        double target = fast > 1e-6 ? Math.min(1.0, Math.max(0.0, (fast - slow) / fast * sensitivity)) : 0.0;
        weight = target + (weight - target) * (target > weight ? weightAttack : weightRelease);
        return weight;
    }

    public void reset() {
        fast = slow = weight = 0.0;
    }
}
