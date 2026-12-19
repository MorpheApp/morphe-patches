/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/6697
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches;

import androidx.annotation.Nullable;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.List;

/**
 * Settings of the Sound Studio effects. Saved as JSON, which Ask Music also uses to change them.
 * <p>
 * A profile is not changed after {@link SoundFxEngine} applies it, so the audio thread can read it
 * without locks. Change a {@link #copy()} instead.
 */
public final class SoundFxProfile {

    public static final int BAND_COUNT = 10;
    /** Center frequencies of the equalizer bands, in Hz. */
    static final int[] BAND_FREQUENCIES = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    public static final String[] BAND_LABELS = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};

    public static final float MAX_EQ_DB = 12f;
    public static final float MAX_BASS_DB = 12f;
    public static final float MIN_SPEED = 0.5f;
    public static final float MAX_SPEED = 2.0f;
    public static final float MIN_TURNS_PER_MINUTE = 1f;
    public static final float MAX_TURNS_PER_MINUTE = 20f;
    public static final int MAX_PERCENT = 100;

    public static final int EIGHT_D_MODE_ROUND = 0;
    public static final int EIGHT_D_MODE_EAR_TO_EAR = 1;

    private static final int DEFAULT_ROOM_PERCENT = 50;
    private static final int DEFAULT_PANORAMIC_WIDTH_PERCENT = 65;
    private static final int DEFAULT_EIGHT_D_AMOUNT_PERCENT = 100;
    private static final float DEFAULT_TURNS_PER_MINUTE = 6f;
    private static final int DEFAULT_EIGHT_D_HEIGHT_PERCENT = 30;

    /** Changes below this are inaudible, and the filter is turned off. */
    private static final float NEUTRAL_DB = 0.05f;

    public static final String PRESET_FLAT = "Flat";
    public static final String PRESET_CUSTOM = "Custom";
    /** Not a preset of its own: turns on 8D on top of the current preset. */
    public static final String PRESET_8D = "8D";

    /** Presets in the order they are shown. The names are also used by Ask Music. */
    public static final List<String> PRESETS = List.of(
            PRESET_CUSTOM, PRESET_FLAT, "Beat blast", "Panoramic 360°", "Hi-Fi Live", "Clear Vocal", "Mega Bass",
            "Bass boost", "DJ Club", "Vinyl", "Jazz", "Pop", "Rock", "CRL",
            "Slowed + reverb", "Nightcore", PRESET_8D
    );

    public boolean enabled;
    public String preset = PRESET_FLAT;
    public final float[] eqDb = new float[BAND_COUNT];
    public float bassDb;
    public int reverbPct;
    public int drivePct;
    public int roomPct = DEFAULT_ROOM_PERCENT;
    public float speed = 1f;
    public boolean pitchFollows = true;

    public boolean panoramic360;
    public int panoramicWidthPct = DEFAULT_PANORAMIC_WIDTH_PERCENT;
    public int megaBassPct;
    public int vocalClarityPct;
    public int beatBlastPct;

    public boolean eightDEnabled;
    public int eightDMode = EIGHT_D_MODE_ROUND;
    public int eightDAmountPct = DEFAULT_EIGHT_D_AMOUNT_PERCENT;
    public float eightDTurnsPerMin = DEFAULT_TURNS_PER_MINUTE;
    public int eightDHeightPct = DEFAULT_EIGHT_D_HEIGHT_PERCENT;
    public boolean eightDBassCenter = true;
    public boolean eightDReverse;

    @Nullable
    private SoundFxProfile savedCustom;

    /**
     * Set by {@link SoundFxEngine} when the profile is applied. A processor recalculates
     * its filters when this changes.
     */
    int generation = -1;

    private static void copyFields(SoundFxProfile dst, SoundFxProfile src) {
        dst.enabled = src.enabled;
        dst.preset = src.preset;
        System.arraycopy(src.eqDb, 0, dst.eqDb, 0, BAND_COUNT);
        dst.bassDb = src.bassDb;
        dst.reverbPct = src.reverbPct;
        dst.drivePct = src.drivePct;
        dst.roomPct = src.roomPct;
        dst.speed = src.speed;
        dst.pitchFollows = src.pitchFollows;
        dst.panoramic360 = src.panoramic360;
        dst.panoramicWidthPct = src.panoramicWidthPct;
        dst.megaBassPct = src.megaBassPct;
        dst.vocalClarityPct = src.vocalClarityPct;
        dst.beatBlastPct = src.beatBlastPct;
        dst.eightDEnabled = src.eightDEnabled;
        dst.eightDMode = src.eightDMode;
        dst.eightDAmountPct = src.eightDAmountPct;
        dst.eightDTurnsPerMin = src.eightDTurnsPerMin;
        dst.eightDHeightPct = src.eightDHeightPct;
        dst.eightDBassCenter = src.eightDBassCenter;
        dst.eightDReverse = src.eightDReverse;
    }

    public SoundFxProfile copy() {
        SoundFxProfile p = new SoundFxProfile();
        copyFields(p, this);
        p.savedCustom = savedCustom;
        return p;
    }

    /**
     * @return If the effects are on and change the audio. Speed is not an effect of the audio,
     *         as the player changes it.
     */
    public boolean changesAudio() {
        if (!enabled) return false;
        for (float db : eqDb) {
            if (Math.abs(db) >= NEUTRAL_DB) return true;
        }
        return bassDb >= NEUTRAL_DB || reverbPct > 0 || drivePct > 0
                || (panoramic360 && panoramicWidthPct > 0)
                || megaBassPct > 0 || vocalClarityPct > 0 || beatBlastPct > 0
                || (eightDEnabled && eightDAmountPct > 0);
    }

    /**
     * @return The speed the player uses with these settings.
     */
    public float effectiveSpeed() {
        return enabled ? speed : 1f;
    }

    /**
     * @return If the pitch changes with the speed.
     */
    public boolean effectivePitchFollows() {
        return enabled && pitchFollows;
    }

    /**
     * Turns off all effects and resets 8D and saved Custom to their defaults. Keeps the effects switch as it is.
     */
    public void resetToFlat() {
        savedCustom = null;
        eightDEnabled = false;
        eightDMode = EIGHT_D_MODE_ROUND;
        eightDAmountPct = DEFAULT_EIGHT_D_AMOUNT_PERCENT;
        eightDTurnsPerMin = DEFAULT_TURNS_PER_MINUTE;
        eightDHeightPct = DEFAULT_EIGHT_D_HEIGHT_PERCENT;
        eightDBassCenter = true;
        eightDReverse = false;
        applyPreset(PRESET_FLAT);
    }

    private void setPreset(float[] eq, float bass, int mega, int blast, int vocal, int reverb,
                           int drive, int room, boolean pano, int panoWidth, float presetSpeed) {
        enabled = true;
        System.arraycopy(eq, 0, eqDb, 0, BAND_COUNT);
        bassDb = bass;
        megaBassPct = mega;
        beatBlastPct = blast;
        vocalClarityPct = vocal;
        reverbPct = reverb;
        drivePct = drive;
        roomPct = room;
        panoramic360 = pano;
        panoramicWidthPct = panoWidth;
        speed = presetSpeed;
    }

    /**
     * Applies a preset of {@link #PRESETS}. 8D is kept, as it works with any preset.
     *
     * @return If the name is a known preset.
     */
    public boolean applyPreset(@Nullable String name) {
        if (name == null || !PRESETS.contains(name)) return false;

        if (PRESET_CUSTOM.equals(name)) {
            final boolean keep8D = eightDEnabled;
            if (savedCustom != null) copyFields(this, savedCustom);
            enabled = true;
            preset = PRESET_CUSTOM;
            eightDEnabled = keep8D;
            return true;
        }

        if (PRESET_8D.equals(name)) {
            enabled = true;
            eightDEnabled = true;
            if (preset.isEmpty() || PRESET_FLAT.equals(preset)) preset = PRESET_8D;
            return true;
        }

        final boolean keep8D = eightDEnabled;
        final int previousRoom = roomPct;

        preset = name;
        Arrays.fill(eqDb, 0f);
        bassDb = 0f;
        reverbPct = 0;
        drivePct = 0;
        roomPct = DEFAULT_ROOM_PERCENT;
        speed = 1f;
        pitchFollows = true;
        panoramic360 = false;
        panoramicWidthPct = DEFAULT_PANORAMIC_WIDTH_PERCENT;
        megaBassPct = 0;
        vocalClarityPct = 0;
        beatBlastPct = 0;

        switch (name) {
            case "Beat blast" ->
                    setPreset(new float[]{6.5f, 5.5f, 3.5f, -0.5f, -2.5f, -3f, -2f, 1f, 2.5f, 2f}, 6.5f, 85, 100, 20, 0, 0, 50, true, 65, 1f);
            case "Panoramic 360°" ->
                    setPreset(new float[]{2f, 2f, 1f, 0f, 0f, 1f, 2f, 2.5f, 3f, 2.5f}, 0f, 20, 0, 55, 16, 0, 60, true, 85, 1f);
            case "Hi-Fi Live" ->
                    setPreset(new float[]{2.5f, 2f, 1f, -0.5f, 0f, 1f, 2f, 3f, 3.5f, 3f}, 0f, 0, 0, 45, 24, 0, 68, true, 75, 1f);
            case "Clear Vocal" ->
                    setPreset(new float[]{-1f, -0.5f, 0f, -1f, 1f, 2.5f, 4f, 4.5f, 3f, 2f}, 0f, 0, 0, 85, 0, 0, 50, true, 40, 1f);
            case "Mega Bass" ->
                    setPreset(new float[]{5.5f, 4.5f, 2.5f, -1.5f, 0f, 0.5f, 1.5f, 2f, 2f, 1.5f}, 5f, 75, 0, 45, 0, 0, 50, false, 65, 1f);
            case "Bass boost" ->
                    setPreset(new float[]{4.5f, 4f, 2f, -1f, 0f, 0f, 1f, 1.5f, 2f, 1.5f}, 4f, 35, 0, 30, 0, 0, 50, false, 65, 1f);
            case "DJ Club" ->
                    setPreset(new float[]{6f, 5f, 2.5f, -1.5f, 0f, 1f, 2.5f, 3.5f, 4.5f, 4f}, 5.5f, 80, 0, 50, 12, 10, 50, true, 70, 1f);
            case "Vinyl" ->
                    setPreset(new float[]{2f, 2.5f, 2f, 1.5f, 1f, 0.5f, 0f, -1f, -2.5f, -4f}, 0f, 0, 0, 0, 10, 22, 35, false, 65, 1f);
            case "Jazz" ->
                    setPreset(new float[]{2f, 2.5f, 1.5f, 0.5f, 1f, 1.5f, 1f, 1.5f, 2.5f, 2f}, 0f, 0, 0, 35, 16, 0, 45, true, 55, 1f);
            case "Pop" ->
                    setPreset(new float[]{2.5f, 2f, 1f, -0.5f, 0f, 1f, 2.5f, 3f, 3.5f, 2.5f}, 2f, 25, 0, 50, 0, 0, 50, false, 65, 1f);
            case "Rock" ->
                    setPreset(new float[]{4f, 3f, 1.5f, -1f, -0.5f, 1f, 2.5f, 3.5f, 4f, 3.5f}, 3f, 0, 0, 40, 0, 18, 50, true, 60, 1f);
            case "CRL" ->
                    setPreset(new float[]{6f, 5f, 2f, -1.5f, -0.5f, 1f, 2.5f, 4f, 5f, 4.5f}, 5f, 70, 0, 55, 22, 0, 65, true, 85, 1f);
            case "Slowed + reverb" ->
                    setPreset(new float[]{2f, 2f, 1f, -0.5f, 0f, 0.5f, 0f, -0.5f, -1.5f, -2f}, 2.5f, 0, 0, 0, 40, 0, 72, true, 70, 0.85f);
            case "Nightcore" ->
                    setPreset(new float[]{1.5f, 1f, 0.5f, 0f, 0.5f, 1.5f, 2.5f, 3f, 3.5f, 3f}, 0f, 0, 0, 40, 0, 0, 50, false, 65, 1.22f);
            default -> {
                // Flat.
            }
        }

        eightDEnabled = keep8D;
        if (keep8D && reverbPct == 0) roomPct = previousRoom;
        return true;
    }

    /**
     * Clamps all values to their ranges, and replaces values that are not numbers with the defaults.
     */
    public SoundFxProfile sanitize() {
        if (preset == null || !PRESETS.contains(preset)) {
            preset = PRESET_CUSTOM;
        }
        for (int i = 0; i < BAND_COUNT; i++) eqDb[i] = clamp(eqDb[i], -MAX_EQ_DB, MAX_EQ_DB, 0f);
        bassDb = clamp(bassDb, 0f, MAX_BASS_DB, 0f);
        reverbPct = clampPercent(reverbPct);
        drivePct = clampPercent(drivePct);
        roomPct = clampPercent(roomPct);
        speed = clamp(speed, MIN_SPEED, MAX_SPEED, 1f);
        panoramicWidthPct = clampPercent(panoramicWidthPct);
        megaBassPct = clampPercent(megaBassPct);
        vocalClarityPct = clampPercent(vocalClarityPct);
        beatBlastPct = clampPercent(beatBlastPct);
        eightDMode = eightDMode == EIGHT_D_MODE_EAR_TO_EAR ? EIGHT_D_MODE_EAR_TO_EAR : EIGHT_D_MODE_ROUND;
        eightDAmountPct = clampPercent(eightDAmountPct);
        eightDTurnsPerMin = clamp(eightDTurnsPerMin, MIN_TURNS_PER_MINUTE, MAX_TURNS_PER_MINUTE, DEFAULT_TURNS_PER_MINUTE);
        eightDHeightPct = clampPercent(eightDHeightPct);
        if (PRESET_CUSTOM.equals(preset)) {
            SoundFxProfile snapshot = new SoundFxProfile();
            copyFields(snapshot, this);
            savedCustom = snapshot;
        }
        return this;
    }

    /**
     * Sets the values found in the JSON and keeps the others. Call {@link #sanitize()} after.
     */
    public void readJson(JSONObject json) {
        enabled = json.optBoolean("enabled", enabled);
        preset = json.optString("preset", preset);
        JSONArray eq = json.optJSONArray("eq");
        if (eq != null) {
            for (int i = 0, count = Math.min(BAND_COUNT, eq.length()); i < count; i++) {
                eqDb[i] = (float) eq.optDouble(i, eqDb[i]);
            }
        }
        bassDb = (float) json.optDouble("bass", bassDb);
        reverbPct = json.optInt("reverb", reverbPct);
        drivePct = json.optInt("drive", drivePct);
        roomPct = json.optInt("room", roomPct);
        speed = (float) json.optDouble("speed", speed);
        pitchFollows = json.optBoolean("pitchFollows", pitchFollows);
        panoramic360 = json.optBoolean("pano360", panoramic360);
        panoramicWidthPct = json.optInt("panoWidth", panoramicWidthPct);
        megaBassPct = json.optInt("megaBass", megaBassPct);
        vocalClarityPct = json.optInt("vocalClarity", vocalClarityPct);
        beatBlastPct = json.optInt("beatBlast", beatBlastPct);
        eightDEnabled = json.optBoolean("8d", eightDEnabled);
        eightDMode = json.optInt("8dMode", eightDMode);
        eightDAmountPct = json.optInt("8dAmt", eightDAmountPct);
        eightDTurnsPerMin = (float) json.optDouble("8dTpm", eightDTurnsPerMin);
        eightDHeightPct = json.optInt("8dHeight", eightDHeightPct);
        eightDBassCenter = json.optBoolean("8dBassCenter", eightDBassCenter);
        eightDReverse = json.optBoolean("8dRev", eightDReverse);
        JSONObject custom = json.optJSONObject("custom");
        if (custom != null) {
            SoundFxProfile c = new SoundFxProfile();
            c.readJson(custom);
            savedCustom = c.sanitize();
        }
    }

    public JSONObject toJson() throws JSONException {
        JSONArray eq = new JSONArray();
        for (float db : eqDb) eq.put(roundTo(db, 10f));
        JSONObject json = new JSONObject()
                .put("enabled", enabled)
                .put("preset", preset)
                .put("eq", eq)
                .put("bass", roundTo(bassDb, 10f))
                .put("reverb", reverbPct)
                .put("drive", drivePct)
                .put("room", roomPct)
                .put("speed", roundTo(speed, 100f))
                .put("pitchFollows", pitchFollows)
                .put("pano360", panoramic360)
                .put("panoWidth", panoramicWidthPct)
                .put("megaBass", megaBassPct)
                .put("vocalClarity", vocalClarityPct)
                .put("beatBlast", beatBlastPct)
                .put("8d", eightDEnabled)
                .put("8dMode", eightDMode)
                .put("8dAmt", eightDAmountPct)
                .put("8dTpm", roundTo(eightDTurnsPerMin, 10f))
                .put("8dHeight", eightDHeightPct)
                .put("8dBassCenter", eightDBassCenter)
                .put("8dRev", eightDReverse);
        if (savedCustom != null) json.put("custom", savedCustom.toJson());
        return json;
    }

    /**
     * @param json Saved settings, or null or empty for the defaults.
     */
    static SoundFxProfile fromJson(@Nullable String json) throws JSONException {
        SoundFxProfile profile = new SoundFxProfile();
        if (json != null && !json.isEmpty()) {
            profile.readJson(new JSONObject(json));
        }
        return profile.sanitize();
    }

    private static double roundTo(float value, float scale) {
        return Math.round(value * scale) / (double) scale;
    }

    static float clamp(float value, float min, float max, float defaultValue) {
        return Float.isFinite(value) ? Math.max(min, Math.min(max, value)) : defaultValue;
    }

    static int clampPercent(int value) {
        return Math.max(0, Math.min(MAX_PERCENT, value));
    }
}
