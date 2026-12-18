package app.morphe.extension.music.patches;

import android.media.AudioDeviceInfo;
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

    public static final int DEVICE_HEADPHONES = 0;
    public static final int DEVICE_SPEAKER = 1;
    public static final int DEVICE_EXTERNAL = 2;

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
        public int beatBlastPct = 0;               // 0..100 (Heavy Beat-Forward + Sidechain)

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
            p.beatBlastPct = beatBlastPct;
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

    // Live UI telemetry (lock-free)
    private static volatile double liveEightDAngleRad = 0.0;
    private static volatile float livePeakLevel = 0f;
    private static volatile float liveBassLevel = 0f;
    private static volatile float liveLimiterReductionDb = 0f;
    private static volatile int liveDeviceCategory = DEVICE_HEADPHONES;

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

    public static float getLivePeakLevel() {
        return livePeakLevel;
    }

    public static float getLiveBassLevel() {
        return liveBassLevel;
    }

    public static float getLiveLimiterReductionDb() {
        return liveLimiterReductionDb;
    }

    public static int getRoutedDeviceCategory() {
        return liveDeviceCategory;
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
        if (!clean.enabled) {
            livePeakLevel = 0f;
            liveBassLevel = 0f;
            liveLimiterReductionDb = 0f;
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

    public static void resetToFlat(Profile p) {
        if (p == null) return;
        p.eightDEnabled = false;
        p.eightDMode = 0;
        p.eightDAmountPct = 100;
        p.eightDTurnsPerMin = 6.0f;
        p.eightDHeightPct = 30;
        p.eightDBassCenter = true;
        p.eightDReverse = false;
        applyPreset(p, "Flat");
        p.roomPct = 50;
    }

    public static void applyPreset(Profile p, String presetName) {
        if (p == null) return;
        if (presetName == null) presetName = "Flat";

        // 8D works as an independent spatial layer on top of any active preset/EQ
        if ("8D".equals(presetName)) {
            p.enabled = true;
            p.eightDEnabled = true;
            if (p.preset == null || p.preset.isEmpty() || "Flat".equals(p.preset)) {
                p.preset = "8D";
            }
            return;
        }

        boolean keep8D = p.eightDEnabled;
        int prevRoomPct = p.roomPct;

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
        p.beatBlastPct = 0;

        switch (presetName) {
            case "Beat blast":
                p.enabled = true;
                System.arraycopy(new float[]{6.5f, 5.5f, 3.5f, -0.5f, -2.5f, -3.0f, -2.0f, 1.0f, 2.5f, 2.0f}, 0, p.eqDb, 0, 10);
                p.bassDb = 6.5f;
                p.megaBassPct = 85;
                p.beatBlastPct = 100;
                p.vocalClarityPct = 20;
                p.panoramic360 = true;
                p.panoramicWidthPct = 65;
                break;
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
            default: // Flat
                break;
        }

        p.eightDEnabled = keep8D;
        if (keep8D && p.reverbPct == 0) {
            p.roomPct = prevRoomPct;
        }
    }

    private static boolean isSupportedEncoding(int encoding) {
        return encoding == AudioFormat.ENCODING_PCM_16BIT
                || encoding == AudioFormat.ENCODING_PCM_FLOAT
                || encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED
                || encoding == AudioFormat.ENCODING_PCM_32BIT;
    }

    private static int classifyDevice(int deviceType) {
        switch (deviceType) {
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE:
            case AudioDeviceInfo.TYPE_BUILTIN_EARPIECE:
                return DEVICE_SPEAKER;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_HEARING_AID:
            case AudioDeviceInfo.TYPE_BLE_HEARING_AID:
                return DEVICE_HEADPHONES;
            default:
                return DEVICE_EXTERNAL;
        }
    }

    private static void pollRoutedDevice(AudioTrack track, DspState state) {
        if ((state.buffersProcessed++ & 7) != 0) return;
        try {
            if (track.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) {
                AudioDeviceInfo dev = track.getRoutedDevice();
                if (dev != null) {
                    int cat = classifyDevice(dev.getType());
                    state.setDeviceCategory(cat);
                    liveDeviceCategory = cat;
                }
            }
        } catch (Exception ignored) {
        }
    }

    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        Profile p = ensureLoaded();
        if (!p.enabled || sizeInBytes <= 0 || buffer == null) {
            DspState st = (track != null) ? TRACK_STATES.get(track) : null;
            if (st != null) st.markBypassed();
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int channels = track.getChannelCount();
        int encoding = track.getAudioFormat();
        if (channels != 2 || !isSupportedEncoding(encoding)) {
            DspState st = TRACK_STATES.get(track);
            if (st != null) st.markBypassed();
            return track.write(buffer, sizeInBytes, writeMode);
        }

        DspState state = getOrCreateState(track);
        pollRoutedDevice(track, state);

        int origPos = buffer.position();
        int safeSize = Math.min(sizeInBytes, buffer.remaining());
        if (safeSize <= 0) return 0;

        ByteBuffer readyBuf = state.prepareOutputBuffer(buffer, origPos, safeSize, encoding, p, true, true);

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
        pollRoutedDevice(track, state);

        int encoding = track.getAudioFormat();
        boolean canProcess = (p != null && p.enabled && track.getChannelCount() == 2 && isSupportedEncoding(encoding));

        ByteBuffer out = state.prepareOutputBuffer(src, origPos, safeSize, encoding, p, false, canProcess);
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
                p.beatBlastPct = o.optInt("beatBlast", 0);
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
            o.put("beatBlast", p.beatBlastPct);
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
        p.beatBlastPct = clampInt(p.beatBlastPct, 0, 100);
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

        void setLR2LowPass(int sr, float fc) {
            if (fc <= 0f || fc >= sr * 0.45f) {
                bypass = true;
                resetState();
                return;
            }
            bypass = false;
            double w0 = 2.0 * Math.PI * fc / sr;
            double cosW0 = Math.cos(w0);
            double alpha = Math.sin(w0);
            double a0 = 1.0 + alpha;

            b0 = ((1.0 - cosW0) * 0.5) / a0;
            b1 = (1.0 - cosW0) / a0;
            b2 = b0;
            a1 = (-2.0 * cosW0) / a0;
            a2 = (1.0 - alpha) / a0;
        }

        void setLR2HighPassInverted(int sr, float fc) {
            if (fc <= 0f || fc >= sr * 0.45f) {
                bypass = true;
                resetState();
                return;
            }
            bypass = false;
            double w0 = 2.0 * Math.PI * fc / sr;
            double cosW0 = Math.cos(w0);
            double alpha = Math.sin(w0);
            double a0 = 1.0 + alpha;

            b0 = -((1.0 + cosW0) * 0.5) / a0;
            b1 = (1.0 + cosW0) / a0;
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
        int buffersProcessed = 0;
        int deviceCategory = DEVICE_HEADPHONES;
        boolean forceResync = false;
        boolean bypassedSinceLastRun = false;

        final Biquad[] eq = new Biquad[10];
        final Biquad subsonicHpf = new Biquad();
        final Biquad bassShelf = new Biquad();
        final Biquad kickPunch = new Biquad();
        final Biquad antiMudCarve = new Biquad();
        final Biquad vocalPresence = new Biquad();
        final Biquad vocalAir = new Biquad();

        final Biquad driveLrLp = new Biquad();
        final Biquad driveLrHp = new Biquad();
        final Biquad postLrLp = new Biquad();
        final Biquad postLrHp = new Biquad();

        int lastGeneration = -1;
        float targetHeadroomScale = 1.0f;
        float curHeadroomScale = 1.0f;
        boolean headroomInitialized = false;
        boolean bassBoostActive = false;

        final float rampCoeff;
        float curDriveWet = 0f;
        float curRevWet = 0f;
        float curAmt8D = 0f;
        float curPanoBoost = 1.0f;
        float curVirtBassMix = 0f;

        ByteBuffer scratch;
        int scratchSrcStart = 0;
        int pendingRemaining = 0;
        int expectedSrcPos = -1;
        long pendingSig = 0L;

        // DJ Bass Transient Shaper + Sidechain Beat Blast Ducking
        float bassFastEnv = 0f;
        float bassSlowEnv = 0f;
        float bassEnvPeak = 0f;
        float scEnv = 0f;
        float curDuckGain = 1.0f;
        final float bassFastAttackCoeff;
        final float bassFastReleaseCoeff;
        final float bassSlowAttackCoeff;
        final float bassSlowReleaseCoeff;
        final float bassAttackCoeff;
        final float bassReleaseCoeff;
        final float scAttackCoeff;
        final float scReleaseCoeff;
        final float duckAttackCoeff;
        final float duckReleaseCoeff;

        final float lpCoeff95;
        float virtBassLp = 0f;
        final float driveDcCoeff;
        float driveDcInL = 0f, driveDcOutL = 0f, driveDcInR = 0f, driveDcOutR = 0f;

        // 1.8ms True-Peak Lookahead Mastering Limiter
        final int lookaheadSamples;
        final int lookMask;
        final float[] lookL;
        final float[] lookR;
        final long[] dqIdx;
        final float[] dqVal;
        int dqHead = 0;
        int dqTail = 0;
        int lookWriteIdx = 0;
        long sampleCounter = 0L;
        float limiterGain = 1.0f;
        final float lookAttackCoeff;
        final float lookReleaseCoeff;

        // 18Hz DC Blocker
        final double dcCoeff;
        double dcInL = 0.0, dcOutL = 0.0, dcInR = 0.0, dcOutR = 0.0;

        // 8D Pinna Occlusion & Spatial Rings
        float occL = 0f, occR = 0f;
        final float[] sideDelay;
        final float[] haasL;
        final float[] haasR;
        final int ringMask;
        final int panoDelaySamples;
        final int maxHaasDelay;
        int sideIdx = 0;
        int haasIdx = 0;
        double angle = 0.0;

        // 8D Binaural Room Early Reflections
        final float[] earlyBufL;
        final float[] earlyBufR;
        final int earlyMask;
        int earlyIdx = 0;
        float earlyLp = 0f;
        final int tap1, tap2, tap3, tap4;

        // Pro Reverb
        final float revHpCoeff;
        float revHpIn = 0f, revHpOut = 0f;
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

        boolean wasDriveEnabled = false;
        boolean wasBassSplitEnabled = false;
        boolean wasPanoEnabled = false;
        boolean was8DEnabled = false;
        boolean wasEarlyEnabled = false;
        boolean wasReverbEnabled = false;

        DspState(int sampleRate) {
            this.sampleRate = sampleRate;
            for (int i = 0; i < 10; i++) eq[i] = new Biquad();

            driveLrLp.setLR2LowPass(sampleRate, 115f);
            driveLrHp.setLR2HighPassInverted(sampleRate, 115f);
            postLrLp.setLR2LowPass(sampleRate, 115f);
            postLrHp.setLR2HighPassInverted(sampleRate, 115f);

            this.dcCoeff = Math.exp(-2.0 * Math.PI * 18.0 / sampleRate);
            this.driveDcCoeff = (float) Math.exp(-2.0 * Math.PI * 6.0 / sampleRate);
            this.lpCoeff95 = (float) (1.0 - Math.exp(-2.0 * Math.PI * 95.0 / sampleRate));
            this.revHpCoeff = (float) Math.exp(-2.0 * Math.PI * 160.0 / sampleRate);
            this.rampCoeff = (float) (1.0 - Math.exp(-1.0 / (0.012 * sampleRate)));

            this.bassFastAttackCoeff = (float) Math.exp(-1.0 / (0.0012 * sampleRate));
            this.bassFastReleaseCoeff = (float) Math.exp(-1.0 / (0.035 * sampleRate));
            this.bassSlowAttackCoeff = (float) Math.exp(-1.0 / (0.022 * sampleRate));
            this.bassSlowReleaseCoeff = (float) Math.exp(-1.0 / (0.120 * sampleRate));
            this.bassAttackCoeff = (float) Math.exp(-1.0 / (0.008 * sampleRate));
            this.bassReleaseCoeff = (float) Math.exp(-1.0 / (0.105 * sampleRate));

            // Noise-free Sidechain Beat-Blast Ducking envelopes
            this.scAttackCoeff = (float) Math.exp(-1.0 / (0.003 * sampleRate));
            this.scReleaseCoeff = (float) Math.exp(-1.0 / (0.090 * sampleRate));
            this.duckAttackCoeff = (float) (1.0 - Math.exp(-1.0 / (0.0035 * sampleRate)));
            this.duckReleaseCoeff = (float) (1.0 - Math.exp(-1.0 / (0.075 * sampleRate)));

            // 1.8ms Lookahead Limiter setup
            this.lookaheadSamples = clampInt(Math.round(0.0018f * sampleRate), 16, 384);
            int lookRingSize = 64;
            while (lookRingSize < lookaheadSamples + 4) lookRingSize <<= 1;
            this.lookMask = lookRingSize - 1;
            this.lookL = new float[lookRingSize];
            this.lookR = new float[lookRingSize];
            this.dqIdx = new long[lookRingSize];
            this.dqVal = new float[lookRingSize];
            this.lookAttackCoeff = (float) Math.exp(-1.0 / Math.max(4.0, lookaheadSamples / 4.5));
            this.lookReleaseCoeff = (float) Math.exp(-1.0 / (0.115 * sampleRate));

            this.panoDelaySamples = Math.max(4, Math.round(0.00032f * sampleRate));
            this.maxHaasDelay = Math.max(4, Math.round(0.00038f * sampleRate));
            int neededRing = Math.max(panoDelaySamples, maxHaasDelay) + 4;
            int ringSize = 64;
            while (ringSize < neededRing) ringSize <<= 1;
            this.ringMask = ringSize - 1;
            this.sideDelay = new float[ringSize];
            this.haasL = new float[ringSize];
            this.haasR = new float[ringSize];

            float scale = sampleRate / 44100f;
            this.tap1 = Math.max(16, Math.round(498 * scale));
            this.tap2 = Math.max(24, Math.round(736 * scale));
            this.tap3 = Math.max(32, Math.round(1010 * scale));
            this.tap4 = Math.max(40, Math.round(1248 * scale));
            int earlySize = 512;
            while (earlySize < tap4 + 8) earlySize <<= 1;
            this.earlyMask = earlySize - 1;
            this.earlyBufL = new float[earlySize];
            this.earlyBufR = new float[earlySize];

            int preNeeded = Math.max(64, Math.round(0.030f * sampleRate));
            int preSize = 256;
            while (preSize < preNeeded) preSize <<= 1;
            this.revPreMask = preSize - 1;
            this.revPreBuf = new float[preSize];

            int[] combBase = {1116, 1188, 1277, 1356};
            int[] apBase = {556, 441};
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

        void setDeviceCategory(int cat) {
            if (cat != deviceCategory) {
                deviceCategory = cat;
                forceResync = true;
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

        synchronized void markBypassed() {
            clearPending();
            bypassedSinceLastRun = true;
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
                                                    int encoding, Profile p,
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
                processStereo(scratch, sizeInBytes, encoding, p);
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
            revHpIn = 0f;
            revHpOut = 0f;
            Arrays.fill(revPreBuf, 0f);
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

        private void resetEarlyReflections() {
            Arrays.fill(earlyBufL, 0f);
            Arrays.fill(earlyBufR, 0f);
            earlyIdx = 0;
            earlyLp = 0f;
        }

        private void resetAllFilterStates() {
            dcInL = dcOutL = dcInR = dcOutR = 0.0;
            driveDcInL = driveDcOutL = driveDcInR = driveDcOutR = 0f;
            virtBassLp = 0f;
            occL = occR = 0f;
            bassFastEnv = bassSlowEnv = bassEnvPeak = 0f;
            scEnv = 0f;
            curDuckGain = 1.0f;

            Arrays.fill(lookL, 0f);
            Arrays.fill(lookR, 0f);
            dqHead = dqTail = 0;
            lookWriteIdx = 0;
            sampleCounter = 0L;
            limiterGain = 1.0f;

            subsonicHpf.resetState();
            for (int i = 0; i < 10; i++) eq[i].resetState();
            bassShelf.resetState();
            kickPunch.resetState();
            antiMudCarve.resetState();
            vocalPresence.resetState();
            vocalAir.resetState();
            driveLrLp.resetState();
            driveLrHp.resetState();
            postLrLp.resetState();
            postLrHp.resetState();

            Arrays.fill(sideDelay, 0f);
            sideIdx = 0;
            Arrays.fill(haasL, 0f);
            Arrays.fill(haasR, 0f);
            haasIdx = 0;
            resetEarlyReflections();
            resetReverb();
        }

        void syncFiltersIfNeeded(Profile p) {
            if (!forceResync && p.generation >= 0 && p.generation == lastGeneration) return;
            forceResync = false;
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
            float blastAmt = clampInt(p.beatBlastPct, 0, 100) / 100f;

            float totalSubBoostDb = clampedBass + (clampedMegaBass / 100f) * 5.0f + blastAmt * 5.5f;
            float clampedSubBoost = Math.min(10.5f, totalSubBoostDb);

            bassBoostActive = (totalSubBoostDb > 0.5f || clampedEq[0] > 1.0f || clampedEq[1] > 1.0f || blastAmt > 0.01f);

            if (bassBoostActive) {
                float subCutHz = (deviceCategory == DEVICE_SPEAKER) ? 48f
                        : (deviceCategory == DEVICE_EXTERNAL ? 26f : 22f);
                subsonicHpf.setHighPass(sampleRate, subCutHz, 0.70710678f);
            } else {
                subsonicHpf.bypass = true;
                subsonicHpf.resetState();
            }

            bassShelf.setLowShelf(sampleRate, 72f, clampedSubBoost);

            float punchDb = 0f;
            if (bassBoostActive) {
                punchDb = Math.min(4.8f, clampedSubBoost * 0.25f + (clampedMegaBass / 100f) * 1.2f + blastAmt * 2.2f);
                if (clampedEq[0] > 2.0f && punchDb < 1.5f) {
                    punchDb = Math.min(2.8f, clampedEq[0] * 0.25f);
                }
            }
            kickPunch.setPeaking(sampleRate, 78f, 1.15f, punchDb);

            float mudCutDb = (clampedSubBoost > 1.5f)
                    ? -Math.min(1.6f, clampedSubBoost * 0.16f) : 0f;
            antiMudCarve.setPeaking(sampleRate, 310f, 1.35f, mudCutDb);

            int clampedVocal = clampInt(p.vocalClarityPct, 0, 100);
            float vocalDb = (clampedVocal / 100f) * 4.5f;
            vocalPresence.setPeaking(sampleRate, 2400f, 1.05f, vocalDb);
            vocalAir.setPeaking(sampleRate, 8000f, 1.2f, vocalDb * 0.60f);

            float subStack = Math.max(0f, Math.max(clampedEq[0], clampedEq[1])) * 0.60f
                    + clampedSubBoost + punchDb * 0.45f;
            float vocalStack = Math.max(0f, Math.max(clampedEq[6], clampedEq[7])) + vocalDb * 0.75f;
            float airStack = Math.max(0f, Math.max(clampedEq[8], clampedEq[9])) + vocalDb * 0.45f;
            float effectivePeakBoost = Math.max(maxPositiveBoost, Math.max(subStack, Math.max(vocalStack, airStack)));

            targetHeadroomScale = (effectivePeakBoost > 1.0f)
                    ? Math.max(0.52f, (float) Math.pow(10.0, -(effectivePeakBoost * 0.36) / 20.0))
                    : 1.0f;
            if (!headroomInitialized) {
                curHeadroomScale = targetHeadroomScale;
                headroomInitialized = true;
            }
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

        void processStereo(ByteBuffer buf, int sizeInBytes, int encoding, Profile p) {
            syncFiltersIfNeeded(p);
            if (bypassedSinceLastRun) {
                resetAllFilterStates();
                curHeadroomScale = targetHeadroomScale;
                curDriveWet = 0f;
                curRevWet = 0f;
                curAmt8D = 0f;
                curPanoBoost = 1.0f;
                curVirtBassMix = 0f;
                bypassedSinceLastRun = false;
            }

            final int frameBytes;
            switch (encoding) {
                case AudioFormat.ENCODING_PCM_FLOAT:
                case AudioFormat.ENCODING_PCM_32BIT:
                    frameBytes = 8;
                    break;
                case AudioFormat.ENCODING_PCM_24BIT_PACKED:
                    frameBytes = 6;
                    break;
                default: // ENCODING_PCM_16BIT
                    frameBytes = 4;
                    break;
            }
            final int frames = sizeInBytes / frameBytes;
            if (frames <= 0) return;

            final int drivePct = clampInt(p.drivePct, 0, 100);
            final boolean hasDrive = drivePct > 0;
            final float driveGain = 1.0f + (drivePct / 100f) * 1.8f;
            final float driveNorm = (float) Math.tanh(driveGain);
            final float targetDriveWet = hasDrive ? (drivePct / 100f) * 0.28f : 0f;

            final int reverbPct = clampInt(p.reverbPct, 0, 100);
            final int roomPct = clampInt(p.roomPct, 0, 100);
            final boolean hasReverb = reverbPct > 0;
            final float revFeedback = 0.64f + (roomPct / 100f) * 0.18f;
            final float targetRevWet = hasReverb ? (reverbPct / 100f) * 0.30f : 0f;
            final int revPreDelay = clampInt(Math.round((0.008f + (roomPct / 100f) * 0.018f) * sampleRate),
                    4, revPreMask - 2);

            final int panoWidthPct = clampInt(p.panoramicWidthPct, 0, 100);
            final boolean hasPano = p.panoramic360 && panoWidthPct > 0;
            final float targetPanoBoost = hasPano ? (1.0f + (panoWidthPct / 100f) * 0.58f) : 1.0f;

            final int amt8DPct = clampInt(p.eightDAmountPct, 0, 100);
            final boolean has8D = p.eightDEnabled && amt8DPct > 0;
            final float targetAmt8D = has8D ? (amt8DPct / 100f) : 0f;
            final float tpm = safeFloat(p.eightDTurnsPerMin, 1.0f, 20.0f, 6.0f);
            final double stepRad = (2.0 * Math.PI * (tpm / 60.0) / sampleRate)
                    * (p.eightDReverse ? -1.0 : 1.0);
            final int heightPct = clampInt(p.eightDHeightPct, 0, 100);
            final float heightFactor = 1.0f - (heightPct / 100f) * 0.38f;
            final float earlyMix = (has8D && roomPct > 0) ? ((roomPct / 100f) * 0.16f) : 0f;
            final boolean hasEarly = earlyMix > 0.001f;

            final int clampedMegaBass = clampInt(p.megaBassPct, 0, 100);
            final float clampedBass = safeFloat(p.bassDb, 0f, 12f, 0f);
            final float blastAmt = clampInt(p.beatBlastPct, 0, 100) / 100f;
            final boolean hasBeatBlast = blastAmt > 0.01f;

            final float devVirtScale = (deviceCategory == DEVICE_SPEAKER) ? 1.0f
                    : (deviceCategory == DEVICE_EXTERNAL ? 0.75f : 0.65f);
            final float manualBassVirt = clamp((clampedBass - 2.0f) / 10.0f, 0f, 1.0f) * 0.10f * devVirtScale;
            final float speakerVirtBoost = (deviceCategory == DEVICE_SPEAKER && bassBoostActive) ? 0.14f : 0f;
            final float blastVirtBoost = blastAmt * 0.10f * devVirtScale;
            final float targetVirtBassMix = Math.min(0.32f,
                    (clampedMegaBass / 100f) * 0.22f * devVirtScale
                            + manualBassVirt + speakerVirtBoost + blastVirtBoost);

            final float subIntensity = clamp((clampedBass + (clampedMegaBass / 100f) * 5.0f + blastAmt * 4.5f) / 9.0f, 0f, 1.4f);
            final float eqBassMax = Math.max(safeFloat(p.eqDb[0], -12f, 12f, 0f),
                    safeFloat(p.eqDb[1], -12f, 12f, 0f));
            final float eqBassIntensity = clamp(eqBassMax / 8.0f, 0f, 1.0f);
            final float targetPunchFactor = bassBoostActive
                    ? Math.min(2.8f, subIntensity * 1.65f + eqBassIntensity * 0.75f + blastAmt * 0.85f)
                    : 0f;
            final float maxPunchBoost = 0.58f + blastAmt * 0.14f;
            final float bassThresh = 0.68f + blastAmt * 0.08f;
            final float bassCap = 0.88f + blastAmt * 0.06f;

            final boolean hasBassControl = bassBoostActive || targetVirtBassMix > 0.001f;
            final boolean needPostBassSplit = hasPano || (has8D && p.eightDBassCenter) || hasBassControl;

            if (!hasDrive && wasDriveEnabled) {
                driveLrLp.resetState();
                driveLrHp.resetState();
                driveDcInL = driveDcOutL = driveDcInR = driveDcOutR = 0f;
                curDriveWet = 0f;
            }
            wasDriveEnabled = hasDrive;

            if (!needPostBassSplit && wasBassSplitEnabled) {
                postLrLp.resetState();
                postLrHp.resetState();
                bassFastEnv = bassSlowEnv = bassEnvPeak = 0f;
                scEnv = 0f;
                curDuckGain = 1.0f;
                virtBassLp = 0f;
                curVirtBassMix = 0f;
            }
            wasBassSplitEnabled = needPostBassSplit;

            if (!hasPano && wasPanoEnabled) {
                Arrays.fill(sideDelay, 0f);
                sideIdx = 0;
                curPanoBoost = 1.0f;
            }
            wasPanoEnabled = hasPano;

            if (!has8D && was8DEnabled) {
                Arrays.fill(haasL, 0f);
                Arrays.fill(haasR, 0f);
                haasIdx = 0;
                occL = occR = 0f;
                angle = 0.0;
                curAmt8D = 0f;
            }
            was8DEnabled = has8D;

            if (!hasEarly && wasEarlyEnabled) {
                resetEarlyReflections();
            }
            wasEarlyEnabled = hasEarly;

            if (!hasReverb && wasReverbEnabled) {
                resetReverb();
                curRevWet = 0f;
            }
            wasReverbEnabled = hasReverb;

            float bufPeakOut = 0f;
            float bufBassOut = 0f;
            float minLimiterGain = 1.0f;

            for (int i = 0; i < frames; i++) {
                int pos = i * frameBytes;
                float l, r;
                if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                    l = buf.getFloat(pos);
                    r = buf.getFloat(pos + 4);
                } else if (encoding == AudioFormat.ENCODING_PCM_32BIT) {
                    l = (float) (buf.getInt(pos) / 2147483648.0);
                    r = (float) (buf.getInt(pos + 4) / 2147483648.0);
                } else if (encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
                    int sL = (buf.get(pos) & 0xFF) | ((buf.get(pos + 1) & 0xFF) << 8) | (buf.get(pos + 2) << 16);
                    int sR = (buf.get(pos + 3) & 0xFF) | ((buf.get(pos + 4) & 0xFF) << 8) | (buf.get(pos + 5) << 16);
                    l = sL / 8388608f;
                    r = sR / 8388608f;
                } else {
                    l = buf.getShort(pos) / 32768f;
                    r = buf.getShort(pos + 2) / 32768f;
                }

                if (!Float.isFinite(l)) l = 0f;
                if (!Float.isFinite(r)) r = 0f;

                curHeadroomScale += (targetHeadroomScale - curHeadroomScale) * rampCoeff;
                curDriveWet += (targetDriveWet - curDriveWet) * rampCoeff;
                curRevWet += (targetRevWet - curRevWet) * rampCoeff;
                curAmt8D += (targetAmt8D - curAmt8D) * rampCoeff;
                curPanoBoost += (targetPanoBoost - curPanoBoost) * rampCoeff;
                curVirtBassMix += (targetVirtBassMix - curVirtBassMix) * rampCoeff;

                // 1. 18Hz DC Blocker + Safe Headroom Scaling
                double nextDcL = l - dcInL + dcCoeff * dcOutL;
                dcInL = l; dcOutL = nextDcL;
                double nextDcR = r - dcInR + dcCoeff * dcOutR;
                dcInR = r; dcOutR = nextDcR;
                l = (float) nextDcL * curHeadroomScale;
                r = (float) nextDcR * curHeadroomScale;

                // 2 & 3. Pre-EQ LR2 115Hz Crossover + Asymmetric Tube Drive (>115Hz only)
                if (hasDrive || curDriveWet > 0.0005f) {
                    float driveBassL = driveLrLp.processL(l);
                    float driveBassR = driveLrLp.processR(r);
                    float hiDriveL = driveLrHp.processL(l);
                    float hiDriveR = driveLrHp.processR(r);

                    float satL = ((float) Math.tanh(hiDriveL * driveGain + 0.14f) - 0.139092f) / driveNorm;
                    float satR = ((float) Math.tanh(hiDriveR * driveGain + 0.14f) - 0.139092f) / driveNorm;
                    float trimL = satL - driveDcInL + driveDcCoeff * driveDcOutL;
                    driveDcInL = satL; driveDcOutL = trimL;
                    float trimR = satR - driveDcInR + driveDcCoeff * driveDcOutR;
                    driveDcInR = satR; driveDcOutR = trimR;

                    l = driveBassL + hiDriveL * (1f - curDriveWet) + trimL * curDriveWet;
                    r = driveBassR + hiDriveR * (1f - curDriveWet) + trimR * curDriveWet;
                }

                // 4. Device-Aware Subsonic Protection + 10-Band EQ + Bass Shelf + 78Hz Kick Punch + Mud Carve + Vocal Clarity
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
                if (!kickPunch.bypass) {
                    l = kickPunch.processL(l);
                    r = kickPunch.processR(r);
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

                // 5. Post-EQ LR2 115Hz Crossover + DJ Kick Punch + Heavy Sidechain Vocal Ducking
                float bassL = 0f, bassR = 0f, bassMono = 0f, hiL = l, hiR = r;
                if (needPostBassSplit) {
                    bassL = postLrLp.processL(l);
                    bassR = postLrLp.processR(r);
                    hiL = postLrHp.processL(l);
                    hiR = postLrHp.processR(r);

                    if (curVirtBassMix > 0.001f) {
                        float subMono = 0.5f * (bassL + bassR);
                        float sat = (float) Math.tanh(subMono * 2.4f + 0.15f) - 0.148885f;
                        virtBassLp += lpCoeff95 * (sat - virtBassLp);
                        float harmonics = (sat - virtBassLp) * curVirtBassMix;
                        hiL += harmonics;
                        hiR += harmonics;
                    } else {
                        virtBassLp = 0f;
                    }

                    if (bassBoostActive) {
                        float rawBassPeak = Math.max(Math.abs(bassL), Math.abs(bassR));
                        bassFastEnv = (rawBassPeak > bassFastEnv)
                                ? (bassFastEnv * bassFastAttackCoeff + rawBassPeak * (1f - bassFastAttackCoeff))
                                : (bassFastEnv * bassFastReleaseCoeff);
                        bassSlowEnv = (rawBassPeak > bassSlowEnv)
                                ? (bassSlowEnv * bassSlowAttackCoeff + rawBassPeak * (1f - bassSlowAttackCoeff))
                                : (bassSlowEnv * bassSlowReleaseCoeff);

                        float transientDelta = Math.max(0f, bassFastEnv - bassSlowEnv);
                        float punchGain = 1.0f + Math.min(maxPunchBoost, transientDelta * targetPunchFactor);
                        bassL *= punchGain;
                        bassR *= punchGain;

                        if (hasBeatBlast) {
                            scEnv = (rawBassPeak > scEnv)
                                    ? (scEnv * scAttackCoeff + rawBassPeak * (1f - scAttackCoeff))
                                    : (scEnv * scReleaseCoeff);
                            float scExcess = Math.max(0f, scEnv - 0.22f);
                            float kickSignal = scExcess * 0.75f + transientDelta * 1.45f;
                            float targetDuck = clamp(1.0f - kickSignal * 0.65f * blastAmt, 0.46f, 1.0f);
                            float dCoeff = (targetDuck < curDuckGain) ? duckAttackCoeff : duckReleaseCoeff;
                            curDuckGain += (targetDuck - curDuckGain) * dCoeff;
                            hiL *= curDuckGain;
                            hiR *= curDuckGain;
                        } else {
                            scEnv = 0f;
                            curDuckGain += (1.0f - curDuckGain) * duckReleaseCoeff;
                            if (curDuckGain < 0.999f) {
                                hiL *= curDuckGain;
                                hiR *= curDuckGain;
                            }
                        }

                        float punchedPeak = Math.max(Math.abs(bassL), Math.abs(bassR));
                        bassEnvPeak = (punchedPeak > bassEnvPeak)
                                ? (bassEnvPeak * bassAttackCoeff + punchedPeak * (1f - bassAttackCoeff))
                                : (bassEnvPeak * bassReleaseCoeff);
                        if (bassEnvPeak > bassThresh) {
                            float compTarget = Math.min(bassCap, bassThresh + (bassEnvPeak - bassThresh) * 0.45f);
                            float bassGain = compTarget / bassEnvPeak;
                            bassL *= bassGain;
                            bassR *= bassGain;
                        }
                    } else {
                        bassFastEnv = 0f;
                        bassSlowEnv = 0f;
                        bassEnvPeak = 0f;
                        scEnv = 0f;
                        curDuckGain = 1.0f;
                    }
                    bassMono = 0.5f * (bassL + bassR);
                    float bLevel = Math.max(Math.abs(bassL), Math.abs(bassR));
                    if (bLevel > bufBassOut) bufBassOut = bLevel;
                }

                // 6. Vivo 360° Panoramic Surround
                if (hasPano) {
                    float mid = 0.5f * (hiL + hiR);
                    float side = 0.5f * (hiL - hiR);
                    sideDelay[sideIdx] = side;
                    float delayedSide = sideDelay[(sideIdx - panoDelaySamples) & ringMask];
                    sideIdx = (sideIdx + 1) & ringMask;

                    float wideSide = side * curPanoBoost + delayedSide * 0.14f;
                    hiL = mid + wideSide;
                    hiR = mid - wideSide;
                    l = bassMono + hiL;
                    r = bassMono + hiR;
                } else if (hasBassControl) {
                    l = bassL + hiL;
                    r = bassR + hiR;
                }

                // 7. True 8D Spatial Engine
                if (has8D) {
                    angle += stepRad;
                    if (angle >= Math.PI * 2.0) angle -= Math.PI * 2.0;
                    else if (angle < 0.0) angle += Math.PI * 2.0;

                    float panInL = p.eightDBassCenter ? hiL : l;
                    float panInR = p.eightDBassCenter ? hiR : r;

                    haasL[haasIdx] = panInL;
                    haasR[haasIdx] = panInR;
                    float sinA = (float) Math.sin(angle);
                    float pan = sinA * curAmt8D;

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

                    float absPan = Math.abs(pan);
                    float nearLift = 1.0f + absPan * 0.12f;
                    float gainL = (pan > 0f) ? Math.max(0.20f, 1.0f - pan * 0.76f) : nearLift;
                    float gainR = (pan < 0f) ? Math.max(0.20f, 1.0f + pan * 0.76f) : nearLift;

                    float cross = (p.eightDMode == 0) ? (absPan * 0.34f * curAmt8D) : (absPan * 0.16f * curAmt8D);
                    float outHiL = delL * gainL * (1f - cross * 0.45f) + delR * gainL * cross;
                    float outHiR = delR * gainR * (1f - cross * 0.45f) + delL * gainR * cross;

                    if (p.eightDMode == 0) {
                        float front = 0.5f + 0.5f * (float) Math.cos(angle);
                        float alpha = (0.34f + 0.66f * front) * heightFactor;
                        occL += alpha * (outHiL - occL);
                        occR += alpha * (outHiR - occR);
                        float shadowMix = curAmt8D * 0.45f;
                        outHiL = outHiL * (1f - shadowMix) + occL * shadowMix;
                        outHiR = outHiR * (1f - shadowMix) + occR * shadowMix;
                    }

                    if (hasEarly) {
                        float earlyIn = 0.5f * (outHiL + outHiR);
                        earlyLp += 0.45f * (earlyIn - earlyLp);
                        earlyBufL[earlyIdx] = earlyLp;
                        earlyBufR[earlyIdx] = earlyLp;

                        float reflL = earlyBufL[(earlyIdx - tap1) & earlyMask] * 0.55f
                                + earlyBufR[(earlyIdx - tap3) & earlyMask] * 0.35f;
                        float reflR = earlyBufR[(earlyIdx - tap2) & earlyMask] * 0.55f
                                + earlyBufL[(earlyIdx - tap4) & earlyMask] * 0.35f;
                        earlyIdx = (earlyIdx + 1) & earlyMask;

                        float mixE = earlyMix * curAmt8D;
                        outHiL += reflL * mixE;
                        outHiR += reflR * mixE;
                    }

                    l = (p.eightDBassCenter ? bassMono : 0f) + outHiL;
                    r = (p.eightDBassCenter ? bassMono : 0f) + outHiR;
                }

                // 8. Pro Reverb (160Hz Low-Cut + Pre-Delay + Schroeder Combs & Unity Allpasses)
                if (hasReverb || curRevWet > 0.0005f) {
                    float rawMono = (l + r) * 0.25f;
                    float hpMono = rawMono - revHpIn + revHpCoeff * revHpOut;
                    revHpIn = rawMono;
                    revHpOut = hpMono;

                    revPreBuf[revPreIdx] = hpMono;
                    float inMono = revPreBuf[(revPreIdx - revPreDelay) & revPreMask];
                    revPreIdx = (revPreIdx + 1) & revPreMask;

                    float outL = 0f, outR = 0f;
                    for (int c = 0; c < 4; c++) {
                        int idxL = combIdxL[c];
                        float yL = combL[c][idxL];
                        combLpL[c] = yL * 0.72f + combLpL[c] * 0.28f;
                        combL[c][idxL] = inMono + combLpL[c] * revFeedback;
                        combIdxL[c] = (idxL + 1) % combL[c].length;
                        outL += yL;

                        int idxR = combIdxR[c];
                        float yR = combR[c][idxR];
                        combLpR[c] = yR * 0.72f + combLpR[c] * 0.28f;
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
                    l = l * (1f - curRevWet * 0.22f) + outL * curRevWet;
                    r = r * (1f - curRevWet * 0.22f) + outR * curRevWet;
                }

                // 9. 1.8ms True-Peak Lookahead Mastering Limiter + Soft-Knee Safety Net
                if (!Float.isFinite(l) || !Float.isFinite(r)) {
                    resetAllFilterStates();
                    l = 0f;
                    r = 0f;
                } else {
                    sampleCounter++;
                    float rawPeak = Math.max(Math.abs(l), Math.abs(r));
                    while (dqHead != dqTail && dqIdx[dqHead] < sampleCounter - lookaheadSamples) {
                        dqHead = (dqHead + 1) & lookMask;
                    }
                    while (dqHead != dqTail && dqVal[(dqTail - 1) & lookMask] <= rawPeak) {
                        dqTail = (dqTail - 1) & lookMask;
                    }
                    dqIdx[dqTail] = sampleCounter;
                    dqVal[dqTail] = rawPeak;
                    dqTail = (dqTail + 1) & lookMask;

                    float windowPeak = dqVal[dqHead];
                    float targetGain = (windowPeak > 0.91f) ? (0.91f / windowPeak) : 1.0f;
                    if (targetGain < limiterGain) {
                        limiterGain = targetGain + (limiterGain - targetGain) * lookAttackCoeff;
                    } else {
                        limiterGain = targetGain + (limiterGain - targetGain) * lookReleaseCoeff;
                    }
                    if (limiterGain < minLimiterGain) minLimiterGain = limiterGain;

                    int outSlot = (lookWriteIdx - lookaheadSamples) & lookMask;
                    float outL = lookL[outSlot] * limiterGain;
                    float outR = lookR[outSlot] * limiterGain;
                    lookL[lookWriteIdx] = l;
                    lookR[lookWriteIdx] = r;
                    lookWriteIdx = (lookWriteIdx + 1) & lookMask;

                    l = clamp(softLimitRange(outL, 0.92f, 0.06f), -0.98f, 0.98f);
                    r = clamp(softLimitRange(outR, 0.92f, 0.06f), -0.98f, 0.98f);

                    float outPeak = Math.max(Math.abs(l), Math.abs(r));
                    if (outPeak > bufPeakOut) bufPeakOut = outPeak;
                }

                if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                    buf.putFloat(pos, l);
                    buf.putFloat(pos + 4, r);
                } else if (encoding == AudioFormat.ENCODING_PCM_32BIT) {
                    int sL = (int) Math.round(l * 2147483000.0);
                    int sR = (int) Math.round(r * 2147483000.0);
                    buf.putInt(pos, sL);
                    buf.putInt(pos + 4, sR);
                } else if (encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
                    int sL = clampInt(Math.round(l * 8388606f), -8388606, 8388606);
                    int sR = clampInt(Math.round(r * 8388606f), -8388606, 8388606);
                    buf.put(pos, (byte) sL);
                    buf.put(pos + 1, (byte) (sL >> 8));
                    buf.put(pos + 2, (byte) (sL >> 16));
                    buf.put(pos + 3, (byte) sR);
                    buf.put(pos + 4, (byte) (sR >> 8));
                    buf.put(pos + 5, (byte) (sR >> 16));
                } else {
                    int sL = clampInt(Math.round(l * 32766f), -32766, 32766);
                    int sR = clampInt(Math.round(r * 32766f), -32766, 32766);
                    buf.putShort(pos, (short) sL);
                    buf.putShort(pos + 2, (short) sR);
                }
            }

            if (has8D) liveEightDAngleRad = angle;
            livePeakLevel = bufPeakOut;
            liveBassLevel = bufBassOut;
            liveLimiterReductionDb = (minLimiterGain < 0.999f)
                    ? (float) (20.0 * Math.log10(minLimiterGain))
                    : 0f;
        }
    }
}
