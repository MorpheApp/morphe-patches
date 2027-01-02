/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.crossfade.plan;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleUnaryOperator;

/** breakpoints over deck media time in s, holds the first and last value outside */
public final class Envelope {

    public static final Envelope UNITY = constant(1.0);

    private final double[] times;
    private final double[] values;
    private final Shape[] shapes;

    private Envelope(double[] times, double[] values, Shape[] shapes) {
        this.times = times;
        this.values = values;
        this.shapes = shapes;
    }

    public static Envelope constant(double value) {
        return new Envelope(new double[]{0.0}, new double[]{value}, new Shape[0]);
    }

    public static Builder startingAt(double time, double value) {
        return new Builder(time, value);
    }

    public double valueAt(double time) {
        int n = times.length;
        if (time <= times[0]) return values[0];
        if (time >= times[n - 1]) return values[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (times[mid] <= time) lo = mid; else hi = mid;
        }
        double span = times[hi] - times[lo];
        double t = span <= 0.0 ? 1.0 : (time - times[lo]) / span;
        return values[lo] + (values[hi] - values[lo]) * shapes[lo].progress(t);
    }

    public boolean isConstant() {
        for (double v : values) {
            if (v != values[0]) return false;
        }
        return true;
    }

    public boolean isUnity() {
        return isConstant() && values[0] == 1.0;
    }

    public double startTime() {
        return times[0];
    }

    public double endTime() {
        return times[times.length - 1];
    }

    public int pointCount() {
        return times.length;
    }

    public double timeAt(int index) {
        return times[index];
    }

    public double valueAtPoint(int index) {
        return values[index];
    }

    public Shape shapeAt(int index) {
        return shapes[index];
    }

    public Envelope shifted(double offsetSeconds) {
        return timeMapped(t -> t + offsetSeconds);
    }

    // stretch times around zero for decks not at 1.0 speed
    public Envelope scaled(double factor) {
        return timeMapped(t -> t * factor);
    }

    public Envelope timeMapped(DoubleUnaryOperator map) {
        double[] t = new double[times.length];
        for (int i = 0; i < t.length; i++) {
            t[i] = map.applyAsDouble(times[i]);
            if (i > 0) t[i] = Math.max(t[i - 1], t[i]);
        }
        return new Envelope(t, values, shapes);
    }

    public static final class Builder {
        private final List<Double> times = new ArrayList<>();
        private final List<Double> values = new ArrayList<>();
        private final List<Shape> shapes = new ArrayList<>();

        private Builder(double time, double value) {
            times.add(time);
            values.add(value);
        }

        public Builder to(double time, double value, Shape shape) {
            double last = times.get(times.size() - 1);
            times.add(Math.max(last, time));
            values.add(value);
            shapes.add(shape);
            return this;
        }

        public Builder hold(double time) {
            return to(time, values.get(values.size() - 1), Shape.LINEAR);
        }

        public Envelope build() {
            return new Envelope(times.stream().mapToDouble(d -> d).toArray(), values.stream().mapToDouble(d -> d).toArray(),
                    shapes.toArray(new Shape[0]));
        }
    }
}
