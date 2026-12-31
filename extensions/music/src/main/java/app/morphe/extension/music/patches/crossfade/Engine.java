/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import java.util.Random;

import app.morphe.extension.music.crossfade.DeckProcessor;
import app.morphe.extension.music.crossfade.plan.DeckAutomation;
import app.morphe.extension.music.crossfade.plan.Envelope;
import app.morphe.extension.music.crossfade.plan.CubicBezier;
import app.morphe.extension.music.crossfade.plan.TransitionSettings;
import app.morphe.extension.music.settings.Settings;

/** engine settings on this phone, stems swap to bands when too slow */
public final class Engine {
    // adapt picks the engine, this one or the two players of CrossfadePatch
    public static final boolean CHOSEN = Settings.CROSSFADE_ADAPT.get();
    public static final boolean ENABLED = CHOSEN && Settings.CROSSFADE_ENABLED.get();
    // read once, a change waits for restart so no plan gets caught between
    private static final boolean SKIP_INTROS = Settings.CROSSFADE_SKIP_INTROS.get();
    private static final boolean BEAT_MATCH = Settings.CROSSFADE_BEAT_MATCH.get();
    private static final int NEAR_START_SECONDS = 10;
    // two decks separate at once in a transition, on the audio threads
    private static final double MAX_STEM_LOAD = 0.25;

    private static final String PREFS = "morphe_crossfade";
    private static final String STEMS_ON = "stems_on", STEM_LOAD = "stem_load";
    // stem checks since install or update, every launch in the first hour till one passes, then up to STEM_CHECKS
    private static final String STEM_BUILD = "stem_build", STEM_SINCE = "stem_since",
            STEM_COUNT = "stem_checks", STEM_PASSED = "stem_passed";
    private static final int STEM_CHECKS = 5;
    private static final long STEM_HOUR_MS = 60 * 60 * 1000L;
    private static volatile Boolean stemsTooSlow;
    private static volatile boolean checked;
    private static volatile int stops;
    private static final Object MEASURE = new Object();

    private Engine() {
    }

    public static String describe() {
        double load = ENABLED ? storedStemLoad() : Double.NaN;
        return (ENABLED ? "adaptive engine, stems " + (Double.isNaN(load) ? "not checked yet" : load <= MAX_STEM_LOAD ? "on" : "off (bands)")
                : "two player engine (Adapt to each song is off)")
                + ", app " + app.morphe.extension.shared.Utils.getAppVersionName() + ", Android " + android.os.Build.VERSION.SDK_INT;
    }

    public static void prewarm() {
        if (ENABLED && !checked && stemCheckDue()) new Thread(() -> checkStems(false), "crossfade-benchmark").start();
    }

    public static void onActivityStop() {
        stops++;
    }

    public static TransitionSettings plainFade() {
        TransitionSettings s = new TransitionSettings();
        applyPlainFade(s);
        return s;
    }

    private static void applyPlainFade(TransitionSettings s) {
        s.curve = Settings.CROSSFADE_CURVE.get();
        s.setCustomCurve(CubicBezier.parse(Settings.CROSSFADE_CUSTOM_CURVE.get(), s.customCurve()));
    }

    public static TransitionSettings settings() {
        TransitionSettings s = EngineDefaults.settings();
        s.simpleDurationMs = Settings.CROSSFADE_DURATION.get().milliseconds;
        s.skipDurationMs = s.simpleDurationMs;
        applyPlainFade(s);
        if (!SKIP_INTROS) s.entryWindowSeconds = NEAR_START_SECONDS;
        if (!BEAT_MATCH) s.keepSpeed = true;
        if (s.separation == TransitionSettings.Separation.STEMS && (!ENABLED || stemsTooSlow())) {
            s.separation = TransitionSettings.Separation.BANDS;
        }
        return s;
    }

    private static boolean stemsTooSlow() {
        Boolean slow = stemsTooSlow;
        if (slow != null) return slow;
        synchronized (Engine.class) {
            if (stemsTooSlow != null) return stemsTooSlow;
            try {
                android.content.SharedPreferences prefs = prefs();
                if (prefs.contains(STEMS_ON)) {
                    stemsTooSlow = !prefs.getBoolean(STEMS_ON, true);
                    return stemsTooSlow;
                }
            } catch (Throwable e) {
                CrossfadeLog.warn("stem check not read", e);
            }
        }
        checkStems(false);
        slow = stemsTooSlow;
        return slow == null || slow;
    }

    private static String stemBuild() throws Exception {
        android.content.Context context = app.morphe.extension.shared.Utils.getContext();
        return android.os.Build.FINGERPRINT + ":"
                + context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName
                + ":" + EngineDefaults.FEATURES + "/" + EngineDefaults.ANALYSIS;
    }

    private static boolean stemCheckDue() {
        try {
            android.content.SharedPreferences prefs = prefs();
            String build = stemBuild();
            long now = System.currentTimeMillis();
            if (!build.equals(prefs.getString(STEM_BUILD, null))) {
                prefs.edit().putString(STEM_BUILD, build).putLong(STEM_SINCE, now)
                        .putInt(STEM_COUNT, 0).putBoolean(STEM_PASSED, false).apply();
                return true;
            }
            if (prefs.getBoolean(STEM_PASSED, false)) return false;
            long since = now - prefs.getLong(STEM_SINCE, now);
            return (since >= 0 && since < STEM_HOUR_MS) || prefs.getInt(STEM_COUNT, 0) < STEM_CHECKS;
        } catch (Throwable ex) {
            CrossfadeLog.warn("stem check state not read", ex);
            return !checked;
        }
    }

    private static double checkStems(boolean byUser) {
        synchronized (MEASURE) {
            boolean due = stemCheckDue();
            if (!byUser && (checked || (stemsTooSlow != null && !due))) return storedStemLoad();
            int stopsBefore = stops;
            TransitionSettings s = EngineDefaults.settings();
            s.separation = TransitionSettings.Separation.STEMS;
            double load = stemLoad(s);
            if (load > MAX_STEM_LOAD && stops == stopsBefore) {
                final double first = load;
                CrossfadeLog.info(() -> String.format(java.util.Locale.US, "stem load %.0f%% of real time, measuring again", first * 100));
                load = Math.min(load, stemLoad(s));
            }
            if (stops != stopsBefore) {
                CrossfadeLog.info(() -> "stem check dropped, the app left the screen");
                // never checked here, bands for now and check again next start
                synchronized (Engine.class) {
                    if (stemsTooSlow == null) stemsTooSlow = true;
                }
                return Double.NaN;
            }
            boolean on = load <= MAX_STEM_LOAD;
            final double measured = load;
            CrossfadeLog.info(() -> String.format(java.util.Locale.US, "stem load %.0f%% of real time, stems %s",
                    measured * 100, on ? "on" : "off (bands)"));
            Boolean was = null;
            boolean first = false;
            try {
                android.content.SharedPreferences prefs = prefs();
                if (prefs.contains(STEMS_ON)) was = prefs.getBoolean(STEMS_ON, true);
                android.content.SharedPreferences.Editor edit = prefs.edit();
                if (!byUser) {
                    int count = prefs.getInt(STEM_COUNT, 0);
                    first = count == 0;
                    edit.putInt(STEM_COUNT, count + 1);
                }
                if (on) edit.putBoolean(STEM_PASSED, true);
                for (String key : prefs.getAll().keySet()) {
                    if (key.startsWith("stem_load:") || key.startsWith("stem_warning_seen:")) edit.remove(key);
                }
                edit.putBoolean(STEMS_ON, on).putFloat(STEM_LOAD, (float) load).apply();
            } catch (Throwable ex) {
                CrossfadeLog.warn("stem check not kept", ex);
            }
            stemsTooSlow = !on;
            checked = true;
            boolean tell = on ? Boolean.FALSE.equals(was) : first || was == null || was;
            if (tell || (byUser && !on)) {
                if (on) StemWarning.showOn(load);
                else StemWarning.show(load);
            } else if (byUser) {
                StemWarning.toastOn(load);
            }
            return load;
        }
    }

    private static android.content.SharedPreferences prefs() {
        return app.morphe.extension.shared.Utils.getContext()
                .getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE);
    }

    public static double stemSpeed(double load) {
        return load > 0 ? MAX_STEM_LOAD / load : Double.POSITIVE_INFINITY;
    }

    public static double storedStemLoad() {
        try {
            return prefs().getFloat(STEM_LOAD, Float.NaN);
        } catch (Throwable t) {
            CrossfadeLog.warn("stem load not read", t);
            return Double.NaN;
        }
    }

    public static double measureStemsAgain() {
        return checkStems(true);
    }

    private static double stemLoad(TransitionSettings s) {
        final int rate = 48_000, chunk = 1024;
        DeckProcessor p = DeckProcessor.forSettings(rate, 2, s);
        // lane off 1.0 so separation runs the whole second
        p.setAutomation(DeckAutomation.builder().low(Envelope.constant(0.5)).build());
        float[] buffer = new float[chunk * 2];
        Random random = new Random(1);
        long fastest = Long.MAX_VALUE;
        for (int pass = 0; pass < 4; pass++) {
            p.setPositionSeconds(0);
            long start = System.nanoTime();
            for (int done = 0; done < rate; done += chunk) {
                for (int i = 0; i < buffer.length; i++) buffer[i] = random.nextFloat() * 0.5f - 0.25f;
                p.process(buffer, 0, chunk);
            }
            if (pass > 0) fastest = Math.min(fastest, System.nanoTime() - start);
        }
        return fastest / 1e9;
    }
}
