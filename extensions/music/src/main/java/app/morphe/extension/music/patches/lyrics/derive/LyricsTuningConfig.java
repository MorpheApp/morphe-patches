/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/5451
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.lyrics.derive;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import app.morphe.extension.shared.Logger;
import app.morphe.extension.shared.Utils;

/**
 * Hidden tuning variables for lyric visuals (spring, glow, gradient stops, scale).
 *
 * <p>Stored as a single JSON string in {@code Settings.LYRICS_TUNING_PARAMS}. All numeric
 * parameters default to the values previously hardcoded in the rendering code, so leaving the
 * preference at its default is byte-for-byte identical to the old behaviour. Values are clamped
 * here so a malformed entry can never crash a draw pass.
 */
public record LyricsTuningConfig(
        LyricsTuningConfig.Spring spring,
        LyricsTuningConfig.Glow glow,
        LyricsTuningConfig.Gradient gradient,
        LyricsTuningConfig.Scale scale
) {

    public static final String DEFAULT_PARAMS_JSON;

    static {
        try {
            DEFAULT_PARAMS_JSON = new JSONObject()
                    .put("spring", Spring.defaults().toJson())
                    .put("glow", Glow.defaults().toJson())
                    .put("gradient", Gradient.defaults().toJson())
                    .put("scale", Scale.defaults().toJson())
                    .toString();
        } catch (JSONException e) {
            throw new RuntimeException(e);
        }
    }

    private static final int MIN_SPOTLIGHT_VALUES = 4;
    private static final int MAX_SPOTLIGHT_VALUES = 6;

    private static volatile LyricsTuningConfig cached = defaults();
    private static volatile long revision = 0L;

    public static LyricsTuningConfig get() {
        return cached;
    }

    public static long revision() {
        return revision;
    }

    public static LyricsTuningConfig defaults() {
        return new LyricsTuningConfig(Spring.defaults(), Glow.defaults(),
                Gradient.defaults(), Scale.defaults());
    }

    public static synchronized void reload(String json) {
        cached = fromJson(json);
        revision++;
    }

    public static LyricsTuningConfig fromJson(String json) {
        if (json == null || json.trim().isEmpty()) {
            return defaults();
        }
        try {
            JSONObject root = new JSONObject(json.trim());
            return new LyricsTuningConfig(
                    Spring.fromJson(root.optJSONObject("spring")),
                    Glow.fromJson(root.optJSONObject("glow")),
                    Gradient.fromJson(root.optJSONObject("gradient")),
                    Scale.fromJson(root.optJSONObject("scale")));
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Invalid lyrics tuning JSON", ex);
            return defaults();
        }
    }

    private static float clamp(float v, float lo, float hi) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return lo;
        return Math.max(lo, Math.min(hi, v));
    }

    private static float clampedFloat(JSONObject o, String name, float defaultValue, float lo, float hi) {
        return clamp((float) o.optDouble(name, defaultValue), lo, hi);
    }

    /**
     * @return The first values of the array, or the default if it has too few values or one is not a number.
     */
    private static float[] clampedFloats(JSONObject o, String name, float[] defaultValues, float lo, float hi) {
        JSONArray array = o.optJSONArray(name);
        if (array == null || array.length() < MIN_SPOTLIGHT_VALUES) return defaultValues;

        float[] values = new float[Math.min(array.length(), MAX_SPOTLIGHT_VALUES)];
        for (int i = 0; i < values.length; i++) {
            final float value = (float) array.optDouble(i, Double.NaN);
            if (Float.isNaN(value)) return defaultValues;
            values[i] = clamp(value, lo, hi);
        }
        return values;
    }

    private static JSONArray toJsonArray(float[] values) throws JSONException {
        JSONArray array = new JSONArray();
        for (float value : values) array.put(value);
        return array;
    }

    private static long clamp(long v, long lo, long hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    // ---------------------------------------------------------------- Spring
    public record Spring(
            float zetaDefault, float zetaTight, float zetaWide,
            float relaxZeta, float relaxBoost, float relaxMaxZeta,
            float maxGapMs, float settleRatio,
            float riseX1, float riseX2, float riseX3, float riseX4,
            int maxStaggerSteps, float relaxUpwardFactor
    ) {
        public static Spring defaults() {
            return new Spring(0.78f, 0.85f, 0.73f, 0.80f, 0.05f, 0.95f,
                    2500f, 1.5f, 0.41f, 0f, 0.12f, 0.99f, 12, 0.5f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("zetaDefault", zetaDefault).put("zetaTight", zetaTight)
                    .put("zetaWide", zetaWide).put("relaxZeta", relaxZeta)
                    .put("relaxBoost", relaxBoost).put("relaxMaxZeta", relaxMaxZeta)
                    .put("maxGapMs", maxGapMs).put("settleRatio", settleRatio)
                    .put("riseX1", riseX1).put("riseX2", riseX2)
                    .put("riseX3", riseX3).put("riseX4", riseX4)
                    .put("maxStaggerSteps", maxStaggerSteps)
                    .put("relaxUpwardFactor", relaxUpwardFactor);
        }

        static Spring fromJson(JSONObject o) {
            Spring d = defaults();
            if (o == null) return d;
            return new Spring(
                    clampedFloat(o, "zetaDefault", d.zetaDefault, 0.01f, 0.99f),
                    clampedFloat(o, "zetaTight", d.zetaTight, 0.01f, 0.99f),
                    clampedFloat(o, "zetaWide", d.zetaWide, 0.01f, 0.99f),
                    clampedFloat(o, "relaxZeta", d.relaxZeta, 0.01f, 0.99f),
                    clampedFloat(o, "relaxBoost", d.relaxBoost, 0f, 0.2f),
                    clampedFloat(o, "relaxMaxZeta", d.relaxMaxZeta, 0.01f, 0.99f),
                    clampedFloat(o, "maxGapMs", d.maxGapMs, 100f, 10000f),
                    clampedFloat(o, "settleRatio", d.settleRatio, 0.2f, 4f),
                    clampedFloat(o, "riseX1", d.riseX1, 0f, 1f),
                    clampedFloat(o, "riseX2", d.riseX2, 0f, 1f),
                    clampedFloat(o, "riseX3", d.riseX3, 0f, 1f),
                    clampedFloat(o, "riseX4", d.riseX4, 0f, 1f),
                    Utils.clamp(o.optInt("maxStaggerSteps", d.maxStaggerSteps), 1, 32),
                    clampedFloat(o, "relaxUpwardFactor", d.relaxUpwardFactor, 0.1f, 1f));
        }
    }

    // ---------------------------------------------------------------- Glow
    public record Glow(
            float blurRadiusEm, float elevationEm, float extraPaddingEm,
            float emphasisLiftEm, float emphasisRiseEm, float emphasisShiftEm,
            float emphasisScaleGain, float glowPeakOpacity, float glowTailOpacity,
            float glowReleaseOpacity, float glowFinalOpacity,
            float omegaColor, float omegaSimple,
            float finishXMs, float finishAlphaMs,
            float maskRasterScale, float glowRasterScale,
            float maxMaskSidePx, long prewarmBudgetNs,
            float charShadowIntensityMax
    ) {
        public static Glow defaults() {
            return new Glow(0.10f, 0.05f, 0.40f, 0.05f, 0.035f, 0.05f, 0.1f,
                    0.8f, 0.2f, 0.7f, 0.3f, 14.0f, 11.5f, 180f, 240f,
                    1.25f, 0.75f, 2048f, 1_500_000L, 0.45f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("blurRadiusEm", blurRadiusEm).put("elevationEm", elevationEm)
                    .put("extraPaddingEm", extraPaddingEm)
                    .put("emphasisLiftEm", emphasisLiftEm).put("emphasisRiseEm", emphasisRiseEm)
                    .put("emphasisShiftEm", emphasisShiftEm).put("emphasisScaleGain", emphasisScaleGain)
                    .put("glowPeakOpacity", glowPeakOpacity).put("glowTailOpacity", glowTailOpacity)
                    .put("glowReleaseOpacity", glowReleaseOpacity).put("glowFinalOpacity", glowFinalOpacity)
                    .put("omegaColor", omegaColor).put("omegaSimple", omegaSimple)
                    .put("finishXMs", finishXMs).put("finishAlphaMs", finishAlphaMs)
                    .put("maskRasterScale", maskRasterScale).put("glowRasterScale", glowRasterScale)
                    .put("maxMaskSidePx", maxMaskSidePx).put("prewarmBudgetNs", prewarmBudgetNs)
                    .put("charShadowIntensityMax", charShadowIntensityMax);
        }

        static Glow fromJson(JSONObject o) {
            Glow d = defaults();
            if (o == null) return d;
            return new Glow(
                    clampedFloat(o, "blurRadiusEm", d.blurRadiusEm, 0f, 0.5f),
                    clampedFloat(o, "elevationEm", d.elevationEm, 0f, 0.2f),
                    clampedFloat(o, "extraPaddingEm", d.extraPaddingEm, 0f, 1f),
                    clampedFloat(o, "emphasisLiftEm", d.emphasisLiftEm, 0f, 0.3f),
                    clampedFloat(o, "emphasisRiseEm", d.emphasisRiseEm, 0f, 0.3f),
                    clampedFloat(o, "emphasisShiftEm", d.emphasisShiftEm, 0f, 0.3f),
                    clampedFloat(o, "emphasisScaleGain", d.emphasisScaleGain, 0f, 0.5f),
                    clampedFloat(o, "glowPeakOpacity", d.glowPeakOpacity, 0f, 1f),
                    clampedFloat(o, "glowTailOpacity", d.glowTailOpacity, 0f, 1f),
                    clampedFloat(o, "glowReleaseOpacity", d.glowReleaseOpacity, 0f, 1f),
                    clampedFloat(o, "glowFinalOpacity", d.glowFinalOpacity, 0f, 1f),
                    clampedFloat(o, "omegaColor", d.omegaColor, 1f, 50f),
                    clampedFloat(o, "omegaSimple", d.omegaSimple, 1f, 50f),
                    clampedFloat(o, "finishXMs", d.finishXMs, 40f, 2000f),
                    clampedFloat(o, "finishAlphaMs", d.finishAlphaMs, 40f, 2000f),
                    clampedFloat(o, "maskRasterScale", d.maskRasterScale, 0.5f, 2f),
                    clampedFloat(o, "glowRasterScale", d.glowRasterScale, 0.5f, 2f),
                    clampedFloat(o, "maxMaskSidePx", d.maxMaskSidePx, 512f, 4096f),
                    clamp(o.optLong("prewarmBudgetNs", d.prewarmBudgetNs), 100_000L, 10_000_000L),
                    clampedFloat(o, "charShadowIntensityMax", d.charShadowIntensityMax, 0f, 1f));
        }
    }

    // --------------------------------------------------------------- Gradient
    public record Gradient(float[] stops, float wipeWidthEm, float featherDp, float featherEm,
                           float romanSubWidthRatio) {
        public static Gradient defaults() {
            return new Gradient(new float[]{0f, 0.1f, 0.9f, 1f}, 1f, 6f, 0.30f, 0.7f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("stops", toJsonArray(stops)).put("wipeWidthEm", wipeWidthEm)
                    .put("featherDp", featherDp).put("featherEm", featherEm)
                    .put("romanSubWidthRatio", romanSubWidthRatio);
        }

        static Gradient fromJson(JSONObject o) {
            Gradient d = defaults();
            if (o == null) return d;
            float[] stops = d.stops;
            JSONArray arr = o.optJSONArray("stops");
            if (arr != null && arr.length() >= 2) {
                int n = Math.min(arr.length(), 6);
                float[] tmp = new float[n];
                float prev = 0f;
                boolean ok = true;
                for (int i = 0; i < n; i++) {
                    float raw = (float) arr.optDouble(i, Double.NaN);
                    if (Float.isNaN(raw)) { ok = false; break; }
                    float v = clamp(raw, 0f, 1f);
                    if (i > 0 && v < prev + 0.01f) { ok = false; break; }
                    tmp[i] = v;
                    prev = v;
                }
                if (ok) stops = tmp;
            }
            if (stops[0] != 0f) stops[0] = 0f;
            if (stops[stops.length - 1] != 1f) stops[stops.length - 1] = 1f;
            return new Gradient(
                    stops,
                    clampedFloat(o, "wipeWidthEm", d.wipeWidthEm, 0.2f, 3f),
                    clampedFloat(o, "featherDp", d.featherDp, 1f, 32f),
                    clampedFloat(o, "featherEm", d.featherEm, 0.05f, 1f),
                    clampedFloat(o, "romanSubWidthRatio", d.romanSubWidthRatio, 0.3f, 1f));
        }
    }

    // ----------------------------------------------------------------- Scale
    public record Scale(
            float activeLine, float inactiveLine, float inactiveAlpha, float browseAlpha,
            float[] spotlightAlphas, float[] spotlightScales,
            float secondaryClosed, float regionClosed, float regionSlide,
            float emphasisScaleGain, float coverZoom,
            float gapEnterScale, float gapPeakScale, float gapBreathAmp,
            float gapDotRadiusDp
    ) {
        public static Scale defaults() {
            return new Scale(1.0f, 0.93f, 0.35f, 0.60f,
                    new float[]{0.35f, 0.28f, 0.20f, 0.14f, 0.10f},
                    new float[]{0.97f, 0.97f, 0.93f, 0.93f, 0.90f, 0.85f},
                    0.80f, 0.80f, 0.35f, 0.1f, 1.06f, 0.58f, 1.18f, 0.10f, 5.0f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("activeLine", activeLine).put("inactiveLine", inactiveLine)
                    .put("inactiveAlpha", inactiveAlpha).put("browseAlpha", browseAlpha)
                    .put("spotlightAlphas", toJsonArray(spotlightAlphas))
                    .put("spotlightScales", toJsonArray(spotlightScales))
                    .put("secondaryClosed", secondaryClosed).put("regionClosed", regionClosed)
                    .put("regionSlide", regionSlide).put("emphasisScaleGain", emphasisScaleGain)
                    .put("coverZoom", coverZoom).put("gapEnterScale", gapEnterScale)
                    .put("gapPeakScale", gapPeakScale).put("gapBreathAmp", gapBreathAmp)
                    .put("gapDotRadiusDp", gapDotRadiusDp);
        }

        static Scale fromJson(JSONObject o) {
            Scale d = defaults();
            if (o == null) return d;
            float[] alphas = clampedFloats(o, "spotlightAlphas", d.spotlightAlphas, 0f, 1f);
            float[] scales = clampedFloats(o, "spotlightScales", d.spotlightScales, 0.5f, 1.3f);
            return new Scale(
                    clampedFloat(o, "activeLine", d.activeLine, 0.5f, 1.3f),
                    clampedFloat(o, "inactiveLine", d.inactiveLine, 0.5f, 1.3f),
                    clampedFloat(o, "inactiveAlpha", d.inactiveAlpha, 0f, 1f),
                    clampedFloat(o, "browseAlpha", d.browseAlpha, 0f, 1f),
                    alphas, scales,
                    clampedFloat(o, "secondaryClosed", d.secondaryClosed, 0.5f, 1.3f),
                    clampedFloat(o, "regionClosed", d.regionClosed, 0.5f, 1.3f),
                    clampedFloat(o, "regionSlide", d.regionSlide, 0f, 1f),
                    clampedFloat(o, "emphasisScaleGain", d.emphasisScaleGain, 0f, 0.5f),
                    clampedFloat(o, "coverZoom", d.coverZoom, 1f, 1.3f),
                    clampedFloat(o, "gapEnterScale", d.gapEnterScale, 0.3f, 1f),
                    clampedFloat(o, "gapPeakScale", d.gapPeakScale, 1f, 1.5f),
                    clampedFloat(o, "gapBreathAmp", d.gapBreathAmp, 0f, 0.3f),
                    clampedFloat(o, "gapDotRadiusDp", d.gapDotRadiusDp, 2f, 12f));
        }
    }
}
