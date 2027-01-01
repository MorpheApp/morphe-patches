/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patches/pull/7392
 *
 * See the included NOTICE file for GPLv3 Section 7 terms that apply to this code.
 */

package app.morphe.extension.music.patches.crossfade;

import static app.morphe.extension.shared.StringRef.str;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.PixelCopy;
import android.view.SurfaceView;
import android.view.View;
import android.widget.ImageView;

import androidx.annotation.Nullable;

import app.morphe.extension.music.crossfade.plan.TransitionPlan;
import app.morphe.extension.music.settings.Settings;
import app.morphe.extension.music.shared.VideoInformation;
import app.morphe.extension.shared.ResourceUtils;
import app.morphe.extension.shared.Utils;
import app.morphe.extension.shared.ui.ViewTree;

import com.google.protobuf.MessageLite;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * keeps the outgoing song on screen till the handoff of a single player transition
 * the player already moved to the incoming at transition start while the outgoing tail still plays over the incoming's silent start
 */
public final class PlayerOverlay {

    public interface Pager {
        void patch_overlayIndex(int from, int to);
    }

    /** loads a song's artwork and decides if it or the video shows */
    public interface ArtworkLoader {
        void patch_overlayDecide();

        void patch_overlayTake(Object song);
    }

    public interface Switch {
        // without premium its tap shows a paywall
        boolean patch_overlayCanSwitch();
    }

    /** lays the player out, square card for a song, full width for a video */
    public interface Layout {
        void patch_overlayMode(Object mode);
    }

    /** decides the app mode as the queue comes to a song, the one it needs or the one before stays */
    public interface ModeKeeper {
        void patch_overlayRemember(Object mode);
    }

    public interface SwitchGate {
        boolean patch_overlayGate();
    }

    public interface Artwork {
        void patch_overlayArtwork(boolean shown);
    }

    /** part of the player page, title and artist, action bar, panels, tabs, artwork */
    public interface Drawn {
        void patch_overlayDraw(Object a, Object b);
    }

    /** action bar's other draw, from a watch next response */
    public interface DrawnFrom {
        void patch_overlayDrawFrom(Object videoId, Object watchNext);
    }

    /** playback notification, the system media player reads the session with it */
    public interface Notifier {
        void patch_overlayNotify(boolean foreground);
    }

    public interface Page {
        void patch_overlayTheme(Object theme, long fadeMs);
    }

    public interface TimeBar {
        void patch_overlayTimes(long position, long start, long duration, long buffered);
    }

    /** one transition's hold */
    static final class Hold {
        final Object bridge;
        final String outId;
        volatile String inId;
        volatile String wasInId;
        final long clipAtMs, outLengthMs;
        volatile long handoffMs;
        volatile boolean started, released;
        volatile boolean heard;
        volatile boolean returning;
        volatile long returnToMs;
        volatile boolean joining;
        boolean cameBack;
        int shownIndex = -1;
        boolean video;
        Object mode;
        boolean switched;
        long startedUptimeMs;
        private volatile long clockAtMs, clockElapsedMs;
        private volatile double clockRate = 1.0, rateBefore;
        volatile boolean frozen;
        boolean timed;
        private boolean endLogged;

        Hold(Object bridge, String outId, String inId, long clipAtMs, long outLengthMs, long handoffMs) {
            this.bridge = bridge;
            this.outId = outId;
            this.inId = inId;
            this.clipAtMs = clipAtMs;
            this.outLengthMs = outLengthMs;
            this.handoffMs = handoffMs;
        }

        boolean incoming(long positionMs) {
            return returning || positionMs >= 0 && positionMs <= handoffMs + INCOMING_SLACK_MS;
        }

        boolean playerEnded(long positionMs) {
            return heard && !released && !returning && positionMs >= clipAtMs - ENDED_SLACK_MS;
        }

        long outgoing() {
            return returning && !joining ? returnToMs : outgoingAt(SystemClock.elapsedRealtime());
        }

        long outgoingAt(long elapsedMs) {
            long since = frozen ? 0 : elapsedMs - clockElapsedMs;
            return Math.min(outLengthMs, clockAtMs + Math.round(since * (since < 0 ? rateBefore : clockRate)));
        }

        void freeze(boolean on, long elapsedMs) {
            if (on == frozen) return;
            if (clockElapsedMs != 0) {
                if (on) clockAtMs = outgoingAt(elapsedMs);
                clockElapsedMs = elapsedMs;
            }
            frozen = on;
        }

        void faster(double by, long elapsedMs) {
            if (clockElapsedMs != 0) clock(outgoingAt(elapsedMs), elapsedMs, clockRate * by);
        }

        void clock(long atMs, long elapsedMs, double rate) {
            rateBefore = clockElapsedMs == 0 ? rate : clockRate;
            clockAtMs = atMs;
            clockElapsedMs = elapsedMs;
            clockRate = rate;
        }
    }

    private static final long INCOMING_SLACK_MS = 3_000;
    private static final long ENDED_SLACK_MS = 300;
    // outgoing has to end this far past the handoff so both clocks can be told apart
    private static final long MIN_CLIP_PAST_HANDOFF_MS = 10_000;
    private static final long THEME_FADE_MS = 450;
    private static final long RETURN_LIMIT_MS = 3_000;
    private static final long NATURAL_LIMIT_MS = 60_000;

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static final Object lock = new Object();
    private static final ThreadLocal<Boolean> replaying = new ThreadLocal<>();

    private static volatile Hold hold;

    private static final Map<Pager, int[]> pendingIndex = new WeakHashMap<>();
    private static final Map<Object, Runnable> pendingRefresh = new WeakHashMap<>();
    private static final Map<Object, Runnable> pendingDraws = new WeakHashMap<>();
    private static final Map<Object, Runnable> pendingTheme = new WeakHashMap<>();
    private static final Map<TimeBar, long[]> lastTimes = new WeakHashMap<>();
    private static final Map<Notifier, Boolean> pendingNotify = new WeakHashMap<>();
    private static long movedToItem;
    private static WeakReference<Artwork> picture = new WeakReference<>(null);
    private static Bitmap artwork, lastFrame;
    private static WeakReference<ArtworkLoader> artworkLoader = new WeakReference<>(null);
    private static Object loadedSong, heldSong;
    private static WeakReference<Layout> layout = new WeakReference<>(null);
    private static Object layoutMode, heldMode;
    private static Object backSong, backMode;
    private static WeakReference<Switch> modeSwitch = new WeakReference<>(null);
    private static boolean switchVideo;
    private static Object switchState;
    private static Boolean drawsVideo;
    private static MediaSession session;
    private static MediaMetadata shownMetadata;
    private static MediaMetadata pendingMetadata;
    private static PlaybackState pendingState;

    private static final Runnable release = () -> release("handoff");
    private static volatile long releaseAtMs;
    private static long releaseLeftMs = -1;

    private PlayerOverlay() {
    }

    static long handoffMs(TailRender tail) {
        return Math.round((tail.plan.inStart + GaplessTransition.handoff(tail.plan) * tail.stretch) * 1000);
    }

    static boolean tellsApart(TransitionPlan plan, double clipAt) {
        return clipAt * 1000 >= (plan.inStart + GaplessTransition.handoff(plan) * 1.1) * 1000 + MIN_CLIP_PAST_HANDOFF_MS;
    }

    static void armEnd(Object bridge, String outId, String inId, long clipAtMs, long outLengthMs, long handoffMs) {
        arm(new Hold(bridge, outId, inId, clipAtMs, outLengthMs, handoffMs));
    }

    static void retarget(Object bridge, String inId) {
        Hold h = hold;
        if (h == null || h.bridge != bridge || h.released || inId.equals(h.inId)) return;
        CrossfadeLog.info("overlay: " + h.outId + " stays on screen until " + inId + " comes, not " + h.inId);
        h.wasInId = h.inId;
        h.inId = inId;
    }

    static boolean holds(Object bridge) {
        Hold h = hold;
        return h != null && h.bridge == bridge && h.started && !h.released && !h.returning;
    }

    static void waitAgain(Object bridge) {
        if (!holds(bridge)) return;
        cancelRelease();
        hold.timed = false;
        releaseAt(SystemClock.uptimeMillis() + NATURAL_LIMIT_MS);
    }

    private static void arm(Hold next) {
        if (next.outLengthMs <= 0 || next.clipAtMs < next.handoffMs + MIN_CLIP_PAST_HANDOFF_MS) {
            CrossfadeLog.info("overlay: not held, " + next.outId + " ends too early to tell both songs apart");
            return;
        }
        Hold h = hold;
        if (h != null && h.started && !h.released) release("another transition");
        hold = next;
        CrossfadeLog.info(String.format(Locale.US, "overlay: armed, %s stays on screen until %s is %.1f s in, from its natural end",
                next.outId, next.inId, next.handoffMs / 1000.0));
    }

    static void endHeard(Object bridge, long atMs, long heardNanos) {
        long elapsed = SystemClock.elapsedRealtime() + (heardNanos - System.nanoTime()) / 1_000_000;
        main.post(() -> {
            Hold h = hold;
            if (h == null || h.bridge != bridge || h.started || h.released) return;
            double speed = SingleOutput.speed();
            h.clock(atMs, elapsed, speed);
            h.heard = true;
            startAtClip(h);
        });
    }

    private static void startAtClip(Hold h) {
        long toClip = Math.round((h.clipAtMs - ENDED_SLACK_MS - h.outgoing()) / h.clockRate);
        main.postDelayed(() -> {
            if (hold != h || h.started || h.released || h.frozen) return;
            // set before a pause means early
            if (h.outgoing() < h.clipAtMs - ENDED_SLACK_MS - 50) startAtClip(h);
            else start(h);
        }, toClip);
    }

    static void incomingHeard(Object bridge, long heardNanos, long handoffMs, long atMs, double rate) {
        long in = (heardNanos - System.nanoTime()) / 1_000_000;
        long uptime = SystemClock.uptimeMillis() + in, elapsed = SystemClock.elapsedRealtime() + in;
        main.post(() -> {
            Hold h = hold;
            if (h == null || h.bridge != bridge || !h.started || h.released || h.returning) return;
            h.handoffMs = handoffMs;
            h.timed = true;
            double speed = SingleOutput.speed();
            if (atMs >= 0) h.clock(atMs, elapsed, rate * speed);
            cancelRelease();
            releaseAt(uptime + Math.round(handoffMs / speed));
            CrossfadeLog.info(String.format(Locale.US, "overlay: %s comes in, shown from %.1f s into it",
                    h.inId, handoffMs / 1000.0));
        });
    }

    private static void releaseAt(long uptimeMs) {
        main.removeCallbacks(release);
        main.postAtTime(release, uptimeMs);
        releaseAtMs = uptimeMs;
    }

    private static void cancelRelease() {
        main.removeCallbacks(release);
        releaseAtMs = 0;
    }

    static void held(Object bridge, boolean on, long heldMs) {
        main.post(() -> {
            Hold h = hold;
            if (h == null || h.bridge != bridge || !h.heard || h.released || on == h.frozen) return;
            long uptime = SystemClock.uptimeMillis();
            h.freeze(on, SystemClock.elapsedRealtime());
            if (!h.started) {
                if (!on) startAtClip(h);
            } else if (on) {
                releaseLeftMs = releaseAtMs == 0 ? -1 : Math.max(0, releaseAtMs - uptime);
                cancelRelease();
            } else if (releaseLeftMs >= 0) {
                releaseAt(uptime + releaseLeftMs);
                releaseLeftMs = -1;
            }
            showState();
            CrossfadeLog.info("overlay: " + (on ? "held with the music" : "plays on after " + heldMs + " ms"));
        });
    }

    static void speedChanged(double from, double to) {
        main.post(() -> {
            Hold h = hold;
            if (h == null || !h.heard || h.released) return;
            h.faster(to / from, SystemClock.elapsedRealtime());
            if (!h.timed) return;
            if (releaseAtMs != 0) {
                long now = SystemClock.uptimeMillis();
                releaseAt(now + Math.round(Math.max(0, releaseAtMs - now) * from / to));
            } else if (releaseLeftMs >= 0) {
                releaseLeftMs = Math.round(releaseLeftMs * from / to);
            }
            showState();
        });
    }

    private static void showState() {
        MediaSession s;
        PlaybackState state;
        synchronized (lock) {
            s = session;
            state = pendingState;
        }
        if (s == null || state == null) return;
        try {
            s.setPlaybackState(sessionState(s, state));
        } catch (RuntimeException e) {
            CrossfadeLog.error("overlay: could not show the pause", e);
        }
    }

    static void endOver(Object bridge, String why) {
        main.post(() -> {
            Hold h = hold;
            // going back into the outgoing the screen keeps it, the queue move back lets go
            if (h == null || h.bridge != bridge || h.released || h.returning) return;
            if (h.started) {
                release("the end of " + h.outId + " " + why);
                return;
            }
            hold = null;
            CrossfadeLog.info("overlay: disarmed, the end of " + h.outId + " " + why);
        });
    }

    private static void start(Hold h) {
        synchronized (lock) {
            if (h.started) return;
            h.started = true;
            h.startedUptimeMs = SystemClock.uptimeMillis();
            h.video = switchVideo;
            heldSong = null;
            heldMode = null;
            h.mode = layoutMode;
            pendingMetadata = null;
            pendingState = null;
            cancelRelease();
            if (h.frozen) releaseLeftMs = NATURAL_LIMIT_MS;
            else releaseAt(h.startedUptimeMs + NATURAL_LIMIT_MS);
            CrossfadeLog.info("overlay: holding " + h.outId + " on screen (" + title(shownMetadata) + ")");
        }
        main.post(() -> keepLastFrame(h));
    }

    private static void keepLastFrame(Hold h) {
        try {
            ImageView view = pictureView();
            if (view == null || view.getVisibility() == View.VISIBLE || current() != h) return;
            if (!(ViewTree.find(view.getRootView(), v -> v instanceof SurfaceView && v.isShown())
                    instanceof SurfaceView video)) return;
            if (view.getParent() == null || video.getWidth() <= 0 || !video.getHolder().getSurface().isValid()) return;
            Bitmap frame = Bitmap.createBitmap(video.getWidth(), video.getHeight(), Bitmap.Config.ARGB_8888);
            PixelCopy.request(video, frame, result -> {
                try {
                    if (result != PixelCopy.SUCCESS || current() != h || h.returning) return;
                    lastFrame = onPlayer(frame, video, view);
                    showHeld(h);
                } catch (Exception e) {
                    CrossfadeLog.error("overlay: last video frame not shown", e);
                }
            }, main);
        } catch (Exception e) {
            // the surface can be gone by now
            CrossfadeLog.error("overlay: last video frame not kept", e);
        }
    }

    private static Bitmap onPlayer(Bitmap frame, View video, View player) {
        // null once the player is gone from the window
        if (!(player.getParent() instanceof View box)) return frame;
        int[] at = new int[2], from = new int[2];
        video.getLocationInWindow(at);
        box.getLocationInWindow(from);
        if (box.getWidth() <= frame.getWidth() && box.getHeight() <= frame.getHeight()) return frame;
        Bitmap all = Bitmap.createBitmap(box.getWidth(), box.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(all);
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(frame, at[0] - from[0], at[1] - from[1], null);
        return all;
    }

    @Nullable
    private static ImageView pictureView() {
        return picture.get() instanceof View v
                ? v.findViewById(ResourceUtils.getIdIdentifier("player_thumbnail")) : null;
    }

    /**
     * Injection point.
     * <p>
     * the player is already on the incoming so the app would switch that one, the tap means the song on screen
     */
    public static boolean onSwitchTapped(View view) {
        try {
            Hold h = current();
            if (h == null || !view.getClass().getName().endsWith("AudioVideoSwitcherToggleView")) return false;
            CrossfadeLog.info(() -> "overlay: switch tapped in a hold, at " + (switchVideo ? "video" : "song") + (switchActive() ? "" : ", locked"));
            Switch s = modeSwitch.get();
            if (s == null) return true;
            if (!s.patch_overlayCanSwitch() && !Settings.ENABLE_AUDIO_VIDEO_SWITCH.get()) return false;
            if (!switchActive()) {
                Utils.showToastShort(str(switchVideo ? "av_switch_song_unavailable" : "av_switch_video_unavailable"));
                return true;
            }
            h.video = !h.video;
            h.switched = true;
            // on the way back the app decides from this one
            if (h.returning && backMode != null) backMode = userMode(h);
            CrossfadeLog.info("overlay: " + h.outId + " switched to its " + (h.video ? "video" : "song"));
            if (s instanceof Drawn d) {
                Runnable draw = () -> d.patch_overlayDraw(null, null);
                synchronized (lock) {
                    pendingDraws.put(s, draw);
                }
                replayAs(h.video, draw);
            }
            Layout page = layout.get();
            if (page != null) replayAs(h.video, () -> page.patch_overlayMode(artworkMode(layoutMode)));
            if (h.video && lastFrame != null) showHeld(h);
            else loadHeld(h);
            // back at the outgoing to join it, thats the song the app would switch
            return !h.cameBack;
        } catch (Exception e) {
            CrossfadeLog.error("overlay: onSwitchTapped failed", e);
            return false;
        }
    }

    private static Object userMode(Hold h) {
        return h.mode.getClass().getEnumConstants()[h.video ? 4 : 3];
    }

    /**
     * Injection point.
     * <p>
     * a cancelled transition's incoming can have changed the mode though the user never left the outgoing, so decide from the old one
     */
    public static void onQueueSong(Object keeper, Object song) {
        try {
            Object mode = backMode;
            boolean back = mode != null && song == backSong;
            if (mode != null) CrossfadeLog.info(() -> "overlay: the queue is at " + (back ? "the outgoing again, its mode " + mode : "another song than the one to go back to"));
            backSong = backMode = null;
            if (back && keeper instanceof ModeKeeper k) k.patch_overlayRemember(mode);
        } catch (Exception e) {
            CrossfadeLog.error("overlay: onQueueSong failed", e);
        }
    }

    /** Injection point. */
    public static Object holdMode(Object page, Object mode) {
        try {
            if (!Engine.ENABLED) return mode;
            if (page instanceof Layout l) layout = new WeakReference<>(l);
            Hold h = current();
            if (h == null || layoutMode == null) {
                layoutMode = mode;
                return mode;
            }
            heldMode = mode;
            // as the user switched it since
            return h.switched ? mode.getClass().getEnumConstants()[h.video ? 1 : 0] : layoutMode;
        } catch (Exception e) {
            CrossfadeLog.error("overlay: holdMode failed", e);
            return mode;
        }
    }

    /** Injection point. */
    public static Object switchMode(Object mode) {
        if (!Engine.ENABLED) return mode;
        Object drawn = artworkMode(mode);
        // OMV_PREFERRED and OMV_PREFERRED_USER_TRIGGERED
        if (drawn instanceof Enum<?> e) switchVideo = e.ordinal() == 1 || e.ordinal() == 4;
        CrossfadeLog.info(() -> "overlay: switch to " + drawn + ", state " + switchState + ", hold " + (current() != null));
        return drawn;
    }

    /** Injection point. */
    public static Object switchState(Object state) {
        if (!Engine.ENABLED) return state;
        if (drawsVideo != null && switchState != null) return switchState;
        switchState = state;
        return state;
    }

    private static boolean switchActive() {
        // MUSIC_PLAYBACK_CONTENT_MODE_STATE_ACTIVE and _DISABLED
        return !(switchState instanceof Enum<?> e) || !e.name().endsWith("_DISABLED");
    }

    private static void replayAs(boolean video, Runnable call) {
        drawsVideo = video;
        try {
            replay(call);
        } finally {
            drawsVideo = null;
        }
    }

    private static void loadHeld(Hold h) {
        ArtworkLoader loader = artworkLoader.get();
        if (loadedSong != null && loader != null) {
            replayAs(h.video, () -> loader.patch_overlayTake(loadedSong));
        }
        showHeld(h);
    }

    /** Injection point. */
    public static Object artworkMode(Object mode) {
        try {
            Boolean video = drawsVideo;
            // ATV_PREFERRED (song) is the first constant, OMV_PREFERRED (video) the second
            return video == null || mode == null ? mode : mode.getClass().getEnumConstants()[video ? 1 : 0];
        } catch (Exception e) {
            CrossfadeLog.error("overlay: artworkMode failed", e);
            return mode;
        }
    }

    /**
     * Injection point.
     * <p>
     * only the outgoing artwork loads then, the video is already the incoming's
     */
    public static boolean loadsHeld() {
        return drawsVideo != null;
    }

    private static void showHeld(Hold h) {
        Bitmap shown = heldPicture(h);
        Artwork p = picture.get();
        if (shown == null || p == null) return;
        replay(() -> p.patch_overlayArtwork(true));
        setHeldPicture(shown);
    }

    @Nullable
    private static Bitmap heldPicture(Hold h) {
        return lastFrame != null && (h.video || artwork == null) ? lastFrame : artwork;
    }

    private static void setHeldPicture(@Nullable Bitmap shown) {
        ImageView view = pictureView();
        if (view != null && shown != null) view.setImageBitmap(shown);
    }

    /** Injection point. */
    public static boolean holdSwitch(Object view) {
        if (Engine.ENABLED && view instanceof Switch s) modeSwitch = new WeakReference<>(s);
        return holdDraw(view);
    }

    /** Injection point. */
    public static void onSong(Object loader, Object song) {
        if (!Engine.ENABLED) return;
        if (loader instanceof ArtworkLoader l) artworkLoader = new WeakReference<>(l);
        if (isReplaying()) return;
        if (current() == null) loadedSong = song;
        else heldSong = song;
    }

    /** Injection point. */
    public static void onArtwork(Object player, Bitmap image) {
        if (!Engine.ENABLED || !(player instanceof Artwork p)) return;
        picture = new WeakReference<>(p);
        // till the outgoing's other one loads the one before stays, or the last frame
        if (image != null || current() == null || lastFrame != null) artwork = image;
        CrossfadeLog.info(() -> "overlay: picture takes " + (image == null ? "nothing" : image.getWidth() + "x" + image.getHeight()) + ", hold " + (current() != null));
    }

    /** Injection point. */
    public static void onArtworkTaken(Object player) {
        try {
            Hold h = current();
            if (h != null && player instanceof Artwork) setHeldPicture(heldPicture(h));
        } catch (Exception e) {
            CrossfadeLog.error("overlay: onArtworkTaken failed", e);
        }
    }

    /** Injection point. */
    public static boolean holdVideo(Object player) {
        try {
            if (!Engine.ENABLED || !(player instanceof Artwork p)) return false;
            picture = new WeakReference<>(p);
            Hold h = current();
            if (h == null || isReplaying()) return false;
            CrossfadeLog.info(() -> "overlay: picture to video held, frame " + (lastFrame != null) + ", artwork " + (artwork != null));
            showHeld(h);
            return true;
        } catch (Exception e) {
            CrossfadeLog.error("overlay: holdVideo failed", e);
            return false;
        }
    }

    /** Injection point. */
    public static void onArtworkShown(Object player) {
        try {
            CrossfadeLog.info(() -> "overlay: picture to artwork, hold " + (current() != null) + ", ours " + isReplaying() + ", frame " + (lastFrame != null) + ", artwork " + (artwork != null));
            if (!Engine.ENABLED || !(player instanceof Artwork p)) return;
            picture = new WeakReference<>(p);
            Hold h = current();
            if (h != null) setHeldPicture(heldPicture(h));
        } catch (Exception e) {
            CrossfadeLog.error("overlay: onArtworkShown failed", e);
        }
    }

    static void check(String playingId, long positionMs) {
        Hold h = hold;
        if (h == null || h.released) return;
        boolean ours = playingId.equals(h.outId) || playingId.equals(h.inId) || playingId.equals(h.wasInId);
        if (!h.started) {
            if (!ours) {
                hold = null;
                CrossfadeLog.info("overlay: disarmed, the tail of " + h.outId + " won't play");
            }
            return;
        }
        // going back to the outgoing, the queue move back lets go of the hold
        if (h.returning) return;
        if (!ours) main.post(() -> release(playingId + " plays instead"));
    }

    static void returning(Hold h, long toMs, boolean joining) {
        h.returnToMs = toMs;
        h.joining = joining;
        h.returning = true;
        backSong = loadedSong;
        backMode = h.switched && h.mode != null ? userMode(h) : h.mode;
        cancelRelease();
        main.postDelayed(() -> {
            if (hold == h && !h.released) release("went back to " + h.outId);
        }, joining ? GaplessTransition.RETURN_LIMIT_MS : RETURN_LIMIT_MS);
    }

    static void returned(String outId) {
        Hold h = hold;
        if (h != null && h.returning && !h.released && h.outId.equals(outId)) release("back to " + outId, true);
    }

    @Nullable
    static Hold current() {
        Hold h = hold;
        // the bridge starts the hold once the end is heard
        return h == null || h.released || !h.started ? null : h;
    }

    public static String shownId() {
        Hold h = current();
        return h == null ? VideoInformation.getVideoId() : h.outId;
    }

    public static long shownTime() {
        Hold h = current();
        return h == null ? heard(VideoInformation.getVideoTime()) : h.outgoing();
    }

    // a transition's cue delays its audio till the next seek, which the player doesnt know
    private static long heard(long positionMs) {
        if (!Engine.ENABLED) return positionMs;
        AudioTap.Deck deck = GaplessTransition.soughtNow() ? null : AudioTap.latestDeck();
        return deck == null || positionMs < 0 ? positionMs
                : Math.max(0, positionMs - Math.round(deck.latencySeconds() * 1000));
    }

    private static PlaybackState heard(PlaybackState state) {
        long at = heard(state.getPosition());
        return at == state.getPosition() ? state : new PlaybackState.Builder(state)
                .setState(state.getState(), at, state.getPlaybackSpeed(), state.getLastPositionUpdateTime()).build();
    }

    public static long shownLength() {
        Hold h = current();
        return h == null ? VideoInformation.getVideoLength() : h.outLengthMs;
    }

    /** hears what the media session gets told as a hold lets go, which skips the other patches' hooks */
    public interface ShownListener {
        void onShown(@Nullable MediaSession session, @Nullable MediaMetadata metadata, PlaybackState state);
    }

    private static final List<ShownListener> shownListeners = new CopyOnWriteArrayList<>();

    public static void addShownListener(ShownListener listener) {
        shownListeners.add(listener);
    }

    private static void tellShown(@Nullable MediaSession s, @Nullable MediaMetadata metadata, @Nullable PlaybackState state,
                                  boolean sameSong) {
        if (state == null || metadata == null && !sameSong) return;
        // state can be as old as the hold, use where the player is now
        PlaybackState now = new PlaybackState.Builder(state).setState(state.getState(),
                Math.max(0, shownTime()), state.getPlaybackSpeed()).build();
        for (ShownListener l : shownListeners) l.onShown(s, metadata, now);
    }

    private static boolean isReplaying() {
        return Boolean.TRUE.equals(replaying.get());
    }

    public static void beforeMoveOn(String playingId) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            CrossfadeLog.info("overlay: the app stops off the main thread, the hold starts at the queue's move");
            return;
        }
        EndNext.movesOn();
        Hold h = hold;
        if (h == null || !h.heard || h.released || h.returning || !h.outId.equals(playingId)) return;
        if (!h.started) start(h);
    }

    /** Injection point. */
    public static boolean holdIndex(Object pager, int from, int to) {
        try {
            if (isReplaying() || !(pager instanceof Pager)) return false;
            Hold n = hold;
            if (n != null && n.heard && !n.started && !n.released) start(n);
            Hold h = current();
            if (h == null) return false;
            if (CrossfadeLog.enabled()) CrossfadeLog.info("overlay: pager index " + from + " -> " + to + (h.returning ? ", going back" : ""));
            long item = QueueReader.currentItem();
            synchronized (lock) {
                if (h.joining && to == h.shownIndex) {
                    // screen stays till the outgoing is joined where it is heard
                    if (!h.cameBack) dropPending();
                    h.cameBack = true;
                    return true;
                }
                int[] pending = pendingIndex.get(pager);
                if (pending == null) {
                    pendingIndex.put((Pager) pager, new int[]{from, to});
                    h.shownIndex = from;
                    movedToItem = item;
                    return true;
                }
                if (pending[1] == to) return true;
                if (item != 0 && item == movedToItem) {
                    // same song elsewhere in the queue, one was added or moved before it
                    pending[1] = to;
                    return true;
                }
                if (pending[0] == to && h.outId.equals(h.inId)) {
                    // repeat turned on, back to the song the pagers still show
                    pendingIndex.remove(pager);
                    return true;
                }
            }
            // queue moved on again, a skip, or back to the outgoing, the screen follows it now
            if (h.returning) release("the queue went back to " + h.outId, true);
            else release("the queue moved on");
            return false;
        } catch (Exception e) {
            CrossfadeLog.error("overlay: holdIndex failed", e);
            return false;
        }
    }

    /** Injection point. */
    public static boolean holdRefresh(Object page, Object song) {
        return page instanceof Drawn d && defer(pendingRefresh, page, () -> d.patch_overlayDraw(null, null));
    }

    /** Injection point. */
    public static boolean holdTheme(Object page, Object theme, long fadeMs) {
        return theme != null && page instanceof Page p
                && defer(pendingTheme, page, () -> p.patch_overlayTheme(theme, THEME_FADE_MS));
    }

    /** Injection point. */
    public static boolean holdDraw(Object view) {
        return holdDraw(view, null, null);
    }

    /** Injection point. */
    public static boolean holdDraw(Object view, Object a) {
        return holdDraw(view, a, null);
    }

    /** Injection point. */
    public static boolean holdDraw(Object view, Object a, Object b) {
        return view instanceof Drawn d && defer(pendingDraws, view, () -> d.patch_overlayDraw(a, b));
    }

    /** Injection point. */
    public static boolean holdDrawFrom(Object bar, Object videoId, Object watchNext) {
        return bar instanceof DrawnFrom d && defer(pendingDraws, bar, () -> d.patch_overlayDrawFrom(videoId, watchNext));
    }

    /** Injection point. */
    public static boolean holdShowPanel(Object handler, Object command, Object args) {
        try {
            // from inside an open panel like replies it leads on in that panel
            if (isReplaying() || current() == null || panelOpen() || !isComments(command)) return false;
            Utils.showToastShort(str("morphe_music_crossfade_panels_held"));
            return true;
        } catch (Exception e) {
            CrossfadeLog.error("overlay: holdShowPanel failed", e);
            return false;
        }
    }

    // comments are the player's song's, other panels come from the button or follow the song on screen
    private static boolean isComments(Object command) {
        return command instanceof MessageLite m && new String(m.toByteArray()).contains("music-comment-panel");
    }

    private static boolean panelOpen() {
        Activity activity = Utils.getActivity();
        View panel = activity == null ? null : activity.findViewById(
                ResourceUtils.getIdIdentifier("watch_engagement_panel"));
        return panel != null && panel.isShown();
    }

    /** Injection point. */
    public static boolean holdNotification(Object notifier, boolean foreground) {
        if (isReplaying() || !(notifier instanceof Notifier) || current() == null) return false;
        synchronized (lock) {
            Boolean before = pendingNotify.get(notifier);
            pendingNotify.put((Notifier) notifier, foreground || Boolean.TRUE.equals(before));
        }
        return true;
    }

    // from another patch's video change, like dislikes fetched for the current video
    public static boolean holdVideoChange(Object key, Runnable change) {
        return defer(pendingDraws, key, change);
    }

    private static boolean defer(Map<Object, Runnable> pending, Object view, Runnable draw) {
        if (isReplaying() || current() == null) return false;
        synchronized (lock) {
            pending.put(view, draw);
        }
        return true;
    }

    /** Injection point. */
    public static boolean holdTimes(Object bar, long position, long start, long duration, long buffered) {
        try {
            if (!Engine.ENABLED || !(bar instanceof TimeBar)) return false;
            if (isReplaying()) {
                SeekBarMarks.times(bar, position, duration);
                return false;
            }
            Hold h = current();
            Hold ended = ended(position);
            if (ended != null) {
                replay(() -> ((TimeBar) bar).patch_overlayTimes(ended.outgoingAt(SystemClock.elapsedRealtime()), start,
                        ended.outLengthMs, ended.outLengthMs));
                return true;
            }
            if (h == null) {
                SeekBarMarks.times(bar, position, duration);
                return false;
            }
            synchronized (lock) {
                lastTimes.put((TimeBar) bar, new long[]{position, start, duration, buffered, SystemClock.uptimeMillis()});
            }
            if (!h.incoming(position)) {
                SeekBarMarks.times(bar, position, duration);
                return false;
            }
            replay(() -> ((TimeBar) bar).patch_overlayTimes(h.outgoing(), start, h.outLengthMs, h.outLengthMs));
            return true;
        } catch (Exception e) {
            CrossfadeLog.error("overlay: holdTimes failed", e);
            return false;
        }
    }

    @Nullable
    private static Hold ended(long positionMs) {
        Hold h = hold;
        if (h == null || !h.playerEnded(positionMs)) return null;
        if (!h.endLogged) {
            h.endLogged = true;
            CrossfadeLog.info("overlay: the player's end at " + positionMs + " ms is not shown, " + h.outId + " plays on");
        }
        return h;
    }

    static int naturalState(int state, boolean userPaused) {
        return !userPaused && (state == PlaybackState.STATE_BUFFERING || state == PlaybackState.STATE_PAUSED)
                ? PlaybackState.STATE_PLAYING : state;
    }

    /** Injection point. */
    public static MediaMetadata sessionMetadata(MediaSession s, MediaMetadata metadata) {
        if (!Engine.ENABLED || isReplaying()) return metadata;
        Hold h = current();
        synchronized (lock) {
            session = s;
            if (h == null || shownMetadata == null) {
                shownMetadata = metadata;
                return metadata;
            }
            pendingMetadata = metadata;
            return shownMetadata;
        }
    }

    /** Injection point. */
    public static PlaybackState sessionState(MediaSession s, PlaybackState state) {
        try {
            if (!Engine.ENABLED || isReplaying() || state == null) return state;
            long position = state.getPosition();
            Hold h = current();
            Hold ended = ended(position);
            if (h == null) h = ended;
            if (h == null) return heard(state);
            synchronized (lock) {
                session = s;
                // player's end is over by the release
                if (ended == null) pendingState = state;
            }
            if (ended == null && !h.incoming(position)) return state;
            int playing = naturalState(state.getState(), h.frozen || SingleOutput.userHolds());
            long now = SystemClock.elapsedRealtime();
            return new PlaybackState.Builder(state)
                    .setState(playing, h.outgoingAt(now), (float) h.clockRate, now)
                    .setBufferedPosition(h.outLengthMs)
                    .build();
        } catch (Exception e) {
            CrossfadeLog.error("overlay: sessionState failed", e);
            return state;
        }
    }

    private static void replay(Runnable call) {
        replaying.set(Boolean.TRUE);
        try {
            call.run();
        } catch (Throwable e) {
            CrossfadeLog.error("overlay: replay failed", e);
        } finally {
            replaying.set(Boolean.FALSE);
        }
    }

    static void release(String why) {
        release(why, false);
    }

    private static void release(String why, boolean back) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> release(why, back));
            return;
        }
        Hold h = hold;
        if (h == null || h.released || !h.started) return;
        cancelRelease();
        List<Runnable> calls = new ArrayList<>();
        List<Runnable> after = new ArrayList<>();
        MediaSession s;
        MediaMetadata metadata;
        PlaybackState state;
        synchronized (lock) {
            h.released = true;
            // its bridge keeps the rendered audio of the transition
            hold = null;
            // pagers never left the outgoing, their move to the incoming is dropped and it loads and draws itself again
            if (back && !h.cameBack) dropPending();
            for (Map.Entry<Pager, int[]> e : pendingIndex.entrySet()) {
                Pager p = e.getKey();
                int[] move = e.getValue();
                calls.add(() -> p.patch_overlayIndex(move[0], move[1]));
            }
            Layout page = layout.get();
            if (heldMode != null) layoutMode = heldMode;
            if (page != null && layoutMode != null && (heldMode != null || h.switched)) {
                calls.add(() -> page.patch_overlayMode(layoutMode));
            }
            heldMode = null;
            calls.addAll(pendingRefresh.values());
            calls.addAll(pendingDraws.values());
            // held picture says nothing about the song showing now
            ArtworkLoader loader = artworkLoader.get();
            if (!back && heldSong != null) loadedSong = heldSong;
            heldSong = null;
            if (loader != null && !pendingDraws.containsKey(loader)) {
                if (h.switched && loadedSong != null) {
                    calls.add(() -> loader.patch_overlayTake(loadedSong));
                } else {
                    calls.add(loader::patch_overlayDecide);
                }
            }
            calls.addAll(pendingTheme.values());
            long now = SystemClock.uptimeMillis();
            for (Map.Entry<TimeBar, long[]> e : lastTimes.entrySet()) {
                TimeBar b = e.getKey();
                long[] t = e.getValue();
                long position = h.incoming(t[0]) ? Math.min(t[2], t[0] + (now - t[4])) : t[0];
                calls.add(() -> b.patch_overlayTimes(position, t[1], t[2], t[3]));
            }
            // system media player reads the session only when the notification gets posted
            for (Map.Entry<Notifier, Boolean> e : pendingNotify.entrySet()) {
                Notifier n = e.getKey();
                boolean foreground = e.getValue();
                after.add(() -> n.patch_overlayNotify(foreground));
            }
            clearPending();
            s = session;
            metadata = pendingMetadata;
            state = pendingState;
            pendingMetadata = null;
            pendingState = null;
            if (metadata != null) shownMetadata = metadata;
        }
        for (Runnable call : calls) replay(call);
        ImageView view = lastFrame == null ? null : pictureView();
        // under the video by now, or till the incoming artwork loads
        if (view != null) view.setImageBitmap(artwork);
        lastFrame = null;
        if (s != null) {
            replay(() -> {
                if (metadata != null) s.setMetadata(metadata);
                if (state != null) s.setPlaybackState(heard(state));
            });
        }
        for (Runnable call : after) replay(call);
        replay(() -> tellShown(s, metadata, state, h.outId.equals(h.inId)));
        CrossfadeLog.info(String.format(Locale.US, "overlay: %s (%s) shows from %.1f s after the hold (%s; %d views)",
                back ? h.outId : h.inId, title(metadata), (SystemClock.uptimeMillis() - h.startedUptimeMs) / 1000.0, why, calls.size() + after.size()));
    }

    private static void dropPending() {
        clearPending();
        pendingMetadata = null;
        pendingState = null;
    }

    private static void clearPending() {
        for (Map<?, ?> pending : List.of(pendingIndex, pendingRefresh, pendingDraws, pendingTheme, lastTimes, pendingNotify)) {
            pending.clear();
        }
    }

    private static String title(@Nullable MediaMetadata metadata) {
        if (metadata == null) return "no session metadata";
        if (!CrossfadeLog.TITLES) return "session metadata";
        CharSequence title = metadata.getText(MediaMetadata.METADATA_KEY_TITLE);
        return title == null ? "untitled" : title.toString();
    }
}
