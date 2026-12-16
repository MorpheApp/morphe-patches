package app.morphe.extension.music.patches;

import android.media.AudioFormat;
import android.media.AudioTrack;

import org.json.JSONArray;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Map;
import java.util.WeakHashMap;

import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.shared.Logger;

public final class SoundFxEngine {

    public static final int[] BAND_FREQS = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    public static final String[] BAND_LABELS = {"31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"};

    private static final double TWO_PI = Math.PI * 2.0;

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
        boolean loggedInfo = false;

        void resetPending() {
            expectedSrcRemaining = 0;
            lastSrcRef = null;
            if (pendingProcessed != null) {
                pendingProcessed.clear().limit(0);
            }
        }
    }

    private static final Object WRITE_LOCK = new Object();
    private static final Object SPEED_SYNC_LOCK = new Object();
    private static final Object LOAD_LOCK = new Object();

    private static volatile Profile activeProfile = new Profile();
    private static volatile Profile previousProfile = null;
    private static volatile boolean loaded = false;
    private static volatile double liveEightDAngleRad = 0.0;

    private static final Map<AudioTrack, TrackSession> TRACK_SESSIONS = new WeakHashMap<>();
    private static final ThreadLocal<ByteBuffer> SCRATCH_BUF = new ThreadLocal<>();

    private SoundFxEngine() {}

    private static void ensureLoaded() {
        if (!loaded) {
            synchronized (LOAD_LOCK) {
                if (!loaded) {
                    loadFromSettings();
                    loaded = true;
                }
            }
        }
    }

    private static Profile getActiveProfileDirect() {
        ensureLoaded();
        return activeProfile;
    }

    public static Profile getProfile() {
        ensureLoaded();
        return activeProfile.copy();
    }

    public static double getLiveEightDAngleRad() {
        return liveEightDAngleRad;
    }

    public static boolean hasUndo() {
        return previousProfile != null;
    }

    public static boolean undo() {
        Profile toRestore;
        synchronized (WRITE_LOCK) {
            if (previousProfile == null) return false;
            toRestore = previousProfile.copy();
            previousProfile = null;
        }
        applyAndSaveInternal(toRestore, false);
        return true;
    }

    public static void applyAndSave(Profile p) {
        if (p == null) return;
        applyAndSaveInternal(p, true);
    }

    private static void applyAndSaveInternal(Profile p, boolean recordUndo) {
        ensureLoaded();
        synchronized (WRITE_LOCK) {
            if (recordUndo) {
                previousProfile = activeProfile.copy();
            }
            Profile clean = sanitizeProfile(p.copy());
            activeProfile = clean;
            saveToSettings(clean);
        }

        synchronized (SPEED_SYNC_LOCK) {
            try {
                Profile latest = activeProfile;
                float targetSpeed = latest.enabled ? clamp(latest.speed, 0.5f, 2.0f) : 1.0f;
                float targetPitch = (latest.enabled && latest.pitchFollows) ? targetSpeed : 1.0f;
                PlaybackSpeedPatch.saveSettings(targetSpeed, targetPitch, latest.enabled && latest.pitchFollows);
            } catch (Exception ex) {
                Logger.printDebug(() -> "Speed sync skipped: " + ex.getMessage());
            }
        }
    }

    public static void applyPreset(Profile p, String presetName) {
        if (p == null) return;
        String name = (presetName != null) ? presetName.trim() : "Flat";
        p.preset = name;
        for (int i = 0; i < 10; i++) p.eqDb[i] = 0f;
        p.bassDb = 0f;
        p.reverbPct = 0;
        p.drivePct = 0;
        p.roomPct = 50;
        p.speed = 1.0f;
        p.pitchFollows = true;
        p.eightDEnabled = false;

        switch (name) {
            case "Bass boost":
                // Crisp DJ Drum "Dum" Punch + Jazz/Pop Clarity (no continuous drone)
                p.enabled = true;
                System.arraycopy(new float[]{3.5f, 6.0f, 3.5f, -2.5f, -1.0f, 0.5f, 2.0f, 3.0f, 3.0f, 2.0f}, 0, p.eqDb, 0, 10);
                p.bassDb = 8.0f;
                break;
            case "Deep Punch":
            case "DEEP_PUNCH":
                p.enabled = true;
                System.arraycopy(new float[]{2.5f, 5.0f, 3.0f, -2.0f, -0.5f, 0f, 1.5f, 2.5f, 2.0f, 1.0f}, 0, p.eqDb, 0, 10);
                p.bassDb = 6.0f;
                break;
            case "Ultra Deep":
            case "ULTRA_DEEP":
                p.enabled = true;
                System.arraycopy(new float[]{4.5f, 5.5f, 2.5f, -2.0f, -0.5f, 0f, 1.0f, 1.5f, 1.5f, 0.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 7.5f;
                break;
            case "Jazz":
            case "JAZZ":
                p.enabled = true;
                System.arraycopy(new float[]{1.5f, 3.0f, 2.0f, -1.0f, -0.5f, 0.5f, 2.0f, 3.0f, 2.5f, 2.0f}, 0, p.eqDb, 0, 10);
                p.bassDb = 2.5f;
                break;
            case "Pop":
            case "POP":
                p.enabled = true;
                System.arraycopy(new float[]{1.0f, 2.5f, 2.5f, -1.0f, -0.5f, 1.0f, 2.5f, 3.0f, 2.5f, 1.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 3.0f;
                break;
            case "Rock":
            case "ROCK":
                p.enabled = true;
                System.arraycopy(new float[]{1.5f, 3.5f, 2.5f, -1.0f, 0.5f, 1.0f, 2.5f, 3.5f, 2.5f, 1.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 3.5f;
                p.drivePct = 10;
                break;
            case "EDM":
                p.enabled = true;
                System.arraycopy(new float[]{4.0f, 5.5f, 3.0f, -2.0f, -0.5f, 0f, 2.0f, 3.5f, 3.0f, 2.0f}, 0, p.eqDb, 0, 10);
                p.bassDb = 6.5f;
                p.drivePct = 8;
                break;
            case "Hip-Hop":
            case "HIP_HOP":
                p.enabled = true;
                System.arraycopy(new float[]{4.0f, 5.5f, 3.0f, -1.5f, -0.5f, 0.5f, 2.0f, 2.5f, 2.0f, 1.0f}, 0, p.eqDb, 0, 10);
                p.bassDb = 7.0f;
                break;
            case "Classical":
            case "CLASSICAL":
                p.enabled = true;
                System.arraycopy(new float[]{0.5f, 1.0f, 0.5f, 0f, 0f, 0.5f, 1.0f, 1.5f, 2.0f, 1.5f}, 0, p.eqDb, 0, 10);
                p.reverbPct = 10;
                p.roomPct = 60;
                break;
            case "Acoustic":
            case "ACOUSTIC":
                p.enabled = true;
                System.arraycopy(new float[]{0.5f, 1.5f, 1.5f, -0.5f, 0.5f, 1.0f, 2.0f, 2.5f, 2.0f, 1.5f}, 0, p.eqDb, 0, 10);
                break;
            case "Vocal Clarity":
            case "VOCAL_CLARITY":
                p.enabled = true;
                System.arraycopy(new float[]{-1.0f, -1.5f, -1.0f, -2.0f, 0.5f, 2.0f, 3.5f, 2.5f, 1.5f, 0.5f}, 0, p.eqDb, 0, 10);
                break;
            case "Clear":
            case "CLEAR":
                p.enabled = true;
                System.arraycopy(new float[]{0f, 0.5f, 0.5f, -1.0f, 0f, 0.5f, 1.5f, 2.0f, 1.5f, 1.0f}, 0, p.eqDb, 0, 10);
                break;
            case "Hi-Fi":
            case "HI_FI":
                p.enabled = true;
                System.arraycopy(new float[]{0.5f, 1.0f, 0.5f, -0.5f, 0f, 0f, 0.5f, 1.0f, 1.0f, 0.5f}, 0, p.eqDb, 0, 10);
                break;
            case "DJ Club":
                p.enabled = true;
                System.arraycopy(new float[]{3.0f, 4.5f, 2.0f, -2.0f, -0.5f, 0.5f, 2.0f, 3.0f, 3.5f, 2.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 4.5f;
                p.drivePct = 8;
                p.reverbPct = 14;
                p.roomPct = 45;
                break;
            case "Slowed + reverb":
                p.enabled = true;
                System.arraycopy(new float[]{2.0f, 2.0f, 0.5f, -0.5f, 0f, 0.5f, 0.5f, 0f, -1.0f, -1.5f}, 0, p.eqDb, 0, 10);
                p.bassDb = 2.5f;
                p.reverbPct = 38;
                p.roomPct = 68;
                p.speed = 0.85f;
                p.pitchFollows = true;
                break;
            case "Nightcore":
                p.enabled = true;
                System.arraycopy(new float[]{2.0f, 1.5f, 0.5f, 0f, 0.5f, 1.5f, 2.5f, 3.5f, 3.5f, 3.0f}, 0, p.eqDb, 0, 10);
                p.speed = 1.22f;
                p.pitchFollows = true;
                break;
            case "8D":
                p.enabled = true;
                System.arraycopy(new float[]{1.5f, 1.0f, 0f, -0.5f, 0f, 0.5f, 1.5f, 1.5f, 1.5f, 1.0f}, 0, p.eqDb, 0, 10);
                p.eightDEnabled = true;
                p.eightDMode = 0;
                p.eightDAmountPct = 100;
                p.eightDTurnsPerMin = 6.0f;
                p.eightDBassCenter = true;
                p.reverbPct = 20;
                p.roomPct = 58;
                break;
            case "Flat":
                break;
            default:
                p.preset = "Flat";
                p.enabled = false;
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

        Profile p = getActiveProfileDirect();
        if (!p.enabled) {
            TrackSession session = getSession(track);
            synchronized (session) {
                session.resetPending();
                if (session.dsp != null) {
                    session.dsp.resetAllState();
                }
            }
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int channels = track.getChannelCount();
        int encoding = track.getAudioFormat();
        if (channels != 2 || (encoding != AudioFormat.ENCODING_PCM_16BIT && encoding != AudioFormat.ENCODING_PCM_FLOAT)) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        boolean isFloat = (encoding == AudioFormat.ENCODING_PCM_FLOAT);
        int frameBytes = isFloat ? 8 : 4;
        int toProcess = Math.min(sizeInBytes, buffer.remaining());
        toProcess -= (toProcess % frameBytes);
        if (toProcess <= 0) {
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int sampleRate = Math.max(8000, track.getSampleRate());
        ByteOrder nativeOrder = ByteOrder.nativeOrder();
        TrackSession session = getSession(track);
        synchronized (session) {
            if (!session.loggedInfo) {
                session.loggedInfo = true;
                Logger.printDebug(() -> "SoundFx active: sr=" + sampleRate + ", float=" + isFloat
                        + ", bassDb=" + p.bassDb + ", eq0=" + p.eqDb[0] + ", eq1=" + p.eqDb[1]);
            }

            int origPos = buffer.position();
            boolean sameSrc = session.lastSrcRef != null && session.lastSrcRef.get() == buffer;
            int pendingRemaining = (session.pendingProcessed != null) ? session.pendingProcessed.remaining() : 0;
            boolean isPartialRetry = sameSrc
                    && pendingRemaining > 0
                    && pendingRemaining == session.expectedSrcRemaining
                    && origPos == session.expectedSrcPos;

            if (!isPartialRetry) {
                if (session.dsp == null || session.dsp.sampleRate != sampleRate) {
                    session.dsp = new DspState(sampleRate);
                }
                if (session.pendingProcessed == null || session.pendingProcessed.capacity() < toProcess) {
                    session.pendingProcessed = ByteBuffer.allocateDirect(toProcess).order(nativeOrder);
                }

                ByteBuffer processed = session.pendingProcessed;
                processed.clear();

                ByteBuffer dup = buffer.duplicate().order(nativeOrder);
                dup.limit(origPos + toProcess);
                processed.put(dup);
                processed.flip();
                processed.order(nativeOrder);

                session.dsp.processStereo(processed, toProcess, isFloat, p);
                processed.position(0);
                processed.limit(toProcess);
                session.lastSrcRef = new WeakReference<>(buffer);
            }

            ByteBuffer processed = session.pendingProcessed;
            int procStartPos = processed.position();
            int writeSize = isPartialRetry ? Math.min(toProcess, pendingRemaining) : toProcess;
            int availableBeforeWrite = isPartialRetry ? pendingRemaining : toProcess;
            int written = track.write(processed, writeSize, writeMode);
            if (written > 0) {
                buffer.position(origPos + written);
                processed.position(procStartPos + written);
                session.expectedSrcPos = origPos + written;
                session.expectedSrcRemaining = availableBeforeWrite - written;
                if (session.expectedSrcRemaining <= 0) {
                    session.lastSrcRef = null;
                }
            } else if (written == 0) {
                processed.position(procStartPos);
                session.expectedSrcPos = origPos;
                session.expectedSrcRemaining = availableBeforeWrite;
            } else {
                session.resetPending();
            }
            return written;
        }
    }

    public static ByteBuffer processToScratch(AudioTrack track, ByteBuffer src, int sizeInBytes, Profile p) {
        if (src == null || sizeInBytes <= 0) return src;
        Profile profile = (p != null) ? p : getActiveProfileDirect();

        int encoding = track.getAudioFormat();
        boolean isFloat = (encoding == AudioFormat.ENCODING_PCM_FLOAT);
        int frameBytes = isFloat ? 8 : 4;
        int toProcess = Math.min(sizeInBytes, src.remaining());
        toProcess -= (toProcess % frameBytes);
        if (toProcess <= 0) return src;

        int sampleRate = Math.max(8000, track.getSampleRate());
        ByteOrder nativeOrder = ByteOrder.nativeOrder();

        ByteBuffer scratch = SCRATCH_BUF.get();
        if (scratch == null || scratch.capacity() < toProcess) {
            scratch = ByteBuffer.allocateDirect(toProcess).order(nativeOrder);
            SCRATCH_BUF.set(scratch);
        }
        scratch.clear();

        ByteBuffer dup = src.duplicate().order(nativeOrder);
        dup.limit(src.position() + toProcess);
        scratch.put(dup);
        scratch.flip();
        scratch.order(nativeOrder);

        TrackSession session = getSession(track);
        synchronized (session) {
            if (session.dsp == null || session.dsp.sampleRate != sampleRate) {
                session.dsp = new DspState(sampleRate);
            }
            session.dsp.processStereo(scratch, toProcess, isFloat, profile);
        }
        scratch.position(0);
        scratch.limit(toProcess);
        return scratch;
    }

    private static Profile sanitizeProfile(Profile p) {
        if (p.preset == null || p.preset.trim().isEmpty()) p.preset = "Flat";
        for (int i = 0; i < 10; i++) {
            p.eqDb[i] = clamp(Float.isFinite(p.eqDb[i]) ? p.eqDb[i] : 0f, -12f, 12f);
        }
        p.bassDb = clamp(Float.isFinite(p.bassDb) ? p.bassDb : 0f, 0f, 12f);
        p.reverbPct = clampInt(p.reverbPct, 0, 100);
        p.drivePct = clampInt(p.drivePct, 0, 100);
        p.roomPct = clampInt(p.roomPct, 0, 100);
        p.speed = clamp(Float.isFinite(p.speed) ? p.speed : 1.0f, 0.5f, 2.0f);
        p.eightDMode = clampInt(p.eightDMode, 0, 1);
        p.eightDAmountPct = clampInt(p.eightDAmountPct, 0, 100);
        p.eightDTurnsPerMin = clamp(Float.isFinite(p.eightDTurnsPerMin) ? p.eightDTurnsPerMin : 6.0f, 1.0f, 20.0f);
        p.eightDHeightPct = clampInt(p.eightDHeightPct, 0, 100);
        return p;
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
            sanitizeProfile(p);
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

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static float flushDenormal(float x) {
        return (Math.abs(x) < 1e-18f || !Float.isFinite(x)) ? 0f : x;
    }

    private static double flushDenormalDouble(double x) {
        return (Math.abs(x) < 1e-24 || !Double.isFinite(x)) ? 0.0 : x;
    }

    private static int nextPow2(int v) {
        int p = 1;
        while (p < v) p <<= 1;
        return p;
    }

    private static final class Biquad {
        double b0 = 1.0, b1 = 0.0, b2 = 0.0, a1 = 0.0, a2 = 0.0;
        double z1L, z2L, z1R, z2R;
        boolean bypass = true;

        void reset() {
            z1L = z2L = z1R = z2R = 0.0;
        }

        void flushDenormals() {
            z1L = flushDenormalDouble(z1L);
            z2L = flushDenormalDouble(z2L);
            z1R = flushDenormalDouble(z1R);
            z2R = flushDenormalDouble(z2R);
        }

        void setPeaking(int sr, float fc, float q, float dbGain) {
            if (Math.abs(dbGain) < 0.02f || fc >= sr * 0.45f) {
                bypass = true;
                reset();
                return;
            }
            bypass = false;
            double a = Math.pow(10.0, dbGain / 40.0);
            double w0 = TWO_PI * fc / sr;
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
            if (Math.abs(dbGain) < 0.02f || fc >= sr * 0.45f) {
                bypass = true;
                reset();
                return;
            }
            bypass = false;
            double a = Math.pow(10.0, dbGain / 40.0);
            double w0 = TWO_PI * fc / sr;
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
        final Biquad bassShelf = new Biquad();

        // Smooth 120ms filter & parameter ramping (zero click on preset/slider change)
        final float[] tgtEqDb = new float[10];
        final float[] curEqDb = new float[10];
        float tgtBassDb = 0f;
        float curBassDb = 0f;
        final float eqRampCoeff;
        boolean firstSync = true;
        boolean filtersSettled = true;
        int controlCountdown = 0;
        boolean stateClean = true;

        // Smooth parameter targets
        final float paramSmoothCoeff;
        float targetPreGain = 1.0f;
        float currentPreGain = 1.0f;
        float curBassAmt = 0f;
        float curDriveWet = 0f;
        float curRevWet = 0f;

        // 20Hz DC blocker
        final float dcR;
        float dcInL = 0f, dcOutL = 0f;
        float dcInR = 0f, dcOutR = 0f;

        // Refined 38Hz-145Hz Kick-Band Transient Expander (active ONLY when bassDb > 0.1)
        final float bassLpCoeff;
        final float subLpCoeff;
        final float kickFastAtkCoeff;
        final float kickFastRelCoeff;
        final float kickSlowAtkCoeff;
        final float kickSlowRelCoeff;
        float bassLpL = 0f, bassLpR = 0f;
        float subLpL = 0f, subLpR = 0f;
        float kickFastEnv = 0f;
        float kickSlowEnv = 0f;
        boolean wasBassPunchActive = false;

        // Warm Vacuum-Tube Analog Drive (~12kHz)
        final float driveLpCoeff;
        float driveLpL = 0f, driveLpR = 0f;
        boolean wasDriveActive = false;

        // 8D state
        final float lpCoeff;
        final float occMinCoeffBase;
        final float occHighElevCoeff;
        final float occMaxCoeff;
        float lpBassL = 0f, lpBassR = 0f;
        float occL = 0f, occR = 0f;
        final float[] haasL;
        final float[] haasR;
        final int haasMask;
        int haasIdx = 0;
        double angle = 0.0;
        boolean was8DActive = false;

        // True Stereo Reverb state
        final float revHpCoeff;
        final float revInLpCoeff;
        final float revTankDamp;
        float revHpStateL = 0f, revHpStateR = 0f;
        float revInLpStateL = 0f, revInLpStateR = 0f;
        final float[] revPreBufL;
        final float[] revPreBufR;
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
        boolean wasReverbActive = false;

        // Look-Ahead Limiter (~1.8ms) with Peak Hold
        final float[] limBufL;
        final float[] limBufR;
        final int limMask;
        final int lookAheadLen;
        int limIdx = 0;
        int limHoldSamples = 0;
        float limEnv = 0f;
        float limGain = 1.0f;
        final float limEnvRelCoeff;
        final float limAtkCoeff;
        final float limRelCoeff;

        DspState(int sampleRate) {
            this.sampleRate = sampleRate;
            for (int i = 0; i < 10; i++) {
                eq[i] = new Biquad();
            }

            this.eqRampCoeff = (float) (1.0 - Math.exp(-64.0 / (0.040 * sampleRate)));
            this.paramSmoothCoeff = (float) (1.0 - Math.exp(-1.0 / (0.020 * sampleRate)));
            this.dcR = clamp((float) (1.0 - (TWO_PI * 20.0 / sampleRate)), 0.990f, 0.9995f);

            this.subLpCoeff = (float) (1.0 - Math.exp(-TWO_PI * Math.min(38.0, sampleRate * 0.25) / sampleRate));
            this.bassLpCoeff = (float) (1.0 - Math.exp(-TWO_PI * Math.min(145.0, sampleRate * 0.40) / sampleRate));
            this.kickFastAtkCoeff = (float) (1.0 - Math.exp(-1.0 / (0.0015 * sampleRate)));
            this.kickFastRelCoeff = (float) (1.0 - Math.exp(-1.0 / (0.045 * sampleRate)));
            this.kickSlowAtkCoeff = (float) (1.0 - Math.exp(-1.0 / (0.090 * sampleRate)));
            this.kickSlowRelCoeff = (float) (1.0 - Math.exp(-1.0 / (0.200 * sampleRate)));

            this.driveLpCoeff = (float) (1.0 - Math.exp(-TWO_PI * Math.min(12000.0, sampleRate * 0.44) / sampleRate));
            this.lpCoeff = (float) (1.0 - Math.exp(-TWO_PI * Math.min(125.0, sampleRate * 0.40) / sampleRate));

            this.occMinCoeffBase = (float) (1.0 - Math.exp(-TWO_PI * Math.min(2600.0, sampleRate * 0.30) / sampleRate));
            this.occHighElevCoeff = (float) (1.0 - Math.exp(-TWO_PI * Math.min(5200.0, sampleRate * 0.40) / sampleRate));
            this.occMaxCoeff = Math.min(0.98f, (float) (1.0 - Math.exp(-TWO_PI * Math.min(16500.0, sampleRate * 0.45) / sampleRate)));

            int haasSize = nextPow2(Math.max(64, Math.round(0.002f * sampleRate)));
            this.haasL = new float[haasSize];
            this.haasR = new float[haasSize];
            this.haasMask = haasSize - 1;

            this.revHpCoeff = (float) (1.0 - Math.exp(-TWO_PI * Math.min(220.0, sampleRate * 0.30) / sampleRate));
            this.revInLpCoeff = (float) (1.0 - Math.exp(-TWO_PI * Math.min(8200.0, sampleRate * 0.44) / sampleRate));
            this.revTankDamp = (float) Math.exp(-TWO_PI * Math.min(5200.0, sampleRate * 0.40) / sampleRate);

            int revPreSize = nextPow2(Math.max(128, Math.round(0.032f * sampleRate)));
            this.revPreBufL = new float[revPreSize];
            this.revPreBufR = new float[revPreSize];
            this.revPreMask = revPreSize - 1;

            int[] combBase = {1116, 1188, 1277, 1356};
            int[] apBase = {556, 441};
            float scale = sampleRate / 44100f;
            for (int i = 0; i < 4; i++) {
                int lenL = Math.max(64, Math.round(combBase[i] * scale));
                int lenR = lenL + Math.max(4, Math.round(23 * scale));
                combL[i] = new float[lenL];
                combR[i] = new float[lenR];
            }
            for (int i = 0; i < 2; i++) {
                int lenL = Math.max(32, Math.round(apBase[i] * scale));
                int lenR = lenL + Math.max(3, Math.round(17 * scale));
                apL[i] = new float[lenL];
                apR[i] = new float[lenR];
            }

            this.lookAheadLen = Math.max(32, Math.round(0.0018f * sampleRate));
            int limSize = nextPow2(this.lookAheadLen + 8);
            this.limBufL = new float[limSize];
            this.limBufR = new float[limSize];
            this.limMask = limSize - 1;
            this.limEnvRelCoeff = (float) (1.0 - Math.exp(-1.0 / (0.055 * sampleRate)));
            this.limAtkCoeff = (float) (1.0 - Math.exp(-4.6 / this.lookAheadLen));
            this.limRelCoeff = (float) (1.0 - Math.exp(-1.0 / (0.055 * sampleRate)));
        }

        void resetBassPunchState() {
            bassLpL = bassLpR = 0f;
            subLpL = subLpR = 0f;
            kickFastEnv = kickSlowEnv = 0f;
            curBassAmt = 0f;
        }

        void reset8DState() {
            lpBassL = lpBassR = occL = occR = 0f;
            Arrays.fill(haasL, 0f);
            Arrays.fill(haasR, 0f);
            haasIdx = 0;
        }

        void resetReverbState() {
            revHpStateL = revHpStateR = 0f;
            revInLpStateL = revInLpStateR = 0f;
            Arrays.fill(revPreBufL, 0f);
            Arrays.fill(revPreBufR, 0f);
            revPreIdx = 0;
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

        void resetAllState() {
            if (stateClean) return;
            stateClean = true;
            for (int i = 0; i < 10; i++) {
                eq[i].reset();
                curEqDb[i] = 0f;
            }
            bassShelf.reset();
            curBassDb = 0f;
            filtersSettled = false;
            controlCountdown = 0;
            dcInL = dcOutL = dcInR = dcOutR = 0f;
            resetBassPunchState();
            driveLpL = driveLpR = 0f;
            curDriveWet = 0f;
            curRevWet = 0f;
            wasBassPunchActive = false;
            wasDriveActive = false;
            was8DActive = false;
            wasReverbActive = false;
            reset8DState();
            resetReverbState();
            Arrays.fill(limBufL, 0f);
            Arrays.fill(limBufR, 0f);
            limIdx = 0;
            limHoldSamples = 0;
            limEnv = 0f;
            limGain = 1.0f;
            currentPreGain = targetPreGain;
        }

        void flushAllDenormals() {
            for (int i = 0; i < 10; i++) {
                if (!eq[i].bypass) eq[i].flushDenormals();
            }
            if (!bassShelf.bypass) bassShelf.flushDenormals();
            dcOutL = flushDenormal(dcOutL);
            dcOutR = flushDenormal(dcOutR);
            bassLpL = flushDenormal(bassLpL);
            bassLpR = flushDenormal(bassLpR);
            subLpL = flushDenormal(subLpL);
            subLpR = flushDenormal(subLpR);
            kickFastEnv = flushDenormal(kickFastEnv);
            kickSlowEnv = flushDenormal(kickSlowEnv);
            driveLpL = flushDenormal(driveLpL);
            driveLpR = flushDenormal(driveLpR);
            lpBassL = flushDenormal(lpBassL);
            lpBassR = flushDenormal(lpBassR);
            occL = flushDenormal(occL);
            occR = flushDenormal(occR);
            revHpStateL = flushDenormal(revHpStateL);
            revHpStateR = flushDenormal(revHpStateR);
            revInLpStateL = flushDenormal(revInLpStateL);
            revInLpStateR = flushDenormal(revInLpStateR);
            for (int c = 0; c < 4; c++) {
                combLpL[c] = flushDenormal(combLpL[c]);
                combLpR[c] = flushDenormal(combLpR[c]);
            }
            limEnv = flushDenormal(limEnv);
        }

        void syncTargets(Profile p) {
            float maxEqBoost = 0f;
            boolean changed = false;
            for (int i = 0; i < 10; i++) {
                float db = p.eqDb[i];
                if (db != tgtEqDb[i]) {
                    tgtEqDb[i] = db;
                    changed = true;
                }
                if (db > maxEqBoost) maxEqBoost = db;
            }
            if (p.bassDb != tgtBassDb) {
                tgtBassDb = p.bassDb;
                changed = true;
            }

            if (firstSync) {
                firstSync = false;
                for (int i = 0; i < 10; i++) {
                    curEqDb[i] = tgtEqDb[i];
                    eq[i].setPeaking(sampleRate, BAND_FREQS[i], 1.0f, curEqDb[i]);
                }
                curBassDb = tgtBassDb;
                bassShelf.setLowShelf(sampleRate, 95f, curBassDb * 0.60f);
                filtersSettled = true;
                curBassAmt = clamp(p.bassDb / 12.0f, 0f, 1.0f);
                curDriveWet = (p.drivePct / 100f) * 0.65f;
                curRevWet = (p.reverbPct / 100f) * 0.68f;
            } else if (changed) {
                filtersSettled = false;
            }

            float headroomDb = Math.min(2.0f, Math.max(0f, maxEqBoost) * 0.12f);
            targetPreGain = (float) Math.pow(10.0, -headroomDb / 20.0);
        }

        void stepFilterRamp() {
            if (filtersSettled) return;
            boolean allDone = true;
            for (int i = 0; i < 10; i++) {
                float diff = tgtEqDb[i] - curEqDb[i];
                if (Math.abs(diff) > 0.015f) {
                    curEqDb[i] += eqRampCoeff * diff;
                    allDone = false;
                    eq[i].setPeaking(sampleRate, BAND_FREQS[i], 1.0f, curEqDb[i]);
                } else if (curEqDb[i] != tgtEqDb[i]) {
                    curEqDb[i] = tgtEqDb[i];
                    eq[i].setPeaking(sampleRate, BAND_FREQS[i], 1.0f, curEqDb[i]);
                }
            }
            float bassDiff = tgtBassDb - curBassDb;
            if (Math.abs(bassDiff) > 0.015f) {
                curBassDb += eqRampCoeff * bassDiff;
                allDone = false;
                bassShelf.setLowShelf(sampleRate, 95f, curBassDb * 0.60f);
            } else if (curBassDb != tgtBassDb) {
                curBassDb = tgtBassDb;
                bassShelf.setLowShelf(sampleRate, 95f, curBassDb * 0.60f);
            }
            filtersSettled = allDone;
        }

        void processStereo(ByteBuffer buf, int sizeInBytes, boolean isFloat, Profile p) {
            syncTargets(p);
            stateClean = false;

            final int frameBytes = isFloat ? 8 : 4;
            final int frames = sizeInBytes / frameBytes;

            // Strict Gate: Dynamic Kick Punch activates ONLY when Bass Boost (bassDb > 0.1) is ON
            final float targetBassAmt = (p.bassDb > 0.1f) ? clamp(p.bassDb / 12.0f, 0f, 1.0f) : 0f;
            final boolean hasBassPunch = (targetBassAmt > 0f || curBassAmt > 0.005f);
            if (!hasBassPunch && wasBassPunchActive) {
                resetBassPunchState();
            }
            wasBassPunchActive = hasBassPunch;

            // Warm Tube Analog Drive
            final float driveFrac = p.drivePct / 100f;
            final float targetDriveWet = driveFrac * 0.65f;
            final boolean hasDrive = (p.drivePct > 0 || curDriveWet > 0.005f);
            if (!hasDrive && wasDriveActive) {
                driveLpL = driveLpR = 0f;
            }
            wasDriveActive = hasDrive;
            final float driveGain = 1.0f + driveFrac * 2.6f;
            final float asymBias = 0.16f * driveFrac;
            final float asymBiasOffset = (float) Math.tanh(asymBias);
            final float driveNorm = Math.max(0.55f, (float) Math.tanh(driveGain * 0.72f));

            // True Stereo Reverb
            final float revFrac = p.reverbPct / 100f;
            final float targetRevWet = revFrac * 0.68f;
            final boolean hasReverb = (p.reverbPct > 0 || curRevWet > 0.005f);
            if (hasReverb && !wasReverbActive) {
                resetReverbState();
            }
            wasReverbActive = hasReverb;
            final float revFeedback = 0.68f + (p.roomPct / 100f) * 0.22f;
            final int revPreDelay = Math.min(revPreMask - 1,
                    Math.max(1, Math.round((0.008f + 0.018f * (p.roomPct / 100f)) * sampleRate)));
            final float revOneMinusDamp = 1.0f - revTankDamp;

            // 8D Spatializer
            final boolean has8D = p.eightDEnabled && p.eightDAmountPct > 0;
            if (has8D && !was8DActive) {
                reset8DState();
            }
            was8DActive = has8D;
            if (has8D) {
                angle = Double.isFinite(angle) ? (((angle % TWO_PI) + TWO_PI) % TWO_PI) : 0.0;
            }
            final float amt8D = p.eightDAmountPct / 100f;
            final double stepRad = (TWO_PI * (p.eightDTurnsPerMin / 60.0) / sampleRate)
                    * (p.eightDReverse ? -1.0 : 1.0);
            final float maxHaasDelay = Math.max(4f, 0.00045f * sampleRate);
            final float heightFrac = p.eightDHeightPct / 100f;
            final float occBackCoeff = occMinCoeffBase + (occHighElevCoeff - occMinCoeffBase) * heightFrac;
            final float occMix = amt8D * 0.65f;
            final float crossAmt = amt8D * 0.45f;

            for (int i = 0; i < frames; i++) {
                if (controlCountdown <= 0) {
                    controlCountdown = 64;
                    stepFilterRamp();
                }
                controlCountdown--;

                int pos = i * frameBytes;
                float rawL = isFloat ? buf.getFloat(pos) : (buf.getShort(pos) / 32768f);
                float rawR = isFloat ? buf.getFloat(pos + 4) : (buf.getShort(pos + 2) / 32768f);

                if (!Float.isFinite(rawL)) rawL = 0f;
                if (!Float.isFinite(rawR)) rawR = 0f;

                // DC Blocker (~20 Hz)
                float dcL = rawL - dcInL + dcR * dcOutL;
                dcInL = rawL;
                dcOutL = dcL;

                float dcRVal = rawR - dcInR + dcR * dcOutR;
                dcInR = rawR;
                dcOutR = dcRVal;

                currentPreGain += paramSmoothCoeff * (targetPreGain - currentPreGain);
                float l = dcL * currentPreGain;
                float r = dcRVal * currentPreGain;

                // Smoothly Ramped 10-Band EQ + 95Hz Bass Shelf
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

                // Refined 38Hz-145Hz Kick-Band Transient Expander
                if (hasBassPunch) {
                    curBassAmt += paramSmoothCoeff * (targetBassAmt - curBassAmt);
                    bassLpL += bassLpCoeff * (l - bassLpL);
                    bassLpR += bassLpCoeff * (r - bassLpR);
                    subLpL += subLpCoeff * (bassLpL - subLpL);
                    subLpR += subLpCoeff * (bassLpR - subLpR);

                    float hiL = l - bassLpL;
                    float hiR = r - bassLpR;
                    float kickBandL = bassLpL - subLpL;
                    float kickBandR = bassLpR - subLpR;

                    float kickMag = Math.max(Math.abs(kickBandL), Math.abs(kickBandR));
                    kickFastEnv += (kickMag > kickFastEnv ? kickFastAtkCoeff : kickFastRelCoeff) * (kickMag - kickFastEnv);
                    kickSlowEnv += (kickMag > kickSlowEnv ? kickSlowAtkCoeff : kickSlowRelCoeff) * (kickMag - kickSlowEnv);

                    float transientExcess = Math.max(0f, kickFastEnv - kickSlowEnv * 1.05f);
                    float punchFactor = Math.min(1.0f, (transientExcess / (kickSlowEnv + 0.035f)) * 0.95f);
                    float kickGain = 1.0f + curBassAmt * (0.18f + 1.50f * punchFactor);

                    l = hiL + subLpL + kickBandL * kickGain;
                    r = hiR + subLpR + kickBandR * kickGain;
                }

                // Warm Vacuum-Tube Analog Drive
                if (hasDrive) {
                    curDriveWet += paramSmoothCoeff * (targetDriveWet - curDriveWet);
                    float satL = ((float) Math.tanh(l * driveGain + asymBias) - asymBiasOffset) / driveNorm;
                    float satR = ((float) Math.tanh(r * driveGain + asymBias) - asymBiasOffset) / driveNorm;
                    driveLpL += driveLpCoeff * (satL - driveLpL);
                    driveLpR += driveLpCoeff * (satR - driveLpR);
                    l = l * (1f - curDriveWet * 0.45f) + driveLpL * curDriveWet;
                    r = r * (1f - curDriveWet * 0.45f) + driveLpR * curDriveWet;
                }

                // 8D Binaural Spatializer
                if (has8D) {
                    angle += stepRad;
                    if (angle >= TWO_PI) angle -= TWO_PI;
                    else if (angle < 0.0) angle += TWO_PI;

                    float bassMono = 0f;
                    float hiL = l, hiR = r;
                    if (p.eightDBassCenter) {
                        lpBassL += lpCoeff * (l - lpBassL);
                        lpBassR += lpCoeff * (r - lpBassR);
                        bassMono = 0.5f * (lpBassL + lpBassR);
                        hiL = l - lpBassL;
                        hiR = r - lpBassR;
                    }

                    float mid = 0.5f * (hiL + hiR);
                    float side = 0.5f * (hiL - hiR) * (1.0f - crossAmt);
                    float orbL = mid + side;
                    float orbR = mid - side;

                    haasL[haasIdx] = orbL;
                    haasR[haasIdx] = orbR;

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

                    double panRad = (pan + 1.0) * (Math.PI * 0.25);
                    float gainL = (float) (0.18 + 0.82 * Math.cos(panRad));
                    float gainR = (float) (0.18 + 0.82 * Math.sin(panRad));

                    float outHiL = delL * gainL;
                    float outHiR = delR * gainR;

                    if (p.eightDMode == 0) {
                        float front = 0.5f + 0.5f * (float) Math.cos(angle);
                        float alpha = occBackCoeff + (occMaxCoeff - occBackCoeff) * front;
                        occL += alpha * (outHiL - occL);
                        occR += alpha * (outHiR - occR);
                        outHiL = outHiL * (1f - occMix) + occL * occMix;
                        outHiR = outHiR * (1f - occMix) + occR * occMix;
                    }

                    l = bassMono + outHiL;
                    r = bassMono + outHiR;
                }

                // True Stereo Studio Reverb
                if (hasReverb) {
                    curRevWet += paramSmoothCoeff * (targetRevWet - curRevWet);
                    revHpStateL += revHpCoeff * (l - revHpStateL);
                    float hpOutL = l - revHpStateL;
                    revInLpStateL += revInLpCoeff * (hpOutL - revInLpStateL);

                    revHpStateR += revHpCoeff * (r - revHpStateR);
                    float hpOutR = r - revHpStateR;
                    revInLpStateR += revInLpCoeff * (hpOutR - revInLpStateR);

                    revPreBufL[revPreIdx] = revInLpStateL;
                    revPreBufR[revPreIdx] = revInLpStateR;
                    int preReadIdx = (revPreIdx - revPreDelay) & revPreMask;
                    float delPreL = revPreBufL[preReadIdx];
                    float delPreR = revPreBufR[preReadIdx];
                    revPreIdx = (revPreIdx + 1) & revPreMask;

                    float revInL = delPreL * 0.78f + delPreR * 0.22f;
                    float revInR = delPreR * 0.78f + delPreL * 0.22f;

                    float outL = 0f, outR = 0f;
                    for (int c = 0; c < 4; c++) {
                        int idxL = combIdxL[c];
                        float yL = combL[c][idxL];
                        combLpL[c] = yL * revOneMinusDamp + combLpL[c] * revTankDamp;
                        combL[c][idxL] = revInL + combLpL[c] * revFeedback;
                        combIdxL[c] = (idxL + 1) % combL[c].length;
                        outL += yL;

                        int idxR = combIdxR[c];
                        float yR = combR[c][idxR];
                        combLpR[c] = yR * revOneMinusDamp + combLpR[c] * revTankDamp;
                        combR[c][idxR] = revInR + combLpR[c] * revFeedback;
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
                    l = l * (1f - curRevWet * 0.22f) + outL * curRevWet;
                    r = r * (1f - curRevWet * 0.22f) + outR * curRevWet;
                }

                // Look-Ahead Limiter (1.12f) with Peak Hold + Soft-Knee Clipper
                float inPeak = Math.max(Math.abs(l), Math.abs(r));
                if (inPeak >= limEnv) {
                    limEnv = inPeak;
                    limHoldSamples = lookAheadLen;
                } else if (limHoldSamples > 0) {
                    limHoldSamples--;
                } else {
                    limEnv += limEnvRelCoeff * (inPeak - limEnv);
                }

                float targetGain = limEnv > 1.12f ? (1.12f / limEnv) : 1.0f;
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
            flushAllDenormals();
            if (has8D) liveEightDAngleRad = angle;
        }

        private static float softClipSafety(float x) {
            if (!Float.isFinite(x)) return 0f;
            float abs = Math.abs(x);
            if (abs <= 0.88f) return x;
            float sign = x >= 0f ? 1f : -1f;
            return sign * (0.88f + 0.115f * (float) Math.tanh((abs - 0.88f) / 0.115f));
        }
    }
}
