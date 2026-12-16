package app.morphe.extension.music.patches;

import android.media.AudioFormat;
import android.media.AudioTrack;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class SoundFxEngine {

    public static final int[] BAND_FREQS = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    public static final String[] BAND_LABELS = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};

    public static final class Profile {
        public boolean enabled = false;
        public String preset = "Flat";
        public final float[] eqDb = new float[10]; // -12..+12 dB (10-Band EQ)
        public float bassDb = 0f;                  // 0..12 dB
        public int reverbPct = 0;                  // 0..100
        public int drivePct = 0;                   // 0..100
        public int roomPct = 50;                   // 0..100
        public float speed = 1.0f;                 // 0.50..2.00
        public boolean pitchFollows = true;

        // Vivo DeepField Sound Lab
        public boolean panoramic360 = false;
        public int panoramicWidthPct = 65;         // 0..100
        public int megaBassPct = 0;                // 0..100
        public int vocalClarityPct = 0;            // 0..100

        // 8D Spatial Rotation
        public boolean eightDEnabled = false;
        public int eightDMode = 0;                 // 0 = Round the head, 1 = Ear to ear
        public int eightDAmountPct = 100;          // 0..100
        public float eightDTurnsPerMin = 6.0f;     // 1..20
        public int eightDHeightPct = 30;           // 0..100
        public boolean eightDBassCenter = true;
        public boolean eightDReverse = false;

        private int generation = -1;

        public Profile copy() {
            Profile p = new Profile();
            p.enabled = enabled;
            p.preset = preset;
            System.arraycopy(eqDb, 0, p.eqDb, 0, 10);
            p.bassDb = bassDb;
            p.reverbPct = reverbPct;
            p.drivePct = drivePct;
            p.roomPct = roomPct;
            p.speed = speed;
            p.pitchFollows = pitchFollows;
            p.panoramic360 = panoramic360;
            p.panoramicWidthPct = panoramicWidthPct;
            p.megaBassPct = megaBassPct;
            p.vocalClarityPct = vocalClarityPct;
            p.eightDEnabled = eightDEnabled;
            p.eightDMode = eightDMode;
            p.eightDAmountPct = eightDAmountPct;
            p.eightDTurnsPerMin = eightDTurnsPerMin;
            p.eightDHeightPct = eightDHeightPct;
            p.eightDBassCenter = eightDBassCenter;
            p.eightDReverse = eightDReverse;
            return p;
        }
    }

    private static volatile Profile activeProfile = new Profile();
    private static volatile Profile previousProfile = null;
    private static volatile boolean loaded = false;
    private static int configGeneration = 0;
    private static volatile double liveEightDAngleRad = 0.0;

    private static final Map<AudioTrack, DspState> TRACK_STATES =
            Collections.synchronizedMap(new WeakHashMap<>());

    private SoundFxEngine() {}

    private static Profile ensureLoaded() {
        if (!loaded) {
            synchronized (SoundFxEngine.class) {
                if (!loaded) {
                    loadFromSettings();
                    loaded = true;
                }
            }
        }
        return activeProfile;
    }

    public static Profile getProfile() {
        return ensureLoaded().copy();
    }

    public static double getLiveEightDAngleRad() {
        return liveEightDAngleRad;
    }

    public static boolean hasUndo() {
        return previousProfile != null;
    }

    public static synchronized boolean undo() {
        if (previousProfile == null) return false;
        Profile toRestore = previousProfile.copy();
        previousProfile = null;
        applyAndSaveInternal(toRestore, false);
        return true;
    }

    public static void applyAndSave(Profile p) {
        if (p == null) return;
        applyAndSaveInternal(p, true);
    }

    private static synchronized void applyAndSaveInternal(Profile p, boolean recordUndo) {
        ensureLoaded();
        if (recordUndo) {
            previousProfile = activeProfile.copy();
        }
        Profile clean = sanitizeProfile(p.copy());
        clean.generation = ++configGeneration;
        activeProfile = clean;

        if (!clean.enabled || !clean.eightDEnabled) {
            liveEightDAngleRad = 0.0;
        }

        saveToSettings(clean);

        try {
            float targetSpeed = clean.enabled ? clean.speed : 1.0f;
            float targetPitch = (clean.enabled && clean.pitchFollows) ? targetSpeed : 1.0f;
            PlaybackSpeedPatch.saveSettings(targetSpeed, targetPitch, clean.enabled && clean.pitchFollows);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Speed sync skipped: " + ex.getMessage());
        }
    }

    public static void applyPreset(Profile p, String presetName) {
        if (p == null) return;
        if (presetName == null) presetName = "Flat";

        p.preset = presetName;
        for (int i = 0; i < 10; i++) p.eqDb[i] = 0f;
        p.bassDb = 0f;
        p.reverbPct = 0;
        p.drivePct = 0;
        p.roomPct = 50;
        p.speed = 1.0f;
        p.pitchFollows = true;
        p.panoramic360 = false;
        p.panoramicWidthPct = 65;
        p.megaBassPct = 0;
        p.vocalClarityPct = 0;
        p.eightDEnabled = false;
        p.eightDMode = 0;
        p.eightDAmountPct = 100;
        p.eightDTurnsPerMin = 6.0f;
        p.eightDHeightPct = 30;
        p.eightDBassCenter = true;
        p.eightDReverse = false;

        switch (presetName) {
            case "Panoramic 360°":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2f, 1f, 0f, 0f, 1f, 2f, 2.5f, 3f, 2.5f}, 0, p.eqDb, 0, 10);
                p.panoramic360 = true;
                p.panoramicWidthPct = 85;
                p.vocalClarityPct = 55;
                p.megaBassPct = 20;
                p.reverbPct = 16;
                p.roomPct = 60;
                break;
            case "Hi-Fi Live":
                p.enabled = true;
                System.arraycopy(new float[]{2.5f, 2f, 1f, -0.5f, 0f, 1f, 2f, 3f, 3.5f, 3f}, 0, p.eqDb, 0, 10);
                p.panoramic360 = true;
                p.panoramicWidthPct = 75;
                p.vocalClarityPct = 45;
                p.reverbPct = 24;
                p.roomPct = 68;
                break;
            case "Clear Vocal":
                p.enabled = true;
                System.arraycopy(new float[]{-1f, -0.5f, 0f, -1f, 1f, 2.5f, 4f, 4.5f, 3f, 2f}, 0, p.eqDb, 0, 10);
                p.vocalClarityPct = 85;
                p.panoramic360 = true;
                p.panoramicWidthPct = 40;
                break;
            case "Mega Bass":
                p.enabled = true;
                System.arraycopy(new float[]{5.5f, 4.5f, 2.5f, -1.5f, 0f, 0.5f, 1.5f, 2f, 2f, 1.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 5.0f;
                p.megaBassPct = 75;
                p.vocalClarityPct = 45;
                break;
            case "Bass boost":
                p.enabled = true;
                System.arraycopy(new float[]{4.5f, 4f, 2f, -1f, 0f, 0f, 1f, 1.5f, 2f, 1.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 4.0f;
                p.megaBassPct = 35;
                p.vocalClarityPct = 30;
                break;
            case "DJ Club":
                p.enabled = true;
                System.arraycopy(new float[]{6f, 5f, 2.5f, -1.5f, 0f, 1f, 2.5f, 3.5f, 4.5f, 4f}, 0, p.eqDb, 0, 10);
                p.bassDb = 5.5f;
                p.megaBassPct = 80;
                p.vocalClarityPct = 50;
                p.drivePct = 10;
                p.reverbPct = 12;
                p.panoramic360 = true;
                p.panoramicWidthPct = 70;
                break;
            case "Vinyl":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2.5f, 2f, 1.5f, 1f, 0.5f, 0f, -1f, -2.5f, -4f}, 0, p.eqDb, 0, 10);
                p.drivePct = 22;
                p.reverbPct = 10;
                p.roomPct = 35;
                break;
            case "Jazz":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2.5f, 1.5f, 0.5f, 1f, 1.5f, 1f, 1.5f, 2.5f, 2f}, 0, p.eqDb, 0, 10);
                p.vocalClarityPct = 35;
                p.reverbPct = 16;
                p.roomPct = 45;
                p.panoramic360 = true;
                p.panoramicWidthPct = 55;
                break;
            case "Pop":
                p.enabled = true;
                System.arraycopy(new float[]{2.5f, 2f, 1f, -0.5f, 0f, 1f, 2.5f, 3f, 3.5f, 2.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 2.0f;
                p.megaBassPct = 25;
                p.vocalClarityPct = 50;
                break;
            case "Rock":
                p.enabled = true;
                System.arraycopy(new float[]{4f, 3f, 1.5f, -1f, -0.5f, 1f, 2.5f, 3.5f, 4f, 3.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 3.0f;
                p.drivePct = 18;
                p.vocalClarityPct = 40;
                p.panoramic360 = true;
                p.panoramicWidthPct = 60;
                break;
            case "CRL":
                p.enabled = true;
                System.arraycopy(new float[]{6f, 5f, 2f, -1.5f, -0.5f, 1f, 2.5f, 4f, 5f, 4.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 5.0f;
                p.megaBassPct = 70;
                p.vocalClarityPct = 55;
                p.reverbPct = 22;
                p.roomPct = 65;
                p.panoramic360 = true;
                p.panoramicWidthPct = 85;
                break;
            case "Slowed + reverb":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2f, 1f, -0.5f, 0f, 0.5f, 0f, -0.5f, -1.5f, -2f}, 0, p.eqDb, 0, 10);
                p.bassDb = 2.5f;
                p.reverbPct = 40;
                p.roomPct = 72;
                p.speed = 0.85f;
                p.pitchFollows = true;
                p.panoramic360 = true;
                p.panoramicWidthPct = 70;
                break;
            case "Nightcore":
                p.enabled = true;
                System.arraycopy(new float[]{1.5f, 1f, 0.5f, 0f, 0.5f, 1.5f, 2.5f, 3f, 3.5f, 3f}, 0, p.eqDb, 0, 10);
                p.speed = 1.22f;
                p.pitchFollows = true;
                p.vocalClarityPct = 40;
                break;
            case "8D":
                p.enabled = true;
                p.eightDEnabled = true;
                p.eightDMode = 0;
                p.eightDAmountPct = 100;
                p.eightDTurnsPerMin = 6.0f;
                p.eightDHeightPct = 30;
                p.eightDBassCenter = true;
                p.eightDReverse = false;
                p.panoramic360 = true;
                p.panoramicWidthPct = 75;
                p.vocalClarityPct = 35;
                p.reverbPct = 20;
                p.roomPct = 58;
                break;
            default: // Flat
                break;
        }
    }

    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        Profile p = ensureLoaded();
        if (!p.enabled || sizeInBytes <= 0 || buffer == null) {
            DspState st = (track != null) ? TRACK_STATES.get(track) : null;
            if (st != null) st.clearPending();
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int channels = track.getChannelCount();
        int encoding = track.getAudioFormat();
        if (channels != 2 || (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT)) {
            DspState st = TRACK_STATES.get(track);
            if (st != null) st.clearPending();
            return track.write(buffer, sizeInBytes, writeMode);
        }

        DspState state = getOrCreateState(track);
        int origPos = buffer.position();
        int safeSize = Math.min(sizeInBytes, buffer.remaining());
        if (safeSize <= 0) return 0;

        boolean isFloat = (encoding == AudioFormat.ENCODING_PCM_FLOAT);
        ByteBuffer readyBuf = state.prepareOutputBuffer(buffer, origPos, safeSize, isFloat, p, true, true);

        int outPos = readyBuf.position();
        int written = track.write(readyBuf, safeSize, writeMode);
        if (written > 0) {
            readyBuf.position(outPos + written);
            buffer.position(origPos + written);
            state.consumePending(buffer, origPos + written, written);
        } else if (written < 0) {
            state.clearPending();
        }
        return written;
    }

    public static ByteBuffer processToScratch(AudioTrack track, ByteBuffer src, int sizeInBytes, Profile p) {
        if (src == null || sizeInBytes <= 0 || src.remaining() <= 0) {
            return ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN);
        }
        int origPos = src.position();
        int safeSize = Math.min(sizeInBytes, src.remaining());
        if (track == null) {
            ByteBuffer out = ByteBuffer.allocateDirect(safeSize).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer dup = src.duplicate();
            dup.position(origPos);
            dup.limit(origPos + safeSize);
            out.put(dup);
            out.flip();
            return out;
        }

        DspState state = getOrCreateState(track);
        state.clearPending();

        int encoding = track.getAudioFormat();
        boolean isFloat = (encoding == AudioFormat.ENCODING_PCM_FLOAT);
        boolean canProcess = (p != null && p.enabled && track.getChannelCount() == 2
                && (encoding == AudioFormat.ENCODING_PCM_16BIT || isFloat));

        ByteBuffer out = state.prepareOutputBuffer(src, origPos, safeSize, isFloat, p, false, canProcess);
        state.clearPending();
        return out;
    }

    private static DspState getOrCreateState(AudioTrack track) {
        int sr = Math.max(8000, track.getSampleRate());
        synchronized (TRACK_STATES) {
            DspState st = TRACK_STATES.get(track);
            if (st == null || st.sampleRate != sr) {
                st = new DspState(sr);
                TRACK_STATES.put(track, st);
            }
            return st;
        }
    }

    private static void loadFromSettings() {
        Profile p = new Profile();
        try {
            String raw = Settings.SOUND_FX_CONFIG.get();
            if (raw != null && !raw.trim().isEmpty()) {
                JSONObject o = new JSONObject(raw);
                p.enabled = o.optBoolean("enabled", false);
                p.preset = o.optString("preset", "Flat");
                JSONArray eq = o.optJSONArray("eq");
                if (eq != null) {
                    for (int i = 0; i < Math.min(10, eq.length()); i++) {
                        p.eqDb[i] = safeFloat(eq.optDouble(i, 0.0), -12f, 12f, 0f);
                    }
                }
                p.bassDb = safeFloat(o.optDouble("bass", 0.0), 0f, 12f, 0f);
                p.reverbPct = o.optInt("reverb", 0);
                p.drivePct = o.optInt("drive", 0);
                p.roomPct = o.optInt("room", 50);
                p.speed = safeFloat(o.optDouble("speed", 1.0), 0.5f, 2.0f, 1.0f);
                p.pitchFollows = o.optBoolean("pitchFollows", true);
                p.panoramic360 = o.optBoolean("pano360", false);
                p.panoramicWidthPct = o.optInt("panoWidth", 65);
                p.megaBassPct = o.optInt("megaBass", 0);
                p.vocalClarityPct = o.optInt("vocalClarity", 0);
                p.eightDEnabled = o.optBoolean("8d", false);
                p.eightDMode = o.optInt("8dMode", 0);
                p.eightDAmountPct = o.optInt("8dAmt", 100);
                p.eightDTurnsPerMin = safeFloat(o.optDouble("8dTpm", 6.0), 1.0f, 20.0f, 6.0f);
                p.eightDHeightPct = o.optInt("8dHeight", 30);
                p.eightDBassCenter = o.optBoolean("8dBassCenter", true);
                p.eightDReverse = o.optBoolean("8dRev", false);
            }
        } catch (Exception ignored) {
        }
        sanitizeProfile(p);
        p.generation = ++configGeneration;
        activeProfile = p;
    }

    private static void saveToSettings(Profile p) {
        try {
            JSONObject o = new JSONObject();
            o.put("enabled", p.enabled);
            o.put("preset", p.preset);
            JSONArray eq = new JSONArray();
            for (float v : p.eqDb) eq.put(Math.round(v * 10f) / 10f);
            o.put("eq", eq);
            o.put("bass", Math.round(p.bassDb * 10f) / 10f);
            o.put("reverb", p.reverbPct);
            o.put("drive", p.drivePct);
            o.put("room", p.roomPct);
            o.put("speed", Math.round(p.speed * 100f) / 100f);
            o.put("pitchFollows", p.pitchFollows);
            o.put("pano360", p.panoramic360);
            o.put("panoWidth", p.panoramicWidthPct);
            o.put("megaBass", p.megaBassPct);
            o.put("vocalClarity", p.vocalClarityPct);
            o.put("8d", p.eightDEnabled);
            o.put("8dMode", p.eightDMode);
            o.put("8dAmt", p.eightDAmountPct);
            o.put("8dTpm", Math.round(p.eightDTurnsPerMin * 10f) / 10f);
            o.put("8dHeight", p.eightDHeightPct);
            o.put("8dBassCenter", p.eightDBassCenter);
            o.put("8dRev", p.eightDReverse);
            Settings.SOUND_FX_CONFIG.save(o.toString());
        } catch (Exception ignored) {}
    }

    private static Profile sanitizeProfile(Profile p) {
        if (p.preset == null) p.preset = "Flat";
        for (int i = 0; i < 10; i++) {
            p.eqDb[i] = safeFloat(p.eqDb[i], -12f, 12f, 0f);
        }
        p.bassDb = safeFloat(p.bassDb, 0f, 12f, 0f);
        p.reverbPct = clampInt(p.reverbPct, 0, 100);
        p.drivePct = clampInt(p.drivePct, 0, 100);
        p.roomPct = clampInt(p.roomPct, 0, 100);
        p.speed = safeFloat(p.speed, 0.5f, 2.0f, 1.0f);
        p.panoramicWidthPct = clampInt(p.panoramicWidthPct, 0, 100);
        p.megaBassPct = clampInt(p.megaBassPct, 0, 100);
        p.vocalClarityPct = clampInt(p.vocalClarityPct, 0, 100);
        p.eightDMode = (p.eightDMode == 1) ? 1 : 0;
        p.eightDAmountPct = clampInt(p.eightDAmountPct, 0, 100);
        p.eightDTurnsPerMin = safeFloat(p.eightDTurnsPerMin, 1.0f, 20.0f, 6.0f);
        p.eightDHeightPct = clampInt(p.eightDHeightPct, 0, 100);
        return p;
    }

    private static float safeFloat(double v, float min, float max, float def) {
        if (!Double.isFinite(v)) return def;
        return clamp((float) v, min, max);
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static final class Biquad {
        double b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0;
        double z1L, z2L, z1R, z2R;
        boolean bypass = true;

        void resetState() {
            z1L = z2L = z1R = z2R = 0.0;
        }

        void setHighPass(int sr, float fc, float q) {
            if (fc <= 0f || fc >= sr * 0.45f || q <= 0f) {
                bypass = true;
                resetState();
                return;
            }
            bypass = false;
            double w0 = 2.0 * Math.PI * fc / sr;
            double cosW0 = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * q);
            double a0 = 1.0 + alpha;

            b0 = ((1.0 + cosW0) * 0.5) / a0;
            b1 = (-(1.0 + cosW0)) / a0;
            b2 = b0;
            a1 = (-2.0 * cosW0) / a0;
            a2 = (1.0 - alpha) / a0;
        }

        void setPeaking(int sr, float fc, float q, float dbGain) {
            if (!Float.isFinite(dbGain) || Math.abs(dbGain) < 0.05f || fc >= sr * 0.45f) {
                bypass = true;
                resetState();
                return;
            }
            bypass = false;
            double a = Math.pow(10.0, dbGain / 40.0);
            double w0 = 2.0 * Math.PI * fc / sr;
            double cosW0 = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * q);
            double a0 = 1.0 + alpha / a;

            b0 = (1.0 + alpha * a) / a0;
            b1 = (-2.0 * cosW0) / a0;
            b2 = (1.0 - alpha * a) / a0;
            a1 = (-2.0 * cosW0) / a0;
            a2 = (1.0 - alpha / a) / a0;
        }

        void setLowShelf(int sr, float fc, float dbGain) {
            if (!Float.isFinite(dbGain) || Math.abs(dbGain) < 0.05f || fc >= sr * 0.45f) {
                bypass = true;
                resetState();
                return;
            }
            bypass = false;
            double a = Math.pow(10.0, dbGain / 40.0);
            double w0 = 2.0 * Math.PI * fc / sr;
            double cosW0 = Math.cos(w0);
            double sinW0 = Math.sin(w0);
            double alpha = sinW0 / 2.0 * Math.sqrt((a + 1.0 / a) * (1.0 / 0.90 - 1.0) + 2.0);
            double twoSqrtAAlpha = 2.0 * Math.sqrt(a) * alpha;

            double a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha;
            b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0;
            b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0;
            b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0;
            a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0;
            a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0;
        }

        float processL(float x) {
            double y = b0 * x + z1L;
            z1L = b1 * x - a1 * y + z2L;
            z2L = b2 * x - a2 * y;
            return (float) y;
        }

        float processR(float x) {
            double y = b0 * x + z1R;
            z1R = b1 * x - a1 * y + z2R;
            z2R = b2 * x - a2 * y;
            return (float) y;
        }
    }

    private static final class DspState {
        final int sampleRate;
        final Biquad[] eq = new Biquad[10];
        final Biquad subsonicHpf = new Biquad();
        final Biquad bassShelf = new Biquad();
        final Biquad antiMudCarve = new Biquad();
        final Biquad vocalPresence = new Biquad();
        final Biquad vocalAir = new Biquad();

        int lastGeneration = -1;
        float headroomScale = 1.0f;
        boolean bassBoostActive = false;

        // Per-track partial-write cache
        ByteBuffer scratch;
        int scratchSrcStart = 0;
        int pendingRemaining = 0;
        int expectedSrcPos = -1;
        long pendingSig = 0L;

        // Dedicated <120Hz Bass Envelope Limiter + Master Limiter
        float bassEnvPeak = 0f;
        final float bassAttackCoeff;
        final float bassReleaseCoeff;

        float envPeak = 0f;
        final float envAttackCoeff;
        final float envReleaseCoeff;

        // Sample-rate-independent 18Hz DC Blocker
        final double dcCoeff;
        double dcInL = 0.0, dcOutL = 0.0, dcInR = 0.0, dcOutR = 0.0;

        // Separate 120Hz Crossovers
        final float lpCoeff120;
        float driveLpBassL = 0f, driveLpBassR = 0f;
        float postLpBassL = 0f, postLpBassR = 0f;
        float occL = 0f, occR = 0f;

        // Stereo Decorrelation & Fractional Haas Delay
        final float[] sideDelay;
        final float[] haasL;
        final float[] haasR;
        final int ringMask;
        final int panoDelaySamples;
        final int maxHaasDelay;
        int sideIdx = 0;
        int haasIdx = 0;
        double angle = 0.0;

        // Schroeder Stereo Reverb
        final float[][] combL = new float[4][];
        final float[][] combR = new float[4][];
        final int[] combIdxL = new int[4];
        final int[] combIdxR = new int[4];
        final float[] combLpL = new float[4];
        final float[] combLpR = new float[4];
        final float[][] apL = new float[2][];
        final float[][] apR = new float[2][];
        final int[] apIdxL = new int[2];
        final int[] apIdxR = new int[2];

        boolean wasDriveEnabled = false;
        boolean wasBassSplitEnabled = false;
        boolean wasPanoEnabled = false;
        boolean was8DEnabled = false;
        boolean wasReverbEnabled = false;

        DspState(int sampleRate) {
            this.sampleRate = sampleRate;
            for (int i = 0; i < 10; i++) eq[i] = new Biquad();

            this.dcCoeff = Math.exp(-2.0 * Math.PI * 18.0 / sampleRate);
            this.lpCoeff120 = (float) (1.0 - Math.exp(-2.0 * Math.PI * 120.0 / sampleRate));

            this.bassAttackCoeff = (float) Math.exp(-1.0 / (0.0005 * sampleRate));
            this.bassReleaseCoeff = (float) Math.exp(-1.0 / (0.160 * sampleRate));

            this.envAttackCoeff = (float) Math.exp(-1.0 / (0.00015 * sampleRate));
            this.envReleaseCoeff = (float) Math.exp(-1.0 / (0.180 * sampleRate));

            this.panoDelaySamples = Math.max(4, Math.round(0.00032f * sampleRate));
            this.maxHaasDelay = Math.max(4, Math.round(0.00035f * sampleRate));
            int neededRing = Math.max(panoDelaySamples, maxHaasDelay) + 4;
            int ringSize = 64;
            while (ringSize < neededRing) ringSize <<= 1;
            this.ringMask = ringSize - 1;
            this.sideDelay = new float[ringSize];
            this.haasL = new float[ringSize];
            this.haasR = new float[ringSize];

            int[] combBase = {1116, 1188, 1277, 1356};
            int[] apBase = {556, 441};
            float scale = sampleRate / 44100f;
            int combSpread = Math.max(8, Math.round(23f * scale));
            int apSpread = Math.max(6, Math.round(17f * scale));

            for (int i = 0; i < 4; i++) {
                int lenL = Math.max(64, Math.round(combBase[i] * scale));
                int lenR = lenL + combSpread;
                combL[i] = new float[lenL];
                combR[i] = new float[lenR];
            }
            for (int i = 0; i < 2; i++) {
                int lenL = Math.max(32, Math.round(apBase[i] * scale));
                int lenR = lenL + apSpread;
                apL[i] = new float[lenL];
                apR[i] = new float[lenR];
            }
        }

        private static long fingerprint(ByteBuffer buf, int start, int end) {
            int len = end - start;
            long h = 0x9E3779B97F4A7C15L ^ len;
            if (len <= 0) return h;
            int samples = Math.min(16, len);
            int span = len - 1;
            for (int i = 0; i < samples; i++) {
                int idx = (samples == 1) ? start : (start + (int) (((long) i * span) / (samples - 1)));
                h = (h ^ (buf.get(idx) & 0xFFL)) * 0xBF58476D1CE4E5B9L;
            }
            return h ^ (h >>> 31);
        }

        synchronized void clearPending() {
            pendingRemaining = 0;
            expectedSrcPos = -1;
            pendingSig = 0L;
        }

        synchronized void consumePending(ByteBuffer src, int nextSrcPos, int written) {
            pendingRemaining -= written;
            if (pendingRemaining <= 0 || src == null || nextSrcPos + pendingRemaining > src.limit()) {
                clearPending();
            } else {
                this.expectedSrcPos = nextSrcPos;
                this.pendingSig = fingerprint(src, nextSrcPos, nextSrcPos + pendingRemaining);
            }
        }

        synchronized ByteBuffer prepareOutputBuffer(ByteBuffer src, int origPos, int sizeInBytes,
                                                    boolean isFloat, Profile p,
                                                    boolean allowCache, boolean runDsp) {
            if (allowCache && scratch != null && pendingRemaining > 0
                    && origPos == expectedSrcPos
                    && sizeInBytes <= pendingRemaining
                    && origPos + pendingRemaining <= src.limit()
                    && fingerprint(src, origPos, origPos + pendingRemaining) == pendingSig) {
                int offsetInScratch = origPos - scratchSrcStart;
                if (offsetInScratch >= 0 && offsetInScratch + sizeInBytes <= scratch.capacity()) {
                    scratch.limit(offsetInScratch + sizeInBytes);
                    scratch.position(offsetInScratch);
                    return scratch;
                }
            }

            if (scratch == null || scratch.capacity() < sizeInBytes) {
                scratch = ByteBuffer.allocateDirect(sizeInBytes).order(ByteOrder.LITTLE_ENDIAN);
            }
            scratch.clear();

            ByteBuffer dup = src.duplicate();
            dup.position(origPos);
            dup.limit(origPos + sizeInBytes);
            scratch.put(dup);
            scratch.flip();
            scratch.order(ByteOrder.LITTLE_ENDIAN);

            if (runDsp && p != null) {
                processStereo(scratch, sizeInBytes, isFloat, p);
            }
            scratch.rewind();

            if (allowCache) {
                scratchSrcStart = origPos;
                expectedSrcPos = origPos;
                pendingRemaining = sizeInBytes;
                pendingSig = fingerprint(src, origPos, origPos + sizeInBytes);
            } else {
                clearPending();
            }
            return scratch;
        }

        private void resetReverb() {
            for (int c = 0; c < 4; c++) {
                Arrays.fill(combL[c], 0f);
                Arrays.fill(combR[c], 0f);
                combIdxL[c] = 0;
                combIdxR[c] = 0;
                combLpL[c] = 0f;
                combLpR[c] = 0f;
            }
            for (int a = 0; a < 2; a++) {
                Arrays.fill(apL[a], 0f);
                Arrays.fill(apR[a], 0f);
                apIdxL[a] = 0;
                apIdxR[a] = 0;
            }
        }

        private void resetAllFilterStates() {
            dcInL = dcOutL = dcInR = dcOutR = 0.0;
            driveLpBassL = driveLpBassR = 0f;
            postLpBassL = postLpBassR = 0f;
            occL = occR = 0f;
            bassEnvPeak = 0f;
            envPeak = 0f;
            subsonicHpf.resetState();
            for (int i = 0; i < 10; i++) eq[i].resetState();
            bassShelf.resetState();
            antiMudCarve.resetState();
            vocalPresence.resetState();
            vocalAir.resetState();
            Arrays.fill(sideDelay, 0f);
            sideIdx = 0;
            Arrays.fill(haasL, 0f);
            Arrays.fill(haasR, 0f);
            haasIdx = 0;
            resetReverb();
        }

        void syncFiltersIfNeeded(Profile p) {
            if (p.generation >= 0 && p.generation == lastGeneration) return;
            lastGeneration = p.generation;

            float maxPositiveBoost = 0f;
            float[] clampedEq = new float[10];
            for (int i = 0; i < 10; i++) {
                float db = safeFloat(p.eqDb[i], -12f, 12f, 0f);
                clampedEq[i] = db;
                eq[i].setPeaking(sampleRate, BAND_FREQS[i], 1.6f, db);
                if (db > maxPositiveBoost) maxPositiveBoost = db;
            }

            float clampedBass = safeFloat(p.bassDb, 0f, 12f, 0f);
            int clampedMegaBass = clampInt(p.megaBassPct, 0, 100);
            float totalSubBoostDb = clampedBass + (clampedMegaBass / 100f) * 5.0f;
            float clampedSubBoost = Math.min(11.0f, totalSubBoostDb);

            bassBoostActive = (clampedSubBoost > 0.5f || clampedEq[0] > 1.0f || clampedEq[1] > 1.0f);

            // 22Hz Subsonic protection protects earbuds/speakers when boosting bass
            if (bassBoostActive) {
                subsonicHpf.setHighPass(sampleRate, 22f, 0.70710678f);
            } else {
                subsonicHpf.bypass = true;
                subsonicHpf.resetState();
            }

            // 85Hz Low-Shelf delivers both deep sub-bass and audible 60-100Hz punch
            bassShelf.setLowShelf(sampleRate, 85f, clampedSubBoost);

            float mudCutDb = (clampedSubBoost > 1.5f)
                    ? -Math.min(2.2f, clampedSubBoost * 0.22f) : 0f;
            antiMudCarve.setPeaking(sampleRate, 250f, 1.15f, mudCutDb);

            int clampedVocal = clampInt(p.vocalClarityPct, 0, 100);
            float vocalDb = (clampedVocal / 100f) * 4.5f;
            vocalPresence.setPeaking(sampleRate, 2350f, 1.05f, vocalDb);
            vocalAir.setPeaking(sampleRate, 7500f, 1.2f, vocalDb * 0.55f);

            float subStack = Math.max(0f, Math.max(clampedEq[0], clampedEq[1])) * 0.65f + clampedSubBoost;
            float vocalStack = Math.max(0f, Math.max(clampedEq[6], clampedEq[7])) + vocalDb * 0.75f;
            float airStack = Math.max(0f, Math.max(clampedEq[8], clampedEq[9])) + vocalDb * 0.45f;
            float effectivePeakBoost = Math.max(maxPositiveBoost, Math.max(subStack, Math.max(vocalStack, airStack)));

            headroomScale = (effectivePeakBoost > 1.0f)
                    ? (float) Math.pow(10.0, -(effectivePeakBoost * 0.52) / 20.0)
                    : 1.0f;
        }

        private static float softLimitRange(float x, float thresh, float head) {
            if (x > thresh) {
                return thresh + head * (float) Math.tanh((x - thresh) / head);
            }
            if (x < -thresh) {
                return -thresh - head * (float) Math.tanh((-x - thresh) / head);
            }
            return x;
        }

        void processStereo(ByteBuffer buf, int sizeInBytes, boolean isFloat, Profile p) {
            syncFiltersIfNeeded(p);

            final int frameBytes = isFloat ? 8 : 4;
            final int frames = sizeInBytes / frameBytes;
            if (frames <= 0) return;

            final int drivePct = clampInt(p.drivePct, 0, 100);
            final boolean hasDrive = drivePct > 0;
            final float driveGain = 1.0f + (drivePct / 100f) * 1.8f;
            final float driveNorm = (float) Math.tanh(driveGain);
            final float driveWet = (drivePct / 100f) * 0.28f;

            final int reverbPct = clampInt(p.reverbPct, 0, 100);
            final int roomPct = clampInt(p.roomPct, 0, 100);
            final boolean hasReverb = reverbPct > 0;
            final float revFeedback = 0.64f + (roomPct / 100f) * 0.18f;
            final float revWet = (reverbPct / 100f) * 0.30f;

            final int panoWidthPct = clampInt(p.panoramicWidthPct, 0, 100);
            final boolean hasPano = p.panoramic360 && panoWidthPct > 0;
            final float panoSideBoost = 1.0f + (panoWidthPct / 100f) * 0.58f;

            final int amt8DPct = clampInt(p.eightDAmountPct, 0, 100);
            final boolean has8D = p.eightDEnabled && amt8DPct > 0;
            final float amt8D = amt8DPct / 100f;
            final float tpm = safeFloat(p.eightDTurnsPerMin, 1.0f, 20.0f, 6.0f);
            final double stepRad = (2.0 * Math.PI * (tpm / 60.0) / sampleRate)
                    * (p.eightDReverse ? -1.0 : 1.0);
            final int heightPct = clampInt(p.eightDHeightPct, 0, 100);
            final float heightFactor = 1.0f - (heightPct / 100f) * 0.35f;

            final boolean hasBassControl = bassBoostActive;
            final boolean needPostBassSplit = hasPano || (has8D && p.eightDBassCenter) || hasBassControl;

            if (!hasDrive && wasDriveEnabled) {
                driveLpBassL = 0f;
                driveLpBassR = 0f;
            }
            wasDriveEnabled = hasDrive;

            if (!needPostBassSplit && wasBassSplitEnabled) {
                postLpBassL = 0f;
                postLpBassR = 0f;
                bassEnvPeak = 0f;
            }
            wasBassSplitEnabled = needPostBassSplit;

            if (!hasPano && wasPanoEnabled) {
                Arrays.fill(sideDelay, 0f);
                sideIdx = 0;
            }
            wasPanoEnabled = hasPano;

            if (!has8D && was8DEnabled) {
                Arrays.fill(haasL, 0f);
                Arrays.fill(haasR, 0f);
                haasIdx = 0;
                occL = 0f;
                occR = 0f;
                angle = 0.0;
            }
            was8DEnabled = has8D;

            if (!hasReverb && wasReverbEnabled) {
                resetReverb();
            }
            wasReverbEnabled = hasReverb;

            for (int i = 0; i < frames; i++) {
                int pos = i * frameBytes;
                float l = isFloat ? buf.getFloat(pos) : (buf.getShort(pos) / 32768f);
                float r = isFloat ? buf.getFloat(pos + 4) : (buf.getShort(pos + 2) / 32768f);

                if (!Float.isFinite(l)) l = 0f;
                if (!Float.isFinite(r)) r = 0f;

                // 1. Sample-rate-independent 18Hz DC Blocker + Safe Headroom Scaling
                double nextDcL = l - dcInL + dcCoeff * dcOutL;
                dcInL = l; dcOutL = nextDcL;
                double nextDcR = r - dcInR + dcCoeff * dcOutR;
                dcInR = r; dcOutR = nextDcR;
                l = (float) nextDcL * headroomScale;
                r = (float) nextDcR * headroomScale;

                // 2 & 3. Pre-EQ <120Hz Crossover + Warm Tube Drive ONLY on >120Hz Mids/Highs
                if (hasDrive) {
                    driveLpBassL += lpCoeff120 * (l - driveLpBassL);
                    driveLpBassR += lpCoeff120 * (r - driveLpBassR);
                    float hiDriveL = l - driveLpBassL;
                    float hiDriveR = r - driveLpBassR;
                    float dl = (float) Math.tanh(hiDriveL * driveGain) / driveNorm;
                    float dr = (float) Math.tanh(hiDriveR * driveGain) / driveNorm;
                    l = driveLpBassL + hiDriveL * (1f - driveWet) + dl * driveWet;
                    r = driveLpBassR + hiDriveR * (1f - driveWet) + dr * driveWet;
                }

                // 4. 22Hz Subsonic Protection + 10-Band EQ + 85Hz Bass Shelf + Anti-Mud + Vocal Clarity
                if (!subsonicHpf.bypass) {
                    l = subsonicHpf.processL(l);
                    r = subsonicHpf.processR(r);
                }
                for (int b = 0; b < 10; b++) {
                    if (!eq[b].bypass) {
                        l = eq[b].processL(l);
                        r = eq[b].processR(r);
                    }
                }
                if (!bassShelf.bypass) {
                    l = bassShelf.processL(l);
                    r = bassShelf.processR(r);
                }
                if (!antiMudCarve.bypass) {
                    l = antiMudCarve.processL(l);
                    r = antiMudCarve.processR(r);
                }
                if (!vocalPresence.bypass) {
                    l = vocalPresence.processL(l);
                    r = vocalPresence.processR(r);
                }
                if (!vocalAir.bypass) {
                    l = vocalAir.processL(l);
                    r = vocalAir.processR(r);
                }

                // 5. Post-EQ <120Hz Bass Split + Dedicated Bass Band Peak Control (Zero vocal IMD crackle!)
                float bassL = 0f, bassR = 0f, bassMono = 0f, hiL = l, hiR = r;
                if (needPostBassSplit) {
                    postLpBassL += lpCoeff120 * (l - postLpBassL);
                    postLpBassR += lpCoeff120 * (r - postLpBassR);
                    bassL = postLpBassL;
                    bassR = postLpBassR;
                    hiL = l - bassL;
                    hiR = r - bassR;

                    if (hasBassControl) {
                        float bassPeak = Math.max(Math.abs(bassL), Math.abs(bassR));
                        bassEnvPeak = (bassPeak > bassEnvPeak)
                                ? (bassEnvPeak * bassAttackCoeff + bassPeak * (1f - bassAttackCoeff))
                                : (bassEnvPeak * bassReleaseCoeff);
                        if (bassEnvPeak > 0.60f) {
                            float bassGain = 0.60f / bassEnvPeak;
                            bassL *= bassGain;
                            bassR *= bassGain;
                        }
                        bassL = softLimitRange(bassL, 0.60f, 0.14f); // max 0.74f
                        bassR = softLimitRange(bassR, 0.60f, 0.14f);
                    } else {
                        bassEnvPeak = 0f;
                    }
                    bassMono = 0.5f * (bassL + bassR);
                }

                // 6. Vivo 360° Panoramic Surround (Only widens >120Hz Side; keeps vocals & bass solid)
                if (hasPano) {
                    float mid = 0.5f * (hiL + hiR);
                    float side = 0.5f * (hiL - hiR);
                    sideDelay[sideIdx] = side;
                    float delayedSide = sideDelay[(sideIdx - panoDelaySamples) & ringMask];
                    sideIdx = (sideIdx + 1) & ringMask;

                    float wideSide = side * panoSideBoost + delayedSide * 0.14f;
                    hiL = mid + wideSide;
                    hiR = mid - wideSide;
                    l = bassMono + hiL;
                    r = bassMono + hiR;
                } else if (hasBassControl) {
                    l = bassL + hiL;
                    r = bassR + hiR;
                }

                // 7. 8D Spatial Panning
                if (has8D) {
                    angle += stepRad;
                    if (angle >= Math.PI * 2.0) angle -= Math.PI * 2.0;
                    else if (angle < 0.0) angle += Math.PI * 2.0;

                    float panInL = p.eightDBassCenter ? hiL : l;
                    float panInR = p.eightDBassCenter ? hiR : r;

                    haasL[haasIdx] = panInL;
                    haasR[haasIdx] = panInR;
                    float sinA = (float) Math.sin(angle);
                    float pan = sinA * amt8D;

                    float fDelayL = pan > 0f ? pan * maxHaasDelay : 0f;
                    float fDelayR = pan < 0f ? -pan * maxHaasDelay : 0f;

                    int dL0 = (int) fDelayL;
                    float fracL = fDelayL - dL0;
                    float sL0 = haasL[(haasIdx - dL0) & ringMask];
                    float sL1 = haasL[(haasIdx - dL0 - 1) & ringMask];
                    float delL = sL0 + (sL1 - sL0) * fracL;

                    int dR0 = (int) fDelayR;
                    float fracR = fDelayR - dR0;
                    float sR0 = haasR[(haasIdx - dR0) & ringMask];
                    float sR1 = haasR[(haasIdx - dR0 - 1) & ringMask];
                    float delR = sR0 + (sR1 - sR0) * fracR;

                    haasIdx = (haasIdx + 1) & ringMask;

                    float gainL = Math.max(0.18f, 1.0f - Math.max(0f, pan) * 0.78f);
                    float gainR = Math.max(0.18f, 1.0f - Math.max(0f, -pan) * 0.78f);

                    float outHiL = delL * gainL;
                    float outHiR = delR * gainR;

                    if (p.eightDMode == 0) {
                        float front = 0.5f + 0.5f * (float) Math.cos(angle);
                        float alpha = (0.35f + 0.65f * front) * heightFactor;
                        occL += alpha * (outHiL - occL);
                        occR += alpha * (outHiR - occR);
                        outHiL = outHiL * (1f - amt8D * 0.45f) + occL * (amt8D * 0.45f);
                        outHiR = outHiR * (1f - amt8D * 0.45f) + occR * (amt8D * 0.45f);
                    }

                    l = (p.eightDBassCenter ? bassMono : 0f) + outHiL;
                    r = (p.eightDBassCenter ? bassMono : 0f) + outHiR;
                }

                // 8. Stereo Schroeder Reverb
                if (hasReverb) {
                    float inMono = (l + r) * 0.25f;
                    float outL = 0f, outR = 0f;
                    for (int c = 0; c < 4; c++) {
                        int idxL = combIdxL[c];
                        float yL = combL[c][idxL];
                        combLpL[c] = yL * 0.8f + combLpL[c] * 0.2f;
                        combL[c][idxL] = inMono + combLpL[c] * revFeedback;
                        combIdxL[c] = (idxL + 1) % combL[c].length;
                        outL += yL;

                        int idxR = combIdxR[c];
                        float yR = combR[c][idxR];
                        combLpR[c] = yR * 0.8f + combLpR[c] * 0.2f;
                        combR[c][idxR] = inMono + combLpR[c] * revFeedback;
                        combIdxR[c] = (idxR + 1) % combR[c].length;
                        outR += yR;
                    }
                    for (int a = 0; a < 2; a++) {
                        int iL = apIdxL[a];
                        float bL = apL[a][iL];
                        float wL = outL + bL * 0.5f;
                        float vL = bL - wL * 0.5f;
                        apL[a][iL] = wL;
                        apIdxL[a] = (iL + 1) % apL[a].length;
                        outL = vL;

                        int iR = apIdxR[a];
                        float bR = apR[a][iR];
                        float wR = outR + bR * 0.5f;
                        float vR = bR - wR * 0.5f;
                        apR[a][iR] = wR;
                        apIdxR[a] = (iR + 1) % apR[a].length;
                        outR = vR;
                    }
                    l = l * (1f - revWet * 0.22f) + outL * revWet;
                    r = r * (1f - revWet * 0.22f) + outR * revWet;
                }

                // 9. Stereo-Linked Master Envelope Limiter + Soft-Knee Safety Saturator
                if (!Float.isFinite(l) || !Float.isFinite(r)) {
                    resetAllFilterStates();
                    l = 0f;
                    r = 0f;
                } else {
                    float peak = Math.max(Math.abs(l), Math.abs(r));
                    envPeak = (peak > envPeak)
                            ? (envPeak * envAttackCoeff + peak * (1f - envAttackCoeff))
                            : (envPeak * envReleaseCoeff);
                    if (envPeak > 0.86f) {
                        float compGain = 0.86f / envPeak;
                        l *= compGain;
                        r *= compGain;
                    }
                    l = clamp(softLimitRange(l, 0.86f, 0.12f), -0.98f, 0.98f);
                    r = clamp(softLimitRange(r, 0.86f, 0.12f), -0.98f, 0.98f);
                }

                if (isFloat) {
                    buf.putFloat(pos, l);
                    buf.putFloat(pos + 4, r);
                } else {
                    int sL = Math.max(-32766, Math.min(32766, Math.round(l * 32766f)));
                    int sR = Math.max(-32766, Math.min(32766, Math.round(r * 32766f)));
                    buf.putShort(pos, (short) sL);
                    buf.putShort(pos + 2, (short) sR);
                }
            }
            if (has8D) liveEightDAngleRad = angle;
        }
    }
}
