/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.dsp;

/** stem masks looked up by bin features, freq band, harmonic ratio, centeredness, steadiness */
public final class MaskTable {

    // octave bands from 40 Hz, the first takes everything below
    public static final int BANDS = 10;
    public static final int H_POINTS = 6;
    public static final int C_POINTS = 4;
    public static final int S_POINTS = 4;
    private static final int STEMS = StemSeparator.STEM_COUNT;
    public static final int CELL = 2 * STEMS;
    public static final int SIZE = BANDS * H_POINTS * C_POINTS * S_POINTS * CELL;

    private final float[] values;

    public MaskTable(float[] values) {
        if (values.length != SIZE) throw new IllegalArgumentException("mask table needs " + SIZE + " values");
        this.values = values;
    }

    public static MaskTable normalized(float[] values) {
        float[] v = values.clone();
        for (int i = 0; i < v.length; i += STEMS) {
            float sum = 0f;
            for (int q = 0; q < STEMS; q++) sum += v[i + q];
            for (int q = 0; q < STEMS; q++) v[i + q] = sum > 0f ? v[i + q] / sum : 1f / STEMS;
        }
        return new MaskTable(v);
    }

    public static int bandOf(double hz) {
        if (hz < 40.0) return 0;
        return Math.min(BANDS - 1, 1 + (int) Math.floor(Math.log(hz / 40.0) / Math.log(2.0)));
    }

    public static int index(int band, int h, int c, int s) {
        return (((band * H_POINTS + h) * C_POINTS + c) * S_POINTS + s) * CELL;
    }

    void masks(int band, double h, double c, double s, double[][] mid, double[][] side, int k) {
        double hx = h * (H_POINTS - 1), cx = c * (C_POINTS - 1), sx = s * (S_POINTS - 1);
        int h0 = Math.min(H_POINTS - 2, (int) hx), c0 = Math.min(C_POINTS - 2, (int) cx), s0 = Math.min(S_POINTS - 2, (int) sx);
        double hf = hx - h0, cf = cx - c0, sf = sx - s0;
        for (int q = 0; q < STEMS; q++) {
            mid[q][k] = 0.0;
            side[q][k] = 0.0;
        }
        for (int corner = 0; corner < 8; corner++) {
            int dh = corner & 1, dc = (corner >> 1) & 1, ds = (corner >> 2) & 1;
            double w = (dh == 1 ? hf : 1 - hf) * (dc == 1 ? cf : 1 - cf) * (ds == 1 ? sf : 1 - sf);
            if (w == 0.0) continue;
            int i = index(band, h0 + dh, c0 + dc, s0 + ds);
            for (int q = 0; q < STEMS; q++) {
                mid[q][k] += w * values[i + q];
                side[q][k] += w * values[i + STEMS + q];
            }
        }
    }
}
