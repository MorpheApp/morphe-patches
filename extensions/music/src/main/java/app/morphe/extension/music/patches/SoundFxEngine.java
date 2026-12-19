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

    private static final int DEVICE_HEADPHONES = 0;
    private static final int DEVICE_SPEAKER = 1;
    private static final int DEVICE_EXTERNAL = 2;

    private static final float TANH_014 = (float) Math.tanh(0.14f);
    private static final float TANH_015 = (float) Math.tanh(0.15f);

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
        public int beatBlastPct = 0;               // 0..100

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
    private static boolean soundFxOwnsSpeed = false;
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
        Profile restore = previousProfile.copy();
        previousProfile = null;
        applyAndSaveInternal(restore, false);
        return true;
    }

    public static void applyAndSave(Profile p) {
        if (p != null) applyAndSaveInternal(p, true);
    }

    private static synchronized void applyAndSaveInternal(Profile p, boolean recordUndo) {
        ensureLoaded();
        if (recordUndo) previousProfile = activeProfile.copy();
        Profile clean = sanitizeProfile(p.copy());
        clean.generation = ++configGeneration;
        activeProfile = clean;

        if (!clean.enabled || !clean.eightDEnabled) liveEightDAngleRad = 0.0;
        saveToSettings(clean);

        boolean wantCustomSpeed = clean.enabled && Math.abs(clean.speed - 1.0f) >= 0.005f;
        if (wantCustomSpeed || soundFxOwnsSpeed) {
            try {
                float targetSpeed = wantCustomSpeed ? clean.speed : 1.0f;
                float targetPitch = (wantCustomSpeed && clean.pitchFollows) ? targetSpeed : 1.0f;
                PlaybackSpeedPatch.saveSettings(targetSpeed, targetPitch, wantCustomSpeed && clean.pitchFollows);
                soundFxOwnsSpeed = wantCustomSpeed;
            } catch (Exception ex) {
                Logger.printDebug(() -> "Speed sync skipped: " + ex.getMessage());
            }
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

    private static void setPreset(Profile p, float[] eq, float bass, int mega, int blast,
                                  int vocal, int rev, int drive, int room,
                                  boolean pano, int panoW, float speed) {
        p.enabled = true;
        System.arraycopy(eq, 0, p.eqDb, 0, 10);
        p.bassDb = bass; p.megaBassPct = mega; p.beatBlastPct = blast;
        p.vocalClarityPct = vocal; p.reverbPct = rev; p.drivePct = drive; p.roomPct = room;
        p.panoramic360 = pano; p.panoramicWidthPct = panoW; p.speed = speed;
    }

    public static void applyPreset(Profile p, String name) {
        if (p == null) return;
        if (name == null) name = "Flat";

        // 8D works as an independent spatial layer on top of any preset/EQ
        if ("8D".equals(name)) {
            p.enabled = true;
            p.eightDEnabled = true;
            if (p.preset == null || p.preset.isEmpty() || "Flat".equals(p.preset)) p.preset = "8D";
            return;
        }

        boolean keep8D = p.eightDEnabled;
        int prevRoom = p.roomPct;

        p.preset = name;
        Arrays.fill(p.eqDb, 0f);
        p.bassDb = 0f; p.reverbPct = 0; p.drivePct = 0; p.roomPct = 50;
        p.speed = 1.0f; p.pitchFollows = true;
        p.panoramic360 = false; p.panoramicWidthPct = 65;
        p.megaBassPct = 0; p.vocalClarityPct = 0; p.beatBlastPct = 0;

        switch (name) {
            case "Beat blast":
                setPreset(p, new float[]{6.5f, 5.5f, 3.5f, -0.5f, -2.5f, -3f, -2f, 1f, 2.5f, 2f}, 6.5f, 85, 100, 20, 0, 0, 50, true, 65, 1f); break;
            case "Panoramic 360°":
                setPreset(p, new float[]{2f, 2f, 1f, 0f, 0f, 1f, 2f, 2.5f, 3f, 2.5f}, 0f, 20, 0, 55, 16, 0, 60, true, 85, 1f); break;
            case "Hi-Fi Live":
                setPreset(p, new float[]{2.5f, 2f, 1f, -0.5f, 0f, 1f, 2f, 3f, 3.5f, 3f}, 0f, 0, 0, 45, 24, 0, 68, true, 75, 1f); break;
            case "Clear Vocal":
                setPreset(p, new float[]{-1f, -0.5f, 0f, -1f, 1f, 2.5f, 4f, 4.5f, 3f, 2f}, 0f, 0, 0, 85, 0, 0, 50, true, 40, 1f); break;
            case "Mega Bass":
                setPreset(p, new float[]{5.5f, 4.5f, 2.5f, -1.5f, 0f, 0.5f, 1.5f, 2f, 2f, 1.5f}, 5f, 75, 0, 45, 0, 0, 50, false, 65, 1f); break;
            case "Bass boost":
                setPreset(p, new float[]{4.5f, 4f, 2f, -1f, 0f, 0f, 1f, 1.5f, 2f, 1.5f}, 4f, 35, 0, 30, 0, 0, 50, false, 65, 1f); break;
            case "DJ Club":
                setPreset(p, new float[]{6f, 5f, 2.5f, -1.5f, 0f, 1f, 2.5f, 3.5f, 4.5f, 4f}, 5.5f, 80, 0, 50, 12, 10, 50, true, 70, 1f); break;
            case "Vinyl":
                setPreset(p, new float[]{2f, 2.5f, 2f, 1.5f, 1f, 0.5f, 0f, -1f, -2.5f, -4f}, 0f, 0, 0, 0, 10, 22, 35, false, 65, 1f); break;
            case "Jazz":
                setPreset(p, new float[]{2f, 2.5f, 1.5f, 0.5f, 1f, 1.5f, 1f, 1.5f, 2.5f, 2f}, 0f, 0, 0, 35, 16, 0, 45, true, 55, 1f); break;
            case "Pop":
                setPreset(p, new float[]{2.5f, 2f, 1f, -0.5f, 0f, 1f, 2.5f, 3f, 3.5f, 2.5f}, 2f, 25, 0, 50, 0, 0, 50, false, 65, 1f); break;
            case "Rock":
                setPreset(p, new float[]{4f, 3f, 1.5f, -1f, -0.5f, 1f, 2.5f, 3.5f, 4f, 3.5f}, 3f, 0, 0, 40, 0, 18, 50, true, 60, 1f); break;
            case "CRL":
                setPreset(p, new float[]{6f, 5f, 2f, -1.5f, -0.5f, 1f, 2.5f, 4f, 5f, 4.5f}, 5f, 70, 0, 55, 22, 0, 65, true, 85, 1f); break;
            case "Slowed + reverb":
                setPreset(p, new float[]{2f, 2f, 1f, -0.5f, 0f, 0.5f, 0f, -0.5f, -1.5f, -2f}, 2.5f, 0, 0, 0, 40, 0, 72, true, 70, 0.85f); break;
            case "Nightcore":
                setPreset(p, new float[]{1.5f, 1f, 0.5f, 0f, 0.5f, 1.5f, 2.5f, 3f, 3.5f, 3f}, 0f, 0, 0, 40, 0, 0, 50, false, 65, 1.22f); break;
            default:
                break;
        }

        p.eightDEnabled = keep8D;
        if (keep8D && p.reverbPct == 0) p.roomPct = prevRoom;
    }

    private static boolean isSupportedEncoding(int enc) {
        return enc == AudioFormat.ENCODING_PCM_16BIT
                || enc == AudioFormat.ENCODING_PCM_FLOAT
                || enc == AudioFormat.ENCODING_PCM_24BIT_PACKED
                || enc == AudioFormat.ENCODING_PCM_32BIT;
    }

    private static int classifyDevice(int type) {
        switch (type) {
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
                if (dev != null) state.setDeviceCategory(classifyDevice(dev.getType()));
            }
        } catch (Exception ignored) {}
    }

    public static int writeAudio(AudioTrack track, ByteBuffer buffer, int sizeInBytes, int writeMode) {
        Profile p = ensureLoaded();
        if (!p.enabled || sizeInBytes <= 0 || buffer == null) {
            DspState st = (track != null) ? TRACK_STATES.get(track) : null;
            if (st != null) st.markBypassed();
            return track.write(buffer, sizeInBytes, writeMode);
        }

        int enc = track.getAudioFormat();
        if (track.getChannelCount() != 2 || !isSupportedEncoding(enc)) {
            DspState st = TRACK_STATES.get(track);
            if (st != null) st.markBypassed();
            return track.write(buffer, sizeInBytes, writeMode);
        }

        DspState state = getOrCreateState(track);
        pollRoutedDevice(track, state);

        int origPos = buffer.position();
        int safeSize = Math.min(sizeInBytes, buffer.remaining());
        if (safeSize <= 0) return 0;

        ByteBuffer ready = state.prepareOutputBuffer(buffer, origPos, safeSize, enc, p, true, true);
        int outPos = ready.position();
        int written = track.write(ready, safeSize, writeMode);
        if (written > 0) {
            ready.position(outPos + written);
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

        int enc = track.getAudioFormat();
        boolean canProcess = (p != null && p.enabled && track.getChannelCount() == 2 && isSupportedEncoding(enc));
        ByteBuffer out = state.prepareOutputBuffer(src, origPos, safeSize, enc, p, false, canProcess);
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
                p.eightDTurnsPerMin = safeFloat(o.optDouble("8dTpm", 6.0), 1f, 20f, 6f);
                p.eightDHeightPct = o.optInt("8dHeight", 30);
                p.eightDBassCenter = o.optBoolean("8dBassCenter", true);
                p.eightDReverse = o.optBoolean("8dRev", false);
            }
        } catch (Exception ignored) {}
        sanitizeProfile(p);
        p.generation = ++configGeneration;
        soundFxOwnsSpeed = p.enabled && Math.abs(p.speed - 1.0f) >= 0.005f;
        activeProfile = p;
    }

    private static void saveToSettings(Profile p) {
        try {
            JSONObject o = new JSONObject();
            JSONArray eq = new JSONArray();
            for (float v : p.eqDb) eq.put(Math.round(v * 10f) / 10f);
            o.put("enabled", p.enabled).put("preset", p.preset).put("eq", eq)
                    .put("bass", Math.round(p.bassDb * 10f) / 10f)
                    .put("reverb", p.reverbPct).put("drive", p.drivePct).put("room", p.roomPct)
                    .put("speed", Math.round(p.speed * 100f) / 100f).put("pitchFollows", p.pitchFollows)
                    .put("pano360", p.panoramic360).put("panoWidth", p.panoramicWidthPct)
                    .put("megaBass", p.megaBassPct).put("vocalClarity", p.vocalClarityPct)
                    .put("beatBlast", p.beatBlastPct)
                    .put("8d", p.eightDEnabled).put("8dMode", p.eightDMode).put("8dAmt", p.eightDAmountPct)
                    .put("8dTpm", Math.round(p.eightDTurnsPerMin * 10f) / 10f)
                    .put("8dHeight", p.eightDHeightPct).put("8dBassCenter", p.eightDBassCenter)
                    .put("8dRev", p.eightDReverse);
            Settings.SOUND_FX_CONFIG.save(o.toString());
        } catch (Exception ignored) {}
    }

    private static Profile sanitizeProfile(Profile p) {
        if (p.preset == null) p.preset = "Flat";
        for (int i = 0; i < 10; i++) p.eqDb[i] = safeFloat(p.eqDb[i], -12f, 12f, 0f);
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
        p.eightDTurnsPerMin = safeFloat(p.eightDTurnsPerMin, 1f, 20f, 6f);
        p.eightDHeightPct = clampInt(p.eightDHeightPct, 0, 100);
        return p;
    }

    private static float readSample(ByteBuffer buf, int off, int enc) {
        if (enc == AudioFormat.ENCODING_PCM_FLOAT) return buf.getFloat(off);
        if (enc == AudioFormat.ENCODING_PCM_32BIT) return (float) (buf.getInt(off) / 2147483648.0);
        if (enc == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
            return ((buf.get(off) & 0xFF) | ((buf.get(off + 1) & 0xFF) << 8) | (buf.get(off + 2) << 16)) / 8388608f;
        }
        return buf.getShort(off) / 32768f;
    }

    private static void writeSample(ByteBuffer buf, int off, int enc, float v) {
        if (enc == AudioFormat.ENCODING_PCM_FLOAT) {
            buf.putFloat(off, v);
        } else if (enc == AudioFormat.ENCODING_PCM_32BIT) {
            buf.putInt(off, (int) Math.round(v * 2147483000.0));
        } else if (enc == AudioFormat.ENCODING_PCM_24BIT_PACKED) {
            int s = clampInt(Math.round(v * 8388606f), -8388606, 8388606);
            buf.put(off, (byte) s);
            buf.put(off + 1, (byte) (s >> 8));
            buf.put(off + 2, (byte) (s >> 16));
        } else {
            buf.putShort(off, (short) clampInt(Math.round(v * 32766f), -32766, 32766));
        }
    }

    private static float safeFloat(double v, float min, float max, float def) {
        return Double.isFinite(v) ? clamp((float) v, min, max) : def;
    }

    private static float clamp(float v, float min, float max) {
        return Math.max(min, Math.min(max, v));
    }

    private static int clampInt(int v, int min, int max) {
        return Math.max(min, Math.min(max, v));
    }

    private static final class Biquad {
        double b0 = 1, b1, b2, a1, a2, z1L, z2L, z1R, z2R;
        boolean bypass = true;

        void reset() {
            z1L = z2L = z1R = z2R = 0.0;
        }

        private void setNorm(double b0, double b1, double b2, double a0, double a1, double a2) {
            bypass = false;
            double inv = 1.0 / a0;
            this.b0 = b0 * inv; this.b1 = b1 * inv; this.b2 = b2 * inv;
            this.a1 = a1 * inv; this.a2 = a2 * inv;
        }

        private void disable() {
            bypass = true;
            reset();
        }

        void setHighPass(int sr, float fc, float q) {
            if (fc <= 0f || fc >= sr * 0.45f || q <= 0f) { disable(); return; }
            double w = 2.0 * Math.PI * fc / sr, c = Math.cos(w), a = Math.sin(w) / (2.0 * q);
            setNorm((1.0 + c) * 0.5, -(1.0 + c), (1.0 + c) * 0.5, 1.0 + a, -2.0 * c, 1.0 - a);
        }

        void setLR2(int sr, float fc, boolean hpInv) {
            if (fc <= 0f || fc >= sr * 0.45f) { disable(); return; }
            double w = 2.0 * Math.PI * fc / sr, c = Math.cos(w), a = Math.sin(w);
            if (hpInv) setNorm(-(1.0 + c) * 0.5, 1.0 + c, -(1.0 + c) * 0.5, 1.0 + a, -2.0 * c, 1.0 - a);
            else setNorm((1.0 - c) * 0.5, 1.0 - c, (1.0 - c) * 0.5, 1.0 + a, -2.0 * c, 1.0 - a);
        }

        void setPeaking(int sr, float fc, float q, float db) {
            if (!Float.isFinite(db) || Math.abs(db) < 0.05f || fc >= sr * 0.45f) { disable(); return; }
            double g = Math.pow(10.0, db / 40.0), w = 2.0 * Math.PI * fc / sr;
            double c = Math.cos(w), a = Math.sin(w) / (2.0 * q);
            setNorm(1.0 + a * g, -2.0 * c, 1.0 - a * g, 1.0 + a / g, -2.0 * c, 1.0 - a / g);
        }

        void setLowShelf(int sr, float fc, float db) {
            if (!Float.isFinite(db) || Math.abs(db) < 0.05f || fc >= sr * 0.45f) { disable(); return; }
            double g = Math.pow(10.0, db / 40.0), w = 2.0 * Math.PI * fc / sr, c = Math.cos(w);
            double a = Math.sin(w) * 0.5 * Math.sqrt((g + 1.0 / g) * (1.0 / 0.90 - 1.0) + 2.0);
            double s = 2.0 * Math.sqrt(g) * a;
            setNorm(g * ((g + 1) - (g - 1) * c + s), 2 * g * ((g - 1) - (g + 1) * c), g * ((g + 1) - (g - 1) * c - s),
                    (g + 1) + (g - 1) * c + s, -2 * ((g - 1) + (g + 1) * c), (g + 1) + (g - 1) * c - s);
        }

        float pL(float x) { double y = b0 * x + z1L; z1L = b1 * x - a1 * y + z2L; z2L = b2 * x - a2 * y; return (float) y; }
        float pR(float x) { double y = b0 * x + z1R; z1R = b1 * x - a1 * y + z2R; z2R = b2 * x - a2 * y; return (float) y; }
    }

    private static final class DspState {
        final int sampleRate;
        int buffersProcessed = 0, deviceCategory = DEVICE_HEADPHONES, lastGeneration = -1;
        boolean forceResync = false, bypassedSinceLastRun = false, headroomInitialized = false, bassBoostActive = false;

        final Biquad[] eq = new Biquad[10];
        final Biquad subsonicHpf = new Biquad(), bassShelf = new Biquad(), kickPunch = new Biquad();
        final Biquad antiMudCarve = new Biquad(), vocalPresence = new Biquad(), vocalAir = new Biquad();
        final Biquad lrLp = new Biquad(), lrHp = new Biquad(); // Single phase-coherent 115Hz LR2 crossover

        final float rampCoeff;
        float targetHeadroom = 1f, curHeadroom = 1f;
        float curDriveWet, curRevWet, curAmt8D, curPanoBoost = 1f, curVirtBassMix;

        ByteBuffer scratch;
        int scratchSrcStart, pendingRemaining, expectedSrcPos = -1;
        long pendingSig;

        // Envelopes (DJ Kick Transient Shaper + Sidechain Beat Blast + 8ms Tightener)
        float bassFastEnv, bassSlowEnv, bassEnvPeak, scEnv, curDuckGain = 1f;
        final float bFastA, bFastR, bSlowA, bSlowR, bAtk, bRel, scA, scR, duckA, duckR;

        final float lpCoeff95, driveDcCoeff;
        float virtBassLp, driveDcInL, driveDcOutL, driveDcInR, driveDcOutR;

        // 1.8ms True-Peak Lookahead Mastering Limiter
        final int lookSamples, lookMask;
        final float[] lookL, lookR, dqVal;
        final long[] dqIdx;
        int dqHead, dqTail, lookWriteIdx;
        long sampleCounter;
        float limiterGain = 1f;
        final float lookAtk, lookRel;

        // 18Hz DC Blocker
        final double dcCoeff;
        double dcInL, dcOutL, dcInR, dcOutR;

        // Spatial / 8D (Single mono early-reflection buffer + sample-rate-scaled occlusion)
        final float[] sideDelay, haasL, haasR, earlyBuf;
        final int ringMask, panoDelay, maxHaas, earlyMask, tap1, tap2, tap3, tap4;
        final float occFrontCoeff, occBackCoeff, earlyLpCoeff;
        int sideIdx, haasIdx, earlyIdx;
        float occL, occR, earlyLp;
        double angle;

        // Pro Reverb (160Hz HPF + Pre-Delay + Sample-Rate-Scaled Damping)
        final float revHpCoeff, combDamp;
        float revHpIn, revHpOut;
        final float[] revPreBuf;
        final int revPreMask;
        int revPreIdx;
        final float[][] combL = new float[4][], combR = new float[4][], apL = new float[2][], apR = new float[2][];
        final int[] combIdxL = new int[4], combIdxR = new int[4], apIdxL = new int[2], apIdxR = new int[2];
        final float[] combLpL = new float[4], combLpR = new float[4];

        boolean wasSplit, wasDrive, wasPano, was8D, wasEarly, wasRev;

        DspState(int sr) {
            this.sampleRate = sr;
            for (int i = 0; i < 10; i++) eq[i] = new Biquad();
            lrLp.setLR2(sr, 115f, false);
            lrHp.setLR2(sr, 115f, true);

            dcCoeff = Math.exp(-2.0 * Math.PI * 18.0 / sr);
            driveDcCoeff = (float) Math.exp(-2.0 * Math.PI * 6.0 / sr);
            lpCoeff95 = (float) (1.0 - Math.exp(-2.0 * Math.PI * 95.0 / sr));
            revHpCoeff = (float) Math.exp(-2.0 * Math.PI * 160.0 / sr);
            combDamp = (float) Math.exp(-2.0 * Math.PI * 6500.0 / sr);
            occFrontCoeff = (float) (1.0 - Math.exp(-2.0 * Math.PI * 12000.0 / sr));
            occBackCoeff = (float) (1.0 - Math.exp(-2.0 * Math.PI * 2600.0 / sr));
            earlyLpCoeff = (float) (1.0 - Math.exp(-2.0 * Math.PI * 4500.0 / sr));
            rampCoeff = (float) (1.0 - Math.exp(-1.0 / (0.012 * sr)));

            bFastA = (float) Math.exp(-1.0 / (0.0012 * sr)); bFastR = (float) Math.exp(-1.0 / (0.035 * sr));
            bSlowA = (float) Math.exp(-1.0 / (0.022 * sr));  bSlowR = (float) Math.exp(-1.0 / (0.120 * sr));
            bAtk = (float) Math.exp(-1.0 / (0.008 * sr));    bRel = (float) Math.exp(-1.0 / (0.105 * sr));
            scA = (float) Math.exp(-1.0 / (0.003 * sr));     scR = (float) Math.exp(-1.0 / (0.090 * sr));
            duckA = (float) (1.0 - Math.exp(-1.0 / (0.0035 * sr)));
            duckR = (float) (1.0 - Math.exp(-1.0 / (0.075 * sr)));

            lookSamples = clampInt(Math.round(0.0018f * sr), 16, 384);
            int lSize = nextPow2(lookSamples + 4, 64);
            lookMask = lSize - 1;
            lookL = new float[lSize]; lookR = new float[lSize];
            dqIdx = new long[lSize];  dqVal = new float[lSize];
            lookAtk = (float) Math.exp(-1.0 / Math.max(4.0, lookSamples / 4.5));
            lookRel = (float) Math.exp(-1.0 / (0.115 * sr));

            panoDelay = Math.max(4, Math.round(0.00032f * sr));
            maxHaas = Math.max(4, Math.round(0.00038f * sr));
            int rSize = nextPow2(Math.max(panoDelay, maxHaas) + 4, 64);
            ringMask = rSize - 1;
            sideDelay = new float[rSize]; haasL = new float[rSize]; haasR = new float[rSize];

            float scale = sr / 44100f;
            tap1 = Math.max(16, Math.round(498 * scale));  tap2 = Math.max(24, Math.round(736 * scale));
            tap3 = Math.max(32, Math.round(1010 * scale)); tap4 = Math.max(40, Math.round(1248 * scale));
            int eSize = nextPow2(tap4 + 8, 512);
            earlyMask = eSize - 1;
            earlyBuf = new float[eSize];

            int pSize = nextPow2(Math.max(64, Math.round(0.030f * sr)), 256);
            revPreMask = pSize - 1;
            revPreBuf = new float[pSize];

            int[] combBase = {1116, 1188, 1277, 1356}, apBase = {556, 441};
            int cSpread = Math.max(8, Math.round(23f * scale)), aSpread = Math.max(6, Math.round(17f * scale));
            for (int i = 0; i < 4; i++) {
                int len = Math.max(64, Math.round(combBase[i] * scale));
                combL[i] = new float[len]; combR[i] = new float[len + cSpread];
            }
            for (int i = 0; i < 2; i++) {
                int len = Math.max(32, Math.round(apBase[i] * scale));
                apL[i] = new float[len]; apR[i] = new float[len + aSpread];
            }
        }

        private static int nextPow2(int need, int min) {
            int s = min;
            while (s < need) s <<= 1;
            return s;
        }

        void setDeviceCategory(int cat) {
            if (cat != deviceCategory) { deviceCategory = cat; forceResync = true; }
        }

        private static long fingerprint(ByteBuffer buf, int start, int end) {
            int len = end - start;
            long h = 0x9E3779B97F4A7C15L ^ len;
            if (len <= 0) return h;
            int samples = Math.min(16, len), span = len - 1;
            for (int i = 0; i < samples; i++) {
                int idx = (samples == 1) ? start : (start + (int) (((long) i * span) / (samples - 1)));
                h = (h ^ (buf.get(idx) & 0xFFL)) * 0xBF58476D1CE4E5B9L;
            }
            return h ^ (h >>> 31);
        }

        synchronized void clearPending() { pendingRemaining = 0; expectedSrcPos = -1; pendingSig = 0L; }

        synchronized void markBypassed() { clearPending(); bypassedSinceLastRun = true; }

        synchronized void consumePending(ByteBuffer src, int nextPos, int written) {
            pendingRemaining -= written;
            if (pendingRemaining <= 0 || src == null || nextPos + pendingRemaining > src.limit()) clearPending();
            else { expectedSrcPos = nextPos; pendingSig = fingerprint(src, nextPos, nextPos + pendingRemaining); }
        }

        synchronized ByteBuffer prepareOutputBuffer(ByteBuffer src, int origPos, int size,
                                                    int enc, Profile p, boolean allowCache, boolean runDsp) {
            if (allowCache && scratch != null && pendingRemaining > 0 && origPos == expectedSrcPos
                    && size <= pendingRemaining && origPos + pendingRemaining <= src.limit()
                    && fingerprint(src, origPos, origPos + pendingRemaining) == pendingSig) {
                int off = origPos - scratchSrcStart;
                if (off >= 0 && off + size <= scratch.capacity()) {
                    scratch.limit(off + size);
                    scratch.position(off);
                    return scratch;
                }
            }
            if (scratch == null || scratch.capacity() < size) {
                scratch = ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN);
            }
            scratch.clear();
            ByteBuffer dup = src.duplicate();
            dup.position(origPos);
            dup.limit(origPos + size);
            scratch.put(dup);
            scratch.flip();
            scratch.order(ByteOrder.LITTLE_ENDIAN);
            if (runDsp && p != null) processStereo(scratch, size, enc, p);
            scratch.rewind();
            if (allowCache) {
                scratchSrcStart = origPos; expectedSrcPos = origPos;
                pendingRemaining = size; pendingSig = fingerprint(src, origPos, origPos + size);
            } else {
                clearPending();
            }
            return scratch;
        }

        private void resetReverb() {
            revHpIn = revHpOut = 0f;
            Arrays.fill(revPreBuf, 0f); revPreIdx = 0;
            for (int c = 0; c < 4; c++) {
                Arrays.fill(combL[c], 0f); Arrays.fill(combR[c], 0f);
                combIdxL[c] = combIdxR[c] = 0; combLpL[c] = combLpR[c] = 0f;
            }
            for (int a = 0; a < 2; a++) {
                Arrays.fill(apL[a], 0f); Arrays.fill(apR[a], 0f);
                apIdxL[a] = apIdxR[a] = 0;
            }
        }

        private void resetAll() {
            dcInL = dcOutL = dcInR = dcOutR = 0.0;
            driveDcInL = driveDcOutL = driveDcInR = driveDcOutR = 0f;
            virtBassLp = occL = occR = earlyLp = 0f;
            bassFastEnv = bassSlowEnv = bassEnvPeak = scEnv = 0f;
            curDuckGain = 1f; limiterGain = 1f;
            Arrays.fill(lookL, 0f); Arrays.fill(lookR, 0f);
            dqHead = dqTail = lookWriteIdx = 0; sampleCounter = 0L;
            subsonicHpf.reset(); bassShelf.reset(); kickPunch.reset();
            antiMudCarve.reset(); vocalPresence.reset(); vocalAir.reset();
            lrLp.reset(); lrHp.reset();
            for (int i = 0; i < 10; i++) eq[i].reset();
            Arrays.fill(sideDelay, 0f); sideIdx = 0;
            Arrays.fill(haasL, 0f); Arrays.fill(haasR, 0f); haasIdx = 0;
            Arrays.fill(earlyBuf, 0f); earlyIdx = 0;
            resetReverb();
        }

        private static float stepReverb(float in, float[][] combs, int[] cIdx, float[] cLp,
                                        float[][] aps, int[] aIdx, float fb, float damp) {
            float out = 0f, invDamp = 1f - damp;
            for (int c = 0; c < 4; c++) {
                int idx = cIdx[c];
                float y = combs[c][idx];
                cLp[c] = y * invDamp + cLp[c] * damp;
                combs[c][idx] = in + cLp[c] * fb;
                cIdx[c] = (idx + 1 == combs[c].length) ? 0 : idx + 1;
                out += y;
            }
            for (int a = 0; a < 2; a++) {
                int idx = aIdx[a];
                float b = aps[a][idx];
                float w = out + b * 0.5f;
                aps[a][idx] = w;
                aIdx[a] = (idx + 1 == aps[a].length) ? 0 : idx + 1;
                out = b - w * 0.5f;
            }
            return out;
        }

        void syncFiltersIfNeeded(Profile p) {
            if (!forceResync && p.generation >= 0 && p.generation == lastGeneration) return;
            forceResync = false; lastGeneration = p.generation;

            float maxEq = 0f;
            float[] cEq = new float[10];
            for (int i = 0; i < 10; i++) {
                cEq[i] = safeFloat(p.eqDb[i], -12f, 12f, 0f);
                eq[i].setPeaking(sampleRate, BAND_FREQS[i], 1.6f, cEq[i]);
                if (cEq[i] > maxEq) maxEq = cEq[i];
            }

            float cBass = safeFloat(p.bassDb, 0f, 12f, 0f);
            int cMega = clampInt(p.megaBassPct, 0, 100);
            float blast = clampInt(p.beatBlastPct, 0, 100) / 100f;
            float totalSub = cBass + (cMega / 100f) * 5f + blast * 5.5f;
            float subDb = Math.min(10.5f, totalSub);

            bassBoostActive = (totalSub > 0.5f || cEq[0] > 1f || cEq[1] > 1f || blast > 0.01f);
            if (bassBoostActive) {
                float cut = (deviceCategory == DEVICE_SPEAKER) ? 48f : (deviceCategory == DEVICE_EXTERNAL ? 26f : 22f);
                subsonicHpf.setHighPass(sampleRate, cut, 0.70710678f);
            } else {
                subsonicHpf.disable();
            }

            bassShelf.setLowShelf(sampleRate, 72f, subDb);
            float punchDb = bassBoostActive
                    ? Math.min(4.8f, subDb * 0.25f + (cMega / 100f) * 1.2f + blast * 2.2f) : 0f;
            if (bassBoostActive && cEq[0] > 2f && punchDb < 1.5f) punchDb = Math.min(2.8f, cEq[0] * 0.25f);
            kickPunch.setPeaking(sampleRate, 78f, 1.15f, punchDb);

            antiMudCarve.setPeaking(sampleRate, 310f, 1.35f, subDb > 1.5f ? -Math.min(1.6f, subDb * 0.16f) : 0f);

            float vocalDb = (clampInt(p.vocalClarityPct, 0, 100) / 100f) * 4.5f;
            vocalPresence.setPeaking(sampleRate, 2400f, 1.05f, vocalDb);
            vocalAir.setPeaking(sampleRate, 8000f, 1.2f, vocalDb * 0.60f);

            float subStack = Math.max(0f, Math.max(cEq[0], cEq[1])) * 0.60f + subDb + punchDb * 0.45f;
            float voxStack = Math.max(0f, Math.max(cEq[6], cEq[7])) + vocalDb * 0.75f;
            float airStack = Math.max(0f, Math.max(cEq[8], cEq[9])) + vocalDb * 0.45f;
            float peakBoost = Math.max(maxEq, Math.max(subStack, Math.max(voxStack, airStack)));

            targetHeadroom = peakBoost > 1f
                    ? Math.max(0.52f, (float) Math.pow(10.0, -(peakBoost * 0.36) / 20.0)) : 1f;
            if (!headroomInitialized) { curHeadroom = targetHeadroom; headroomInitialized = true; }
        }

        private static float softLimit(float x, float thresh, float head) {
            if (x > thresh) return thresh + head * (float) Math.tanh((x - thresh) / head);
            if (x < -thresh) return -thresh - head * (float) Math.tanh((-x - thresh) / head);
            return x;
        }

        void processStereo(ByteBuffer buf, int size, int enc, Profile p) {
            syncFiltersIfNeeded(p);
            if (bypassedSinceLastRun) {
                resetAll();
                curHeadroom = targetHeadroom;
                curDriveWet = curRevWet = curAmt8D = curVirtBassMix = 0f;
                curPanoBoost = 1f;
                bypassedSinceLastRun = false;
            }

            final int frameBytes = (enc == AudioFormat.ENCODING_PCM_FLOAT || enc == AudioFormat.ENCODING_PCM_32BIT) ? 8
                    : (enc == AudioFormat.ENCODING_PCM_24BIT_PACKED ? 6 : 4);
            final int chBytes = frameBytes >> 1;
            final int frames = size / frameBytes;
            if (frames <= 0) return;

            final int drivePct = clampInt(p.drivePct, 0, 100);
            final boolean hasDrive = drivePct > 0;
            final float driveGain = 1f + (drivePct / 100f) * 1.8f;
            final float driveNorm = (float) Math.tanh(driveGain);
            final float tgtDrive = hasDrive ? (drivePct / 100f) * 0.28f : 0f;

            final int revPct = clampInt(p.reverbPct, 0, 100);
            final int roomPct = clampInt(p.roomPct, 0, 100);
            final boolean hasRev = revPct > 0;
            final float revFb = 0.64f + (roomPct / 100f) * 0.18f;
            final float tgtRev = hasRev ? (revPct / 100f) * 0.30f : 0f;
            final int revPre = clampInt(Math.round((0.008f + (roomPct / 100f) * 0.018f) * sampleRate), 4, revPreMask - 2);

            final int panoPct = clampInt(p.panoramicWidthPct, 0, 100);
            final boolean hasPano = p.panoramic360 && panoPct > 0;
            final float tgtPano = hasPano ? (1f + (panoPct / 100f) * 0.58f) : 1f;

            final int amt8DPct = clampInt(p.eightDAmountPct, 0, 100);
            final boolean has8D = p.eightDEnabled && amt8DPct > 0;
            final float tgt8D = has8D ? (amt8DPct / 100f) : 0f;
            final double stepRad = (2.0 * Math.PI * (safeFloat(p.eightDTurnsPerMin, 1f, 20f, 6f) / 60.0) / sampleRate)
                    * (p.eightDReverse ? -1.0 : 1.0);
            final float heightF = 1f - (clampInt(p.eightDHeightPct, 0, 100) / 100f) * 0.38f;
            final float earlyMix = (has8D && roomPct > 0) ? ((roomPct / 100f) * 0.16f) : 0f;
            final boolean hasEarly = earlyMix > 0.001f;

            final int cMega = clampInt(p.megaBassPct, 0, 100);
            final float cBass = safeFloat(p.bassDb, 0f, 12f, 0f);
            final float blast = clampInt(p.beatBlastPct, 0, 100) / 100f;
            final boolean hasBlast = blast > 0.01f;

            final float devVirt = (deviceCategory == DEVICE_SPEAKER) ? 1f : (deviceCategory == DEVICE_EXTERNAL ? 0.75f : 0.65f);
            final float tgtVirt = Math.min(0.32f,
                    (cMega / 100f) * 0.22f * devVirt
                            + clamp((cBass - 2f) / 10f, 0f, 1f) * 0.10f * devVirt
                            + ((deviceCategory == DEVICE_SPEAKER && bassBoostActive) ? 0.14f : 0f)
                            + blast * 0.10f * devVirt);

            final float subInt = clamp((cBass + (cMega / 100f) * 5f + blast * 4.5f) / 9f, 0f, 1.4f);
            final float eqBassInt = clamp(Math.max(safeFloat(p.eqDb[0], -12f, 12f, 0f),
                    safeFloat(p.eqDb[1], -12f, 12f, 0f)) / 8f, 0f, 1f);
            final float punchF = bassBoostActive ? Math.min(2.8f, subInt * 1.65f + eqBassInt * 0.75f + blast * 0.85f) : 0f;
            final float maxPunch = 0.58f + blast * 0.14f;
            final float bassThresh = 0.68f + blast * 0.08f;
            final float bassCap = 0.88f + blast * 0.06f;

            final boolean needSplit = hasPano || (has8D && p.eightDBassCenter) || bassBoostActive || tgtVirt > 0.001f || hasDrive;

            if (!needSplit && wasSplit) {
                lrLp.reset(); lrHp.reset();
                bassFastEnv = bassSlowEnv = bassEnvPeak = scEnv = virtBassLp = curVirtBassMix = 0f;
                curDuckGain = 1f;
            }
            wasSplit = needSplit;
            if (!hasDrive && wasDrive) { driveDcInL = driveDcOutL = driveDcInR = driveDcOutR = curDriveWet = 0f; }
            wasDrive = hasDrive;
            if (!hasPano && wasPano) { Arrays.fill(sideDelay, 0f); sideIdx = 0; curPanoBoost = 1f; }
            wasPano = hasPano;
            if (!has8D && was8D) {
                Arrays.fill(haasL, 0f); Arrays.fill(haasR, 0f); haasIdx = 0;
                occL = occR = curAmt8D = 0f; angle = 0.0;
            }
            was8D = has8D;
            if (!hasEarly && wasEarly) { Arrays.fill(earlyBuf, 0f); earlyIdx = 0; earlyLp = 0f; }
            wasEarly = hasEarly;
            if (!hasRev && wasRev) { resetReverb(); curRevWet = 0f; }
            wasRev = hasRev;

            for (int i = 0; i < frames; i++) {
                int pos = i * frameBytes;
                float l = readSample(buf, pos, enc);
                float r = readSample(buf, pos + chBytes, enc);
                if (!Float.isFinite(l)) l = 0f;
                if (!Float.isFinite(r)) r = 0f;

                curHeadroom += (targetHeadroom - curHeadroom) * rampCoeff;
                curDriveWet += (tgtDrive - curDriveWet) * rampCoeff;
                curRevWet += (tgtRev - curRevWet) * rampCoeff;
                curAmt8D += (tgt8D - curAmt8D) * rampCoeff;
                curPanoBoost += (tgtPano - curPanoBoost) * rampCoeff;
                curVirtBassMix += (tgtVirt - curVirtBassMix) * rampCoeff;

                // 1. 18Hz DC Blocker + Headroom Scaling
                double nDcL = l - dcInL + dcCoeff * dcOutL; dcInL = l; dcOutL = nDcL;
                double nDcR = r - dcInR + dcCoeff * dcOutR; dcInR = r; dcOutR = nDcR;
                l = (float) nDcL * curHeadroom;
                r = (float) nDcR * curHeadroom;

                // 2. Device-Aware Subsonic + 10-Band EQ + Bass Shelf + 78Hz Kick Punch + Mud Carve + Vocal Clarity
                if (!subsonicHpf.bypass) { l = subsonicHpf.pL(l); r = subsonicHpf.pR(r); }
                for (int b = 0; b < 10; b++) {
                    if (!eq[b].bypass) { l = eq[b].pL(l); r = eq[b].pR(r); }
                }
                if (!bassShelf.bypass) { l = bassShelf.pL(l); r = bassShelf.pR(r); }
                if (!kickPunch.bypass) { l = kickPunch.pL(l); r = kickPunch.pR(r); }
                if (!antiMudCarve.bypass) { l = antiMudCarve.pL(l); r = antiMudCarve.pR(r); }
                if (!vocalPresence.bypass) { l = vocalPresence.pL(l); r = vocalPresence.pR(r); }
                if (!vocalAir.bypass) { l = vocalAir.pL(l); r = vocalAir.pR(r); }

                // 3. Single Phase-Coherent LR2 115Hz Crossover (Drive, Virtual Bass, Punch, Beat Blast Sidechain)
                float bassL = 0f, bassR = 0f, bassMono = 0f, hiL = l, hiR = r;
                if (needSplit) {
                    bassL = lrLp.pL(l); bassR = lrLp.pR(r);
                    hiL = lrHp.pL(l);   hiR = lrHp.pR(r);

                    if (hasDrive) {
                        float satL = ((float) Math.tanh(hiL * driveGain + 0.14f) - TANH_014) / driveNorm;
                        float satR = ((float) Math.tanh(hiR * driveGain + 0.14f) - TANH_014) / driveNorm;
                        float tL = satL - driveDcInL + driveDcCoeff * driveDcOutL; driveDcInL = satL; driveDcOutL = tL;
                        float tR = satR - driveDcInR + driveDcCoeff * driveDcOutR; driveDcInR = satR; driveDcOutR = tR;
                        hiL = hiL * (1f - curDriveWet) + tL * curDriveWet;
                        hiR = hiR * (1f - curDriveWet) + tR * curDriveWet;
                    }

                    if (curVirtBassMix > 0.001f) {
                        float sat = (float) Math.tanh(0.5f * (bassL + bassR) * 2.4f + 0.15f) - TANH_015;
                        virtBassLp += lpCoeff95 * (sat - virtBassLp);
                        float h = (sat - virtBassLp) * curVirtBassMix;
                        hiL += h; hiR += h;
                    } else {
                        virtBassLp = 0f;
                    }

                    if (bassBoostActive) {
                        float rawB = Math.max(Math.abs(bassL), Math.abs(bassR));
                        bassFastEnv = rawB > bassFastEnv ? bassFastEnv * bFastA + rawB * (1f - bFastA) : bassFastEnv * bFastR;
                        bassSlowEnv = rawB > bassSlowEnv ? bassSlowEnv * bSlowA + rawB * (1f - bSlowA) : bassSlowEnv * bSlowR;
                        float delta = Math.max(0f, bassFastEnv - bassSlowEnv);
                        float pGain = 1f + Math.min(maxPunch, delta * punchF);
                        bassL *= pGain; bassR *= pGain;

                        if (hasBlast) {
                            scEnv = rawB > scEnv ? scEnv * scA + rawB * (1f - scA) : scEnv * scR;
                            float kSig = Math.max(0f, scEnv - 0.22f) * 0.75f + delta * 1.45f;
                            float tgtDuck = clamp(1f - kSig * 0.65f * blast, 0.46f, 1f);
                            curDuckGain += (tgtDuck - curDuckGain) * (tgtDuck < curDuckGain ? duckA : duckR);
                            hiL *= curDuckGain; hiR *= curDuckGain;
                        } else if (curDuckGain < 0.999f) {
                            scEnv = 0f;
                            curDuckGain += (1f - curDuckGain) * duckR;
                            hiL *= curDuckGain; hiR *= curDuckGain;
                        } else {
                            scEnv = 0f;
                        }

                        float pkB = Math.max(Math.abs(bassL), Math.abs(bassR));
                        bassEnvPeak = pkB > bassEnvPeak ? bassEnvPeak * bAtk + pkB * (1f - bAtk) : bassEnvPeak * bRel;
                        if (bassEnvPeak > bassThresh) {
                            float bg = Math.min(bassCap, bassThresh + (bassEnvPeak - bassThresh) * 0.45f) / bassEnvPeak;
                            bassL *= bg; bassR *= bg;
                        }
                    } else {
                        bassFastEnv = bassSlowEnv = bassEnvPeak = scEnv = 0f;
                        curDuckGain = 1f;
                    }
                    bassMono = 0.5f * (bassL + bassR);
                }

                // 4. Vivo 360° Panoramic Surround
                if (hasPano) {
                    float mid = 0.5f * (hiL + hiR), side = 0.5f * (hiL - hiR);
                    sideDelay[sideIdx] = side;
                    float delSide = sideDelay[(sideIdx - panoDelay) & ringMask];
                    sideIdx = (sideIdx + 1) & ringMask;
                    float wide = side * curPanoBoost + delSide * 0.14f;
                    hiL = mid + wide; hiR = mid - wide;
                    l = bassMono + hiL; r = bassMono + hiR;
                } else if (needSplit) {
                    l = bassL + hiL; r = bassR + hiR;
                }

                // 5. True 8D Spatial Engine
                if (has8D) {
                    angle += stepRad;
                    if (angle >= Math.PI * 2.0) angle -= Math.PI * 2.0;
                    else if (angle < 0.0) angle += Math.PI * 2.0;

                    haasL[haasIdx] = p.eightDBassCenter ? hiL : l;
                    haasR[haasIdx] = p.eightDBassCenter ? hiR : r;
                    float pan = (float) Math.sin(angle) * curAmt8D;
                    float fL = pan > 0f ? pan * maxHaas : 0f, fR = pan < 0f ? -pan * maxHaas : 0f;
                    int dL = (int) fL, dR = (int) fR;
                    float sL0 = haasL[(haasIdx - dL) & ringMask], sR0 = haasR[(haasIdx - dR) & ringMask];
                    float delL = sL0 + (haasL[(haasIdx - dL - 1) & ringMask] - sL0) * (fL - dL);
                    float delR = sR0 + (haasR[(haasIdx - dR - 1) & ringMask] - sR0) * (fR - dR);
                    haasIdx = (haasIdx + 1) & ringMask;

                    float absPan = Math.abs(pan), lift = 1f + absPan * 0.12f;
                    float gL = pan > 0f ? Math.max(0.20f, 1f - pan * 0.76f) : lift;
                    float gR = pan < 0f ? Math.max(0.20f, 1f + pan * 0.76f) : lift;
                    float cross = absPan * (p.eightDMode == 0 ? 0.34f : 0.16f) * curAmt8D;
                    float oL = delL * gL * (1f - cross * 0.45f) + delR * gL * cross;
                    float oR = delR * gR * (1f - cross * 0.45f) + delL * gR * cross;

                    if (p.eightDMode == 0) {
                        float front = 0.5f + 0.5f * (float) Math.cos(angle);
                        float alpha = clamp((occBackCoeff + (occFrontCoeff - occBackCoeff) * front) * heightF, 0.02f, 1f);
                        occL += alpha * (oL - occL); occR += alpha * (oR - occR);
                        float sm = curAmt8D * 0.45f;
                        oL += (occL - oL) * sm; oR += (occR - oR) * sm;
                    }
                    if (hasEarly) {
                        earlyLp += earlyLpCoeff * (0.5f * (oL + oR) - earlyLp);
                        earlyBuf[earlyIdx] = earlyLp;
                        float mixE = earlyMix * curAmt8D;
                        oL += (earlyBuf[(earlyIdx - tap1) & earlyMask] * 0.55f
                                + earlyBuf[(earlyIdx - tap3) & earlyMask] * 0.35f) * mixE;
                        oR += (earlyBuf[(earlyIdx - tap2) & earlyMask] * 0.55f
                                + earlyBuf[(earlyIdx - tap4) & earlyMask] * 0.35f) * mixE;
                        earlyIdx = (earlyIdx + 1) & earlyMask;
                    }
                    l = (p.eightDBassCenter ? bassMono : 0f) + oL;
                    r = (p.eightDBassCenter ? bassMono : 0f) + oR;
                }

                // 6. Pro Reverb
                if (hasRev) {
                    float raw = (l + r) * 0.25f;
                    float hp = raw - revHpIn + revHpCoeff * revHpOut; revHpIn = raw; revHpOut = hp;
                    revPreBuf[revPreIdx] = hp;
                    float inM = revPreBuf[(revPreIdx - revPre) & revPreMask];
                    revPreIdx = (revPreIdx + 1) & revPreMask;
                    float rL = stepReverb(inM, combL, combIdxL, combLpL, apL, apIdxL, revFb, combDamp);
                    float rR = stepReverb(inM, combR, combIdxR, combLpR, apR, apIdxR, revFb, combDamp);
                    float dryW = 1f - curRevWet * 0.22f;
                    l = l * dryW + rL * curRevWet;
                    r = r * dryW + rR * curRevWet;
                }

                // 7. 1.8ms True-Peak Lookahead Mastering Limiter + Soft-Knee Safety Net
                if (!Float.isFinite(l) || !Float.isFinite(r)) {
                    resetAll();
                    l = r = 0f;
                } else {
                    sampleCounter++;
                    float pk = Math.max(Math.abs(l), Math.abs(r));
                    while (dqHead != dqTail && dqIdx[dqHead] < sampleCounter - lookSamples) dqHead = (dqHead + 1) & lookMask;
                    while (dqHead != dqTail && dqVal[(dqTail - 1) & lookMask] <= pk) dqTail = (dqTail - 1) & lookMask;
                    dqIdx[dqTail] = sampleCounter; dqVal[dqTail] = pk; dqTail = (dqTail + 1) & lookMask;

                    float wp = dqVal[dqHead];
                    float tgtG = wp > 0.91f ? (0.91f / wp) : 1f;
                    limiterGain = tgtG + (limiterGain - tgtG) * (tgtG < limiterGain ? lookAtk : lookRel);

                    int slot = (lookWriteIdx - lookSamples) & lookMask;
                    float outL = lookL[slot] * limiterGain, outR = lookR[slot] * limiterGain;
                    lookL[lookWriteIdx] = l; lookR[lookWriteIdx] = r;
                    lookWriteIdx = (lookWriteIdx + 1) & lookMask;

                    l = clamp(softLimit(outL, 0.92f, 0.06f), -0.98f, 0.98f);
                    r = clamp(softLimit(outR, 0.92f, 0.06f), -0.98f, 0.98f);
                }

                writeSample(buf, pos, enc, l);
                writeSample(buf, pos + chBytes, enc, r);
            }
            if (has8D) liveEightDAngleRad = angle;
        }
    }
}
