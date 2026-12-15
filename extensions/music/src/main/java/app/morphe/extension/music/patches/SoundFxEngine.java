package app.morphe.extension.music.patches;

import android.media.AudioFormat;
import android.media.AudioTrack;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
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
        public final float[] eqDb = new float[10]; // -12..+12 dB
        public float bassDb = 0f;                  // 0..12 dB
        public int reverbPct = 0;                  // 0..100
        public int drivePct = 0;                   // 0..100
        public int roomPct = 50;                   // 0..100
        public float speed = 1.0f;                 // 0.50..2.00
        public boolean pitchFollows = true;

        // 8D Audio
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

    private static final class TrackSession {
        DspState dsp;
        ByteBuffer pendingProcessed;
        WeakReference<ByteBuffer> lastSrcRef;
        int expectedSrcPos;
        int expectedSrcRemaining;

        void resetPending() {
            expectedSrcRemaining = 0;
            lastSrcRef = null;
            if (pendingProcessed != null) {
                pendingProcessed.clear().limit(0);
            }
        }
    }

    private static volatile Profile activeProfile = new Profile();
    private static volatile Profile previousProfile = null;
    private static volatile boolean loaded = false;
    private static volatile long profileVersion = 1L;
    private static volatile double liveEightDAngleRad = 0.0;
    private static volatile DspState fallbackDspState;

    private static final Map<AudioTrack, TrackSession> TRACK_SESSIONS = new WeakHashMap<>();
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
        profileVersion++;
        saveToSettings(clean);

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
        p.eightDEnabled = false;

        switch (presetName) {
            case "Bass boost":
                p.enabled = true;
                float[] bass = {5.0f, 3.5f, 1.0f, -1.0f, 0f, 0f, 1.0f, 1.5f, 1.5f, 1.0f};
                System.arraycopy(bass, 0, p.eqDb, 0, 10);
                p.bassDb = 4.5f;
                p.drivePct = 8;
                break;
            case "DJ Club":
                p.enabled = true;
                float[] dj = {5.0f, 4.0f, 1.0f, -1.5f, -0.5f, 0.5f, 2.0f, 3.0f, 3.5f, 2.5f};
                System.arraycopy(dj, 0, p.eqDb, 0, 10);
                p.bassDb = 4.5f;
                p.drivePct = 10;
                p.reverbPct = 12;
                p.roomPct = 45;
                break;
            case "Slowed + reverb":
                p.enabled = true;
                float[] slowed = {2.0f, 2.0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -1.0f, -1.5f};
                System.arraycopy(slowed, 0, p.eqDb, 0, 10);
                p.bassDb = 2.5f;
                p.reverbPct = 38;
                p.roomPct = 68;
                p.speed = 0.85f;
                p.pitchFollows = true;
                break;
            case "Nightcore":
                p.enabled = true;
                float[] nc = {2.0f, 1.5f, 0.5f, 0f, 0.5f, 1.5f, 2.5f, 3.0f, 3.0f, 2.5f};
                System.arraycopy(nc, 0, p.eqDb, 0, 10);
                p.speed = 1.22f;
                p.pitchFollows = true;
                break;
            case "8D":
                p.enabled = true;
                float[] eightD = {1.5f, 1.0f, 0f, -0.5f, 0f, 0.5f, 1.0f, 1.0f, 1.0f, 0.5f};
                System.arraycopy(eightD, 0, p.eqDb, 0, 10);
                p.eightDEnabled = true;
                p.eightDMode = 0;
                p.eightDAmountPct = 100;
                p.eightDTurnsPerMin = 6.0f;
                p.eightDBassCenter = true;
                p.reverbPct = 20;
                p.roomPct = 58;
                break;
            default: // Flat
                break;
        }
    }

    private static TrackSession getSession(AudioTrack track) {
        synchronized (TRACK_SESSIONS) {
            TrackSession s = TRACK_SESSIONS.get(track);
            if (s == null) {
                s = new TrackSession();
                TRACK_SESSIONS.put(track, s);
            }
            return s;
        }
    }

    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        if (buffer == null || sizeInBytes <= 0) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        Profile p = getProfile();
        if (!p.enabled) {
            TrackSession session = getSession(track);
            synchronized (session) {
                session.resetPending();
            }
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int channels = track.getChannelCount();
        int encoding = track.getAudioFormat();
        if (channels != 2 || (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT)) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int toProcess = Math.min(sizeInBytes, buffer.remaining());
        if (toProcess <= 0) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int sampleRate = Math.max(8000, track.getSampleRate());
        TrackSession session = getSession(track);
        synchronized (session) {
            int origPos = buffer.position();
            boolean sameSrc = session.lastSrcRef != null && session.lastSrcRef.get() == buffer;
            boolean isPartialRetry = sameSrc
                    && session.pendingProcessed != null
                    && session.pendingProcessed.remaining() == toProcess
                    && origPos == session.expectedSrcPos
                    && toProcess == session.expectedSrcRemaining;

            if (!isPartialRetry) {
                if (session.dsp == null || session.dsp.sampleRate != sampleRate) {
                    session.dsp = new DspState(sampleRate);
                }
                if (session.pendingProcessed == null || session.pendingProcessed.capacity() < toProcess) {
                    session.pendingProcessed = ByteBuffer.allocateDirect(toProcess).order(ByteOrder.LITTLE_ENDIAN);
                }

                ByteBuffer processed = session.pendingProcessed;
                processed.clear();

                ByteBuffer dup = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                dup.limit(origPos + toProcess);
                processed.put(dup);
                processed.flip();
                processed.order(ByteOrder.LITTLE_ENDIAN);

                session.dsp.processStereo(processed, toProcess, encoding == AudioFormat.ENCODING_PCM_FLOAT, p);
                processed.position(0);
                processed.limit(toProcess);
                session.lastSrcRef = new WeakReference<>(buffer);
            }

            ByteBuffer processed = session.pendingProcessed;
            int procStartPos = processed.position();
            int written = track.write(processed, toProcess, writeMode);
            if (written > 0) {
                buffer.position(origPos + written);
                processed.position(procStartPos + written);
                session.expectedSrcPos = origPos + written;
                session.expectedSrcRemaining = toProcess - written;
                if (session.expectedSrcRemaining <= 0) {
                    session.lastSrcRef = null;
                }
            } else if (written == 0) {
                processed.position(procStartPos);
                session.expectedSrcPos = origPos;
                session.expectedSrcRemaining = toProcess;
            } else {
                session.resetPending();
            }
            return written;
        }
    }

    public static ByteBuffer processToScratch(AudioTrack track, ByteBuffer src, int sizeInBytes, Profile p) {
        int sampleRate = Math.max(8000, track.getSampleRate());
        if (fallbackDspState == null || fallbackDspState.sampleRate != sampleRate) {
            fallbackDspState = new DspState(sampleRate);
        }

        int toProcess = Math.min(sizeInBytes, src.remaining());
        ByteBuffer scratch = SCRATCH_BUF.get();
        if (scratch == null || scratch.capacity() < toProcess) {
            scratch = ByteBuffer.allocateDirect(toProcess).order(ByteOrder.LITTLE_ENDIAN);
            SCRATCH_BUF.set(scratch);
        }
        scratch.clear();

        ByteBuffer dup = src.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        dup.limit(src.position() + toProcess);
        scratch.put(dup);
        scratch.flip();
        scratch.order(ByteOrder.LITTLE_ENDIAN);

        fallbackDspState.processStereo(scratch, toProcess, track.getAudioFormat() == AudioFormat.ENCODING_PCM_FLOAT, p);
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

    private static int nextPow2(int v) {
        int p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    private static final class Biquad {
        float b0 = 1f, b1 = 0f, b2 = 0f, a1 = 0f, a2 = 0f;
        float z1L, z2L, z1R, z2R;
        boolean bypass = true;

        void reset() {
            z1L = z2L = z1R = z2R = 0f;
        }

        void setPeaking(int sr, float fc, float q, float dbGain) {
            if (Math.abs(dbGain) < 0.05f || fc >= sr * 0.45f) {
                bypass = true;
                reset();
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
            if (Math.abs(dbGain) < 0.05f || fc >= sr * 0.45f) {
                bypass = true;
                reset();
                return;
            }
            bypass = false;
            double a = Math.pow(10.0, dbGain / 40.0);
            double w0 = 2.0 * Math.PI * fc / sr;
            double cosW0 = Math.cos(w0);
            double sinW0 = Math.sin(w0);
            double alpha = sinW0 / 2.0 * Math.sqrt((a + 1.0 / a) * (1.0 / 0.75 - 1.0) + 2.0);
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
        long syncedVersion = -1L;

        // Smooth parameter targets (anti-zipper)
        final float paramSmoothCoeff;
        float targetPreGain = 1.0f;
        float currentPreGain = 1.0f;

        // 20Hz DC blocker
        final float dcR;
        float dcInL = 0f, dcOutL = 0f;
        float dcInR = 0f, dcOutR = 0f;

        // Analog drive warm low-pass
        final float driveLpCoeff;
        float driveLpL = 0f, driveLpR = 0f;

        // 8D state (supports up to 384kHz dynamically)
        final float lpCoeff;
        float lpBassL = 0f, lpBassR = 0f;
        float occL = 0f, occR = 0f;
        final float[] haasL;
        final float[] haasR;
        final int haasMask;
        int haasIdx = 0;
        double angle = 0.0;

        // Reverb pre-delay, band-limiting, combs, lattice allpasses
        final float revHpCoeff;
        final float revInLpCoeff;
        final float revTankDamp;
        float revHpState = 0f;
        float revInLpState = 0f;
        final float[] revPreBuf;
        final int revPreMask;
        int revPreIdx = 0;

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

        // Look-Ahead Brickwall Limiter (~1.8ms)
        final float[] limBufL;
        final float[] limBufR;
        final int limMask;
        final int lookAheadLen;
        int limIdx = 0;
        float limEnv = 0f;
        float limGain = 1.0f;
        final float limEnvRelCoeff;
        final float limAtkCoeff;
        final float limRelCoeff;

        DspState(int sampleRate) {
            this.sampleRate = sampleRate;
            for (int i = 0; i < 10; i++) eq[i] = new Biquad();

            this.paramSmoothCoeff = (float) (1.0 - Math.exp(-1.0 / (0.015 * sampleRate)));
            this.dcR = clamp((float) (1.0 - (2.0 * Math.PI * 20.0 / sampleRate)), 0.990f, 0.9995f);
            this.driveLpCoeff = (float) (1.0 - Math.exp(-2.0 * Math.PI * 7200.0 / sampleRate));
            this.lpCoeff = (float) (1.0 - Math.exp(-2.0 * Math.PI * 125.0 / sampleRate));

            int haasSize = nextPow2(Math.max(64, Math.round(0.002f * sampleRate)));
            this.haasL = new float[haasSize];
            this.haasR = new float[haasSize];
            this.haasMask = haasSize - 1;

            this.revHpCoeff = (float) (1.0 - Math.exp(-2.0 * Math.PI * 220.0 / sampleRate));
            this.revInLpCoeff = (float) (1.0 - Math.exp(-2.0 * Math.PI * 7500.0 / sampleRate));
            this.revTankDamp = (float) Math.exp(-2.0 * Math.PI * 4600.0 / sampleRate);

            int revPreSize = nextPow2(Math.max(128, Math.round(0.032f * sampleRate)));
            this.revPreBuf = new float[revPreSize];
            this.revPreMask = revPreSize - 1;

            int[] combBase = {1116, 1188, 1277, 1356};
            int[] apBase = {556, 441};
            float scale = sampleRate / 44100f;
            for (int i = 0; i < 4; i++) {
                int lenL = Math.max(64, Math.round(combBase[i] * scale));
                int lenR = lenL + Math.max(12, Math.round(23 * scale));
                combL[i] = new float[lenL];
                combR[i] = new float[lenR];
            }
            for (int i = 0; i < 2; i++) {
                int lenL = Math.max(32, Math.round(apBase[i] * scale));
                int lenR = lenL + Math.max(8, Math.round(17 * scale));
                apL[i] = new float[lenL];
                apR[i] = new float[lenR];
            }

            this.lookAheadLen = Math.max(32, Math.round(0.0018f * sampleRate));
            int limSize = nextPow2(this.lookAheadLen + 8);
            this.limBufL = new float[limSize];
            this.limBufR = new float[limSize];
            this.limMask = limSize - 1;
            this.limEnvRelCoeff = (float) (1.0 - Math.exp(-1.0 / (0.045 * sampleRate)));
            this.limAtkCoeff = (float) (1.0 - Math.exp(-4.6 / this.lookAheadLen));
            this.limRelCoeff = (float) (1.0 - Math.exp(-1.0 / (0.085 * sampleRate)));
        }

        void syncFilters(Profile p) {
            long v = profileVersion;
            if (syncedVersion == v) return;
            syncedVersion = v;

            float maxEqBoost = 0f;
            for (int i = 0; i < 10; i++) {
                eq[i].setPeaking(sampleRate, BAND_FREQS[i], 1.414f, p.eqDb[i]);
                if (p.eqDb[i] > maxEqBoost) maxEqBoost = p.eqDb[i];
            }
            bassShelf.setLowShelf(sampleRate, 60f, p.bassDb);

            float lowStack = Math.max(0f, Math.max(p.eqDb[0], p.eqDb[1])) * 0.42f
                    + Math.max(0f, p.bassDb) * 0.48f;
            float peakBoost = Math.max(maxEqBoost * 0.52f, lowStack);
            float headroomDb = Math.min(11.5f, peakBoost);
            targetPreGain = (float) Math.pow(10.0, -headroomDb / 20.0);
        }

        void processStereo(ByteBuffer buf, int sizeInBytes, boolean isFloat, Profile p) {
            syncFilters(p);

            final int frameBytes = isFloat ? 8 : 4;
            final int frames = sizeInBytes / frameBytes;

            final boolean hasDrive = p.drivePct > 0;
            final float driveFrac = p.drivePct / 100f;
            final float driveGain = 1.0f + driveFrac * 1.85f;
            final float driveNorm = (float) Math.tanh(driveGain);
            final float driveWet = driveFrac * 0.42f;

            final boolean hasReverb = p.reverbPct > 0;
            final float revFrac = p.reverbPct / 100f;
            final float revFeedback = 0.64f + (p.roomPct / 100f) * 0.21f;
            final float revWet = revFrac * 0.44f;
            final int revPreDelay = Math.min(revPreMask - 1,
                    Math.max(1, Math.round((0.008f + 0.016f * (p.roomPct / 100f)) * sampleRate)));
            final float revOneMinusDamp = 1.0f - revTankDamp;

            final boolean has8D = p.eightDEnabled && p.eightDAmountPct > 0;
            final float amt8D = p.eightDAmountPct / 100f;
            final double stepRad = (2.0 * Math.PI * (p.eightDTurnsPerMin / 60.0) / sampleRate)
                    * (p.eightDReverse ? -1.0 : 1.0);
            final float maxHaasDelay = Math.max(4f, 0.00045f * sampleRate);
            final float heightFactor = 1.0f - (p.eightDHeightPct / 100f) * 0.22f;

            for (int i = 0; i < frames; i++) {
                int pos = i * frameBytes;
                float rawL = isFloat ? buf.getFloat(pos) : (buf.getShort(pos) / 32768f);
                float rawR = isFloat ? buf.getFloat(pos + 4) : (buf.getShort(pos + 2) / 32768f);

                // DC Blocker (~20 Hz) for cleaner headroom & tight sub-bass
                float dcL = rawL - dcInL + dcR * dcOutL;
                dcInL = rawL;
                dcOutL = dcL;

                float dcRVal = rawR - dcInR + dcR * dcOutR;
                dcInR = rawR;
                dcOutR = dcRVal;

                currentPreGain += paramSmoothCoeff * (targetPreGain - currentPreGain);
                float l = dcL * currentPreGain;
                float r = dcRVal * currentPreGain;

                // 10-Band EQ + 60Hz Sub-Bass Shelf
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

                // Warm Analog Drive (anti-aliased saturated wet blend)
                if (hasDrive) {
                    float satL = (float) Math.tanh(l * driveGain) / driveNorm;
                    float satR = (float) Math.tanh(r * driveGain) / driveNorm;
                    driveLpL += driveLpCoeff * (satL - driveLpL);
                    driveLpR += driveLpCoeff * (satR - driveLpR);
                    l = l * (1f - driveWet) + driveLpL * driveWet;
                    r = r * (1f - driveWet) + driveLpR * driveWet;
                }

                // 8D Binaural Spatializer (Equal-Power + Interpolated Haas + Bass Center)
                if (has8D) {
                    angle += stepRad;
                    if (angle > Math.PI * 2.0) angle -= Math.PI * 2.0;
                    else if (angle < 0.0) angle += Math.PI * 2.0;

                    float bassMono = 0f;
                    float hiL = l, hiR = r;
                    if (p.eightDBassCenter) {
                        lpBassL += lpCoeff * (l - lpBassL);
                        lpBassR += lpCoeff * (r - lpBassR);
                        bassMono = 0.5f * (lpBassL + lpBassR);
                        hiL = l - lpBassL;
                        hiR = r - lpBassR;
                    }

                    haasL[haasIdx] = hiL;
                    haasR[haasIdx] = hiR;

                    float pan = (float) Math.sin(angle) * amt8D;
                    float delayL = pan > 0f ? pan * maxHaasDelay : 0f;
                    float delayR = pan < 0f ? -pan * maxHaasDelay : 0f;

                    int idx0L = (int) delayL;
                    float fracL = delayL - idx0L;
                    float delL = haasL[(haasIdx - idx0L) & haasMask] * (1f - fracL)
                            + haasL[(haasIdx - idx0L - 1) & haasMask] * fracL;

                    int idx0R = (int) delayR;
                    float fracR = delayR - idx0R;
                    float delR = haasR[(haasIdx - idx0R) & haasMask] * (1f - fracR)
                            + haasR[(haasIdx - idx0R - 1) & haasMask] * fracR;

                    haasIdx = (haasIdx + 1) & haasMask;

                    // Constant-power pan curve with realistic minimum ear bleed (0.20)
                    double panRad = (pan + 1.0) * (Math.PI * 0.25);
                    float gainL = (float) (0.20 + 0.94 * Math.cos(panRad));
                    float gainR = (float) (0.20 + 0.94 * Math.sin(panRad));

                    float outHiL = delL * gainL;
                    float outHiR = delR * gainR;

                    if (p.eightDMode == 0) {
                        float front = 0.5f + 0.5f * (float) Math.cos(angle);
                        float alpha = (0.58f + 0.42f * front) * heightFactor;
                        occL += alpha * (outHiL - occL);
                        occR += alpha * (outHiR - occR);
                        float occMix = amt8D * 0.26f;
                        outHiL = outHiL * (1f - occMix) + occL * occMix;
                        outHiR = outHiR * (1f - occMix) + occR * occMix;
                    }

                    l = bassMono + outHiL;
                    r = bassMono + outHiR;
                }

                // Studio Stereo Reverb (Pre-Delay + 220Hz HP / 7.5kHz LP + 4-Comb + 2-Lattice Allpass)
                if (hasReverb) {
                    float inMono = (l + r) * 0.5f;
                    revHpState += revHpCoeff * (inMono - revHpState);
                    float hpOut = inMono - revHpState;
                    revInLpState += revInLpCoeff * (hpOut - revInLpState);

                    revPreBuf[revPreIdx] = revInLpState;
                    float revIn = revPreBuf[(revPreIdx - revPreDelay) & revPreMask];
                    revPreIdx = (revPreIdx + 1) & revPreMask;

                    float outL = 0f, outR = 0f;
                    for (int c = 0; c < 4; c++) {
                        int idxL = combIdxL[c];
                        float yL = combL[c][idxL];
                        combLpL[c] = yL * revOneMinusDamp + combLpL[c] * revTankDamp;
                        combL[c][idxL] = revIn + combLpL[c] * revFeedback;
                        combIdxL[c] = (idxL + 1) % combL[c].length;
                        outL += yL;

                        int idxR = combIdxR[c];
                        float yR = combR[c][idxR];
                        combLpR[c] = yR * revOneMinusDamp + combLpR[c] * revTankDamp;
                        combR[c][idxR] = revIn + combLpR[c] * revFeedback;
                        combIdxR[c] = (idxR + 1) % combR[c].length;
                        outR += yR;
                    }
                    outL *= 0.25f;
                    outR *= 0.25f;

                    for (int a = 0; a < 2; a++) {
                        int iL = apIdxL[a];
                        float bL = apL[a][iL];
                        float vL = outL - 0.5f * bL;
                        apL[a][iL] = vL;
                        apIdxL[a] = (iL + 1) % apL[a].length;
                        outL = bL + 0.5f * vL;

                        int iR = apIdxR[a];
                        float bR = apR[a][iR];
                        float vR = outR - 0.5f * bR;
                        apR[a][iR] = vR;
                        apIdxR[a] = (iR + 1) % apR[a].length;
                        outR = bR + 0.5f * vR;
                    }
                    l = l * (1f - revWet * 0.18f) + outL * revWet;
                    r = r * (1f - revWet * 0.18f) + outR * revWet;
                }

                // Look-Ahead Brickwall Limiter (1.8ms look-ahead -> zero transient distortion)
                float inPeak = Math.max(Math.abs(l), Math.abs(r));
                if (inPeak > limEnv) {
                    limEnv = inPeak;
                } else {
                    limEnv += limEnvRelCoeff * (inPeak - limEnv);
                }

                float targetGain = limEnv > 0.90f ? (0.90f / limEnv) : 1.0f;
                float limCoeff = targetGain < limGain ? limAtkCoeff : limRelCoeff;
                limGain += limCoeff * (targetGain - limGain);

                limBufL[limIdx] = l;
                limBufR[limIdx] = r;
                int outIdx = (limIdx - lookAheadLen) & limMask;
                limIdx = (limIdx + 1) & limMask;

                float outL = softClipSafety(limBufL[outIdx] * limGain);
                float outR = softClipSafety(limBufR[outIdx] * limGain);

                if (isFloat) {
                    buf.putFloat(pos, outL);
                    buf.putFloat(pos + 4, outR);
                } else {
                    buf.putShort(pos, (short) Math.round(outL * 32767f));
                    buf.putShort(pos + 2, (short) Math.round(outR * 32767f));
                }
            }
            if (has8D) liveEightDAngleRad = angle;
        }

        private static float softClipSafety(float x) {
            if (!Float.isFinite(x)) return 0f;
            float abs = Math.abs(x);
            if (abs <= 0.96f) return x;
            float sign = x >= 0f ? 1f : -1f;
            return sign * (0.96f + 0.039f * (float) Math.tanh((abs - 0.96f) / 0.039f));
        }
    }
}
