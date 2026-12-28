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
 * Visible tuning variables for lyric visuals, scroll, layout and dynamic background.
 *
 * <p>Stored as a single JSON string in {@code Settings.LYRICS_TUNING_PARAMS}. All numeric
 * parameters default to the values previously hardcoded in the rendering code, so leaving the
 * preference at its default is byte-for-byte identical to the old behaviour. Values are clamped
 * here so a malformed entry can never crash or slow down a draw pass; unknown keys fall back
 * individually to their defaults.
 */
public record LyricsTuningConfig(
        LyricsTuningConfig.Spring spring,
        LyricsTuningConfig.Glow glow,
        LyricsTuningConfig.Gradient gradient,
        LyricsTuningConfig.Scale scale,
        LyricsTuningConfig.Blur blur,
        LyricsTuningConfig.Scroll scroll,
        LyricsTuningConfig.Typography typography,
        LyricsTuningConfig.Layout layout,
        LyricsTuningConfig.Background background
) {

    public static final String DEFAULT_PARAMS_JSON;

    static {
        try {
            DEFAULT_PARAMS_JSON = new JSONObject()
                    .put("spring", Spring.defaults().toJson())
                    .put("glow", Glow.defaults().toJson())
                    .put("gradient", Gradient.defaults().toJson())
                    .put("scale", Scale.defaults().toJson())
                    .put("blur", Blur.defaults().toJson())
                    .put("scroll", Scroll.defaults().toJson())
                    .put("typography", Typography.defaults().toJson())
                    .put("layout", Layout.defaults().toJson())
                    .put("background", Background.defaults().toJson())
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
                Gradient.defaults(), Scale.defaults(), Blur.defaults(), Scroll.defaults(),
                Typography.defaults(), Layout.defaults(), Background.defaults());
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
                    Scale.fromJson(root.optJSONObject("scale")),
                    Blur.fromJson(root.optJSONObject("blur")),
                    Scroll.fromJson(root.optJSONObject("scroll")),
                    Typography.fromJson(root.optJSONObject("typography")),
                    Layout.fromJson(root.optJSONObject("layout")),
                    Background.fromJson(root.optJSONObject("background")));
        } catch (JSONException ex) {
            Logger.printDebug(() -> "Invalid lyrics tuning JSON", ex);
            return defaults();
        }
    }

    private static float clamp(float v, float lo, float hi) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return lo;
        return Math.max(lo, Math.min(hi, v));
    }

    private static int clampInt(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static long clampLong(long v, long lo, long hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static float clampedFloat(JSONObject o, String name, float defaultValue, float lo, float hi) {
        return clamp((float) o.optDouble(name, defaultValue), lo, hi);
    }

    private static int clampedInt(JSONObject o, String name, int defaultValue, int lo, int hi) {
        return clampInt(o.optInt(name, defaultValue), lo, hi);
    }

    private static long clampedLong(JSONObject o, String name, long defaultValue, long lo, long hi) {
        return clampLong(o.optLong(name, defaultValue), lo, hi);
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

    // ---------------------------------------------------------------- Spring
    public record Spring(
            float zetaDefault, float zetaTight, float zetaWide,
            float relaxZeta, float relaxBoost, float relaxMaxZeta,
            float maxGapMs, float settleRatio,
            int maxStaggerSteps, float relaxUpwardFactor
    ) {
        public static Spring defaults() {
            return new Spring(0.78f, 0.85f, 0.73f, 0.80f, 0.05f, 0.95f,
                    2500f, 1.5f, 12, 0.5f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("zetaDefault", zetaDefault).put("zetaTight", zetaTight)
                    .put("zetaWide", zetaWide).put("relaxZeta", relaxZeta)
                    .put("relaxBoost", relaxBoost).put("relaxMaxZeta", relaxMaxZeta)
                    .put("maxGapMs", maxGapMs).put("settleRatio", settleRatio)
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
                    Utils.clamp(o.optInt("maxStaggerSteps", d.maxStaggerSteps), 1, 32),
                    clampedFloat(o, "relaxUpwardFactor", d.relaxUpwardFactor, 0.1f, 1f));
        }
    }

    // ---------------------------------------------------------------- Glow
    public record Glow(
            float blurRadiusEm, float elevationEm, float extraPaddingEm,
            float emphasisLiftEm, float emphasisRiseEm, float emphasisShiftEm,
            float emphasisScaleGain, float glowPeakOpacity
    ) {
        public static Glow defaults() {
            return new Glow(0.10f, 0.05f, 0.40f, 0.05f, 0.035f, 0.05f, 0.1f, 0.8f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("blurRadiusEm", blurRadiusEm).put("elevationEm", elevationEm)
                    .put("extraPaddingEm", extraPaddingEm)
                    .put("emphasisLiftEm", emphasisLiftEm).put("emphasisRiseEm", emphasisRiseEm)
                    .put("emphasisShiftEm", emphasisShiftEm)
                    .put("emphasisScaleGain", emphasisScaleGain)
                    .put("glowPeakOpacity", glowPeakOpacity);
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
                    clampedFloat(o, "glowPeakOpacity", d.glowPeakOpacity, 0f, 1f));
        }
    }

    // --------------------------------------------------------------- Gradient
    public record Gradient(float[] stops, float wipeWidthEm, float featherDp, float featherEm) {
        public static Gradient defaults() {
            return new Gradient(new float[]{0f, 0.1f, 0.9f, 1f}, 1f, 6f, 0.30f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("stops", toJsonArray(stops)).put("wipeWidthEm", wipeWidthEm)
                    .put("featherDp", featherDp).put("featherEm", featherEm);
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
                    clampedFloat(o, "featherEm", d.featherEm, 0.05f, 1f));
        }
    }

    // ----------------------------------------------------------------- Scale
    public record Scale(
            float activeLine, float inactiveLine, float inactiveAlpha, float browseAlpha,
            float[] spotlightAlphas, float[] spotlightScales,
            float emphasisScaleGain
    ) {
        public static Scale defaults() {
            return new Scale(1.0f, 0.93f, 0.35f, 0.60f,
                    new float[]{0.35f, 0.28f, 0.20f, 0.14f, 0.10f},
                    new float[]{0.97f, 0.97f, 0.93f, 0.93f, 0.90f, 0.85f},
                    0.1f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("activeLine", activeLine).put("inactiveLine", inactiveLine)
                    .put("inactiveAlpha", inactiveAlpha).put("browseAlpha", browseAlpha)
                    .put("spotlightAlphas", toJsonArray(spotlightAlphas))
                    .put("spotlightScales", toJsonArray(spotlightScales))
                    .put("emphasisScaleGain", emphasisScaleGain);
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
                    clampedFloat(o, "emphasisScaleGain", d.emphasisScaleGain, 0f, 0.5f));
        }
    }

    /** Inactive line blur; {@code maxDistanceLines = 0} blurs every visible inactive line. */
    public record Blur(
            int maxDistanceLines, float nearBlurEm, float farBlurEm, long animationDurationMs
    ) {
        public static Blur defaults() {
            return new Blur(10, 0.035f, 0.070f, 300L);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("maxDistanceLines", maxDistanceLines)
                    .put("nearBlurEm", nearBlurEm).put("farBlurEm", farBlurEm)
                    .put("animationDurationMs", animationDurationMs);
        }

        static Blur fromJson(JSONObject o) {
            Blur d = defaults();
            if (o == null) return d;
            return new Blur(
                    clampedInt(o, "maxDistanceLines", d.maxDistanceLines, 0, 30),
                    clampedFloat(o, "nearBlurEm", d.nearBlurEm, 0f, 0.2f),
                    clampedFloat(o, "farBlurEm", d.farBlurEm, 0f, 0.3f),
                    clampedLong(o, "animationDurationMs", d.animationDurationMs, 0L, 1500L));
        }
    }

    public record Scroll(
            float anchorRatio, float hidePlayedAnchorRatio, long manualPauseMs,
            long lookAheadMs, long highlightLookAheadMs, long scrollLookAheadMaxMs,
            long plainScrollMinMs, long plainScrollMaxMs, long forcedScrollMs,
            float farJumpViewports, long suppressTailMs, long flipDurationMs
    ) {
        public static Scroll defaults() {
            return new Scroll(0.16f, 0.45f, 5000L, 350L, 190L, 500L,
                    250L, 400L, 500L, 2.0f, 250L, 400L);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("anchorRatio", anchorRatio)
                    .put("hidePlayedAnchorRatio", hidePlayedAnchorRatio)
                    .put("manualPauseMs", manualPauseMs)
                    .put("lookAheadMs", lookAheadMs)
                    .put("highlightLookAheadMs", highlightLookAheadMs)
                    .put("scrollLookAheadMaxMs", scrollLookAheadMaxMs)
                    .put("plainScrollMinMs", plainScrollMinMs)
                    .put("plainScrollMaxMs", plainScrollMaxMs)
                    .put("forcedScrollMs", forcedScrollMs)
                    .put("farJumpViewports", farJumpViewports)
                    .put("suppressTailMs", suppressTailMs)
                    .put("flipDurationMs", flipDurationMs);
        }

        static Scroll fromJson(JSONObject o) {
            Scroll d = defaults();
            if (o == null) return d;
            long min = clampedLong(o, "plainScrollMinMs", d.plainScrollMinMs, 50L, 1000L);
            long max = clampedLong(o, "plainScrollMaxMs", d.plainScrollMaxMs, 100L, 1500L);
            if (max < min) max = min;
            long lookAhead = clampedLong(o, "lookAheadMs", d.lookAheadMs, 0L, 1500L);
            long highlight = clampedLong(o, "highlightLookAheadMs", d.highlightLookAheadMs, 0L, 1000L);
            long lookAheadMax = clampedLong(o, "scrollLookAheadMaxMs", d.scrollLookAheadMaxMs, 0L, 2000L);
            if (lookAheadMax < lookAhead) lookAheadMax = lookAhead;
            if (lookAheadMax < highlight) lookAheadMax = highlight;
            return new Scroll(
                    clampedFloat(o, "anchorRatio", d.anchorRatio, 0.05f, 0.60f),
                    clampedFloat(o, "hidePlayedAnchorRatio", d.hidePlayedAnchorRatio, 0.10f, 0.80f),
                    clampedLong(o, "manualPauseMs", d.manualPauseMs, 0L, 30000L),
                    lookAhead, highlight, lookAheadMax,
                    min, max,
                    clampedLong(o, "forcedScrollMs", d.forcedScrollMs, 100L, 2000L),
                    clampedFloat(o, "farJumpViewports", d.farJumpViewports, 1.0f, 5.0f),
                    clampedLong(o, "suppressTailMs", d.suppressTailMs, 0L, 1000L),
                    clampedLong(o, "flipDurationMs", d.flipDurationMs, 100L, 1500L));
        }
    }

    public record Typography(
            float translationRelativeSize, float mainLineSpacing,
            long highlightFadeMs, long secondaryExpandMs, long lineVisibilityMs,
            float secondarySpacingDp, float backgroundTextSizeFactor,
            float sectionTagTextSizeFactor, float sectionDotInsetFactor
    ) {
        public static Typography defaults() {
            return new Typography(0.70f, 1.22f, 320L, 400L, 250L, 8f, 0.70f, 0.42f, 0.18f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("translationRelativeSize", translationRelativeSize)
                    .put("mainLineSpacing", mainLineSpacing)
                    .put("highlightFadeMs", highlightFadeMs)
                    .put("secondaryExpandMs", secondaryExpandMs)
                    .put("lineVisibilityMs", lineVisibilityMs)
                    .put("secondarySpacingDp", secondarySpacingDp)
                    .put("backgroundTextSizeFactor", backgroundTextSizeFactor)
                    .put("sectionTagTextSizeFactor", sectionTagTextSizeFactor)
                    .put("sectionDotInsetFactor", sectionDotInsetFactor);
        }

        static Typography fromJson(JSONObject o) {
            Typography d = defaults();
            if (o == null) return d;
            return new Typography(
                    clampedFloat(o, "translationRelativeSize", d.translationRelativeSize, 0.4f, 1f),
                    clampedFloat(o, "mainLineSpacing", d.mainLineSpacing, 1.0f, 1.8f),
                    clampedLong(o, "highlightFadeMs", d.highlightFadeMs, 50L, 1500L),
                    clampedLong(o, "secondaryExpandMs", d.secondaryExpandMs, 50L, 1500L),
                    clampedLong(o, "lineVisibilityMs", d.lineVisibilityMs, 50L, 1500L),
                    clampedFloat(o, "secondarySpacingDp", d.secondarySpacingDp, 0f, 24f),
                    clampedFloat(o, "backgroundTextSizeFactor", d.backgroundTextSizeFactor, 0.4f, 1f),
                    clampedFloat(o, "sectionTagTextSizeFactor", d.sectionTagTextSizeFactor, 0.2f, 0.8f),
                    clampedFloat(o, "sectionDotInsetFactor", d.sectionDotInsetFactor, 0f, 0.5f));
        }
    }

    public record Layout(
            float gapTargetHeightDp, float gapDotRadiusDp, float gapDotGapDp,
            float sectionClearanceDp, float fitMinScaleX, float fitMinLetterSpacingEm,
            int orphanMaxChars, int narrowButtonRowWidthDp
    ) {
        public static Layout defaults() {
            return new Layout(44f, 5.0f, 8.5f, 10f, 0.85f, -0.05f, 2, 320);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("gapTargetHeightDp", gapTargetHeightDp)
                    .put("gapDotRadiusDp", gapDotRadiusDp)
                    .put("gapDotGapDp", gapDotGapDp)
                    .put("sectionClearanceDp", sectionClearanceDp)
                    .put("fitMinScaleX", fitMinScaleX)
                    .put("fitMinLetterSpacingEm", fitMinLetterSpacingEm)
                    .put("orphanMaxChars", orphanMaxChars)
                    .put("narrowButtonRowWidthDp", narrowButtonRowWidthDp);
        }

        static Layout fromJson(JSONObject o) {
            Layout d = defaults();
            if (o == null) return d;
            return new Layout(
                    clampedFloat(o, "gapTargetHeightDp", d.gapTargetHeightDp, 20f, 80f),
                    clampedFloat(o, "gapDotRadiusDp", d.gapDotRadiusDp, 2f, 12f),
                    clampedFloat(o, "gapDotGapDp", d.gapDotGapDp, 2f, 20f),
                    clampedFloat(o, "sectionClearanceDp", d.sectionClearanceDp, 0f, 30f),
                    clampedFloat(o, "fitMinScaleX", d.fitMinScaleX, 0.6f, 1f),
                    clampedFloat(o, "fitMinLetterSpacingEm", d.fitMinLetterSpacingEm, -0.15f, 0f),
                    clampedInt(o, "orphanMaxChars", d.orphanMaxChars, 0, 6),
                    clampedInt(o, "narrowButtonRowWidthDp", d.narrowButtonRowWidthDp, 240, 600));
        }
    }

    public record Background(
            int blurRadiusX, int blurRadiusY, long frameIntervalMs,
            long artworkTransitionMs, float rotationPower,
            float beatAttackSpeed, float beatDecaySpeed, float visualizerPulseDecay
    ) {
        public static Background defaults() {
            return new Background(2, 4, 50L, 1000L, 0.8f, 12.0f, 2.0f, 0.85f);
        }

        JSONObject toJson() throws JSONException {
            return new JSONObject()
                    .put("blurRadiusX", blurRadiusX).put("blurRadiusY", blurRadiusY)
                    .put("frameIntervalMs", frameIntervalMs)
                    .put("artworkTransitionMs", artworkTransitionMs)
                    .put("rotationPower", rotationPower)
                    .put("beatAttackSpeed", beatAttackSpeed)
                    .put("beatDecaySpeed", beatDecaySpeed)
                    .put("visualizerPulseDecay", visualizerPulseDecay);
        }

        static Background fromJson(JSONObject o) {
            Background d = defaults();
            if (o == null) return d;
            return new Background(
                    clampedInt(o, "blurRadiusX", d.blurRadiusX, 0, 12),
                    clampedInt(o, "blurRadiusY", d.blurRadiusY, 0, 12),
                    clampedLong(o, "frameIntervalMs", d.frameIntervalMs, 16L, 150L),
                    clampedLong(o, "artworkTransitionMs", d.artworkTransitionMs, 100L, 3000L),
                    clampedFloat(o, "rotationPower", d.rotationPower, 0f, 3.0f),
                    clampedFloat(o, "beatAttackSpeed", d.beatAttackSpeed, 1f, 40f),
                    clampedFloat(o, "beatDecaySpeed", d.beatDecaySpeed, 0.2f, 15f),
                    clampedFloat(o, "visualizerPulseDecay", d.visualizerPulseDecay, 0.5f, 0.99f));
        }
    }
}
