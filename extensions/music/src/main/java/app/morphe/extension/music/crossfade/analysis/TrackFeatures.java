/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.analysis;

/** frame level features of the audio heard so far, one entry per hop */
public final class TrackFeatures {

    public final double frameRate;
    public final int frameCount;
    public final float[] power;
    // power under 150 Hz, 150 Hz to 4 kHz, above
    public final float[] lowPower;
    public final float[] midPower;
    public final float[] highPower;
    public final float[] flux;
    // flux under about 200 Hz, mostly kick
    public final float[] lowFlux;
    public final float[] chroma;
    // tonal power (sustained, pitched) 200 Hz to 5 kHz, split by panning per bin into center and wide
    public final float[] centerTonal;
    public final float[] sideTonal;
    // 12 pitch classes of the tonal part, sum 1, frame major
    public final float[] tonalChroma;

    public TrackFeatures(double frameRate, int frameCount, float[] power, float[] lowPower, float[] midPower,
                  float[] highPower, float[] flux, float[] lowFlux, float[] chroma, float[] centerTonal,
                  float[] sideTonal, float[] tonalChroma) {
        this.frameRate = frameRate;
        this.frameCount = frameCount;
        this.power = power;
        this.lowPower = lowPower;
        this.midPower = midPower;
        this.highPower = highPower;
        this.flux = flux;
        this.lowFlux = lowFlux;
        this.chroma = chroma;
        this.centerTonal = centerTonal;
        this.sideTonal = sideTonal;
        this.tonalChroma = tonalChroma;
    }

    public double durationSeconds() {
        return frameCount / frameRate;
    }

    public double timeOf(int frame) {
        return frame / frameRate;
    }

    public int frameAt(double seconds) {
        return (int) Math.round(seconds * frameRate);
    }

    // kept to 16 bits (bfloat16, top 7 mantissa bits, about 0.4 %), rounded where the analyzer makes it
    public static float round(float v) {
        if (v != v) return Float.NaN; // one NaN, the jit varies NaN bits
        int bits = Float.floatToRawIntBits(v);
        bits += 0x7FFF + ((bits >>> 16) & 1); // to nearest, ties to even
        return Float.intBitsToFloat(bits & 0xFFFF0000);
    }

    // stored songs outlive updates, a new format still reads all earlier ones
    private static final int FORMAT = 1;
    // more frames than any song (about 13 h) means damaged
    private static final int MAX_FRAMES = 1 << 22;

    private float[][] arrays() {
        return new float[][]{power, lowPower, midPower, highPower, flux, lowFlux, chroma, centerTonal, sideTonal, tonalChroma};
    }

    private static int bins(int array) {
        return array == 6 || array == 9 ? TrackAnalyzer.CHROMA_BINS : 1;
    }

    public void write(java.io.DataOutput out) throws java.io.IOException {
        out.writeByte(FORMAT);
        out.writeDouble(frameRate);
        out.writeInt(frameCount);
        float[][] arrays = arrays();
        for (int a = 0; a < arrays.length; a++) {
            float[] x = arrays[a];
            int bins = bins(a);
            if (x.length != frameCount * bins) throw new IllegalStateException("feature length " + x.length);
            byte[] high = new byte[x.length], low = new byte[x.length];
            for (int i = 0; i < x.length; i++) {
                int code = codeOf(x[i]);
                int step = (code - (i >= bins ? codeOf(x[i - bins]) : 0)) & 0xFFFF;
                high[i] = (byte) (step >>> 8);
                low[i] = (byte) step;
            }
            out.write(high);
            out.write(low);
        }
    }

    private static int codeOf(float v) {
        if (round(v) != v && !(v != v)) throw new IllegalStateException("feature not rounded: " + v);
        return Float.floatToRawIntBits(v != v ? Float.NaN : v) >>> 16;
    }

    public static TrackFeatures read(java.io.DataInput in) throws java.io.IOException {
        if (in.readByte() != FORMAT) throw new java.io.IOException("unknown features format");
        double frameRate = in.readDouble();
        int frameCount = in.readInt();
        if (!(frameRate > 0 && frameRate < 1e6)) throw new java.io.IOException("bad frame rate " + frameRate);
        if (frameCount < 0 || frameCount > MAX_FRAMES) throw new java.io.IOException("bad frame count " + frameCount);
        int nanCode = Float.floatToRawIntBits(Float.NaN) >>> 16;
        float[][] arrays = new float[10][];
        for (int a = 0; a < arrays.length; a++) {
            int bins = bins(a);
            int n = frameCount * bins;
            byte[] high = new byte[n], low = new byte[n];
            in.readFully(high);
            in.readFully(low);
            float[] x = new float[n];
            int[] codes = new int[n];
            for (int i = 0; i < n; i++) {
                int step = (high[i] & 0xFF) << 8 | low[i] & 0xFF;
                int code = (step + (i >= bins ? codes[i - bins] : 0)) & 0xFFFF;
                codes[i] = code;
                float v = Float.intBitsToFloat(code << 16);
                if (v != v && code != nanCode) throw new java.io.IOException("bad feature value");
                x[i] = v;
            }
            arrays[a] = x;
        }
        return new TrackFeatures(frameRate, frameCount, arrays[0], arrays[1], arrays[2], arrays[3], arrays[4],
                arrays[5], arrays[6], arrays[7], arrays[8], arrays[9]);
    }

}
