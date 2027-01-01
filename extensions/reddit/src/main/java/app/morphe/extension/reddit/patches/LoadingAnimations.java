/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7389
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.reddit.patches;

import java.util.Locale;

/**
 * Builds Lottie JSON definitions for the expressive page and inline loading animations.
 */
final class LoadingAnimations {

    private static final int PAGE_POINTS = 72;
    private static final double PAGE_MAX_RADIUS = 72.0;
    static final int PAGE_SHAPE_COUNT = 7;
    private static final int PAGE_START_FRAME = 95;
    private static final int PAGE_FRAME_STEP = 3;
    private static final double PAGE_TOTAL_ROTATION = 720.0;

    private static final int INLINE_POINTS = 96;
    private static final double INLINE_BASE_RADIUS = 140.0;
    private static final double INLINE_BUMP_AMPLITUDE = 0.075;
    private static final int INLINE_BUMP_COUNT = 8;

    private static final int CHANNEL_MASK = 0xFF;
    private static final int RED_SHIFT = 16;
    private static final int GREEN_SHIFT = 8;
    private static final double MAX_CHANNEL = 255.0;

    /**
     * Frames the app plays. The arc grows in the first half and shrinks in the second half.
     */
    private static final int INLINE_START_FRAME = 1;
    private static final int INLINE_END_FRAME = 37;
    private static final int INLINE_MIDDLE_FRAME = (INLINE_START_FRAME + INLINE_END_FRAME) / 2;
    /**
     * Length of the shortest arc, in percent of the outline.
     */
    private static final int INLINE_MIN_ARC = 2;

    private static final String EASE_JSON = "\"i\":{\"x\":[0.2],\"y\":[1]},\"o\":{\"x\":[0.4],\"y\":[0]},";

    private static final String TRANSFORM_JSON =
            "{\"ty\":\"tr\",\"p\":{\"a\":0,\"k\":[0,0]},\"a\":{\"a\":0,\"k\":[0,0]},\"s\":{\"a\":0,\"k\":[100,100]},\"r\":{\"a\":0,\"k\":0},\"o\":{\"a\":0,\"k\":100}}";

    private LoadingAnimations() {
    }

    static String pageJson(int color) {
        StringBuilder sb = new StringBuilder(32768);
        sb.append("{\"v\":\"5.7.0\",\"fr\":4.6154,\"ip\":0,\"op\":132,\"w\":240,\"h\":240,\"ddd\":0,\"assets\":[],\"markers\":[],\"layers\":[")
                .append("{\"ddd\":0,\"ind\":1,\"ty\":4,\"nm\":\"Shape Layer 1\",\"sr\":1,\"ks\":{")
                .append("\"o\":{\"a\":0,\"k\":100},\"r\":{\"a\":1,\"k\":[");

        for (int i = 0; i <= PAGE_SHAPE_COUNT; i++) {
            if (i > 0) {
                sb.append(',');
            }
            final int frame = PAGE_START_FRAME + i * PAGE_FRAME_STEP;
            final double degrees = PAGE_TOTAL_ROTATION * i / PAGE_SHAPE_COUNT;
            sb.append('{');
            if (i < PAGE_SHAPE_COUNT) {
                sb.append(EASE_JSON);
            }
            sb.append("\"t\":").append(frame).append(",\"s\":[");
            appendNum(sb, degrees);
            sb.append("]}");
        }

        sb.append("]},\"p\":{\"a\":0,\"k\":[120,120,0]},\"a\":{\"a\":0,\"k\":[0,0,0]},\"s\":{\"a\":0,\"k\":[100,100,100]}},")
                .append("\"shapes\":[{\"ty\":\"gr\",\"nm\":\"Shape\",\"it\":[{\"ty\":\"sh\",\"ks\":{\"a\":1,\"k\":[");

        String[] shapePaths = new String[PAGE_SHAPE_COUNT];
        for (int i = 0; i < PAGE_SHAPE_COUNT; i++) {
            shapePaths[i] = buildPageShapePath(i);
        }

        for (int i = 0; i <= PAGE_SHAPE_COUNT; i++) {
            if (i > 0) {
                sb.append(',');
            }
            final int frame = PAGE_START_FRAME + i * PAGE_FRAME_STEP;
            sb.append("{\"t\":").append(frame).append(",\"s\":[").append(shapePaths[i % PAGE_SHAPE_COUNT]).append(']');
            if (i < PAGE_SHAPE_COUNT) {
                sb.append(",\"i\":{\"x\":0.2,\"y\":1},\"o\":{\"x\":0.4,\"y\":0}");
            }
            sb.append('}');
        }

        sb.append("]}},{\"ty\":\"fl\",\"c\":{\"a\":0,\"k\":");
        appendColor(sb, color);
        sb.append("},\"o\":{\"a\":0,\"k\":100},\"r\":1},")
                .append(TRANSFORM_JSON)
                .append("]}],\"ip\":0,\"op\":132,\"st\":0,\"bm\":0}]}");
        return sb.toString();
    }

    /**
     * The app tints the stroke of this animation, which it finds by the names
     * "Shape Layer 4", "Ellipse 1" and "Stroke 1".
     */
    static String inlineJson() {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("{\"v\":\"5.7.0\",\"fr\":24,\"ip\":").append(INLINE_START_FRAME)
                .append(",\"op\":").append(INLINE_END_FRAME).append(",\"w\":368,\"h\":368,\"ddd\":0,\"assets\":[],\"markers\":[],\"layers\":[")
                .append("{\"ddd\":0,\"ind\":1,\"ty\":4,\"nm\":\"Shape Layer 4\",\"sr\":1,\"ks\":{")
                .append("\"o\":{\"a\":0,\"k\":100},\"r\":{\"a\":0,\"k\":0},")
                .append("\"p\":{\"a\":0,\"k\":[184,184,0]},\"a\":{\"a\":0,\"k\":[0,0,0]},\"s\":{\"a\":0,\"k\":[100,100,100]}},")
                .append("\"shapes\":[{\"ty\":\"gr\",\"nm\":\"Ellipse 1\",\"it\":[{\"ty\":\"sh\",\"ks\":{\"a\":0,\"k\":");

        double[] radii = new double[INLINE_POINTS];
        for (int i = 0; i < INLINE_POINTS; i++) {
            final double angle = 2.0 * Math.PI * i / INLINE_POINTS;
            radii[i] = INLINE_BASE_RADIUS * (1.0 + INLINE_BUMP_AMPLITUDE * Math.cos(INLINE_BUMP_COUNT * angle));
        }
        appendClosedPath(sb, radii);

        sb.append("}},{\"ty\":\"st\",\"nm\":\"Stroke 1\",\"c\":{\"a\":0,\"k\":[0.5,0.5,0.5,1]},\"o\":{\"a\":0,\"k\":100},\"w\":{\"a\":0,\"k\":44},\"lc\":2,\"lj\":2},")
                .append(TRANSFORM_JSON)
                .append("]},{\"ty\":\"tm\",\"nm\":\"Arc\",\"m\":1,\"s\":");
        appendAnimatedValue(sb, EASE_JSON, INLINE_MIDDLE_FRAME, 0, INLINE_END_FRAME, 100 - INLINE_MIN_ARC);
        sb.append(",\"e\":");
        appendAnimatedValue(sb, EASE_JSON, INLINE_START_FRAME, INLINE_MIN_ARC, INLINE_MIDDLE_FRAME, 100);
        sb.append(",\"o\":");
        appendAnimatedValue(sb, "", INLINE_START_FRAME, 0, INLINE_END_FRAME, 360);
        sb.append("}],\"ip\":0,\"op\":").append(INLINE_END_FRAME).append(",\"st\":0,\"bm\":0}]}");
        return sb.toString();
    }

    /**
     * @param easeJson Easing between both values, or an empty string for a constant speed.
     */
    private static void appendAnimatedValue(StringBuilder sb, String easeJson,
                                            int startFrame, int startValue, int endFrame, int endValue) {
        sb.append("{\"a\":1,\"k\":[{").append(easeJson)
                .append("\"t\":").append(startFrame).append(",\"s\":[").append(startValue)
                .append("]},{\"t\":").append(endFrame).append(",\"s\":[").append(endValue)
                .append("]}]}");
    }

    static double[] pageShapeRadii(int shapeIndex, double targetMaxRadius) {
        double[] radii = new double[PAGE_POINTS];
        double maxRadius = 0.0;
        for (int i = 0; i < PAGE_POINTS; i++) {
            final double angle = 2.0 * Math.PI * i / PAGE_POINTS;
            final double r = pageShapeRadius(shapeIndex, angle);
            radii[i] = r;
            if (r > maxRadius) {
                maxRadius = r;
            }
        }
        final double scale = targetMaxRadius / maxRadius;
        for (int i = 0; i < PAGE_POINTS; i++) {
            radii[i] *= scale;
        }
        return radii;
    }

    private static String buildPageShapePath(int shapeIndex) {
        double[] radii = pageShapeRadii(shapeIndex, PAGE_MAX_RADIUS);
        StringBuilder sb = new StringBuilder(3072);
        appendClosedPath(sb, radii);
        return sb.toString();
    }

    private static double pageShapeRadius(int shapeIndex, double angle) {
        switch (shapeIndex) {
            case 0:
                return 1.0 + 0.10 * Math.cos(10.0 * angle);
            case 1:
                return 1.0 + 0.055 * Math.cos(9.0 * angle);
            case 2:
                return 1.0 + 0.06 * Math.cos(5.0 * angle);
            case 3:
                return stadiumRadius(angle - Math.PI / 4.0, 1.0, 0.62);
            case 4:
                return 1.0 + 0.085 * Math.cos(8.0 * angle);
            case 5:
                return 1.0 + 0.12 * Math.cos(4.0 * angle);
            case 6:
                return ellipseRadius(angle + Math.PI / 4.0, 1.0, 0.72);
            default:
                return 1.0;
        }
    }

    private static double stadiumRadius(double phi, double halfLength, double halfWidth) {
        final double d = halfLength - halfWidth;
        final double ux = Math.abs(Math.cos(phi));
        final double uy = Math.abs(Math.sin(phi));
        if (halfWidth * ux <= d * uy) {
            return halfWidth / uy;
        }
        return d * ux + Math.sqrt(halfWidth * halfWidth - d * d * uy * uy);
    }

    private static double ellipseRadius(double phi, double a, double b) {
        return 1.0 / Math.hypot(Math.cos(phi) / a, Math.sin(phi) / b);
    }

    private static void appendClosedPath(StringBuilder sb, double[] radii) {
        final int n = radii.length;
        double[] vx = new double[n];
        double[] vy = new double[n];
        for (int i = 0; i < n; i++) {
            final double angle = 2.0 * Math.PI * i / n;
            vx[i] = radii[i] * Math.cos(angle);
            vy[i] = radii[i] * Math.sin(angle);
        }

        sb.append("{\"i\":[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            final int prev = (i + n - 1) % n;
            final int next = (i + 1) % n;
            appendPoint(sb, -(vx[next] - vx[prev]) / 6.0, -(vy[next] - vy[prev]) / 6.0);
        }
        sb.append("],\"o\":[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            final int prev = (i + n - 1) % n;
            final int next = (i + 1) % n;
            appendPoint(sb, (vx[next] - vx[prev]) / 6.0, (vy[next] - vy[prev]) / 6.0);
        }
        sb.append("],\"v\":[");
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                sb.append(',');
            }
            appendPoint(sb, vx[i], vy[i]);
        }
        sb.append("],\"c\":true}");
    }

    private static void appendPoint(StringBuilder sb, double x, double y) {
        sb.append('[');
        appendNum(sb, x);
        sb.append(',');
        appendNum(sb, y);
        sb.append(']');
    }

    private static void appendColor(StringBuilder sb, int color) {
        final int red = (color >>> RED_SHIFT) & CHANNEL_MASK;
        final int green = (color >>> GREEN_SHIFT) & CHANNEL_MASK;
        final int blue = color & CHANNEL_MASK;
        sb.append('[')
                .append(String.format(Locale.ROOT, "%.3f", red / MAX_CHANNEL))
                .append(',')
                .append(String.format(Locale.ROOT, "%.3f", green / MAX_CHANNEL))
                .append(',')
                .append(String.format(Locale.ROOT, "%.3f", blue / MAX_CHANNEL))
                .append(",1]");
    }

    private static void appendNum(StringBuilder sb, double value) {
        long rounded = Math.round(value * 100.0);
        if (rounded == 0) {
            sb.append('0');
            return;
        }
        if (rounded < 0) {
            sb.append('-');
            rounded = -rounded;
        }
        sb.append(rounded / 100);
        final long frac = rounded % 100;
        if (frac != 0) {
            sb.append('.');
            if (frac < 10) {
                sb.append('0');
            }
            if (frac % 10 == 0) {
                sb.append(frac / 10);
            } else {
                sb.append(frac);
            }
        }
    }
}
