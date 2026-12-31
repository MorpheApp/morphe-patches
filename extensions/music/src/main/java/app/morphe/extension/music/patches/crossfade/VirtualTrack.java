/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRouting;
import android.media.AudioTimestamp;
import android.media.AudioTrack;
import android.media.PlaybackParams;
import android.os.Handler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;

import app.morphe.extension.music.crossfade.output.OutputMixer;
import app.morphe.extension.music.patches.SoundFxEngine;

/** the track media3 plays to, a stream of the SingleOutput */
final class VirtualTrack extends AudioTrack {
    private static final int CHUNK = 2048;
    // played faster the track holds up to this much more song in the same time
    private static final int MOST_ROOM = 3;

    private final SingleOutput.Output output;
    private volatile OutputMixer.Stream stream;
    private final int rate, channels, sampleBytes, capacity;
    private final long origin;
    // set by a skip, the next pause flush or release carries the stream on
    private volatile Carrier carrier;
    private final AudioTimestamp scratch = new AudioTimestamp();
    private float[] pcm = new float[0];
    private volatile boolean played;
    private volatile boolean released;
    final boolean voice;
    boolean held;
    private volatile Holder holder;
    // holds the song at its own speed as SongFeed brings it, not what the player writes
    private volatile boolean ownSpeed;
    private volatile long playerWritten;
    private final SpeedMarks marks = new SpeedMarks();
    private SongFeed feed;
    // user's sound studio effects for that, the player's are on what it writes
    private SoundFxEngine.Voice effects;
    private SoundFxEngine.Voice carriedEffects;
    private PlaybackParams params = new PlaybackParams().allowDefaults().setSpeed(1f).setPitch(1f);

    VirtualTrack(AudioTrack like, SingleOutput.Output output) {
        super(SingleOutput.attributes(like), like.getFormat(),
                AudioTrack.getMinBufferSize(like.getSampleRate(), like.getChannelConfiguration(), like.getAudioFormat()),
                AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
        if (getState() != STATE_INITIALIZED) {
            super.release();
            throw new IllegalStateException("stand-in track not initialized");
        }
        this.output = output;
        rate = like.getSampleRate();
        channels = like.getChannelCount();
        sampleBytes = like.getAudioFormat() == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2;
        capacity = like.getBufferSizeInFrames();
        origin = 0;
        voice = false;
        stream = output.mixer.open(rate, channels, capacity * MOST_ROOM);
    }

    private VirtualTrack(SingleOutput.Output output, OutputMixer.Stream stream, int rate, int channels, int capacity,
                         long origin, boolean played) {
        super(output.attributes, floatFormat(rate, channels),
                AudioTrack.getMinBufferSize(rate, channelMask(channels), AudioFormat.ENCODING_PCM_FLOAT),
                AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE);
        if (getState() != STATE_INITIALIZED) {
            super.release();
            throw new IllegalStateException("stand-in track not initialized");
        }
        this.output = output;
        this.rate = rate;
        this.channels = channels;
        this.capacity = capacity;
        this.origin = origin;
        this.played = played;
        voice = true;
        sampleBytes = 4;
        this.stream = stream;
    }

    private static int channelMask(int channels) {
        return channels == 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
    }

    private static AudioFormat floatFormat(int rate, int channels) {
        return new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setSampleRate(rate)
                .setChannelMask(channelMask(channels))
                .build();
    }

    VirtualTrack voice(int rate, int channels, int capacity) {
        capacity = Math.max(capacity, output.voiceCapacity(rate));
        OutputMixer.Stream s = output.mixer.open(rate, channels, capacity);
        try {
            if (output.closed || output.dead) throw new IllegalStateException("the output closed");
            VirtualTrack v = new VirtualTrack(output, s, rate, channels, capacity, 0, false);
            output.attach(v);
            if (output.closed) {
                v.release();
                throw new IllegalStateException("the output closed");
            }
            return v;
        } catch (RuntimeException e) {
            s.release();
            throw e;
        }
    }

    interface Holder {
        void held();

        void resumed(long heldNanos);
    }

    void holder(Holder holder) {
        this.holder = holder;
    }

    Holder holder() {
        return holder;
    }

    OutputMixer.Stream stream() {
        return stream;
    }

    boolean gone() {
        return released;
    }

    /** skip bridge that goes on with a stream where the player left it */
    interface Carrier {
        boolean accept(long written);

        void carried(VirtualTrack voice, long ahead);
    }

    boolean carryOn(Carrier carrier) {
        if (stream == null || released || !played) return false;
        this.carrier = carrier;
        return true;
    }

    void disarm(Carrier carrier) {
        if (this.carrier == carrier) this.carrier = null;
    }

    private boolean carry() {
        Carrier c = carrier;
        if (c == null) return false;
        carrier = null;
        OutputMixer.Stream old = stream;
        long written = old.written();
        if (!c.accept(written)) return false;
        VirtualTrack voice;
        long origin = old.takenAt(output.playing());
        try {
            voice = new VirtualTrack(output, old, rate, channels, capacity, origin, true);
        } catch (Throwable e) {
            CrossfadeLog.error("SingleOutput: no voice to carry the stream on", e);
            c.carried(null, 0);
            return false;
        }
        OutputMixer.Stream fresh = output.mixer.open(rate, channels, capacity * MOST_ROOM);
        fresh.setGain(old.gain());
        stream = fresh;
        played = false;
        carriedEffects = effects;
        startOver();
        output.attach(voice);
        c.carried(voice, written - origin);
        return true;
    }

    /** @return Frames it got since start or flush, -1 if there is no stream */
    long framesWritten() {
        OutputMixer.Stream s = stream;
        SongFeed f = feed;
        return s == null ? -1 : s.written() + (ownSpeed && f != null ? f.frames() : 0);
    }

    /** in the song's own frames, whatever speed the user plays at */
    long songHead() {
        if (stream == null) return 0;
        return played || stream.state() == OutputMixer.STOPPED ? Math.max(0, stream.takenAt(output.playing()) - origin) : 0;
    }

    boolean songTimestamp(AudioTimestamp timestamp) {
        return stream != null && songAt(timestamp);
    }

    double songSpeed() {
        return output == null ? 1 : output.stage.speed();
    }

    float[] speedAt(long mixFrame) {
        if (ownSpeed) return marks.at(stream.takenAt(mixFrame));
        return stream.written() > 0 ? new float[]{1f, 1f} : null;
    }

    boolean playsOwnSpeed() {
        return ownSpeed;
    }

    private void startOver() {
        ownSpeed = false;
        playerWritten = 0;
        marks.clear();
        effects = null;
        // feed is the deck's, can run once the next track already takes from it
        feed = null;
    }

    SoundFxEngine.Voice takeEffects() {
        SoundFxEngine.Voice taken = carriedEffects;
        carriedEffects = null;
        return taken != null ? taken : SoundFxEngine.takeOver(this, rate);
    }

    int sampleRate() {
        return rate;
    }

    int channels() {
        return channels;
    }

    float gain() {
        return stream.gain();
    }

    boolean drained() {
        return stream.drained();
    }

    boolean pausedAfterPlay() {
        return played && stream.state() == OutputMixer.PAUSED;
    }

    boolean drainingAt(long at) {
        return stream.state() == OutputMixer.STOPPED && !stream.waits() && stream.takenAt(at) < stream.written();
    }

    private void trace(String call) {
        if (voice) return;
        int state = stream.state();
        CrossfadeLog.info(() -> "SingleOutput: player track " + Integer.toHexString(System.identityHashCode(this))
                + " " + call + ", its stream " + (state == OutputMixer.PLAYING ? "playing"
                : state == OutputMixer.PAUSED ? "paused" : "stopped"));
    }

    // base constructor may call in before the fields are set, then it answers itself

    @Override
    public void play() throws IllegalStateException {
        if (stream == null) {
            super.play();
            return;
        }
        if (released) throw new IllegalStateException("released");
        played = true;
        trace("play");
        output.played(this);
    }

    @Override
    public void pause() throws IllegalStateException {
        if (stream == null) {
            super.pause();
            return;
        }
        trace("pause");
        // carried on as a voice, the player's new one is paused
        if (carry()) output.wake();
        else output.paused(this);
    }

    @Override
    public void stop() throws IllegalStateException {
        if (stream == null) {
            super.stop();
            return;
        }
        trace("stop");
        output.stopped(this);
    }

    @Override
    public void flush() {
        if (stream == null) {
            super.flush();
            return;
        }
        trace("flush");
        if (stream.state() == OutputMixer.PLAYING) return;
        if (carry()) {
            output.wake();
            return;
        }
        stream.flush();
        played = false;
        startOver();
        output.flushed();
    }

    @Override
    public void release() {
        if (stream != null && !released) {
            trace("release");
            carry();
            released = true;
            stream.release();
            output.detach(this);
        }
        super.release();
    }

    @Override
    public int getPlayState() {
        if (stream == null) return super.getPlayState();
        return stream.state();
    }

    @Override
    public int getPlaybackHeadPosition() {
        if (stream == null) return super.getPlaybackHeadPosition();
        return (int) playerFrame(songHead());
    }

    @Override
    public boolean getTimestamp(AudioTimestamp timestamp) {
        if (stream == null) return super.getTimestamp(timestamp);
        if (!songAt(timestamp)) return false;
        timestamp.framePosition = playerFrame(timestamp.framePosition);
        return true;
    }

    private long playerFrame(long songFrame) {
        return ownSpeed ? marks.playerFrame(songFrame, stream.written(), playerWritten) : songFrame;
    }

    private boolean songAt(AudioTimestamp timestamp) {
        if (!played) return false;
        synchronized (scratch) {
            if (!output.timestamp(scratch)) return false;
            long at = stream.takenAt(scratch.framePosition) - origin;
            if (at < 0) return false;
            timestamp.framePosition = at;
            timestamp.nanoTime = scratch.nanoTime;
            return true;
        }
    }

    long heardAtNanos(long frame) {
        OutputMixer.Stream s = stream;
        if (s == null || !played) return 0;
        synchronized (scratch) {
            if (!output.timestamp(scratch)) return 0;
            long at = s.outputFrameOf(origin + frame);
            if (at < 0) return 0;
            return scratch.nanoTime + Math.round((at - scratch.framePosition) * 1e9 / (output.mixer.rate() * songSpeed()));
        }
    }

    // hidden latency media3 reads by reflection, output's plus the most the stream holds
    @SuppressWarnings("unused")
    public int getLatency() {
        if (stream == null) return 0;
        return output.latencyMs() + (int) (capacity * 1000L / rate);
    }

    @Override
    public int getUnderrunCount() {
        if (stream == null) return super.getUnderrunCount();
        return stream.underruns();
    }

    @Override
    public int getBufferSizeInFrames() {
        if (stream == null) return super.getBufferSizeInFrames();
        return capacity;
    }

    @Override
    public int getBufferCapacityInFrames() {
        if (stream == null) return super.getBufferCapacityInFrames();
        return capacity;
    }

    @Override
    public int setVolume(float gain) {
        if (stream == null) return super.setVolume(gain);
        stream.setGain(Math.min(Math.max(gain, 0f), 1f));
        return SUCCESS;
    }

    @SuppressWarnings("deprecation")
    @Override
    public int setStereoVolume(float leftGain, float rightGain) {
        if (stream == null) return super.setStereoVolume(leftGain, rightGain);
        return setVolume(Math.max(leftGain, rightGain));
    }

    @Override
    public int getAudioSessionId() {
        if (stream == null) return super.getAudioSessionId();
        return output.session;
    }

    @Override
    public int getPerformanceMode() {
        if (stream == null) return super.getPerformanceMode();
        return output.performanceMode();
    }

    @Override
    public boolean setPreferredDevice(AudioDeviceInfo deviceInfo) {
        if (stream == null) return super.setPreferredDevice(deviceInfo);
        try {
            return output.track.setPreferredDevice(deviceInfo);
        } catch (Exception e) {
            CrossfadeLog.warn("preferred device not set", e);
            return false;
        }
    }

    @Override
    public AudioDeviceInfo getPreferredDevice() {
        if (stream == null) return super.getPreferredDevice();
        try {
            return output.track.getPreferredDevice();
        } catch (Exception e) {
            CrossfadeLog.warn("preferred device not read", e);
            return null;
        }
    }

    @Override
    public AudioDeviceInfo getRoutedDevice() {
        if (stream == null) return super.getRoutedDevice();
        try {
            return output.track.getRoutedDevice();
        } catch (Exception e) {
            CrossfadeLog.warn("routed device not read", e);
            return null;
        }
    }

    @Override
    public void addOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener listener, Handler handler) {
        if (stream == null) {
            super.addOnRoutingChangedListener(listener, handler);
            return;
        }
        try {
            output.track.addOnRoutingChangedListener(listener, handler);
        } catch (Exception e) {
            CrossfadeLog.warn("routing listener not added", e);
        }
    }

    @Override
    public void removeOnRoutingChangedListener(AudioRouting.OnRoutingChangedListener listener) {
        if (stream == null) {
            super.removeOnRoutingChangedListener(listener);
            return;
        }
        try {
            output.track.removeOnRoutingChangedListener(listener);
        } catch (Exception e) {
            CrossfadeLog.warn("routing listener not removed", e);
        }
    }

    // mixer plays at the speed frames come in, a stretching track stays the app's own
    @Override
    public void setPlaybackParams(PlaybackParams params) {
        if (stream == null) {
            super.setPlaybackParams(params);
            return;
        }
        float speed, pitch;
        try {
            speed = params.getSpeed();
            pitch = params.getPitch();
        } catch (IllegalStateException unset) {
            speed = pitch = 1f;
        }
        if (Math.abs(speed - 1f) > 1e-4f || Math.abs(pitch - 1f) > 1e-4f) {
            SingleOutput.fail("speed " + speed + " pitch " + pitch, new UnsupportedOperationException());
            throw new IllegalArgumentException("the single output plays at speed 1");
        }
        this.params = params;
    }

    @Override
    public PlaybackParams getPlaybackParams() {
        if (stream == null) return super.getPlaybackParams();
        return new PlaybackParams().allowDefaults().setSpeed(1f).setPitch(1f).setAudioFallbackMode(params.getAudioFallbackMode());
    }

    @Override
    public int write(ByteBuffer audioData, int sizeInBytes, int writeMode) {
        if (stream == null) return super.write(audioData, sizeInBytes, writeMode);
        if (audioData == null || sizeInBytes < 0 || sizeInBytes > audioData.remaining()) return ERROR_BAD_VALUE;
        ByteBuffer src = audioData.duplicate().order(ByteOrder.nativeOrder());
        int frameBytes = sampleBytes * channels;
        int start = src.position();
        int done = write(sizeInBytes / frameBytes, writeMode == WRITE_BLOCKING, (at, samples) -> {
            int p = start + at * channels * sampleBytes;
            if (sampleBytes == 4) {
                for (int i = 0; i < samples; i++) pcm[i] = src.getFloat(p + 4 * i);
            } else {
                for (int i = 0; i < samples; i++) pcm[i] = src.getShort(p + 2 * i) / 32768f;
            }
        });
        if (done < 0) return done;
        audioData.position(start + done * frameBytes);
        return done * frameBytes;
    }

    @Override
    public int write(ByteBuffer audioData, int sizeInBytes, int writeMode, long timestamp) {
        if (stream == null) return super.write(audioData, sizeInBytes, writeMode, timestamp);
        return write(audioData, sizeInBytes, writeMode);
    }

    @Override
    public int write(byte[] audioData, int offsetInBytes, int sizeInBytes) {
        return write(audioData, offsetInBytes, sizeInBytes, WRITE_BLOCKING);
    }

    @Override
    public int write(byte[] audioData, int offsetInBytes, int sizeInBytes, int writeMode) {
        if (stream == null) return super.write(audioData, offsetInBytes, sizeInBytes, writeMode);
        return write(ByteBuffer.wrap(audioData, offsetInBytes, sizeInBytes), sizeInBytes, writeMode);
    }

    @Override
    public int write(short[] audioData, int offsetInShorts, int sizeInShorts) {
        return write(audioData, offsetInShorts, sizeInShorts, WRITE_BLOCKING);
    }

    @Override
    public int write(short[] audioData, int offsetInShorts, int sizeInShorts, int writeMode) {
        if (stream == null) return super.write(audioData, offsetInShorts, sizeInShorts, writeMode);
        if (sampleBytes != 2) return ERROR_INVALID_OPERATION;
        int done = write(sizeInShorts / channels, writeMode == WRITE_BLOCKING, (at, samples) -> {
            int p = offsetInShorts + at * channels;
            for (int i = 0; i < samples; i++) pcm[i] = audioData[p + i] / 32768f;
        });
        return done < 0 ? done : done * channels;
    }

    @Override
    public int write(float[] audioData, int offsetInFloats, int sizeInFloats, int writeMode) {
        if (stream == null) return super.write(audioData, offsetInFloats, sizeInFloats, writeMode);
        if (sampleBytes != 4) return ERROR_INVALID_OPERATION;
        int done = write(sizeInFloats / channels, writeMode == WRITE_BLOCKING, (at, samples) ->
                System.arraycopy(audioData, offsetInFloats + at * channels, pcm, 0, samples));
        return done < 0 ? done : done * channels;
    }

    private interface Source {
        void read(int at, int samples);
    }

    private int write(int frames, boolean blocking, Source source) {
        if (output.dead) return ERROR_DEAD_OBJECT;
        if (released) return ERROR_INVALID_OPERATION;
        int done = 0;
        if (!voice) {
            SongFeed f = AudioTap.songFeed();
            if (f != null) feed = f;
            if (!ownSpeed && f != null && f.peek() != null) {
                effects = SoundFxEngine.takeOver(this, rate);
                if (effects == null) effects = SoundFxEngine.voice(rate, channels);
                marks.add(0, 0, 1f, 1f);
                ownSpeed = true;
            }
            if (ownSpeed) return writeSong(frames, blocking);
        }
        synchronized (stream) {
            while (done < frames) {
                int room = Math.max(0, capacity - stream.queued());
                int n = Math.min(CHUNK, frames - done);
                if (pcm.length < n * channels) pcm = new float[n * channels];
                source.read(done, n * channels);
                int w = stream.write(pcm, 0, Math.min(n, room));
                done += w;
                if (w < n) {
                    if (!blocking || released) break;
                    if (output.dead) return ERROR_DEAD_OBJECT;
                    try {
                        Thread.sleep(2);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        playerWritten += done;
        return done;
    }

    private int writeSong(int frames, boolean blocking) {
        synchronized (stream) {
            SongFeed.Chunk c;
            while (feed != null && (c = feed.peek()) != null) {
                if (!c.processed) {
                    c.processed = true;
                    marks.add(stream.written(), playerWritten, c.speed, c.pitch);
                    if (effects != null) effects.process(c.pcm, c.frames);
                }
                int most = (int) (capacity * Math.max(0.25f, Math.min(MOST_ROOM, c.speed)));
                int n = Math.max(0, Math.min(c.frames - c.taken, most - stream.queued()));
                if (n > 0) c.taken += stream.write(c.pcm, c.taken, n);
                if (c.taken >= c.frames) {
                    feed.remove();
                    continue;
                }
                if (!blocking || released) return 0;
                if (output.dead) return ERROR_DEAD_OBJECT;
                try {
                    Thread.sleep(2);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return 0;
                }
            }
            playerWritten += frames;
        }
        return frames;
    }

    @Override
    public String toString() {
        return String.format(Locale.US, "VirtualTrack[%d Hz x%d, %d frames]", rate, channels, capacity);
    }
}
