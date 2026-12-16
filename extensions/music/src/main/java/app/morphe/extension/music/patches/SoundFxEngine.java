package app.morphe.extension.music.patches;

import android.media.AudioFormat;
import android.media.AudioTrack;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class SoundFxEngine {

    public static final int[] BAND_FREQS = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    public static final String[] BAND_LABELS = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};

    public static final class Profile {
        public boolean enabled = false;
        public String preset = "Flat";
        public final float[] eqDb = new float[10]; // -12..+12 dB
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
    private static volatile double liveEightDAngleRad = 0.0;
    private static volatile DspState dspState;

    private static final ThreadLocal<ByteBuffer> SCRATCH_BUF = new ThreadLocal<>();

    private SoundFxEngine() {}

    public static synchronized Profile getProfile() {
        if (!loaded) {
            loadFromSettings();
            loaded = true;
        }
        return activeProfile.copy();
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
        applyAndSaveInternal(p, true);
    }

    private static synchronized void applyAndSaveInternal(Profile p, boolean recordUndo) {
        if (!loaded) {
            loadFromSettings();
            loaded = true;
        }
        if (recordUndo) {
            previousProfile = activeProfile.copy();
        }
        Profile clean = p.copy();
        activeProfile = clean;
        saveToSettings(clean);

        if (dspState != null) {
            dspState.markFiltersDirty();
        }

        try {
            float targetSpeed = clean.enabled ? clamp(clean.speed, 0.5f, 2.0f) : 1.0f;
            float targetPitch = (clean.enabled && clean.pitchFollows) ? targetSpeed : 1.0f;
            PlaybackSpeedPatch.saveSettings(targetSpeed, targetPitch, clean.enabled && clean.pitchFollows);
        } catch (Exception ex) {
            Logger.printDebug(() -> "Speed sync skipped: " + ex.getMessage());
        }
    }

    public static void applyPreset(Profile p, String presetName) {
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

        switch (presetName) {
            case "Panoramic 360°":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2f, 1f, 0f, 0f, 1f, 2f, 2.5f, 3f, 2.5f}, 0, p.eqDb, 0, 10);
                p.panoramic360 = true;
                p.panoramicWidthPct = 85;
                p.vocalClarityPct = 55;
                p.megaBassPct = 20;
                p.reverbPct = 18;
                p.roomPct = 60;
                break;
            case "Hi-Fi Live":
                p.enabled = true;
                System.arraycopy(new float[]{2.5f, 2f, 1f, -0.5f, 0f, 1f, 2f, 3f, 3.5f, 3f}, 0, p.eqDb, 0, 10);
                p.panoramic360 = true;
                p.panoramicWidthPct = 75;
                p.vocalClarityPct = 45;
                p.reverbPct = 28;
                p.roomPct = 70;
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
                p.vocalClarityPct = 40;
                break;
            case "Bass boost":
                p.enabled = true;
                System.arraycopy(new float[]{4.5f, 4f, 2f, -1f, 0f, 0f, 1f, 1.5f, 2f, 1.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 4.0f;
                p.megaBassPct = 35;
                p.vocalClarityPct = 25;
                break;
            case "DJ Club":
                p.enabled = true;
                System.arraycopy(new float[]{6f, 5f, 2.5f, -1.5f, 0f, 1f, 2.5f, 3.5f, 4.5f, 4f}, 0, p.eqDb, 0, 10);
                p.bassDb = 5.5f;
                p.megaBassPct = 80;
                p.vocalClarityPct = 45;
                p.drivePct = 14;
                p.reverbPct = 12;
                p.panoramic360 = true;
                p.panoramicWidthPct = 70;
                break;
            case "Vinyl":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2.5f, 2f, 1.5f, 1f, 0.5f, 0f, -1f, -2.5f, -4f}, 0, p.eqDb, 0, 10);
                p.drivePct = 24;
                p.reverbPct = 10;
                p.roomPct = 35;
                break;
            case "Jazz":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2.5f, 1.5f, 0.5f, 1f, 1.5f, 1f, 1.5f, 2.5f, 2f}, 0, p.eqDb, 0, 10);
                p.vocalClarityPct = 30;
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
                p.drivePct = 20;
                p.vocalClarityPct = 35;
                p.panoramic360 = true;
                p.panoramicWidthPct = 60;
                break;
            case "CRL":
                p.enabled = true;
                System.arraycopy(new float[]{6f, 5f, 2f, -1.5f, -0.5f, 1f, 2.5f, 4f, 5f, 4.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 5.0f;
                p.megaBassPct = 70;
                p.vocalClarityPct = 55;
                p.reverbPct = 24;
                p.roomPct = 65;
                p.panoramic360 = true;
                p.panoramicWidthPct = 85;
                break;
            case "Slowed + reverb":
                p.enabled = true;
                System.arraycopy(new float[]{2f, 2f, 1f, -0.5f, 0f, 0.5f, 0f, -0.5f, -1.5f, -2f}, 0, p.eqDb, 0, 10);
                p.bassDb = 2.5f;
                p.reverbPct = 42;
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
                p.eightDBassCenter = true;
                p.panoramic360 = true;
                p.panoramicWidthPct = 75;
                p.vocalClarityPct = 35;
                p.reverbPct = 22;
                p.roomPct = 58;
                break;
            default: // Flat
                break;
        }
    }

    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        Profile p = getProfile();
        if (!p.enabled || sizeInBytes <= 0 || buffer == null) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int channels = track.getChannelCount();
        int encoding = track.getAudioFormat();
        if (channels != 2 || (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT)) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        ByteBuffer processed = processToScratch(track, buffer, sizeInBytes, p);
        int origPos = buffer.position();
        int written = track.write(processed, sizeInBytes, writeMode);
        if (written > 0) {
            buffer.position(origPos + written);
        }
        return written;
    }

    public static ByteBuffer processToScratch(AudioTrack track, ByteBuffer src, int sizeInBytes, Profile p) {
        int sampleRate = Math.max(8000, track.getSampleRate());
        if (dspState == null || dspState.sampleRate != sampleRate) {
            dspState = new DspState(sampleRate);
        }

        ByteBuffer scratch = SCRATCH_BUF.get();
        if (scratch == null || scratch.capacity() < sizeInBytes) {
            scratch = ByteBuffer.allocateDirect(sizeInBytes).order(ByteOrder.LITTLE_ENDIAN);
            SCRATCH_BUF.set(scratch);
        }
        scratch.clear();

        ByteBuffer dup = src.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        dup.limit(src.position() + sizeInBytes);
        scratch.put(dup);
        scratch.flip();
        scratch.order(ByteOrder.LITTLE_ENDIAN);

        dspState.processStereo(scratch, sizeInBytes, track.getAudioFormat() == AudioFormat.ENCODING_PCM_FLOAT, p);
        scratch.rewind();
        return scratch;
    }

    private static void loadFromSettings() {
        try {
            String raw = Settings.SOUND_FX_CONFIG.get();
            if (raw == null || raw.trim().isEmpty()) return;
            JSONObject o = new JSONObject(raw);
            Profile p = new Profile();
            p.enabled = o.optBoolean("enabled", false);
            p.preset = o.optString("preset", "Flat");
            JSONArray eq = o.optJSONArray("eq");
            if (eq != null) {
                for (int i = 0; i < Math.min(10, eq.length()); i++) {
                    p.eqDb[i] = (float) eq.optDouble(i, 0.0);
                }
            }
            p.bassDb = (float) o.optDouble("bass", 0.0);
            p.reverbPct = o.optInt("reverb", 0);
            p.drivePct = o.optInt("drive", 0);
            p.roomPct = o.optInt("room", 50);
            p.speed = (float) o.optDouble("speed", 1.0);
            p.pitchFollows = o.optBoolean("pitchFollows", true);
            p.panoramic360 = o.optBoolean("pano360", false);
            p.panoramicWidthPct = o.optInt("panoWidth", 65);
            p.megaBassPct = o.optInt("megaBass", 0);
            p.vocalClarityPct = o.optInt("vocalClarity", 0);
            p.eightDEnabled = o.optBoolean("8d", false);
            p.eightDMode = o.optInt("8dMode", 0);
            p.eightDAmountPct = o.optInt("8dAmt", 100);
            p.eightDTurnsPerMin = (float) o.optDouble("8dTpm", 6.0);
            p.eightDHeightPct = o.optInt("8dHeight", 30);
            p.eightDBassCenter = o.optBoolean("8dBassCenter", true);
            p.eightDReverse = o.optBoolean("8dRev", false);
            activeProfile = p;
        } catch (Exception ignored) {}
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

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    // =========================================================================
    // Precision Biquad Filter + 3-Way DeepField Spatial DSP
    // =========================================================================

    private static final class Biquad {
        float b0 = 1f, b1 = 0f, b2 = 0f, a1 = 0f, a2 = 0f;
        float z1L, z2L, z1R, z2R;
        boolean bypass = true;

        void setPeaking(int sr, float fc, float q, float dbGain) {
            if (Math.abs(dbGain) < 0.05f || fc >= sr * 0.45f) {
                bypass = true;
                return;
            }
            bypass = false;
            double a = Math.pow(10.0, dbGain / 40.0);
            double w0 = 2.0 * Math.PI * fc / sr;
            double cosW0 = Math.cos(w0);
            double alpha = Math.sin(w0) / (2.0 * q);
            double a0 = 1.0 + alpha / a;

            b0 = (float) ((1.0 + alpha * a) / a0);
            b1 = (float) ((-2.0 * cosW0) / a0);
            b2 = (float) ((1.0 - alpha * a) / a0);
            a1 = (float) ((-2.0 * cosW0) / a0);
            a2 = (float) ((1.0 - alpha / a) / a0);
        }

        void setLowShelf(int sr, float fc, float dbGain) {
            if (Math.abs(dbGain) < 0.05f) {
                bypass = true;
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
            b0 = (float) ((a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0);
            b1 = (float) ((2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0);
            b2 = (float) ((a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0);
            a1 = (float) ((-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0);
            a2 = (float) (((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0);
        }

        float processL(float x) {
            float y = b0 * x + z1L;
            z1L = b1 * x - a1 * y + z2L;
            z2L = b2 * x - a2 * y;
            return y;
        }

        float processR(float x) {
            float y = b0 * x + z1R;
            z1R = b1 * x - a1 * y + z2R;
            z2R = b2 * x - a2 * y;
            return y;
        }
    }

    private static final class DspState {
        final int sampleRate;
        final Biquad[] eq = new Biquad[10];
        final Biquad bassShelf = new Biquad();
        final Biquad antiMudCarve = new Biquad();
        final Biquad vocalPresence = new Biquad();
        final Biquad vocalAir = new Biquad();
        volatile boolean dirty = true;
        float headroomScale = 1.0f;

        // 18Hz DC Blocker
        float dcInL = 0f, dcOutL = 0f, dcInR = 0f, dcOutR = 0f;

        // 120Hz Low/High Crossover for DeepField & 8D
        final float lpCoeff120;
        float lpBassL = 0f, lpBassR = 0f;
        float occL = 0f, occR = 0f;

        // Stereo Decorrelation & Haas Delay
        final float[] sideDelay = new float[64];
        int sideIdx = 0;
        final int panoDelaySamples;
        final float[] haasL = new float[64];
        final float[] haasR = new float[64];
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

        DspState(int sampleRate) {
            this.sampleRate = sampleRate;
            for (int i = 0; i < 10; i++) eq[i] = new Biquad();
            this.lpCoeff120 = (float) (1.0 - Math.exp(-2.0 * Math.PI * 120.0 / sampleRate));
            this.panoDelaySamples = Math.min(48, Math.max(6, Math.round(0.00032f * sampleRate)));

            int[] combBase = {1116, 1188, 1277, 1356};
            int[] apBase = {556, 441};
            float scale = sampleRate / 44100f;
            for (int i = 0; i < 4; i++) {
                int lenL = Math.max(64, Math.round(combBase[i] * scale));
                int lenR = lenL + 23;
                combL[i] = new float[lenL];
                combR[i] = new float[lenR];
            }
            for (int i = 0; i < 2; i++) {
                int lenL = Math.max(32, Math.round(apBase[i] * scale));
                int lenR = lenL + 17;
                apL[i] = new float[lenL];
                apR[i] = new float[lenR];
            }
        }

        void markFiltersDirty() {
            dirty = true;
        }

        void syncFilters(Profile p) {
            if (!dirty) return;
            dirty = false;

            float maxPositiveBoost = 0f;
            for (int i = 0; i < 10; i++) {
                eq[i].setPeaking(sampleRate, BAND_FREQS[i], 1.6f, p.eqDb[i]);
                if (p.eqDb[i] > maxPositiveBoost) maxPositiveBoost = p.eqDb[i];
            }

            // Combine Tone Bass + DeepField Mega Bass strictly below 75 Hz
            float totalSubBoostDb = p.bassDb + (p.megaBassPct / 100f) * 5.0f;
            bassShelf.setLowShelf(sampleRate, 68f, Math.min(11.0f, totalSubBoostDb));

            // Studio Anti-Mud Carve at 260 Hz so heavy bass never clouds the singer's voice
            float mudCutDb = (totalSubBoostDb > 1.5f)
                    ? -Math.min(2.8f, totalSubBoostDb * 0.25f) : 0f;
            antiMudCarve.setPeaking(sampleRate, 260f, 1.2f, mudCutDb);

            // Crystal Clear Vocal Presence (2.3 kHz) & Air (7.5 kHz)
            float vocalDb = (p.vocalClarityPct / 100f) * 4.5f;
            vocalPresence.setPeaking(sampleRate, 2350f, 1.05f, vocalDb);
            vocalAir.setPeaking(sampleRate, 7500f, 1.2f, vocalDb * 0.55f);

            // Dynamic headroom protection so boosted bass never pushes vocals into clipping fuzz
            float effectivePeakBoost = Math.max(maxPositiveBoost, totalSubBoostDb);
            headroomScale = (effectivePeakBoost > 1.5f)
                    ? (float) Math.pow(10.0, -(effectivePeakBoost * 0.38) / 20.0)
                    : 1.0f;
        }

        void processStereo(ByteBuffer buf, int sizeInBytes, boolean isFloat, Profile p) {
            syncFilters(p);

            final int frameBytes = isFloat ? 8 : 4;
            final int frames = sizeInBytes / frameBytes;

            final boolean hasDrive = p.drivePct > 0;
            final float driveGain = 1.0f + (p.drivePct / 100f) * 2.2f;
            final float driveNorm = (float) Math.tanh(driveGain);
            final float driveWet = (p.drivePct / 100f) * 0.38f;

            final boolean hasReverb = p.reverbPct > 0;
            final float revFeedback = 0.65f + (p.roomPct / 100f) * 0.20f;
            final float revWet = (p.reverbPct / 100f) * 0.34f;

            final boolean hasPano = p.panoramic360 && p.panoramicWidthPct > 0;
            final float panoSideBoost = 1.0f + (p.panoramicWidthPct / 100f) * 0.65f;

            final boolean has8D = p.eightDEnabled && p.eightDAmountPct > 0;
            final float amt8D = p.eightDAmountPct / 100f;
            final double stepRad = (2.0 * Math.PI * (p.eightDTurnsPerMin / 60.0) / sampleRate)
                    * (p.eightDReverse ? -1.0 : 1.0);
            final int maxHaasDelay = Math.min(20, Math.max(4, Math.round(0.00035f * sampleRate)));
            final float heightFactor = 1.0f - (p.eightDHeightPct / 100f) * 0.35f;

            for (int i = 0; i < frames; i++) {
                int pos = i * frameBytes;
                float l = isFloat ? buf.getFloat(pos) : (buf.getShort(pos) / 32768f);
                float r = isFloat ? buf.getFloat(pos + 4) : (buf.getShort(pos + 2) / 32768f);

                // 1. 18Hz DC Blocker + Headroom Protection
                float nextDcL = l - dcInL + 0.997f * dcOutL;
                dcInL = l; dcOutL = nextDcL;
                float nextDcR = r - dcInR + 0.997f * dcOutR;
                dcInR = r; dcOutR = nextDcR;
                l = nextDcL * headroomScale;
                r = nextDcR * headroomScale;

                // 2. 10-Band Powered Equalizer
                for (int b = 0; b < 10; b++) {
                    if (!eq[b].bypass) {
                        l = eq[b].processL(l);
                        r = eq[b].processR(r);
                    }
                }

                // 3. Isolated Sub-Bass + Anti-Mud Carve + Vocal Clarity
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

                // 4. Crossover Split (<120Hz Bass vs >120Hz Mids/Highs) for Panoramic 360° & 8D
                float bassMono = 0f, hiL = l, hiR = r;
                if (hasPano || (has8D && p.eightDBassCenter)) {
                    lpBassL += lpCoeff120 * (l - lpBassL);
                    lpBassR += lpCoeff120 * (r - lpBassR);
                    bassMono = 0.5f * (lpBassL + lpBassR);
                    hiL = l - lpBassL;
                    hiR = r - lpBassR;
                }

                // 5. Vivo 360° Panoramic Surround (Only widens >120Hz Side; keeps vocals & bass solid!)
                if (hasPano) {
                    float mid = 0.5f * (hiL + hiR);
                    float side = 0.5f * (hiL - hiR);
                    sideDelay[sideIdx] = side;
                    float delayedSide = sideDelay[(sideIdx - panoDelaySamples + 64) & 63];
                    sideIdx = (sideIdx + 1) & 63;

                    float wideSide = side * panoSideBoost + delayedSide * 0.16f;
                    hiL = mid + wideSide;
                    hiR = mid - wideSide;
                    l = bassMono + hiL;
                    r = bassMono + hiR;
                }

                // 6. Warm Tube Drive
                if (hasDrive) {
                    float dl = (float) Math.tanh(l * driveGain) / driveNorm;
                    float dr = (float) Math.tanh(r * driveGain) / driveNorm;
                    l = l * (1f - driveWet) + dl * driveWet;
                    r = r * (1f - driveWet) + dr * driveWet;
                }

                // 7. 8D Spatial Panning
                if (has8D) {
                    angle += stepRad;
                    if (angle > Math.PI * 2.0) angle -= Math.PI * 2.0;
                    else if (angle < 0.0) angle += Math.PI * 2.0;

                    float panInL = p.eightDBassCenter ? (l - lpBassL) : l;
                    float panInR = p.eightDBassCenter ? (r - lpBassR) : r;

                    haasL[haasIdx] = panInL;
                    haasR[haasIdx] = panInR;
                    float sinA = (float) Math.sin(angle);
                    float pan = sinA * amt8D;

                    int dL = pan > 0 ? Math.round(pan * maxHaasDelay) : 0;
                    int dR = pan < 0 ? Math.round(-pan * maxHaasDelay) : 0;
                    float delL = haasL[(haasIdx - dL + 64) & 63];
                    float delR = haasR[(haasIdx - dR + 64) & 63];
                    haasIdx = (haasIdx + 1) & 63;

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
                        float vL = -outL + bL;
                        apL[a][iL] = outL + bL * 0.5f;
                        apIdxL[a] = (iL + 1) % apL[a].length;
                        outL = vL;

                        int iR = apIdxR[a];
                        float bR = apR[a][iR];
                        float vR = -outR + bR;
                        apR[a][iR] = outR + bR * 0.5f;
                        apIdxR[a] = (iR + 1) % apR[a].length;
                        outR = vR;
                    }
                    l = l * (1f - revWet * 0.25f) + outL * revWet;
                    r = r * (1f - revWet * 0.25f) + outR * revWet;
                }

                // 9. Transparent Soft Peak Limiter
                l = softLimit(l);
                r = softLimit(r);

                if (isFloat) {
                    buf.putFloat(pos, l);
                    buf.putFloat(pos + 4, r);
                } else {
                    buf.putShort(pos, (short) Math.round(l * 32767f));
                    buf.putShort(pos + 2, (short) Math.round(r * 32767f));
                }
            }
            if (has8D) liveEightDAngleRad = angle;
        }

        private static float softLimit(float x) {
            if (!Float.isFinite(x)) return 0f;
            float abs = Math.abs(x);
            if (abs <= 0.92f) return x;
            float sign = x >= 0f ? 1f : -1f;
            return sign * (0.92f + 0.08f * (float) Math.tanh((abs - 0.92f) / 0.08f));
        }
    }
}
